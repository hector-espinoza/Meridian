package com.meridian.finance.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import com.meridian.finance.BuildConfig
import java.security.KeyStore
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

data class SecurityTelemetrySnapshot(
    val deviceStrongBoxSupported: Boolean,
    val biometricKeyBacking: String,
    val pepperKeyBacking: String,
    val biometricStatusLabel: String,
    val databaseCipherSpec: String,
    val keyWrapCipherSpec: String,
    val kdfSpec: String,
    val flagSecureActive: Boolean,
    val buildPostureLabel: String,
    val failedAttemptCount: Int,
    val cooldownPolicyLabel: String
)

/**
 * Inspects live Android hardware security capabilities and key-backing levels (`KeyInfo`)
 * for Meridian's Security Lab telemetry panel in Profile.
 */
class DeviceSecurityInspector(private val context: Context) {

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val BIOMETRIC_KEY_ALIAS = "meridian_vault_biometric_master_v1"
        private const val PEPPER_KEY_ALIAS = "meridian_vault_pin_pepper_v1"
    }

    fun inspect(vaultState: VaultSessionState): SecurityTelemetrySnapshot {
        val hasStrongBoxFeature = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        } else {
            false
        }

        val biometricKeyLevel = inspectSecretKeyBacking(
            alias = BIOMETRIC_KEY_ALIAS,
            algorithm = KeyProperties.KEY_ALGORITHM_AES
        )
        val pepperKeyLevel = inspectSecretKeyBacking(
            alias = PEPPER_KEY_ALIAS,
            algorithm = KeyProperties.KEY_ALGORITHM_HMAC_SHA256
        )

        val bioManager = BiometricManager.from(context)
        val bioStatus = when (bioManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)) {
            BiometricManager.BIOMETRIC_SUCCESS -> "Class 3 Strong Ready"
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "Hardware Ready (None Enrolled)"
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "No Biometric Hardware"
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "Sensor Temporarily Unavailable"
            else -> "Unavailable"
        }

        val dbSpec = if (vaultState.config.encryptionEnabled) {
            "SQLCipher 4.22 · AES-256-CBC + HMAC-SHA512 (EtM)"
        } else {
            "Standard Room SQLite (Plaintext)"
        }

        val keyWrapSpec = "AES-256-GCM (AEAD)"

        val kdfSpec = if (vaultState.config.encryptionEnabled) {
            val pepperNote = if (vaultState.config.pinSlot?.hardwarePeppered == true) {
                " + HW HMAC Pepper"
            } else {
                ""
            }
            val iters = vaultState.config.pinSlot?.iterations ?: EnvelopeCryptoEngine.DEFAULT_PBKDF2_ITERATIONS
            "PBKDF2-SHA256 (${iters / 1000}k)$pepperNote"
        } else {
            "Inactive (Vault Off)"
        }

        val debuggerAttached = Debug.isDebuggerConnected()
        val buildLabel = when {
            debuggerAttached -> "Debugger Attached"
            BuildConfig.DEBUG -> "Debug Build (API ${Build.VERSION.SDK_INT})"
            else -> "Hardened Release (API ${Build.VERSION.SDK_INT})"
        }

        return SecurityTelemetrySnapshot(
            deviceStrongBoxSupported = hasStrongBoxFeature,
            biometricKeyBacking = biometricKeyLevel,
            pepperKeyBacking = pepperKeyLevel,
            biometricStatusLabel = bioStatus,
            databaseCipherSpec = dbSpec,
            keyWrapCipherSpec = keyWrapSpec,
            kdfSpec = kdfSpec,
            flagSecureActive = vaultState.config.encryptionEnabled,
            buildPostureLabel = buildLabel,
            failedAttemptCount = vaultState.config.failedAttempts,
            cooldownPolicyLabel = "30s / 5m / 15m persistent (No auto-wipe)"
        )
    }

    @Suppress("DEPRECATION")
    private fun inspectSecretKeyBacking(alias: String, algorithm: String): String {
        return runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val key = ks.getKey(alias, null) as? SecretKey ?: return@runCatching "Not Provisioned"
            val factory = SecretKeyFactory.getInstance(algorithm, ANDROID_KEYSTORE)
            val info = factory.getKeySpec(key, KeyInfo::class.java) as KeyInfo
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                when (info.securityLevel) {
                    KeyProperties.SECURITY_LEVEL_STRONGBOX -> "StrongBox SE (Hardware)"
                    KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE (Hardware)"
                    KeyProperties.SECURITY_LEVEL_SOFTWARE -> "Software Keystore"
                    else -> "Hardware Keystore"
                }
            } else {
                if (info.isInsideSecureHardware) "TEE / StrongBox (Hardware)" else "Software Keystore"
            }
        }.getOrElse { "Unavailable" }
    }
}
