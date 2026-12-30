package com.meridian.finance.domain.model

enum class AssetClass(
    val displayName: String,
    val shortLabel: String,
    val isMarketTracked: Boolean,
    val defaultAnnualRate: Double
) {
    STOCK_ETF(
        displayName = "Stocks & ETFs",
        shortLabel = "Equity",
        isMarketTracked = true,
        defaultAnnualRate = 0.095
    ),
    CRYPTO(
        displayName = "Crypto",
        shortLabel = "Crypto",
        isMarketTracked = true,
        defaultAnnualRate = 0.14
    ),
    CASH_HYSA(
        displayName = "Cash & HYSA",
        shortLabel = "Cash",
        isMarketTracked = false,
        defaultAnnualRate = 0.042
    ),
    BOND_CUSTOM(
        displayName = "Bonds & Custom",
        shortLabel = "Fixed",
        isMarketTracked = false,
        defaultAnnualRate = 0.052
    ),
    REAL_ESTATE(
        displayName = "Real Estate",
        shortLabel = "Real Estate",
        isMarketTracked = false,
        defaultAnnualRate = 0.045
    ),
    RETIREMENT_401K(
        displayName = "401(k) Retirement",
        shortLabel = "401(k)",
        isMarketTracked = false,
        defaultAnnualRate = 0.085
    )
}

enum class PropertyCountry(
    val code: String,
    val displayName: String,
    val shortLabel: String,
    val defaultAppreciationRate: Double,
    val defaultMortgageApr: Double,
    val appreciationSource: String,
    val stabilizationCapMultiple: Double,
    val stabilizationSummary: String
) {
    US(
        code = "US",
        displayName = "United States",
        shortLabel = "US",
        defaultAppreciationRate = 0.045,
        defaultMortgageApr = 0.065,
        appreciationSource = "US historical residential avg (FHFA / Case-Shiller)",
        stabilizationCapMultiple = 2.25,
        stabilizationSummary = "Affordability & aging cap (~2.25x ceiling)"
    ),
    MX(
        code = "MX",
        displayName = "Mexico",
        shortLabel = "MX",
        defaultAppreciationRate = 0.065,
        defaultMortgageApr = 0.105,
        appreciationSource = "Mexico residential index avg (SHF)",
        stabilizationCapMultiple = 2.75,
        stabilizationSummary = "Affordability & aging cap (~2.75x ceiling)"
    );

    companion object {
        fun fromCode(code: String?): PropertyCountry =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: US
    }
}

enum class TimeRange(
    val label: String,
    val isEphemeralLive: Boolean,
    val approxDays: Long?
) {
    LIVE("Live", isEphemeralLive = true, approxDays = 1L),
    D1("1D", isEphemeralLive = true, approxDays = 1L),
    D5("5D", isEphemeralLive = false, approxDays = 5L),
    M1("1M", isEphemeralLive = false, approxDays = 30L),
    M3("3M", isEphemeralLive = false, approxDays = 90L),
    M6("6M", isEphemeralLive = false, approxDays = 180L),
    YTD("YTD", isEphemeralLive = false, approxDays = null),
    Y1("1Y", isEphemeralLive = false, approxDays = 365L),
    Y5("5Y", isEphemeralLive = false, approxDays = 365L * 5L),
    MAX("MAX", isEphemeralLive = false, approxDays = null)
}

enum class ForecastHorizon(val label: String, val years: Int) {
    Y1("1Y", 1),
    Y2("2Y", 2),
    Y3("3Y", 3),
    Y4("4Y", 4),
    Y5("5Y", 5),
    Y10("10Y", 10),
    Y20("20Y", 20),
    Y30("30Y", 30)
}

enum class ThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System")
}

enum class AccentPalette(val label: String, val subtitle: String) {
    OBSIDIAN_EMERALD("Obsidian Emerald", "Deep slate with crisp emerald"),
    NORDIC_SAPPHIRE("Nordic Sapphire", "Cool midnight with cobalt blue"),
    WARM_AMBER("Warm Amber", "Graphite with refined gold"),
    MONOCHROME_SLATE("Monochrome", "High-contrast minimalist ink"),
    DYNAMIC_YOU("Material You", "Adapts to device wallpaper")
}

