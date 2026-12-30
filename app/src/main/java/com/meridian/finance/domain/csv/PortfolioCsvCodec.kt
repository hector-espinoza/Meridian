package com.meridian.finance.domain.csv

import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.PropertyCountry
import java.util.Locale

data class CsvImportResult(
    val holdings: List<AssetHolding>,
    val skippedRows: Int,
    val warnings: List<String>
)

/**
 * Pure, zero-credential CSV exporter/importer for Meridian holdings.
 * Exports strictly non-sensitive portfolio fields (never credentials, bank info, or keys).
 */
object PortfolioCsvCodec {

    const val MAX_CSV_BYTES = 2 * 1024 * 1024 // 2 MB safety guard

    private val HEADER = listOf(
        "symbol",
        "name",
        "asset_class",
        "quantity",
        "unit_price_usd",
        "cost_basis_usd",
        "annual_rate_pct",
        "include_in_dashboard",
        "include_in_forecast",
        "is_vesting",
        "vesting_epoch_day",
        "tax_withholding_pct"
    )

    fun exportCsv(holdings: List<AssetHolding>): String {
        val sb = StringBuilder()
        sb.append(HEADER.joinToString(",")).append("\n")
        for (h in holdings) {
            val unitPrice = when {
                h.isRealEstate -> h.propertyMarketValueUsd
                h.isRetirement401k -> h.gross401kBalanceUsd
                h.manualUnitPriceUsd > 0.0 -> h.manualUnitPriceUsd
                else -> h.lastClosePriceUsd
            }
            val row = listOf(
                escapeCsv(h.symbol),
                escapeCsv(h.name),
                escapeCsv(h.assetClass.name),
                formatNum(h.quantity),
                formatNum(unitPrice),
                formatNum(h.averageCostUsd),
                formatNum(h.projectedAnnualRate * 100.0),
                h.includeInDashboard.toString(),
                h.includeInForecast.toString(),
                h.isUnvestedEquity.toString(),
                h.vestingEpochDay?.toString() ?: "",
                formatNum(h.taxWithholdingPercent * 100.0)
            )
            sb.append(row.joinToString(",")).append("\n")
        }
        return sb.toString()
    }

    fun importCsv(
        rawCsv: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): CsvImportResult {
        val bytes = rawCsv.toByteArray(Charsets.UTF_8)
        require(bytes.isNotEmpty() && bytes.size <= MAX_CSV_BYTES) {
            "CSV file is empty or exceeds the 2 MB safety limit"
        }

        val lines = rawCsv
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (lines.isEmpty()) {
            return CsvImportResult(emptyList(), 0, listOf("CSV file is empty"))
        }

        val firstCols = parseCsvLine(lines.first()).map { it.trim().lowercase(Locale.US) }
        val hasHeader = firstCols.any {
            it == "symbol" || it == "ticker" || it == "quantity" || it == "shares" || it == "asset_class"
        }

        val colMap: Map<String, Int> = if (hasHeader) {
            firstCols.withIndex().associate { it.value to it.index }
        } else {
            mapOf(
                "symbol" to 0,
                "name" to 1,
                "asset_class" to 2,
                "quantity" to 3,
                "unit_price_usd" to 4,
                "cost_basis_usd" to 5,
                "annual_rate_pct" to 6
            )
        }

        val dataLines = if (hasHeader) lines.drop(1) else lines
        val holdings = mutableListOf<AssetHolding>()
        val warnings = mutableListOf<String>()
        var skipped = 0

        dataLines.forEachIndexed { idx, line ->
            val cols = parseCsvLine(line)
            val symbol = findColumn(cols, colMap, "symbol", "ticker")?.trim()?.uppercase(Locale.US) ?: ""
            val qty = findColumn(cols, colMap, "quantity", "shares", "qty", "units")
                ?.replace(",", "")
                ?.toDoubleOrNull()

            if (symbol.isBlank() || qty == null || qty <= 0.0 || !qty.isFinite()) {
                skipped++
                if (warnings.size < 5) {
                    warnings.add("Row ${idx + 1}: skipped (missing valid symbol or quantity)")
                }
                return@forEachIndexed
            }

            val rawClass = findColumn(cols, colMap, "asset_class", "class", "type", "category")
            val assetClass = parseAssetClass(rawClass, symbol)
            val name = findColumn(cols, colMap, "name", "description", "title")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: symbol

            val unitPrice = findColumn(cols, colMap, "unit_price_usd", "price_usd", "price", "value_usd")
                ?.replace("$", "")
                ?.replace(",", "")
                ?.toDoubleOrNull()
                ?.coerceAtLeast(0.0)
                ?: if (!assetClass.isMarketTracked) 1.0 else 0.0

            val costBasis = findColumn(cols, colMap, "cost_basis_usd", "avg_cost_usd", "average_cost", "cost_basis")
                ?.replace("$", "")
                ?.replace(",", "")
                ?.toDoubleOrNull()
                ?.coerceAtLeast(0.0)
                ?: 0.0

            val ratePct = findColumn(cols, colMap, "annual_rate_pct", "expected_rate_pct", "cagr_pct", "apy_pct")
                ?.replace("%", "")
                ?.trim()
                ?.toDoubleOrNull()
            val annualRate = if (ratePct != null && ratePct.isFinite()) {
                (ratePct / 100.0).coerceIn(-0.50, 1.0)
            } else {
                assetClass.defaultAnnualRate
            }

            val includeDash = findColumn(cols, colMap, "include_in_dashboard")
                ?.let { parseBool(it, defaultValue = true) } ?: true
            val includeFc = findColumn(cols, colMap, "include_in_forecast")
                ?.let { parseBool(it, defaultValue = true) } ?: true
            val isVesting = assetClass == AssetClass.STOCK_ETF &&
                (findColumn(cols, colMap, "is_vesting")?.let { parseBool(it, defaultValue = false) } ?: false)
            val vestingEpochDay = if (isVesting) {
                findColumn(cols, colMap, "vesting_epoch_day")?.toLongOrNull()
            } else {
                null
            }
            val taxPct = findColumn(cols, colMap, "tax_withholding_pct")
                ?.replace("%", "")
                ?.toDoubleOrNull()
                ?.let { (it / 100.0).coerceIn(0.0, 0.90) }
                ?: 0.35

            holdings.add(
                AssetHolding(
                    id = 0L,
                    symbol = symbol,
                    name = name,
                    assetClass = assetClass,
                    quantity = if (assetClass == AssetClass.REAL_ESTATE || assetClass == AssetClass.RETIREMENT_401K) {
                        qty.coerceAtLeast(1.0)
                    } else {
                        qty
                    },
                    projectedAnnualRate = annualRate,
                    rateSource = "Imported via CSV",
                    manualUnitPriceUsd = unitPrice,
                    lastClosePriceUsd = unitPrice,
                    lastCloseEpochDay = 0L,
                    createdAtEpochMs = nowEpochMs + idx,
                    isVesting = isVesting,
                    vestingEpochDay = vestingEpochDay,
                    taxWithholdingPercent = taxPct,
                    propertyCountry = PropertyCountry.US,
                    includeInDashboard = includeDash,
                    includeInForecast = includeFc,
                    averageCostUsd = costBasis
                )
            )
        }

        return CsvImportResult(
            holdings = holdings,
            skippedRows = skipped,
            warnings = warnings
        )
    }

