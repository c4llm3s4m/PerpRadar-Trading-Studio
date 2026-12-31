package com.siam.perpradartradingstudio.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.siam.perpradartradingstudio.data.engine.BarAlignedTelemetrySeriesBuilder
import com.siam.perpradartradingstudio.data.engine.FlowConsensusEngine
import com.siam.perpradartradingstudio.data.engine.OiDeltaStreakTracker
import com.siam.perpradartradingstudio.data.engine.OiFlowRegimeEngine
import com.siam.perpradartradingstudio.data.engine.OrderFlowWyckoffEngine
import com.siam.perpradartradingstudio.data.engine.ScannerEvaluator
import com.siam.perpradartradingstudio.data.engine.SmpeEngine
import com.siam.perpradartradingstudio.data.engine.StageHysteresisTracker
import com.siam.perpradartradingstudio.data.engine.TelemetryDerivedMetrics
import com.siam.perpradartradingstudio.data.engine.ValtEngine
import com.siam.perpradartradingstudio.data.harvest.ExportBundleResult
import com.siam.perpradartradingstudio.data.harvest.HarvestZipExporter
import com.siam.perpradartradingstudio.data.harvest.TelemetryHarvester
import com.siam.perpradartradingstudio.data.model.ChartIndicatorBundle
import com.siam.perpradartradingstudio.data.model.EntryTag
import com.siam.perpradartradingstudio.data.model.ExitTag
import com.siam.perpradartradingstudio.data.model.HarvestStatusSummary
import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.MarketContextSnapshot
import com.siam.perpradartradingstudio.data.model.OrderSide
import com.siam.perpradartradingstudio.data.model.OrderType
import com.siam.perpradartradingstudio.data.model.Pane2Mode
import com.siam.perpradartradingstudio.data.model.Pane3Mode
import com.siam.perpradartradingstudio.data.model.PaperAccountSnapshot
import com.siam.perpradartradingstudio.data.model.PaperPosition
import com.siam.perpradartradingstudio.data.model.PremiumIndexResponse
import com.siam.perpradartradingstudio.data.model.RegimeShadeMode
import com.siam.perpradartradingstudio.data.model.ScannerRowState
import com.siam.perpradartradingstudio.data.model.SymbolSession
import com.siam.perpradartradingstudio.data.model.TelemetrySnapshot
import com.siam.perpradartradingstudio.data.model.Timeframe
import com.siam.perpradartradingstudio.data.model.TradeHarvestRecord
import com.siam.perpradartradingstudio.data.model.WsConnectionState
import com.siam.perpradartradingstudio.data.network.BinanceFuturesClient
import com.siam.perpradartradingstudio.data.network.BinanceWebSocketManager
import com.siam.perpradartradingstudio.data.network.ConflatedChartTick
import com.siam.perpradartradingstudio.data.network.LatestTelemetryBuffer
import com.siam.perpradartradingstudio.data.network.TickConflationBuffer
import com.siam.perpradartradingstudio.data.network.WsStreamEvent
import com.siam.perpradartradingstudio.data.trading.OrderActionResult
import com.siam.perpradartradingstudio.data.trading.PaperTradingEngine
import com.siam.perpradartradingstudio.data.trading.TradeExecutionCallback
import com.siam.perpradartradingstudio.ui.chart.OiAvailabilityStatus
import com.siam.perpradartradingstudio.ui.chart.formatPriceShort
import com.siam.perpradartradingstudio.ui.chart.toOhlcvCandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class SymbolOption(
    val symbol: String,
    val lastPrice: Double = 0.0,
    val change24hPct: Double = 0.0,
    val quoteVolume24h: Double = 0.0
)

data class StudioUiState(
    val activeSymbol: String = "BTCUSDT",
    val activeTimeframe: Timeframe = Timeframe.TF_5M,
    val availableSymbols: List<SymbolOption> = DEFAULT_SYMBOLS,
    val isLoadingChart: Boolean = true,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val wsState: WsConnectionState = WsConnectionState.IDLE,
    val conflationCadenceMs: Long = TickConflationBuffer.DEFAULT_CADENCE_MS,
    val priceDecimals: Int = 2,
    val livePrice: Double = 0.0,
    val liveChartTick: ConflatedChartTick? = null,
    val markPrice: Double? = null,
    val indexPrice: Double? = null,
    val fundingRatePct: Double? = null,
    val change24hPct: Double = 0.0,
    val chartBundle: ChartIndicatorBundle = ChartIndicatorBundle(),
    val oiStatus: OiAvailabilityStatus = OiAvailabilityStatus.LOADING,
    val returnToLatestToken: Int = 0,
    val crosshairOpenTimeMs: Long? = null,
    val crosshairPrice: Double? = null,
    val latestTelemetry: TelemetrySnapshot? = null,
    val btcContextStage: String? = null,
    val btcContextChange24h: Double? = null,
    val includeBtcContext: Boolean = true,
    val showRavv: Boolean = true,
    val showRavvBarColors: Boolean = true,
    val regimeShadeMode: RegimeShadeMode = RegimeShadeMode.STAGE,
    val pane2Mode: Pane2Mode = Pane2Mode.OI_FLOW,
    val pane3Mode: Pane3Mode = Pane3Mode.SMPE_RATIO,
    val indicatorSettings: IndicatorSettings = IndicatorSettings(),
    val account: PaperAccountSnapshot = PaperAccountSnapshot(),
    val harvestRecords: List<TradeHarvestRecord> = emptyList(),
    val harvestStatus: HarvestStatusSummary = HarvestStatusSummary(),
    val lastExportResult: ExportBundleResult? = null
) {
    val openPositionsForSymbol: List<PaperPosition>
        get() = account.openPositions.filter { it.symbol == activeSymbol }

    val otherSymbolOpenPositions: List<PaperPosition>
        get() = account.openPositions.filter { it.symbol != activeSymbol }

    val activePositionForSymbol: PaperPosition?
        get() = openPositionsForSymbol.firstOrNull()

    companion object {
        val DEFAULT_SYMBOLS = listOf(
            SymbolOption("BTCUSDT"),
            SymbolOption("ETHUSDT"),
            SymbolOption("SOLUSDT"),
            SymbolOption("BNBUSDT"),
            SymbolOption("XRPUSDT"),
            SymbolOption("DOGEUSDT")
        )
    }
}

class TradingStudioViewModel(app: Application) : AndroidViewModel(app) {

    private val restClient = BinanceFuturesClient()
    private val wsManager = BinanceWebSocketManager(viewModelScope)
    private val tickConflation = TickConflationBuffer(viewModelScope, TickConflationBuffer.DEFAULT_CADENCE_MS)
    private val latestTelemetryBuffer = LatestTelemetryBuffer()

    private val hysteresisTracker = StageHysteresisTracker()
    private val oiStreakTracker = OiDeltaStreakTracker()

