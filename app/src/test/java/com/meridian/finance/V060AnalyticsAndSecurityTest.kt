package com.meridian.finance

import com.meridian.finance.domain.calculator.PortfolioCalculator
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.DailyFxRecord
import com.meridian.finance.domain.model.IntradayPoint
import com.meridian.finance.domain.model.LiveQuote
import com.meridian.finance.domain.model.TimeRange
import com.meridian.finance.domain.model.UserPreferences
import com.meridian.finance.security.EncryptedBackupManager
import com.meridian.finance.security.EnvelopeCryptoEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class V060AnalyticsAndSecurityTest {

    private val nyZone = ZoneId.of("America/New_York")

    private fun sampleStock(
        id: Long,
        symbol: String,
        qty: Double,
        price: Double,
        avgCost: Double = 0.0,
        isVesting: Boolean = false,
        vestingDay: Long? = null
    ) = AssetHolding(
        id = id,
        symbol = symbol,
        name = symbol,
        assetClass = AssetClass.STOCK_ETF,
        quantity = qty,
        projectedAnnualRate = 0.10,
        rateSource = "Test",
        manualUnitPriceUsd = price,
        lastClosePriceUsd = price,
        lastCloseEpochDay = 20000L,
        createdAtEpochMs = id,
        isVesting = isVesting,
        vestingEpochDay = vestingDay,
        includeInDashboard = !isVesting,
        averageCostUsd = avgCost
    )

    @Test
    fun todaysChangeExcludesSyntheticNonMarketAccrual_andMatches1DPrevCloseAnchor() {
        val stock = sampleStock(1L, "AAPL", qty = 10.0, price = 95.0)
        val cash = AssetHolding(
            id = 2L,
            symbol = "HYSA",
            name = "Cash",
            assetClass = AssetClass.CASH_HYSA,
            quantity = 10_000.0,
            projectedAnnualRate = 0.05,
            rateSource = "Test",
            manualUnitPriceUsd = 1.0,
            lastClosePriceUsd = 1.0,
            lastCloseEpochDay = 20000L,
            createdAtEpochMs = 2L
        )
        // AAPL gapped down from $100 prev close to $95 (-$50 total on 10 shares)
        val liveQuotes = mapOf(
            "AAPL" to LiveQuote("AAPL", priceUsd = 95.0, previousCloseUsd = 100.0, marketState = "REGULAR", fetchedAtEpochMs = 1_700_000_000_000L)
        )
        val intraday = mapOf(
            "AAPL" to listOf(
                IntradayPoint(1_700_000_000_000L, 96.0),
                IntradayPoint(1_700_000_300_000L, 95.0)
            )
        )

        val valuations = PortfolioCalculator.buildValuations(
            holdings = listOf(stock, cash),
            liveQuotes = liveQuotes,
            fxRateFromUsd = 1.0,
            range = TimeRange.D1
        )
        val cashVal = valuations.first { it.holding.symbol == "HYSA" }
        assertEquals(0.0, cashVal.dayChangeDisplay, 0.0001)

        val series1D = PortfolioCalculator.buildHistoricalSeries(
            holdings = listOf(stock, cash),
            eodHistoryBySymbol = emptyMap(),
            liveQuotes = liveQuotes,
            intradayBySymbol = intraday,
            range = TimeRange.D1,
            fxRateFromUsd = 1.0
        )
        assertEquals("Prev Close", series1D.first().label)
        assertEquals(11_000.0, series1D.first().value, 0.01) // $100*10 + $10,000
        assertEquals(10_950.0, series1D.last().value, 0.01)  // $95*10 + $10,000

        val stats = PortfolioCalculator.buildPortfolioStats(valuations, series1D)
        assertEquals(-50.0, stats.dailyChangeDisplay, 0.01)
        assertEquals(-50.0, stats.periodChangeDisplay, 0.01)
    }

    @Test
    fun topMoverUsesAbsoluteSwingAndLaggardShowsWorstInActiveRange() {
        val aapl = sampleStock(1L, "AAPL", qty = 10.0, price = 102.0)
        val tsla = sampleStock(2L, "TSLA", qty = 10.0, price = 90.0)
        val liveQuotes = mapOf(
            "AAPL" to LiveQuote("AAPL", 102.0, 100.0, "REGULAR", 0L), // +2%
            "TSLA" to LiveQuote("TSLA", 90.0, 100.0, "REGULAR", 0L)   // -10%
        )
        val valuations = PortfolioCalculator.buildValuations(
            holdings = listOf(aapl, tsla),
            liveQuotes = liveQuotes,
            fxRateFromUsd = 1.0,
            range = TimeRange.D1
        )
        val stats = PortfolioCalculator.buildPortfolioStats(valuations, emptyList())
        assertEquals("TSLA", stats.topMover?.holding?.symbol)
        assertEquals(-10.0, stats.topMover?.periodChangePercent ?: 0.0, 0.01)
        assertEquals("TSLA", stats.laggard?.holding?.symbol)
        assertEquals("AAPL", stats.topPerformer?.holding?.symbol)
    }

    @Test
    fun costBasisAndWeightedAverageCost_computeUnrealizedPnlAccurately() {
        val newAvg = PortfolioCalculator.computeWeightedAverageCost(
            oldQuantity = 10.0,
            oldAverageCostUsd = 100.0,
            buyQuantity = 10.0,
            buyPriceUsd = 140.0
        )
        assertEquals(120.0, newAvg, 0.0001)

        val holding = sampleStock(1L, "VOO", qty = 20.0, price = 150.0, avgCost = newAvg)
        val valuations = PortfolioCalculator.buildValuations(listOf(holding), emptyMap(), fxRateFromUsd = 20.0)
        val v = valuations.first()
        // Cost basis = 20 * 120 * 20 = 48,000; Value = 20 * 150 * 20 = 60,000; Gain = +12,000 (+25%)
        assertEquals(48_000.0, v.costBasisDisplay, 0.01)
        assertEquals(12_000.0, v.unrealizedGainDisplay, 0.01)
        assertEquals(25.0, v.unrealizedGainPercent ?: 0.0, 0.01)

        val stats = PortfolioCalculator.buildPortfolioStats(valuations, emptyList())
        assertEquals(12_000.0, stats.totalUnrealizedGainDisplay, 0.01)
        assertEquals(25.0, stats.totalUnrealizedGainPercent ?: 0.0, 0.01)
    }

    @Test
    fun historicalFxRatesAndBenchmarkOverlayNormalizeCorrectly() {
        val today = LocalDate.of(2026, 6, 15)
        val now = today.atTime(17, 0).atZone(nyZone).toInstant()
        val d1 = today.minusDays(20).toEpochDay()
        val d2 = today.minusDays(10).toEpochDay()
        val d3 = today.minusDays(1).toEpochDay()

        val stock = sampleStock(1L, "VOO", qty = 10.0, price = 120.0)
        val eod = mapOf(
            "VOO" to listOf(
                DailyCloseRecord("VOO", d1, 100.0),
                DailyCloseRecord("VOO", d2, 110.0),
                DailyCloseRecord("VOO", d3, 120.0)
            )
        )
        val fxHistory = listOf(
            DailyFxRecord("MXN", d1, 17.0),
            DailyFxRecord("MXN", d2, 18.0),
            DailyFxRecord("MXN", d3, 20.0)
        )
        val series = PortfolioCalculator.buildHistoricalSeries(
            holdings = listOf(stock),
            eodHistoryBySymbol = eod,
            liveQuotes = emptyMap(),
            intradayBySymbol = emptyMap(),
            range = TimeRange.M1,
            fxRateFromUsd = 20.0,
            now = now,
            fxHistory = fxHistory
        )
        // First day should use historical 17.0 MXN/USD -> 10 * 100 * 17 = 17,000 MXN
        assertEquals(17_000.0, series.first().value, 0.01)
        // Last day uses 20.0 MXN/USD -> 10 * 120 * 20 = 24,000 MXN
        assertEquals(24_000.0, series.last().value, 0.01)

        val benchEod = listOf(
            DailyCloseRecord("^GSPC", d1, 5000.0),
            DailyCloseRecord("^GSPC", d2, 5250.0),
            DailyCloseRecord("^GSPC", d3, 5500.0)
        )
        val (benchPoints, benchReturn) = PortfolioCalculator.buildBenchmarkOverlaySeries(
            portfolioSeries = series,
            benchmarkRecords = benchEod,
            range = TimeRange.M1,
            fxRateFromUsd = 20.0,
            fxHistory = fxHistory
        )
        assertEquals(series.size, benchPoints.size)
        // Normalized to start at exact same portfolio starting value
        assertEquals(series.first().value, benchPoints.first().value, 0.01)
        assertNotNull(benchReturn)
        assertTrue((benchReturn ?: 0.0) > 20.0) // +10% USD * +17.6% MXN
    }

    @Test
    fun targetAllocationDriftAndUpcomingVestsAndPassiveIncomeComputeCorrectly() {
        val today = LocalDate.of(2026, 6, 15)
        val stock = sampleStock(1L, "VOO", qty = 80.0, price = 100.0) // $8,000 (80%)
        val cash = AssetHolding(
            id = 2L,
            symbol = "HYSA",
            name = "Cash",
            assetClass = AssetClass.CASH_HYSA,
            quantity = 2_000.0,
            projectedAnnualRate = 0.05,
            rateSource = "APY",
            manualUnitPriceUsd = 1.0,
            lastClosePriceUsd = 1.0,
            lastCloseEpochDay = 20000L,
            createdAtEpochMs = 2L
        ) // $2,000 (20%) -> $100/yr passive
        val vestLater = sampleStock(3L, "AMZN", qty = 100.0, price = 200.0, isVesting = true, vestingDay = today.plusDays(60).toEpochDay())
        val vestSooner = sampleStock(4L, "AMZN", qty = 50.0, price = 200.0, isVesting = true, vestingDay = today.plusDays(15).toEpochDay())

        val all = listOf(stock, cash, vestLater, vestSooner)
        val valuations = PortfolioCalculator.buildValuations(all, emptyMap(), fxRateFromUsd = 1.0)
        val stats = PortfolioCalculator.buildPortfolioStats(
            valuations = valuations,
            chartSeries = emptyList(),
            allHoldings = all,
            fxRateFromUsd = 1.0,
            targetAllocationEnabled = true,
            targetAllocations = mapOf(AssetClass.STOCK_ETF to 60.0, AssetClass.CASH_HYSA to 40.0),
            today = today
        )

        val eqAlloc = stats.allocations.first { it.assetClass == AssetClass.STOCK_ETF }
        assertEquals(80.0, eqAlloc.weightPercent, 0.01)
        assertEquals(60.0, eqAlloc.targetWeightPercent ?: 0.0, 0.01)
        assertEquals(20.0, eqAlloc.driftPercent ?: 0.0, 0.01)

        assertEquals(100.0, stats.estimatedAnnualPassiveIncomeDisplay, 0.01)
        assertEquals(2, stats.upcomingVests.size)
        assertEquals(4L, stats.upcomingVests.first().holdingId) // sorted chronologically
        assertEquals(32.5, stats.upcomingVests.first().netShares, 0.01) // 50 * (1 - 0.35)
    }

    @Test
    fun cooldownScheduleEnforces30s5m15mWithoutAutoWipe() {
        assertEquals(0L, EnvelopeCryptoEngine.computeLockoutSeconds(4))
        assertEquals(30L, EnvelopeCryptoEngine.computeLockoutSeconds(5))
        assertEquals(30L, EnvelopeCryptoEngine.computeLockoutSeconds(6))
        assertEquals(300L, EnvelopeCryptoEngine.computeLockoutSeconds(7))
        assertEquals(300L, EnvelopeCryptoEngine.computeLockoutSeconds(8))
        assertEquals(900L, EnvelopeCryptoEngine.computeLockoutSeconds(9))
        assertEquals(900L, EnvelopeCryptoEngine.computeLockoutSeconds(25))
    }

    @Test
    fun encryptedBackupRoundTripsAverageCostAndTargetAllocations() {
        val holding = sampleStock(1L, "MSFT", qty = 15.0, price = 430.0, avgCost = 345.50)
        val prefs = UserPreferences(
            targetAllocationEnabled = true,
            targetAllocations = mapOf(
                AssetClass.STOCK_ETF to 70.0,
                AssetClass.CASH_HYSA to 30.0
            )
        )
        val encrypted = EncryptedBackupManager.encryptBackup(
            holdings = listOf(holding),
            preferences = prefs,
            passphrase = "test-passphrase-123".toCharArray(),
            iterations = 20_000
        )
        val restored = EncryptedBackupManager.decryptBackup(
            encryptedBytes = encrypted,
            passphrase = "test-passphrase-123".toCharArray()
        )
        assertEquals(345.50, restored.holdings.first().averageCostUsd, 0.001)
        assertTrue(restored.preferences.targetAllocationEnabled)
        assertEquals(70.0, restored.preferences.targetAllocations[AssetClass.STOCK_ETF] ?: 0.0, 0.001)
        assertEquals(30.0, restored.preferences.targetAllocations[AssetClass.CASH_HYSA] ?: 0.0, 0.001)
    }
}
