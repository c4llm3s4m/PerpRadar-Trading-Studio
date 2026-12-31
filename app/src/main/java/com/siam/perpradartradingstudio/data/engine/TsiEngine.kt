package com.siam.perpradartradingstudio.data.engine

import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.OpenInterestHistResponse
import com.siam.perpradartradingstudio.data.model.TsiPoint
import kotlin.math.abs
import kotlin.math.min

/**
 * Exact Kotlin port of `TSI` (Pine Script v6), using real Binance USD-M
 * `openInterestHist` aligned as-of backward to each candle's closeTime.
 */
object TsiEngine {

    /**
     * Binance futures data timestamps sit on the bar boundary (`closeTime + 1ms`, e.g.
     * `10:05:00.000` vs candle close `10:04:59.999`). Tolerate up to 1s so aligned bars never shift back.
     */
    const val BOUNDARY_TOLERANCE_MS = 1_000L

    fun evaluate(
        candles: List<KlineCandle>,
        openInterestHist: List<OpenInterestHistResponse>,
        settings: IndicatorSettings = IndicatorSettings(),
        timeframe: String = "5m"
    ): List<TsiPoint> {
        if (candles.isEmpty()) return emptyList()

        val targetVol = settings.tsiTargetVolPct.coerceAtLeast(0.01)
        val valtPeriod = settings.tsiValtPeriod.coerceAtLeast(1)
        val adxLen = settings.tsiAdxLen.coerceAtLeast(2)
        val adxThreshold = settings.tsiAdxThreshold
        val zoneAtrMult = settings.tsiZoneAtrMult
        val oiLookback = settings.tsiOiLookback.coerceAtLeast(1)

        // 1. Raw Intensity & VALT Engine
        val rawMoves = candles.map { ValtEngine.rawMovePct(it, settings.tsiVolSource) }
        val yardsticks = WilderDmi.sma(rawMoves, valtPeriod)

        // 2. ADX-Anchored VWAP Baseline (30% Weight)
        val dmiBars = WilderDmi.dmi(candles, diLength = adxLen, adxSmoothing = adxLen)
        val atr14 = WilderDmi.atr(candles, 14)

        // 3. OI Delta Metrics (50% Combined Weight) — aligned as-of backward
        // Skip forward-filling 5m OI deltas onto 1m bars to prevent 0/0/0/0/100 spikes.
        val upperBars = MutableList(candles.size) { 0.0 }
        val lowerBars = MutableList(candles.size) { 0.0 }
        if (!timeframe.equals("1m", ignoreCase = true)) {
            val sortedOi = openInterestHist
                .filter { it.timestamp > 0L && it.oiContractsDouble > 0.0 }
                .sortedBy { it.timestamp }
            val alignedOi = alignSeriesBackward(candles, sortedOi) { it.oiContractsDouble }
            for (i in 1 until candles.size) {
                val curr = alignedOi[i]
                val prev = alignedOi[i - 1]
                if (curr != null && prev != null) {
                    val delta = curr - prev
                    if (delta > 0.0) upperBars[i] = delta
                    else if (delta < 0.0) lowerBars[i] = abs(delta)
                }
            }
        }
        val upperSma = WilderDmi.sma(upperBars, oiLookback)
        val lowerSma = WilderDmi.sma(lowerBars, oiLookback)

        var vwapSumSrcVol = 0.0
        var vwapSumVol = 0.0
        val out = ArrayList<TsiPoint>(candles.size)

        for (i in candles.indices) {
            val c = candles[i]
            val rawMove = rawMoves[i]
            val yardstick = yardsticks[i] ?: 0.0
            val volScaleFactor = min(yardstick / targetVol, 1.0).coerceIn(0.0, 1.0)
            val intensityRatio = if (yardstick > 0.0) rawMove / yardstick else 0.0
            val intensityScore = min(intensityRatio * 50.0, 100.0)

            val adx = dmiBars[i].adx
            val prevAdx = if (i > 0) dmiBars[i - 1].adx else null
            val adxAnchorTrigger = WilderDmi.crossover(prevAdx, adx, adxThreshold)

            val vol = c.volume.coerceAtLeast(0.0)
            if (adxAnchorTrigger || i == 0) {
                vwapSumSrcVol = c.hlc3 * vol
                vwapSumVol = vol
            } else {
                vwapSumSrcVol += c.hlc3 * vol
                vwapSumVol += vol
            }
            val vwapBaseline = if (vwapSumVol > 0.0) vwapSumSrcVol / vwapSumVol else c.hlc3
            val atrVal = atr14[i] ?: 0.0
            val vwapUpper = vwapBaseline + atrVal * zoneAtrMult
            val vwapScore = when {
                c.close > vwapUpper -> 100.0
                c.close > vwapBaseline -> 75.0
                else -> 0.0
            }

            val uMa = upperSma[i] ?: 0.0
            val lMa = lowerSma[i] ?: 0.0
            val upperScore = if (uMa > 0.0) min((upperBars[i] / uMa) * 50.0, 100.0) else 0.0
            val sumUpper = uMa * oiLookback
            val sumLower = lMa * oiLookback
            val retentionScore = if (sumUpper + sumLower > 0.0) {
                100.0 - min((sumLower / (sumUpper + sumLower)) * 100.0, 100.0)
            } else {
                50.0
            }

            val tsiRaw = (vwapScore * 0.30) + (upperScore * 0.30) + (retentionScore * 0.20) + (intensityScore * 0.20)
            val tsi = (tsiRaw * volScaleFactor).coerceIn(0.0, 100.0)

            val statusText = when {
                tsi >= 80.0 -> "STRONG EXPANSION"
                tsi >= 60.0 -> "MODERATE"
                tsi >= 40.0 -> "NEUTRAL / CHURN"
                else -> "DEAD / EXHAUSTION"
            }

            out.add(
                TsiPoint(
                    openTimeMs = c.openTime,
                    timeSec = c.timeSec,
                    tsi = tsi,
                    tsiRaw = tsiRaw,
                    volScaleFactor = volScaleFactor,
                    rawMovePct = rawMove,
                    rawIntensityYardstick = yardstick,
                    vwapScore = vwapScore,
                    upperScore = upperScore,
                    retentionScore = retentionScore,
                    intensityScore = intensityScore,
                    statusText = statusText
                )
            )
        }

        return out
    }

    internal fun <T> alignSeriesBackward(
        candles: List<KlineCandle>,
        sortedItems: List<T>,
        timestampSelector: (T) -> Long = {
            when (it) {
                is OpenInterestHistResponse -> it.timestamp
                else -> 0L
            }
        },
        valueSelector: (T) -> Double
    ): List<Double?> {
        if (candles.isEmpty() || sortedItems.isEmpty()) return List(candles.size) { null }
        val result = ArrayList<Double?>(candles.size)
        var ptr = 0
        var lastVal: Double? = null
        for (c in candles) {
            while (ptr < sortedItems.size && timestampSelector(sortedItems[ptr]) <= c.closeTime + BOUNDARY_TOLERANCE_MS) {
                lastVal = valueSelector(sortedItems[ptr])
                ptr++
            }
            result.add(lastVal)
        }
        return result
    }
}
