"""End-to-end through the real worker and FFmpeg with the demo provider (no network, no credentials)."""
from clipora import media
from clipora.schemas import AssemblySpec, JobRequest
from clipora.worker import Worker

from conftest import run_until_done


def scene(key, scene_id, prompt="A small fox climbs the lighthouse stairs", **kw):
    return JobRequest(idempotency_key=key, kind="scene_clip", project_id="story", project_title="Lighthouse",
                      scene_id=scene_id, prompt=prompt, duration_sec=kw.pop("duration_sec", 3), **kw)


def test_script_to_playable_mp4_with_regeneration(env, clock):
    svc, worker, db, storage, _ = env
    user, _ = svc.device_auth("device-e2e-0001")
    s1, _ = svc.create_job(user, scene("scene:story:s1:1", "s1"))
    s2, _ = svc.create_job(user, scene("scene:story:s2:1", "s2", prompt="Fireflies circle the tower"))
    s1 = run_until_done(worker, clock, svc, user, s1.id)
    s2 = run_until_done(worker, clock, svc, user, s2.id)
    assert s1.status == s2.status == "complete"
    assert (s1.output_width, s1.output_height) == (720, 1280) and abs(s1.output_duration_sec - 3) < 0.2
    assert s1.is_sample and s1.output_url.startswith("http://testserver/media/")

    # Regenerate scene 2 only (new attempt key). Scene 1's approved clip is untouched.
    s1_key_before = db.one("SELECT output_key FROM jobs WHERE id = ?", s1.id)["output_key"]
    s2b, created = svc.create_job(user, scene("scene:story:s2:2", "s2", prompt="Fireflies spell a word in the sky"))
    assert created
    s2b = run_until_done(worker, clock, svc, user, s2b.id)
    assert s2b.status == "complete"
    assert db.one("SELECT output_key FROM jobs WHERE id = ?", s1.id)["output_key"] == s1_key_before

    spec = AssemblySpec(
        clips=[{"job_id": s1.id, "scene_id": "s1", "duration_sec": 3}, {"job_id": s2b.id, "scene_id": "s2", "duration_sec": 3}],
        captions=[{"start_ms": 0, "end_ms": 2900, "text": "Every night, Pip kept the light burning."},
                  {"start_ms": 3000, "end_ms": 6000, "text": "Then the fireflies came."}],
        narration=[{"scene_id": "s1", "text": "Every night, Pip kept the light burning."},
                   {"scene_id": "s2", "text": "Then the fireflies came."}],
        voice_id="Maya", music_track_id="calm_pulse", music_volume=0.3, duck_music=True,
    )
    final, _ = svc.create_job(user, JobRequest(idempotency_key="assemble:story:1", kind="assemble", project_id="story", assembly=spec))
    final = run_until_done(worker, clock, svc, user, final.id)
    assert final.status == "complete", final.error_message
    key = db.one("SELECT output_key FROM jobs WHERE id = ?", final.id)["output_key"]
    info = media.probe(storage.path_for(key))
    assert (info.width, info.height) == (720, 1280)
    assert info.has_audio and abs(info.duration - 6.0) < 0.3
    assert final.is_sample  # demo output is watermarked and flagged


def test_photo_to_video_uses_uploaded_image(env, clock, photo_bytes):
    svc, worker, db, storage, _ = env
    user, _ = svc.device_auth("device-e2e-0002")
    up = svc.create_upload(user, photo_bytes, contains_real_person=True, likeness_consent=True)
    job, _ = svc.create_job(user, JobRequest(idempotency_key="photo:p:1", kind="photo_clip", project_id="p", prompt="gentle smile",
                                             image_upload_id=up.id, likeness_consent=True, aspect_ratio="1:1", duration_sec=2))
    job = run_until_done(worker, clock, svc, user, job.id)
    assert job.status == "complete" and (job.output_width, job.output_height) == (960, 960)


