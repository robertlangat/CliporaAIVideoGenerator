"""Demo provider: no AI, no credentials, no cost. Renders labelled SAMPLE media with FFmpeg.

Task state is derived from the task id (which encodes creation time and parameters) plus a small
on-disk spool for input images, so tasks survive worker restarts exactly like real provider tasks.
"""
from __future__ import annotations

import json
import time
import uuid
from pathlib import Path

from .. import media
from .runway import PRESET_VOICES
from .base import Capabilities, ImageInput, PermanentProviderError, ReferenceInput, TaskState, VideoProvider

RES = {"9:16": [720, 1280], "16:9": [1280, 720], "1:1": [960, 960]}
IMG_RES = {"9:16": [720, 1280], "16:9": [1280, 720], "1:1": [720, 720]}


class DemoProvider(VideoProvider):
    name = "demo"

    def __init__(self, spool_dir: Path, fonts_dir: Path, run_seconds: float = 6.0, clock=time.time):
        self.spool = Path(spool_dir)
        self.spool.mkdir(parents=True, exist_ok=True)
        self.fonts_dir, self.run_seconds, self.clock = fonts_dir, run_seconds, clock

    @property
    def is_sample(self) -> bool:
        return True

    def capabilities(self) -> Capabilities:
        return Capabilities(
            provider="demo", model="demo-sample", display_name="Demo provider (sample clips)",
            text_to_video_ratios=["9:16", "16:9"], image_to_video_ratios=["9:16", "16:9", "1:1"],
            min_duration_sec=2, max_duration_sec=10, supports_seed=True, supports_image_first_frame=True,
            supports_character_reference_images=True, supports_cancel=True, reports_progress=True,
            supports_video_to_video=False, supports_narration=True, credits_per_second=0, keyframe_credits=0,
            narration_credits_per_1000_chars=0.0, usd_per_credit=0.0, max_prompt_chars=1000,
            resolutions=RES, voices=list(PRESET_VOICES), is_demo=True,
        )

    def _new(self, spec: dict, image: ImageInput | None = None) -> str:
        if "#provider-reject" in spec.get("prompt", ""):
            raise PermanentProviderError("provider_rejected", "Simulated provider rejection")
        task_id = f"demo-{uuid.uuid4().hex[:12]}"
        spec["created"] = self.clock()
        (self.spool / f"{task_id}.json").write_text(json.dumps(spec))
        if image is not None:
            (self.spool / f"{task_id}.img").write_bytes(image.data)
        return task_id

    def submit_text_to_video(self, prompt, ratio, duration, seed):
        return self._new({"type": "video", "prompt": prompt, "ratio": ratio, "duration": duration})

    def submit_image_to_video(self, prompt, image, ratio, duration, seed):
        return self._new({"type": "video", "prompt": prompt, "ratio": ratio, "duration": duration, "image": True}, image)

    def submit_text_to_image(self, prompt, ratio, references: list[ReferenceInput], seed):
        img = references[0].image if references else None
        return self._new({"type": "image", "prompt": prompt, "ratio": ratio, "image": img is not None}, img)

    def submit_speech(self, text, voice):
        return self._new({"type": "speech", "prompt": text})

    def _spec(self, task_id: str) -> dict:
        p = self.spool / f"{task_id}.json"
        if not p.exists():
            raise PermanentProviderError("task_not_found", "Demo task not found")
        return json.loads(p.read_text())

    def get_task(self, task_id: str) -> TaskState:
        spec = self._spec(task_id)
        if spec.get("cancelled"):
            return TaskState("cancelled")
        elapsed = self.clock() - spec["created"]
        run_for = self.run_seconds if spec["type"] == "video" else self.run_seconds / 3
        if elapsed < 1:
            return TaskState("pending")
        if elapsed < 1 + run_for:
            return TaskState("running", progress=round(min(0.99, (elapsed - 1) / run_for), 2))
        if "#fail" in spec.get("prompt", ""):
            return TaskState("failed", failure_code="INTERNAL.DEMO", failure_message="Simulated failure (#fail in prompt)")
        return TaskState("succeeded", progress=1.0, output_urls=[f"demo://{task_id}"], cost_credits=0)

    def cancel_task(self, task_id: str) -> None:
        spec = self._spec(task_id)
        spec["cancelled"] = True
        (self.spool / f"{task_id}.json").write_text(json.dumps(spec))

    def download(self, url: str, dest: Path) -> Path:
        task_id = url.removeprefix("demo://")
        spec = self._spec(task_id)
        dest.parent.mkdir(parents=True, exist_ok=True)
        img = self.spool / f"{task_id}.img"
        if spec["type"] == "video":
            w, h = RES[spec["ratio"]]
            return media.render_demo_clip(dest, w, h, int(spec["duration"]), spec["prompt"] or "Clipora demo",
                                          self.fonts_dir, img if spec.get("image") else None)
        if spec["type"] == "image":
            w, h = IMG_RES[spec["ratio"]]
            return media.render_demo_image(dest, w, h, spec["prompt"], self.fonts_dir, img if spec.get("image") else None)
        return media.render_demo_speech(dest, spec["prompt"])
