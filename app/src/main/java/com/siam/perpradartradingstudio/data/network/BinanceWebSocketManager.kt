package com.siam.perpradartradingstudio.data.network

import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.PremiumIndexResponse
import com.siam.perpradartradingstudio.data.model.WsConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.random.Random

@Serializable
private data class MarkPriceWsEventDto(
    val s: String = "",
    val p: String = "0",
    val i: String = "0",
    val r: String? = null,
    val T: Long = 0L,
    val E: Long = 0L,
    val st: Int? = null
)

@Serializable
private data class MiniTickerWsEventDto(
    val s: String = "",
    val c: String = "0",
    val o: String = "0",
    val q: String = "0",
    val E: Long = 0L
)

@Serializable
private data class KlinePayloadDto(
    @SerialName("t") val openTime: Long = 0L,
    @SerialName("T") val closeTime: Long = 0L,
    @SerialName("s") val symbol: String = "",
    @SerialName("i") val interval: String = "",
    @SerialName("o") val open: String = "0",
    @SerialName("c") val close: String = "0",
    @SerialName("h") val high: String = "0",
    @SerialName("l") val low: String = "0",
    @SerialName("v") val volume: String = "0",
    @SerialName("n") val trades: Long = 0L,
    @SerialName("x") val isClosed: Boolean = false,
    @SerialName("q") val quoteVolume: String = "0",
    @SerialName("V") val takerBuyBaseVolume: String = "0",
    @SerialName("Q") val takerBuyQuoteVolume: String = "0"
)

@Serializable
private data class KlineEnvelopeDto(
    val e: String = "",
    val E: Long = 0L,
    val s: String = "",
    val k: KlinePayloadDto? = null
)

@Serializable
private data class CombinedStreamEnvelope(
    val stream: String = "",
    val data: JsonElement? = null
)

data class MarkPriceWsTick(
    val symbol: String,
    val markPrice: Double,
    val indexPrice: Double,
    val fundingRate: Double,
    val nextFundingTime: Long,
    val eventTimeMs: Long,
    val rawMarkPrice: String,
    val rawIndexPrice: String,
    val rawFundingRate: String,
    val hasFundingRate: Boolean = true
) {
    val lastFundingRate: Double?
        get() = if (hasFundingRate && fundingRate.isFinite()) fundingRate else null

    val nextFundingTimeMs: Long?
        get() = nextFundingTime.takeIf { it > 0L }

    fun toPremiumIndexResponse(): PremiumIndexResponse = PremiumIndexResponse(
        symbol = symbol,
        markPrice = rawMarkPrice,
        indexPrice = rawIndexPrice,
        lastFundingRate = rawFundingRate,
        nextFundingTime = nextFundingTime
    )
}

data class MiniTickerWsTick(
    val symbol: String,
    val lastPrice: Double,
    val openPrice24h: Double,
    val quoteVolume24h: Double,
    val eventTimeMs: Long
) {
    val change24hPct: Double?
        get() = if (openPrice24h > 0.0) ((lastPrice - openPrice24h) / openPrice24h) * 100.0 else null
}

data class LiveKlineTick(
    val symbol: String,
    val interval: String,
    val candle: KlineCandle,
    val isClosed: Boolean,
    val eventTimeMs: Long
)

sealed interface WsStreamEvent {
    data class MarkPrices(val ticks: List<MarkPriceWsTick>) : WsStreamEvent
    data class MiniTickers(val ticks: List<MiniTickerWsTick>) : WsStreamEvent
    data class Kline(val tick: LiveKlineTick) : WsStreamEvent
}

/**
 * Hardened Binance USD-M Futures WebSocket manager (Spec §2):
 * - Guards all callbacks against stale sockets (`activeSocket !== webSocket`) and IDLE state.
 * - Exponential backoff from 1s to 30s max with ±20% jitter.
 * - Resets reconnectAttempt ONLY on Binance subscription ACK (`{"result":null,"id":<id>}`).
 * - Runs a 5s watchdog reconnecting if active symbols go silent >30s or uptime nears 23h 50m.
 */