    private val sessionsBySymbol = ConcurrentHashMap<String, SymbolSession>()
    private val lastEvaluatedClosedOpenTimeMs = ConcurrentHashMap<String, Long>()
    private val btcSession = SymbolSession("BTCUSDT")
    companion object {
        internal const val KLINE_FRESHNESS_WINDOW_MS = 2_500L

        /**
         * Resolves the consistent Last Trade Price after a REST telemetry poll merges with
         * existing session state: prefers Last Trade Price (`klines.lastOrNull()?.close`) over
         * Mark Price, and avoids reverting a fresher WebSocket price received while REST was in flight.
         */
        internal fun resolveRestSyncLivePrice(
            restTrailingClose: Double?,
            restMarkPrice: Double?,
            prevTrailing: KlineCandle?,
            mergedTrailing: KlineCandle?,
            prevSessionLivePrice: Double,
            wsLivePriceArrivedDuringFetch: Boolean
        ): Double {
            val restFallback = restTrailingClose?.takeIf { it > 0.0 }
                ?: restMarkPrice?.takeIf { it > 0.0 }
                ?: 0.0
            val trailingClose = mergedTrailing?.close?.takeIf { it > 0.0 }
            if (mergedTrailing != null && trailingClose != null &&
                (prevTrailing == null || SymbolSession.isCandleFresher(mergedTrailing, prevTrailing))
            ) {
                return trailingClose
            }
            return when {
                wsLivePriceArrivedDuringFetch && prevSessionLivePrice > 0.0 -> prevSessionLivePrice
                trailingClose != null -> trailingClose
                else -> restFallback
            }
        }

        /**
         * Returns true iff [incoming] is valid and does not regress or downgrade [current].
         */
        internal fun shouldAcceptChartTick(
            current: ConflatedChartTick?,
            incoming: ConflatedChartTick
        ): Boolean {
            if (!incoming.candle.toOhlcvCandle(incoming.isClosed).isValid()) return false
            if (current == null) return true
            if (SymbolSession.isCandleFresher(candidate = current.candle, baseline = incoming.candle)) {
                return false
            }
            val isDowngradingClosed = current.candle.openTime == incoming.candle.openTime &&
                current.isClosed && !incoming.isClosed &&
                !SymbolSession.isCandleFresher(candidate = incoming.candle, baseline = current.candle)
            return !isDowngradingClosed
        }

        /**
         * Guards `!miniTicker@arr` `livePrice` updates so they never flash a premature price during
         * chart loading, never diverge from an actively streaming `@kline_*` feed (within
         * [klineFreshnessWindowMs]), and never step backwards in server event time (`E`).
         */
        internal fun shouldApplyMiniTickerPrice(
            isLoadingChart: Boolean,
            tickerEventTimeMs: Long,
            lastLivePriceServerEventMs: Long,
            lastKlineLocalMs: Long,
            nowMs: Long,
            klineFreshnessWindowMs: Long = KLINE_FRESHNESS_WINDOW_MS
        ): Boolean {
            if (isLoadingChart) return false
            if (lastKlineLocalMs > 0L && (nowMs - lastKlineLocalMs) < klineFreshnessWindowMs) {
                return false
            }
            return !(tickerEventTimeMs > 0L && lastLivePriceServerEventMs > 0L &&
                tickerEventTimeMs < lastLivePriceServerEventMs)
        }

        /**
         * Reconciles UI header `livePrice` and `liveChartTick` when a REST/closed-bar `chartBundle`
         * commits, ensuring header and chart pill stay aligned and fresher WS ticks are never
         * overwritten while stale WS ticks are cleared when REST catches up.
         */
        internal fun reconcileRestSyncUiPriceAndTick(
            currentLivePrice: Double,
            currentLiveTick: ConflatedChartTick?,
            restResolvedLivePrice: Double,
            chartBundleTrailing: KlineCandle?,
            symbol: String,
            timeframe: String,
            newerWsPriceArrivedAfterMerge: Boolean
        ): Pair<Double, ConflatedChartTick?> {
            val matchingTick = currentLiveTick?.takeIf { tick ->
                tick.symbol == symbol &&
                    (tick.timeframe.isEmpty() || tick.timeframe.equals(timeframe, ignoreCase = true)) &&
                    tick.candle.toOhlcvCandle(tick.isClosed).isValid()
            }
            if (matchingTick != null && chartBundleTrailing != null) {
                val baseIsFresher = SymbolSession.isCandleFresher(
                    candidate = chartBundleTrailing,
                    baseline = matchingTick.candle
                )
                val liveIsFresher = SymbolSession.isCandleFresher(
                    candidate = matchingTick.candle,
                    baseline = chartBundleTrailing
                )
                if (!baseIsFresher && (liveIsFresher || (matchingTick.candle.openTime == chartBundleTrailing.openTime && matchingTick.isClosed))) {
                    val lockedPrice = matchingTick.livePrice.takeIf { it > 0.0 }
                        ?: matchingTick.candle.close.takeIf { it > 0.0 }
                        ?: restResolvedLivePrice
                    return lockedPrice to matchingTick
                }
                if (baseIsFresher) {
                    val healedPrice = restResolvedLivePrice.takeIf { it > 0.0 } ?: chartBundleTrailing.close
                    return healedPrice to null
                }
                val resolvedPrice = if (newerWsPriceArrivedAfterMerge && currentLivePrice > 0.0) {
                    currentLivePrice
                } else {
                    restResolvedLivePrice
                }
                return resolvedPrice to null
            }
            val resolvedPrice = if (newerWsPriceArrivedAfterMerge && currentLivePrice > 0.0) {
                currentLivePrice
            } else {
                restResolvedLivePrice
            }
            return resolvedPrice to matchingTick
        }
    }

    @Volatile
    private var lastBtcContext: MarketContextSnapshot? = null
    @Volatile
    private var lastActiveRow: ScannerRowState? = null
    @Volatile
    private var lastMarkEventMs: Long = 0L
    @Volatile
    private var lastKlineLocalMs: Long = 0L
    @Volatile
    private var lastLivePriceServerEventMs: Long = 0L
    private val wsLivePriceSeq = AtomicLong(0L)
    private val wsMarkSeq = AtomicLong(0L)
    private val marketSyncGeneration = AtomicLong(0L)

    private fun sessionFor(symbol: String): SymbolSession {
        val norm = symbol.trim().uppercase(Locale.US)
        return sessionsBySymbol.getOrPut(norm) { SymbolSession(norm) }
    }

    private val harvestDir = File(app.filesDir, "harvest")
    private val exportDir = File(app.filesDir, "exports")
    private val harvester = TelemetryHarvester(harvestDir = harvestDir)

    private val paperEngine = PaperTradingEngine(
        storageFile = File(app.filesDir, "paper_studio_state.json"),
        callbacks = TradeExecutionCallback(
            onPositionOpened = { pos ->
                // Decoupled instantaneous t0 capture strictly scoped to pos.symbol (Spec §3)
                val instant = latestTelemetryBuffer.readInstantForSymbol(pos.symbol)
                    ?: buildMinimalSnapshotForPosition(pos)
                harvester.recordTradeEntry(pos, instant)
            },
            onPositionClosed = { closedPos ->
                // Capture second full telemetry snapshot at exit strictly scoped to closedPos.symbol (Spec §7)
                val exitSnap = latestTelemetryBuffer.readInstantForSymbol(closedPos.symbol)
                    ?: buildMinimalSnapshotForPosition(closedPos)
                harvester.recordTradeExit(closedPos, exitSnap)
            }
        )
    )

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private var periodicSyncJob: Job? = null
    private var marketSyncJob: Job? = null
    private var closedBarEvalJob: Job? = null
    private var universeLoadJob: Job? = null

    init {
        tickConflation.start()
        observeInternalFlows()
        loadSymbolUniverse()
        switchMarket(symbol = "BTCUSDT", timeframe = Timeframe.TF_5M)
    }

