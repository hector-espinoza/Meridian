package com.meridian.finance.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

sealed interface CipherInitResult {
    data class Ready(val cipher: Cipher) : CipherInitResult
    data object KeyInvalidated : CipherInitResult
    data class Error(val message: String) : CipherInitResult
}

/**
 * Manages a hardware-backed AES-256-GCM key in AndroidKeyStore bound to Class 3 strong biometrics
 * (fingerprint / 3D face). The key cannot be used for encryption or decryption until the device's
 * TEE/StrongBox validates a live biometric scan via BiometricPrompt.CryptoObject.
 */
class BiometricKeystoreManager(private val context: Context) {

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val BIOMETRIC_KEY_ALIAS = "meridian_vault_biometric_master_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }

    fun isStrongBiometricAvailable(): Boolean {
        val manager = BiometricManager.from(context)
        return manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    fun createEncryptCipherForEnrollment(): CipherInitResult {
        return try {
            deleteKey()
            val secretKey = generateHardwareBiometricKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            CipherInitResult.Ready(cipher)
        } catch (e: Exception) {
            CipherInitResult.Error(e.message ?: "Unable to initialize biometric hardware key")
        }
    }

    fun createDecryptCipher(ivBase64: String): CipherInitResult {
        return try {
            val secretKey = loadExistingKey() ?: return CipherInitResult.KeyInvalidated
            val iv = EnvelopeCryptoEngine.decodeBase64(ivBase64)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey,
                GCMParameterSpec(EnvelopeCryptoEngine.GCM_TAG_BITS, iv)
            )
            CipherInitResult.Ready(cipher)
        } catch (_: KeyPermanentlyInvalidatedException) {
            // Occurs if user added/removed a fingerprint in Android OS settings
            deleteKey()
            CipherInitResult.KeyInvalidated
        } catch (e: Exception) {
            CipherInitResult.Error(e.message ?: "Biometric decryption unavailable")
        }
    }

    fun deleteKey() {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(BIOMETRIC_KEY_ALIAS)) {
                ks.deleteEntry(BIOMETRIC_KEY_ALIAS)
            }
        }
    }

    fun authenticateWithCrypto(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        negativeButtonText: String,
        cipher: Cipher,
        onSuccess: (Cipher) -> Unit,
        onError: (String) -> Unit
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                val authenticatedCipher = result.cryptoObject?.cipher
                if (authenticatedCipher != null) {
                    onSuccess(authenticatedCipher)
                } else {
                    onError("Hardware crypto session missing after biometric verification")
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                    errorCode != BiometricPrompt.ERROR_USER_CANCELED
                ) {
                    onError(errString.toString())
                }
            }

            override fun onAuthenticationFailed() {
                // System prompt already displays retry feedback
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText(negativeButtonText)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()

        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))
    }

    private fun loadExistingKey(): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return ks.getKey(BIOMETRIC_KEY_ALIAS, null) as? SecretKey
    }

    private fun generateHardwareBiometricKey(): SecretKey {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return buildAndGenerateKey(useStrongBox = true)
            } catch (_: StrongBoxUnavailableException) {
                // Fall back cleanly to hardware TEE if dedicated StrongBox chip is absent
            } catch (_: Exception) {
                // Some emulators/devices reject StrongBox spec; fall back to TEE
            }
        }
        return buildAndGenerateKey(useStrongBox = false)
    }

    @Suppress("DEPRECATION")
    private fun buildAndGenerateKey(useStrongBox: Boolean): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            BIOMETRIC_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                0, // Require fresh biometric verification for every cipher unlock
                KeyProperties.AUTH_BIOMETRIC_STRONG
            )
        } else {
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }

        keyGenerator.init(builder.build())
        return keyGenerator.generateKey()
    }
}
