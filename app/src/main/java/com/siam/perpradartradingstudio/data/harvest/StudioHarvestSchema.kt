package com.siam.perpradartradingstudio.data.harvest

import com.siam.perpradartradingstudio.data.model.TelemetrySnapshot
import com.siam.perpradartradingstudio.data.model.TradeHarvestRecord
import com.siam.perpradartradingstudio.data.model.TrajectorySnapshotEntry
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Serializable
enum class StudioColumnTiming {
    CLOSED_BAR,
    CAPTURE_SNAPSHOT,
    PASSIVE_CONTEXT,
    EXECUTION_EVENT,
    OUTCOME_LABEL
}

@Serializable
data class StudioSchemaColumn(
    val name: String,
    val type: String,
    val unit: String,
    val timing: StudioColumnTiming,
    val nullable: Boolean = false,
    val notes: String = ""
)

@Serializable
data class StudioSchemaDoc(
    val schemaVersion: Int = 4,
    val studioSchemaVersion: Int = 1,
    val headerFingerprint: String,
    val columnCount: Int,
    val columns: List<StudioSchemaColumn>
)

/**
 * PerpRadarML v4-compatible CSV schema + Trading Studio discretionary columns.
 * Strictly excludes free-text human journal notes from ALL ML CSV exports (Spec §6).
 */
object StudioHarvestSchema {

    const val PERP_RADAR_SCHEMA_VERSION = 4
    const val STUDIO_SCHEMA_VERSION = 1

    private fun num(v: Double?): String = if (v == null || !v.isFinite()) "" else v.toString()
    private fun lng(v: Long?): String = v?.toString() ?: ""
    private fun intStr(v: Int?): String = v?.toString() ?: ""
    private fun boolStr(v: Boolean): String = if (v) "true" else "false"
    private fun str(v: String?): String = if (v == null) "" else escapeCsv(v)

    fun escapeCsv(raw: String): String {
        val needsQuotes = raw.indexOfAny(charArrayOf(',', '"', '\r', '\n')) >= 0
        if (!needsQuotes) return raw
        val sb = StringBuilder(raw.length + 4)
        sb.append('"')
        for (ch in raw) {
            if (ch == '"') sb.append("\"\"") else sb.append(ch)
        }
        sb.append('"')
        return sb.toString()
    }