    private fun findColumn(cols: List<String>, colMap: Map<String, Int>, vararg keys: String): String? {
        for (key in keys) {
            val idx = colMap[key] ?: continue
            if (idx in cols.indices) {
                val value = cols[idx].trim()
                if (value.isNotEmpty()) return value
            }
        }
        return null
    }

    private fun parseBool(raw: String, defaultValue: Boolean): Boolean =
        when (raw.trim().lowercase(Locale.US)) {
            "true", "1", "yes", "y" -> true
            "false", "0", "no", "n" -> false
            else -> defaultValue
        }

    private fun parseAssetClass(raw: String?, symbol: String): AssetClass {
        val cleaned = raw?.trim()?.uppercase(Locale.US) ?: ""
        AssetClass.entries.firstOrNull { it.name == cleaned }?.let { return it }
        return when {
            cleaned.contains("CRYPTO") || symbol.endsWith("-USD") -> AssetClass.CRYPTO
            cleaned.contains("CASH") || cleaned.contains("HYSA") -> AssetClass.CASH_HYSA
            cleaned.contains("BOND") || cleaned.contains("FIXED") || cleaned.contains("TBILL") -> AssetClass.BOND_CUSTOM
            cleaned.contains("REAL") || cleaned.contains("ESTATE") || cleaned.contains("PROPERTY") -> AssetClass.REAL_ESTATE
            cleaned.contains("401") || cleaned.contains("RETIRE") -> AssetClass.RETIREMENT_401K
            else -> AssetClass.STOCK_ETF
        }
    }

    private fun escapeCsv(value: String): String {
        // Prevent CSV formula injection when opened in external spreadsheet tools
        val safe = if (value.isNotEmpty() && value[0] in charArrayOf('=', '+', '-', '@')) {
            "'$value"
        } else {
            value
        }
        return if (safe.contains(',') || safe.contains('"') || safe.contains('\n')) {
            "\"${safe.replace("\"", "\"\"")}\""
        } else {
            safe
        }
    }

    private fun formatNum(value: Double): String {
        if (!value.isFinite()) return "0"
        return if (value % 1.0 == 0.0) {
            String.format(Locale.US, "%.0f", value)
        } else {
            String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
        }
    }

    internal fun parseCsvLine(line: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == ',' && !inQuotes -> {
                    out.add(cur.toString())
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
            i++
        }
        out.add(cur.toString())
        return out
    }
}
