package com.meridian.finance.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * Generates and uses a non-exportable HMAC-SHA256 secret inside AndroidKeyStore (StrongBox
 * with hardware TEE fallback) to pepper the user's 6-digit PIN before PBKDF2 key derivation.
 *
 * Because this key cannot be exported from the device's security hardware, an attacker who copies
 * the encrypted database and metadata off the phone cannot perform offline GPU brute-forcing
 * against the 6-digit PIN.
 */
class HardwarePepperManager {

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val PEPPER_KEY_ALIAS = "meridian_vault_pin_pepper_v1"
        private const val HMAC_ALGORITHM = "HmacSHA256"
    }

    /**
     * Computes HMAC-SHA256(hardwarePepperKey, input) inside the device's TEE/StrongBox.
     */
    fun computeHardwareHmac(input: ByteArray): ByteArray {
        val key = getOrCreatePepperKey()
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(key)
        return mac.doFinal(input)
    }

    fun deletePepperKey() {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(PEPPER_KEY_ALIAS)) {
                ks.deleteEntry(PEPPER_KEY_ALIAS)
            }
        }
    }

    private fun getOrCreatePepperKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(PEPPER_KEY_ALIAS, null) as? SecretKey)?.let { return it }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return generateKey(useStrongBox = true)
            } catch (_: StrongBoxUnavailableException) {
                // Fall back to hardware TEE
            } catch (_: Exception) {
                // Fall back to hardware TEE
            }
        }
        return generateKey(useStrongBox = false)
    }

    private fun generateKey(useStrongBox: Boolean): SecretKey {
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            PEPPER_KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN
        ).setKeySize(256)

        if (useStrongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }
        keyGen.init(builder.build())
        return keyGen.generateKey()
    }
}
