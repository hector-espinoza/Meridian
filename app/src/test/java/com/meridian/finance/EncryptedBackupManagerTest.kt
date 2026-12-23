package com.meridian.finance

import com.meridian.finance.domain.model.AccentPalette
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.CryptoHalvingConfig
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.PropertyCountry
import com.meridian.finance.domain.model.ThemeMode
import com.meridian.finance.domain.model.UserPreferences
import com.meridian.finance.security.EncryptedBackupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.time.LocalDate

class EncryptedBackupManagerTest {

    private fun sampleHoldings(): List<AssetHolding> = listOf(
        AssetHolding(
            id = 1L,
            symbol = "AMZN",
            name = "Amazon.com Inc.",
            assetClass = AssetClass.STOCK_ETF,
            quantity = 100.0,
            projectedAnnualRate = 0.22,
            rateSource = "5Y historical equity CAGR",
            manualUnitPriceUsd = 215.0,
            lastClosePriceUsd = 215.0,
            lastCloseEpochDay = LocalDate.of(2026, 12, 21).toEpochDay(),
            createdAtEpochMs = 100L,
            isVesting = true,
            vestingEpochDay = LocalDate.of(2027, 6, 15).toEpochDay(),
            taxWithholdingPercent = 0.35,
            includeInDashboard = false,
            includeInForecast = true
        ),
        AssetHolding(
            id = 2L,
            symbol = "BTC-USD",
            name = "Bitcoin",
            assetClass = AssetClass.CRYPTO,
            quantity = 0.25,
            projectedAnnualRate = 0.20,
            rateSource = "Custom",
            manualUnitPriceUsd = 95_000.0,
            lastClosePriceUsd = 95_000.0,
            lastCloseEpochDay = LocalDate.of(2026, 12, 21).toEpochDay(),
            createdAtEpochMs = 200L,
            includeInDashboard = true,
            includeInForecast = true
        ),
        AssetHolding(
            id = 3L,
            symbol = "MX-CDMX",
            name = "Polanco Condo",
            assetClass = AssetClass.REAL_ESTATE,
            quantity = 1.0,
            projectedAnnualRate = 0.065,
            rateSource = "Mexico residential index avg (SHF)",
            manualUnitPriceUsd = 350_000.0,
            lastClosePriceUsd = 350_000.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 300L,
            propertyCountry = PropertyCountry.MX,
            propertyAddress = "Polanco, CDMX 11560",
            isMortgaged = true,
            mortgageBalanceUsd = 180_000.0,
            mortgageMonthlyPaymentUsd = 1_950.0,
            mortgageAnnualInterestRate = 0.105,
            includeInDashboard = false,
            includeInForecast = false
        ),
        AssetHolding(
            id = 4L,
            symbol = "ROTH-401K",
            name = "Fidelity Roth 401(k)",
            assetClass = AssetClass.RETIREMENT_401K,
            quantity = 1.0,
            projectedAnnualRate = 0.085,
            rateSource = "Default 401(k) benchmark",
            manualUnitPriceUsd = 85_000.0,
            lastClosePriceUsd = 85_000.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 400L,
            includeInDashboard = true,
            includeInForecast = true,
            monthlyContributionUsd = 1_500.0,
            employerMatchMonthlyUsd = 500.0,
            isRoth401k = true,
            apply401kEarlyWithdrawalPenalty = true,
            earlyWithdrawalPenaltyPercent = 0.10
        )
    )

    private fun samplePreferences(): UserPreferences = UserPreferences(
        themeMode = ThemeMode.DARK,
        accentPalette = AccentPalette.NORDIC_SAPPHIRE,
        targetCurrency = CurrencyCode.EUR,
        convertToTargetCurrency = true,
        hideBalances = true,
        equityMeanReversionEnabled = false,
        realEstateStabilizationEnabled = false,
        cryptoHalvingConfig = CryptoHalvingConfig(
            enabled = true,
            startYear = 2024,
            startMonth = 4,
            bullPeakMultiplier = 3.5,
            peakHoldYears = 1.2,
            drawdownPercent = 0.45,
            floorHoldYears = 2.8
        )
    )

