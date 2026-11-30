package com.securecapture.crypto

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Envelope encryption for one stored file. Pure JVM, no Android or Keystore
 * types, so it is covered by plain JUnit tests.
 *
 * Each file gets its own random 256-bit data key. The file body is encrypted
 * with that key (AES-GCM). The data key itself is "wrapped" by a key that never
 * leaves the Android Keystore, and the wrapped bytes are kept in the header.
 *
 * Layout (all integers big endian):
 *
 *   0   4  magic "RNSC"
 *   4   1  format version (1)
 *   5   1  key mode (0 = device key, 1 = biometric key)
 *   6   8  createdAt, ms since epoch
 *   14  2  wrapped key length N
 *   16  N  wrapped data key
 *   ..  12 IV for the body
 *   ..  *  ciphertext followed by the 16-byte GCM tag
 *
 * The header bytes and the item id are passed as AAD, so changing the key mode,
 * the timestamp, or renaming the file to another id makes decryption fail.
 */
object CryptoBox {
  const val VERSION: Int = 1
  const val KEY_MODE_DEVICE: Int = 0
  const val KEY_MODE_BIOMETRIC: Int = 1
  const val DATA_KEY_BYTES = 32
  private const val IV_BYTES = 12
  private const val TAG_BITS = 128
  private const val FIXED_HEADER_BYTES = 16
  private val MAGIC = byteArrayOf('R'.code.toByte(), 'N'.code.toByte(), 'S'.code.toByte(), 'C'.code.toByte())

  class Header(
    val keyMode: Int,
    val createdAt: Long,
    val wrappedKey: ByteArray,
    /** Raw header bytes, used as AAD. */
    val bytes: ByteArray
  )

  class FormatException(message: String) : Exception(message)

  private val random = SecureRandom()

  fun newDataKey(): ByteArray = ByteArray(DATA_KEY_BYTES).also { random.nextBytes(it) }

  fun buildHeader(keyMode: Int, createdAt: Long, wrappedKey: ByteArray): Header {
    require(keyMode == KEY_MODE_DEVICE || keyMode == KEY_MODE_BIOMETRIC) { "bad key mode" }
    require(wrappedKey.size in 1..0xFFFF) { "bad wrapped key size" }
    val out = ByteArrayOutputStream()
    DataOutputStream(out).use {
      it.write(MAGIC)
      it.writeByte(VERSION)
      it.writeByte(keyMode)
      it.writeLong(createdAt)
      it.writeShort(wrappedKey.size)
      it.write(wrappedKey)
    }
    return Header(keyMode, createdAt, wrappedKey, out.toByteArray())
  }

  fun encrypt(plain: ByteArray, dataKey: ByteArray, header: Header, id: String): ByteArray {
    require(dataKey.size == DATA_KEY_BYTES) { "data key must be 32 bytes" }
    val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(dataKey, "AES"), GCMParameterSpec(TAG_BITS, iv))
    cipher.updateAAD(aad(header, id))
    val body = cipher.doFinal(plain)
    return ByteBuffer.allocate(header.bytes.size + IV_BYTES + body.size)
      .put(header.bytes)
      .put(iv)
      .put(body)
      .array()
  }

  /** Parse just the header, so the caller can unwrap the data key first. */
  fun readHeader(file: ByteArray): Header {
    if (file.size < FIXED_HEADER_BYTES) throw FormatException("file too short")
    val buf = ByteBuffer.wrap(file)
    val magic = ByteArray(4).also { buf.get(it) }
    if (!magic.contentEquals(MAGIC)) throw FormatException("not a secure-capture file")
    val version = buf.get().toInt() and 0xff
    if (version != VERSION) throw FormatException("unsupported version $version")
    val keyMode = buf.get().toInt() and 0xff
    if (keyMode != KEY_MODE_DEVICE && keyMode != KEY_MODE_BIOMETRIC) {
      throw FormatException("unknown key mode $keyMode")
    }
    val createdAt = buf.long
    val wrappedLen = buf.short.toInt() and 0xffff
    if (wrappedLen == 0 || file.size < FIXED_HEADER_BYTES + wrappedLen + IV_BYTES + TAG_BITS / 8) {
      throw FormatException("truncated file")
    }
    val wrapped = ByteArray(wrappedLen).also { buf.get(it) }
    return Header(keyMode, createdAt, wrapped, file.copyOfRange(0, FIXED_HEADER_BYTES + wrappedLen))
  }

  /** Throws javax.crypto.AEADBadTagException if the data was changed or the key/id is wrong. */
  fun decrypt(file: ByteArray, header: Header, dataKey: ByteArray, id: String): ByteArray {
    val start = header.bytes.size
    val iv = file.copyOfRange(start, start + IV_BYTES)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(dataKey, "AES"), GCMParameterSpec(TAG_BITS, iv))
    cipher.updateAAD(aad(header, id))
    return cipher.doFinal(file, start + IV_BYTES, file.size - start - IV_BYTES)
  }

  private fun aad(header: Header, id: String): ByteArray = header.bytes + id.toByteArray(Charsets.UTF_8)
}
