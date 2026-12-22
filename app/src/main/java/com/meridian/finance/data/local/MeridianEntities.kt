package com.meridian.finance.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.DailyCloseRecord

/**
 * Stores non-sensitive portfolio asset metadata only: ticker/symbol, asset class, quantity,
 * expected annual growth rate, and last closed market price.
 * Never stores credentials, account numbers, bank links, or personally identifiable information.
 */
@Entity(
    tableName = "assets",
    indices = [Index(value = ["symbol"])]
)
data class AssetEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val symbol: String,
    val name: String,
    val assetClassName: String,
    val quantity: Double,
    val projectedAnnualRate: Double,
    val rateSource: String,
    val manualUnitPriceUsd: Double,
    val lastClosePriceUsd: Double,
    val lastCloseEpochDay: Long,
    val createdAtEpochMs: Long,
    val isVesting: Boolean = false,
    val vestingEpochDay: Long? = null,
    val taxWithholdingPercent: Double = 0.35
) {
    fun toDomain(): AssetHolding = AssetHolding(
        id = id,
        symbol = symbol,
        name = name,
        assetClass = AssetClass.entries.firstOrNull { it.name == assetClassName } ?: AssetClass.STOCK_ETF,
        quantity = quantity,
        projectedAnnualRate = projectedAnnualRate,
        rateSource = rateSource,
        manualUnitPriceUsd = manualUnitPriceUsd,
        lastClosePriceUsd = lastClosePriceUsd,
        lastCloseEpochDay = lastCloseEpochDay,
        createdAtEpochMs = createdAtEpochMs,
        isVesting = isVesting,
        vestingEpochDay = vestingEpochDay,
        taxWithholdingPercent = taxWithholdingPercent
    )

    companion object {
        fun fromDomain(holding: AssetHolding): AssetEntity {
            val isEquityVesting = holding.assetClass == AssetClass.STOCK_ETF && holding.isVesting
            return AssetEntity(
                id = holding.id,
                symbol = holding.symbol.trim().uppercase(),
                name = holding.name.trim(),
                assetClassName = holding.assetClass.name,
                quantity = holding.quantity,
                projectedAnnualRate = holding.projectedAnnualRate,
                rateSource = holding.rateSource,
                manualUnitPriceUsd = holding.manualUnitPriceUsd,
                lastClosePriceUsd = holding.lastClosePriceUsd,
                lastCloseEpochDay = holding.lastCloseEpochDay,
                createdAtEpochMs = holding.createdAtEpochMs,
                isVesting = isEquityVesting,
                vestingEpochDay = if (isEquityVesting) holding.vestingEpochDay else null,
                taxWithholdingPercent = holding.taxWithholdingPercent.coerceIn(0.0, 0.90)
            )
        }
    }
}

/**
 * Stores strictly closed-market end-of-day (EOD) prices updated once daily after market close.
 * Ephemeral live/intraday quotes are never written to this table.
 */
@Entity(
    tableName = "daily_market_snapshots",
    primaryKeys = ["symbol", "epochDay"]
)
data class DailyMarketSnapshotEntity(
    val symbol: String,
    val epochDay: Long,
    val closePriceUsd: Double
) {
    fun toDomain(): DailyCloseRecord = DailyCloseRecord(
        symbol = symbol,
        epochDay = epochDay,
        closePriceUsd = closePriceUsd
    )
}
