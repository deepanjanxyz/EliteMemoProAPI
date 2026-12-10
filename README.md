# Elite Memo Pro API

The companion app for [Elite Memo Pro](https://github.com/deepanjanxyz/notepad). It exists so
that Elite Memo Pro can stay permission-free: everything that needs a permission — network
access, package installation, the local web server — happens here instead, and is offered to the
main app over a bound service.

Install order matters: this app first, then Elite Memo Pro. Both must be signed with the same
certificate, otherwise the main app is refused.

## How it works

```
Elite Memo Pro  ──bound service (AIDL)──►  Elite Memo Pro API  ──►  network / installer / web server
```

- `ipc-contract/` holds the AIDL: `connect`, `disconnect`, `performNetworkRequest`,
  `installRelease`, `getCapabilities`, `invoke`, plus a callback for results.
- `domain/` holds the policies that are unit-tested on the JVM: request validation, caller trust,
  install rules.
- `app/` holds the service, the network executor, the release installer and the web UI server.

New features reach the main app through `invoke(capability, requestId, payloadJson)` rather than a
new AIDL method, so updating Elite Memo Pro's UI never requires updating this app. A new AIDL
method is only needed for a genuinely new native capability or a new Android permission.

## Security model

- **No manifest permission on the service.** A `signature` permission would have forced Elite Memo
  Pro to declare a permission of its own, which it must never do. Every binder call is verified in
  code instead: `Binder.getCallingUid()` → the caller's package set must be exactly
  `com.deepanjanxyz.notepad`, and its signing certificate must equal this app's own certificate.
  Anything else gets a `SecurityException`.
- **Installed APKs are checked before installation.** A downloaded release is only handed to the
  system installer if its signing certificate matches this app's certificate. A tampered download
  is deleted and the install is refused.
- **Network requests are constrained.** HTTPS only, no credentials or fragments in the URL,
  bounded headers and body, a restricted header set, and a concurrency limit.
- **The web UI cannot start without a password.** The password is stored as a salted
  PBKDF2-HMAC-SHA256 hash (120,000 iterations). The sign-in page exchanges it for an `HttpOnly`,
  `SameSite=Strict` session cookie; every `/api` call without a session returns 401.

### Known limitation

The web UI is served over plain HTTP on the local network. The password and the note contents
travel unencrypted over that LAN segment — anyone able to sniff the Wi-Fi can read them. Use it on
a network you trust, and do not expose the port to the internet. TLS with a self-signed
certificate would fix this and is not implemented yet.

## Building

```bash
./gradlew detekt spotlessCheck :app:assembleDebug      # checks
./gradlew :app:assembleRelease                         # unsigned release
```

JDK 21 and the Android SDK are required. The release APK is signed outside Gradle, with the same
keystore as Elite Memo Pro:

```bash
apksigner sign --ks release.jks --ks-key-alias "$KEY_ALIAS" \
  --ks-pass env:KS_PASS --key-pass env:KEY_PASS --out signed.apk unsigned.apk
apksigner verify --print-certs signed.apk
```

The `.github/workflows/alpha-both.yml` workflow does this for both apps and publishes one release
carrying both APKs.

## Licence

MIT — see [LICENSE](LICENSE).
