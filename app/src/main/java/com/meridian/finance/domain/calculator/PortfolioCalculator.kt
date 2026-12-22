package com.meridian.finance.domain.calculator

import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetForecastRow
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.AssetValuation
import com.meridian.finance.domain.model.ChartPoint
import com.meridian.finance.domain.model.ClassAllocation
import com.meridian.finance.domain.model.CryptoHalvingConfig
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.ForecastHorizon
import com.meridian.finance.domain.model.ForecastSummary
import com.meridian.finance.domain.model.IntradayPoint
import com.meridian.finance.domain.model.LiveQuote
import com.meridian.finance.domain.model.PortfolioStats
import com.meridian.finance.domain.model.TimeRange
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class VestingMergePlan(
    val updatedHoldings: List<AssetHolding>,
    val deletedIds: List<Long>,
    val summaryMessages: List<String>
) {
    val hasChanges: Boolean
        get() = updatedHoldings.isNotEmpty() || deletedIds.isNotEmpty()
}

object PortfolioCalculator {

    private val MARKET_ZONE: ZoneId = ZoneId.of("America/New_York")
    private val MARKET_CLOSE_SETTLED_TIME: LocalTime = LocalTime.of(16, 15)
    private const val LONG_TERM_EQUITY_MEAN_RATE: Double = 0.10

