package com.siam.perpradartradingstudio.ui.chart

import java.math.BigDecimal
import java.util.Locale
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
}
