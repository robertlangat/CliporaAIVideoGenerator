"""Business logic, independent of the web framework (the FastAPI layer in api.py is a thin wrapper)."""
from __future__ import annotations

import calendar
import hashlib
import json
import math
import time
import uuid
from datetime import datetime, timezone

from .auth import issue_token
from .config import Settings
from .db import ACTIVE_STATUSES, Database
from .media import validate_image
from .moderation import ModerationPolicy
from .providers import VideoProvider
from .schemas import ApiError, Estimate, JobOut, JobRequest, ReportRequest, UploadOut, UsageOut
from .storage import Storage

MUSIC_TRACKS = {"calm_pulse", "bright_bounce"}


def month_bounds(now: float) -> tuple[float, float, str]:
    d = datetime.fromtimestamp(now, tz=timezone.utc)
    start = datetime(d.year, d.month, 1, tzinfo=timezone.utc)
    days = calendar.monthrange(d.year, d.month)[1]
    end_ts = start.timestamp() + days * 86400
    return start.timestamp(), end_ts, datetime.fromtimestamp(end_ts, tz=timezone.utc).isoformat()


def request_hash(req: JobRequest) -> str:
    return hashlib.sha256(json.dumps(req.model_dump(mode="json"), sort_keys=True).encode()).hexdigest()