    private val timeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val shortDateFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.US)
    private val monthYearFormatter = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)
    private val fullDateFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

    /**
     * Returns the most recent trading day whose US market session has closed and settled (16:15 ET).
     * Live / unclosed session bars strictly after this date must never be persisted to the local DB.
     */
    fun lastCompletedMarketDay(now: Instant = Instant.now()): LocalDate {
        val nyNow = ZonedDateTime.ofInstant(now, MARKET_ZONE)
        var candidate = nyNow.toLocalDate()
        val isWeekday = candidate.dayOfWeek != DayOfWeek.SATURDAY &&
            candidate.dayOfWeek != DayOfWeek.SUNDAY

        if (!isWeekday || nyNow.toLocalTime().isBefore(MARKET_CLOSE_SETTLED_TIME)) {
            candidate = candidate.minusDays(1)
        }
        while (candidate.dayOfWeek == DayOfWeek.SATURDAY || candidate.dayOfWeek == DayOfWeek.SUNDAY) {
            candidate = candidate.minusDays(1)
        }
        return candidate
    }

    /**
     * Computes annualized compound growth rate (CAGR) clamped to realistic bounds for projections.
     */
    fun computeProjectedCagr(
        startPrice: Double,
        endPrice: Double,
        years: Double,
        fallback: Double
    ): Double {
        if (startPrice <= 0.0 || endPrice <= 0.0 || years < 0.25) return fallback
        val raw = (endPrice / startPrice).pow(1.0 / years) - 1.0
        if (!raw.isFinite()) return fallback
        return raw.coerceIn(-0.25, 0.60)
    }

    /**
     * Computes the pure merge plan for any equity vesting grants whose vesting date has arrived
     * (`vestingEpochDay <= today`). Deducts configured tax withholding (default 35%) and merges
     * net shares into an existing vested holding of the same ticker, or converts the row in-place
     * to vested if no vested holding exists yet.
     */
    fun buildAutoVestingPlan(
        holdings: List<AssetHolding>,
        today: LocalDate = LocalDate.now(MARKET_ZONE)
    ): VestingMergePlan {
        val todayEpoch = today.toEpochDay()
        val maturedGrants = holdings.filter {
            it.isUnvestedEquity && it.vestingEpochDay != null && it.vestingEpochDay <= todayEpoch
        }
        if (maturedGrants.isEmpty()) {
            return VestingMergePlan(emptyList(), emptyList(), emptyList())
        }

        // Track vested holdings by uppercase symbol so multiple matured grants for the same symbol
        // cleanly accumulate into one single vested row.
        val vestedBySymbol = holdings
            .filter { it.assetClass == AssetClass.STOCK_ETF && !it.isVesting }
            .associateBy { it.symbol.uppercase(Locale.US) }
            .toMutableMap()

        val updatedById = LinkedHashMap<Long, AssetHolding>()
        val deletedIds = mutableListOf<Long>()
        val messages = mutableListOf<String>()

        for (grant in maturedGrants) {
            val symbolKey = grant.symbol.uppercase(Locale.US)
            val taxPct = grant.taxWithholdingPercent.coerceIn(0.0, 0.90)
            val netShares = grant.quantity * (1.0 - taxPct)
            val existingVested = vestedBySymbol[symbolKey]

            if (existingVested != null) {
                val merged = existingVested.copy(quantity = existingVested.quantity + netShares)
                vestedBySymbol[symbolKey] = merged
                updatedById[merged.id] = merged
                deletedIds.add(grant.id)
                messages.add(
                    "Vested ${formatNetQty(netShares)} ${symbolKey} (${(taxPct * 100).toInt()}% tax withheld) merged into vested holdings"
                )
            } else {
                val converted = grant.copy(
                    quantity = netShares,
                    isVesting = false,
                    vestingEpochDay = null
                )
                vestedBySymbol[symbolKey] = converted
                updatedById[converted.id] = converted
                messages.add(
                    "Vested ${formatNetQty(netShares)} ${symbolKey} (${(taxPct * 100).toInt()}% tax withheld)"
                )
            }
        }

        return VestingMergePlan(
            updatedHoldings = updatedById.values.toList(),
            deletedIds = deletedIds,
            summaryMessages = messages
        )
    }

    private fun formatNetQty(qty: Double): String =
        if (qty % 1.0 == 0.0) String.format(Locale.US, "%.0f", qty)
        else String.format(Locale.US, "%.2f", qty)

    /**
     * Effective annualized rate for Equity (`STOCK_ETF`) at [yearElapsed] years into the future.
     * - When [meanReversionEnabled] is false: pure uncapped cumulative compounding at [nominalRate].
     * - When [meanReversionEnabled] is true: uses full [nominalRate] for Years 1–3, then smoothly
     *   tapers rates above 10%/yr toward the long-term broad-market average (10%/yr) so 10–30Y
     *   projections stay grounded.
     */
    fun effectiveEquityAnnualRate(
        nominalRate: Double,
        yearElapsed: Double,
        meanReversionEnabled: Boolean
    ): Double {
        if (!meanReversionEnabled || yearElapsed <= 3.0 || nominalRate <= LONG_TERM_EQUITY_MEAN_RATE) {
            return nominalRate
        }
        val decay = exp(-0.35 * (yearElapsed - 3.0))
        return LONG_TERM_EQUITY_MEAN_RATE + (nominalRate - LONG_TERM_EQUITY_MEAN_RATE) * decay
    }

    /**
     * Deterministic continuous Crypto Halving Cycle price index at decimal calendar year [dateYears].
     * Default 4-year cycle: rallies to 3.0x & holds balanced for 1 year, then drops 50% (to 1.5x of
     * cycle start) and consolidates for 3 years, repeating continuously with net 1.5x per cycle.
     */
    fun cryptoCycleIndex(dateYears: Double, config: CryptoHalvingConfig): Double {
        val startYears = config.startYear.toDouble() + (config.startMonth.coerceIn(1, 12) - 1) / 12.0
        val peakDur = config.peakHoldYears.coerceAtLeast(0.25)
        val floorDur = config.floorHoldYears.coerceAtLeast(0.25)
        val period = peakDur + floorDur
        val peakMult = config.bullPeakMultiplier.coerceAtLeast(1.1)
        val retention = 1.0 - config.drawdownPercent.coerceIn(0.05, 0.95)
        val floorMult = (peakMult * retention).coerceAtLeast(0.1)

        val elapsed = dateYears - startYears
        val completedCycles = floor(elapsed / period)
        val pos = elapsed - completedCycles * period
        val cycleBase = floorMult.pow(completedCycles)

        val withinCycle = if (pos < peakDur) {
            val rampDur = min(0.25, peakDur * 0.30)
            if (rampDur > 0.0 && pos < rampDur) {
                val u = (pos / rampDur).coerceIn(0.0, 1.0)
                val eased = 0.5 * (1.0 - cos(PI * u))
                1.0 + (peakMult - 1.0) * eased
            } else {
                peakMult
            }
        } else {
            val dropPos = pos - peakDur
            val dropDur = min(0.35, floorDur * 0.25)
            if (dropDur > 0.0 && dropPos < dropDur) {
                val u = (dropPos / dropDur).coerceIn(0.0, 1.0)
                val eased = 0.5 * (1.0 - cos(PI * u))
                peakMult + (floorMult - peakMult) * eased
            } else {
                floorMult
            }
        }

        return (cycleBase * withinCycle).coerceAtLeast(0.001)
    }

    fun currentUnitPriceUsd(holding: AssetHolding, liveQuotes: Map<String, LiveQuote>): Double {
        if (!holding.assetClass.isMarketTracked) {
            return if (holding.manualUnitPriceUsd > 0.0) holding.manualUnitPriceUsd else 1.0
        }
        val live = liveQuotes[holding.symbol.uppercase(Locale.US)]
        return when {
            live != null && live.priceUsd > 0.0 -> live.priceUsd
            holding.lastClosePriceUsd > 0.0 -> holding.lastClosePriceUsd
            holding.manualUnitPriceUsd > 0.0 -> holding.manualUnitPriceUsd
            else -> 0.0
        }
    }

    fun buildValuations(
        holdings: List<AssetHolding>,
        liveQuotes: Map<String, LiveQuote>,
        fxRateFromUsd: Double,
        includeVesting: Boolean = false
    ): List<AssetValuation> {
        val activeHoldings = if (includeVesting) holdings else holdings.filter { !it.isUnvestedEquity }
        if (activeHoldings.isEmpty()) return emptyList()
        val safeFx = if (fxRateFromUsd > 0.0) fxRateFromUsd else 1.0

        val rawItems = activeHoldings.map { holding ->
            val key = holding.symbol.uppercase(Locale.US)
            val live = if (holding.assetClass.isMarketTracked) liveQuotes[key] else null
            val unitUsd = currentUnitPriceUsd(holding, liveQuotes)
            val effectiveQty = holding.effectiveQuantity
            val totalUsd = unitUsd * effectiveQty
            val dayChangeUsd = when {
                live != null -> live.dayChangeUsd * effectiveQty
                !holding.assetClass.isMarketTracked -> totalUsd * (holding.projectedAnnualRate / 365.0)
                else -> 0.0
            }
            val dayChangePct = when {
                live != null -> live.dayChangePercent
                !holding.assetClass.isMarketTracked -> (holding.projectedAnnualRate / 365.0) * 100.0
                else -> 0.0
            }
            Triple(holding, Triple(unitUsd, totalUsd, dayChangeUsd), Pair(dayChangePct, live != null))
        }

        val grandTotalUsd = rawItems.sumOf { it.second.second }.coerceAtLeast(0.0)

        return rawItems.map { (holding, amounts, meta) ->
            val (unitUsd, totalUsd, dayChangeUsd) = amounts
            val (dayChangePct, isLive) = meta
            val weight = if (grandTotalUsd > 0.0) (totalUsd / grandTotalUsd) * 100.0 else 0.0
            AssetValuation(
                holding = holding,
                unitPriceDisplay = unitUsd * safeFx,
                totalValueDisplay = totalUsd * safeFx,
                totalValueUsd = totalUsd,
                dayChangePercent = dayChangePct,
                dayChangeDisplay = dayChangeUsd * safeFx,
                weightPercent = weight,
                isLiveQuoted = isLive,
                effectiveQuantity = holding.effectiveQuantity
            )
        }.sortedByDescending { it.totalValueUsd }
    }

    fun buildHistoricalSeries(
        holdings: List<AssetHolding>,
        eodHistoryBySymbol: Map<String, List<DailyCloseRecord>>,
        liveQuotes: Map<String, LiveQuote>,
        intradayBySymbol: Map<String, List<IntradayPoint>>,
        range: TimeRange,
        fxRateFromUsd: Double,
        now: Instant = Instant.now(),
        includeVesting: Boolean = false
    ): List<ChartPoint> {
        val activeHoldings = if (includeVesting) holdings else holdings.filter { !it.isUnvestedEquity }
        if (activeHoldings.isEmpty()) return emptyList()
        val safeFx = if (fxRateFromUsd > 0.0) fxRateFromUsd else 1.0

        if (range.isEphemeralLive) {
            return buildIntradaySeries(activeHoldings, liveQuotes, intradayBySymbol, range, safeFx, now)
        }

        val today = ZonedDateTime.ofInstant(now, MARKET_ZONE).toLocalDate()
        val allHistoryDays = eodHistoryBySymbol.values
            .flatten()
            .map { it.epochDay }
            .distinct()
            .sorted()

        val startEpochDay = when (range) {
            TimeRange.D5 -> today.minusDays(7).toEpochDay()
            TimeRange.M1 -> today.minusMonths(1).toEpochDay()
            TimeRange.M3 -> today.minusMonths(3).toEpochDay()
            TimeRange.M6 -> today.minusMonths(6).toEpochDay()
            TimeRange.YTD -> LocalDate.of(today.year, 1, 1).toEpochDay()
            TimeRange.Y1 -> today.minusYears(1).toEpochDay()
            TimeRange.Y5 -> today.minusYears(5).toEpochDay()
            TimeRange.MAX -> allHistoryDays.firstOrNull() ?: today.minusYears(5).toEpochDay()
            TimeRange.LIVE, TimeRange.D1 -> today.minusDays(1).toEpochDay()
        }

        val targetDays: List<Long> = if (allHistoryDays.any { it >= startEpochDay }) {
            allHistoryDays.filter { it >= startEpochDay }
        } else {
            // Synthesize evenly spaced calendar days for non-market holdings (e.g. cash/bonds only)
            val spanDays = max(5L, today.toEpochDay() - startEpochDay)
            val step = max(1L, spanDays / 40L)
            generateSequence(startEpochDay) { it + step }
                .takeWhile { it <= today.toEpochDay() }
                .toList()
        }

        val lookupMaps: Map<String, List<DailyCloseRecord>> = eodHistoryBySymbol.mapValues { (_, list) ->
            list.sortedBy { it.epochDay }
        }

        val rawPoints = targetDays.map { epochDay ->
            val date = LocalDate.ofEpochDay(epochDay)
            val yearsAgo = ((today.toEpochDay() - epochDay).coerceAtLeast(0L)) / 365.25
            var totalUsd = 0.0

            for (holding in activeHoldings) {
                val symbol = holding.symbol.uppercase(Locale.US)
                val priceUsd = if (holding.assetClass.isMarketTracked) {
                    val series = lookupMaps[symbol].orEmpty()
                    findPriceOnOrBefore(series, epochDay)
                        ?: series.firstOrNull()?.closePriceUsd
                        ?: currentUnitPriceUsd(holding, liveQuotes)
                } else {
                    val currentUnit = currentUnitPriceUsd(holding, liveQuotes)
                    val discountFactor = (1.0 + holding.projectedAnnualRate).pow(yearsAgo)
                    if (discountFactor > 0.0) currentUnit / discountFactor else currentUnit
                }
                totalUsd += priceUsd * holding.effectiveQuantity
            }

            val label = when (range) {
                TimeRange.D5, TimeRange.M1, TimeRange.M3, TimeRange.M6, TimeRange.YTD ->
                    date.format(shortDateFormatter)
                TimeRange.Y1 -> date.format(fullDateFormatter)
                TimeRange.Y5, TimeRange.MAX -> date.format(monthYearFormatter)
                else -> date.format(shortDateFormatter)
            }
            val epochMs = date.atTime(16, 0).atZone(MARKET_ZONE).toInstant().toEpochMilli()
            ChartPoint(
                timestampEpochMs = epochMs,
                value = totalUsd * safeFx,
                label = label
            )
        }.toMutableList()

        // Append current ephemeral live valuation as the trailing point on longer charts without storing it
        val liveTotalUsd = activeHoldings.sumOf { currentUnitPriceUsd(it, liveQuotes) * it.effectiveQuantity }
        val nowMs = now.toEpochMilli()
        if (rawPoints.isEmpty() || rawPoints.last().timestampEpochMs < nowMs - 3_600_000L) {
            rawPoints.add(
                ChartPoint(
                    timestampEpochMs = nowMs,
                    value = liveTotalUsd * safeFx,
                    label = "Now"
                )
            )
        }

        return downsample(rawPoints, maxPoints = 90)
    }

    private fun buildIntradaySeries(
        holdings: List<AssetHolding>,
        liveQuotes: Map<String, LiveQuote>,
        intradayBySymbol: Map<String, List<IntradayPoint>>,
        range: TimeRange,
        fxRateFromUsd: Double,
        now: Instant
    ): List<ChartPoint> {
        val allTimestamps = intradayBySymbol.values
            .flatten()
            .map { it.timestampEpochMs }
            .distinct()
            .sorted()

        val sortedIntraday = intradayBySymbol.mapValues { (_, pts) -> pts.sortedBy { it.timestampEpochMs } }

        val timestamps = if (allTimestamps.size >= 2) {
            if (range == TimeRange.LIVE && allTimestamps.size > 36) {
                allTimestamps.takeLast(36)
            } else {
                allTimestamps
            }
        } else {
            // Fallback clean baseline curve from previous close to live quote if market is closed/offline
            val endMs = now.toEpochMilli()
            val startMs = endMs - 6 * 3_600_000L
            val steps = 24
            (0..steps).map { idx -> startMs + (idx * (endMs - startMs) / steps) }
        }

        val startTs = timestamps.first()
        val endTs = timestamps.last().coerceAtLeast(startTs + 1L)

        val points = timestamps.map { ts ->
            val progress = ((ts - startTs).toDouble() / (endTs - startTs).toDouble()).coerceIn(0.0, 1.0)
            var totalUsd = 0.0

            for (holding in holdings) {
                val symbol = holding.symbol.uppercase(Locale.US)
                val unitPrice = if (holding.assetClass.isMarketTracked) {
                    val series = sortedIntraday[symbol].orEmpty()
                    if (series.isNotEmpty()) {
                        findIntradayPriceOnOrBefore(series, ts)
                            ?: series.first().priceUsd
                    } else {
                        val live = liveQuotes[symbol]
                        val endPrice = currentUnitPriceUsd(holding, liveQuotes)
                        val startPrice = live?.previousCloseUsd?.takeIf { it > 0.0 } ?: endPrice
                        startPrice + (endPrice - startPrice) * progress
                    }
                } else {
                    currentUnitPriceUsd(holding, liveQuotes)
                }
                totalUsd += unitPrice * holding.effectiveQuantity
            }

            val zdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ts), MARKET_ZONE)
            ChartPoint(
                timestampEpochMs = ts,
                value = totalUsd * fxRateFromUsd,
                label = zdt.format(timeFormatter)
            )
        }

        return downsample(points, maxPoints = 72)
    }

    fun buildPortfolioStats(
        valuations: List<AssetValuation>,
        chartSeries: List<ChartPoint>,
        excludedVestingCount: Int = 0
    ): PortfolioStats {
        val total = valuations.sumOf { it.totalValueDisplay }
        val firstVal = chartSeries.firstOrNull()?.value ?: total
        val lastVal = chartSeries.lastOrNull()?.value ?: total
        val periodChange = lastVal - firstVal
        val periodChangePct = if (firstVal > 0.0) (periodChange / firstVal) * 100.0 else 0.0

        val dailyChange = valuations.sumOf { it.dayChangeDisplay }
        val yesterdayTotal = total - dailyChange
        val dailyChangePct = if (yesterdayTotal > 0.0) (dailyChange / yesterdayTotal) * 100.0 else 0.0

        val weightedCagr = if (total > 0.0) {
            valuations.sumOf { (it.totalValueDisplay / total) * it.holding.projectedAnnualRate }
        } else {
            0.0
        }

        val marketValuations = valuations.filter { it.holding.assetClass.isMarketTracked }
            .ifEmpty { valuations }
        val top = marketValuations.maxByOrNull { it.dayChangePercent }
        val laggard = marketValuations.minByOrNull { it.dayChangePercent }

        val allocations = AssetClass.entries.mapNotNull { assetClass ->
            val sum = valuations.filter { it.holding.assetClass == assetClass }
                .sumOf { it.totalValueDisplay }
            if (sum <= 0.0) null else ClassAllocation(
                assetClass = assetClass,
                valueDisplay = sum,
                weightPercent = if (total > 0.0) (sum / total) * 100.0 else 0.0
            )
        }.sortedByDescending { it.valueDisplay }

        return PortfolioStats(
            totalValueDisplay = total,
            periodChangeDisplay = periodChange,
            periodChangePercent = periodChangePct,
            dailyChangeDisplay = dailyChange,
            dailyChangePercent = dailyChangePct,
            weightedExpectedCagr = weightedCagr,
            topPerformer = top,
            laggard = laggard,
            allocations = allocations,
            holdingCount = valuations.size,
            excludedVestingCount = excludedVestingCount
        )
    }

    /**
     * Projects future portfolio value monthly across the requested horizon using asset-class-specific models:
     * - **Equity (`STOCK_ETF`)**: Cumulative per-asset compounding with optional mean-reversion realism
     *   after Year 3. Unvested equity (when [includeVestingInForecast] is true) steps in on its vesting
     *   month at net-of-tax shares and compounds from there.
     * - **Crypto (`CRYPTO`)**: Configurable 4-year halving cycle simulation (when enabled in
     *   [cryptoHalvingConfig]), anchored cleanly to today's live value, or standard compounding when disabled.
     * - **Cash & Fixed Income (`CASH_HYSA`, `BOND_CUSTOM`)**: Steady APY / fixed-yield compounding.
     */
    fun buildForecast(
        holdings: List<AssetHolding>,
        liveQuotes: Map<String, LiveQuote>,
        fxRateFromUsd: Double,
        horizon: ForecastHorizon,
        monthlyContributionDisplay: Double = 0.0,
        now: Instant = Instant.now(),
        includeVestingInForecast: Boolean = true,
        equityMeanReversionEnabled: Boolean = true,
        cryptoHalvingConfig: CryptoHalvingConfig = CryptoHalvingConfig()
    ): ForecastSummary {
        val valuations = buildValuations(
            holdings = holdings,
            liveQuotes = liveQuotes,
            fxRateFromUsd = fxRateFromUsd,
            includeVesting = includeVestingInForecast
        )
        val totalMonths = horizon.years * 12
        val startDate = ZonedDateTime.ofInstant(now, MARKET_ZONE).toLocalDate()
        val startDateYears = startDate.year.toDouble() + (startDate.dayOfYear - 1).toDouble() / 365.25
        val safeContribution = monthlyContributionDisplay.coerceAtLeast(0.0)

        if (valuations.isEmpty()) {
            return ForecastSummary(
                horizon = horizon,
                currentTotalDisplay = 0.0,
                projectedBaseDisplay = 0.0,
                projectedConservativeDisplay = 0.0,
                projectedOptimisticDisplay = 0.0,
                totalProjectedGainDisplay = 0.0,
                totalProjectedGainPercent = 0.0,
                growthMultiple = 1.0,
                weightedCagr = 0.0,
                doublingYears = null,
                estimatedAnnualYieldAtHorizonDisplay = 0.0,
                monthlyContributionDisplay = safeContribution,
                series = emptyList(),
                assetRows = emptyList()
            )
        }

        // Determine the vesting step-in month for each valuation (0 for already vested assets)
        val vestMonths: List<Int> = valuations.map { v ->
            val h = v.holding
            if (h.isUnvestedEquity && h.vestingEpochDay != null) {
                val vestDate = LocalDate.ofEpochDay(h.vestingEpochDay)
                ChronoUnit.MONTHS.between(startDate, vestDate).toInt().coerceAtLeast(0)
            } else {
                0
            }
        }

        // Today's total only counts holdings that are already vested (or vesting today)
        val currentTotal = valuations.mapIndexed { idx, v ->
            if (vestMonths[idx] == 0) v.totalValueDisplay else 0.0
        }.sum()

        // Allocate monthly contributions across vested holdings (or evenly if all are currently unvested)
        val vestedTotalForWeights = currentTotal
        val weights = valuations.mapIndexed { idx, v ->
            when {
                vestedTotalForWeights > 0.0 && vestMonths[idx] == 0 -> v.totalValueDisplay / vestedTotalForWeights
                vestedTotalForWeights > 0.0 -> 0.0
                else -> 1.0 / valuations.size
            }
        }

        // Helper: project a single Equity holding with cumulative compounding (+ optional mean-reversion)
        fun projectEquity(
            principalToday: Double,
            nominalAnnualRate: Double,
            monthlyContrib: Double,
            vestMonth: Int,
            months: Int,
            meanReversion: Boolean
        ): Double {
            if (vestMonth > 0) {
                if (months < vestMonth) return 0.0
                // Underlying share price compounds from month 0 to `months`; net shares enter at vestMonth
                var shareFactor = 1.0
                for (m in 1..months) {
                    val yearElapsed = (m - 0.5) / 12.0
                    val annual = effectiveEquityAnnualRate(nominalAnnualRate, yearElapsed, meanReversion)
                    val monthlyRate = (1.0 + annual).pow(1.0 / 12.0) - 1.0
                    shareFactor *= (1.0 + monthlyRate)
                }
                return (principalToday * shareFactor).coerceAtLeast(0.0)
            }

            if (months == 0) return principalToday
            var balance = principalToday
            for (m in 1..months) {
                val yearElapsed = (m - 0.5) / 12.0
                val annual = effectiveEquityAnnualRate(nominalAnnualRate, yearElapsed, meanReversion)
                val monthlyRate = (1.0 + annual).pow(1.0 / 12.0) - 1.0
                balance = balance * (1.0 + monthlyRate) + monthlyContrib
            }
            return balance.coerceAtLeast(0.0)
        }

        // Helper: project a Crypto holding under the configurable halving cycle anchored at today
        fun projectCryptoHalving(
            principalToday: Double,
            monthlyContrib: Double,
            months: Int,
            cfg: CryptoHalvingConfig
        ): Double {
            if (months == 0) return principalToday
            val baseIndexNow = cryptoCycleIndex(startDateYears, cfg)
            var units = principalToday // normalized to 1.0 price at month 0
            for (m in 1..months) {
                val tYears = startDateYears + m / 12.0
                val relPrice = cryptoCycleIndex(tYears, cfg) / baseIndexNow
                if (monthlyContrib > 0.0 && relPrice > 0.0) {
                    units += monthlyContrib / relPrice
                }
            }
            val finalRelPrice = cryptoCycleIndex(startDateYears + months / 12.0, cfg) / baseIndexNow
            return (units * finalRelPrice).coerceAtLeast(0.0)
        }

        // Helper: standard steady compounding for Cash/Bonds (or Crypto when halving sim is OFF)
        fun projectStandard(
            principal: Double,
            annualRate: Double,
            monthlyContrib: Double,
            months: Int
        ): Double {
            if (months == 0) return principal
            val monthlyRate = (1.0 + annualRate).pow(1.0 / 12.0) - 1.0
            var balance = principal
            for (m in 1..months) {
                balance = balance * (1.0 + monthlyRate) + monthlyContrib
            }
            return balance.coerceAtLeast(0.0)
        }

        val lowCryptoCfg = cryptoHalvingConfig.copy(
            bullPeakMultiplier = (cryptoHalvingConfig.bullPeakMultiplier * 0.80).coerceAtLeast(1.15),
            drawdownPercent = (cryptoHalvingConfig.drawdownPercent + 0.08).coerceAtMost(0.85)
        )
        val highCryptoCfg = cryptoHalvingConfig.copy(
            bullPeakMultiplier = (cryptoHalvingConfig.bullPeakMultiplier * 1.25).coerceAtMost(20.0),
            drawdownPercent = (cryptoHalvingConfig.drawdownPercent - 0.08).coerceAtLeast(0.10)
        )

        fun projectValuation(
            valuation: AssetValuation,
            vestMonth: Int,
            contrib: Double,
            months: Int,
            scenario: Int // -1 = conservative, 0 = base, +1 = optimistic
        ): Double {
            val h = valuation.holding
            val rate = h.projectedAnnualRate
            val spread = when (h.assetClass) {
                AssetClass.CASH_HYSA -> 0.0075
                AssetClass.BOND_CUSTOM -> 0.0125
                AssetClass.STOCK_ETF -> 0.0225
                AssetClass.CRYPTO -> 0.045
            }
            val scenarioRate = when {
                scenario < 0 -> max(-0.15, rate - spread)
                scenario > 0 -> min(1.0, rate + spread)
                else -> rate
            }

            return when (h.assetClass) {
                AssetClass.STOCK_ETF -> projectEquity(
                    principalToday = valuation.totalValueDisplay,
                    nominalAnnualRate = scenarioRate,
                    monthlyContrib = contrib,
                    vestMonth = vestMonth,
                    months = months,
                    meanReversion = equityMeanReversionEnabled
                )
                AssetClass.CRYPTO -> if (cryptoHalvingConfig.enabled) {
                    val cfg = when {
                        scenario < 0 -> lowCryptoCfg
                        scenario > 0 -> highCryptoCfg
                        else -> cryptoHalvingConfig
                    }
                    projectCryptoHalving(valuation.totalValueDisplay, contrib, months, cfg)
                } else {
                    projectStandard(valuation.totalValueDisplay, scenarioRate, contrib, months)
                }
                AssetClass.CASH_HYSA, AssetClass.BOND_CUSTOM -> {
                    projectStandard(valuation.totalValueDisplay, scenarioRate, contrib, months)
                }
            }
        }

        val stepMonths = when {
            horizon.years <= 3 -> 1
            horizon.years <= 10 -> 2
            else -> 4
        }

        val sampleMonthSet = sortedSetOf<Int>()
        for (m in 0..totalMonths step stepMonths) sampleMonthSet.add(m)
        sampleMonthSet.add(totalMonths)
        // Include exact vesting months (and month before) so vesting cliffs render cleanly on the chart
        vestMonths.filter { it in 1..totalMonths }.forEach { vm ->
            sampleMonthSet.add((vm - 1).coerceAtLeast(0))
            sampleMonthSet.add(vm)
        }
        val sampleMonths = sampleMonthSet.toList()

        val points = mutableListOf<ChartPoint>()
        for (month in sampleMonths) {
            var baseTotal = 0.0
            var lowTotal = 0.0
            var highTotal = 0.0

            valuations.forEachIndexed { idx, valuation ->
                val contrib = safeContribution * weights[idx]
                val vm = vestMonths[idx]
                baseTotal += projectValuation(valuation, vm, contrib, month, scenario = 0)
                lowTotal += projectValuation(valuation, vm, contrib, month, scenario = -1)
                highTotal += projectValuation(valuation, vm, contrib, month, scenario = 1)
            }

            val date = startDate.plusMonths(month.toLong())
            val label = if (month == 0) "Today" else date.format(monthYearFormatter)
            points.add(
                ChartPoint(
                    timestampEpochMs = date.atStartOfDay(MARKET_ZONE).toInstant().toEpochMilli(),
                    value = baseTotal,
                    label = label,
                    lowBand = lowTotal,
                    highBand = highTotal
                )
            )
        }

        val finalPoint = points.last()
        val projectedBase = finalPoint.value
        val projectedLow = finalPoint.lowBand ?: projectedBase
        val projectedHigh = finalPoint.highBand ?: projectedBase

        val totalInvested = currentTotal + (safeContribution * totalMonths)
        val totalGain = projectedBase - totalInvested
        val totalGainPct = if (totalInvested > 0.0) (totalGain / totalInvested) * 100.0 else 0.0
        val multiple = if (currentTotal > 0.0) projectedBase / currentTotal else 1.0

        val weightedCagr = if (currentTotal > 0.0 && projectedBase > 0.0 && safeContribution == 0.0) {
            (projectedBase / currentTotal).pow(1.0 / horizon.years.toDouble()) - 1.0
        } else if (currentTotal > 0.0) {
            valuations.mapIndexed { idx, v ->
                if (vestMonths[idx] == 0) (v.totalValueDisplay / currentTotal) * v.holding.projectedAnnualRate else 0.0
            }.sum()
        } else {
            valuations.map { it.holding.projectedAnnualRate }.average().takeIf { it.isFinite() } ?: 0.0
        }

        val doublingYears = if (weightedCagr > 0.005) {
            ln(2.0) / ln(1.0 + weightedCagr)
        } else {
            null
        }

        val projectedRowsRaw = valuations.mapIndexed { idx, valuation ->
            val contrib = safeContribution * weights[idx]
            val vm = vestMonths[idx]
            val projectedVal = projectValuation(valuation, vm, contrib, totalMonths, scenario = 0)
            val startingValToday = if (vm == 0) valuation.totalValueDisplay else 0.0
            val investedInAsset = startingValToday + (contrib * totalMonths)
            val gain = projectedVal - investedInAsset
            val gainPct = if (investedInAsset > 0.0) {
                (gain / investedInAsset) * 100.0
            } else if (valuation.totalValueDisplay > 0.0 && projectedVal > 0.0) {
                ((projectedVal - valuation.totalValueDisplay) / valuation.totalValueDisplay) * 100.0
            } else {
                0.0
            }
            Triple(valuation, projectedVal, Triple(startingValToday, gain, gainPct))
        }

        val futureRows = projectedRowsRaw.map { (valuation, projectedVal, metrics) ->
            val (startingValToday, gain, gainPct) = metrics
            val h = valuation.holding
            val ratePctLabel = String.format(Locale.US, "%.1f%%/yr", h.projectedAnnualRate * 100.0)
            val modelLabel = when {
                h.isUnvestedEquity && h.vestingEpochDay != null -> {
                    val vestStr = LocalDate.ofEpochDay(h.vestingEpochDay).format(monthYearFormatter)
                    "Vests $vestStr · ${formatNetQty(h.effectiveQuantity)} net"
                }
                h.assetClass == AssetClass.CRYPTO && cryptoHalvingConfig.enabled -> {
                    val cyc = String.format(Locale.US, "%.0fY", cryptoHalvingConfig.cycleLengthYears)
                    val mult = String.format(Locale.US, "%.1fx", cryptoHalvingConfig.bullPeakMultiplier)
                    val drop = (cryptoHalvingConfig.drawdownPercent * 100).toInt()
                    "$cyc Halving · $mult / -$drop%"
                }
                h.assetClass == AssetClass.STOCK_ETF && equityMeanReversionEnabled && h.projectedAnnualRate > LONG_TERM_EQUITY_MEAN_RATE -> {
                    "$ratePctLabel · Tapered"
                }
                h.assetClass == AssetClass.STOCK_ETF -> {
                    "$ratePctLabel · Compound"
                }
                else -> ratePctLabel
            }
            AssetForecastRow(
                holdingId = h.id,
                symbol = h.symbol,
                name = h.name,
                assetClass = h.assetClass,
                currentValueDisplay = startingValToday,
                annualRate = h.projectedAnnualRate,
                projectedValueDisplay = projectedVal,
                projectedGainDisplay = gain,
                projectedGainPercent = gainPct,
                futureWeightPercent = if (projectedBase > 0.0) (projectedVal / projectedBase) * 100.0 else 0.0,
                isVesting = h.isUnvestedEquity,
                vestingEpochDay = h.vestingEpochDay,
                modelLabel = modelLabel
            )
        }.sortedByDescending { it.projectedValueDisplay }

        val annualYieldAtHorizon = futureRows.sumOf { row ->
            val effectiveRate = when {
                row.assetClass == AssetClass.STOCK_ETF ->
                    effectiveEquityAnnualRate(row.annualRate, horizon.years.toDouble(), equityMeanReversionEnabled)
                row.assetClass == AssetClass.CRYPTO && cryptoHalvingConfig.enabled ->
                    cryptoHalvingConfig.netCycleMultiplier.pow(1.0 / cryptoHalvingConfig.cycleLengthYears) - 1.0
                else -> row.annualRate
            }
            row.projectedValueDisplay * effectiveRate.coerceAtLeast(0.0)
        }

        return ForecastSummary(
            horizon = horizon,
            currentTotalDisplay = currentTotal,
            projectedBaseDisplay = projectedBase,
            projectedConservativeDisplay = projectedLow,
            projectedOptimisticDisplay = projectedHigh,
            totalProjectedGainDisplay = totalGain,
            totalProjectedGainPercent = totalGainPct,
            growthMultiple = multiple,
            weightedCagr = weightedCagr,
            doublingYears = doublingYears,
            estimatedAnnualYieldAtHorizonDisplay = annualYieldAtHorizon,
            monthlyContributionDisplay = safeContribution,
            series = points,
            assetRows = futureRows
        )
    }

    private fun findPriceOnOrBefore(sorted: List<DailyCloseRecord>, epochDay: Long): Double? {
        if (sorted.isEmpty()) return null
        var low = 0
        var high = sorted.lastIndex
        var matchIndex = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (sorted[mid].epochDay <= epochDay) {
                matchIndex = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return if (matchIndex >= 0) sorted[matchIndex].closePriceUsd else null
    }

    private fun findIntradayPriceOnOrBefore(sorted: List<IntradayPoint>, ts: Long): Double? {
        if (sorted.isEmpty()) return null
        var low = 0
        var high = sorted.lastIndex
        var matchIndex = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (sorted[mid].timestampEpochMs <= ts) {
                matchIndex = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return if (matchIndex >= 0) sorted[matchIndex].priceUsd else null
    }

    private fun downsample(points: List<ChartPoint>, maxPoints: Int): List<ChartPoint> {
        if (points.size <= maxPoints) return points
        val result = ArrayList<ChartPoint>(maxPoints)
        val step = (points.size - 1).toDouble() / (maxPoints - 1).toDouble()
        for (i in 0 until maxPoints) {
            val idx = (i * step).toInt().coerceIn(0, points.lastIndex)
            result.add(points[idx])
        }
        result[result.lastIndex] = points.last()
        return result
    }
}
