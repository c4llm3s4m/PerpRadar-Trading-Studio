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
import com.siam.perpradartradingstudio.data.model.MarketContextSnapshot
import com.siam.perpradartradingstudio.data.model.OrderSide
import com.siam.perpradartradingstudio.data.model.OrderType
import com.siam.perpradartradingstudio.data.model.Pane2Mode
import com.siam.perpradartradingstudio.data.model.Pane3Mode
import com.siam.perpradartradingstudio.data.model.PaperAccountSnapshot
import com.siam.perpradartradingstudio.data.model.PaperPosition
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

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
    val activePositionForSymbol: PaperPosition?
        get() = account.openPositions.firstOrNull { it.symbol == activeSymbol }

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

    private val activeSession = SymbolSession("BTCUSDT")
    private val btcSession = SymbolSession("BTCUSDT")
    private var lastBtcContext: MarketContextSnapshot? = null
    private var lastActiveRow: ScannerRowState? = null
    private var lastMarkEventMs: Long = 0L

    private val harvestDir = File(app.filesDir, "harvest")
    private val exportDir = File(app.filesDir, "exports")
    private val harvester = TelemetryHarvester(harvestDir = harvestDir)

    private val paperEngine = PaperTradingEngine(
        storageFile = File(app.filesDir, "paper_studio_state.json"),
        callbacks = TradeExecutionCallback(
            onPositionOpened = { pos ->
                // Decoupled instantaneous t0 capture straight from in-memory telemetry buffer (Spec §3)
                val instant = latestTelemetryBuffer.readInstant()
                if (instant != null) {
                    harvester.recordTradeEntry(pos, instant)
                }
            },
            onPositionClosed = { closedPos ->
                // Capture second full telemetry snapshot at exit (Spec §7)
                val exitSnap = latestTelemetryBuffer.readInstant()
                if (exitSnap != null) {
                    harvester.recordTradeExit(closedPos, exitSnap)
                }
            }
        )
    )

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    val conflatedTicks: SharedFlow<ConflatedChartTick> = tickConflation.flushedTicks

    private var periodicSyncJob: Job? = null

    init {
        tickConflation.start()
        observeInternalFlows()
        loadSymbolUniverse()
        switchMarket(symbol = "BTCUSDT", timeframe = Timeframe.TF_5M)
        startPeriodicRestSync()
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
    }

    private fun loadSymbolUniverse() {
        viewModelScope.launch {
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
            }
        }
    }

    fun switchMarket(symbol: String, timeframe: Timeframe) {
        val normSym = symbol.trim().uppercase(Locale.US)
        val tfStr = timeframe.apiValue

        _uiState.update {
            it.copy(
                activeSymbol = normSym,
                activeTimeframe = timeframe,
                isLoadingChart = true,
                oiStatus = if (timeframe == Timeframe.TF_1M) OiAvailabilityStatus.CADENCE_MISMATCH else OiAvailabilityStatus.LOADING,
                returnToLatestToken = it.returnToLatestToken + 1,
                crosshairOpenTimeMs = null,
                crosshairPrice = null,
                errorMessage = null,
                priceDecimals = restClient.exchangeInfoCache.priceDecimalsFor(normSym)
            )
        }

        wsManager.start(normSym, tfStr)
        wsManager.updateSubscription(normSym, tfStr)

        viewModelScope.launch {
            syncTelemetryOnce(normSym, timeframe, isInitial = true)
        }
    }

    private fun startPeriodicRestSync() {
        periodicSyncJob?.cancel()
        periodicSyncJob = viewModelScope.launch {
            while (isActive) {
                delay(30_000L)
                val st = _uiState.value
                syncTelemetryOnce(st.activeSymbol, st.activeTimeframe, isInitial = false)
            }
        }
    }

    private suspend fun syncTelemetryOnce(symbol: String, timeframe: Timeframe, isInitial: Boolean) {
        val tfStr = timeframe.apiValue
        runCatching {
            val bundle = restClient.fetchSymbolTelemetry(symbol, tfStr)
            val btcBundle = if (_uiState.value.includeBtcContext && symbol != "BTCUSDT") {
                runCatching { restClient.fetchSymbolTelemetry("BTCUSDT", tfStr, klineLimit = 60, historyLimit = 60) }.getOrNull()
            } else null
            bundle to btcBundle
        }.onSuccess { (bundle, btcBundle) ->
            if (_uiState.value.activeSymbol != symbol || _uiState.value.activeTimeframe != timeframe) return
            val nowMs = System.currentTimeMillis()
            val livePrice = bundle.premiumIndex?.markPriceDouble?.takeIf { it > 0.0 }
                ?: bundle.klines.lastOrNull()?.close
                ?: 0.0
            val optionMeta = _uiState.value.availableSymbols.firstOrNull { it.symbol == symbol }

            synchronized(activeSession) {
                if (activeSession.symbol != symbol || activeSession.activeTimeframe != tfStr) {
                    activeSession.clearForTimeframeSwitch(tfStr)
                }
                activeSession.updateTelemetry(
                    timeframe = tfStr,
                    livePrice = livePrice,
                    quoteVolume24h = optionMeta?.quoteVolume24h ?: activeSession.quoteVolume24h,
                    priceChange24hPct = optionMeta?.change24hPct ?: activeSession.priceChange24hPct,
                    premiumIndex = bundle.premiumIndex,
                    openInterestHist = bundle.openInterestHist,
                    globalLongShort = bundle.globalLongShort,
                    topTraderPosition = bundle.topTraderPosition,
                    klines = bundle.klines,
                    nowMs = nowMs
                )
            }

            OiFlowRegimeEngine.seedAndAppendLiveSnapshot(
                session = activeSession,
                liveOi = bundle.liveOpenInterest?.openInterestDouble,
                nowMs = nowMs
            )

            // Evaluate BTC passive context when enabled
            if (_uiState.value.includeBtcContext) {
                if (symbol == "BTCUSDT") {
                    // Self context populated below
                } else if (btcBundle != null && btcBundle.klines.isNotEmpty()) {
                    val btcPrice = btcBundle.premiumIndex?.markPriceDouble ?: btcBundle.klines.last().close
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

            val row = evaluateSessionRow(activeSession, symbol, tfStr, nowMs)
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
            val chartBundle = withContext(Dispatchers.Default) {
                BarAlignedTelemetrySeriesBuilder.build(
                    candles = activeSession.klines,
                    timeframe = tfStr,
                    openInterestHist = activeSession.openInterestHist,
                    topTraderPosition = activeSession.topTraderPosition,
                    globalLongShort = activeSession.globalLongShort,
                    premiumIndex = activeSession.premiumIndex,
                    latestConfirmedStage = row.confirmedStage,
                    latestIsChoppy = row.isChoppy,
                    settings = settings
                )
            }

            val snapshot = buildSnapshot(row, chartBundle, nowMs)
            latestTelemetryBuffer.publish(snapshot)

            // Feed initial last closed bar into harvester baseline if ready
            val closedIdx = chartBundle.candles.indexOfLast { it.closeTime <= nowMs - 2_000L }
            if (closedIdx >= 0 && isInitial) {
                harvester.onClosedBar(snapshot)
            }

            val prem = bundle.premiumIndex
            val resolvedOiStatus = when {
                timeframe == Timeframe.TF_1M -> OiAvailabilityStatus.CADENCE_MISMATCH
                activeSession.openInterestHist.isEmpty() -> OiAvailabilityStatus.UNAVAILABLE
                activeSession.openInterestHist.size >= 20 -> OiAvailabilityStatus.AVAILABLE
                else -> OiAvailabilityStatus.PARTIAL
            }
            _uiState.update {
                it.copy(
                    isLoadingChart = false,
                    errorMessage = null,
                    livePrice = livePrice,
                    markPrice = prem?.markPriceDouble,
                    indexPrice = prem?.indexPriceDouble,
                    fundingRatePct = prem?.fundingRateDouble?.times(100.0),
                    chartBundle = chartBundle,
                    oiStatus = resolvedOiStatus,
                    latestTelemetry = snapshot,
                    btcContextStage = lastBtcContext?.btcConfirmedStage,
                    btcContextChange24h = lastBtcContext?.btcChange24hPct
                )
            }
        }.onFailure { err ->
            if (isInitial) {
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
                    activeSession.premiumIndex = activeTick.toPremiumIndexResponse()
                    paperEngine.onMarketPriceTick(
                        symbol = activeSym,
                        markPrice = activeTick.markPrice,
                        fundingRate = activeTick.lastFundingRate,
                        nextFundingTimeMs = activeTick.nextFundingTimeMs
                    )
                    _uiState.update {
                        it.copy(
                            markPrice = activeTick.markPrice,
                            indexPrice = activeTick.indexPrice,
                            fundingRatePct = activeTick.fundingRate * 100.0
                        )
                    }
                }
                // Update any other open/pending positions from global mark price stream
                val openSymbols = state.account.openPositions.map { it.symbol }.toSet() +
                    state.account.pendingOrders.map { it.symbol }.toSet()
                for (sym in openSymbols) {
                    if (sym == activeSym) continue
                    val tick = event.ticks.firstOrNull { it.symbol == sym } ?: continue
                    paperEngine.onMarketPriceTick(sym, tick.markPrice, tick.lastFundingRate, tick.nextFundingTimeMs)
                }
            }

            is WsStreamEvent.MiniTickers -> {
                val activeTicker = event.ticks.firstOrNull { it.symbol == activeSym }
                if (activeTicker != null) {
                    activeSession.livePrice = activeTicker.lastPrice
                    activeTicker.change24hPct?.let { activeSession.priceChange24hPct = it }
                    activeSession.quoteVolume24h = activeTicker.quoteVolume24h
                    _uiState.update {
                        it.copy(
                            livePrice = activeTicker.lastPrice,
                            change24hPct = activeTicker.change24hPct ?: it.change24hPct
                        )
                    }
                }
            }

            is WsStreamEvent.Kline -> {
                val tick = event.tick
                if (tick.symbol != activeSym || !tick.interval.equals(state.activeTimeframe.apiValue, ignoreCase = true)) {
                    return
                }
                val barTurned = activeSession.upsertLiveKline(tick.candle, nowMs)
                // Always feed live tick to paper trading SL/TP/liq engine immediately (unthrottled)
                paperEngine.onMarketPriceTick(
                    symbol = activeSym,
                    markPrice = wsManager.getLatestMarkPriceTick(activeSym)?.markPrice ?: tick.candle.close,
                    fundingRate = wsManager.getLatestMarkPriceTick(activeSym)?.lastFundingRate,
                    nextFundingTimeMs = wsManager.getLatestMarkPriceTick(activeSym)?.nextFundingTimeMs
                )
                // Always conflate before pushing into the Compose Canvas chart (Spec §3)
                tickConflation.enqueue(
                    symbol = activeSym,
                    candle = tick.candle,
                    isClosed = tick.isClosed,
                    livePrice = tick.candle.close
                )
                _uiState.update { it.copy(livePrice = tick.candle.close) }

                // Update decoupled in-memory telemetry buffer continuously on closed bar
                if (tick.isClosed || barTurned) {
                    viewModelScope.launch {
                        val row = evaluateSessionRow(activeSession, activeSym, state.activeTimeframe.apiValue, nowMs)
                        lastActiveRow = row
                        val chartBundle = withContext(Dispatchers.Default) {
                            BarAlignedTelemetrySeriesBuilder.build(
                                candles = activeSession.klines,
                                timeframe = state.activeTimeframe.apiValue,
                                openInterestHist = activeSession.openInterestHist,
                                topTraderPosition = activeSession.topTraderPosition,
                                globalLongShort = activeSession.globalLongShort,
                                premiumIndex = activeSession.premiumIndex,
                                latestConfirmedStage = row.confirmedStage,
                                latestIsChoppy = row.isChoppy,
                                settings = _uiState.value.indicatorSettings
                            )
                        }
                        val closedSnap = buildSnapshot(row, chartBundle, nowMs)
                        latestTelemetryBuffer.publish(closedSnap)
                        harvester.onClosedBar(closedSnap)
                        _uiState.update {
                            it.copy(chartBundle = chartBundle, latestTelemetry = closedSnap)
                        }
                    }
                }
            }
        }
    }

    private fun evaluateSessionRow(
        session: SymbolSession,
        symbol: String,
        tfStr: String,
        nowMs: Long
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
        val closedEffort = TelemetryDerivedMetrics.closedEffortRatio(session.klines, nowMs)
        val maxClosedEffort20 = TelemetryDerivedMetrics.maxClosedEffortRatio20(session.klines, nowMs)
        val closedDelta = TelemetryDerivedMetrics.closedDeltaPct(session.klines, nowMs)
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
        row: ScannerRowState,
        bundle: ChartIndicatorBundle,
        nowMs: Long
    ): TelemetrySnapshot {
        val klines = bundle.candles
        val cutoff = nowMs - TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
        val closedCandle = klines.lastOrNull { it.closeTime <= cutoff }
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
            markPrice = markTick?.markPrice ?: activeSession.premiumIndex?.markPriceDouble,
            indexPrice = markTick?.indexPrice ?: activeSession.premiumIndex?.indexPriceDouble,
            lastFundingRate = markTick?.lastFundingRate ?: activeSession.premiumIndex?.fundingRateDouble,
            nextFundingTimeMs = markTick?.nextFundingTimeMs ?: activeSession.premiumIndex?.nextFundingTime,
            hasFundingRate = markTick?.hasFundingRate ?: (activeSession.premiumIndex != null),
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
        viewModelScope.launch { syncTelemetryOnce(st.activeSymbol, st.activeTimeframe, isInitial = false) }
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
        viewModelScope.launch {
            val rebuilt = withContext(Dispatchers.Default) {
                BarAlignedTelemetrySeriesBuilder.build(
                    candles = activeSession.klines,
                    timeframe = st.activeTimeframe.apiValue,
                    openInterestHist = activeSession.openInterestHist,
                    topTraderPosition = activeSession.topTraderPosition,
                    globalLongShort = activeSession.globalLongShort,
                    premiumIndex = activeSession.premiumIndex,
                    latestConfirmedStage = row.confirmedStage,
                    latestIsChoppy = row.isChoppy,
                    settings = settings
                )
            }
            _uiState.update { it.copy(chartBundle = rebuilt) }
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
        val decisionBarCloseMs = latestTelemetryBuffer.readInstant()?.decisionBarCloseTimeMs
            ?: st.chartBundle.candles.dropLast(1).lastOrNull()?.closeTime
            ?: System.currentTimeMillis()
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
                _uiState.update { it.copy(statusMessage = "${side.label} ${result.position.leverage}x opened @ ${"%.4f".format(Locale.US, result.position.entryPrice)}") }
            is OrderActionResult.LimitPlaced ->
                _uiState.update { it.copy(statusMessage = "${side.label} LIMIT placed @ ${"%.4f".format(Locale.US, result.order.limitPrice)}") }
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
                _uiState.update { it.copy(statusMessage = "Export failed: ${err.message}") }
            }
        }
    }

    fun clearStatusMessage() = _uiState.update { it.copy(statusMessage = null) }

    override fun onCleared() {
        periodicSyncJob?.cancel()
        tickConflation.stop()
        wsManager.stop()
        super.onCleared()
    }
}
