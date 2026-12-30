package com.meridian.finance.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.DailyFxRecord
import com.meridian.finance.domain.model.PropertyCountry

/**
 * Stores non-sensitive portfolio asset metadata only: ticker/symbol, asset class, quantity,
 * expected annual growth rate, last closed market price, and optional property valuation/mortgage
 * parameters. Never stores credentials, account numbers, bank links, or PII.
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
    val taxWithholdingPercent: Double = 0.35,
    val propertyCountry: String = PropertyCountry.US.code,
    val propertyAddress: String = "",
    val isMortgaged: Boolean = false,
    val mortgageBalanceUsd: Double = 0.0,
    val mortgageMonthlyPaymentUsd: Double = 0.0,
    val mortgageAnnualInterestRate: Double = 0.065,
    val includeInDashboard: Boolean = true,
    val includeInForecast: Boolean = true,
    val monthlyContributionUsd: Double = 0.0,
    val employerMatchMonthlyUsd: Double = 0.0,
    val isRoth401k: Boolean = false,
    val apply401kEarlyWithdrawalPenalty: Boolean = false,
    val earlyWithdrawalPenaltyPercent: Double = 0.10,
    val averageCostUsd: Double = 0.0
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
        taxWithholdingPercent = taxWithholdingPercent,
        propertyCountry = PropertyCountry.fromCode(propertyCountry),
        propertyAddress = propertyAddress,
        isMortgaged = isMortgaged,
        mortgageBalanceUsd = mortgageBalanceUsd,
        mortgageMonthlyPaymentUsd = mortgageMonthlyPaymentUsd,
        mortgageAnnualInterestRate = mortgageAnnualInterestRate,
        includeInDashboard = includeInDashboard,
        includeInForecast = includeInForecast,
        monthlyContributionUsd = monthlyContributionUsd,
        employerMatchMonthlyUsd = employerMatchMonthlyUsd,
        isRoth401k = isRoth401k,
        apply401kEarlyWithdrawalPenalty = apply401kEarlyWithdrawalPenalty,
        earlyWithdrawalPenaltyPercent = earlyWithdrawalPenaltyPercent,
        averageCostUsd = averageCostUsd
    )

    companion object {
        fun fromDomain(holding: AssetHolding): AssetEntity {
            val isEquityVesting = holding.assetClass == AssetClass.STOCK_ETF && holding.isVesting
            val isRealEstate = holding.assetClass == AssetClass.REAL_ESTATE
            val is401k = holding.assetClass == AssetClass.RETIREMENT_401K
            val isMortgaged = isRealEstate && holding.isMortgaged
            return AssetEntity(
                id = holding.id,
                symbol = holding.symbol.trim().uppercase(),
                name = holding.name.trim(),
                assetClassName = holding.assetClass.name,
                quantity = if (isRealEstate || is401k) holding.quantity.coerceAtLeast(1.0) else holding.quantity,
                projectedAnnualRate = holding.projectedAnnualRate,
                rateSource = holding.rateSource,
                manualUnitPriceUsd = holding.manualUnitPriceUsd,
                lastClosePriceUsd = holding.lastClosePriceUsd,
                lastCloseEpochDay = holding.lastCloseEpochDay,
                createdAtEpochMs = holding.createdAtEpochMs,
                isVesting = isEquityVesting,
                vestingEpochDay = if (isEquityVesting) holding.vestingEpochDay else null,
                taxWithholdingPercent = holding.taxWithholdingPercent.coerceIn(0.0, 0.90),
                propertyCountry = if (isRealEstate) holding.propertyCountry.code else PropertyCountry.US.code,
                propertyAddress = if (isRealEstate) holding.propertyAddress.trim() else "",
                isMortgaged = isMortgaged,
                mortgageBalanceUsd = if (isMortgaged) holding.mortgageBalanceUsd.coerceAtLeast(0.0) else 0.0,
                mortgageMonthlyPaymentUsd = if (isMortgaged) holding.mortgageMonthlyPaymentUsd.coerceAtLeast(0.0) else 0.0,
                mortgageAnnualInterestRate = if (isMortgaged) {
                    holding.mortgageAnnualInterestRate.coerceIn(0.0, 0.35)
                } else {
                    holding.propertyCountry.defaultMortgageApr
                },
                includeInDashboard = holding.includeInDashboard,
                includeInForecast = holding.includeInForecast,
                monthlyContributionUsd = if (is401k) holding.monthlyContributionUsd.coerceAtLeast(0.0) else 0.0,
                employerMatchMonthlyUsd = if (is401k) holding.employerMatchMonthlyUsd.coerceAtLeast(0.0) else 0.0,
                isRoth401k = is401k && holding.isRoth401k,
                apply401kEarlyWithdrawalPenalty = is401k && holding.apply401kEarlyWithdrawalPenalty,
                earlyWithdrawalPenaltyPercent = if (is401k) holding.earlyWithdrawalPenaltyPercent.coerceIn(0.0, 0.90) else 0.10,
                averageCostUsd = holding.averageCostUsd.coerceAtLeast(0.0)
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

/**
 * Stores closed-market daily USD -> target currency exchange rates for accurate historical
 * multi-currency charting across 1Y/5Y/MAX ranges.
 */
@Entity(
    tableName = "daily_fx_snapshots",
    primaryKeys = ["currencyCode", "epochDay"]
)
data class DailyFxSnapshotEntity(
    val currencyCode: String,
    val epochDay: Long,
    val rateFromUsd: Double
) {
    fun toDomain(): DailyFxRecord = DailyFxRecord(
        currencyCode = currencyCode,
        epochDay = epochDay,
        rateFromUsd = rateFromUsd
    )
}
