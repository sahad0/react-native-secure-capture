package com.securecapture

import com.securecapture.crypto.CryptoBox
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import javax.crypto.AEADBadTagException

class CryptoBoxTest {
  private val id = "0b5f3c1e-2a7d-4c1b-9f00-1234567890ab"
  private val plain = ByteArray(4096) { (it * 31 % 251).toByte() }
  // Stand-in for the Keystore-wrapped key; the box treats it as opaque bytes.
  private val wrapped = ByteArray(60) { it.toByte() }

  private fun seal(dataKey: ByteArray, keyMode: Int = CryptoBox.KEY_MODE_DEVICE): ByteArray {
    val header = CryptoBox.buildHeader(keyMode, 1_700_000_000_000L, wrapped)
    return CryptoBox.encrypt(plain, dataKey, header, id)
  }

  @Test
  fun roundTrip() {
    val key = CryptoBox.newDataKey()
    val sealed = seal(key)
    val header = CryptoBox.readHeader(sealed)
    assertEquals(CryptoBox.KEY_MODE_DEVICE, header.keyMode)
    assertEquals(1_700_000_000_000L, header.createdAt)
    assertArrayEquals(wrapped, header.wrappedKey)
    assertArrayEquals(plain, CryptoBox.decrypt(sealed, header, key, id))
  }

  @Test
  fun ciphertextDoesNotContainPlaintext() {
    val sealed = seal(CryptoBox.newDataKey())
    val needle = plain.copyOfRange(100, 132)
    val haystack = sealed.toList()
    assertFalse(haystack.windowed(needle.size).any { it.toByteArray().contentEquals(needle) })
  }

  @Test
  fun sameInputEncryptsDifferently() {
    val key = CryptoBox.newDataKey()
    assertFalse(seal(key).contentEquals(seal(key)))
  }

  @Test
  fun wrongKeyFails() {
    val sealed = seal(CryptoBox.newDataKey())
    expectBadTag { CryptoBox.decrypt(sealed, CryptoBox.readHeader(sealed), CryptoBox.newDataKey(), id) }
  }

  @Test
  fun flippedBodyByteFails() {
    val key = CryptoBox.newDataKey()
    val sealed = seal(key)
    sealed[sealed.size - 40] = (sealed[sealed.size - 40].toInt() xor 1).toByte()
    expectBadTag { CryptoBox.decrypt(sealed, CryptoBox.readHeader(sealed), key, id) }
  }

  @Test
  fun tamperedHeaderFails() {
    val key = CryptoBox.newDataKey()
    val sealed = seal(key)
    // Change the createdAt timestamp (bytes 6..13). Header is authenticated as AAD.
    sealed[10] = (sealed[10].toInt() xor 0x7f).toByte()
    expectBadTag { CryptoBox.decrypt(sealed, CryptoBox.readHeader(sealed), key, id) }
  }

  @Test
  fun fileMovedToAnotherIdFails() {
    val key = CryptoBox.newDataKey()
    val sealed = seal(key)
    expectBadTag {
      CryptoBox.decrypt(sealed, CryptoBox.readHeader(sealed), key, "another-id")
    }
  }

  @Test(expected = CryptoBox.FormatException::class)
  fun rejectsWrongMagic() {
    val sealed = seal(CryptoBox.newDataKey())
    sealed[0] = 'X'.code.toByte()
    CryptoBox.readHeader(sealed)
  }

  @Test(expected = CryptoBox.FormatException::class)
  fun rejectsTruncatedFile() {
    val sealed = seal(CryptoBox.newDataKey())
    CryptoBox.readHeader(sealed.copyOf(16 + wrapped.size + 4))
  }

  @Test(expected = CryptoBox.FormatException::class)
  fun rejectsUnknownVersion() {
    val sealed = seal(CryptoBox.newDataKey())
    sealed[4] = 9
    CryptoBox.readHeader(sealed)
  }

  @Test
  fun dataKeysAreRandom() {
    val a = CryptoBox.newDataKey()
    val b = CryptoBox.newDataKey()
    assertEquals(32, a.size)
    assertFalse(a.contentEquals(b))
  }

  private fun expectBadTag(block: () -> Unit) {
    try {
      block()
      fail("expected AEADBadTagException")
    } catch (_: AEADBadTagException) {
      // expected
    }
  }
}
