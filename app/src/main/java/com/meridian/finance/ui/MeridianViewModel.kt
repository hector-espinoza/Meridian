package com.meridian.finance.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.meridian.finance.data.local.PreferencesRepository
import com.meridian.finance.data.repository.EodSyncResult
import com.meridian.finance.data.repository.PortfolioRepository
import com.meridian.finance.data.worker.MarketTrendAlertWorker
import com.meridian.finance.domain.calculator.PortfolioCalculator
import com.meridian.finance.domain.csv.CsvImportResult
import com.meridian.finance.domain.csv.PortfolioCsvCodec
import com.meridian.finance.domain.model.AccentPalette
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.AssetLookupResult
import com.meridian.finance.domain.model.AssetValuation
import com.meridian.finance.domain.model.ChartPoint
import com.meridian.finance.domain.model.CryptoHalvingConfig
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.DailyFxRecord
import com.meridian.finance.domain.model.ForecastHorizon
import com.meridian.finance.domain.model.ForecastSummary
import com.meridian.finance.domain.model.NotificationPreferences
import com.meridian.finance.domain.model.PortfolioStats
import com.meridian.finance.domain.model.PropertyCountry
import com.meridian.finance.domain.model.RealEstateLookupResult
import com.meridian.finance.domain.model.ThemeMode
import com.meridian.finance.domain.model.TickerSuggestion
import com.meridian.finance.domain.model.TimeRange
import com.meridian.finance.domain.model.UserPreferences
import com.meridian.finance.notifications.MeridianNotificationManager
import com.meridian.finance.security.CipherInitResult
import com.meridian.finance.security.DeviceSecurityInspector
import com.meridian.finance.security.SecurityTelemetrySnapshot
import com.meridian.finance.security.UnlockOutcome
import com.meridian.finance.security.VaultSessionManager
import com.meridian.finance.security.VaultSessionState
import com.meridian.finance.widget.MeridianWidgetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import javax.crypto.Cipher

data class MeridianUiState(
    val preferences: UserPreferences = UserPreferences(),
    val holdings: List<AssetHolding> = emptyList(),
    val valuations: List<AssetValuation> = emptyList(),
    val selectedRange: TimeRange = TimeRange.M1,
    val selectedClassFilter: AssetClass? = null,
    val showBenchmarkOverlay: Boolean = false,
    val chartSeries: List<ChartPoint> = emptyList(),
    val benchmarkSeries: List<ChartPoint> = emptyList(),
    val portfolioStats: PortfolioStats = PortfolioStats(
        totalValueDisplay = 0.0,
        periodChangeDisplay = 0.0,
        periodChangePercent = 0.0,
        dailyChangeDisplay = 0.0,
        dailyChangePercent = 0.0,
        weightedExpectedCagr = 0.0,
        topPerformer = null,
        laggard = null,
        allocations = emptyList(),
        holdingCount = 0
    ),
    val forecastHorizon: ForecastHorizon = ForecastHorizon.Y5,
    val monthlyContributionDisplay: Double = 0.0,
    val forecastSummary: ForecastSummary = ForecastSummary(
        horizon = ForecastHorizon.Y5,
        targetYear = LocalDate.now().year + ForecastHorizon.Y5.years,
        currentTotalDisplay = 0.0,
        projectedBaseDisplay = 0.0,
        projectedConservativeDisplay = 0.0,
        projectedOptimisticDisplay = 0.0,
        totalProjectedGainDisplay = 0.0,
        totalProjectedGainPercent = 0.0,
        growthMultiple = 1.0,
        weightedCagr = 0.0,
        doublingYears = null,
        estimatedAnnualYieldAtHorizonDisplay = 0.0,
        monthlyContributionDisplay = 0.0,
        series = emptyList(),
        assetRows = emptyList()
    ),
    val fxRateFromUsd: Double = 1.0,
    val targetCurrencyRateFromUsd: Double = CurrencyCode.MXN.fallbackRateFromUsd,
    val fxLiveLoaded: Boolean = false,
    val fxSource: String = "Cached",
    val lastLiveRefreshEpochMs: Long = 0L,
    val isRefreshingLive: Boolean = false,
    val isSyncingEod: Boolean = false,
    val statusMessage: String? = null
) {
    val activeCurrency: CurrencyCode
        get() = preferences.activeCurrency

    val filteredValuations: List<AssetValuation>
        get() = selectedClassFilter?.let { filter ->
            valuations.filter { it.holding.assetClass == filter }
        } ?: valuations
}

