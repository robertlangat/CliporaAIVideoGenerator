"""Runway API adapter (https://docs.dev.runwayml.com).

Verified against Runway's API reference and pricing pages (Dec 2026):
- POST /v1/text_to_video and /v1/image_to_video with model "gen4.5": promptText <= 1000 UTF-16 units,
  duration 2-10 s, seed 0..4294967295. Text-to-video ratios 1280:720 / 720:1280 only; image-to-video also
  960:960 (1:1). promptImage accepts HTTPS URL, runway:// upload URI or data URI (<= 5,242,880 chars),
  position "first".
- POST /v1/text_to_image with "gen4_image": referenceImages (max 3, tag 3-16 chars [A-Za-z][A-Za-z0-9_]*).
- POST /v1/text_to_speech with "eleven_multilingual_v2": promptText <= 1000, voice {type: runway-preset, presetId}.
- GET /v1/tasks/{id}: status PENDING|THROTTLED|RUNNING|SUCCEEDED|FAILED|CANCELLED, progress 0-1,
  output[] URLs that expire in 24-48 h, failureCode/failure, cost.credits.
- DELETE /v1/tasks/{id}: cancels running/pending/throttled tasks (deletes finished ones).
- Pricing: $0.01 per credit; gen4.5 = 12 credits/s; gen4_image 720p = 5 credits.
- Header X-Runway-Version is required (default 2024-11-06, configurable).
"""
from __future__ import annotations

import base64
from pathlib import Path
from typing import Any

import requests

from .base import (AmbiguousSubmitError, Capabilities, ImageInput, PermanentProviderError, ReferenceInput,
                   TaskState, TransientProviderError, VideoProvider)

VIDEO_RATIOS = {"9:16": "720:1280", "16:9": "1280:720", "1:1": "960:960"}
T2V_RATIOS = ["9:16", "16:9"]
I2V_RATIOS = ["9:16", "16:9", "1:1"]
IMAGE_RATIOS = {"9:16": "720:1280", "16:9": "1280:720", "1:1": "720:720"}
PRESET_VOICES = ["Maya", "Arjun", "Serene", "Bernard", "Billy", "Mark", "Clint", "Mabel", "Chad", "Leslie",
                 "Eleanor", "Elias", "Elliot", "Brodie", "Sandra", "Kirk", "Kylie", "Lara", "Lisa", "Malachi",
                 "Marlene", "Martin", "Miriam", "Paula", "Pip", "Rusty", "Maggie", "Jack", "Katie", "Noah",
                 "James", "Rina", "Ella", "Mariah", "Frank", "Claudia"]
MAX_DATA_URI = 5_242_880

STATUS_MAP: dict[str, Any] = {"PENDING": "pending", "THROTTLED": "pending", "RUNNING": "running",
              "SUCCEEDED": "succeeded", "FAILED": "failed", "CANCELLED": "cancelled"}


