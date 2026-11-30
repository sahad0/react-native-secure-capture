export const ErrorCodes = {
  PERMISSION_DENIED: 'E_PERMISSION_DENIED',
  CANCELLED: 'E_CANCELLED',
  LOW_QUALITY: 'E_LOW_QUALITY',
  BIOMETRIC_FAILED: 'E_BIOMETRIC_FAILED',
  BIOMETRIC_UNAVAILABLE: 'E_BIOMETRIC_UNAVAILABLE',
  KEY_INVALIDATED: 'E_KEY_INVALIDATED',
  NOT_FOUND: 'E_NOT_FOUND',
  CAMERA_UNAVAILABLE: 'E_CAMERA_UNAVAILABLE',
  INVALID_ARGUMENT: 'E_INVALID_ARGUMENT',
  BUSY: 'E_BUSY',
  IO: 'E_IO',
  CRYPTO: 'E_CRYPTO',
  NOT_LINKED: 'E_NOT_LINKED',
  UNKNOWN: 'E_UNKNOWN',
} as const;

export type SecureCaptureErrorCode =
  (typeof ErrorCodes)[keyof typeof ErrorCodes];

const KNOWN_CODES = new Set<string>(Object.values(ErrorCodes));

export class SecureCaptureError extends Error {
  readonly code: SecureCaptureErrorCode;
  readonly details?: Record<string, unknown>;

  constructor(
    code: SecureCaptureErrorCode,
    message: string,
    details?: Record<string, unknown>
  ) {
    super(message);
    this.name = 'SecureCaptureError';
    this.code = code;
    this.details = details;
  }
}

export function isSecureCaptureError(
  error: unknown,
  code?: SecureCaptureErrorCode
): error is SecureCaptureError {
  return (
    error instanceof SecureCaptureError &&
    (code === undefined || error.code === code)
  );
}

/**
 * Native modules reject with { code, message }. Turn that into a
 * SecureCaptureError so callers can switch on `code` without guessing.
 */
export function toSecureCaptureError(error: unknown): SecureCaptureError {
  if (error instanceof SecureCaptureError) {
    return error;
  }
  if (typeof error === 'object' && error !== null) {
    const { code, message } = error as { code?: unknown; message?: unknown };
    const text = typeof message === 'string' ? message : 'Unknown error';
    if (typeof code === 'string' && KNOWN_CODES.has(code)) {
      return new SecureCaptureError(code as SecureCaptureErrorCode, text);
    }
    return new SecureCaptureError(ErrorCodes.UNKNOWN, text, {
      nativeCode: code,
    });
  }
  return new SecureCaptureError(ErrorCodes.UNKNOWN, String(error));
}
