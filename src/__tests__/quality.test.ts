import {
  DEFAULT_THRESHOLDS,
  evaluateQuality,
  resolveThresholds,
} from '../quality';

describe('evaluateQuality', () => {
  it('passes a sharp, well lit image', () => {
    expect(evaluateQuality(300, 150)).toEqual({
      blurScore: 300,
      brightness: 150,
      isBlurry: false,
      isTooDark: false,
      isTooBright: false,
      ok: true,
    });
  });

  it('flags each problem on its own', () => {
    expect(evaluateQuality(99, 150)).toMatchObject({
      isBlurry: true,
      ok: false,
    });
    expect(evaluateQuality(300, 49)).toMatchObject({
      isTooDark: true,
      ok: false,
    });
    expect(evaluateQuality(300, 231)).toMatchObject({
      isTooBright: true,
      ok: false,
    });
  });

  it('treats the thresholds as inclusive', () => {
    const t = DEFAULT_THRESHOLDS;
    expect(evaluateQuality(t.minBlurScore, t.minBrightness).ok).toBe(true);
    expect(evaluateQuality(t.minBlurScore, t.maxBrightness).ok).toBe(true);
  });

  it('merges partial thresholds with defaults', () => {
    expect(resolveThresholds({ minBrightness: 10 })).toEqual({
      ...DEFAULT_THRESHOLDS,
      minBrightness: 10,
    });
    expect(evaluateQuality(300, 20, { minBrightness: 10 }).ok).toBe(true);
  });
});