class BinanceWebSocketManager(
    private val scope: CoroutineScope,
    private val wsUrl: String = DEFAULT_WS_URL,
    okHttpClient: OkHttpClient? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val jitterSupplier: () -> Double = { Random.nextDouble(-0.20, 0.20) }
) {
    companion object {
        const val DEFAULT_WS_URL = "wss://fstream.binance.com/market/stream"
        private const val TAG = "BinanceWsManager"
        private const val NORMAL_CLOSURE_CODE = 1000
        const val BASE_RECONNECT_MS = 1_000L
        const val MAX_RECONNECT_MS = 30_000L
        const val WATCHDOG_INTERVAL_MS = 5_000L
        const val SILENCE_TIMEOUT_MS = 30_000L
        const val MAX_UPTIME_MS = (23L * 60L + 50L) * 60_000L

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

        /**
         * Exponential backoff: 1s, 2s, 4s, 8s, 16s, 30s cap with ±20% jitter.
         */
        fun computeBackoffDelayMs(attempt: Int, jitterFraction: Double): Long {
            val shift = attempt.coerceIn(0, 5)
            val base = min(BASE_RECONNECT_MS * (1L shl shift), MAX_RECONNECT_MS)
            val clampedJitter = jitterFraction.coerceIn(-0.20, 0.20)
            return (base.toDouble() * (1.0 + clampedJitter)).roundToLong().coerceAtLeast(250L)
        }

        fun parseSubscriptionAckId(payload: String): Long? {
            val trimmed = payload.trim()
            if (!trimmed.startsWith("{")) return null
            val obj = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull() ?: return null
            if (!obj.containsKey("result") || !obj.containsKey("id")) return null
            if (obj["result"] !is JsonNull) return null
            return obj["id"]?.jsonPrimitive?.longOrNull
        }

        fun parseSubscriptionErrorId(payload: String): Long? {
            val trimmed = payload.trim()
            if (!trimmed.startsWith("{")) return null
            val obj = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull() ?: return null
            val id = obj["id"]?.jsonPrimitive?.longOrNull ?: return null
            val hasError = obj.containsKey("error") || (obj.containsKey("code") && obj.containsKey("msg"))
            return if (hasError) id else null
        }

        fun parseStreamEvent(payload: String): WsStreamEvent? {
            val trimmed = payload.trim()
            if (!trimmed.startsWith("{")) return null
            val envelope = runCatching {
                json.decodeFromString<CombinedStreamEnvelope>(trimmed)
            }.getOrNull() ?: return null
            val data = envelope.data ?: return null
            val stream = envelope.stream.lowercase(Locale.US)

            return when {
                stream.contains("@kline_") -> {
                    val dto = runCatching { json.decodeFromJsonElement<KlineEnvelopeDto>(data) }.getOrNull()
                        ?: return null
                    val k = dto.k ?: return null
                    val open = k.open.toDoubleOrNull() ?: return null
                    val close = k.close.toDoubleOrNull() ?: return null
                    val high = k.high.toDoubleOrNull() ?: return null
                    val low = k.low.toDoubleOrNull() ?: return null
                    if (k.openTime <= 0L ||
                        !open.isFinite() || open <= 0.0 ||
                        !close.isFinite() || close <= 0.0 ||
                        !high.isFinite() || !low.isFinite() ||
                        low <= 0.0 || high < low
                    ) {
                        return null
                    }
                    WsStreamEvent.Kline(
                        LiveKlineTick(
                            symbol = k.symbol.uppercase(Locale.US),
                            interval = k.interval,
                            candle = KlineCandle(
                                openTime = k.openTime,
                                open = open,
                                high = high,
                                low = low,
                                close = close,
                                volume = k.volume.toDoubleOrNull() ?: 0.0,
                                closeTime = k.closeTime,
                                quoteVolume = k.quoteVolume.toDoubleOrNull() ?: 0.0,
                                trades = k.trades,
                                takerBuyBaseVolume = k.takerBuyBaseVolume.toDoubleOrNull() ?: 0.0,
                                takerBuyQuoteVolume = k.takerBuyQuoteVolume.toDoubleOrNull() ?: 0.0
                            ),
                            isClosed = k.isClosed,
                            eventTimeMs = dto.E
                        )
                    )
                }
                stream.contains("markprice") -> {
                    val arr = data as? JsonArray ?: return null
                    val dtos = runCatching {
                        json.decodeFromJsonElement<List<MarkPriceWsEventDto>>(arr)
                    }.getOrNull() ?: return null
                    val ticks = dtos.mapNotNull { dto ->
                        if (dto.st != null && dto.st != 1) return@mapNotNull null
                        val sym = dto.s.uppercase(Locale.US)
                        val mark = dto.p.toDoubleOrNull() ?: 0.0
                        if (sym.isEmpty() || mark <= 0.0) return@mapNotNull null
                        val parsedFunding = dto.r?.toDoubleOrNull()
                        MarkPriceWsTick(
                            symbol = sym,
                            markPrice = mark,
                            indexPrice = dto.i.toDoubleOrNull() ?: 0.0,
                            fundingRate = parsedFunding ?: 0.0,
                            nextFundingTime = dto.T,
                            eventTimeMs = dto.E,
                            rawMarkPrice = dto.p,
                            rawIndexPrice = dto.i,
                            rawFundingRate = dto.r ?: "0",
                            hasFundingRate = parsedFunding != null && parsedFunding.isFinite()
                        )
                    }
                    if (ticks.isNotEmpty()) WsStreamEvent.MarkPrices(ticks) else null
                }
                stream.contains("miniticker") -> {
                    val arr = data as? JsonArray ?: return null
                    val dtos = runCatching {
                        json.decodeFromJsonElement<List<MiniTickerWsEventDto>>(arr)
                    }.getOrNull() ?: return null
                    val ticks = dtos.mapNotNull { dto ->
                        val sym = dto.s.uppercase(Locale.US)
                        val last = dto.c.toDoubleOrNull() ?: 0.0
                        if (sym.isEmpty() || last <= 0.0) return@mapNotNull null
                        MiniTickerWsTick(
                            symbol = sym,
                            lastPrice = last,
                            openPrice24h = dto.o.toDoubleOrNull() ?: 0.0,
                            quoteVolume24h = dto.q.toDoubleOrNull() ?: 0.0,
                            eventTimeMs = dto.E
                        )
                    }
                    if (ticks.isNotEmpty()) WsStreamEvent.MiniTickers(ticks) else null
                }
                else -> null
            }
        }
    }

    private val client: OkHttpClient = okHttpClient ?: OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _connectionState = MutableStateFlow(WsConnectionState.IDLE)
    val connectionState: StateFlow<WsConnectionState> = _connectionState.asStateFlow()

    private val _events = MutableSharedFlow<WsStreamEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<WsStreamEvent> = _events.asSharedFlow()

    private val lock = Any()
    private val requestIdGen = AtomicLong(1L)
    private val latestMarkBySymbol = ConcurrentHashMap<String, MarkPriceWsTick>()
    private val lastSymbolActivityMs = ConcurrentHashMap<String, Long>()

    private var activeSocket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var watchdogJob: Job? = null
    private var connectedAtMs: Long = 0L
    private var connectStartedAtMs: Long = 0L
    private var lastAnyMessageMs: Long = 0L
    private var pendingSubscribeAckId: Long? = null
    private var pendingSubscribeSentAtMs: Long = 0L
    private var subscribedStreams: Set<String> = emptySet()
    private var desiredStreams: Set<String> = emptySet()
    @Volatile
    private var activeSymbol: String = "BTCUSDT"
    private var activeTimeframe: String = "5m"
    private var reconnectAttempt: Int = 0
    private var isIdle: Boolean = true

    fun getLatestMarkPriceTick(symbol: String): MarkPriceWsTick? =
        latestMarkBySymbol[symbol.uppercase(Locale.US)]

    fun getReconnectAttemptCountForTest(): Int = synchronized(lock) { reconnectAttempt }

    fun start(symbol: String, timeframe: String) {
        val normSymbol = symbol.trim().uppercase(Locale.US)
        val normTf = timeframe.trim().lowercase(Locale.US)
        val failedSocket: WebSocket?
        val shouldConnect: Boolean
        synchronized(lock) {
            val marketChanged = isIdle || activeSymbol != normSymbol || activeTimeframe != normTf
            activeSymbol = normSymbol
            activeTimeframe = normTf
            if (marketChanged) {
                lastSymbolActivityMs[normSymbol] = clockMs()
            }
            desiredStreams = buildStreamsFor(normSymbol, normTf)
            if (!isIdle) {
                failedSocket = resubscribeIfConnectedLocked()
                shouldConnect = false
            } else {
                isIdle = false
                reconnectAttempt = 0
                failedSocket = null
                shouldConnect = true
            }
        }
        failedSocket?.cancel()
        if (shouldConnect) {
            startWatchdog()
            connectInternal()
        }
    }

    fun updateSubscription(symbol: String, timeframe: String) {
        val normSymbol = symbol.trim().uppercase(Locale.US)
        val normTf = timeframe.trim().lowercase(Locale.US)
        val failedSocket: WebSocket?
        synchronized(lock) {
            val marketChanged = activeSymbol != normSymbol || activeTimeframe != normTf
            activeSymbol = normSymbol
            activeTimeframe = normTf
            if (marketChanged) {
                lastSymbolActivityMs[normSymbol] = clockMs()
            }
            desiredStreams = buildStreamsFor(normSymbol, normTf)
            failedSocket = if (isIdle) null else resubscribeIfConnectedLocked()
        }
        failedSocket?.cancel()
    }

    fun stop() {
        val socketToClose: WebSocket?
        synchronized(lock) {
            isIdle = true
            pendingSubscribeAckId = null
            pendingSubscribeSentAtMs = 0L
            subscribedStreams = emptySet()
            connectedAtMs = 0L
            connectStartedAtMs = 0L
            lastAnyMessageMs = 0L
            lastSymbolActivityMs.clear()
            reconnectJob?.cancel()
            reconnectJob = null
            watchdogJob?.cancel()
            watchdogJob = null
            socketToClose = activeSocket
            activeSocket = null
            _connectionState.value = WsConnectionState.IDLE
        }
        socketToClose?.close(NORMAL_CLOSURE_CODE, "Stopped")
    }

    private fun buildStreamsFor(symbol: String, timeframe: String): Set<String> {
        val lower = symbol.lowercase(Locale.US)
        return linkedSetOf(
            "${lower}@kline_${timeframe}",
            "!markPrice@arr@1s",
            "!miniTicker@arr"
        )
    }

    private fun startWatchdog() {
        synchronized(lock) {
            if (watchdogJob?.isActive == true) return
            watchdogJob = scope.launch {
                while (isActive) {
                    delay(WATCHDOG_INTERVAL_MS)
                    checkWatchdog()
                }
            }
        }
    }

    internal fun checkWatchdog() {
        val socketToRecycle: WebSocket?
        synchronized(lock) {
            if (isIdle) return
            val sock = activeSocket ?: return
            val now = clockMs()
            if (connectedAtMs == 0L) {
                if (connectStartedAtMs <= 0L || (now - connectStartedAtMs) < SILENCE_TIMEOUT_MS) return
            } else {
                val uptimeExceeded = (now - connectedAtMs) >= MAX_UPTIME_MS
                val lastActive = lastSymbolActivityMs[activeSymbol] ?: lastAnyMessageMs
                val silentExceeded = lastActive > 0L && (now - lastActive) >= SILENCE_TIMEOUT_MS
                val subAckTimedOut = pendingSubscribeAckId != null &&
                    pendingSubscribeSentAtMs > 0L &&
                    (now - pendingSubscribeSentAtMs) >= SILENCE_TIMEOUT_MS
                if (!uptimeExceeded && !silentExceeded && !subAckTimedOut) return
            }

            socketToRecycle = detachSocketAndScheduleReconnectLocked(sock)
        }
        socketToRecycle?.cancel()
    }

    private fun detachSocketAndScheduleReconnectLocked(sock: WebSocket): WebSocket {
        activeSocket = null
        pendingSubscribeAckId = null
        pendingSubscribeSentAtMs = 0L
        subscribedStreams = emptySet()
        connectedAtMs = 0L
        connectStartedAtMs = 0L
        lastAnyMessageMs = 0L
        lastSymbolActivityMs.clear()
        scheduleReconnectLocked()
        return sock
    }

    private fun resubscribeIfConnectedLocked(): WebSocket? {
        val sock = activeSocket ?: return null
        if (_connectionState.value != WsConnectionState.CONNECTED &&
            _connectionState.value != WsConnectionState.SUBSCRIBING
        ) {
            return null
        }
        val toRemove = subscribedStreams - desiredStreams
        val toAdd = desiredStreams - subscribedStreams
        if (toRemove.isEmpty() && toAdd.isEmpty()) return null
        if (toRemove.isNotEmpty()) {
            val unsubId = requestIdGen.getAndIncrement()
            val params = toRemove.joinToString(",") { "\"$it\"" }
            if (!sock.send("""{"method":"UNSUBSCRIBE","params":[$params],"id":$unsubId}""")) {
                return detachSocketAndScheduleReconnectLocked(sock)
            }
            subscribedStreams = subscribedStreams - toRemove
        }
        if (toAdd.isNotEmpty()) {
            if (!sendSubscribeLocked(sock, toAdd)) {
                return detachSocketAndScheduleReconnectLocked(sock)
            }
        }
        return null
    }

    private fun sendSubscribeLocked(sock: WebSocket, streams: Set<String>): Boolean {
        if (streams.isEmpty()) return true
        val id = requestIdGen.getAndIncrement()
        val params = streams.joinToString(",") { "\"$it\"" }
        if (!sock.send("""{"method":"SUBSCRIBE","params":[$params],"id":$id}""")) {
            return false
        }
        pendingSubscribeAckId = id
        pendingSubscribeSentAtMs = clockMs()
        _connectionState.value = WsConnectionState.SUBSCRIBING
        subscribedStreams = subscribedStreams + streams
        return true
    }

    private fun connectInternal() {
        val request = Request.Builder().url(wsUrl).build()
        synchronized(lock) {
            if (isIdle) return
            activeSocket?.cancel()
            activeSocket = null
            pendingSubscribeAckId = null
            pendingSubscribeSentAtMs = 0L
            subscribedStreams = emptySet()
            connectedAtMs = 0L
            connectStartedAtMs = clockMs()
            lastAnyMessageMs = 0L
            lastSymbolActivityMs.clear()
            _connectionState.value = if (reconnectAttempt == 0) {
                WsConnectionState.CONNECTING
            } else {
                WsConnectionState.RECONNECTING
            }

            activeSocket = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    var failedSocket: WebSocket? = null
                    synchronized(lock) {
                        if (isIdle || activeSocket !== webSocket) {
                            webSocket.close(NORMAL_CLOSURE_CODE, "Stale or idle socket")
                            return
                        }
                        val now = clockMs()
                        connectedAtMs = now
                        lastAnyMessageMs = now
                        lastSymbolActivityMs[activeSymbol] = now
                        // Do NOT reset reconnectAttempt here — wait for subscription ACK per Spec §2!
                        if (!sendSubscribeLocked(webSocket, desiredStreams)) {
                            failedSocket = detachSocketAndScheduleReconnectLocked(webSocket)
                        }
                    }
                    failedSocket?.cancel()
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val ackMatched: Boolean
                    var failedSocket: WebSocket? = null
                    synchronized(lock) {
                        if (isIdle || activeSocket !== webSocket) return
                        lastAnyMessageMs = clockMs()
                        val ackId = parseSubscriptionAckId(text)
                        ackMatched = ackId != null && ackId == pendingSubscribeAckId
                        if (ackMatched) {
                            pendingSubscribeAckId = null
                            pendingSubscribeSentAtMs = 0L
                            reconnectAttempt = 0
                            _connectionState.value = WsConnectionState.CONNECTED
                        } else {
                            val errId = parseSubscriptionErrorId(text)
                            if (errId != null && errId == pendingSubscribeAckId) {
                                runCatching { android.util.Log.w(TAG, "Binance WS subscribe error for id=$errId: $text") }
                                failedSocket = detachSocketAndScheduleReconnectLocked(webSocket)
                            }
                        }
                    }
                    if (failedSocket != null) {
                        failedSocket.cancel()
                        return
                    }
                    if (ackMatched) return

                    val event = parseStreamEvent(text) ?: return
                    val now = clockMs()
                    when (event) {
                        is WsStreamEvent.MarkPrices -> {
                            for (tick in event.ticks) {
                                latestMarkBySymbol[tick.symbol] = tick
                                if (tick.symbol == activeSymbol) {
                                    lastSymbolActivityMs[tick.symbol] = now
                                }
                            }
                        }
                        is WsStreamEvent.MiniTickers -> {
                            for (tick in event.ticks) {
                                if (tick.symbol == activeSymbol) {
                                    lastSymbolActivityMs[tick.symbol] = now
                                }
                            }
                        }
                        is WsStreamEvent.Kline -> {
                            if (event.tick.symbol == activeSymbol) {
                                lastSymbolActivityMs[event.tick.symbol] = now
                            }
                        }
                    }
                    _events.tryEmit(event)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    synchronized(lock) {
                        if (isIdle || activeSocket !== webSocket) return
                    }
                    webSocket.close(NORMAL_CLOSURE_CODE, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    handleDisconnect(webSocket)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    runCatching {
                        android.util.Log.w(TAG, "WebSocket failure (code=${response?.code}): ${t.javaClass.simpleName}: ${t.message}")
                    }
                    handleDisconnect(webSocket)
                }
            })
        }
    }

    private fun handleDisconnect(webSocket: WebSocket) {
        synchronized(lock) {
            if (isIdle || activeSocket !== webSocket) {
                if (isIdle && activeSocket == null) {
                    _connectionState.value = WsConnectionState.IDLE
                }
                return
            }
            detachSocketAndScheduleReconnectLocked(webSocket)
        }
    }

    private fun scheduleReconnectLocked() {
        if (isIdle || reconnectJob?.isActive == true) return
        val delayMs = computeBackoffDelayMs(reconnectAttempt, jitterSupplier())
        reconnectAttempt++
        _connectionState.value = WsConnectionState.RECONNECTING
        reconnectJob = scope.launch {
            delay(delayMs)
            connectInternal()
        }
    }
}
