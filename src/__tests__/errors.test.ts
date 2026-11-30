import {
  ErrorCodes,
  SecureCaptureError,
  isSecureCaptureError,
  toSecureCaptureError,
} from '../errors';

describe('toSecureCaptureError', () => {
  it('keeps known native codes and messages', () => {
    const e = toSecureCaptureError({
      code: 'E_CANCELLED',
      message: 'User backed out',
    });
    expect(e).toBeInstanceOf(SecureCaptureError);
    expect(e.code).toBe(ErrorCodes.CANCELLED);
    expect(e.message).toBe('User backed out');
  });

  it('returns the same instance when already typed', () => {
    const original = new SecureCaptureError('E_IO', 'disk full');
    expect(toSecureCaptureError(original)).toBe(original);
  });

  it('handles strings and nulls', () => {
    expect(toSecureCaptureError('boom').code).toBe('E_UNKNOWN');
    expect(toSecureCaptureError(null).code).toBe('E_UNKNOWN');
  });

  it('isSecureCaptureError narrows by code', () => {
    const e = new SecureCaptureError('E_LOW_QUALITY', 'blurry');
    expect(isSecureCaptureError(e)).toBe(true);
    expect(isSecureCaptureError(e, 'E_LOW_QUALITY')).toBe(true);
    expect(isSecureCaptureError(e, 'E_CANCELLED')).toBe(false);
    expect(isSecureCaptureError(new Error('x'))).toBe(false);
  });
});
