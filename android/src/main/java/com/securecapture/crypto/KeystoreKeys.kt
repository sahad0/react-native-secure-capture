package com.securecapture.crypto

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * The two Keystore keys that wrap per-file data keys.
 *
 * Device key: AES-256-GCM, usable whenever the app runs. Wrapping and
 * unwrapping happen inside the Keystore.
 *
 * Biometric key: RSA-2048 pair. Wrapping uses the public key, which needs no
 * authentication, so saving a protected file does not show a prompt. The
 * private key can only be used through a BiometricPrompt CryptoObject after a
 * strong biometric match, and it is invalidated when biometrics change.
 *
 * Both are created in StrongBox when the device has one.
 */
object KeystoreKeys {
  private const val KEYSTORE = "AndroidKeyStore"
  private const val DEVICE_ALIAS = "react-native-secure-capture.device.v1"
  private const val BIOMETRIC_ALIAS = "react-native-secure-capture.biometric.v1"
  private const val AES_GCM = "AES/GCM/NoPadding"
  private const val RSA_OAEP = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"
  private const val IV_BYTES = 12

  // Keystore only supports SHA-1 for MGF1 on many devices, so pin it explicitly
  // on both sides instead of relying on provider defaults.
  private val OAEP_SPEC = OAEPParameterSpec(
    "SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT
  )

  private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

  // ---- device key ----

  @Synchronized
  private fun deviceKey(): SecretKey {
    (keyStore().getKey(DEVICE_ALIAS, null) as? SecretKey)?.let { return it }
    return withStrongBoxFallback { strongBox ->
      val spec = KeyGenParameterSpec.Builder(
        DEVICE_ALIAS,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
      )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .apply { if (strongBox) setIsStrongBoxBacked(true) }
        .build()
      KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        .apply { init(spec) }
        .generateKey()
    }
  }

  /** Returns IV (12 bytes) + ciphertext + tag. */
  fun wrapWithDeviceKey(dataKey: ByteArray): ByteArray {
    val cipher = Cipher.getInstance(AES_GCM)
    cipher.init(Cipher.ENCRYPT_MODE, deviceKey())
    return cipher.iv + cipher.doFinal(dataKey)
  }

  fun unwrapWithDeviceKey(wrapped: ByteArray): ByteArray {
    val cipher = Cipher.getInstance(AES_GCM)
    cipher.init(
      Cipher.DECRYPT_MODE,
      deviceKey(),
      GCMParameterSpec(128, wrapped, 0, IV_BYTES)
    )
    return cipher.doFinal(wrapped, IV_BYTES, wrapped.size - IV_BYTES)
  }

  // ---- biometric key ----

  @Synchronized
  private fun ensureBiometricKey() {
    if (keyStore().containsAlias(BIOMETRIC_ALIAS)) return
    withStrongBoxFallback { strongBox ->
      val builder = KeyGenParameterSpec.Builder(
        BIOMETRIC_ALIAS,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
      )
        .setKeySize(2048)
        .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
        .setUserAuthenticationRequired(true)
        .setInvalidatedByBiometricEnrollment(true)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // 0 = every use needs a fresh biometric match.
        builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
      } else {
        @Suppress("DEPRECATION")
        builder.setUserAuthenticationValidityDurationSeconds(-1)
      }
      if (strongBox) builder.setIsStrongBoxBacked(true)
      KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE)
        .apply { initialize(builder.build()) }
        .generateKeyPair()
    }
  }

  fun wrapWithBiometricKey(dataKey: ByteArray): ByteArray {
    ensureBiometricKey()
    val certKey = keyStore().getCertificate(BIOMETRIC_ALIAS).publicKey
    // Copy the public key out of the Keystore provider. Public key operations
    // do not need auth, and running them in software avoids provider quirks.
    val publicKey = KeyFactory.getInstance(certKey.algorithm)
      .generatePublic(X509EncodedKeySpec(certKey.encoded))
    val cipher = Cipher.getInstance(RSA_OAEP)
    cipher.init(Cipher.ENCRYPT_MODE, publicKey, OAEP_SPEC)
    return cipher.doFinal(dataKey)
  }

  /**
   * A cipher ready to unwrap a biometric-protected data key. Pass it to
   * BiometricPrompt as a CryptoObject; call doFinal only after success.
   * Throws KeyPermanentlyInvalidatedException if biometrics changed.
   */
  fun biometricUnwrapCipher(): Cipher {
    val key = keyStore().getKey(BIOMETRIC_ALIAS, null) as? PrivateKey
      ?: throw IllegalStateException("biometric key missing")
    return Cipher.getInstance(RSA_OAEP).apply { init(Cipher.DECRYPT_MODE, key, OAEP_SPEC) }
  }

  private fun <T> withStrongBoxFallback(create: (strongBox: Boolean) -> T): T {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      try {
        return create(true)
      } catch (_: StrongBoxUnavailableException) {
        // fall through to TEE
      }
    }
    return create(false)
  }
}
