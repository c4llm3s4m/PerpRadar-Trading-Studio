package com.siam.perpradartradingstudio.data.model

data class FlowSnapshot(
    val timestampMs: Long,
    val price: Double,
    val openInterest: Double,
    val cumulativeVolumeDelta: Double
)

data class SmartMoneySnapshot(
    val timestampMs: Long,
    val longPositionPct: Double,
    val shortPositionPct: Double,
    val price: Double,
    val totalNotionalOI: Double
)

data class OrderFlowSnapshot(
    val timestampMs: Long,
    val deltaPct: Double,
    val priceDeltaPct: Double,
    val regimeStr: String,
    val effortRatio: Double,
    val flowEfficiency: Double,
    val directionalEfficiency: Double
)

class SymbolWindowHistory {
    private val tfWindowBuffers = HashMap<String, ArrayDeque<OrderFlowSnapshot>>()
    private val dirEffBuffers = HashMap<String, ArrayDeque<Double>>()
    private val lastProcessedTfCloseTime = HashMap<String, Long>()

    @Synchronized
    fun getLastProcessedTfCloseTime(tf: String): Long = lastProcessedTfCloseTime[tf] ?: -1L

    @Synchronized
    fun appendTfWindowSnapshot(tf: String, snapshot: OrderFlowSnapshot, dirEff: Double) {
        val lastClose = lastProcessedTfCloseTime[tf] ?: -1L
        if (snapshot.timestampMs <= lastClose) return

        val tfBuf = tfWindowBuffers.getOrPut(tf) { ArrayDeque(50) }
        val dirBuf = dirEffBuffers.getOrPut(tf) { ArrayDeque(50) }

        if (tfBuf.size >= 50) tfBuf.removeFirst()
        tfBuf.addLast(snapshot)

        if (dirBuf.size >= 50) dirBuf.removeFirst()
        dirBuf.addLast(dirEff)

        lastProcessedTfCloseTime[tf] = snapshot.timestampMs
    }

    @Synchronized
    fun getTfWindowSnapshots(tf: String): List<OrderFlowSnapshot> =
        tfWindowBuffers[tf]?.toList() ?: emptyList()

    @Synchronized
    fun getDirEffHistory(tf: String): List<Double> =
        dirEffBuffers[tf]?.toList() ?: emptyList()

    @Synchronized
    fun clear() {
        tfWindowBuffers.clear()
        dirEffBuffers.clear()
        lastProcessedTfCloseTime.clear()
    }
}

