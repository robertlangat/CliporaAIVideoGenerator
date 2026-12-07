"""Provider interface. Adding a provider = implementing VideoProvider and registering it in providers/__init__.py."""
from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import dataclass, field
from pathlib import Path
from typing import Literal

TaskStatus = Literal["pending", "running", "succeeded", "failed", "cancelled"]


class ProviderError(Exception):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code, self.message = code, message


class TransientProviderError(ProviderError):
    """The request definitely did not create a task (e.g. 429, connection refused). Safe to retry."""


class PermanentProviderError(ProviderError):
    """The provider rejected the request (validation, moderation, auth). Retrying won't help."""


class AmbiguousSubmitError(ProviderError):
    """We don't know whether a paid task was created (e.g. timeout after sending). Never auto-retried."""


@dataclass
class ImageInput:
    data: bytes
    mime: str = "image/jpeg"


@dataclass
class ReferenceInput:
    image: ImageInput
    tag: str


@dataclass
class TaskState:
    status: TaskStatus
    progress: float | None = None
    output_urls: list[str] = field(default_factory=list)
    failure_code: str | None = None
    failure_message: str | None = None
    cost_credits: int | None = None


@dataclass
class Capabilities:
    provider: str
    model: str
    display_name: str
    text_to_video_ratios: list[str]
    image_to_video_ratios: list[str]
    min_duration_sec: int
    max_duration_sec: int
    supports_seed: bool
    supports_image_first_frame: bool
    supports_character_reference_images: bool
    supports_cancel: bool
    reports_progress: bool
    supports_video_to_video: bool
    supports_narration: bool
    credits_per_second: int
    keyframe_credits: int
    narration_credits_per_1000_chars: float
    usd_per_credit: float
    max_prompt_chars: int
    resolutions: dict[str, list[int]]
    voices: list[str]
    is_demo: bool

    def public(self) -> dict:
        d = dict(self.__dict__)
        d.pop("voices", None)
        return d


class VideoProvider(ABC):
    name: str

    @abstractmethod
    def capabilities(self) -> Capabilities: ...

    @abstractmethod
    def submit_text_to_video(self, prompt: str, ratio: str, duration: int, seed: int | None) -> str: ...

    @abstractmethod
    def submit_image_to_video(self, prompt: str, image: ImageInput, ratio: str, duration: int, seed: int | None) -> str: ...

    @abstractmethod
    def submit_text_to_image(self, prompt: str, ratio: str, references: list[ReferenceInput], seed: int | None) -> str: ...

    @abstractmethod
    def submit_speech(self, text: str, voice: str) -> str: ...

    @abstractmethod
    def get_task(self, task_id: str) -> TaskState: ...

    @abstractmethod
    def cancel_task(self, task_id: str) -> None: ...

    @abstractmethod
    def download(self, url: str, dest: Path) -> Path: ...

    @property
    def is_sample(self) -> bool:
        return False
