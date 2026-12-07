import threading

import pytest

from clipora.auth import sign_media_path, verify_media_signature, verify_token
from clipora.schemas import ApiError, AssemblySpec, JobRequest, ReportRequest


def req(key="k1", **kw):
    base = dict(idempotency_key=f"idem-{key}", kind="scene_clip", project_id="p1", scene_id="s1", prompt="A fox lights a lantern", duration_sec=5)
    base.update(kw)
    return JobRequest(**base)


def test_device_auth_is_stable_and_tokens_verify(env):
    svc, *_ = env
    u1, t1 = svc.device_auth("device-abcdef01")
    u2, _ = svc.device_auth("device-abcdef01")
    assert u1 == u2
    assert verify_token(svc.s.secret_key, t1) == u1
    with pytest.raises(ApiError) as e:
        verify_token("other-secret" * 4, t1)
    assert e.value.status == 401


def test_same_idempotency_key_returns_same_job(env):
    svc, *_ = env
    user, _ = svc.device_auth("device-abcdef01")
    a, created_a = svc.create_job(user, req())
    b, created_b = svc.create_job(user, req())
    assert a.id == b.id and created_a and not created_b
    with pytest.raises(ApiError) as e:
        svc.create_job(user, req(prompt="something else"))
    assert e.value.status == 409


def test_concurrent_duplicate_requests_create_one_job(env):
    svc, _, db, *_ = env
    user, _ = svc.device_auth("device-abcdef01")
    ids, errors = [], []

    def go():
        try:
            ids.append(svc.create_job(user, req(key="double-tap"))[0].id)
        except Exception as e:  # pragma: no cover - surfaced below
            errors.append(e)

    threads = [threading.Thread(target=go) for _ in range(8)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    assert not errors and len(set(ids)) == 1
    assert db.one("SELECT COUNT(*) AS c FROM jobs")["c"] == 1


def test_quota_is_enforced_before_submitting_paid_jobs(priced_env):
    svc, worker = priced_env  # limit 130 credits, 12 credits/s
    user, _ = svc.device_auth("device-abcdef01")
    est = svc.estimate(user, [req(duration_sec=5)])
    assert est.credits == 60 and est.allowed and est.usd == 0.6 and (est.width, est.height) == (720, 1280)
    svc.create_job(user, req("a", duration_sec=5))
    svc.create_job(user, req("b", duration_sec=5))  # 120 reserved
    with pytest.raises(ApiError) as e:
        svc.create_job(user, req("c", duration_sec=2))
    assert e.value.status == 402
    assert not svc.estimate(user, [req("c", duration_sec=2)]).allowed


def test_cancelled_unsent_job_releases_reservation(priced_env):
    svc, _ = priced_env
    user, _ = svc.device_auth("device-abcdef01")
    a, _ = svc.create_job(user, req("a", duration_sec=10))
    assert svc.usage(user).credits_reserved == 120
    out = svc.cancel_job(user, a.id)
    assert out.status == "cancelled"
    u = svc.usage(user)
    assert u.credits_reserved == 0 and u.credits_used == 0


def test_active_job_limit(env):
    svc, *_ = env
    svc.s.max_active_jobs_per_user = 2
    user, _ = svc.device_auth("device-abcdef01")
    svc.create_job(user, req("a")); svc.create_job(user, req("b"))
    with pytest.raises(ApiError) as e:
        svc.create_job(user, req("c"))
    assert e.value.status == 429 and e.value.retryable


def test_ratio_and_duration_follow_provider_capabilities(env, photo_bytes):
    svc, *_ = env
    user, _ = svc.device_auth("device-abcdef01")
    with pytest.raises(ApiError) as e:
        svc.create_job(user, req(aspect_ratio="1:1"))
    assert e.value.code == "unsupported_ratio"
    with pytest.raises(ApiError) as e:
        svc.create_job(user, req("d", duration_sec=11))
    assert e.value.code == "unsupported_duration"
    up = svc.create_upload(user, photo_bytes, contains_real_person=False, likeness_consent=False)
    job, _ = svc.create_job(user, req("p", kind="photo_clip", image_upload_id=up.id, aspect_ratio="1:1", prompt=""))
    assert job.status == "queued"


def test_upload_validation_and_likeness_consent(env, photo_bytes):
    svc, *_ = env
    user, _ = svc.device_auth("device-abcdef01")
    with pytest.raises(ApiError) as e:
        svc.create_upload(user, b"GIF89a not allowed", False, False)
    assert e.value.status == 415
    with pytest.raises(ApiError) as e:
        svc.create_upload(user, photo_bytes, contains_real_person=True, likeness_consent=False)
    assert e.value.code == "likeness_consent_required"
    up = svc.create_upload(user, photo_bytes, contains_real_person=True, likeness_consent=True)
    assert (up.width, up.height) == (640, 800)
    with pytest.raises(ApiError) as e:  # job-level consent is also required
        svc.create_job(user, req("p", kind="photo_clip", image_upload_id=up.id, likeness_consent=False))
    assert e.value.code == "likeness_consent_required"
    other, _ = svc.device_auth("device-someone-else")
    with pytest.raises(ApiError) as e:  # uploads are private to their owner
        svc.create_job(other, req("p", kind="photo_clip", image_upload_id=up.id, likeness_consent=True))
    assert e.value.status == 404


@pytest.mark.parametrize("prompt", [
    "a nude portrait of a woman",
    "gory scene where a man is dismembered",
    "make a deepfake of a news anchor",
])
def test_moderation_blocks_before_any_paid_call(env, prompt):
    svc, *_ = env
    user, _ = svc.device_auth("device-abcdef01")
    with pytest.raises(ApiError) as e:
        svc.create_job(user, req(prompt=prompt))
    assert e.value.code.startswith("moderation_")


def test_moderation_allows_ordinary_prompts(env):
    svc, *_ = env
    user, _ = svc.device_auth("device-abcdef01")
    for i, p in enumerate(["Kids build a sandcastle at the beach", "A teen practices skateboarding in Essex",
                           "A knight raises a sword at dawn"]):
        svc.create_job(user, req(f"ok{i}", prompt=p))


def test_signed_media_urls_expire(settings):
    path = sign_media_path(settings.secret_key, "users/u/x.mp4", 60, now=1000)
    exp = int(path.split("exp=")[1].split("&")[0]); sig = path.split("sig=")[1]
    verify_media_signature(settings.secret_key, "users/u/x.mp4", exp, sig, now=1030)
    with pytest.raises(ApiError):
        verify_media_signature(settings.secret_key, "users/u/x.mp4", exp, sig, now=1100)
    with pytest.raises(ApiError):
        verify_media_signature(settings.secret_key, "users/u/other.mp4", exp, sig, now=1030)


def test_assembly_rejects_clips_that_are_not_ready(env):
    svc, *_ = env
    user, _ = svc.device_auth("device-abcdef01")
    clip, _ = svc.create_job(user, req())
    with pytest.raises(ApiError) as e:
        svc.create_job(user, JobRequest(idempotency_key="assemble-1", kind="assemble", project_id="p1",
                                        assembly=AssemblySpec(clips=[{"job_id": clip.id, "scene_id": "s1", "duration_sec": 5}])))
    assert e.value.code == "clip_not_ready"


def test_reports_are_stored(env):
    svc, _, db, *_ = env
    user, _ = svc.device_auth("device-abcdef01")
    svc.report(user, ReportRequest(job_id="job_x", project_id="p1", reason="Misleading or deceptive"))
    assert db.one("SELECT reason FROM reports")["reason"] == "Misleading or deceptive"
