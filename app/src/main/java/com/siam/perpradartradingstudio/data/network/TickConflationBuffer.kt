package com.siam.perpradartradingstudio.data.network

import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.TelemetrySnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

data class ConflatedChartTick(
    val symbol: String,
    val candle: KlineCandle,
    val isClosed: Boolean,
    val livePrice: Double,
    val emittedAtMs: Long,
    val droppedIntermediateTicks: Int,
    val timeframe: String = ""
)

/**
 * Decoupled in-memory buffer for instantaneous `t0` telemetry capture (Spec §3).
 * Never gated by the chart frame rate or tick conflation cadence.
 */
class LatestTelemetryBuffer {
    private val writeLock = Any()
    private val latestRef = AtomicReference<TelemetrySnapshot?>(null)
    private val bySymbol = ConcurrentHashMap<String, TelemetrySnapshot>()
    private val _latestFlow = MutableStateFlow<TelemetrySnapshot?>(null)
    val latestFlow: StateFlow<TelemetrySnapshot?> = _latestFlow.asStateFlow()

    fun publish(snapshot: TelemetrySnapshot) {
        synchronized(writeLock) {
            bySymbol[snapshot.row.symbol.uppercase(Locale.US)] = snapshot
            latestRef.set(snapshot)
            _latestFlow.value = snapshot
        }
    }

    /**
     * Publishes [snapshot] unless the buffer already holds a strictly newer closed bar
     * (`decisionBarCloseTimeMs`) for the exact same `(symbol, timeframe)` — preventing a lagging
     * REST sync or settle-margin overlap from regressing an already-committed WebSocket closed bar.
     */
    fun publishIfNotRegressing(snapshot: TelemetrySnapshot): Boolean {
        val symKey = snapshot.row.symbol.uppercase(Locale.US)
        synchronized(writeLock) {
            val existing = bySymbol[symKey]
            val isSameTimeframeRegression = existing != null &&
                existing.row.timeframe.equals(snapshot.row.timeframe, ignoreCase = true) &&
                existing.decisionBarCloseTimeMs > snapshot.decisionBarCloseTimeMs
            if (isSameTimeframeRegression) {
                return false
            }
            bySymbol[symKey] = snapshot
            latestRef.set(snapshot)
            _latestFlow.value = snapshot
            return true
        }
    }

    fun readInstant(): TelemetrySnapshot? = latestRef.get()

    fun readInstantForSymbol(symbol: String): TelemetrySnapshot? =
        bySymbol[symbol.uppercase(Locale.US)]

    fun clearActive() {
        synchronized(writeLock) {
            latestRef.set(null)
            _latestFlow.value = null
        }
    }

    fun clear() {
        synchronized(writeLock) {
            bySymbol.clear()
            latestRef.set(null)
            _latestFlow.value = null
        }
    }
}

/**
 * Coroutine tick conflation buffer batching raw WebSocket updates on a 100-250ms cadence
 * before pushing candle updates to the Compose multi-pane Canvas chart (Spec §3).
 */
class TickConflationBuffer(
    private val scope: CoroutineScope,
    cadenceMs: Long = DEFAULT_CADENCE_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val MIN_CADENCE_MS = 100L
        const val MAX_CADENCE_MS = 250L
        const val DEFAULT_CADENCE_MS = 150L
    }

    @Volatile
    private var intervalMs: Long = cadenceMs.coerceIn(MIN_CADENCE_MS, MAX_CADENCE_MS)

    private val lock = Any()
    private var pendingSymbol: String? = null
    private var pendingTimeframe: String = ""
    private var pendingCandle: KlineCandle? = null
    private var pendingClosed: Boolean = false
    private var pendingPrice: Double = 0.0
    private var pendingCount: Int = 0
    private var flushJob: Job? = null

    private val _flushedTicks = MutableSharedFlow<ConflatedChartTick>(
        replay = 0,
        extraBufferCapacity = 16
    )
    val flushedTicks: SharedFlow<ConflatedChartTick> = _flushedTicks.asSharedFlow()

    fun setCadenceMs(cadenceMs: Long) {
        intervalMs = cadenceMs.coerceIn(MIN_CADENCE_MS, MAX_CADENCE_MS)
    }

    fun getCadenceMs(): Long = intervalMs

    fun start() {
        synchronized(lock) {
            if (flushJob?.isActive == true) return
            flushJob = scope.launch {
                while (isActive) {
                    delay(intervalMs)
                    flushNow()
                }
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            flushJob?.cancel()
            flushJob = null
            clearPendingLocked()
        }
    }

    fun clearPending() {
        synchronized(lock) {
            clearPendingLocked()
        }
    }

    private fun clearPendingLocked() {
        pendingSymbol = null
        pendingTimeframe = ""
        pendingCandle = null
        pendingClosed = false
        pendingPrice = 0.0
        pendingCount = 0
    }

    fun enqueue(
        symbol: String,
        candle: KlineCandle,
        isClosed: Boolean,
        livePrice: Double = candle.close,
        timeframe: String = ""
    ) {
        var shouldFlushClosed = false
        synchronized(lock) {
            if (pendingSymbol != null && (pendingSymbol != symbol || pendingTimeframe != timeframe)) {
                // Symbol or timeframe changed: drop stale pending tick
                pendingCount = 0
            }
            pendingSymbol = symbol
            pendingTimeframe = timeframe
            pendingCandle = candle
            pendingClosed = isClosed
            pendingPrice = livePrice
            pendingCount++
            // Flush bar-close immediately so bar transitions never drop
            if (isClosed) shouldFlushClosed = true
        }
        if (shouldFlushClosed) {
            flushNow()
        }
    }

    fun flushNow(): ConflatedChartTick? {
        val tick: ConflatedChartTick? = synchronized(lock) {
            val sym = pendingSymbol ?: return@synchronized null
            val candle = pendingCandle ?: return@synchronized null
            val dropped = (pendingCount - 1).coerceAtLeast(0)
            val result = ConflatedChartTick(
                symbol = sym,
                candle = candle,
                isClosed = pendingClosed,
                livePrice = pendingPrice,
                emittedAtMs = clockMs(),
                droppedIntermediateTicks = dropped,
                timeframe = pendingTimeframe
            )
            clearPendingLocked()
            result
        }
        if (tick != null) {
            _flushedTicks.tryEmit(tick)
        }
        return tick
    }
}
