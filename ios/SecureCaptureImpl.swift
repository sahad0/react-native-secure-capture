import AVFoundation
import CryptoKit
import Foundation
import LocalAuthentication
import UIKit

/// The Swift side of the module. SecureCapture.mm conforms to the generated
/// Turbo Module protocol and forwards every call here.
@objc(SecureCaptureImpl)
public final class SecureCaptureImpl: NSObject {
  public typealias Resolve = (Any?) -> Void
  public typealias Reject = (String, String, Error?) -> Void

  // File and crypto work, off the JS thread and off the main thread.
  private let queue = DispatchQueue(label: "react-native-secure-capture.io", qos: .userInitiated)
  private let store = SecureFileStore()
  private let keychain = KeychainStore()
  private var scanner: DocumentScanner?

  @objc public override init() {
    super.init()
    queue.async { [keychain] in
      // Leftovers from a previous run that crashed or was killed.
      _ = TempFiles.wipeAll()
      keychain.purgeIfFreshInstall()
    }
  }

  // MARK: - Capture

  /// Must be called on the main thread.
  @objc public func captureDocument(
    _ options: NSDictionary,
    presenter: UIViewController?,
    resolve: @escaping Resolve,
    reject: @escaping Reject
  ) {
    guard scanner == nil else {
      return reject(ErrorCode.busy, "A capture is already in progress", nil)
    }
    guard DocumentScanner.isSupported else {
      return reject(ErrorCode.cameraUnavailable, "Document camera is not supported on this device (simulator?)", nil)
    }
    guard let presenter = presenter else {
      return reject(ErrorCode.cameraUnavailable, "No view controller to present the camera from", nil)
    }
    let maxPages = (options["maxPages"] as? NSNumber)?.intValue ?? 1
    let jpegQuality = CGFloat((options["jpegQuality"] as? NSNumber)?.doubleValue ?? 0.9)

    withCameraPermission { granted in
      guard granted else {
        return reject(ErrorCode.permissionDenied, "Camera permission was denied", nil)
      }
      let scanner = DocumentScanner(maxPages: maxPages)
      self.scanner = scanner
      scanner.present(from: presenter) { result in
        self.scanner = nil
        switch result {
        case .failure(let error):
          reject(error.code, error.message, nil)
        case .success(let images):
          self.queue.async {
            do {
              resolve(["pages": try images.map { try self.writePage($0, quality: jpegQuality) }])
            } catch {
              self.reject(reject, error)
            }
          }
        }
      }
    }
  }

  private func withCameraPermission(_ done: @escaping (Bool) -> Void) {
    switch AVCaptureDevice.authorizationStatus(for: .video) {
    case .authorized:
      done(true)
    case .notDetermined:
      AVCaptureDevice.requestAccess(for: .video) { granted in
        DispatchQueue.main.async { done(granted) }
      }
    default:
      done(false)
    }
  }

  private func writePage(_ image: UIImage, quality: CGFloat) throws -> [String: Any] {
    guard let jpeg = image.jpegData(compressionQuality: quality) else {
      throw SCError(ErrorCode.io, "Could not encode the scanned page")
    }
    let url = TempFiles.newFile(extension: "jpg")
    try TempFiles.write(jpeg, to: url)
    let scores = image.cgImage.map(ImageAnalyzer.analyze) ?? QualityScores(blurScore: 0, brightness: 0)
    return [
      "uri": url.absoluteString,
      "width": Int(image.size.width * image.scale),
      "height": Int(image.size.height * image.scale),
      "blurScore": scores.blurScore,
      "brightness": scores.brightness,
    ]
  }

  @objc public func analyzeImage(_ uri: String, resolve: @escaping Resolve, reject: @escaping Reject) {
    run(resolve, reject) {
      let url = try self.existingFile(uri)
      guard let result = ImageAnalyzer.analyzeFile(url) else {
        throw SCError(ErrorCode.invalidArgument, "Not a readable image: \(uri)")
      }
      return [
        "width": result.width,
        "height": result.height,
        "blurScore": result.scores.blurScore,
        "brightness": result.scores.brightness,
      ]
    }
  }

  @objc public func discardCapture(_ uri: String, resolve: @escaping Resolve, reject: @escaping Reject) {
    run(resolve, reject) {
      guard let url = TempFiles.fileURL(from: uri), TempFiles.contains(url) else {
        throw SCError(ErrorCode.invalidArgument, "Only files created by this library can be discarded")
      }
      return TempFiles.wipe(url)
    }
  }

  @objc public func wipeTempFiles(_ resolve: @escaping Resolve, reject: @escaping Reject) {
    run(resolve, reject) { TempFiles.wipeAll() }
  }

  // MARK: - Storage