enum class CurrencyCode(
    val code: String,
    val symbol: String,
    val displayName: String,
    val fallbackRateFromUsd: Double,
    val fractionDigits: Int = 2
) {
    USD("USD", "$", "US Dollar", 1.0),
    MXN("MXN", "MX$", "Mexican Peso", 20.0964),
    EUR("EUR", "€", "Euro", 0.9361),
    GBP("GBP", "£", "British Pound", 0.7823),
    CAD("CAD", "CA$", "Canadian Dollar", 1.4416),
    AUD("AUD", "A$", "Australian Dollar", 1.5470),
    JPY("JPY", "¥", "Japanese Yen", 161.65, fractionDigits = 0),
    CHF("CHF", "CHF ", "Swiss Franc", 0.8684),
    INR("INR", "₹", "Indian Rupee", 92.59),
    BRL("BRL", "R$", "Brazilian Real", 5.6767);

    companion object {
        val conversionTargets: List<CurrencyCode> = entries.filter { it != USD }
    }
}

data class CryptoHalvingConfig(
    val enabled: Boolean = true,
    val startYear: Int = 2024,
    val startMonth: Int = 4,
    val bullPeakMultiplier: Double = 3.0,
    val peakHoldYears: Double = 1.0,
    val drawdownPercent: Double = 0.50,
    val floorHoldYears: Double = 3.0
) {
    val cycleLengthYears: Double
        get() = (peakHoldYears + floorHoldYears).coerceAtLeast(1.0)

    val netCycleMultiplier: Double
        get() = (bullPeakMultiplier * (1.0 - drawdownPercent.coerceIn(0.05, 0.95))).coerceAtLeast(0.1)
}

data class NotificationPreferences(
    val enabled: Boolean = false,
    val eodSummaryEnabled: Boolean = true,
    val eodMinMovePercent: Double = 0.0,
    val trendAlertsEnabled: Boolean = true,
    val singleAssetMoveThresholdPercent: Double = 5.0,
    val vestingRemindersEnabled: Boolean = true,
    val rebalanceDriftEnabled: Boolean = true,
    val rebalanceDriftThresholdPercent: Double = 5.0,
    val fxAlertEnabled: Boolean = false,
    val fxAlertAboveRate: Double = 0.0,
    val fxAlertBelowRate: Double = 0.0,
    val quietHoursEnabled: Boolean = true,
    val quietHoursStartHour: Int = 22,
    val quietHoursEndHour: Int = 7,
    val vaultPublicTickerAlertsEnabled: Boolean = true
)

data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val accentPalette: AccentPalette = AccentPalette.OBSIDIAN_EMERALD,
    val targetCurrency: CurrencyCode = CurrencyCode.MXN,
    val convertToTargetCurrency: Boolean = true,
    val hideBalances: Boolean = false,
    val liveAutoRefreshEnabled: Boolean = true,
    val liveRefreshSeconds: Int = 30,
    val sampleBannerDismissed: Boolean = false,
    val lastEodSyncEpochMs: Long = 0L,
    val lastEodSyncMarketDate: String = "",
    val equityMeanReversionEnabled: Boolean = true,
    val realEstateStabilizationEnabled: Boolean = true,
    val cryptoHalvingConfig: CryptoHalvingConfig = CryptoHalvingConfig(),
    val targetAllocationEnabled: Boolean = false,
    val targetAllocations: Map<AssetClass, Double> = DEFAULT_TARGET_ALLOCATIONS,
    val notifications: NotificationPreferences = NotificationPreferences()
) {
    val activeCurrency: CurrencyCode
        get() = if (convertToTargetCurrency) targetCurrency else CurrencyCode.USD

    companion object {
        val DEFAULT_TARGET_ALLOCATIONS: Map<AssetClass, Double> = mapOf(
            AssetClass.STOCK_ETF to 55.0,
            AssetClass.CRYPTO to 10.0,
            AssetClass.CASH_HYSA to 10.0,
            AssetClass.BOND_CUSTOM to 10.0,
            AssetClass.REAL_ESTATE to 5.0,
            AssetClass.RETIREMENT_401K to 10.0
        )
    }
}