    @Test
    fun encryptAndDecrypt_roundTripPreservesHoldingsVesting401kAndSettings() {
        val encryptPass = "Meridian-Vault-2026!".toCharArray()
        val encrypted = EncryptedBackupManager.encryptBackup(
            holdings = sampleHoldings(),
            preferences = samplePreferences(),
            passphrase = encryptPass,
            nowEpochMs = 1_766_390_000_000L,
            iterations = 20_000 // faster in unit test; production defaults to 210,000
        )

        // Passphrase array must be zeroized after encryption
        assertTrue(encryptPass.all { it == '\u0000' })
        // Plaintext symbols must not leak in encrypted file bytes
        val rawText = String(encrypted, StandardCharsets.UTF_8)
        assertFalse(rawText.contains("AMZN"))
        assertFalse(rawText.contains("BTC-USD"))
        assertFalse(rawText.contains("Polanco"))
        assertFalse(rawText.contains("ROTH-401K"))

        val decryptPass = "Meridian-Vault-2026!".toCharArray()
        val restored = EncryptedBackupManager.decryptBackup(encrypted, decryptPass)
        assertTrue(decryptPass.all { it == '\u0000' })

        assertEquals(4, restored.holdings.size)
        val amzn = restored.holdings.first { it.symbol == "AMZN" }
        assertTrue(amzn.isUnvestedEquity)
        assertEquals(100.0, amzn.quantity, 0.001)
        assertEquals(0.35, amzn.taxWithholdingPercent, 0.0001)
        assertEquals(LocalDate.of(2027, 6, 15).toEpochDay(), amzn.vestingEpochDay)
        assertFalse(amzn.includeInDashboard)
        assertTrue(amzn.includeInForecast)

        val prop = restored.holdings.first { it.symbol == "MX-CDMX" }
        assertTrue(prop.isRealEstate)
        assertEquals(PropertyCountry.MX, prop.propertyCountry)
        assertEquals("Polanco, CDMX 11560", prop.propertyAddress)
        assertTrue(prop.isMortgaged)
        assertEquals(350_000.0, prop.propertyMarketValueUsd, 0.01)
        assertEquals(180_000.0, prop.mortgageBalanceUsd, 0.01)
        assertEquals(1_950.0, prop.mortgageMonthlyPaymentUsd, 0.01)
        assertEquals(0.105, prop.mortgageAnnualInterestRate, 0.0001)
        assertEquals(170_000.0, prop.currentEquityUsd, 0.01)
        assertFalse(prop.includeInDashboard)
        assertFalse(prop.includeInForecast)

        val ret401k = restored.holdings.first { it.symbol == "ROTH-401K" }
        assertTrue(ret401k.isRetirement401k)
        assertTrue(ret401k.isRoth401k)
        assertTrue(ret401k.apply401kEarlyWithdrawalPenalty)
        assertEquals(0.10, ret401k.earlyWithdrawalPenaltyPercent, 0.0001)
        assertEquals(85_000.0, ret401k.gross401kBalanceUsd, 0.01)
        assertEquals(76_500.0, ret401k.retirementBalanceUsd, 0.01)
        assertEquals(1_500.0, ret401k.monthlyContributionUsd, 0.01)
        assertEquals(500.0, ret401k.employerMatchMonthlyUsd, 0.01)
        assertTrue(ret401k.includeInDashboard)
        assertTrue(ret401k.includeInForecast)

        assertEquals(AccentPalette.NORDIC_SAPPHIRE, restored.preferences.accentPalette)
        assertEquals(CurrencyCode.EUR, restored.preferences.targetCurrency)
        assertFalse(restored.preferences.equityMeanReversionEnabled)
        assertFalse(restored.preferences.realEstateStabilizationEnabled)
        assertEquals(3.5, restored.preferences.cryptoHalvingConfig.bullPeakMultiplier, 0.001)
        assertEquals(0.45, restored.preferences.cryptoHalvingConfig.drawdownPercent, 0.001)
    }

    @Test
    fun decrypt_rejectsWrongPassphrase() {
        val encrypted = EncryptedBackupManager.encryptBackup(
            holdings = sampleHoldings(),
            preferences = samplePreferences(),
            passphrase = "Correct-Passphrase-99".toCharArray(),
            iterations = 20_000
        )
        try {
            EncryptedBackupManager.decryptBackup(encrypted, "Wrong-Passphrase-00".toCharArray())
            fail("Expected SecurityException for wrong passphrase")
        } catch (expected: SecurityException) {
            assertTrue(expected.message!!.contains("passphrase", ignoreCase = true))
        }
    }

    @Test
    fun decrypt_rejectsTamperedCiphertext() {
        val encrypted = EncryptedBackupManager.encryptBackup(
            holdings = sampleHoldings(),
            preferences = samplePreferences(),
            passphrase = "Tamper-Check-Pass!".toCharArray(),
            iterations = 20_000
        )
        val jsonText = String(encrypted, StandardCharsets.UTF_8)
        val marker = "\"ciphertextBase64\": \""
        val idx = jsonText.indexOf(marker) + marker.length
        val flippedChar = if (jsonText[idx] == 'A') 'B' else 'A'
        val tampered = (jsonText.substring(0, idx) + flippedChar + jsonText.substring(idx + 1))
            .toByteArray(StandardCharsets.UTF_8)

        try {
            EncryptedBackupManager.decryptBackup(tampered, "Tamper-Check-Pass!".toCharArray())
            fail("Expected SecurityException for tampered ciphertext")
        } catch (_: SecurityException) {
            // Expected GCM auth tag failure
        } catch (_: IllegalArgumentException) {
            // Also acceptable if base64 padding was invalidated
        }
    }

    @Test
    fun encrypt_rejectsShortPassphraseAndInvalidFiles() {
        try {
            EncryptedBackupManager.encryptBackup(
                holdings = emptyList(),
                preferences = UserPreferences(),
                passphrase = "short".toCharArray()
            )
            fail("Expected IllegalArgumentException for short passphrase")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        try {
            EncryptedBackupManager.decryptBackup(
                encryptedBytes = "not-a-meridian-file".toByteArray(StandardCharsets.UTF_8),
                passphrase = "ValidPassphrase123".toCharArray()
            )
            fail("Expected IllegalArgumentException for malformed file")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }
}
