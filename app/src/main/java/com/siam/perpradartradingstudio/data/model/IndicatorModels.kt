package com.siam.perpradartradingstudio.data.model

import com.siam.perpradartradingstudio.data.network.TickConflationBuffer
import kotlinx.serialization.Serializable
import java.util.Locale

private val COLOR_HEX_REGEX = Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")
private val RAW_HEX_DIGITS_REGEX = Regex("^([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")

/**
 * Validates `#RRGGBB` or `#AARRGGBB` color hex strings and returns an uppercase
 * normalized string, or [fallback] if malformed.
 */
fun sanitizeColorHex(raw: String, fallback: String): String {
    val trimmed = raw.trim()
    return if (COLOR_HEX_REGEX.matches(trimmed)) trimmed.uppercase(Locale.US) else fallback
}

/**
 * Parses `#RRGGBB` (opaque alpha `FF`) or `#AARRGGBB` to a packed 32-bit ARGB color long.
 * Returns [fallbackArgb] when malformed (including signed `+`/`-` strings).
 */
fun parseColorHexToArgb(raw: String, fallbackArgb: Long): Long {
    val clean = raw.trim().removePrefix("#")
    if (!RAW_HEX_DIGITS_REGEX.matches(clean)) return fallbackArgb
    val parsed = when (clean.length) {
        6 -> ("FF$clean").toLongOrNull(16)
        8 -> clean.toLongOrNull(16)
        else -> null
    }
    return parsed ?: fallbackArgb
}

/**
 * Processes live user text / clipboard paste in a hex color input field.
 *
 * Accepts arbitrary surrounding whitespace/newlines as long as the trimmed token fits within
 * 9 characters (`#AARRGGBB`), stripping whitespace/newlines on paste while preserving in-progress
 * typing. Returns `(displayText, validSanitizedHexOrNull)`, or `null` if the input exceeds length.
 */
fun acceptHexColorInput(raw: String): Pair<String, String?>? {
    val trimmed = raw.trim()
    if (trimmed.length > 9) return null
    val hasLineBreakOrSurroundingSpace = raw.length > 9 ||
        raw.contains('\n') ||
        raw.contains('\r') ||
        raw != trimmed
    val display = if (hasLineBreakOrSurroundingSpace) trimmed else raw
    val candidate = when {
        trimmed.isEmpty() -> ""
        trimmed.startsWith("#") -> trimmed
        else -> "#$trimmed"
    }
    val sanitized = sanitizeColorHex(candidate, "").ifEmpty { null }
    return display to sanitized
}

@Serializable
enum class RavvPriceSource(val label: String) {
    HLC3("HLC3"),
    CLOSE("Close"),
    OPEN("Open"),
    HIGH("High"),
    LOW("Low"),
    HL2("HL2"),
    OHLC4("OHLC4"),
    HLCC4("HLCC4");

    fun extract(candle: KlineCandle): Double = when (this) {
        HLC3 -> candle.hlc3
        CLOSE -> candle.close
        OPEN -> candle.open
        HIGH -> candle.high
        LOW -> candle.low
        HL2 -> (candle.high + candle.low) / 2.0
        OHLC4 -> (candle.open + candle.high + candle.low + candle.close) / 4.0
        HLCC4 -> (candle.high + candle.low + candle.close + candle.close) / 4.0
    }
}

@Serializable
enum class ChartAxisTimezone(val label: String) {
    UTC("UTC"),
    LOCAL("Local")
}

enum class IndicatorSettingsTab(val label: String) {
    RAVV("RAVV"),
    TSI("TSI"),
    RIT("Raw Int"),
    CHART_PANES("Chart & Panes")
}

/**
 * Parameters matching the three attached Pine Script v6 indicator definitions:
 * 1. RAVV: ADX-Anchored VWAP Matrix V1.2
 * 2. Raw Intensity Tracker (VALT Style)
 * 3. TSI (Trend Strength Index)
 */
