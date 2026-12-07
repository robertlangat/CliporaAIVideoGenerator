# Building and releasing

Requirements: JDK 17, Android SDK 35 (Android Studio Ladybug or newer). minSdk 26 (Android 8.0).

## Debug APK
```bash
cd android
./gradlew :app:assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk   (applicationId com.clipora.app.debug)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
Point the build at your server with `-PcliporaApiUrl=https://api.example.com` (default `http://10.0.2.2:8000`).
Users can also change it in Settings.

## Signed Android App Bundle (Play Store)
1. Create an upload key once (keep it out of Git — `*.jks` is ignored):
   ```bash
   keytool -genkeypair -v -keystore ~/keys/clipora-upload.jks -alias clipora-upload \
     -keyalg RSA -keysize 4096 -validity 10000
   ```
2. Copy `android/keystore.properties.example` to `android/keystore.properties` (ignored) and fill it in,
   **or** export `CLIPORA_KEYSTORE_PATH`, `CLIPORA_KEYSTORE_PASSWORD`, `CLIPORA_KEY_ALIAS`,
   `CLIPORA_KEY_PASSWORD` (preferred in CI, from encrypted secrets).
3. Build:
   ```bash
   cd android
   ./gradlew :app:bundleRelease -PcliporaApiUrl=https://api.your-domain.com
   # → app/build/outputs/bundle/release/app-release.aab
   ```
4. Enrol in Play App Signing and upload the `.aab`. Bump `versionCode`/`versionName` in `app/build.gradle.kts`.

Release builds use R8 shrinking (`proguard-rules.pro` keeps kotlinx.serialization classes). Release builds
still default to Demo mode on first launch; change `DEFAULT_DEMO_MODE` in `app/build.gradle.kts` if your
production build should start connected to your server.

## Backend deployment checklist
- `CLIPORA_ENV=prod`, a 64-char random `CLIPORA_SECRET_KEY`, `https` `CLIPORA_PUBLIC_BASE_URL` (startup
  refuses weaker settings).
- `CLIPORA_STORAGE=s3` with a private bucket; give the server IAM rights for get/put/delete/list on it.
- Run the API behind TLS (reverse proxy) and at least one `python -m clipora.worker`. SQLite (WAL) suits a
  single host; move to Postgres before scaling horizontally.
- Add rate limiting on `/v1/auth/device` at the proxy, and a moderation review process for `reports`.

## Release-candidate verification (manual)
Run on at least: a small phone (API 26–28, e.g. Pixel 2 emulator), a current Pixel (API 35), a tablet, and
one non-Pixel OEM device (Samsung) for share-sheet/MediaStore differences.

- [ ] Fresh install starts in Demo mode; a 3-scene template generates, approves, assembles and shows SAMPLE labels.
- [ ] Kill the app mid-generation (swipe away); reopen → status restored, job completes.
- [ ] Airplane mode while tapping Generate → "Waiting to send"; reconnect → one job only.
- [ ] Double-tap Generate rapidly → one job (check server `jobs` table).
- [ ] `#fail` prompt → failure message, draft intact, Retry works.
- [ ] Photo picker on API 26–29 (backported picker) and 33+; real-person consent gate.
- [ ] Save to gallery on API 26–28 (storage permission prompt) and 29+ (no prompt); file appears in Movies/Clipora.
- [ ] Share to at least two apps; the MP4 plays there.
- [ ] Notifications: enable in Settings (API 33 permission prompt); background the app; notification arrives and opens the project.
- [ ] TalkBack pass on Create, Storyboard, Photo, Finish; font scale 200%; dark and light theme.
- [ ] With Runway credentials: one text→video and one photo→video produce playable MP4s; costs in the
      confirm dialog match the Runway dashboard.
