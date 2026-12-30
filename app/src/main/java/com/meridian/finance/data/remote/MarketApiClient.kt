package com.meridian.finance.data.remote

import com.meridian.finance.domain.calculator.PortfolioCalculator
import com.meridian.finance.domain.model.AssetClass
import com.meridian.finance.domain.model.AssetLookupResult
import com.meridian.finance.domain.model.DailyCloseRecord
import com.meridian.finance.domain.model.IntradayPoint
import com.meridian.finance.domain.model.LiveQuote
import com.meridian.finance.domain.model.PropertyCountry
import com.meridian.finance.domain.model.RealEstateLookupResult
import com.meridian.finance.domain.model.TickerSuggestion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * Public, key-free market data client using Yahoo Finance chart/search endpoints
 * and Frankfurter (ECB) daily FX rates. No credentials or API keys required.
 */
class MarketApiClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val marketZone = ZoneId.of("America/New_York")

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private val YAHOO_HOSTS = listOf(
            "https://query1.finance.yahoo.com",
            "https://query2.finance.yahoo.com"
        )
    }

    /**
     * Searches public tickers via Yahoo Finance autocomplete.
     */
    suspend fun searchTickers(query: String): List<TickerSuggestion> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 1) return@withContext emptyList()
        val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())

        val body = executeYahooGet("/v1/finance/search?q=$encoded&quotesCount=6&newsCount=0")
            ?: return@withContext emptyList()

        runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val quotes = root["quotes"]?.jsonArray ?: return@runCatching emptyList()
            quotes.mapNotNull { elem ->
                val obj = elem.jsonObject
                val symbol = obj["symbol"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val name = obj["shortname"]?.jsonPrimitive?.content
                    ?: obj["longname"]?.jsonPrimitive?.content
                    ?: symbol
                val exchange = obj["exchDisp"]?.jsonPrimitive?.content
                    ?: obj["exchange"]?.jsonPrimitive?.content
                    ?: ""
                val quoteType = obj["quoteType"]?.jsonPrimitive?.content?.uppercase(Locale.US) ?: ""
                val assetClass = when (quoteType) {
                    "CRYPTOCURRENCY" -> AssetClass.CRYPTO
                    "BOND", "MUTUALFUND" -> AssetClass.BOND_CUSTOM
                    else -> AssetClass.STOCK_ETF
                }
                TickerSuggestion(
                    symbol = symbol.uppercase(Locale.US),
                    name = name,
                    exchange = exchange,
                    assetClass = assetClass
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Live web query that resolves an asset's latest price, full display name, and computes
     * its average projected annual earnings rate (trailing multi-year CAGR) from live 5Y market data.
     */
    suspend fun lookupAssetAndProjection(
        rawSymbol: String,
        preferredClass: AssetClass
    ): AssetLookupResult = withContext(Dispatchers.IO) {
        val normalized = normalizeSymbol(rawSymbol, preferredClass)

        if (!preferredClass.isMarketTracked) {
            return@withContext AssetLookupResult(
                symbol = normalized,
                name = rawSymbol.trim().ifBlank { preferredClass.displayName },
                assetClass = preferredClass,
                currentPriceUsd = 1.0,
                projectedAnnualRate = preferredClass.defaultAnnualRate,
                rateSource = "Default ${preferredClass.shortLabel} benchmark",
                isLiveQuery = false
            )
        }

        val encoded = URLEncoder.encode(normalized, StandardCharsets.UTF_8.name())
        val body = executeYahooGet("/v8/finance/chart/$encoded?range=5y&interval=1wk")

        if (body != null) {
            val parsed = parseProjectionChart(body, normalized, preferredClass)
            if (parsed != null) return@withContext parsed
        }

        AssetLookupResult(
            symbol = normalized,
            name = normalized,
            assetClass = preferredClass,
            currentPriceUsd = 0.0,
            projectedAnnualRate = preferredClass.defaultAnnualRate,
            rateSource = "Offline ${preferredClass.shortLabel} benchmark",
            isLiveQuery = false
        )
    }

    /**
     * Fetches ephemeral live quote and 1D intraday points (never persisted to Room).
     */
    suspend fun fetchLiveQuoteAndIntraday(symbol: String): Pair<LiveQuote, List<IntradayPoint>>? =
        withContext(Dispatchers.IO) {
            val normalized = symbol.trim().uppercase(Locale.US)
            val encoded = URLEncoder.encode(normalized, StandardCharsets.UTF_8.name())
            val body = executeYahooGet("/v8/finance/chart/$encoded?range=1d&interval=5m")
                ?: return@withContext null

            runCatching {
                val resultObj = extractFirstChartResult(body) ?: return@runCatching null
                val meta = resultObj["meta"]?.jsonObject ?: return@runCatching null

                val regularPrice = meta["regularMarketPrice"]?.jsonPrimitive?.doubleOrNull
                val prevClose = meta["chartPreviousClose"]?.jsonPrimitive?.doubleOrNull
                    ?: meta["previousClose"]?.jsonPrimitive?.doubleOrNull
                    ?: regularPrice
                    ?: return@runCatching null

                val timestamps = resultObj["timestamp"]?.jsonArray
                val closes = extractCloses(resultObj)

                val intradayPoints = mutableListOf<IntradayPoint>()
                if (timestamps != null && closes != null) {
                    val count = minOf(timestamps.size, closes.size)
                    for (i in 0 until count) {
                        val tsSec = timestamps[i].jsonPrimitive.longOrNull ?: continue
                        val close = closes[i].jsonPrimitive.doubleOrNull ?: continue
                        if (close > 0.0) {
                            intradayPoints.add(
                                IntradayPoint(
                                    timestampEpochMs = tsSec * 1000L,
                                    priceUsd = close
                                )
                            )
                        }
                    }
                }

                val latestPrice = regularPrice
                    ?: intradayPoints.lastOrNull()?.priceUsd
                    ?: prevClose

                val marketState = meta["marketState"]?.jsonPrimitive?.content ?: "REGULAR"
                val quote = LiveQuote(
                    symbol = normalized,
                    priceUsd = latestPrice,
                    previousCloseUsd = prevClose,
                    marketState = marketState,
                    fetchedAtEpochMs = System.currentTimeMillis()
                )
                Pair(quote, intradayPoints)
            }.getOrNull()
        }

    /**
     * Fetches closed-market daily EOD history for Room persistence.
     * Strictly excludes any bar after [lastCompletedMarketDay] so live/intraday data is never stored.
     */
    suspend fun fetchClosedEodHistory(
        symbol: String,
        range: String = "5y",
        now: Instant = Instant.now()
    ): List<DailyCloseRecord> = withContext(Dispatchers.IO) {
        val normalized = symbol.trim().uppercase(Locale.US)
        val encoded = URLEncoder.encode(normalized, StandardCharsets.UTF_8.name())
        val body = executeYahooGet("/v8/finance/chart/$encoded?range=$range&interval=1d")
            ?: return@withContext emptyList()

        val lastClosedEpochDay = PortfolioCalculator.lastCompletedMarketDay(now).toEpochDay()

        runCatching {
            val resultObj = extractFirstChartResult(body) ?: return@runCatching emptyList()
            val timestamps = resultObj["timestamp"]?.jsonArray ?: return@runCatching emptyList()
            val closes = extractCloses(resultObj) ?: return@runCatching emptyList()

            val byDay = LinkedHashMap<Long, DailyCloseRecord>()
            val count = minOf(timestamps.size, closes.size)
            for (i in 0 until count) {
                val tsSec = timestamps[i].jsonPrimitive.longOrNull ?: continue
                val close = closes[i].jsonPrimitive.doubleOrNull ?: continue
                if (close <= 0.0) continue

                val barDate = ZonedDateTime.ofInstant(Instant.ofEpochSecond(tsSec), marketZone).toLocalDate()
                val epochDay = barDate.toEpochDay()

                // Guardrail: never persist live/unclosed session data to Room
                if (epochDay <= lastClosedEpochDay) {
                    byDay[epochDay] = DailyCloseRecord(
                        symbol = normalized,
                        epochDay = epochDay,
                        closePriceUsd = close
                    )
                }
            }
            byDay.values.sortedBy { it.epochDay }
        }.getOrDefault(emptyList())
    }

    /**
     * Fetches live USD-based FX conversion rates from public key-free endpoints
     * (ExchangeRate-API primary, Frankfurter ECB v1 fallback).
     */
    suspend fun fetchUsdFxRates(): Pair<Map<String, Double>, String>? = withContext(Dispatchers.IO) {
        val endpoints = listOf(
            "https://open.er-api.com/v6/latest/USD" to "Live FX",
            "https://api.frankfurter.dev/v1/latest?base=USD" to "Live ECB"
        )
        for ((url, sourceLabel) in endpoints) {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()

            val parsed = runCatching {
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@runCatching null
                    val raw = response.body?.string() ?: return@runCatching null
                    val root = json.parseToJsonElement(raw).jsonObject
                    val ratesObj = root["rates"]?.jsonObject ?: return@runCatching null
                    val map = mutableMapOf("USD" to 1.0)
                    ratesObj.forEach { (code, value) ->
                        value.jsonPrimitive.doubleOrNull?.let { rate ->
                            if (rate > 0.0) map[code.uppercase(Locale.US)] = rate
                        }
                    }
                    if (map.size > 1) Pair(map.toMap(), sourceLabel) else null
                }
            }.getOrNull()

            if (parsed != null) return@withContext parsed
        }
        null
    }

    /**
     * Fetches closed-market daily USD -> [currencyCode] historical FX rates (e.g. `MXN=X`, `EUR=X`)
     * for accurate historical multi-currency portfolio charts.
     */
    suspend fun fetchHistoricalFxRates(
        currencyCode: String,
        range: String = "5y",
        now: Instant = Instant.now()
    ): List<com.meridian.finance.domain.model.DailyFxRecord> = withContext(Dispatchers.IO) {
        val code = currencyCode.trim().uppercase(Locale.US)
        if (code == "USD" || code.isBlank()) return@withContext emptyList()
        val records = fetchClosedEodHistory(symbol = "$code=X", range = range, now = now)
        records.map {
            com.meridian.finance.domain.model.DailyFxRecord(
                currencyCode = code,
                epochDay = it.epochDay,
                rateFromUsd = it.closePriceUsd
            )
        }
    }

    private fun parseProjectionChart(
        body: String,
        symbol: String,
        preferredClass: AssetClass
    ): AssetLookupResult? = runCatching {
        val resultObj = extractFirstChartResult(body) ?: return@runCatching null
        val meta = resultObj["meta"]?.jsonObject ?: return@runCatching null
        val name = meta["shortName"]?.jsonPrimitive?.content
            ?: meta["longName"]?.jsonPrimitive?.content
            ?: symbol

        val instrumentType = meta["instrumentType"]?.jsonPrimitive?.content?.uppercase(Locale.US) ?: ""
        val detectedClass = when {
            instrumentType == "CRYPTOCURRENCY" || symbol.endsWith("-USD") -> AssetClass.CRYPTO
            else -> preferredClass
        }

        val timestamps = resultObj["timestamp"]?.jsonArray
        val closes = extractAdjClosesOrCloses(resultObj)
        val validPoints = mutableListOf<Pair<Long, Double>>()
        if (timestamps != null && closes != null) {
            val count = minOf(timestamps.size, closes.size)
            for (i in 0 until count) {
                val ts = timestamps[i].jsonPrimitive.longOrNull ?: continue
                val close = closes[i].jsonPrimitive.doubleOrNull ?: continue
                if (close > 0.0) validPoints.add(ts to close)
            }
        }

        val latestPrice = meta["regularMarketPrice"]?.jsonPrimitive?.doubleOrNull
            ?: validPoints.lastOrNull()?.second
            ?: 0.0

        var projectedRate = detectedClass.defaultAnnualRate
        var rateSource = "Default ${detectedClass.shortLabel} benchmark"

        if (validPoints.size >= 12) {
            val first = validPoints.first()
            val last = validPoints.last()
            val years = max(0.0, (last.first - first.first).toDouble() / (365.25 * 86400.0))
            if (years >= 0.5) {
                projectedRate = PortfolioCalculator.computeProjectedCagr(
                    startPrice = first.second,
                    endPrice = last.second,
                    years = years,
                    fallback = detectedClass.defaultAnnualRate
                )
                val formattedYears = if (years >= 4.7) "5Y" else String.format(Locale.US, "%.1fY", years)
                rateSource = "Live $formattedYears market CAGR"
            }
        }

        AssetLookupResult(
            symbol = symbol,
            name = name,
            assetClass = detectedClass,
            currentPriceUsd = latestPrice,
            projectedAnnualRate = projectedRate,
            rateSource = rateSource,
            isLiveQuery = true
        )
    }.getOrNull()

    private fun extractFirstChartResult(body: String): JsonObject? {
        val root = json.parseToJsonElement(body).jsonObject
        val chart = root["chart"]?.jsonObject ?: return null
        val results = chart["result"]?.jsonArray ?: return null
        return results.firstOrNull()?.jsonObject
    }

    private fun extractCloses(resultObj: JsonObject): JsonArray? {
        val indicators = resultObj["indicators"]?.jsonObject ?: return null
        val quotes = indicators["quote"]?.jsonArray ?: return null
        return quotes.firstOrNull()?.jsonObject?.get("close")?.jsonArray
    }

    private fun extractAdjClosesOrCloses(resultObj: JsonObject): JsonArray? {
        val indicators = resultObj["indicators"]?.jsonObject ?: return null
        val adjClose = indicators["adjclose"]?.jsonArray
            ?.firstOrNull()?.jsonObject?.get("adjclose")?.jsonArray
        return adjClose ?: extractCloses(resultObj)
    }

    private fun executeYahooGet(path: String): String? {
        for (host in YAHOO_HOSTS) {
            val request = Request.Builder()
                .url(host + path)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()
            val responseBody = runCatching {
                httpClient.newCall(request).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull()
            if (!responseBody.isNullOrBlank()) return responseBody
        }
        return null
    }

    /**
     * Public, key-free Real Estate address verification & valuation lookup:
     * 1. Normalizes US or Mexico addresses via OpenStreetMap Nominatim (public, no API key).
     * 2. For US addresses with a 5-digit ZIP code, queries US Census ACS 5-Year (`B25077_001E`)
     *    for the ZIP-code median owner-occupied home valuation (USD).
     * 3. Whenever public valuation data isn't available (including Mexico addresses or offline),
     *    gracefully returns `isPublicEstimateAvailable = false` so the UI prompts the user for
     *    their estimated property market value while pre-filling the country's appreciation rate.
     */
    suspend fun lookupRealEstateValuation(
        rawAddress: String,
        country: PropertyCountry
    ): RealEstateLookupResult = withContext(Dispatchers.IO) {
        val trimmed = rawAddress.trim()
        val cc = country.code.lowercase(Locale.US)

        var normalizedAddress = trimmed
        var postalCode = extractPostalCode(trimmed, country)
        var cityOrNeighborhood: String? = null
        var roadLabel: String? = null
        var geocoded = false

        if (trimmed.isNotEmpty()) {
            val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name())
            val nomUrl = "https://nominatim.openstreetmap.org/search?q=$encoded&countrycodes=$cc&format=json&addressdetails=1&limit=1"
            val nomReq = Request.Builder()
                .url(nomUrl)
                .header("User-Agent", "MeridianFinanceAndroid/0.3 (personal-finance-tracker)")
                .header("Accept", "application/json")
                .build()

            runCatching {
                httpClient.newCall(nomReq).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching
                    val body = resp.body?.string() ?: return@runCatching
                    val arr = json.parseToJsonElement(body).jsonArray
                    val first = arr.firstOrNull()?.jsonObject ?: return@runCatching
                    geocoded = true
                    first["display_name"]?.jsonPrimitive?.content?.let { normalizedAddress = it }
                    val addr = first["address"]?.jsonObject
                    if (addr != null) {
                        val house = addr["house_number"]?.jsonPrimitive?.content
                        val road = addr["road"]?.jsonPrimitive?.content
                        roadLabel = listOfNotNull(house, road).joinToString(" ").takeIf { it.isNotBlank() }
                        cityOrNeighborhood = addr["city"]?.jsonPrimitive?.content
                            ?: addr["town"]?.jsonPrimitive?.content
                            ?: addr["suburb"]?.jsonPrimitive?.content
                            ?: addr["municipality"]?.jsonPrimitive?.content
                            ?: addr["state"]?.jsonPrimitive?.content
                        val foundPostcode = addr["postcode"]?.jsonPrimitive?.content
                        if (!foundPostcode.isNullOrBlank()) {
                            postalCode = extractPostalCode(foundPostcode, country) ?: foundPostcode.trim()
                        }
                    }
                }
            }
        }

        val suggestedName = when {
            !roadLabel.isNullOrBlank() && !cityOrNeighborhood.isNullOrBlank() ->
                "$roadLabel, $cityOrNeighborhood"
            !cityOrNeighborhood.isNullOrBlank() ->
                "Property in $cityOrNeighborhood"
            trimmed.isNotBlank() -> trimmed.take(42)
            else -> "${country.shortLabel} Property"
        }

        val suggestedSymbol = buildPropertySymbol(country, postalCode, cityOrNeighborhood)

        // Query public US Census ACS 5-Year median home value for US 5-digit ZIP codes
        val zip = postalCode
        if (country == PropertyCountry.US && zip != null && zip.matches(Regex("\\d{5}"))) {
            val censusVal = fetchUsCensusZipMedianHomeValue(zip)
            if (censusVal != null && censusVal > 10_000.0) {
                return@withContext RealEstateLookupResult(
                    normalizedAddress = normalizedAddress,
                    suggestedName = suggestedName,
                    suggestedSymbol = suggestedSymbol,
                    country = country,
                    postalCode = zip,
                    estimatedMarketValueUsd = censusVal,
                    defaultAnnualAppreciationRate = country.defaultAppreciationRate,
                    valuationSource = "US Census ACS ZIP $zip median",
                    isPublicEstimateAvailable = true,
                    note = "Loaded US Census median home valuation for ZIP $zip. You can refine this to your specific property's estimated market value."
                )
            }
        }

        val note = when {
            country == PropertyCountry.MX && geocoded ->
                "Address located in Mexico. Public per-address valuation data isn't available for Mexico — please enter your estimated property market value (USD) below."
            country == PropertyCountry.MX ->
                "Public per-address valuation data isn't available for Mexico — please enter your estimated property market value (USD) below."
            geocoded ->
                "Address verified, but no public ZIP-level valuation was returned. Please enter your estimated property market value (USD) below."
            else ->
                "Public valuation data isn't available for this address right now — please enter your estimated property market value (USD) below."
        }

        RealEstateLookupResult(
            normalizedAddress = normalizedAddress,
            suggestedName = suggestedName,
            suggestedSymbol = suggestedSymbol,
            country = country,
            postalCode = postalCode,
            estimatedMarketValueUsd = null,
            defaultAnnualAppreciationRate = country.defaultAppreciationRate,
            valuationSource = country.appreciationSource,
            isPublicEstimateAvailable = false,
            note = note
        )
    }

    private fun fetchUsCensusZipMedianHomeValue(zip5: String): Double? {
        val url = "https://api.census.gov/data/2023/acs/acs5?get=B25077_001E,NAME&for=zip+code+tabulation+area:$zip5"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "MeridianFinanceAndroid/0.3 (personal-finance-tracker)")
            .header("Accept", "application/json")
            .build()
        return runCatching {
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val raw = resp.body?.string() ?: return@runCatching null
                val rows = json.parseToJsonElement(raw).jsonArray
                if (rows.size < 2) return@runCatching null
                val dataRow = rows[1].jsonArray
                val valueStr = dataRow.firstOrNull()?.jsonPrimitive?.content ?: return@runCatching null
                val parsed = valueStr.toDoubleOrNull() ?: return@runCatching null
                if (parsed > 0.0) parsed else null
            }
        }.getOrNull()
    }

    private fun extractPostalCode(text: String, country: PropertyCountry): String? {
        val match = Regex("\\b(\\d{5})(?:-\\d{4})?\\b").find(text)
        return match?.groupValues?.getOrNull(1)
    }

    private fun buildPropertySymbol(
        country: PropertyCountry,
        postalCode: String?,
        city: String?
    ): String {
        val prefix = if (country == PropertyCountry.MX) "MX" else "RE"
        val suffix = when {
            !postalCode.isNullOrBlank() -> postalCode.filter { it.isLetterOrDigit() }.take(5)
            !city.isNullOrBlank() -> city.filter { it.isLetter() }.uppercase(Locale.US).take(4)
            else -> "HOME"
        }
        return "$prefix-${suffix.ifBlank { "HOME" }}"
    }

    private fun normalizeSymbol(raw: String, assetClass: AssetClass): String {
        val cleaned = raw.trim().uppercase(Locale.US)
        return if (assetClass == AssetClass.CRYPTO && cleaned.isNotEmpty() && !cleaned.contains("-")) {
            "$cleaned-USD"
        } else {
            cleaned
        }
    }
}