@Serializable
data class IndicatorSettings(
    // RAVV ADX-Anchored VWAP Matrix V1.2
    val ravvEnabled: Boolean = DEFAULT_RAVV_ENABLED,
    val ravvAdxLen: Int = DEFAULT_RAVV_ADX_LEN,
    val ravvAdxThreshold: Double = DEFAULT_RAVV_ADX_THRESHOLD,
    val ravvPriceSource: RavvPriceSource = RavvPriceSource.HLC3,
    val ravvMult1: Double = DEFAULT_RAVV_MULT_1,
    val ravvMult2: Double = DEFAULT_RAVV_MULT_2,
    val ravvMult3: Double = DEFAULT_RAVV_MULT_3,
    val ravvShowBands: Boolean = DEFAULT_RAVV_SHOW_BANDS,
    val ravvShowClouds: Boolean = DEFAULT_RAVV_SHOW_CLOUDS,
    val ravvShowLabels: Boolean = DEFAULT_RAVV_SHOW_LABELS,
    val ravvShowCandleColors: Boolean = DEFAULT_RAVV_SHOW_CANDLE_COLORS,
    val ravvVwapColorHex: String = DEFAULT_RAVV_VWAP_COLOR_HEX,
    val ravvU1ColorHex: String = DEFAULT_RAVV_U1_COLOR_HEX,
    val ravvU2ColorHex: String = DEFAULT_RAVV_U2_COLOR_HEX,
    val ravvU3ColorHex: String = DEFAULT_RAVV_U3_COLOR_HEX,
    val ravvL1ColorHex: String = DEFAULT_RAVV_L1_COLOR_HEX,
    val ravvL2ColorHex: String = DEFAULT_RAVV_L2_COLOR_HEX,
    val ravvL3ColorHex: String = DEFAULT_RAVV_L3_COLOR_HEX,

    // Raw Intensity Tracker (VALT Style)
    val rawEnabled: Boolean = DEFAULT_RAW_ENABLED,
    val rawVolSource: ValtMoveMode = ValtMoveMode.FULL_CANDLE,
    val rawValtPeriod: Int = DEFAULT_RAW_VALT_PERIOD,
    val rawMinFloorPct: Double = DEFAULT_RAW_MIN_FLOOR_PCT,
    val rawHighTargetPct: Double = DEFAULT_RAW_HIGH_TARGET_PCT,
    val rawSpikeMult: Double = DEFAULT_RAW_SPIKE_MULT,
    val rawDropMult: Double = DEFAULT_RAW_DROP_MULT,
    val rawShowMaLine: Boolean = DEFAULT_RAW_SHOW_MA_LINE,
    val rawShowThresholds: Boolean = DEFAULT_RAW_SHOW_THRESHOLDS,
    val rawRiseColorHex: String = DEFAULT_RAW_RISE_COLOR_HEX,
    val rawFallColorHex: String = DEFAULT_RAW_FALL_COLOR_HEX,
    val rawMaColorHex: String = DEFAULT_RAW_MA_COLOR_HEX,

    // TSI (Trend Strength Index)
    val tsiEnabled: Boolean = DEFAULT_TSI_ENABLED,
    val tsiTargetVolPct: Double = DEFAULT_TSI_TARGET_VOL_PCT,
    val tsiVolSource: ValtMoveMode = ValtMoveMode.BODY_ONLY,
    val tsiValtPeriod: Int = DEFAULT_TSI_VALT_PERIOD,
    val tsiAdxLen: Int = DEFAULT_TSI_ADX_LEN,
    val tsiAdxThreshold: Double = DEFAULT_TSI_ADX_THRESHOLD,
    val tsiZoneAtrMult: Double = DEFAULT_TSI_ZONE_ATR_MULT,
    val tsiOiLookback: Int = DEFAULT_TSI_OI_LOOKBACK,
    val tsiShowThresholds: Boolean = DEFAULT_TSI_SHOW_THRESHOLDS,
    val tsiStrongColorHex: String = DEFAULT_TSI_STRONG_COLOR_HEX,
    val tsiModColorHex: String = DEFAULT_TSI_MOD_COLOR_HEX,
    val tsiNeutColorHex: String = DEFAULT_TSI_NEUT_COLOR_HEX,
    val tsiDeadColorHex: String = DEFAULT_TSI_DEAD_COLOR_HEX
) {
    fun validated(): IndicatorSettings = copy(
        ravvAdxLen = ravvAdxLen.coerceIn(MIN_ADX_LEN, MAX_ADX_LEN),
        ravvAdxThreshold = if (ravvAdxThreshold.isFinite()) {
            ravvAdxThreshold.coerceIn(MIN_ADX_THRESHOLD, MAX_ADX_THRESHOLD)
        } else {
            DEFAULT_RAVV_ADX_THRESHOLD
        },
        ravvMult1 = if (ravvMult1.isFinite() && ravvMult1 > 0.0) {
            ravvMult1.coerceIn(MIN_MULT, MAX_MULT)
        } else {
            DEFAULT_RAVV_MULT_1
        },
        ravvMult2 = if (ravvMult2.isFinite() && ravvMult2 > 0.0) {
            ravvMult2.coerceIn(MIN_MULT, MAX_MULT)
        } else {
            DEFAULT_RAVV_MULT_2
        },
        ravvMult3 = if (ravvMult3.isFinite() && ravvMult3 > 0.0) {
            ravvMult3.coerceIn(MIN_MULT, MAX_MULT)
        } else {
            DEFAULT_RAVV_MULT_3
        },
        ravvVwapColorHex = sanitizeColorHex(ravvVwapColorHex, DEFAULT_RAVV_VWAP_COLOR_HEX),
        ravvU1ColorHex = sanitizeColorHex(ravvU1ColorHex, DEFAULT_RAVV_U1_COLOR_HEX),
        ravvU2ColorHex = sanitizeColorHex(ravvU2ColorHex, DEFAULT_RAVV_U2_COLOR_HEX),
        ravvU3ColorHex = sanitizeColorHex(ravvU3ColorHex, DEFAULT_RAVV_U3_COLOR_HEX),
        ravvL1ColorHex = sanitizeColorHex(ravvL1ColorHex, DEFAULT_RAVV_L1_COLOR_HEX),
        ravvL2ColorHex = sanitizeColorHex(ravvL2ColorHex, DEFAULT_RAVV_L2_COLOR_HEX),
        ravvL3ColorHex = sanitizeColorHex(ravvL3ColorHex, DEFAULT_RAVV_L3_COLOR_HEX),

        rawValtPeriod = rawValtPeriod.coerceIn(MIN_PERIOD, MAX_PERIOD),
        rawMinFloorPct = if (rawMinFloorPct.isFinite()) {
            rawMinFloorPct.coerceIn(0.0, MAX_PCT)
        } else {
            DEFAULT_RAW_MIN_FLOOR_PCT
        },
        rawHighTargetPct = if (rawHighTargetPct.isFinite() && rawHighTargetPct > 0.0) {
            rawHighTargetPct.coerceIn(MIN_POSITIVE_PCT, MAX_PCT)
        } else {
            DEFAULT_RAW_HIGH_TARGET_PCT
        },
        rawSpikeMult = if (rawSpikeMult.isFinite() && rawSpikeMult > 0.0) {
            rawSpikeMult.coerceIn(MIN_SPIKE_MULT, MAX_MULT)
        } else {
            DEFAULT_RAW_SPIKE_MULT
        },
        rawDropMult = if (rawDropMult.isFinite()) {
            rawDropMult.coerceIn(0.0, MAX_DROP_MULT)
        } else {
            DEFAULT_RAW_DROP_MULT
        },
        rawRiseColorHex = sanitizeColorHex(rawRiseColorHex, DEFAULT_RAW_RISE_COLOR_HEX),
        rawFallColorHex = sanitizeColorHex(rawFallColorHex, DEFAULT_RAW_FALL_COLOR_HEX),
        rawMaColorHex = sanitizeColorHex(rawMaColorHex, DEFAULT_RAW_MA_COLOR_HEX),

        tsiTargetVolPct = if (tsiTargetVolPct.isFinite() && tsiTargetVolPct > 0.0) {
            tsiTargetVolPct.coerceIn(MIN_POSITIVE_PCT, MAX_PCT)
        } else {
            DEFAULT_TSI_TARGET_VOL_PCT
        },
        tsiValtPeriod = tsiValtPeriod.coerceIn(MIN_PERIOD, MAX_PERIOD),
        tsiAdxLen = tsiAdxLen.coerceIn(MIN_ADX_LEN, MAX_ADX_LEN),
        tsiAdxThreshold = if (tsiAdxThreshold.isFinite()) {
            tsiAdxThreshold.coerceIn(MIN_ADX_THRESHOLD, MAX_ADX_THRESHOLD)
        } else {
            DEFAULT_TSI_ADX_THRESHOLD
        },
        tsiZoneAtrMult = if (tsiZoneAtrMult.isFinite() && tsiZoneAtrMult > 0.0) {
            tsiZoneAtrMult.coerceIn(MIN_MULT, MAX_MULT)
        } else {
            DEFAULT_TSI_ZONE_ATR_MULT
        },
        tsiOiLookback = tsiOiLookback.coerceIn(MIN_PERIOD, MAX_PERIOD),
        tsiStrongColorHex = sanitizeColorHex(tsiStrongColorHex, DEFAULT_TSI_STRONG_COLOR_HEX),
        tsiModColorHex = sanitizeColorHex(tsiModColorHex, DEFAULT_TSI_MOD_COLOR_HEX),
        tsiNeutColorHex = sanitizeColorHex(tsiNeutColorHex, DEFAULT_TSI_NEUT_COLOR_HEX),
        tsiDeadColorHex = sanitizeColorHex(tsiDeadColorHex, DEFAULT_TSI_DEAD_COLOR_HEX)
    )

    fun resetRavv(): IndicatorSettings {
        val def = IndicatorSettings()
        return copy(
            ravvEnabled = def.ravvEnabled,
            ravvAdxLen = def.ravvAdxLen,
            ravvAdxThreshold = def.ravvAdxThreshold,
            ravvPriceSource = def.ravvPriceSource,
            ravvMult1 = def.ravvMult1,
            ravvMult2 = def.ravvMult2,
            ravvMult3 = def.ravvMult3,
            ravvShowBands = def.ravvShowBands,
            ravvShowClouds = def.ravvShowClouds,
            ravvShowLabels = def.ravvShowLabels,
            ravvShowCandleColors = def.ravvShowCandleColors,
            ravvVwapColorHex = def.ravvVwapColorHex,
            ravvU1ColorHex = def.ravvU1ColorHex,
            ravvU2ColorHex = def.ravvU2ColorHex,
            ravvU3ColorHex = def.ravvU3ColorHex,
            ravvL1ColorHex = def.ravvL1ColorHex,
            ravvL2ColorHex = def.ravvL2ColorHex,
            ravvL3ColorHex = def.ravvL3ColorHex
        )
    }

    fun resetTsi(): IndicatorSettings {
        val def = IndicatorSettings()
        return copy(
            tsiEnabled = def.tsiEnabled,
            tsiTargetVolPct = def.tsiTargetVolPct,
            tsiVolSource = def.tsiVolSource,
            tsiValtPeriod = def.tsiValtPeriod,
            tsiAdxLen = def.tsiAdxLen,
            tsiAdxThreshold = def.tsiAdxThreshold,
            tsiZoneAtrMult = def.tsiZoneAtrMult,
            tsiOiLookback = def.tsiOiLookback,
            tsiShowThresholds = def.tsiShowThresholds,
            tsiStrongColorHex = def.tsiStrongColorHex,
            tsiModColorHex = def.tsiModColorHex,
            tsiNeutColorHex = def.tsiNeutColorHex,
            tsiDeadColorHex = def.tsiDeadColorHex
        )
    }

    fun resetRawIntensity(): IndicatorSettings {
        val def = IndicatorSettings()
        return copy(
            rawEnabled = def.rawEnabled,
            rawVolSource = def.rawVolSource,
            rawValtPeriod = def.rawValtPeriod,
            rawMinFloorPct = def.rawMinFloorPct,
            rawHighTargetPct = def.rawHighTargetPct,
            rawSpikeMult = def.rawSpikeMult,
            rawDropMult = def.rawDropMult,
            rawShowMaLine = def.rawShowMaLine,
            rawShowThresholds = def.rawShowThresholds,
            rawRiseColorHex = def.rawRiseColorHex,
            rawFallColorHex = def.rawFallColorHex,
            rawMaColorHex = def.rawMaColorHex
        )
    }

    fun requiresRavvRecompute(other: IndicatorSettings): Boolean =
        ravvAdxLen != other.ravvAdxLen ||
            ravvAdxThreshold != other.ravvAdxThreshold ||
            ravvPriceSource != other.ravvPriceSource ||
            ravvMult1 != other.ravvMult1 ||
            ravvMult2 != other.ravvMult2 ||
            ravvMult3 != other.ravvMult3

    fun requiresRawRecompute(other: IndicatorSettings): Boolean =
        rawVolSource != other.rawVolSource ||
            rawValtPeriod != other.rawValtPeriod ||
            rawMinFloorPct != other.rawMinFloorPct ||
            rawHighTargetPct != other.rawHighTargetPct ||
            rawSpikeMult != other.rawSpikeMult ||
            rawDropMult != other.rawDropMult

    fun requiresTsiRecompute(other: IndicatorSettings): Boolean =
        tsiTargetVolPct != other.tsiTargetVolPct ||
            tsiVolSource != other.tsiVolSource ||
            tsiValtPeriod != other.tsiValtPeriod ||
            tsiAdxLen != other.tsiAdxLen ||
            tsiAdxThreshold != other.tsiAdxThreshold ||
            tsiZoneAtrMult != other.tsiZoneAtrMult ||
            tsiOiLookback != other.tsiOiLookback

    fun requiresAnyEngineRecompute(other: IndicatorSettings): Boolean =
        requiresRavvRecompute(other) || requiresRawRecompute(other) || requiresTsiRecompute(other)

    companion object {
        const val DEFAULT_RAVV_ENABLED = true
        const val DEFAULT_RAVV_ADX_LEN = 14
        const val DEFAULT_RAVV_ADX_THRESHOLD = 25.0
        const val DEFAULT_RAVV_MULT_1 = 1.0
        const val DEFAULT_RAVV_MULT_2 = 1.618
        const val DEFAULT_RAVV_MULT_3 = 2.618
        const val DEFAULT_RAVV_SHOW_BANDS = true
        const val DEFAULT_RAVV_SHOW_CLOUDS = true
        const val DEFAULT_RAVV_SHOW_LABELS = true
        const val DEFAULT_RAVV_SHOW_CANDLE_COLORS = true
        const val DEFAULT_RAVV_VWAP_COLOR_HEX = "#FFFFFF"
        const val DEFAULT_RAVV_U1_COLOR_HEX = "#B3FFAA00"
        const val DEFAULT_RAVV_U2_COLOR_HEX = "#E6FF5500"
        const val DEFAULT_RAVV_U3_COLOR_HEX = "#FFFF0000"
        const val DEFAULT_RAVV_L1_COLOR_HEX = "#B300FFAA"
        const val DEFAULT_RAVV_L2_COLOR_HEX = "#E600E6FF"
        const val DEFAULT_RAVV_L3_COLOR_HEX = "#FF0055FF"

        const val DEFAULT_RAW_ENABLED = true
        const val DEFAULT_RAW_VALT_PERIOD = 20
        const val DEFAULT_RAW_MIN_FLOOR_PCT = 1.5
        const val DEFAULT_RAW_HIGH_TARGET_PCT = 2.0
        const val DEFAULT_RAW_SPIKE_MULT = 1.8
        const val DEFAULT_RAW_DROP_MULT = 0.5
        const val DEFAULT_RAW_SHOW_MA_LINE = true
        const val DEFAULT_RAW_SHOW_THRESHOLDS = true
        const val DEFAULT_RAW_RISE_COLOR_HEX = "#00E676"
        const val DEFAULT_RAW_FALL_COLOR_HEX = "#FF5252"
        const val DEFAULT_RAW_MA_COLOR_HEX = "#FF9800"

        const val DEFAULT_TSI_ENABLED = true
        const val DEFAULT_TSI_TARGET_VOL_PCT = 1.4
        const val DEFAULT_TSI_VALT_PERIOD = 20
        const val DEFAULT_TSI_ADX_LEN = 14
        const val DEFAULT_TSI_ADX_THRESHOLD = 20.0
        const val DEFAULT_TSI_ZONE_ATR_MULT = 1.5
        const val DEFAULT_TSI_OI_LOOKBACK = 20
        const val DEFAULT_TSI_SHOW_THRESHOLDS = true
        const val DEFAULT_TSI_STRONG_COLOR_HEX = "#00E676"
        const val DEFAULT_TSI_MOD_COLOR_HEX = "#B2FF59"
        const val DEFAULT_TSI_NEUT_COLOR_HEX = "#FFEB3B"
        const val DEFAULT_TSI_DEAD_COLOR_HEX = "#FF5252"

        const val MIN_ADX_LEN = 2
        const val MAX_ADX_LEN = 100
        const val MIN_ADX_THRESHOLD = 1.0
        const val MAX_ADX_THRESHOLD = 99.0
        const val MIN_PERIOD = 1
        const val MAX_PERIOD = 200
        const val MIN_POSITIVE_PCT = 0.05
        const val MAX_PCT = 100.0
        const val MIN_MULT = 0.05
        const val MAX_MULT = 20.0
        const val MIN_SPIKE_MULT = 0.1
        const val MAX_DROP_MULT = 10.0
    }
}