class SymbolSession(
    val symbol: String,
    private val windowHistory: SymbolWindowHistory = SymbolWindowHistory()
) {
    enum class LiveKlineUpsertResult {
        UPDATED,
        BAR_TURNED,
        IGNORED_STALE
    }

    companion object {
        const val MAX_KLINES = 300
        const val MAX_HISTORY_ROWS = 300

        /**
         * Returns true iff [candidate] is strictly fresher than [baseline]
         * (newer bar openTime, or for the same bar, higher monotonic trades/volume/quoteVolume).
         */
        fun isCandleFresher(candidate: KlineCandle, baseline: KlineCandle): Boolean {
            if (candidate.openTime != baseline.openTime) {
                return candidate.openTime > baseline.openTime
            }
            if (candidate.trades != baseline.trades) {
                return candidate.trades > baseline.trades
            }
            if (candidate.volume != baseline.volume) {
                return candidate.volume > baseline.volume
            }
            return candidate.quoteVolume > baseline.quoteVolume
        }

        /**
         * Merges an authoritative REST kline window [incoming] with cached [existing] klines on
         * the same timeframe without letting a lagging REST poll drop a newer WS bar or revert
         * a fresher trailing candle.
         */
        fun mergeKlinesPreservingFresherTrailing(
            existing: List<KlineCandle>,
            incoming: List<KlineCandle>,
            maxKlines: Int = MAX_KLINES
        ): List<KlineCandle> {
            if (incoming.isEmpty()) return existing.takeLast(maxKlines)
            if (existing.isEmpty()) return incoming.takeLast(maxKlines)

            val byOpenTime = sortedMapOf<Long, KlineCandle>()
            for (c in incoming) {
                byOpenTime[c.openTime] = c
            }
            val restLastOpenTime = byOpenTime.lastKey()
            for (ex in existing) {
                if (ex.openTime > restLastOpenTime) {
                    byOpenTime[ex.openTime] = ex
                } else if (ex.openTime == restLastOpenTime) {
                    val restBar = byOpenTime[restLastOpenTime]
                    if (restBar != null && isCandleFresher(candidate = ex, baseline = restBar)) {
                        byOpenTime[restLastOpenTime] = ex
                    }
                }
            }
            return byOpenTime.values.toList().takeLast(maxKlines)
        }
    }

    @Volatile
    var livePrice: Double = 0.0

    @Volatile
    var activeCandleOpen: Double = 0.0

    @Volatile
    var quoteVolume24h: Double = 0.0

    @Volatile
    var priceChange24hPct: Double = 0.0

    @Volatile
    var premiumIndex: PremiumIndexResponse? = null

    @Volatile
    var openInterestHist: List<OpenInterestHistResponse> = emptyList()

    @Volatile
    var globalLongShort: List<GlobalLongShortRatioResponse> = emptyList()

    @Volatile
    var topTraderPosition: List<TopTraderLongShortRatioResponse> = emptyList()

    @Volatile
    var klines: List<KlineCandle> = emptyList()

    @Volatile
    var lastSeenMs: Long = System.currentTimeMillis()

    @Volatile
    var activeTimeframe: String = "5m"

    private val snapshotBuffer = ArrayDeque<FlowSnapshot>(500)
    private val smartMoneySnapshotBuffer = ArrayDeque<SmartMoneySnapshot>(300)
    private val volumeHistoryBuffer = ArrayDeque<Double>(20)

    private var lastSyncedKlineOpenTime: Long = -1L
    private var lastSyncedActiveKlineDelta: Double = 0.0
    private var lastSeededClosedCloseTime: Long = -1L

    @Synchronized
    fun clearForTimeframeSwitch(newTimeframe: String) {
        if (activeTimeframe == newTimeframe) return
        activeTimeframe = newTimeframe
        activeCandleOpen = 0.0
        openInterestHist = emptyList()
        globalLongShort = emptyList()
        topTraderPosition = emptyList()
        klines = emptyList()
        snapshotBuffer.clear()
        smartMoneySnapshotBuffer.clear()
        volumeHistoryBuffer.clear()
        lastSyncedKlineOpenTime = -1L
        lastSyncedActiveKlineDelta = 0.0
        lastSeededClosedCloseTime = -1L
        windowHistory.clear()
    }

    @Synchronized
    fun updateTelemetry(
        timeframe: String,
        livePrice: Double,
        quoteVolume24h: Double,
        priceChange24hPct: Double,
        premiumIndex: PremiumIndexResponse?,
        openInterestHist: List<OpenInterestHistResponse>,
        globalLongShort: List<GlobalLongShortRatioResponse>,
        topTraderPosition: List<TopTraderLongShortRatioResponse>,
        klines: List<KlineCandle>,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (activeTimeframe != timeframe) {
            clearForTimeframeSwitch(timeframe)
        }
        this.livePrice = livePrice
        this.quoteVolume24h = quoteVolume24h
        this.priceChange24hPct = priceChange24hPct
        this.premiumIndex = premiumIndex
        this.openInterestHist = openInterestHist.takeLast(MAX_HISTORY_ROWS)
        this.globalLongShort = globalLongShort.takeLast(MAX_HISTORY_ROWS)
        this.topTraderPosition = topTraderPosition.takeLast(MAX_HISTORY_ROWS)
        val mergedKlines = mergeKlinesPreservingFresherTrailing(this.klines, klines, MAX_KLINES)
        this.klines = mergedKlines
        this.activeCandleOpen = mergedKlines.lastOrNull()?.open ?: 0.0
        this.lastSeenMs = nowMs
    }

    /**
     * Applies a real-time kline WebSocket update in-place without REST polling,
     * rejecting out-of-order stale ticks that would regress a fresher trailing candle.
     */
    @Synchronized
    fun upsertLiveKlineWithResult(
        candle: KlineCandle,
        nowMs: Long = System.currentTimeMillis()
    ): LiveKlineUpsertResult {
        val current = klines.toMutableList()
        if (current.isEmpty()) {
            current.add(candle)
            klines = current
            livePrice = candle.close
            activeCandleOpen = candle.open
            lastSeenMs = nowMs
            return LiveKlineUpsertResult.UPDATED
        }
        val last = current.last()
        return when {
            candle.openTime == last.openTime -> {
                if (isCandleFresher(candidate = last, baseline = candle)) {
                    return LiveKlineUpsertResult.IGNORED_STALE
                }
                current[current.lastIndex] = candle
                klines = current
                livePrice = candle.close
                activeCandleOpen = candle.open
                lastSeenMs = nowMs
                LiveKlineUpsertResult.UPDATED
            }
            candle.openTime > last.openTime -> {
                current.add(candle)
                klines = if (current.size > MAX_KLINES) current.takeLast(MAX_KLINES) else current
                livePrice = candle.close
                activeCandleOpen = candle.open
                lastSeenMs = nowMs
                LiveKlineUpsertResult.BAR_TURNED
            }
            else -> LiveKlineUpsertResult.IGNORED_STALE
        }
    }

    /**
     * Applies a real-time kline WebSocket update in-place without REST polling.
     * Returns true when a candle closed and a new bar opened.
     */
    @Synchronized
    fun upsertLiveKline(candle: KlineCandle, nowMs: Long = System.currentTimeMillis()): Boolean =
        upsertLiveKlineWithResult(candle, nowMs) == LiveKlineUpsertResult.BAR_TURNED

    @Synchronized
    fun getSnapshots(): List<FlowSnapshot> = snapshotBuffer.toList()

    @Synchronized
    fun hasValidOpenInterestSnapshots(): Boolean =
        snapshotBuffer.any { it.openInterest > 0.0 && it.price > 0.0 }

    @Synchronized
    fun appendFlowSnapshot(snapshot: FlowSnapshot) {
        if (snapshotBuffer.size >= 500) {
            snapshotBuffer.removeFirst()
        }
        snapshotBuffer.addLast(snapshot)
    }

    @Synchronized
    fun computeNextLiveCvd(): Double {
        val currentCvd = snapshotBuffer.lastOrNull()?.cumulativeVolumeDelta ?: 0.0
        val currentKlines = klines
        if (currentKlines.isEmpty()) return currentCvd
        val latest = currentKlines.last()

        if (lastSyncedKlineOpenTime < 0L) {
            lastSyncedKlineOpenTime = latest.openTime
            lastSyncedActiveKlineDelta = latest.volumeDelta
            return currentCvd + latest.volumeDelta
        }

        return if (latest.openTime == lastSyncedKlineOpenTime) {
            val incremental = latest.volumeDelta - lastSyncedActiveKlineDelta
            lastSyncedActiveKlineDelta = latest.volumeDelta
            currentCvd + incremental
        } else {
            val newlyClosed = currentKlines.filter {
                it.openTime >= lastSyncedKlineOpenTime && it.openTime < latest.openTime
            }
            var deltaShift = 0.0
            for (c in newlyClosed) {
                deltaShift += if (c.openTime == lastSyncedKlineOpenTime) {
                    c.volumeDelta - lastSyncedActiveKlineDelta
                } else {
                    c.volumeDelta
                }
            }
            deltaShift += latest.volumeDelta
            lastSyncedKlineOpenTime = latest.openTime
            lastSyncedActiveKlineDelta = latest.volumeDelta
            currentCvd + deltaShift
        }
    }

    @Synchronized
    fun markCvdBaselineFromLatestKline() {
        val latest = klines.lastOrNull() ?: return
        lastSyncedKlineOpenTime = latest.openTime
        lastSyncedActiveKlineDelta = latest.volumeDelta
    }

    @Synchronized
    fun getSmartMoneySnapshots(): List<SmartMoneySnapshot> = smartMoneySnapshotBuffer.toList()

    @Synchronized
    fun appendSmartMoneySnapshot(snapshot: SmartMoneySnapshot, forceOnEmpty: Boolean = false) {
        val last = smartMoneySnapshotBuffer.lastOrNull()
        val shouldAppend = if (last == null) {
            true
        } else {
            !forceOnEmpty && (
                last.longPositionPct != snapshot.longPositionPct ||
                    last.shortPositionPct != snapshot.shortPositionPct ||
                    last.totalNotionalOI != snapshot.totalNotionalOI ||
                    (snapshot.timestampMs - last.timestampMs) >= 60_000L
                )
        }
        if (shouldAppend) {
            if (smartMoneySnapshotBuffer.size >= 300) {
                smartMoneySnapshotBuffer.removeFirst()
            }
            smartMoneySnapshotBuffer.addLast(snapshot)
        }
    }

    @Synchronized
    fun seedVolumeHistoryIfNeeded(closedCandles: List<KlineCandle>) {
        if (closedCandles.isEmpty()) return
        if (volumeHistoryBuffer.isEmpty()) {
            val recent = closedCandles.takeLast(20)
            recent.forEach { volumeHistoryBuffer.addLast(it.volume) }
            lastSeededClosedCloseTime = recent.last().closeTime
        } else {
            val newClosed = closedCandles.filter { it.closeTime > lastSeededClosedCloseTime }
            for (candle in newClosed) {
                if (volumeHistoryBuffer.size >= 20) {
                    volumeHistoryBuffer.removeFirst()
                }
                volumeHistoryBuffer.addLast(candle.volume)
                lastSeededClosedCloseTime = candle.closeTime
            }
        }
    }

    @Synchronized
    fun getVolumeHistory(): List<Double> = volumeHistoryBuffer.toList()

    fun getLastProcessedTfCloseTime(tf: String): Long =
        windowHistory.getLastProcessedTfCloseTime(tf)

    fun appendTfWindowSnapshot(tf: String, snapshot: OrderFlowSnapshot, dirEff: Double) {
        windowHistory.appendTfWindowSnapshot(tf, snapshot, dirEff)
    }

    fun getTfWindowSnapshots(tf: String): List<OrderFlowSnapshot> =
        windowHistory.getTfWindowSnapshots(tf)

    fun getDirEffHistory(tf: String): List<Double> =
        windowHistory.getDirEffHistory(tf)
}
