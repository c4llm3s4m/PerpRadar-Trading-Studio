package com.siam.perpradartradingstudio.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.siam.perpradartradingstudio.data.harvest.HarvestZipExporter
import com.siam.perpradartradingstudio.data.model.IndicatorSettingsTab
import com.siam.perpradartradingstudio.data.model.OrderSide
import com.siam.perpradartradingstudio.data.model.Pane2Mode
import com.siam.perpradartradingstudio.data.model.Pane3Mode
import com.siam.perpradartradingstudio.data.model.RegimeShadeMode
import com.siam.perpradartradingstudio.data.model.Timeframe
import com.siam.perpradartradingstudio.data.model.WsConnectionState
import com.siam.perpradartradingstudio.data.model.parseColorHexToArgb
import com.siam.perpradartradingstudio.ui.chart.ChartCrosshairMath
import com.siam.perpradartradingstudio.ui.chart.HorizontalPriceLine
import com.siam.perpradartradingstudio.ui.chart.TradeChartMarker
import com.siam.perpradartradingstudio.ui.chart.TradeMarkerKind
import com.siam.perpradartradingstudio.ui.chart.TradingChartCanvas
import com.siam.perpradartradingstudio.ui.chart.formatCandleCountdown
import com.siam.perpradartradingstudio.ui.chart.formatPriceShort
import com.siam.perpradartradingstudio.ui.chart.mergeChartCandlesWithLiveTick
import com.siam.perpradartradingstudio.ui.components.ExecutionPanel
import com.siam.perpradartradingstudio.ui.components.HarvestJournalSheet
import com.siam.perpradartradingstudio.ui.components.IndicatorSettingsDialog
import com.siam.perpradartradingstudio.ui.components.SymbolPickerDialog
import com.siam.perpradartradingstudio.ui.theme.AccentBlue
import com.siam.perpradartradingstudio.ui.theme.AmberWarning
import com.siam.perpradartradingstudio.ui.theme.AppBackground
import com.siam.perpradartradingstudio.ui.theme.CardBackground
import com.siam.perpradartradingstudio.ui.theme.CoralNegative
import com.siam.perpradartradingstudio.ui.theme.CyanAbsorption
import com.siam.perpradartradingstudio.ui.theme.DebugPanelBg
import com.siam.perpradartradingstudio.ui.theme.ElevatedBorder
import com.siam.perpradartradingstudio.ui.theme.GrayText
import com.siam.perpradartradingstudio.ui.theme.GreenPositive
import com.siam.perpradartradingstudio.ui.theme.LightText
import com.siam.perpradartradingstudio.ui.theme.MutedText
import com.siam.perpradartradingstudio.ui.theme.RavvBrightGreen
import com.siam.perpradartradingstudio.ui.theme.SkyExit
import com.siam.perpradartradingstudio.ui.theme.TabularStyle
import com.siam.perpradartradingstudio.ui.viewmodel.StudioUiState
import com.siam.perpradartradingstudio.ui.viewmodel.TradingStudioViewModel
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun TradingStudioScreen(
    viewModel: TradingStudioViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showSymbolPicker by remember { mutableStateOf(false) }
    var showJournalSheet by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var settingsInitialTab by remember { mutableStateOf(IndicatorSettingsTab.RAVV) }
    var compactTab by remember { mutableIntStateOf(0) } // 0=Chart, 1=Execute (compact/phone portrait)

    fun openSettingsTab(tab: IndicatorSettingsTab) {
        settingsInitialTab = tab
        showSettingsDialog = true
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusMessage()
    }

    Scaffold(
        containerColor = AppBackground,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(AppBackground)
        ) {
            TopWorkspaceBar(
                symbol = state.activeSymbol,
                livePrice = state.livePrice,
                priceDecimals = state.priceDecimals,
                change24hPct = state.change24hPct,
                fundingRatePct = state.fundingRatePct,
                activeTimeframe = state.activeTimeframe,
                wsState = state.wsState,
                cadenceMs = state.conflationCadenceMs,
                showRavv = state.showRavv,
                regimeShadeMode = state.regimeShadeMode,
                showPane2 = state.showPane2,
                showPane3 = state.showPane3,
                pane2Mode = state.pane2Mode,
                pane3Mode = state.pane3Mode,
                crosshairLockEnabled = state.crosshairLockEnabled,
                crosshairMagnetEnabled = state.crosshairMagnetEnabled,
                tradeCount = state.harvestStatus.recordedTradesCount,
                baselineCount = state.harvestStatus.baselineBarCount,
                onOpenSymbolPicker = { showSymbolPicker = true },
                onSelectTimeframe = { tf -> viewModel.switchMarket(state.activeSymbol, tf) },
                onToggleRavv = { viewModel.toggleRavv() },
                onSelectRegimeShade = { viewModel.setRegimeShadeMode(it) },
                onSelectPane2 = { viewModel.setPane2Mode(it) },
                onSelectPane3 = { viewModel.setPane3Mode(it) },
                onToggleCrosshairLock = { viewModel.toggleCrosshairLock() },
                onToggleCrosshairMagnet = { viewModel.toggleCrosshairMagnet() },
                onOpenSettings = { showSettingsDialog = true },
                onOpenJournal = { showJournalSheet = true }
            )

            LiveTelemetryStrip(state = state)

            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val isWideTablet = maxWidth >= 840.dp
                if (isWideTablet) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        ChartArea(
                            state = state,
                            viewModel = viewModel,
                            onOpenSettingsTab = ::openSettingsTab,
                            modifier = Modifier.weight(0.73f).fillMaxHeight()
                        )
                        Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(ElevatedBorder))
                        ExecutionPanel(
                            symbol = state.activeSymbol,
                            livePrice = state.markPrice?.takeIf { it > 0.0 } ?: state.livePrice,
                            priceDecimals = state.priceDecimals,
                            account = state.account,
                            activePosition = state.activePositionForSymbol,
                            isLoadingChart = state.isLoadingChart,
                            openPositionsForSymbol = state.openPositionsForSymbol,
                            otherOpenPositions = state.otherSymbolOpenPositions,
                            onSwitchSymbol = { sym -> viewModel.switchMarket(sym, state.activeTimeframe) },
                            onExecuteOrder = { side, type, lev, margin, lim, sl, tp, tag, note ->
                                viewModel.executeOrder(side, type, lev, margin, lim, sl, tp, tag, note) !is
                                    com.siam.perpradartradingstudio.data.trading.OrderActionResult.Rejected
                            },
                            onUpdateSlTp = { id, sl, tp -> viewModel.updateSlTp(id, sl, tp) },
                            onClosePosition = { id, tag, frac -> viewModel.closePosition(id, tag, frac) },
                            onCancelLimitOrder = { viewModel.cancelLimitOrder(it) },
                            onResetAccount = { viewModel.resetPaperAccount() },
                            modifier = Modifier.weight(0.27f).fillMaxHeight()
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(DebugPanelBg)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("3-Pane Chart" to 0, "Trade & Position" to 1).forEach { (lbl, idx) ->
                                val sel = compactTab == idx
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (sel) AccentBlue.copy(alpha = 0.25f) else CardBackground)
                                        .clickable { compactTab = idx }
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(lbl, color = if (sel) LightText else GrayText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        if (compactTab == 0) {
                            ChartArea(
                                state = state,
                                viewModel = viewModel,
                                onOpenSettingsTab = ::openSettingsTab,
                                modifier = Modifier.weight(1f).fillMaxWidth()
                            )
                        } else {
                            ExecutionPanel(
                                symbol = state.activeSymbol,
                                livePrice = state.markPrice?.takeIf { it > 0.0 } ?: state.livePrice,
                                priceDecimals = state.priceDecimals,
                                account = state.account,
                                activePosition = state.activePositionForSymbol,
                                isLoadingChart = state.isLoadingChart,
                                openPositionsForSymbol = state.openPositionsForSymbol,
                                otherOpenPositions = state.otherSymbolOpenPositions,
                                onSwitchSymbol = { sym -> viewModel.switchMarket(sym, state.activeTimeframe) },
                                onExecuteOrder = { side, type, lev, margin, lim, sl, tp, tag, note ->
                                    viewModel.executeOrder(side, type, lev, margin, lim, sl, tp, tag, note) !is
                                        com.siam.perpradartradingstudio.data.trading.OrderActionResult.Rejected
                                },
                                onUpdateSlTp = { id, sl, tp -> viewModel.updateSlTp(id, sl, tp) },
                                onClosePosition = { id, tag, frac -> viewModel.closePosition(id, tag, frac) },
                                onCancelLimitOrder = { viewModel.cancelLimitOrder(it) },
                                onResetAccount = { viewModel.resetPaperAccount() },
                                modifier = Modifier.weight(1f).fillMaxWidth()
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSymbolPicker) {
        SymbolPickerDialog(
            symbols = state.availableSymbols,
            activeSymbol = state.activeSymbol,
            onSelect = { sym -> viewModel.switchMarket(sym, state.activeTimeframe) },
            onDismiss = { showSymbolPicker = false }
        )
    }

    if (showSettingsDialog) {
        IndicatorSettingsDialog(
            initialTab = settingsInitialTab,
            indicatorSettings = state.indicatorSettings,
            chartPaneSettings = state.chartPaneSettings,
            onIndicatorSettingsChange = { viewModel.updateIndicatorSettings(it) },
            onChartPaneSettingsChange = { viewModel.updateChartPaneSettings(it) },
            onResetTab = { viewModel.resetSettingsTab(it) },
            onDismiss = { showSettingsDialog = false },
            onActiveTabChanged = { settingsInitialTab = it }
        )
    }

    if (showJournalSheet) {
        HarvestJournalSheet(
            status = state.harvestStatus,
            records = state.harvestRecords,
            onExportZip = {
                viewModel.exportMlZip { result ->
                    val shareIntent = HarvestZipExporter.buildShareIntent(context, result.zipFile)
                    runCatching { context.startActivity(android.content.Intent.createChooser(shareIntent, "Export ML Bundle")) }
                }
            },
            onDismiss = { showJournalSheet = false }
        )
    }
}

@Composable
private fun ChartArea(
    state: StudioUiState,
    viewModel: TradingStudioViewModel,
    onOpenSettingsTab: (IndicatorSettingsTab) -> Unit,
    modifier: Modifier = Modifier
) {
    var isScrolledAway by remember { mutableStateOf(false) }
    var hasPendingMeasure by remember { mutableStateOf(false) }
    var quickOrderMenu by remember { mutableStateOf<Pair<Double, Offset>?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // 1s clock tick driving the live candle countdown pill
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(state.activeSymbol, state.activeTimeframe) {
        quickOrderMenu = null
    }

    LaunchedEffect(state.crosshairOpenTimeMs) {
        if (state.crosshairOpenTimeMs == null) {
            quickOrderMenu = null
        }
    }

    // Consume ViewModel-owned conflated live tick (atomic with state.livePrice and preserved
    // across compact tab switches & recompositions) without letting stale ticks revert REST bars.
    val activeLiveTick = state.liveChartTick?.takeIf { tick ->
        tick.symbol == state.activeSymbol &&
            (tick.timeframe.isEmpty() || tick.timeframe.equals(state.activeTimeframe.apiValue, ignoreCase = true))
    }
    val candles = remember(state.chartBundle.candles, activeLiveTick) {
        mergeChartCandlesWithLiveTick(state.chartBundle.candles, activeLiveTick)
    }

    val trailingCloseMs = candles.lastOrNull()?.takeIf { !it.isClosed }?.closeTimeMs
    val remainingMs = trailingCloseMs?.let { it - nowMs } ?: 0L
    val countdownText = if (remainingMs > 0L) formatCandleCountdown(remainingMs) else null

    val effectiveLivePrice = state.markPrice?.takeIf { it > 0.0 }
        ?: state.livePrice.takeIf { it > 0.0 }
        ?: candles.lastOrNull()?.close?.takeIf { it > 0.0 }

    val activePos = state.activePositionForSymbol
    val symbolPendingOrders = remember(state.account.pendingOrders, state.activeSymbol) {
        state.account.pendingOrders.filter { it.symbol == state.activeSymbol }
    }
    val priceLines = remember(activePos, symbolPendingOrders) {
        buildList {
            if (activePos != null) {
                add(
                    HorizontalPriceLine(
                        id = "ENTRY",
                        label = "ENTRY ${activePos.side.label} ${activePos.leverage}x",
                        price = activePos.entryPrice,
                        color = AccentBlue,
                        dashed = false,
                        draggable = false
                    )
                )
                activePos.stopLossPrice?.let { sl ->
                    add(
                        HorizontalPriceLine(
                            id = "SL",
                            label = "SL",
                            price = sl,
                            color = CoralNegative,
                            dashed = true,
                            draggable = true
                        )
                    )
                }
                activePos.takeProfitPrice?.let { tp ->
                    add(
                        HorizontalPriceLine(
                            id = "TP",
                            label = "TP",
                            price = tp,
                            color = GreenPositive,
                            dashed = true,
                            draggable = true
                        )
                    )
                }
                add(
                    HorizontalPriceLine(
                        id = "LIQ",
                        label = "LIQ",
                        price = activePos.liquidationPrice,
                        color = AmberWarning,
                        dashed = true,
                        draggable = false
                    )
                )
            }
            for (ord in symbolPendingOrders) {
                add(
                    HorizontalPriceLine(
                        id = "LIM_${ord.id}",
                        label = "LIM ${ord.side.label.take(1)}",
                        price = ord.limitPrice,
                        color = if (ord.side == OrderSide.LONG) GreenPositive.copy(alpha = 0.85f) else CoralNegative.copy(alpha = 0.85f),
                        dashed = true,
                        draggable = false
                    )
                )
            }
        }
    }

    // Historical & active trade markers keyed strictly by owning candle openTimeMs
    val tradeMarkers = remember(candles, activePos, state.account.closedPositions, state.activeSymbol) {
        if (candles.isEmpty()) emptyList()
        else buildList {
            val relevant = (state.account.closedPositions + listOfNotNull(activePos))
                .filter { it.symbol == state.activeSymbol }
            for (tr in relevant) {
                val entryOpenMs = ChartCrosshairMath.findOwningCandleOpenTimeMs(candles, tr.entryExecutionTimeMs)
                if (entryOpenMs != null) {
                    add(
                        TradeChartMarker(
                            openTimeMs = entryOpenMs,
                            label = "${tr.side.label.take(1)} ${tr.entryTag.name.take(4)}",
                            kind = if (tr.side == OrderSide.LONG) TradeMarkerKind.ENTRY_LONG else TradeMarkerKind.ENTRY_SHORT
                        )
                    )
                }
                tr.closedAtMs?.let { closedMs ->
                    val exitOpenMs = ChartCrosshairMath.findOwningCandleOpenTimeMs(candles, closedMs)
                    if (exitOpenMs != null) {
                        add(
                            TradeChartMarker(
                                openTimeMs = exitOpenMs,
                                label = "X ${tr.exitTag?.name?.take(3).orEmpty()}",
                                kind = if (tr.realizedNetPnlUsd >= 0.0) TradeMarkerKind.EXIT_PROFIT else TradeMarkerKind.EXIT_LOSS
                            )
                        )
                    }
                }
            }
        }
    }

    val showClear = ChartCrosshairMath.shouldShowClearButton(
        hasSelection = state.measureRange != null,
        hasPendingRange = hasPendingMeasure,
        hasCrosshair = state.crosshairOpenTimeMs != null
    )

    Column(modifier = modifier.background(AppBackground)) {
        ChartToolbarStrip(
            crosshairLockEnabled = state.crosshairLockEnabled,
            crosshairMagnetEnabled = state.crosshairMagnetEnabled,
            measureModeEnabled = state.measureModeEnabled,
            showClear = showClear,
            onToggleCrosshairLock = { viewModel.toggleCrosshairLock() },
            onToggleMagnet = { viewModel.toggleCrosshairMagnet() },
            onToggleMeasure = {
                quickOrderMenu = null
                viewModel.toggleMeasureMode()
            },
            onClear = {
                quickOrderMenu = null
                hasPendingMeasure = false
                viewModel.clearChartAnnotations()
            }
        )
        HorizontalDivider(color = ElevatedBorder, thickness = 0.5.dp)

        Box(modifier = Modifier.weight(1f).fillMaxWidth().background(AppBackground)) {
            if (candles.isNotEmpty()) {
                TradingChartCanvas(
                    candles = candles,
                    bundle = state.chartBundle,
                    pricePrecision = state.priceDecimals,
                    showRavv = state.showRavv,
                    showRavvBarColors = state.showRavvBarColors,
                    showIndicatorAxisPills = state.showIndicatorAxisPills,
                    regimeShadeMode = state.regimeShadeMode,
                    pane2Mode = state.pane2Mode,
                    pane3Mode = state.pane3Mode,
                    indicatorSettings = state.indicatorSettings,
                    chartPaneSettings = state.chartPaneSettings,
                    oiStatus = state.oiStatus,
                    priceLines = priceLines,
                    tradeMarkers = tradeMarkers,
                    crosshairOpenTimeMs = state.crosshairOpenTimeMs,
                    crosshairPrice = state.crosshairPrice,
                    crosshairPane = state.crosshairPane,
                    crosshairSubPaneValue = state.crosshairSubPaneValue,
                    crosshairMagnetEnabled = state.crosshairMagnetEnabled,
                    crosshairLockEnabled = state.crosshairLockEnabled,
                    measureModeEnabled = state.measureModeEnabled,
                    measureRange = state.measureRange,
                    livePrice = effectiveLivePrice,
                    returnToLatestToken = state.returnToLatestToken,
                    clearAnnotationsToken = state.clearAnnotationsToken,
                    countdownText = countdownText,
                    onCrosshairChanged = { ts, p, pane, subVal ->
                        quickOrderMenu = null
                        viewModel.updateCrosshair(ts, p, pane, subVal)
                    },
                    onMeasureRangeChanged = { range -> viewModel.updateMeasureRange(range) },
                    onPendingMeasureChanged = { pending -> hasPendingMeasure = pending },
                    onQuickOrderBadgeTapped = { price, anchorPx ->
                        quickOrderMenu = price to anchorPx
                    },
                    onPaneHeaderTapped = { pane ->
                        onOpenSettingsTab(
                            TradingStudioViewModel.resolveSettingsTabForPane(
                                pane = pane,
                                pane2Mode = state.pane2Mode,
                                pane3Mode = state.pane3Mode
                            )
                        )
                    },
                    onPriceLineDragEnd = { id, finalPrice ->
                        val pos = activePos ?: return@TradingChartCanvas
                        when (id) {
                            "SL" -> viewModel.updateSlTp(pos.id, finalPrice, pos.takeProfitPrice)
                            "TP" -> viewModel.updateSlTp(pos.id, pos.stopLossPrice, finalPrice)
                        }
                    },
                    onScrolledAwayChanged = { isScrolledAway = it },
                    modifier = Modifier.fillMaxSize()
                )

                // Compact top-left overlay legend (tappable pill -> jumps directly to RAVV Settings tab)
                val chIdx = ChartCrosshairMath.resolveCandleIndex(candles, state.crosshairOpenTimeMs)
                val displayCandle = chIdx?.let { candles[it] } ?: candles.lastOrNull()
                val barMetrics = displayCandle?.let { ChartCrosshairMath.computeBarMetrics(it) }
                val displayRavv = if (chIdx != null && displayCandle != null) {
                    ChartCrosshairMath.resolveAlignedItemByTime(
                        items = state.chartBundle.ravv,
                        preferredIdx = chIdx,
                        targetOpenTimeMs = displayCandle.openTimeMs
                    ) { it.openTimeMs }
                } else {
                    state.chartBundle.ravv.lastOrNull()
                }
                val adxTxt = displayRavv?.adx?.let { "%.1f".format(Locale.US, it) } ?: "—"
                val vwapTxt = displayRavv?.adxVwap?.let { formatPriceShort(it, state.priceDecimals) } ?: "—"
                val chgTxt = barMetrics?.changePct?.let { "%+.2f%%".format(Locale.US, it) } ?: "—"
                val tbTxt = barMetrics?.takerBuyPct?.let { " TB %.0f%%".format(Locale.US, it) } ?: ""

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 8.dp, end = 100.dp, top = 3.dp, bottom = 3.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(DebugPanelBg.copy(alpha = 0.84f))
                        .border(1.dp, ElevatedBorder, RoundedCornerShape(5.dp))
                        .clickable { onOpenSettingsTab(IndicatorSettingsTab.RAVV) }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "P1 ${state.activeSymbol} ${state.activeTimeframe.label} ($chgTxt$tbTxt) · RAVV(${if (state.showRavv) "ON" else "OFF"}) ADX $adxTxt VWAP $vwapTxt",
                        color = LightText.copy(alpha = 0.92f),
                        fontSize = 10.sp,
                        style = TabularStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "RAVV Settings",
                        tint = SkyExit,
                        modifier = Modifier.size(12.dp)
                    )
                }

                // Contextual `+` Quick-Order menu anchored right beside the crosshair price pill
                val activeMenu = quickOrderMenu
                if (activeMenu != null) {
                    val (menuPrice, anchorPx) = activeMenu
                    val formattedPrice = formatPriceShort(menuPrice, state.priceDecimals)
                    val pctVsLive = effectiveLivePrice?.let { ChartCrosshairMath.computePctFromLivePrice(menuPrice, it) }
                    val refCurrent = activePos?.currentPrice?.takeIf { it > 0.0 } ?: effectiveLivePrice ?: 0.0
                    val slValid = activePos != null && refCurrent > 0.0 && (
                        (activePos.side == OrderSide.LONG && menuPrice < refCurrent) ||
                            (activePos.side == OrderSide.SHORT && menuPrice > refCurrent)
                        )
                    val tpValid = activePos != null && refCurrent > 0.0 && (
                        (activePos.side == OrderSide.LONG && menuPrice > refCurrent) ||
                            (activePos.side == OrderSide.SHORT && menuPrice < refCurrent)
                        )

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(anchorPx.x.roundToInt(), anchorPx.y.roundToInt()) }
                            .size(1.dp)
                    ) {
                        DropdownMenu(
                            expanded = true,
                            onDismissRequest = { quickOrderMenu = null },
                            containerColor = CardBackground
                        ) {
                            DropdownMenuItem(
                                text = {
                                    val deltaStr = pctVsLive?.let { " (${"%+.2f%%".format(Locale.US, it)})" }.orEmpty()
                                    Text(
                                        text = "${state.activeSymbol} @ $formattedPrice$deltaStr",
                                        color = GrayText,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        style = TabularStyle
                                    )
                                },
                                enabled = false,
                                onClick = {}
                            )
                            HorizontalDivider(color = ElevatedBorder, thickness = 0.5.dp)
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Limit LONG @ $formattedPrice",
                                        color = GreenPositive,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        style = TabularStyle
                                    )
                                },
                                onClick = {
                                    quickOrderMenu = null
                                    viewModel.placeQuickLimitOrder(OrderSide.LONG, menuPrice)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Limit SHORT @ $formattedPrice",
                                        color = CoralNegative,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        style = TabularStyle
                                    )
                                },
                                onClick = {
                                    quickOrderMenu = null
                                    viewModel.placeQuickLimitOrder(OrderSide.SHORT, menuPrice)
                                }
                            )
                            if (activePos != null) {
                                HorizontalDivider(color = ElevatedBorder, thickness = 0.5.dp)
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = "Set SL @ $formattedPrice",
                                                color = if (slValid) CoralNegative else GrayText,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                style = TabularStyle
                                            )
                                            if (!slValid) {
                                                Text(
                                                    text = "${activePos.side.label} SL must be ${if (activePos.side == OrderSide.LONG) "<" else ">"} live",
                                                    color = MutedText,
                                                    fontSize = 9.sp
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        quickOrderMenu = null
                                        viewModel.quickSetPositionSl(activePos.id, menuPrice)
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = "Set TP @ $formattedPrice",
                                                color = if (tpValid) GreenPositive else GrayText,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                style = TabularStyle
                                            )
                                            if (!tpValid) {
                                                Text(
                                                    text = "${activePos.side.label} TP must be ${if (activePos.side == OrderSide.LONG) ">" else "<"} live",
                                                    color = MutedText,
                                                    fontSize = 9.sp
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        quickOrderMenu = null
                                        viewModel.quickSetPositionTp(activePos.id, menuPrice)
                                    }
                                )
                            }
                        }
                    }
                }

                // Floating "Latest →" pill (ported from DMIATRL2 ChartScreen.kt)
                if (isScrolledAway) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = DebugPanelBg.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, CyanAbsorption),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 74.dp, bottom = 26.dp)
                            .clickable { viewModel.requestReturnToLatest() }
                    ) {
                        Text(
                            text = "Latest →",
                            color = CyanAbsorption,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            if (state.isLoadingChart) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(color = AccentBlue)
                    Text("Connecting Binance USD-M Futures (${state.activeSymbol})…", color = GrayText, fontSize = 12.sp)
                }
            } else if (state.errorMessage != null && candles.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Feed Error: ${state.errorMessage}", color = CoralNegative, fontSize = 12.sp)
                    Text(
                        "Tap Retry",
                        color = AccentBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(CardBackground)
                            .clickable { viewModel.switchMarket(state.activeSymbol, state.activeTimeframe) }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChartToolbarStrip(
    crosshairLockEnabled: Boolean,
    crosshairMagnetEnabled: Boolean,
    measureModeEnabled: Boolean,
    showClear: Boolean,
    onToggleCrosshairLock: () -> Unit,
    onToggleMagnet: () -> Unit,
    onToggleMeasure: () -> Unit,
    onClear: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF14161B))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ChartToolButton(
            icon = if (crosshairLockEnabled) Icons.Default.Lock else Icons.Default.LockOpen,
            label = "Crosshair Lock",
            active = crosshairLockEnabled,
            activeColor = CyanAbsorption,
            onClick = onToggleCrosshairLock
        )
        ChartToolButton(
            icon = Icons.Default.MyLocation,
            label = "Magnet",
            active = crosshairMagnetEnabled,
            activeColor = AmberWarning,
            onClick = onToggleMagnet
        )
        ChartToolButton(
            icon = Icons.Default.Straighten,
            label = "Range",
            active = measureModeEnabled,
            activeColor = AccentBlue,
            onClick = onToggleMeasure
        )
        if (showClear) {
            ChartToolButton(
                icon = Icons.Default.Close,
                label = "Clear",
                active = true,
                activeColor = CoralNegative,
                onClick = onClear
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        val hint = when {
            measureModeEnabled -> "Drag or tap 2 bars to measure · Pinch zooms"
            crosshairLockEnabled -> "Single-finger drag scrubs · Pinch zooms"
            else -> "Hold 200ms or tap to inspect · Drag to pan"
        }
        Text(
            text = hint,
            color = MutedText,
            fontSize = 9.sp
        )
    }
}

@Composable
private fun ChartToolButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (active) activeColor.copy(alpha = 0.20f) else CardBackground)
            .border(1.dp, if (active) activeColor else ElevatedBorder, RoundedCornerShape(5.dp))
            .clickable { onClick() }
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) activeColor else GrayText,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = label,
            color = if (active) activeColor else GrayText,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
