package com.siam.perpradartradingstudio.ui.chart

import androidx.compose.ui.graphics.Color
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.SymbolSession
import com.siam.perpradartradingstudio.data.model.Timeframe
import com.siam.perpradartradingstudio.data.network.ConflatedChartTick
import kotlinx.serialization.Serializable
import java.util.Locale

private val COLOR_HEX_REGEX = Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")

/**
 * Validates `#RRGGBB` or `#AARRGGBB` color hex strings and returns an uppercase
 * normalized string, or [fallback] if malformed. Ported from DMIATRL2.
 */
fun sanitizeColorHex(raw: String, fallback: String): String {
    val trimmed = raw.trim()
    return if (COLOR_HEX_REGEX.matches(trimmed)) trimmed.uppercase(Locale.US) else fallback
}

/**
 * Parses `#RRGGBB` (opaque alpha `FF`) or `#AARRGGBB` to a packed 32-bit ARGB color long.
 * Returns [fallbackArgb] when malformed. Ported from DMIATRL2.
 */
fun parseColorHexToArgb(raw: String, fallbackArgb: Long): Long {
    val clean = raw.trim().removePrefix("#")
    val parsed = when (clean.length) {
        6 -> ("FF$clean").toLongOrNull(16)
        8 -> clean.toLongOrNull(16)
        else -> null
    }
    return parsed ?: fallbackArgb
}

/**
 * Supported historical chart timeframes (Binance Futures compatible). Ported from DMIATRL2.
 */
@Serializable
enum class ChartTimeframe(val apiValue: String, val label: String, val durationMs: Long) {
    M1("1m", "1m", 60_000L),
    M5("5m", "5m", 300_000L),
    M15("15m", "15m", 900_000L),
    M30("30m", "30m", 1_800_000L),
    H1("1h", "1h", 3_600_000L),
    H4("4h", "4h", 14_400_000L),
    D1("1d", "1D", 86_400_000L);

    companion object {
        fun fromTimeframe(tf: Timeframe): ChartTimeframe = when (tf) {
            Timeframe.TF_1M -> M1
            Timeframe.TF_5M -> M5
            Timeframe.TF_15M -> M15
            Timeframe.TF_30M -> M30
            Timeframe.TF_1H -> H1
            Timeframe.TF_4H -> H4
            Timeframe.TF_1D -> D1
        }
    }
}

/**
 * Explicit availability status for real Binance Open Interest history aligned to TSI.
 * Ported from DMIATRL2 `OpenInterestModels.kt`.
 */
@Serializable
enum class OiAvailabilityStatus(val label: String) {
    AVAILABLE("OI Available"),
    PARTIAL("Partial OI"),
    CADENCE_MISMATCH("OI cadence mismatch (1m < 5m)"),
    LOADING("Loading OI…"),
    UNAVAILABLE("OI unavailable"),
    OFFLINE("Offline — cached OI")
}

/**
 * Raw historical or forming OHLCV candle used by the pure Compose Canvas chart.
 * Ported from DMIATRL2 `ChartModels.kt`.
 */
@Serializable
data class OhlcvCandle(
    val openTimeMs: Long,
    val closeTimeMs: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val isClosed: Boolean,
    val takerBuyBaseVolume: Double? = null
) {
    fun isValid(): Boolean =
        openTimeMs > 0L &&
            closeTimeMs >= openTimeMs &&
            open.isFinite() && open > 0.0 &&
            high.isFinite() && high >= low &&
            low.isFinite() && low > 0.0 &&
            close.isFinite() && close > 0.0 &&
            volume.isFinite() && volume >= 0.0
}

/** Clean adapter from Studio's existing [KlineCandle] without modifying indicator or paper engines. */
fun KlineCandle.toOhlcvCandle(isClosed: Boolean): OhlcvCandle = OhlcvCandle(
    openTimeMs = openTime,
    closeTimeMs = closeTime,
    open = open,
    high = high,
    low = low,
    close = close,
    volume = volume,
    isClosed = isClosed,
    takerBuyBaseVolume = takerBuyBaseVolume
)

/**
 * Merges the base indicator bundle candles with the latest conflated WebSocket tick so a
 * fresher WS bar overlays smoothly while a stale [liveTick] can never revert a fresher
 * trailing bar from [baseCandles].
 */
