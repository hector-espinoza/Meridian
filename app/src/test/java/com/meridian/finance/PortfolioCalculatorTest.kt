package com.meridian.finance

import com.meridian.finance.data.worker.MarketCloseSyncWorker
import com.meridian.finance.domain.calculator.PortfolioCalculator
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.CryptoHalvingConfig
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.ForecastHorizon
import com.meridian.finance.domain.model.IntradayPoint
import com.meridian.finance.domain.model.LiveQuote
import com.meridian.finance.domain.model.TimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class PortfolioCalculatorTest {

    private val nyZone = ZoneId.of("America/New_York")

    private fun sampleHoldings(): List<AssetHolding> = listOf(
        AssetHolding(
            id = 1L,
            symbol = "VOO",
            name = "Vanguard S&P 500 ETF",
            assetClass = AssetClass.STOCK_ETF,
            quantity = 10.0,
            projectedAnnualRate = 0.10,
            rateSource = "Live 5Y market CAGR",
            manualUnitPriceUsd = 500.0,
            lastClosePriceUsd = 500.0,
            lastCloseEpochDay = LocalDate.of(2026, 6, 12).toEpochDay(),
            createdAtEpochMs = 1L
        ),
        AssetHolding(
            id = 2L,
            symbol = "HYSA",
            name = "High-Yield Savings",
            assetClass = AssetClass.CASH_HYSA,
            quantity = 5000.0,
            projectedAnnualRate = 0.04,
            rateSource = "Custom 4.0% APY",
            manualUnitPriceUsd = 1.0,
            lastClosePriceUsd = 1.0,
            lastCloseEpochDay = LocalDate.of(2026, 6, 12).toEpochDay(),
            createdAtEpochMs = 2L
        )
    )

    @Test
    fun lastCompletedMarketDay_excludesUnclosedWeekdaySession() {
        // Tuesday at 11:30 AM ET -> market is still open; last completed day must be Monday
        val tuesdayMidday = ZonedDateTime.of(2026, 6, 16, 11, 30, 0, 0, nyZone).toInstant()
        assertEquals(LocalDate.of(2026, 6, 15), PortfolioCalculator.lastCompletedMarketDay(tuesdayMidday))

        // Tuesday at 16:20 ET -> market closed & settled; Tuesday counts as completed
        val tuesdayAfterClose = ZonedDateTime.of(2026, 6, 16, 16, 20, 0, 0, nyZone).toInstant()
        assertEquals(LocalDate.of(2026, 6, 16), PortfolioCalculator.lastCompletedMarketDay(tuesdayAfterClose))

        // Sunday afternoon -> last completed day must be Friday
        val sunday = ZonedDateTime.of(2026, 6, 14, 15, 0, 0, 0, nyZone).toInstant()
        assertEquals(LocalDate.of(2026, 6, 12), PortfolioCalculator.lastCompletedMarketDay(sunday))
    }

    @Test
    fun computeProjectedCagr_calculatesAccurateAnnualizedRate() {
        // 100 -> 161.051 over 5 years is exactly 10% CAGR
        val rate = PortfolioCalculator.computeProjectedCagr(
            startPrice = 100.0,
            endPrice = 161.051,
            years = 5.0,
            fallback = 0.08
        )
        assertEquals(0.10, rate, 0.001)

        // Clamps extreme returns safely
        val clamped = PortfolioCalculator.computeProjectedCagr(
            startPrice = 1.0,
            endPrice = 1000.0,
            years = 2.0,
            fallback = 0.08
        )
        assertEquals(0.60, clamped, 0.0001)
    }

    @Test
    fun buildValuations_appliesFxAndEphemeralLiveQuotes() {
        val holdings = sampleHoldings()
        val liveQuotes = mapOf(
            "VOO" to LiveQuote(
                symbol = "VOO",
                priceUsd = 550.0,
                previousCloseUsd = 500.0,
                marketState = "REGULAR",
                fetchedAtEpochMs = 1000L
            )
        )
        // FX = 0.90 EUR per USD
        val valuations = PortfolioCalculator.buildValuations(holdings, liveQuotes, fxRateFromUsd = 0.90)
        assertEquals(2, valuations.size)

        val voo = valuations.first { it.holding.symbol == "VOO" }
        // 10 * 550 USD * 0.90 = 4950 EUR
        assertEquals(4950.0, voo.totalValueDisplay, 0.01)
        assertEquals(10.0, voo.dayChangePercent, 0.01)
        assertTrue(voo.isLiveQuoted)

        val weightSum = valuations.sumOf { it.weightPercent }
        assertEquals(100.0, weightSum, 0.01)
    }

    @Test
    fun buildHistoricalSeries_supportsAllRequestedTimeRanges() {
        val holdings = sampleHoldings()
        val now = ZonedDateTime.of(2026, 6, 16, 15, 0, 0, 0, nyZone).toInstant()
        val today = LocalDate.of(2026, 6, 16)

        val eodRecords = (365 * 5 downTo 1 step 7).map { daysAgo ->
            DailyCloseRecord(
                symbol = "VOO",
                epochDay = today.minusDays(daysAgo.toLong()).toEpochDay(),
                closePriceUsd = 350.0 + ((365 * 5 - daysAgo) * 0.08)
            )
        }
        val intraday = (0..10).map { step ->
            IntradayPoint(
                timestampEpochMs = now.toEpochMilli() - ((10 - step) * 300_000L),
                priceUsd = 500.0 + step * 0.5
            )
        }
        val liveQuotes = mapOf(
            "VOO" to LiveQuote("VOO", 505.0, 500.0, "REGULAR", now.toEpochMilli())
        )

        TimeRange.entries.forEach { range ->
            val series = PortfolioCalculator.buildHistoricalSeries(
                holdings = holdings,
                eodHistoryBySymbol = mapOf("VOO" to eodRecords),
                liveQuotes = liveQuotes,
                intradayBySymbol = mapOf("VOO" to intraday),
                range = range,
                fxRateFromUsd = 1.0,
                now = now
            )
            assertTrue("Expected >= 2 points for range ${range.label}", series.size >= 2)
        }
    }

    @Test
    fun buildForecast_compoundsCorrectlyWithConfidenceBands() {
        val holdings = sampleHoldings()
        val forecast = PortfolioCalculator.buildForecast(
            holdings = holdings,
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y10,
            monthlyContributionDisplay = 200.0
        )

        assertEquals(10_000.0, forecast.currentTotalDisplay, 0.01)
        assertTrue(forecast.projectedConservativeDisplay < forecast.projectedBaseDisplay)
        assertTrue(forecast.projectedBaseDisplay < forecast.projectedOptimisticDisplay)
        assertTrue(forecast.growthMultiple > 1.5)
        assertNotNull(forecast.doublingYears)
        assertEquals(2, forecast.assetRows.size)
        assertTrue(forecast.series.size >= 10)
    }

    @Test
    fun marketCloseWorkerDelay_targetsPostCloseWindow() {
        val beforeClose = ZonedDateTime.of(2026, 6, 16, 14, 20, 0, 0, nyZone)
        assertEquals(120L, MarketCloseSyncWorker.computeInitialDelayMinutes(beforeClose))

        val afterClose = ZonedDateTime.of(2026, 6, 16, 17, 20, 0, 0, nyZone)
        assertEquals(23L * 60L, MarketCloseSyncWorker.computeInitialDelayMinutes(afterClose))
    }

    @Test
    fun userPreferences_togglesBetweenUsdAndTargetCurrency() {
        val defaultPrefs = com.meridian.finance.domain.model.UserPreferences()
        assertEquals(com.meridian.finance.domain.model.CurrencyCode.MXN, defaultPrefs.targetCurrency)
        assertEquals(com.meridian.finance.domain.model.CurrencyCode.MXN, defaultPrefs.activeCurrency)

        val usdOnly = defaultPrefs.copy(convertToTargetCurrency = false)
        assertEquals(com.meridian.finance.domain.model.CurrencyCode.USD, usdOnly.activeCurrency)

        val eurTarget = defaultPrefs.copy(
            targetCurrency = com.meridian.finance.domain.model.CurrencyCode.EUR,
            convertToTargetCurrency = true
        )
        assertEquals(com.meridian.finance.domain.model.CurrencyCode.EUR, eurTarget.activeCurrency)
    }

    @Test
    fun vestingEquity_respectsDashboardToggleAndTaxWithholding() {
        val vested = AssetHolding(
            id = 1L,
            symbol = "AMZN",
            name = "Amazon",
            assetClass = AssetClass.STOCK_ETF,
            quantity = 10.0,
            projectedAnnualRate = 0.20,
            rateSource = "Custom",
            manualUnitPriceUsd = 200.0,
            lastClosePriceUsd = 200.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L,
            isVesting = false
        )
        val vesting = vested.copy(
            id = 2L,
            quantity = 100.0,
            isVesting = true,
            vestingEpochDay = LocalDate.of(2027, 6, 15).toEpochDay(),
            taxWithholdingPercent = 0.35
        )

        val excluded = PortfolioCalculator.buildValuations(
            holdings = listOf(vested, vesting),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            includeVesting = false
        )
        assertEquals(1, excluded.size)
        assertEquals(2_000.0, excluded.sumOf { it.totalValueUsd }, 0.01)

        val included = PortfolioCalculator.buildValuations(
            holdings = listOf(vested, vesting),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            includeVesting = true
        )
        assertEquals(2, included.size)
        // Vested: 10 * 200 = 2000; Vesting net: 100 * (1 - 0.35) * 200 = 65 * 200 = 13000 -> total 15000
        assertEquals(15_000.0, included.sumOf { it.totalValueUsd }, 0.01)
    }

    @Test
    fun autoVestingPlan_mergesMaturedGrantsAndConvertsStandalone() {
        val today = LocalDate.of(2027, 6, 15)
        val existingVestedAmzn = AssetHolding(
            id = 10L,
            symbol = "AMZN",
            name = "Amazon",
            assetClass = AssetClass.STOCK_ETF,
            quantity = 20.0,
            projectedAnnualRate = 0.15,
            rateSource = "Custom",
            manualUnitPriceUsd = 200.0,
            lastClosePriceUsd = 200.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L,
            isVesting = false
        )
        val maturedAmznGrant = existingVestedAmzn.copy(
            id = 11L,
            quantity = 100.0,
            isVesting = true,
            vestingEpochDay = today.toEpochDay(),
            taxWithholdingPercent = 0.35
        )
        val maturedMsftStandalone = existingVestedAmzn.copy(
            id = 12L,
            symbol = "MSFT",
            name = "Microsoft",
            quantity = 40.0,
            isVesting = true,
            vestingEpochDay = today.minusDays(5).toEpochDay(),
            taxWithholdingPercent = 0.30
        )
        val futureGrant = existingVestedAmzn.copy(
            id = 13L,
            quantity = 50.0,
            isVesting = true,
            vestingEpochDay = today.plusMonths(6).toEpochDay(),
            taxWithholdingPercent = 0.35
        )

        val plan = PortfolioCalculator.buildAutoVestingPlan(
            holdings = listOf(existingVestedAmzn, maturedAmznGrant, maturedMsftStandalone, futureGrant),
            today = today
        )

        assertTrue(plan.hasChanges)
        // AMZN grant (id 11) deleted and 65 net shares added to id 10 (20 + 65 = 85)
        assertEquals(listOf(11L), plan.deletedIds)
        val mergedAmzn = plan.updatedHoldings.first { it.id == 10L }
        assertEquals(85.0, mergedAmzn.quantity, 0.001)
        assertFalse(mergedAmzn.isVesting)

        // MSFT grant (id 12) had no existing vested row -> converted in-place to 40 * 0.70 = 28 vested shares
        val convertedMsft = plan.updatedHoldings.first { it.id == 12L }
        assertEquals(28.0, convertedMsft.quantity, 0.001)
        assertFalse(convertedMsft.isVesting)
        assertEquals(null, convertedMsft.vestingEpochDay)
    }

    @Test
    fun forecast_vestingEquityStepsInOnVestingDateNetOfTax() {
        val now = ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, nyZone).toInstant()
        val vestDate = LocalDate.of(2027, 6, 22) // 6 months in the future
        val vestingGrant = AssetHolding(
            id = 1L,
            symbol = "AMZN",
            name = "Amazon",
            assetClass = AssetClass.STOCK_ETF,
            quantity = 100.0,
            projectedAnnualRate = 0.0, // 0% growth to verify pure cliff step-in math
            rateSource = "Custom",
            manualUnitPriceUsd = 100.0,
            lastClosePriceUsd = 100.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L,
            isVesting = true,
            vestingEpochDay = vestDate.toEpochDay(),
            taxWithholdingPercent = 0.35
        )

        val forecast = PortfolioCalculator.buildForecast(
            holdings = listOf(vestingGrant),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y1,
            now = now,
            includeVestingInForecast = true
        )

        // Today (month 0) is 0 because grant is still unvested
        assertEquals(0.0, forecast.currentTotalDisplay, 0.01)
        assertEquals(0.0, forecast.series.first().value, 0.01)
        // After vest date (month 12), 100 * (1 - 0.35) * $100 = $6,500
        assertEquals(6_500.0, forecast.projectedBaseDisplay, 0.01)

        val excludedForecast = PortfolioCalculator.buildForecast(
            holdings = listOf(vestingGrant),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y1,
            now = now,
            includeVestingInForecast = false
        )
        assertEquals(0.0, excludedForecast.projectedBaseDisplay, 0.01)
    }

    @Test
    fun forecast_equityCompoundingPureVsMeanReverting() {
        val now = ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, nyZone).toInstant()
        val highGrowthEquity = AssetHolding(
            id = 1L,
            symbol = "AMZN",
            name = "Amazon",
            assetClass = AssetClass.STOCK_ETF,
            quantity = 1.0,
            projectedAnnualRate = 0.50,
            rateSource = "Custom 50%",
            manualUnitPriceUsd = 10.0,
            lastClosePriceUsd = 10.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L
        )

        // Pure compounding: $10 at 50%/yr -> Year 1 = $15, Year 3 = $33.75
        val pure3Y = PortfolioCalculator.buildForecast(
            holdings = listOf(highGrowthEquity),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y3,
            now = now,
            equityMeanReversionEnabled = false
        )
        assertEquals(15.0, pure3Y.series[12].value, 0.05)
        assertEquals(22.5, pure3Y.series[24].value, 0.05)
        assertEquals(33.75, pure3Y.projectedBaseDisplay, 0.1)

        // Mean-reverting matches pure in Y1-Y3, then tapers sharply vs pure over 10Y
        val tapered10Y = PortfolioCalculator.buildForecast(
            holdings = listOf(highGrowthEquity),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y10,
            now = now,
            equityMeanReversionEnabled = true
        )
        val pure10Y = PortfolioCalculator.buildForecast(
            holdings = listOf(highGrowthEquity),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y10,
            now = now,
            equityMeanReversionEnabled = false
        )
        assertTrue(tapered10Y.projectedBaseDisplay > 33.75)
        assertTrue(tapered10Y.projectedBaseDisplay < pure10Y.projectedBaseDisplay * 0.35)
    }

    @Test
    fun forecast_cryptoFourYearHalvingCycleProducesExpectedPeakAndDrawdown() {
        val cfg = CryptoHalvingConfig(
            enabled = true,
            startYear = 2024,
            startMonth = 1,
            bullPeakMultiplier = 3.0,
            peakHoldYears = 1.0,
            drawdownPercent = 0.50,
            floorHoldYears = 3.0
        )

        // At cycle start (Jan 2024): index = 1.0
        val startIdx = PortfolioCalculator.cryptoCycleIndex(2024.0, cfg)
        assertEquals(1.0, startIdx, 0.001)

        // Mid peak plateau (2024.6): index = 3.0x
        val peakIdx = PortfolioCalculator.cryptoCycleIndex(2024.6, cfg)
        assertEquals(3.0, peakIdx, 0.001)

        // Floor consolidation (2026.0): 50% drop from 3.0x = 1.5x
        val floorIdx = PortfolioCalculator.cryptoCycleIndex(2026.0, cfg)
        assertEquals(1.5, floorIdx, 0.001)

        // Next cycle start (2028.0): seamless 1.5x net per 4-year cycle
        val nextStartIdx = PortfolioCalculator.cryptoCycleIndex(2028.0, cfg)
        assertEquals(1.5, nextStartIdx, 0.001)

        // Next cycle peak (2028.6): 1.5 * 3.0 = 4.5x
        val nextPeakIdx = PortfolioCalculator.cryptoCycleIndex(2028.6, cfg)
        assertEquals(4.5, nextPeakIdx, 0.001)

        // Forecast anchors cleanly to today's actual portfolio value at month 0
        val btc = AssetHolding(
            id = 1L,
            symbol = "BTC-USD",
            name = "Bitcoin",
            assetClass = AssetClass.CRYPTO,
            quantity = 1.0,
            projectedAnnualRate = 0.20,
            rateSource = "Custom",
            manualUnitPriceUsd = 100_000.0,
            lastClosePriceUsd = 100_000.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L
        )
        val now = ZonedDateTime.of(2026, 1, 1, 12, 0, 0, 0, nyZone).toInstant()
        val forecast = PortfolioCalculator.buildForecast(
            holdings = listOf(btc),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y5,
            now = now,
            cryptoHalvingConfig = cfg
        )
        assertEquals(100_000.0, forecast.series.first().value, 0.01)
        // Peak during 2028-2029 inside the 5Y window should reach ~3x today's floor ($300k)
        val maxVal = forecast.series.maxOf { it.value }
        assertEquals(300_000.0, maxVal, 1_500.0)
    }
}
