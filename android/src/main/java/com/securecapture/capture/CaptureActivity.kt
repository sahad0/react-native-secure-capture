package com.securecapture.capture

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.securecapture.ErrorCode
import com.securecapture.quality.ImageQuality
import com.securecapture.storage.TempFiles
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Full screen CameraX capture with a guide frame. Returns one JPEG, cropped to
 * the frame, written to the library's private temp folder, plus quality scores.
 *
 * The window has FLAG_SECURE so the document does not show up in screenshots,
 * screen recordings or the recent apps thumbnail.
 */
class CaptureActivity : ComponentActivity() {
  companion object {
    const val EXTRA_FRAME = "frame"
    const val EXTRA_HINT = "hint"
    const val EXTRA_JPEG_QUALITY = "jpegQuality"

    const val RESULT_URI = "uri"
    const val RESULT_WIDTH = "width"
    const val RESULT_HEIGHT = "height"
    const val RESULT_BLUR = "blurScore"
    const val RESULT_BRIGHTNESS = "brightness"
    const val RESULT_ERROR_CODE = "errorCode"
    const val RESULT_ERROR_MESSAGE = "errorMessage"

    private const val TAG = "SecureCapture"
  }

  private lateinit var previewView: PreviewView
  private lateinit var overlay: FrameOverlayView
  private lateinit var shutter: Button
  private lateinit var progress: ProgressBar
  private var imageCapture: ImageCapture? = null
  private val worker: ExecutorService = Executors.newSingleThreadExecutor()
  private var jpegQuality = 90
  private var finished = false