class RunwayProvider(VideoProvider):
    name = "runway"

    def __init__(self, api_secret: str, base_url: str = "https://api.dev.runwayml.com", api_version: str = "2024-11-06",
                 video_model: str = "gen4.5", image_model: str = "gen4_image", tts_model: str = "eleven_multilingual_v2",
                 session: requests.Session | None = None, timeout: tuple[float, float] = (10, 60)):
        self.base = base_url.rstrip("/")
        self.video_model, self.image_model, self.tts_model = video_model, image_model, tts_model
        self.timeout = timeout
        self.http = session or requests.Session()
        self.headers = {"Authorization": f"Bearer {api_secret}", "X-Runway-Version": api_version, "Content-Type": "application/json"}

    def capabilities(self) -> Capabilities:
        return Capabilities(
            provider="runway", model=self.video_model, display_name="Runway Gen-4.5",
            text_to_video_ratios=T2V_RATIOS, image_to_video_ratios=I2V_RATIOS,
            min_duration_sec=2, max_duration_sec=10, supports_seed=True, supports_image_first_frame=True,
            supports_character_reference_images=True, supports_cancel=True, reports_progress=True,
            supports_video_to_video=False,  # Runway offers it; Clipora will wire it after core flows are stable.
            supports_narration=True, credits_per_second=12, keyframe_credits=5, narration_credits_per_1000_chars=5.0,
            usd_per_credit=0.01, max_prompt_chars=1000,
            resolutions={k: [int(x) for x in v.split(":")] for k, v in VIDEO_RATIOS.items()},
            voices=PRESET_VOICES, is_demo=False,
        )

    # ------------------------------------------------------------------ submit

    def _post(self, path: str, body: dict) -> str:
        try:
            r = self.http.post(f"{self.base}{path}", json=body, headers=self.headers, timeout=self.timeout)
        except requests.exceptions.ConnectionError as e:
            # ConnectTimeout is a ConnectionError subclass: the request never reached Runway.
            if isinstance(e, requests.exceptions.ConnectTimeout) or "Connection refused" in str(e) or "Name or service" in str(e):
                raise TransientProviderError("provider_unreachable", "Video provider unreachable")
            raise AmbiguousSubmitError("submit_ambiguous", "Connection dropped while submitting")
        except requests.exceptions.Timeout:
            raise AmbiguousSubmitError("submit_ambiguous", "Timed out waiting for the provider to accept the request")
        if r.status_code in (429, 503):
            raise TransientProviderError("provider_busy", "Video provider is busy")
        if r.status_code >= 500:
            raise AmbiguousSubmitError("submit_ambiguous", f"Provider error {r.status_code}")
        if r.status_code in (401, 403):
            raise PermanentProviderError("provider_auth", "Provider credentials were rejected (check RUNWAYML_API_SECRET)")
        if r.status_code >= 400:
            raise PermanentProviderError("provider_rejected", _error_text(r))
        task_id = (r.json() or {}).get("id")
        if not task_id:
            raise AmbiguousSubmitError("submit_ambiguous", "Provider response had no task id")
        return task_id

    @staticmethod
    def _data_uri(image: ImageInput) -> str:
        uri = f"data:{image.mime};base64,{base64.b64encode(image.data).decode()}"
        if len(uri) > MAX_DATA_URI:
            raise PermanentProviderError("image_too_large", "Image too large for the provider after compression")
        return uri

    def submit_text_to_video(self, prompt: str, ratio: str, duration: int, seed: int | None) -> str:
        if ratio not in T2V_RATIOS:
            raise PermanentProviderError("unsupported_ratio", f"{ratio} isn't supported for text to video")
        body: dict[str, Any] = {"model": self.video_model, "promptText": prompt, "ratio": VIDEO_RATIOS[ratio], "duration": duration}
        if seed is not None:
            body["seed"] = seed
        return self._post("/v1/text_to_video", body)

    def submit_image_to_video(self, prompt: str, image: ImageInput, ratio: str, duration: int, seed: int | None) -> str:
        body: dict[str, Any] = {"model": self.video_model, "promptText": prompt or "subtle natural motion", "ratio": VIDEO_RATIOS[ratio],
                "duration": duration, "promptImage": [{"uri": self._data_uri(image), "position": "first"}]}
        if seed is not None:
            body["seed"] = seed
        return self._post("/v1/image_to_video", body)

    def submit_text_to_image(self, prompt: str, ratio: str, references: list[ReferenceInput], seed: int | None) -> str:
        body: dict[str, Any] = {"model": self.image_model, "promptText": prompt, "ratio": IMAGE_RATIOS[ratio]}
        if references:
            body["referenceImages"] = [{"uri": self._data_uri(r.image), "tag": r.tag} for r in references[:3]]
        if seed is not None:
            body["seed"] = seed
        return self._post("/v1/text_to_image", body)

    def submit_speech(self, text: str, voice: str) -> str:
        preset = voice if voice in PRESET_VOICES else "Maya"
        return self._post("/v1/text_to_speech", {"model": self.tts_model, "promptText": text[:1000],
                                                 "voice": {"type": "runway-preset", "presetId": preset}})

    # ------------------------------------------------------------------ tasks

    def get_task(self, task_id: str) -> TaskState:
        try:
            r = self.http.get(f"{self.base}/v1/tasks/{task_id}", headers=self.headers, timeout=self.timeout)
        except requests.exceptions.RequestException:
            raise TransientProviderError("provider_unreachable", "Couldn't reach provider")
        if r.status_code == 404:
            raise PermanentProviderError("task_not_found", "Provider task not found")
        if r.status_code == 429 or r.status_code >= 500:
            raise TransientProviderError("provider_busy", f"Provider returned {r.status_code}")
        if r.status_code >= 400:
            raise PermanentProviderError("provider_rejected", _error_text(r))
        d = r.json()
        cost = (d.get("cost") or {}).get("credits")
        return TaskState(
            status=STATUS_MAP.get(d.get("status", ""), "pending"),  # type: ignore[arg-type]
            progress=float(d["progress"]) if isinstance(d.get("progress"), (int, float)) else None,
            output_urls=list(d.get("output") or []),
            failure_code=d.get("failureCode"),
            failure_message=d.get("failure"),
            cost_credits=int(cost) if isinstance(cost, (int, float)) else None,
        )

    def cancel_task(self, task_id: str) -> None:
        try:
            r = self.http.delete(f"{self.base}/v1/tasks/{task_id}", headers=self.headers, timeout=self.timeout)
        except requests.exceptions.RequestException:
            raise TransientProviderError("provider_unreachable", "Couldn't reach provider")
        if r.status_code >= 500 or r.status_code == 429:
            raise TransientProviderError("provider_busy", f"Provider returned {r.status_code}")

    def download(self, url: str, dest: Path) -> Path:
        dest.parent.mkdir(parents=True, exist_ok=True)
        tmp = dest.with_suffix(dest.suffix + ".part")
        try:
            with self.http.get(url, stream=True, timeout=(10, 300)) as r:
                if r.status_code >= 400:
                    raise TransientProviderError("download_failed", f"Output download failed ({r.status_code})")
                with open(tmp, "wb") as f:
                    for chunk in r.iter_content(1 << 20):
                        f.write(chunk)
        except requests.exceptions.RequestException:
            tmp.unlink(missing_ok=True)
            raise TransientProviderError("download_failed", "Output download interrupted")
        tmp.replace(dest)
        return dest


def _error_text(r: requests.Response) -> str:
    try:
        d = r.json()
        return str(d.get("error") or d.get("message") or d)[:300]
    except ValueError:
        return r.text[:300]


def user_message_for_failure(code: str | None, fallback: str | None) -> tuple[str, bool]:
    """Maps Runway failure codes to (user message, retryable)."""
    code = code or ""
    if code.startswith("SAFETY"):
        return ("The provider's safety system declined this scene. Rephrase the description and try again.", False)
    if code.startswith("ASSET"):
        return ("The provider couldn't use the input image. Try a different photo.", False)
    if code.startswith("INTERNAL"):
        return ("The provider had a temporary problem. Retrying usually works.", True)
    return (fallback or "Generation failed at the provider.", True)
