# Architecture

## Layers

**Android**
- `:core` (pure Kotlin) – domain models, `StoryboardBuilder` (script → scenes), `StoryboardOps`
  (reorder/add/remove/edit rules), `CaptionBuilder` (timed cues, SRT), `CostEstimator`, `PromptComposer`,
  `ProviderCapabilities`, `StoryTemplates`, idempotency key helpers. Unit-tested on the JVM.
- `app/data` – Room (`projects`, `characters`, `jobs`, `uploads`), `SettingsStore`, `GenerationBackend`
  with two implementations: `ApiBackend` (Clipora server) and `DemoBackend` (on-device samples).
- `app/work` – `SubmitJobWorker` (upload + create job) and `JobSyncWorker` (poll, download, apply).
- `app/ui` – Compose screens; ViewModels only talk to repositories/coordinator, never to HTTP directly.

**Backend**
- `service.py` – all business rules (validation, moderation, pricing, quotas, idempotency, deletion).
- `api.py` – thin FastAPI layer (auth header, multipart, error envelope, signed media route).
- `worker.py` – job state machine; `media.py` – FFmpeg; `providers/` – `VideoProvider` interface,
  `RunwayProvider`, `DemoProvider`; `storage.py` – local or S3-compatible object storage.

## A generation, end to end

1. User taps **Generate** → `GenerationCoordinator` (under a mutex) returns the scene's active job if one
   exists; otherwise it freezes the request, assigns an idempotency key (`scene:<project>:<scene>:<attempt>`)
   and inserts a `jobs` row **before any network call** (primary key = key, insert-or-ignore).
2. WorkManager unique work `submit:<key>` (policy KEEP, network-constrained, exponential backoff) uploads
   any local images once (cached in `uploads`) and `POST /v1/jobs` with `Idempotency-Key`.
3. Server: `(user_id, idempotency_key)` is UNIQUE. A repeat with the same body returns the same job (200);
   a different body is a 409. Quota and the active-job cap are checked inside `BEGIN IMMEDIATE`, so
   concurrent requests can't both pass. Credits are *reserved* (estimate) while active and *charged* from
   the provider's reported cost when the job ends.
4. Worker claims the job with a lease, submits to the provider and stores `provider_task_id` immediately.
   - Transient errors (429/503/connection refused) → retried with backoff.
   - **Ambiguous** errors (timeout after sending, 5xx) → failed with `submit_ambiguous`, *never* resubmitted
     automatically, so a retry can't double-charge. The user can retry consciously (new attempt key).
   - Provider `INTERNAL.*` failures are resubmitted once; `SAFETY.*` failures are reported as non-retryable.
5. Worker polls, downloads the output (provider URLs expire in 24–48 h), stores it under
   `users/<u>/projects/<p>/jobs/<j>/`, probes real width/height/duration and completes the job.
6. `JobSyncWorker` on the phone polls, downloads the clip into app storage and applies it to the draft —
   only if this job is still the newest for that scene, so an old straggler can't overwrite a regeneration.

Restarts: the server worker resumes from the persisted `stage`/`provider_task_id`; the app re-enqueues
`submitting` intents and the poller on launch (`CliporaApp.resumeInFlightJobs`). Demo jobs encode their
creation time in the id, so they resume too.

## Scenes, approval and regeneration
Scene status: `DRAFT → GENERATING → READY → APPROVED` (or `FAILED`). Editing a READY scene's content
resets it to DRAFT; APPROVED scenes keep their clip until the user explicitly regenerates. Regenerating a
scene creates a new attempt for that scene only; all other scenes and their approved clips are untouched.
Assembly uses exactly the approved clips in storyboard order.

## Pipelines (server)
| Kind | Stages |
|---|---|
| `scene_clip` | `video` (text→video), or `keyframe` (text→image with character reference images, `@tag` prompts) → `video` (image→video from the keyframe) |
| `photo_clip` | `video` (image→video, the photo is the first frame) |
| `avatar` | `image` (text→image with the selfie as reference `@selfie`) |
| `assemble` | `narration` (one TTS task per scene line) → `assemble` (FFmpeg: scale/pad → concat → ASS captions → narration at scene offsets → looped music, side-chain ducked → H.264/AAC, faststart) |

## Progress
Runway reports `progress` 0–1, so the app shows a percentage while generating. Assembly has no reliable
progress, so the app shows an indeterminate "Assembling" state rather than a made-up number.
