package com.securecapture.biometric

import android.content.Context
import android.content.pm.PackageManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.securecapture.ErrorCode
import com.securecapture.SecureCaptureException
import javax.crypto.Cipher

object BiometricGate {
  data class Status(val available: Boolean, val type: String, val reason: String?)

  fun status(context: Context): Status {
    val result = BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG)
    val type = sensorType(context)
    return when (result) {
      BiometricManager.BIOMETRIC_SUCCESS -> Status(true, type, null)
      BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> Status(false, type, "none_enrolled")
      BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> Status(false, "none", "no_hardware")
      BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> Status(false, type, "hardware_unavailable")
      BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED ->
        Status(false, type, "security_update_required")
      else -> Status(false, type, "unsupported")
    }
  }

  private fun sensorType(context: Context): String {
    val pm = context.packageManager
    return when {
      pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) -> "fingerprint"
      pm.hasSystemFeature(PackageManager.FEATURE_FACE) -> "face"
      pm.hasSystemFeature(PackageManager.FEATURE_IRIS) -> "iris"
      else -> "unknown"
    }
  }

  /**
   * Show the prompt bound to [cipher]. The Keystore only lets the cipher work
   * after a strong biometric match, so the callback gets a usable cipher or an error.
   * Must be called on the main thread.
   */
  fun authenticate(
    activity: FragmentActivity,
    cipher: Cipher,
    title: String,
    subtitle: String,
    cancel: String,
    onResult: (Result<Cipher>) -> Unit
  ) {
    val callback = object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
        val authed = result.cryptoObject?.cipher
        if (authed == null) {
          onResult(Result.failure(SecureCaptureException(ErrorCode.BIOMETRIC_FAILED, "No cipher after authentication")))
        } else {
          onResult(Result.success(authed))
        }
      }

      override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
        onResult(Result.failure(mapError(errorCode, errString.toString())))
      }

      // onAuthenticationFailed is a single bad attempt; the prompt stays open.
    }

    val info = BiometricPrompt.PromptInfo.Builder()
      .setTitle(title)
      .apply { if (subtitle.isNotEmpty()) setSubtitle(subtitle) }
      .setNegativeButtonText(cancel)
      .setAllowedAuthenticators(BIOMETRIC_STRONG)
      .setConfirmationRequired(false)
      .build()

    BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)
      .authenticate(info, BiometricPrompt.CryptoObject(cipher))
  }

  private fun mapError(code: Int, message: String): SecureCaptureException = when (code) {
    BiometricPrompt.ERROR_USER_CANCELED,
    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
    BiometricPrompt.ERROR_CANCELED ->
      SecureCaptureException(ErrorCode.CANCELLED, message)
    BiometricPrompt.ERROR_NO_BIOMETRICS,
    BiometricPrompt.ERROR_HW_NOT_PRESENT,
    BiometricPrompt.ERROR_HW_UNAVAILABLE,
    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
    BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED ->
      SecureCaptureException(ErrorCode.BIOMETRIC_UNAVAILABLE, message)
    else ->
      // Lockout, timeout, vendor errors.
      SecureCaptureException(ErrorCode.BIOMETRIC_FAILED, message)
  }
}
