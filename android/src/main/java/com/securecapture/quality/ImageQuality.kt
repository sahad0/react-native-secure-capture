package com.securecapture.quality

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

data class QualityScores(val blurScore: Double, val brightness: Double)

object ImageQuality {
  fun analyze(bitmap: Bitmap): QualityScores {
    val (w, h) = QualityMath.scaledSize(bitmap.width, bitmap.height)
    val scaled = if (w == bitmap.width && h == bitmap.height) {
      bitmap
    } else {
      Bitmap.createScaledBitmap(bitmap, w, h, true)
    }
    val pixels = IntArray(w * h)
    scaled.getPixels(pixels, 0, w, 0, 0, w, h)
    if (scaled !== bitmap) scaled.recycle()

    val gray = IntArray(pixels.size)
    for (i in pixels.indices) {
      val p = pixels[i]
      gray[i] = QualityMath.luma((p shr 16) and 0xff, (p shr 8) and 0xff, p and 0xff)
    }
    return QualityScores(
      blurScore = QualityMath.laplacianVariance(gray, w, h),
      brightness = QualityMath.meanBrightness(gray)
    )
  }

  /** Decode a file at a reduced size and score it. Returns null if it is not an image. */
  fun analyzeFile(file: File): Triple<Int, Int, QualityScores>? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= QualityMath.ANALYSIS_SIZE) {
      sample *= 2
    }
    val bitmap = BitmapFactory.decodeFile(
      file.path,
      BitmapFactory.Options().apply { inSampleSize = sample }
    ) ?: return null
    try {
      return Triple(bounds.outWidth, bounds.outHeight, analyze(bitmap))
    } finally {
      bitmap.recycle()
    }
  }
}
