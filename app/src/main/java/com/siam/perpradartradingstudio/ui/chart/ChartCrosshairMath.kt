package com.siam.perpradartradingstudio.ui.chart

import com.siam.perpradartradingstudio.data.model.ChartAxisTimezone
import java.math.BigDecimal
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

data class BarReadoutMetrics(
    val changePct: Double?,
    val takerBuyPct: Double?,
    val netDelta: Double?
)

/**
 * Active chart pane targeted by the crosshair horizontal line & right-axis readout pill.
 */
enum class CrosshairPane {
    MAIN,
    VOLUME,
    PANE_2,
    PANE_3
}

/**
 * Value formatting families for sub-pane crosshair right-axis slate pills.
 */
enum class SubPaneValueFormat {
    VOLUME,
    SIGNED_PERCENT,
    PERCENT,
    INDEX_0_100,
    MULTIPLIER_X
}

/**
 * Horizontal anchor side for the Pane 1 auto-flipping floating OHLCV + telemetry HUD.
 */
enum class HudHorizontalSide {
    LEFT,
    RIGHT
}

/**
 * Vertical layout bounds and value scale for a single chart pane.
 * `[paneTop, paneBottom]` covers the clipped pane container (hit-testing and pill clamping),
 * while `[plotTop, plotBottom]` covers the exact value-mapped plotting span.
 */
data class PaneScaleMetrics(
    val pane: CrosshairPane,
    val paneTop: Float = 0f,
    val paneH: Float = 0f,
    val plotTop: Float = paneTop,
    val plotH: Float = paneH,
    val minVal: Double = 0.0,
    val maxVal: Double = 1.0,
    val tickStep: Double = 0.0
) {
    val paneBottom: Float get() = paneTop + paneH
    val plotBottom: Float get() = plotTop + plotH
    val isValid: Boolean
        get() = paneH.isFinite() && paneH > 0f &&
            plotH.isFinite() && plotH > 0f &&
            paneTop.isFinite() && plotTop.isFinite() &&
            minVal.isFinite() && maxVal.isFinite() && maxVal > minVal
}

/**
 * Two-point timestamp & price anchor for the inline Range / Measure ruler tool.
 */
data class ChartMeasureRange(
    val startOpenTimeMs: Long,
    val startPrice: Double,
    val endOpenTimeMs: Long,
    val endPrice: Double
)

/**
 * Computed measurement metrics for the inline floating range badge.
 */
data class RangeMeasureSummary(
    val priceDelta: Double,
    val pctDelta: Double,
    val barCount: Int,
    val durationMs: Long,
    val formattedDuration: String,
    val isPositive: Boolean
)

/**
 * Computed horizontal placement of the Pane 1 floating OHLCV + telemetry HUD.
 */
data class FloatingHudPlacement(
    val side: HudHorizontalSide,
    val leftPx: Float
)

/**
 * Priority tiers for Pane 1 right-axis pills (higher value = higher priority).
 * Strict order: Crosshair > Live Last-Price + Countdown > Active Entry/SL/TP/Liq > RAVV VWAP > RAVV bands.
 */
object AxisPillPriority {
    const val CROSSHAIR = 100
    const val LIVE_PRICE = 80
    const val PRICE_LINE_DRAGGING = 70
    const val PRICE_LINE = 60
    const val RAVV_VWAP = 40
    const val RAVV_BAND = 20
}

/**
 * Input candidate for right-axis vertical collision avoidance.
 */
data class AxisPillRequest(
    val id: String,
    val desiredCenterY: Float,
    val height: Float,
    val priority: Int,
    val suppressible: Boolean = false,
    val maxNudgePx: Float = height * 2.2f
)

/**
 * Resolved right-axis pill placement strictly clamped to its owning pane.
 */
data class PlacedAxisPill(
    val id: String,
    val top: Float,
    val height: Float,
    val priority: Int
) {
    val bottom: Float get() = top + height
}

/**
 * Pure-Kotlin coordinate, snapping, culling, bar-metric, axis tick, pill collision, and draggable
 * price-line hit-test helpers ported from DMIATRL2. Zero Android/Compose imports for deterministic JVM unit testing.
 */
object ChartCrosshairMath {
    const val EMPTY_RIGHT_SNAP_MARGIN_BARS = 0.5f

