import CryptoKit
import XCTest

@testable import SecureCaptureCore

final class CryptoBoxTests: XCTestCase {
  private let id = "0B5F3C1E-2A7D-4C1B-9F00-1234567890AB"
  private let plain = Data((0..<4096).map { UInt8(($0 * 31) % 251) })
  private let createdAt: Int64 = 1_700_000_000_000

  private func seal(_ key: SymmetricKey, mode: UInt8 = CryptoBox.keyModeDevice) throws -> Data {
    let header = CryptoBox.buildHeader(keyMode: mode, createdAt: createdAt)
    return try CryptoBox.seal(plain, key: key, header: header, id: id)
  }

  func testRoundTrip() throws {
    let key = CryptoBox.newDataKey()
    let sealed = try seal(key, mode: CryptoBox.keyModeBiometric)
    let header = try CryptoBox.readHeader(sealed)
    XCTAssertEqual(header.keyMode, CryptoBox.keyModeBiometric)
    XCTAssertEqual(header.createdAt, createdAt)
    XCTAssertEqual(header.wrappedKey.count, 0)
    XCTAssertEqual(try CryptoBox.open(sealed, header: header, key: key, id: id), plain)
  }

  func testHeaderLayoutMatchesAndroid() {
    let header = CryptoBox.buildHeader(keyMode: 1, createdAt: 0x0102_0304_0506_0708, wrappedKey: Data([0xAA, 0xBB]))
    XCTAssertEqual(
      [UInt8](header.bytes),
      [0x52, 0x4E, 0x53, 0x43, 1, 1, 1, 2, 3, 4, 5, 6, 7, 8, 0, 2, 0xAA, 0xBB]
    )
  }

  func testSameInputEncryptsDifferently() throws {
    let key = CryptoBox.newDataKey()
    XCTAssertNotEqual(try seal(key), try seal(key))
  }

  func testCiphertextDoesNotContainPlaintext() throws {
    let sealed = try seal(CryptoBox.newDataKey())
    XCTAssertNil(sealed.range(of: plain.subdata(in: 100..<132)))
  }

  func testWrongKeyFails() throws {
    let sealed = try seal(CryptoBox.newDataKey())
    let header = try CryptoBox.readHeader(sealed)
    XCTAssertThrowsError(try CryptoBox.open(sealed, header: header, key: CryptoBox.newDataKey(), id: id))
  }

  func testFlippedBodyByteFails() throws {
    let key = CryptoBox.newDataKey()
    var sealed = try seal(key)
    sealed[sealed.count - 40] ^= 1
    let header = try CryptoBox.readHeader(sealed)
    XCTAssertThrowsError(try CryptoBox.open(sealed, header: header, key: key, id: id))
  }

  func testTamperedHeaderFails() throws {
    let key = CryptoBox.newDataKey()
    var sealed = try seal(key)
    sealed[10] ^= 0x7F // createdAt
    let header = try CryptoBox.readHeader(sealed)
    XCTAssertThrowsError(try CryptoBox.open(sealed, header: header, key: key, id: id))
  }

  func testFileMovedToAnotherIdFails() throws {
    let key = CryptoBox.newDataKey()
    let sealed = try seal(key)
    let header = try CryptoBox.readHeader(sealed)
    XCTAssertThrowsError(try CryptoBox.open(sealed, header: header, key: key, id: "another-id"))
  }

  func testRejectsBadMagic() throws {
    var sealed = try seal(CryptoBox.newDataKey())
    sealed[0] = 0x58
    XCTAssertThrowsError(try CryptoBox.readHeader(sealed)) { error in
      XCTAssertEqual(error as? CryptoBoxError, .badMagic)
    }
  }

  func testRejectsUnknownVersion() throws {
    var sealed = try seal(CryptoBox.newDataKey())
    sealed[4] = 9
    XCTAssertThrowsError(try CryptoBox.readHeader(sealed)) { error in
      XCTAssertEqual(error as? CryptoBoxError, .unsupportedVersion(9))
    }
  }

  func testRejectsTruncatedFile() throws {
    let sealed = try seal(CryptoBox.newDataKey())
    XCTAssertThrowsError(try CryptoBox.readHeader(sealed.prefix(20))) { error in
      XCTAssertEqual(error as? CryptoBoxError, .truncated)
    }
  }

  func testWorksOnDataSlices() throws {
    // Data slices keep their parent's indices; make sure parsing does not assume 0.
    let key = CryptoBox.newDataKey()
    let sealed = try seal(key)
    let padded = Data([0, 0, 0]) + sealed
    let slice = padded[3...]
    let header = try CryptoBox.readHeader(slice)
    XCTAssertEqual(try CryptoBox.open(slice, header: header, key: key, id: id), plain)
  }
}
