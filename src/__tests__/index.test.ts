const mockNative = {
  captureDocument: jest.fn(),
  analyzeImage: jest.fn(),
  discardCapture: jest.fn(),
  wipeTempFiles: jest.fn(),
  saveSecure: jest.fn(),
  readSecure: jest.fn(),
  deleteSecure: jest.fn(),
  listSecure: jest.fn(),
  isBiometricAvailable: jest.fn(),
};

// Getter, because jest.mock is hoisted above the const declaration.
jest.mock('../NativeSecureCapture', () => ({
  __esModule: true,
  get default() {
    return mockNative;
  },
}));

import {
  captureDocument,
  checkQuality,
  deleteSecure,
  discardCapture,
  isBiometricAvailable,
  isSecureCaptureError,
  listSecure,
  readSecure,
  saveSecure,
  SecureCaptureError,
} from '../index';

const ID = '0b5f3c1e-2a7d-4c1b-9f00-1234567890ab';

function nativeError(code: string, message = 'native said no') {
  return Object.assign(new Error(message), { code });
}

async function rejection(
  promise: Promise<unknown>
): Promise<SecureCaptureError> {
  try {
    await promise;
  } catch (e) {
    if (e instanceof SecureCaptureError) return e;
    throw new Error(`expected SecureCaptureError, got ${String(e)}`);
  }
  throw new Error('expected the promise to reject');
}

beforeEach(() => {
  jest.resetAllMocks();
});

describe('captureDocument', () => {
  const sharpPage = {
    uri: 'file:///cache/secure-capture-tmp/a.jpg',
    width: 1200,
    height: 800,
    blurScore: 450,
    brightness: 140,
  };

  it('passes defaults to native and builds quality reports', async () => {
    mockNative.captureDocument.mockResolvedValue({ pages: [sharpPage] });

    const result = await captureDocument();

    expect(mockNative.captureDocument).toHaveBeenCalledWith({
      frame: 'document',
      hint: '',
      maxPages: 1,
      jpegQuality: 0.9,
    });
    expect(result.pages).toEqual([
      {
        uri: sharpPage.uri,
        width: 1200,
        height: 800,
        quality: {
          blurScore: 450,
          brightness: 140,
          isBlurry: false,
          isTooDark: false,
          isTooBright: false,
          ok: true,
        },
      },
    ]);
  });

  it('uses custom thresholds', async () => {
    mockNative.captureDocument.mockResolvedValue({ pages: [sharpPage] });
    const result = await captureDocument({ quality: { minBlurScore: 500 } });
    expect(result.pages[0]?.quality.isBlurry).toBe(true);
    expect(result.pages[0]?.quality.ok).toBe(false);
  });

  it('returns low quality pages by default so the app can decide', async () => {
    mockNative.captureDocument.mockResolvedValue({
      pages: [{ ...sharpPage, blurScore: 12 }],
    });
    const result = await captureDocument();
    expect(result.pages[0]?.quality.isBlurry).toBe(true);
    expect(mockNative.discardCapture).not.toHaveBeenCalled();
  });

  it('rejects with E_LOW_QUALITY and wipes the files when asked to', async () => {
    mockNative.captureDocument.mockResolvedValue({
      pages: [{ ...sharpPage, blurScore: 12, brightness: 20 }],
    });
    mockNative.discardCapture.mockResolvedValue(true);

    const error = await rejection(captureDocument({ rejectLowQuality: true }));

    expect(error.code).toBe('E_LOW_QUALITY');
    expect(error.details?.pages).toEqual([
      expect.objectContaining({ isBlurry: true, isTooDark: true, ok: false }),
    ]);
    expect(mockNative.discardCapture).toHaveBeenCalledWith(sharpPage.uri);
  });

  it('still rejects with E_LOW_QUALITY if wiping fails', async () => {
    mockNative.captureDocument.mockResolvedValue({
      pages: [{ ...sharpPage, brightness: 250 }],
    });
    mockNative.discardCapture.mockRejectedValue(nativeError('E_IO'));
    const error = await rejection(captureDocument({ rejectLowQuality: true }));
    expect(error.code).toBe('E_LOW_QUALITY');
  });

  it.each([
    [{ maxPages: 0 }],
    [{ maxPages: 1.5 }],
    [{ jpegQuality: 0 }],
    [{ jpegQuality: 1.2 }],
    [{ frame: 'passport' as never }],
  ])('validates options %p', async (options) => {
    const error = await rejection(captureDocument(options));
    expect(error.code).toBe('E_INVALID_ARGUMENT');
    expect(mockNative.captureDocument).not.toHaveBeenCalled();
  });

  it.each([
    'E_CANCELLED',
    'E_PERMISSION_DENIED',
    'E_CAMERA_UNAVAILABLE',
    'E_BUSY',
  ])('maps native %s to a typed error', async (code) => {
    mockNative.captureDocument.mockRejectedValue(nativeError(code));
    const error = await rejection(captureDocument());
    expect(error.code).toBe(code);
    expect(isSecureCaptureError(error, code as never)).toBe(true);
  });

  it('maps unknown native codes to E_UNKNOWN and keeps the original', async () => {
    mockNative.captureDocument.mockRejectedValue(nativeError('EUNSPECIFIED'));
    const error = await rejection(captureDocument());
    expect(error.code).toBe('E_UNKNOWN');
    expect(error.details).toEqual({ nativeCode: 'EUNSPECIFIED' });
  });
});

describe('checkQuality', () => {
  it('evaluates native scores', async () => {
    mockNative.analyzeImage.mockResolvedValue({
      width: 10,
      height: 10,
      blurScore: 80,
      brightness: 100,
    });
    const report = await checkQuality('file:///x.jpg');
    expect(report).toMatchObject({ isBlurry: true, ok: false });
  });

  it('rejects an empty uri', async () => {
    expect((await rejection(checkQuality(''))).code).toBe('E_INVALID_ARGUMENT');
  });
});

