package com.siam.perpradartradingstudio.data.engine

import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.RavvPoint
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Exact Kotlin port of `RAVV: ADX-Anchored VWAP Matrix V1.2` (Pine Script v6).
 */
object RavvEngine {

    const val COLOR_HIGH_ADX = 0xFF00E6FFL
    const val COLOR_LOW_ADX = 0xFF6B7280L

    fun evaluate(
        candles: List<KlineCandle>,
        settings: IndicatorSettings = IndicatorSettings()
    ): List<RavvPoint> {
        if (candles.isEmpty()) return emptyList()

        val safe = settings.validated()
        val adxLen = safe.ravvAdxLen
        val threshold = safe.ravvAdxThreshold
        val mult1 = safe.ravvMult1
        val mult2 = safe.ravvMult2
        val mult3 = safe.ravvMult3
        val priceSource = safe.ravvPriceSource

        val dmiBars = WilderDmi.dmi(candles, diLength = adxLen, adxSmoothing = adxLen)
        val out = ArrayList<RavvPoint>(candles.size)

        var vwapSumSrc: Double? = null
        var vwapSumVol: Double? = null
        var vwapSumSrcSrc: Double? = null

        for (i in candles.indices) {
            val candle = candles[i]
            val src = priceSource.extract(candle)
            val vol = candle.volume.coerceAtLeast(0.0)
            val adx = dmiBars[i].adx
            val prevAdx = if (i > 0) dmiBars[i - 1].adx else null

            val trendActive = adx != null && adx >= threshold
            val newAnchor = WilderDmi.crossover(prevAdx, adx, threshold)
            val trendEnded = WilderDmi.crossunder(prevAdx, adx, threshold)

            when {
                newAnchor || (trendActive && vwapSumVol == null) -> {
                    vwapSumSrc = src * vol
                    vwapSumVol = vol
                    vwapSumSrcSrc = vol * src * src
                }
                trendActive && vwapSumVol != null -> {
                    vwapSumSrc = (vwapSumSrc ?: 0.0) + (src * vol)
                    vwapSumVol += vol
                    vwapSumSrcSrc = (vwapSumSrcSrc ?: 0.0) + (vol * src * src)
                }
                else -> {
                    vwapSumSrc = null
                    vwapSumVol = null
                    vwapSumSrcSrc = null
                }
            }

            val sumVol = vwapSumVol
            val sumSrc = vwapSumSrc
            val sumSrcSrc = vwapSumSrcSrc
            val adxVwap = if (trendActive && sumVol != null && sumSrc != null && sumVol > 0.0) {
                sumSrc / sumVol
            } else {
                null
            }

            val dev = if (adxVwap != null && sumVol != null && sumSrcSrc != null && sumVol > 0.0) {
                val variance = (sumSrcSrc / sumVol) - (adxVwap * adxVwap)
                sqrt(max(0.0, variance))
            } else {
                null
            }

            val barColorHex = when {
                adx == null -> null
                adx > 40.0 -> COLOR_HIGH_ADX
                adx < 20.0 -> COLOR_LOW_ADX
                else -> null
            }

            out.add(
                RavvPoint(
                    openTimeMs = candle.openTime,
                    timeSec = candle.timeSec,
                    adx = adx,
                    diPlus = dmiBars[i].diPlus,
                    diMinus = dmiBars[i].diMinus,
                    trendActive = trendActive,
                    newAnchor = newAnchor,
                    trendEnded = trendEnded,
                    adxVwap = adxVwap,
                    dev = dev,
                    upper1 = if (adxVwap != null && dev != null) adxVwap + dev * mult1 else null,
                    lower1 = if (adxVwap != null && dev != null) adxVwap - dev * mult1 else null,
                    upper2 = if (adxVwap != null && dev != null) adxVwap + dev * mult2 else null,
                    lower2 = if (adxVwap != null && dev != null) adxVwap - dev * mult2 else null,
                    upper3 = if (adxVwap != null && dev != null) adxVwap + dev * mult3 else null,
                    lower3 = if (adxVwap != null && dev != null) adxVwap - dev * mult3 else null,
                    barColorHex = barColorHex
                )
            )
        }

        return out
    }
}
