# react-native-secure-capture

Scan a document with the native camera, check that the photo is sharp and well lit, and keep it encrypted on the device. Optionally lock each file behind Face ID, Touch ID or a fingerprint.

I wrote this for the kind of flow you see in KYC and payments apps: the user photographs an ID card or a page, the app checks the photo before uploading it, and the image should not sit around on disk in the clear.

- **Android**: a CameraX capture screen written in Kotlin, with a guide frame for ID cards or A4 pages. The photo is cropped to the frame.
- **iOS**: Apple's VisionKit document camera (`VNDocumentCameraViewController`), which finds page edges and fixes perspective.
- **Quality check**: blur score (variance of the Laplacian) and mean brightness, same algorithm on both platforms.
- **Storage**: AES-256-GCM, one random key per file. Keys stay in the Android Keystore or the iOS Keychain.
- **Biometric lock**: the OS only releases the file's key after a successful biometric match. It is not a UI-only check.
- Turbo Module (New Architecture), TypeScript types, typed error codes.

## Install

```sh
npm install react-native-secure-capture
cd ios && pod install
```

Needs the New Architecture. Built and tested against React Native 0.88; older versions are untested. Expo Go is not supported; use a development build.

### Permissions

**iOS**: add to `Info.plist`:

```xml
<key>NSCameraUsageDescription</key>
<string>The camera is used to scan your documents.</string>
<key>NSFaceIDUsageDescription</key>
<string>Face ID unlocks documents you protected.</string>
```

Without `NSFaceIDUsageDescription` the app crashes the first time a Face ID protected file is read.

**Android**: nothing to add. The library's manifest declares `CAMERA` and `USE_BIOMETRIC` and registers its capture activity. The camera permission is requested when the capture screen opens.

## Usage

```ts
import {
  captureDocument,
  saveSecure,
  readSecure,
  deleteSecure,
  isSecureCaptureError,
} from 'react-native-secure-capture';

// 1. Capture
const { pages } = await captureDocument({ frame: 'id-card' });
const page = pages[0];

// 2. Check quality
if (!page.quality.ok) {
  // page.quality.isBlurry / isTooDark / isTooBright tell you why.
  // Ask for a retake, or keep it anyway.
}

// 3. Encrypt. The plaintext temp file is wiped.
const item = await saveSecure(page.uri, { requireBiometrics: true });

// 4. Later: unlock and read
try {
  const { base64, mimeType } = await readSecure(item.id, {
    prompt: { title: 'Unlock your ID' },
  });
  // <Image source={{ uri: `data:${mimeType};base64,${base64}` }} />
} catch (e) {
  if (isSecureCaptureError(e, 'E_CANCELLED')) return;
  if (isSecureCaptureError(e, 'E_KEY_INVALIDATED')) {
    // Biometrics changed. The file can never be decrypted; ask for a new scan.
    await deleteSecure(item.id);
  }
  throw e;
}
```

The [example app](example/src/App.tsx) runs the whole flow: capture, quality check, encrypted save, biometric unlock, view, delete.

## API

### `captureDocument(options?): Promise<CaptureResult>`

