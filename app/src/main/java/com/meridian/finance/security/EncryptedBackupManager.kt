package com.meridian.finance.security

import com.meridian.finance.domain.model.AccentPalette
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.CryptoHalvingConfig
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.NotificationPreferences
import com.meridian.finance.domain.model.PropertyCountry
import com.meridian.finance.domain.model.ThemeMode
import com.meridian.finance.domain.model.UserPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

@Serializable
data class BackupHoldingDto(
    val symbol: String,
    val name: String,
    val assetClassName: String,
    val quantity: Double,
    val projectedAnnualRate: Double,
    val rateSource: String,
    val manualUnitPriceUsd: Double,
    val lastClosePriceUsd: Double,
    val lastCloseEpochDay: Long = 0L,
    val isVesting: Boolean = false,
    val vestingEpochDay: Long? = null,
    val taxWithholdingPercent: Double = 0.35,
    val propertyCountryCode: String = PropertyCountry.US.code,
    val propertyAddress: String = "",
    val isMortgaged: Boolean = false,
    val mortgageBalanceUsd: Double = 0.0,
    val mortgageMonthlyPaymentUsd: Double = 0.0,
    val mortgageAnnualInterestRate: Double = 0.065,
    val includeInDashboard: Boolean? = null,
    val includeInForecast: Boolean? = null,
    val monthlyContributionUsd: Double = 0.0,
    val employerMatchMonthlyUsd: Double = 0.0,
    val isRoth401k: Boolean = false,
    val apply401kEarlyWithdrawalPenalty: Boolean = false,
    val earlyWithdrawalPenaltyPercent: Double = 0.10,
    val averageCostUsd: Double = 0.0
)

@Serializable
data class BackupSettingsDto(
    val themeModeName: String = ThemeMode.DARK.name,
    val accentPaletteName: String = AccentPalette.OBSIDIAN_EMERALD.name,
    val targetCurrencyCode: String = CurrencyCode.MXN.code,
    val convertToTargetCurrency: Boolean = true,
    val hideBalances: Boolean = false,
    // Legacy v1-v3 global settings retained optional for backward-compatible backup imports
    val includeVestingInDashboard: Boolean = false,
    val includeVestingInForecast: Boolean = true,
    val includeRealEstateInDashboard: Boolean = true,
    val includeRealEstateInForecast: Boolean = true,
    val equityMeanReversionEnabled: Boolean = true,
    val realEstateStabilizationEnabled: Boolean = true,
    val cryptoHalvingEnabled: Boolean = true,
    val cryptoHalvingStartYear: Int = 2024,
    val cryptoHalvingStartMonth: Int = 4,
    val cryptoHalvingMultiplier: Double = 3.0,
    val cryptoHalvingPeakYears: Double = 1.0,
    val cryptoHalvingDrawdownPct: Double = 0.50,
    val cryptoHalvingFloorYears: Double = 3.0,
    val targetAllocationEnabled: Boolean = false,
    val targetAllocations: Map<String, Double> = emptyMap(),
    val notifEnabled: Boolean = false,
    val notifEodEnabled: Boolean = true,
    val notifEodMinMovePct: Double = 0.0,
    val notifTrendEnabled: Boolean = true,
    val notifAssetMovePct: Double = 5.0,
    val notifVestingEnabled: Boolean = true,
    val notifDriftEnabled: Boolean = true,
    val notifDriftThresholdPct: Double = 5.0,
    val notifFxEnabled: Boolean = false,
    val notifFxAbove: Double = 0.0,
    val notifFxBelow: Double = 0.0,
    val notifQuietEnabled: Boolean = true,
    val notifQuietStartHour: Int = 22,
    val notifQuietEndHour: Int = 7,
    val notifVaultTickerAlerts: Boolean = true
)

@Serializable
data class BackupPayloadDto(
    val schemaVersion: Int = 1,
    val exportedAtEpochMs: Long,
    val holdings: List<BackupHoldingDto>,
    val settings: BackupSettingsDto
)

@Serializable
data class EncryptedBackupEnvelopeDto(
    val format: String = FORMAT_VERSION,
    val kdf: String = "PBKDF2WithHmacSHA256",
    val iterations: Int = EnvelopeCryptoEngine.DEFAULT_PBKDF2_ITERATIONS,
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String
) {
    companion object {
        const val FORMAT_VERSION = "meridian-encrypted-backup-v1"
    }
}

