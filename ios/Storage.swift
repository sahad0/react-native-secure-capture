import Foundation
import LocalAuthentication
import Security

/// Plaintext only ever lives here: scanned JPEGs before they are encrypted, and
/// decrypted copies when readSecure(..., { output: 'file' }) is used. Files get
/// complete data protection (unreadable while the device is locked) and the
/// folder is cleared when the module starts.
enum TempFiles {
  static var directory: URL {
    let url = FileManager.default.temporaryDirectory
      .appendingPathComponent("secure-capture-tmp", isDirectory: true)
    try? FileManager.default.createDirectory(
      at: url,
      withIntermediateDirectories: true,
      attributes: [.protectionKey: FileProtectionType.complete]
    )
    return url
  }

  static func newFile(extension ext: String) -> URL {
    directory.appendingPathComponent(UUID().uuidString).appendingPathExtension(ext)
  }

  static func write(_ data: Data, to url: URL) throws {
    try data.write(to: url, options: [.atomic, .completeFileProtection])
  }

  /// Accepts file:// URIs and absolute paths.
  static func fileURL(from uri: String) -> URL? {
    if uri.hasPrefix("/") { return URL(fileURLWithPath: uri) }
    guard let url = URL(string: uri), url.isFileURL else { return nil }
    return url
  }

  /// True if the file sits directly inside the temp folder (after resolving symlinks and ../).
  static func contains(_ url: URL) -> Bool {
    let parent = url.standardizedFileURL.resolvingSymlinksInPath().deletingLastPathComponent()
    return parent.path == directory.standardizedFileURL.resolvingSymlinksInPath().path
  }

  /// Overwrite with zeros, then delete. On flash storage this is best effort;
  /// the real protection is data protection plus the files being short-lived.
  @discardableResult
  static func wipe(_ url: URL) -> Bool {
    let fm = FileManager.default
    guard fm.fileExists(atPath: url.path) else { return false }
    if let handle = try? FileHandle(forWritingTo: url) {
      let size = (try? fm.attributesOfItem(atPath: url.path)[.size] as? Int) ?? 0
      let chunk = Data(count: 64 * 1024)
      var remaining = size
      do {
        while remaining > 0 {
          let n = min(remaining, chunk.count)
          try handle.write(contentsOf: chunk.prefix(n))
          remaining -= n
        }
        try handle.synchronize()
      } catch {
        // still delete below
      }
      try? handle.close()
    }
    return (try? fm.removeItem(at: url)) != nil
  }

  static func wipeAll() -> Int {
    let files = (try? FileManager.default.contentsOfDirectory(
      at: directory, includingPropertiesForKeys: nil)) ?? []
    return files.filter { wipe($0) }.count
  }
}

struct StoredItem {
  let id: String
  let size: Int
  let createdAt: Int64
  let requireBiometrics: Bool

  var dictionary: [String: Any] {
    [
      "id": id,
      "size": size,
      "createdAt": Double(createdAt),
      "requireBiometrics": requireBiometrics,
    ]
  }
}

/// Encrypted files in Application Support, excluded from iCloud and iTunes
/// backups (their keys are ThisDeviceOnly, so a restored copy would be useless).
final class SecureFileStore {
  private let idPattern = try! NSRegularExpression(pattern: "^[A-Za-z0-9-]{1,64}$")

  private var directory: URL {
    let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
    var url = base.appendingPathComponent("secure-capture", isDirectory: true)
    if !FileManager.default.fileExists(atPath: url.path) {
      try? FileManager.default.createDirectory(
        at: url,
        withIntermediateDirectories: true,
        attributes: [.protectionKey: FileProtectionType.complete]
      )
      var values = URLResourceValues()
      values.isExcludedFromBackup = true
      try? url.setResourceValues(values)
    }
    return url
  }

  func isValidId(_ id: String) -> Bool {
    idPattern.firstMatch(in: id, range: NSRange(id.startIndex..., in: id)) != nil
  }

  func url(for id: String) throws -> URL {
    guard isValidId(id) else { throw SCError(ErrorCode.invalidArgument, "Invalid id: \(id)") }
    return directory.appendingPathComponent("\(id).rnsc")
  }

  func write(id: String, data: Data) throws {
    try data.write(to: url(for: id), options: [.atomic, .completeFileProtection])
  }