data class AssetDetailUiState(
    val valuation: AssetValuation,
    val selectedRange: TimeRange,
    val chartSeries: List<ChartPoint>,
    val periodChangeDisplay: Double,
    val periodChangePercent: Double,
    val fxRateFromUsd: Double,
    val activeCurrency: CurrencyCode,
    val hideBalances: Boolean
)

data class ForecastDetailUiState(
    val forecast: PortfolioCalculator.SingleAssetForecast,
    val selectedHorizon: ForecastHorizon,
    val fxRateFromUsd: Double,
    val activeCurrency: CurrencyCode,
    val hideBalances: Boolean
)

data class AssetLookupUiState(
    val isSearching: Boolean = false,
    val isFetchingProjection: Boolean = false,
    val suggestions: List<TickerSuggestion> = emptyList(),
    val lastLookup: AssetLookupResult? = null,
    val lastRealEstateLookup: RealEstateLookupResult? = null,
    val error: String? = null
)

private data class SelectionInputs(
    val range: TimeRange,
    val classFilter: AssetClass?,
    val horizon: ForecastHorizon,
    val monthlyContribution: Double,
    val showBenchmark: Boolean
)

private data class ActivityFlags(
    val isRefreshingLive: Boolean,
    val isSyncingEod: Boolean,
    val statusMessage: String?
)

private data class StoredHistoryBundle(
    val eodBySymbol: Map<String, List<DailyCloseRecord>>,
    val fxByCurrency: Map<String, List<DailyFxRecord>>
)