describe('secure storage', () => {
  it('saveSecure defaults to no biometrics', async () => {
    mockNative.saveSecure.mockResolvedValue({
      id: ID,
      size: 2048,
      createdAt: 1700000000000,
      requireBiometrics: false,
    });
    const item = await saveSecure('file:///cache/a.jpg');
    expect(mockNative.saveSecure).toHaveBeenCalledWith(
      'file:///cache/a.jpg',
      false
    );
    expect(item).toEqual({
      id: ID,
      size: 2048,
      createdAt: 1700000000000,
      requireBiometrics: false,
    });
  });

  it('saveSecure passes the biometric flag', async () => {
    mockNative.saveSecure.mockResolvedValue({
      id: ID,
      requireBiometrics: true,
    });
    await saveSecure('file:///cache/a.jpg', { requireBiometrics: true });
    expect(mockNative.saveSecure).toHaveBeenCalledWith(
      'file:///cache/a.jpg',
      true
    );
  });

  it('saveSecure surfaces E_BIOMETRIC_UNAVAILABLE', async () => {
    mockNative.saveSecure.mockRejectedValue(
      nativeError('E_BIOMETRIC_UNAVAILABLE')
    );
    const error = await rejection(
      saveSecure('file:///a.jpg', { requireBiometrics: true })
    );
    expect(error.code).toBe('E_BIOMETRIC_UNAVAILABLE');
  });

  it('readSecure uses base64 output and default prompt text', async () => {
    mockNative.readSecure.mockResolvedValue({
      id: ID,
      mimeType: 'image/jpeg',
      base64: 'AAAA',
    });
    const result = await readSecure(ID);
    expect(mockNative.readSecure).toHaveBeenCalledWith(
      ID,
      'base64',
      'Unlock document',
      '',
      'Cancel'
    );
    expect(result).toEqual({
      id: ID,
      mimeType: 'image/jpeg',
      base64: 'AAAA',
      uri: undefined,
    });
  });

  it('readSecure forwards custom prompt text and file output', async () => {
    mockNative.readSecure.mockResolvedValue({
      id: ID,
      uri: 'file:///tmp/x.jpg',
    });
    const result = await readSecure(ID, {
      output: 'file',
      prompt: {
        title: 'Confirm',
        subtitle: 'To view your ID',
        cancel: 'Not now',
      },
    });
    expect(mockNative.readSecure).toHaveBeenCalledWith(
      ID,
      'file',
      'Confirm',
      'To view your ID',
      'Not now'
    );
    expect(result.uri).toBe('file:///tmp/x.jpg');
    expect(result.mimeType).toBe('image/jpeg');
  });

  it.each([
    'E_BIOMETRIC_FAILED',
    'E_CANCELLED',
    'E_KEY_INVALIDATED',
    'E_NOT_FOUND',
    'E_CRYPTO',
  ])('readSecure surfaces %s', async (code) => {
    mockNative.readSecure.mockRejectedValue(nativeError(code));
    expect((await rejection(readSecure(ID))).code).toBe(code);
  });

  it.each(['', '../../etc/passwd', 'a/b', 'x'.repeat(65), 'id with space'])(
    'rejects unsafe id %p before calling native',
    async (badId) => {
      expect((await rejection(readSecure(badId))).code).toBe(
        'E_INVALID_ARGUMENT'
      );
      expect((await rejection(deleteSecure(badId))).code).toBe(
        'E_INVALID_ARGUMENT'
      );
      expect(mockNative.readSecure).not.toHaveBeenCalled();
      expect(mockNative.deleteSecure).not.toHaveBeenCalled();
    }
  );

  it('rejects an unknown output mode', async () => {
    const error = await rejection(readSecure(ID, { output: 'blob' as never }));
    expect(error.code).toBe('E_INVALID_ARGUMENT');
  });

  it('listSecure sorts newest first', async () => {
    mockNative.listSecure.mockResolvedValue([
      { id: 'a', size: 1, createdAt: 100, requireBiometrics: false },
      { id: 'b', size: 2, createdAt: 300, requireBiometrics: true },
      { id: 'c', size: 3, createdAt: 200, requireBiometrics: false },
    ]);
    expect((await listSecure()).map((i) => i.id)).toEqual(['b', 'c', 'a']);
  });

  it('deleteSecure returns the native result', async () => {
    mockNative.deleteSecure.mockResolvedValue(true);
    expect(await deleteSecure(ID)).toBe(true);
  });

  it('discardCapture maps a refusal to a typed error', async () => {
    mockNative.discardCapture.mockRejectedValue(
      nativeError('E_INVALID_ARGUMENT')
    );
    expect((await rejection(discardCapture('file:///etc/hosts'))).code).toBe(
      'E_INVALID_ARGUMENT'
    );
  });
});

describe('isBiometricAvailable', () => {
  it('passes through known types', async () => {
    mockNative.isBiometricAvailable.mockResolvedValue({
      available: true,
      biometryType: 'faceId',
    });
    expect(await isBiometricAvailable()).toEqual({
      available: true,
      biometryType: 'faceId',
      reason: undefined,
    });
  });

  it('falls back to none for unexpected values', async () => {
    mockNative.isBiometricAvailable.mockResolvedValue({
      available: false,
      biometryType: 'retina-scanner',
      reason: 'none_enrolled',
    });
    expect(await isBiometricAvailable()).toEqual({
      available: false,
      biometryType: 'none',
      reason: 'none_enrolled',
    });
  });
});
