"""Background worker: submits jobs to the provider, polls them, stores outputs and assembles final videos.

Run with `python -m clipora.worker`. Several workers may run at once; each job is claimed with a lease.
Pipelines (stage names are stored on the job so a restarted worker resumes where it left off):
  scene_clip : [keyframe ->] video          photo_clip : video
  avatar     : image                         assemble   : narration -> assemble (FFmpeg)
"""
from __future__ import annotations

import json
import logging
import signal
import tempfile
import time
from pathlib import Path

from .config import Settings
from .db import ACTIVE_STATUSES, Database
from . import media
from .providers import (AmbiguousSubmitError, ImageInput, PermanentProviderError, ReferenceInput,
                        TransientProviderError, VideoProvider)
from .providers.runway import user_message_for_failure
from .schemas import JobRequest
from .storage import Storage

log = logging.getLogger("clipora.worker")

LEASE_SECONDS = 120
MAX_SUBMIT_ATTEMPTS = 6
MAX_POLL_ERRORS = 30
MAX_AUTO_RETRIES = 1


def backoff(attempt: int) -> float:
    return min(300.0, 2.0 ** min(attempt, 8))


class Worker:
    def __init__(self, settings: Settings, db: Database, storage: Storage, provider: VideoProvider, clock=time.time):
        self.s, self.db, self.storage, self.provider, self.clock = settings, db, storage, provider, clock
        self.music_dir = settings.assets_dir / "music"
        self.fonts_dir = settings.assets_dir / "fonts"
        self._stop = False

    # ------------------------------------------------------------------ loop

    def run_forever(self) -> None:
        signal.signal(signal.SIGTERM, lambda *_: setattr(self, "_stop", True))
        log.info("worker started (provider=%s)", self.provider.name)
        from .retention import purge
        next_purge = 0.0
        while not self._stop:
            if time.time() >= next_purge:
                try:
                    purge(self.s, self.db, self.storage)
                except Exception:
                    log.exception("retention purge failed")
                next_purge = time.time() + 3600
            try:
                worked = self.tick()
            except Exception:  # never let one bad job kill the worker
                log.exception("tick failed")
                worked = 0
            if not worked:
                time.sleep(self.s.worker_poll_seconds)

    def tick(self, limit: int = 10) -> int:
        now = self.clock()
        rows = self.db.all(
            f"SELECT id FROM jobs WHERE status IN {ACTIVE_STATUSES} AND next_attempt_at <= ? "
            "AND (lease_until IS NULL OR lease_until < ?) ORDER BY updated_at LIMIT ?", now, now, limit)
        done = 0
        for r in rows:
            if not self._claim(r["id"]):
                continue
            try:
                self.advance(r["id"])
            except Exception as e:
                log.exception("job %s crashed", r["id"])
                self._fail(r["id"], "internal_error", f"Unexpected error: {type(e).__name__}", retryable=True)
            finally:
                self.db.update_job(r["id"], lease_until=None)
            done += 1
        return done

    def _claim(self, job_id: str) -> bool:
        now = self.clock()
        return self.db.execute("UPDATE jobs SET lease_until = ? WHERE id = ? AND (lease_until IS NULL OR lease_until < ?)",
                               now + LEASE_SECONDS, job_id, now) == 1

    # ------------------------------------------------------------------ state machine

    def _job(self, job_id: str):
        return self.db.one("SELECT * FROM jobs WHERE id = ?", job_id)

    def advance(self, job_id: str) -> None:
        job = self._job(job_id)
        if job is None or job["status"] not in ACTIVE_STATUSES:
            return
        if job["cancel_requested"]:
            return self._cancel(job)
        if self.clock() - job["created_at"] > self.s.job_timeout_minutes * 60:
            return self._fail(job_id, "timeout", "This took too long and was stopped. Your draft is safe; try again.", retryable=True)
        req = JobRequest.model_validate_json(job["request_json"])
        state = json.loads(job["stage_state"] or "{}")
        kind = job["kind"]
        if kind == "assemble":
            return self._advance_assembly(job, req, state)
        if job["provider_task_id"] is None:
            return self._submit(job, req, state)
        return self._poll(job, req, state)

    def _first_stage(self, req: JobRequest) -> str:
        if req.kind == "avatar":
            return "image"
        if req.kind == "scene_clip" and req.use_keyframe and req.reference_images:
            return "keyframe"
        return "video"

    def _load_image(self, user_id: str, upload_id: str, workdir: Path) -> ImageInput:
        row = self.db.one("SELECT storage_key FROM uploads WHERE id = ? AND user_id = ? AND deleted_at IS NULL", upload_id, user_id)
        if row is None:
            raise PermanentProviderError("upload_missing", "The source image was deleted. Pick it again.")
        self.db.execute("UPDATE uploads SET last_used_at = ? WHERE id = ?", self.clock(), upload_id)
        src = self.storage.fetch(row["storage_key"], workdir / ("src" + Path(row["storage_key"]).suffix))
        return ImageInput(media.prepare_image_for_provider(src, workdir / "prepared.jpg").read_bytes(), "image/jpeg")

    def _submit(self, job, req: JobRequest, state: dict) -> None:
        stage = job["stage"] or self._first_stage(req)
        try:
            with tempfile.TemporaryDirectory() as tmp:
                wd = Path(tmp)
                if stage == "video" and req.kind == "photo_clip":
                    assert req.image_upload_id is not None
                    task = self.provider.submit_image_to_video(req.prompt, self._load_image(job["user_id"], req.image_upload_id, wd),
                                                               req.aspect_ratio, req.duration_sec, req.seed)
                elif stage == "video" and state.get("keyframe_key"):
                    img = self.storage.fetch(state["keyframe_key"], wd / "keyframe.png")
                    jpg = media.prepare_image_for_provider(img, wd / "keyframe.jpg")
                    prompt = req.prompt.replace("@", "")  # tags only mean something to the image model
                    task = self.provider.submit_image_to_video(prompt, ImageInput(jpg.read_bytes()), req.aspect_ratio, req.duration_sec, req.seed)
                elif stage == "video":
                    task = self.provider.submit_text_to_video(req.prompt, req.aspect_ratio, req.duration_sec, req.seed)
                else:  # keyframe / image
                    refs = []
                    for i, r in enumerate(req.reference_images):
                        sub = wd / f"ref{i}"; sub.mkdir()
                        refs.append(ReferenceInput(self._load_image(job["user_id"], r.upload_id, sub), r.tag))
                    task = self.provider.submit_text_to_image(req.prompt, req.aspect_ratio, refs, req.seed)
        except TransientProviderError as e:
            attempts = job["attempts"] + 1
            if attempts >= MAX_SUBMIT_ATTEMPTS:
                return self._fail(job["id"], e.code, "The video service is busy right now. Try again in a few minutes.", retryable=True)
            self.db.update_job(job["id"], attempts=attempts, next_attempt_at=self.clock() + backoff(attempts), updated_at=self.clock())
            return
        except AmbiguousSubmitError as e:
            # We may or may not have been charged. Never resubmit automatically; let the user decide.
            return self._fail(job["id"], e.code, "We couldn't confirm the video service accepted this request, so it wasn't retried "
                              "automatically to avoid a duplicate charge. Tap Retry to try again.", retryable=True)
        except PermanentProviderError as e:
            return self._fail(job["id"], e.code, e.message, retryable=False)
        self.db.update_job(job["id"], provider_task_id=task, stage=stage, status="generating", progress=0.0 if self._progress_ok() else None,
                           attempts=0, next_attempt_at=self.clock() + 2, updated_at=self.clock(), stage_state=state)

    def _progress_ok(self) -> bool:
        return self.provider.capabilities().reports_progress

    def _poll(self, job, req: JobRequest, state: dict) -> None:
        try:
            t = self.provider.get_task(job["provider_task_id"])
        except TransientProviderError:
            errors = state.get("poll_errors", 0) + 1
            state["poll_errors"] = errors
            if errors > MAX_POLL_ERRORS:
                return self._fail(job["id"], "provider_unreachable", "Lost contact with the video service.", retryable=True)
            self.db.update_job(job["id"], stage_state=state, next_attempt_at=self.clock() + backoff(errors), updated_at=self.clock())
            return
        except PermanentProviderError as e:
            return self._fail(job["id"], e.code, e.message, retryable=True)
        state.pop("poll_errors", None)
        charged = state.get("charged", 0)
        if t.status in ("pending", "running"):
            progress = t.progress if self._progress_ok() else None
            # Only the final stage maps 1:1 to user-visible progress; earlier stages report half.
            if progress is not None and job["stage"] == "keyframe":
                progress = progress * 0.2
            elif progress is not None and state.get("keyframe_key"):
                progress = 0.2 + progress * 0.8
            self.db.update_job(job["id"], progress=progress, stage_state=state, next_attempt_at=self.clock() + self.s.worker_poll_seconds, updated_at=self.clock())
            return
        charged += t.cost_credits or 0
        state["charged"] = charged
        if t.status == "cancelled":
            self.db.update_job(job["id"], stage_state=state)
            return self._finish(job["id"], "cancelled", charged)
        if t.status == "failed":
            message, retryable = user_message_for_failure(t.failure_code, t.failure_message)
            if retryable and job["auto_retries"] < MAX_AUTO_RETRIES and (t.failure_code or "").startswith("INTERNAL"):
                # Provider-side internal failure: resubmit once, same stage.
                self.db.update_job(job["id"], provider_task_id=None, auto_retries=job["auto_retries"] + 1, stage_state=state,
                                   next_attempt_at=self.clock() + 5, updated_at=self.clock())
                return
            self.db.update_job(job["id"], stage_state=state)
            return self._fail(job["id"], (t.failure_code or "provider_failed").lower(), message, retryable=retryable, charged=charged)
        # succeeded
        if not t.output_urls:
            return self._fail(job["id"], "no_output", "The provider returned no output.", retryable=True, charged=charged)
        stage = job["stage"]
        out_dir = f"users/{job['user_id']}/projects/{job['project_id']}/jobs/{job['id']}"
        with tempfile.TemporaryDirectory() as tmp:
            wd = Path(tmp)
            try:
                if stage in ("keyframe", "image"):
                    local = self.provider.download(t.output_urls[0], wd / "image.png")
                    key = f"{out_dir}/{stage}.png"
                    self.storage.put_file(key, local, "image/png")
                    if stage == "keyframe":
                        state["keyframe_key"] = key
                        self.db.update_job(job["id"], stage="video", provider_task_id=None, stage_state=state, next_attempt_at=0, updated_at=self.clock())
                        return
                    info = media.probe(local)
                    return self._complete(job["id"], key, "image/png", info, charged)
                local = self.provider.download(t.output_urls[0], wd / "clip.mp4")
                info = media.probe(local)
                if not info.width or not info.duration:
                    return self._fail(job["id"], "bad_output", "The provider returned an unreadable video.", retryable=True, charged=charged)
                key = f"{out_dir}/clip.mp4"
                self.storage.put_file(key, local, "video/mp4")
                return self._complete(job["id"], key, "video/mp4", info, charged)
            except TransientProviderError:
                # Output URLs stay valid for 24-48 h; try the download again shortly.
                self.db.update_job(job["id"], stage_state=state, next_attempt_at=self.clock() + 10, updated_at=self.clock())

    # ------------------------------------------------------------------ assembly

    def _advance_assembly(self, job, req: JobRequest, state: dict) -> None:
        spec = req.assembly
        assert spec is not None  # validated at creation
        caps = self.provider.capabilities()
        if job["status"] == "queued":
            self.db.update_job(job["id"], status="assembling", stage="narration", progress=None, updated_at=self.clock())
        speech: dict = state.setdefault("speech", {})
        charged = state.get("charged", 0)
        lines = [n for n in spec.narration if n.text.strip()] if caps.supports_narration else []
        # Stage 1: narration audio, one provider TTS task per scene line.
        for line in lines:
            entry = speech.get(line.scene_id)
            if entry and entry.get("key"):
                continue
            try:
                if not entry:
                    task_id = self.provider.submit_speech(line.text, spec.voice_id or "Maya")
                    speech[line.scene_id] = {"task": task_id}
                    self.db.update_job(job["id"], stage_state=state, next_attempt_at=self.clock() + 2, updated_at=self.clock())
                    return
                t = self.provider.get_task(entry["task"])
            except TransientProviderError:
                self.db.update_job(job["id"], stage_state=state, next_attempt_at=self.clock() + backoff(job["attempts"] + 1),
                                   attempts=job["attempts"] + 1, updated_at=self.clock())
                return
            except (PermanentProviderError, AmbiguousSubmitError) as e:
                return self._fail(job["id"], e.code, f"Narration failed: {e.message}", retryable=True, charged=charged)
            if t.status in ("pending", "running"):
                self.db.update_job(job["id"], stage_state=state, next_attempt_at=self.clock() + self.s.worker_poll_seconds, updated_at=self.clock())
                return
            charged += t.cost_credits or 0
            state["charged"] = charged
            if t.status != "succeeded" or not t.output_urls:
                return self._fail(job["id"], "narration_failed", "Narration couldn't be generated. Try again or turn narration off.", retryable=True, charged=charged)
            with tempfile.TemporaryDirectory() as tmp:
                local = self.provider.download(t.output_urls[0], Path(tmp) / "speech.audio")
                key = f"users/{job['user_id']}/projects/{job['project_id']}/jobs/{job['id']}/narration_{line.scene_id}.audio"
                self.storage.put_file(key, local, "audio/mpeg")
            entry["key"] = key
            self.db.update_job(job["id"], stage_state=state, updated_at=self.clock())
        # Stage 2: FFmpeg assembly.
        self.db.update_job(job["id"], stage="assemble", stage_state=state, updated_at=self.clock())
        with tempfile.TemporaryDirectory() as tmp:
            wd = Path(tmp)
            clip_rows = {r["id"]: r for r in self.db.all(
                f"SELECT id, output_key, is_sample FROM jobs WHERE id IN ({','.join('?' * len(spec.clips))})", *[c.job_id for c in spec.clips])}
            clips, offsets, t0 = [], {}, 0.0
            any_sample = bool(job["is_sample"])
            for i, c in enumerate(spec.clips):
                row = clip_rows.get(c.job_id)
                if row is None or not row["output_key"]:
                    return self._fail(job["id"], "clip_missing", "A scene clip is no longer available. Regenerate it and assemble again.", retryable=False, charged=charged)
                path = self.storage.fetch(row["output_key"], wd / f"clip{i}.mp4")
                clips.append(path)
                any_sample |= bool(row["is_sample"])
                offsets[c.scene_id] = t0
                t0 += media.probe(path).duration or c.duration_sec
            first = media.probe(clips[0])
            W, H = self._target_size(req.aspect_ratio, first)
            narration = [(offsets.get(sid, 0.0), self.storage.fetch(e["key"], wd / f"n_{k}.audio"))
                         for k, (sid, e) in enumerate(speech.items()) if e.get("key") and sid in offsets]
            music = self.music_dir / f"{spec.music_track_id}.m4a" if spec.music_track_id else None
            out = wd / "final.mp4"
            try:
                info = media.assemble(media.AssemblyInput(
                    clips=clips, width=W, height=H, cues=[c.model_dump() for c in spec.captions], caption_position=spec.caption_position,
                    narration=narration, music=music, music_volume=spec.music_volume, narration_volume=spec.narration_volume,
                    duck_music=spec.duck_music, watermark="SAMPLE · Clipora demo" if any_sample else None, fonts_dir=self.fonts_dir,
                ), out, wd)
            except media.MediaError as e:
                log.error("assembly failed for %s: %s", job["id"], e)
                return self._fail(job["id"], "assembly_failed", "Putting the video together failed. Try again.", retryable=True, charged=charged)
            key = f"users/{job['user_id']}/projects/{job['project_id']}/jobs/{job['id']}/final.mp4"
            self.storage.put_file(key, out, "video/mp4")
            if any_sample:
                self.db.update_job(job["id"], is_sample=1)
            self._complete(job["id"], key, "video/mp4", info, charged)

    @staticmethod
    def _target_size(ratio: str, first: media.ProbeResult) -> tuple[int, int]:
        if first.width and first.height:
            return first.width - first.width % 2, first.height - first.height % 2
        return {"9:16": (720, 1280), "16:9": (1280, 720), "1:1": (960, 960)}[ratio]

    # ------------------------------------------------------------------ terminal transitions

    def _complete(self, job_id: str, key: str, mime: str, info: media.ProbeResult, charged: int) -> None:
        now = self.clock()
        self.db.update_job(job_id, status="complete", output_key=key, output_mime=mime, output_width=info.width, output_height=info.height,
                           output_duration=info.duration, progress=1.0, credits_charged=charged, error_code=None, error_message=None,
                           updated_at=now, finished_at=now)

    def _fail(self, job_id: str, code: str, message: str, retryable: bool, charged: int = 0) -> None:
        now = self.clock()
        self.db.update_job(job_id, status="failed", error_code=code, error_message=message, retryable=int(retryable),
                           credits_charged=charged, progress=None, updated_at=now, finished_at=now)

    def _finish(self, job_id: str, status: str, charged: int) -> None:
        now = self.clock()
        self.db.update_job(job_id, status=status, credits_charged=charged, progress=None, updated_at=now, finished_at=now)

    def _cancel(self, job) -> None:
        state = json.loads(job["stage_state"] or "{}")
        charged = state.get("charged", 0)
        task = job["provider_task_id"]
        if task and self.provider.capabilities().supports_cancel:
            try:
                self.provider.cancel_task(task)
            except TransientProviderError:
                self.db.update_job(job["id"], next_attempt_at=self.clock() + 5)
                return
            # Record whatever the provider reports as charged for the cancelled task.
            try:
                charged += self.provider.get_task(task).cost_credits or 0
            except Exception:
                pass
        self._finish(job["id"], "cancelled", charged)


def main() -> None:
    from .providers import build_provider
    from .storage import build_storage

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    settings = Settings.from_env()
    db = Database(settings.db_path)
    Worker(settings, db, build_storage(settings), build_provider(settings)).run_forever()


if __name__ == "__main__":
    main()
