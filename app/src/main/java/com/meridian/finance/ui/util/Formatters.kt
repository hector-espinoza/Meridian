package com.meridian.finance.ui.util

import com.meridian.finance.domain.model.CurrencyCode
import java.text.DecimalFormat
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

object Formatters {

    private val syncTimeFormatter = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)

    fun formatCurrency(
        amount: Double,
        currency: CurrencyCode,
        hidden: Boolean = false,
        signed: Boolean = false
    ): String {
        if (hidden) return "${currency.symbol}••••••"
        val sign = when {
            signed && amount > 0.004 -> "+"
            amount < -0.004 -> "-"
            else -> ""
        }
        val absVal = abs(amount)
        val nf = NumberFormat.getNumberInstance(Locale.US).apply {
            minimumFractionDigits = currency.fractionDigits
            maximumFractionDigits = currency.fractionDigits
        }
        return "$sign${currency.symbol}${nf.format(absVal)}"
    }

    fun formatWholeCurrency(
        amount: Double,
        currency: CurrencyCode,
        hidden: Boolean = false,
        signed: Boolean = false
    ): String {
        if (hidden) return "${currency.symbol}••••••"
        val sign = when {
            signed && amount > 0.4 -> "+"
            amount < -0.4 -> "-"
            else -> ""
        }
        val absVal = abs(amount)
        if (absVal >= 1_000_000_000.0) {
            return "$sign${currency.symbol}${String.format(Locale.US, "%.2fB", absVal / 1_000_000_000.0)}"
        }
        val nf = NumberFormat.getNumberInstance(Locale.US).apply {
            minimumFractionDigits = 0
            maximumFractionDigits = 0
        }
        return "$sign${currency.symbol}${nf.format(absVal)}"
    }

    fun formatCompactCurrency(
        amount: Double,
        currency: CurrencyCode,
        hidden: Boolean = false
    ): String {
        if (hidden) return "${currency.symbol}••••"
        val sign = if (amount < 0) "-" else ""
        val absVal = abs(amount)
        return when {
            absVal >= 1_000_000_000.0 ->
                "$sign${currency.symbol}${String.format(Locale.US, "%.2fB", absVal / 1_000_000_000.0)}"
            absVal >= 1_000_000.0 ->
                "$sign${currency.symbol}${String.format(Locale.US, "%.2fM", absVal / 1_000_000.0)}"
            absVal >= 100_000.0 ->
                "$sign${currency.symbol}${String.format(Locale.US, "%.1fK", absVal / 1_000.0)}"
            else -> formatCurrency(amount, currency, hidden = false)
        }
    }

    fun formatPercent(percent: Double, signed: Boolean = true): String {
        val sign = if (signed && percent > 0.005) "+" else ""
        return "$sign${String.format(Locale.US, "%.2f", percent)}%"
    }

    fun formatAnnualRate(decimalRate: Double): String {
        return "${String.format(Locale.US, "%.1f", decimalRate * 100.0)}%"
    }

    fun formatQuantity(quantity: Double): String {
        return when {
            abs(quantity - quantity.toLong()) < 1e-6 ->
                NumberFormat.getIntegerInstance(Locale.US).format(quantity.toLong())
            abs(quantity) < 1.0 -> DecimalFormat("#.######").format(quantity)
            abs(quantity) < 100.0 -> DecimalFormat("#,##0.####").format(quantity)
            else -> DecimalFormat("#,##0.##").format(quantity)
        }
    }

    fun formatSyncTimestamp(epochMs: Long): String {
        if (epochMs <= 0L) return "Pending first close"
        val zdt = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
        return zdt.format(syncTimeFormatter)
    }
}
