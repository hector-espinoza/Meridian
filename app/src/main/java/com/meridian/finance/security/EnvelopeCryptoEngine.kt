package com.meridian.finance.security

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Arrays
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class WrappedPinSlot(
    val saltBase64: String,
    val iterations: Int,
    val ivBase64: String,
    val ciphertextBase64: String,
    val hardwarePeppered: Boolean = false
)

data class WrappedBiometricSlot(
    val ivBase64: String,
    val ciphertextBase64: String
)

/**
 * Pure JVM Envelope Encryption engine:
 * - Random 256-bit DEK encrypts the SQLCipher Room database.
 * - PIN slot optionally mixes the PIN + salt with a non-exportable AndroidKeyStore HMAC-SHA256
 *   hardware pepper (defeating offline GPU brute-forcing of 6-digit PINs), derives a 256-bit KEK
 *   via PBKDF2WithHmacSHA256 (210,000 iterations), and wraps the DEK with AES-256-GCM.
 * - Biometric slot wraps the SAME DEK using a hardware-backed AndroidKeyStore Cipher unlocked
 *   only via BiometricPrompt.CryptoObject.
 *
 * Neither the PIN, a PIN hash, nor the plaintext DEK is ever persisted to disk.
 */
object EnvelopeCryptoEngine {

    const val DEK_BYTES = 32
    const val SALT_BYTES = 16
    const val GCM_IV_BYTES = 12
    const val GCM_TAG_BITS = 128
    const val DEFAULT_PBKDF2_ITERATIONS = 210_000

    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"

    private val secureRandom = SecureRandom()

    fun generateRandomDek(): ByteArray {
        val dek = ByteArray(DEK_BYTES)
        secureRandom.nextBytes(dek)
        return dek
    }

    fun generateSalt(): ByteArray {
        val salt = ByteArray(SALT_BYTES)
        secureRandom.nextBytes(salt)
        return salt
    }

