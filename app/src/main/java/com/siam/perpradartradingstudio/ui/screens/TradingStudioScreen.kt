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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.siam.perpradartradingstudio.data.harvest.HarvestZipExporter
import com.siam.perpradartradingstudio.data.model.OrderSide
import com.siam.perpradartradingstudio.data.model.Pane2Mode
import com.siam.perpradartradingstudio.data.model.Pane3Mode
import com.siam.perpradartradingstudio.data.model.RegimeShadeMode
import com.siam.perpradartradingstudio.data.model.Timeframe
import com.siam.perpradartradingstudio.data.model.WsConnectionState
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
import com.siam.perpradartradingstudio.ui.theme.TabularStyle
import com.siam.perpradartradingstudio.ui.viewmodel.StudioUiState
import com.siam.perpradartradingstudio.ui.viewmodel.TradingStudioViewModel
import kotlinx.coroutines.delay
import java.util.Locale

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
    var compactTab by remember { mutableIntStateOf(0) } // 0=Chart, 1=Execute (compact/phone portrait)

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
                pane2Mode = state.pane2Mode,
                pane3Mode = state.pane3Mode,
                tradeCount = state.harvestStatus.recordedTradesCount,
                baselineCount = state.harvestStatus.baselineBarCount,
                onOpenSymbolPicker = { showSymbolPicker = true },
                onSelectTimeframe = { tf -> viewModel.switchMarket(state.activeSymbol, tf) },
                onToggleRavv = { viewModel.toggleRavv() },
                onSelectRegimeShade = { viewModel.setRegimeShadeMode(it) },
                onSelectPane2 = { viewModel.setPane2Mode(it) },
                onSelectPane3 = { viewModel.setPane3Mode(it) },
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
                            ChartArea(state = state, viewModel = viewModel, modifier = Modifier.weight(1f).fillMaxWidth())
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
            settings = state.indicatorSettings,
            showRavvBarColors = state.showRavvBarColors,
            showIndicatorAxisPills = state.showIndicatorAxisPills,
            includeBtcContext = state.includeBtcContext,
            conflationCadenceMs = state.conflationCadenceMs,
            onApply = { updatedSettings, cadenceMs ->
                viewModel.setConflationCadenceMs(cadenceMs)
                viewModel.updateIndicatorSettings(updatedSettings)
            },
            onToggleRavvBarColors = { viewModel.toggleRavvBarColors() },
            onToggleIndicatorAxisPills = { viewModel.toggleIndicatorAxisPills() },
            onToggleBtcContext = { viewModel.toggleBtcContext() },
            onDismiss = { showSettingsDialog = false }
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
    modifier: Modifier = Modifier
) {
    var isScrolledAway by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // 1s clock tick driving the live candle countdown pill
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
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

    val activePos = state.activePositionForSymbol
    val priceLines = remember(activePos) {
        if (activePos == null) emptyList()
        else buildList {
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

    Box(modifier = modifier.background(AppBackground)) {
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
                oiStatus = state.oiStatus,
                priceLines = priceLines,
                tradeMarkers = tradeMarkers,
                crosshairOpenTimeMs = state.crosshairOpenTimeMs,
                crosshairPrice = state.crosshairPrice,
                returnToLatestToken = state.returnToLatestToken,
                countdownText = countdownText,
                onCrosshairChanged = { ts, p -> viewModel.updateCrosshair(ts, p) },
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

            // Compact top-left overlay legend (shows crosshair bar metrics when scrubbed)
            val chIdx = ChartCrosshairMath.resolveCandleIndex(candles, state.crosshairOpenTimeMs)
            val displayCandle = chIdx?.let { candles[it] } ?: candles.lastOrNull()
            val barMetrics = displayCandle?.let { ChartCrosshairMath.computeBarMetrics(it) }
            val lastRavv = state.chartBundle.ravv.lastOrNull()
            val adxTxt = lastRavv?.adx?.let { "%.1f".format(Locale.US, it) } ?: "—"
            val vwapTxt = lastRavv?.adxVwap?.let { formatPriceShort(it, state.priceDecimals) } ?: "—"
            val chgTxt = barMetrics?.changePct?.let { "%+.2f%%".format(Locale.US, it) } ?: "—"
            val tbTxt = barMetrics?.takerBuyPct?.let { "TB %.0f%%".format(Locale.US, it) } ?: ""

            Text(
                text = "P1 ${state.activeSymbol} ${state.activeTimeframe.label} ($chgTxt ${tbTxt.trim()}) · RAVV(${if (state.showRavv) "ON" else "OFF"}) ADX $adxTxt VWAP $vwapTxt",
                color = LightText.copy(alpha = 0.88f),
                fontSize = 10.sp,
                style = TabularStyle,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(DebugPanelBg.copy(alpha = 0.78f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )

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

@Composable
private fun TopWorkspaceBar(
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
    pane2Mode: Pane2Mode,
    pane3Mode: Pane3Mode,
    tradeCount: Int,
    baselineCount: Int,
    onOpenSymbolPicker: () -> Unit,
    onSelectTimeframe: (Timeframe) -> Unit,
    onToggleRavv: () -> Unit,
    onSelectRegimeShade: (RegimeShadeMode) -> Unit,
    onSelectPane2: (Pane2Mode) -> Unit,
    onSelectPane3: (Pane3Mode) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenJournal: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(DebugPanelBg)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(CardBackground)
                .border(1.dp, ElevatedBorder, RoundedCornerShape(8.dp))
                .clickable { onOpenSymbolPicker() }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(symbol, color = LightText, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
            Icon(Icons.Default.ArrowDropDown, contentDescription = "Switch symbol", tint = GrayText, modifier = Modifier.size(18.dp))
        }

        Column {
            Text(
                text = if (livePrice > 0.0) formatPriceShort(livePrice, priceDecimals) else "—",
                color = LightText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                style = TabularStyle
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "${if (change24hPct >= 0) "+" else ""}${"%.2f".format(Locale.US, change24hPct)}%",
                    color = if (change24hPct >= 0) GreenPositive else CoralNegative,
                    fontSize = 10.sp,
                    style = TabularStyle
                )
                fundingRatePct?.let {
                    Text(
                        text = "F ${"%+.4f".format(Locale.US, it)}%",
                        color = GrayText,
                        fontSize = 10.sp,
                        style = TabularStyle
                    )
                }
            }
        }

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
                    Text(tf.label, color = if (sel) Color.White else GrayText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        ChipToggle("RAVV", showRavv, onClick = onToggleRavv)
        EnumDropdownChip("Shade: ${regimeShadeMode.label}", RegimeShadeMode.entries, { it.label }, onSelectRegimeShade)
        EnumDropdownChip("P2: ${pane2Mode.label}", Pane2Mode.entries, { it.label }, onSelectPane2)
        EnumDropdownChip("P3: ${pane3Mode.label}", Pane3Mode.entries, { it.label }, onSelectPane3)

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
            Text("${wsState.label} · ${cadenceMs}ms", color = GrayText, fontSize = 9.sp, style = TabularStyle)
        }

        IconButton(onClick = onOpenSettings, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Default.Tune, contentDescription = "Indicator settings", tint = LightText, modifier = Modifier.size(18.dp))
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(AccentBlue.copy(alpha = 0.22f))
                .border(1.dp, AccentBlue.copy(alpha = 0.6f), RoundedCornerShape(7.dp))
                .clickable { onOpenJournal() }
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(Icons.Default.History, contentDescription = "Journal & Export", tint = LightText, modifier = Modifier.size(14.dp))
            Text("ML $tradeCount/$baselineCount", color = LightText, fontSize = 10.sp, fontWeight = FontWeight.Bold, style = TabularStyle)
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
            HudBadge("RAW", "%.2f%%".format(Locale.US, it.rawMovePct), if (it.isRising) RavvBrightGreen else CoralNegative)
        }
        tsi?.let {
            val tsiCol = when {
                it.tsi >= 80.0 -> RavvBrightGreen
                it.tsi >= 60.0 -> Color(0xFFB2FF59)
                it.tsi >= 40.0 -> Color(0xFFFFEB3B)
                else -> CoralNegative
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
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(CardBackground)
                .border(1.dp, ElevatedBorder, RoundedCornerShape(5.dp))
                .clickable { expanded = true }
                .padding(horizontal = 7.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = LightText, fontSize = 10.sp, fontWeight = FontWeight.Medium)
            Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = GrayText, modifier = Modifier.size(14.dp))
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
