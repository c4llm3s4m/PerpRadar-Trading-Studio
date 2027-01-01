package com.siam.perpradartradingstudio.data.model

import kotlinx.serialization.Serializable

/**
 * Parameters matching the three attached Pine Script v6 indicator definitions:
 * 1. RAVV: ADX-Anchored VWAP Matrix V1.2
 * 2. Raw Intensity Tracker (VALT Style)
 * 3. TSI (Trend Strength Index)
 */
@Serializable
data class IndicatorSettings(
    // RAVV ADX-Anchored VWAP Matrix V1.2
    val ravvAdxLen: Int = 14,
    val ravvAdxThreshold: Double = 25.0,
    val ravvMult1: Double = 1.0,
    val ravvMult2: Double = 1.618,
    val ravvMult3: Double = 2.618,
    val ravvShowLabels: Boolean = true,

    // Raw Intensity Tracker (VALT Style)
    val rawVolSource: ValtMoveMode = ValtMoveMode.FULL_CANDLE,
    val rawValtPeriod: Int = 20,
    val rawMinFloorPct: Double = 1.5,
    val rawHighTargetPct: Double = 2.0,
    val rawSpikeMult: Double = 1.8,
    val rawDropMult: Double = 0.5,

    // TSI
    val tsiTargetVolPct: Double = 1.4,
    val tsiVolSource: ValtMoveMode = ValtMoveMode.BODY_ONLY,
    val tsiValtPeriod: Int = 20,
    val tsiAdxLen: Int = 14,
    val tsiAdxThreshold: Double = 20.0,
    val tsiZoneAtrMult: Double = 1.5,
    val tsiOiLookback: Int = 20
)

@Serializable
data class RavvPoint(
    val openTimeMs: Long,
    val timeSec: Long,
    val adx: Double?,
    val diPlus: Double?,
    val diMinus: Double?,
    val trendActive: Boolean,
    val newAnchor: Boolean,
    val trendEnded: Boolean,
    val adxVwap: Double?,
    val dev: Double?,
    val upper1: Double?,
    val lower1: Double?,
    val upper2: Double?,
    val lower2: Double?,
    val upper3: Double?,
    val lower3: Double?,
    val barColorHex: Long?
)

@Serializable
data class RawIntensityPoint(
    val openTimeMs: Long,
    val timeSec: Long,
    val rawMovePct: Double,
    val yardstickSma: Double?,
    val isRising: Boolean,
    val isSpike: Boolean,
    val isDrop: Boolean
)

@Serializable
data class TsiPoint(
    val openTimeMs: Long,
    val timeSec: Long,
    val tsi: Double,
    val tsiRaw: Double,
    val volScaleFactor: Double,
    val rawMovePct: Double,
    val rawIntensityYardstick: Double,
    val vwapScore: Double,
    val upperScore: Double,
    val retentionScore: Double,
    val intensityScore: Double,
    val statusText: String
)

enum class Pane2Mode(val label: String) {
    OI_FLOW("OI + Flow"),
    RAW_INTENSITY("Raw Int (VALT)"),
    TSI("TSI %")
}

enum class Pane3Mode(val label: String) {
    SMPE_RATIO("SMPE Ratio"),
    FUNDING("Funding %"),
    BASIS("Basis %"),
    VALT_SCALE("VALT Scale"),
    CROWDING("Crowding"),
    TSI("TSI %"),
    RAW_INTENSITY("Raw Int %")
}

enum class RegimeShadeMode(val label: String) {
    OFF("Off"),
    STAGE("Stage"),
    ORDER_FLOW("Flow"),
    DEAD_MARKET("Dead Mkt"),
    CHOPPY("Choppy")
}

@Serializable
data class AlignedPaneBar(
    val openTimeMs: Long,
    val closeTimeMs: Long,
    val timeSec: Long,
    val oiDeltaPercent: Double? = null,
    val oiDelta20Pct: Double? = null,
    val ofDeltaPct: Double = 0.0,
    val ofEffortRatio: Double? = null,
    val smpeCapitalRatio: Double? = null,
    val oiFundingRatePct: Double? = null,
    val oiMarkIndexBasisPct: Double? = null,
    val valtVolScaleFactor: Double = 0.0,
    val crowdingRiskScore: Int? = null,
    val ofActiveRegime: String = "BALANCED FLOW",
    val confirmedStage: String = "RANGEBOUND / ROTATION",
    val polarityAgeBars: Int = 0,
    val valtIsDeadMarket: Boolean = true,
    val isChoppy: Boolean = false
)

data class ChartIndicatorBundle(
    val candles: List<KlineCandle> = emptyList(),
    val ravv: List<RavvPoint> = emptyList(),
    val rawIntensity: List<RawIntensityPoint> = emptyList(),
    val tsi: List<TsiPoint> = emptyList(),
    val alignedBars: List<AlignedPaneBar> = emptyList()
)
