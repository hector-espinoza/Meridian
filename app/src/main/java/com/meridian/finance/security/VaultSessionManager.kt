package com.meridian.finance.security

import android.content.Context
import com.meridian.finance.data.local.MeridianDatabase
import com.meridian.finance.data.repository.LiveMarketMemoryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher

data class VaultSessionState(
    val isReady: Boolean = false,
    val config: VaultConfig = VaultConfig(),
    val isLocked: Boolean = false,
    val biometricAvailable: Boolean = false,
    val isBusy: Boolean = false,
    val errorMessage: String? = null
)

sealed interface UnlockOutcome {
    data object Success : UnlockOutcome
    data class WrongPin(val remainingAttemptsBeforeLockout: Int, val lockoutSeconds: Long) : UnlockOutcome
    data class LockedOut(val remainingSeconds: Long) : UnlockOutcome
    data object BiometricInvalidated : UnlockOutcome
    data class Failure(val message: String) : UnlockOutcome
}

/**
 * Coordinates the encrypted vault lifecycle:
 * - Holds the unwrapped 256-bit DEK strictly in RAM while unlocked.
 * - Opens/closes the SQLCipher Room database dynamically on unlock/lock.
 * - Zeroes DEK bytes and clears ephemeral live market memory whenever locked.
 * - Enforces background auto-lock timeouts and PIN/Biometric AuthZ verification.
 */