    /**
     * Resolves a timestamp-anchored crosshair or marker to its current index in an ascending candle list.
     * Uses binary search so prepending older history or appending live bars never drifts.
     */
    fun resolveCandleIndex(candles: List<OhlcvCandle>, openTimeMs: Long?): Int? {
        if (openTimeMs == null || candles.isEmpty()) return null
        var lo = 0
        var hi = candles.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val ts = candles[mid].openTimeMs
            when {
                ts < openTimeMs -> lo = mid + 1
                ts > openTimeMs -> hi = mid - 1
                else -> return mid
            }
        }
        return null
    }

    /**
     * Resolves an arbitrary execution timestamp (e.g. trade fill ms) to the owning candle's `openTimeMs`
     * (the last candle whose `openTimeMs <= targetMs`), so markers remain anchored stably via [resolveCandleIndex].
     */
    fun findOwningCandleOpenTimeMs(candles: List<OhlcvCandle>, targetMs: Long): Long? {
        if (candles.isEmpty()) return null
        var lo = 0
        var hi = candles.lastIndex
        var candidate = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (candles[mid].openTimeMs <= targetMs) {
                candidate = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return candles[candidate].openTimeMs
    }

    /**
     * Maps pointer `(touchX, touchY)` to a candle index inside the active plot area.
     */
    fun mapTouchToCandleIndex(
        touchX: Float,
        touchY: Float,
        plotW: Float,
        usableH: Float,
        barWidthPx: Float,
        scrollRightOffsetBars: Float,
        candleCount: Int,
        emptyMarginBars: Float = EMPTY_RIGHT_SNAP_MARGIN_BARS
    ): Int? {
        if (candleCount <= 0 || plotW <= 0f || usableH <= 0f || barWidthPx <= 0f) return null
        if (touchX < 0f || touchX > plotW || touchY < 0f || touchY > usableH) return null

        val rightSlot = (candleCount - 1) + scrollRightOffsetBars
        val rawIdx = rightSlot - ((plotW - touchX) / barWidthPx)
        val maxIdx = candleCount - 1
        if (rawIdx > maxIdx + emptyMarginBars || rawIdx < -emptyMarginBars) return null
        return rawIdx.roundToInt().coerceIn(0, maxIdx)
    }

    /**
     * Clamping variant of [mapTouchToCandleIndex] for active scrubbing, edge auto-scrolling, and
     * range dragging: smoothly clamps to `[0, candleCount - 1]` when the pointer enters empty
     * left/right padding (such as the `24.dp` right-edge auto-scroll zone when `scrollRightOffsetBars > 0.5f`)
     * so candle snapping, Y price, and sub-pane readouts never freeze.
     */
    fun mapScrubTouchToCandleIndex(
        touchX: Float,
        touchY: Float,
        plotW: Float,
        usableH: Float,
        barWidthPx: Float,
        scrollRightOffsetBars: Float,
        candleCount: Int
    ): Int? {
        if (candleCount <= 0 || plotW <= 0f || usableH <= 0f || barWidthPx <= 0f) return null
        if (!touchX.isFinite() || !touchY.isFinite() || !scrollRightOffsetBars.isFinite()) return null
        val clampedX = touchX.coerceIn(0f, plotW)
        val clampedY = touchY.coerceIn(0f, usableH)
        if (clampedY < 0f || clampedY > usableH) return null

        val rightSlot = (candleCount - 1) + scrollRightOffsetBars
        val rawIdx = rightSlot - ((plotW - clampedX) / barWidthPx)
        if (!rawIdx.isFinite()) return null
        return rawIdx.roundToInt().coerceIn(0, candleCount - 1)
    }

    /**
     * Computes crosshair Y price:
     * - Outside the main price pane: snaps to candle close.
     * - Inside the main price pane: free-floating Y price by default, or nearest OHLC when [magnetEnabled].
     */
    fun resolveCrosshairPrice(
        touchY: Float,
        mainTop: Float,
        mainH: Float,
        minP: Double,
        maxP: Double,
        candle: OhlcvCandle?,
        magnetEnabled: Boolean
    ): Double? {
        if (maxP <= minP || mainH <= 0f) return candle?.close?.takeIf { it.isFinite() && it > 0.0 }
        val inMainPane = touchY in mainTop..(mainTop + mainH)
        if (!inMainPane) {
            return candle?.close?.takeIf { it.isFinite() && it > 0.0 }
        }
        val freePrice = maxP - (((touchY - mainTop) / mainH).toDouble() * (maxP - minP))
        if (!freePrice.isFinite() || freePrice <= 0.0) return candle?.close?.takeIf { it.isFinite() && it > 0.0 }
        if (!magnetEnabled || candle == null) return freePrice

        val candidates = doubleArrayOf(candle.open, candle.high, candle.low, candle.close)
        var best = freePrice
        var bestDist = Double.MAX_VALUE
        for (c in candidates) {
            if (!c.isFinite() || c <= 0.0) continue
            val d = abs(c - freePrice)
            if (d < bestDist) {
                bestDist = d
                best = c
            }
        }
        return best
    }

    /**
     * Section 5.6 pre-Phase-1 Y-hit test for draggable SL/TP lines.
     * Selects the closest draggable line whose screen Y is within [hitThresholdPx] (`16.dp.toPx()`).
     * Pure-Kotlin so it can be unit-tested deterministically on the JVM.
     */
    fun hitTestDraggablePriceLine(
        touchY: Float,
        mainTop: Float,
        mainH: Float,
        minP: Double,
        maxP: Double,
        lines: List<Triple<String, Double, Boolean>>, // (id, price, draggable)
        hitThresholdPx: Float
    ): String? {
        if (mainH <= 0f || maxP <= minP || hitThresholdPx <= 0f) return null
        if (touchY < mainTop - hitThresholdPx || touchY > mainTop + mainH + hitThresholdPx) return null

        var bestId: String? = null
        var bestDist = hitThresholdPx
        for ((id, price, draggable) in lines) {
            if (!draggable || !price.isFinite() || price <= 0.0) continue
            val y = mainTop + (((maxP - price) / (maxP - minP)) * mainH).toFloat()
            val d = abs(touchY - y)
            if (d <= bestDist) {
                bestDist = d
                bestId = id
            }
        }
        return bestId
    }

    fun yForPrice(price: Double, mainTop: Float, mainH: Float, minP: Double, maxP: Double): Float {
        if (maxP <= minP || mainH <= 0f) return mainTop
        return mainTop + (((maxP - price) / (maxP - minP)) * mainH).toFloat()
    }

    fun priceForY(y: Float, mainTop: Float, mainH: Float, minP: Double, maxP: Double): Double {
        if (maxP <= minP || mainH <= 0f) return minP
        return maxP - (((y - mainTop) / mainH).toDouble() * (maxP - minP))
    }

    /**
     * Computes human-readable axis ticks inside `[minVal, maxVal]` using standard
     * `1, 2, 2.5, 5 × 10^n` steps (TradingView-style round price/metric grid).
     *
     * Handles degenerate inputs safely:
     * - Non-finite bounds, inverted bounds (`maxVal < minVal`), or `targetCount <= 0` return `emptyList()`.
     * - Flat or sub-epsilon ranges return `listOf(minVal)`.
     */
    fun computeNiceTicks(minVal: Double, maxVal: Double, targetCount: Int = 5): List<Double> {
        if (!minVal.isFinite() || !maxVal.isFinite()) return emptyList()
        if (targetCount <= 0 || maxVal < minVal) return emptyList()

        val range = maxVal - minVal
        if (!range.isFinite()) return emptyList()
        val scaleRef = max(abs(minVal), abs(maxVal))
        if (range == 0.0 || (scaleRef > 0.0 && range <= scaleRef * 1e-12) || range <= 1e-300) {
            return listOf(if (abs(minVal) == 0.0) 0.0 else minVal)
        }

        val safeTarget = targetCount.coerceAtMost(50)
        if (safeTarget == 1) {
            val mid = minVal + range / 2.0
            return listOf(if (abs(mid) <= max(1e-300, scaleRef * 1e-12)) 0.0 else mid)
        }

        val rawStep = range / (safeTarget - 1).coerceAtLeast(1)
        val baseExp = floor(log10(rawStep)).toInt()
        val mantissas = doubleArrayOf(1.0, 2.0, 2.5, 5.0)

        var bestTicks: List<Double> = emptyList()
        var bestScore = Double.MAX_VALUE

        for (exp in (baseExp - 1)..(baseExp + 1)) {
            val mag = 10.0.pow(exp)
            if (!mag.isFinite() || mag <= 0.0) continue
            for (m in mantissas) {
                val step = m * mag
                if (!step.isFinite() || step <= 0.0) continue
                if (abs(minVal / step) > 1e15 || abs(maxVal / step) > 1e15) continue

                val eps = step * 1e-9
                val firstIdx = ceil((minVal - eps) / step).toLong()
                val lastIdx = floor((maxVal + eps) / step).toLong()
                val count = lastIdx - firstIdx + 1L
                if (count <= 0L || count > 100L) continue

                val countDiff = abs(count.toDouble() - safeTarget.toDouble())
                val underPenalty = if (count < 2L) 10.0 else 0.0
                val overPenalty = if (count > safeTarget + 2) 0.5 else 0.0
                val coverage = (((lastIdx - firstIdx).toDouble() * step) / range).coerceIn(0.0, 1.0)
                val coveragePenalty = (1.0 - coverage) * 0.25
                val mantissaTie = if (m == 2.5) 0.02 else 0.0
                val score = countDiff + underPenalty + overPenalty + coveragePenalty + mantissaTie

                if (score < bestScore) {
                    val isHalf = m == 2.5
                    val scaledInt = if (isHalf) 25L else m.toLong()
                    val scaledExp = if (isHalf) exp - 1 else exp
                    val list = ArrayList<Double>(count.toInt())
                    for (k in firstIdx..lastIdx) {
                        val v = BigDecimal.valueOf(k)
                            .multiply(BigDecimal.valueOf(scaledInt))
                            .scaleByPowerOfTen(scaledExp)
                            .toDouble()
                        if (v.isFinite() && v >= minVal - eps && v <= maxVal + eps) {
                            list.add(if (abs(v) <= eps) 0.0 else v)
                        }
                    }
                    if (list.isNotEmpty()) {
                        bestScore = score
                        bestTicks = list
                    }
                }
            }
        }

        return if (bestTicks.isNotEmpty()) bestTicks else listOf(minVal, maxVal)
    }

    /**
     * Returns the minimum decimal places required to render distinct values spaced by [step]
     * (supporting `1, 2, 2.5, 5 × 10^n` nice steps without IEEE-754 subtraction noise).
     */
    fun decimalsForStep(step: Double, maxDecimals: Int = 8): Int {
        if (!step.isFinite() || step <= 0.0) return 0
        val exp = floor(log10(step) + 1e-9).toInt()
        val mantissa = step / 10.0.pow(exp)
        val extra = if (abs(mantissa - 2.5) < 0.05) 1 else 0
        return (-exp + extra).coerceIn(0, maxDecimals.coerceAtLeast(0))
    }

    /**
     * Clamps the top Y coordinate of an axis text label or value pill so it stays strictly inside
     * `[paneTop, paneTop + paneHeight]` (with [marginPx] padding whenever pane height permits)
     * and is never sliced by the pane's `clipRect`.
     */
    fun clampAxisItemTop(
        desiredTop: Float,
        paneTop: Float,
        paneHeight: Float,
        itemHeight: Float,
        marginPx: Float = 2f
    ): Float {
        if (!desiredTop.isFinite() || !paneTop.isFinite() || !paneHeight.isFinite() || !itemHeight.isFinite()) {
            return if (paneTop.isFinite()) paneTop else 0f
        }
        val safePaneH = paneHeight.coerceAtLeast(0f)
        val safeItemH = itemHeight.coerceAtLeast(0f)
        val safeMargin = marginPx.coerceAtLeast(0f)
        val effectiveMargin = safeMargin.coerceAtMost(((safePaneH - safeItemH) / 2f).coerceAtLeast(0f))
        val minTop = paneTop + effectiveMargin
        val maxTop = (paneTop + safePaneH - safeItemH - effectiveMargin).coerceAtLeast(minTop)
        return desiredTop.coerceIn(minTop, maxTop)
    }

    /**
     * Computes exact height for the live last-price (+ optional countdown) pill with crisp spacing.
     */
    fun computeLivePricePillHeight(priceHeightPx: Float, countdownHeightPx: Float?): Float {
        val safePriceH = if (priceHeightPx.isFinite()) priceHeightPx.coerceAtLeast(0f) else 0f
        val safeCdH = countdownHeightPx?.takeIf { it.isFinite() && it > 0f }
        return safePriceH + (if (safeCdH != null) safeCdH + 2f else 0f) + 6f
    }

    /**
     * Returns true when two vertical intervals `[topA, bottomA]` and `[topB, bottomB]` overlap
     * (expanded by [padPx]), used to suppress gray axis ticks that would peek partially behind pills.
     */
    fun overlapsVerticalRange(
        topA: Float,
        bottomA: Float,
        topB: Float,
        bottomB: Float,
        padPx: Float = 1f
    ): Boolean = topA < bottomB + padPx && bottomA > topB - padPx

    /**
     * Runs a priority-ordered vertical collision-avoidance pass across right-axis pills inside
     * `[paneTop, paneTop + paneHeight]`.
     *
     * - Processes pills highest-priority first so Crosshair and Live Price keep exact/unobstructed slots.
     * - Preserves price-axis monotonicity (a higher-price pill never jumps below a lower-price pill).
     * - Nudges colliding lower-priority pills to the nearest monotonic free slot within `maxNudgePx`.
     * - Suppresses `suppressible = true` pills (e.g., RAVV bands/VWAP) if no monotonic slot exists
     *   within `maxNudgePx`, preventing misleading inverted price ordering on the right axis.
     * - Returns placed pills sorted by `priority` ASCENDING so drawing in iteration order paints
     *   higher-priority pills on top even in degenerate tiny-pane fallbacks.
     */
    fun resolveAxisPillLayout(
        requests: List<AxisPillRequest>,
        paneTop: Float,
        paneHeight: Float,
        minGapPx: Float = 2f
    ): List<PlacedAxisPill> {
        if (requests.isEmpty() || !paneTop.isFinite() || !paneHeight.isFinite() || paneHeight <= 0f) {
            return emptyList()
        }
        val safeGap = if (minGapPx.isFinite()) minGapPx.coerceAtLeast(0f) else 0f
        val eps = 1e-3f

        val sorted = requests
            .filter { it.desiredCenterY.isFinite() && it.height.isFinite() && it.height > 0f }
            .sortedWith(compareByDescending<AxisPillRequest> { it.priority }.thenBy { it.desiredCenterY })

        class PlacedEntry(val pill: PlacedAxisPill, val desiredCenterY: Float)
        val placed = ArrayList<PlacedEntry>(sorted.size)

        fun overlapsAny(top: Float, h: Float): Boolean {
            val bot = top + h
            for (entry in placed) {
                val p = entry.pill
                if (top < p.bottom + safeGap - eps && bot > p.top - safeGap + eps) return true
            }
            return false
        }

        fun respectsMonotonicOrder(top: Float, req: AxisPillRequest): Boolean {
            val bot = top + req.height
            for (entry in placed) {
                val p = entry.pill
                val dy = req.desiredCenterY - entry.desiredCenterY
                if (dy < -eps) {
                    // Strictly higher price (smaller Y) must remain above p
                    if (bot > p.top - safeGap + eps) return false
                } else if (dy > eps) {
                    // Strictly lower price (larger Y) must remain below p
                    if (top < p.bottom + safeGap - eps) return false
                }
            }
            return true
        }

        fun findBestFreeTop(
            req: AxisPillRequest,
            clampedTop: Float,
            minTop: Float,
            maxTop: Float,
            enforceMaxNudge: Boolean,
            enforceMonotonic: Boolean
        ): Float? {
            val maxNudge = if (enforceMaxNudge) req.maxNudgePx.coerceAtLeast(0f) else Float.POSITIVE_INFINITY
            val candidates = ArrayList<Float>(placed.size * 2 + 2)
            for (entry in placed) {
                val p = entry.pill
                candidates.add(p.top - safeGap - req.height)
                candidates.add(p.bottom + safeGap)
            }
            candidates.add(minTop)
            candidates.add(maxTop)

            var bestCand: Float? = null
            var bestCenterDist = Float.POSITIVE_INFINITY
            var bestTopShift = Float.POSITIVE_INFINITY

            for (cand in candidates) {
                if (cand < minTop - 0.01f || cand > maxTop + 0.01f) continue
                val bounded = cand.coerceIn(minTop, maxTop)
                val shift = abs(bounded - clampedTop)
                if (shift > maxNudge + 0.01f) continue
                if (overlapsAny(bounded, req.height)) continue
                if (enforceMonotonic && !respectsMonotonicOrder(bounded, req)) continue

                val centerDist = abs((bounded + req.height / 2f) - req.desiredCenterY)
                if (centerDist < bestCenterDist - 0.01f ||
                    (abs(centerDist - bestCenterDist) <= 0.01f && shift < bestTopShift)
                ) {
                    bestCenterDist = centerDist
                    bestTopShift = shift
                    bestCand = bounded
                }
            }
            return bestCand
        }

        for (req in sorted) {
            val clampedTop = clampAxisItemTop(
                desiredTop = req.desiredCenterY - req.height / 2f,
                paneTop = paneTop,
                paneHeight = paneHeight,
                itemHeight = req.height,
                marginPx = 0f
            )
            val minTop = paneTop
            val maxTop = (paneTop + paneHeight - req.height).coerceAtLeast(paneTop)

            val resolvedTop: Float? = if (!overlapsAny(clampedTop, req.height) && respectsMonotonicOrder(clampedTop, req)) {
                clampedTop
            } else {
                val nudgedMonotonic = findBestFreeTop(
                    req = req,
                    clampedTop = clampedTop,
                    minTop = minTop,
                    maxTop = maxTop,
                    enforceMaxNudge = true,
                    enforceMonotonic = true
                )
                when {
                    nudgedMonotonic != null -> nudgedMonotonic
                    req.suppressible -> null
                    else -> {
                        findBestFreeTop(
                            req = req,
                            clampedTop = clampedTop,
                            minTop = minTop,
                            maxTop = maxTop,
                            enforceMaxNudge = false,
                            enforceMonotonic = true
                        ) ?: findBestFreeTop(
                            req = req,
                            clampedTop = clampedTop,
                            minTop = minTop,
                            maxTop = maxTop,
                            enforceMaxNudge = false,
                            enforceMonotonic = false
                        ) ?: clampedTop
                    }
                }
            }

            if (resolvedTop != null) {
                placed.add(
                    PlacedEntry(
                        pill = PlacedAxisPill(
                            id = req.id,
                            top = resolvedTop,
                            height = req.height,
                            priority = req.priority
                        ),
                        desiredCenterY = req.desiredCenterY
                    )
                )
            }
        }

        return placed
            .map { it.pill }
            .sortedWith(compareBy<PlacedAxisPill> { it.priority }.thenBy { it.top })
    }

    /**
     * Formats a metric sub-pane axis tick or live value with step-aware precision so adjacent ticks
     * remain clean and distinct across SMPE, Funding %, Basis %, VALT Scale, and Crowding panes.
     */
    fun formatMetricAxisValue(
        value: Double,
        step: Double,
        unitSuffix: String,
        isLivePill: Boolean = false
    ): String {
        if (!value.isFinite()) return "--"
        val clean = if (abs(value) < 1e-12) 0.0 else value
        val absStep = if (step.isFinite() && step > 0.0) abs(step) else abs(clean)
        val decimals = when {
            unitSuffix.isEmpty() -> {
                val stepDec = decimalsForStep(absStep, maxDecimals = 2)
                if (stepDec == 0 && (!isLivePill || abs(clean - round(clean)) < 1e-6)) 0 else max(1, stepDec)
            }
            unitSuffix == "%" -> {
                val stepDec = decimalsForStep(absStep, maxDecimals = 4)
                when {
                    isLivePill && abs(clean) > 0.0 && abs(clean) < 0.01 -> max(4, stepDec)
                    isLivePill && abs(clean) < 0.1 -> max(3, stepDec)
                    isLivePill -> max(2, stepDec)
                    else -> max(1, stepDec)
                }
            }
            else -> max(2, decimalsForStep(absStep, maxDecimals = 4))
        }
        return String.format(Locale.US, "%.${decimals}f%s", clean, unitSuffix)
    }

    /**
     * Computes clipped screen X bounds for a time range, returning `null` when both endpoints
     * lie off-screen on the same side.
     */
    fun computeRangeVisibleBounds(
        candles: List<OhlcvCandle>,
        startTimestampMs: Long,
        endTimestampMs: Long,
        plotW: Float,
        xForIndex: (Int) -> Float
    ): Pair<Float, Float>? {
        if (candles.isEmpty() || plotW <= 0f) return null
        val sIdx = candles.indexOfFirst { it.openTimeMs >= startTimestampMs }
        val eIdx = candles.indexOfLast { it.openTimeMs <= endTimestampMs }
        if (sIdx < 0 || eIdx < sIdx) return null
        val rawX1 = xForIndex(sIdx)
        val rawX2 = xForIndex(eIdx)
        if (max(rawX1, rawX2) < 0f || min(rawX1, rawX2) > plotW) return null
        return rawX1.coerceIn(0f, plotW) to rawX2.coerceIn(0f, plotW)
    }

    fun computeBarMetrics(candle: OhlcvCandle): BarReadoutMetrics {
        val changePct = if (candle.open.isFinite() && candle.open > 0.0 && candle.close.isFinite()) {
            ((candle.close - candle.open) / candle.open) * 100.0
        } else null
        val tb = candle.takerBuyBaseVolume?.takeIf { it.isFinite() && it >= 0.0 }
        val takerBuyPct = if (tb != null && candle.volume.isFinite() && candle.volume > 0.0) {
            ((tb / candle.volume) * 100.0).coerceIn(0.0, 100.0)
        } else null
        val netDelta = if (tb != null && candle.volume.isFinite() && candle.volume >= 0.0) {
            (2.0 * tb) - candle.volume
        } else null
        return BarReadoutMetrics(changePct = changePct, takerBuyPct = takerBuyPct, netDelta = netDelta)
    }

    fun shouldShowClearButton(
        hasSelection: Boolean,
        hasPendingRange: Boolean,
        hasCrosshair: Boolean
    ): Boolean = hasSelection || hasPendingRange || hasCrosshair

    fun formatVolumeCompact(volume: Double): String {
        if (!volume.isFinite()) return "--"
        val a = abs(volume)
        return when {
            a >= 1_000_000_000.0 -> String.format(Locale.US, "%.2fB", volume / 1_000_000_000.0)
            a >= 1_000_000.0 -> String.format(Locale.US, "%.2fM", volume / 1_000_000.0)
            a >= 1_000.0 -> String.format(Locale.US, "%.1fK", volume / 1_000.0)
            a >= 10.0 -> String.format(Locale.US, "%.1f", volume)
            else -> String.format(Locale.US, "%.2f", volume)
        }
    }

    /**
     * Resolves which chart pane contains pointer [touchY] using each pane's vertical container bounds.
     * Returns `null` when [touchY] is non-finite or falls outside all active panes (e.g., time axis).
     */
    fun detectCrosshairPane(
        touchY: Float,
        panes: List<PaneScaleMetrics>
    ): PaneScaleMetrics? {
        if (!touchY.isFinite() || panes.isEmpty()) return null
        val active = panes.filter { it.paneH.isFinite() && it.paneH > 0f && it.paneTop.isFinite() }
        if (active.isEmpty()) return null
        val lastIdx = active.lastIndex
        for (i in active.indices) {
            val p = active[i]
            val inside = if (i == lastIdx) {
                touchY >= p.paneTop && touchY <= p.paneBottom
            } else {
                touchY >= p.paneTop && touchY < p.paneBottom
            }
            if (inside) return p
        }
        return null
    }

    /**
     * Converts a pointer Y coordinate inside a sub-pane into its linearly mapped data value
     * within `[metrics.minVal, metrics.maxVal]`, clamping pointer Y inside `[plotTop, plotBottom]`.
     */
    fun valueForSubPaneY(
        touchY: Float,
        metrics: PaneScaleMetrics
    ): Double? {
        if (!touchY.isFinite() || !metrics.isValid) return null
        val clampedY = touchY.coerceIn(metrics.plotTop, metrics.plotBottom)
        val frac = ((clampedY - metrics.plotTop) / metrics.plotH).toDouble().coerceIn(0.0, 1.0)
        val raw = metrics.maxVal - frac * (metrics.maxVal - metrics.minVal)
        if (!raw.isFinite()) return null
        val clamped = raw.coerceIn(metrics.minVal, metrics.maxVal)
        return if (abs(clamped) < 1e-12) 0.0 else clamped
    }

    /**
     * Inverse of [valueForSubPaneY]: maps a sub-pane value back to screen Y inside `[plotTop, plotBottom]`.
     */
    fun yForSubPaneValue(
        value: Double,
        metrics: PaneScaleMetrics
    ): Float? {
        if (!value.isFinite() || !metrics.isValid) return null
        val clamped = value.coerceIn(metrics.minVal, metrics.maxVal)
        val frac = ((metrics.maxVal - clamped) / (metrics.maxVal - metrics.minVal)).toFloat().coerceIn(0f, 1f)
        return metrics.plotTop + frac * metrics.plotH
    }

    /**
     * Formats a hovered sub-pane value for the right-axis crosshair slate pill.
     * Examples: `1.82M` (Volume), `+1.45%` (OI/Flow), `68.4` (TSI), `1.52x` (SMPE), `2.35%` (RIT).
     */
    fun formatSubPaneValue(
        value: Double,
        format: SubPaneValueFormat,
        tickStep: Double = 0.0
    ): String {
        if (!value.isFinite()) return "--"
        val clean = if (abs(value) < 1e-12) 0.0 else value
        return when (format) {
            SubPaneValueFormat.VOLUME -> formatVolumeCompact(clean.coerceAtLeast(0.0))
            SubPaneValueFormat.SIGNED_PERCENT -> {
                val absVal = abs(clean)
                val dec = when {
                    absVal >= 10.0 && (!tickStep.isFinite() || tickStep <= 0.0 || tickStep >= 0.5) -> 1
                    absVal < 0.01 -> 4
                    absVal < 0.1 -> 3
                    else -> 2
                }
                val zeroThreshold = 0.5 * 10.0.pow(-dec.toDouble())
                if (absVal < zeroThreshold) {
                    "0.00%"
                } else {
                    String.format(Locale.US, "%+.${dec}f%%", clean)
                }
            }
            SubPaneValueFormat.PERCENT -> {
                val safe = if (abs(clean) < 0.005) 0.0 else clean
                String.format(Locale.US, "%.2f%%", safe)
            }
            SubPaneValueFormat.INDEX_0_100 -> {
                val safe = if (abs(clean) < 0.05) 0.0 else clean
                String.format(Locale.US, "%.1f", safe)
            }
            SubPaneValueFormat.MULTIPLIER_X -> {
                val stepDec = if (tickStep.isFinite() && tickStep > 0.0) {
                    decimalsForStep(tickStep, maxDecimals = 4)
                } else {
                    2
                }
                val dec = max(2, stepDec).coerceAtMost(4)
                val safe = if (abs(clean) < 0.5 * 10.0.pow(-dec.toDouble())) 0.0 else clean
                String.format(Locale.US, "%.${dec}fx", safe)
            }
        }
    }

    /**
     * Resolves a time-aligned indicator item matching [targetOpenTimeMs] without silently
     * attributing another historical bar's telemetry on a timestamp miss:
     * - Returns the exact timestamp match via O(1) [preferredIdx] fast path or binary search.
     * - Only falls back to `items.last()` when [targetOpenTimeMs] is strictly newer than the last
     *   aligned item (i.e. a live WebSocket bar rolled 1 bar ahead of the REST telemetry bundle).
     * - Returns `null` for unaligned historical bars (so legends display `—`).
     */
    fun <T> resolveAlignedItemByTime(
        items: List<T>,
        preferredIdx: Int,
        targetOpenTimeMs: Long?,
        timeSelector: (T) -> Long
    ): T? {
        if (items.isEmpty()) return null
        val direct = items.getOrNull(preferredIdx)
        if (targetOpenTimeMs == null) {
            return direct ?: items.lastOrNull()
        }
        if (direct != null && timeSelector(direct) == targetOpenTimeMs) {
            return direct
        }
        var lo = 0
        var hi = items.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val ts = timeSelector(items[mid])
            when {
                ts < targetOpenTimeMs -> lo = mid + 1
                ts > targetOpenTimeMs -> hi = mid - 1
                else -> return items[mid]
            }
        }
        if (targetOpenTimeMs > timeSelector(items.last())) {
            return items.last()
        }
        return null
    }

    /**
     * Formats a distinct 2-character right-axis pill prefix for position and pending limit lines
     * so pending limits (`LL` / `LS`) never collide visually with liquidation (`LI`).
     */
    fun formatPriceLineAxisPrefix(id: String, label: String): String {
        val trimmed = label.trim()
        if (id.startsWith("LIM_") || trimmed.startsWith("LIM", ignoreCase = true)) {
            val upper = trimmed.uppercase(Locale.US)
            return when {
                upper.endsWith(" L") || upper.contains("LONG") -> "LL"
                upper.endsWith(" S") || upper.contains("SHORT") -> "LS"
                else -> "LM"
            }
        }
        return trimmed.take(2).uppercase(Locale.US)
    }

    /**
     * Resolves an open timestamp to its exact candle index or, if absent, the nearest candle index
     * in an ascending [candles] list.
     */
    fun resolveNearestCandleIndex(candles: List<OhlcvCandle>, openTimeMs: Long): Int? {
        if (candles.isEmpty()) return null
        resolveCandleIndex(candles, openTimeMs)?.let { return it }
        var lo = 0
        var hi = candles.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val ts = candles[mid].openTimeMs
            if (ts < openTimeMs) lo = mid + 1 else hi = mid - 1
        }
        val rightIdx = lo.coerceIn(0, candles.lastIndex)
        val leftIdx = hi.coerceIn(0, candles.lastIndex)
        val dLeft = abs(candles[leftIdx].openTimeMs - openTimeMs)
        val dRight = abs(candles[rightIdx].openTimeMs - openTimeMs)
        return if (dLeft <= dRight) leftIdx else rightIdx
    }

    /**
     * Computes `ΔPrice`, `Δ%`, bar count, and human-readable duration for the inline Range/Measure badge.
     */
    fun computeRangeMeasure(
        candles: List<OhlcvCandle>,
        startOpenTimeMs: Long,
        startPrice: Double,
        endOpenTimeMs: Long,
        endPrice: Double
    ): RangeMeasureSummary? {
        if (candles.isEmpty()) return null
        if (!startPrice.isFinite() || startPrice <= 0.0 || !endPrice.isFinite() || endPrice <= 0.0) return null
        if (startOpenTimeMs < 0L || endOpenTimeMs < 0L) return null

        val sIdx = resolveNearestCandleIndex(candles, startOpenTimeMs) ?: return null
        val eIdx = resolveNearestCandleIndex(candles, endOpenTimeMs) ?: return null
        val rawDelta = endPrice - startPrice
        val priceDelta = if (abs(rawDelta) < 1e-12) 0.0 else rawDelta
        val rawPct = (priceDelta / startPrice) * 100.0
        val pctDelta = if (abs(rawPct) < 1e-12) 0.0 else rawPct
        if (!priceDelta.isFinite() || !pctDelta.isFinite()) return null

        val barCount = abs(eIdx - sIdx)
        val durationMs = abs(endOpenTimeMs - startOpenTimeMs)
        return RangeMeasureSummary(
            priceDelta = priceDelta,
            pctDelta = pctDelta,
            barCount = barCount,
            durationMs = durationMs,
            formattedDuration = formatElapsedDuration(durationMs),
            isPositive = priceDelta >= 0.0
        )
    }

    /**
     * Formats an elapsed millisecond duration concisely (e.g. `0m`, `45s`, `35m`, `1h 10m`, `2h`, `1d 4h`).
     */
    fun formatElapsedDuration(durationMs: Long): String {
        if (durationMs <= 0L) return "0m"
        val totalSec = durationMs / 1_000L
        if (totalSec < 60L) return "${totalSec}s"
        val totalMin = totalSec / 60L
        val days = totalMin / 1_440L
        val hours = (totalMin % 1_440L) / 60L
        val mins = totalMin % 60L
        return buildString {
            if (days > 0L) {
                append("${days}d")
                if (hours > 0L) append(" ${hours}h")
                if (mins > 0L) append(" ${mins}m")
            } else if (hours > 0L) {
                append("${hours}h")
                if (mins > 0L) append(" ${mins}m")
            } else {
                append("${mins}m")
            }
        }
    }

    /**
     * Formats signed price delta using the symbol's fixed decimal [precision] (without auto-bumping
     * small deltas to extra decimals).
     */
    fun formatRangePriceDelta(delta: Double, precision: Int): String {
        if (!delta.isFinite()) return "--"
        val dec = precision.coerceIn(0, 8)
        val zeroThreshold = 0.5 * 10.0.pow(-dec.toDouble())
        val clean = if (abs(delta) < zeroThreshold) 0.0 else delta
        return String.format(Locale.US, "%+.${dec}f", clean)
    }

    /**
     * Formats the two inline measurement badge lines:
     * - Line 1: `+0.01240 (+11.82%)`
     * - Line 2: `14 bars · 1h 10m`
     */
    fun formatRangeBadgeLines(summary: RangeMeasureSummary, precision: Int): Pair<String, String> {
        val pricePart = formatRangePriceDelta(summary.priceDelta, precision)
        val pctClean = if (abs(summary.pctDelta) < 0.005) 0.0 else summary.pctDelta
        val pctPart = String.format(Locale.US, "%+.2f%%", pctClean)
        val line1 = "$pricePart ($pctPart)"
        val barLabel = if (summary.barCount == 1) "1 bar" else "${summary.barCount} bars"
        val line2 = "$barLabel · ${summary.formattedDuration}"
        return line1 to line2
    }

    /**
     * Computes percentage distance of [targetPrice] from [livePrice] (`((target - live) / live) * 100`).
     */
    fun computePctFromLivePrice(targetPrice: Double, livePrice: Double): Double? {
        if (!targetPrice.isFinite() || !livePrice.isFinite() || targetPrice <= 0.0 || livePrice <= 0.0) {
            return null
        }
        val pct = ((targetPrice - livePrice) / livePrice) * 100.0
        if (!pct.isFinite()) return null
        return if (abs(pct) < 1e-12) 0.0 else pct
    }

    /**
     * Auto-flips the floating Pane 1 OHLCV + telemetry HUD horizontally away from [crosshairX]
     * so the user's finger never occludes the readout:
     * - Crosshair on left half (`crosshairX < plotW / 2`) -> HUD placed on [HudHorizontalSide.RIGHT].
     * - Crosshair on right half (`crosshairX >= plotW / 2`) -> HUD placed on [HudHorizontalSide.LEFT].
     * Optional [previousSide] + [hysteresisPx] prevents midpoint flicker during live scrubbing,
     * and [rightMarginPx] lets Main-pane mode reserve clearance for the `+` quick-order badge.
     */
    fun computeFloatingHudPlacement(
        crosshairX: Float,
        plotW: Float,
        hudWidthPx: Float,
        marginPx: Float = 8f,
        previousSide: HudHorizontalSide? = null,
        hysteresisPx: Float = 0f,
        rightMarginPx: Float = marginPx
    ): FloatingHudPlacement {
        val safePlotW = if (plotW.isFinite() && plotW > 0f) plotW else 0f
        val safeHudW = if (hudWidthPx.isFinite() && hudWidthPx > 0f) hudWidthPx else 0f
        val safeLeftMargin = if (marginPx.isFinite() && marginPx > 0f) marginPx else 0f
        val safeRightMargin = if (rightMarginPx.isFinite() && rightMarginPx > 0f) rightMarginPx else safeLeftMargin
        val safeCx = if (crosshairX.isFinite()) crosshairX else safePlotW
        val midX = safePlotW * 0.5f
        val safeHyst = if (previousSide != null && hysteresisPx.isFinite() && hysteresisPx > 0f) hysteresisPx else 0f

        val side = when (previousSide) {
            HudHorizontalSide.LEFT ->
                if (safeCx < midX - safeHyst) HudHorizontalSide.RIGHT else HudHorizontalSide.LEFT
            HudHorizontalSide.RIGHT ->
                if (safeCx > midX + safeHyst) HudHorizontalSide.LEFT else HudHorizontalSide.RIGHT
            null ->
                if (safeCx < midX) HudHorizontalSide.RIGHT else HudHorizontalSide.LEFT
        }

        val maxLeft = (safePlotW - safeHudW - safeRightMargin).coerceAtLeast(0f)
        val minLeft = safeLeftMargin.coerceAtMost(maxLeft)
        val leftPx = when (side) {
            HudHorizontalSide.LEFT -> minLeft
            HudHorizontalSide.RIGHT -> maxLeft
        }
        return FloatingHudPlacement(side = side, leftPx = leftPx)
    }

    /**
     * Computes gentle horizontal auto-scroll delta (in bars) per tick when scrubbing within
     * [edgeZonePx] (e.g. `24.dp`) of the left or right plot edge:
     * - Left edge -> negative delta (decreases `scrollRightOffsetBars`, revealing older candles).
     * - Right edge -> positive delta (increases `scrollRightOffsetBars`, revealing newer candles).
     * - Interior safe zone -> `0f`.
     */
    fun computeEdgeAutoScrollBars(
        touchX: Float,
        plotW: Float,
        edgeZonePx: Float,
        maxBarsPerTick: Float = 0.65f
    ): Float {
        if (!touchX.isFinite() || !plotW.isFinite() || !edgeZonePx.isFinite() || !maxBarsPerTick.isFinite()) {
            return 0f
        }
        if (plotW <= 0f || edgeZonePx <= 0f || maxBarsPerTick <= 0f) return 0f
        val effectiveZone = min(edgeZonePx, plotW * 0.25f)
        if (effectiveZone <= 0f) return 0f

        return when {
            touchX < effectiveZone -> {
                val depth = ((effectiveZone - touchX.coerceAtLeast(0f)) / effectiveZone).coerceIn(0f, 1f)
                -(0.25f + 0.75f * depth) * maxBarsPerTick
            }
            touchX > plotW - effectiveZone -> {
                val depth = ((touchX.coerceAtMost(plotW) - (plotW - effectiveZone)) / effectiveZone).coerceIn(0f, 1f)
                (0.25f + 0.75f * depth) * maxBarsPerTick
            }
            else -> 0f
        }
    }

    /**
     * Resolves the effective crosshair target pane: falls back to [mainMetrics] whenever a
     * non-main sub-pane is disabled or has an invalid/empty scale (`!detected.isValid`), so
     * tapping/scrubbing a disabled TSI/RIT pane or an all-hidden OI+Flow pane never produces a
     * dead `subPaneValue = null` crosshair that suppresses the Main pane price readout.
     */
    fun resolveCrosshairTargetPane(
        detected: PaneScaleMetrics?,
        mainMetrics: PaneScaleMetrics
    ): PaneScaleMetrics {
        if (detected == null) return mainMetrics
        if (detected.pane == CrosshairPane.MAIN) return detected
        return if (detected.isValid) detected else mainMetrics
    }

    /**
     * Pure-Kotlin hit test for clickable sub-pane header legend pills (e.g., Pane 2 & Pane 3).
     * Strictly clamps each header's vertical hit box inside its owning pane's `[paneTop, paneBottom]`
     * and horizontal hit box inside `[0f, plotW]` so touch targets never bleed across pane dividers.
     */
    fun hitTestPaneHeader(
        touchX: Float,
        touchY: Float,
        plotW: Float,
        headerHitPadPx: Float,
        headerHitMinHeightPx: Float,
        candidates: List<Triple<CrosshairPane, PaneScaleMetrics, FloatArray?>> // (pane, metrics, [left, top, right, bottom])
    ): CrosshairPane? {
        if (!touchX.isFinite() || !touchY.isFinite() || !plotW.isFinite() || plotW <= 0f) return null
        val safePad = if (headerHitPadPx.isFinite()) headerHitPadPx.coerceAtLeast(0f) else 0f
        val safeMinH = if (headerHitMinHeightPx.isFinite()) headerHitMinHeightPx.coerceAtLeast(0f) else 0f

        for ((pane, metrics, rect) in candidates) {
            if (rect == null || rect.size < 4) continue
            if (!metrics.paneTop.isFinite() || !metrics.paneH.isFinite() || metrics.paneH <= 0f) continue
            val rectTop = rect[1]
            val rectRight = rect[2]
            val rectBottom = rect[3]
            if (!rectTop.isFinite() || !rectRight.isFinite() || !rectBottom.isFinite()) continue

            val paneTop = metrics.paneTop
            val paneBottom = metrics.paneBottom
            val hitLeft = 0f
            val hitRight = min(plotW, rectRight + safePad).coerceAtLeast(hitLeft)
            val hitTop = max(paneTop, rectTop - 4f)
            val hitBottom = min(paneBottom, max(rectBottom + 8f, rectTop + safeMinH))
            if (hitBottom >= hitTop && touchX in hitLeft..hitRight && touchY in hitTop..hitBottom) {
                return pane
            }
        }
        return null
    }

    /**
     * Compact timezone tag for the bottom-right chart axis corner cell (e.g. `UTC`, `EST`, `UTC+6`, `UTC+5:30`).
     */
    fun formatAxisTimezoneTag(
        mode: ChartAxisTimezone,
        timeZone: TimeZone,
        sampleTimeMs: Long
    ): String {
        if (mode == ChartAxisTimezone.UTC) return "UTC"
        val date = Date(sampleTimeMs)
        val shortName = timeZone.getDisplayName(timeZone.inDaylightTime(date), TimeZone.SHORT, Locale.US)
            .trim()
        if (shortName.isNotEmpty() && shortName.length <= 5 && !shortName.startsWith("GMT", ignoreCase = true)) {
            return shortName
        }
        val offsetMs = timeZone.getOffset(sampleTimeMs)
        val totalMin = offsetMs / 60_000
        if (totalMin == 0) return "UTC"
        val sign = if (totalMin >= 0) "+" else "-"
        val absMin = abs(totalMin)
        val h = absMin / 60
        val m = absMin % 60
        return if (m == 0) "UTC$sign$h" else String.format(Locale.US, "UTC%s%d:%02d", sign, h, m)
    }
}
