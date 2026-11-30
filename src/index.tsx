import NativeSecureCapture, { type Spec } from './NativeSecureCapture';
import { ErrorCodes, SecureCaptureError, toSecureCaptureError } from './errors';
import { evaluateQuality } from './quality';
import type {
  BiometricStatus,
  BiometryType,
  CaptureOptions,
  CaptureResult,
  CapturedPage,
  QualityReport,
  QualityThresholds,
  ReadOptions,
  ReadResult,
  SaveOptions,
  SecureItem,
} from './types';

export * from './types';
export {
  ErrorCodes,
  SecureCaptureError,
  isSecureCaptureError,
  type SecureCaptureErrorCode,
} from './errors';
export { DEFAULT_THRESHOLDS, evaluateQuality } from './quality';

// Ids are generated natively (UUIDs). Checking the shape here also keeps
// anything like "../" away from the file system layer.
const ID_PATTERN = /^[A-Za-z0-9-]{1,64}$/;

function native(): Spec {
  if (!NativeSecureCapture) {
    throw new SecureCaptureError(
      ErrorCodes.NOT_LINKED,
      'react-native-secure-capture native module is not available. ' +
        'Rebuild the app after installing (and run pod install on iOS). ' +
        'Expo Go is not supported.'
    );
  }
  return NativeSecureCapture;
}

async function call<T>(fn: (m: Spec) => Promise<T>): Promise<T> {
  const m = native();
  try {
    return await fn(m);
  } catch (e) {
    throw toSecureCaptureError(e);
  }
}

function invalid(message: string): SecureCaptureError {
  return new SecureCaptureError(ErrorCodes.INVALID_ARGUMENT, message);
}

function assertId(id: unknown): asserts id is string {
  if (typeof id !== 'string' || !ID_PATTERN.test(id)) {
    throw invalid(`Invalid secure item id: ${String(id)}`);
  }
}

function assertUri(uri: unknown): asserts uri is string {
  if (typeof uri !== 'string' || uri.length === 0) {
    throw invalid('uri must be a non-empty string');
  }
}

function num(value: unknown): number {
  return typeof value === 'number' && Number.isFinite(value) ? value : 0;
}

/**
 * Open the native capture screen and return the captured page(s) with
 * quality scores. Captured files live in the app's private cache until you
 * pass them to saveSecure() or discardCapture().
 */
export async function captureDocument(
  options: CaptureOptions = {}
): Promise<CaptureResult> {
  const {
    frame = 'document',
    hint = '',
    maxPages = 1,
    jpegQuality = 0.9,
    quality,
    rejectLowQuality = false,
  } = options;

  if (!['id-card', 'document', 'none'].includes(frame)) {
    throw invalid(`Unknown frame: ${frame}`);
  }
  if (!Number.isInteger(maxPages) || maxPages < 1) {
    throw invalid('maxPages must be an integer >= 1');
  }
  if (!(jpegQuality >= 0.1 && jpegQuality <= 1)) {
    throw invalid('jpegQuality must be between 0.1 and 1');
  }

  const raw = (await call((m) =>
    m.captureDocument({ frame, hint, maxPages, jpegQuality })
  )) as { pages?: Array<Record<string, unknown>> };

  const pages: CapturedPage[] = (raw.pages ?? []).map((p) => ({
    uri: String(p.uri),
    width: num(p.width),
    height: num(p.height),
    quality: evaluateQuality(num(p.blurScore), num(p.brightness), quality),
  }));

  if (rejectLowQuality && pages.some((p) => !p.quality.ok)) {
    await Promise.all(pages.map((p) => discardCapture(p.uri).catch(() => {})));
    throw new SecureCaptureError(
      ErrorCodes.LOW_QUALITY,
      'Captured image failed the quality check',
      { pages: pages.map((p) => p.quality) }
    );
  }

  return { pages };
}

/** Run the blur and brightness check on any local image file. */
export async function checkQuality(
  uri: string,
  thresholds?: QualityThresholds
): Promise<QualityReport> {
  assertUri(uri);
  const raw = (await call((m) => m.analyzeImage(uri))) as Record<
    string,
    unknown
  >;
  return evaluateQuality(num(raw.blurScore), num(raw.brightness), thresholds);
}

/**
 * Securely delete a capture (or a decrypted copy from readSecure) that lives
 * in this library's temp folder. Returns false if the file was not there.
 * URIs outside the library's temp folder are rejected.
 */
export async function discardCapture(uri: string): Promise<boolean> {
  assertUri(uri);
  return call((m) => m.discardCapture(uri));
}

/** Delete everything in the library's temp folder. Returns the file count. */
export async function wipeTempFiles(): Promise<number> {
  return call((m) => m.wipeTempFiles());
}

function toSecureItem(raw: Record<string, unknown>): SecureItem {
  return {
    id: String(raw.id),
    size: num(raw.size),
    createdAt: num(raw.createdAt),
    requireBiometrics: raw.requireBiometrics === true,
  };
}

/**
 * Encrypt a file with AES-256-GCM and store it in app-private storage.
 * If the file came from captureDocument(), the plaintext temp file is wiped.
 */
export async function saveSecure(
  uri: string,
  options: SaveOptions = {}
): Promise<SecureItem> {
  assertUri(uri);
  const raw = (await call((m) =>
    m.saveSecure(uri, options.requireBiometrics === true)
  )) as Record<string, unknown>;
  return toSecureItem(raw);
}

/** Decrypt a stored item. Shows the biometric prompt if the item needs it. */
export async function readSecure(
  id: string,
  options: ReadOptions = {}
): Promise<ReadResult> {
  assertId(id);
  const output = options.output ?? 'base64';
  if (output !== 'base64' && output !== 'file') {
    throw invalid(`Unknown output: ${String(output)}`);
  }
  const prompt = options.prompt ?? {};
  const raw = (await call((m) =>
    m.readSecure(
      id,
      output,
      prompt.title ?? 'Unlock document',
      prompt.subtitle ?? '',
      prompt.cancel ?? 'Cancel'
    )
  )) as Record<string, unknown>;
  return {
    id: String(raw.id ?? id),
    mimeType: typeof raw.mimeType === 'string' ? raw.mimeType : 'image/jpeg',
    base64: typeof raw.base64 === 'string' ? raw.base64 : undefined,
    uri: typeof raw.uri === 'string' ? raw.uri : undefined,
  };
}

/** Delete the encrypted file and its key. Returns false if it did not exist. */
export async function deleteSecure(id: string): Promise<boolean> {
  assertId(id);
  return call((m) => m.deleteSecure(id));
}

/** List stored items, newest first. Does not decrypt anything. */
export async function listSecure(): Promise<SecureItem[]> {
  const raw = (await call((m) => m.listSecure())) as Array<
    Record<string, unknown>
  >;
  return raw.map(toSecureItem).sort((a, b) => b.createdAt - a.createdAt);
}

const BIOMETRY_TYPES: BiometryType[] = [
  'faceId',
  'touchId',
  'opticId',
  'fingerprint',
  'face',
  'iris',
  'unknown',
  'none',
];

/** Whether strong biometrics are enrolled and usable on this device. */
export async function isBiometricAvailable(): Promise<BiometricStatus> {
  const raw = (await call((m) => m.isBiometricAvailable())) as Record<
    string,
    unknown
  >;
  const type = raw.biometryType as BiometryType;
  return {
    available: raw.available === true,
    biometryType: BIOMETRY_TYPES.includes(type) ? type : 'none',
    reason: typeof raw.reason === 'string' ? raw.reason : undefined,
  };
}
