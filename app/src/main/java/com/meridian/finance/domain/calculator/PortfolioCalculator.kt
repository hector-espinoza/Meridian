package com.meridian.finance.domain.calculator

import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetForecastRow
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.AssetValuation
import com.meridian.finance.domain.model.ChartPoint
import com.meridian.finance.domain.model.ClassAllocation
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
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

object PortfolioCalculator {

    private val MARKET_ZONE: ZoneId = ZoneId.of("America/New_York")
    private val MARKET_CLOSE_SETTLED_TIME: LocalTime = LocalTime.of(16, 15)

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
        return raw.coerceIn(-0.25, 0.35)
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
        fxRateFromUsd: Double
    ): List<AssetValuation> {
        if (holdings.isEmpty()) return emptyList()
        val safeFx = if (fxRateFromUsd > 0.0) fxRateFromUsd else 1.0

        val rawItems = holdings.map { holding ->
            val key = holding.symbol.uppercase(Locale.US)
            val live = if (holding.assetClass.isMarketTracked) liveQuotes[key] else null
            val unitUsd = currentUnitPriceUsd(holding, liveQuotes)
            val totalUsd = unitUsd * holding.quantity
            val dayChangeUsd = when {
                live != null -> live.dayChangeUsd * holding.quantity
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
                isLiveQuoted = isLive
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
        now: Instant = Instant.now()
    ): List<ChartPoint> {
        if (holdings.isEmpty()) return emptyList()
        val safeFx = if (fxRateFromUsd > 0.0) fxRateFromUsd else 1.0

        if (range.isEphemeralLive) {
            return buildIntradaySeries(holdings, liveQuotes, intradayBySymbol, range, safeFx, now)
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

            for (holding in holdings) {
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
                totalUsd += priceUsd * holding.quantity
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
        val liveTotalUsd = holdings.sumOf { currentUnitPriceUsd(it, liveQuotes) * it.quantity }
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
                totalUsd += unitPrice * holding.quantity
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
        chartSeries: List<ChartPoint>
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
            holdingCount = valuations.size
        )
    }

    /**
     * Projects future portfolio value monthly across the requested horizon using per-asset
     * expected annual growth rates, with conservative (-2% spread) and optimistic (+2% spread) bands.
     */
    fun buildForecast(
        holdings: List<AssetHolding>,
        liveQuotes: Map<String, LiveQuote>,
        fxRateFromUsd: Double,
        horizon: ForecastHorizon,
        monthlyContributionDisplay: Double = 0.0,
        now: Instant = Instant.now()
    ): ForecastSummary {
        val valuations = buildValuations(holdings, liveQuotes, fxRateFromUsd)
        val currentTotal = valuations.sumOf { it.totalValueDisplay }
        val totalMonths = horizon.years * 12
        val startDate = ZonedDateTime.ofInstant(now, MARKET_ZONE).toLocalDate()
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

        val weights = valuations.map { valuation ->
            if (currentTotal > 0.0) valuation.totalValueDisplay / currentTotal
            else 1.0 / valuations.size
        }

        val points = mutableListOf<ChartPoint>()
        val stepMonths = when {
            horizon.years <= 3 -> 1
            horizon.years <= 10 -> 2
            else -> 6
        }

        fun projectAsset(principal: Double, annualRate: Double, monthlyContrib: Double, months: Int): Double {
            if (months == 0) return principal
            val monthlyRate = (1.0 + annualRate).pow(1.0 / 12.0) - 1.0
            var balance = principal
            for (m in 1..months) {
                balance = balance * (1.0 + monthlyRate) + monthlyContrib
            }
            return balance.coerceAtLeast(0.0)
        }

        val sampleMonths = (0..totalMonths step stepMonths).toMutableList()
        if (sampleMonths.last() != totalMonths) sampleMonths.add(totalMonths)

        for (month in sampleMonths) {
            var baseTotal = 0.0
            var lowTotal = 0.0
            var highTotal = 0.0

            valuations.forEachIndexed { idx, valuation ->
                val contrib = safeContribution * weights[idx]
                val rate = valuation.holding.projectedAnnualRate
                val spread = when (valuation.holding.assetClass) {
                    AssetClass.CASH_HYSA -> 0.0075
                    AssetClass.BOND_CUSTOM -> 0.0125
                    AssetClass.STOCK_ETF -> 0.0225
                    AssetClass.CRYPTO -> 0.045
                }
                baseTotal += projectAsset(valuation.totalValueDisplay, rate, contrib, month)
                lowTotal += projectAsset(valuation.totalValueDisplay, max(-0.08, rate - spread), contrib, month)
                highTotal += projectAsset(valuation.totalValueDisplay, min(0.40, rate + spread), contrib, month)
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

        val weightedCagr = if (currentTotal > 0.0) {
            valuations.sumOf { (it.totalValueDisplay / currentTotal) * it.holding.projectedAnnualRate }
        } else {
            0.0
        }

        val doublingYears = if (weightedCagr > 0.005) {
            ln(2.0) / ln(1.0 + weightedCagr)
        } else {
            null
        }

        val projectedRowsRaw = valuations.mapIndexed { idx, valuation ->
            val contrib = safeContribution * weights[idx]
            val projectedVal = projectAsset(
                principal = valuation.totalValueDisplay,
                annualRate = valuation.holding.projectedAnnualRate,
                monthlyContrib = contrib,
                months = totalMonths
            )
            val investedInAsset = valuation.totalValueDisplay + (contrib * totalMonths)
            val gain = projectedVal - investedInAsset
            val gainPct = if (investedInAsset > 0.0) (gain / investedInAsset) * 100.0 else 0.0
            Triple(valuation, projectedVal, Pair(gain, gainPct))
        }

        val futureRows = projectedRowsRaw.map { (valuation, projectedVal, gainPair) ->
            AssetForecastRow(
                holdingId = valuation.holding.id,
                symbol = valuation.holding.symbol,
                name = valuation.holding.name,
                assetClass = valuation.holding.assetClass,
                currentValueDisplay = valuation.totalValueDisplay,
                annualRate = valuation.holding.projectedAnnualRate,
                projectedValueDisplay = projectedVal,
                projectedGainDisplay = gainPair.first,
                projectedGainPercent = gainPair.second,
                futureWeightPercent = if (projectedBase > 0.0) (projectedVal / projectedBase) * 100.0 else 0.0
            )
        }.sortedByDescending { it.projectedValueDisplay }

        val annualYieldAtHorizon = futureRows.sumOf { it.projectedValueDisplay * it.annualRate }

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
