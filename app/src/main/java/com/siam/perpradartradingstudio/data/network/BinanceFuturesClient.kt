package com.siam.perpradartradingstudio.data.network

import com.siam.perpradartradingstudio.data.model.ExchangeInfoResponse
import com.siam.perpradartradingstudio.data.model.ExchangeSymbolInfo
import com.siam.perpradartradingstudio.data.model.GlobalLongShortRatioResponse
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.OpenInterestHistResponse
import com.siam.perpradartradingstudio.data.model.OpenInterestResponse
import com.siam.perpradartradingstudio.data.model.PremiumIndexResponse
import com.siam.perpradartradingstudio.data.model.Ticker24hrResponse
import com.siam.perpradartradingstudio.data.model.Timeframe
import com.siam.perpradartradingstudio.data.model.TopTraderLongShortRatioResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

data class SymbolTelemetryBundle(
    val premiumIndex: PremiumIndexResponse?,
    val liveOpenInterest: OpenInterestResponse?,
    val openInterestHist: List<OpenInterestHistResponse>,
    val globalLongShort: List<GlobalLongShortRatioResponse>,
    val topTraderPosition: List<TopTraderLongShortRatioResponse>,
    val klines: List<KlineCandle>
)

class BinanceFuturesClient(
    val rateLimiter: BinanceRateLimiter = BinanceRateLimiter(),
    private val baseUrl: String = "https://fapi.binance.com",
    okHttpClient: OkHttpClient? = null
) {
    companion object {
        const val EXCHANGE_INFO_TTL_MS = 30 * 60_000L
        const val DEFAULT_KLINES_LIMIT = 200
        const val DEFAULT_HISTORY_LIMIT = 200

        fun futuresDataPeriodFor(timeframe: String): String {
            val normalized = timeframe.trim().lowercase(Locale.US)
            return when (normalized) {
                "1m" -> "5m"
                "5m", "15m", "30m", "1h", "4h", "1d" -> normalized
                else -> "5m"
            }
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    private val client: OkHttpClient = okHttpClient ?: OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 12 })
        .addInterceptor(rateLimiter.interceptor)
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    val exchangeInfoCache = ExchangeInfoCache()

    @Volatile
    private var cachedPerpSymbols: List<ExchangeSymbolInfo> = emptyList()

    @Volatile
    private var exchangeInfoFetchedAtMs: Long = 0L

    suspend fun getPerpetualUsdtSymbols(forceRefresh: Boolean = false): List<ExchangeSymbolInfo> {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedPerpSymbols.isNotEmpty() &&
            (now - exchangeInfoFetchedAtMs) < EXCHANGE_INFO_TTL_MS &&
            exchangeInfoCache.hasCachedRules()
        ) {
            return cachedPerpSymbols
        }

        val body = executeGet("$baseUrl/fapi/v1/exchangeInfo")
        exchangeInfoCache.updateFromJson(body, now)
        val decoded = json.decodeFromString<ExchangeInfoResponse>(body)
        val filtered = decoded.symbols.filter {
            it.contractType == "PERPETUAL" &&
                it.status == "TRADING" &&
                it.quoteAsset == "USDT"
        }.sortedBy { it.symbol }

        cachedPerpSymbols = filtered
        exchangeInfoFetchedAtMs = now
        return filtered
    }

    suspend fun fetchTickers24hr(): List<Ticker24hrResponse> {
        val body = executeGet("$baseUrl/fapi/v1/ticker/24hr")
        return json.decodeFromString(body)
    }

    suspend fun fetchSymbolTelemetry(
        symbol: String,
        timeframe: String,
        klineLimit: Int = DEFAULT_KLINES_LIMIT,
        historyLimit: Int = DEFAULT_HISTORY_LIMIT
    ): SymbolTelemetryBundle = coroutineScope {
        val klinesDeferred = async { fetchKlines(symbol, timeframe, klineLimit) }
        val premDeferred = async { runCatchingNonCancellable { fetchPremiumIndex(symbol) } }
        val oiDeferred = async { runCatchingNonCancellable { fetchOpenInterest(symbol) } }
        val oiHistDeferred = async { runCatchingNonCancellable { fetchOpenInterestHist(symbol, timeframe, historyLimit) } ?: emptyList() }
        val globalLsDeferred = async { runCatchingNonCancellable { fetchGlobalLongShort(symbol, timeframe, historyLimit) } ?: emptyList() }
        val topPosDeferred = async { runCatchingNonCancellable { fetchTopTraderPosition(symbol, timeframe, historyLimit) } ?: emptyList() }

        SymbolTelemetryBundle(
            premiumIndex = premDeferred.await(),
            liveOpenInterest = oiDeferred.await(),
            openInterestHist = oiHistDeferred.await(),
            globalLongShort = globalLsDeferred.await(),
            topTraderPosition = topPosDeferred.await(),
            klines = klinesDeferred.await()
        )
    }

    private inline fun <T> runCatchingNonCancellable(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    suspend fun fetchPremiumIndex(symbol: String): PremiumIndexResponse {
        val body = executeGet("$baseUrl/fapi/v1/premiumIndex?symbol=$symbol")
        return json.decodeFromString(body)
    }

    suspend fun fetchOpenInterest(symbol: String): OpenInterestResponse {
        val body = executeGet("$baseUrl/fapi/v1/openInterest?symbol=$symbol")
        return json.decodeFromString(body)
    }

    suspend fun fetchOpenInterestHist(
        symbol: String,
        timeframe: String,
        limit: Int = DEFAULT_HISTORY_LIMIT
    ): List<OpenInterestHistResponse> {
        val period = futuresDataPeriodFor(timeframe)
        val safeLimit = limit.coerceIn(1, 500)
        val body = executeGet("$baseUrl/futures/data/openInterestHist?symbol=$symbol&period=$period&limit=$safeLimit")
        return json.decodeFromString(body)
    }

    suspend fun fetchGlobalLongShort(
        symbol: String,
        timeframe: String,
        limit: Int = DEFAULT_HISTORY_LIMIT
    ): List<GlobalLongShortRatioResponse> {
        val period = futuresDataPeriodFor(timeframe)
        val safeLimit = limit.coerceIn(1, 500)
        val body = executeGet("$baseUrl/futures/data/globalLongShortAccountRatio?symbol=$symbol&period=$period&limit=$safeLimit")
        return json.decodeFromString(body)
    }

    suspend fun fetchTopTraderPosition(
        symbol: String,
        timeframe: String,
        limit: Int = DEFAULT_HISTORY_LIMIT
    ): List<TopTraderLongShortRatioResponse> {
        val period = futuresDataPeriodFor(timeframe)
        val safeLimit = limit.coerceIn(1, 500)
        val body = executeGet("$baseUrl/futures/data/topLongShortPositionRatio?symbol=$symbol&period=$period&limit=$safeLimit")
        return json.decodeFromString(body)
    }

    suspend fun fetchKlines(
        symbol: String,
        timeframe: String,
        limit: Int = DEFAULT_KLINES_LIMIT
    ): List<KlineCandle> {
        val interval = Timeframe.fromApi(timeframe).apiValue
        val safeLimit = limit.coerceIn(1, 500)
        val body = executeGet("$baseUrl/fapi/v1/klines?symbol=$symbol&interval=$interval&limit=$safeLimit")
        val root: JsonArray = json.parseToJsonElement(body).jsonArray
        return root.mapNotNull { elem ->
            val arr = elem.jsonArray
            if (arr.size < 11) return@mapNotNull null
            KlineCandle(
                openTime = arr[0].jsonPrimitive.content.toLongOrNull() ?: 0L,
                open = arr[1].jsonPrimitive.content.toDoubleOrNull() ?: 0.0,
                high = arr[2].jsonPrimitive.content.toDoubleOrNull() ?: 0.0,
                low = arr[3].jsonPrimitive.content.toDoubleOrNull() ?: 0.0,
                close = arr[4].jsonPrimitive.content.toDoubleOrNull() ?: 0.0,
                volume = arr[5].jsonPrimitive.content.toDoubleOrNull() ?: 0.0,
                closeTime = arr[6].jsonPrimitive.content.toLongOrNull() ?: 0L,
                quoteVolume = arr[7].jsonPrimitive.content.toDoubleOrNull() ?: 0.0,
                trades = arr[8].jsonPrimitive.content.toLongOrNull() ?: 0L,
                takerBuyBaseVolume = arr[9].jsonPrimitive.content.toDoubleOrNull() ?: 0.0,
                takerBuyQuoteVolume = arr[10].jsonPrimitive.content.toDoubleOrNull() ?: 0.0
            )
        }
    }

    private suspend fun executeGet(url: String): String {
        var attempt = 0
        while (true) {
            rateLimiter.awaitDispatchGate()
            try {
                return withContext(Dispatchers.IO) {
                    val request = Request.Builder().url(url).get().build()
                    client.newCall(request).execute().use { response ->
                        val code = response.code
                        val bodyStr = response.body?.string().orEmpty()
                        if (code == 429 || code == 418) {
                            val retrySec = response.header("Retry-After")?.toLongOrNull() ?: 15L
                            throw RateLimitTriggeredException(
                                code = code,
                                retryAfterMs = retrySec * 1_000L,
                                message = "HTTP $code rate limited on $url"
                            )
                        }
                        if (!response.isSuccessful) {
                            throw IOException("HTTP $code on $url: $bodyStr")
                        }
                        bodyStr
                    }
                }
            } catch (e: RateLimitTriggeredException) {
                attempt++
                if (attempt > 1) throw e
            }
        }
    }
}