@Serializable
data class ChartPaneSettings(
    val showIndicatorAxisPills: Boolean = true,
    val crosshairMagnetEnabled: Boolean = false,
    val crosshairLockEnabled: Boolean = false,
    // Individual Pane 2 (OI + Flow) series visibility toggles
    val showOiDeltaHist: Boolean = true,
    val showOi20Line: Boolean = true,
    val showOfDeltaLine: Boolean = true,
    val showEffortLine: Boolean = true,
    // Pane 2 & Pane 3 visibility + active modes
    val showPane2: Boolean = true,
    val showPane3: Boolean = true,
    val pane2Mode: Pane2Mode = Pane2Mode.OI_FLOW,
    val pane3Mode: Pane3Mode = Pane3Mode.SMPE_RATIO,
    val regimeShadeMode: RegimeShadeMode = RegimeShadeMode.STAGE,
    // Axis timezone & streaming/context options
    val axisTimezone: ChartAxisTimezone = ChartAxisTimezone.UTC,
    val includeBtcContext: Boolean = true,
    val conflationCadenceMs: Long = TickConflationBuffer.DEFAULT_CADENCE_MS
) {
    fun validated(): ChartPaneSettings = copy(
        conflationCadenceMs = conflationCadenceMs.coerceIn(
            TickConflationBuffer.MIN_CADENCE_MS,
            TickConflationBuffer.MAX_CADENCE_MS
        )
    )
}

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

@Serializable
enum class Pane2Mode(val label: String) {
    OI_FLOW("OI + Flow"),
    RAW_INTENSITY("Raw Int (VALT)"),
    TSI("TSI %")
}

@Serializable
enum class Pane3Mode(val label: String) {
    SMPE_RATIO("SMPE Ratio"),
    FUNDING("Funding %"),
    BASIS("Basis %"),
    VALT_SCALE("VALT Scale"),
    CROWDING("Crowding"),
    TSI("TSI %"),
    RAW_INTENSITY("Raw Int %")
}

@Serializable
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
    val isChoppy: Boolean = false,
    val structuralDirectionScore: Int? = null,
    val tacticalDirectionScore: Int? = null,
    val inventoryScore: Int? = null,
    val tradeabilityScore: Int? = null
)

data class ChartIndicatorBundle(
    val candles: List<KlineCandle> = emptyList(),
    val ravv: List<RavvPoint> = emptyList(),
    val rawIntensity: List<RawIntensityPoint> = emptyList(),
    val tsi: List<TsiPoint> = emptyList(),
    val alignedBars: List<AlignedPaneBar> = emptyList(),
    val computedSettings: IndicatorSettings? = null
)