    private fun observeInternalFlows() {
        viewModelScope.launch {
            wsManager.connectionState.collect { wsState ->
                _uiState.update { it.copy(wsState = wsState) }
            }
        }
        viewModelScope.launch {
            paperEngine.account.collect { acct ->
                _uiState.update { it.copy(account = acct) }
            }
        }
        viewModelScope.launch {
            harvester.tradeRecords.collect { recs ->
                _uiState.update { it.copy(harvestRecords = recs) }
            }
        }
        viewModelScope.launch {
            harvester.status.collect { st ->
                _uiState.update { it.copy(harvestStatus = st) }
            }
        }
        viewModelScope.launch {
            wsManager.events.collect { evt ->
                handleWsEvent(evt)
            }
        }
        viewModelScope.launch {
            tickConflation.flushedTicks.collect { tick ->
                _uiState.update { state ->
                    val tfMatches = tick.timeframe.isEmpty() ||
                        tick.timeframe.equals(state.activeTimeframe.apiValue, ignoreCase = true)
                    if (!state.isLoadingChart && state.activeSymbol == tick.symbol && tfMatches) {
                        val currentTick = state.liveChartTick?.takeIf {
                            it.symbol == state.activeSymbol &&
                                (it.timeframe.isEmpty() || it.timeframe.equals(state.activeTimeframe.apiValue, ignoreCase = true))
                        }
                        val baseTrailing = state.chartBundle.candles.lastOrNull()
                        val baseIsFresher = baseTrailing != null &&
                            SymbolSession.isCandleFresher(candidate = baseTrailing, baseline = tick.candle)
                        if (!baseIsFresher && shouldAcceptChartTick(currentTick, tick)) {
                            state.copy(
                                livePrice = tick.livePrice.takeIf { it > 0.0 } ?: tick.candle.close,
                                liveChartTick = tick
                            )
                        } else {
                            state
                        }
                    } else {
                        state
                    }
                }
            }
        }
    }

