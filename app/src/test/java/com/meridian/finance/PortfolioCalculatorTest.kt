package com.meridian.finance

import com.meridian.finance.data.worker.MarketCloseSyncWorker
import com.meridian.finance.domain.calculator.PortfolioCalculator
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.ForecastHorizon
import com.meridian.finance.domain.model.IntradayPoint
import com.meridian.finance.domain.model.LiveQuote
import com.meridian.finance.domain.model.TimeRange
import org.junit.Assert.assertEquals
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
        assertEquals(0.35, clamped, 0.0001)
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
}