  private val permissionRequest =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        previewView.post { startCamera() }
      } else {
        finishWithError(ErrorCode.PERMISSION_DENIED, "Camera permission was denied")
      }
    }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

    val frame = intent.getStringExtra(EXTRA_FRAME) ?: "document"
    val hint = intent.getStringExtra(EXTRA_HINT).orEmpty()
    jpegQuality = (intent.getDoubleExtra(EXTRA_JPEG_QUALITY, 0.9) * 100).toInt().coerceIn(10, 100)

    setContentView(buildLayout(frame, hint))

    if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
      finishWithError(ErrorCode.CAMERA_UNAVAILABLE, "This device has no camera")
      return
    }
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
      PackageManager.PERMISSION_GRANTED
    ) {
      previewView.post { startCamera() }
    } else {
      permissionRequest.launch(Manifest.permission.CAMERA)
    }
  }

  override fun onDestroy() {
    super.onDestroy()
    worker.shutdown()
  }

  private fun dp(v: Int): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

  private fun buildLayout(frame: String, hint: String): View {
    val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

    previewView = PreviewView(this).apply {
      scaleType = PreviewView.ScaleType.FILL_CENTER
      // COMPATIBLE uses a TextureView; FLAG_SECURE then also covers the preview.
      implementationMode = PreviewView.ImplementationMode.COMPATIBLE
    }
    root.addView(previewView, FrameLayout.LayoutParams(-1, -1))

    overlay = FrameOverlayView(this, frame)
    root.addView(overlay, FrameLayout.LayoutParams(-1, -1))

    val controls = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      gravity = Gravity.CENTER_HORIZONTAL
      setPadding(dp(16), dp(12), dp(16), dp(24))
    }

    val hintView = TextView(this).apply {
      text = hint.ifEmpty {
        if (frame == "id-card") "Fit the card inside the frame" else "Fit the page inside the frame"
      }
      setTextColor(Color.WHITE)
      textSize = 15f
      gravity = Gravity.CENTER
    }
    controls.addView(hintView)

    val row = FrameLayout(this)
    shutter = Button(this).apply {
      contentDescription = "Take photo"
      background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.WHITE)
        setStroke(dp(4), Color.argb(120, 255, 255, 255))
      }
      setOnClickListener { takePhoto() }
      isEnabled = false
    }
    row.addView(shutter, FrameLayout.LayoutParams(dp(72), dp(72), Gravity.CENTER))

    progress = ProgressBar(this).apply { visibility = View.GONE }
    row.addView(progress, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))

    val cancel = TextView(this).apply {
      text = "Cancel"
      setTextColor(Color.WHITE)
      textSize = 16f
      setPadding(dp(8), dp(8), dp(8), dp(8))
      setOnClickListener { finishCancelled() }
    }
    row.addView(cancel, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL))

    controls.addView(row, LinearLayout.LayoutParams(-1, dp(96)).apply { topMargin = dp(12) })
    root.addView(controls, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

    // Keep the controls clear of the navigation bar (edge to edge is the default on Android 15+).
    ViewCompat.setOnApplyWindowInsetsListener(controls) { v, insets ->
      val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
      v.setPadding(dp(16), dp(12), dp(16), dp(24) + bars.bottom)
      insets
    }
    return root
  }

  private fun startCamera() {
    val future = ProcessCameraProvider.getInstance(this)
    future.addListener({
      try {
        val provider = future.get()
        if (!provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
          finishWithError(ErrorCode.CAMERA_UNAVAILABLE, "No back camera available")
          return@addListener
        }
        val preview = Preview.Builder().build().also {
          it.setSurfaceProvider(previewView.surfaceProvider)
        }
        val capture = ImageCapture.Builder()
          .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
          .setTargetRotation(previewView.display?.rotation ?: 0)
          .build()
        // Bind with the preview's viewport so the captured image covers exactly
        // what the user sees. That is what lets us map the guide frame to pixels.
        val group = UseCaseGroup.Builder()
          .addUseCase(preview)
          .addUseCase(capture)
          .apply { previewView.viewPort?.let { setViewPort(it) } }
          .build()
        provider.unbindAll()
        provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, group)
        imageCapture = capture
        shutter.isEnabled = true
      } catch (e: Exception) {
        Log.w(TAG, "Camera start failed", e)
        finishWithError(ErrorCode.CAMERA_UNAVAILABLE, e.message ?: "Could not start the camera")
      }
    }, ContextCompat.getMainExecutor(this))
  }

  private fun takePhoto() {
    val capture = imageCapture ?: return
    shutter.isEnabled = false
    progress.visibility = View.VISIBLE
    val fractions = overlay.frameFractions()
    capture.takePicture(worker, object : ImageCapture.OnImageCapturedCallback() {
      override fun onCaptureSuccess(image: ImageProxy) {
        try {
          val bitmap = image.use { toUprightBitmap(it) }
          val cropped = cropToFraction(bitmap, fractions)
          saveAndFinish(cropped)
        } catch (e: Exception) {
          Log.w(TAG, "Processing failed", e)
          runOnUiThread { finishWithError(ErrorCode.IO, e.message ?: "Could not process the photo") }
        }
      }

      override fun onError(exception: ImageCaptureException) {
        Log.w(TAG, "Capture failed", exception)
        runOnUiThread {
          finishWithError(ErrorCode.IO, exception.message ?: "Capture failed")
        }
      }
    })
  }

  /** Apply the viewport crop and the sensor rotation. */
  private fun toUprightBitmap(image: ImageProxy): Bitmap {
    var bitmap = image.toBitmap()
    val crop = Rect(image.cropRect)
    // cropRect is in ImageProxy coordinates. Scale in case the decoded size differs.
    if (bitmap.width != image.width || bitmap.height != image.height) {
      val sx = bitmap.width.toFloat() / image.width
      val sy = bitmap.height.toFloat() / image.height
      crop.set((crop.left * sx).toInt(), (crop.top * sy).toInt(), (crop.right * sx).toInt(), (crop.bottom * sy).toInt())
    }
    crop.intersect(0, 0, bitmap.width, bitmap.height)
    val rotation = image.imageInfo.rotationDegrees
    val isFull = crop.width() == bitmap.width && crop.height() == bitmap.height
    if (!isFull || rotation != 0) {
      val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
      val upright = Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.width(), crop.height(), matrix, true)
      if (upright !== bitmap) bitmap.recycle()
      bitmap = upright
    }
    return bitmap
  }

  private fun cropToFraction(bitmap: Bitmap, f: android.graphics.RectF?): Bitmap {
    if (f == null) return bitmap
    val left = (f.left * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
    val top = (f.top * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
    val right = (f.right * bitmap.width).toInt().coerceIn(left + 1, bitmap.width)
    val bottom = (f.bottom * bitmap.height).toInt().coerceIn(top + 1, bitmap.height)
    val out = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
    if (out !== bitmap) bitmap.recycle()
    return out
  }

  private fun saveAndFinish(bitmap: Bitmap) {
    val file = TempFiles.newFile(this, "jpg")
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, it) }
    val scores = ImageQuality.analyze(bitmap)
    val data = Intent()
      .putExtra(RESULT_URI, android.net.Uri.fromFile(file).toString())
      .putExtra(RESULT_WIDTH, bitmap.width)
      .putExtra(RESULT_HEIGHT, bitmap.height)
      .putExtra(RESULT_BLUR, scores.blurScore)
      .putExtra(RESULT_BRIGHTNESS, scores.brightness)
    bitmap.recycle()
    runOnUiThread {
      if (finished) {
        TempFiles.wipe(file)
        return@runOnUiThread
      }
      finished = true
      setResult(Activity.RESULT_OK, data)
      finish()
    }
  }

  private fun finishCancelled() {
    if (finished) return
    finished = true
    setResult(Activity.RESULT_CANCELED)
    finish()
  }

  private fun finishWithError(code: String, message: String) {
    if (finished) return
    finished = true
    setResult(
      Activity.RESULT_CANCELED,
      Intent().putExtra(RESULT_ERROR_CODE, code).putExtra(RESULT_ERROR_MESSAGE, message)
    )
    finish()
  }
}
