"""Request/response models. Field names match the Android client's DTOs (snake_case)."""
from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field, field_validator

JobKind = Literal["scene_clip", "photo_clip", "assemble", "avatar"]
Ratio = Literal["9:16", "16:9", "1:1"]


class ApiError(Exception):
    """Raised by the service layer; rendered as {"error": {...}} with the given HTTP status."""

    def __init__(self, status: int, code: str, message: str, retryable: bool = False):
        super().__init__(message)
        self.status, self.code, self.message, self.retryable = status, code, message, retryable

    def body(self) -> dict:
        return {"error": {"code": self.code, "message": self.message, "retryable": self.retryable}}


class DeviceAuthRequest(BaseModel):
    device_id: str = Field(min_length=8, max_length=128)


class ReferenceImage(BaseModel):
    upload_id: str
    tag: str = Field(pattern=r"^[A-Za-z][A-Za-z0-9_]{2,15}$")


class CaptionCue(BaseModel):
    start_ms: int = Field(ge=0)
    end_ms: int = Field(ge=0)
    text: str = Field(max_length=200)


class AssemblyClip(BaseModel):
    job_id: str
    scene_id: str
    duration_sec: int = Field(ge=1, le=60)


class NarrationLine(BaseModel):
    scene_id: str
    text: str = Field(max_length=1000)


class AssemblySpec(BaseModel):
    clips: list[AssemblyClip] = Field(min_length=1, max_length=40)
    captions: list[CaptionCue] = Field(default_factory=list, max_length=400)
    caption_position: Literal["top", "middle", "bottom"] = "bottom"
    narration: list[NarrationLine] = Field(default_factory=list, max_length=40)
    voice_id: str | None = Field(default=None, max_length=40)
    music_track_id: str | None = Field(default=None, max_length=40)
    music_volume: float = Field(default=0.25, ge=0, le=1)
    narration_volume: float = Field(default=1.0, ge=0, le=1)
    duck_music: bool = True


class JobRequest(BaseModel):
    idempotency_key: str = Field(min_length=4, max_length=200)
    kind: JobKind
    project_id: str = Field(min_length=1, max_length=100)
    project_title: str = Field(default="", max_length=200)
    scene_id: str | None = Field(default=None, max_length=100)
    prompt: str = Field(default="", max_length=1000)
    duration_sec: int = 5
    aspect_ratio: Ratio = "9:16"
    seed: int | None = Field(default=None, ge=0, le=4294967295)
    image_upload_id: str | None = None
    reference_images: list[ReferenceImage] = Field(default_factory=list, max_length=3)
    use_keyframe: bool = False
    likeness_consent: bool = False
    style_id: str | None = Field(default=None, max_length=40)
    assembly: AssemblySpec | None = None

    @field_validator("prompt")
    @classmethod
    def strip_prompt(cls, v: str) -> str:
        return v.strip()


class EstimateRequest(BaseModel):
    jobs: list[JobRequest] = Field(min_length=1, max_length=40)


class Estimate(BaseModel):
    credits: int
    usd: float
    duration_sec: int
    width: int | None = None
    height: int | None = None
    credits_remaining: int
    allowed: bool
    reason: str | None = None


class JobOut(BaseModel):
    id: str
    kind: str
    status: str
    progress: float | None = None
    error_code: str | None = None
    error_message: str | None = None
    retryable: bool = False
    output_url: str | None = None
    output_width: int | None = None
    output_height: int | None = None
    output_duration_sec: float | None = None
    is_sample: bool = False
    credits_estimated: int = 0
    credits_charged: int | None = None
    created_at: float
    updated_at: float


class UploadOut(BaseModel):
    id: str
    width: int | None = None
    height: int | None = None
    size_bytes: int


class UsageOut(BaseModel):
    credits_limit: int
    credits_used: int
    credits_reserved: int
    period_end: str
    retention_days_uploads: int
    retention_days_outputs: int


class ReportRequest(BaseModel):
    job_id: str | None = None
    project_id: str | None = None
    reason: str = Field(min_length=2, max_length=80)
    details: str = Field(default="", max_length=2000)
