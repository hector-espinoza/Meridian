package com.meridian.finance.data.repository

import com.meridian.finance.domain.model.CurrencyCode
import com.meridian.finance.domain.model.IntradayPoint
import com.meridian.finance.domain.model.LiveQuote
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/**
 * Strictly ephemeral in-memory store for live quotes, intraday chart series, and live FX rates.
 * None of this volatile data is persisted to disk until the market closes and the daily EOD
 * sync worker writes official closing candles to Room.
 */
class LiveMarketMemoryStore {

    private val _liveQuotes = MutableStateFlow<Map<String, LiveQuote>>(emptyMap())
    val liveQuotes: StateFlow<Map<String, LiveQuote>> = _liveQuotes.asStateFlow()

    private val _intradaySeries = MutableStateFlow<Map<String, List<IntradayPoint>>>(emptyMap())
    val intradaySeries: StateFlow<Map<String, List<IntradayPoint>>> = _intradaySeries.asStateFlow()

    private val _fxRatesFromUsd = MutableStateFlow(
        CurrencyCode.entries.associate { it.code to it.fallbackRateFromUsd }
    )
    val fxRatesFromUsd: StateFlow<Map<String, Double>> = _fxRatesFromUsd.asStateFlow()

    private val _fxLiveLoaded = MutableStateFlow(false)
    val fxLiveLoaded: StateFlow<Boolean> = _fxLiveLoaded.asStateFlow()

    private val _fxSource = MutableStateFlow("Cached")
    val fxSource: StateFlow<String> = _fxSource.asStateFlow()

    private val _lastLiveRefreshEpochMs = MutableStateFlow(0L)
    val lastLiveRefreshEpochMs: StateFlow<Long> = _lastLiveRefreshEpochMs.asStateFlow()

    fun updateLiveQuote(symbol: String, quote: LiveQuote, intraday: List<IntradayPoint>) {
        val key = symbol.uppercase(Locale.US)
        _liveQuotes.update { it + (key to quote) }
        if (intraday.isNotEmpty()) {
            _intradaySeries.update { it + (key to intraday) }
        }
        _lastLiveRefreshEpochMs.value = System.currentTimeMillis()
    }

    fun updateFxRates(rates: Map<String, Double>, source: String = "Live FX") {
        if (rates.isNotEmpty()) {
            _fxRatesFromUsd.update { current -> current + rates + ("USD" to 1.0) }
            _fxLiveLoaded.value = true
            _fxSource.value = source
            _lastLiveRefreshEpochMs.value = System.currentTimeMillis()
        }
    }

    fun clearLiveData() {
        _liveQuotes.value = emptyMap()
        _intradaySeries.value = emptyMap()
        _lastLiveRefreshEpochMs.value = 0L
    }
}
