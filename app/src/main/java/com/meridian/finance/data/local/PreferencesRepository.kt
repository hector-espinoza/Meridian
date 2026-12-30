package com.meridian.finance.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.meridian.finance.domain.model.AccentPalette
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.CryptoHalvingConfig
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.NotificationPreferences
import com.meridian.finance.domain.model.ThemeMode
import com.meridian.finance.domain.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.meridianDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "meridian_ui_preferences"
)

/**
 * Persists strictly non-sensitive display, sync, and local notification preferences in Jetpack DataStore.
 */
class PreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACCENT_PALETTE = stringPreferencesKey("accent_palette")
        val TARGET_CURRENCY = stringPreferencesKey("target_currency")
        val CONVERT_TO_TARGET_CURRENCY = booleanPreferencesKey("convert_to_target_currency")
        val HIDE_BALANCES = booleanPreferencesKey("hide_balances")
        val LIVE_AUTO_REFRESH = booleanPreferencesKey("live_auto_refresh")
        val LIVE_REFRESH_SECONDS = intPreferencesKey("live_refresh_seconds")
        val SAMPLE_BANNER_DISMISSED = booleanPreferencesKey("sample_banner_dismissed")
        val LAST_EOD_SYNC_EPOCH_MS = longPreferencesKey("last_eod_sync_epoch_ms")
        val LAST_EOD_SYNC_MARKET_DATE = stringPreferencesKey("last_eod_sync_market_date")

        val EQUITY_MEAN_REVERSION = booleanPreferencesKey("equity_mean_reversion")
        val REAL_ESTATE_STABILIZATION = booleanPreferencesKey("real_estate_stabilization")

        val CRYPTO_HALVING_ENABLED = booleanPreferencesKey("crypto_halving_enabled")
        val CRYPTO_HALVING_START_YEAR = intPreferencesKey("crypto_halving_start_year")
        val CRYPTO_HALVING_START_MONTH = intPreferencesKey("crypto_halving_start_month")
        val CRYPTO_HALVING_MULTIPLIER = doublePreferencesKey("crypto_halving_multiplier")
        val CRYPTO_HALVING_PEAK_YEARS = doublePreferencesKey("crypto_halving_peak_years")
        val CRYPTO_HALVING_DRAWDOWN_PCT = doublePreferencesKey("crypto_halving_drawdown_pct")
        val CRYPTO_HALVING_FLOOR_YEARS = doublePreferencesKey("crypto_halving_floor_years")

        val TARGET_ALLOCATION_ENABLED = booleanPreferencesKey("target_allocation_enabled")
        fun targetAllocationKey(assetClass: AssetClass) =
            doublePreferencesKey("target_alloc_${assetClass.name}")

        // Local notification settings
        val NOTIF_ENABLED = booleanPreferencesKey("notif_enabled")
        val NOTIF_EOD_ENABLED = booleanPreferencesKey("notif_eod_enabled")
        val NOTIF_EOD_MIN_MOVE_PCT = doublePreferencesKey("notif_eod_min_move_pct")
        val NOTIF_TREND_ENABLED = booleanPreferencesKey("notif_trend_enabled")
        val NOTIF_ASSET_MOVE_PCT = doublePreferencesKey("notif_asset_move_pct")
        val NOTIF_VESTING_ENABLED = booleanPreferencesKey("notif_vesting_enabled")
        val NOTIF_DRIFT_ENABLED = booleanPreferencesKey("notif_drift_enabled")
        val NOTIF_DRIFT_THRESHOLD_PCT = doublePreferencesKey("notif_drift_threshold_pct")
        val NOTIF_FX_ENABLED = booleanPreferencesKey("notif_fx_enabled")
        val NOTIF_FX_ABOVE = doublePreferencesKey("notif_fx_above")
        val NOTIF_FX_BELOW = doublePreferencesKey("notif_fx_below")
        val NOTIF_QUIET_ENABLED = booleanPreferencesKey("notif_quiet_enabled")
        val NOTIF_QUIET_START_HOUR = intPreferencesKey("notif_quiet_start_hour")
        val NOTIF_QUIET_END_HOUR = intPreferencesKey("notif_quiet_end_hour")
        val NOTIF_VAULT_TICKER_ALERTS = booleanPreferencesKey("notif_vault_ticker_alerts")

        // Option A strict vault privacy: ticker symbols ONLY (zero quantities, zero balances, zero cost basis)
        val PUBLIC_WATCHLIST_TICKERS = stringSetPreferencesKey("public_watchlist_tickers")
        val SENT_ALERT_DEDUP_KEYS = stringSetPreferencesKey("sent_alert_dedup_keys")
    }

    val preferences: Flow<UserPreferences> = context.meridianDataStore.data.map { prefs ->
        val parsedTarget = prefs[Keys.TARGET_CURRENCY]
            ?.let { code -> CurrencyCode.conversionTargets.firstOrNull { it.code == code } }
            ?: CurrencyCode.MXN
        val halving = CryptoHalvingConfig(
            enabled = prefs[Keys.CRYPTO_HALVING_ENABLED] ?: true,
            startYear = (prefs[Keys.CRYPTO_HALVING_START_YEAR] ?: 2024).coerceIn(2012, 2050),
            startMonth = (prefs[Keys.CRYPTO_HALVING_START_MONTH] ?: 4).coerceIn(1, 12),
            bullPeakMultiplier = (prefs[Keys.CRYPTO_HALVING_MULTIPLIER] ?: 3.0).coerceIn(1.1, 20.0),
            peakHoldYears = (prefs[Keys.CRYPTO_HALVING_PEAK_YEARS] ?: 1.0).coerceIn(0.25, 5.0),
            drawdownPercent = (prefs[Keys.CRYPTO_HALVING_DRAWDOWN_PCT] ?: 0.50).coerceIn(0.05, 0.95),
            floorHoldYears = (prefs[Keys.CRYPTO_HALVING_FLOOR_YEARS] ?: 3.0).coerceIn(0.25, 8.0)
        )
        val targetAllocations = AssetClass.entries.associateWith { ac ->
            (prefs[Keys.targetAllocationKey(ac)]
                ?: UserPreferences.DEFAULT_TARGET_ALLOCATIONS[ac]
                ?: 0.0).coerceIn(0.0, 100.0)
        }
        val notifPrefs = NotificationPreferences(
            enabled = prefs[Keys.NOTIF_ENABLED] ?: false,
            eodSummaryEnabled = prefs[Keys.NOTIF_EOD_ENABLED] ?: true,
            eodMinMovePercent = (prefs[Keys.NOTIF_EOD_MIN_MOVE_PCT] ?: 0.0).coerceIn(0.0, 20.0),
            trendAlertsEnabled = prefs[Keys.NOTIF_TREND_ENABLED] ?: true,
            singleAssetMoveThresholdPercent = (prefs[Keys.NOTIF_ASSET_MOVE_PCT] ?: 5.0).coerceIn(1.0, 50.0),
            vestingRemindersEnabled = prefs[Keys.NOTIF_VESTING_ENABLED] ?: true,
            rebalanceDriftEnabled = prefs[Keys.NOTIF_DRIFT_ENABLED] ?: true,
            rebalanceDriftThresholdPercent = (prefs[Keys.NOTIF_DRIFT_THRESHOLD_PCT] ?: 5.0).coerceIn(1.0, 50.0),
            fxAlertEnabled = prefs[Keys.NOTIF_FX_ENABLED] ?: false,
            fxAlertAboveRate = (prefs[Keys.NOTIF_FX_ABOVE] ?: 0.0).coerceAtLeast(0.0),
            fxAlertBelowRate = (prefs[Keys.NOTIF_FX_BELOW] ?: 0.0).coerceAtLeast(0.0),
            quietHoursEnabled = prefs[Keys.NOTIF_QUIET_ENABLED] ?: true,
            quietHoursStartHour = (prefs[Keys.NOTIF_QUIET_START_HOUR] ?: 22).coerceIn(0, 23),
            quietHoursEndHour = (prefs[Keys.NOTIF_QUIET_END_HOUR] ?: 7).coerceIn(0, 23),
            vaultPublicTickerAlertsEnabled = prefs[Keys.NOTIF_VAULT_TICKER_ALERTS] ?: true
        )
        UserPreferences(
            themeMode = prefs[Keys.THEME_MODE]
                ?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
                ?: ThemeMode.DARK,
            accentPalette = prefs[Keys.ACCENT_PALETTE]
                ?.let { name -> AccentPalette.entries.firstOrNull { it.name == name } }
                ?: AccentPalette.OBSIDIAN_EMERALD,
            targetCurrency = parsedTarget,
            convertToTargetCurrency = prefs[Keys.CONVERT_TO_TARGET_CURRENCY] ?: true,
            hideBalances = prefs[Keys.HIDE_BALANCES] ?: false,
            liveAutoRefreshEnabled = prefs[Keys.LIVE_AUTO_REFRESH] ?: true,
            liveRefreshSeconds = prefs[Keys.LIVE_REFRESH_SECONDS] ?: 30,
            sampleBannerDismissed = prefs[Keys.SAMPLE_BANNER_DISMISSED] ?: false,
            lastEodSyncEpochMs = prefs[Keys.LAST_EOD_SYNC_EPOCH_MS] ?: 0L,
            lastEodSyncMarketDate = prefs[Keys.LAST_EOD_SYNC_MARKET_DATE] ?: "",
            equityMeanReversionEnabled = prefs[Keys.EQUITY_MEAN_REVERSION] ?: true,
            realEstateStabilizationEnabled = prefs[Keys.REAL_ESTATE_STABILIZATION] ?: true,
            cryptoHalvingConfig = halving,
            targetAllocationEnabled = prefs[Keys.TARGET_ALLOCATION_ENABLED] ?: false,
            targetAllocations = targetAllocations,
            notifications = notifPrefs
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.meridianDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAccentPalette(palette: AccentPalette) {
        context.meridianDataStore.edit { it[Keys.ACCENT_PALETTE] = palette.name }
    }

    suspend fun setTargetCurrency(currency: CurrencyCode) {
        val target = if (currency == CurrencyCode.USD) CurrencyCode.MXN else currency
        context.meridianDataStore.edit { it[Keys.TARGET_CURRENCY] = target.code }
    }

    suspend fun setConvertToTargetCurrency(enabled: Boolean) {
        context.meridianDataStore.edit { it[Keys.CONVERT_TO_TARGET_CURRENCY] = enabled }
    }

    suspend fun setHideBalances(hide: Boolean) {
        context.meridianDataStore.edit { it[Keys.HIDE_BALANCES] = hide }
    }

    suspend fun setLiveAutoRefresh(enabled: Boolean) {
        context.meridianDataStore.edit { it[Keys.LIVE_AUTO_REFRESH] = enabled }
    }

    suspend fun setLiveRefreshSeconds(seconds: Int) {
        context.meridianDataStore.edit { it[Keys.LIVE_REFRESH_SECONDS] = seconds.coerceIn(15, 120) }
    }

    suspend fun setSampleBannerDismissed(dismissed: Boolean) {
        context.meridianDataStore.edit { it[Keys.SAMPLE_BANNER_DISMISSED] = dismissed }
    }

    suspend fun setEquityMeanReversionEnabled(enabled: Boolean) {
        context.meridianDataStore.edit { it[Keys.EQUITY_MEAN_REVERSION] = enabled }
    }

    suspend fun setRealEstateStabilizationEnabled(enabled: Boolean) {
        context.meridianDataStore.edit { it[Keys.REAL_ESTATE_STABILIZATION] = enabled }
    }

    suspend fun setCryptoHalvingConfig(config: CryptoHalvingConfig) {
        context.meridianDataStore.edit {
            it[Keys.CRYPTO_HALVING_ENABLED] = config.enabled
            it[Keys.CRYPTO_HALVING_START_YEAR] = config.startYear.coerceIn(2012, 2050)
            it[Keys.CRYPTO_HALVING_START_MONTH] = config.startMonth.coerceIn(1, 12)
            it[Keys.CRYPTO_HALVING_MULTIPLIER] = config.bullPeakMultiplier.coerceIn(1.1, 20.0)
            it[Keys.CRYPTO_HALVING_PEAK_YEARS] = config.peakHoldYears.coerceIn(0.25, 5.0)
            it[Keys.CRYPTO_HALVING_DRAWDOWN_PCT] = config.drawdownPercent.coerceIn(0.05, 0.95)
            it[Keys.CRYPTO_HALVING_FLOOR_YEARS] = config.floorHoldYears.coerceIn(0.25, 8.0)
        }
    }

    suspend fun setTargetAllocationEnabled(enabled: Boolean) {
        context.meridianDataStore.edit { it[Keys.TARGET_ALLOCATION_ENABLED] = enabled }
    }

    suspend fun setTargetAllocations(targets: Map<AssetClass, Double>) {
        context.meridianDataStore.edit { prefs ->
            AssetClass.entries.forEach { ac ->
                prefs[Keys.targetAllocationKey(ac)] = (targets[ac] ?: 0.0).coerceIn(0.0, 100.0)
            }
        }
    }

    suspend fun setNotificationPreferences(notif: NotificationPreferences) {
        context.meridianDataStore.edit {
            it[Keys.NOTIF_ENABLED] = notif.enabled
            it[Keys.NOTIF_EOD_ENABLED] = notif.eodSummaryEnabled
            it[Keys.NOTIF_EOD_MIN_MOVE_PCT] = notif.eodMinMovePercent.coerceIn(0.0, 20.0)
            it[Keys.NOTIF_TREND_ENABLED] = notif.trendAlertsEnabled
            it[Keys.NOTIF_ASSET_MOVE_PCT] = notif.singleAssetMoveThresholdPercent.coerceIn(1.0, 50.0)
            it[Keys.NOTIF_VESTING_ENABLED] = notif.vestingRemindersEnabled
            it[Keys.NOTIF_DRIFT_ENABLED] = notif.rebalanceDriftEnabled
            it[Keys.NOTIF_DRIFT_THRESHOLD_PCT] = notif.rebalanceDriftThresholdPercent.coerceIn(1.0, 50.0)
            it[Keys.NOTIF_FX_ENABLED] = notif.fxAlertEnabled
            it[Keys.NOTIF_FX_ABOVE] = notif.fxAlertAboveRate.coerceAtLeast(0.0)
            it[Keys.NOTIF_FX_BELOW] = notif.fxAlertBelowRate.coerceAtLeast(0.0)
            it[Keys.NOTIF_QUIET_ENABLED] = notif.quietHoursEnabled
            it[Keys.NOTIF_QUIET_START_HOUR] = notif.quietHoursStartHour.coerceIn(0, 23)
            it[Keys.NOTIF_QUIET_END_HOUR] = notif.quietHoursEndHour.coerceIn(0, 23)
            it[Keys.NOTIF_VAULT_TICKER_ALERTS] = notif.vaultPublicTickerAlertsEnabled
            if (!notif.vaultPublicTickerAlertsEnabled) {
                it[Keys.PUBLIC_WATCHLIST_TICKERS] = emptySet()
            }
        }
    }

    /**
     * Stores ONLY uppercase public ticker symbols (never quantities, balances, or cost basis)
     * so Option A background alerts can check public market swings while SQLCipher is locked.
     */
    suspend fun updatePublicWatchlistTickers(tickers: Set<String>) {
        val cleaned = tickers
            .map { it.trim().uppercase() }
            .filter { it.isNotBlank() }
            .take(30)
            .toSet()
        context.meridianDataStore.edit {
            it[Keys.PUBLIC_WATCHLIST_TICKERS] = cleaned
        }
    }

    suspend fun getPublicWatchlistTickersOnce(): Set<String> =
        context.meridianDataStore.data.first()[Keys.PUBLIC_WATCHLIST_TICKERS].orEmpty()

    suspend fun getSentAlertDedupKeysOnce(): Set<String> =
        context.meridianDataStore.data.first()[Keys.SENT_ALERT_DEDUP_KEYS].orEmpty()

    suspend fun recordSentAlertDedupKeys(newKeys: Set<String>, retainPrefixDate: String) {
        if (newKeys.isEmpty()) return
        context.meridianDataStore.edit { prefs ->
            val existing = prefs[Keys.SENT_ALERT_DEDUP_KEYS].orEmpty()
                .filter { it.startsWith(retainPrefixDate) }
                .toSet()
            prefs[Keys.SENT_ALERT_DEDUP_KEYS] = (existing + newKeys).take(100).toSet()
        }
    }

    suspend fun restoreFromBackup(restored: UserPreferences) {
        context.meridianDataStore.edit {
            it[Keys.THEME_MODE] = restored.themeMode.name
            it[Keys.ACCENT_PALETTE] = restored.accentPalette.name
            val target = if (restored.targetCurrency == CurrencyCode.USD) CurrencyCode.MXN else restored.targetCurrency
            it[Keys.TARGET_CURRENCY] = target.code
            it[Keys.CONVERT_TO_TARGET_CURRENCY] = restored.convertToTargetCurrency
            it[Keys.HIDE_BALANCES] = restored.hideBalances
            it[Keys.EQUITY_MEAN_REVERSION] = restored.equityMeanReversionEnabled
            it[Keys.REAL_ESTATE_STABILIZATION] = restored.realEstateStabilizationEnabled
            val cfg = restored.cryptoHalvingConfig
            it[Keys.CRYPTO_HALVING_ENABLED] = cfg.enabled
            it[Keys.CRYPTO_HALVING_START_YEAR] = cfg.startYear.coerceIn(2012, 2050)
            it[Keys.CRYPTO_HALVING_START_MONTH] = cfg.startMonth.coerceIn(1, 12)
            it[Keys.CRYPTO_HALVING_MULTIPLIER] = cfg.bullPeakMultiplier.coerceIn(1.1, 20.0)
            it[Keys.CRYPTO_HALVING_PEAK_YEARS] = cfg.peakHoldYears.coerceIn(0.25, 5.0)
            it[Keys.CRYPTO_HALVING_DRAWDOWN_PCT] = cfg.drawdownPercent.coerceIn(0.05, 0.95)
            it[Keys.CRYPTO_HALVING_FLOOR_YEARS] = cfg.floorHoldYears.coerceIn(0.25, 8.0)
            it[Keys.TARGET_ALLOCATION_ENABLED] = restored.targetAllocationEnabled
            AssetClass.entries.forEach { ac ->
                val w = restored.targetAllocations[ac]
                    ?: UserPreferences.DEFAULT_TARGET_ALLOCATIONS[ac]
                    ?: 0.0
                it[Keys.targetAllocationKey(ac)] = w.coerceIn(0.0, 100.0)
            }
            val n = restored.notifications
            it[Keys.NOTIF_ENABLED] = n.enabled
            it[Keys.NOTIF_EOD_ENABLED] = n.eodSummaryEnabled
            it[Keys.NOTIF_EOD_MIN_MOVE_PCT] = n.eodMinMovePercent.coerceIn(0.0, 20.0)
            it[Keys.NOTIF_TREND_ENABLED] = n.trendAlertsEnabled
            it[Keys.NOTIF_ASSET_MOVE_PCT] = n.singleAssetMoveThresholdPercent.coerceIn(1.0, 50.0)
            it[Keys.NOTIF_VESTING_ENABLED] = n.vestingRemindersEnabled
            it[Keys.NOTIF_DRIFT_ENABLED] = n.rebalanceDriftEnabled
            it[Keys.NOTIF_DRIFT_THRESHOLD_PCT] = n.rebalanceDriftThresholdPercent.coerceIn(1.0, 50.0)
            it[Keys.NOTIF_FX_ENABLED] = n.fxAlertEnabled
            it[Keys.NOTIF_FX_ABOVE] = n.fxAlertAboveRate.coerceAtLeast(0.0)
            it[Keys.NOTIF_FX_BELOW] = n.fxAlertBelowRate.coerceAtLeast(0.0)
            it[Keys.NOTIF_QUIET_ENABLED] = n.quietHoursEnabled
            it[Keys.NOTIF_QUIET_START_HOUR] = n.quietHoursStartHour.coerceIn(0, 23)
            it[Keys.NOTIF_QUIET_END_HOUR] = n.quietHoursEndHour.coerceIn(0, 23)
            it[Keys.NOTIF_VAULT_TICKER_ALERTS] = n.vaultPublicTickerAlertsEnabled
            it[Keys.SAMPLE_BANNER_DISMISSED] = true
        }
    }

    suspend fun recordEodSync(timestampMs: Long, marketDateIso: String) {
        context.meridianDataStore.edit {
            it[Keys.LAST_EOD_SYNC_EPOCH_MS] = timestampMs
            it[Keys.LAST_EOD_SYNC_MARKET_DATE] = marketDateIso
        }
    }
}