Opens the native capture screen. Resolves with `{ pages: CapturedPage[] }`. Each page has `uri` (a `file://` JPEG in the app's private cache), `width`, `height` and `quality`.

| Option | Default | Notes |
| --- | --- | --- |
| `frame` | `'document'` | Android only. `'id-card'` (ISO ID-1, 85.6 x 54 mm), `'document'` (A4 portrait) or `'none'`. The photo is cropped to the frame. |
| `hint` | | Android only. Text above the shutter button. |
| `maxPages` | `1` | iOS only. VisionKit lets the user scan several pages; extra pages are dropped. |
| `jpegQuality` | `0.9` | 0.1 to 1. |
| `quality` | see below | Thresholds for the quality report. |
| `rejectLowQuality` | `false` | If true and any page fails the check, the files are wiped and the promise rejects with `E_LOW_QUALITY`. The reports are on `error.details.pages`. |

### `checkQuality(uri, thresholds?): Promise<QualityReport>`

Runs the same check on any local image file.

`QualityReport` is `{ blurScore, brightness, isBlurry, isTooDark, isTooBright, ok }`.

Default thresholds: `minBlurScore: 100`, `minBrightness: 50`, `maxBrightness: 230`. Brightness is the mean luma from 0 to 255. The blur score is computed on a grayscale copy scaled to 640 px on the long side, so it does not depend on camera resolution. These defaults are a starting point. Log some scores from real users' photos and tune them for your documents.

### `saveSecure(uri, { requireBiometrics? }): Promise<SecureItem>`

Encrypts the file and stores it. Accepts `file://` URIs and absolute paths (and `content://` on Android). If the file came from `captureDocument`, the plaintext copy is overwritten and deleted. Files from anywhere else are left alone.

`requireBiometrics: true` rejects with `E_BIOMETRIC_UNAVAILABLE` if no strong biometric is enrolled. Saving never shows a prompt; only reading does.

`SecureItem` is `{ id, size, createdAt, requireBiometrics }`.

### `readSecure(id, { output?, prompt? }): Promise<ReadResult>`

Decrypts an item. Shows the biometric prompt if the item needs it.

- `output: 'base64'` (default) returns `{ base64, mimeType }`. Nothing is written to disk.
- `output: 'file'` writes a decrypted copy to the private cache and returns `{ uri }`. Use this for uploads. Call `discardCapture(uri)` when the upload is done.
- `prompt: { title, subtitle, cancel }` sets the prompt text. On iOS only `title` and `cancel` are used, and Face ID shows your `NSFaceIDUsageDescription` text.

### `deleteSecure(id): Promise<boolean>`

Deletes the file and its key.

### `listSecure(): Promise<SecureItem[]>`

Stored items, newest first. Reads headers only, decrypts nothing, shows no prompt.

### `discardCapture(uri): Promise<boolean>` / `wipeTempFiles(): Promise<number>`

Wipe one temp file, or all of them. `discardCapture` refuses paths outside the library's temp folder.

### `isBiometricAvailable(): Promise<BiometricStatus>`

`{ available, biometryType, reason? }`. On iOS `biometryType` is `faceId`, `touchId` or `opticId`. Android does not say which sensor will be used, so it reports what the device has: `fingerprint`, `face`, `iris` or `unknown`.

## Errors

Every rejection is a `SecureCaptureError` with a `code`. Use `isSecureCaptureError(e, code)` to check.

| Code | When |
| --- | --- |
| `E_CANCELLED` | User closed the camera or the biometric prompt. |
| `E_PERMISSION_DENIED` | Camera permission denied. |
| `E_CAMERA_UNAVAILABLE` | No camera, or the iOS simulator (VisionKit needs a device). |
| `E_LOW_QUALITY` | Only with `rejectLowQuality: true`. |
| `E_BIOMETRIC_FAILED` | Too many failed attempts, lockout. |
| `E_BIOMETRIC_UNAVAILABLE` | No strong biometric enrolled, or no passcode set. |
| `E_KEY_INVALIDATED` | Biometrics were re-enrolled (or the passcode removed) after the item was saved. The OS destroyed the key; the file cannot be recovered. |
| `E_NOT_FOUND` | No item with that id, or the input file does not exist. |
| `E_CRYPTO` | The file was modified or is corrupt (GCM tag check failed). |
| `E_INVALID_ARGUMENT` | Bad option, bad id, or a path outside the library's folders. |
| `E_BUSY` | A capture is already open. |
| `E_IO` | Disk errors. |
| `E_NOT_LINKED` | The native module is missing (not rebuilt, or Expo Go). |

## Security notes

How it works, so you can decide whether it fits your threat model.

- Each file is encrypted with its own random 256-bit key using AES-GCM. The file header (format version, key mode, timestamp) and the item id are authenticated too, so renaming a file to another id, or editing its header, makes decryption fail.
- **Android**: the per-file key is wrapped by a Keystore key and stored inside the file header. Without biometrics, that is an AES-256-GCM key. With biometrics, it is an RSA-2048 key pair: saving uses the public key (no prompt), and reading needs the private key, which the Keystore only unlocks through `BiometricPrompt` with a `CryptoObject` after a strong (Class 3) biometric match. The key is invalidated when biometrics are re-enrolled. Keys are created in StrongBox when the device has it.
- **iOS**: the per-file key is a Keychain item, `WhenUnlockedThisDeviceOnly`, or `WhenPasscodeSetThisDeviceOnly` with `biometryCurrentSet` when biometrics are required. Files use `NSFileProtectionComplete`.
- Encrypted files are excluded from backups (`noBackupFilesDir` on Android, `isExcludedFromBackup` on iOS). The keys never leave the device, so a restored copy would be useless anyway.
- The Android capture screen sets `FLAG_SECURE`, so the camera preview does not appear in screenshots, screen recordings or the recent apps view.
- Plaintext only exists in one private temp folder: the capture before it is saved, and decrypted copies when you ask for `output: 'file'`. The folder is wiped when the module starts, in case the app was killed mid-flow.
- Wiping overwrites the file with zeros before deleting it. On flash storage that is best effort, because the controller may keep old blocks. The real protection is that the file is app-private and short-lived.
- On Android, decrypted bytes and data keys are zeroed after use. Swift `Data` and JS strings (the base64 result) cannot be wiped reliably; they are freed when the runtime decides to.
- On iOS, Keychain items survive an app uninstall but files do not. On the first launch after a fresh install, the library deletes any keys left over from before.

This library does not detect rooted or jailbroken devices, does not do liveness checks, and does not pin certificates for your upload. Those belong in other layers.

## Limitations

- iOS and Android only. No web.
- Android uses its own capture screen without automatic edge detection; iOS uses VisionKit, which has it. So the two platforms do not look or behave the same. `frame` and `hint` are Android only, `maxPages` is iOS only.
- One page per capture on Android.
- Files are read into memory to encrypt and decrypt. Fine for photos, not meant for large videos.
- Only JPEG output.
- iOS camera capture does not work on the simulator (a VisionKit limit). Storage and quality checks do.
- Quality thresholds are generic. They will need tuning for your documents.

## Development

```sh
yarn                 # install
yarn test            # Jest tests for the JS layer
yarn lint && yarn typecheck
yarn example android # run the example app
yarn example ios

# Android unit tests (file format, crypto, quality math)
cd example/android && ./gradlew :react-native-secure-capture:testDebugUnitTest

# iOS unit tests for the same parts, on a Mac
cd ios/Core && swift test
```

CI runs lint, typecheck, Jest, the Android JUnit tests, an Android build of the example, the Swift tests, and an iOS build of the example. See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

MIT