    private fun loadSymbolUniverse() {
        if (universeLoadJob?.isActive == true) return
        universeLoadJob = viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val symbols = restClient.getPerpetualUsdtSymbols()
                    val tickers = restClient.fetchTickers24hr().associateBy { it.symbol }
                    symbols.mapNotNull { info ->
                        val t = tickers[info.symbol] ?: return@mapNotNull null
                        SymbolOption(
                            symbol = info.symbol,
                            lastPrice = t.lastPriceDouble,
                            change24hPct = t.priceChangePercentDouble,
                            quoteVolume24h = t.quoteVolumeDouble
                        )
                    }.sortedByDescending { it.quoteVolume24h }
                }
            }.onSuccess { list ->
                if (list.isNotEmpty()) {
                    _uiState.update { state ->
                        val active = list.firstOrNull { it.symbol == state.activeSymbol }
                        state.copy(
                            availableSymbols = list,
                            priceDecimals = restClient.exchangeInfoCache.priceDecimalsFor(state.activeSymbol),
                            change24hPct = active?.change24hPct ?: state.change24hPct
                        )
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
            }
        }
    }

    fun switchMarket(symbol: String, timeframe: Timeframe) {
        val normSym = symbol.trim().uppercase(Locale.US)
        val tfStr = timeframe.apiValue
        val syncGen = marketSyncGeneration.incrementAndGet()

        marketSyncJob?.cancel()
        closedBarEvalJob?.cancel()
        tickConflation.clearPending()
        latestTelemetryBuffer.clearActive()
        lastActiveRow = null
        lastMarkEventMs = 0L
        lastKlineLocalMs = 0L
        lastLivePriceServerEventMs = 0L

        _uiState.update {
            it.copy(
                activeSymbol = normSym,
                activeTimeframe = timeframe,
                isLoadingChart = true,
                livePrice = 0.0,
                liveChartTick = null,
                markPrice = null,
                indexPrice = null,
                fundingRatePct = null,
                change24hPct = it.availableSymbols.firstOrNull { s -> s.symbol == normSym }?.change24hPct ?: 0.0,
                chartBundle = ChartIndicatorBundle(),
                latestTelemetry = null,
                oiStatus = if (timeframe == Timeframe.TF_1M) OiAvailabilityStatus.CADENCE_MISMATCH else OiAvailabilityStatus.LOADING,
                returnToLatestToken = it.returnToLatestToken + 1,
                crosshairOpenTimeMs = null,
                crosshairPrice = null,
                errorMessage = null,
                priceDecimals = restClient.exchangeInfoCache.priceDecimalsFor(normSym)
            )
        }

        wsManager.start(normSym, tfStr)

        marketSyncJob = viewModelScope.launch {
            syncTelemetryOnce(normSym, timeframe, isInitial = true, syncGeneration = syncGen)
        }
        startPeriodicRestSync()
    }

    private fun startPeriodicRestSync() {
        periodicSyncJob?.cancel()
        periodicSyncJob = viewModelScope.launch {
            while (isActive) {
                delay(30_000L)
                if (marketSyncJob?.isActive == true) continue
                val st = _uiState.value
                val syncGen = marketSyncGeneration.get()
                val needsInitial = st.isLoadingChart || st.chartBundle.candles.isEmpty()
                marketSyncJob = launch {
                    syncTelemetryOnce(st.activeSymbol, st.activeTimeframe, isInitial = needsInitial, syncGeneration = syncGen)
                }
            }
        }
    }

    private suspend fun syncTelemetryOnce(
        symbol: String,
        timeframe: Timeframe,
        isInitial: Boolean,
        syncGeneration: Long
    ) {
        val tfStr = timeframe.apiValue
        val session = sessionFor(symbol)
        if (!restClient.exchangeInfoCache.hasCachedRules()) {
            loadSymbolUniverse()
        }
        val wsPriceSeqAtStart = wsLivePriceSeq.get()
        val wsMarkSeqAtStart = wsMarkSeq.get()
        runCatching {
            val bundle = restClient.fetchSymbolTelemetry(symbol, tfStr)
            val btcBundle = if (_uiState.value.includeBtcContext && symbol != "BTCUSDT") {
                try {
                    restClient.fetchSymbolTelemetry("BTCUSDT", tfStr, klineLimit = 60, historyLimit = 60)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
            } else null
            bundle to btcBundle
        }.onSuccess { (bundle, btcBundle) ->
            if (marketSyncGeneration.get() != syncGeneration ||
                _uiState.value.activeSymbol != symbol ||
                _uiState.value.activeTimeframe != timeframe
            ) return
            val nowMs = System.currentTimeMillis()
            val restLivePrice = bundle.klines.lastOrNull()?.close?.takeIf { it > 0.0 }
                ?: bundle.premiumIndex?.markPriceDouble?.takeIf { it > 0.0 }
                ?: 0.0
            val optionMeta = _uiState.value.availableSymbols.firstOrNull { it.symbol == symbol }

            val livePrice: Double
            val effectivePremiumIndex: PremiumIndexResponse?
            var klinesSnapshot: List<KlineCandle>
            val wsPriceSeqAtMerge: Long
            val wsMarkSeqAtMerge: Long
            synchronized(session) {
                if (session.activeTimeframe != tfStr) {
                    session.clearForTimeframeSwitch(tfStr)
                }
                val prevTrailing = session.klines.lastOrNull()
                val prevSessionLivePrice = session.livePrice
                val wsPriceDuringFetch = wsLivePriceSeq.get() > wsPriceSeqAtStart
                val wsMarkDuringFetch = wsMarkSeq.get() > wsMarkSeqAtStart && session.premiumIndex != null
                effectivePremiumIndex = if (wsMarkDuringFetch) session.premiumIndex else bundle.premiumIndex
                session.updateTelemetry(
                    timeframe = tfStr,
                    livePrice = restLivePrice,
                    quoteVolume24h = optionMeta?.quoteVolume24h ?: session.quoteVolume24h,
                    priceChange24hPct = optionMeta?.change24hPct ?: session.priceChange24hPct,
                    premiumIndex = effectivePremiumIndex,
                    openInterestHist = bundle.openInterestHist,
                    globalLongShort = bundle.globalLongShort,
                    topTraderPosition = bundle.topTraderPosition,
                    klines = bundle.klines,
                    nowMs = nowMs
                )
                klinesSnapshot = session.klines
                livePrice = resolveRestSyncLivePrice(
                    restTrailingClose = bundle.klines.lastOrNull()?.close,
                    restMarkPrice = bundle.premiumIndex?.markPriceDouble,
                    prevTrailing = prevTrailing,
                    mergedTrailing = klinesSnapshot.lastOrNull(),
                    prevSessionLivePrice = prevSessionLivePrice,
                    wsLivePriceArrivedDuringFetch = wsPriceDuringFetch
                )
                session.livePrice = livePrice
                wsPriceSeqAtMerge = wsLivePriceSeq.get()
                wsMarkSeqAtMerge = wsMarkSeq.get()
            }

            OiFlowRegimeEngine.seedAndAppendLiveSnapshot(
                session = session,
                liveOi = bundle.liveOpenInterest?.openInterestDouble,
                nowMs = nowMs
            )

            // Evaluate BTC passive context when enabled
            if (_uiState.value.includeBtcContext) {
                if (symbol == "BTCUSDT") {
                    // Self context populated below
                } else if (btcBundle != null && btcBundle.klines.isNotEmpty()) {
                    val btcPrice = btcBundle.klines.lastOrNull()?.close?.takeIf { it > 0.0 }
                        ?: btcBundle.premiumIndex?.markPriceDouble?.takeIf { it > 0.0 }
                        ?: 0.0
                    val btcMeta = _uiState.value.availableSymbols.firstOrNull { it.symbol == "BTCUSDT" }
                    btcSession.updateTelemetry(
                        timeframe = tfStr,
                        livePrice = btcPrice,
                        quoteVolume24h = btcMeta?.quoteVolume24h ?: 0.0,
                        priceChange24hPct = btcMeta?.change24hPct ?: 0.0,
                        premiumIndex = btcBundle.premiumIndex,
                        openInterestHist = btcBundle.openInterestHist,
                        globalLongShort = btcBundle.globalLongShort,
                        topTraderPosition = btcBundle.topTraderPosition,
                        klines = btcBundle.klines,
                        nowMs = nowMs
                    )
                    OiFlowRegimeEngine.seedAndAppendLiveSnapshot(btcSession, btcBundle.liveOpenInterest?.openInterestDouble, nowMs)
                    val btcRow = evaluateSessionRow(btcSession, "BTCUSDT", tfStr, nowMs)
                    lastBtcContext = MarketContextSnapshot(
                        timeframe = tfStr,
                        capturedAtMs = nowMs,
                        btcLivePrice = btcRow.livePrice,
                        btcConfirmedStage = btcRow.confirmedStage,
                        btcFlowRegime = btcRow.card7.activeRegime,
                        btcOiRegime = btcRow.card6.activeRegime,
                        btcChange24hPct = btcRow.priceChange24hPct,
                        btcFundingRatePct = btcRow.card6.fundingRatePct
                    )
                }
            } else {
                lastBtcContext = null
            }

            val closedCandleFromRest = klinesSnapshot.dropLast(1).lastOrNull()
            val row = evaluateSessionRow(session, symbol, tfStr, nowMs, explicitClosedCandle = closedCandleFromRest)
            if (_uiState.value.activeSymbol != symbol || _uiState.value.activeTimeframe != timeframe) return
            lastActiveRow = row
            if (symbol == "BTCUSDT" && _uiState.value.includeBtcContext) {
                lastBtcContext = MarketContextSnapshot(
                    timeframe = tfStr,
                    capturedAtMs = nowMs,
                    btcLivePrice = row.livePrice,
                    btcConfirmedStage = row.confirmedStage,
                    btcFlowRegime = row.card7.activeRegime,
                    btcOiRegime = row.card6.activeRegime,
                    btcChange24hPct = row.priceChange24hPct,
                    btcFundingRatePct = row.card6.fundingRatePct
                )
            }

            val settings = _uiState.value.indicatorSettings
            var chartBundle = withContext(Dispatchers.Default) {
                BarAlignedTelemetrySeriesBuilder.build(
                    candles = klinesSnapshot,
                    timeframe = tfStr,
                    openInterestHist = session.openInterestHist,
                    topTraderPosition = session.topTraderPosition,
                    globalLongShort = session.globalLongShort,
                    premiumIndex = session.premiumIndex,
                    latestConfirmedStage = row.confirmedStage,
                    latestIsChoppy = row.isChoppy,
                    settings = settings
                )
            }
            if (_uiState.value.activeSymbol != symbol || _uiState.value.activeTimeframe != timeframe) return

            // If a WS bar rollover landed while BarAlignedTelemetrySeriesBuilder ran off-thread,
            // rebuild once with the newer session klines so this REST poll never drops the new bar.
            val latestSessionKlines = session.klines
            val snapLastOpen = klinesSnapshot.lastOrNull()?.openTime ?: -1L
            val sessionLastOpen = latestSessionKlines.lastOrNull()?.openTime ?: -1L
            if (sessionLastOpen > snapLastOpen && session.activeTimeframe.equals(tfStr, ignoreCase = true)) {
                klinesSnapshot = latestSessionKlines
                chartBundle = withContext(Dispatchers.Default) {
                    BarAlignedTelemetrySeriesBuilder.build(
                        candles = klinesSnapshot,
                        timeframe = tfStr,
                        openInterestHist = session.openInterestHist,
                        topTraderPosition = session.topTraderPosition,
                        globalLongShort = session.globalLongShort,
                        premiumIndex = session.premiumIndex,
                        latestConfirmedStage = row.confirmedStage,
                        latestIsChoppy = row.isChoppy,
                        settings = _uiState.value.indicatorSettings
                    )
                }
                if (_uiState.value.activeSymbol != symbol || _uiState.value.activeTimeframe != timeframe) return
            }

            val explicitClosed = chartBundle.candles.dropLast(1).lastOrNull()
            val snapshot = buildSnapshot(session, row, chartBundle, nowMs, explicitClosedCandle = explicitClosed)
            latestTelemetryBuffer.publish(snapshot)
            if (wsLivePriceSeq.get() > wsPriceSeqAtMerge || wsMarkSeq.get() > wsMarkSeqAtMerge) {
                refreshActiveTelemetryBufferLive(
                    symbol = symbol,
                    tfStr = tfStr,
                    livePrice = session.livePrice.takeIf { it > 0.0 },
                    nowMs = System.currentTimeMillis()
                )
            }

            if (isInitial) {
                val preCandles = chartBundle.candles.dropLast(1).takeLast(TradeHarvestRecord.DEFAULT_PRE_BARS)
                if (preCandles.isNotEmpty()) {
                    val preSnaps = preCandles.map { c ->
                        buildSnapshot(session, row, chartBundle, nowMs, explicitClosedCandle = c)
                    }
                    harvester.seedPreHistory(symbol, tfStr, preSnaps)
                }
            }

            if (explicitClosed != null) {
                val evalKey = "$symbol|$tfStr"
                val prevEval = lastEvaluatedClosedOpenTimeMs[evalKey] ?: -1L
                if (explicitClosed.openTime > prevEval) {
                    lastEvaluatedClosedOpenTimeMs[evalKey] = explicitClosed.openTime
                }
                // Feed closed bar on both initial and periodic sync (harvester deduplicates by barCloseTimeMs)
                harvester.onClosedBar(snapshot)
            }

            val resolvedOiStatus = when {
                timeframe == Timeframe.TF_1M -> OiAvailabilityStatus.CADENCE_MISMATCH
                session.openInterestHist.isEmpty() -> OiAvailabilityStatus.UNAVAILABLE
                session.openInterestHist.size >= 20 -> OiAvailabilityStatus.AVAILABLE
                else -> OiAvailabilityStatus.PARTIAL
            }
            val finalLivePrice = chartBundle.candles.lastOrNull()?.close?.takeIf {
                sessionLastOpen > snapLastOpen && it > 0.0
            } ?: livePrice
            _uiState.update {
                if (marketSyncGeneration.get() == syncGeneration && it.activeSymbol == symbol && it.activeTimeframe == timeframe) {
                    val curLastOpen = it.chartBundle.candles.lastOrNull()?.openTime ?: -1L
                    val newLastOpen = chartBundle.candles.lastOrNull()?.openTime ?: -1L
                    val keepExistingBundle = curLastOpen > newLastOpen && it.chartBundle.candles.isNotEmpty()
                    val effectiveBundle = if (keepExistingBundle) it.chartBundle else chartBundle
                    val newerWsPriceArrived = wsLivePriceSeq.get() > wsPriceSeqAtMerge && it.livePrice > 0.0
                    val newerWsMarkArrived = wsMarkSeq.get() > wsMarkSeqAtMerge && it.markPrice != null && it.markPrice > 0.0
                    val (reconciledPrice, reconciledTick) = reconcileRestSyncUiPriceAndTick(
                        currentLivePrice = it.livePrice,
                        currentLiveTick = it.liveChartTick,
                        restResolvedLivePrice = finalLivePrice,
                        chartBundleTrailing = effectiveBundle.candles.lastOrNull(),
                        symbol = symbol,
                        timeframe = tfStr,
                        newerWsPriceArrivedAfterMerge = newerWsPriceArrived
                    )
                    it.copy(
                        isLoadingChart = false,
                        errorMessage = null,
                        livePrice = reconciledPrice,
                        liveChartTick = reconciledTick,
                        markPrice = if (newerWsMarkArrived) it.markPrice else effectivePremiumIndex?.markPriceDouble,
                        indexPrice = if (newerWsMarkArrived) it.indexPrice else effectivePremiumIndex?.indexPriceDouble,
                        fundingRatePct = if (newerWsMarkArrived) it.fundingRatePct else effectivePremiumIndex?.fundingRateDouble?.times(100.0),
                        chartBundle = effectiveBundle,
                        oiStatus = resolvedOiStatus,
                        latestTelemetry = if (keepExistingBundle) it.latestTelemetry else snapshot,
                        btcContextStage = lastBtcContext?.btcConfirmedStage,
                        btcContextChange24h = lastBtcContext?.btcChange24hPct
                    )
                } else it
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            val current = _uiState.value
            if (marketSyncGeneration.get() == syncGeneration &&
                (isInitial || current.isLoadingChart) &&
                current.activeSymbol == symbol &&
                current.activeTimeframe == timeframe
            ) {
                _uiState.update {
                    it.copy(
                        isLoadingChart = false,
                        errorMessage = err.message ?: "Failed to load Binance USD-M telemetry"
                    )
                }
            }
        }
    }

    private fun handleWsEvent(event: WsStreamEvent) {
        val state = _uiState.value
        val activeSym = state.activeSymbol
        val nowMs = System.currentTimeMillis()

        when (event) {
            is WsStreamEvent.MarkPrices -> {
                val activeTick = event.ticks.firstOrNull { it.symbol == activeSym }
                if (activeTick != null) {
                    lastMarkEventMs = nowMs
                    wsMarkSeq.incrementAndGet()
                    sessionFor(activeSym).premiumIndex = activeTick.toPremiumIndexResponse()
                    refreshActiveTelemetryBufferLive(activeSym, state.activeTimeframe.apiValue, nowMs = nowMs)
                    paperEngine.onMarketPriceTick(
                        symbol = activeSym,
                        markPrice = activeTick.markPrice,
                        fundingRate = activeTick.lastFundingRate,
                        nextFundingTimeMs = activeTick.nextFundingTimeMs,
                        latestClosedBarCloseTimeMs = latestTelemetryBuffer.readInstantForSymbol(activeSym)?.decisionBarCloseTimeMs
                    )
                    _uiState.update {
                        if (it.activeSymbol == activeSym) {
                            it.copy(
                                markPrice = activeTick.markPrice,
                                indexPrice = activeTick.indexPrice,
                                fundingRatePct = activeTick.fundingRate * 100.0
                            )
                        } else it
                    }
                }
                // Update any other open/pending positions from global mark price stream
                val openSymbols = state.account.openPositions.map { it.symbol }.toSet() +
                    state.account.pendingOrders.map { it.symbol }.toSet()
                for (sym in openSymbols) {
                    if (sym == activeSym) continue
                    val tick = event.ticks.firstOrNull { it.symbol == sym } ?: continue
                    paperEngine.onMarketPriceTick(
                        symbol = sym,
                        markPrice = tick.markPrice,
                        fundingRate = tick.lastFundingRate,
                        nextFundingTimeMs = tick.nextFundingTimeMs,
                        latestClosedBarCloseTimeMs = latestTelemetryBuffer.readInstantForSymbol(sym)?.decisionBarCloseTimeMs
                    )
                }
            }

            is WsStreamEvent.MiniTickers -> {
                val activeTicker = event.ticks.firstOrNull { it.symbol == activeSym }
                if (activeTicker != null) {
                    val session = sessionFor(activeSym)
                    activeTicker.change24hPct?.let { session.priceChange24hPct = it }
                    session.quoteVolume24h = activeTicker.quoteVolume24h
                    val applyFallbackPrice = shouldApplyMiniTickerPrice(
                        isLoadingChart = state.isLoadingChart,
                        tickerEventTimeMs = activeTicker.eventTimeMs,
                        lastLivePriceServerEventMs = lastLivePriceServerEventMs,
                        lastKlineLocalMs = lastKlineLocalMs,
                        nowMs = nowMs
                    )
                    if (applyFallbackPrice) {
                        session.livePrice = activeTicker.lastPrice
                        wsLivePriceSeq.incrementAndGet()
                        if (activeTicker.eventTimeMs > 0L) {
                            lastLivePriceServerEventMs = activeTicker.eventTimeMs
                        }
                    }
                    refreshActiveTelemetryBufferLive(
                        symbol = activeSym,
                        tfStr = state.activeTimeframe.apiValue,
                        livePrice = if (applyFallbackPrice) activeTicker.lastPrice else null,
                        nowMs = nowMs
                    )
                    _uiState.update {
                        if (it.activeSymbol == activeSym) {
                            it.copy(
                                livePrice = if (applyFallbackPrice) activeTicker.lastPrice else it.livePrice,
                                change24hPct = activeTicker.change24hPct ?: it.change24hPct
                            )
                        } else it
                    }
                }
            }

            is WsStreamEvent.Kline -> {
                val tick = event.tick
                if (tick.symbol != activeSym || !tick.interval.equals(state.activeTimeframe.apiValue, ignoreCase = true)) {
                    return
                }
                val session = sessionFor(activeSym)
                if (state.isLoadingChart ||
                    state.chartBundle.candles.isEmpty() ||
                    session.klines.isEmpty() ||
                    !session.activeTimeframe.equals(state.activeTimeframe.apiValue, ignoreCase = true)
                ) {
                    return
                }
                val upsertResult = session.upsertLiveKlineWithResult(tick.candle, nowMs)
                if (upsertResult == SymbolSession.LiveKlineUpsertResult.IGNORED_STALE) {
                    return
                }
                val barTurned = upsertResult == SymbolSession.LiveKlineUpsertResult.BAR_TURNED
                lastKlineLocalMs = nowMs
                wsLivePriceSeq.incrementAndGet()
                if (tick.eventTimeMs > lastLivePriceServerEventMs) {
                    lastLivePriceServerEventMs = tick.eventTimeMs
                }
                // Always feed live tick to paper trading SL/TP/liq engine immediately (unthrottled)
                paperEngine.onMarketPriceTick(
                    symbol = activeSym,
                    markPrice = wsManager.getLatestMarkPriceTick(activeSym)?.markPrice ?: tick.candle.close,
                    fundingRate = wsManager.getLatestMarkPriceTick(activeSym)?.lastFundingRate,
                    nextFundingTimeMs = wsManager.getLatestMarkPriceTick(activeSym)?.nextFundingTimeMs,
                    latestClosedBarCloseTimeMs = latestTelemetryBuffer.readInstantForSymbol(activeSym)?.decisionBarCloseTimeMs
                )
                // Always conflate before pushing into the Compose Canvas chart & header atomically (Spec §3)
                tickConflation.enqueue(
                    symbol = activeSym,
                    candle = tick.candle,
                    isClosed = tick.isClosed,
                    livePrice = tick.candle.close,
                    timeframe = state.activeTimeframe.apiValue
                )
                refreshActiveTelemetryBufferLive(
                    symbol = activeSym,
                    tfStr = state.activeTimeframe.apiValue,
                    livePrice = tick.candle.close,
                    nowMs = nowMs
                )

                // Update decoupled in-memory telemetry buffer once per unique closed bar
                val closedCandleToEval = when {
                    tick.isClosed -> tick.candle
                    barTurned -> session.klines.dropLast(1).lastOrNull()
                    else -> null
                }
                val tfAtLaunch = state.activeTimeframe
                val tfStr = tfAtLaunch.apiValue
                val evalKey = "$activeSym|$tfStr"
                val prevEval = lastEvaluatedClosedOpenTimeMs[evalKey] ?: -1L
                if (closedCandleToEval != null && closedCandleToEval.openTime > prevEval) {
                    lastEvaluatedClosedOpenTimeMs[evalKey] = closedCandleToEval.openTime
                    closedBarEvalJob?.cancel()
                    closedBarEvalJob = viewModelScope.launch {
                        val row = evaluateSessionRow(session, activeSym, tfStr, nowMs, explicitClosedCandle = closedCandleToEval)
                        if (_uiState.value.activeSymbol != activeSym || _uiState.value.activeTimeframe != tfAtLaunch) return@launch
                        lastActiveRow = row
                        val chartBundle = withContext(Dispatchers.Default) {
                            BarAlignedTelemetrySeriesBuilder.build(
                                candles = session.klines,
                                timeframe = tfStr,
                                openInterestHist = session.openInterestHist,
                                topTraderPosition = session.topTraderPosition,
                                globalLongShort = session.globalLongShort,
                                premiumIndex = session.premiumIndex,
                                latestConfirmedStage = row.confirmedStage,
                                latestIsChoppy = row.isChoppy,
                                settings = _uiState.value.indicatorSettings
                            )
                        }
                        if (_uiState.value.activeSymbol != activeSym || _uiState.value.activeTimeframe != tfAtLaunch) return@launch
                        val closedSnap = buildSnapshot(session, row, chartBundle, nowMs, explicitClosedCandle = closedCandleToEval)
                        latestTelemetryBuffer.publish(closedSnap)
                        harvester.onClosedBar(closedSnap)
                        _uiState.update {
                            if (it.activeSymbol == activeSym && it.activeTimeframe == tfAtLaunch) {
                                val curLastOpen = it.chartBundle.candles.lastOrNull()?.openTime ?: -1L
                                val newLastOpen = chartBundle.candles.lastOrNull()?.openTime ?: -1L
                                if (curLastOpen > newLastOpen && it.chartBundle.candles.isNotEmpty()) {
                                    it
                                } else {
                                    val (reconciledPrice, reconciledTick) = reconcileRestSyncUiPriceAndTick(
                                        currentLivePrice = it.livePrice,
                                        currentLiveTick = it.liveChartTick,
                                        restResolvedLivePrice = chartBundle.candles.lastOrNull()?.close ?: it.livePrice,
                                        chartBundleTrailing = chartBundle.candles.lastOrNull(),
                                        symbol = activeSym,
                                        timeframe = tfStr,
                                        newerWsPriceArrivedAfterMerge = true
                                    )
                                    it.copy(
                                        livePrice = reconciledPrice,
                                        liveChartTick = reconciledTick,
                                        chartBundle = chartBundle,
                                        latestTelemetry = closedSnap
                                    )
                                }
                            } else it
                        }
                    }
                }
            }
        }
    }

    private fun refreshActiveTelemetryBufferLive(
        symbol: String,
        tfStr: String,
        livePrice: Double? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (_uiState.value.activeSymbol != symbol) return
        val base = latestTelemetryBuffer.readInstantForSymbol(symbol) ?: return
        val session = sessionFor(symbol)
        val markTick = wsManager.getLatestMarkPriceTick(symbol)
        val wsAge = if (lastMarkEventMs > 0L) (nowMs - lastMarkEventMs).coerceAtLeast(0L) else base.wsTickAgeMs
        val latestBar = session.klines.lastOrNull()
        val elapsed = TelemetryDerivedMetrics.barElapsedRatio(
            openTimeMs = latestBar?.openTime,
            closeTimeMs = latestBar?.closeTime,
            capturedAtMs = nowMs,
            fallbackTfDurationMs = Timeframe.durationMsFor(tfStr)
        )
        val updatedRow = base.row.copy(
            livePrice = livePrice?.takeIf { it > 0.0 } ?: base.row.livePrice,
            priceChange24hPct = session.priceChange24hPct,
            quoteVolume24h = session.quoteVolume24h,
            barElapsedRatio = elapsed ?: base.row.barElapsedRatio,
            symbolCapturedAtMs = nowMs
        )
        val updated = base.copy(
            capturedAtMs = nowMs,
            hasWsTick = markTick != null || base.hasWsTick,
            wsTickAgeMs = wsAge,
            markPrice = markTick?.markPrice ?: session.premiumIndex?.markPriceDouble ?: base.markPrice,
            indexPrice = markTick?.indexPrice ?: session.premiumIndex?.indexPriceDouble ?: base.indexPrice,
            lastFundingRate = markTick?.lastFundingRate ?: session.premiumIndex?.fundingRateDouble ?: base.lastFundingRate,
            nextFundingTimeMs = markTick?.nextFundingTimeMs ?: session.premiumIndex?.nextFundingTime ?: base.nextFundingTimeMs,
            hasFundingRate = markTick?.hasFundingRate ?: (session.premiumIndex != null || base.hasFundingRate),
            row = updatedRow
        )
        latestTelemetryBuffer.publish(updated)
    }

    private fun buildMinimalSnapshotForPosition(pos: PaperPosition): TelemetrySnapshot {
        val nowMs = System.currentTimeMillis()
        val markTick = wsManager.getLatestMarkPriceTick(pos.symbol)
        val session = sessionFor(pos.symbol)
        val price = markTick?.markPrice ?: pos.currentPrice.takeIf { it > 0.0 } ?: pos.entryPrice
        val fallbackCandle = session.klines.lastOrNull { it.closeTime <= pos.decisionBarCloseTimeMs + 1_000L }
            ?: session.klines.lastOrNull()
            ?: KlineCandle(
                openTime = (pos.decisionBarCloseTimeMs - Timeframe.durationMsFor(pos.timeframe) + 1L).coerceAtLeast(0L),
                open = price,
                high = price,
                low = price,
                close = price,
                volume = 0.0,
                closeTime = pos.decisionBarCloseTimeMs,
                quoteVolume = 0.0,
                trades = 0L,
                takerBuyBaseVolume = 0.0,
                takerBuyQuoteVolume = 0.0
            )
        val row = ScannerRowState(
            symbol = pos.symbol,
            timeframe = pos.timeframe,
            livePrice = price,
            activeCandleOpen = fallbackCandle.open,
            priceChange24hPct = session.priceChange24hPct,
            quoteVolume24h = session.quoteVolume24h,
            isPinned = false,
            symbolCapturedAtMs = nowMs
        )
        return TelemetrySnapshot(
            capturedAtMs = nowMs,
            decisionBarCloseTimeMs = pos.decisionBarCloseTimeMs,
            futuresDataPeriodUsed = BinanceFuturesClient.futuresDataPeriodFor(pos.timeframe),
            closedCandle = fallbackCandle,
            latestClosedIsLastCandle = false,
            hasWsTick = markTick != null,
            wsTickAgeMs = markTick?.let { (nowMs - it.eventTimeMs).coerceAtLeast(0L) },
            markPrice = markTick?.markPrice ?: price,
            indexPrice = markTick?.indexPrice,
            lastFundingRate = markTick?.lastFundingRate,
            nextFundingTimeMs = markTick?.nextFundingTimeMs,
            hasFundingRate = markTick?.hasFundingRate == true,
            row = row,
            marketContext = lastBtcContext
        )
    }

    private fun evaluateSessionRow(
        session: SymbolSession,
        symbol: String,
        tfStr: String,
        nowMs: Long,
        explicitClosedCandle: KlineCandle? = null
    ): ScannerRowState {
        val smpe = SmpeEngine.evaluate(session, nowMs)
        val ofState = OrderFlowWyckoffEngine.evaluate(session, tfStr)
        val oiState = OiFlowRegimeEngine.evaluate(session, tfStr, smpe, ofState, nowMs)
        val consensus = FlowConsensusEngine.evaluate(session, smpe, oiState, ofState, tfStr)
        val valt = ValtEngine.evaluate(session, tfStr)
        val (baseRow, _) = ScannerEvaluator.buildRowState(
            symbol = symbol,
            timeframe = tfStr,
            livePrice = session.livePrice.takeIf { it > 0.0 } ?: session.klines.lastOrNull()?.close ?: 0.0,
            activeCandleOpen = session.activeCandleOpen,
            priceChange24hPct = session.priceChange24hPct,
            quoteVolume24h = session.quoteVolume24h,
            isPinned = false,
            card3 = smpe,
            card6 = oiState,
            card7 = ofState,
            card8 = consensus,
            valtState = valt,
            recentKlines = session.klines,
            hysteresisTracker = hysteresisTracker,
            nowMs = nowMs
        )

        val latestBar = session.klines.lastOrNull()
        val elapsed = TelemetryDerivedMetrics.barElapsedRatio(
            openTimeMs = latestBar?.openTime,
            closeTimeMs = latestBar?.closeTime,
            capturedAtMs = nowMs,
            fallbackTfDurationMs = Timeframe.durationMsFor(tfStr)
        )
        val closedEffort = if (explicitClosedCandle != null) {
            val closedIdx = session.klines.indexOfFirst { it.openTime == explicitClosedCandle.openTime }
            val prior = if (closedIdx >= 20) session.klines.subList(closedIdx - 20, closedIdx) else emptyList()
            if (prior.isNotEmpty()) {
                val avgVol = prior.map { it.volume }.average()
                if (avgVol > 0.0) explicitClosedCandle.volume / avgVol else null
            } else TelemetryDerivedMetrics.closedEffortRatio(session.klines, nowMs)
        } else {
            TelemetryDerivedMetrics.closedEffortRatio(session.klines, nowMs)
        }
        val maxClosedEffort20 = TelemetryDerivedMetrics.maxClosedEffortRatio20(session.klines, nowMs)
        val closedDelta = explicitClosedCandle?.let {
            TelemetryDerivedMetrics.boundedNetDeltaPct(it.takerBuyBaseVolume, it.takerSellBaseVolume)
        } ?: TelemetryDerivedMetrics.closedDeltaPct(session.klines, nowMs)
        val effortPace = TelemetryDerivedMetrics.effortPace(ofState.debugState.effortRatio, elapsed)
        val streak = oiStreakTracker.updateAndGet(symbol, tfStr, oiState.oiDeltaPercent)

        return baseRow.copy(
            barElapsedRatio = elapsed,
            effortPace = effortPace,
            closedEffortRatio = closedEffort,
            maxClosedEffortRatio20 = maxClosedEffort20,
            closedDeltaPct = closedDelta,
            oiDeltaStreakScans = streak,
            symbolCapturedAtMs = nowMs
        )
    }

    private fun buildSnapshot(
        session: SymbolSession,
        row: ScannerRowState,
        bundle: ChartIndicatorBundle,
        nowMs: Long,
        explicitClosedCandle: KlineCandle? = null
    ): TelemetrySnapshot {
        val klines = bundle.candles
        val closedCandle = explicitClosedCandle
            ?: klines.dropLast(1).lastOrNull()
            ?: klines.last()
        val latestClosedIsLast = closedCandle.openTime == klines.lastOrNull()?.openTime
        val markTick = wsManager.getLatestMarkPriceTick(row.symbol)
        val wsAge = if (lastMarkEventMs > 0L) (nowMs - lastMarkEventMs).coerceAtLeast(0L) else null

        val ravvClosed = bundle.ravv.lastOrNull { it.openTimeMs == closedCandle.openTime } ?: bundle.ravv.lastOrNull()
        val rawClosed = bundle.rawIntensity.lastOrNull { it.openTimeMs == closedCandle.openTime } ?: bundle.rawIntensity.lastOrNull()
        val tsiClosed = bundle.tsi.lastOrNull { it.openTimeMs == closedCandle.openTime } ?: bundle.tsi.lastOrNull()

        return TelemetrySnapshot(
            capturedAtMs = nowMs,
            decisionBarCloseTimeMs = closedCandle.closeTime,
            futuresDataPeriodUsed = BinanceFuturesClient.futuresDataPeriodFor(row.timeframe),
            closedCandle = closedCandle,
            latestClosedIsLastCandle = latestClosedIsLast,
            hasWsTick = markTick != null,
            wsTickAgeMs = wsAge,
            markPrice = markTick?.markPrice ?: session.premiumIndex?.markPriceDouble,
            indexPrice = markTick?.indexPrice ?: session.premiumIndex?.indexPriceDouble,
            lastFundingRate = markTick?.lastFundingRate ?: session.premiumIndex?.fundingRateDouble,
            nextFundingTimeMs = markTick?.nextFundingTimeMs ?: session.premiumIndex?.nextFundingTime,
            hasFundingRate = markTick?.hasFundingRate ?: (session.premiumIndex != null),
            row = row,
            marketContext = lastBtcContext,
            ravv = ravvClosed,
            rawIntensity = rawClosed,
            tsi = tsiClosed
        )
    }

    // --- User Controls ---

    fun setPane2Mode(mode: Pane2Mode) = _uiState.update { it.copy(pane2Mode = mode) }
    fun setPane3Mode(mode: Pane3Mode) = _uiState.update { it.copy(pane3Mode = mode) }
    fun setRegimeShadeMode(mode: RegimeShadeMode) = _uiState.update { it.copy(regimeShadeMode = mode) }
    fun requestReturnToLatest() = _uiState.update { it.copy(returnToLatestToken = it.returnToLatestToken + 1) }
    fun updateCrosshair(openTimeMs: Long?, price: Double?) = _uiState.update {
        it.copy(crosshairOpenTimeMs = openTimeMs, crosshairPrice = price)
    }
    fun toggleRavv() = _uiState.update { it.copy(showRavv = !it.showRavv) }
    fun toggleRavvBarColors() = _uiState.update { it.copy(showRavvBarColors = !it.showRavvBarColors) }
    fun toggleBtcContext() {
        _uiState.update { it.copy(includeBtcContext = !it.includeBtcContext) }
        val st = _uiState.value
        val syncGen = marketSyncGeneration.get()
        viewModelScope.launch { syncTelemetryOnce(st.activeSymbol, st.activeTimeframe, isInitial = false, syncGeneration = syncGen) }
    }

    fun setConflationCadenceMs(cadenceMs: Long) {
        val clamped = cadenceMs.coerceIn(TickConflationBuffer.MIN_CADENCE_MS, TickConflationBuffer.MAX_CADENCE_MS)
        tickConflation.setCadenceMs(clamped)
        _uiState.update { it.copy(conflationCadenceMs = clamped) }
    }

    fun updateIndicatorSettings(settings: IndicatorSettings) {
        _uiState.update { it.copy(indicatorSettings = settings) }
        val st = _uiState.value
        val row = lastActiveRow ?: return
        val session = sessionFor(st.activeSymbol)
        viewModelScope.launch {
            val rebuilt = withContext(Dispatchers.Default) {
                BarAlignedTelemetrySeriesBuilder.build(
                    candles = session.klines,
                    timeframe = st.activeTimeframe.apiValue,
                    openInterestHist = session.openInterestHist,
                    topTraderPosition = session.topTraderPosition,
                    globalLongShort = session.globalLongShort,
                    premiumIndex = session.premiumIndex,
                    latestConfirmedStage = row.confirmedStage,
                    latestIsChoppy = row.isChoppy,
                    settings = settings
                )
            }
            if (_uiState.value.activeSymbol == st.activeSymbol && _uiState.value.activeTimeframe == st.activeTimeframe) {
                _uiState.update { it.copy(chartBundle = rebuilt) }
            }
        }
    }

    fun executeOrder(
        side: OrderSide,
        orderType: OrderType,
        leverage: Int,
        marginUsd: Double,
        limitPrice: Double?,
        stopLossPrice: Double?,
        takeProfitPrice: Double?,
        entryTag: EntryTag,
        note: String
    ): OrderActionResult {
        val st = _uiState.value
        val marketPrice = st.markPrice?.takeIf { it > 0.0 } ?: st.livePrice
        val symSnapshot = latestTelemetryBuffer.readInstantForSymbol(st.activeSymbol)
        if (st.isLoadingChart || marketPrice <= 0.0 || symSnapshot == null) {
            val reason = "Waiting for ${st.activeSymbol} market data…"
            _uiState.update { it.copy(statusMessage = "Rejected: $reason") }
            return OrderActionResult.Rejected(reason)
        }
        val decisionBarCloseMs = symSnapshot.decisionBarCloseTimeMs
        val result = paperEngine.placeOrder(
            symbol = st.activeSymbol,
            timeframe = st.activeTimeframe.apiValue,
            side = side,
            orderType = orderType,
            leverage = leverage,
            marginUsd = marginUsd,
            marketPrice = marketPrice,
            limitPrice = limitPrice,
            stopLossPrice = stopLossPrice,
            takeProfitPrice = takeProfitPrice,
            entryTag = entryTag,
            note = note,
            decisionBarCloseTimeMs = decisionBarCloseMs,
            nextFundingTimeMs = wsManager.getLatestMarkPriceTick(st.activeSymbol)?.nextFundingTimeMs
        )
        when (result) {
            is OrderActionResult.Opened ->
                _uiState.update { it.copy(statusMessage = "${side.label} ${result.position.leverage}x opened @ ${formatPriceShort(result.position.entryPrice, st.priceDecimals)}") }
            is OrderActionResult.LimitPlaced ->
                _uiState.update { it.copy(statusMessage = "${side.label} LIMIT placed @ ${formatPriceShort(result.order.limitPrice, st.priceDecimals)}") }
            is OrderActionResult.Rejected ->
                _uiState.update { it.copy(statusMessage = "Rejected: ${result.reason}") }
        }
        return result
    }

    fun cancelLimitOrder(orderId: String) {
        paperEngine.cancelLimitOrder(orderId)
    }

    fun updateSlTp(positionId: String, newSl: Double?, newTp: Double?) {
        paperEngine.updateSlTp(positionId, newSl, newTp)
    }

    fun closePosition(positionId: String, exitTag: ExitTag, fraction: Double = 1.0) {
        val pos = _uiState.value.account.openPositions.firstOrNull { it.id == positionId } ?: return
        val exitPrice = wsManager.getLatestMarkPriceTick(pos.symbol)?.markPrice
            ?: pos.currentPrice.takeIf { it > 0.0 }
            ?: _uiState.value.livePrice
        paperEngine.closePosition(positionId, exitPrice, exitTag, fraction)
        val pctLabel = if (fraction >= 0.999) "100%" else "${(fraction * 100).toInt()}%"
        _uiState.update { it.copy(statusMessage = "Closed $pctLabel of ${pos.symbol} (${exitTag.label})") }
    }

    fun resetPaperAccount() {
        paperEngine.resetAccount()
        _uiState.update { it.copy(statusMessage = "Paper account reset to $10,000.00") }
    }

    fun exportMlZip(onReady: (ExportBundleResult) -> Unit) {
        val tf = _uiState.value.activeTimeframe.apiValue
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    HarvestZipExporter.exportToZip(harvester, exportDir, activeTimeframe = tf)
                }
            }.onSuccess { result ->
                _uiState.update {
                    it.copy(
                        lastExportResult = result,
                        statusMessage = "Exported ${result.zipFile.name} (${result.manifest.baselineRowCount} baseline, ${result.manifest.tradeCount} trades)"
                    )
                }
                onReady(result)
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update { it.copy(statusMessage = "Export failed: ${err.message}") }
            }
        }
    }

    fun clearStatusMessage() = _uiState.update { it.copy(statusMessage = null) }

    override fun onCleared() {
        periodicSyncJob?.cancel()
        marketSyncJob?.cancel()
        closedBarEvalJob?.cancel()
        universeLoadJob?.cancel()
        tickConflation.stop()
        wsManager.stop()
        super.onCleared()
    }
}
