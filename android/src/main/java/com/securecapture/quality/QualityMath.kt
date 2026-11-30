package com.securecapture.quality

/**
 * Plain math on a grayscale buffer, no Android types, so it runs in JVM unit tests.
 * The iOS side (ios/Core/Sources/SecureCaptureCore/QualityMath.swift) uses the
 * same steps so scores are comparable across platforms.
 */
object QualityMath {
  /** Images are scaled so the long side is this many pixels before scoring. */
  const val ANALYSIS_SIZE = 640

  /** Rec. 601 luma, 0..255. */
  fun luma(r: Int, g: Int, b: Int): Int = (299 * r + 587 * g + 114 * b) / 1000

  /** Mean of the buffer, 0..255. */
  fun meanBrightness(gray: IntArray): Double {
    if (gray.isEmpty()) return 0.0
    var sum = 0L
    for (v in gray) sum += v
    return sum.toDouble() / gray.size
  }

  /**
   * Variance of the 4-neighbour Laplacian over interior pixels.
   * Sharp edges give large responses; a blurred image gives small ones.
   */
  fun laplacianVariance(gray: IntArray, width: Int, height: Int): Double {
    require(gray.size == width * height) { "buffer size does not match dimensions" }
    if (width < 3 || height < 3) return 0.0
    var sum = 0.0
    var sumSq = 0.0
    var n = 0
    for (y in 1 until height - 1) {
      val row = y * width
      for (x in 1 until width - 1) {
        val i = row + x
        val lap = gray[i - width] + gray[i + width] + gray[i - 1] + gray[i + 1] - 4 * gray[i]
        sum += lap
        sumSq += lap.toDouble() * lap
        n++
      }
    }
    val mean = sum / n
    return sumSq / n - mean * mean
  }

  /** Target size for analysis, keeping aspect ratio. Never upscales. */
  fun scaledSize(width: Int, height: Int, maxSide: Int = ANALYSIS_SIZE): Pair<Int, Int> {
    val longSide = maxOf(width, height)
    if (longSide <= maxSide) return width to height
    val scale = maxSide.toDouble() / longSide
    return maxOf(1, Math.round(width * scale).toInt()) to maxOf(1, Math.round(height * scale).toInt())
  }
}
