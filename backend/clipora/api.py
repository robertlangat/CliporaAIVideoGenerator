"""FastAPI HTTP layer. Run: `uvicorn clipora.api:app --host 0.0.0.0 --port 8000`.

All business rules live in service.py; this module only handles HTTP concerns (auth header, multipart, errors).
"""
from __future__ import annotations

from pathlib import Path

from fastapi import Depends, FastAPI, File, Form, Header, Request, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.responses import FileResponse, JSONResponse

from .auth import verify_media_signature, verify_token
from .config import Settings
from .db import Database
from .providers import build_provider
from .schemas import (ApiError, DeviceAuthRequest, EstimateRequest, JobRequest, ReportRequest)
from .service import CliporaService
from .storage import LocalStorage, build_storage

MEDIA_TYPES = {".mp4": "video/mp4", ".png": "image/png", ".jpg": "image/jpeg", ".webp": "image/webp", ".audio": "audio/mpeg"}


def create_app(service: CliporaService | None = None) -> FastAPI:
    if service is None:
        settings = Settings.from_env()
        service = CliporaService(settings, Database(settings.db_path), build_storage(settings), build_provider(settings))
    svc = service
    app = FastAPI(title="Clipora API", version="0.9.0")
    app.state.service = svc

    @app.exception_handler(ApiError)
    async def api_error_handler(_: Request, exc: ApiError):
        return JSONResponse(exc.body(), status_code=exc.status)

    @app.exception_handler(RequestValidationError)
    async def validation_handler(_: Request, exc: RequestValidationError):
        first = exc.errors()[0] if exc.errors() else {}
        field = ".".join(str(p) for p in first.get("loc", [])[1:]) or "request"
        message = f"Invalid {field}: {first.get('msg', 'bad value')}"
        return JSONResponse(ApiError(422, "invalid_request", message).body(), status_code=422)

    def current_user(authorization: str | None = Header(default=None)) -> str:
        if not authorization or not authorization.lower().startswith("bearer "):
            raise ApiError(401, "missing_token", "Not signed in.")
        user_id = verify_token(svc.s.secret_key, authorization.split(" ", 1)[1].strip())
        svc.require_user(user_id)
        return user_id

    @app.get("/healthz")
    def health():
        return {"ok": True, "provider": svc.provider.name}

    @app.post("/v1/auth/device")
    def device_auth(body: DeviceAuthRequest):
        user_id, token = svc.device_auth(body.device_id)
        return {"user_id": user_id, "token": token}

    @app.get("/v1/capabilities")
    def capabilities(_: str = Depends(current_user)):
        return svc.provider.capabilities().public()

    @app.post("/v1/uploads")
    async def upload(
        file: UploadFile = File(...),
        contains_real_person: bool = Form(...),
        likeness_consent: bool = Form(False),
        user: str = Depends(current_user),
    ):
        data = await file.read(svc.s.upload_max_bytes + 1)
        return svc.create_upload(user, data, contains_real_person, likeness_consent)

    @app.post("/v1/estimate")
    def estimate(body: EstimateRequest, user: str = Depends(current_user)):
        return svc.estimate(user, body.jobs)

    @app.post("/v1/jobs")
    def create_job(body: JobRequest, user: str = Depends(current_user), idempotency_key: str | None = Header(default=None)):
        if idempotency_key is not None and idempotency_key != body.idempotency_key:
            raise ApiError(400, "idempotency_mismatch", "Idempotency-Key header must match the request body.")
        job, created = svc.create_job(user, body)
        return JSONResponse(job.model_dump(), status_code=201 if created else 200)

    @app.get("/v1/jobs/{job_id}")
    def get_job(job_id: str, user: str = Depends(current_user)):
        return svc.get_job(user, job_id)

    @app.post("/v1/jobs/{job_id}/cancel")
    def cancel_job(job_id: str, user: str = Depends(current_user)):
        return svc.cancel_job(user, job_id)

    @app.get("/v1/usage")
    def usage(user: str = Depends(current_user)):
        return svc.usage(user)

    @app.delete("/v1/projects/{project_id}")
    def delete_project(project_id: str, user: str = Depends(current_user)):
        return {"deleted_objects": svc.delete_project(user, project_id)}

    @app.post("/v1/reports")
    def report(body: ReportRequest, user: str = Depends(current_user)):
        return {"id": svc.report(user, body)}

    @app.get("/media/{key:path}")
    def media(key: str, exp: int, sig: str):
        """Serves LocalStorage objects behind expiring HMAC signatures (S3 uses presigned URLs instead)."""
        verify_media_signature(svc.s.secret_key, key, exp, sig)
        if not isinstance(svc.storage, LocalStorage):
            raise ApiError(404, "not_found", "Not found.")
        path = svc.storage.path_for(key)
        if not path.is_file():
            raise ApiError(404, "not_found", "This file has been deleted.")
        return FileResponse(path, media_type=MEDIA_TYPES.get(Path(key).suffix, "application/octet-stream"))

    return app


# `uvicorn clipora.api:app` builds the app on import so configuration errors fail fast at startup.
# Tests set CLIPORA_SKIP_APP_INIT=1 and call create_app(service) themselves.
import os  # noqa: E402

app = None if os.environ.get("CLIPORA_SKIP_APP_INIT") == "1" else create_app()
