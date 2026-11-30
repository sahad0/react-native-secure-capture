import type { QualityReport, QualityThresholds } from './types';

export const DEFAULT_THRESHOLDS: Required<QualityThresholds> = {
  minBlurScore: 100,
  minBrightness: 50,
  maxBrightness: 230,
};

export function resolveThresholds(
  thresholds: QualityThresholds = {}
): Required<QualityThresholds> {
  return {
    minBlurScore: thresholds.minBlurScore ?? DEFAULT_THRESHOLDS.minBlurScore,
    minBrightness: thresholds.minBrightness ?? DEFAULT_THRESHOLDS.minBrightness,
    maxBrightness: thresholds.maxBrightness ?? DEFAULT_THRESHOLDS.maxBrightness,
  };
}

/** Turn the raw native scores into a report using the given thresholds. */
export function evaluateQuality(
  blurScore: number,
  brightness: number,
  thresholds?: QualityThresholds
): QualityReport {
  const t = resolveThresholds(thresholds);
  const isBlurry = blurScore < t.minBlurScore;
  const isTooDark = brightness < t.minBrightness;
  const isTooBright = brightness > t.maxBrightness;
  return {
    blurScore,
    brightness,
    isBlurry,
    isTooDark,
    isTooBright,
    ok: !isBlurry && !isTooDark && !isTooBright,
  };
}
