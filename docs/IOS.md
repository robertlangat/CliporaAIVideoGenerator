# Clipora for iOS

Native SwiftUI app in `ios/` (iOS 17+, iPhone and iPad). Same features and backend as Android:
Text to Video storyboards, Photo to Video, characters and selfie avatars, templates, captions, narration,
music, assembly, Save to Photos and the share sheet, Demo mode with bundled SAMPLE clips.

| Android | iOS |
|---|---|
| Kotlin `:core` | `ios/Clipora/Core` (same rules; `CliporaTests` mirrors the Kotlin tests) |
| Room drafts | `Store` – JSON in Application Support, saved on every change; media referenced by relative paths |
| WorkManager submit/sync | `GenerationCoordinator` – polls every 3 s while open, one last cycle when backgrounded, resumes on launch |
| MediaStore export | Photos (add-only permission) |
| Photo picker | `PhotosPicker`; HEIC photos are converted to JPEG before upload |

Idempotency works the same way: each Generate tap records one key before any network call, so double taps
and retries never create a second paid job. iOS gives apps little background time, so a long job keeps
running on the server and the app catches up when reopened (a notification is sent if it finishes while
the app still has background time).

## Install on your iPhone (free Apple ID, no terminal)

You need a Mac with **Xcode 16 or newer** (free from the Mac App Store) and a USB cable.

1. **Get the code into Xcode.** Open Xcode → *Clone Git Repository…* (on the welcome window, or
   *Integrate → Clone…*). Paste `https://github.com/robertlangat/CliporaAIVideoGenerator.git` and clone it to a
   folder you choose. (Or on GitHub click **Code → Download ZIP** and unzip it.)
2. **Open the project:** in Finder, open `ios/Clipora.xcodeproj`.
3. **Add your Apple ID:** Xcode → *Settings… → Accounts* → **+** → Apple ID → sign in.
4. **Signing:** in the left sidebar click the blue **Clipora** project → target **Clipora** →
   *Signing & Capabilities* → **Team:** choose *Your Name (Personal Team)*.
   If Xcode says the bundle identifier is unavailable, change **Bundle Identifier** to something unique,
   e.g. `com.yourname.clipora`.
5. **Prepare the iPhone:** connect it with the cable, unlock it and tap **Trust**. Turn on
   *Settings → Privacy & Security → Developer Mode* (the iPhone restarts; confirm **Turn On**).
6. **Run:** at the top of Xcode choose your iPhone as the run destination and press **▶︎** (⌘R).
7. **Trust the app the first time:** on the iPhone open *Settings → General → VPN & Device Management*,
   tap your Apple ID under *Developer App*, then **Trust**. Open Clipora.

Free-account apps expire after **7 days**; plug in and press ▶︎ again to refresh. A paid Apple Developer
account ($99/year) removes that limit and enables TestFlight links.

## Simulator
Pick any iPhone simulator as the destination and press ▶︎. Demo mode works offline. To use a local backend,
start it on the Mac (see README) and set the server URL in Settings to `http://localhost:8000`.

## Using your own backend from a real iPhone
Run the backend on your Mac, find the Mac's Wi-Fi IP (*System Settings → Wi-Fi → Details*), set
`CLIPORA_PUBLIC_BASE_URL=http://<that IP>:8000` in `backend/.env`, then in the app turn off Demo mode and set
the server URL to the same address. Plain HTTP is allowed only for local-network addresses; use HTTPS for
anything else. iOS will ask for Local Network permission the first time.

## Build checks
CI (`.github/workflows/ios.yml`) builds the app and runs `CliporaTests` on an iPhone simulator for every
change under `ios/`. Locally: `xcodebuild test -project ios/Clipora.xcodeproj -scheme Clipora -destination 'platform=iOS Simulator,name=iPhone 16'`.

## App Store / TestFlight (later)
Needs a paid developer account: set your Team, a unique bundle ID, then *Product → Archive* →
*Distribute App → TestFlight & App Store*. Add a privacy policy URL and fill in App Privacy (photos you
upload, generated media, device identifier) in App Store Connect.
