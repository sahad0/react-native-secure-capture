package com.securecapture

import com.securecapture.quality.QualityMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityMathTest {
  private val w = 64
  private val h = 64

  private fun checkerboard(cell: Int): IntArray =
    IntArray(w * h) { i -> if (((i % w) / cell + (i / w) / cell) % 2 == 0) 0 else 255 }

  /** 3x3 box blur, applied [passes] times. */
  private fun blur(src: IntArray, passes: Int): IntArray {
    var cur = src
    repeat(passes) {
      val out = cur.copyOf()
      for (y in 1 until h - 1) for (x in 1 until w - 1) {
        var s = 0
        for (dy in -1..1) for (dx in -1..1) s += cur[(y + dy) * w + x + dx]
        out[y * w + x] = s / 9
      }
      cur = out
    }
    return cur
  }

  @Test
  fun flatImageHasZeroVariance() {
    assertEquals(0.0, QualityMath.laplacianVariance(IntArray(w * h) { 128 }, w, h), 1e-9)
  }

  @Test
  fun sharpScoresHigherThanBlurred() {
    val sharp = checkerboard(4)
    val sharpScore = QualityMath.laplacianVariance(sharp, w, h)
    val softScore = QualityMath.laplacianVariance(blur(sharp, 3), w, h)
    assertTrue("sharp=$sharpScore soft=$softScore", sharpScore > softScore * 4)
  }

  @Test
  fun moreBlurMeansLowerScore() {
    val base = checkerboard(8)
    val one = QualityMath.laplacianVariance(blur(base, 1), w, h)
    val four = QualityMath.laplacianVariance(blur(base, 4), w, h)
    assertTrue(one > four)
  }

  @Test
  fun brightnessIsTheMean() {
    assertEquals(0.0, QualityMath.meanBrightness(IntArray(10)), 1e-9)
    assertEquals(127.5, QualityMath.meanBrightness(checkerboard(4)), 1e-9)
    assertEquals(0.0, QualityMath.meanBrightness(IntArray(0)), 1e-9)
  }

  @Test
  fun lumaWeights() {
    assertEquals(255, QualityMath.luma(255, 255, 255))
    assertEquals(0, QualityMath.luma(0, 0, 0))
    assertEquals(149, QualityMath.luma(0, 255, 0))
  }

  @Test
  fun scaledSizeKeepsAspectAndNeverUpscales() {
    assertEquals(640 to 480, QualityMath.scaledSize(4000, 3000))
    assertEquals(360 to 640, QualityMath.scaledSize(1080, 1920))
    assertEquals(300 to 200, QualityMath.scaledSize(300, 200))
  }

  @Test
  fun tinyImagesScoreZero() {
    assertEquals(0.0, QualityMath.laplacianVariance(IntArray(4) { 255 }, 2, 2), 1e-9)
  }
}
