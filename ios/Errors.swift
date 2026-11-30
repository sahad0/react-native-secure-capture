import Foundation

/// Error codes shared with the JS layer (src/errors.ts).
enum ErrorCode {
  static let permissionDenied = "E_PERMISSION_DENIED"
  static let cancelled = "E_CANCELLED"
  static let biometricFailed = "E_BIOMETRIC_FAILED"
  static let biometricUnavailable = "E_BIOMETRIC_UNAVAILABLE"
  static let keyInvalidated = "E_KEY_INVALIDATED"
  static let notFound = "E_NOT_FOUND"
  static let cameraUnavailable = "E_CAMERA_UNAVAILABLE"
  static let invalidArgument = "E_INVALID_ARGUMENT"
  static let busy = "E_BUSY"
  static let io = "E_IO"
  static let crypto = "E_CRYPTO"
  static let unknown = "E_UNKNOWN"
}

struct SCError: Error {
  let code: String
  let message: String

  init(_ code: String, _ message: String) {
    self.code = code
    self.message = message
  }
}
