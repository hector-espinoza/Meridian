package com.meridian.finance.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.meridian.finance.MainActivity
import com.meridian.finance.R

/**
 * Manages Meridian's 4 Android Notification Channels and posts privacy-hardened local notifications
 * (`VISIBILITY_PRIVATE` with a generic redacted lock-screen public version).
 */
class MeridianNotificationManager(private val context: Context) {

    companion object {
        const val EXTRA_OPEN_TAB = "com.meridian.finance.extra.OPEN_TAB"
    }

    fun ensureChannelsCreated() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        NotificationCategory.entries.forEach { category ->
            val importance = when (category) {
                NotificationCategory.TREND_ALERTS, NotificationCategory.VESTING_MILESTONES ->
                    NotificationManager.IMPORTANCE_DEFAULT
                NotificationCategory.EOD_SUMMARY, NotificationCategory.FX_REBALANCE ->
                    NotificationManager.IMPORTANCE_DEFAULT
            }
            val channel = NotificationChannel(
                category.channelId,
                category.channelName,
                importance
            ).apply {
                description = category.channelDescription
                lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun dispatch(alerts: List<PendingNotification>): List<String> {
        if (alerts.isEmpty() || !hasNotificationPermission()) return emptyList()
        ensureChannelsCreated()
        val manager = NotificationManagerCompat.from(context)
        val dispatchedKeys = mutableListOf<String>()

        for (alert in alerts) {
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_TAB, alert.targetTab)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                alert.id,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            // Redacted lock-screen version so no tickers or numbers ever appear while device is locked
            val publicNotification = NotificationCompat.Builder(context, alert.category.channelId)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Meridian")
                .setContentText("New financial alert · Unlock to view")
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .build()

            val notification = NotificationCompat.Builder(context, alert.category.channelId)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(alert.title)
                .setContentText(alert.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(alert.body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicNotification)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()

            val posted = try {
                manager.notify(alert.id, notification)
                true
            } catch (_: SecurityException) {
                false
            }
            if (posted) {
                dispatchedKeys.add(alert.dedupKey)
            }
        }
        return dispatchedKeys
    }

    fun sendTestNotification(isVaultEncrypted: Boolean): Boolean {
        val sample = PendingNotification(
            id = NotificationCategory.EOD_SUMMARY.baseNotificationId + 99,
            dedupKey = "TEST_${System.currentTimeMillis()}",
            category = NotificationCategory.EOD_SUMMARY,
            title = if (isVaultEncrypted) "Meridian Alert · Vault Privacy Active" else "Meridian Alerts Ready",
            body = if (isVaultEncrypted) {
                "Vault privacy active: public ticker & FX alerts run without exposing balances or quantities. Lock-screen details are redacted."
            } else {
                "EOD summaries, trend swings, vesting reminders, and rebalance/FX alerts are enabled with lock-screen privacy."
            }
        )
        return dispatch(listOf(sample)).isNotEmpty()
    }
}
