package com.siam.perpradartradingstudio.data.model

import kotlinx.serialization.Serializable

/**
 * Low-cardinality human intent taxonomy (strict 6–8 enum max per ML spec §6).
 */
@Serializable
enum class EntryTag(val label: String) {
    BREAKOUT("Breakout"),
    FLUSH_ABSORPTION("Flush Abs"),
    FADE_EXHAUSTION("Fade Exh"),
    RANGE_REJECTION("Range Rej"),
    MOMENTUM_CONTINUATION("Mom Cont"),
    OTHER_DISCRETIONARY("Other")
}

/**
 * Low-cardinality close reason taxonomy (strict 6–8 enum max per ML spec §6).
 */
@Serializable
enum class ExitTag(val label: String) {
    MANUAL_STOP("Manual Stop"),
    THESIS_INVALIDATED("Invalidated"),
    PROFIT_TARGET_HIT("TP Hit"),
    TRAILING_EXIT("Trailing"),
    TIME_STOP("Time Stop"),
    LIQUIDATION("Liquidation")
}

@Serializable
enum class OrderSide(val label: String) {
    LONG("LONG"),
    SHORT("SHORT")
}

@Serializable
enum class OrderType(val label: String) {
    MARKET("MARKET"),
    LIMIT("LIMIT")
}

@Serializable
enum class OutcomeClass {
    POSITIVE,
    NEUTRAL,
    NEGATIVE
}

@Serializable
data class PendingLimitOrder(
    val id: String,
    val symbol: String,
    val timeframe: String,
    val side: OrderSide,
    val leverage: Int,
    val marginUsd: Double,
    val limitPrice: Double,
    val stopLossPrice: Double?,
    val takeProfitPrice: Double?,
    val entryTag: EntryTag,
    val note: String = "",
    val placedAtMs: Long,
    val decisionBarCloseTimeMs: Long,
    val reservedFeeUsd: Double = 0.0
)

@Serializable
data class PartialExitSlice(
    val timestampMs: Long,
    val exitPrice: Double,
    val fractionClosed: Double,
    val notionalClosedUsd: Double,
    val grossPnlUsd: Double,
    val exitFeeUsd: Double,
    val netPnlUsd: Double,
    val exitTag: ExitTag
)

@Serializable
data class PaperPosition(
    val id: String,
    val symbol: String,
    val timeframe: String,
    val side: OrderSide,
    val orderType: OrderType,
    val leverage: Int,
    val isolatedMarginOnly: Boolean = true,
    val initialMarginUsd: Double,
    val remainingMarginUsd: Double,
    val initialNotionalUsd: Double,
    val remainingNotionalUsd: Double,
    val remainingQuantity: Double,
    val entryPrice: Double,
    val currentPrice: Double,
    val stopLossPrice: Double?,
    val takeProfitPrice: Double?,
    val liquidationPrice: Double,
    val takerFeeRatePct: Double = DEFAULT_TAKER_FEE_RATE_PCT,
    val entryFeeUsd: Double,
    val exitFeeUsd: Double = 0.0,
    val fundingPaidUsd: Double = 0.0,
    val lastFundingSettledAtMs: Long,
    val scheduledFundingTimeMs: Long? = null,
    val mfePct: Double = 0.0,
    val maePct: Double = 0.0,
    val grossUnrealizedPnlUsd: Double = 0.0,
    val netUnrealizedPnlUsd: Double = 0.0,
    val unrealizedPnlPct: Double = 0.0,
    val realizedGrossPnlUsd: Double = 0.0,
    val realizedNetPnlUsd: Double = 0.0,
    val realizedNetPnlPct: Double = 0.0,
    val partialExits: List<PartialExitSlice> = emptyList(),
    val entryTag: EntryTag,
    val exitTag: ExitTag? = null,
    /** Human review only — strictly excluded from ML feature CSV matrix. */
    val note: String = "",
    // Two-Timestamp Parity (Spec §7)
    val decisionBarCloseTimeMs: Long,
    val entryExecutionTimeMs: Long,
    val intraBarDeltaMs: Long,
    val closedAtMs: Long? = null,
    val exitPrice: Double? = null,
    val holdDurationMs: Long = 0L,
    val outcomeClass: OutcomeClass? = null,
    val isOpen: Boolean = true
) {
    val totalFeesUsd: Double get() = entryFeeUsd + exitFeeUsd

    companion object {
        const val DEFAULT_TAKER_FEE_RATE_PCT = 0.05 // 0.05% per side (~0.10% round trip)
        const val MAINTENANCE_MARGIN_RATE = 0.005 // 0.5% isolated MM rate
        const val FUNDING_INTERVAL_MS = 28_800_000L // 8h Binance USD-M funding
        const val MAX_LEVERAGE = 5
        const val MIN_LEVERAGE = 1
    }
}

@Serializable
data class PaperAccountSnapshot(
    val initialBalanceUsd: Double = INITIAL_EQUITY_USD,
    val freeEquityUsd: Double = INITIAL_EQUITY_USD,
    val lockedMarginUsd: Double = 0.0,
    val unrealizedNetPnlUsd: Double = 0.0,
    val realizedNetPnlUsd: Double = 0.0,
    val totalFeesPaidUsd: Double = 0.0,
    val totalFundingPaidUsd: Double = 0.0,
    val openPositions: List<PaperPosition> = emptyList(),
    val pendingOrders: List<PendingLimitOrder> = emptyList(),
    val closedPositions: List<PaperPosition> = emptyList()
) {
    val totalEquityUsd: Double get() = freeEquityUsd + lockedMarginUsd + unrealizedNetPnlUsd

    companion object {
        const val INITIAL_EQUITY_USD = 10_000.0
    }
}
