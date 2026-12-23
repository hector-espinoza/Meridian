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
import com.meridian.finance.domain.model.PropertyCountry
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
    fun vestingEquity_respectsPerAssetDashboardFlagAndTaxWithholding() {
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
            isVesting = false,
            includeInDashboard = true
        )
        val vestingExcluded = vested.copy(
            id = 2L,
            quantity = 100.0,
            isVesting = true,
            vestingEpochDay = LocalDate.of(2027, 6, 15).toEpochDay(),
            taxWithholdingPercent = 0.35,
            includeInDashboard = false
        )

        val excluded = PortfolioCalculator.buildValuations(
            holdings = listOf(vested, vestingExcluded),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            filterForDashboard = true
        )
        assertEquals(1, excluded.size)
        assertEquals(2_000.0, excluded.sumOf { it.totalValueUsd }, 0.01)

        val included = PortfolioCalculator.buildValuations(
            holdings = listOf(vested, vestingExcluded.copy(includeInDashboard = true)),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            filterForDashboard = true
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
            holdings = listOf(vestingGrant.copy(includeInForecast = true)),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y1,
            now = now
        )

        // Today (month 0) is 0 because grant is still unvested
        assertEquals(0.0, forecast.currentTotalDisplay, 0.01)
        assertEquals(0.0, forecast.series.first().value, 0.01)
        // After vest date (month 12), 100 * (1 - 0.35) * $100 = $6,500
        assertEquals(6_500.0, forecast.projectedBaseDisplay, 0.01)

        val excludedForecast = PortfolioCalculator.buildForecast(
            holdings = listOf(vestingGrant.copy(includeInForecast = false)),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y1,
            now = now
        )
        assertEquals(0.0, excludedForecast.projectedBaseDisplay, 0.01)
        assertEquals(1, excludedForecast.excludedForecastCount)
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

    @Test
    fun realEstate_ownedVsMortgagedEquityAndTotalAssets() {
        val ownedMx = AssetHolding(
            id = 10L,
            symbol = "MX-CDMX",
            name = "Condesa Apartment",
            assetClass = AssetClass.REAL_ESTATE,
            quantity = 1.0,
            projectedAnnualRate = 0.065,
            rateSource = PropertyCountry.MX.appreciationSource,
            manualUnitPriceUsd = 300_000.0,
            lastClosePriceUsd = 300_000.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L,
            propertyCountry = PropertyCountry.MX,
            isMortgaged = false
        )
        val mortgagedUs = AssetHolding(
            id = 11L,
            symbol = "RE-78701",
            name = "Austin Home",
            assetClass = AssetClass.REAL_ESTATE,
            quantity = 1.0,
            projectedAnnualRate = 0.045,
            rateSource = PropertyCountry.US.appreciationSource,
            manualUnitPriceUsd = 500_000.0,
            lastClosePriceUsd = 500_000.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 2L,
            propertyCountry = PropertyCountry.US,
            isMortgaged = true,
            mortgageBalanceUsd = 320_000.0,
            mortgageMonthlyPaymentUsd = 2_400.0,
            mortgageAnnualInterestRate = 0.065
        )

        val valuations = PortfolioCalculator.buildValuations(
            holdings = listOf(ownedMx, mortgagedUs),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0
        )
        assertEquals(2, valuations.size)

        val mxVal = valuations.first { it.holding.symbol == "MX-CDMX" }
        val usVal = valuations.first { it.holding.symbol == "RE-78701" }
        // Fully owned: full $300k counts
        assertEquals(300_000.0, mxVal.totalValueUsd, 0.01)
        // Mortgaged: net equity = $500k - $320k = $180k
        assertEquals(180_000.0, usVal.totalValueUsd, 0.01)
        // Total assets = $480k
        assertEquals(480_000.0, valuations.sumOf { it.totalValueUsd }, 0.01)
    }

    @Test
    fun realEstate_mortgageAmortizationAndForecastToggle() {
        val now = ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, nyZone).toInstant()
        val house = AssetHolding(
            id = 20L,
            symbol = "RE-HOME",
            name = "Austin Residence",
            assetClass = AssetClass.REAL_ESTATE,
            quantity = 1.0,
            projectedAnnualRate = 0.045,
            rateSource = PropertyCountry.US.appreciationSource,
            manualUnitPriceUsd = 450_000.0,
            lastClosePriceUsd = 450_000.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L,
            propertyCountry = PropertyCountry.US,
            isMortgaged = true,
            mortgageBalanceUsd = 270_000.0,
            mortgageMonthlyPaymentUsd = 2_200.0,
            mortgageAnnualInterestRate = 0.06
        )

        // Direct 10-year amortization check: property grows with stabilization ceiling & mortgage shrinks monthly
        val proj10Y = PortfolioCalculator.projectRealEstateEquity(
            marketValueToday = 450_000.0,
            mortgageBalanceToday = 270_000.0,
            annualAppreciationRate = 0.045,
            mortgageAnnualInterestRate = 0.06,
            monthlyMortgagePayment = 2_200.0,
            months = 120,
            stabilizationEnabled = true,
            stabilizationCapMultiple = PropertyCountry.US.stabilizationCapMultiple
        )
        assertTrue(proj10Y.projectedPropertyValue > 600_000.0)
        assertTrue(proj10Y.projectedPropertyValue < 690_000.0)
        assertTrue(proj10Y.remainingMortgage < 140_000.0)
        assertEquals(proj10Y.projectedPropertyValue - proj10Y.remainingMortgage, proj10Y.projectedEquity, 0.01)

        // Uncapped mode matches pure exponential compounding
        val proj10YUncapped = PortfolioCalculator.projectRealEstateEquity(
            marketValueToday = 450_000.0,
            mortgageBalanceToday = 270_000.0,
            annualAppreciationRate = 0.045,
            mortgageAnnualInterestRate = 0.06,
            monthlyMortgagePayment = 2_200.0,
            months = 120,
            stabilizationEnabled = false
        )
        assertTrue(proj10YUncapped.projectedPropertyValue > 690_000.0)

        // Over 30 years mortgage is fully paid off -> remainingMortgage == 0 and value stays below stabilization cap
        val proj30Y = PortfolioCalculator.projectRealEstateEquity(
            marketValueToday = 450_000.0,
            mortgageBalanceToday = 270_000.0,
            annualAppreciationRate = 0.045,
            mortgageAnnualInterestRate = 0.06,
            monthlyMortgagePayment = 2_200.0,
            months = 360,
            stabilizationEnabled = true,
            stabilizationCapMultiple = PropertyCountry.US.stabilizationCapMultiple
        )
        assertEquals(0.0, proj30Y.remainingMortgage, 0.01)
        assertNotNull(proj30Y.payoffMonth)
        assertEquals(proj30Y.projectedPropertyValue, proj30Y.projectedEquity, 0.01)
        assertTrue(proj30Y.projectedPropertyValue < 450_000.0 * PropertyCountry.US.stabilizationCapMultiple)

        // Per-asset includeInForecast flag ON includes property equity; OFF excludes it cleanly
        val includedHoldings = sampleHoldings() + house.copy(includeInForecast = true)
        val excludedHoldings = sampleHoldings() + house.copy(includeInForecast = false)
        val included = PortfolioCalculator.buildForecast(
            holdings = includedHoldings,
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y10,
            now = now
        )
        val excluded = PortfolioCalculator.buildForecast(
            holdings = excludedHoldings,
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y10,
            now = now
        )
        assertEquals(0, included.excludedForecastCount)
        assertEquals(1, excluded.excludedForecastCount)
        assertTrue(included.assetRows.any { it.symbol == "RE-HOME" })
        assertFalse(excluded.assetRows.any { it.symbol == "RE-HOME" })
        assertTrue(included.projectedBaseDisplay > excluded.projectedBaseDisplay + 400_000.0)
    }

    @Test
    fun realEstate_perAssetDashboardFlagFiltersValuationsAndHistory() {
        val now = ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, nyZone).toInstant()
        val house = AssetHolding(
            id = 25L,
            symbol = "RE-US",
            name = "Home",
            assetClass = AssetClass.REAL_ESTATE,
            quantity = 1.0,
            projectedAnnualRate = 0.045,
            rateSource = PropertyCountry.US.appreciationSource,
            manualUnitPriceUsd = 400_000.0,
            lastClosePriceUsd = 400_000.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L,
            propertyCountry = PropertyCountry.US,
            isMortgaged = false
        )
        val holdingsWithRe = sampleHoldings() + house.copy(includeInDashboard = true)
        val holdingsWithoutRe = sampleHoldings() + house.copy(includeInDashboard = false)

        val withRe = PortfolioCalculator.buildValuations(
            holdings = holdingsWithRe,
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            filterForDashboard = true
        )
        val withoutRe = PortfolioCalculator.buildValuations(
            holdings = holdingsWithoutRe,
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            filterForDashboard = true
        )
        assertTrue(withRe.any { it.holding.isRealEstate })
        assertFalse(withoutRe.any { it.holding.isRealEstate })
        assertEquals(400_000.0, withRe.sumOf { it.totalValueUsd } - withoutRe.sumOf { it.totalValueUsd }, 0.01)

        val seriesWithoutRe = PortfolioCalculator.buildHistoricalSeries(
            holdings = holdingsWithoutRe,
            eodHistoryBySymbol = emptyMap(),
            liveQuotes = emptyMap(),
            intradayBySymbol = emptyMap(),
            range = TimeRange.Y1,
            fxRateFromUsd = 1.0,
            now = now,
            filterForDashboard = true
        )
        val stats = PortfolioCalculator.buildPortfolioStats(
            valuations = withoutRe,
            chartSeries = seriesWithoutRe,
            excludedDashboardCount = 1
        )
        assertEquals(1, stats.excludedDashboardCount)
        assertTrue(seriesWithoutRe.last().value < 200_000.0)
    }

    @Test
    fun realEstate_stabilizationCeilingBoundsLongRunGrowthEvenAtAggressiveRates() {
        val baseValue = 500_000.0
        val usCap = PropertyCountry.US.stabilizationCapMultiple // 2.25x = $1,125,000
        val mxCap = PropertyCountry.MX.stabilizationCapMultiple // 2.75x = $1,375,000

        // Year 1 matches initial rate closely
        val usY1 = PortfolioCalculator.projectRealEstateValue(baseValue, 0.045, 1.0, true, usCap)
        assertEquals(baseValue * 1.0442, usY1, 1_500.0)

        // 30-year aggressive 12%/yr rate stays strictly below structural ceiling instead of exploding 30x
        val usY30Hot = PortfolioCalculator.projectRealEstateValue(baseValue, 0.12, 30.0, true, usCap)
        assertTrue("Stabilized 30Y value must stay below 2.25x ceiling", usY30Hot < baseValue * usCap)
        assertTrue("Stabilized 30Y value should still show meaningful growth", usY30Hot > baseValue * 2.0)

        // Marginal rate decreases monotonically with time
        val r1 = PortfolioCalculator.effectiveRealEstateMarginalRate(0.065, 1.0, true, mxCap)
        val r10 = PortfolioCalculator.effectiveRealEstateMarginalRate(0.065, 10.0, true, mxCap)
        val r30 = PortfolioCalculator.effectiveRealEstateMarginalRate(0.065, 30.0, true, mxCap)
        assertTrue(r1 > r10 && r10 > r30 && r30 > 0.0)
    }

    @Test
    fun vestingGrouping_groupsSameTickerTogetherOrderedByVestingDate() {
        val dLate = LocalDate.of(2028, 11, 15).toEpochDay()
        val dEarly = LocalDate.of(2027, 3, 15).toEpochDay()
        val dMid = LocalDate.of(2027, 9, 15).toEpochDay()

        val amznVested = AssetHolding(
            id = 1L, symbol = "AMZN", name = "Amazon", assetClass = AssetClass.STOCK_ETF,
            quantity = 20.0, projectedAnnualRate = 0.16, rateSource = "Live",
            manualUnitPriceUsd = 200.0, lastClosePriceUsd = 200.0, lastCloseEpochDay = 0L, createdAtEpochMs = 1L
        )
        val btc = AssetHolding(
            id = 2L, symbol = "BTC-USD", name = "Bitcoin", assetClass = AssetClass.CRYPTO,
            quantity = 0.5, projectedAnnualRate = 0.22, rateSource = "Live",
            manualUnitPriceUsd = 90_000.0, lastClosePriceUsd = 90_000.0, lastCloseEpochDay = 0L, createdAtEpochMs = 2L
        )
        val amznVestLate = amznVested.copy(id = 3L, quantity = 30.0, isVesting = true, vestingEpochDay = dLate)
        val amznVestEarly = amznVested.copy(id = 4L, quantity = 10.0, isVesting = true, vestingEpochDay = dEarly)
        val amznVestMid = amznVested.copy(id = 5L, quantity = 15.0, isVesting = true, vestingEpochDay = dMid)

        // Profile grouping: AMZN vested + 3 tranches grouped together, ordered early -> mid -> late
        val profileGroups = PortfolioCalculator.groupHoldingsForDisplay(
            listOf(amznVested, btc, amznVestLate, amznVestEarly, amznVestMid)
        )
        assertEquals(2, profileGroups.size)
        val amznGroup = profileGroups.first { it.symbol == "AMZN" }
        assertTrue(amznGroup.isVestingGroup)
        assertEquals(1L, amznGroup.primaryHolding?.id)
        assertEquals(listOf(dEarly, dMid, dLate), amznGroup.vestingTranches.map { it.vestingEpochDay })

        // Forecast grouping: AMZN vested + 3 tranches grouped together, ordered early -> mid -> late
        val now = ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, nyZone).toInstant()
        val forecast = PortfolioCalculator.buildForecast(
            holdings = listOf(amznVested, btc, amznVestLate, amznVestEarly, amznVestMid),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y5,
            now = now
        )
        val forecastGroups = PortfolioCalculator.groupForecastRowsForDisplay(forecast.assetRows)
        assertEquals(2, forecastGroups.size)
        val fcAmzn = forecastGroups.first { it.symbol == "AMZN" }
        assertTrue(fcAmzn.isGrouped)
        assertEquals(1L, fcAmzn.primaryRow?.holdingId)
        assertEquals(listOf(dEarly, dMid, dLate), fcAmzn.vestingRows.map { it.vestingEpochDay })
    }

    @Test
    fun formatters_consistentFullCurrencyWithoutMixedKAbbreviation() {
        val amznFormatted = com.meridian.finance.ui.util.Formatters.formatCurrency(85_663.44, com.meridian.finance.domain.model.CurrencyCode.MXN)
        val tbillFormatted = com.meridian.finance.ui.util.Formatters.formatCurrency(159_760.00, com.meridian.finance.domain.model.CurrencyCode.MXN)
        assertEquals("MX$85,663.44", amznFormatted)
        assertEquals("MX$159,760.00", tbillFormatted)
        assertFalse(tbillFormatted.contains("K"))

        val tbillWhole = com.meridian.finance.ui.util.Formatters.formatWholeCurrency(159_760.00, com.meridian.finance.domain.model.CurrencyCode.MXN)
        assertEquals("MX$159,760", tbillWhole)
        assertFalse(tbillWhole.contains("K"))
    }

    @Test
    fun singleAssetHistoricalSeries_worksForEquitiesAndRealEstate() {
        val now = ZonedDateTime.of(2026, 6, 16, 15, 0, 0, 0, nyZone).toInstant()
        val today = LocalDate.of(2026, 6, 16)
        val voo = sampleHoldings().first()
        val house = AssetHolding(
            id = 30L,
            symbol = "RE-US",
            name = "Home",
            assetClass = AssetClass.REAL_ESTATE,
            quantity = 1.0,
            projectedAnnualRate = 0.045,
            rateSource = PropertyCountry.US.appreciationSource,
            manualUnitPriceUsd = 400_000.0,
            lastClosePriceUsd = 400_000.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L,
            propertyCountry = PropertyCountry.US,
            isMortgaged = true,
            mortgageBalanceUsd = 200_000.0,
            mortgageMonthlyPaymentUsd = 1_800.0,
            mortgageAnnualInterestRate = 0.06
        )
        val eod = (365 downTo 1 step 5).map { daysAgo ->
            DailyCloseRecord(
                symbol = "VOO",
                epochDay = today.minusDays(daysAgo.toLong()).toEpochDay(),
                closePriceUsd = 450.0 + ((365 - daysAgo) * 0.14)
            )
        }

        TimeRange.entries.forEach { range ->
            val vooSeries = PortfolioCalculator.buildSingleAssetHistoricalSeries(
                holding = voo,
                eodHistoryBySymbol = mapOf("VOO" to eod),
                liveQuotes = emptyMap(),
                intradayBySymbol = emptyMap(),
                range = range,
                fxRateFromUsd = 1.0,
                now = now
            )
            assertTrue("Expected >= 2 VOO points for ${range.label}", vooSeries.size >= 2)

            val reSeries = PortfolioCalculator.buildSingleAssetHistoricalSeries(
                holding = house,
                eodHistoryBySymbol = emptyMap(),
                liveQuotes = emptyMap(),
                intradayBySymbol = emptyMap(),
                range = range,
                fxRateFromUsd = 1.0,
                now = now
            )
            assertTrue("Expected >= 2 Real Estate points for ${range.label}", reSeries.size >= 2)
            assertEquals(200_000.0, reSeries.last().value, 50.0)
        }
    }

    @Test
    fun forecastHorizons_includeAllEightRequestedOptionsAndTargetYear() {
        assertEquals(
            listOf("1Y", "2Y", "3Y", "4Y", "5Y", "10Y", "20Y", "30Y"),
            ForecastHorizon.entries.map { it.label }
        )
        val now = ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, nyZone).toInstant()
        ForecastHorizon.entries.forEach { horizon ->
            val summary = PortfolioCalculator.buildForecast(
                holdings = sampleHoldings(),
                liveQuotes = emptyMap(),
                fxRateFromUsd = 1.0,
                horizon = horizon,
                now = now
            )
            assertEquals(2026 + horizon.years, summary.targetYear)
        }
    }

    @Test
    fun retirement401k_compoundsContributionsEmployerMatchAndSingleAssetForecast() {
        val now = ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, nyZone).toInstant()
        val plan401k = AssetHolding(
            id = 40L,
            symbol = "401K",
            name = "Fidelity 401(k)",
            assetClass = AssetClass.RETIREMENT_401K,
            quantity = 1.0,
            projectedAnnualRate = 0.085,
            rateSource = "Default 401(k) benchmark",
            manualUnitPriceUsd = 50_000.0,
            lastClosePriceUsd = 50_000.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L,
            includeInDashboard = true,
            includeInForecast = true,
            monthlyContributionUsd = 1_000.0,
            employerMatchMonthlyUsd = 500.0,
            isRoth401k = true
        )

        // Direct 10-year 401(k) projection check
        val proj10Y = PortfolioCalculator.project401kBalance(
            balanceToday = 50_000.0,
            annualReturnRate = 0.085,
            monthlyEmployeeContribution = 1_000.0,
            monthlyEmployerMatch = 500.0,
            months = 120
        )
        assertEquals(120_000.0, proj10Y.totalEmployeeContributions, 0.01)
        assertEquals(60_000.0, proj10Y.totalEmployerMatch, 0.01)
        assertTrue(proj10Y.totalInvestmentGrowth > 100_000.0)
        assertEquals(
            50_000.0 + proj10Y.totalEmployeeContributions + proj10Y.totalEmployerMatch + proj10Y.totalInvestmentGrowth,
            proj10Y.projectedBalance,
            0.05
        )

        // Valuation includes full 401(k) balance
        val valuations = PortfolioCalculator.buildValuations(
            holdings = listOf(plan401k),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            filterForDashboard = true
        )
        assertEquals(1, valuations.size)
        assertEquals(50_000.0, valuations.first().totalValueUsd, 0.01)

        // Single-asset forecast builds confidence-banded series & 401(k) breakdown
        val singleForecast = PortfolioCalculator.buildSingleAssetForecast(
            holding = plan401k,
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y10,
            now = now
        )
        assertEquals(2036, singleForecast.targetYear)
        assertEquals(50_000.0, singleForecast.currentValueDisplay, 0.01)
        assertEquals(proj10Y.projectedBalance, singleForecast.projectedBaseDisplay, 1.0)
        assertTrue(singleForecast.projectedConservativeDisplay < singleForecast.projectedBaseDisplay)
        assertTrue(singleForecast.projectedBaseDisplay < singleForecast.projectedOptimisticDisplay)
        assertNotNull(singleForecast.retirement401kProjection)
        assertTrue(singleForecast.series.size >= 10)
    }

    @Test
    fun perAssetVisibility_filtersDashboardAndForecastIndependently() {
        val now = ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, nyZone).toInstant()
        val dashOnlyCash = AssetHolding(
            id = 50L, symbol = "HYSA", name = "Emergency Fund", assetClass = AssetClass.CASH_HYSA,
            quantity = 20_000.0, projectedAnnualRate = 0.04, rateSource = "APY",
            manualUnitPriceUsd = 1.0, lastClosePriceUsd = 1.0, lastCloseEpochDay = 0L, createdAtEpochMs = 1L,
            includeInDashboard = true, includeInForecast = false
        )
        val forecastOnly401k = AssetHolding(
            id = 51L, symbol = "401K", name = "401(k)", assetClass = AssetClass.RETIREMENT_401K,
            quantity = 1.0, projectedAnnualRate = 0.085, rateSource = "Default",
            manualUnitPriceUsd = 80_000.0, lastClosePriceUsd = 80_000.0, lastCloseEpochDay = 0L, createdAtEpochMs = 2L,
            includeInDashboard = false, includeInForecast = true, monthlyContributionUsd = 500.0
        )

        val dashValuations = PortfolioCalculator.buildValuations(
            holdings = listOf(dashOnlyCash, forecastOnly401k),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            filterForDashboard = true
        )
        assertEquals(listOf("HYSA"), dashValuations.map { it.holding.symbol })

        val forecast = PortfolioCalculator.buildForecast(
            holdings = listOf(dashOnlyCash, forecastOnly401k),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y5,
            now = now
        )
        assertEquals(listOf("401K"), forecast.assetRows.map { it.symbol })
        assertEquals(1, forecast.excludedForecastCount)
    }

    @Test
    fun retirement401k_earlyWithdrawalPenaltyReducesDashboardAndForecastByExactPercent() {
        val now = ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, nyZone).toInstant()
        val base401k = AssetHolding(
            id = 60L,
            symbol = "401K",
            name = "Vanguard 401(k)",
            assetClass = AssetClass.RETIREMENT_401K,
            quantity = 1.0,
            projectedAnnualRate = 0.08,
            rateSource = "Default 401(k) benchmark",
            manualUnitPriceUsd = 100_000.0,
            lastClosePriceUsd = 100_000.0,
            lastCloseEpochDay = 0L,
            createdAtEpochMs = 1L,
            monthlyContributionUsd = 1_000.0,
            employerMatchMonthlyUsd = 500.0,
            isRoth401k = false,
            apply401kEarlyWithdrawalPenalty = false,
            earlyWithdrawalPenaltyPercent = 0.15
        )
        val penalized401k = base401k.copy(apply401kEarlyWithdrawalPenalty = true)

        // Gross vs Net balance checks
        assertEquals(100_000.0, base401k.gross401kBalanceUsd, 0.01)
        assertEquals(100_000.0, base401k.retirementBalanceUsd, 0.01)
        assertEquals(100_000.0, penalized401k.gross401kBalanceUsd, 0.01)
        assertEquals(85_000.0, penalized401k.retirementBalanceUsd, 0.01)
        assertEquals(15_000.0, penalized401k.earlyWithdrawalPenaltyUsd, 0.01)

        // Dashboard valuation: middle column (unitPrice) shows gross, totalValue shows net (-15%)
        val valPen = PortfolioCalculator.buildValuations(
            holdings = listOf(penalized401k),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            filterForDashboard = true
        ).first()
        assertEquals(100_000.0, valPen.unitPriceDisplay, 0.01)
        assertEquals(85_000.0, valPen.totalValueUsd, 0.01)

        // Historical chart ends at net after-penalty value
        val histPen = PortfolioCalculator.buildHistoricalSeries(
            holdings = listOf(penalized401k),
            eodHistoryBySymbol = emptyMap(),
            liveQuotes = emptyMap(),
            intradayBySymbol = emptyMap(),
            range = TimeRange.Y1,
            fxRateFromUsd = 1.0,
            now = now
        )
        assertEquals(85_000.0, histPen.last().value, 0.01)

        // Portfolio Forecast & Single-Asset Forecast both equal exactly 85% of gross projected balance
        val fcGross = PortfolioCalculator.buildForecast(
            holdings = listOf(base401k),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y10,
            now = now
        )
        val fcPen = PortfolioCalculator.buildForecast(
            holdings = listOf(penalized401k),
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y10,
            now = now
        )
        assertEquals(fcGross.projectedBaseDisplay * 0.85, fcPen.projectedBaseDisplay, 0.5)
        assertEquals(85_000.0, fcPen.currentTotalDisplay, 0.01)
        assertTrue(fcPen.assetRows.first().modelLabel.contains("-15% pen."))

        val singlePen = PortfolioCalculator.buildSingleAssetForecast(
            holding = penalized401k,
            liveQuotes = emptyMap(),
            fxRateFromUsd = 1.0,
            horizon = ForecastHorizon.Y10,
            now = now
        )
        val penProj = requireNotNull(singlePen.retirement401kProjection)
        assertEquals(fcPen.projectedBaseDisplay, singlePen.projectedBaseDisplay, 0.5)
        assertEquals(fcGross.projectedBaseDisplay, penProj.grossProjectedBalance, 0.5)
        assertEquals(fcGross.projectedBaseDisplay * 0.15, penProj.penaltyAmount, 0.5)
    }
}
