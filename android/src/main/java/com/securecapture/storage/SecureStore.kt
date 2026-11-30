package com.securecapture.storage

import android.content.Context
import com.securecapture.ErrorCode
import com.securecapture.SecureCaptureException
import com.securecapture.crypto.CryptoBox
import java.io.File
import java.util.UUID

data class StoredItem(
  val id: String,
  val size: Long,
  val createdAt: Long,
  val requireBiometrics: Boolean
)

/**
 * Encrypted files live in noBackupFilesDir, so they are not included in cloud
 * backups or device-to-device transfer. That matters because the wrapping keys
 * stay in this device's Keystore and the files would be useless elsewhere anyway.
 */
class SecureStore(private val context: Context) {
  private val idPattern = Regex("^[A-Za-z0-9-]{1,64}$")

  private fun dir(): File = File(context.noBackupFilesDir, "secure-capture").apply { mkdirs() }

  fun newId(): String = UUID.randomUUID().toString()

  fun fileFor(id: String): File {
    if (!idPattern.matches(id)) {
      throw SecureCaptureException(ErrorCode.INVALID_ARGUMENT, "Invalid id: $id")
    }
    return File(dir(), "$id.rnsc")
  }

  fun write(id: String, bytes: ByteArray) {
    val target = fileFor(id)
    val partial = File(dir(), "$id.partial")
    partial.writeBytes(bytes)
    if (!partial.renameTo(target)) {
      partial.delete()
      throw SecureCaptureException(ErrorCode.IO, "Could not write encrypted file")
    }
  }

  fun read(id: String): ByteArray {
    val file = fileFor(id)
    if (!file.isFile) throw SecureCaptureException(ErrorCode.NOT_FOUND, "No secure item with id $id")
    return file.readBytes()
  }

  fun delete(id: String): Boolean = fileFor(id).delete()

  fun list(): List<StoredItem> {
    val files = dir().listFiles { f -> f.name.endsWith(".rnsc") } ?: return emptyList()
    return files.mapNotNull { f ->
      try {
        // Only the header is needed, but it sits in the first few hundred bytes.
        val head = f.inputStream().use { it.readNBytesCompat(16 + 0xFFFF + 28) }
        val header = CryptoBox.readHeader(head)
        StoredItem(
          id = f.name.removeSuffix(".rnsc"),
          size = f.length(),
          createdAt = header.createdAt,
          requireBiometrics = header.keyMode == CryptoBox.KEY_MODE_BIOMETRIC
        )
      } catch (_: Exception) {
        null
      }
    }
  }

  private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val buf = ByteArray(max)
    var total = 0
    while (total < max) {
      val n = read(buf, total, max - total)
      if (n < 0) break
      total += n
    }
    return buf.copyOf(total)
  }
}