class CliporaService:
    def __init__(self, settings: Settings, db: Database, storage: Storage, provider: VideoProvider,
                 moderation: ModerationPolicy | None = None, clock=time.time):
        self.s, self.db, self.storage, self.provider = settings, db, storage, provider
        self.moderation = moderation or ModerationPolicy()
        self.clock = clock

    # ------------------------------------------------------------------ auth

    def device_auth(self, device_id: str) -> tuple[str, str]:
        row = self.db.one("SELECT id, blocked FROM users WHERE device_id = ?", device_id)
        if row is None:
            user_id = f"u_{uuid.uuid4().hex}"
            self.db.execute("INSERT OR IGNORE INTO users (id, device_id, created_at) VALUES (?, ?, ?)", user_id, device_id, self.clock())
            row = self.db.one_required("SELECT id, blocked FROM users WHERE device_id = ?", device_id)
        if row["blocked"]:
            raise ApiError(403, "account_blocked", "This account has been suspended.")
        return row["id"], issue_token(self.s.secret_key, row["id"], self.s.token_ttl_days)

    def require_user(self, user_id: str) -> None:
        row = self.db.one("SELECT blocked FROM users WHERE id = ?", user_id)
        if row is None:
            raise ApiError(401, "invalid_token", "Not signed in.")
        if row["blocked"]:
            raise ApiError(403, "account_blocked", "This account has been suspended.")

    # ------------------------------------------------------------------ uploads

    def create_upload(self, user_id: str, data: bytes, contains_real_person: bool, likeness_consent: bool) -> UploadOut:
        if contains_real_person and not likeness_consent:
            raise ApiError(422, "likeness_consent_required", "Confirm you are this person or have their permission to animate them.")
        mime, w, h = validate_image(data, self.s.upload_max_bytes, self.s.upload_min_side, self.s.upload_max_side)
        upload_id = f"up_{uuid.uuid4().hex}"
        ext = {"image/jpeg": "jpg", "image/png": "png", "image/webp": "webp"}[mime]
        key = f"users/{user_id}/uploads/{upload_id}.{ext}"
        self.storage.put_bytes(key, data, mime)
        now = self.clock()
        self.db.execute(
            "INSERT INTO uploads (id, user_id, storage_key, mime, size_bytes, width, height, sha256, contains_real_person, likeness_consent, created_at, last_used_at) "
            "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
            upload_id, user_id, key, mime, len(data), w, h, hashlib.sha256(data).hexdigest(), int(contains_real_person), int(likeness_consent), now, now,
        )
        return UploadOut(id=upload_id, width=w, height=h, size_bytes=len(data))

    def _upload(self, user_id: str, upload_id: str):
        row = self.db.one("SELECT * FROM uploads WHERE id = ? AND user_id = ? AND deleted_at IS NULL", upload_id, user_id)
        if row is None:
            raise ApiError(404, "upload_not_found", "That image is no longer available. Please pick it again.", retryable=False)
        return row

    # ------------------------------------------------------------------ validation & pricing

    def _validate(self, user_id: str, req: JobRequest) -> None:
        caps = self.provider.capabilities()
        texts = [req.prompt]
        if req.kind in ("scene_clip", "photo_clip"):
            if req.kind == "scene_clip" and not req.prompt:
                raise ApiError(422, "prompt_required", "Describe the scene first.")
            if not caps.min_duration_sec <= req.duration_sec <= caps.max_duration_sec:
                raise ApiError(422, "unsupported_duration", f"Clips must be {caps.min_duration_sec}-{caps.max_duration_sec} seconds.")
            uses_image = req.kind == "photo_clip" or (req.use_keyframe and req.reference_images)
            allowed = caps.image_to_video_ratios if uses_image else caps.text_to_video_ratios
            if req.aspect_ratio not in allowed:
                raise ApiError(422, "unsupported_ratio", f"{req.aspect_ratio} isn't available for this mode with {caps.display_name}.")
        if req.kind == "photo_clip":
            if not req.image_upload_id:
                raise ApiError(422, "image_required", "Choose a photo first.")
            up = self._upload(user_id, req.image_upload_id)
            if up["contains_real_person"] and not (up["likeness_consent"] and req.likeness_consent):
                raise ApiError(422, "likeness_consent_required", "Confirm you have permission to animate this person.")
        if req.reference_images:
            if not caps.supports_character_reference_images:
                raise ApiError(422, "unsupported_feature", "Reference images aren't supported by this provider.")
            for ref in req.reference_images:
                up = self._upload(user_id, ref.upload_id)
                if up["contains_real_person"] and not up["likeness_consent"]:
                    raise ApiError(422, "likeness_consent_required", "A reference image shows a real person without confirmed permission.")
        if req.kind == "avatar":
            if len(req.reference_images) != 1 or not req.likeness_consent:
                raise ApiError(422, "likeness_consent_required", "An avatar needs one selfie and your confirmation that it's you or you have permission.")
        if req.kind == "assemble":
            spec = req.assembly
            if spec is None:
                raise ApiError(422, "assembly_required", "Nothing to assemble.")
            ids = [c.job_id for c in spec.clips]
            rows = {r["id"]: r for r in self.db.all(
                f"SELECT id, kind, status, project_id, output_key FROM jobs WHERE user_id = ? AND id IN ({','.join('?' * len(ids))})", user_id, *ids)}
            for c in spec.clips:
                r = rows.get(c.job_id)
                if r is None or r["kind"] not in ("scene_clip", "photo_clip") or r["status"] != "complete" or not r["output_key"]:
                    raise ApiError(422, "clip_not_ready", "One of the approved scenes isn't available on the server. Regenerate it and try again.")
                if r["project_id"] != req.project_id:
                    raise ApiError(422, "clip_wrong_project", "A clip belongs to a different project.")
            if spec.music_track_id and spec.music_track_id not in MUSIC_TRACKS:
                raise ApiError(422, "unknown_music", "Unknown music track.")
            if spec.narration and spec.voice_id and spec.voice_id not in caps.voices:
                raise ApiError(422, "unknown_voice", "That voice isn't available.")
            texts += [n.text for n in spec.narration] + [c.text for c in spec.captions]
        verdict = self.moderation.check(*texts)
        if not verdict.allowed:
            raise ApiError(422, f"moderation_{verdict.category}", verdict.message or "This request isn't allowed.")

    def credits_for(self, req: JobRequest) -> tuple[int, int]:
        """(credits, seconds of output) for one request, using the provider's published pricing."""
        caps = self.provider.capabilities()
        if req.kind in ("scene_clip", "photo_clip"):
            credits = req.duration_sec * caps.credits_per_second
            if req.kind == "scene_clip" and req.use_keyframe and req.reference_images:
                credits += caps.keyframe_credits
            return credits, req.duration_sec
        if req.kind == "avatar":
            return caps.keyframe_credits, 0
        spec = req.assembly
        secs = sum(c.duration_sec for c in spec.clips) if spec else 0
        tts = 0
        if spec and spec.narration and caps.narration_credits_per_1000_chars > 0:
            tts = sum(max(1, math.ceil(len(n.text) / 1000 * caps.narration_credits_per_1000_chars)) for n in spec.narration if n.text.strip())
        return tts, secs

    def _period_usage(self, user_id: str) -> tuple[int, int]:
        start, _, _ = month_bounds(self.clock())
        used = self.db.one_required("SELECT COALESCE(SUM(COALESCE(credits_charged, 0)), 0) AS c FROM jobs WHERE user_id = ? AND status IN ('complete','failed','cancelled') AND created_at >= ?", user_id, start)["c"]
        reserved = self.db.one_required(f"SELECT COALESCE(SUM(credits_estimated), 0) AS c FROM jobs WHERE user_id = ? AND status IN {ACTIVE_STATUSES}", user_id)["c"]
        return int(used), int(reserved)

    def _limit(self, user_id: str) -> int:
        row = self.db.one("SELECT monthly_credit_limit FROM users WHERE id = ?", user_id)
        return row["monthly_credit_limit"] if row and row["monthly_credit_limit"] is not None else self.s.monthly_credit_limit

    def estimate(self, user_id: str, reqs: list[JobRequest]) -> Estimate:
        caps = self.provider.capabilities()
        for r in reqs:
            self._validate(user_id, r)
        credits = secs = 0
        for r in reqs:
            c, s = self.credits_for(r)
            credits += c; secs += s
        used, reserved = self._period_usage(user_id)
        remaining = max(0, self._limit(user_id) - used - reserved)
        w, h = (caps.resolutions.get(reqs[0].aspect_ratio) or [None, None])
        allowed = credits <= remaining
        reason = None if allowed else f"This needs {credits} credits but only {remaining} remain this month."
        if caps.is_demo:
            reason = "Server demo provider: sample clips, no credits used."
        return Estimate(credits=credits, usd=round(credits * caps.usd_per_credit, 2), duration_sec=secs, width=w, height=h,
                        credits_remaining=remaining, allowed=allowed, reason=reason)

    # ------------------------------------------------------------------ jobs

    def create_job(self, user_id: str, req: JobRequest) -> tuple[JobOut, bool]:
        """Idempotent: the same (user, idempotency_key) always maps to one job and one paid generation."""
        h = request_hash(req)
        existing = self.db.one("SELECT * FROM jobs WHERE user_id = ? AND idempotency_key = ?", user_id, req.idempotency_key)
        if existing is not None:
            if existing["request_hash"] != h:
                raise ApiError(409, "idempotency_conflict", "This request id was already used for a different request.")
            return self.job_out(existing), False
        self._validate(user_id, req)
        credits, _ = self.credits_for(req)
        now = self.clock()
        job_id = f"job_{uuid.uuid4().hex}"
        try:
            with self.db.transaction() as conn:
                # Re-check inside the write lock: concurrent requests can't both pass the quota check.
                dup = conn.execute("SELECT id FROM jobs WHERE user_id = ? AND idempotency_key = ?", (user_id, req.idempotency_key)).fetchone()
                if dup is None:
                    active = conn.execute(f"SELECT COUNT(*) FROM jobs WHERE user_id = ? AND status IN {ACTIVE_STATUSES}", (user_id,)).fetchone()[0]
                    if active >= self.s.max_active_jobs_per_user:
                        raise ApiError(429, "too_many_active_jobs", "You have several videos generating. New requests will send when one finishes.", retryable=True)
                    used, reserved = self._period_usage(user_id)
                    remaining = self._limit(user_id) - used - reserved
                    if credits > remaining:
                        raise ApiError(402, "quota_exceeded", f"Not enough credits this month ({max(0, remaining)} left, {credits} needed).")
                    conn.execute(
                        "INSERT INTO projects (user_id, id, title, created_at, updated_at) VALUES (?,?,?,?,?) "
                        "ON CONFLICT(user_id, id) DO UPDATE SET title = excluded.title, updated_at = excluded.updated_at, deleted_at = NULL",
                        (user_id, req.project_id, req.project_title, now, now))
                    conn.execute(
                        "INSERT INTO jobs (id, user_id, project_id, scene_id, kind, status, idempotency_key, request_hash, request_json, provider, "
                        "credits_estimated, is_sample, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        (job_id, user_id, req.project_id, req.scene_id, req.kind, "queued", req.idempotency_key, h,
                         req.model_dump_json(), self.provider.name, credits, int(self.provider.is_sample), now, now))
        except ApiError:
            raise
        row = self.db.one_required("SELECT * FROM jobs WHERE user_id = ? AND idempotency_key = ?", user_id, req.idempotency_key)
        return self.job_out(row), row["id"] == job_id

    def get_job(self, user_id: str, job_id: str) -> JobOut:
        row = self.db.one("SELECT * FROM jobs WHERE id = ? AND user_id = ?", job_id, user_id)
        if row is None:
            raise ApiError(404, "job_not_found", "Job not found.")
        return self.job_out(row)

    def job_out(self, row) -> JobOut:
        url = self.storage.signed_url(row["output_key"], self.s.signed_url_ttl_seconds) if row["status"] == "complete" and row["output_key"] else None
        return JobOut(
            id=row["id"], kind=row["kind"], status=row["status"],
            progress=row["progress"] if row["status"] == "generating" else (1.0 if row["status"] == "complete" else None),
            error_code=row["error_code"], error_message=row["error_message"], retryable=bool(row["retryable"]),
            output_url=url, output_width=row["output_width"], output_height=row["output_height"],
            output_duration_sec=row["output_duration"], is_sample=bool(row["is_sample"]),
            credits_estimated=row["credits_estimated"], credits_charged=row["credits_charged"],
            created_at=row["created_at"], updated_at=row["updated_at"],
        )

    def cancel_job(self, user_id: str, job_id: str) -> JobOut:
        row = self.db.one("SELECT * FROM jobs WHERE id = ? AND user_id = ?", job_id, user_id)
        if row is None:
            raise ApiError(404, "job_not_found", "Job not found.")
        if row["status"] in ACTIVE_STATUSES:
            if row["status"] == "queued" and not row["provider_task_id"]:
                # Nothing was sent to the provider yet: cancel immediately, nothing is charged.
                self.db.execute("UPDATE jobs SET status='cancelled', credits_charged=0, cancel_requested=1, updated_at=?, finished_at=? "
                                "WHERE id=? AND status='queued' AND provider_task_id IS NULL", self.clock(), self.clock(), job_id)
            else:
                self.db.update_job(job_id, cancel_requested=1, next_attempt_at=0, updated_at=self.clock())
        return self.get_job(user_id, job_id)

    # ------------------------------------------------------------------ account

    def usage(self, user_id: str) -> UsageOut:
        used, reserved = self._period_usage(user_id)
        _, _, end_iso = month_bounds(self.clock())
        return UsageOut(credits_limit=self._limit(user_id), credits_used=used, credits_reserved=reserved, period_end=end_iso,
                        retention_days_uploads=self.s.retention_upload_days, retention_days_outputs=self.s.retention_output_days)

    def delete_project(self, user_id: str, project_id: str) -> int:
        """Cancels active jobs, deletes all generated media for the project and tombstones the rows."""
        now = self.clock()
        jobs = self.db.all("SELECT * FROM jobs WHERE user_id = ? AND project_id = ?", user_id, project_id)
        upload_ids: set[str] = set()
        for j in jobs:
            req = json.loads(j["request_json"])
            if req.get("image_upload_id"):
                upload_ids.add(req["image_upload_id"])
            upload_ids.update(r["upload_id"] for r in req.get("reference_images", []))
            if j["status"] in ACTIVE_STATUSES:
                self.db.update_job(j["id"], cancel_requested=1, next_attempt_at=0, updated_at=now)
        removed = self.storage.delete_prefix(f"users/{user_id}/projects/{project_id}/")
        for uid in upload_ids:
            # Uploads are deleted unless another live project still references them (e.g. a character reference).
            still_used = self.db.one(
                "SELECT 1 FROM jobs WHERE user_id = ? AND project_id != ? AND request_json LIKE ? AND project_id NOT IN "
                "(SELECT id FROM projects WHERE user_id = ? AND deleted_at IS NOT NULL) LIMIT 1",
                user_id, project_id, f"%{uid}%", user_id)
            if still_used is None:
                up = self.db.one("SELECT storage_key FROM uploads WHERE id = ? AND user_id = ?", uid, user_id)
                if up:
                    self.storage.delete(up["storage_key"]); removed += 1
                    self.db.execute("UPDATE uploads SET deleted_at = ? WHERE id = ?", now, uid)
        self.db.execute("UPDATE jobs SET output_key = NULL, updated_at = ? WHERE user_id = ? AND project_id = ?", now, user_id, project_id)
        self.db.execute("UPDATE projects SET deleted_at = ? WHERE user_id = ? AND id = ?", now, user_id, project_id)
        return removed

    def report(self, user_id: str, req: ReportRequest) -> str:
        report_id = f"rep_{uuid.uuid4().hex}"
        self.db.execute("INSERT INTO reports (id, user_id, job_id, project_id, reason, details, created_at) VALUES (?,?,?,?,?,?,?)",
                        report_id, user_id, req.job_id, req.project_id, req.reason, req.details, self.clock())
        return report_id
