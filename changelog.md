# Changelog

## v1.3.0-beta02 (versionCode 21)

- **Fixed raw HTML in release builds:** explicitly sets the HTTP `Content-Type` header on every browser response so pages render as UTF-8 HTML instead of plain text under `X-Content-Type-Options: nosniff`.
- **Release shrinker keep rules:** keeps the HTTP `ContentType` and response header classes in release builds so minification cannot drop or alter response headers.

## v1.3.0-beta01 (versionCode 20) — beta

**Code:** [main](https://github.com/deepanjanxyz/EliteMemoProAPI/tree/main)
**Main app:** [Elite Memo Pro 1.3.0-beta01](https://github.com/deepanjanxyz/notepad/releases/tag/v1.3.0-beta01)
**Release:** [both APKs](https://github.com/deepanjanxyz/EliteMemoProAPI/releases/latest)

### Recording
- **AudioRecord with an AAC pipeline**: recordings keep their timing and survive the screen going off.
- **Clearer permission prompts**: the prompt explains what is asked before asking, and a denied grant no longer blocks the rest of the flow.

### Installer and browser
- **SHA256SUMS is checked** before an APK is installed, and TLS certificate handling is tighter.
- **Bodies up to 4 MB** are accepted, with larger ones offloaded to a URI.
- **Live status and sync actions**, plus a stop button in the notification.

## v1.3.0-alpha01 (versionCode 19) — first alpha

**Code:** [main](https://github.com/deepanjanxyz/EliteMemoProAPI/tree/main)
**Main app:** [Elite Memo Pro 1.3.0-alpha01](https://github.com/deepanjanxyz/notepad/releases/tag/v1.3.0-alpha01)
**Release:** [both APKs](https://github.com/deepanjanxyz/EliteMemoProAPI/releases/latest)

### Downloads and the browser session survive the screen going off
- **A foreground service** holds the process while a release is downloading or the browser view is open, so an install no longer dies halfway and the web view stops dropping when the phone sleeps.
- **Install progress streams back** with the real byte count, the speed and the stage, instead of a spinner that says nothing.
- **One install at a time**: a second tap while an APK is downloading or being verified is ignored, so two downloads cannot write over the same file.
- **A failure says what failed**: a timeout or a disconnect after the permission stage is reported as an error, not as another permission prompt.

### Microphone
- **The prompt opens from the companion's own screen**, which is the only place Android will ask for the microphone on the app's behalf.
- **A grant that lands early still records**: if the permission arrives while the request is queued, the recorder starts rather than returning a "granted" with no file behind it.

### Look and feel
- **New icon**: a bridge, in the app's own navy and accent blue, as an adaptive icon with a themed (monochrome) layer for Android 13 and up.
- **Store listing**: title, short and full description, the changelog and the screenshots.

### Build and releases
- **The Android setup lives in convention plugins**, so the app and its modules stop repeating the same block.
- **One dispatch-only workflow** builds Elite Memo Pro and this companion from source, signs every APK with the release keystore and uploads two artifacts. The automatic alpha workflows are gone, so a push no longer publishes anything by itself.

### Known limits
- **The tag name lags the code**: `v0.1-alpha18-api-alpha18` still points at an older commit, while the APK attached to it is this build.
- **The browser view needs Elite Memo Pro 1.3.0-alpha01 or newer**; older builds ship without the workspace engine.

## v1.2.0.PoC (versionCode 18) — proof of concept

**Code:** [main](https://github.com/deepanjanxyz/EliteMemoProAPI/tree/main)
**Main app:** [Elite Memo Pro, feature/elite-memo-api](https://github.com/deepanjanxyz/notepad/tree/feature/elite-memo-api)
**Latest release:** [both APKs](https://github.com/deepanjanxyz/EliteMemoProAPI/releases/latest)

### Browser workspace
- **Serves the page the app pushes**: the companion ships no UI of its own, so a change to the browser view never needs a companion update.
- **HTTPS with a per-install certificate**, with the fingerprint handed to the app to compare.
- **Password required before the port opens**, stored as a PBKDF2 hash; every API call needs a session.

### Voice notes
- **Records through a foreground service** with the microphone type, so Android keeps the microphone while the app is in front.
- **Pause, resume and peak amplitude** are exposed to the app for the live waveform.
- **Audio is handed over as a granted content URI**, not base64, so a long recording arrives without loss.

### Media and permissions
- **Camera, video and photo capture** through a single screen, exported to the app with a signature check on the caller.
- **Holds the permissions the app must not hold**: internet, camera, microphone, wake lock, install packages, battery exemption.

### Releases
- **Both APKs in one release** with an `update.json` carrying version codes and SHA-256 hashes.
- **Downloads are verified** against that manifest before the installer is shown, and a downgrade is refused.

## v1.0.0 (versionCode 1)
- Initial companion: bound service, network bridge, release installer, caller certificate verification.