class VaultSessionManager(
    private val context: Context,
    private val metadataStore: VaultMetadataStore,
    val biometricManager: BiometricKeystoreManager,
    private val hardwarePepperManager: HardwarePepperManager,
    private val liveMemoryStore: LiveMarketMemoryStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lockMutex = Mutex()

    @Volatile
    private var activeDek: ByteArray? = null

    @Volatile
    private var backgroundedAtEpochMs: Long = 0L

    private val _activeDatabase = MutableStateFlow<MeridianDatabase?>(null)
    val activeDatabase: StateFlow<MeridianDatabase?> = _activeDatabase.asStateFlow()

    private val _sessionState = MutableStateFlow(VaultSessionState())
    val sessionState: StateFlow<VaultSessionState> = _sessionState.asStateFlow()

    init {
        scope.launch {
            val initialConfig = metadataStore.getConfigOnce()
            val bioAvailable = biometricManager.isStrongBiometricAvailable()

            if (!initialConfig.encryptionEnabled) {
                val plainDb = withContext(Dispatchers.IO) { MeridianDatabase.open(context, null) }
                _activeDatabase.value = plainDb
                _sessionState.value = VaultSessionState(
                    isReady = true,
                    config = initialConfig,
                    isLocked = false,
                    biometricAvailable = bioAvailable
                )
            } else {
                _sessionState.value = VaultSessionState(
                    isReady = true,
                    config = initialConfig,
                    isLocked = true,
                    biometricAvailable = bioAvailable
                )
            }

            metadataStore.config.collect { cfg ->
                _sessionState.update { current ->
                    current.copy(
                        config = cfg,
                        biometricAvailable = biometricManager.isStrongBiometricAvailable(),
                        isLocked = cfg.encryptionEnabled && activeDek == null
                    )
                }
            }
        }
    }

    /**
     * Enables full SQLCipher encryption by generating a random 256-bit DEK, wrapping it
     * under a hardware-peppered PBKDF2 KEK derived from [pin], and atomically migrating Room.
     */
    suspend fun enableEncryptionWithPin(pin: CharArray): Result<Unit> = lockMutex.withLock {
        _sessionState.update { it.copy(isBusy = true, errorMessage = null) }
        return try {
            val dek = EnvelopeCryptoEngine.generateRandomDek()
            val pinSlot = withContext(Dispatchers.Default) {
                EnvelopeCryptoEngine.wrapDekWithPin(
                    dek = dek,
                    pin = pin,
                    hardwareHmac = hardwarePepperManager::computeHardwareHmac
                )
            }

            // Close plaintext DB before atomic SQLCipher migration
            withContext(Dispatchers.IO) {
                _activeDatabase.value?.close()
                _activeDatabase.value = null
                SqlCipherMigrator.migratePlaintextToEncrypted(context, dek)
            }

            val encryptedDb = withContext(Dispatchers.IO) {
                val db = MeridianDatabase.open(context, dek)
                // Verify Room + SQLCipher open the migrated schema cleanly before flipping vault metadata
                db.openHelper.readableDatabase
                db
            }
            metadataStore.saveEnabledVault(pinSlot = pinSlot, screenPrivacy = true)
            replaceActiveDek(dek)
            _activeDatabase.value = encryptedDb
            _sessionState.update { it.copy(isBusy = false, isLocked = false, errorMessage = null) }
            Result.success(Unit)
        } catch (e: Exception) {
            // Reopen plaintext DB if migration failed before swap
            if (_activeDatabase.value == null && !metadataStore.getConfigOnce().encryptionEnabled) {
                _activeDatabase.value = withContext(Dispatchers.IO) { MeridianDatabase.open(context, null) }
            }
            _sessionState.update { it.copy(isBusy = false, errorMessage = e.message) }
            Result.failure(e)
        } finally {
            EnvelopeCryptoEngine.zeroize(pin)
        }
    }

    suspend fun unlockWithPin(pin: CharArray): UnlockOutcome = lockMutex.withLock {
        val cfg = metadataStore.getConfigOnce()
        val slot = cfg.pinSlot ?: return UnlockOutcome.Failure("Vault PIN slot missing")
        val now = System.currentTimeMillis()
        if (cfg.lockoutUntilEpochMs > now) {
            val rem = ((cfg.lockoutUntilEpochMs - now) / 1000L).coerceAtLeast(1L)
            return UnlockOutcome.LockedOut(rem)
        }

        _sessionState.update { it.copy(isBusy = true, errorMessage = null) }
        return try {
            val dek = withContext(Dispatchers.Default) {
                EnvelopeCryptoEngine.unwrapDekWithPin(
                    slot = slot,
                    pin = pin,
                    hardwareHmac = hardwarePepperManager::computeHardwareHmac
                )
            }
            val db = withContext(Dispatchers.IO) { MeridianDatabase.open(context, dek) }
            // Verify SQLCipher key opens schema cleanly
            withContext(Dispatchers.IO) { db.openHelper.readableDatabase }

            metadataStore.resetFailedAttempts()
            replaceActiveDek(dek)
            _activeDatabase.value = db
            _sessionState.update { it.copy(isBusy = false, isLocked = false, errorMessage = null) }
            UnlockOutcome.Success
        } catch (_: AEADBadTagException) {
            val lockoutUntil = metadataStore.recordFailedPinAttempt(now)
            val updated = metadataStore.getConfigOnce()
            val lockoutSec = if (lockoutUntil > now) ((lockoutUntil - now) / 1000L).coerceAtLeast(1L) else 0L
            val remainingBeforeLockout = (5 - updated.failedAttempts).coerceAtLeast(0)
            val msg = if (lockoutSec > 0L) {
                "Too many attempts. Try again in ${lockoutSec}s."
            } else {
                "Incorrect PIN ($remainingBeforeLockout attempts before cooldown)"
            }
            _sessionState.update { it.copy(isBusy = false, errorMessage = msg) }
            UnlockOutcome.WrongPin(remainingBeforeLockout, lockoutSec)
        } catch (e: Exception) {
            _sessionState.update { it.copy(isBusy = false, errorMessage = e.message ?: "Unlock failed") }
            UnlockOutcome.Failure(e.message ?: "Unlock failed")
        } finally {
            EnvelopeCryptoEngine.zeroize(pin)
        }
    }

    fun prepareBiometricEnrollmentCipher(): CipherInitResult {
        if (activeDek == null) return CipherInitResult.Error("Unlock vault before enabling fingerprint")
        return biometricManager.createEncryptCipherForEnrollment()
    }

    suspend fun completeBiometricEnrollment(authenticatedCipher: Cipher): Result<Unit> = lockMutex.withLock {
        val dek = activeDek ?: return Result.failure(IllegalStateException("Vault is locked"))
        return try {
            val slot = EnvelopeCryptoEngine.wrapDekWithHardwareCipher(dek, authenticatedCipher)
            metadataStore.saveBiometricSlot(slot)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun prepareBiometricUnlockCipher(): CipherInitResult {
        val cfg = metadataStore.getConfigOnce()
        val bioSlot = cfg.biometricSlot ?: return CipherInitResult.Error("Fingerprint not enrolled")
        val init = biometricManager.createDecryptCipher(bioSlot.ivBase64)
        if (init is CipherInitResult.KeyInvalidated) {
            metadataStore.clearBiometricSlot(markInvalidated = true)
        }
        return init
    }

    suspend fun completeBiometricUnlock(authenticatedCipher: Cipher): UnlockOutcome = lockMutex.withLock {
        val cfg = metadataStore.getConfigOnce()
        val bioSlot = cfg.biometricSlot ?: return UnlockOutcome.Failure("Biometric slot unavailable")
        _sessionState.update { it.copy(isBusy = true, errorMessage = null) }
        return try {
            val dek = withContext(Dispatchers.Default) {
                EnvelopeCryptoEngine.unwrapDekWithHardwareCipher(bioSlot, authenticatedCipher)
            }
            val db = withContext(Dispatchers.IO) { MeridianDatabase.open(context, dek) }
            withContext(Dispatchers.IO) { db.openHelper.readableDatabase }

            metadataStore.resetFailedAttempts()
            replaceActiveDek(dek)
            _activeDatabase.value = db
            _sessionState.update { it.copy(isBusy = false, isLocked = false, errorMessage = null) }
            UnlockOutcome.Success
        } catch (e: Exception) {
            _sessionState.update { it.copy(isBusy = false, errorMessage = e.message ?: "Biometric unlock failed") }
            UnlockOutcome.Failure(e.message ?: "Biometric unlock failed")
        }
    }

    /**
     * AuthZ check: re-verifies the user's PIN by unwrapping the PIN slot before high-impact
     * operations (changing PIN, disabling encryption, resetting holdings).
     */
    suspend fun verifyPinForAuthZ(pin: CharArray): Boolean {
        val slot = metadataStore.getConfigOnce().pinSlot ?: return false
        return try {
            val candidate = withContext(Dispatchers.Default) {
                EnvelopeCryptoEngine.unwrapDekWithPin(
                    slot = slot,
                    pin = pin,
                    hardwareHmac = hardwarePepperManager::computeHardwareHmac
                )
            }
            EnvelopeCryptoEngine.zeroize(candidate)
            true
        } catch (_: Exception) {
            false
        } finally {
            EnvelopeCryptoEngine.zeroize(pin)
        }
    }

    /**
     * Envelope Encryption benefit: changing PIN only re-wraps the existing DEK with a fresh
     * PBKDF2 salt & IV — no need to re-encrypt the entire SQLite database.
     */
    suspend fun changePin(currentPin: CharArray, newPin: CharArray): Result<Unit> = lockMutex.withLock {
        val dek = activeDek ?: return Result.failure(IllegalStateException("Vault is locked"))
        return try {
            val verified = verifyPinForAuthZ(currentPin.copyOf())
            if (!verified) {
                return Result.failure(IllegalArgumentException("Current PIN is incorrect"))
            }
            val newSlot = withContext(Dispatchers.Default) {
                EnvelopeCryptoEngine.wrapDekWithPin(
                    dek = dek,
                    pin = newPin,
                    hardwareHmac = hardwarePepperManager::computeHardwareHmac
                )
            }
            metadataStore.updatePinSlot(newSlot)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            EnvelopeCryptoEngine.zeroize(currentPin)
            EnvelopeCryptoEngine.zeroize(newPin)
        }
    }

    suspend fun disableBiometricSlot() = lockMutex.withLock {
        biometricManager.deleteKey()
        metadataStore.clearBiometricSlot(markInvalidated = false)
    }

    /**
     * Migrates the SQLCipher database back to plaintext Room storage and clears vault keys.
     * Caller must verify AuthZ (PIN or Biometric) before invoking.
     */
    suspend fun disableEncryption(): Result<Unit> = lockMutex.withLock {
        val dek = activeDek ?: return Result.failure(IllegalStateException("Vault must be unlocked"))
        _sessionState.update { it.copy(isBusy = true, errorMessage = null) }
        return try {
            val dekCopy = dek.copyOf()
            try {
                withContext(Dispatchers.IO) {
                    _activeDatabase.value?.close()
                    _activeDatabase.value = null
                    SqlCipherMigrator.migrateEncryptedToPlaintext(context, dekCopy)
                }
            } finally {
                EnvelopeCryptoEngine.zeroize(dekCopy)
            }

            biometricManager.deleteKey()
            hardwarePepperManager.deletePepperKey()
            metadataStore.clearVaultOnDisable()
            clearActiveDek()

            val plainDb = withContext(Dispatchers.IO) { MeridianDatabase.open(context, null) }
            _activeDatabase.value = plainDb
            _sessionState.update { it.copy(isBusy = false, isLocked = false, errorMessage = null) }
            Result.success(Unit)
        } catch (e: Exception) {
            _sessionState.update { it.copy(isBusy = false, errorMessage = e.message) }
            Result.failure(e)
        }
    }

    suspend fun lockNow(): Unit = lockMutex.withLock {
        if (!metadataStore.getConfigOnce().encryptionEnabled) return@withLock
        withContext(Dispatchers.IO) {
            _activeDatabase.value?.close()
            _activeDatabase.value = null
        }
        clearActiveDek()
        liveMemoryStore.clearLiveData()
        _sessionState.update { it.copy(isLocked = true, errorMessage = null) }
    }

    fun onAppBackgrounded() {
        val cfg = _sessionState.value.config
        if (!cfg.encryptionEnabled) return
        backgroundedAtEpochMs = System.currentTimeMillis()
        if (cfg.autoLockSeconds == 0) {
            scope.launch { lockNow() }
        }
    }

    fun onAppForegrounded() {
        val cfg = _sessionState.value.config
        if (!cfg.encryptionEnabled || backgroundedAtEpochMs == 0L) return
        val elapsedSec = (System.currentTimeMillis() - backgroundedAtEpochMs) / 1000L
        backgroundedAtEpochMs = 0L
        if (elapsedSec >= cfg.autoLockSeconds) {
            scope.launch { lockNow() }
        }
    }

    suspend fun setScreenPrivacy(enabled: Boolean) {
        metadataStore.setScreenPrivacy(enabled)
    }

    suspend fun setAutoLockSeconds(seconds: Int) {
        metadataStore.setAutoLockSeconds(seconds)
    }

    fun clearError() {
        _sessionState.update { it.copy(errorMessage = null) }
    }

    private fun replaceActiveDek(newDek: ByteArray) {
        clearActiveDek()
        activeDek = newDek
    }

    private fun clearActiveDek() {
        EnvelopeCryptoEngine.zeroize(activeDek)
        activeDek = null
    }
}