/**
 * Ephemeral quote held strictly in memory. Never written to the local Room database.
 */
data class LiveQuote(
    val symbol: String,
    val priceUsd: Double,
    val previousCloseUsd: Double,
    val marketState: String,
    val fetchedAtEpochMs: Long
) {
    val dayChangeUsd: Double get() = priceUsd - previousCloseUsd
    val dayChangePercent: Double
        get() = if (previousCloseUsd > 0.0) ((priceUsd - previousCloseUsd) / previousCloseUsd) * 100.0 else 0.0
}

data class IntradayPoint(
    val timestampEpochMs: Long,
    val priceUsd: Double
)

data class ChartPoint(
    val timestampEpochMs: Long,
    val value: Double,
    val label: String,
    val lowBand: Double? = null,
    val highBand: Double? = null
)

data class AssetHolding(
    val id: Long = 0L,
    val symbol: String,
    val name: String,
    val assetClass: AssetClass,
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
    val propertyCountry: PropertyCountry = PropertyCountry.US,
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
    val isUnvestedEquity: Boolean
        get() = assetClass == AssetClass.STOCK_ETF && isVesting

    val isRealEstate: Boolean
        get() = assetClass == AssetClass.REAL_ESTATE

    val isRetirement401k: Boolean
        get() = assetClass == AssetClass.RETIREMENT_401K

    val effectiveQuantity: Double
        get() = if (isUnvestedEquity) {
            quantity * (1.0 - taxWithholdingPercent.coerceIn(0.0, 0.90))
        } else {
            quantity
        }

    val totalCostBasisUsd: Double
        get() = if (averageCostUsd <= 0.0) {
            0.0
        } else if (isRealEstate || isRetirement401k) {
            averageCostUsd * quantity.coerceAtLeast(1.0)
        } else {
            averageCostUsd * effectiveQuantity
        }

    val propertyMarketValueUsd: Double
        get() = if (isRealEstate) {
            val unitPrice = manualUnitPriceUsd.takeIf { it > 0.0 } ?: lastClosePriceUsd.coerceAtLeast(0.0)
            unitPrice * quantity.coerceAtLeast(1.0)
        } else {
            0.0
        }

    val effectiveMortgageBalanceUsd: Double
        get() = if (isRealEstate && isMortgaged) mortgageBalanceUsd.coerceAtLeast(0.0) else 0.0

    val currentEquityUsd: Double
        get() = if (isRealEstate) {
            (propertyMarketValueUsd - effectiveMortgageBalanceUsd).coerceAtLeast(0.0)
        } else {
            0.0
        }

    val effective401kPenaltyPercent: Double
        get() = if (isRetirement401k && apply401kEarlyWithdrawalPenalty) {
            earlyWithdrawalPenaltyPercent.coerceIn(0.0, 0.90)
        } else {
            0.0
        }

    val gross401kBalanceUsd: Double
        get() = if (isRetirement401k) {
            val unitPrice = manualUnitPriceUsd.takeIf { it > 0.0 } ?: lastClosePriceUsd.coerceAtLeast(0.0)
            unitPrice * quantity.coerceAtLeast(1.0)
        } else {
            0.0
        }

    /**
     * Effective 401(k) balance counted toward Total Assets and Forecast (gross balance minus any
     * configured early withdrawal penalty when enabled).
     */
    val retirementBalanceUsd: Double
        get() = (gross401kBalanceUsd * (1.0 - effective401kPenaltyPercent)).coerceAtLeast(0.0)

    val earlyWithdrawalPenaltyUsd: Double
        get() = (gross401kBalanceUsd - retirementBalanceUsd).coerceAtLeast(0.0)

    val totalMonthly401kContributionUsd: Double
        get() = if (isRetirement401k) {
            monthlyContributionUsd.coerceAtLeast(0.0) + employerMatchMonthlyUsd.coerceAtLeast(0.0)
        } else {
            0.0
        }
}

