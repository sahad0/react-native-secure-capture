package com.securecapture

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Base64
import androidx.fragment.app.FragmentActivity
import com.facebook.react.bridge.ActivityEventListener
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import com.securecapture.biometric.BiometricGate
import com.securecapture.capture.CaptureActivity
import com.securecapture.crypto.CryptoBox
import com.securecapture.crypto.KeystoreKeys
import com.securecapture.quality.ImageQuality
import com.securecapture.storage.SecureStore
import com.securecapture.storage.StoredItem
import com.securecapture.storage.TempFiles
import java.io.File
import java.io.FileNotFoundException
import java.security.GeneralSecurityException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.crypto.AEADBadTagException

class SecureCaptureModule(reactContext: ReactApplicationContext) :
  NativeSecureCaptureSpec(reactContext), ActivityEventListener {

  companion object {
    const val NAME = NativeSecureCaptureSpec.NAME
    private const val CAPTURE_REQUEST = 0x5ECC
  }

  // All file and crypto work runs here, off the JS thread, one job at a time.
  private val io: ExecutorService = Executors.newSingleThreadExecutor()
  private val store = SecureStore(reactContext)
  private var pendingCapture: Promise? = null

  init {
    reactContext.addActivityEventListener(this)
    // Anything left in the temp folder is from a previous run that did not
    // clean up (crash, process kill). Nothing can still be using it.
    io.execute { TempFiles.wipeAll(reactContext) }
  }

  override fun invalidate() {
    reactApplicationContext.removeActivityEventListener(this)
    io.shutdown()
    super.invalidate()
  }

  // ---------------------------------------------------------------- capture

  override fun captureDocument(options: ReadableMap, promise: Promise) {
    val activity = reactApplicationContext.currentActivity
    if (activity == null) {
      promise.reject(ErrorCode.CAMERA_UNAVAILABLE, "No foreground activity to present the camera")
      return
    }
    if (pendingCapture != null) {
      promise.reject(ErrorCode.BUSY, "A capture is already in progress")
      return
    }
    val intent = Intent(activity, CaptureActivity::class.java)
      .putExtra(CaptureActivity.EXTRA_FRAME, options.stringOr("frame", "document"))
      .putExtra(CaptureActivity.EXTRA_HINT, options.stringOr("hint", ""))
      .putExtra(CaptureActivity.EXTRA_JPEG_QUALITY, options.doubleOr("jpegQuality", 0.9))
    pendingCapture = promise
    try {
      activity.startActivityForResult(intent, CAPTURE_REQUEST)
    } catch (e: Exception) {
      pendingCapture = null
      promise.reject(ErrorCode.CAMERA_UNAVAILABLE, e.message ?: "Could not open the camera", e)
    }
  }

  override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) {
    if (requestCode != CAPTURE_REQUEST) return
    val promise = pendingCapture ?: return
    pendingCapture = null

    if (resultCode != Activity.RESULT_OK || data == null) {
      val code = data?.getStringExtra(CaptureActivity.RESULT_ERROR_CODE) ?: ErrorCode.CANCELLED
      val message = data?.getStringExtra(CaptureActivity.RESULT_ERROR_MESSAGE) ?: "Capture was cancelled"
      promise.reject(code, message)
      return
    }
    val page = Arguments.createMap().apply {
      putString("uri", data.getStringExtra(CaptureActivity.RESULT_URI))
      putInt("width", data.getIntExtra(CaptureActivity.RESULT_WIDTH, 0))
      putInt("height", data.getIntExtra(CaptureActivity.RESULT_HEIGHT, 0))
      putDouble("blurScore", data.getDoubleExtra(CaptureActivity.RESULT_BLUR, 0.0))
      putDouble("brightness", data.getDoubleExtra(CaptureActivity.RESULT_BRIGHTNESS, 0.0))
    }
    promise.resolve(Arguments.createMap().apply {
      putArray("pages", Arguments.createArray().apply { pushMap(page) })
    })
  }

  override fun onNewIntent(intent: Intent) = Unit

  override fun analyzeImage(uri: String, promise: Promise) = runIo(promise) {
    val file = localFile(uri)
    val (width, height, scores) = ImageQuality.analyzeFile(file)
      ?: throw SecureCaptureException(ErrorCode.INVALID_ARGUMENT, "Not a readable image: $uri")
    Arguments.createMap().apply {
      putInt("width", width)
      putInt("height", height)
      putDouble("blurScore", scores.blurScore)
      putDouble("brightness", scores.brightness)
    }
  }

  override fun discardCapture(uri: String, promise: Promise) = runIo(promise) {
    val file = TempFiles.fileFromUri(uri)
    if (file == null || !TempFiles.contains(reactApplicationContext, file)) {
      throw SecureCaptureException(
        ErrorCode.INVALID_ARGUMENT,
        "Only files created by this library can be discarded"
      )
    }
    TempFiles.wipe(file)
  }

  override fun wipeTempFiles(promise: Promise) = runIo(promise) {
    TempFiles.wipeAll(reactApplicationContext).toDouble()
  }

  // ---------------------------------------------------------------- storage

  override fun saveSecure(uri: String, requireBiometrics: Boolean, promise: Promise) = runIo(promise) {
    if (requireBiometrics) {
      val status = BiometricGate.status(reactApplicationContext)
      if (!status.available) {
        throw SecureCaptureException(
          ErrorCode.BIOMETRIC_UNAVAILABLE,
          "Strong biometrics are not available (${status.reason})"
        )
      }
    }
    val plain = readInput(uri)
    val dataKey = CryptoBox.newDataKey()
    try {
      val id = store.newId()
      val createdAt = System.currentTimeMillis()
      val (mode, wrapped) = if (requireBiometrics) {
        CryptoBox.KEY_MODE_BIOMETRIC to KeystoreKeys.wrapWithBiometricKey(dataKey)
      } else {
        CryptoBox.KEY_MODE_DEVICE to KeystoreKeys.wrapWithDeviceKey(dataKey)
      }
      val header = CryptoBox.buildHeader(mode, createdAt, wrapped)
      val sealed = CryptoBox.encrypt(plain, dataKey, header, id)
      store.write(id, sealed)

      // Only wipe our own temp files. A file the app passed in is the app's business.
      TempFiles.fileFromUri(uri)?.let { f ->
        if (TempFiles.contains(reactApplicationContext, f)) TempFiles.wipe(f)
      }
      itemToMap(StoredItem(id, sealed.size.toLong(), createdAt, requireBiometrics))
    } finally {
      plain.fill(0)
      dataKey.fill(0)
    }
  }

  override fun readSecure(
    itemId: String,
    output: String,
    promptTitle: String,
    promptSubtitle: String,
    promptCancel: String,
    promise: Promise
  ) {
    val id = itemId
    io.execute {
      try {
        val sealed = store.read(id)
        val header = parseHeader(sealed)
        if (header.keyMode == CryptoBox.KEY_MODE_DEVICE) {
          val dataKey = KeystoreKeys.unwrapWithDeviceKey(header.wrappedKey)
          promise.resolve(finishRead(id, output, sealed, header, dataKey))
          return@execute
        }

        // Biometric item: the cipher is useless until the user authenticates.
        val cipher = try {
          KeystoreKeys.biometricUnwrapCipher()
        } catch (e: KeyPermanentlyInvalidatedException) {
          throw SecureCaptureException(
            ErrorCode.KEY_INVALIDATED,
            "Biometrics changed since this item was saved, so its key was destroyed",
            e
          )
        }
        val activity = reactApplicationContext.currentActivity as? FragmentActivity
          ?: throw SecureCaptureException(
            ErrorCode.BIOMETRIC_UNAVAILABLE,
            "The biometric prompt needs a FragmentActivity in the foreground"
          )
        activity.runOnUiThread {
          BiometricGate.authenticate(activity, cipher, promptTitle, promptSubtitle, promptCancel) { result ->
            result.fold(
              onSuccess = { authed ->
                io.execute {
                  try {
                    val dataKey = authed.doFinal(header.wrappedKey)
                    promise.resolve(finishRead(id, output, sealed, header, dataKey))
                  } catch (e: Exception) {
                    rejectWith(promise, e)
                  }
                }
              },
              onFailure = { rejectWith(promise, it) }
            )
          }
        }
      } catch (e: Exception) {
        rejectWith(promise, e)
      }
    }
  }

  private fun finishRead(
    id: String,
    output: String,
    sealed: ByteArray,
    header: CryptoBox.Header,
    dataKey: ByteArray
  ): WritableMap {
    val plain = try {
      CryptoBox.decrypt(sealed, header, dataKey, id)
    } catch (e: AEADBadTagException) {
      throw SecureCaptureException(ErrorCode.CRYPTO, "File failed its integrity check", e)
    } finally {
      dataKey.fill(0)
    }
    try {
      return Arguments.createMap().apply {
        putString("id", id)
        putString("mimeType", "image/jpeg")
        if (output == "file") {
          val file = TempFiles.newFile(reactApplicationContext, "jpg")
          file.writeBytes(plain)
          putString("uri", Uri.fromFile(file).toString())
        } else {
          putString("base64", Base64.encodeToString(plain, Base64.NO_WRAP))
        }
      }
    } finally {
      plain.fill(0)
    }
  }

  override fun deleteSecure(itemId: String, promise: Promise) = runIo(promise) {
    // The data key only exists wrapped inside this file, so deleting the file
    // makes the content unrecoverable even if a copy of the bytes survives.
    store.delete(itemId)
  }

  override fun listSecure(promise: Promise) = runIo(promise) {
    Arguments.createArray().apply { store.list().forEach { pushMap(itemToMap(it)) } }
  }

  override fun isBiometricAvailable(promise: Promise) {
    val status = BiometricGate.status(reactApplicationContext)
    promise.resolve(Arguments.createMap().apply {
      putBoolean("available", status.available)
      putString("biometryType", status.type)
      status.reason?.let { putString("reason", it) }
    })
  }

  // ---------------------------------------------------------------- helpers

  private fun runIo(promise: Promise, block: () -> Any?) {
    io.execute {
      try {
        promise.resolve(block())
      } catch (e: Exception) {
        rejectWith(promise, e)
      }
    }
  }

  private fun rejectWith(promise: Promise, e: Throwable) {
    when (e) {
      is SecureCaptureException -> promise.reject(e.code, e.message, e)
      is CryptoBox.FormatException -> promise.reject(ErrorCode.CRYPTO, e.message, e)
      is KeyPermanentlyInvalidatedException ->
        promise.reject(ErrorCode.KEY_INVALIDATED, "Key was invalidated", e)
      is GeneralSecurityException -> promise.reject(ErrorCode.CRYPTO, e.message ?: "Crypto error", e)
      is FileNotFoundException -> promise.reject(ErrorCode.NOT_FOUND, e.message, e)
      is java.io.IOException -> promise.reject(ErrorCode.IO, e.message, e)
      else -> promise.reject(ErrorCode.UNKNOWN, e.message ?: e.javaClass.simpleName, e)
    }
  }

  private fun parseHeader(sealed: ByteArray): CryptoBox.Header = try {
    CryptoBox.readHeader(sealed)
  } catch (e: CryptoBox.FormatException) {
    throw SecureCaptureException(ErrorCode.CRYPTO, e.message ?: "Bad file", e)
  }

  private fun localFile(uri: String): File {
    val file = TempFiles.fileFromUri(uri)
      ?: throw SecureCaptureException(ErrorCode.INVALID_ARGUMENT, "Expected a file:// URI or path")
    if (!file.isFile) throw SecureCaptureException(ErrorCode.NOT_FOUND, "File not found: $uri")
    return file
  }

  /** file://, absolute paths and content:// are accepted as input to saveSecure. */
  private fun readInput(uri: String): ByteArray {
    TempFiles.fileFromUri(uri)?.let { return localFile(uri).readBytes() }
    val parsed = Uri.parse(uri)
    if (parsed.scheme == "content") {
      return reactApplicationContext.contentResolver.openInputStream(parsed)?.use { it.readBytes() }
        ?: throw SecureCaptureException(ErrorCode.NOT_FOUND, "Could not open $uri")
    }
    throw SecureCaptureException(ErrorCode.INVALID_ARGUMENT, "Unsupported URI: $uri")
  }

  private fun itemToMap(item: StoredItem): WritableMap = Arguments.createMap().apply {
    putString("id", item.id)
    putDouble("size", item.size.toDouble())
    putDouble("createdAt", item.createdAt.toDouble())
    putBoolean("requireBiometrics", item.requireBiometrics)
  }

  private fun ReadableMap.stringOr(key: String, fallback: String): String =
    if (hasKey(key) && !isNull(key)) getString(key) ?: fallback else fallback

  private fun ReadableMap.doubleOr(key: String, fallback: Double): Double =
    if (hasKey(key) && !isNull(key)) getDouble(key) else fallback
}
