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
import com.meridian.finance.domain.model.NotificationPreferences
import com.meridian.finance.notifications.NotificationEvaluator
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * Periodic background worker (every 2 hours while connected) for intraday big-mover trend alerts
 * and live FX rate target alerts.
 *
 * Strictly obeys Quiet Hours, daily per-alert deduplication, and Option A Vault Privacy (when
 * SQLCipher is locked, checks ONLY public ticker symbols + public FX rate, never touching the DB).
 */
class MarketTrendAlertWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? MeridianApplication ?: return Result.failure()
        val prefs = app.preferencesRepository.preferences.first()
        val notif = prefs.notifications
        if (!notif.enabled || (!notif.trendAlertsEnabled && !notif.fxAlertEnabled)) {
            return Result.success()
        }
        if (NotificationEvaluator.isWithinQuietHours(LocalTime.now(), notif)) {
            return Result.success()
        }

        val vaultConfig = app.vaultMetadataStore.getConfigOnce()
        val isVaultLocked = vaultConfig.encryptionEnabled && app.vaultSessionManager.activeDatabase.value == null
        val today = LocalDate.now(MarketCloseSyncWorker.MARKET_ZONE)

        if (isVaultLocked) {
            return runCatching {
                MarketCloseSyncWorker.evaluateAndDispatchLockedVaultAlerts(
                    app = app,
                    isEodWindow = false,
                    today = today
                )
                Result.success()
            }.getOrElse {
                Result.success()
            }
        }

        return runCatching {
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
                isEodWindow = false,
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
            Result.success()
        }.getOrElse {
            Result.success()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "meridian_periodic_trend_fx_alerts"

        fun scheduleOrCancel(context: Context, prefs: NotificationPreferences) {
            val workManager = WorkManager.getInstance(context)
            val shouldRun = prefs.enabled && (prefs.trendAlertsEnabled || prefs.fxAlertEnabled)
            if (!shouldRun) {
                workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<MarketTrendAlertWorker>(2, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            workManager.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
