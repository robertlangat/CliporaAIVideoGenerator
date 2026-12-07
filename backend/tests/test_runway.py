"""Runway adapter + worker behaviour against a fake HTTP session (no network, no credits)."""
import base64
import json

import pytest
import requests

from clipora.providers import AmbiguousSubmitError, ImageInput, PermanentProviderError, ReferenceInput, TransientProviderError
from clipora.providers.runway import RunwayProvider
from clipora.schemas import JobRequest
from clipora.service import CliporaService
from clipora.storage import LocalStorage
from clipora.worker import Worker
from clipora.db import Database

from conftest import run_until_done


class Resp:
    def __init__(self, status=200, body=None, content=b""):
        self.status_code, self._body, self.content = status, body, content
        self.text = json.dumps(body) if body is not None else ""

    def json(self):
        return self._body

    def iter_content(self, _):
        yield self.content

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


class FakeSession:
    def __init__(self):
        self.calls = []
        self.post_responses = []
        self.tasks = {}
        self.downloads = {}

    def post(self, url, json=None, headers=None, timeout=None):
        self.calls.append(("POST", url, json, headers))
        r = self.post_responses.pop(0)
        if isinstance(r, Exception):
            raise r
        return r

    def get(self, url, headers=None, timeout=None, stream=False):
        self.calls.append(("GET", url, None, headers))
        if url in self.downloads:
            return Resp(200, content=self.downloads[url])
        task_id = url.rsplit("/", 1)[-1]
        states = self.tasks[task_id]
        return Resp(200, states.pop(0) if len(states) > 1 else states[0])

    def delete(self, url, headers=None, timeout=None):
        self.calls.append(("DELETE", url, None, headers))
        return Resp(204)


@pytest.fixture
def fake():
    return FakeSession()


@pytest.fixture
def runway(fake):
    return RunwayProvider("key_test", session=fake)


def test_text_to_video_request_matches_runway_api(runway, fake):
    fake.post_responses = [Resp(200, {"id": "task-1"})]
    assert runway.submit_text_to_video("A fox", "9:16", 5, 42) == "task-1"
    method, url, body, headers = fake.calls[0]
    assert url == "https://api.dev.runwayml.com/v1/text_to_video"
    assert body == {"model": "gen4.5", "promptText": "A fox", "ratio": "720:1280", "duration": 5, "seed": 42}
    assert headers["X-Runway-Version"] == "2024-11-06" and headers["Authorization"] == "Bearer key_test"
    with pytest.raises(PermanentProviderError):
        runway.submit_text_to_video("A fox", "1:1", 5, None)  # not supported by gen4.5 text-to-video


def test_image_to_video_and_references(runway, fake):
    fake.post_responses = [Resp(200, {"id": "t2"}), Resp(200, {"id": "t3"}), Resp(200, {"id": "t4"})]
    runway.submit_image_to_video("smile", ImageInput(b"\xff\xd8\xffdata"), "1:1", 4, None)
    body = fake.calls[0][2]
    assert body["ratio"] == "960:960" and body["promptImage"][0]["position"] == "first"
    assert body["promptImage"][0]["uri"] == "data:image/jpeg;base64," + base64.b64encode(b"\xff\xd8\xffdata").decode()
    runway.submit_text_to_image("@Kai waves", "9:16", [ReferenceInput(ImageInput(b"x"), "Kai")], 7)
    body = fake.calls[1][2]
    assert body["model"] == "gen4_image" and body["referenceImages"][0]["tag"] == "Kai" and body["ratio"] == "720:1280"
    runway.submit_speech("Hello there", "Maya")
    assert fake.calls[2][2]["voice"] == {"type": "runway-preset", "presetId": "Maya"}


@pytest.mark.parametrize("response,error", [
    (Resp(429, {"error": "rate"}), TransientProviderError),
    (Resp(503, {}), TransientProviderError),
    (Resp(500, {}), AmbiguousSubmitError),
    (Resp(400, {"error": "promptText too long"}), PermanentProviderError),
    (Resp(401, {}), PermanentProviderError),
    (requests.exceptions.ReadTimeout(), AmbiguousSubmitError),
    (requests.exceptions.ConnectTimeout(), TransientProviderError),
])
def test_submit_error_classification(runway, fake, response, error):
    fake.post_responses = [response]
    with pytest.raises(error):
        runway.submit_text_to_video("A fox", "16:9", 5, None)


