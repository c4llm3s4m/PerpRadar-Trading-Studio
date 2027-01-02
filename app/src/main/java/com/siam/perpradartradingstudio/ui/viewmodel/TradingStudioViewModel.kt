package com.siam.perpradartradingstudio.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.siam.perpradartradingstudio.data.engine.BarAlignedTelemetrySeriesBuilder
import com.siam.perpradartradingstudio.data.engine.FlowConsensusEngine
import com.siam.perpradartradingstudio.data.engine.OiDeltaStreakTracker
import com.siam.perpradartradingstudio.data.engine.OiFlowRegimeEngine
import com.siam.perpradartradingstudio.data.engine.OrderFlowWyckoffEngine
import com.siam.perpradartradingstudio.data.engine.RavvEngine
import com.siam.perpradartradingstudio.data.engine.RawIntensityEngine
import com.siam.perpradartradingstudio.data.engine.ScannerEvaluator
import com.siam.perpradartradingstudio.data.engine.SmpeEngine
import com.siam.perpradartradingstudio.data.engine.StageHysteresisTracker
import com.siam.perpradartradingstudio.data.engine.TelemetryDerivedMetrics
import com.siam.perpradartradingstudio.data.engine.TsiEngine
import com.siam.perpradartradingstudio.data.engine.ValtEngine
import com.siam.perpradartradingstudio.data.harvest.ExportBundleResult
import com.siam.perpradartradingstudio.data.harvest.HarvestZipExporter
import com.siam.perpradartradingstudio.data.harvest.TelemetryHarvester
import com.siam.perpradartradingstudio.data.model.ChartAxisTimezone
import com.siam.perpradartradingstudio.data.model.ChartIndicatorBundle
import com.siam.perpradartradingstudio.data.model.ChartPaneSettings
import com.siam.perpradartradingstudio.data.model.EntryTag
import com.siam.perpradartradingstudio.data.model.ExitTag
import com.siam.perpradartradingstudio.data.model.HarvestStatusSummary
import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.IndicatorSettingsTab
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.MarketContextSnapshot
import com.siam.perpradartradingstudio.data.model.OpenInterestHistResponse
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
import com.siam.perpradartradingstudio.data.settings.IndicatorSettingsStore
import com.siam.perpradartradingstudio.data.trading.OrderActionResult
import com.siam.perpradartradingstudio.data.trading.PaperTradingEngine
import com.siam.perpradartradingstudio.data.trading.TradeExecutionCallback
import com.siam.perpradartradingstudio.ui.chart.ChartMeasureRange
import com.siam.perpradartradingstudio.ui.chart.CrosshairPane
import com.siam.perpradartradingstudio.ui.chart.OiAvailabilityStatus
import com.siam.perpradartradingstudio.ui.chart.formatPriceShort
import com.siam.perpradartradingstudio.ui.chart.toOhlcvCandle
import kotlin.math.floor
import kotlin.math.min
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
    val clearAnnotationsToken: Int = 0,
    val crosshairOpenTimeMs: Long? = null,
    val crosshairPrice: Double? = null,
    val crosshairPane: CrosshairPane = CrosshairPane.MAIN,
    val crosshairSubPaneValue: Double? = null,
    val measureModeEnabled: Boolean = false,
    val measureRange: ChartMeasureRange? = null,
    val latestTelemetry: TelemetrySnapshot? = null,
    val btcContextStage: String? = null,
    val btcContextChange24h: Double? = null,
    val indicatorSettings: IndicatorSettings = IndicatorSettings(),
    val chartPaneSettings: ChartPaneSettings = ChartPaneSettings(),
    val account: PaperAccountSnapshot = PaperAccountSnapshot(),
    val harvestRecords: List<TradeHarvestRecord> = emptyList(),
    val harvestStatus: HarvestStatusSummary = HarvestStatusSummary(),
    val lastExportResult: ExportBundleResult? = null
) {
    val conflationCadenceMs: Long get() = chartPaneSettings.conflationCadenceMs
    val crosshairLockEnabled: Boolean get() = chartPaneSettings.crosshairLockEnabled
    val crosshairMagnetEnabled: Boolean get() = chartPaneSettings.crosshairMagnetEnabled
    val includeBtcContext: Boolean get() = chartPaneSettings.includeBtcContext
    val showRavv: Boolean get() = indicatorSettings.ravvEnabled
    val showRavvBarColors: Boolean get() = indicatorSettings.ravvShowCandleColors
    val showIndicatorAxisPills: Boolean get() = chartPaneSettings.showIndicatorAxisPills
    val regimeShadeMode: RegimeShadeMode get() = chartPaneSettings.regimeShadeMode
    val showPane2: Boolean get() = chartPaneSettings.showPane2
    val showPane3: Boolean get() = chartPaneSettings.showPane3
    val pane2Mode: Pane2Mode get() = chartPaneSettings.pane2Mode
    val pane3Mode: Pane3Mode get() = chartPaneSettings.pane3Mode
    val axisTimezone: ChartAxisTimezone get() = chartPaneSettings.axisTimezone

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
         * Resolves which tab of the Indicator & Chart Settings sheet should open when tapping
         * a specific chart pane header/legend pill.
         */
        fun resolveSettingsTabForPane(
            pane: CrosshairPane,
            pane2Mode: Pane2Mode,
            pane3Mode: Pane3Mode
        ): IndicatorSettingsTab = when (pane) {
            CrosshairPane.MAIN -> IndicatorSettingsTab.RAVV
            CrosshairPane.VOLUME -> IndicatorSettingsTab.CHART_PANES
            CrosshairPane.PANE_2 -> when (pane2Mode) {
                Pane2Mode.TSI -> IndicatorSettingsTab.TSI
                Pane2Mode.RAW_INTENSITY -> IndicatorSettingsTab.RIT
                Pane2Mode.OI_FLOW -> IndicatorSettingsTab.CHART_PANES
            }
            CrosshairPane.PANE_3 -> when (pane3Mode) {
                Pane3Mode.TSI -> IndicatorSettingsTab.TSI
                Pane3Mode.RAW_INTENSITY -> IndicatorSettingsTab.RIT
                Pane3Mode.SMPE_RATIO,
                Pane3Mode.FUNDING,
                Pane3Mode.BASIS,
                Pane3Mode.VALT_SCALE,
                Pane3Mode.CROWDING -> IndicatorSettingsTab.CHART_PANES
            }
        }

        /**
         * Recomputes only the indicator series whose math inputs differ from the settings actually
         * baked into [bundle] (`bundle.computedSettings`), or whose candle window changed.
         *
         * Diffing against `bundle.computedSettings` instead of UI state guarantees that cancelling
         * an in-flight rebuild for one indicator (e.g. RAVV) when another indicator (e.g. TSI) is
         * edited immediately after can never strand stale series on the canvas.
         */
        internal fun rebuildBundleIndicators(
            bundle: ChartIndicatorBundle,
            candles: List<KlineCandle>,
            openInterestHist: List<OpenInterestHistResponse>,
            timeframe: String,
            targetSettings: IndicatorSettings
        ): ChartIndicatorBundle {
            val clean = targetSettings.validated()
            if (candles.isEmpty()) return bundle.copy(computedSettings = clean)
            val applied = bundle.computedSettings
            val candlesChanged = bundle.candles.size != candles.size ||
                bundle.candles.lastOrNull()?.openTime != candles.lastOrNull()?.openTime ||
                bundle.candles.firstOrNull()?.openTime != candles.firstOrNull()?.openTime

            val needRavv = candlesChanged ||
                applied == null ||
                clean.requiresRavvRecompute(applied) ||
                bundle.ravv.size != candles.size
            val needRaw = candlesChanged ||
                applied == null ||
                clean.requiresRawRecompute(applied) ||
                bundle.rawIntensity.size != candles.size
            val needTsi = candlesChanged ||
                applied == null ||
                clean.requiresTsiRecompute(applied) ||
                bundle.tsi.size != candles.size

            if (!needRavv && !needRaw && !needTsi) {
                return if (bundle.computedSettings == clean) bundle else bundle.copy(computedSettings = clean)
            }

            val newRavv = if (needRavv) RavvEngine.evaluate(candles, clean) else bundle.ravv
            val newRaw = if (needRaw) RawIntensityEngine.evaluate(candles, clean) else bundle.rawIntensity
            val newTsi = if (needTsi) {
                TsiEngine.evaluate(candles, openInterestHist, clean, timeframe = timeframe)
            } else {
                bundle.tsi
            }
            return bundle.copy(
                candles = candles,
                ravv = newRavv,
                rawIntensity = newRaw,
                tsi = newTsi,
                computedSettings = clean
            )
        }

        /**
         * Merges a background-rebuilt indicator bundle onto [currentBundle] only when the
         * candle window still matches [rebuilt]'s candles and [currentTargetSettings] has not
         * drifted to require another engine recompute.
         *
         * Returns `null` when [currentBundle] has empty candles or changed concurrently so
         * mismatched indicator series are never stamped onto a newer or empty candle list.
         */
        internal fun applyRebuiltIndicatorsIfMatching(
            currentBundle: ChartIndicatorBundle,
            rebuilt: ChartIndicatorBundle,
            currentTargetSettings: IndicatorSettings,
            rebuiltSettings: IndicatorSettings
        ): ChartIndicatorBundle? {
            if (currentBundle.candles.isEmpty() || rebuilt.candles.isEmpty()) return null
            if (currentBundle.candles.size != rebuilt.candles.size) return null
            if (currentBundle.candles.first().openTime != rebuilt.candles.first().openTime) return null
            if (currentBundle.candles.last().openTime != rebuilt.candles.last().openTime) return null
            if (currentTargetSettings.requiresAnyEngineRecompute(rebuiltSettings)) return null
            return currentBundle.copy(
                ravv = rebuilt.ravv,
                rawIntensity = rebuilt.rawIntensity,
                tsi = rebuilt.tsi,
                computedSettings = rebuiltSettings
            )
        }

        /**
         * Reconciles an incoming REST/closed-bar [incomingBundle] against [currentBundle] when
         * committing into UI state: if both cover the exact same candle window and [currentBundle]
         * already has fresh indicator series matching [targetSettings] while [incomingBundle] was
         * built with stale engine settings, preserves [currentBundle]'s fresh indicator overlays
         * on top of [incomingBundle]'s updated aligned telemetry bars (preventing stale flashes).
         */
        internal fun reconcileIncomingBundleWithCurrentIndicators(
            currentBundle: ChartIndicatorBundle,
            incomingBundle: ChartIndicatorBundle,
            targetSettings: IndicatorSettings
        ): ChartIndicatorBundle {
            val curApplied = currentBundle.computedSettings ?: return incomingBundle
            val inApplied = incomingBundle.computedSettings
            if (currentBundle.candles.isEmpty() || incomingBundle.candles.isEmpty()) return incomingBundle
            val sameWindow = currentBundle.candles.size == incomingBundle.candles.size &&
                currentBundle.candles.first().openTime == incomingBundle.candles.first().openTime &&
                currentBundle.candles.last().openTime == incomingBundle.candles.last().openTime
            if (!sameWindow) return incomingBundle
            val curMatchesSizes = currentBundle.ravv.size == currentBundle.candles.size &&
                currentBundle.rawIntensity.size == currentBundle.candles.size &&
                currentBundle.tsi.size == currentBundle.candles.size
            if (!curMatchesSizes) return incomingBundle
            val incomingStale = inApplied == null || targetSettings.requiresAnyEngineRecompute(inApplied)
            val currentFresh = !targetSettings.requiresAnyEngineRecompute(curApplied)
            return if (incomingStale && currentFresh) {
                incomingBundle.copy(
                    ravv = currentBundle.ravv,
                    rawIntensity = currentBundle.rawIntensity,
                    tsi = currentBundle.tsi,
                    computedSettings = curApplied
                )
            } else {
                incomingBundle
            }
        }

        internal fun syncSnapshotIndicators(
            snapshot: TelemetrySnapshot,
            bundle: ChartIndicatorBundle
        ): TelemetrySnapshot {
            val closedOpenMs = snapshot.closedCandle.openTime
            return snapshot.copy(
                ravv = bundle.ravv.lastOrNull { it.openTimeMs == closedOpenMs } ?: bundle.ravv.lastOrNull(),
                rawIntensity = bundle.rawIntensity.lastOrNull { it.openTimeMs == closedOpenMs } ?: bundle.rawIntensity.lastOrNull(),
                tsi = bundle.tsi.lastOrNull { it.openTimeMs == closedOpenMs } ?: bundle.tsi.lastOrNull()
            )
        }

        /**
         * Returns `true` when turning off `tsiEnabled` or `rawEnabled` invalidates the active
         * sub-pane crosshair targeting a pane displaying that indicator.
         */
        internal fun shouldClearSubPaneCrosshairForIndicatorChange(
            prev: IndicatorSettings,
            next: IndicatorSettings,
            crosshairPane: CrosshairPane,
            pane2Mode: Pane2Mode,
            pane3Mode: Pane3Mode
        ): Boolean {
            val tsiDisabled = prev.tsiEnabled && !next.tsiEnabled
            val rawDisabled = prev.rawEnabled && !next.rawEnabled
            if (!tsiDisabled && !rawDisabled) return false
            return when (crosshairPane) {
                CrosshairPane.PANE_2 ->
                    (tsiDisabled && pane2Mode == Pane2Mode.TSI) ||
                        (rawDisabled && pane2Mode == Pane2Mode.RAW_INTENSITY)
                CrosshairPane.PANE_3 ->
                    (tsiDisabled && pane3Mode == Pane3Mode.TSI) ||
                        (rawDisabled && pane3Mode == Pane3Mode.RAW_INTENSITY)
                CrosshairPane.MAIN,
                CrosshairPane.VOLUME -> false
            }
        }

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

        /**
         * Resolves the freshest confirmed closed candle for a REST sync evaluation:
         * combines [TelemetryDerivedMetrics.selectLatestClosedCandle] with any candle already
         * confirmed closed by WebSocket (`lastConfirmedClosedOpenTimeMs`, i.e. `k.x == true` or
         * bar rollover) so an in-flight REST poll landing inside the 2,000ms settle margin never
         * regresses CVD, hysteresis, or [LatestTelemetryBuffer] backwards to bar N-1.
         */
        internal fun resolveEffectiveClosedCandle(
            klines: List<KlineCandle>,
            nowMs: Long,
            lastConfirmedClosedOpenTimeMs: Long? = null,
            closeSettleMarginMs: Long = TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
        ): KlineCandle? {
            val settled = TelemetryDerivedMetrics.selectLatestClosedCandle(
                klines = klines,
                effectiveCapturedAtMs = nowMs,
                closeSettleMarginMs = closeSettleMarginMs
            )
            val confirmed = lastConfirmedClosedOpenTimeMs?.let { openMs ->
                klines.lastOrNull { it.openTime == openMs }
            }
            return when {
                confirmed != null && (settled == null || confirmed.closeTime > settled.closeTime) -> confirmed
                else -> settled
            }
        }

        /**
         * Guards live WebSocket metadata refreshes into [LatestTelemetryBuffer] so stale cached
         * snapshots from another timeframe or prior symbol never get re-published while a new
         * market/timeframe chart is loading.
         */
        internal fun shouldRefreshActiveTelemetryBufferLive(
            isLoadingChart: Boolean,
            activeSymbol: String,
            activeTimeframe: String,
            targetSymbol: String,
            targetTimeframe: String,
            cachedSnapshot: TelemetrySnapshot?,
            allowWhileLoading: Boolean = false
        ): Boolean {
            if (isLoadingChart && !allowWhileLoading) return false
            if (!activeSymbol.equals(targetSymbol, ignoreCase = true)) return false
            if (!activeTimeframe.equals(targetTimeframe, ignoreCase = true)) return false
            val base = cachedSnapshot ?: return false
            return base.row.symbol.equals(targetSymbol, ignoreCase = true) &&
                base.row.timeframe.equals(targetTimeframe, ignoreCase = true)
        }

        /**
         * Evaluates a session into a V5.2 [ScannerRowState]: computes `latestClosedBarCloseTimeMs`
         * once per evaluation, previews polarity context (`currentPolarity`, `polarityAgeBars`)
         * before calling [FlowConsensusEngine.evaluate] with closed-bar `nowMs`, and commits
         * hysteresis via [ScannerEvaluator.buildRowState] using the same monotonic closed-bar clock.
         */
        internal fun evaluateSessionRow(
            session: SymbolSession,
            symbol: String,
            tfStr: String,
            nowMs: Long,
            hysteresisTracker: StageHysteresisTracker,
            oiStreakTracker: OiDeltaStreakTracker,
            explicitClosedCandle: KlineCandle? = null
        ): ScannerRowState {
            val klines = session.klines
            val smpe = SmpeEngine.evaluate(session, nowMs)
            val ofState = OrderFlowWyckoffEngine.evaluate(session, tfStr)
            val oiState = OiFlowRegimeEngine.evaluate(session, tfStr, smpe, ofState, nowMs)

            val latestClosedCandle = explicitClosedCandle
                ?: TelemetryDerivedMetrics.selectLatestClosedCandle(
                    klines = klines,
                    effectiveCapturedAtMs = nowMs,
                    closeSettleMarginMs = TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
                )
            val latestClosedBarCloseTimeMs = latestClosedCandle?.closeTime
            // Pin closed-bar metric cutoff strictly to explicitClosedCandle.closeTime when provided,
            // otherwise use nowMs with CLOSE_SETTLE_MARGIN_MS (exact ScannerRuntime parity).
            val closedMetricNowMs = if (explicitClosedCandle != null) {
                explicitClosedCandle.closeTime + TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
            } else {
                nowMs
            }

            val (currentPolarity, previewPolarityAgeBars) = hysteresisTracker.previewPolarityContext(
                symbol = symbol,
                timeframe = tfStr,
                latestClosedBarCloseTimeMs = latestClosedBarCloseTimeMs
            )
            val consensus = FlowConsensusEngine.evaluate(
                session = session,
                smpeState = smpe,
                oiState = oiState,
                ofState = ofState,
                timeframe = tfStr,
                nowMs = closedMetricNowMs,
                polarityAgeBars = previewPolarityAgeBars,
                currentPolarity = currentPolarity
            )
            val valt = ValtEngine.evaluate(session, tfStr)
            val (baseRow, _) = ScannerEvaluator.buildRowState(
                symbol = symbol,
                timeframe = tfStr,
                livePrice = session.livePrice.takeIf { it > 0.0 } ?: klines.lastOrNull()?.close ?: 0.0,
                activeCandleOpen = session.activeCandleOpen,
                priceChange24hPct = session.priceChange24hPct,
                quoteVolume24h = session.quoteVolume24h,
                isPinned = false,
                card3 = smpe,
                card6 = oiState,
                card7 = ofState,
                card8 = consensus,
                valtState = valt,
                recentKlines = klines,
                hysteresisTracker = hysteresisTracker,
                nowMs = nowMs,
                latestClosedBarCloseTimeMs = latestClosedBarCloseTimeMs
            )

            val latestBar = klines.lastOrNull()
            val elapsed = TelemetryDerivedMetrics.barElapsedRatio(
                openTimeMs = latestBar?.openTime,
                closeTimeMs = latestBar?.closeTime,
                capturedAtMs = nowMs,
                fallbackTfDurationMs = Timeframe.durationMsFor(tfStr)
            )
            val closedEffort = if (explicitClosedCandle != null) {
                val closedIdx = klines.indexOfFirst { it.openTime == explicitClosedCandle.openTime }
                val prior = if (closedIdx >= 20) klines.subList(closedIdx - 20, closedIdx) else emptyList()
                if (prior.isNotEmpty()) {
                    val avgVol = prior.map { it.volume }.average()
                    if (avgVol > 0.0) explicitClosedCandle.volume / avgVol else null
                } else TelemetryDerivedMetrics.closedEffortRatio(
                    klines = klines,
                    capturedAtMs = closedMetricNowMs,
                    closeSettleMarginMs = TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
                )
            } else {
                TelemetryDerivedMetrics.closedEffortRatio(
                    klines = klines,
                    capturedAtMs = nowMs,
                    closeSettleMarginMs = TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
                )
            }
            val maxClosedEffort20 = TelemetryDerivedMetrics.maxClosedEffortRatio20(
                klines = klines,
                capturedAtMs = closedMetricNowMs,
                closeSettleMarginMs = TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
            )
            val closedDelta = explicitClosedCandle?.let {
                TelemetryDerivedMetrics.boundedNetDeltaPct(it.takerBuyBaseVolume, it.takerSellBaseVolume)
            } ?: TelemetryDerivedMetrics.closedDeltaPct(
                klines = klines,
                capturedAtMs = nowMs,
                closeSettleMarginMs = TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
            )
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
    private val indicatorSettingsRevision = AtomicLong(0L)

    private fun sessionFor(symbol: String): SymbolSession {
        val norm = symbol.trim().uppercase(Locale.US)
        return sessionsBySymbol.getOrPut(norm) { SymbolSession(norm) }
    }

    private val settingsStore = IndicatorSettingsStore.fromContext(app)
    private val initialPersistedSettings = settingsStore.load()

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

    private val _uiState = MutableStateFlow(
        StudioUiState(
            indicatorSettings = initialPersistedSettings.indicatorSettings,
            chartPaneSettings = initialPersistedSettings.chartPaneSettings
        )
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private var periodicSyncJob: Job? = null
    private var marketSyncJob: Job? = null
    private var closedBarEvalJob: Job? = null
    private var indicatorRebuildJob: Job? = null
    private var universeLoadJob: Job? = null

    init {
        tickConflation.setCadenceMs(initialPersistedSettings.chartPaneSettings.conflationCadenceMs)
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
        val prevState = _uiState.value
        val prevSym = prevState.activeSymbol
        val prevTfStr = prevState.activeTimeframe.apiValue
        val syncGen = marketSyncGeneration.incrementAndGet()

        marketSyncJob?.cancel()
        closedBarEvalJob?.cancel()
        indicatorRebuildJob?.cancel()
        tickConflation.clearPending()
        latestTelemetryBuffer.clearActive()
        if (prevSym != normSym || prevTfStr != tfStr) {
            if (prevSym != "BTCUSDT" || prevTfStr != tfStr || !prevState.includeBtcContext) {
                hysteresisTracker.remove(prevSym, prevTfStr)
            }
            hysteresisTracker.remove(normSym, tfStr)
            lastEvaluatedClosedOpenTimeMs.remove("$prevSym|$prevTfStr")
            lastEvaluatedClosedOpenTimeMs.remove("$normSym|$tfStr")
            if (prevTfStr != tfStr) {
                hysteresisTracker.remove("BTCUSDT", prevTfStr)
                hysteresisTracker.remove("BTCUSDT", tfStr)
            }
        }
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
                clearAnnotationsToken = it.clearAnnotationsToken + 1,
                crosshairOpenTimeMs = null,
                crosshairPrice = null,
                crosshairPane = CrosshairPane.MAIN,
                crosshairSubPaneValue = null,
                measureRange = null,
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
                    hysteresisTracker.remove(symbol, tfStr)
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

            val evalKey = "$symbol|$tfStr"
            val confirmedClosedOpenBeforeEval = lastEvaluatedClosedOpenTimeMs[evalKey]
            val settledClosedForEval = TelemetryDerivedMetrics.selectLatestClosedCandle(
                klines = klinesSnapshot,
                effectiveCapturedAtMs = nowMs,
                closeSettleMarginMs = TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
            )
            val effectiveClosedForEval = resolveEffectiveClosedCandle(
                klines = klinesSnapshot,
                nowMs = nowMs,
                lastConfirmedClosedOpenTimeMs = confirmedClosedOpenBeforeEval
            )
            val wsPreservedClosedCandle = if (effectiveClosedForEval != null &&
                (settledClosedForEval == null || effectiveClosedForEval.closeTime > settledClosedForEval.closeTime)
            ) {
                effectiveClosedForEval
            } else {
                null
            }

            val row = evaluateSessionRow(session, symbol, tfStr, nowMs, explicitClosedCandle = wsPreservedClosedCandle)
            if (marketSyncGeneration.get() != syncGeneration ||
                _uiState.value.activeSymbol != symbol ||
                _uiState.value.activeTimeframe != timeframe
            ) return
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

            var settingsUsed = _uiState.value.indicatorSettings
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
                    settings = settingsUsed,
                    latestPolarityAgeBars = row.polarityAgeBars,
                    latestStructuralScore = row.card8.structuralDirectionScore,
                    latestTacticalScore = row.card8.tacticalDirectionScore,
                    latestInventoryScore = row.card8.inventoryScore,
                    latestCrowdingScore = row.card8.crowdingRiskScore,
                    latestTradeabilityScore = row.card8.tradeabilityScore
                )
            }
            if (marketSyncGeneration.get() != syncGeneration ||
                _uiState.value.activeSymbol != symbol ||
                _uiState.value.activeTimeframe != timeframe
            ) return

            // If a WS bar rollover landed while BarAlignedTelemetrySeriesBuilder ran off-thread,
            // rebuild once with the newer session klines so this REST poll never drops the new bar.
            val latestSessionKlines = session.klines
            val snapLastOpen = klinesSnapshot.lastOrNull()?.openTime ?: -1L
            val sessionLastOpen = latestSessionKlines.lastOrNull()?.openTime ?: -1L
            if (sessionLastOpen > snapLastOpen && session.activeTimeframe.equals(tfStr, ignoreCase = true)) {
                klinesSnapshot = latestSessionKlines
                settingsUsed = _uiState.value.indicatorSettings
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
                        settings = settingsUsed,
                        latestPolarityAgeBars = row.polarityAgeBars,
                        latestStructuralScore = row.card8.structuralDirectionScore,
                        latestTacticalScore = row.card8.tacticalDirectionScore,
                        latestInventoryScore = row.card8.inventoryScore,
                        latestCrowdingScore = row.card8.crowdingRiskScore,
                        latestTradeabilityScore = row.card8.tradeabilityScore
                    )
                }
                if (marketSyncGeneration.get() != syncGeneration ||
                    _uiState.value.activeSymbol != symbol ||
                    _uiState.value.activeTimeframe != timeframe
                ) return
            }

            // If user modified indicator settings while REST build was in flight, refresh indicator
            // overlays once with the latest settings so REST never reverts a live settings tweak.
            val latestSettings = _uiState.value.indicatorSettings
            if (latestSettings.requiresAnyEngineRecompute(chartBundle.computedSettings ?: settingsUsed) &&
                chartBundle.candles.isNotEmpty()
            ) {
                val latestOi = session.openInterestHist.toList()
                chartBundle = withContext(Dispatchers.Default) {
                    rebuildBundleIndicators(
                        bundle = chartBundle,
                        candles = chartBundle.candles,
                        openInterestHist = latestOi,
                        timeframe = tfStr,
                        targetSettings = latestSettings
                    )
                }
                if (marketSyncGeneration.get() != syncGeneration ||
                    _uiState.value.activeSymbol != symbol ||
                    _uiState.value.activeTimeframe != timeframe
                ) return
            }

            val explicitClosed = resolveEffectiveClosedCandle(
                klines = chartBundle.candles,
                nowMs = nowMs,
                lastConfirmedClosedOpenTimeMs = confirmedClosedOpenBeforeEval
            ) ?: chartBundle.candles.dropLast(1).lastOrNull()
            val snapshot = buildSnapshot(session, row, chartBundle, nowMs, explicitClosedCandle = explicitClosed)
            val published = latestTelemetryBuffer.publishIfNotRegressing(snapshot)
            if (published && (wsLivePriceSeq.get() > wsPriceSeqAtMerge || wsMarkSeq.get() > wsMarkSeqAtMerge)) {
                refreshActiveTelemetryBufferLive(
                    symbol = symbol,
                    tfStr = tfStr,
                    livePrice = session.livePrice.takeIf { it > 0.0 },
                    nowMs = System.currentTimeMillis(),
                    allowWhileLoading = true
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
            var needsFollowupRecompute = false
            var refreshedSnapshotToPublish: TelemetrySnapshot? = null
            _uiState.update {
                needsFollowupRecompute = false
                refreshedSnapshotToPublish = null
                if (marketSyncGeneration.get() == syncGeneration && it.activeSymbol == symbol && it.activeTimeframe == timeframe) {
                    val curLastOpen = it.chartBundle.candles.lastOrNull()?.openTime ?: -1L
                    val newLastOpen = chartBundle.candles.lastOrNull()?.openTime ?: -1L
                    val keepExistingBundle = curLastOpen > newLastOpen && it.chartBundle.candles.isNotEmpty()
                    val effectiveBundle = if (keepExistingBundle) {
                        it.chartBundle
                    } else {
                        reconcileIncomingBundleWithCurrentIndicators(
                            currentBundle = it.chartBundle,
                            incomingBundle = chartBundle,
                            targetSettings = it.indicatorSettings
                        )
                    }
                    val appliedSettings = effectiveBundle.computedSettings
                    if (effectiveBundle.candles.isNotEmpty() &&
                        (appliedSettings == null || it.indicatorSettings.requiresAnyEngineRecompute(appliedSettings))
                    ) {
                        needsFollowupRecompute = true
                    }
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
                    val keepNewerTelemetry = keepExistingBundle || !published
                    val effectiveSnapshot = if (keepNewerTelemetry) {
                        it.latestTelemetry
                    } else if (effectiveBundle !== chartBundle) {
                        syncSnapshotIndicators(snapshot, effectiveBundle).also { refreshedSnapshotToPublish = it }
                    } else {
                        snapshot
                    }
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
                        latestTelemetry = effectiveSnapshot,
                        btcContextStage = lastBtcContext?.btcConfirmedStage,
                        btcContextChange24h = lastBtcContext?.btcChange24hPct
                    )
                } else it
            }
            refreshedSnapshotToPublish?.let { latestTelemetryBuffer.publishIfNotRegressing(it) }
            if (needsFollowupRecompute) {
                scheduleIndicatorRecompute(_uiState.value.indicatorSettings)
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
                val syncGenAtLaunch = marketSyncGeneration.get()
                val evalKey = "$activeSym|$tfStr"
                val prevEval = lastEvaluatedClosedOpenTimeMs[evalKey] ?: -1L
                if (closedCandleToEval != null && closedCandleToEval.openTime > prevEval) {
                    lastEvaluatedClosedOpenTimeMs[evalKey] = closedCandleToEval.openTime
                    closedBarEvalJob?.cancel()
                    closedBarEvalJob = viewModelScope.launch {
                        if (marketSyncGeneration.get() != syncGenAtLaunch ||
                            _uiState.value.activeSymbol != activeSym ||
                            _uiState.value.activeTimeframe != tfAtLaunch
                        ) return@launch
                        val row = evaluateSessionRow(session, activeSym, tfStr, nowMs, explicitClosedCandle = closedCandleToEval)
                        if (marketSyncGeneration.get() != syncGenAtLaunch ||
                            _uiState.value.activeSymbol != activeSym ||
                            _uiState.value.activeTimeframe != tfAtLaunch
                        ) return@launch
                        lastActiveRow = row
                        val settingsUsed = _uiState.value.indicatorSettings
                        var chartBundle = withContext(Dispatchers.Default) {
                            BarAlignedTelemetrySeriesBuilder.build(
                                candles = session.klines,
                                timeframe = tfStr,
                                openInterestHist = session.openInterestHist,
                                topTraderPosition = session.topTraderPosition,
                                globalLongShort = session.globalLongShort,
                                premiumIndex = session.premiumIndex,
                                latestConfirmedStage = row.confirmedStage,
                                latestIsChoppy = row.isChoppy,
                                settings = settingsUsed,
                                latestPolarityAgeBars = row.polarityAgeBars,
                                latestStructuralScore = row.card8.structuralDirectionScore,
                                latestTacticalScore = row.card8.tacticalDirectionScore,
                                latestInventoryScore = row.card8.inventoryScore,
                                latestCrowdingScore = row.card8.crowdingRiskScore,
                                latestTradeabilityScore = row.card8.tradeabilityScore
                            )
                        }
                        if (marketSyncGeneration.get() != syncGenAtLaunch ||
                            _uiState.value.activeSymbol != activeSym ||
                            _uiState.value.activeTimeframe != tfAtLaunch
                        ) return@launch
                        val latestSettings = _uiState.value.indicatorSettings
                        if (latestSettings.requiresAnyEngineRecompute(chartBundle.computedSettings ?: settingsUsed) &&
                            chartBundle.candles.isNotEmpty()
                        ) {
                            val latestOi = session.openInterestHist.toList()
                            chartBundle = withContext(Dispatchers.Default) {
                                rebuildBundleIndicators(
                                    bundle = chartBundle,
                                    candles = chartBundle.candles,
                                    openInterestHist = latestOi,
                                    timeframe = tfStr,
                                    targetSettings = latestSettings
                                )
                            }
                            if (marketSyncGeneration.get() != syncGenAtLaunch ||
                                _uiState.value.activeSymbol != activeSym ||
                                _uiState.value.activeTimeframe != tfAtLaunch
                            ) return@launch
                        }
                        val closedSnap = buildSnapshot(session, row, chartBundle, nowMs, explicitClosedCandle = closedCandleToEval)
                        val published = latestTelemetryBuffer.publishIfNotRegressing(closedSnap)
                        harvester.onClosedBar(closedSnap)
                        var needsFollowupRecompute = false
                        var refreshedClosedToPublish: TelemetrySnapshot? = null
                        _uiState.update {
                            needsFollowupRecompute = false
                            refreshedClosedToPublish = null
                            if (marketSyncGeneration.get() == syncGenAtLaunch &&
                                it.activeSymbol == activeSym &&
                                it.activeTimeframe == tfAtLaunch
                            ) {
                                val curLastOpen = it.chartBundle.candles.lastOrNull()?.openTime ?: -1L
                                val newLastOpen = chartBundle.candles.lastOrNull()?.openTime ?: -1L
                                if (curLastOpen > newLastOpen && it.chartBundle.candles.isNotEmpty()) {
                                    it
                                } else {
                                    val effectiveBundle = reconcileIncomingBundleWithCurrentIndicators(
                                        currentBundle = it.chartBundle,
                                        incomingBundle = chartBundle,
                                        targetSettings = it.indicatorSettings
                                    )
                                    val appliedSettings = effectiveBundle.computedSettings
                                    if (effectiveBundle.candles.isNotEmpty() &&
                                        (appliedSettings == null || it.indicatorSettings.requiresAnyEngineRecompute(appliedSettings))
                                    ) {
                                        needsFollowupRecompute = true
                                    }
                                    val (reconciledPrice, reconciledTick) = reconcileRestSyncUiPriceAndTick(
                                        currentLivePrice = it.livePrice,
                                        currentLiveTick = it.liveChartTick,
                                        restResolvedLivePrice = effectiveBundle.candles.lastOrNull()?.close ?: it.livePrice,
                                        chartBundleTrailing = effectiveBundle.candles.lastOrNull(),
                                        symbol = activeSym,
                                        timeframe = tfStr,
                                        newerWsPriceArrivedAfterMerge = true
                                    )
                                    val effectiveTelemetry = if (!published) {
                                        it.latestTelemetry
                                    } else if (effectiveBundle !== chartBundle) {
                                        syncSnapshotIndicators(closedSnap, effectiveBundle).also { refreshedClosedToPublish = it }
                                    } else {
                                        closedSnap
                                    }
                                    it.copy(
                                        livePrice = reconciledPrice,
                                        liveChartTick = reconciledTick,
                                        chartBundle = effectiveBundle,
                                        latestTelemetry = effectiveTelemetry
                                    )
                                }
                            } else it
                        }
                        refreshedClosedToPublish?.let { latestTelemetryBuffer.publishIfNotRegressing(it) }
                        if (needsFollowupRecompute) {
                            scheduleIndicatorRecompute(_uiState.value.indicatorSettings)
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
        nowMs: Long = System.currentTimeMillis(),
        allowWhileLoading: Boolean = false
    ) {
        val ui = _uiState.value
        val base = latestTelemetryBuffer.readInstantForSymbol(symbol)
        if (!shouldRefreshActiveTelemetryBufferLive(
                isLoadingChart = ui.isLoadingChart,
                activeSymbol = ui.activeSymbol,
                activeTimeframe = ui.activeTimeframe.apiValue,
                targetSymbol = symbol,
                targetTimeframe = tfStr,
                cachedSnapshot = base,
                allowWhileLoading = allowWhileLoading
            )
        ) {
            return
        }
        val safeBase = base ?: return
        val session = sessionFor(symbol)
        val markTick = wsManager.getLatestMarkPriceTick(symbol)
        val wsAge = if (lastMarkEventMs > 0L) (nowMs - lastMarkEventMs).coerceAtLeast(0L) else safeBase.wsTickAgeMs
        val latestBar = session.klines.lastOrNull()
        val elapsed = TelemetryDerivedMetrics.barElapsedRatio(
            openTimeMs = latestBar?.openTime,
            closeTimeMs = latestBar?.closeTime,
            capturedAtMs = nowMs,
            fallbackTfDurationMs = Timeframe.durationMsFor(tfStr)
        )
        val updatedRow = safeBase.row.copy(
            livePrice = livePrice?.takeIf { it > 0.0 } ?: safeBase.row.livePrice,
            priceChange24hPct = session.priceChange24hPct,
            quoteVolume24h = session.quoteVolume24h,
            barElapsedRatio = elapsed ?: safeBase.row.barElapsedRatio,
            symbolCapturedAtMs = nowMs
        )
        val updated = safeBase.copy(
            capturedAtMs = nowMs,
            hasWsTick = markTick != null || safeBase.hasWsTick,
            wsTickAgeMs = wsAge,
            markPrice = markTick?.markPrice ?: session.premiumIndex?.markPriceDouble ?: safeBase.markPrice,
            indexPrice = markTick?.indexPrice ?: session.premiumIndex?.indexPriceDouble ?: safeBase.indexPrice,
            lastFundingRate = markTick?.lastFundingRate ?: session.premiumIndex?.fundingRateDouble ?: safeBase.lastFundingRate,
            nextFundingTimeMs = markTick?.nextFundingTimeMs ?: session.premiumIndex?.nextFundingTime ?: safeBase.nextFundingTimeMs,
            hasFundingRate = markTick?.hasFundingRate ?: (session.premiumIndex != null || safeBase.hasFundingRate),
            row = updatedRow
        )
        latestTelemetryBuffer.publishIfNotRegressing(updated)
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
    ): ScannerRowState = evaluateSessionRow(
        session = session,
        symbol = symbol,
        tfStr = tfStr,
        nowMs = nowMs,
        hysteresisTracker = hysteresisTracker,
        oiStreakTracker = oiStreakTracker,
        explicitClosedCandle = explicitClosedCandle
    )

    private fun buildSnapshot(
        session: SymbolSession,
        row: ScannerRowState,
        bundle: ChartIndicatorBundle,
        nowMs: Long,
        explicitClosedCandle: KlineCandle? = null
    ): TelemetrySnapshot {
        val klines = bundle.candles
        val closedCandle = explicitClosedCandle
            ?: TelemetryDerivedMetrics.selectLatestClosedCandle(
                klines = klines,
                effectiveCapturedAtMs = nowMs,
                closeSettleMarginMs = TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
            )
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

    fun setPane2Mode(mode: Pane2Mode) = updateChartPaneSettings(
        _uiState.value.chartPaneSettings.copy(pane2Mode = mode, showPane2 = true)
    )

    fun setPane3Mode(mode: Pane3Mode) = updateChartPaneSettings(
        _uiState.value.chartPaneSettings.copy(pane3Mode = mode, showPane3 = true)
    )

    fun setRegimeShadeMode(mode: RegimeShadeMode) = updateChartPaneSettings(
        _uiState.value.chartPaneSettings.copy(regimeShadeMode = mode)
    )

    fun requestReturnToLatest() = _uiState.update { it.copy(returnToLatestToken = it.returnToLatestToken + 1) }
    fun updateCrosshair(
        openTimeMs: Long?,
        price: Double?,
        pane: CrosshairPane = CrosshairPane.MAIN,
        subPaneValue: Double? = null
    ) = _uiState.update {
        it.copy(
            crosshairOpenTimeMs = openTimeMs,
            crosshairPrice = price,
            crosshairPane = if (openTimeMs == null) CrosshairPane.MAIN else pane,
            crosshairSubPaneValue = if (openTimeMs == null) null else subPaneValue
        )
    }

    fun toggleCrosshairLock() = updateChartPaneSettings(
        _uiState.value.chartPaneSettings.copy(
            crosshairLockEnabled = !_uiState.value.crosshairLockEnabled
        )
    )

    fun toggleCrosshairMagnet() = updateChartPaneSettings(
        _uiState.value.chartPaneSettings.copy(
            crosshairMagnetEnabled = !_uiState.value.crosshairMagnetEnabled
        )
    )

    fun toggleMeasureMode() {
        var paneSettingsToPersist: ChartPaneSettings? = null
        _uiState.update { state ->
            paneSettingsToPersist = null
            val next = !state.measureModeEnabled
            val nextPaneSettings = if (next && state.crosshairLockEnabled) {
                state.chartPaneSettings.copy(crosshairLockEnabled = false).also {
                    paneSettingsToPersist = it
                }
            } else {
                state.chartPaneSettings
            }
            state.copy(
                measureModeEnabled = next,
                chartPaneSettings = nextPaneSettings,
                measureRange = if (!next) null else state.measureRange
            )
        }
        paneSettingsToPersist?.let { settingsStore.saveChartPaneSettings(it) }
    }

    fun updateMeasureRange(range: ChartMeasureRange?) = _uiState.update {
        it.copy(measureRange = range)
    }

    fun clearChartAnnotations() = _uiState.update {
        it.copy(
            crosshairOpenTimeMs = null,
            crosshairPrice = null,
            crosshairPane = CrosshairPane.MAIN,
            crosshairSubPaneValue = null,
            measureRange = null,
            clearAnnotationsToken = it.clearAnnotationsToken + 1
        )
    }

    fun toggleRavv() = updateIndicatorSettings(
        _uiState.value.indicatorSettings.copy(ravvEnabled = !_uiState.value.showRavv)
    )

    fun toggleRavvBarColors() = updateIndicatorSettings(
        _uiState.value.indicatorSettings.copy(ravvShowCandleColors = !_uiState.value.showRavvBarColors)
    )

    fun toggleIndicatorAxisPills() = updateChartPaneSettings(
        _uiState.value.chartPaneSettings.copy(showIndicatorAxisPills = !_uiState.value.showIndicatorAxisPills)
    )

    fun toggleBtcContext() = updateChartPaneSettings(
        _uiState.value.chartPaneSettings.copy(includeBtcContext = !_uiState.value.includeBtcContext)
    )

    fun setConflationCadenceMs(cadenceMs: Long) = updateChartPaneSettings(
        _uiState.value.chartPaneSettings.copy(conflationCadenceMs = cadenceMs)
    )

    fun updateChartPaneSettings(settings: ChartPaneSettings, persist: Boolean = true) {
        val clean = settings.validated()
        val prevState = _uiState.value
        val prev = prevState.chartPaneSettings
        if (clean == prev) return

        if (persist) {
            settingsStore.saveChartPaneSettings(clean)
        }

        if (clean.conflationCadenceMs != prev.conflationCadenceMs) {
            tickConflation.setCadenceMs(clean.conflationCadenceMs)
        }

        val btcContextChanged = clean.includeBtcContext != prev.includeBtcContext
        if (btcContextChanged && !clean.includeBtcContext && prevState.activeSymbol != "BTCUSDT") {
            hysteresisTracker.remove("BTCUSDT", prevState.activeTimeframe.apiValue)
            lastBtcContext = null
        }

        val oiFlowSeriesChanged = clean.pane2Mode == Pane2Mode.OI_FLOW && (
            clean.showOiDeltaHist != prev.showOiDeltaHist ||
                clean.showOi20Line != prev.showOi20Line ||
                clean.showOfDeltaLine != prev.showOfDeltaLine ||
                clean.showEffortLine != prev.showEffortLine
            )
        val pane2Invalidated = clean.pane2Mode != prev.pane2Mode || !clean.showPane2 || oiFlowSeriesChanged
        val pane3Invalidated = clean.pane3Mode != prev.pane3Mode || !clean.showPane3

        _uiState.update { state ->
            val clearSubCrosshair = (pane2Invalidated && state.crosshairPane == CrosshairPane.PANE_2) ||
                (pane3Invalidated && state.crosshairPane == CrosshairPane.PANE_3)
            state.copy(
                chartPaneSettings = clean,
                measureModeEnabled = if (clean.crosshairLockEnabled) false else state.measureModeEnabled,
                crosshairPane = if (clearSubCrosshair) CrosshairPane.MAIN else state.crosshairPane,
                crosshairSubPaneValue = if (clearSubCrosshair) null else state.crosshairSubPaneValue,
                btcContextStage = if (!clean.includeBtcContext) null else state.btcContextStage,
                btcContextChange24h = if (!clean.includeBtcContext) null else state.btcContextChange24h
            )
        }

        if (btcContextChanged) {
            val st = _uiState.value
            val syncGen = marketSyncGeneration.get()
            viewModelScope.launch {
                syncTelemetryOnce(st.activeSymbol, st.activeTimeframe, isInitial = false, syncGeneration = syncGen)
            }
        }
    }

    fun resetSettingsTab(tab: IndicatorSettingsTab) {
        val reset = settingsStore.resetTab(tab)
        when (tab) {
            IndicatorSettingsTab.RAVV,
            IndicatorSettingsTab.TSI,
            IndicatorSettingsTab.RIT -> updateIndicatorSettings(reset.indicatorSettings, persist = false)
            IndicatorSettingsTab.CHART_PANES -> updateChartPaneSettings(reset.chartPaneSettings, persist = false)
        }
    }

    fun updateIndicatorSettings(settings: IndicatorSettings, persist: Boolean = true) {
        val clean = settings.validated()
        val prev = _uiState.value.indicatorSettings
        if (clean == prev) return

        if (persist) {
            settingsStore.saveIndicatorSettings(clean)
        }
        _uiState.update { state ->
            val clearSubCrosshair = shouldClearSubPaneCrosshairForIndicatorChange(
                prev = state.indicatorSettings,
                next = clean,
                crosshairPane = state.crosshairPane,
                pane2Mode = state.pane2Mode,
                pane3Mode = state.pane3Mode
            )
            state.copy(
                indicatorSettings = clean,
                crosshairPane = if (clearSubCrosshair) CrosshairPane.MAIN else state.crosshairPane,
                crosshairSubPaneValue = if (clearSubCrosshair) null else state.crosshairSubPaneValue
            )
        }
        scheduleIndicatorRecompute(clean)
    }

    private fun scheduleIndicatorRecompute(targetSettings: IndicatorSettings) {
        val clean = targetSettings.validated()
        // Always bump revision and cancel any in-flight rebuild before checking whether a new
        // compute is needed: reverting a parameter back to `applied` while an older rebuild is
        // still running must invalidate that older job so it cannot commit stale values.
        val rev = indicatorSettingsRevision.incrementAndGet()
        indicatorRebuildJob?.cancel()

        val st = _uiState.value
        val activeSym = st.activeSymbol
        val activeTf = st.activeTimeframe
        val session = sessionFor(activeSym)
        val baseBundle = st.chartBundle
        val candles = baseBundle.candles
        if (candles.isEmpty()) return

        val applied = baseBundle.computedSettings
        val candlesMismatch = baseBundle.ravv.size != candles.size ||
            baseBundle.rawIntensity.size != candles.size ||
            baseBundle.tsi.size != candles.size
        if (applied != null && !candlesMismatch && !clean.requiresAnyEngineRecompute(applied)) {
            return
        }

        indicatorRebuildJob = viewModelScope.launch {
            val oiSnapshot = session.openInterestHist.toList()
            var rebuilt = withContext(Dispatchers.Default) {
                rebuildBundleIndicators(
                    bundle = baseBundle,
                    candles = candles,
                    openInterestHist = oiSnapshot,
                    timeframe = activeTf.apiValue,
                    targetSettings = clean
                )
            }
            if (indicatorSettingsRevision.get() != rev) return@launch
            val cur = _uiState.value
            if (cur.activeSymbol != activeSym || cur.activeTimeframe != activeTf) return@launch

            val liveCandles = cur.chartBundle.candles
            if (liveCandles.isNotEmpty() &&
                (liveCandles.size != rebuilt.candles.size ||
                    liveCandles.firstOrNull()?.openTime != rebuilt.candles.firstOrNull()?.openTime ||
                    liveCandles.lastOrNull()?.openTime != rebuilt.candles.lastOrNull()?.openTime)
            ) {
                val latestOi = session.openInterestHist.toList()
                rebuilt = withContext(Dispatchers.Default) {
                    rebuildBundleIndicators(
                        bundle = cur.chartBundle,
                        candles = liveCandles,
                        openInterestHist = latestOi,
                        timeframe = activeTf.apiValue,
                        targetSettings = clean
                    )
                }
            }
            if (indicatorSettingsRevision.get() != rev) return@launch

            var telemetryToPublish: TelemetrySnapshot? = null
            var retryNeeded = false
            _uiState.update { state ->
                telemetryToPublish = null
                retryNeeded = false
                if (indicatorSettingsRevision.get() != rev ||
                    state.activeSymbol != activeSym ||
                    state.activeTimeframe != activeTf
                ) {
                    state
                } else {
                    val updatedBundle = applyRebuiltIndicatorsIfMatching(
                        currentBundle = state.chartBundle,
                        rebuilt = rebuilt,
                        currentTargetSettings = state.indicatorSettings,
                        rebuiltSettings = clean
                    )
                    if (updatedBundle == null) {
                        if (state.chartBundle.candles.isNotEmpty()) {
                            retryNeeded = true
                        }
                        state
                    } else {
                        val updatedTelemetry = state.latestTelemetry?.let { snap ->
                            val closedOpenMs = snap.closedCandle.openTime
                            snap.copy(
                                ravv = updatedBundle.ravv.lastOrNull { it.openTimeMs == closedOpenMs } ?: updatedBundle.ravv.lastOrNull(),
                                rawIntensity = updatedBundle.rawIntensity.lastOrNull { it.openTimeMs == closedOpenMs } ?: updatedBundle.rawIntensity.lastOrNull(),
                                tsi = updatedBundle.tsi.lastOrNull { it.openTimeMs == closedOpenMs } ?: updatedBundle.tsi.lastOrNull()
                            )
                        }
                        telemetryToPublish = updatedTelemetry
                        state.copy(
                            chartBundle = updatedBundle,
                            latestTelemetry = updatedTelemetry
                        )
                    }
                }
            }
            telemetryToPublish?.let { latestTelemetryBuffer.publishIfNotRegressing(it) }
            if (retryNeeded && indicatorSettingsRevision.get() == rev) {
                scheduleIndicatorRecompute(_uiState.value.indicatorSettings)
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
            ?.takeIf { it.row.timeframe.equals(st.activeTimeframe.apiValue, ignoreCase = true) }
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

    fun placeQuickLimitOrder(side: OrderSide, limitPrice: Double): OrderActionResult {
        val st = _uiState.value
        val defaultLev = 3
        val feeFrac = defaultLev * (PaperPosition.DEFAULT_TAKER_FEE_RATE_PCT / 100.0)
        val maxSafeMargin = floor(st.account.freeEquityUsd / (1.0 + feeFrac)).coerceAtLeast(0.0)
        val quickMargin = if (maxSafeMargin >= 10.0) min(500.0, maxSafeMargin) else 500.0
        return executeOrder(
            side = side,
            orderType = OrderType.LIMIT,
            leverage = defaultLev,
            marginUsd = quickMargin,
            limitPrice = limitPrice,
            stopLossPrice = null,
            takeProfitPrice = null,
            entryTag = EntryTag.OTHER_DISCRETIONARY,
            note = "Crosshair quick limit"
        )
    }

    fun quickSetPositionSl(positionId: String, newSlPrice: Double): Boolean {
        val st = _uiState.value
        val pos = st.account.openPositions.firstOrNull { it.id == positionId } ?: return false
        val ok = paperEngine.updateSlTp(positionId, newSlPrice, pos.takeProfitPrice)
        _uiState.update {
            it.copy(
                statusMessage = if (ok) {
                    "${pos.side.label} SL set @ ${formatPriceShort(newSlPrice, st.priceDecimals)}"
                } else {
                    "Rejected: ${pos.side.label} SL must be ${if (pos.side == OrderSide.LONG) "below" else "above"} live price"
                }
            )
        }
        return ok
    }

    fun quickSetPositionTp(positionId: String, newTpPrice: Double): Boolean {
        val st = _uiState.value
        val pos = st.account.openPositions.firstOrNull { it.id == positionId } ?: return false
        val ok = paperEngine.updateSlTp(positionId, pos.stopLossPrice, newTpPrice)
        _uiState.update {
            it.copy(
                statusMessage = if (ok) {
                    "${pos.side.label} TP set @ ${formatPriceShort(newTpPrice, st.priceDecimals)}"
                } else {
                    "Rejected: ${pos.side.label} TP must be ${if (pos.side == OrderSide.LONG) "above" else "below"} live price"
                }
            )
        }
        return ok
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
        indicatorRebuildJob?.cancel()
        universeLoadJob?.cancel()
        tickConflation.stop()
        wsManager.stop()
        super.onCleared()
    }
}