  func read(id: String) throws -> Data {
    let url = try url(for: id)
    guard FileManager.default.fileExists(atPath: url.path) else {
      throw SCError(ErrorCode.notFound, "No secure item with id \(id)")
    }
    return try Data(contentsOf: url)
  }

  func delete(id: String) throws -> Bool {
    let url = try url(for: id)
    return (try? FileManager.default.removeItem(at: url)) != nil
  }

  func list() -> [StoredItem] {
    let files = (try? FileManager.default.contentsOfDirectory(
      at: directory, includingPropertiesForKeys: [.fileSizeKey])) ?? []
    return files.filter { $0.pathExtension == "rnsc" }.compactMap { url -> StoredItem? in
      guard let handle = try? FileHandle(forReadingFrom: url) else { return nil }
      defer { try? handle.close() }
      // iOS files keep the key in the Keychain, so the header is 16 bytes.
      guard
        let head = try? handle.read(upToCount: 1024),
        let header = try? CryptoBox.readHeader(head)
      else { return nil }
      let size: Int = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0
      return StoredItem(
        id: url.deletingPathExtension().lastPathComponent,
        size: size,
        createdAt: header.createdAt,
        requireBiometrics: header.keyMode == CryptoBox.keyModeBiometric
      )
    }
  }
}

/// One Keychain item per stored file, holding that file's 256-bit data key.
final class KeychainStore {
  private let service = "react-native-secure-capture"
  private let installMarker = "react-native-secure-capture.installed"

  private func baseQuery(_ id: String) -> [String: Any] {
    [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: service,
      kSecAttrAccount as String: id,
    ]
  }

  func save(key: Data, id: String, biometric: Bool) throws {
    var query = baseQuery(id)
    query[kSecValueData as String] = key
    if biometric {
      var error: Unmanaged<CFError>?
      // biometryCurrentSet: the item becomes unreadable if fingerprints or the
      // face are re-enrolled. WhenPasscodeSet: it is deleted if the passcode is removed.
      guard let access = SecAccessControlCreateWithFlags(
        nil,
        kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly,
        .biometryCurrentSet,
        &error
      ) else {
        throw SCError(ErrorCode.crypto, "Could not create access control")
      }
      query[kSecAttrAccessControl as String] = access
    } else {
      query[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
    }
    SecItemDelete(baseQuery(id) as CFDictionary)
    let status = SecItemAdd(query as CFDictionary, nil)
    guard status == errSecSuccess else {
      throw SCError(ErrorCode.crypto, "Keychain write failed (\(status))")
    }
  }

  /// For biometric items this blocks while the system prompt is shown, so never
  /// call it on the main thread.
  func load(id: String, context: LAContext?) throws -> Data {
    var query = baseQuery(id)
    query[kSecReturnData as String] = true
    query[kSecMatchLimit as String] = kSecMatchLimitOne
    if let context = context {
      query[kSecUseAuthenticationContext as String] = context
    }
    var result: CFTypeRef?
    let status = SecItemCopyMatching(query as CFDictionary, &result)
    switch status {
    case errSecSuccess:
      guard let data = result as? Data else {
        throw SCError(ErrorCode.crypto, "Keychain returned no data")
      }
      return data
    case errSecUserCanceled:
      throw SCError(ErrorCode.cancelled, "Authentication was cancelled")
    case errSecAuthFailed:
      throw SCError(ErrorCode.biometricFailed, "Authentication failed")
    case errSecInteractionNotAllowed:
      throw SCError(ErrorCode.biometricUnavailable, "Authentication is not possible right now (device locked?)")
    case errSecItemNotFound:
      // The file exists (checked by the caller) but its key is gone: biometrics
      // were re-enrolled or the passcode was removed.
      throw SCError(ErrorCode.keyInvalidated, "The key for this item no longer exists")
    default:
      throw SCError(ErrorCode.crypto, "Keychain read failed (\(status))")
    }
  }

  func delete(id: String) {
    SecItemDelete(baseQuery(id) as CFDictionary)
  }

  /// Keychain items survive an app uninstall but the files do not. On the first
  /// launch after a fresh install, remove any keys left over from before.
  func purgeIfFreshInstall() {
    let defaults = UserDefaults.standard
    guard !defaults.bool(forKey: installMarker) else { return }
    let query: [String: Any] = [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: service,
    ]
    SecItemDelete(query as CFDictionary)
    defaults.set(true, forKey: installMarker)
  }
}
