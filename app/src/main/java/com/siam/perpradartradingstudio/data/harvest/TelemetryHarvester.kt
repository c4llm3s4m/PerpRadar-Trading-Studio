package com.siam.perpradartradingstudio.data.harvest

import com.siam.perpradartradingstudio.data.model.HarvestStatusSummary
import com.siam.perpradartradingstudio.data.model.PaperPosition
import com.siam.perpradartradingstudio.data.model.TelemetrySnapshot
import com.siam.perpradartradingstudio.data.model.TradeHarvestRecord
import com.siam.perpradartradingstudio.data.model.TrajectorySnapshotEntry
import com.siam.perpradartradingstudio.data.model.WindowPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Standalone telemetry harvester (Spec §7):
 * - Two-Timestamp Parity (`decisionBarCloseTimeMs` + `entryExecutionTimeMs` + `intraBarDeltaMs`).
 * - PRE window (5 closed bars), instantaneous `t0` snapshot, POST window (12 closed bars), EXIT snapshot.
 * - Idle-bar logging (`baseline_bars.csv`) deduplicated per `(symbol, timeframe, barCloseTimeMs)`.
 * - Human notes stored exclusively in `trades_journal.json`, never in ML CSV matrices.
 */
class TelemetryHarvester(
    private val harvestDir: File? = null,
    private val preBarsCount: Int = TradeHarvestRecord.DEFAULT_PRE_BARS,
    private val postBarsCount: Int = TradeHarvestRecord.DEFAULT_POST_BARS
) {
    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    // Closed-bar ring buffers per (symbol|tf) for PRE window extraction
    private val closedBarRings = HashMap<String, ArrayDeque<TelemetrySnapshot>>()
    private val loggedBaselineKeys = HashSet<String>()

    private val _tradeRecords = MutableStateFlow<List<TradeHarvestRecord>>(loadTradeRecords())
    val tradeRecords: StateFlow<List<TradeHarvestRecord>> = _tradeRecords.asStateFlow()

    private val _status = MutableStateFlow(HarvestStatusSummary())
    val status: StateFlow<HarvestStatusSummary> = _status.asStateFlow()

    val baselineCsvFile: File?
        get() = harvestDir?.let { File(it, "baseline_bars.csv") }

    val tradeJournalFile: File?
        get() = harvestDir?.let { File(it, "trades_journal.json") }

    private val recordsFile: File?
        get() = harvestDir?.let { File(it, "harvest_records.json") }

    init {
        synchronized(lock) {
            seedBaselineCountFromDiskLocked()
            publishStatusLocked(lastExportName = null)
        }
    }

    /**
     * Seeds the in-memory PRE-window ring buffer from historical closed bars
     * without appending duplicate/backfilled rows to `baseline_bars.csv` or advancing POST trackers.
     */
    fun seedPreHistory(symbol: String, timeframe: String, closedSnapshots: List<TelemetrySnapshot>) {
        if (closedSnapshots.isEmpty()) return
        val sym = symbol.uppercase()
        val tf = timeframe.lowercase()
        val key = "$sym|$tf"
        val cap = preBarsCount.coerceAtLeast(1)

        synchronized(lock) {
            val existing = closedBarRings[key]?.toList().orEmpty()
            val merged = (existing + closedSnapshots)
                .distinctBy { it.decisionBarCloseTimeMs }
                .sortedBy { it.decisionBarCloseTimeMs }
                .takeLast(cap)
            val ring = ArrayDeque<TelemetrySnapshot>(cap + 4)
            merged.forEach { ring.addLast(it) }
            closedBarRings[key] = ring
        }
    }

    /**
     * Records a fully closed bar for:
     * 1. PRE-window ring buffer
     * 2. Active POST-window trackers for open/recently closed trades on the same symbol & timeframe
     * 3. `baseline_bars.csv` idle-bar control group
     */
    fun onClosedBar(snapshot: TelemetrySnapshot) {
        val sym = snapshot.row.symbol.uppercase()
        val tf = snapshot.row.timeframe.lowercase()
        val key = "$sym|$tf"
        val barDedupKey = "$key|${snapshot.decisionBarCloseTimeMs}"

        synchronized(lock) {
            val ring = closedBarRings.getOrPut(key) { ArrayDeque(preBarsCount.coerceAtLeast(1) + 4) }
            val isDuplicateInRing = ring.any { it.decisionBarCloseTimeMs == snapshot.decisionBarCloseTimeMs }
            if (!isDuplicateInRing) {
                if (ring.size >= preBarsCount.coerceAtLeast(1)) {
                    ring.removeFirst()
                }
                ring.addLast(snapshot)
            }

            // Append idle-bar control snapshot once per closed bar
            if (loggedBaselineKeys.add(barDedupKey)) {
                appendBaselineRowLocked(snapshot)
            }

            // Advance POST window trackers for matching trades
            var modified = false
            val updated = _tradeRecords.value.map { rec ->
                if (rec.symbol == sym &&
                    rec.timeframe.lowercase() == tf &&
                    rec.postWindow.size < rec.postTargetBars &&
                    snapshot.decisionBarCloseTimeMs > rec.decisionBarCloseTimeMs &&
                    rec.postWindow.none { it.snapshot.decisionBarCloseTimeMs == snapshot.decisionBarCloseTimeMs }
                ) {
                    val offset = rec.postWindow.size + 1
                    modified = true
                    rec.copy(
                        postWindow = rec.postWindow + TrajectorySnapshotEntry(
                            phase = WindowPhase.POST,
                            barOffset = offset,
                            snapshot = snapshot
                        )
                    )
                } else {
                    rec
                }
            }
            if (modified) {
                _tradeRecords.value = updated
                persistRecordsLocked(updated)
            }

            publishStatusLocked(lastExportName = _status.value.lastExportZipName, lastBarCloseMs = snapshot.decisionBarCloseTimeMs)
        }
    }

    /**
     * Captures `t0` entry record immediately from the decoupled `LatestTelemetryBuffer` snapshot.
     */
    fun recordTradeEntry(position: PaperPosition, t0Snapshot: TelemetrySnapshot): TradeHarvestRecord {
        val sym = position.symbol.uppercase()
        val tf = position.timeframe.lowercase()
        val key = "$sym|$tf"

        val record = synchronized(lock) {
            val ring = closedBarRings[key]?.toList().orEmpty()
                .filter { it.decisionBarCloseTimeMs <= position.decisionBarCloseTimeMs }
                .takeLast(preBarsCount)
            val preEntries = ring.mapIndexed { idx, snap ->
                val offset = idx - ring.size // e.g., -5, -4, -3, -2, -1
                TrajectorySnapshotEntry(phase = WindowPhase.PRE, barOffset = offset, snapshot = snap)
            }

            val rec = TradeHarvestRecord(
                tradeId = position.id,
                symbol = sym,
                timeframe = position.timeframe,
                side = position.side,
                orderType = position.orderType,
                leverage = position.leverage,
                entryPrice = position.entryPrice,
                marginUsd = position.initialMarginUsd,
                notionalUsd = position.initialNotionalUsd,
                stopLossPrice = position.stopLossPrice,
                takeProfitPrice = position.takeProfitPrice,
                liquidationPrice = position.liquidationPrice,
                entryTag = position.entryTag,
                note = position.note,
                decisionBarCloseTimeMs = position.decisionBarCloseTimeMs,
                entryExecutionTimeMs = position.entryExecutionTimeMs,
                intraBarDeltaMs = position.intraBarDeltaMs,
                preWindow = preEntries,
                t0Snapshot = t0Snapshot,
                postTargetBars = postBarsCount
            )
            val nextList = listOf(rec) + _tradeRecords.value
            _tradeRecords.value = nextList
            persistRecordsLocked(nextList)
            publishStatusLocked(lastExportName = _status.value.lastExportZipName)
            rec
        }
        return record
    }

    /**
     * Captures a second full telemetry snapshot at exit (separating disciplined exits from panic holds).
     */
    fun recordTradeExit(closedPosition: PaperPosition, exitSnapshot: TelemetrySnapshot) {
        synchronized(lock) {
            val updated = _tradeRecords.value.map { rec ->
                if (rec.tradeId == closedPosition.id) {
                    rec.copy(
                        exitPrice = closedPosition.exitPrice,
                        exitTag = closedPosition.exitTag,
                        closedAtMs = closedPosition.closedAtMs,
                        exitSnapshot = exitSnapshot,
                        grossPnlUsd = closedPosition.realizedGrossPnlUsd,
                        totalFeesUsd = closedPosition.totalFeesUsd,
                        fundingPaidUsd = closedPosition.fundingPaidUsd,
                        netPnlUsd = closedPosition.realizedNetPnlUsd,
                        netPnlPct = closedPosition.realizedNetPnlPct,
                        mfePct = closedPosition.mfePct,
                        maePct = closedPosition.maePct,
                        holdDurationMs = closedPosition.holdDurationMs,
                        outcomeClass = closedPosition.outcomeClass,
                        isFinalized = true
                    )
                } else {
                    rec
                }
            }
            _tradeRecords.value = updated
            persistRecordsLocked(updated)
            publishStatusLocked(lastExportName = _status.value.lastExportZipName)
        }
    }

    fun markExportCompleted(zipName: String) {
        synchronized(lock) {
            publishStatusLocked(lastExportName = zipName)
        }
    }

    fun readBaselineCsvLines(): List<String> {
        synchronized(lock) {
            val f = baselineCsvFile ?: return listOf(StudioHarvestSchema.baselineHeaderLine)
            if (!f.exists()) return listOf(StudioHarvestSchema.baselineHeaderLine)
            return f.readLines()
        }
    }

    fun buildTradeEventsCsv(): String {
        val records = synchronized(lock) { _tradeRecords.value }
        val sb = StringBuilder()
        sb.appendLine(StudioHarvestSchema.tradeEventsHeaderLine)
        for (trade in records.asReversed()) {
            for (pre in trade.preWindow) {
                sb.appendLine(StudioHarvestSchema.formatTradeEventRow(trade, pre))
            }
            sb.appendLine(
                StudioHarvestSchema.formatTradeEventRow(
                    trade,
                    TrajectorySnapshotEntry(phase = WindowPhase.T0, barOffset = 0, snapshot = trade.t0Snapshot)
                )
            )
            for (post in trade.postWindow) {
                sb.appendLine(StudioHarvestSchema.formatTradeEventRow(trade, post))
            }
            trade.exitSnapshot?.let { exSnap ->
                sb.appendLine(
                    StudioHarvestSchema.formatTradeEventRow(
                        trade,
                        TrajectorySnapshotEntry(phase = WindowPhase.EXIT, barOffset = 0, snapshot = exSnap)
                    )
                )
            }
        }
        return sb.toString()
    }

    fun buildTradesSummaryCsv(): String {
        val records = synchronized(lock) { _tradeRecords.value }
        val sb = StringBuilder()
        sb.appendLine(StudioHarvestSchema.tradesSummaryHeaderLine)
        for (trade in records.asReversed()) {
            sb.appendLine(StudioHarvestSchema.formatTradeSummaryRow(trade))
        }
        return sb.toString()
    }

    fun buildTradesJournalJson(): String {
        val records = synchronized(lock) { _tradeRecords.value }
        return json.encodeToString(ListSerializer(TradeHarvestRecord.serializer()), records)
    }

    private fun appendBaselineRowLocked(snapshot: TelemetrySnapshot) {
        val f = baselineCsvFile ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val needsHeader = !f.exists() || f.length() == 0L
            f.appendText(
                buildString {
                    if (needsHeader) {
                        appendLine(StudioHarvestSchema.baselineHeaderLine)
                    }
                    appendLine(StudioHarvestSchema.formatBaselineRow(snapshot))
                }
            )
        }
    }

    private fun persistRecordsLocked(records: List<TradeHarvestRecord>) {
        val rf = recordsFile ?: return
        runCatching {
            rf.parentFile?.mkdirs()
            val tmp = File(rf.parentFile, "${rf.name}.tmp")
            val serialized = json.encodeToString(ListSerializer(TradeHarvestRecord.serializer()), records)
            tmp.writeText(serialized)
            if (!tmp.renameTo(rf)) {
                rf.writeText(serialized)
                tmp.delete()
            }
            // Keep human-readable journal mirror synced
            tradeJournalFile?.writeText(serialized)
        }
    }

    private fun loadTradeRecords(): List<TradeHarvestRecord> {
        val rf = recordsFile ?: return emptyList()
        if (!rf.exists() || rf.length() == 0L) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(TradeHarvestRecord.serializer()), rf.readText())
        }.getOrDefault(emptyList())
    }

    private fun seedBaselineCountFromDiskLocked() {
        val f = baselineCsvFile ?: return
        if (!f.exists() || f.length() == 0L) return
        runCatching {
            f.useLines { seq ->
                seq.drop(1).forEach { line ->
                    val parts = line.split(',')
                    if (parts.size > 8) {
                        loggedBaselineKeys.add("${parts[2]}|${parts[3].lowercase()}|${parts[7]}")
                    }
                }
            }
        }
    }

    private fun publishStatusLocked(lastExportName: String?, lastBarCloseMs: Long? = null) {
        val records = _tradeRecords.value
        val activePost = records.count { it.postWindow.size < it.postTargetBars }
        val closed = records.count { it.isFinalized }
        _status.value = HarvestStatusSummary(
            baselineBarCount = loggedBaselineKeys.size,
            recordedTradesCount = records.size,
            activePostTrackersCount = activePost,
            closedTradesCount = closed,
            lastBaselineBarCloseMs = lastBarCloseMs ?: _status.value.lastBaselineBarCloseMs,
            lastExportZipName = lastExportName
        )
    }
}
