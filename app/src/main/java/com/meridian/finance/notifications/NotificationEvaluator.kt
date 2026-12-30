package com.meridian.finance.notifications

import com.meridian.finance.domain.calculator.PortfolioCalculator
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.LiveQuote
import com.meridian.finance.domain.model.NotificationPreferences
import com.meridian.finance.domain.model.TimeRange
import com.meridian.finance.domain.model.UserPreferences
import com.meridian.finance.ui.util.Formatters
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

enum class NotificationCategory(
    val channelId: String,
    val channelName: String,
    val channelDescription: String,
    val baseNotificationId: Int,
    val targetTab: String
) {
    EOD_SUMMARY(
        channelId = "meridian_eod_summary",
        channelName = "Daily EOD Market Summary",
        channelDescription = "End-of-day portfolio summary after US market close",
        baseNotificationId = 4100,
        targetTab = "dashboard"
    ),
    TREND_ALERTS(
        channelId = "meridian_trend_alerts",
        channelName = "Trend & Volatility Alerts",
        channelDescription = "Alerts for large single-asset swings and multi-day portfolio trends",
        baseNotificationId = 4200,
        targetTab = "dashboard"
    ),
    VESTING_MILESTONES(
        channelId = "meridian_vesting_milestones",
        channelName = "Equity Vesting Reminders",
        channelDescription = "Upcoming equity vesting heads-up and vest-day merge confirmations",
        baseNotificationId = 4300,
        targetTab = "profile"
    ),
    FX_REBALANCE(
        channelId = "meridian_fx_rebalance",
        channelName = "Rebalance & FX Alerts",
        channelDescription = "Target allocation drift and currency exchange rate target alerts",
        baseNotificationId = 4400,
        targetTab = "dashboard"
    )
}

data class PendingNotification(
    val id: Int,
    val dedupKey: String,
    val category: NotificationCategory,
    val title: String,
    val body: String,
    val targetTab: String = category.targetTab
)

/**
 * Pure, deterministic, zero-Android-dependency notification evaluation engine supporting all
 * 4 Meridian alert categories plus Option A strict vault privacy (ticker-only public alerts
 * while SQLCipher is locked in the background).
 */
object NotificationEvaluator {

