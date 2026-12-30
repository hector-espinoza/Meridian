package com.meridian.finance.domain.calculator

import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetForecastRow
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.AssetValuation
import com.meridian.finance.domain.model.ChartPoint
import com.meridian.finance.domain.model.ClassAllocation
import com.meridian.finance.domain.model.CryptoHalvingConfig
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.DailyFxRecord
import com.meridian.finance.domain.model.ForecastHorizon
import com.meridian.finance.domain.model.ForecastSummary
import com.meridian.finance.domain.model.IntradayPoint
import com.meridian.finance.domain.model.LiveQuote
import com.meridian.finance.domain.model.PortfolioStats
import com.meridian.finance.domain.model.TimeRange
import com.meridian.finance.domain.model.UpcomingVestEvent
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
import kotlin.math.abs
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
                    vestingEpochDay = null,
                    includeInDashboard = true,
                    includeInForecast = true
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

    data class RealEstateProjection(
        val projectedPropertyValue: Double,
        val remainingMortgage: Double,
        val projectedEquity: Double,
        val payoffMonth: Int?,
        val stabilizedCapValue: Double? = null,
        val marginalAnnualRateAtHorizon: Double = 0.0
    )

    /**
     * Standard fixed-rate P&I monthly mortgage payment fallback when a user enters a mortgage
     * balance and APR without specifying their monthly payment.
     */
    fun estimateStandardMonthlyPayment(
        principal: Double,
        annualInterestRate: Double,
        termYears: Int = 30
    ): Double {
        if (principal <= 0.0) return 0.0
        val months = (termYears.coerceAtLeast(1)) * 12
        val apr = annualInterestRate.coerceIn(0.0, 0.35)
        if (apr <= 0.0001) return principal / months
        val r = apr / 12.0
        val factor = (1.0 + r).pow(months)
        return principal * (r * factor) / (factor - 1.0)
    }

    /**
     * Projects Real Estate market value at [years] with optional **Affordability & Structure-Aging
     * Stabilization**.
     *
     * Economically, residential properties cannot compound exponentially without bound over 20–30
     * years: local household income (price-to-income affordability ceilings) and physical building
     * depreciation constrain long-run appreciation. When [stabilizationEnabled] is true and
     * [annualAppreciationRate] > 0, value follows a smooth saturation curve whose initial growth
     * rate at `t = 0` equals exactly [annualAppreciationRate] and asymptotically approaches
     * `marketValueToday * stabilizationCapMultiple`:
     *
     *   V(t) = V0 * (1 + (M - 1) * (1 - exp(-(r0 / (M - 1)) * t)))
     */
    fun projectRealEstateValue(
        marketValueToday: Double,
        annualAppreciationRate: Double,
        years: Double,
        stabilizationEnabled: Boolean = true,
        stabilizationCapMultiple: Double = 2.25
    ): Double {
        val safeMarket = marketValueToday.coerceAtLeast(0.0)
        if (safeMarket <= 0.0 || years <= 0.0) return safeMarket
        val rate = annualAppreciationRate.coerceIn(-0.20, 0.30)
        val capMult = stabilizationCapMultiple.coerceAtLeast(1.15)
        if (!stabilizationEnabled || rate <= 0.0) {
            return (safeMarket * (1.0 + rate).pow(years)).coerceAtLeast(0.0)
        }
        val headroom = capMult - 1.0
        val multiplier = 1.0 + headroom * (1.0 - exp(-(rate / headroom) * years))
        return (safeMarket * multiplier).coerceAtLeast(0.0)
    }

    /**
     * Instantaneous marginal annual appreciation rate at year [years] under the stabilization curve.
     */
    fun effectiveRealEstateMarginalRate(
        annualAppreciationRate: Double,
        years: Double,
        stabilizationEnabled: Boolean = true,
        stabilizationCapMultiple: Double = 2.25
    ): Double {
        val rate = annualAppreciationRate.coerceIn(-0.20, 0.30)
        if (!stabilizationEnabled || rate <= 0.0 || years <= 0.0) return rate
        val headroom = (stabilizationCapMultiple.coerceAtLeast(1.15)) - 1.0
        val decay = exp(-(rate / headroom) * years)
        val mult = 1.0 + headroom * (1.0 - decay)
        return if (mult > 0.0) (rate * decay) / mult else 0.0
    }

    /**
     * Projects future Real Estate property value (with optional affordability/aging stabilization),
     * remaining mortgage balance (via exact monthly amortization), and net property equity
     * (`max(0, propertyValue - remainingMortgage)`).
     */
    fun projectRealEstateEquity(
        marketValueToday: Double,
        mortgageBalanceToday: Double,
        annualAppreciationRate: Double,
        mortgageAnnualInterestRate: Double,
        monthlyMortgagePayment: Double,
        months: Int,
        stabilizationEnabled: Boolean = true,
        stabilizationCapMultiple: Double = 2.25
    ): RealEstateProjection {
        val safeMarket = marketValueToday.coerceAtLeast(0.0)
        val safeLoanStart = mortgageBalanceToday.coerceAtLeast(0.0)
        val safeCap = stabilizationCapMultiple.coerceAtLeast(1.15)
        val capVal = if (stabilizationEnabled && annualAppreciationRate > 0.0) safeMarket * safeCap else null
        if (months <= 0) {
            return RealEstateProjection(
                projectedPropertyValue = safeMarket,
                remainingMortgage = safeLoanStart,
                projectedEquity = (safeMarket - safeLoanStart).coerceAtLeast(0.0),
                payoffMonth = if (safeLoanStart <= 0.01) 0 else null,
                stabilizedCapValue = capVal,
                marginalAnnualRateAtHorizon = annualAppreciationRate.coerceIn(-0.20, 0.30)
            )
        }

        val years = months / 12.0
        val projectedPropVal = projectRealEstateValue(
            marketValueToday = safeMarket,
            annualAppreciationRate = annualAppreciationRate,
            years = years,
            stabilizationEnabled = stabilizationEnabled,
            stabilizationCapMultiple = safeCap
        )
        val marginalRate = effectiveRealEstateMarginalRate(
            annualAppreciationRate = annualAppreciationRate,
            years = years,
            stabilizationEnabled = stabilizationEnabled,
            stabilizationCapMultiple = safeCap
        )

        var loan = safeLoanStart
        var payoffMonth: Int? = if (loan <= 0.01) 0 else null
        if (loan > 0.01) {
            val monthlyRate = mortgageAnnualInterestRate.coerceIn(0.0, 0.35) / 12.0
            val payment = if (monthlyMortgagePayment > 0.0) {
                monthlyMortgagePayment
            } else {
                estimateStandardMonthlyPayment(loan, mortgageAnnualInterestRate)
            }
            for (m in 1..months) {
                if (loan <= 0.01) break
                val interest = loan * monthlyRate
                val principalReduction = (payment - interest).coerceAtLeast(0.0)
                loan = (loan - principalReduction).coerceAtLeast(0.0)
                if (loan <= 0.01) {
                    loan = 0.0
                    payoffMonth = m
                    break
                }
            }
        }

        return RealEstateProjection(
            projectedPropertyValue = projectedPropVal.coerceAtLeast(0.0),
            remainingMortgage = loan,
            projectedEquity = (projectedPropVal - loan).coerceAtLeast(0.0),
            payoffMonth = payoffMonth,
            stabilizedCapValue = capVal,
            marginalAnnualRateAtHorizon = marginalRate
        )
    }

    private fun historicalRealEstateEquityUsd(holding: AssetHolding, yearsAgo: Double): Double {
        val marketToday = holding.propertyMarketValueUsd
        if (marketToday <= 0.0) return 0.0
        val discountFactor = (1.0 + holding.projectedAnnualRate.coerceIn(-0.20, 0.30)).pow(yearsAgo)
        val pastMarket = if (discountFactor > 0.0) marketToday / discountFactor else marketToday
        if (!holding.isMortgaged || holding.effectiveMortgageBalanceUsd <= 0.0) {
            return pastMarket.coerceAtLeast(0.0)
        }
        val monthsAgo = (yearsAgo * 12.0).toInt().coerceAtLeast(0)
        var loan = holding.effectiveMortgageBalanceUsd
        val monthlyRate = holding.mortgageAnnualInterestRate.coerceIn(0.0, 0.35) / 12.0
        val payment = if (holding.mortgageMonthlyPaymentUsd > 0.0) {
            holding.mortgageMonthlyPaymentUsd
        } else {
            estimateStandardMonthlyPayment(loan, holding.mortgageAnnualInterestRate)
        }
        // Reverse-amortize safely backwards (capped at 95% of past market value so historical equity stays sensible)
        for (m in 0 until monthsAgo) {
            val prevLoan = (loan + payment) / (1.0 + monthlyRate)
            if (prevLoan > loan) loan = prevLoan
        }
        val cappedPastLoan = min(loan, pastMarket * 0.95)
        return (pastMarket - cappedPastLoan).coerceAtLeast(0.0)
    }

    data class Retirement401kProjection(
        val projectedBalance: Double,
        val grossProjectedBalance: Double = projectedBalance,
        val penaltyAmount: Double = 0.0,
        val totalEmployeeContributions: Double,
        val totalEmployerMatch: Double,
        val totalInvestmentGrowth: Double
    )

    /**
     * Projects future 401(k) balance with monthly compounding of the gross existing balance plus
     * recurring employee payroll contributions and employer match contributions, deducting any
     * configured early withdrawal penalty percentage from the projected gross total.
     */
    fun project401kBalance(
        balanceToday: Double,
        annualReturnRate: Double,
        monthlyEmployeeContribution: Double,
        monthlyEmployerMatch: Double,
        months: Int,
        earlyWithdrawalPenaltyPercent: Double = 0.0
    ): Retirement401kProjection {
        val safeBalance = balanceToday.coerceAtLeast(0.0)
        val safeEmp = monthlyEmployeeContribution.coerceAtLeast(0.0)
        val safeMatch = monthlyEmployerMatch.coerceAtLeast(0.0)
        val safePenalty = earlyWithdrawalPenaltyPercent.coerceIn(0.0, 0.90)
        if (months <= 0) {
            val penaltyNow = safeBalance * safePenalty
            return Retirement401kProjection(
                projectedBalance = (safeBalance - penaltyNow).coerceAtLeast(0.0),
                grossProjectedBalance = safeBalance,
                penaltyAmount = penaltyNow,
                totalEmployeeContributions = 0.0,
                totalEmployerMatch = 0.0,
                totalInvestmentGrowth = 0.0
            )
        }
        val monthlyRate = (1.0 + annualReturnRate.coerceIn(-0.30, 0.40)).pow(1.0 / 12.0) - 1.0
        var balance = safeBalance
        val monthlyAdded = safeEmp + safeMatch
        for (m in 1..months) {
            balance = balance * (1.0 + monthlyRate) + monthlyAdded
        }
        val grossProjected = balance.coerceAtLeast(0.0)
        val penaltyAmount = grossProjected * safePenalty
        val netProjected = (grossProjected - penaltyAmount).coerceAtLeast(0.0)
        val totalEmp = safeEmp * months
        val totalMatch = safeMatch * months
        val growth = (grossProjected - safeBalance - totalEmp - totalMatch)
        return Retirement401kProjection(
            projectedBalance = netProjected,
            grossProjectedBalance = grossProjected,
            penaltyAmount = penaltyAmount,
            totalEmployeeContributions = totalEmp,
            totalEmployerMatch = totalMatch,
            totalInvestmentGrowth = growth
        )
    }

    fun currentUnitPriceUsd(holding: AssetHolding, liveQuotes: Map<String, LiveQuote>): Double {
        if (holding.isRealEstate) {
            return holding.propertyMarketValueUsd
        }
        if (holding.isRetirement401k) {
            return holding.gross401kBalanceUsd
        }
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

    private fun currentTotalValueUsd(holding: AssetHolding, liveQuotes: Map<String, LiveQuote>): Double {
        return when {
            holding.isRealEstate -> holding.currentEquityUsd
            holding.isRetirement401k -> holding.retirementBalanceUsd
            else -> currentUnitPriceUsd(holding, liveQuotes) * holding.effectiveQuantity
        }
    }

    /**
     * Computes weighted-average unit cost basis when purchasing additional units (`+ Buy / Add`).
     */
    fun computeWeightedAverageCost(
        oldQuantity: Double,
        oldAverageCostUsd: Double,
        buyQuantity: Double,
        buyPriceUsd: Double
    ): Double {
        val safeOldQty = oldQuantity.coerceAtLeast(0.0)
        val safeBuyQty = buyQuantity.coerceAtLeast(0.0)
        val totalQty = safeOldQty + safeBuyQty
        if (totalQty <= 0.0) return 0.0
        if (safeBuyQty <= 0.0) return oldAverageCostUsd.coerceAtLeast(0.0)
        if (oldAverageCostUsd <= 0.0 || safeOldQty <= 0.0) return buyPriceUsd.coerceAtLeast(0.0)
        return ((safeOldQty * oldAverageCostUsd) + (safeBuyQty * buyPriceUsd.coerceAtLeast(0.0))) / totalQty
    }

    fun buildValuations(
        holdings: List<AssetHolding>,
        liveQuotes: Map<String, LiveQuote>,
        fxRateFromUsd: Double,
        filterForDashboard: Boolean = true,
        eodHistoryBySymbol: Map<String, List<DailyCloseRecord>> = emptyMap(),
        range: TimeRange = TimeRange.D1,
        now: Instant = Instant.now()
    ): List<AssetValuation> {
        val activeHoldings = if (filterForDashboard) {
            holdings.filter { it.includeInDashboard }
        } else {
            holdings
        }
        if (activeHoldings.isEmpty()) return emptyList()
        val safeFx = if (fxRateFromUsd > 0.0) fxRateFromUsd else 1.0
        val today = ZonedDateTime.ofInstant(now, MARKET_ZONE).toLocalDate()
        val rangeStartEpochDay = resolveRangeStartEpochDay(range, today, eodHistoryBySymbol)

        data class RawValuation(
            val holding: AssetHolding,
            val unitUsd: Double,
            val totalUsd: Double,
            val dayChangeUsd: Double,
            val dayChangePct: Double,
            val periodChangeUsd: Double,
            val periodChangePct: Double,
            val isLive: Boolean
        )

        val rawItems = activeHoldings.map { holding ->
            val key = holding.symbol.uppercase(Locale.US)
            val live = if (holding.assetClass.isMarketTracked) liveQuotes[key] else null
            val unitUsd = currentUnitPriceUsd(holding, liveQuotes)
            val effectiveQty = holding.effectiveQuantity
            val totalUsd = currentTotalValueUsd(holding, liveQuotes)

            // Today's Change strictly reflects real market-tracked daily moves (non-market assets stay
            // flat on 1D/Live so Dashboard Today's Change aligns cleanly with the 1D chart).
            val dayChangeUsd = if (live != null) live.dayChangeUsd * effectiveQty else 0.0
            val dayChangePct = live?.dayChangePercent ?: 0.0

            val (periodChangeUsd, periodChangePct) = if (range.isEphemeralLive) {
                dayChangeUsd to dayChangePct
            } else {
                val startValUsd = estimateHoldingValueAtEpochDay(
                    holding = holding,
                    epochDay = rangeStartEpochDay,
                    today = today,
                    eodRecords = eodHistoryBySymbol[key].orEmpty(),
                    liveQuotes = liveQuotes
                )
                val delta = totalUsd - startValUsd
                val pct = if (startValUsd > 0.0) (delta / startValUsd) * 100.0 else 0.0
                delta to pct
            }

            RawValuation(
                holding = holding,
                unitUsd = unitUsd,
                totalUsd = totalUsd,
                dayChangeUsd = dayChangeUsd,
                dayChangePct = dayChangePct,
                periodChangeUsd = periodChangeUsd,
                periodChangePct = periodChangePct,
                isLive = live != null
            )
        }

        val grandTotalUsd = rawItems.sumOf { it.totalUsd }.coerceAtLeast(0.0)

        return rawItems.map { item ->
            val weight = if (grandTotalUsd > 0.0) (item.totalUsd / grandTotalUsd) * 100.0 else 0.0
            val totalDisplay = item.totalUsd * safeFx
            val costBasisDisplay = item.holding.totalCostBasisUsd * safeFx
            val unrealizedGainDisplay = if (costBasisDisplay > 0.0) totalDisplay - costBasisDisplay else 0.0
            val unrealizedGainPct = if (costBasisDisplay > 0.0) {
                ((totalDisplay - costBasisDisplay) / costBasisDisplay) * 100.0
            } else {
                null
            }
            AssetValuation(
                holding = item.holding,
                unitPriceDisplay = item.unitUsd * safeFx,
                totalValueDisplay = totalDisplay,
                totalValueUsd = item.totalUsd,
                dayChangePercent = item.dayChangePct,
                dayChangeDisplay = item.dayChangeUsd * safeFx,
                weightPercent = weight,
                isLiveQuoted = item.isLive,
                effectiveQuantity = item.holding.effectiveQuantity,
                periodChangePercent = item.periodChangePct,
                periodChangeDisplay = item.periodChangeUsd * safeFx,
                costBasisDisplay = costBasisDisplay,
                unrealizedGainDisplay = unrealizedGainDisplay,
                unrealizedGainPercent = unrealizedGainPct
            )
        }.sortedByDescending { it.totalValueUsd }
    }

    private fun resolveRangeStartEpochDay(
        range: TimeRange,
        today: LocalDate,
        eodHistoryBySymbol: Map<String, List<DailyCloseRecord>>
    ): Long {
        return when (range) {
            TimeRange.D5 -> today.minusDays(7).toEpochDay()
            TimeRange.M1 -> today.minusMonths(1).toEpochDay()
            TimeRange.M3 -> today.minusMonths(3).toEpochDay()
            TimeRange.M6 -> today.minusMonths(6).toEpochDay()
            TimeRange.YTD -> LocalDate.of(today.year, 1, 1).toEpochDay()
            TimeRange.Y1 -> today.minusYears(1).toEpochDay()
            TimeRange.Y5 -> today.minusYears(5).toEpochDay()
            TimeRange.MAX -> eodHistoryBySymbol.values.flatten().minOfOrNull { it.epochDay }
                ?: today.minusYears(5).toEpochDay()
            TimeRange.LIVE, TimeRange.D1 -> today.minusDays(1).toEpochDay()
        }
    }

    private fun estimateHoldingValueAtEpochDay(
        holding: AssetHolding,
        epochDay: Long,
        today: LocalDate,
        eodRecords: List<DailyCloseRecord>,
        liveQuotes: Map<String, LiveQuote>
    ): Double {
        val yearsAgo = ((today.toEpochDay() - epochDay).coerceAtLeast(0L)) / 365.25
        return when {
            holding.isRealEstate -> historicalRealEstateEquityUsd(holding, yearsAgo)
            holding.isRetirement401k -> {
                val currentNet = holding.retirementBalanceUsd
                val discountFactor = (1.0 + holding.projectedAnnualRate).pow(yearsAgo)
                if (discountFactor > 0.0) currentNet / discountFactor else currentNet
            }
            holding.assetClass.isMarketTracked -> {
                val sorted = eodRecords.sortedBy { it.epochDay }
                val startPrice = findPriceOnOrBefore(sorted, epochDay)
                    ?: sorted.firstOrNull { it.epochDay >= epochDay }?.closePriceUsd
                    ?: sorted.firstOrNull()?.closePriceUsd
                    ?: currentUnitPriceUsd(holding, liveQuotes)
                startPrice * holding.effectiveQuantity
            }
            else -> {
                val currentUnit = currentUnitPriceUsd(holding, liveQuotes)
                val discountFactor = (1.0 + holding.projectedAnnualRate).pow(yearsAgo)
                val pastUnit = if (discountFactor > 0.0) currentUnit / discountFactor else currentUnit
                pastUnit * holding.effectiveQuantity
            }
        }
    }

    /**
     * Builds a dedicated historical or intraday performance chart series for a single [holding]
     * across any [TimeRange], using the exact same EOD/live/Real-Estate/401(k) valuation model as the
     * portfolio chart.
     */
    fun buildSingleAssetHistoricalSeries(
        holding: AssetHolding,
        eodHistoryBySymbol: Map<String, List<DailyCloseRecord>>,
        liveQuotes: Map<String, LiveQuote>,
        intradayBySymbol: Map<String, List<IntradayPoint>>,
        range: TimeRange,
        fxRateFromUsd: Double,
        now: Instant = Instant.now(),
        fxHistory: List<DailyFxRecord> = emptyList()
    ): List<ChartPoint> {
        val symbolKey = holding.symbol.uppercase(Locale.US)
        val filteredEod = eodHistoryBySymbol[symbolKey]?.let { mapOf(symbolKey to it) } ?: emptyMap()
        val filteredIntraday = intradayBySymbol[symbolKey]?.let { mapOf(symbolKey to it) } ?: emptyMap()
        return buildHistoricalSeries(
            holdings = listOf(holding),
            eodHistoryBySymbol = filteredEod,
            liveQuotes = liveQuotes,
            intradayBySymbol = filteredIntraday,
            range = range,
            fxRateFromUsd = fxRateFromUsd,
            now = now,
            filterForDashboard = false,
            fxHistory = fxHistory
        )
    }

    fun buildHistoricalSeries(
        holdings: List<AssetHolding>,
        eodHistoryBySymbol: Map<String, List<DailyCloseRecord>>,
        liveQuotes: Map<String, LiveQuote>,
        intradayBySymbol: Map<String, List<IntradayPoint>>,
        range: TimeRange,
        fxRateFromUsd: Double,
        now: Instant = Instant.now(),
        filterForDashboard: Boolean = true,
        fxHistory: List<DailyFxRecord> = emptyList()
    ): List<ChartPoint> {
        val activeHoldings = if (filterForDashboard) {
            holdings.filter { it.includeInDashboard }
        } else {
            holdings
        }
        if (activeHoldings.isEmpty()) return emptyList()
        val safeFx = if (fxRateFromUsd > 0.0) fxRateFromUsd else 1.0

        if (range.isEphemeralLive) {
            return buildIntradaySeries(activeHoldings, liveQuotes, intradayBySymbol, range, safeFx, now)
        }

        val today = ZonedDateTime.ofInstant(now, MARKET_ZONE).toLocalDate()
        val holdingSymbols = activeHoldings.map { it.symbol.uppercase(Locale.US) }.toSet()
        val relevantEod = eodHistoryBySymbol.filterKeys { it in holdingSymbols }
        val allHistoryDays = relevantEod.values
            .flatten()
            .map { it.epochDay }
            .distinct()
            .sorted()

        val startEpochDay = resolveRangeStartEpochDay(range, today, relevantEod)

        val targetDays: List<Long> = if (allHistoryDays.any { it >= startEpochDay }) {
            allHistoryDays.filter { it >= startEpochDay }
        } else {
            // Synthesize evenly spaced calendar days for non-market holdings (cash, bonds, real estate)
            val spanDays = max(5L, today.toEpochDay() - startEpochDay)
            val step = max(1L, spanDays / 40L)
            generateSequence(startEpochDay) { it + step }
                .takeWhile { it <= today.toEpochDay() }
                .toList()
        }

        val lookupMaps: Map<String, List<DailyCloseRecord>> = relevantEod.mapValues { (_, list) ->
            list.sortedBy { it.epochDay }
        }
        val sortedFx = fxHistory.sortedBy { it.epochDay }

        val rawPoints = targetDays.map { epochDay ->
            val date = LocalDate.ofEpochDay(epochDay)
            val yearsAgo = ((today.toEpochDay() - epochDay).coerceAtLeast(0L)) / 365.25
            var totalUsd = 0.0

            for (holding in activeHoldings) {
                val symbol = holding.symbol.uppercase(Locale.US)
                val holdingValUsd = when {
                    holding.isRealEstate -> historicalRealEstateEquityUsd(holding, yearsAgo)
                    holding.isRetirement401k -> {
                        val currentNet = holding.retirementBalanceUsd
                        val discountFactor = (1.0 + holding.projectedAnnualRate).pow(yearsAgo)
                        if (discountFactor > 0.0) currentNet / discountFactor else currentNet
                    }
                    holding.assetClass.isMarketTracked -> {
                        val series = lookupMaps[symbol].orEmpty()
                        val priceUsd = findPriceOnOrBefore(series, epochDay)
                            ?: series.firstOrNull()?.closePriceUsd
                            ?: currentUnitPriceUsd(holding, liveQuotes)
                        priceUsd * holding.effectiveQuantity
                    }
                    else -> {
                        val currentUnit = currentUnitPriceUsd(holding, liveQuotes)
                        val discountFactor = (1.0 + holding.projectedAnnualRate).pow(yearsAgo)
                        val pastUnit = if (discountFactor > 0.0) currentUnit / discountFactor else currentUnit
                        pastUnit * holding.effectiveQuantity
                    }
                }
                totalUsd += holdingValUsd
            }

            val dayFx = if (sortedFx.isNotEmpty()) {
                findFxOnOrBefore(sortedFx, epochDay) ?: sortedFx.firstOrNull()?.rateFromUsd ?: safeFx
            } else {
                safeFx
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
                value = totalUsd * dayFx,
                label = label
            )
        }.toMutableList()

        // Append current ephemeral live valuation as the trailing point on longer charts without storing it
        val liveTotalUsd = activeHoldings.sumOf { currentTotalValueUsd(it, liveQuotes) }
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

    /**
     * Builds a normalized benchmark overlay series (e.g. S&P 500 `^GSPC`) indexed to start at the
     * exact same starting value as [portfolioSeries], enabling direct visual comparison on the chart.
     * Returns the aligned benchmark points and the benchmark's percentage return over the window.
     */
    fun buildBenchmarkOverlaySeries(
        portfolioSeries: List<ChartPoint>,
        benchmarkRecords: List<DailyCloseRecord>,
        range: TimeRange,
        fxRateFromUsd: Double,
        fxHistory: List<DailyFxRecord> = emptyList()
    ): Pair<List<ChartPoint>, Double?> {
        if (range.isEphemeralLive || portfolioSeries.size < 2 || benchmarkRecords.isEmpty()) {
            return emptyList<ChartPoint>() to null
        }
        val basePortfolioValue = portfolioSeries.first().value
        if (basePortfolioValue <= 0.0) return emptyList<ChartPoint>() to null

        val sortedBench = benchmarkRecords.sortedBy { it.epochDay }
        val sortedFx = fxHistory.sortedBy { it.epochDay }
        val safeFx = if (fxRateFromUsd > 0.0) fxRateFromUsd else 1.0

        val rawBenchValues = portfolioSeries.map { pt ->
            val epochDay = ZonedDateTime.ofInstant(Instant.ofEpochMilli(pt.timestampEpochMs), MARKET_ZONE)
                .toLocalDate()
                .toEpochDay()
            val benchUsd = findPriceOnOrBefore(sortedBench, epochDay)
                ?: sortedBench.firstOrNull { it.epochDay >= epochDay }?.closePriceUsd
                ?: sortedBench.last().closePriceUsd
            val fx = if (pt.label == "Now" || sortedFx.isEmpty()) {
                safeFx
            } else {
                findFxOnOrBefore(sortedFx, epochDay) ?: sortedFx.firstOrNull()?.rateFromUsd ?: safeFx
            }
            benchUsd * fx
        }

        val startBench = rawBenchValues.firstOrNull()?.takeIf { it > 0.0 }
            ?: return emptyList<ChartPoint>() to null
        val endBench = rawBenchValues.lastOrNull() ?: startBench
        val benchReturnPct = ((endBench - startBench) / startBench) * 100.0

        val normalizedPoints = portfolioSeries.mapIndexed { idx, pt ->
            val scaled = basePortfolioValue * (rawBenchValues[idx] / startBench)
            ChartPoint(
                timestampEpochMs = pt.timestampEpochMs,
                value = scaled,
                label = pt.label
            )
        }
        return normalizedPoints to benchReturnPct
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

        val points = mutableListOf<ChartPoint>()

        // Anchor 1D to previous market close so overnight opening gaps match Today's Change cleanly
        if (range == TimeRange.D1 && allTimestamps.size >= 2) {
            val hasAnyPrevClose = holdings.any {
                it.assetClass.isMarketTracked &&
                    (liveQuotes[it.symbol.uppercase(Locale.US)]?.previousCloseUsd ?: 0.0) > 0.0
            }
            if (hasAnyPrevClose) {
                var prevCloseTotalUsd = 0.0
                for (holding in holdings) {
                    val symbol = holding.symbol.uppercase(Locale.US)
                    prevCloseTotalUsd += when {
                        holding.isRealEstate -> holding.currentEquityUsd
                        holding.isRetirement401k -> holding.retirementBalanceUsd
                        holding.assetClass.isMarketTracked -> {
                            val prev = liveQuotes[symbol]?.previousCloseUsd?.takeIf { it > 0.0 }
                                ?: currentUnitPriceUsd(holding, liveQuotes)
                            prev * holding.effectiveQuantity
                        }
                        else -> currentUnitPriceUsd(holding, liveQuotes) * holding.effectiveQuantity
                    }
                }
                points.add(
                    ChartPoint(
                        timestampEpochMs = startTs - 300_000L,
                        value = prevCloseTotalUsd * fxRateFromUsd,
                        label = "Prev Close"
                    )
                )
            }
        }

        timestamps.forEach { ts ->
            val progress = ((ts - startTs).toDouble() / (endTs - startTs).toDouble()).coerceIn(0.0, 1.0)
            var totalUsd = 0.0

            for (holding in holdings) {
                val symbol = holding.symbol.uppercase(Locale.US)
                val holdingValUsd = when {
                    holding.isRealEstate -> holding.currentEquityUsd
                    holding.isRetirement401k -> holding.retirementBalanceUsd
                    holding.assetClass.isMarketTracked -> {
                        val series = sortedIntraday[symbol].orEmpty()
                        val unitPrice = if (series.isNotEmpty()) {
                            findIntradayPriceOnOrBefore(series, ts)
                                ?: series.first().priceUsd
                        } else {
                            val live = liveQuotes[symbol]
                            val endPrice = currentUnitPriceUsd(holding, liveQuotes)
                            val startPrice = live?.previousCloseUsd?.takeIf { it > 0.0 } ?: endPrice
                            startPrice + (endPrice - startPrice) * progress
                        }
                        unitPrice * holding.effectiveQuantity
                    }
                    else -> currentUnitPriceUsd(holding, liveQuotes) * holding.effectiveQuantity
                }
                totalUsd += holdingValUsd
            }

            val zdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ts), MARKET_ZONE)
            points.add(
                ChartPoint(
                    timestampEpochMs = ts,
                    value = totalUsd * fxRateFromUsd,
                    label = zdt.format(timeFormatter)
                )
            )
        }

        return downsample(points, maxPoints = 72)
    }

    fun buildPortfolioStats(
        valuations: List<AssetValuation>,
        chartSeries: List<ChartPoint>,
        excludedDashboardCount: Int = 0,
        allHoldings: List<AssetHolding> = emptyList(),
        liveQuotes: Map<String, LiveQuote> = emptyMap(),
        fxRateFromUsd: Double = 1.0,
        targetAllocationEnabled: Boolean = false,
        targetAllocations: Map<AssetClass, Double> = emptyMap(),
        benchmarkReturnPercent: Double? = null,
        today: LocalDate = LocalDate.now(MARKET_ZONE)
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
        val topPerformer = marketValuations.maxByOrNull { it.periodChangePercent }
        val topMover = marketValuations.maxByOrNull { abs(it.periodChangePercent) }
        val laggard = marketValuations.minByOrNull { it.periodChangePercent }

        val allocations = AssetClass.entries.mapNotNull { assetClass ->
            val sum = valuations.filter { it.holding.assetClass == assetClass }
                .sumOf { it.totalValueDisplay }
            val actualWeight = if (total > 0.0) (sum / total) * 100.0 else 0.0
            val targetWeight = if (targetAllocationEnabled) targetAllocations[assetClass] else null
            if (sum <= 0.0 && (targetWeight == null || targetWeight <= 0.0)) {
                null
            } else {
                ClassAllocation(
                    assetClass = assetClass,
                    valueDisplay = sum,
                    weightPercent = actualWeight,
                    targetWeightPercent = targetWeight,
                    driftPercent = targetWeight?.let { actualWeight - it }
                )
            }
        }.sortedByDescending { it.valueDisplay }

        val costBasisItems = valuations.filter { it.costBasisDisplay > 0.0 }
        val totalCostBasisDisplay = costBasisItems.sumOf { it.costBasisDisplay }
        val totalUnrealizedGainDisplay = costBasisItems.sumOf { it.unrealizedGainDisplay }
        val totalUnrealizedGainPct = if (totalCostBasisDisplay > 0.0) {
            (totalUnrealizedGainDisplay / totalCostBasisDisplay) * 100.0
        } else {
            null
        }

        val estimatedAnnualPassiveIncomeDisplay = valuations
            .filter {
                it.holding.assetClass == AssetClass.CASH_HYSA ||
                    it.holding.assetClass == AssetClass.BOND_CUSTOM
            }
            .sumOf { it.totalValueDisplay * it.holding.projectedAnnualRate.coerceAtLeast(0.0) }

        val safeFx = if (fxRateFromUsd > 0.0) fxRateFromUsd else 1.0
        val sourceHoldingsForVest = allHoldings.ifEmpty { valuations.map { it.holding } }
        val todayEpoch = today.toEpochDay()
        val upcomingVests = sourceHoldingsForVest
            .filter { it.isUnvestedEquity && it.vestingEpochDay != null && it.vestingEpochDay > todayEpoch }
            .sortedBy { it.vestingEpochDay }
            .map { h ->
                val unitUsd = currentUnitPriceUsd(h, liveQuotes)
                val netShares = h.effectiveQuantity
                UpcomingVestEvent(
                    holdingId = h.id,
                    symbol = h.symbol,
                    name = h.name,
                    vestingEpochDay = h.vestingEpochDay!!,
                    netShares = netShares,
                    estimatedValueDisplay = unitUsd * netShares * safeFx,
                    taxWithholdingPercent = h.taxWithholdingPercent
                )
            }

        return PortfolioStats(
            totalValueDisplay = total,
            periodChangeDisplay = periodChange,
            periodChangePercent = periodChangePct,
            dailyChangeDisplay = dailyChange,
            dailyChangePercent = dailyChangePct,
            weightedExpectedCagr = weightedCagr,
            topPerformer = topPerformer,
            laggard = laggard,
            allocations = allocations,
            holdingCount = valuations.size,
            excludedDashboardCount = excludedDashboardCount,
            topMover = topMover,
            totalCostBasisDisplay = totalCostBasisDisplay,
            totalUnrealizedGainDisplay = totalUnrealizedGainDisplay,
            totalUnrealizedGainPercent = totalUnrealizedGainPct,
            estimatedAnnualPassiveIncomeDisplay = estimatedAnnualPassiveIncomeDisplay,
            upcomingVests = upcomingVests,
            benchmarkReturnPercent = benchmarkReturnPercent
        )
    }

    /**
     * Projects future portfolio value monthly across the requested horizon using asset-class-specific models:
     * - **Per-Asset Inclusion**: Only holdings with `includeInForecast == true` are included (unless
     *   [respectPerAssetForecastFlag] is false for single-asset previews).
     * - **Equity (`STOCK_ETF`)**: Cumulative per-asset compounding with optional mean-reversion realism
     *   after Year 3. Unvested equity steps in on its vesting month at net-of-tax shares.
     * - **Crypto (`CRYPTO`)**: Configurable 4-year halving cycle simulation (when enabled in
     *   [cryptoHalvingConfig]), anchored cleanly to today's live value, or standard compounding when disabled.
     * - **Real Estate (`REAL_ESTATE`)**: Appreciates market value at country-based residential rate with
     *   optional affordability/aging stabilization cap ([realEstateStabilizationEnabled]) while amortizing
     *   any mortgage monthly to compute future property equity.
     * - **401(k) (`RETIREMENT_401K`)**: Compounds balance monthly with recurring employee payroll
     *   contributions and employer match.
     * - **Cash & Fixed Income (`CASH_HYSA`, `BOND_CUSTOM`)**: Steady APY / fixed-yield compounding.
     */
    fun buildForecast(
        holdings: List<AssetHolding>,
        liveQuotes: Map<String, LiveQuote>,
        fxRateFromUsd: Double,
        horizon: ForecastHorizon,
        monthlyContributionDisplay: Double = 0.0,
        now: Instant = Instant.now(),
        equityMeanReversionEnabled: Boolean = true,
        realEstateStabilizationEnabled: Boolean = true,
        cryptoHalvingConfig: CryptoHalvingConfig = CryptoHalvingConfig(),
        respectPerAssetForecastFlag: Boolean = true
    ): ForecastSummary {
        val safeFx = if (fxRateFromUsd > 0.0) fxRateFromUsd else 1.0
        val excludedForecastCount = if (respectPerAssetForecastFlag) {
            holdings.count { !it.includeInForecast }
        } else {
            0
        }
        val filteredHoldings = if (respectPerAssetForecastFlag) {
            holdings.filter { it.includeInForecast }
        } else {
            holdings
        }

        val valuations = buildValuations(
            holdings = filteredHoldings,
            liveQuotes = liveQuotes,
            fxRateFromUsd = safeFx,
            filterForDashboard = false
        )
        val totalMonths = horizon.years * 12
        val startDate = ZonedDateTime.ofInstant(now, MARKET_ZONE).toLocalDate()
        val targetYear = startDate.plusYears(horizon.years.toLong()).year
        val startDateYears = startDate.year.toDouble() + (startDate.dayOfYear - 1).toDouble() / 365.25
        val safeContribution = monthlyContributionDisplay.coerceAtLeast(0.0)

        if (valuations.isEmpty()) {
            return ForecastSummary(
                horizon = horizon,
                targetYear = targetYear,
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
                assetRows = emptyList(),
                excludedForecastCount = excludedForecastCount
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

        // Allocate monthly portfolio DCA across liquid vested holdings (excluding Real Estate & 401(k)
        // when other liquid holdings exist, since 401(k) has its own recurring payroll contribution)
        val liquidVestedTotal = valuations.mapIndexed { idx, v ->
            if (vestMonths[idx] == 0 && !v.holding.isRealEstate && !v.holding.isRetirement401k) {
                v.totalValueDisplay
            } else {
                0.0
            }
        }.sum()
        val vestedTotalForWeights = currentTotal
        val weights = valuations.mapIndexed { idx, v ->
            when {
                liquidVestedTotal > 0.0 && vestMonths[idx] == 0 && !v.holding.isRealEstate && !v.holding.isRetirement401k ->
                    v.totalValueDisplay / liquidVestedTotal
                liquidVestedTotal > 0.0 -> 0.0
                vestedTotalForWeights > 0.0 && vestMonths[idx] == 0 ->
                    v.totalValueDisplay / vestedTotalForWeights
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
            var units = principalToday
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
                AssetClass.REAL_ESTATE -> 0.0125
                AssetClass.RETIREMENT_401K -> 0.0175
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
                AssetClass.REAL_ESTATE -> {
                    val reProj = projectRealEstateEquity(
                        marketValueToday = h.propertyMarketValueUsd * safeFx,
                        mortgageBalanceToday = h.effectiveMortgageBalanceUsd * safeFx,
                        annualAppreciationRate = scenarioRate,
                        mortgageAnnualInterestRate = h.mortgageAnnualInterestRate,
                        monthlyMortgagePayment = h.mortgageMonthlyPaymentUsd * safeFx,
                        months = months,
                        stabilizationEnabled = realEstateStabilizationEnabled,
                        stabilizationCapMultiple = h.propertyCountry.stabilizationCapMultiple
                    )
                    reProj.projectedEquity + (contrib * months)
                }
                AssetClass.RETIREMENT_401K -> {
                    val retProj = project401kBalance(
                        balanceToday = h.gross401kBalanceUsd * safeFx,
                        annualReturnRate = scenarioRate,
                        monthlyEmployeeContribution = (h.monthlyContributionUsd * safeFx) + contrib,
                        monthlyEmployerMatch = h.employerMatchMonthlyUsd * safeFx,
                        months = months,
                        earlyWithdrawalPenaltyPercent = h.effective401kPenaltyPercent
                    )
                    retProj.projectedBalance
                }
                AssetClass.CASH_HYSA, AssetClass.BOND_CUSTOM -> {
                    projectStandard(valuation.totalValueDisplay, scenarioRate, contrib, months)
                }
            }
        }

        val stepMonths = when {
            horizon.years <= 4 -> 1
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

        val total401kEmployeeContribs = valuations.sumOf { v ->
            if (v.holding.isRetirement401k) v.holding.monthlyContributionUsd.coerceAtLeast(0.0) * safeFx * totalMonths else 0.0
        }
        val totalInvested = currentTotal + (safeContribution * totalMonths) + total401kEmployeeContribs
        val totalGain = projectedBase - totalInvested
        val totalGainPct = if (totalInvested > 0.0) (totalGain / totalInvested) * 100.0 else 0.0
        val multiple = if (currentTotal > 0.0) projectedBase / currentTotal else 1.0

        val weightedCagr = if (currentTotal > 0.0 && projectedBase > 0.0 && safeContribution == 0.0 && total401kEmployeeContribs == 0.0) {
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
            val own401kEmpContrib = if (valuation.holding.isRetirement401k) {
                valuation.holding.monthlyContributionUsd.coerceAtLeast(0.0) * safeFx * totalMonths
            } else {
                0.0
            }
            val investedInAsset = startingValToday + (contrib * totalMonths) + own401kEmpContrib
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

        val holdingById = valuations.associate { it.holding.id to it.holding }

        val futureRows = projectedRowsRaw.map { (valuation, projectedVal, metrics) ->
            val (startingValToday, gain, gainPct) = metrics
            val h = valuation.holding
            val ratePctLabel = String.format(Locale.US, "%.1f%%/yr", h.projectedAnnualRate * 100.0)
            val modelLabel = when {
                h.isUnvestedEquity && h.vestingEpochDay != null -> {
                    val vestStr = LocalDate.ofEpochDay(h.vestingEpochDay).format(monthYearFormatter)
                    "Vests $vestStr · ${formatNetQty(h.effectiveQuantity)} net"
                }
                h.isRealEstate -> {
                    val capNote = if (realEstateStabilizationEnabled && h.projectedAnnualRate > 0.0) {
                        val capStr = String.format(Locale.US, "%.2fx cap", h.propertyCountry.stabilizationCapMultiple)
                        " · $capStr"
                    } else {
                        ""
                    }
                    if (!h.isMortgaged || h.effectiveMortgageBalanceUsd <= 0.0) {
                        "${h.propertyCountry.shortLabel} $ratePctLabel$capNote · Owned"
                    } else {
                        val reProj = projectRealEstateEquity(
                            marketValueToday = h.propertyMarketValueUsd * safeFx,
                            mortgageBalanceToday = h.effectiveMortgageBalanceUsd * safeFx,
                            annualAppreciationRate = h.projectedAnnualRate,
                            mortgageAnnualInterestRate = h.mortgageAnnualInterestRate,
                            monthlyMortgagePayment = h.mortgageMonthlyPaymentUsd * safeFx,
                            months = totalMonths,
                            stabilizationEnabled = realEstateStabilizationEnabled,
                            stabilizationCapMultiple = h.propertyCountry.stabilizationCapMultiple
                        )
                        if (reProj.remainingMortgage <= 0.01) {
                            val payoffYear = startDate.plusMonths((reProj.payoffMonth ?: totalMonths).toLong()).year
                            "${h.propertyCountry.shortLabel} $ratePctLabel$capNote · Paid off $payoffYear"
                        } else {
                            "${h.propertyCountry.shortLabel} $ratePctLabel$capNote · Amortizing"
                        }
                    }
                }
                h.isRetirement401k -> {
                    val taxTag = if (h.isRoth401k) "Roth" else "Trad"
                    val monthlyTotalUsd = h.totalMonthly401kContributionUsd
                    val penSuffix = if (h.effective401kPenaltyPercent > 0.0) {
                        " · -${(h.effective401kPenaltyPercent * 100.0).toInt()}% pen."
                    } else {
                        ""
                    }
                    if (monthlyTotalUsd > 0.0) {
                        val moStr = String.format(Locale.US, "$%,.0f/mo", monthlyTotalUsd)
                        "$taxTag $ratePctLabel · +$moStr$penSuffix"
                    } else {
                        "$taxTag 401(k) · $ratePctLabel$penSuffix"
                    }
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
                row.assetClass == AssetClass.REAL_ESTATE -> {
                    val capMult = holdingById[row.holdingId]?.propertyCountry?.stabilizationCapMultiple ?: 2.25
                    effectiveRealEstateMarginalRate(
                        annualAppreciationRate = row.annualRate,
                        years = horizon.years.toDouble(),
                        stabilizationEnabled = realEstateStabilizationEnabled,
                        stabilizationCapMultiple = capMult
                    )
                }
                else -> row.annualRate
            }
            row.projectedValueDisplay * effectiveRate.coerceAtLeast(0.0)
        }

        return ForecastSummary(
            horizon = horizon,
            targetYear = targetYear,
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
            assetRows = futureRows,
            excludedForecastCount = excludedForecastCount
        )
    }

    data class SingleAssetForecast(
        val holding: AssetHolding,
        val horizon: ForecastHorizon,
        val targetYear: Int,
        val currentValueDisplay: Double,
        val projectedBaseDisplay: Double,
        val projectedConservativeDisplay: Double,
        val projectedOptimisticDisplay: Double,
        val projectedGainDisplay: Double,
        val projectedGainPercent: Double,
        val growthMultiple: Double,
        val effectiveRateAtHorizon: Double,
        val modelLabel: String,
        val series: List<ChartPoint>,
        val realEstateProjection: RealEstateProjection? = null,
        val retirement401kProjection: Retirement401kProjection? = null
    )

    /**
     * Builds a dedicated interactive Forecast projection series & contextual breakdown for a single
     * [holding] across any [ForecastHorizon], matching the exact model used in the portfolio Forecast.
     */
    fun buildSingleAssetForecast(
        holding: AssetHolding,
        liveQuotes: Map<String, LiveQuote>,
        fxRateFromUsd: Double,
        horizon: ForecastHorizon,
        now: Instant = Instant.now(),
        equityMeanReversionEnabled: Boolean = true,
        realEstateStabilizationEnabled: Boolean = true,
        cryptoHalvingConfig: CryptoHalvingConfig = CryptoHalvingConfig()
    ): SingleAssetForecast {
        val safeFx = if (fxRateFromUsd > 0.0) fxRateFromUsd else 1.0
        val singleSummary = buildForecast(
            holdings = listOf(holding),
            liveQuotes = liveQuotes,
            fxRateFromUsd = safeFx,
            horizon = horizon,
            monthlyContributionDisplay = 0.0,
            now = now,
            equityMeanReversionEnabled = equityMeanReversionEnabled,
            realEstateStabilizationEnabled = realEstateStabilizationEnabled,
            cryptoHalvingConfig = cryptoHalvingConfig,
            respectPerAssetForecastFlag = false
        )
        val row = singleSummary.assetRows.firstOrNull()
        val totalMonths = horizon.years * 12
        val effectiveRate = when {
            holding.assetClass == AssetClass.STOCK_ETF ->
                effectiveEquityAnnualRate(holding.projectedAnnualRate, horizon.years.toDouble(), equityMeanReversionEnabled)
            holding.assetClass == AssetClass.CRYPTO && cryptoHalvingConfig.enabled ->
                cryptoHalvingConfig.netCycleMultiplier.pow(1.0 / cryptoHalvingConfig.cycleLengthYears) - 1.0
            holding.isRealEstate ->
                effectiveRealEstateMarginalRate(
                    annualAppreciationRate = holding.projectedAnnualRate,
                    years = horizon.years.toDouble(),
                    stabilizationEnabled = realEstateStabilizationEnabled,
                    stabilizationCapMultiple = holding.propertyCountry.stabilizationCapMultiple
                )
            else -> holding.projectedAnnualRate
        }
        val reProj = if (holding.isRealEstate) {
            projectRealEstateEquity(
                marketValueToday = holding.propertyMarketValueUsd * safeFx,
                mortgageBalanceToday = holding.effectiveMortgageBalanceUsd * safeFx,
                annualAppreciationRate = holding.projectedAnnualRate,
                mortgageAnnualInterestRate = holding.mortgageAnnualInterestRate,
                monthlyMortgagePayment = holding.mortgageMonthlyPaymentUsd * safeFx,
                months = totalMonths,
                stabilizationEnabled = realEstateStabilizationEnabled,
                stabilizationCapMultiple = holding.propertyCountry.stabilizationCapMultiple
            )
        } else {
            null
        }
        val retProj = if (holding.isRetirement401k) {
            project401kBalance(
                balanceToday = holding.gross401kBalanceUsd * safeFx,
                annualReturnRate = holding.projectedAnnualRate,
                monthlyEmployeeContribution = holding.monthlyContributionUsd * safeFx,
                monthlyEmployerMatch = holding.employerMatchMonthlyUsd * safeFx,
                months = totalMonths,
                earlyWithdrawalPenaltyPercent = holding.effective401kPenaltyPercent
            )
        } else {
            null
        }

        val valuationToday = currentTotalValueUsd(holding, liveQuotes) * safeFx
        val base = singleSummary.projectedBaseDisplay
        val gain = row?.projectedGainDisplay ?: singleSummary.totalProjectedGainDisplay
        val gainPct = row?.projectedGainPercent ?: singleSummary.totalProjectedGainPercent
        val multiple = if (valuationToday > 0.0) base / valuationToday else 1.0

        return SingleAssetForecast(
            holding = holding,
            horizon = horizon,
            targetYear = singleSummary.targetYear,
            currentValueDisplay = valuationToday,
            projectedBaseDisplay = base,
            projectedConservativeDisplay = singleSummary.projectedConservativeDisplay,
            projectedOptimisticDisplay = singleSummary.projectedOptimisticDisplay,
            projectedGainDisplay = gain,
            projectedGainPercent = gainPct,
            growthMultiple = multiple,
            effectiveRateAtHorizon = effectiveRate,
            modelLabel = row?.modelLabel ?: "",
            series = singleSummary.series,
            realEstateProjection = reProj,
            retirement401kProjection = retProj
        )
    }

    data class HoldingDisplayGroup(
        val symbol: String,
        val assetClass: AssetClass,
        val primaryHolding: AssetHolding?,
        val vestingTranches: List<AssetHolding>
    ) {
        val isVestingGroup: Boolean
            get() = vestingTranches.isNotEmpty() && (primaryHolding != null || vestingTranches.size > 1)

        val totalNetVestingShares: Double
            get() = vestingTranches.sumOf { it.effectiveQuantity }

        val totalCombinedShares: Double
            get() = (primaryHolding?.effectiveQuantity ?: 0.0) + totalNetVestingShares
    }

    data class ForecastAssetGroup(
        val symbol: String,
        val assetClass: AssetClass,
        val primaryRow: AssetForecastRow?,
        val vestingRows: List<AssetForecastRow>
    ) {
        val isGrouped: Boolean
            get() = vestingRows.isNotEmpty() && (primaryRow != null || vestingRows.size > 1)

        val totalCurrentDisplay: Double
            get() = (primaryRow?.currentValueDisplay ?: 0.0) + vestingRows.sumOf { it.currentValueDisplay }

        val totalProjectedDisplay: Double
            get() = (primaryRow?.projectedValueDisplay ?: 0.0) + vestingRows.sumOf { it.projectedValueDisplay }

        val totalProjectedGainDisplay: Double
            get() = (primaryRow?.projectedGainDisplay ?: 0.0) + vestingRows.sumOf { it.projectedGainDisplay }

        val totalFutureWeightPercent: Double
            get() = (primaryRow?.futureWeightPercent ?: 0.0) + vestingRows.sumOf { it.futureWeightPercent }
    }

    /**
     * Groups equity holdings (vested + unvested tranches) sharing the same ticker together and orders
     * all vesting tranches ascending by vesting date (earliest vesting date first). Non-equity holdings
     * remain individual items in their original order.
     */
    fun groupHoldingsForDisplay(holdings: List<AssetHolding>): List<HoldingDisplayGroup> {
        val equityBySymbol = LinkedHashMap<String, MutableList<AssetHolding>>()
        val orderedKeys = mutableListOf<Any>() // Either "EQ:<SYMBOL>" or AssetHolding for non-equity

        for (h in holdings) {
            if (h.assetClass == AssetClass.STOCK_ETF) {
                val sym = h.symbol.trim().uppercase(Locale.US)
                val list = equityBySymbol.getOrPut(sym) {
                    orderedKeys.add("EQ:$sym")
                    mutableListOf()
                }
                list.add(h)
            } else {
                orderedKeys.add(h)
            }
        }

        val result = mutableListOf<HoldingDisplayGroup>()
        for (entry in orderedKeys) {
            if (entry is String && entry.startsWith("EQ:")) {
                val sym = entry.removePrefix("EQ:")
                val items = equityBySymbol[sym].orEmpty()
                val vested = items.filter { !it.isUnvestedEquity }
                val vestingSorted = items
                    .filter { it.isUnvestedEquity }
                    .sortedWith(compareBy<AssetHolding>({ it.vestingEpochDay ?: Long.MAX_VALUE }, { it.id }))

                if (vested.size <= 1) {
                    result.add(
                        HoldingDisplayGroup(
                            symbol = sym,
                            assetClass = AssetClass.STOCK_ETF,
                            primaryHolding = vested.firstOrNull(),
                            vestingTranches = vestingSorted
                        )
                    )
                } else {
                    // Rare case of multiple vested rows for the same symbol: attach vesting tranches to first
                    result.add(
                        HoldingDisplayGroup(
                            symbol = sym,
                            assetClass = AssetClass.STOCK_ETF,
                            primaryHolding = vested.first(),
                            vestingTranches = vestingSorted
                        )
                    )
                    vested.drop(1).forEach { extra ->
                        result.add(
                            HoldingDisplayGroup(
                                symbol = extra.symbol,
                                assetClass = extra.assetClass,
                                primaryHolding = extra,
                                vestingTranches = emptyList()
                            )
                        )
                    }
                }
            } else if (entry is AssetHolding) {
                result.add(
                    HoldingDisplayGroup(
                        symbol = entry.symbol,
                        assetClass = entry.assetClass,
                        primaryHolding = entry,
                        vestingTranches = emptyList()
                    )
                )
            }
        }
        return result
    }

    /**
     * Groups Forecast breakdown rows for the same equity ticker (vested + vesting tranches) together,
     * orders vesting tranches ascending by vesting date, and ranks top-level groups by combined
     * projected value descending.
     */
    fun groupForecastRowsForDisplay(rows: List<AssetForecastRow>): List<ForecastAssetGroup> {
        val equityBySymbol = LinkedHashMap<String, MutableList<AssetForecastRow>>()
        val groups = mutableListOf<ForecastAssetGroup>()

        for (row in rows) {
            if (row.assetClass == AssetClass.STOCK_ETF) {
                val sym = row.symbol.trim().uppercase(Locale.US)
                equityBySymbol.getOrPut(sym) { mutableListOf() }.add(row)
            } else {
                groups.add(
                    ForecastAssetGroup(
                        symbol = row.symbol,
                        assetClass = row.assetClass,
                        primaryRow = row,
                        vestingRows = emptyList()
                    )
                )
            }
        }

        for ((sym, symRows) in equityBySymbol) {
            val vested = symRows.filter { !it.isVesting }
            val vestingSorted = symRows
                .filter { it.isVesting }
                .sortedWith(compareBy<AssetForecastRow>({ it.vestingEpochDay ?: Long.MAX_VALUE }, { it.holdingId }))
            if (vested.size <= 1) {
                groups.add(
                    ForecastAssetGroup(
                        symbol = sym,
                        assetClass = AssetClass.STOCK_ETF,
                        primaryRow = vested.firstOrNull(),
                        vestingRows = vestingSorted
                    )
                )
            } else {
                groups.add(
                    ForecastAssetGroup(
                        symbol = sym,
                        assetClass = AssetClass.STOCK_ETF,
                        primaryRow = vested.first(),
                        vestingRows = vestingSorted
                    )
                )
                vested.drop(1).forEach { extra ->
                    groups.add(
                        ForecastAssetGroup(
                            symbol = extra.symbol,
                            assetClass = extra.assetClass,
                            primaryRow = extra,
                            vestingRows = emptyList()
                        )
                    )
                }
            }
        }

        return groups.sortedByDescending { it.totalProjectedDisplay }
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

    private fun findFxOnOrBefore(sorted: List<DailyFxRecord>, epochDay: Long): Double? {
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
        return if (matchIndex >= 0) sorted[matchIndex].rateFromUsd else null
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
