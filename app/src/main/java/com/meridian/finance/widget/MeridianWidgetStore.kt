package com.meridian.finance.widget

import android.content.Context
import androidx.glance.appwidget.updateAll
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.ui.util.Formatters

data class WidgetPortfolioSnapshot(
    val totalLabel: String,
    val dayChangeLabel: String,
    val dayChangePositive: Boolean,
    val currencyCode: String,
    val isMasked: Boolean,
    val maskReason: String
)

/**
 * Lightweight, privacy-first snapshot store for the Material 3 Home Screen Widget.
 *
 * Privacy guarantee: whenever Vault Encryption OR Hide Balances is enabled, plaintext portfolio
 * totals are NEVER written to widget storage — masked placeholders (`••••••`) are stored instead.
 */
object MeridianWidgetStore {

    private const val PREFS_NAME = "meridian_widget_snapshot"
    private const val KEY_TOTAL = "total_label"
    private const val KEY_DAY_CHANGE = "day_change_label"
    private const val KEY_DAY_POSITIVE = "day_change_positive"
    private const val KEY_CURRENCY = "currency_code"
    private const val KEY_MASKED = "is_masked"
    private const val KEY_MASK_REASON = "mask_reason"

    suspend fun saveAndRefresh(
        context: Context,
        totalValueDisplay: Double,
        dailyChangeDisplay: Double,
        dailyChangePercent: Double,
        currency: CurrencyCode,
        encryptionEnabled: Boolean,
        hideBalances: Boolean,
        hasHoldings: Boolean
    ) {
        val mustMask = encryptionEnabled || hideBalances
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (mustMask) {
            editor.putString(KEY_TOTAL, "••••••")
            editor.putString(KEY_DAY_CHANGE, "••••")
            editor.putBoolean(KEY_DAY_POSITIVE, true)
            editor.putString(KEY_CURRENCY, currency.code)
            editor.putBoolean(KEY_MASKED, true)
            editor.putString(
                KEY_MASK_REASON,
                if (encryptionEnabled) "Vault Protected" else "Balances Hidden"
            )
        } else if (!hasHoldings) {
            editor.putString(KEY_TOTAL, Formatters.formatCurrency(0.0, currency, hidden = false))
            editor.putString(KEY_DAY_CHANGE, "Add assets in Meridian")
            editor.putBoolean(KEY_DAY_POSITIVE, true)
            editor.putString(KEY_CURRENCY, currency.code)
            editor.putBoolean(KEY_MASKED, false)
            editor.putString(KEY_MASK_REASON, "")
        } else {
            val totalText = Formatters.formatCurrency(totalValueDisplay, currency, hidden = false)
            val deltaText = "${Formatters.formatCurrency(dailyChangeDisplay, currency, hidden = false, signed = true)} (${
                Formatters.formatPercent(dailyChangePercent)
            })"
            editor.putString(KEY_TOTAL, totalText)
            editor.putString(KEY_DAY_CHANGE, deltaText)
            editor.putBoolean(KEY_DAY_POSITIVE, dailyChangeDisplay >= 0.0)
            editor.putString(KEY_CURRENCY, currency.code)
            editor.putBoolean(KEY_MASKED, false)
            editor.putString(KEY_MASK_REASON, "")
        }
        editor.apply()
        runCatching {
            MeridianPortfolioWidget().updateAll(context.applicationContext)
        }
    }

    fun read(context: Context): WidgetPortfolioSnapshot {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WidgetPortfolioSnapshot(
            totalLabel = prefs.getString(KEY_TOTAL, "••••••") ?: "••••••",
            dayChangeLabel = prefs.getString(KEY_DAY_CHANGE, "Tap to open Meridian") ?: "Tap to open Meridian",
            dayChangePositive = prefs.getBoolean(KEY_DAY_POSITIVE, true),
            currencyCode = prefs.getString(KEY_CURRENCY, "USD") ?: "USD",
            isMasked = prefs.getBoolean(KEY_MASKED, false),
            maskReason = prefs.getString(KEY_MASK_REASON, "") ?: ""
        )
    }
}