data class RealEstateLookupResult(
    val normalizedAddress: String,
    val suggestedName: String,
    val suggestedSymbol: String,
    val country: PropertyCountry,
    val postalCode: String?,
    val estimatedMarketValueUsd: Double?,
    val defaultAnnualAppreciationRate: Double,
    val valuationSource: String,
    val isPublicEstimateAvailable: Boolean,
    val note: String
)

data class DailyCloseRecord(
    val symbol: String,
    val epochDay: Long,
    val closePriceUsd: Double
)

data class DailyFxRecord(
    val currencyCode: String,
    val epochDay: Long,
    val rateFromUsd: Double
)

data class AssetValuation(
    val holding: AssetHolding,
    val unitPriceDisplay: Double,
    val totalValueDisplay: Double,
    val totalValueUsd: Double,
    val dayChangePercent: Double,
    val dayChangeDisplay: Double,
    val weightPercent: Double,
    val isLiveQuoted: Boolean,
    val effectiveQuantity: Double = holding.effectiveQuantity,
    val periodChangePercent: Double = dayChangePercent,
    val periodChangeDisplay: Double = dayChangeDisplay,
    val costBasisDisplay: Double = 0.0,
    val unrealizedGainDisplay: Double = 0.0,
    val unrealizedGainPercent: Double? = null
)

data class ClassAllocation(
    val assetClass: AssetClass,
    val valueDisplay: Double,
    val weightPercent: Double,
    val targetWeightPercent: Double? = null,
    val driftPercent: Double? = null
)

data class UpcomingVestEvent(
    val holdingId: Long,
    val symbol: String,
    val name: String,
    val vestingEpochDay: Long,
    val netShares: Double,
    val estimatedValueDisplay: Double,
    val taxWithholdingPercent: Double
)

data class PortfolioStats(
    val totalValueDisplay: Double,
    val periodChangeDisplay: Double,
    val periodChangePercent: Double,
    val dailyChangeDisplay: Double,
    val dailyChangePercent: Double,
    val weightedExpectedCagr: Double,
    val topPerformer: AssetValuation?,
    val laggard: AssetValuation?,
    val allocations: List<ClassAllocation>,
    val holdingCount: Int,
    val excludedDashboardCount: Int = 0,
    val topMover: AssetValuation? = topPerformer,
    val totalCostBasisDisplay: Double = 0.0,
    val totalUnrealizedGainDisplay: Double = 0.0,
    val totalUnrealizedGainPercent: Double? = null,
    val estimatedAnnualPassiveIncomeDisplay: Double = 0.0,
    val upcomingVests: List<UpcomingVestEvent> = emptyList(),
    val benchmarkReturnPercent: Double? = null
)

data class AssetLookupResult(
    val symbol: String,
    val name: String,
    val assetClass: AssetClass,
    val currentPriceUsd: Double,
    val projectedAnnualRate: Double,
    val rateSource: String,
    val isLiveQuery: Boolean
)

data class TickerSuggestion(
    val symbol: String,
    val name: String,
    val exchange: String,
    val assetClass: AssetClass
)

data class AssetForecastRow(
    val holdingId: Long,
    val symbol: String,
    val name: String,
    val assetClass: AssetClass,
    val currentValueDisplay: Double,
    val annualRate: Double,
    val projectedValueDisplay: Double,
    val projectedGainDisplay: Double,
    val projectedGainPercent: Double,
    val futureWeightPercent: Double,
    val isVesting: Boolean = false,
    val vestingEpochDay: Long? = null,
    val modelLabel: String = ""
)

data class ForecastSummary(
    val horizon: ForecastHorizon,
    val targetYear: Int,
    val currentTotalDisplay: Double,
    val projectedBaseDisplay: Double,
    val projectedConservativeDisplay: Double,
    val projectedOptimisticDisplay: Double,
    val totalProjectedGainDisplay: Double,
    val totalProjectedGainPercent: Double,
    val growthMultiple: Double,
    val weightedCagr: Double,
    val doublingYears: Double?,
    val estimatedAnnualYieldAtHorizonDisplay: Double,
    val monthlyContributionDisplay: Double,
    val series: List<ChartPoint>,
    val assetRows: List<AssetForecastRow>,
    val excludedForecastCount: Int = 0
)
