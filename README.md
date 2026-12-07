# Clipora – AI Video Generator

Clipora turns prompts, scripts and photos into short animated videos for Shorts, TikTok, Reels, faceless
series, cartoon stories and animated explainers — no camera or drawing skills needed.

```
android/   Kotlin + Jetpack Compose app (Material 3, Room, Media3, WorkManager)
ios/       Native SwiftUI app (iOS 17+), same features and backend — see docs/IOS.md
  core/    Pure-Kotlin domain module: storyboard builder, captions, pricing, prompts, templates
  app/     Android UI, local drafts, background sync, export/share, on-device demo mode
backend/   FastAPI API + background worker (FFmpeg assembly), provider adapters (Runway, Demo)
docs/      Architecture, provider notes, retention policy, release guide
tools/     verify_core.sh – compile/test :core without Gradle or network
```

## What it does

| Flow | How |
|---|---|
| **Text to Video** | Type an idea or paste a script → editable storyboard (scene description, characters, background, camera move, narration, estimated duration) → edit / reorder / add / remove → generate scenes individually → approve the good ones, regenerate the rest → assemble. |
| **Photo to Video** | Android system photo picker → "does this show a real person?" + permission checkbox → describe motion or pick a preset (subtle portrait, cinematic pan, cartoon, anime‑inspired, vintage, retro) → your photo is the opening frame. Only the formats the provider supports for image‑to‑video are offered. |
| **Faceless series & recurring characters** | Save characters (description, outfit, style, seed, reference image). Characters named in a script are attached to scenes automatically; their description and seed are reused every scene. With a reference image, a scene can generate a consistent **keyframe** first (Runway `gen4_image` reference images) and animate from it. Regenerate any single scene if a character drifts. |
| **Cartoons, anime-inspired, explainers** | Original style presets (Toon Pop, Clay Lab, Ink Rush, Clarity, Silver Screen, Paper Tale) and storyboard templates (short story, comedy sketch, tutorial, mini lesson, product explainer, faceless episode). **Selfie → cartoon avatar** saves a reusable character (consent required). |
| **Finish** | Edit captions, pick a narration voice, background music (bundled, original), volumes and ducking; preview music and narration text; assemble; preview the real MP4 with audio; save to the gallery or share. Real resolution/duration are read from the file. |

Defaults to **9:16**; 16:9 everywhere and 1:1 where the provider supports it (Runway gen4.5: image-to-video only).

## Quick start (no credentials needed)

### 1. App only, on-device demo
Open `android/` in Android Studio (Ladybug or newer, JDK 17) and run the `app` configuration. Fresh installs
start in **Demo mode**: jobs are simulated and every result is a bundled clip stamped **SAMPLE OUTPUT**.
Put `#fail` in a prompt to rehearse failure recovery.

### 2. App + backend, server demo provider
```bash
cd backend
cp .env.example .env              # CLIPORA_PROVIDER=demo by default
pip install -r requirements-dev.txt
# needs ffmpeg on PATH (apt install ffmpeg / brew install ffmpeg)
uvicorn clipora.api:app --host 0.0.0.0 --port 8000 &   # API
python -m clipora.worker                                 # worker (separate terminal)
```
In the app: Settings → turn off Demo mode → server URL `http://10.0.2.2:8000` (emulator) → Test connection.
The server demo provider renders labelled sample clips with FFmpeg, so the full pipeline (uploads, jobs,
narration stand-in, captions, music, assembly, signed downloads) runs without any paid API.

Or with Docker: `cd backend && cp .env.example .env && docker compose up --build`.

### 3. Real generation (Runway)
Set in `backend/.env`:
```
CLIPORA_PROVIDER=runway
RUNWAYML_API_SECRET=<your Runway API secret>
CLIPORA_PUBLIC_BASE_URL=<URL the phone can reach, https in prod>
CLIPORA_SECRET_KEY=<64 random chars>
```
Pricing used for estimates and quotas comes from Runway's published rates (see `docs/PROVIDER.md`).
Each user gets `CLIPORA_MONTHLY_CREDIT_LIMIT` credits per month (default 1,200 ≈ US$12); the app shows
duration, resolution, credits and US$ before every paid generation.

## Environment variables
All variables are documented in [`backend/.env.example`](backend/.env.example). API keys live only on the
server; the app never sees them.

## Tests & builds

| What | Command |
|---|---|
| Backend tests (36 + API tests when FastAPI installed) | `cd backend && python -m pytest -rs` |
| Kotlin core tests | `cd android && ./gradlew :core:test` (or `tools/verify_core.sh` without Gradle/network) |
| App unit tests | `cd android && ./gradlew :app:testDebugUnitTest` |
| **Debug APK** | `cd android && ./gradlew :app:assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk` |
| **Signed App Bundle** | see [`docs/RELEASE.md`](docs/RELEASE.md) → `./gradlew :app:bundleRelease` |
| **iOS app on your iPhone** | open `ios/Clipora.xcodeproj` in Xcode 16+ and follow [`docs/IOS.md`](docs/IOS.md) |
| iOS unit tests | `xcodebuild test -project ios/Clipora.xcodeproj -scheme Clipora -destination 'platform=iOS Simulator,name=iPhone 16'` |

CI runs the backend suite, builds the debug APK (`ci.yml`) and builds + tests the iOS app on a simulator (`ios.yml`).

## Safety & privacy
- Prompts, narration and captions pass a moderation check before any paid call; the provider applies its own.
- Animating a real person requires the user to confirm they are that person or have permission — enforced
  on upload and again per job on the server.
- Every finished video has a **Report** action; reports are stored server-side for review.
- Deleting a project removes its server uploads and generated media. Retention periods:
  [`docs/RETENTION.md`](docs/RETENTION.md).
- Signing keys, `.env` and `keystore.properties` are git-ignored.

See [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) for how idempotency, job recovery and assembly work.
