package com.meridian.finance.data.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.meridian.finance.MeridianApplication
import com.meridian.finance.domain.model.LiveQuote
import com.meridian.finance.notifications.NotificationEvaluator
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Runs once daily after US market close (16:20 America/New_York) to record official EOD closing
 * prices into the local Room database and evaluate on-device EOD notifications.
 *
 * **Option A Strict Vault Privacy:** When full SQLCipher vault encryption is enabled and the vault
 * is locked in the background, this worker NEVER touches SQLCipher or unwraps the DEK. Missed
 * trading days (even 30+ days) backfill automatically on next unlock, while optional public
 * ticker-only and FX notifications can still run safely without exposing quantities or balances.
 */
class MarketCloseSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? MeridianApplication ?: return Result.failure()
        val vaultConfig = app.vaultMetadataStore.getConfigOnce()
        val prefs = app.preferencesRepository.preferences.first()
        val isVaultLocked = vaultConfig.encryptionEnabled && app.vaultSessionManager.activeDatabase.value == null
        val today = LocalDate.now(MARKET_ZONE)
        val isWeekday = today.dayOfWeek != DayOfWeek.SATURDAY && today.dayOfWeek != DayOfWeek.SUNDAY

        if (isVaultLocked) {
            if (!prefs.notifications.enabled || !isWeekday) {
                return Result.success()
            }
            return runCatching {
                evaluateAndDispatchLockedVaultAlerts(
                    app = app,
                    isEodWindow = true,
                    today = today
                )
                Result.success()
            }.getOrElse {
                Result.success()
            }
        }

        return runCatching {
            val maturedMessages = app.portfolioRepository.processMaturedVestingEquity(today)
            app.portfolioRepository.syncClosedMarketEodSnapshots(forceFullHistory = false)
            if (prefs.notifications.enabled) {
                app.portfolioRepository.refreshLiveMarketData()
                val holdings = app.portfolioRepository.getHoldingsSnapshot()
                val eodHistory = app.portfolioRepository.eodSnapshotsBySymbol.first()
                val liveQuotes = app.liveMarketMemoryStore.liveQuotes.value
                val targetRate = app.liveMarketMemoryStore.fxRatesFromUsd.value[prefs.targetCurrency.code]
                    ?: prefs.targetCurrency.fallbackRateFromUsd

                val candidates = NotificationEvaluator.evaluateUnlockedPortfolioAlerts(
                    holdings = holdings,
                    eodHistoryBySymbol = eodHistory,
                    liveQuotes = liveQuotes,
                    preferences = prefs,
                    targetCurrencyRateFromUsd = targetRate,
                    isEodWindow = isWeekday,
                    maturedVestMessages = maturedMessages,
                    maskMonetaryAmounts = prefs.hideBalances || vaultConfig.encryptionEnabled,
                    today = today,
                    localTime = LocalTime.now()
                )
                val alreadySent = app.preferencesRepository.getSentAlertDedupKeysOnce()
                val fresh = NotificationEvaluator.filterNewAlerts(candidates, alreadySent)
                val dispatchedKeys = app.notificationManager.dispatch(fresh)
                if (dispatchedKeys.isNotEmpty()) {
                    app.preferencesRepository.recordSentAlertDedupKeys(
                        newKeys = dispatchedKeys.toSet(),
                        retainPrefixDate = today.toString()
                    )
                }
            }
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "meridian_daily_market_close_eod_sync"
        internal val MARKET_ZONE: ZoneId = ZoneId.of("America/New_York")
        private val TARGET_SYNC_TIME: LocalTime = LocalTime.of(16, 20)

        fun scheduleDailyAfterMarketClose(context: Context) {
            val initialDelayMinutes = computeInitialDelayMinutes()
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<MarketCloseSyncWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMinutes, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        internal fun computeInitialDelayMinutes(now: ZonedDateTime = ZonedDateTime.now(MARKET_ZONE)): Long {
            var nextRun = now.with(TARGET_SYNC_TIME)
            if (!nextRun.isAfter(now)) {
                nextRun = nextRun.plusDays(1)
            }
            return Duration.between(now, nextRun).toMinutes().coerceAtLeast(1L)
        }

        /**
         * Shared Option A locked-vault alert pipeline used by both EOD and periodic trend workers.
         * Reads ONLY public ticker symbols (never SQLCipher, balances, quantities, or cost basis).
         */
        internal suspend fun evaluateAndDispatchLockedVaultAlerts(
            app: MeridianApplication,
            isEodWindow: Boolean,
            today: LocalDate = LocalDate.now(MARKET_ZONE)
        ) = coroutineScope {
            val prefs = app.preferencesRepository.preferences.first()
            val notif = prefs.notifications
            if (!notif.enabled) return@coroutineScope
            if (NotificationEvaluator.isWithinQuietHours(LocalTime.now(), notif)) return@coroutineScope

            val watchlist = if (notif.vaultPublicTickerAlertsEnabled) {
                app.preferencesRepository.getPublicWatchlistTickersOnce()
            } else {
                emptySet()
            }

            val fxJob = async {
                if (notif.fxAlertEnabled) {
                    app.marketApiClient.fetchUsdFxRates()?.first?.get(prefs.targetCurrency.code)
                        ?: prefs.targetCurrency.fallbackRateFromUsd
                } else {
                    prefs.targetCurrency.fallbackRateFromUsd
                }
            }

            val quoteJobs = watchlist.map { symbol ->
                async {
                    val normalized = symbol.uppercase(Locale.US)
                    app.marketApiClient.fetchLiveQuoteAndIntraday(normalized)?.first?.let {
                        normalized to it
                    }
                }
            }

            val targetFx = fxJob.await()
            val publicQuotes: Map<String, LiveQuote> = quoteJobs.awaitAll().filterNotNull().toMap()

            val candidates = NotificationEvaluator.evaluateLockedVaultAlerts(
                publicQuotes = publicQuotes,
                preferences = prefs,
                targetCurrencyRateFromUsd = targetFx,
                isEodWindow = isEodWindow,
                today = today,
                localTime = LocalTime.now()
            )
            val alreadySent = app.preferencesRepository.getSentAlertDedupKeysOnce()
            val fresh = NotificationEvaluator.filterNewAlerts(candidates, alreadySent)
            val dispatchedKeys = app.notificationManager.dispatch(fresh)
            if (dispatchedKeys.isNotEmpty()) {
                app.preferencesRepository.recordSentAlertDedupKeys(
                    newKeys = dispatchedKeys.toSet(),
                    retainPrefixDate = today.toString()
                )
            }
        }
    }
}
