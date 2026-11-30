package com.securecapture

/** Error codes shared with the JS layer (src/errors.ts). */
object ErrorCode {
  const val PERMISSION_DENIED = "E_PERMISSION_DENIED"
  const val CANCELLED = "E_CANCELLED"
  const val BIOMETRIC_FAILED = "E_BIOMETRIC_FAILED"
  const val BIOMETRIC_UNAVAILABLE = "E_BIOMETRIC_UNAVAILABLE"
  const val KEY_INVALIDATED = "E_KEY_INVALIDATED"
  const val NOT_FOUND = "E_NOT_FOUND"
  const val CAMERA_UNAVAILABLE = "E_CAMERA_UNAVAILABLE"
  const val INVALID_ARGUMENT = "E_INVALID_ARGUMENT"
  const val BUSY = "E_BUSY"
  const val IO = "E_IO"
  const val CRYPTO = "E_CRYPTO"
  const val UNKNOWN = "E_UNKNOWN"
}

class SecureCaptureException(
  val code: String,
  message: String,
  cause: Throwable? = null
) : Exception(message, cause)