    fun utcDateFor(epochMs: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(epochMs))
    }

    private data class SnapshotCol(
        val meta: StudioSchemaColumn,
        val extract: (TelemetrySnapshot) -> String
    )

    private fun snapCol(
        name: String,
        type: String,
        unit: String,
        timing: StudioColumnTiming,
        nullable: Boolean = false,
        notes: String = "",
        extract: (TelemetrySnapshot) -> String
    ): SnapshotCol = SnapshotCol(
        StudioSchemaColumn(name, type, unit, timing, nullable, notes),
        extract
    )

    private val baselineSpecs: List<SnapshotCol> = listOf(
        // 1) Timing & Hygiene (PerpRadarML v4 core alignment)
        snapCol("schemaVersion", "INT", "version", StudioColumnTiming.CAPTURE_SNAPSHOT) { PERP_RADAR_SCHEMA_VERSION.toString() },
        snapCol("utcDate", "STRING", "yyyy-MM-dd", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(utcDateFor(it.capturedAtMs)) },
        snapCol("symbol", "STRING", "ticker", StudioColumnTiming.CLOSED_BAR) { str(it.row.symbol) },
        snapCol("timeframe", "STRING", "tf", StudioColumnTiming.CLOSED_BAR) { str(it.row.timeframe) },
        snapCol("futuresDataPeriodUsed", "STRING", "tf", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.futuresDataPeriodUsed) },
        snapCol("sourceUniverseReason", "STRING", "tag", StudioColumnTiming.CAPTURE_SNAPSHOT) { "TRADING_STUDIO_ACTIVE" },
        snapCol("barOpenTimeMs", "LONG", "epoch_ms", StudioColumnTiming.CLOSED_BAR) { lng(it.closedCandle.openTime) },
        snapCol("barCloseTimeMs", "LONG", "epoch_ms", StudioColumnTiming.CLOSED_BAR) { lng(it.decisionBarCloseTimeMs) },
        snapCol("capturedAtMs", "LONG", "epoch_ms", StudioColumnTiming.CAPTURE_SNAPSHOT) { lng(it.capturedAtMs) },
        snapCol("captureLagMs", "LONG", "ms", StudioColumnTiming.CAPTURE_SNAPSHOT) { lng((it.capturedAtMs - it.decisionBarCloseTimeMs).coerceAtLeast(0L)) },
        snapCol("latestClosedIsLastCandle", "BOOLEAN", "bool", StudioColumnTiming.CAPTURE_SNAPSHOT) { boolStr(it.latestClosedIsLastCandle) },
        snapCol("engineEvalIncludesOpenCandle", "BOOLEAN", "bool", StudioColumnTiming.CAPTURE_SNAPSHOT) { boolStr(!it.latestClosedIsLastCandle) },
        snapCol("klineCount", "INT", "bars", StudioColumnTiming.CAPTURE_SNAPSHOT) { intStr(it.row.recentKlines.size) },
        snapCol("isWarmupComplete", "BOOLEAN", "bool", StudioColumnTiming.CAPTURE_SNAPSHOT) { boolStr(it.row.recentKlines.size >= 20) },
        snapCol("hasWsTick", "BOOLEAN", "bool", StudioColumnTiming.CAPTURE_SNAPSHOT) { boolStr(it.hasWsTick) },
        snapCol("wsTickAgeMs", "LONG", "ms", StudioColumnTiming.CAPTURE_SNAPSHOT, nullable = true) { lng(it.wsTickAgeMs) },
        snapCol("hasFundingRate", "BOOLEAN", "bool", StudioColumnTiming.CAPTURE_SNAPSHOT) { boolStr(it.hasFundingRate) },

        // 2) Closed Kline OHLCV
        snapCol("open", "DOUBLE", "quote", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.open) },
        snapCol("high", "DOUBLE", "quote", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.high) },
        snapCol("low", "DOUBLE", "quote", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.low) },
        snapCol("close", "DOUBLE", "quote", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.close) },
        snapCol("volume", "DOUBLE", "base", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.volume) },
        snapCol("quoteVolume", "DOUBLE", "quote", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.quoteVolume) },
        snapCol("trades", "LONG", "count", StudioColumnTiming.CLOSED_BAR) { lng(it.closedCandle.trades) },
        snapCol("takerBuyBaseVolume", "DOUBLE", "base", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.takerBuyBaseVolume) },
        snapCol("takerBuyQuoteVolume", "DOUBLE", "quote", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.takerBuyQuoteVolume) },
        snapCol("takerSellBaseVolume", "DOUBLE", "base", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.takerSellBaseVolume) },
        snapCol("volumeDelta", "DOUBLE", "base", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.volumeDelta) },
        snapCol("candlePriceChangePct", "DOUBLE", "pct", StudioColumnTiming.CLOSED_BAR) { num(it.closedCandle.priceChangePct) },

        // 3) Live Market / WS
        snapCol("livePrice", "DOUBLE", "quote", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.livePrice) },
        snapCol("markPrice", "DOUBLE", "quote", StudioColumnTiming.CAPTURE_SNAPSHOT, nullable = true) { num(it.markPrice) },
        snapCol("indexPrice", "DOUBLE", "quote", StudioColumnTiming.CAPTURE_SNAPSHOT, nullable = true) { num(it.indexPrice) },
        snapCol("lastFundingRate", "DOUBLE", "ratio", StudioColumnTiming.CAPTURE_SNAPSHOT, nullable = true) { num(it.lastFundingRate) },
        snapCol("change24hPct", "DOUBLE", "pct", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.priceChange24hPct) },
        snapCol("quoteVol24h", "DOUBLE", "quote", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.quoteVolume24h) },

        // 4) Card 3 SMPE
        snapCol("smpeCapitalRatio", "DOUBLE", "ratio", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.card3.capitalRatio) },
        snapCol("smpeLongCapitalDeltaPct", "DOUBLE", "pct", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.card3.longCapitalDeltaPct) },
        snapCol("smpeShortCapitalDeltaPct", "DOUBLE", "pct", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.card3.shortCapitalDeltaPct) },
        snapCol("smpeDominanceLabel", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.card3.dominanceLabel) },
        snapCol("smpeRegimeLabel", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.card3.regimeLabel) },

        // 5) Card 6 OI Flow
        snapCol("oiActiveRegime", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.card6.activeRegime) },
        snapCol("oiDeltaPercent", "DOUBLE", "pct", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.card6.oiDeltaPercent) },
        snapCol("oiDelta20Pct", "DOUBLE", "pct", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.card6.oiDelta20Pct) },
        snapCol("oiRegime20", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.card6.oiRegime20) },
        snapCol("oiFundingRatePct", "DOUBLE", "pct", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.card6.fundingRatePct) },
        snapCol("oiMarkIndexBasisPct", "DOUBLE", "pct", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.card6.markIndexBasisPct) },
        snapCol("oiLeverageScore", "INT", "score", StudioColumnTiming.CAPTURE_SNAPSHOT) { intStr(it.row.card6.leverageScore) },

        // 6) Card 7 Order Flow Wyckoff
        snapCol("ofActiveRegime", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.card7.activeRegime) },
        snapCol("ofDeltaPct", "DOUBLE", "pct", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.card7.deltaPct) },
        snapCol("ofEffortRatio", "DOUBLE", "ratio", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.card7.debugState.effortRatio) },
        snapCol("ofFlowEfficiency", "DOUBLE", "ratio", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.card7.debugState.flowEfficiency) },
        snapCol("ofMomentumLabel", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.card7.momentumLabel) },
        snapCol("closedDeltaPct", "DOUBLE", "pct", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.row.closedDeltaPct) },
        snapCol("closedEffortRatio", "DOUBLE", "x_baseline", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.row.closedEffortRatio) },
        snapCol("maxClosedEffortRatio20", "DOUBLE", "x_baseline", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.row.maxClosedEffortRatio20) },
        snapCol("barElapsedRatio", "DOUBLE", "ratio_0_1", StudioColumnTiming.CAPTURE_SNAPSHOT, nullable = true) { num(it.row.barElapsedRatio) },
        snapCol("effortPace", "DOUBLE", "x_baseline_per_full_bar", StudioColumnTiming.CAPTURE_SNAPSHOT, nullable = true) { num(it.row.effortPace) },
        snapCol("oiDeltaStreakScans", "INT", "scans_signed", StudioColumnTiming.CAPTURE_SNAPSHOT) { intStr(it.row.oiDeltaStreakScans) },

        // 7) Card 8 Flow Consensus
        snapCol("structuralDirectionScore", "INT", "score_0_100", StudioColumnTiming.CAPTURE_SNAPSHOT) { intStr(it.row.card8.structuralDirectionScore) },
        snapCol("tacticalDirectionScore", "INT", "score_0_100", StudioColumnTiming.CAPTURE_SNAPSHOT) { intStr(it.row.card8.tacticalDirectionScore) },
        snapCol("inventoryScore", "INT", "score_0_100", StudioColumnTiming.CAPTURE_SNAPSHOT) { intStr(it.row.card8.inventoryScore) },
        snapCol("crowdingRiskScore", "INT", "score_0_100", StudioColumnTiming.CAPTURE_SNAPSHOT) { intStr(it.row.card8.crowdingRiskScore) },
        snapCol("tradeabilityScore", "INT", "score_0_100", StudioColumnTiming.CAPTURE_SNAPSHOT) { intStr(it.row.card8.tradeabilityScore) },
        snapCol("tradeabilityTier", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.card8.tradeabilityTier) },
        snapCol("consensusState", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.card8.consensusState) },
        snapCol("intentState", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.card8.intentState) },

        // 8) VALT & Stage Flags
        snapCol("valtRawIntensityYardstick", "DOUBLE", "pct", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.valtState.rawIntensityYardstick) },
        snapCol("valtVolScaleFactor", "DOUBLE", "ratio", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.valtState.volScaleFactor) },
        snapCol("valtLatestRawMovePct", "DOUBLE", "pct", StudioColumnTiming.CAPTURE_SNAPSHOT) { num(it.row.valtState.latestRawMovePct) },
        snapCol("valtIsDeadMarket", "BOOLEAN", "bool", StudioColumnTiming.CAPTURE_SNAPSHOT) { boolStr(it.row.valtState.isDeadMarket) },
        snapCol("confirmedStage", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.confirmedStage) },
        snapCol("confirmedBearSubStage", "STRING", "enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.confirmedBearSubStage.name) },
        snapCol("isChoppy", "BOOLEAN", "bool", StudioColumnTiming.CAPTURE_SNAPSHOT) { boolStr(it.row.isChoppy) },
        snapCol("warningFlags", "STRING", "pipe_enum", StudioColumnTiming.CAPTURE_SNAPSHOT) { str(it.row.warningFlags.joinToString("|") { f -> f.name }) },

        // 9) Passive BTC Context
        snapCol("mktBtcLivePrice", "DOUBLE", "quote", StudioColumnTiming.PASSIVE_CONTEXT, nullable = true) { num(it.marketContext?.btcLivePrice) },
        snapCol("mktBtcConfirmedStage", "STRING", "enum", StudioColumnTiming.PASSIVE_CONTEXT, nullable = true) { str(it.marketContext?.btcConfirmedStage) },
        snapCol("mktBtcFlowRegime", "STRING", "enum", StudioColumnTiming.PASSIVE_CONTEXT, nullable = true) { str(it.marketContext?.btcFlowRegime) },
        snapCol("mktBtcOiRegime", "STRING", "enum", StudioColumnTiming.PASSIVE_CONTEXT, nullable = true) { str(it.marketContext?.btcOiRegime) },
        snapCol("mktBtcChange24hPct", "DOUBLE", "pct", StudioColumnTiming.PASSIVE_CONTEXT, nullable = true) { num(it.marketContext?.btcChange24hPct) },
        snapCol("mktBtcFundingRatePct", "DOUBLE", "pct", StudioColumnTiming.PASSIVE_CONTEXT, nullable = true) { num(it.marketContext?.btcFundingRatePct) },

        // 10) Attached Pine Script v6 Indicator Telemetry (RAVV / Raw Intensity / TSI)
        snapCol("ravvAdx", "DOUBLE", "score", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.ravv?.adx) },
        snapCol("ravvTrendActive", "BOOLEAN", "bool", StudioColumnTiming.CLOSED_BAR) { boolStr(it.ravv?.trendActive == true) },
        snapCol("ravvAdxVwap", "DOUBLE", "quote", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.ravv?.adxVwap) },
        snapCol("ravvUpper2", "DOUBLE", "quote", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.ravv?.upper2) },
        snapCol("ravvLower2", "DOUBLE", "quote", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.ravv?.lower2) },
        snapCol("rawIntensityPct", "DOUBLE", "pct", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.rawIntensity?.rawMovePct) },
        snapCol("rawIntensityYardstickPct", "DOUBLE", "pct", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.rawIntensity?.yardstickSma) },
        snapCol("rawIntensityIsSpike", "BOOLEAN", "bool", StudioColumnTiming.CLOSED_BAR) { boolStr(it.rawIntensity?.isSpike == true) },
        snapCol("rawIntensityIsDrop", "BOOLEAN", "bool", StudioColumnTiming.CLOSED_BAR) { boolStr(it.rawIntensity?.isDrop == true) },
        snapCol("tsiPct", "DOUBLE", "pct", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.tsi?.tsi) },
        snapCol("tsiRawPct", "DOUBLE", "pct", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.tsi?.tsiRaw) },
        snapCol("tsiVolScaleFactor", "DOUBLE", "ratio", StudioColumnTiming.CLOSED_BAR, nullable = true) { num(it.tsi?.volScaleFactor) },
        snapCol("tsiStatus", "STRING", "enum", StudioColumnTiming.CLOSED_BAR, nullable = true) { str(it.tsi?.statusText) }
    )

    val baselineColumns: List<StudioSchemaColumn> = baselineSpecs.map { it.meta }
    val baselineHeaderLine: String = baselineColumns.joinToString(",") { escapeCsv(it.name) }
    val baselineHeaderFingerprint: String = computeFingerprint(baselineColumns)

    private val tradePrefixMeta: List<StudioSchemaColumn> = listOf(
        StudioSchemaColumn("tradeId", "STRING", "id", StudioColumnTiming.EXECUTION_EVENT),
        StudioSchemaColumn("windowPhase", "STRING", "PRE|T0|POST|EXIT", StudioColumnTiming.EXECUTION_EVENT),
        StudioSchemaColumn("barOffset", "INT", "bars", StudioColumnTiming.EXECUTION_EVENT),
        StudioSchemaColumn("decisionBarCloseTimeMs", "LONG", "epoch_ms", StudioColumnTiming.CLOSED_BAR),
        StudioSchemaColumn("entryExecutionTimeMs", "LONG", "epoch_ms", StudioColumnTiming.EXECUTION_EVENT),
        StudioSchemaColumn("intraBarDeltaMs", "LONG", "ms", StudioColumnTiming.EXECUTION_EVENT),
        StudioSchemaColumn("side", "STRING", "LONG|SHORT", StudioColumnTiming.EXECUTION_EVENT),
        StudioSchemaColumn("orderType", "STRING", "MARKET|LIMIT", StudioColumnTiming.EXECUTION_EVENT),
        StudioSchemaColumn("leverage", "INT", "x", StudioColumnTiming.EXECUTION_EVENT),
        StudioSchemaColumn("entryTag", "STRING", "enum", StudioColumnTiming.EXECUTION_EVENT),
        StudioSchemaColumn("exitTag", "STRING", "enum", StudioColumnTiming.OUTCOME_LABEL, nullable = true),
        StudioSchemaColumn("grossPnlUsd", "DOUBLE", "usd", StudioColumnTiming.OUTCOME_LABEL, nullable = true),
        StudioSchemaColumn("totalFeesUsd", "DOUBLE", "usd", StudioColumnTiming.OUTCOME_LABEL, nullable = true),
        StudioSchemaColumn("fundingPaidUsd", "DOUBLE", "usd", StudioColumnTiming.OUTCOME_LABEL, nullable = true),
        StudioSchemaColumn("netPnlUsd", "DOUBLE", "usd", StudioColumnTiming.OUTCOME_LABEL, nullable = true),
        StudioSchemaColumn("netPnlPct", "DOUBLE", "pct", StudioColumnTiming.OUTCOME_LABEL, nullable = true),
        StudioSchemaColumn("mfePct", "DOUBLE", "pct", StudioColumnTiming.OUTCOME_LABEL),
        StudioSchemaColumn("maePct", "DOUBLE", "pct", StudioColumnTiming.OUTCOME_LABEL),
        StudioSchemaColumn("holdDurationMs", "LONG", "ms", StudioColumnTiming.OUTCOME_LABEL),
        StudioSchemaColumn("outcomeClass", "STRING", "POSITIVE|NEUTRAL|NEGATIVE", StudioColumnTiming.OUTCOME_LABEL, nullable = true)
    )

    val tradeEventColumns: List<StudioSchemaColumn> = tradePrefixMeta + baselineColumns
    val tradeEventsHeaderLine: String = tradeEventColumns.joinToString(",") { escapeCsv(it.name) }
    val tradeEventsHeaderFingerprint: String = computeFingerprint(tradeEventColumns)

    val tradesSummaryHeaderLine: String = listOf(
        "tradeId", "symbol", "timeframe", "side", "orderType", "leverage",
        "entryPrice", "exitPrice", "marginUsd", "notionalUsd",
        "stopLossPrice", "takeProfitPrice", "liquidationPrice",
        "entryTag", "exitTag",
        "decisionBarCloseTimeMs", "entryExecutionTimeMs", "intraBarDeltaMs", "closedAtMs",
        "grossPnlUsd", "totalFeesUsd", "fundingPaidUsd", "netPnlUsd", "netPnlPct",
        "mfePct", "maePct", "holdDurationMs", "outcomeClass",
        "preBarsCount", "postBarsCount",
        "t0Stage", "t0Consensus", "t0Intent", "t0Struct", "t0Tact", "t0Inv", "t0Crowd", "t0Trade",
        "t0OiDeltaPct", "t0OfDeltaPct", "t0ValtVolScale", "t0TsiPct", "t0RavvAdx",
        "exitStage", "exitOfDeltaPct", "exitTsiPct"
    ).joinToString(",")

    val baselineSchemaDoc: StudioSchemaDoc = StudioSchemaDoc(
        schemaVersion = PERP_RADAR_SCHEMA_VERSION,
        studioSchemaVersion = STUDIO_SCHEMA_VERSION,
        headerFingerprint = baselineHeaderFingerprint,
        columnCount = baselineColumns.size,
        columns = baselineColumns
    )

    val schemaDoc: StudioSchemaDoc = StudioSchemaDoc(
        schemaVersion = PERP_RADAR_SCHEMA_VERSION,
        studioSchemaVersion = STUDIO_SCHEMA_VERSION,
        headerFingerprint = tradeEventsHeaderFingerprint,
        columnCount = tradeEventColumns.size,
        columns = tradeEventColumns
    )

    fun formatBaselineRow(snapshot: TelemetrySnapshot): String =
        baselineSpecs.joinToString(",") { it.extract(snapshot) }

    fun formatTradeEventRow(trade: TradeHarvestRecord, entry: TrajectorySnapshotEntry): String {
        val prefix = listOf(
            str(trade.tradeId),
            str(entry.phase.name),
            intStr(entry.barOffset),
            lng(trade.decisionBarCloseTimeMs),
            lng(trade.entryExecutionTimeMs),
            lng(trade.intraBarDeltaMs),
            str(trade.side.name),
            str(trade.orderType.name),
            intStr(trade.leverage),
            str(trade.entryTag.name),
            str(trade.exitTag?.name),
            num(trade.grossPnlUsd),
            num(trade.totalFeesUsd),
            num(trade.fundingPaidUsd),
            num(trade.netPnlUsd),
            num(trade.netPnlPct),
            num(trade.mfePct),
            num(trade.maePct),
            lng(trade.holdDurationMs),
            str(trade.outcomeClass?.name)
        ).joinToString(",")
        return "$prefix,${formatBaselineRow(entry.snapshot)}"
    }

    fun formatTradeSummaryRow(trade: TradeHarvestRecord): String {
        val t0 = trade.t0Snapshot
        val ex = trade.exitSnapshot
        return listOf(
            str(trade.tradeId),
            str(trade.symbol),
            str(trade.timeframe),
            str(trade.side.name),
            str(trade.orderType.name),
            intStr(trade.leverage),
            num(trade.entryPrice),
            num(trade.exitPrice),
            num(trade.marginUsd),
            num(trade.notionalUsd),
            num(trade.stopLossPrice),
            num(trade.takeProfitPrice),
            num(trade.liquidationPrice),
            str(trade.entryTag.name),
            str(trade.exitTag?.name),
            lng(trade.decisionBarCloseTimeMs),
            lng(trade.entryExecutionTimeMs),
            lng(trade.intraBarDeltaMs),
            lng(trade.closedAtMs),
            num(trade.grossPnlUsd),
            num(trade.totalFeesUsd),
            num(trade.fundingPaidUsd),
            num(trade.netPnlUsd),
            num(trade.netPnlPct),
            num(trade.mfePct),
            num(trade.maePct),
            lng(trade.holdDurationMs),
            str(trade.outcomeClass?.name),
            intStr(trade.preWindow.size),
            intStr(trade.postWindow.size),
            str(t0.row.confirmedStage),
            str(t0.row.card8.consensusState),
            str(t0.row.card8.intentState),
            intStr(t0.row.card8.structuralDirectionScore),
            intStr(t0.row.card8.tacticalDirectionScore),
            intStr(t0.row.card8.inventoryScore),
            intStr(t0.row.card8.crowdingRiskScore),
            intStr(t0.row.card8.tradeabilityScore),
            num(t0.row.card6.oiDeltaPercent),
            num(t0.row.card7.deltaPct),
            num(t0.row.valtState.volScaleFactor),
            num(t0.tsi?.tsi),
            num(t0.ravv?.adx),
            str(ex?.row?.confirmedStage),
            num(ex?.row?.card7?.deltaPct),
            num(ex?.tsi?.tsi)
        ).joinToString(",")
    }

    private fun computeFingerprint(cols: List<StudioSchemaColumn>): String {
        val payload = cols.joinToString("|") { "${it.name}:${it.type}" }
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(Locale.US, it) }
    }
}