data class RestoredBackupData(
    val exportedAtEpochMs: Long,
    val holdings: List<AssetHolding>,
    val preferences: UserPreferences
)

/**
 * Passphrase-protected local backup engine (`.meridian` files).
 *
 * Uses PBKDF2WithHmacSHA256 (210,000 iterations, fresh 128-bit salt) + AES-256-GCM (128-bit tag,
 * fresh 96-bit IV, authenticated format header as AAD). Contains strictly non-sensitive holdings
 * and display/projection settings — never brokerage credentials, PII, or device vault keys.
 */
object EncryptedBackupManager {

    const val MAX_BACKUP_BYTES = 5 * 1024 * 1024 // 5 MB safety guard
    const val MIN_PASSPHRASE_LENGTH = 8

    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private val secureRandom = SecureRandom()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encryptBackup(
        holdings: List<AssetHolding>,
        preferences: UserPreferences,
        passphrase: CharArray,
        nowEpochMs: Long = System.currentTimeMillis(),
        iterations: Int = EnvelopeCryptoEngine.DEFAULT_PBKDF2_ITERATIONS
    ): ByteArray {
        require(passphrase.size >= MIN_PASSPHRASE_LENGTH) {
            "Backup passphrase must be at least $MIN_PASSPHRASE_LENGTH characters"
        }

        val payload = BackupPayloadDto(
            schemaVersion = 2,
            exportedAtEpochMs = nowEpochMs,
            holdings = holdings.map { h ->
                BackupHoldingDto(
                    symbol = h.symbol,
                    name = h.name,
                    assetClassName = h.assetClass.name,
                    quantity = h.quantity,
                    projectedAnnualRate = h.projectedAnnualRate,
                    rateSource = h.rateSource,
                    manualUnitPriceUsd = h.manualUnitPriceUsd,
                    lastClosePriceUsd = h.lastClosePriceUsd,
                    lastCloseEpochDay = h.lastCloseEpochDay,
                    isVesting = h.isUnvestedEquity,
                    vestingEpochDay = if (h.isUnvestedEquity) h.vestingEpochDay else null,
                    taxWithholdingPercent = h.taxWithholdingPercent.coerceIn(0.0, 0.90),
                    propertyCountryCode = h.propertyCountry.code,
                    propertyAddress = if (h.isRealEstate) h.propertyAddress else "",
                    isMortgaged = h.isRealEstate && h.isMortgaged,
                    mortgageBalanceUsd = if (h.isRealEstate && h.isMortgaged) h.mortgageBalanceUsd.coerceAtLeast(0.0) else 0.0,
                    mortgageMonthlyPaymentUsd = if (h.isRealEstate && h.isMortgaged) h.mortgageMonthlyPaymentUsd.coerceAtLeast(0.0) else 0.0,
                    mortgageAnnualInterestRate = if (h.isRealEstate && h.isMortgaged) h.mortgageAnnualInterestRate.coerceIn(0.0, 0.35) else h.propertyCountry.defaultMortgageApr,
                    includeInDashboard = h.includeInDashboard,
                    includeInForecast = h.includeInForecast,
                    monthlyContributionUsd = if (h.isRetirement401k) h.monthlyContributionUsd.coerceAtLeast(0.0) else 0.0,
                    employerMatchMonthlyUsd = if (h.isRetirement401k) h.employerMatchMonthlyUsd.coerceAtLeast(0.0) else 0.0,
                    isRoth401k = h.isRetirement401k && h.isRoth401k,
                    apply401kEarlyWithdrawalPenalty = h.isRetirement401k && h.apply401kEarlyWithdrawalPenalty,
                    earlyWithdrawalPenaltyPercent = if (h.isRetirement401k) h.earlyWithdrawalPenaltyPercent.coerceIn(0.0, 0.90) else 0.10,
                    averageCostUsd = h.averageCostUsd.coerceAtLeast(0.0)
                )
            },
            settings = BackupSettingsDto(
                themeModeName = preferences.themeMode.name,
                accentPaletteName = preferences.accentPalette.name,
                targetCurrencyCode = preferences.targetCurrency.code,
                convertToTargetCurrency = preferences.convertToTargetCurrency,
                hideBalances = preferences.hideBalances,
                equityMeanReversionEnabled = preferences.equityMeanReversionEnabled,
                realEstateStabilizationEnabled = preferences.realEstateStabilizationEnabled,
                cryptoHalvingEnabled = preferences.cryptoHalvingConfig.enabled,
                cryptoHalvingStartYear = preferences.cryptoHalvingConfig.startYear,
                cryptoHalvingStartMonth = preferences.cryptoHalvingConfig.startMonth,
                cryptoHalvingMultiplier = preferences.cryptoHalvingConfig.bullPeakMultiplier,
                cryptoHalvingPeakYears = preferences.cryptoHalvingConfig.peakHoldYears,
                cryptoHalvingDrawdownPct = preferences.cryptoHalvingConfig.drawdownPercent,
                cryptoHalvingFloorYears = preferences.cryptoHalvingConfig.floorHoldYears,
                targetAllocationEnabled = preferences.targetAllocationEnabled,
                targetAllocations = preferences.targetAllocations.mapKeys { it.key.name },
                notifEnabled = preferences.notifications.enabled,
                notifEodEnabled = preferences.notifications.eodSummaryEnabled,
                notifEodMinMovePct = preferences.notifications.eodMinMovePercent,
                notifTrendEnabled = preferences.notifications.trendAlertsEnabled,
                notifAssetMovePct = preferences.notifications.singleAssetMoveThresholdPercent,
                notifVestingEnabled = preferences.notifications.vestingRemindersEnabled,
                notifDriftEnabled = preferences.notifications.rebalanceDriftEnabled,
                notifDriftThresholdPct = preferences.notifications.rebalanceDriftThresholdPercent,
                notifFxEnabled = preferences.notifications.fxAlertEnabled,
                notifFxAbove = preferences.notifications.fxAlertAboveRate,
                notifFxBelow = preferences.notifications.fxAlertBelowRate,
                notifQuietEnabled = preferences.notifications.quietHoursEnabled,
                notifQuietStartHour = preferences.notifications.quietHoursStartHour,
                notifQuietEndHour = preferences.notifications.quietHoursEndHour,
                notifVaultTickerAlerts = preferences.notifications.vaultPublicTickerAlertsEnabled
            )
        )

        val plaintextBytes = json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)
        val salt = EnvelopeCryptoEngine.generateSalt()
        val iv = ByteArray(EnvelopeCryptoEngine.GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        val aad = EncryptedBackupEnvelopeDto.FORMAT_VERSION.toByteArray(StandardCharsets.UTF_8)

        return try {
            val key = EnvelopeCryptoEngine.deriveKekFromPin(
                pin = passphrase,
                salt = salt,
                iterations = iterations,
                hardwareHmac = null
            )
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(EnvelopeCryptoEngine.GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            val ciphertext = cipher.doFinal(plaintextBytes)

            val envelope = EncryptedBackupEnvelopeDto(
                format = EncryptedBackupEnvelopeDto.FORMAT_VERSION,
                iterations = iterations,
                saltBase64 = EnvelopeCryptoEngine.encodeBase64(salt),
                ivBase64 = EnvelopeCryptoEngine.encodeBase64(iv),
                ciphertextBase64 = EnvelopeCryptoEngine.encodeBase64(ciphertext)
            )
            json.encodeToString(envelope).toByteArray(StandardCharsets.UTF_8)
        } finally {
            EnvelopeCryptoEngine.zeroize(plaintextBytes)
            EnvelopeCryptoEngine.zeroize(passphrase)
        }
    }

    fun decryptBackup(
        encryptedBytes: ByteArray,
        passphrase: CharArray
    ): RestoredBackupData {
        try {
            require(encryptedBytes.isNotEmpty() && encryptedBytes.size <= MAX_BACKUP_BYTES) {
                "Backup file is empty or exceeds the 5 MB safety limit"
            }
            require(passphrase.isNotEmpty()) { "Enter your backup passphrase" }

            val envelopeJson = String(encryptedBytes, StandardCharsets.UTF_8)
            val envelope = runCatching {
                json.decodeFromString<EncryptedBackupEnvelopeDto>(envelopeJson)
            }.getOrElse {
                throw IllegalArgumentException("Not a valid Meridian encrypted backup file")
            }

            require(envelope.format == EncryptedBackupEnvelopeDto.FORMAT_VERSION) {
                "Unsupported backup format: ${envelope.format}"
            }
            require(envelope.iterations in 10_000..1_000_000) {
                "Invalid KDF iteration count in backup header"
            }

            val salt = EnvelopeCryptoEngine.decodeBase64(envelope.saltBase64)
            val iv = EnvelopeCryptoEngine.decodeBase64(envelope.ivBase64)
            val ciphertext = EnvelopeCryptoEngine.decodeBase64(envelope.ciphertextBase64)
            val aad = envelope.format.toByteArray(StandardCharsets.UTF_8)

            val key = EnvelopeCryptoEngine.deriveKekFromPin(
                pin = passphrase,
                salt = salt,
                iterations = envelope.iterations,
                hardwareHmac = null
            )
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(EnvelopeCryptoEngine.GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)

            val plaintextBytes = try {
                cipher.doFinal(ciphertext)
            } catch (e: AEADBadTagException) {
                throw SecurityException("Incorrect backup passphrase or corrupted file", e)
            }

            return try {
                val payload = json.decodeFromString<BackupPayloadDto>(
                    String(plaintextBytes, StandardCharsets.UTF_8)
                )
                val nowMs = System.currentTimeMillis()
                val s = payload.settings
                val holdings = payload.holdings.mapIndexedNotNull { idx, dto ->
                    if (dto.symbol.isBlank() || dto.quantity <= 0.0) return@mapIndexedNotNull null
                    val ac = AssetClass.entries.firstOrNull { it.name == dto.assetClassName }
                        ?: AssetClass.STOCK_ETF
                    val isEquityVesting = ac == AssetClass.STOCK_ETF && dto.isVesting
                    val isRealEstate = ac == AssetClass.REAL_ESTATE
                    val is401k = ac == AssetClass.RETIREMENT_401K
                    val isMortgaged = isRealEstate && dto.isMortgaged
                    val country = PropertyCountry.fromCode(dto.propertyCountryCode)
                    val resolvedIncludeDash = dto.includeInDashboard ?: when {
                        isEquityVesting -> s.includeVestingInDashboard
                        isRealEstate -> s.includeRealEstateInDashboard
                        else -> true
                    }
                    val resolvedIncludeFc = dto.includeInForecast ?: when {
                        isEquityVesting -> s.includeVestingInForecast
                        isRealEstate -> s.includeRealEstateInForecast
                        else -> true
                    }
                    AssetHolding(
                        id = 0L,
                        symbol = dto.symbol.trim().uppercase(),
                        name = dto.name.trim().ifBlank { dto.symbol.trim().uppercase() },
                        assetClass = ac,
                        quantity = if (isRealEstate || is401k) dto.quantity.coerceAtLeast(1.0) else dto.quantity,
                        projectedAnnualRate = dto.projectedAnnualRate.coerceIn(-0.50, 1.0),
                        rateSource = dto.rateSource.ifBlank { "Restored from backup" },
                        manualUnitPriceUsd = dto.manualUnitPriceUsd.coerceAtLeast(0.0),
                        lastClosePriceUsd = dto.lastClosePriceUsd.coerceAtLeast(0.0),
                        lastCloseEpochDay = dto.lastCloseEpochDay,
                        createdAtEpochMs = nowMs + idx,
                        isVesting = isEquityVesting,
                        vestingEpochDay = if (isEquityVesting) dto.vestingEpochDay else null,
                        taxWithholdingPercent = dto.taxWithholdingPercent.coerceIn(0.0, 0.90),
                        propertyCountry = country,
                        propertyAddress = if (isRealEstate) dto.propertyAddress.trim() else "",
                        isMortgaged = isMortgaged,
                        mortgageBalanceUsd = if (isMortgaged) dto.mortgageBalanceUsd.coerceAtLeast(0.0) else 0.0,
                        mortgageMonthlyPaymentUsd = if (isMortgaged) dto.mortgageMonthlyPaymentUsd.coerceAtLeast(0.0) else 0.0,
                        mortgageAnnualInterestRate = if (isMortgaged) dto.mortgageAnnualInterestRate.coerceIn(0.0, 0.35) else country.defaultMortgageApr,
                        includeInDashboard = resolvedIncludeDash,
                        includeInForecast = resolvedIncludeFc,
                        monthlyContributionUsd = if (is401k) dto.monthlyContributionUsd.coerceAtLeast(0.0) else 0.0,
                        employerMatchMonthlyUsd = if (is401k) dto.employerMatchMonthlyUsd.coerceAtLeast(0.0) else 0.0,
                        isRoth401k = is401k && dto.isRoth401k,
                        apply401kEarlyWithdrawalPenalty = is401k && dto.apply401kEarlyWithdrawalPenalty,
                        earlyWithdrawalPenaltyPercent = if (is401k) dto.earlyWithdrawalPenaltyPercent.coerceIn(0.0, 0.90) else 0.10,
                        averageCostUsd = dto.averageCostUsd.coerceAtLeast(0.0)
                    )
                }

                val restoredTargets = if (s.targetAllocations.isNotEmpty()) {
                    AssetClass.entries.associateWith { ac ->
                        (s.targetAllocations[ac.name] ?: 0.0).coerceIn(0.0, 100.0)
                    }
                } else {
                    UserPreferences.DEFAULT_TARGET_ALLOCATIONS
                }

                val restoredPrefs = UserPreferences(
                    themeMode = ThemeMode.entries.firstOrNull { it.name == s.themeModeName }
                        ?: ThemeMode.DARK,
                    accentPalette = AccentPalette.entries.firstOrNull { it.name == s.accentPaletteName }
                        ?: AccentPalette.OBSIDIAN_EMERALD,
                    targetCurrency = CurrencyCode.conversionTargets.firstOrNull { it.code == s.targetCurrencyCode }
                        ?: CurrencyCode.MXN,
                    convertToTargetCurrency = s.convertToTargetCurrency,
                    hideBalances = s.hideBalances,
                    equityMeanReversionEnabled = s.equityMeanReversionEnabled,
                    realEstateStabilizationEnabled = s.realEstateStabilizationEnabled,
                    cryptoHalvingConfig = CryptoHalvingConfig(
                        enabled = s.cryptoHalvingEnabled,
                        startYear = s.cryptoHalvingStartYear.coerceIn(2012, 2050),
                        startMonth = s.cryptoHalvingStartMonth.coerceIn(1, 12),
                        bullPeakMultiplier = s.cryptoHalvingMultiplier.coerceIn(1.1, 20.0),
                        peakHoldYears = s.cryptoHalvingPeakYears.coerceIn(0.25, 5.0),
                        drawdownPercent = s.cryptoHalvingDrawdownPct.coerceIn(0.05, 0.95),
                        floorHoldYears = s.cryptoHalvingFloorYears.coerceIn(0.25, 8.0)
                    ),
                    targetAllocationEnabled = s.targetAllocationEnabled,
                    targetAllocations = restoredTargets,
                    notifications = NotificationPreferences(
                        enabled = s.notifEnabled,
                        eodSummaryEnabled = s.notifEodEnabled,
                        eodMinMovePercent = s.notifEodMinMovePct.coerceIn(0.0, 20.0),
                        trendAlertsEnabled = s.notifTrendEnabled,
                        singleAssetMoveThresholdPercent = s.notifAssetMovePct.coerceIn(1.0, 50.0),
                        vestingRemindersEnabled = s.notifVestingEnabled,
                        rebalanceDriftEnabled = s.notifDriftEnabled,
                        rebalanceDriftThresholdPercent = s.notifDriftThresholdPct.coerceIn(1.0, 50.0),
                        fxAlertEnabled = s.notifFxEnabled,
                        fxAlertAboveRate = s.notifFxAbove.coerceAtLeast(0.0),
                        fxAlertBelowRate = s.notifFxBelow.coerceAtLeast(0.0),
                        quietHoursEnabled = s.notifQuietEnabled,
                        quietHoursStartHour = s.notifQuietStartHour.coerceIn(0, 23),
                        quietHoursEndHour = s.notifQuietEndHour.coerceIn(0, 23),
                        vaultPublicTickerAlertsEnabled = s.notifVaultTickerAlerts
                    )
                )

                RestoredBackupData(
                    exportedAtEpochMs = payload.exportedAtEpochMs,
                    holdings = holdings,
                    preferences = restoredPrefs
                )
            } finally {
                EnvelopeCryptoEngine.zeroize(plaintextBytes)
            }
        } finally {
            EnvelopeCryptoEngine.zeroize(passphrase)
        }
    }
}
