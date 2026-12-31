package com.siam.perpradartradingstudio.data.engine

import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.RawIntensityPoint

/**
 * Exact Kotlin port of `Raw Intensity Tracker (VALT Style)` (Pine Script v6).
 */
object RawIntensityEngine {

    fun evaluate(
        candles: List<KlineCandle>,
        settings: IndicatorSettings = IndicatorSettings()
    ): List<RawIntensityPoint> {
        if (candles.isEmpty()) return emptyList()

        val mode = settings.rawVolSource
        val period = settings.rawValtPeriod.coerceAtLeast(1)
        val minFloor = settings.rawMinFloorPct
        val highTarget = settings.rawHighTargetPct
        val spikeMult = settings.rawSpikeMult
        val dropMult = settings.rawDropMult

        val rawMoves = candles.map { ValtEngine.rawMovePct(it, mode) }
        val smas = WilderDmi.sma(rawMoves, period)

        return candles.indices.map { i ->
            val raw = rawMoves[i]
            val yardstick = smas[i]
            val isRising = i > 0 && raw > rawMoves[i - 1]
            val isSpike = raw >= highTarget || (yardstick != null && yardstick > 0.0 && raw >= yardstick * spikeMult)
            val isDrop = raw < minFloor || (yardstick != null && yardstick > 0.0 && raw <= yardstick * dropMult)

            RawIntensityPoint(
                openTimeMs = candles[i].openTime,
                timeSec = candles[i].timeSec,
                rawMovePct = raw,
                yardstickSma = yardstick,
                isRising = isRising,
                isSpike = isSpike,
                isDrop = isDrop
            )
        }
    }
}
