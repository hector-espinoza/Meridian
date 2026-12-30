package com.meridian.finance

import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.LiveQuote
import com.meridian.finance.domain.model.NotificationPreferences
import com.meridian.finance.domain.model.UserPreferences
import com.meridian.finance.notifications.NotificationCategory
import com.meridian.finance.notifications.NotificationEvaluator
import com.meridian.finance.notifications.PendingNotification
import com.meridian.finance.security.EncryptedBackupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class NotificationEvaluatorTest {

    private val today = LocalDate.of(2026, 12, 29)
    private val midday = LocalTime.of(16, 25)
    private val now = Instant.parse("2026-12-29T21:25:00Z")

    private fun sampleHolding(
        id: Long = 1L,
        symbol: String = "AMZN",
        name: String = "Amazon.com Inc",
        assetClass: AssetClass = AssetClass.STOCK_ETF,
        quantity: Double = 20.0,
        lastClose: Double = 200.0,
        isVesting: Boolean = false,
        vestingEpochDay: Long? = null
    ) = AssetHolding(
        id = id,
        symbol = symbol,
        name = name,
        assetClass = assetClass,
        quantity = quantity,
        projectedAnnualRate = 0.12,
        rateSource = "Test",
        manualUnitPriceUsd = lastClose,
        lastClosePriceUsd = lastClose,
        lastCloseEpochDay = today.minusDays(1).toEpochDay(),
        createdAtEpochMs = 1_700_000_000_000L,
        isVesting = isVesting,
        vestingEpochDay = vestingEpochDay,
        taxWithholdingPercent = 0.35
    )

    @Test
    fun quietHoursHandlesOvernightWrapAround() {
        val prefs = NotificationPreferences(
            enabled = true,
            quietHoursEnabled = true,
            quietHoursStartHour = 22,
            quietHoursEndHour = 7
        )
        assertTrue(NotificationEvaluator.isWithinQuietHours(LocalTime.of(22, 0), prefs))
        assertTrue(NotificationEvaluator.isWithinQuietHours(LocalTime.of(23, 30), prefs))
        assertTrue(NotificationEvaluator.isWithinQuietHours(LocalTime.of(2, 15), prefs))
        assertTrue(NotificationEvaluator.isWithinQuietHours(LocalTime.of(6, 59), prefs))
        assertFalse(NotificationEvaluator.isWithinQuietHours(LocalTime.of(7, 0), prefs))
        assertFalse(NotificationEvaluator.isWithinQuietHours(LocalTime.of(16, 20), prefs))
        assertFalse(NotificationEvaluator.isWithinQuietHours(LocalTime.of(21, 59), prefs))
    }

    @Test
    fun filterNewAlertsDeduplicatesSentKeys() {
        val a1 = PendingNotification(1, "2026-12-29|EOD_SUMMARY", NotificationCategory.EOD_SUMMARY, "t1", "b1")
        val a2 = PendingNotification(2, "2026-12-29|BIG_MOVE|AMZN|UP", NotificationCategory.TREND_ALERTS, "t2", "b2")
        val fresh = NotificationEvaluator.filterNewAlerts(listOf(a1, a2), setOf("2026-12-29|EOD_SUMMARY"))
        assertEquals(1, fresh.size)
        assertEquals(a2.dedupKey, fresh.first().dedupKey)
    }

    @Test
    fun eodSummaryRespectsMinMoveFilterAndMasksBalancesWhenEnabled() {
        val holdings = listOf(sampleHolding(symbol = "AMZN", quantity = 10.0, lastClose = 200.0))
        val quotes = mapOf(
            "AMZN" to LiveQuote("AMZN", priceUsd = 201.0, previousCloseUsd = 200.0, marketState = "POST", fetchedAtEpochMs = 1L)
        )
        // +0.5% move filtered out when eodMinMovePercent = 1.0%
        val filteredPrefs = UserPreferences(
            convertToTargetCurrency = false,
            notifications = NotificationPreferences(enabled = true, eodSummaryEnabled = true, eodMinMovePercent = 1.0)
        )
        val filtered = NotificationEvaluator.evaluateUnlockedPortfolioAlerts(
            holdings = holdings,
            eodHistoryBySymbol = emptyMap(),
            liveQuotes = quotes,
            preferences = filteredPrefs,
            targetCurrencyRateFromUsd = 20.0,
            isEodWindow = true,
            today = today,
            localTime = midday,
            now = now
        )
        assertTrue(filtered.none { it.category == NotificationCategory.EOD_SUMMARY })

        // Masked EOD alert omits currency amount when maskMonetaryAmounts = true
        val maskedPrefs = UserPreferences(
            convertToTargetCurrency = false,
            hideBalances = true,
            notifications = NotificationPreferences(enabled = true, eodSummaryEnabled = true, eodMinMovePercent = 0.0)
        )
        val masked = NotificationEvaluator.evaluateUnlockedPortfolioAlerts(
            holdings = holdings,
            eodHistoryBySymbol = emptyMap(),
            liveQuotes = quotes,
            preferences = maskedPrefs,
            targetCurrencyRateFromUsd = 20.0,
            isEodWindow = true,
            maskMonetaryAmounts = true,
            today = today,
            localTime = midday,
            now = now
        )
        val eod = masked.first { it.category == NotificationCategory.EOD_SUMMARY }
        assertTrue(eod.title.contains("+0.50%"))
        assertFalse(eod.title.contains("$"))
    }

    @Test
    fun trendAlertsDetectSingleAssetSwingAndThreeDayPullback() {
        val holdings = listOf(sampleHolding(symbol = "NVDA", name = "NVIDIA", quantity = 10.0, lastClose = 100.0))
        val quotes = mapOf(
            "NVDA" to LiveQuote("NVDA", priceUsd = 93.0, previousCloseUsd = 100.0, marketState = "POST", fetchedAtEpochMs = 1L)
        )
        val history = mapOf(
            "NVDA" to listOf(
                DailyCloseRecord("NVDA", today.minusDays(5).toEpochDay(), 110.0),
                DailyCloseRecord("NVDA", today.minusDays(4).toEpochDay(), 107.0),
                DailyCloseRecord("NVDA", today.minusDays(3).toEpochDay(), 104.0),
                DailyCloseRecord("NVDA", today.minusDays(1).toEpochDay(), 100.0),
                DailyCloseRecord("NVDA", today.toEpochDay(), 93.0)
            )
        )
        val prefs = UserPreferences(
            convertToTargetCurrency = false,
            notifications = NotificationPreferences(
                enabled = true,
                eodSummaryEnabled = false,
                trendAlertsEnabled = true,
                singleAssetMoveThresholdPercent = 5.0
            )
        )
        val alerts = NotificationEvaluator.evaluateUnlockedPortfolioAlerts(
            holdings = holdings,
            eodHistoryBySymbol = history,
            liveQuotes = quotes,
            preferences = prefs,
            targetCurrencyRateFromUsd = 20.0,
            isEodWindow = true,
            today = today,
            localTime = midday,
            now = now
        )
        assertTrue(alerts.any { it.dedupKey.contains("BIG_MOVE|NVDA|DOWN") })
        assertTrue(alerts.any { it.dedupKey.endsWith("STREAK_DOWN") })
    }

    @Test
    fun vestingRemindersAlertForUpcomingGrantAndSettledMerge() {
        val vesting = sampleHolding(
            id = 77L,
            symbol = "AMZN",
            quantity = 100.0,
            lastClose = 200.0,
            isVesting = true,
            vestingEpochDay = today.plusDays(4).toEpochDay()
        )
        val prefs = UserPreferences(
            convertToTargetCurrency = false,
            notifications = NotificationPreferences(
                enabled = true,
                eodSummaryEnabled = false,
                trendAlertsEnabled = false,
                vestingRemindersEnabled = true
            )
        )
        val alerts = NotificationEvaluator.evaluateUnlockedPortfolioAlerts(
            holdings = listOf(vesting),
            eodHistoryBySymbol = emptyMap(),
            liveQuotes = emptyMap(),
            preferences = prefs,
            targetCurrencyRateFromUsd = 20.0,
            isEodWindow = true,
            maturedVestMessages = listOf("AMZN vested: merged 65 net shares"),
            maskMonetaryAmounts = true,
            today = today,
            localTime = midday,
            now = now
        )
        assertTrue(alerts.any { it.dedupKey.endsWith("VEST_SETTLED") })
        val soon = alerts.first { it.dedupKey.contains("VEST_SOON|77") }
        assertTrue(soon.title.contains("4 days"))
        assertFalse(soon.body.contains("$"))
    }

    @Test
    fun rebalanceDriftAndFxTargetAlertsTriggerAccurately() {
        val holdings = listOf(
            sampleHolding(id = 1L, symbol = "BTC-USD", name = "Bitcoin", assetClass = AssetClass.CRYPTO, quantity = 1.0, lastClose = 90_000.0),
            sampleHolding(id = 2L, symbol = "VOO", name = "Vanguard S&P 500", assetClass = AssetClass.STOCK_ETF, quantity = 20.0, lastClose = 500.0)
        )
        val prefs = UserPreferences(
            targetCurrency = CurrencyCode.MXN,
            convertToTargetCurrency = true,
            targetAllocationEnabled = true,
            targetAllocations = mapOf(
                AssetClass.STOCK_ETF to 80.0,
                AssetClass.CRYPTO to 20.0,
                AssetClass.BOND_CUSTOM to 0.0,
                AssetClass.CASH_HYSA to 0.0,
                AssetClass.REAL_ESTATE to 0.0,
                AssetClass.RETIREMENT_401K to 0.0
            ),
            notifications = NotificationPreferences(
                enabled = true,
                eodSummaryEnabled = false,
                trendAlertsEnabled = false,
                vestingRemindersEnabled = false,
                rebalanceDriftEnabled = true,
                rebalanceDriftThresholdPercent = 5.0,
                fxAlertEnabled = true,
                fxAlertAboveRate = 20.50,
                fxAlertBelowRate = 18.00
            )
        )
        val alerts = NotificationEvaluator.evaluateUnlockedPortfolioAlerts(
            holdings = holdings,
            eodHistoryBySymbol = emptyMap(),
            liveQuotes = emptyMap(),
            preferences = prefs,
            targetCurrencyRateFromUsd = 20.85,
            isEodWindow = true,
            today = today,
            localTime = midday,
            now = now
        )
        assertTrue(alerts.any { it.dedupKey.contains("DRIFT|") })
        val fx = alerts.first { it.dedupKey.contains("FX_ABOVE|MXN") }
        assertTrue(fx.title.contains("USD/MXN"))
        assertTrue(fx.title.contains("20.8500"))
    }

    @Test
    fun optionALockedVaultAlertsNeverExposePortfolioAmounts() {
        val publicQuotes = mapOf(
            "AMZN" to LiveQuote("AMZN", priceUsd = 188.0, previousCloseUsd = 200.0, marketState = "POST", fetchedAtEpochMs = 1L)
        )
        val prefsWithTickers = UserPreferences(
            targetCurrency = CurrencyCode.MXN,
            notifications = NotificationPreferences(
                enabled = true,
                eodSummaryEnabled = true,
                trendAlertsEnabled = true,
                singleAssetMoveThresholdPercent = 5.0,
                fxAlertEnabled = true,
                fxAlertBelowRate = 19.0,
                vaultPublicTickerAlertsEnabled = true
            )
        )
        val alerts = NotificationEvaluator.evaluateLockedVaultAlerts(
            publicQuotes = publicQuotes,
            preferences = prefsWithTickers,
            targetCurrencyRateFromUsd = 18.75,
            isEodWindow = true,
            today = today,
            localTime = midday
        )
        assertEquals(3, alerts.size)
        assertTrue(alerts.any { it.dedupKey.endsWith("VAULT_EOD_SUMMARY") })
        assertTrue(alerts.any { it.dedupKey.contains("VAULT_BIG_MOVE|AMZN|DOWN") })
        assertTrue(alerts.any { it.dedupKey.contains("FX_BELOW|MXN") })
        // Strict Option A check: zero dollar signs or share quantities in any alert
        alerts.forEach { alert ->
            assertFalse(alert.title.contains("$"))
            assertFalse(alert.body.contains("$"))
            assertFalse(alert.body.contains("shares"))
        }

        // When vaultPublicTickerAlertsEnabled is OFF, no ticker is mentioned at all
        val strictGeneric = NotificationEvaluator.evaluateLockedVaultAlerts(
            publicQuotes = publicQuotes,
            preferences = prefsWithTickers.copy(
                notifications = prefsWithTickers.notifications.copy(
                    vaultPublicTickerAlertsEnabled = false,
                    fxAlertEnabled = false
                )
            ),
            targetCurrencyRateFromUsd = 18.75,
            isEodWindow = true,
            today = today,
            localTime = midday
        )
        assertEquals(1, strictGeneric.size)
        assertEquals("$today|VAULT_EOD_GENERIC", strictGeneric.first().dedupKey)
        assertFalse(strictGeneric.first().body.contains("AMZN"))
    }

    @Test
    fun encryptedBackupRoundTripsNotificationPreferences() {
        val originalNotif = NotificationPreferences(
            enabled = true,
            eodSummaryEnabled = true,
            eodMinMovePercent = 1.0,
            trendAlertsEnabled = true,
            singleAssetMoveThresholdPercent = 8.0,
            vestingRemindersEnabled = false,
            rebalanceDriftEnabled = true,
            rebalanceDriftThresholdPercent = 5.0,
            fxAlertEnabled = true,
            fxAlertAboveRate = 21.25,
            fxAlertBelowRate = 18.50,
            quietHoursEnabled = true,
            quietHoursStartHour = 22,
            quietHoursEndHour = 7,
            vaultPublicTickerAlertsEnabled = false
        )
        val prefs = UserPreferences(notifications = originalNotif)
        val encrypted = EncryptedBackupManager.encryptBackup(
            holdings = listOf(sampleHolding()),
            preferences = prefs,
            passphrase = "strong-test-passphrase".toCharArray(),
            iterations = 10_000
        )
        val restored = EncryptedBackupManager.decryptBackup(
            encryptedBytes = encrypted,
            passphrase = "strong-test-passphrase".toCharArray()
        )
        assertEquals(originalNotif, restored.preferences.notifications)
    }
}