    private val vestDateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.US)

    /**
     * Returns true when [localTime] falls inside the user's configured quiet hours window
     * (handles overnight wrap-around such as 22:00 -> 07:00).
     */
    fun isWithinQuietHours(localTime: LocalTime, prefs: NotificationPreferences): Boolean {
        if (!prefs.quietHoursEnabled) return false
        val start = prefs.quietHoursStartHour.coerceIn(0, 23)
        val end = prefs.quietHoursEndHour.coerceIn(0, 23)
        val hour = localTime.hour
        return if (start == end) {
            false
        } else if (start < end) {
            hour in start until end
        } else {
            hour >= start || hour < end
        }
    }

    /**
     * Filters out alerts whose `dedupKey` has already been dispatched today.
     */
    fun filterNewAlerts(
        candidates: List<PendingNotification>,
        alreadySentKeys: Set<String>
    ): List<PendingNotification> = candidates.filter { it.dedupKey !in alreadySentKeys }

    /**
     * Evaluates all 4 alert categories when the Room database is unlocked (Vault OFF or active session).
     * Automatically masks currency values whenever [maskMonetaryAmounts] (`hideBalances || vaultEncrypted`) is true.
     */
    fun evaluateUnlockedPortfolioAlerts(
        holdings: List<AssetHolding>,
        eodHistoryBySymbol: Map<String, List<DailyCloseRecord>>,
        liveQuotes: Map<String, LiveQuote>,
        preferences: UserPreferences,
        targetCurrencyRateFromUsd: Double,
        isEodWindow: Boolean,
        maturedVestMessages: List<String> = emptyList(),
        maskMonetaryAmounts: Boolean = preferences.hideBalances,
        today: LocalDate = LocalDate.now(),
        localTime: LocalTime = LocalTime.now(),
        now: Instant = Instant.now()
    ): List<PendingNotification> {
        val notif = preferences.notifications
        if (!notif.enabled) return emptyList()
        if (isWithinQuietHours(localTime, notif)) return emptyList()

        val dateKey = today.toString()
        val activeFx = if (preferences.convertToTargetCurrency) targetCurrencyRateFromUsd else 1.0
        val currency = preferences.activeCurrency
        val out = mutableListOf<PendingNotification>()

        val valuations = PortfolioCalculator.buildValuations(
            holdings = holdings,
            liveQuotes = liveQuotes,
            fxRateFromUsd = activeFx,
            filterForDashboard = true,
            eodHistoryBySymbol = eodHistoryBySymbol,
            range = TimeRange.D1,
            now = now
        )
        val stats = PortfolioCalculator.buildPortfolioStats(
            valuations = valuations,
            chartSeries = emptyList(),
            allHoldings = holdings,
            liveQuotes = liveQuotes,
            fxRateFromUsd = activeFx,
            targetAllocationEnabled = preferences.targetAllocationEnabled,
            targetAllocations = preferences.targetAllocations,
            today = today
        )

        // 1. Daily EOD Market Summary
        if (isEodWindow && notif.eodSummaryEnabled && valuations.isNotEmpty()) {
            val dailyPct = stats.dailyChangePercent
            if (abs(dailyPct) >= notif.eodMinMovePercent) {
                val pctStr = Formatters.formatPercent(dailyPct)
                val amountPart = if (maskMonetaryAmounts) {
                    ""
                } else {
                    " (${Formatters.formatCurrency(stats.dailyChangeDisplay, currency, hidden = false, signed = true)})"
                }
                val topPart = stats.topMover?.let {
                    " · Top: ${it.holding.symbol} ${Formatters.formatPercent(it.dayChangePercent)}"
                }.orEmpty()
                val lagPart = stats.laggard
                    ?.takeIf { it.holding.symbol != stats.topMover?.holding?.symbol }
                    ?.let { " · Lag: ${it.holding.symbol} ${Formatters.formatPercent(it.dayChangePercent)}" }
                    .orEmpty()

                out.add(
                    PendingNotification(
                        id = NotificationCategory.EOD_SUMMARY.baseNotificationId,
                        dedupKey = "$dateKey|EOD_SUMMARY",
                        category = NotificationCategory.EOD_SUMMARY,
                        title = "Market Close: $pctStr today$amountPart",
                        body = "EOD sync complete$topPart$lagPart"
                    )
                )
            }
        }

        // 2. Significant Trend & Volatility Alerts
        if (notif.trendAlertsEnabled && valuations.isNotEmpty()) {
            val threshold = notif.singleAssetMoveThresholdPercent.coerceAtLeast(1.0)
            val bigMovers = valuations
                .filter { it.holding.assetClass.isMarketTracked && abs(it.dayChangePercent) >= threshold }
                .sortedByDescending { abs(it.dayChangePercent) }

            if (bigMovers.isNotEmpty()) {
                val lead = bigMovers.first()
                val leadPct = Formatters.formatPercent(lead.dayChangePercent)
                val extra = if (bigMovers.size > 1) {
                    " (+${bigMovers.size - 1} more above ±${String.format(Locale.US, "%.0f", threshold)}%)"
                } else {
                    ""
                }
                val direction = if (lead.dayChangePercent >= 0.0) "surged" else "dropped"
                out.add(
                    PendingNotification(
                        id = NotificationCategory.TREND_ALERTS.baseNotificationId + 1,
                        dedupKey = "$dateKey|BIG_MOVE|${lead.holding.symbol}|${if (lead.dayChangePercent >= 0.0) "UP" else "DOWN"}",
                        category = NotificationCategory.TREND_ALERTS,
                        title = "Big Move: ${lead.holding.symbol} $leadPct",
                        body = "${lead.holding.name} $direction $leadPct today$extra."
                    )
                )
            }

            // Multi-day portfolio streak check at EOD (3 consecutive sessions up or down)
            if (isEodWindow) {
                val series5d = PortfolioCalculator.buildHistoricalSeries(
                    holdings = holdings,
                    eodHistoryBySymbol = eodHistoryBySymbol,
                    liveQuotes = liveQuotes,
                    intradayBySymbol = emptyMap(),
                    range = TimeRange.M1,
                    fxRateFromUsd = activeFx,
                    now = now,
                    filterForDashboard = true
                ).filter { it.label != "Now" }

                if (series5d.size >= 4) {
                    val last4 = series5d.takeLast(4).map { it.value }
                    val allDown = last4[1] < last4[0] && last4[2] < last4[1] && last4[3] < last4[2]
                    val allUp = last4[1] > last4[0] && last4[2] > last4[1] && last4[3] > last4[2]
                    val streakPct = if (last4[0] > 0.0) ((last4[3] - last4[0]) / last4[0]) * 100.0 else 0.0
                    if (allDown && streakPct <= -2.0) {
                        out.add(
                            PendingNotification(
                                id = NotificationCategory.TREND_ALERTS.baseNotificationId + 2,
                                dedupKey = "$dateKey|STREAK_DOWN",
                                category = NotificationCategory.TREND_ALERTS,
                                title = "3-Day Pullback (${Formatters.formatPercent(streakPct)})",
                                body = "Your tracked portfolio has closed lower for 3 consecutive trading sessions."
                            )
                        )
                    } else if (allUp && streakPct >= 3.0) {
                        out.add(
                            PendingNotification(
                                id = NotificationCategory.TREND_ALERTS.baseNotificationId + 3,
                                dedupKey = "$dateKey|STREAK_UP",
                                category = NotificationCategory.TREND_ALERTS,
                                title = "3-Day Rally (${Formatters.formatPercent(streakPct)})",
                                body = "Your tracked portfolio has closed higher for 3 consecutive trading sessions."
                            )
                        )
                    }
                }
            }
        }

        // 3. Equity Vesting Reminders (7-day heads-up + vest-day settlement)
        if (notif.vestingRemindersEnabled) {
            maturedVestMessages.firstOrNull()?.let { msg ->
                out.add(
                    PendingNotification(
                        id = NotificationCategory.VESTING_MILESTONES.baseNotificationId + 1,
                        dedupKey = "$dateKey|VEST_SETTLED",
                        category = NotificationCategory.VESTING_MILESTONES,
                        title = "Equity Vested & Merged",
                        body = msg
                    )
                )
            }

            val todayEpoch = today.toEpochDay()
            val soonVests = stats.upcomingVests.filter { (it.vestingEpochDay - todayEpoch) in 1L..7L }
            soonVests.firstOrNull()?.let { vest ->
                val daysLeft = (vest.vestingEpochDay - todayEpoch).toInt()
                val dateLabel = LocalDate.ofEpochDay(vest.vestingEpochDay).format(vestDateFmt)
                val valueSuffix = if (maskMonetaryAmounts) {
                    ""
                } else {
                    " (~${Formatters.formatCurrency(vest.estimatedValueDisplay, currency, hidden = false)})"
                }
                val moreNote = if (soonVests.size > 1) " (+${soonVests.size - 1} more)" else ""
                out.add(
                    PendingNotification(
                        id = NotificationCategory.VESTING_MILESTONES.baseNotificationId + 2,
                        dedupKey = "$dateKey|VEST_SOON|${vest.holdingId}",
                        category = NotificationCategory.VESTING_MILESTONES,
                        title = "${vest.symbol} vests in $daysLeft ${if (daysLeft == 1) "day" else "days"} ($dateLabel)",
                        body = "${Formatters.formatQuantity(vest.netShares)} net shares after ${(vest.taxWithholdingPercent * 100).toInt()}% tax$valueSuffix$moreNote."
                    )
                )
            }
        }

        // 4a. Target Allocation Drift Alerts (at EOD)
        if (isEodWindow && preferences.targetAllocationEnabled && notif.rebalanceDriftEnabled) {
            val driftLimit = notif.rebalanceDriftThresholdPercent.coerceAtLeast(1.0)
            val worstDrift = stats.allocations
                .filter { it.driftPercent != null && abs(it.driftPercent) >= driftLimit }
                .maxByOrNull { abs(it.driftPercent ?: 0.0) }
            if (worstDrift != null) {
                val drift = worstDrift.driftPercent ?: 0.0
                val overUnder = if (drift > 0.0) "over" else "under"
                val sign = if (drift > 0.0) "+" else ""
                out.add(
                    PendingNotification(
                        id = NotificationCategory.FX_REBALANCE.baseNotificationId + 1,
                        dedupKey = "$dateKey|DRIFT|${worstDrift.assetClass.name}",
                        category = NotificationCategory.FX_REBALANCE,
                        title = "Rebalance Drift: ${worstDrift.assetClass.shortLabel} ($sign${String.format(Locale.US, "%.1f%%", drift)})",
                        body = "${worstDrift.assetClass.displayName} is now ${String.format(Locale.US, "%.1f%%", worstDrift.weightPercent)} vs your ${String.format(Locale.US, "%.0f%%", worstDrift.targetWeightPercent ?: 0.0)} target ($overUnder)."
                    )
                )
            }
        }

        // 4b. FX Rate Target Alerts
        evaluateFxAlert(
            notif = notif,
            targetCurrency = preferences.targetCurrency,
            liveRateFromUsd = targetCurrencyRateFromUsd,
            dateKey = dateKey
        )?.let { out.add(it) }

        return out
    }

    /**
     * **Option A Strict Vault Privacy Evaluator** (runs when SQLCipher Vault is enabled & locked):
     * - Never touches SQLCipher, quantities, cost basis, or balances.
     * - Uses ONLY the optional public ticker-symbol watchlist (e.g. `["AAPL", "VOO", "BTC-USD"]`)
     *   and public FX rate to alert on notable public market moves without leaking any portfolio amounts.
     */
    fun evaluateLockedVaultAlerts(
        publicQuotes: Map<String, LiveQuote>,
        preferences: UserPreferences,
        targetCurrencyRateFromUsd: Double,
        isEodWindow: Boolean,
        today: LocalDate = LocalDate.now(),
        localTime: LocalTime = LocalTime.now()
    ): List<PendingNotification> {
        val notif = preferences.notifications
        if (!notif.enabled) return emptyList()
        if (isWithinQuietHours(localTime, notif)) return emptyList()

        val dateKey = today.toString()
        val out = mutableListOf<PendingNotification>()
        val quotesList = publicQuotes.values.toList()

        // 1. Option A EOD Close Prompt (zero balances/quantities exposed)
        if (isEodWindow && notif.eodSummaryEnabled) {
            if (notif.vaultPublicTickerAlertsEnabled && quotesList.isNotEmpty()) {
                val topMover = quotesList.maxByOrNull { abs(it.dayChangePercent) }
                val moverNote = topMover?.let {
                    "Top watchlist mover: ${it.symbol} ${Formatters.formatPercent(it.dayChangePercent)}. "
                }.orEmpty()
                out.add(
                    PendingNotification(
                        id = NotificationCategory.EOD_SUMMARY.baseNotificationId,
                        dedupKey = "$dateKey|VAULT_EOD_SUMMARY",
                        category = NotificationCategory.EOD_SUMMARY,
                        title = "US Market Closed · Unlock for EOD Sync",
                        body = "${moverNote}Unlock Meridian Vault to update your encrypted EOD totals."
                    )
                )
            } else {
                out.add(
                    PendingNotification(
                        id = NotificationCategory.EOD_SUMMARY.baseNotificationId,
                        dedupKey = "$dateKey|VAULT_EOD_GENERIC",
                        category = NotificationCategory.EOD_SUMMARY,
                        title = "US Market Closed",
                        body = "Unlock Meridian Vault to sync today's closed-market EOD prices."
                    )
                )
            }
        }

        // 2. Option A Public Ticker Swing Alerts (tickers + % only, zero holdings data)
        if (notif.trendAlertsEnabled && notif.vaultPublicTickerAlertsEnabled && quotesList.isNotEmpty()) {
            val threshold = notif.singleAssetMoveThresholdPercent.coerceAtLeast(1.0)
            val bigMovers = quotesList
                .filter { abs(it.dayChangePercent) >= threshold }
                .sortedByDescending { abs(it.dayChangePercent) }
            if (bigMovers.isNotEmpty()) {
                val lead = bigMovers.first()
                val pctStr = Formatters.formatPercent(lead.dayChangePercent)
                val extra = if (bigMovers.size > 1) " (+${bigMovers.size - 1} more)" else ""
                out.add(
                    PendingNotification(
                        id = NotificationCategory.TREND_ALERTS.baseNotificationId + 1,
                        dedupKey = "$dateKey|VAULT_BIG_MOVE|${lead.symbol}|${if (lead.dayChangePercent >= 0.0) "UP" else "DOWN"}",
                        category = NotificationCategory.TREND_ALERTS,
                        title = "Watchlist Move: ${lead.symbol} $pctStr",
                        body = "Public market quote moved $pctStr today$extra. Unlock Meridian Vault to see portfolio impact."
                    )
                )
            }
        }

        // 4b. Public FX Target Alert (always safe while locked — strictly public exchange rate)
        evaluateFxAlert(
            notif = notif,
            targetCurrency = preferences.targetCurrency,
            liveRateFromUsd = targetCurrencyRateFromUsd,
            dateKey = dateKey
        )?.let { out.add(it) }

        return out
    }

    private fun evaluateFxAlert(
        notif: NotificationPreferences,
        targetCurrency: CurrencyCode,
        liveRateFromUsd: Double,
        dateKey: String
    ): PendingNotification? {
        if (!notif.fxAlertEnabled || liveRateFromUsd <= 0.0 || targetCurrency == CurrencyCode.USD) {
            return null
        }
        val fmt = if (targetCurrency.fractionDigits == 0) "%.2f" else "%.4f"
        val rateText = String.format(Locale.US, fmt, liveRateFromUsd)

        if (notif.fxAlertAboveRate > 0.0 && liveRateFromUsd >= notif.fxAlertAboveRate) {
            val targetText = String.format(Locale.US, fmt, notif.fxAlertAboveRate)
            return PendingNotification(
                id = NotificationCategory.FX_REBALANCE.baseNotificationId + 2,
                dedupKey = "$dateKey|FX_ABOVE|${targetCurrency.code}",
                category = NotificationCategory.FX_REBALANCE,
                title = "FX Alert: USD/${targetCurrency.code} reached $rateText",
                body = "Live exchange rate crossed above your $targetText ${targetCurrency.code} target."
            )
        }

        if (notif.fxAlertBelowRate > 0.0 && liveRateFromUsd <= notif.fxAlertBelowRate) {
            val targetText = String.format(Locale.US, fmt, notif.fxAlertBelowRate)
            return PendingNotification(
                id = NotificationCategory.FX_REBALANCE.baseNotificationId + 3,
                dedupKey = "$dateKey|FX_BELOW|${targetCurrency.code}",
                category = NotificationCategory.FX_REBALANCE,
                title = "FX Alert: USD/${targetCurrency.code} dipped to $rateText",
                body = "Live exchange rate crossed below your $targetText ${targetCurrency.code} target."
            )
        }
        return null
    }
}
