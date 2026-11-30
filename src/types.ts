/** Shape of the guide frame on the Android capture screen. */
export type FrameShape = 'id-card' | 'document' | 'none';

export interface QualityThresholds {
  /**
   * Minimum Laplacian variance. Lower means blurrier. Default 100.
   * Scores are computed on a grayscale copy scaled to 640px on the long side,
   * so they are comparable across devices and platforms.
   */
  minBlurScore?: number;
  /** Minimum mean brightness, 0 to 255. Default 50. */
  minBrightness?: number;
  /** Maximum mean brightness, 0 to 255. Default 230. */
  maxBrightness?: number;
}

export interface QualityReport {
  /** Laplacian variance of the grayscale image. Higher is sharper. */
  blurScore: number;
  /** Mean luminance, 0 to 255. */
  brightness: number;
  isBlurry: boolean;
  isTooDark: boolean;
  isTooBright: boolean;
  /** True when none of the checks failed. */
  ok: boolean;
}

export interface CaptureOptions {
  /**
   * Android only. Guide frame drawn over the preview. The saved image is
   * cropped to this frame. Default 'document'. iOS uses VisionKit, which
   * finds the page edges itself.
   */
  frame?: FrameShape;
  /** Android only. Short hint shown above the shutter button. */
  hint?: string;
  /** iOS only. How many scanned pages to keep. Default 1. */
  maxPages?: number;
  /** JPEG quality between 0.1 and 1. Default 0.9. */
  jpegQuality?: number;
  /** Thresholds used to build each page's quality report. */
  quality?: QualityThresholds;
  /**
   * When true, a capture with any page that fails the quality check is
   * discarded and the promise rejects with E_LOW_QUALITY. The reports are
   * on `error.details.pages`. Default false: you get the pages and decide.
   */
  rejectLowQuality?: boolean;
}

export interface CapturedPage {
  /** file:// URI of a JPEG in the app's private cache. */
  uri: string;
  width: number;
  height: number;
  quality: QualityReport;
}

export interface CaptureResult {
  pages: CapturedPage[];
}

export interface SecureItem {
  id: string;
  /** Size of the encrypted file in bytes. */
  size: number;
  /** Milliseconds since epoch. */
  createdAt: number;
  requireBiometrics: boolean;
}

export interface SaveOptions {
  /**
   * Protect the file's key with biometrics. Reading it later shows Face ID,
   * Touch ID or the fingerprint prompt, and the key is only released by the
   * OS after a successful match. Default false.
   */
  requireBiometrics?: boolean;
}

export interface BiometricPromptText {
  title?: string;
  subtitle?: string;
  cancel?: string;
}

export interface ReadOptions {
  /**
   * 'base64' (default) returns the bytes in memory, nothing touches disk.
   * 'file' writes a decrypted copy to the private cache and returns its URI.
   * Call discardCapture(uri) or wipeTempFiles() when you are done with it.
   */
  output?: 'base64' | 'file';
  /** Text for the biometric prompt. Ignored if the item has no biometric gate. */
  prompt?: BiometricPromptText;
}

export interface ReadResult {
  id: string;
  mimeType: string;
  base64?: string;
  uri?: string;
}

/**
 * iOS reports the exact sensor. Android only says whether a strong biometric
 * is enrolled, so it reports the sensor the device has: 'fingerprint',
 * 'face', 'iris', or 'unknown'.
 */
export type BiometryType =
  | 'faceId'
  | 'touchId'
  | 'opticId'
  | 'fingerprint'
  | 'face'
  | 'iris'
  | 'unknown'
  | 'none';

export interface BiometricStatus {
  /** True when strong biometrics are enrolled and usable right now. */
  available: boolean;
  biometryType: BiometryType;
  /** Platform reason when not available, for logging. */
  reason?: string;
}
