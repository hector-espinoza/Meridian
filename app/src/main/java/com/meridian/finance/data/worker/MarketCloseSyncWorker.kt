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
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Runs once daily after US market close (16:20 America/New_York) to record official EOD closing
 * prices into the local Room database.
 *
 * When full vault encryption is enabled, the SQLCipher database requires user AuthN (PIN or
 * BiometricPrompt.CryptoObject) to unwrap the DEK — so background sync cleanly defers, and
 * full multi-day EOD catch-up runs automatically right after the user unlocks the vault.
 */
class MarketCloseSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? MeridianApplication ?: return Result.failure()
        val vaultConfig = app.vaultMetadataStore.getConfigOnce()
        if (vaultConfig.encryptionEnabled && app.vaultSessionManager.activeDatabase.value == null) {
            // Encrypted vault is locked: never attempt to bypass user-authenticated DEK.
            // Missed trading days (even 30+ days) backfill automatically on next unlock.
            return Result.success()
        }
        return runCatching {
            app.portfolioRepository.syncClosedMarketEodSnapshots(forceFullHistory = false)
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "meridian_daily_market_close_eod_sync"
        private val MARKET_ZONE: ZoneId = ZoneId.of("America/New_York")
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
    }
}
