import dataclasses
import subprocess
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from clipora.config import Settings  # noqa: E402
from clipora.db import Database  # noqa: E402
from clipora.providers.demo import DemoProvider  # noqa: E402
from clipora.service import CliporaService  # noqa: E402
from clipora.storage import LocalStorage  # noqa: E402
from clipora.worker import Worker  # noqa: E402


class Clock:
    def __init__(self, t: float = 1_800_000_000.0):
        self.t = t

    def __call__(self) -> float:
        return self.t

    def advance(self, s: float) -> None:
        self.t += s


class PricedDemoProvider(DemoProvider):
    """Demo rendering with Runway's real pricing, for quota tests."""

    @property
    def is_sample(self) -> bool:
        return False

    def capabilities(self):
        c = super().capabilities()
        return dataclasses.replace(c, credits_per_second=12, keyframe_credits=5, narration_credits_per_1000_chars=5.0,
                                   usd_per_credit=0.01, is_demo=False)


@pytest.fixture
def clock():
    return Clock()


@pytest.fixture
def settings(tmp_path):
    return Settings(db_path=tmp_path / "db" / "clipora.db", local_storage_dir=tmp_path / "media",
                    public_base_url="http://testserver", secret_key="t" * 40, worker_poll_seconds=0.0)


@pytest.fixture
def env(settings, clock, tmp_path):
    db = Database(settings.db_path)
    storage = LocalStorage(settings.local_storage_dir, settings.secret_key, settings.public_base_url)
    provider = DemoProvider(tmp_path / "spool", settings.assets_dir / "fonts", run_seconds=4, clock=clock)
    svc = CliporaService(settings, db, storage, provider, clock=clock)
    worker = Worker(settings, db, storage, provider, clock=clock)
    return svc, worker, db, storage, provider


@pytest.fixture
def priced_env(settings, clock, tmp_path):
    settings.monthly_credit_limit = 130
    db = Database(settings.db_path)
    storage = LocalStorage(settings.local_storage_dir, settings.secret_key, settings.public_base_url)
    provider = PricedDemoProvider(tmp_path / "spool", settings.assets_dir / "fonts", run_seconds=4, clock=clock)
    return CliporaService(settings, db, storage, provider, clock=clock), Worker(settings, db, storage, provider, clock=clock)


@pytest.fixture(scope="session")
def photo_bytes(tmp_path_factory) -> bytes:
    p = tmp_path_factory.mktemp("img") / "photo.png"
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=s=640x800", "-frames:v", "1", str(p)], check=True)
    return p.read_bytes()


def run_until_done(worker: Worker, clock: Clock, svc, user: str, job_id: str, max_steps: int = 80):
    for _ in range(max_steps):
        worker.tick()
        job = svc.get_job(user, job_id)
        if job.status in ("complete", "failed", "cancelled"):
            return job
        clock.advance(1.5)
    raise AssertionError(f"job {job_id} did not finish: {svc.get_job(user, job_id)}")
