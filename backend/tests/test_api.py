"""HTTP layer tests. Require FastAPI + httpx (pip install -r requirements-dev.txt); skipped otherwise."""
import os

import pytest

pytest.importorskip("fastapi")
pytest.importorskip("httpx")
os.environ["CLIPORA_SKIP_APP_INIT"] = "1"

from fastapi.testclient import TestClient  # noqa: E402

from clipora.api import create_app  # noqa: E402
from conftest import run_until_done  # noqa: E402


@pytest.fixture
def client(env):
    svc = env[0]
    return TestClient(create_app(svc)), env


def auth(client):
    token = client.post("/v1/auth/device", json={"device_id": "device-api-0001"}).json()["token"]
    return {"Authorization": f"Bearer {token}"}


def test_requires_auth(client):
    c, _ = client
    r = c.get("/v1/capabilities")
    assert r.status_code == 401 and r.json()["error"]["code"] == "missing_token"


def test_full_http_flow(client, clock, photo_bytes):
    c, (svc, worker, *_rest) = client
    h = auth(c)
    caps = c.get("/v1/capabilities", headers=h).json()
    assert caps["is_demo"] and "1:1" not in caps["text_to_video_ratios"]

    up = c.post("/v1/uploads", headers=h, files={"file": ("p.png", photo_bytes, "image/png")},
                data={"contains_real_person": "false", "likeness_consent": "false"})
    assert up.status_code == 200, up.text
    body = {"idempotency_key": "photo:p:1", "kind": "photo_clip", "project_id": "p", "prompt": "wave",
            "image_upload_id": up.json()["id"], "aspect_ratio": "9:16", "duration_sec": 2}
    est = c.post("/v1/estimate", headers=h, json={"jobs": [body]}).json()
    assert est["allowed"] and est["width"] == 720
    r1 = c.post("/v1/jobs", headers={**h, "Idempotency-Key": "photo:p:1"}, json=body)
    r2 = c.post("/v1/jobs", headers={**h, "Idempotency-Key": "photo:p:1"}, json=body)
    assert r1.status_code == 201 and r2.status_code == 200 and r1.json()["id"] == r2.json()["id"]
    mismatch = c.post("/v1/jobs", headers={**h, "Idempotency-Key": "other"}, json=body)
    assert mismatch.status_code == 400

    user = svc.db.one("SELECT id FROM users").__getitem__("id")
    run_until_done(worker, clock, svc, user, r1.json()["id"])
    job = c.get(f"/v1/jobs/{r1.json()['id']}", headers=h).json()
    assert job["status"] == "complete"
    path = job["output_url"].replace("http://testserver", "")
    video = c.get(path)
    assert video.status_code == 200 and video.headers["content-type"] == "video/mp4" and len(video.content) > 1000
    tampered = c.get(path.replace("sig=", "sig=0"))
    assert tampered.status_code == 403

    assert c.get("/v1/usage", headers=h).json()["retention_days_outputs"] == 30
    assert c.delete("/v1/projects/p", headers=h).status_code == 200
    assert c.get(path).status_code == 404
    assert c.post("/v1/reports", headers=h, json={"reason": "Other", "project_id": "p"}).status_code == 200