def test_task_status_mapping(runway, fake):
    fake.tasks["t"] = [{"status": "THROTTLED"}, {"status": "RUNNING", "progress": 0.4},
                       {"status": "SUCCEEDED", "output": ["https://cdn/x.mp4"], "cost": {"credits": 60}}]
    assert runway.get_task("t").status == "pending"
    s = runway.get_task("t"); assert s.status == "running" and s.progress == 0.4
    s = runway.get_task("t"); assert s.status == "succeeded" and s.output_urls == ["https://cdn/x.mp4"] and s.cost_credits == 60


# ---------------------------------------------------------------- worker + Runway semantics

@pytest.fixture
def rw_env(settings, clock, fake):
    provider = RunwayProvider("key_test", session=fake)
    db = Database(settings.db_path)
    storage = LocalStorage(settings.local_storage_dir, settings.secret_key, settings.public_base_url)
    svc = CliporaService(settings, db, storage, provider, clock=clock)
    return svc, Worker(settings, db, storage, provider, clock=clock), db


def _scene(key):
    return JobRequest(idempotency_key=key, kind="scene_clip", project_id="p", scene_id="s", prompt="A fox", duration_sec=5)


def test_ambiguous_submit_is_never_retried_automatically(rw_env, clock, fake):
    svc, worker, db = rw_env
    user, _ = svc.device_auth("device-runway-01")
    fake.post_responses = [requests.exceptions.ReadTimeout()]
    job, _ = svc.create_job(user, _scene("amb-1"))
    out = run_until_done(worker, clock, svc, user, job.id)
    assert out.status == "failed" and out.error_code == "submit_ambiguous"
    assert sum(1 for c in fake.calls if c[0] == "POST") == 1  # exactly one paid submission attempt


def test_transient_submit_retries_then_succeeds(rw_env, clock, fake, tmp_path):
    svc, worker, db = rw_env
    user, _ = svc.device_auth("device-runway-02")
    mp4 = tmp_path / "out.mp4"
    import subprocess
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=s=720x1280:d=5:r=24", "-pix_fmt", "yuv420p", str(mp4)], check=True)
    fake.post_responses = [Resp(429, {}), Resp(200, {"id": "task-ok"})]
    fake.tasks["task-ok"] = [{"status": "RUNNING", "progress": 0.5},
                             {"status": "SUCCEEDED", "output": ["https://cdn/out.mp4"], "cost": {"credits": 60}}]
    fake.downloads["https://cdn/out.mp4"] = mp4.read_bytes()
    job, _ = svc.create_job(user, _scene("tr-1"))
    out = run_until_done(worker, clock, svc, user, job.id)
    assert out.status == "complete" and (out.output_width, out.output_height) == (720, 1280)
    assert out.credits_charged == 60
    assert svc.usage(user).credits_used == 60


def test_internal_failure_auto_retries_once_but_safety_does_not(rw_env, clock, fake):
    svc, worker, db = rw_env
    user, _ = svc.device_auth("device-runway-03")
    fake.post_responses = [Resp(200, {"id": "a1"}), Resp(200, {"id": "a2"})]
    fake.tasks["a1"] = [{"status": "FAILED", "failureCode": "INTERNAL.BAD_OUTPUT.CODE01"}]
    fake.tasks["a2"] = [{"status": "FAILED", "failureCode": "SAFETY.INPUT.TEXT", "failure": "blocked"}]
    job, _ = svc.create_job(user, _scene("sf-1"))
    out = run_until_done(worker, clock, svc, user, job.id)
    assert out.status == "failed" and not out.retryable and "safety" in out.error_message.lower()
    assert sum(1 for c in fake.calls if c[0] == "POST") == 2


def test_cancel_calls_provider_delete(rw_env, clock, fake):
    svc, worker, db = rw_env
    user, _ = svc.device_auth("device-runway-04")
    fake.post_responses = [Resp(200, {"id": "c1"})]
    fake.tasks["c1"] = [{"status": "RUNNING", "progress": 0.1}, {"status": "CANCELLED"}]
    job, _ = svc.create_job(user, _scene("cx-1"))
    worker.tick()
    svc.cancel_job(user, job.id)
    out = run_until_done(worker, clock, svc, user, job.id)
    assert out.status == "cancelled"
    assert any(c[0] == "DELETE" and c[1].endswith("/v1/tasks/c1") for c in fake.calls)