def test_worker_restart_resumes_in_flight_job(env, clock, settings):
    svc, worker, db, storage, provider = env
    user, _ = svc.device_auth("device-e2e-0003")
    job, _ = svc.create_job(user, scene("k-restart", "s1"))
    worker.tick(); clock.advance(2); worker.tick()
    row = db.one("SELECT status, provider_task_id FROM jobs WHERE id = ?", job.id)
    assert row["status"] == "generating" and row["provider_task_id"]
    # Simulate a crash: brand-new worker, same DB/provider. It must poll, not resubmit.
    fresh = Worker(settings, db, storage, provider, clock=clock)
    task_before = row["provider_task_id"]
    done = run_until_done(fresh, clock, svc, user, job.id)
    assert done.status == "complete"
    assert db.one("SELECT provider_task_id FROM jobs WHERE id = ?", job.id)["provider_task_id"] == task_before


def test_failure_keeps_job_record_and_allows_new_attempt(env, clock):
    svc, worker, *_ = env
    user, _ = svc.device_auth("device-e2e-0004")
    bad, _ = svc.create_job(user, scene("scene:x:s1:1", "s1", prompt="a storm #fail"))
    bad = run_until_done(worker, clock, svc, user, bad.id)
    assert bad.status == "failed" and bad.retryable and bad.error_message
    retry, created = svc.create_job(user, scene("scene:x:s1:2", "s1", prompt="a storm"))
    assert created and run_until_done(worker, clock, svc, user, retry.id).status == "complete"


def test_cancel_running_job(env, clock):
    svc, worker, *_ = env
    user, _ = svc.device_auth("device-e2e-0005")
    job, _ = svc.create_job(user, scene("k-cancel", "s1"))
    worker.tick(); clock.advance(2); worker.tick()
    svc.cancel_job(user, job.id)
    assert run_until_done(worker, clock, svc, user, job.id).status == "cancelled"


def test_character_keyframe_pipeline_and_avatar(env, clock, photo_bytes):
    svc, worker, db, *_ = env
    user, _ = svc.device_auth("device-e2e-0006")
    selfie = svc.create_upload(user, photo_bytes, contains_real_person=True, likeness_consent=True)
    avatar, _ = svc.create_job(user, JobRequest(idempotency_key="avatar:c1:1", kind="avatar", project_id="avatar-c1",
                                                prompt="@selfie as a 2D cartoon", aspect_ratio="1:1", likeness_consent=True,
                                                reference_images=[{"upload_id": selfie.id, "tag": "selfie"}]))
    avatar = run_until_done(worker, clock, svc, user, avatar.id)
    assert avatar.status == "complete" and "/image.png?" in avatar.output_url
    ref = svc.create_upload(user, photo_bytes, contains_real_person=False, likeness_consent=False)
    clip, _ = svc.create_job(user, scene("kf:1", "s1", prompt="@Kai waves from a rooftop", use_keyframe=True,
                                         reference_images=[{"upload_id": ref.id, "tag": "Kai"}]))
    clip = run_until_done(worker, clock, svc, user, clip.id)
    assert clip.status == "complete"
    state = db.one("SELECT stage, stage_state FROM jobs WHERE id = ?", clip.id)
    assert state["stage"] == "video" and "keyframe_key" in state["stage_state"]


def test_project_deletion_removes_media(env, clock):
    svc, worker, db, storage, _ = env
    user, _ = svc.device_auth("device-e2e-0007")
    job, _ = svc.create_job(user, scene("del:1", "s1", duration_sec=2))
    run_until_done(worker, clock, svc, user, job.id)
    key = db.one("SELECT output_key FROM jobs WHERE id = ?", job.id)["output_key"]
    assert storage.path_for(key).exists()
    assert svc.delete_project(user, "story") >= 1
    assert not storage.path_for(key).exists()
    assert svc.get_job(user, job.id).output_url is None
