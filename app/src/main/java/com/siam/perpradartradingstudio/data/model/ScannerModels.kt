package com.siam.perpradartradingstudio.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class WarningFlag(val label: String, val detailLabel: String = label) {
    LOW_TRADEABILITY("LOW TRADEABILITY"),
    LONG_TRAP("LONG TRAP"),
    SQUEEZE_RISK("SQUEEZE RISK"),
    LEVERAGED_STANDOFF("LEVERAGED STANDOFF"),
    DEAD_MARKET("DEAD MKT", "DEAD MARKET (VolScale < 1.0x)")
}

@Serializable
enum class BearSubStage(val label: String) {
    NONE(""),
    EARLY_BEAR("EARLY BEAR"),
    ESTABLISHED_BEAR("ESTABLISHED BEAR")
}

@Serializable
data class GateCheckItem(
    val label: String,
    val passed: Boolean,
    val detail: String
)

@Serializable
data class CleanGateChecklist(
    val isClean: Boolean = false,
    val gate1Passed: Boolean = false,
    val gate2Passed: Boolean = false,
    val gate3Passed: Boolean = false,
    val gates: List<GateCheckItem> = emptyList()
)

@Serializable
enum class StagePolarity {
    BULL,
    BEAR,
    NEUTRAL
}

fun stagePolarityOf(stage: String): StagePolarity = when (stage) {
    "EARLY BULL",
    "ESTABLISHED BULL",
    "LATE-STAGE BULL",
    "BULL EXHAUSTION" -> StagePolarity.BULL

    "EARLY / ESTABLISHED BEAR",
    "LATE-STAGE BEAR / SQUEEZE RISK" -> StagePolarity.BEAR

    else -> StagePolarity.NEUTRAL
}

@Serializable
data class StageHysteresisState(
    val confirmedStage: String,
    val confirmedBearSubStage: BearSubStage = BearSubStage.NONE,
    val pendingStage: String? = null,
    val pendingBearSubStage: BearSubStage? = null,
    val pendingCount: Int = 0,
    val polarityAgeBars: Int = 0,
    val lastClosedBarCloseTimeMs: Long? = null
)

@Serializable
data class StageTransitionEvent(
    val id: Long,
    val timestampMs: Long,
    val symbol: String,
    val timeframe: String,
    val fromStage: String,
    val toStage: String,
    val tradeabilityScore: Int,
    val tradeabilityTier: String,
    val price: Double
)

@Serializable
data class ScannerRowState(
    val symbol: String,
    val timeframe: String,
    val livePrice: Double,
    val activeCandleOpen: Double = 0.0,
    val priceChange24hPct: Double,
    val quoteVolume24h: Double,
    val isPinned: Boolean = false,
    val card3: Card3SmpeState = Card3SmpeState(),
    val card6: Card6OiFlowRegimeState = Card6OiFlowRegimeState(),
    val card7: Card7OrderFlowRegimeState = Card7OrderFlowRegimeState(),
    val card8: Card8FlowConsensusState = Card8FlowConsensusState(),
    val valtState: ValtVolatilityState = ValtVolatilityState(),
    val confirmedStage: String = "RANGEBOUND / ROTATION",
    val confirmedBearSubStage: BearSubStage = BearSubStage.NONE,
    val pendingStage: String? = null,
    val pendingBearSubStage: BearSubStage? = null,
    val pendingCount: Int = 0,
    val polarityAgeBars: Int = 0,
    val warningFlags: List<WarningFlag> = emptyList(),
    val isChoppy: Boolean = false,
    val cleanBullChecklist: CleanGateChecklist = CleanGateChecklist(),
    val cleanBearChecklist: CleanGateChecklist = CleanGateChecklist(),
    val isAPlusLongSignal: Boolean = false,
    val isAPlusShortSignal: Boolean = false,
    val isNearEarlyBull: Boolean = false,
    val recentKlines: List<KlineCandle> = emptyList(),
    val updatedAtMs: Long = 0L,
    val barElapsedRatio: Double? = null,
    val effortPace: Double? = null,
    val closedEffortRatio: Double? = null,
    val maxClosedEffortRatio20: Double? = null,
    val srRangePos50: Double? = null,
    val srRangePos20: Double? = null,
    val srDistToLow20Pct: Double? = null,
    val closed5mSrRangePos50: Double? = null,
    val closed5mSrDistToLow20Pct: Double? = null,
    val rangeWidth20Pct: Double? = null,
    val ret1Pct: Double? = null,
    val closed5mOiDeltaPct: Double? = null,
    val closed5mOiDelta20Pct: Double? = null,
    val closedDeltaPct: Double? = null,
    val pazBlendAb: Double? = null,
    val oiDeltaStreakScans: Int = 0,
    val symbolCapturedAtMs: Long = 0L
)

enum class LimiterState {
    NORMAL,
    SOFT_PACING,
    GLOBAL_PAUSE,
    BACKOFF
}

enum class WsConnectionState(val label: String) {
    IDLE("WS: IDLE"),
    CONNECTING("WS: CONNECTING"),
    SUBSCRIBING("WS: SUBSCRIBING"),
    CONNECTED("WS: LIVE"),
    RECONNECTING("WS: RECONNECT")
}

data class RateLimitTelemetry(
    val usedWeight1m: Int = 0,
    val limit1m: Int = 2400,
    val state: LimiterState = LimiterState.NORMAL,
    val pauseUntilMs: Long = 0L,
    val lastHttpCode: Int? = null,
    val consecutiveRateErrors: Int = 0
)

data class SymbolDetailExtra(
    val takerBuySellRatio: Double? = null,
    val topAccountRatio: Double? = null,
    val fetchedAtMs: Long = 0L
)

@Serializable
data class MarketContextSnapshot(
    val timeframe: String,
    val capturedAtMs: Long,
    val universeSize: Int = 1,
    val deadMarketCount: Int = 0,
    val choppyCount: Int = 0,
    val bullStageCount: Int = 0,
    val bearStageCount: Int = 0,
    val rotationStageCount: Int = 0,
    val aPlusLongCount: Int = 0,
    val aPlusShortCount: Int = 0,
    val cleanBullCount: Int = 0,
    val cleanBearCount: Int = 0,
    val squeezeRiskCount: Int = 0,
    val longTrapCount: Int = 0,
    val leveragedStandoffCount: Int = 0,
    val medianTradeability: Int = 0,
    val medianCrowding: Int = 0,
    val medianVolScale: Double = 0.0,
    val medianChange24hPct: Double = 0.0,
    val btcLivePrice: Double? = null,
    val btcConfirmedStage: String? = null,
    val btcFlowRegime: String? = null,
    val btcOiRegime: String? = null,
    val btcChange24hPct: Double? = null,
    val btcFundingRatePct: Double? = null
)