internal fun TopWorkspaceBar(
    symbol: String,
    livePrice: Double,
    priceDecimals: Int,
    change24hPct: Double,
    fundingRatePct: Double?,
    activeTimeframe: Timeframe,
    wsState: WsConnectionState,
    cadenceMs: Long,
    showRavv: Boolean,
    regimeShadeMode: RegimeShadeMode,
    showPane2: Boolean,
    showPane3: Boolean,
    pane2Mode: Pane2Mode,
    pane3Mode: Pane3Mode,
    crosshairLockEnabled: Boolean,
    crosshairMagnetEnabled: Boolean,
    tradeCount: Int,
    baselineCount: Int,
    onOpenSymbolPicker: () -> Unit,
    onSelectTimeframe: (Timeframe) -> Unit,
    onToggleRavv: () -> Unit,
    onSelectRegimeShade: (RegimeShadeMode) -> Unit,
    onSelectPane2: (Pane2Mode) -> Unit,
    onSelectPane3: (Pane3Mode) -> Unit,
    onToggleCrosshairLock: () -> Unit,
    onToggleCrosshairMagnet: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenJournal: () -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .background(DebugPanelBg)
    ) {
        val isCompactWidth = maxWidth < 600.dp
        val priceText = if (livePrice > 0.0) formatPriceShort(livePrice, priceDecimals) else "—"
        val changeText = "${if (change24hPct >= 0) "+" else ""}${"%.2f".format(Locale.US, change24hPct)}%"
        val changeColor = if (change24hPct >= 0) GreenPositive else CoralNegative

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Left pinned: Symbol Picker + Live Price
            // Compact widths stack vertically & cap max width so long tickers (e.g. 1000PEPEUSDT)
            // never squeeze the middle scrollable control strip on 360dp portrait screens.
            if (isCompactWidth) {
                Column(
                    modifier = Modifier.widthIn(max = 136.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(CardBackground)
                            .border(1.dp, ElevatedBorder, RoundedCornerShape(6.dp))
                            .clickable { onOpenSymbolPicker() }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = symbol,
                            color = LightText,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Icon(
                            Icons.Default.ArrowDropDown,
                            contentDescription = "Switch symbol",
                            tint = GrayText,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = priceText,
                            color = LightText,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            style = TabularStyle,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            text = changeText,
                            color = changeColor,
                            fontSize = 9.5.sp,
                            style = TabularStyle,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(CardBackground)
                            .border(1.dp, ElevatedBorder, RoundedCornerShape(8.dp))
                            .clickable { onOpenSymbolPicker() }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = symbol,
                            color = LightText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        Icon(
                            Icons.Default.ArrowDropDown,
                            contentDescription = "Switch symbol",
                            tint = GrayText,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Column {
                        Text(
                            text = priceText,
                            color = LightText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            style = TabularStyle,
                            maxLines = 1,
                            softWrap = false
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                text = changeText,
                                color = changeColor,
                                fontSize = 10.sp,
                                style = TabularStyle,
                                maxLines = 1,
                                softWrap = false
                            )
                            fundingRatePct?.let {
                                Text(
                                    text = "F ${"%+.4f".format(Locale.US, it)}%",
                                    color = GrayText,
                                    fontSize = 10.sp,
                                    style = TabularStyle,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            Box(modifier = Modifier.width(1.dp).height(24.dp).background(ElevatedBorder))

            // Middle scrollable controls: 1m..1h, RAVV, Shade, P2, P3, Crosshair Lock, Magnet, WS pill
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Timeframe.STUDIO_TABS.forEach { tf ->
                        val sel = tf == activeTimeframe
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (sel) AccentBlue else CardBackground)
                                .clickable { onSelectTimeframe(tf) }
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(
                                tf.label,
                                color = if (sel) Color.White else GrayText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                ChipToggle("RAVV", showRavv, onClick = onToggleRavv)
                EnumDropdownChip(
                    label = "Shade: ${regimeShadeMode.label}",
                    options = RegimeShadeMode.entries,
                    optionLabel = { it.label },
                    onSelect = onSelectRegimeShade
                )
                EnumDropdownChip(
                    label = if (showPane2) "P2: ${pane2Mode.label}" else "P2: Off",
                    options = Pane2Mode.entries,
                    optionLabel = { it.label },
                    dimmed = !showPane2,
                    onSelect = onSelectPane2
                )
                EnumDropdownChip(
                    label = if (showPane3) "P3: ${pane3Mode.label}" else "P3: Off",
                    options = Pane3Mode.entries,
                    optionLabel = { it.label },
                    dimmed = !showPane3,
                    onSelect = onSelectPane3
                )
                ChartToolButton(
                    icon = if (crosshairLockEnabled) Icons.Default.Lock else Icons.Default.LockOpen,
                    label = "Lock",
                    active = crosshairLockEnabled,
                    activeColor = CyanAbsorption,
                    onClick = onToggleCrosshairLock
                )
                ChartToolButton(
                    icon = Icons.Default.MyLocation,
                    label = "Magnet",
                    active = crosshairMagnetEnabled,
                    activeColor = AmberWarning,
                    onClick = onToggleCrosshairMagnet
                )

                val wsColor = when (wsState) {
                    WsConnectionState.CONNECTED -> RavvBrightGreen
                    WsConnectionState.CONNECTING, WsConnectionState.SUBSCRIBING, WsConnectionState.RECONNECTING -> AmberWarning
                    WsConnectionState.IDLE -> MutedText
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(CardBackground)
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(wsColor))
                    Text(
                        "${wsState.label} · ${cadenceMs}ms",
                        color = GrayText,
                        fontSize = 9.sp,
                        style = TabularStyle,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Box(modifier = Modifier.width(1.dp).height(24.dp).background(ElevatedBorder))

            // Right pinned: Indicator & Chart Settings icon button + Harvest/Journal icon button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(CardBackground)
                        .border(1.dp, ElevatedBorder, RoundedCornerShape(7.dp))
                        .clickable { onOpenSettings() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Indicator & Chart Settings",
                        tint = LightText,
                        modifier = Modifier.size(17.dp)
                    )
                }

                if (isCompactWidth) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(AccentBlue.copy(alpha = 0.22f))
                            .border(1.dp, AccentBlue.copy(alpha = 0.6f), RoundedCornerShape(7.dp))
                            .clickable { onOpenJournal() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = "Journal & Export (ML $tradeCount/$baselineCount)",
                            tint = LightText,
                            modifier = Modifier.size(16.dp)
                        )
                        if (tradeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(3.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(RavvBrightGreen)
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(AccentBlue.copy(alpha = 0.22f))
                            .border(1.dp, AccentBlue.copy(alpha = 0.6f), RoundedCornerShape(7.dp))
                            .clickable { onOpenJournal() }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = "Journal & Export",
                            tint = LightText,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "ML $tradeCount/$baselineCount",
                            color = LightText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            style = TabularStyle,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
    HorizontalDivider(color = ElevatedBorder, thickness = 1.dp)
}

@Composable
private fun LiveTelemetryStrip(state: StudioUiState) {
    val snap = state.latestTelemetry ?: return
    val row = snap.row
    val tsi = snap.tsi
    val rawInt = snap.rawIntensity

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF15171C))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HudBadge("STAGE", row.confirmedStage, if (row.confirmedStage.contains("BULL")) GreenPositive else if (row.confirmedStage.contains("BEAR")) CoralNegative else AmberWarning)
        HudBadge("S/T/I/C/TR", "${row.card8.structuralDirectionScore}/${row.card8.tacticalDirectionScore}/${row.card8.inventoryScore}/${row.card8.crowdingRiskScore}/${row.card8.tradeabilityScore}", LightText)
        HudBadge("OIΔ%", "%+.2f%%".format(Locale.US, row.card6.oiDeltaPercent), if (row.card6.oiDeltaPercent >= 0) GreenPositive else CoralNegative)
        HudBadge("OFΔ%", "%+.1f%%".format(Locale.US, row.card7.deltaPct), if (row.card7.deltaPct >= 0) GreenPositive else CoralNegative)
        HudBadge("EFFORT", "%.2fx".format(Locale.US, row.card7.debugState.effortRatio), CyanAbsorption)
        HudBadge("SMPE", "%.2f".format(Locale.US, row.card3.capitalRatio), CyanAbsorption)
        HudBadge("VALT", "%.2fx${if (row.valtState.isDeadMarket) " DEAD" else ""}".format(Locale.US, row.valtState.volScaleFactor), if (row.valtState.isDeadMarket) CoralNegative else GreenPositive)
        rawInt?.let {
            val rawCol = Color(
                parseColorHexToArgb(
                    if (it.isRising) state.indicatorSettings.rawRiseColorHex else state.indicatorSettings.rawFallColorHex,
                    if (it.isRising) 0xFF00E676L else 0xFFFF5252L
                )
            )
            HudBadge("RAW", "%.2f%%".format(Locale.US, it.rawMovePct), rawCol)
        }
        tsi?.let {
            val ind = state.indicatorSettings
            val tsiCol = when {
                it.tsi >= 80.0 -> Color(parseColorHexToArgb(ind.tsiStrongColorHex, 0xFF00E676L))
                it.tsi >= 60.0 -> Color(parseColorHexToArgb(ind.tsiModColorHex, 0xFFB2FF59L))
                it.tsi >= 40.0 -> Color(parseColorHexToArgb(ind.tsiNeutColorHex, 0xFFFFEB3BL))
                else -> Color(parseColorHexToArgb(ind.tsiDeadColorHex, 0xFFFF5252L))
            }
            HudBadge("TSI", "%.1f%% (%s)".format(Locale.US, it.tsi, it.statusText.split(" ").first()), tsiCol)
        }
        state.btcContextStage?.let { btc ->
            HudBadge("BTC", "$btc (${"%+.2f%%".format(Locale.US, state.btcContextChange24h ?: 0.0)})", GrayText)
        }
    }
    HorizontalDivider(color = ElevatedBorder, thickness = 0.5.dp)
}

@Composable
private fun HudBadge(label: String, value: String, valueColor: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = MutedText, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = valueColor, fontSize = 10.sp, fontWeight = FontWeight.Bold, style = TabularStyle)
    }
}

@Composable
private fun ChipToggle(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (active) GreenPositive.copy(alpha = 0.22f) else CardBackground)
            .border(1.dp, if (active) GreenPositive else ElevatedBorder, RoundedCornerShape(5.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Text(label, color = if (active) GreenPositive else GrayText, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun <T> EnumDropdownChip(
    label: String,
    options: List<T>,
    optionLabel: (T) -> String,
    dimmed: Boolean = false,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(if (dimmed) AppBackground else CardBackground)
                .border(1.dp, ElevatedBorder, RoundedCornerShape(5.dp))
                .clickable { expanded = true }
                .padding(horizontal = 7.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = if (dimmed) MutedText else LightText,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = if (dimmed) MutedText else GrayText, modifier = Modifier.size(14.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(optionLabel(opt), fontSize = 12.sp) },
                    onClick = {
                        onSelect(opt)
                        expanded = false
                    }
                )
            }
        }
    }
}