class MeridianViewModel(
    private val appContext: Context,
    private val repository: PortfolioRepository,
    private val preferencesRepository: PreferencesRepository,
    private val vaultSessionManager: VaultSessionManager,
    private val deviceSecurityInspector: DeviceSecurityInspector,
    private val notificationManager: MeridianNotificationManager
) : ViewModel() {

    val vaultState: StateFlow<VaultSessionState> = vaultSessionManager.sessionState

    val securityTelemetry: StateFlow<SecurityTelemetrySnapshot> = vaultState
        .map { state -> deviceSecurityInspector.inspect(state) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = deviceSecurityInspector.inspect(vaultState.value)
        )

    private val selectedRange = MutableStateFlow(TimeRange.M1)
    private val selectedClassFilter = MutableStateFlow<AssetClass?>(null)
    private val forecastHorizon = MutableStateFlow(ForecastHorizon.Y5)
    private val monthlyContribution = MutableStateFlow(0.0)
    private val showBenchmarkOverlay = MutableStateFlow(false)

    private val detailHoldingId = MutableStateFlow<Long?>(null)
    private val detailTimeRange = MutableStateFlow(TimeRange.M1)

    private val forecastDetailHoldingId = MutableStateFlow<Long?>(null)
    private val forecastDetailHorizon = MutableStateFlow(ForecastHorizon.Y5)

    private val isRefreshingLive = MutableStateFlow(false)
    private val isSyncingEod = MutableStateFlow(false)
    private val statusMessage = MutableStateFlow<String?>(null)

    private val _lookupState = MutableStateFlow(AssetLookupUiState())
    val lookupState: StateFlow<AssetLookupUiState> = _lookupState.asStateFlow()

    private var searchJob: Job? = null

    private val selectionFlow = combine(
        selectedRange,
        selectedClassFilter,
        forecastHorizon,
        monthlyContribution,
        showBenchmarkOverlay
    ) { range, filter, horizon, contrib, showBench ->
        SelectionInputs(range, filter, horizon, contrib, showBench)
    }

    private val activityFlow = combine(
        isRefreshingLive,
        isSyncingEod,
        statusMessage
    ) { live, eod, msg ->
        ActivityFlags(live, eod, msg)
    }

    private val historyFlow = combine(
        repository.eodSnapshotsBySymbol,
        repository.fxSnapshotsByCurrency
    ) { eod, fx ->
        StoredHistoryBundle(eod, fx)
    }

    private val fxMetaFlow = combine(
        repository.liveStore.fxRatesFromUsd,
        repository.liveStore.fxLiveLoaded,
        repository.liveStore.fxSource
    ) { fxMap, fxLive, fxSource ->
        Triple(fxMap, fxLive, fxSource)
    }

    private val liveMarketFlow = combine(
        repository.liveStore.liveQuotes,
        repository.liveStore.intradaySeries,
        fxMetaFlow,
        repository.liveStore.lastLiveRefreshEpochMs
    ) { quotes, intraday, fxMeta, lastLiveMs ->
        LiveBundle(quotes, intraday, fxMeta.first, fxMeta.second, fxMeta.third, lastLiveMs)
    }

    val uiState: StateFlow<MeridianUiState> = combine(
        preferencesRepository.preferences,
        repository.holdings,
        historyFlow,
        liveMarketFlow,
        combine(selectionFlow, activityFlow) { sel, act -> Pair(sel, act) }
    ) { prefs, holdings, history, live, selAndAct ->
        val (sel, act) = selAndAct
        val eodMap = history.eodBySymbol
        val targetRate = live.fxRates[prefs.targetCurrency.code] ?: prefs.targetCurrency.fallbackRateFromUsd
        val activeFxRate = if (prefs.convertToTargetCurrency) targetRate else 1.0
        val activeFxHistory = if (prefs.convertToTargetCurrency) {
            history.fxByCurrency[prefs.targetCurrency.code].orEmpty()
        } else {
            emptyList()
        }
        val now = Instant.now()
        val excludedDashboardCount = holdings.count { !it.includeInDashboard }

        val valuations = PortfolioCalculator.buildValuations(
            holdings = holdings,
            liveQuotes = live.quotes,
            fxRateFromUsd = activeFxRate,
            filterForDashboard = true,
            eodHistoryBySymbol = eodMap,
            range = sel.range,
            now = now
        )
        val series = PortfolioCalculator.buildHistoricalSeries(
            holdings = holdings,
            eodHistoryBySymbol = eodMap,
            liveQuotes = live.quotes,
            intradayBySymbol = live.intraday,
            range = sel.range,
            fxRateFromUsd = activeFxRate,
            now = now,
            filterForDashboard = true,
            fxHistory = activeFxHistory
        )

        val benchmarkSource = eodMap[PortfolioRepository.BENCHMARK_SP500_SYMBOL]
            ?: eodMap["VOO"]
            ?: emptyList()
        val (benchmarkSeries, benchmarkReturnPct) = if (sel.showBenchmark && !sel.range.isEphemeralLive) {
            PortfolioCalculator.buildBenchmarkOverlaySeries(
                portfolioSeries = series,
                benchmarkRecords = benchmarkSource,
                range = sel.range,
                fxRateFromUsd = activeFxRate,
                fxHistory = activeFxHistory
            )
        } else {
            emptyList<ChartPoint>() to null
        }

        val stats = PortfolioCalculator.buildPortfolioStats(
            valuations = valuations,
            chartSeries = series,
            excludedDashboardCount = excludedDashboardCount,
            allHoldings = holdings,
            liveQuotes = live.quotes,
            fxRateFromUsd = activeFxRate,
            targetAllocationEnabled = prefs.targetAllocationEnabled,
            targetAllocations = prefs.targetAllocations,
            benchmarkReturnPercent = benchmarkReturnPct
        )
        val forecast = PortfolioCalculator.buildForecast(
            holdings = holdings,
            liveQuotes = live.quotes,
            fxRateFromUsd = activeFxRate,
            horizon = sel.horizon,
            monthlyContributionDisplay = sel.monthlyContribution,
            now = now,
            equityMeanReversionEnabled = prefs.equityMeanReversionEnabled,
            realEstateStabilizationEnabled = prefs.realEstateStabilizationEnabled,
            cryptoHalvingConfig = prefs.cryptoHalvingConfig
        )

        MeridianUiState(
            preferences = prefs,
            holdings = holdings,
            valuations = valuations,
            selectedRange = sel.range,
            selectedClassFilter = sel.classFilter,
            showBenchmarkOverlay = sel.showBenchmark,
            chartSeries = series,
            benchmarkSeries = benchmarkSeries,
            portfolioStats = stats,
            forecastHorizon = sel.horizon,
            monthlyContributionDisplay = sel.monthlyContribution,
            forecastSummary = forecast,
            fxRateFromUsd = activeFxRate,
            targetCurrencyRateFromUsd = targetRate,
            fxLiveLoaded = live.fxLive,
            fxSource = live.fxSource,
            lastLiveRefreshEpochMs = live.lastLiveMs,
            isRefreshingLive = act.isRefreshingLive,
            isSyncingEod = act.isSyncingEod,
            statusMessage = act.statusMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = MeridianUiState()
    )

    val assetDetailState: StateFlow<AssetDetailUiState?> = combine(
        combine(detailHoldingId, detailTimeRange) { id, range -> Pair(id, range) },
        preferencesRepository.preferences,
        repository.holdings,
        historyFlow,
        liveMarketFlow
    ) { selection, prefs, holdings, history, live ->
        val (holdingId, range) = selection
        if (holdingId == null) return@combine null
        val holding = holdings.firstOrNull { it.id == holdingId } ?: return@combine null
        val eodMap = history.eodBySymbol
        val targetRate = live.fxRates[prefs.targetCurrency.code] ?: prefs.targetCurrency.fallbackRateFromUsd
        val activeFxRate = if (prefs.convertToTargetCurrency) targetRate else 1.0
        val activeFxHistory = if (prefs.convertToTargetCurrency) {
            history.fxByCurrency[prefs.targetCurrency.code].orEmpty()
        } else {
            emptyList()
        }
        val now = Instant.now()
        val allValuations = PortfolioCalculator.buildValuations(
            holdings = holdings,
            liveQuotes = live.quotes,
            fxRateFromUsd = activeFxRate,
            filterForDashboard = false,
            eodHistoryBySymbol = eodMap,
            range = range,
            now = now
        )
        val valuation = allValuations.firstOrNull { it.holding.id == holdingId } ?: return@combine null
        val series = PortfolioCalculator.buildSingleAssetHistoricalSeries(
            holding = holding,
            eodHistoryBySymbol = eodMap,
            liveQuotes = live.quotes,
            intradayBySymbol = live.intraday,
            range = range,
            fxRateFromUsd = activeFxRate,
            now = now,
            fxHistory = activeFxHistory
        )
        val firstVal = series.firstOrNull()?.value ?: valuation.totalValueDisplay
        val lastVal = series.lastOrNull()?.value ?: valuation.totalValueDisplay
        val delta = lastVal - firstVal
        val deltaPct = if (firstVal > 0.0) (delta / firstVal) * 100.0 else 0.0

        AssetDetailUiState(
            valuation = valuation,
            selectedRange = range,
            chartSeries = series,
            periodChangeDisplay = delta,
            periodChangePercent = deltaPct,
            fxRateFromUsd = activeFxRate,
            activeCurrency = prefs.activeCurrency,
            hideBalances = prefs.hideBalances
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = null
    )

    val forecastDetailState: StateFlow<ForecastDetailUiState?> = combine(
        combine(forecastDetailHoldingId, forecastDetailHorizon) { id, horizon -> Pair(id, horizon) },
        preferencesRepository.preferences,
        repository.holdings,
        liveMarketFlow
    ) { selection, prefs, holdings, live ->
        val (holdingId, horizon) = selection
        if (holdingId == null) return@combine null
        val holding = holdings.firstOrNull { it.id == holdingId } ?: return@combine null
        val targetRate = live.fxRates[prefs.targetCurrency.code] ?: prefs.targetCurrency.fallbackRateFromUsd
        val activeFxRate = if (prefs.convertToTargetCurrency) targetRate else 1.0
        val singleForecast = PortfolioCalculator.buildSingleAssetForecast(
            holding = holding,
            liveQuotes = live.quotes,
            fxRateFromUsd = activeFxRate,
            horizon = horizon,
            now = Instant.now(),
            equityMeanReversionEnabled = prefs.equityMeanReversionEnabled,
            realEstateStabilizationEnabled = prefs.realEstateStabilizationEnabled,
            cryptoHalvingConfig = prefs.cryptoHalvingConfig
        )
        ForecastDetailUiState(
            forecast = singleForecast,
            selectedHorizon = horizon,
            fxRateFromUsd = activeFxRate,
            activeCurrency = prefs.activeCurrency,
            hideBalances = prefs.hideBalances
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = null
    )

    init {
        // Every time the DB becomes active (initial launch OR unlocking an encrypted vault after
        // 1 day or 30+ days away), settle matured equity vests, refresh live RAM quotes, and catch
        // up any missed closed trading days.
        viewModelScope.launch {
            vaultSessionManager.activeDatabase.filterNotNull().collect {
                val vestMessages = runCatching { repository.processMaturedVestingEquity() }.getOrDefault(emptyList())
                if (vestMessages.isNotEmpty()) {
                    showStatus(vestMessages.first())
                }
                refreshLiveQuotes()
                val expectedClosed = PortfolioCalculator.lastCompletedMarketDay().toString()
                if (uiState.value.preferences.lastEodSyncMarketDate != expectedClosed) {
                    syncEodNow(silent = true, notifyOnMultiDayBackfill = true)
                }
            }
        }
        // Keep the Glance Home Screen Widget synchronized while enforcing strict masking when
        // Vault Encryption or Hide Balances is active.
        viewModelScope.launch {
            combine(uiState, vaultState) { state, vault -> Pair(state, vault) }.collect { (state, vault) ->
                MeridianWidgetStore.saveAndRefresh(
                    context = appContext,
                    totalValueDisplay = state.portfolioStats.totalValueDisplay,
                    dailyChangeDisplay = state.portfolioStats.dailyChangeDisplay,
                    dailyChangePercent = state.portfolioStats.dailyChangePercent,
                    currency = state.activeCurrency,
                    encryptionEnabled = vault.config.encryptionEnabled,
                    hideBalances = state.preferences.hideBalances,
                    hasHoldings = state.holdings.isNotEmpty()
                )
            }
        }
        // Keep Option A public ticker watchlist (symbols only — never balances/quantities) synced while unlocked.
        viewModelScope.launch {
            combine(
                repository.holdings,
                preferencesRepository.preferences.map { it.notifications.vaultPublicTickerAlertsEnabled }.distinctUntilChanged(),
                vaultState.map { it.isReady && !it.isLocked }.distinctUntilChanged()
            ) { holdings, allowTickerAlerts, isUnlocked ->
                Triple(holdings, allowTickerAlerts, isUnlocked)
            }.collect { (holdings, allowTickerAlerts, isUnlocked) ->
                if (!allowTickerAlerts) {
                    preferencesRepository.updatePublicWatchlistTickers(emptySet())
                } else if (isUnlocked) {
                    val tickers = holdings
                        .filter { it.assetClass.isMarketTracked }
                        .map { it.symbol.trim().uppercase(Locale.US) }
                        .filter { it.isNotBlank() }
                        .toSet()
                    preferencesRepository.updatePublicWatchlistTickers(tickers)
                }
            }
        }
        // Keep periodic intraday trend & FX alert worker scheduled or cancelled based on user settings.
        viewModelScope.launch {
            preferencesRepository.preferences
                .map { it.notifications }
                .distinctUntilChanged { a, b ->
                    a.enabled == b.enabled &&
                        a.trendAlertsEnabled == b.trendAlertsEnabled &&
                        a.fxAlertEnabled == b.fxAlertEnabled
                }
                .collect { notif ->
                    MarketTrendAlertWorker.scheduleOrCancel(appContext, notif)
                }
        }
        startLiveAutoRefreshLoop()
    }

    private fun startLiveAutoRefreshLoop() {
        viewModelScope.launch {
            while (isActive) {
                val prefs = uiState.value.preferences
                val intervalMs = (prefs.liveRefreshSeconds.coerceIn(15, 120)) * 1000L
                delay(intervalMs)
                if (
                    !vaultState.value.isLocked &&
                    uiState.value.preferences.liveAutoRefreshEnabled &&
                    uiState.value.holdings.isNotEmpty()
                ) {
                    repository.refreshLiveMarketData()
                }
            }
        }
    }

    fun selectTimeRange(range: TimeRange) {
        selectedRange.value = range
        if (range.isEphemeralLive) {
            refreshLiveQuotes()
        }
    }

    fun selectClassFilter(assetClass: AssetClass?) {
        selectedClassFilter.value = assetClass
    }

    fun toggleBenchmarkOverlay() {
        showBenchmarkOverlay.value = !showBenchmarkOverlay.value
    }

    fun selectForecastHorizon(horizon: ForecastHorizon) {
        forecastHorizon.value = horizon
    }

    fun setMonthlyContribution(amount: Double) {
        monthlyContribution.value = amount.coerceIn(0.0, 10_000.0)
    }

    fun refreshLiveQuotes() {
        if (isRefreshingLive.value || vaultState.value.isLocked) return
        viewModelScope.launch {
            isRefreshingLive.value = true
            runCatching { repository.refreshLiveMarketData() }
            isRefreshingLive.value = false
        }
    }

    fun syncEodNow(silent: Boolean = false, notifyOnMultiDayBackfill: Boolean = false) {
        if (isSyncingEod.value || vaultState.value.isLocked) return
        viewModelScope.launch {
            isSyncingEod.value = true
            val result = runCatching {
                repository.syncClosedMarketEodSnapshots(forceFullHistory = false)
            }.getOrDefault(EodSyncResult(synced = false))
            isSyncingEod.value = false
            if (!silent) {
                showStatus(
                    if (result.synced) {
                        if (result.missedCalendarDays >= 3L && result.newDailyRecordsSaved > 0) {
                            "Caught up ${result.missedCalendarDays} days of closed-market EOD history"
                        } else {
                            "Closed-market EOD database updated"
                        }
                    } else {
                        "Unable to reach market feed right now"
                    }
                )
            } else if (notifyOnMultiDayBackfill && result.synced && result.missedCalendarDays >= 3L && result.newDailyRecordsSaved > 0) {
                showStatus("Caught up ${result.missedCalendarDays} days of market closes")
            }
        }
    }

    fun loadSamplePortfolio() {
        viewModelScope.launch {
            isSyncingEod.value = true
            repository.loadSamplePortfolio()
            isSyncingEod.value = false
            showStatus("Sample portfolio loaded")
        }
    }

    fun dismissSampleBanner() {
        viewModelScope.launch { preferencesRepository.setSampleBannerDismissed(true) }
    }

    fun saveHolding(holding: AssetHolding) {
        viewModelScope.launch {
            isSyncingEod.value = true
            repository.addOrUpdateHolding(holding)
            val vestMessages = runCatching { repository.processMaturedVestingEquity() }.getOrDefault(emptyList())
            isSyncingEod.value = false
            showStatus(vestMessages.firstOrNull() ?: "Saved ${holding.symbol}")
        }
    }

    fun deleteHolding(id: Long) {
        viewModelScope.launch {
            repository.deleteHolding(id)
            showStatus("Asset removed")
        }
    }

    fun clearAllHoldings() {
        viewModelScope.launch {
            repository.clearAllHoldings()
            showStatus("All holdings cleared")
        }
    }

    fun clearEodCache() {
        viewModelScope.launch {
            repository.clearEodCacheOnly()
            showStatus("Local EOD cache cleared")
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferencesRepository.setThemeMode(mode) }
    }

    fun setAccentPalette(palette: AccentPalette) {
        viewModelScope.launch { preferencesRepository.setAccentPalette(palette) }
    }

    fun setTargetCurrency(currency: CurrencyCode) {
        viewModelScope.launch {
            preferencesRepository.setTargetCurrency(currency)
            refreshLiveQuotes()
            runCatching { repository.syncHistoricalFxForCurrency(currency.code) }
        }
    }

    fun setConvertToTargetCurrency(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setConvertToTargetCurrency(enabled)
            if (enabled) refreshLiveQuotes()
        }
    }

    fun setHideBalances(hide: Boolean) {
        viewModelScope.launch { preferencesRepository.setHideBalances(hide) }
    }

    fun setLiveAutoRefresh(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setLiveAutoRefresh(enabled) }
    }

    fun setLiveRefreshSeconds(seconds: Int) {
        viewModelScope.launch { preferencesRepository.setLiveRefreshSeconds(seconds) }
    }

    fun openAssetDetail(holdingId: Long) {
        detailTimeRange.value = selectedRange.value
        detailHoldingId.value = holdingId
    }

    fun closeAssetDetail() {
        detailHoldingId.value = null
    }

    fun selectDetailTimeRange(range: TimeRange) {
        detailTimeRange.value = range
        if (range.isEphemeralLive) {
            refreshLiveQuotes()
        }
    }

    fun openForecastAssetDetail(holdingId: Long) {
        forecastDetailHorizon.value = forecastHorizon.value
        forecastDetailHoldingId.value = holdingId
    }

    fun closeForecastAssetDetail() {
        forecastDetailHoldingId.value = null
    }

    fun selectForecastDetailHorizon(horizon: ForecastHorizon) {
        forecastDetailHorizon.value = horizon
    }

    fun setEquityMeanReversionEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setEquityMeanReversionEnabled(enabled) }
    }

    fun setRealEstateStabilizationEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setRealEstateStabilizationEnabled(enabled) }
    }

    fun setCryptoHalvingConfig(config: CryptoHalvingConfig) {
        viewModelScope.launch { preferencesRepository.setCryptoHalvingConfig(config) }
    }

    fun setTargetAllocationEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setTargetAllocationEnabled(enabled) }
    }

    fun setTargetAllocations(targets: Map<AssetClass, Double>) {
        viewModelScope.launch {
            preferencesRepository.setTargetAllocations(targets)
            showStatus("Target allocation saved")
        }
    }

    fun setNotificationPreferences(notif: NotificationPreferences) {
        viewModelScope.launch {
            preferencesRepository.setNotificationPreferences(notif)
            MarketTrendAlertWorker.scheduleOrCancel(appContext, notif)
        }
    }

    fun sendTestNotification() {
        val posted = notificationManager.sendTestNotification(
            isVaultEncrypted = vaultState.value.config.encryptionEnabled
        )
        if (posted) {
            showStatus("Test notification sent")
        } else {
            showStatus("Enable Android notification permission to preview alerts")
        }
    }

    fun exportPortfolioCsv(onResult: (Result<String>) -> Unit) {
        viewModelScope.launch {
            val result = runCatching {
                val snapshotHoldings = repository.getHoldingsSnapshot()
                withContext(Dispatchers.Default) {
                    PortfolioCsvCodec.exportCsv(snapshotHoldings)
                }
            }
            onResult(result)
        }
    }

    fun importPortfolioCsv(
        rawCsv: String,
        replaceExisting: Boolean,
        onResult: (Result<CsvImportResult>) -> Unit
    ) {
        viewModelScope.launch {
            isSyncingEod.value = true
            val result = runCatching {
                val parsed = withContext(Dispatchers.Default) {
                    PortfolioCsvCodec.importCsv(rawCsv)
                }
                if (parsed.holdings.isNotEmpty()) {
                    repository.restoreHoldingsFromBackup(
                        restoredHoldings = parsed.holdings,
                        replaceExisting = replaceExisting
                    )
                }
                parsed
            }
            isSyncingEod.value = false
            result.onSuccess { parsed ->
                val verb = if (replaceExisting) "Imported" else "Merged"
                val skipNote = if (parsed.skippedRows > 0) " (${parsed.skippedRows} skipped)" else ""
                showStatus("$verb ${parsed.holdings.size} holdings from CSV$skipNote")
            }
            onResult(result)
        }
    }

    fun onTickerQueryChanged(query: String, assetClass: AssetClass) {
        searchJob?.cancel()
        if (!assetClass.isMarketTracked || query.trim().length < 1) {
            _lookupState.value = _lookupState.value.copy(isSearching = false, suggestions = emptyList())
            return
        }
        searchJob = viewModelScope.launch {
            _lookupState.value = _lookupState.value.copy(isSearching = true, error = null)
            delay(320L)
            val results = repository.searchTickers(query)
            _lookupState.value = _lookupState.value.copy(
                isSearching = false,
                suggestions = results
            )
        }
    }

    fun fetchProjectionForSymbol(symbol: String, assetClass: AssetClass, onResult: (AssetLookupResult) -> Unit) {
        if (symbol.isBlank()) return
        viewModelScope.launch {
            _lookupState.value = _lookupState.value.copy(
                isFetchingProjection = true,
                suggestions = emptyList(),
                error = null
            )
            val result = repository.lookupAssetAndProjection(symbol, assetClass)
            _lookupState.value = _lookupState.value.copy(
                isFetchingProjection = false,
                lastLookup = result,
                error = if (!result.isLiveQuery && assetClass.isMarketTracked) {
                    "Offline or ticker not found — using benchmark rate"
                } else {
                    null
                }
            )
            onResult(result)
        }
    }

    fun lookupRealEstateValuation(
        address: String,
        country: PropertyCountry,
        onResult: (RealEstateLookupResult) -> Unit
    ) {
        viewModelScope.launch {
            _lookupState.value = _lookupState.value.copy(
                isFetchingProjection = true,
                suggestions = emptyList(),
                error = null
            )
            val result = repository.lookupRealEstateValuation(address, country)
            _lookupState.value = _lookupState.value.copy(
                isFetchingProjection = false,
                lastRealEstateLookup = result,
                error = null
            )
            onResult(result)
        }
    }

    fun resetLookupState() {
        searchJob?.cancel()
        _lookupState.value = AssetLookupUiState()
    }

    fun enableEncryptionWithPin(pin: CharArray, onComplete: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch {
            val res = vaultSessionManager.enableEncryptionWithPin(pin)
            if (res.isSuccess) {
                showStatus("SQLCipher AES-256 vault enabled")
            } else {
                showStatus(res.exceptionOrNull()?.message ?: "Failed to encrypt database")
            }
            onComplete(res)
        }
    }

    fun unlockWithPin(pin: CharArray) {
        viewModelScope.launch {
            vaultSessionManager.unlockWithPin(pin)
        }
    }

    fun prepareBiometricEnrollmentCipher(): CipherInitResult =
        vaultSessionManager.prepareBiometricEnrollmentCipher()

    fun completeBiometricEnrollment(cipher: Cipher) {
        viewModelScope.launch {
            val res = vaultSessionManager.completeBiometricEnrollment(cipher)
            showStatus(
                if (res.isSuccess) "Hardware fingerprint bound to vault DEK"
                else res.exceptionOrNull()?.message ?: "Failed to bind fingerprint"
            )
        }
    }

    fun prepareBiometricUnlockCipher(onReady: (CipherInitResult) -> Unit) {
        viewModelScope.launch {
            onReady(vaultSessionManager.prepareBiometricUnlockCipher())
        }
    }

    fun completeBiometricUnlock(cipher: Cipher) {
        viewModelScope.launch {
            val outcome = vaultSessionManager.completeBiometricUnlock(cipher)
            if (outcome is UnlockOutcome.Failure) {
                showStatus(outcome.message)
            }
        }
    }

    fun disableBiometric() {
        viewModelScope.launch {
            vaultSessionManager.disableBiometricSlot()
            showStatus("Fingerprint slot removed from AndroidKeyStore")
        }
    }

    fun verifyPinForAuthZ(pin: CharArray, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = vaultSessionManager.verifyPinForAuthZ(pin)
            onResult(ok)
        }
    }

    fun changeVaultPin(currentPin: CharArray, newPin: CharArray, onComplete: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val res = vaultSessionManager.changePin(currentPin, newPin)
            if (res.isSuccess) {
                showStatus("Vault PIN rotated (DEK re-wrapped)")
            }
            onComplete(res)
        }
    }

    fun disableEncryption(onComplete: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch {
            val res = vaultSessionManager.disableEncryption()
            if (res.isSuccess) {
                showStatus("Database decrypted and vault disabled")
            } else {
                showStatus(res.exceptionOrNull()?.message ?: "Failed to decrypt database")
            }
            onComplete(res)
        }
    }

    fun lockVaultNow() {
        viewModelScope.launch {
            vaultSessionManager.lockNow()
        }
    }

    fun setScreenPrivacy(enabled: Boolean) {
        viewModelScope.launch {
            vaultSessionManager.setScreenPrivacy(enabled)
        }
    }

    fun setAutoLockSeconds(seconds: Int) {
        viewModelScope.launch {
            vaultSessionManager.setAutoLockSeconds(seconds)
        }
    }

    fun createEncryptedBackupBytes(
        passphrase: CharArray,
        onResult: (Result<ByteArray>) -> Unit
    ) {
        viewModelScope.launch {
            val result = runCatching {
                val snapshotHoldings = repository.getHoldingsSnapshot()
                val snapshotPrefs = uiState.value.preferences
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    com.meridian.finance.security.EncryptedBackupManager.encryptBackup(
                        holdings = snapshotHoldings,
                        preferences = snapshotPrefs,
                        passphrase = passphrase
                    )
                }
            }
            onResult(result)
        }
    }

    fun restoreEncryptedBackup(
        encryptedBytes: ByteArray,
        passphrase: CharArray,
        replaceExisting: Boolean,
        onResult: (Result<Int>) -> Unit
    ) {
        viewModelScope.launch {
            isSyncingEod.value = true
            val result = runCatching {
                val restored = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    com.meridian.finance.security.EncryptedBackupManager.decryptBackup(
                        encryptedBytes = encryptedBytes,
                        passphrase = passphrase
                    )
                }
                preferencesRepository.restoreFromBackup(restored.preferences)
                repository.restoreHoldingsFromBackup(
                    restoredHoldings = restored.holdings,
                    replaceExisting = replaceExisting
                )
            }
            isSyncingEod.value = false
            result.onSuccess { count ->
                val verb = if (replaceExisting) "Restored" else "Merged"
                showStatus("$verb $count holdings from encrypted backup")
            }
            onResult(result)
        }
    }

    fun showNotice(message: String) {
        showStatus(message)
    }

    fun clearStatusMessage() {
        statusMessage.value = null
    }

    private fun showStatus(message: String) {
        statusMessage.value = message
    }

    private data class LiveBundle(
        val quotes: Map<String, com.meridian.finance.domain.model.LiveQuote>,
        val intraday: Map<String, List<com.meridian.finance.domain.model.IntradayPoint>>,
        val fxRates: Map<String, Double>,
        val fxLive: Boolean,
        val fxSource: String,
        val lastLiveMs: Long
    )

    companion object {
        fun factory(
            appContext: Context,
            repository: PortfolioRepository,
            preferencesRepository: PreferencesRepository,
            vaultSessionManager: VaultSessionManager,
            deviceSecurityInspector: DeviceSecurityInspector,
            notificationManager: MeridianNotificationManager
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return MeridianViewModel(
                    appContext = appContext.applicationContext,
                    repository = repository,
                    preferencesRepository = preferencesRepository,
                    vaultSessionManager = vaultSessionManager,
                    deviceSecurityInspector = deviceSecurityInspector,
                    notificationManager = notificationManager
                ) as T
            }
        }
    }
}

