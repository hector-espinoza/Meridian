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
import androidx.datastore.preferences.preferencesDataStore
import com.meridian.finance.domain.model.AccentPalette
import com.meridian.finance.domain.model.CryptoHalvingConfig
import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.ThemeMode
import com.meridian.finance.domain.model.UserPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.meridianDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "meridian_ui_preferences"
)

/**
 * Persists strictly non-sensitive display and sync preferences in Jetpack DataStore.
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

        val INCLUDE_VESTING_DASHBOARD = booleanPreferencesKey("include_vesting_dashboard")
        val INCLUDE_VESTING_FORECAST = booleanPreferencesKey("include_vesting_forecast")
        val INCLUDE_REAL_ESTATE_DASHBOARD = booleanPreferencesKey("include_real_estate_dashboard")
        val INCLUDE_REAL_ESTATE_FORECAST = booleanPreferencesKey("include_real_estate_forecast")
        val EQUITY_MEAN_REVERSION = booleanPreferencesKey("equity_mean_reversion")
        val REAL_ESTATE_STABILIZATION = booleanPreferencesKey("real_estate_stabilization")

        val CRYPTO_HALVING_ENABLED = booleanPreferencesKey("crypto_halving_enabled")
        val CRYPTO_HALVING_START_YEAR = intPreferencesKey("crypto_halving_start_year")
        val CRYPTO_HALVING_START_MONTH = intPreferencesKey("crypto_halving_start_month")
        val CRYPTO_HALVING_MULTIPLIER = doublePreferencesKey("crypto_halving_multiplier")
        val CRYPTO_HALVING_PEAK_YEARS = doublePreferencesKey("crypto_halving_peak_years")
        val CRYPTO_HALVING_DRAWDOWN_PCT = doublePreferencesKey("crypto_halving_drawdown_pct")
        val CRYPTO_HALVING_FLOOR_YEARS = doublePreferencesKey("crypto_halving_floor_years")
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
            includeVestingInDashboard = prefs[Keys.INCLUDE_VESTING_DASHBOARD] ?: false,
            includeVestingInForecast = prefs[Keys.INCLUDE_VESTING_FORECAST] ?: true,
            includeRealEstateInDashboard = prefs[Keys.INCLUDE_REAL_ESTATE_DASHBOARD] ?: true,
            includeRealEstateInForecast = prefs[Keys.INCLUDE_REAL_ESTATE_FORECAST] ?: true,
            equityMeanReversionEnabled = prefs[Keys.EQUITY_MEAN_REVERSION] ?: true,
            realEstateStabilizationEnabled = prefs[Keys.REAL_ESTATE_STABILIZATION] ?: true,
            cryptoHalvingConfig = halving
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

    suspend fun setIncludeVestingInDashboard(include: Boolean) {
        context.meridianDataStore.edit { it[Keys.INCLUDE_VESTING_DASHBOARD] = include }
    }

    suspend fun setIncludeVestingInForecast(include: Boolean) {
        context.meridianDataStore.edit { it[Keys.INCLUDE_VESTING_FORECAST] = include }
    }

    suspend fun setIncludeRealEstateInDashboard(include: Boolean) {
        context.meridianDataStore.edit { it[Keys.INCLUDE_REAL_ESTATE_DASHBOARD] = include }
    }

    suspend fun setIncludeRealEstateInForecast(include: Boolean) {
        context.meridianDataStore.edit { it[Keys.INCLUDE_REAL_ESTATE_FORECAST] = include }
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

    suspend fun restoreFromBackup(restored: UserPreferences) {
        context.meridianDataStore.edit {
            it[Keys.THEME_MODE] = restored.themeMode.name
            it[Keys.ACCENT_PALETTE] = restored.accentPalette.name
            val target = if (restored.targetCurrency == CurrencyCode.USD) CurrencyCode.MXN else restored.targetCurrency
            it[Keys.TARGET_CURRENCY] = target.code
            it[Keys.CONVERT_TO_TARGET_CURRENCY] = restored.convertToTargetCurrency
            it[Keys.HIDE_BALANCES] = restored.hideBalances
            it[Keys.INCLUDE_VESTING_DASHBOARD] = restored.includeVestingInDashboard
            it[Keys.INCLUDE_VESTING_FORECAST] = restored.includeVestingInForecast
            it[Keys.INCLUDE_REAL_ESTATE_DASHBOARD] = restored.includeRealEstateInDashboard
            it[Keys.INCLUDE_REAL_ESTATE_FORECAST] = restored.includeRealEstateInForecast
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
