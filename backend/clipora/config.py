"""Runtime configuration, read from environment variables (see backend/.env.example)."""
from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path


def _opt(name: str) -> str | None:
    value = os.environ.get(name)
    return value if value else None


def _env(name: str, default: str) -> str:
    return _opt(name) or default


def _int(name: str, default: int) -> int:
    return int(_env(name, str(default)))


@dataclass
class Settings:
    env: str = "dev"
    secret_key: str = "dev-insecure-secret-change-me"
    db_path: Path = Path("data/clipora.db")
    public_base_url: str = "http://localhost:8000"

    storage_backend: str = "local"  # local | s3
    local_storage_dir: Path = Path("data/media")
    s3_bucket: str | None = None
    s3_endpoint_url: str | None = None
    s3_region: str | None = None

    provider: str = "demo"  # demo | runway
    runway_api_secret: str | None = None
    runway_api_base: str = "https://api.dev.runwayml.com"
    runway_api_version: str = "2024-11-06"
    runway_video_model: str = "gen4.5"
    runway_image_model: str = "gen4_image"
    runway_tts_model: str = "eleven_multilingual_v2"

    monthly_credit_limit: int = 1200  # 1,200 Runway credits = US$12 at $0.01/credit
    max_active_jobs_per_user: int = 6
    upload_max_bytes: int = 20 * 1024 * 1024
    upload_min_side: int = 256
    upload_max_side: int = 8000
    retention_upload_days: int = 7
    retention_output_days: int = 30
    signed_url_ttl_seconds: int = 900
    token_ttl_days: int = 90
    worker_poll_seconds: float = 3.0
    job_timeout_minutes: int = 30
    assets_dir: Path = field(default_factory=lambda: Path(__file__).parent / "assets")

    @classmethod
    def from_env(cls) -> "Settings":
        s = cls(
            env=_env("CLIPORA_ENV", "dev"),
            secret_key=_env("CLIPORA_SECRET_KEY", cls.secret_key),
            db_path=Path(_env("CLIPORA_DB_PATH", "data/clipora.db")),
            public_base_url=_env("CLIPORA_PUBLIC_BASE_URL", "http://localhost:8000").rstrip("/"),
            storage_backend=_env("CLIPORA_STORAGE", "local"),
            local_storage_dir=Path(_env("CLIPORA_LOCAL_STORAGE_DIR", "data/media")),
            s3_bucket=_opt("CLIPORA_S3_BUCKET"),
            s3_endpoint_url=_opt("CLIPORA_S3_ENDPOINT_URL"),
            s3_region=_opt("CLIPORA_S3_REGION"),
            provider=_env("CLIPORA_PROVIDER", "demo"),
            runway_api_secret=_opt("RUNWAYML_API_SECRET"),
            runway_api_base=_env("RUNWAY_API_BASE", cls.runway_api_base).rstrip("/"),
            runway_api_version=_env("RUNWAY_API_VERSION", cls.runway_api_version),
            runway_video_model=_env("RUNWAY_VIDEO_MODEL", cls.runway_video_model),
            runway_image_model=_env("RUNWAY_IMAGE_MODEL", cls.runway_image_model),
            runway_tts_model=_env("RUNWAY_TTS_MODEL", cls.runway_tts_model),
            monthly_credit_limit=_int("CLIPORA_MONTHLY_CREDIT_LIMIT", 1200),
            max_active_jobs_per_user=_int("CLIPORA_MAX_ACTIVE_JOBS_PER_USER", 6),
            upload_max_bytes=_int("CLIPORA_UPLOAD_MAX_BYTES", 20 * 1024 * 1024),
            retention_upload_days=_int("CLIPORA_RETENTION_UPLOAD_DAYS", 7),
            retention_output_days=_int("CLIPORA_RETENTION_OUTPUT_DAYS", 30),
            signed_url_ttl_seconds=_int("CLIPORA_SIGNED_URL_TTL_SECONDS", 900),
            worker_poll_seconds=float(_env("CLIPORA_WORKER_POLL_SECONDS", "3")),
            job_timeout_minutes=_int("CLIPORA_JOB_TIMEOUT_MINUTES", 30),
        )
        s.validate()
        return s

    def validate(self) -> None:
        if self.env == "prod":
            if self.secret_key == Settings.secret_key or len(self.secret_key) < 32:
                raise RuntimeError("CLIPORA_SECRET_KEY must be set to a random value of 32+ characters in prod")
            if not self.public_base_url.startswith("https://"):
                raise RuntimeError("CLIPORA_PUBLIC_BASE_URL must be https in prod")
        if self.provider == "runway" and not self.runway_api_secret:
            raise RuntimeError("CLIPORA_PROVIDER=runway requires RUNWAYML_API_SECRET")
        if self.storage_backend == "s3" and not self.s3_bucket:
            raise RuntimeError("CLIPORA_STORAGE=s3 requires CLIPORA_S3_BUCKET")
