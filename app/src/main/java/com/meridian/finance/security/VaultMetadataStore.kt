package com.meridian.finance.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "meridian_vault_metadata"
)

data class VaultConfig(
    val encryptionEnabled: Boolean = false,
    val biometricEnabled: Boolean = false,
    val biometricInvalidated: Boolean = false,
    val pinSlot: WrappedPinSlot? = null,
    val biometricSlot: WrappedBiometricSlot? = null,
    val screenPrivacyEnabled: Boolean = false,
    val autoLockSeconds: Int = 60,
    val failedAttempts: Int = 0,
    val lockoutUntilEpochMs: Long = 0L
)

/**
 * Persists strictly public/encrypted vault metadata: PBKDF2 salt, iteration count,
 * AES-GCM wrapped key slots, and lock preferences. Never stores plaintext PINs or raw DEKs.
 */
class VaultMetadataStore(private val context: Context) {

    private object Keys {
        val ENCRYPTION_ENABLED = booleanPreferencesKey("encryption_enabled")
        val BIOMETRIC_ENABLED = booleanPreferencesKey("biometric_enabled")
        val BIOMETRIC_INVALIDATED = booleanPreferencesKey("biometric_invalidated")

        val PIN_SALT = stringPreferencesKey("pin_salt")
        val PIN_ITERATIONS = intPreferencesKey("pin_iterations")
        val PIN_IV = stringPreferencesKey("pin_iv")
        val PIN_CIPHERTEXT = stringPreferencesKey("pin_ciphertext")
        val PIN_HARDWARE_PEPPERED = booleanPreferencesKey("pin_hardware_peppered")

        val BIO_IV = stringPreferencesKey("bio_iv")
        val BIO_CIPHERTEXT = stringPreferencesKey("bio_ciphertext")

        val SCREEN_PRIVACY = booleanPreferencesKey("screen_privacy")
        val AUTO_LOCK_SECONDS = intPreferencesKey("auto_lock_seconds")
        val FAILED_ATTEMPTS = intPreferencesKey("failed_attempts")
        val LOCKOUT_UNTIL_MS = longPreferencesKey("lockout_until_ms")
    }

    val config: Flow<VaultConfig> = context.vaultDataStore.data.map { prefs ->
        val pinSalt = prefs[Keys.PIN_SALT]
        val pinIv = prefs[Keys.PIN_IV]
        val pinCipher = prefs[Keys.PIN_CIPHERTEXT]
        val pinSlot = if (!pinSalt.isNullOrBlank() && !pinIv.isNullOrBlank() && !pinCipher.isNullOrBlank()) {
            WrappedPinSlot(
                saltBase64 = pinSalt,
                iterations = prefs[Keys.PIN_ITERATIONS] ?: EnvelopeCryptoEngine.DEFAULT_PBKDF2_ITERATIONS,
                ivBase64 = pinIv,
                ciphertextBase64 = pinCipher,
                hardwarePeppered = prefs[Keys.PIN_HARDWARE_PEPPERED] ?: false
            )
        } else {
            null
        }

        val bioIv = prefs[Keys.BIO_IV]
        val bioCipher = prefs[Keys.BIO_CIPHERTEXT]
        val bioSlot = if (!bioIv.isNullOrBlank() && !bioCipher.isNullOrBlank()) {
            WrappedBiometricSlot(ivBase64 = bioIv, ciphertextBase64 = bioCipher)
        } else {
            null
        }

        VaultConfig(
            encryptionEnabled = prefs[Keys.ENCRYPTION_ENABLED] ?: false,
            biometricEnabled = (prefs[Keys.BIOMETRIC_ENABLED] ?: false) && bioSlot != null,
            biometricInvalidated = prefs[Keys.BIOMETRIC_INVALIDATED] ?: false,
            pinSlot = pinSlot,
            biometricSlot = bioSlot,
            screenPrivacyEnabled = prefs[Keys.SCREEN_PRIVACY] ?: false,
            autoLockSeconds = prefs[Keys.AUTO_LOCK_SECONDS] ?: 60,
            failedAttempts = prefs[Keys.FAILED_ATTEMPTS] ?: 0,
            lockoutUntilEpochMs = prefs[Keys.LOCKOUT_UNTIL_MS] ?: 0L
        )
    }

    suspend fun getConfigOnce(): VaultConfig = config.first()

