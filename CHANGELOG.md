# Changelog

## 0.1.0 (unreleased)

First version.

- `captureDocument`: CameraX capture screen with an ID card or A4 guide frame on Android; VisionKit document camera on iOS.
- Blur (Laplacian variance) and brightness scores for every capture, plus `checkQuality` for any image. Optional `rejectLowQuality`.
- `saveSecure` / `readSecure` / `deleteSecure` / `listSecure`: AES-256-GCM with a random key per file. Keys are wrapped by the Android Keystore or stored in the iOS Keychain.
- Optional biometric lock per file, bound to the key (BiometricPrompt `CryptoObject` on Android, `biometryCurrentSet` Keychain items on iOS).
- Temp file handling: one private temp folder, wiped after encryption, on demand, and at startup.
- Typed errors (`SecureCaptureError` with a `code`).
- Example app, Jest, JUnit and XCTest suites, GitHub Actions CI.
