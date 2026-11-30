package com.securecapture.storage

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

/**
 * Plaintext only ever lives here: captured JPEGs before they are encrypted,
 * and decrypted copies when readSecure(..., { output: 'file' }) is used.
 * The folder is inside the app's private cache, excluded from backups by
 * Android, and cleared when the module starts.
 */
object TempFiles {
  private const val DIR = "secure-capture-tmp"

  fun dir(context: Context): File = File(context.cacheDir, DIR).apply { mkdirs() }

  fun newFile(context: Context, extension: String): File =
    File(dir(context), "${UUID.randomUUID()}.$extension")

  /** True if [file] is inside the temp folder (after resolving ../ and links). */
  fun contains(context: Context, file: File): Boolean {
    val root = dir(context).canonicalFile
    return file.canonicalFile.parentFile == root
  }

  /** Accepts file:// URIs and plain paths. */
  fun fileFromUri(uri: String): File? {
    if (uri.startsWith("/")) return File(uri)
    val parsed = Uri.parse(uri)
    return if (parsed.scheme == "file") parsed.path?.let { File(it) } else null
  }

  /**
   * Overwrite with zeros, sync, then delete. On flash storage the controller
   * may keep old blocks around, so this is best effort; the real protection is
   * that these files are app-private and short-lived.
   */
  fun wipe(file: File): Boolean {
    if (!file.isFile) return false
    try {
      RandomAccessFile(file, "rws").use { raf ->
        val zeros = ByteArray(64 * 1024)
        var remaining = raf.length()
        raf.seek(0)
        while (remaining > 0) {
          val n = minOf(remaining, zeros.size.toLong()).toInt()
          raf.write(zeros, 0, n)
          remaining -= n
        }
        raf.fd.sync()
      }
    } catch (_: Exception) {
      // still try to delete below
    }
    return file.delete()
  }

  fun wipeAll(context: Context): Int {
    val files = dir(context).listFiles() ?: return 0
    return files.count { wipe(it) }
  }
}
