package com.siam.perpradartradingstudio.data.model

import kotlinx.serialization.Serializable

@Serializable
enum class WindowPhase {
    PRE,
    T0,
    POST,
    EXIT
}

/**
 * Full point-in-time market state vector mirroring PerpRadarScanner's v4 ML schema,
 * enriched with the 3 attached Pine indicators (RAVV, Raw Intensity, TSI).
 */
@Serializable
data class TelemetrySnapshot(
    val capturedAtMs: Long,
    val decisionBarCloseTimeMs: Long,
    val futuresDataPeriodUsed: String,
    val closedCandle: KlineCandle,
    val latestClosedIsLastCandle: Boolean,
    val hasWsTick: Boolean,
    val wsTickAgeMs: Long? = null,
    val markPrice: Double? = null,
    val indexPrice: Double? = null,
    val lastFundingRate: Double? = null,
    val nextFundingTimeMs: Long? = null,
    val hasFundingRate: Boolean = false,
    val row: ScannerRowState,
    val marketContext: MarketContextSnapshot? = null,
    val ravv: RavvPoint? = null,
    val rawIntensity: RawIntensityPoint? = null,
    val tsi: TsiPoint? = null
) {
    val polarityAgeBars: Int
        get() = row.polarityAgeBars
}

@Serializable
data class TrajectorySnapshotEntry(
    val phase: WindowPhase,
    val barOffset: Int,
    val snapshot: TelemetrySnapshot
)

/**
 * Complete discretionary trade harvest record combining Two-Timestamp Parity,
 * PRE/t0/POST trajectory windows, exit snapshot, and trade outcome metrics.
 * Note: [note] is exported strictly to trades_journal.json, never to ML CSV matrices.
 */
@Serializable
data class TradeHarvestRecord(
    val tradeId: String,
    val symbol: String,
    val timeframe: String,
    val side: OrderSide,
    val orderType: OrderType,
    val leverage: Int,
    val entryPrice: Double,
    val exitPrice: Double? = null,
    val marginUsd: Double,
    val notionalUsd: Double,
    val stopLossPrice: Double? = null,
    val takeProfitPrice: Double? = null,
    val liquidationPrice: Double,
    val entryTag: EntryTag,
    val exitTag: ExitTag? = null,
    /** Human review only — excluded from ML feature CSV matrix. */
    val note: String = "",
    // Two-Timestamp Parity
    val decisionBarCloseTimeMs: Long,
    val entryExecutionTimeMs: Long,
    val intraBarDeltaMs: Long,
    val closedAtMs: Long? = null,
    // Trajectory Windows
    val preWindow: List<TrajectorySnapshotEntry> = emptyList(),
    val t0Snapshot: TelemetrySnapshot,
    val postWindow: List<TrajectorySnapshotEntry> = emptyList(),
    val postTargetBars: Int = DEFAULT_POST_BARS,
    val exitSnapshot: TelemetrySnapshot? = null,
    // Accounting & Lifecycle Metrics
    val grossPnlUsd: Double? = null,
    val totalFeesUsd: Double? = null,
    val fundingPaidUsd: Double? = null,
    val netPnlUsd: Double? = null,
    val netPnlPct: Double? = null,
    val mfePct: Double = 0.0,
    val maePct: Double = 0.0,
    val holdDurationMs: Long = 0L,
    val outcomeClass: OutcomeClass? = null,
    val isFinalized: Boolean = false
) {
    companion object {
        const val DEFAULT_PRE_BARS = 5
        const val DEFAULT_POST_BARS = 12
    }
}

@Serializable
data class StudioHarvestManifest(
    val schemaVersion: Int = 4,
    val studioSchemaVersion: Int = 1,
    val appName: String = "PerpRadarTradingStudio",
    val calculatorTag: String = DEFAULT_CALCULATOR_TAG,
    val baselineHeaderFingerprint: String,
    val tradeEventsHeaderFingerprint: String,
    val createdAtMs: Long,
    val baselineRowCount: Int,
    val tradeCount: Int,
    val closedTradeCount: Int,
    val tradeEventRowCount: Int,
    val firstBarCloseTimeMs: Long? = null,
    val lastBarCloseTimeMs: Long? = null
) {
    companion object {
        const val DEFAULT_CALCULATOR_TAG = "V5.2-ChronoStage-Studio-v1"
    }
}

@Serializable
data class HarvestStatusSummary(
    val baselineBarCount: Int = 0,
    val recordedTradesCount: Int = 0,
    val activePostTrackersCount: Int = 0,
    val closedTradesCount: Int = 0,
    val lastBaselineBarCloseMs: Long? = null,
    val lastExportZipName: String? = null
)
