package com.ghostpin.app.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class EncryptedBackupEnvelope(
    val format: String = FORMAT_ID,
    val version: Int = 1,
    val kdf: String = "PBKDF2WithHmacSHA256",
    val iterations: Int = DEFAULT_ITERATIONS,
    val saltBase64: String,
    val ivBase64: String,
    val cipherTextBase64: String
) {
    companion object {
        const val FORMAT_ID = "ghostpin-encrypted-backup"
        const val DEFAULT_ITERATIONS = 120_000
    }
}

/**
 * Pure JVM PBKDF2WithHmacSHA256 + AES-256-GCM encrypted `.gpbackup` envelope codec.
 */
object BackupCrypto {

    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun isEncrypted(raw: String): Boolean =
        raw.contains("\"format\"") && raw.contains(EncryptedBackupEnvelope.FORMAT_ID)

    fun encrypt(plainText: String, passphrase: String): String {
        require(passphrase.isNotEmpty()) { "Passphrase cannot be empty" }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }

        val key = deriveKey(passphrase, salt, EncryptedBackupEnvelope.DEFAULT_ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))

        val envelope = EncryptedBackupEnvelope(
            saltBase64 = Base64.getEncoder().encodeToString(salt),
            ivBase64 = Base64.getEncoder().encodeToString(iv),
            cipherTextBase64 = Base64.getEncoder().encodeToString(cipherBytes)
        )
        return json.encodeToString(EncryptedBackupEnvelope.serializer(), envelope)
    }

    fun decrypt(rawEnvelope: String, passphrase: String): Result<String> = runCatching {
        require(passphrase.isNotEmpty()) { "Passphrase is required to decrypt this backup" }
        val envelope = json.decodeFromString(EncryptedBackupEnvelope.serializer(), rawEnvelope)
        require(envelope.format == EncryptedBackupEnvelope.FORMAT_ID) { "Unsupported backup envelope format" }
        require(envelope.iterations in 10_000..1_000_000) { "Invalid KDF iteration count" }

        val salt = Base64.getDecoder().decode(envelope.saltBase64)
        val iv = Base64.getDecoder().decode(envelope.ivBase64)
        val cipherBytes = Base64.getDecoder().decode(envelope.cipherTextBase64)

        val key = deriveKey(passphrase, salt, envelope.iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(cipherBytes)
        String(plainBytes, StandardCharsets.UTF_8)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES")
    }
}
