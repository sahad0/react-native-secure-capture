package com.securecapture.capture

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/**
 * Dims everything outside the guide frame and draws its border.
 * The same rectangle, as fractions of the view, is used to crop the photo.
 */
class FrameOverlayView(context: Context, private val shape: String) : View(context) {
  private val density = resources.displayMetrics.density
  private val dimPaint = Paint().apply { color = Color.argb(150, 0, 0, 0) }
  private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = Color.WHITE
    style = Paint.Style.STROKE
    strokeWidth = 3 * density
  }
  private val frame = RectF()
  private val path = Path()

  /** Width / height of the guide. Null means no frame. */
  private val aspect: Float? = when (shape) {
    // ISO/IEC 7810 ID-1 (bank cards, most ID cards), landscape.
    "id-card" -> 85.60f / 53.98f
    // A4 portrait.
    "document" -> 210f / 297f
    else -> null
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    val a = aspect ?: return
    val margin = 24 * density
    // Leave room at the bottom for the controls.
    val availableW = w - 2 * margin
    val availableH = h * 0.72f
    var fw = availableW
    var fh = fw / a
    if (fh > availableH) {
      fh = availableH
      fw = fh * a
    }
    val left = (w - fw) / 2
    val top = (h * 0.82f - fh) / 2
    frame.set(left, top, left + fw, top + fh)
  }

  /** Guide rectangle as fractions (0..1) of the view, or null for full frame. */
  fun frameFractions(): RectF? {
    if (aspect == null || width == 0 || height == 0) return null
    return RectF(frame.left / width, frame.top / height, frame.right / width, frame.bottom / height)
  }

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    if (aspect == null) return
    val radius = 12 * density
    path.reset()
    path.fillType = Path.FillType.EVEN_ODD
    path.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
    path.addRoundRect(frame, radius, radius, Path.Direction.CW)
    canvas.drawPath(path, dimPaint)
    canvas.drawRoundRect(frame, radius, radius, borderPaint)
  }
}
