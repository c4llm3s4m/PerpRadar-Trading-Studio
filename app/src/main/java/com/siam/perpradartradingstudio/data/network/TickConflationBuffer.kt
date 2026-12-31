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
import java.util.concurrent.atomic.AtomicReference

data class ConflatedChartTick(
    val symbol: String,
    val candle: KlineCandle,
    val isClosed: Boolean,
    val livePrice: Double,
    val emittedAtMs: Long,
    val droppedIntermediateTicks: Int
)

/**
 * Decoupled in-memory buffer for instantaneous `t0` telemetry capture (Spec §3).
 * Never gated by the chart frame rate or tick conflation cadence.
 */
class LatestTelemetryBuffer {
    private val latestRef = AtomicReference<TelemetrySnapshot?>(null)
    private val _latestFlow = MutableStateFlow<TelemetrySnapshot?>(null)
    val latestFlow: StateFlow<TelemetrySnapshot?> = _latestFlow.asStateFlow()

    fun publish(snapshot: TelemetrySnapshot) {
        latestRef.set(snapshot)
        _latestFlow.value = snapshot
    }

    fun readInstant(): TelemetrySnapshot? = latestRef.get()

    fun clear() {
        latestRef.set(null)
        _latestFlow.value = null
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
            pendingSymbol = null
            pendingCandle = null
            pendingClosed = false
            pendingPrice = 0.0
            pendingCount = 0
        }
    }

    fun enqueue(symbol: String, candle: KlineCandle, isClosed: Boolean, livePrice: Double = candle.close) {
        var shouldFlushClosed = false
        synchronized(lock) {
            if (pendingSymbol != null && pendingSymbol != symbol) {
                // Symbol changed: drop stale pending tick from previous symbol
                pendingCount = 0
            }
            pendingSymbol = symbol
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
                droppedIntermediateTicks = dropped
            )
            pendingSymbol = null
            pendingCandle = null
            pendingClosed = false
            pendingPrice = 0.0
            pendingCount = 0
            result
        }
        if (tick != null) {
            _flushedTicks.tryEmit(tick)
        }
        return tick
    }
}