  @objc public func saveSecure(
    _ uri: String,
    requireBiometrics: Bool,
    resolve: @escaping Resolve,
    reject: @escaping Reject
  ) {
    run(resolve, reject) {
      if requireBiometrics {
        let status = Self.biometricStatus()
        guard status.available else {
          throw SCError(ErrorCode.biometricUnavailable, "Biometrics are not available (\(status.reason ?? "unknown"))")
        }
      }
      let source = try self.existingFile(uri)
      let plain = try Data(contentsOf: source)
      let id = UUID().uuidString
      let createdAt = Int64(Date().timeIntervalSince1970 * 1000)
      let key = CryptoBox.newDataKey()
      let header = CryptoBox.buildHeader(
        keyMode: requireBiometrics ? CryptoBox.keyModeBiometric : CryptoBox.keyModeDevice,
        createdAt: createdAt
      )
      let sealed = try CryptoBox.seal(plain, key: key, header: header, id: id)
      try self.keychain.save(key: key.withUnsafeBytes { Data($0) }, id: id, biometric: requireBiometrics)
      do {
        try self.store.write(id: id, data: sealed)
      } catch {
        self.keychain.delete(id: id)
        throw error
      }
      // Only wipe our own temp files. A file the app passed in is the app's business.
      if TempFiles.contains(source) {
        TempFiles.wipe(source)
      }
      return StoredItem(id: id, size: sealed.count, createdAt: createdAt, requireBiometrics: requireBiometrics)
        .dictionary
    }
  }

  @objc public func readSecure(
    _ itemId: String,
    output: String,
    promptTitle: String,
    promptCancel: String,
    resolve: @escaping Resolve,
    reject: @escaping Reject
  ) {
    run(resolve, reject) {
      let sealed = try self.store.read(id: itemId)
      let header: CryptoBoxHeader
      do {
        header = try CryptoBox.readHeader(sealed)
      } catch {
        throw SCError(ErrorCode.crypto, "Not a valid secure-capture file")
      }

      var context: LAContext?
      if header.keyMode == CryptoBox.keyModeBiometric {
        let ctx = LAContext()
        // Shown by Touch ID. Face ID shows NSFaceIDUsageDescription instead.
        ctx.localizedReason = promptTitle
        ctx.localizedCancelTitle = promptCancel
        ctx.localizedFallbackTitle = ""
        context = ctx
      }
      // Blocks on the biometric prompt for protected items.
      let keyData = try self.keychain.load(id: itemId, context: context)
      let plain: Data
      do {
        plain = try CryptoBox.open(sealed, header: header, key: SymmetricKey(data: keyData), id: itemId)
      } catch {
        throw SCError(ErrorCode.crypto, "File failed its integrity check")
      }

      var result: [String: Any] = ["id": itemId, "mimeType": "image/jpeg"]
      if output == "file" {
        let url = TempFiles.newFile(extension: "jpg")
        try TempFiles.write(plain, to: url)
        result["uri"] = url.absoluteString
      } else {
        result["base64"] = plain.base64EncodedString()
      }
      return result
    }
  }

  @objc public func deleteSecure(_ itemId: String, resolve: @escaping Resolve, reject: @escaping Reject) {
    run(resolve, reject) {
      let existed = try self.store.delete(id: itemId)
      self.keychain.delete(id: itemId)
      return existed
    }
  }

  @objc public func listSecure(_ resolve: @escaping Resolve, reject: @escaping Reject) {
    run(resolve, reject) { self.store.list().map { $0.dictionary } }
  }

  // MARK: - Biometrics

  @objc public func isBiometricAvailable(_ resolve: @escaping Resolve, reject: @escaping Reject) {
    let status = Self.biometricStatus()
    var result: [String: Any] = ["available": status.available, "biometryType": status.type]
    if let reason = status.reason { result["reason"] = reason }
    resolve(result)
  }

  private static func biometricStatus() -> (available: Bool, type: String, reason: String?) {
    let context = LAContext()
    var error: NSError?
    let available = context.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &error)
    var type = "none"
    switch context.biometryType {
    case .faceID: type = "faceId"
    case .touchID: type = "touchId"
    case .none: type = "none"
    default:
      type = "unknown"
      if #available(iOS 17.0, *), context.biometryType == .opticID { type = "opticId" }
    }
    var reason: String?
    if let error = error {
      switch error.code {
      case LAError.Code.biometryNotEnrolled.rawValue: reason = "none_enrolled"
      case LAError.Code.biometryNotAvailable.rawValue: reason = "not_available"
      case LAError.Code.biometryLockout.rawValue: reason = "lockout"
      case LAError.Code.passcodeNotSet.rawValue: reason = "passcode_not_set"
      default: reason = error.localizedDescription
      }
    }
    return (available, type, reason)
  }

  // MARK: - Helpers

  private func run(_ resolve: @escaping Resolve, _ reject: @escaping Reject, _ work: @escaping () throws -> Any) {
    queue.async {
      do {
        resolve(try work())
      } catch {
        self.reject(reject, error)
      }
    }
  }

  private func reject(_ reject: Reject, _ error: Error) {
    if let error = error as? SCError {
      reject(error.code, error.message, nil)
    } else if let error = error as? CocoaError, error.code == .fileReadNoSuchFile {
      reject(ErrorCode.notFound, error.localizedDescription, error)
    } else {
      reject(ErrorCode.io, error.localizedDescription, error)
    }
  }

  private func existingFile(_ uri: String) throws -> URL {
    guard let url = TempFiles.fileURL(from: uri) else {
      throw SCError(ErrorCode.invalidArgument, "Expected a file:// URI or path")
    }
    guard FileManager.default.fileExists(atPath: url.path) else {
      throw SCError(ErrorCode.notFound, "File not found: \(uri)")
    }
    return url
  }
}
