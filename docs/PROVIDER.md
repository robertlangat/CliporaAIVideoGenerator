# Video provider: Runway API

Verified against Runway's official developer documentation (docs.dev.runwayml.com — API reference and
pricing pages) in December 2026. Re-check these values when upgrading models; they are encoded in
`backend/clipora/providers/runway.py` and mirrored in `android/core/.../Capabilities.kt`.

| Item | Value used |
|---|---|
| Base URL / auth | `https://api.dev.runwayml.com`, `Authorization: Bearer $RUNWAYML_API_SECRET`, `X-Runway-Version: 2024-11-06` (configurable) |
| Video model | `gen4.5` for both `POST /v1/text_to_video` and `POST /v1/image_to_video` |
| Duration | integer 2–10 s per clip |
| Ratios | text→video `1280:720`, `720:1280`; image→video also `960:960` (1:1) and others |
| Prompt | ≤ 1000 UTF-16 code units |
| Seed | 0–4294967295 |
| Image input | HTTPS URL, `runway://` upload, or data URI (≤ 5,242,880 chars); `position: "first"`. Clipora re-encodes to JPEG ≤ 1920 px and sends a data URI. |
| Character keyframes / avatars | `POST /v1/text_to_image`, model `gen4_image`, `referenceImages` ≤ 3, tag 3–16 chars `[A-Za-z][A-Za-z0-9_]*` |
| Narration | `POST /v1/text_to_speech`, model `eleven_multilingual_v2`, ≤ 1000 chars, `voice: {type: "runway-preset", presetId}` |
| Tasks | `GET /v1/tasks/{id}`: `PENDING`/`THROTTLED`/`RUNNING`/`SUCCEEDED`/`FAILED`/`CANCELLED`, `progress` 0–1, `output[]` URLs expire in 24–48 h, `failureCode`, `cost.credits` |
| Cancel | `DELETE /v1/tasks/{id}` cancels pending/throttled/running tasks |
| Pricing | $0.01 per credit; `gen4.5` 12 credits/s (5 s clip = 60 credits = $0.60); `gen4_image` 720p 5 credits; narration estimated at 5 credits / 1000 chars (min 1 per task) — the stored charge is Runway's reported `cost.credits` |
| Rate limits | per usage tier; throttled tasks are queued, not rejected |

Not wired yet (capability flag `supports_video_to_video = false`): video-to-video restyling. Runway offers
it (Aleph models); add it as a new job kind once the core flows are proven in production.

## Adding another provider
Implement `VideoProvider` (`submit_*`, `get_task`, `cancel_task`, `download`, `capabilities`), classify
errors as `TransientProviderError` (definitely not created), `AmbiguousSubmitError` (might be created) or
`PermanentProviderError`, and register it in `providers/__init__.py`. The app adapts automatically through
`GET /v1/capabilities`.
