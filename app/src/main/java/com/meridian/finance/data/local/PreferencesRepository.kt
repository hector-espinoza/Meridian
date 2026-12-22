package com.meridian.finance.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.meridian.finance.domain.model.AccentPalette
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
    }

    val preferences: Flow<UserPreferences> = context.meridianDataStore.data.map { prefs ->
        val parsedTarget = prefs[Keys.TARGET_CURRENCY]
            ?.let { code -> CurrencyCode.conversionTargets.firstOrNull { it.code == code } }
            ?: CurrencyCode.MXN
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
            lastEodSyncMarketDate = prefs[Keys.LAST_EOD_SYNC_MARKET_DATE] ?: ""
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

    suspend fun recordEodSync(timestampMs: Long, marketDateIso: String) {
        context.meridianDataStore.edit {
            it[Keys.LAST_EOD_SYNC_EPOCH_MS] = timestampMs
            it[Keys.LAST_EOD_SYNC_MARKET_DATE] = marketDateIso
        }
    }
}
