import CryptoKit
import Foundation

enum CryptoBoxError: Error, Equatable {
  case badMagic
  case unsupportedVersion(UInt8)
  case unknownKeyMode(UInt8)
  case truncated
}

struct CryptoBoxHeader {
  let keyMode: UInt8
  let createdAt: Int64
  /// Empty on iOS: the data key is kept in the Keychain, not in the file.
  let wrappedKey: Data
  /// Raw header bytes, used as AAD.
  let bytes: Data
}

/// File format for one stored item. Same layout as CryptoBox.kt on Android:
///
///     0   4  magic "RNSC"
///     4   1  format version (1)
///     5   1  key mode (0 = device key, 1 = biometric key)
///     6   8  createdAt, ms since epoch, big endian
///     14  2  wrapped key length N, big endian (0 on iOS)
///     16  N  wrapped key
///     ..  12 nonce
///     ..  *  ciphertext followed by the 16-byte GCM tag
///
/// The header bytes and the item id are authenticated as AAD, so editing the
/// header or renaming the file to another id makes decryption fail.
enum CryptoBox {
  static let version: UInt8 = 1
  static let keyModeDevice: UInt8 = 0
  static let keyModeBiometric: UInt8 = 1
  static let magic = Data("RNSC".utf8)
  static let fixedHeaderSize = 16
  static let nonceSize = 12
  static let tagSize = 16

  static func newDataKey() -> SymmetricKey {
    SymmetricKey(size: .bits256)
  }

  static func buildHeader(keyMode: UInt8, createdAt: Int64, wrappedKey: Data = Data()) -> CryptoBoxHeader {
    precondition(keyMode == keyModeDevice || keyMode == keyModeBiometric, "bad key mode")
    precondition(wrappedKey.count <= 0xFFFF, "wrapped key too large")
    var d = Data()
    d.append(magic)
    d.append(version)
    d.append(keyMode)
    for shift in stride(from: 56, through: 0, by: -8) {
      d.append(UInt8(truncatingIfNeeded: createdAt >> Int64(shift)))
    }
    d.append(UInt8(truncatingIfNeeded: wrappedKey.count >> 8))
    d.append(UInt8(truncatingIfNeeded: wrappedKey.count))
    d.append(wrappedKey)
    return CryptoBoxHeader(keyMode: keyMode, createdAt: createdAt, wrappedKey: wrappedKey, bytes: d)
  }

  static func seal(_ plain: Data, key: SymmetricKey, header: CryptoBoxHeader, id: String) throws -> Data {
    let box = try AES.GCM.seal(plain, using: key, nonce: AES.GCM.Nonce(), authenticating: aad(header, id))
    // combined is only nil for non-standard nonce sizes.
    guard let combined = box.combined else { throw CryptoBoxError.truncated }
    return header.bytes + combined
  }

  /// Parse the header only. Works on a prefix of the file.
  static func readHeader(_ file: Data) throws -> CryptoBoxHeader {
    let data = Data(file) // rebase indices to 0
    guard data.count >= fixedHeaderSize else { throw CryptoBoxError.truncated }
    guard data.prefix(4) == magic else { throw CryptoBoxError.badMagic }
    let fileVersion = data[4]
    guard fileVersion == version else { throw CryptoBoxError.unsupportedVersion(fileVersion) }
    let keyMode = data[5]
    guard keyMode == keyModeDevice || keyMode == keyModeBiometric else {
      throw CryptoBoxError.unknownKeyMode(keyMode)
    }
    var createdAt: Int64 = 0
    for i in 6..<14 {
      createdAt = (createdAt << 8) | Int64(data[i])
    }
    let wrappedLength = Int(data[14]) << 8 | Int(data[15])
    let headerSize = fixedHeaderSize + wrappedLength
    guard data.count >= headerSize + nonceSize + tagSize else { throw CryptoBoxError.truncated }
    return CryptoBoxHeader(
      keyMode: keyMode,
      createdAt: createdAt,
      wrappedKey: data.subdata(in: fixedHeaderSize..<headerSize),
      bytes: data.subdata(in: 0..<headerSize)
    )
  }

  /// Throws CryptoKitError.authenticationFailure if anything was changed or the key/id is wrong.
  static func open(_ file: Data, header: CryptoBoxHeader, key: SymmetricKey, id: String) throws -> Data {
    let data = Data(file)
    let body = data.subdata(in: header.bytes.count..<data.count)
    let box = try AES.GCM.SealedBox(combined: body)
    return try AES.GCM.open(box, using: key, authenticating: aad(header, id))
  }

  private static func aad(_ header: CryptoBoxHeader, _ id: String) -> Data {
    header.bytes + Data(id.utf8)
  }
}