    fun deriveKekFromPin(
        pin: CharArray,
        salt: ByteArray,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        hardwareHmac: ((ByteArray) -> ByteArray)? = null
    ): SecretKey {
        val kdfInputChars: CharArray = if (hardwareHmac != null) {
            deriveHardwarePepperedChars(pin, salt, hardwareHmac)
        } else {
            pin.copyOf()
        }

        val spec = PBEKeySpec(kdfInputChars, salt, iterations, DEK_BYTES * 8)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            val keyBytes = factory.generateSecret(spec).encoded
            try {
                SecretKeySpec(keyBytes, "AES")
            } finally {
                zeroize(keyBytes)
            }
        } finally {
            spec.clearPassword()
            zeroize(kdfInputChars)
        }
    }

    fun wrapDekWithPin(
        dek: ByteArray,
        pin: CharArray,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        hardwareHmac: ((ByteArray) -> ByteArray)? = null
    ): WrappedPinSlot {
        val salt = generateSalt()
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        val kek = deriveKekFromPin(pin, salt, iterations, hardwareHmac)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, kek, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(dek)
        return WrappedPinSlot(
            saltBase64 = encodeBase64(salt),
            iterations = iterations,
            ivBase64 = encodeBase64(iv),
            ciphertextBase64 = encodeBase64(ciphertext),
            hardwarePeppered = hardwareHmac != null
        )
    }

    /**
     * Unwraps the DEK from the PIN slot. Throws AEADBadTagException if the PIN is incorrect,
     * the hardware pepper does not match, or the stored ciphertext/IV was tampered with.
     */
    fun unwrapDekWithPin(
        slot: WrappedPinSlot,
        pin: CharArray,
        hardwareHmac: ((ByteArray) -> ByteArray)? = null
    ): ByteArray {
        val salt = decodeBase64(slot.saltBase64)
        val iv = decodeBase64(slot.ivBase64)
        val ciphertext = decodeBase64(slot.ciphertextBase64)
        val effectiveHmac = if (slot.hardwarePeppered) {
            requireNotNull(hardwareHmac) { "Hardware pepper key required to unwrap this PIN slot" }
        } else {
            null
        }
        val kek = deriveKekFromPin(pin, salt, slot.iterations, effectiveHmac)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    /**
     * Wraps the DEK using an already-authenticated AndroidKeyStore Cipher from BiometricPrompt.CryptoObject.
     */
    fun wrapDekWithHardwareCipher(dek: ByteArray, encryptCipher: Cipher): WrappedBiometricSlot {
        val iv = encryptCipher.iv
        val ciphertext = encryptCipher.doFinal(dek)
        return WrappedBiometricSlot(
            ivBase64 = encodeBase64(iv),
            ciphertextBase64 = encodeBase64(ciphertext)
        )
    }

    /**
     * Unwraps the DEK using an already-authenticated AndroidKeyStore Cipher from BiometricPrompt.CryptoObject.
     */
    fun unwrapDekWithHardwareCipher(slot: WrappedBiometricSlot, decryptCipher: Cipher): ByteArray {
        val ciphertext = decodeBase64(slot.ciphertextBase64)
        return decryptCipher.doFinal(ciphertext)
    }

    /**
     * Converts raw 32-byte DEK into SQLCipher's `x'...'` hex-key literal format.
     */
    fun toSqlCipherHexKey(dek: ByteArray): String {
        val sb = StringBuilder(dek.size * 2 + 3)
        sb.append("x'")
        for (b in dek) {
            sb.append(String.format("%02x", b))
        }
        sb.append('\'')
        return sb.toString()
    }

    /**
     * Converts raw 32-byte DEK into an unambiguous 64-char lowercase hex ASCII passphrase
     * (full 256-bit entropy, zero quote characters) used identically by SupportOpenHelperFactory
     * and SQLCipher ATTACH DATABASE migrations.
     */
    fun toSqlCipherPassphrase(dek: ByteArray): String {
        val sb = StringBuilder(dek.size * 2)
        for (b in dek) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    /**
     * Encodes the 32-byte DEK as ASCII hex bytes for SQLCipher nativeKey / SupportOpenHelperFactory.
     */
    fun toSqlCipherKeyBytes(dek: ByteArray): ByteArray =
        toSqlCipherPassphrase(dek).toByteArray(StandardCharsets.US_ASCII)

    /**
     * Computes persistent progressive anti-brute-force cooldown duration in seconds after repeated
     * wrong PINs (5–6 -> 30s, 7–8 -> 5m, 9+ -> 15m). Never wipes user data.
     */
    fun computeLockoutSeconds(failedAttempts: Int): Long {
        return when {
            failedAttempts < 5 -> 0L
            failedAttempts <= 6 -> 30L
            failedAttempts <= 8 -> 300L
            else -> 900L
        }
    }

    private fun deriveHardwarePepperedChars(
        pin: CharArray,
        salt: ByteArray,
        hardwareHmac: (ByteArray) -> ByteArray
    ): CharArray {
        val encodedPin: ByteBuffer = StandardCharsets.UTF_8.encode(CharBuffer.wrap(pin))
        val pinBytes = ByteArray(encodedPin.remaining()).also { encodedPin.get(it) }
        val combined = ByteArray(pinBytes.size + salt.size)
        System.arraycopy(pinBytes, 0, combined, 0, pinBytes.size)
        System.arraycopy(salt, 0, combined, pinBytes.size, salt.size)

        var macBytes: ByteArray? = null
        return try {
            macBytes = hardwareHmac(combined)
            bytesToHexChars(macBytes)
        } finally {
            zeroize(pinBytes)
            zeroize(combined)
            zeroize(macBytes)
            if (encodedPin.hasArray()) zeroize(encodedPin.array())
        }
    }

    private fun bytesToHexChars(bytes: ByteArray): CharArray {
        val hexDigits = charArrayOf(
            '0', '1', '2', '3', '4', '5', '6', '7',
            '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'
        )
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hexDigits[v ushr 4]
            out[i * 2 + 1] = hexDigits[v and 0x0F]
        }
        return out
    }

    fun zeroize(bytes: ByteArray?) {
        if (bytes != null) Arrays.fill(bytes, 0.toByte())
    }

    fun zeroize(chars: CharArray?) {
        if (chars != null) Arrays.fill(chars, '\u0000')
    }

    fun encodeBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun decodeBase64(value: String): ByteArray = Base64.getDecoder().decode(value)
}