    suspend fun saveEnabledVault(pinSlot: WrappedPinSlot, screenPrivacy: Boolean = true) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.ENCRYPTION_ENABLED] = true
            prefs[Keys.PIN_SALT] = pinSlot.saltBase64
            prefs[Keys.PIN_ITERATIONS] = pinSlot.iterations
            prefs[Keys.PIN_IV] = pinSlot.ivBase64
            prefs[Keys.PIN_CIPHERTEXT] = pinSlot.ciphertextBase64
            prefs[Keys.PIN_HARDWARE_PEPPERED] = pinSlot.hardwarePeppered
            prefs[Keys.SCREEN_PRIVACY] = screenPrivacy
            prefs[Keys.FAILED_ATTEMPTS] = 0
            prefs[Keys.LOCKOUT_UNTIL_MS] = 0L
        }
    }

    suspend fun updatePinSlot(pinSlot: WrappedPinSlot) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.PIN_SALT] = pinSlot.saltBase64
            prefs[Keys.PIN_ITERATIONS] = pinSlot.iterations
            prefs[Keys.PIN_IV] = pinSlot.ivBase64
            prefs[Keys.PIN_CIPHERTEXT] = pinSlot.ciphertextBase64
            prefs[Keys.PIN_HARDWARE_PEPPERED] = pinSlot.hardwarePeppered
            prefs[Keys.FAILED_ATTEMPTS] = 0
            prefs[Keys.LOCKOUT_UNTIL_MS] = 0L
        }
    }

    suspend fun saveBiometricSlot(slot: WrappedBiometricSlot) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.BIOMETRIC_ENABLED] = true
            prefs[Keys.BIOMETRIC_INVALIDATED] = false
            prefs[Keys.BIO_IV] = slot.ivBase64
            prefs[Keys.BIO_CIPHERTEXT] = slot.ciphertextBase64
        }
    }

    suspend fun clearBiometricSlot(markInvalidated: Boolean = false) {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.BIOMETRIC_ENABLED] = false
            prefs[Keys.BIOMETRIC_INVALIDATED] = markInvalidated
            prefs.remove(Keys.BIO_IV)
            prefs.remove(Keys.BIO_CIPHERTEXT)
        }
    }

    suspend fun clearVaultOnDisable() {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.ENCRYPTION_ENABLED] = false
            prefs[Keys.BIOMETRIC_ENABLED] = false
            prefs[Keys.BIOMETRIC_INVALIDATED] = false
            prefs[Keys.SCREEN_PRIVACY] = false
            prefs[Keys.FAILED_ATTEMPTS] = 0
            prefs[Keys.LOCKOUT_UNTIL_MS] = 0L
            prefs.remove(Keys.PIN_SALT)
            prefs.remove(Keys.PIN_ITERATIONS)
            prefs.remove(Keys.PIN_IV)
            prefs.remove(Keys.PIN_CIPHERTEXT)
            prefs.remove(Keys.PIN_HARDWARE_PEPPERED)
            prefs.remove(Keys.BIO_IV)
            prefs.remove(Keys.BIO_CIPHERTEXT)
        }
    }

    suspend fun setScreenPrivacy(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.SCREEN_PRIVACY] = enabled }
    }

    suspend fun setAutoLockSeconds(seconds: Int) {
        context.vaultDataStore.edit { it[Keys.AUTO_LOCK_SECONDS] = seconds.coerceIn(0, 600) }
    }

    suspend fun recordFailedPinAttempt(nowMs: Long): Long {
        var lockoutUntil = 0L
        context.vaultDataStore.edit { prefs ->
            val attempts = (prefs[Keys.FAILED_ATTEMPTS] ?: 0) + 1
            prefs[Keys.FAILED_ATTEMPTS] = attempts
            val lockoutSec = EnvelopeCryptoEngine.computeLockoutSeconds(attempts)
            if (lockoutSec > 0L) {
                lockoutUntil = nowMs + lockoutSec * 1000L
                prefs[Keys.LOCKOUT_UNTIL_MS] = lockoutUntil
            }
        }
        return lockoutUntil
    }

    suspend fun resetFailedAttempts() {
        context.vaultDataStore.edit { prefs ->
            prefs[Keys.FAILED_ATTEMPTS] = 0
            prefs[Keys.LOCKOUT_UNTIL_MS] = 0L
        }
    }
}
