package com.meridian.finance.data.repository

import com.meridian.finance.data.local.AssetEntity
import com.meridian.finance.data.local.DailyFxSnapshotEntity
import com.meridian.finance.data.local.DailyMarketSnapshotEntity
import com.meridian.finance.data.local.MeridianDao
import com.meridian.finance.data.local.MeridianDatabase
import com.meridian.finance.data.local.PreferencesRepository
import com.meridian.finance.data.remote.MarketApiClient
import com.meridian.finance.domain.calculator.PortfolioCalculator
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetHolding
import com.meridian.finance.domain.model.AssetLookupResult
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.DailyFxRecord
import com.meridian.finance.domain.model.PropertyCountry
import com.meridian.finance.domain.model.RealEstateLookupResult
import com.meridian.finance.domain.model.TickerSuggestion
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sin

data class EodSyncResult(
    val synced: Boolean,
    val missedCalendarDays: Long = 0L,
    val newDailyRecordsSaved: Int = 0
)

@OptIn(ExperimentalCoroutinesApi::class)
class PortfolioRepository(
    private val activeDatabase: StateFlow<MeridianDatabase?>,
    private val preferencesRepository: PreferencesRepository,
    private val apiClient: MarketApiClient,
    val liveStore: LiveMarketMemoryStore
) {
    private fun currentDao(): MeridianDao? = activeDatabase.value?.meridianDao()

    val holdings: Flow<List<AssetHolding>> = activeDatabase.flatMapLatest { db ->
        db?.meridianDao()?.observeAssets()?.map { list -> list.map { it.toDomain() } }
            ?: flowOf(emptyList())
    }

    val eodSnapshotsBySymbol: Flow<Map<String, List<DailyCloseRecord>>> =
        activeDatabase.flatMapLatest { db ->
            db?.meridianDao()?.observeAllSnapshots()?.map { list ->
                list.map { it.toDomain() }.groupBy { it.symbol.uppercase(Locale.US) }
            } ?: flowOf(emptyMap())
        }

    val fxSnapshotsByCurrency: Flow<Map<String, List<DailyFxRecord>>> =
        activeDatabase.flatMapLatest { db ->
            db?.meridianDao()?.observeAllFxSnapshots()?.map { list ->
                list.map { it.toDomain() }.groupBy { it.currencyCode.uppercase(Locale.US) }
            } ?: flowOf(emptyMap())
        }

    suspend fun searchTickers(query: String): List<TickerSuggestion> =
        apiClient.searchTickers(query)

    suspend fun lookupAssetAndProjection(symbol: String, assetClass: AssetClass): AssetLookupResult =
        apiClient.lookupAssetAndProjection(symbol, assetClass)

    suspend fun lookupRealEstateValuation(
        address: String,
        country: PropertyCountry
    ): RealEstateLookupResult = apiClient.lookupRealEstateValuation(address, country)

    suspend fun addOrUpdateHolding(holding: AssetHolding): Long {
        val dao = currentDao() ?: return 0L
        val entity = AssetEntity.fromDomain(holding)
        val savedId = if (holding.id == 0L) {
            dao.insertAsset(entity)
        } else {
            dao.updateAsset(entity)
            holding.id
        }

        if (holding.assetClass.isMarketTracked) {
            syncSingleSymbolEod(holding.symbol)
            refreshLiveSymbol(holding.symbol)
        }
        return savedId
    }

    /**
     * Checks all unvested equity grants against [today]. Any grant whose vesting date has arrived
     * deducts its configured tax withholding (default 35%) and merges net shares into an existing
     * vested holding of the same symbol (or converts in-place to vested if none exists).
     */
    suspend fun processMaturedVestingEquity(today: LocalDate = LocalDate.now()): List<String> {
        val dao = currentDao() ?: return emptyList()
        val current = dao.getAssetsOnce().map { it.toDomain() }
        val plan = PortfolioCalculator.buildAutoVestingPlan(current, today)
        if (!plan.hasChanges) return emptyList()

        for (updated in plan.updatedHoldings) {
            dao.updateAsset(AssetEntity.fromDomain(updated))
        }
        for (id in plan.deletedIds) {
            dao.deleteAssetById(id)
        }
        return plan.summaryMessages
    }

    suspend fun deleteHolding(id: Long) {
        currentDao()?.deleteAssetById(id)
    }

    suspend fun getHoldingsSnapshot(): List<AssetHolding> {
        return currentDao()?.getAssetsOnce()?.map { it.toDomain() }.orEmpty()
    }

    suspend fun restoreHoldingsFromBackup(
        restoredHoldings: List<AssetHolding>,
        replaceExisting: Boolean
    ): Int {
        val dao = currentDao() ?: return 0
        if (replaceExisting) {
            dao.deleteAllAssets()
            dao.clearAllSnapshots()
            liveStore.clearLiveData()
        }
        val entities = restoredHoldings.map { AssetEntity.fromDomain(it.copy(id = 0L)) }
        if (entities.isNotEmpty()) {
            dao.insertAssets(entities)
        }
        processMaturedVestingEquity()
        syncClosedMarketEodSnapshots(forceFullHistory = true)
        refreshLiveMarketData()
        return entities.size
    }

    suspend fun clearAllHoldings() {
        val dao = currentDao() ?: return
        dao.deleteAllAssets()
        dao.clearAllSnapshots()
        dao.clearAllFxSnapshots()
        liveStore.clearLiveData()
    }

    suspend fun clearEodCacheOnly() {
        val dao = currentDao() ?: return
        dao.clearAllSnapshots()
        dao.clearAllFxSnapshots()
    }

    /**
     * Refreshes ephemeral live quotes, intraday points, and live FX rates into RAM only.
     * Never persists live/unclosed quotes to the local Room database.
     */
    suspend fun refreshLiveMarketData() = coroutineScope {
        val dao = currentDao()
        val currentAssets = dao?.getAssetsOnce()?.map { it.toDomain() }.orEmpty()
        val fxJob = async {
            val fxResult = apiClient.fetchUsdFxRates()
            if (fxResult != null) {
                liveStore.updateFxRates(fxResult.first, fxResult.second)
            }
        }

        val marketSymbols = currentAssets
            .filter { it.assetClass.isMarketTracked }
            .map { it.symbol.uppercase(Locale.US) }
            .distinct()

        val quoteJobs = marketSymbols.map { symbol ->
            async { refreshLiveSymbol(symbol) }
        }

        fxJob.await()
        quoteJobs.awaitAll()
    }

    private suspend fun refreshLiveSymbol(symbol: String) {
        val result = apiClient.fetchLiveQuoteAndIntraday(symbol) ?: return
        liveStore.updateLiveQuote(symbol, result.first, result.second)
    }

    /**
     * Syncs closed-market daily FX rates for [currencyCode] (e.g., MXN, EUR) so historical
     * 1Y/5Y/MAX charts reflect historical exchange rates rather than applying today's spot FX.
     */
    suspend fun syncHistoricalFxForCurrency(
        currencyCode: String,
        forceFullHistory: Boolean = false
    ) {
        val dao = currentDao() ?: return
        val code = currencyCode.trim().uppercase(Locale.US)
        if (code == "USD" || code.isBlank()) return
        val lastClosedEpochDay = PortfolioCalculator.lastCompletedMarketDay(Instant.now()).toEpochDay()
        val existingLatest = dao.getLatestFxEpochDay(code)
        val gapDays = if (existingLatest != null) (lastClosedEpochDay - existingLatest).coerceAtLeast(0L) else 0L
        if (!forceFullHistory && existingLatest != null && gapDays == 0L) return
        val range = selectBackfillRange(
            gapDays = gapDays,
            hasExistingHistory = existingLatest != null,
            forceFullHistory = forceFullHistory
        )
        val records = apiClient.fetchHistoricalFxRates(currencyCode = code, range = range)
        if (records.isNotEmpty()) {
            dao.upsertFxSnapshots(
                records.map {
                    DailyFxSnapshotEntity(
                        currencyCode = it.currencyCode,
                        epochDay = it.epochDay,
                        rateFromUsd = it.rateFromUsd
                    )
                }
            )
        }
    }

    /**
     * Updates the local Room database (plaintext or unlocked SQLCipher vault) with strictly
     * closed-market EOD candles, the S&P 500 benchmark (`^GSPC`), and historical daily FX rates
     * for the active target currency. Automatically selects a historical catch-up window sized to
     * cover multi-week or multi-month absences (e.g., 30+ days without opening the app).
     */
    suspend fun syncClosedMarketEodSnapshots(forceFullHistory: Boolean = false): EodSyncResult = coroutineScope {
        val dao = currentDao() ?: return@coroutineScope EodSyncResult(synced = false)
        val currentAssets = dao.getAssetsOnce().map { it.toDomain() }
        val prefs = preferencesRepository.preferences.first()
        val marketSymbols = currentAssets
            .filter { it.assetClass.isMarketTracked }
            .map { it.symbol.uppercase(Locale.US) }
            .distinct()

        val lastClosedDate = PortfolioCalculator.lastCompletedMarketDay(Instant.now())
        val lastClosedEpochDay = lastClosedDate.toEpochDay()

        // Always sync historical FX for the user's configured target currency + S&P 500 benchmark
        val fxJob = async {
            runCatching {
                syncHistoricalFxForCurrency(prefs.targetCurrency.code, forceFullHistory = forceFullHistory)
            }
        }
        val benchmarkJob = async {
            runCatching {
                val existingLatest = dao.getLatestEpochDayForSymbol(BENCHMARK_SP500_SYMBOL)
                val gapDays = if (existingLatest != null) (lastClosedEpochDay - existingLatest).coerceAtLeast(0L) else 0L
                val range = selectBackfillRange(gapDays, existingLatest != null, forceFullHistory)
                val records = apiClient.fetchClosedEodHistory(BENCHMARK_SP500_SYMBOL, range = range)
                if (records.isNotEmpty()) {
                    dao.upsertSnapshots(
                        records.map {
                            DailyMarketSnapshotEntity(
                                symbol = BENCHMARK_SP500_SYMBOL,
                                epochDay = it.epochDay,
                                closePriceUsd = it.closePriceUsd
                            )
                        }
                    )
                }
            }
        }

        if (marketSymbols.isEmpty()) {
            fxJob.await()
            benchmarkJob.await()
            preferencesRepository.recordEodSync(System.currentTimeMillis(), lastClosedDate.toString())
            return@coroutineScope EodSyncResult(synced = true)
        }

        var maxGapDays = 0L
        val jobs = marketSymbols.map { symbol ->
            async {
                val existingLatest = dao.getLatestEpochDayForSymbol(symbol)
                val gapDays = if (existingLatest != null) {
                    (lastClosedEpochDay - existingLatest).coerceAtLeast(0L)
                } else {
                    0L
                }
                if (gapDays > maxGapDays) maxGapDays = gapDays

                val range = selectBackfillRange(
                    gapDays = gapDays,
                    hasExistingHistory = existingLatest != null,
                    forceFullHistory = forceFullHistory
                )
                val records = apiClient.fetchClosedEodHistory(symbol, range = range)
                if (records.isNotEmpty()) {
                    val newlyAdded = if (existingLatest != null) {
                        records.count { it.epochDay > existingLatest }
                    } else {
                        records.size
                    }
                    dao.upsertSnapshots(
                        records.map {
                            DailyMarketSnapshotEntity(
                                symbol = it.symbol,
                                epochDay = it.epochDay,
                                closePriceUsd = it.closePriceUsd
                            )
                        }
                    )
                    val latest = records.last()
                    dao.updateLastClosePrice(
                        symbol = symbol,
                        closePriceUsd = latest.closePriceUsd,
                        epochDay = latest.epochDay
                    )
                    newlyAdded
                } else {
                    -1
                }
            }
        }

        val counts = jobs.awaitAll()
        fxJob.await()
        benchmarkJob.await()
        val anySynced = counts.any { it >= 0 }
        val totalNewRecords = counts.filter { it > 0 }.sum()
        if (anySynced) {
            preferencesRepository.recordEodSync(System.currentTimeMillis(), lastClosedDate.toString())
        }
        EodSyncResult(
            synced = anySynced,
            missedCalendarDays = maxGapDays,
            newDailyRecordsSaved = totalNewRecords
        )
    }

    private suspend fun syncSingleSymbolEod(symbol: String) {
        val dao = currentDao() ?: return
        val normalized = symbol.trim().uppercase(Locale.US)
        val records = apiClient.fetchClosedEodHistory(normalized, range = "5y")
        if (records.isNotEmpty()) {
            dao.upsertSnapshots(
                records.map {
                    DailyMarketSnapshotEntity(
                        symbol = it.symbol,
                        epochDay = it.epochDay,
                        closePriceUsd = it.closePriceUsd
                    )
                }
            )
            val latest = records.last()
            dao.updateLastClosePrice(
                symbol = normalized,
                closePriceUsd = latest.closePriceUsd,
                epochDay = latest.epochDay
            )
        }
    }

    /**
     * Loads a realistic sample portfolio across all 4 supported asset classes so the user
     * can explore charts and forecasts right away, then triggers live EOD + quote refresh.
     */
    suspend fun loadSamplePortfolio() {
        val dao = currentDao() ?: return
        val nowMs = System.currentTimeMillis()
        val lastClosed = PortfolioCalculator.lastCompletedMarketDay(Instant.now())
        val lastClosedDay = lastClosed.toEpochDay()

        val sampleHoldings = listOf(
            AssetEntity(
                symbol = "VOO",
                name = "Vanguard S&P 500 ETF",
                assetClassName = AssetClass.STOCK_ETF.name,
                quantity = 38.0,
                projectedAnnualRate = 0.114,
                rateSource = "5Y historical ETF CAGR",
                manualUnitPriceUsd = 540.0,
                lastClosePriceUsd = 540.0,
                lastCloseEpochDay = lastClosedDay,
                createdAtEpochMs = nowMs,
                averageCostUsd = 448.50
            ),
            AssetEntity(
                symbol = "AAPL",
                name = "Apple Inc.",
                assetClassName = AssetClass.STOCK_ETF.name,
                quantity = 42.0,
                projectedAnnualRate = 0.142,
                rateSource = "5Y historical equity CAGR",
                manualUnitPriceUsd = 228.0,
                lastClosePriceUsd = 228.0,
                lastCloseEpochDay = lastClosedDay,
                createdAtEpochMs = nowMs + 1,
                averageCostUsd = 186.25
            ),
            AssetEntity(
                symbol = "MSFT",
                name = "Microsoft Corp.",
                assetClassName = AssetClass.STOCK_ETF.name,
                quantity = 18.0,
                projectedAnnualRate = 0.158,
                rateSource = "5Y historical equity CAGR",
                manualUnitPriceUsd = 426.0,
                lastClosePriceUsd = 426.0,
                lastCloseEpochDay = lastClosedDay,
                createdAtEpochMs = nowMs + 2,
                averageCostUsd = 364.00
            ),
            AssetEntity(
                symbol = "BTC-USD",
                name = "Bitcoin",
                assetClassName = AssetClass.CRYPTO.name,
                quantity = 0.12,
                projectedAnnualRate = 0.21,
                rateSource = "Historical multi-year CAGR",
                manualUnitPriceUsd = 91500.0,
                lastClosePriceUsd = 91500.0,
                lastCloseEpochDay = lastClosedDay,
                createdAtEpochMs = nowMs + 3,
                averageCostUsd = 68400.0
            ),
            AssetEntity(
                symbol = "HYSA",
                name = "High-Yield Cash Reserve",
                assetClassName = AssetClass.CASH_HYSA.name,
                quantity = 14500.0,
                projectedAnnualRate = 0.043,
                rateSource = "Custom 4.3% APY",
                manualUnitPriceUsd = 1.0,
                lastClosePriceUsd = 1.0,
                lastCloseEpochDay = lastClosedDay,
                createdAtEpochMs = nowMs + 4,
                averageCostUsd = 1.0
            ),
            AssetEntity(
                symbol = "TBILL",
                name = "US Treasury Ladder",
                assetClassName = AssetClass.BOND_CUSTOM.name,
                quantity = 8000.0,
                projectedAnnualRate = 0.047,
                rateSource = "Custom 4.7% yield",
                manualUnitPriceUsd = 1.0,
                lastClosePriceUsd = 1.0,
                lastCloseEpochDay = lastClosedDay,
                createdAtEpochMs = nowMs + 5,
                averageCostUsd = 1.0
            )
        )

        dao.insertAssets(sampleHoldings)
        preferencesRepository.setSampleBannerDismissed(true)

        seedBaselineEodFallback(dao, sampleHoldings, lastClosed)
        syncClosedMarketEodSnapshots(forceFullHistory = true)
        refreshLiveMarketData()
    }

    private suspend fun seedBaselineEodFallback(
        dao: MeridianDao,
        assets: List<AssetEntity>,
        lastClosed: LocalDate
    ) {
        val snapshots = mutableListOf<DailyMarketSnapshotEntity>()
        val totalDays = 365 * 5
        assets.filter {
            val ac = AssetClass.entries.firstOrNull { e -> e.name == it.assetClassName }
            ac?.isMarketTracked == true
        }.forEachIndexed { assetIdx, asset ->
            val endPrice = asset.lastClosePriceUsd
            val rate = asset.projectedAnnualRate
            val volatility = if (asset.assetClassName == AssetClass.CRYPTO.name) 0.12 else 0.045
            for (daysAgo in totalDays downTo 0 step 5) {
                val date = lastClosed.minusDays(daysAgo.toLong())
                val yearsAgo = daysAgo / 365.25
                val trendPrice = endPrice / (1.0 + rate).pow(yearsAgo)
                val wave = 1.0 + volatility * sin((daysAgo * 0.055) + assetIdx * 1.3) *
                    (if (daysAgo == 0) 0.0 else 1.0)
                snapshots.add(
                    DailyMarketSnapshotEntity(
                        symbol = asset.symbol,
                        epochDay = date.toEpochDay(),
                        closePriceUsd = (trendPrice * wave).coerceAtLeast(0.01)
                    )
                )
            }
        }
        // Seed baseline S&P 500 benchmark fallback for offline/sample mode
        for (daysAgo in totalDays downTo 0 step 5) {
            val date = lastClosed.minusDays(daysAgo.toLong())
            val yearsAgo = daysAgo / 365.25
            val trendPrice = 5900.0 / (1.0 + 0.112).pow(yearsAgo)
            val wave = 1.0 + 0.035 * sin(daysAgo * 0.052) * (if (daysAgo == 0) 0.0 else 1.0)
            snapshots.add(
                DailyMarketSnapshotEntity(
                    symbol = BENCHMARK_SP500_SYMBOL,
                    epochDay = date.toEpochDay(),
                    closePriceUsd = (trendPrice * wave).coerceAtLeast(1.0)
                )
            )
        }
        if (snapshots.isNotEmpty()) {
            dao.upsertSnapshots(snapshots)
        }
    }

    companion object {
        const val BENCHMARK_SP500_SYMBOL = "^GSPC"

        /**
         * Selects the minimal Yahoo Finance historical bar window that cleanly covers any gap
         * (e.g., 30 days, 90 days, or multi-year absences while the encrypted vault was locked).
         */
        fun selectBackfillRange(
            gapDays: Long,
            hasExistingHistory: Boolean,
            forceFullHistory: Boolean
        ): String {
            if (forceFullHistory || !hasExistingHistory) return "5y"
            return when {
                gapDays <= 22L -> "1mo"
                gapDays <= 80L -> "3mo"
                gapDays <= 170L -> "6mo"
                gapDays <= 350L -> "1y"
                gapDays <= 700L -> "2y"
                else -> "5y"
            }
        }
    }
}
