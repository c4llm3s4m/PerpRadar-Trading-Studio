package com.siam.perpradartradingstudio.data.engine

import com.siam.perpradartradingstudio.data.model.KlineCandle
import kotlin.math.abs
import kotlin.math.max

data class DmiBar(
    val diPlus: Double?,
    val diMinus: Double?,
    val adx: Double?
)

/**
 * TradingView Pine Script v6 compatible math helpers:
 * `ta.rma`, `ta.atr`, `ta.dmi`, `ta.sma`, `ta.crossover`, `ta.crossunder`.
 */
object WilderDmi {

    fun trueRange(curr: KlineCandle, prevClose: Double?): Double {
        val hl = curr.high - curr.low
        if (prevClose == null || !prevClose.isFinite()) return max(0.0, hl)
        val hc = abs(curr.high - prevClose)
        val lc = abs(curr.low - prevClose)
        return max(hl, max(hc, lc))
    }

    /**
     * Pine Script `ta.rma(source, length)`:
     * Seeds with the simple mean of the first [length] non-null values, then:
     * `rma[i] = (rma[i-1] * (length - 1) + source[i]) / length`.
     */
    fun rma(values: List<Double?>, length: Int): List<Double?> {
        val safeLen = length.coerceAtLeast(1)
        val out = MutableList<Double?>(values.size) { null }
        var seedSum = 0.0
        var seedCount = 0
        var prevRma: Double? = null

        for (i in values.indices) {
            val v = values[i]
            if (v == null || !v.isFinite()) {
                out[i] = prevRma
                continue
            }
            if (prevRma == null) {
                seedSum += v
                seedCount++
                if (seedCount == safeLen) {
                    prevRma = seedSum / safeLen.toDouble()
                    out[i] = prevRma
                }
            } else {
                prevRma = ((prevRma * (safeLen - 1)) + v) / safeLen.toDouble()
                out[i] = prevRma
            }
        }
        return out
    }

    fun sma(values: List<Double>, period: Int): List<Double?> {
        val safePeriod = period.coerceAtLeast(1)
        val out = MutableList<Double?>(values.size) { null }
        var runningSum = 0.0
        for (i in values.indices) {
            runningSum += values[i]
            if (i >= safePeriod) {
                runningSum -= values[i - safePeriod]
            }
            if (i >= safePeriod - 1) {
                out[i] = runningSum / safePeriod.toDouble()
            }
        }
        return out
    }

    fun atr(candles: List<KlineCandle>, length: Int = 14): List<Double?> {
        if (candles.isEmpty()) return emptyList()
        val trs = candles.indices.map { i ->
            trueRange(candles[i], if (i > 0) candles[i - 1].close else null)
        }
        return rma(trs, length)
    }

    fun dmi(candles: List<KlineCandle>, diLength: Int = 14, adxSmoothing: Int = diLength): List<DmiBar> {
        if (candles.isEmpty()) return emptyList()
        val trList = MutableList<Double?>(candles.size) { null }
        val plusDm = MutableList<Double?>(candles.size) { null }
        val minusDm = MutableList<Double?>(candles.size) { null }

        trList[0] = trueRange(candles[0], null)
        plusDm[0] = 0.0
        minusDm[0] = 0.0

        for (i in 1 until candles.size) {
            val curr = candles[i]
            val prev = candles[i - 1]
            trList[i] = trueRange(curr, prev.close)
            val up = curr.high - prev.high
            val down = -(curr.low - prev.low)
            plusDm[i] = if (up > down && up > 0.0) up else 0.0
            minusDm[i] = if (down > up && down > 0.0) down else 0.0
        }

        val smoothedTr = rma(trList, diLength)
        val smoothedPlus = rma(plusDm, diLength)
        val smoothedMinus = rma(minusDm, diLength)

        val diPlusList = MutableList<Double?>(candles.size) { null }
        val diMinusList = MutableList<Double?>(candles.size) { null }
        val dxList = MutableList<Double?>(candles.size) { null }

        for (i in candles.indices) {
            val tr = smoothedTr[i]
            val sp = smoothedPlus[i]
            val sm = smoothedMinus[i]
            if (tr != null && sp != null && sm != null) {
                val p = if (tr > 0.0) 100.0 * sp / tr else 0.0
                val m = if (tr > 0.0) 100.0 * sm / tr else 0.0
                diPlusList[i] = p
                diMinusList[i] = m
                val sum = p + m
                dxList[i] = if (sum > 0.0) 100.0 * abs(p - m) / sum else 0.0
            }
        }

        val adxList = rma(dxList, adxSmoothing)
        return candles.indices.map { i ->
            DmiBar(diPlus = diPlusList[i], diMinus = diMinusList[i], adx = adxList[i])
        }
    }

    fun crossover(prev: Double?, curr: Double?, level: Double): Boolean =
        prev != null && curr != null && prev <= level && curr > level

    fun crossunder(prev: Double?, curr: Double?, level: Double): Boolean =
        prev != null && curr != null && prev >= level && curr < level
}