internal fun mergeChartCandlesWithLiveTick(
    baseCandles: List<KlineCandle>,
    liveTick: ConflatedChartTick?
): List<OhlcvCandle> {
    if (baseCandles.isEmpty()) return emptyList()
    val base = baseCandles.mapIndexed { idx, k ->
        k.toOhlcvCandle(isClosed = idx < baseCandles.lastIndex)
    }
    val live = liveTick ?: return base
    val liveKline = live.candle
    val liveOhlcv = liveKline.toOhlcvCandle(isClosed = live.isClosed)
    if (!liveOhlcv.isValid()) return base

    val lastBase = baseCandles.last()
    return when {
        liveKline.openTime > lastBase.openTime -> {
            base.dropLast(1) + base.last().copy(isClosed = true) + liveOhlcv
        }
        liveKline.openTime == lastBase.openTime -> {
            val baseIsFresher = SymbolSession.isCandleFresher(candidate = lastBase, baseline = liveKline)
            val liveIsFresher = SymbolSession.isCandleFresher(candidate = liveKline, baseline = lastBase)
            when {
                baseIsFresher -> base
                liveIsFresher || live.isClosed -> base.dropLast(1) + liveOhlcv
                else -> base
            }
        }
        else -> base
    }
}

data class CandleGap(
    val afterOpenTimeMs: Long,
    val beforeOpenTimeMs: Long,
    val missingBars: Int
)

/**
 * Pure-Kotlin chronological merger keeping closed candles strictly separate from the forming bar.
 * Ported from DMIATRL2 `ChartModels.kt`.
 */
object CandleWindowMerger {
    const val CLOSE_SAFETY_BUFFER_MS = 2_000L
    private const val GAP_TOLERANCE_MS = 1_000L

    fun merge(
        existing: List<OhlcvCandle>,
        incoming: List<OhlcvCandle>,
        timeframe: ChartTimeframe
    ): MergedCandleWindow {
        val byOpen = sortedMapOf<Long, OhlcvCandle>()
        for (c in existing) {
            if (c.isValid()) byOpen[c.openTimeMs] = c
        }
        for (c in incoming) {
            if (!c.isValid()) continue
            val prev = byOpen[c.openTimeMs]
            if (prev != null && prev.isClosed && !c.isClosed) continue
            byOpen[c.openTimeMs] = c
        }

        val all = byOpen.values.toList()
        val closed = ArrayList<OhlcvCandle>(all.size)
        var forming: OhlcvCandle? = null
        for (c in all) {
            if (c.isClosed) closed.add(c) else forming = c
        }
        if (forming != null && closed.isNotEmpty() && forming.openTimeMs <= closed.last().openTimeMs) {
            forming = null
        }

        val gaps = ArrayList<CandleGap>()
        for (i in 1 until all.size) {
            val prev = all[i - 1]
            val cur = all[i]
            val diff = cur.openTimeMs - prev.openTimeMs
            if (diff > timeframe.durationMs + GAP_TOLERANCE_MS) {
                val missing = ((diff / timeframe.durationMs) - 1L).toInt().coerceAtLeast(1)
                gaps.add(CandleGap(prev.openTimeMs, cur.openTimeMs, missing))
            }
        }
        return MergedCandleWindow(
            closedCandles = closed,
            formingCandle = forming,
            gaps = gaps
        )
    }
}

data class MergedCandleWindow(
    val closedCandles: List<OhlcvCandle> = emptyList(),
    val formingCandle: OhlcvCandle? = null,
    val gaps: List<CandleGap> = emptyList()
) {
    fun allAscending(): List<OhlcvCandle> =
        if (formingCandle != null) closedCandles + formingCandle else closedCandles
}

/**
 * Multi-line horizontal overlay contract (Section 5.6 of port guide):
 * Supports `ENTRY`, `SL`, `TP`, and `LIQ` lines with optional vertical drag editing.
 */
data class HorizontalPriceLine(
    val id: String,
    val label: String,
    val price: Double,
    val color: Color,
    val dashed: Boolean = true,
    val draggable: Boolean = false
)

enum class TradeMarkerKind {
    ENTRY_LONG,
    ENTRY_SHORT,
    EXIT_PROFIT,
    EXIT_LOSS
}

/**
 * Historical & active trade marker anchored strictly by candle `openTimeMs`
 * and resolved via [ChartCrosshairMath.resolveCandleIndex].
 */
data class TradeChartMarker(
    val openTimeMs: Long,
    val label: String,
    val kind: TradeMarkerKind
)

/**
 * Formats remaining candle duration (`MM:SS` or `HH:MM:SS`) for the live last-price countdown pill.
 */
fun formatCandleCountdown(remainingMs: Long): String {
    val totalSec = (remainingMs / 1_000L).coerceAtLeast(0L)
    val h = totalSec / 3_600L
    val m = (totalSec % 3_600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}
