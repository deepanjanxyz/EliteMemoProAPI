# Changelog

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
