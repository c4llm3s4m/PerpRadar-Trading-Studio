package com.siam.perpradartradingstudio.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.perpradartradingstudio.data.model.ChartAxisTimezone
import com.siam.perpradartradingstudio.data.model.ChartPaneSettings
import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.IndicatorSettingsTab
import com.siam.perpradartradingstudio.data.model.Pane2Mode
import com.siam.perpradartradingstudio.data.model.Pane3Mode
import com.siam.perpradartradingstudio.data.model.RavvPriceSource
import com.siam.perpradartradingstudio.data.model.RegimeShadeMode
import com.siam.perpradartradingstudio.data.model.ValtMoveMode
import com.siam.perpradartradingstudio.data.model.acceptHexColorInput
import com.siam.perpradartradingstudio.data.model.parseColorHexToArgb
import com.siam.perpradartradingstudio.data.model.sanitizeColorHex
import com.siam.perpradartradingstudio.ui.theme.AccentBlue
import com.siam.perpradartradingstudio.ui.theme.AmberWarning
import com.siam.perpradartradingstudio.ui.theme.AppBackground
import com.siam.perpradartradingstudio.ui.theme.CardBackground
import com.siam.perpradartradingstudio.ui.theme.CoralNegative
import com.siam.perpradartradingstudio.ui.theme.CyanAbsorption
import com.siam.perpradartradingstudio.ui.theme.DebugPanelBg
import com.siam.perpradartradingstudio.ui.theme.ElevatedBorder
import com.siam.perpradartradingstudio.ui.theme.GoldNeutral
import com.siam.perpradartradingstudio.ui.theme.GrayText
import com.siam.perpradartradingstudio.ui.theme.GreenPositive
import com.siam.perpradartradingstudio.ui.theme.LightText
import com.siam.perpradartradingstudio.ui.theme.MutedText
import com.siam.perpradartradingstudio.ui.theme.RavvBrightGreen
import com.siam.perpradartradingstudio.ui.theme.SkyExit
import java.util.Locale

private enum class IndicatorSubTab(val label: String) {
    INPUTS("Inputs"),
    STYLE("Style & Colors")
}

private val SWATCH_PALETTE = listOf(
    "#FFFFFF",
    "#00E676",
    "#B2FF59",
    "#FFEB3B",
    "#FF9800",
    "#FF5252",
    "#38BDF8",
    "#00E6FF",
    "#0055FF",
    "#A855F7",
    "#9CA3AF",
    "#B3FFAA00",
    "#E6FF5500",
    "#FFFF0000",
    "#B300FFAA",
    "#E600E6FF",
    "#FF0055FF",
)

/**
 * TradingView-style 4-tab Indicator & Chart Settings sheet with instant live chart preview,
 * per-tab Reset to Defaults, color presets + hex inputs, and local persistence wiring.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IndicatorSettingsDialog(
    initialTab: IndicatorSettingsTab = IndicatorSettingsTab.RAVV,
    indicatorSettings: IndicatorSettings,
    chartPaneSettings: ChartPaneSettings,
    onIndicatorSettingsChange: (IndicatorSettings) -> Unit,
    onChartPaneSettingsChange: (ChartPaneSettings) -> Unit,
    onResetTab: (IndicatorSettingsTab) -> Unit,
    onDismiss: () -> Unit,
    onActiveTabChanged: (IndicatorSettingsTab) -> Unit = {}
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = DebugPanelBg,
        contentColor = LightText,
        scrimColor = Color.Black.copy(alpha = 0.24f)
    ) {
        IndicatorSettingsSheetContent(
            initialTab = initialTab,
            indicatorSettings = indicatorSettings,
            chartPaneSettings = chartPaneSettings,
            onIndicatorSettingsChange = onIndicatorSettingsChange,
            onChartPaneSettingsChange = onChartPaneSettingsChange,
            onResetTab = onResetTab,
            onDismiss = onDismiss,
            onActiveTabChanged = onActiveTabChanged
        )
    }
}

@Composable
internal fun IndicatorSettingsSheetContent(
    initialTab: IndicatorSettingsTab = IndicatorSettingsTab.RAVV,
    indicatorSettings: IndicatorSettings,
    chartPaneSettings: ChartPaneSettings,
    onIndicatorSettingsChange: (IndicatorSettings) -> Unit,
    onChartPaneSettingsChange: (ChartPaneSettings) -> Unit,
    onResetTab: (IndicatorSettingsTab) -> Unit,
    onDismiss: () -> Unit,
    onActiveTabChanged: (IndicatorSettingsTab) -> Unit = {}
) {
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var subTab by remember { mutableStateOf(IndicatorSubTab.INPUTS) }
    var resetVersion by remember { mutableIntStateOf(0) }

    val density = LocalDensity.current
    val containerHeightPx = LocalWindowInfo.current.containerSize.height
    val containerHeightDp = with(density) { containerHeightPx.toDp() }
    // Keep chart preview visible above the sheet in portrait, while preventing footer clip on
    // short landscape screens or when the IME keyboard reduces available vertical space.
    val maxSheetHeight = if (containerHeightDp <= 480.dp) {
        (containerHeightDp * 0.80f).coerceAtLeast(220.dp)
    } else {
        (containerHeightDp * 0.56f).coerceIn(300.dp, 520.dp)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .heightIn(max = maxSheetHeight)
            .padding(horizontal = 14.dp)
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Indicator & Chart Settings",
                    color = LightText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(RavvBrightGreen.copy(alpha = 0.16f))
                        .border(1.dp, RavvBrightGreen.copy(alpha = 0.5f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text("LIVE PREVIEW", color = RavvBrightGreen, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Primary 4 Tabs: RAVV | TSI | Raw Int | Chart & Panes
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IndicatorSettingsTab.entries.forEach { tab ->
                    val sel = activeTab == tab
                    val accent = when (tab) {
                        IndicatorSettingsTab.RAVV -> RavvBrightGreen
                        IndicatorSettingsTab.TSI -> AmberWarning
                        IndicatorSettingsTab.RIT -> CyanAbsorption
                        IndicatorSettingsTab.CHART_PANES -> AccentBlue
                    }
                    Surface(
                        shape = RoundedCornerShape(7.dp),
                        color = if (sel) accent.copy(alpha = 0.20f) else CardBackground,
                        border = BorderStroke(1.dp, if (sel) accent else ElevatedBorder),
                        modifier = Modifier.clickable {
                            activeTab = tab
                            onActiveTabChanged(tab)
                        }
                    ) {
                        Text(
                            text = tab.label,
                            color = if (sel) accent else GrayText,
                            fontSize = 11.5.sp,
                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Sub-tabs (Inputs | Style & Colors) for indicator tabs
            if (activeTab != IndicatorSettingsTab.CHART_PANES) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IndicatorSubTab.entries.forEach { st ->
                        val sel = subTab == st
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (sel) SkyExit.copy(alpha = 0.18f) else AppBackground,
                            border = BorderStroke(1.dp, if (sel) SkyExit else ElevatedBorder),
                            modifier = Modifier.clickable { subTab = st }
                        ) {
                            Text(
                                text = st.label,
                                color = if (sel) SkyExit else GrayText,
                                fontSize = 10.5.sp,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = ElevatedBorder)

            // Tab Body (flex-weighted so Reset/Done footer never clips in landscape or with IME)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (activeTab) {
                    IndicatorSettingsTab.RAVV -> RavvTabContent(
                        subTab = subTab,
                        settings = indicatorSettings,
                        resetVersion = resetVersion,
                        onChange = onIndicatorSettingsChange
                    )

                    IndicatorSettingsTab.TSI -> TsiTabContent(
                        subTab = subTab,
                        settings = indicatorSettings,
                        paneSettings = chartPaneSettings,
                        resetVersion = resetVersion,
                        onChange = onIndicatorSettingsChange,
                        onPaneChange = onChartPaneSettingsChange
                    )

                    IndicatorSettingsTab.RIT -> RitTabContent(
                        subTab = subTab,
                        settings = indicatorSettings,
                        paneSettings = chartPaneSettings,
                        resetVersion = resetVersion,
                        onChange = onIndicatorSettingsChange,
                        onPaneChange = onChartPaneSettingsChange
                    )

                    IndicatorSettingsTab.CHART_PANES -> ChartAndPanesTabContent(
                        paneSettings = chartPaneSettings,
                        onPaneChange = onChartPaneSettingsChange
                    )
                }
            }

            HorizontalDivider(color = ElevatedBorder)

            // Footer: Per-tab Reset to Defaults + Done
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onResetTab(activeTab)
                        resetVersion++
                    },
                    border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.65f))
                ) {
                    Icon(
                        imageVector = Icons.Default.RestartAlt,
                        contentDescription = null,
                        tint = AmberWarning,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Reset ${activeTab.label}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AmberWarning,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)
                ) {
                    Text("Done", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
}

@Composable
private fun RavvTabContent(
    subTab: IndicatorSubTab,
    settings: IndicatorSettings,
    resetVersion: Int,
    onChange: (IndicatorSettings) -> Unit
) {
    if (subTab == IndicatorSubTab.INPUTS) {
        ToggleRow("Enabled on Chart", settings.ravvEnabled) {
            onChange(settings.copy(ravvEnabled = it))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LiveIntField(
                label = "ADX Len (2–100)",
                value = settings.ravvAdxLen,
                minValue = IndicatorSettings.MIN_ADX_LEN,
                maxValue = IndicatorSettings.MAX_ADX_LEN,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(ravvAdxLen = it)) },
                modifier = Modifier.weight(1f)
            )
            LiveDoubleField(
                label = "ADX Threshold (1–99)",
                value = settings.ravvAdxThreshold,
                minValue = IndicatorSettings.MIN_ADX_THRESHOLD,
                maxValue = IndicatorSettings.MAX_ADX_THRESHOLD,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(ravvAdxThreshold = it)) },
                modifier = Modifier.weight(1f)
            )
        }
        ChipSelectorRow(
            label = "Price Source",
            options = RavvPriceSource.entries,
            selected = settings.ravvPriceSource,
            labelOf = { it.label }
        ) { onChange(settings.copy(ravvPriceSource = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            LiveDoubleField(
                label = "Mult 1",
                value = settings.ravvMult1,
                minValue = IndicatorSettings.MIN_MULT,
                maxValue = IndicatorSettings.MAX_MULT,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(ravvMult1 = it)) },
                modifier = Modifier.weight(1f)
            )
            LiveDoubleField(
                label = "Mult 2",
                value = settings.ravvMult2,
                minValue = IndicatorSettings.MIN_MULT,
                maxValue = IndicatorSettings.MAX_MULT,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(ravvMult2 = it)) },
                modifier = Modifier.weight(1f)
            )
            LiveDoubleField(
                label = "Mult 3",
                value = settings.ravvMult3,
                minValue = IndicatorSettings.MIN_MULT,
                maxValue = IndicatorSettings.MAX_MULT,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(ravvMult3 = it)) },
                modifier = Modifier.weight(1f)
            )
        }
    } else {
        ToggleRow("Show Bands (U1–U3 / L1–L3)", settings.ravvShowBands) {
            onChange(settings.copy(ravvShowBands = it))
        }
        ToggleRow("Show Clouds (Execution Zones U2–U3 / L2–L3)", settings.ravvShowClouds) {
            onChange(settings.copy(ravvShowClouds = it))
        }
        ToggleRow("Show Labels (START / END)", settings.ravvShowLabels) {
            onChange(settings.copy(ravvShowLabels = it))
        }
        ToggleRow("Show Candle Colors (ADX >40 Cyan / <20 Gray)", settings.ravvShowCandleColors) {
            onChange(settings.copy(ravvShowCandleColors = it))
        }
        HorizontalDivider(color = ElevatedBorder)
        ColorSwatchHexRow("VWAP Line", settings.ravvVwapColorHex, resetVersion) {
            onChange(settings.copy(ravvVwapColorHex = it))
        }
        ColorSwatchHexRow("Upper 1", settings.ravvU1ColorHex, resetVersion) {
            onChange(settings.copy(ravvU1ColorHex = it))
        }
        ColorSwatchHexRow("Upper 2", settings.ravvU2ColorHex, resetVersion) {
            onChange(settings.copy(ravvU2ColorHex = it))
        }
        ColorSwatchHexRow("Upper 3", settings.ravvU3ColorHex, resetVersion) {
            onChange(settings.copy(ravvU3ColorHex = it))
        }
        ColorSwatchHexRow("Lower 1", settings.ravvL1ColorHex, resetVersion) {
            onChange(settings.copy(ravvL1ColorHex = it))
        }
        ColorSwatchHexRow("Lower 2", settings.ravvL2ColorHex, resetVersion) {
            onChange(settings.copy(ravvL2ColorHex = it))
        }
        ColorSwatchHexRow("Lower 3", settings.ravvL3ColorHex, resetVersion) {
            onChange(settings.copy(ravvL3ColorHex = it))
        }
    }
}

@Composable
private fun TsiTabContent(
    subTab: IndicatorSubTab,
    settings: IndicatorSettings,
    paneSettings: ChartPaneSettings,
    resetVersion: Int,
    onChange: (IndicatorSettings) -> Unit,
    onPaneChange: (ChartPaneSettings) -> Unit
) {
    if (subTab == IndicatorSubTab.INPUTS) {
        ToggleRow("Enabled on Chart", settings.tsiEnabled) {
            onChange(settings.copy(tsiEnabled = it))
        }
        PaneAssignmentStrip(
            inPane2 = paneSettings.showPane2 && (paneSettings.pane2Mode == Pane2Mode.TSI),
            inPane3 = paneSettings.showPane3 && (paneSettings.pane3Mode == Pane3Mode.TSI),
            onAssignPane2 = { onPaneChange(paneSettings.copy(showPane2 = true, pane2Mode = Pane2Mode.TSI)) },
            onAssignPane3 = { onPaneChange(paneSettings.copy(showPane3 = true, pane3Mode = Pane3Mode.TSI)) }
        )
        ChipSelectorRow(
            label = "Volatility Source",
            options = ValtMoveMode.entries,
            selected = settings.tsiVolSource,
            labelOf = { it.label },
            onSelect = { onChange(settings.copy(tsiVolSource = it)) }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LiveDoubleField(
                label = "Target Vol %",
                value = settings.tsiTargetVolPct,
                minValue = IndicatorSettings.MIN_POSITIVE_PCT,
                maxValue = IndicatorSettings.MAX_PCT,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(tsiTargetVolPct = it)) },
                modifier = Modifier.weight(1f)
            )
            LiveIntField(
                label = "VALT Period",
                value = settings.tsiValtPeriod,
                minValue = IndicatorSettings.MIN_PERIOD,
                maxValue = IndicatorSettings.MAX_PERIOD,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(tsiValtPeriod = it)) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LiveIntField(
                label = "ADX Len",
                value = settings.tsiAdxLen,
                minValue = IndicatorSettings.MIN_ADX_LEN,
                maxValue = IndicatorSettings.MAX_ADX_LEN,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(tsiAdxLen = it)) },
                modifier = Modifier.weight(1f)
            )
            LiveDoubleField(
                label = "ADX Threshold",
                value = settings.tsiAdxThreshold,
                minValue = IndicatorSettings.MIN_ADX_THRESHOLD,
                maxValue = IndicatorSettings.MAX_ADX_THRESHOLD,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(tsiAdxThreshold = it)) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LiveDoubleField(
                label = "Zone ATR Mult",
                value = settings.tsiZoneAtrMult,
                minValue = IndicatorSettings.MIN_MULT,
                maxValue = IndicatorSettings.MAX_MULT,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(tsiZoneAtrMult = it)) },
                modifier = Modifier.weight(1f)
            )
            LiveIntField(
                label = "OI Lookback",
                value = settings.tsiOiLookback,
                minValue = IndicatorSettings.MIN_PERIOD,
                maxValue = IndicatorSettings.MAX_PERIOD,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(tsiOiLookback = it)) },
                modifier = Modifier.weight(1f)
            )
        }
    } else {
        ToggleRow("Show 40 / 60 / 80 Threshold Lines", settings.tsiShowThresholds) {
            onChange(settings.copy(tsiShowThresholds = it))
        }
        HorizontalDivider(color = ElevatedBorder)
        ColorSwatchHexRow("Strong Tier (>= 80)", settings.tsiStrongColorHex, resetVersion) {
            onChange(settings.copy(tsiStrongColorHex = it))
        }
        ColorSwatchHexRow("Moderate Tier (>= 60)", settings.tsiModColorHex, resetVersion) {
            onChange(settings.copy(tsiModColorHex = it))
        }
        ColorSwatchHexRow("Neutral Tier (>= 40)", settings.tsiNeutColorHex, resetVersion) {
            onChange(settings.copy(tsiNeutColorHex = it))
        }
        ColorSwatchHexRow("Dead / Exhaustion (< 40)", settings.tsiDeadColorHex, resetVersion) {
            onChange(settings.copy(tsiDeadColorHex = it))
        }
    }
}

@Composable
private fun RitTabContent(
    subTab: IndicatorSubTab,
    settings: IndicatorSettings,
    paneSettings: ChartPaneSettings,
    resetVersion: Int,
    onChange: (IndicatorSettings) -> Unit,
    onPaneChange: (ChartPaneSettings) -> Unit
) {
    if (subTab == IndicatorSubTab.INPUTS) {
        ToggleRow("Enabled on Chart", settings.rawEnabled) {
            onChange(settings.copy(rawEnabled = it))
        }
        PaneAssignmentStrip(
            inPane2 = paneSettings.showPane2 && paneSettings.pane2Mode == Pane2Mode.RAW_INTENSITY,
            inPane3 = paneSettings.showPane3 && paneSettings.pane3Mode == Pane3Mode.RAW_INTENSITY,
            onAssignPane2 = { onPaneChange(paneSettings.copy(showPane2 = true, pane2Mode = Pane2Mode.RAW_INTENSITY)) },
            onAssignPane3 = { onPaneChange(paneSettings.copy(showPane3 = true, pane3Mode = Pane3Mode.RAW_INTENSITY)) }
        )
        ChipSelectorRow(
            label = "Volatility Source",
            options = ValtMoveMode.entries,
            selected = settings.rawVolSource,
            labelOf = { it.label },
            onSelect = { onChange(settings.copy(rawVolSource = it)) }
        )
        LiveIntField(
            label = "VALT Period (1–200)",
            value = settings.rawValtPeriod,
            minValue = IndicatorSettings.MIN_PERIOD,
            maxValue = IndicatorSettings.MAX_PERIOD,
            resetVersion = resetVersion,
            onValidValue = { onChange(settings.copy(rawValtPeriod = it)) },
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LiveDoubleField(
                label = "Min Floor %",
                value = settings.rawMinFloorPct,
                minValue = 0.0,
                maxValue = IndicatorSettings.MAX_PCT,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(rawMinFloorPct = it)) },
                modifier = Modifier.weight(1f)
            )
            LiveDoubleField(
                label = "High Target %",
                value = settings.rawHighTargetPct,
                minValue = IndicatorSettings.MIN_POSITIVE_PCT,
                maxValue = IndicatorSettings.MAX_PCT,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(rawHighTargetPct = it)) },
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            LiveDoubleField(
                label = "Spike Multiplier",
                value = settings.rawSpikeMult,
                minValue = IndicatorSettings.MIN_SPIKE_MULT,
                maxValue = IndicatorSettings.MAX_MULT,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(rawSpikeMult = it)) },
                modifier = Modifier.weight(1f)
            )
            LiveDoubleField(
                label = "Drop Multiplier",
                value = settings.rawDropMult,
                minValue = 0.0,
                maxValue = IndicatorSettings.MAX_DROP_MULT,
                resetVersion = resetVersion,
                onValidValue = { onChange(settings.copy(rawDropMult = it)) },
                modifier = Modifier.weight(1f)
            )
        }
    } else {
        ToggleRow("Show MA Yardstick Line", settings.rawShowMaLine) {
            onChange(settings.copy(rawShowMaLine = it))
        }
        ToggleRow("Show Threshold Lines (Floor / High Target)", settings.rawShowThresholds) {
            onChange(settings.copy(rawShowThresholds = it))
        }
        HorizontalDivider(color = ElevatedBorder)
        ColorSwatchHexRow("Rising Bars & Spikes", settings.rawRiseColorHex, resetVersion) {
            onChange(settings.copy(rawRiseColorHex = it))
        }
        ColorSwatchHexRow("Falling Bars & Drops", settings.rawFallColorHex, resetVersion) {
            onChange(settings.copy(rawFallColorHex = it))
        }
        ColorSwatchHexRow("MA Yardstick Line", settings.rawMaColorHex, resetVersion) {
            onChange(settings.copy(rawMaColorHex = it))
        }
    }
}

@Composable
private fun ChartAndPanesTabContent(
    paneSettings: ChartPaneSettings,
    onPaneChange: (ChartPaneSettings) -> Unit
) {
    SectionHeader("Axis & Crosshair")
    ToggleRow("Show Indicator Right-Axis Pills (RAVV & Sub-Panes)", paneSettings.showIndicatorAxisPills) {
        onPaneChange(paneSettings.copy(showIndicatorAxisPills = it))
    }
    ToggleRow("Crosshair Magnet (OHLC Snap)", paneSettings.crosshairMagnetEnabled) {
        onPaneChange(paneSettings.copy(crosshairMagnetEnabled = it))
    }
    ToggleRow("Crosshair Lock (Single-Finger Scrub Mode)", paneSettings.crosshairLockEnabled) {
        onPaneChange(paneSettings.copy(crosshairLockEnabled = it))
    }
    ChipSelectorRow(
        label = "Time Axis Timezone",
        options = ChartAxisTimezone.entries,
        selected = paneSettings.axisTimezone,
        labelOf = { it.label },
        onSelect = { onPaneChange(paneSettings.copy(axisTimezone = it)) }
    )

    HorizontalDivider(color = ElevatedBorder)
    SectionHeader("Pane 2 (OI + Flow) Series Visibility")
    Text(
        text = "Toggle individual series so incompatible scales do not crowd one axis.",
        color = MutedText,
        fontSize = 10.sp
    )
    SeriesToggleRow("OIΔ% (1-Bar Histogram)", GreenPositive, paneSettings.showOiDeltaHist) {
        onPaneChange(paneSettings.copy(showOiDeltaHist = it))
    }
    SeriesToggleRow("OI20% (20-Bar Trajectory)", SkyExit, paneSettings.showOi20Line) {
        onPaneChange(paneSettings.copy(showOi20Line = it))
    }
    SeriesToggleRow("OFΔ% (Order Flow Delta)", GoldNeutral, paneSettings.showOfDeltaLine) {
        onPaneChange(paneSettings.copy(showOfDeltaLine = it))
    }
    SeriesToggleRow("Effort (Volume Ratio x)", Color(0xFFA855F7), paneSettings.showEffortLine) {
        onPaneChange(paneSettings.copy(showEffortLine = it))
    }

    HorizontalDivider(color = ElevatedBorder)
    SectionHeader("Sub-Panes & Regime Shading")
    ToggleRow("Show Pane 2", paneSettings.showPane2) {
        onPaneChange(paneSettings.copy(showPane2 = it))
    }
    if (paneSettings.showPane2) {
        ChipSelectorRow(
            label = "Pane 2 Mode",
            options = Pane2Mode.entries,
            selected = paneSettings.pane2Mode,
            labelOf = { it.label },
            onSelect = { onPaneChange(paneSettings.copy(pane2Mode = it)) }
        )
    }
    ToggleRow("Show Pane 3", paneSettings.showPane3) {
        onPaneChange(paneSettings.copy(showPane3 = it))
    }
    if (paneSettings.showPane3) {
        ChipSelectorRow(
            label = "Pane 3 Mode",
            options = Pane3Mode.entries,
            selected = paneSettings.pane3Mode,
            labelOf = { it.label },
            onSelect = { onPaneChange(paneSettings.copy(pane3Mode = it)) }
        )
    }
    ChipSelectorRow(
        label = "Pane 1 Regime Shading",
        options = RegimeShadeMode.entries,
        selected = paneSettings.regimeShadeMode,
        labelOf = { it.label },
        onSelect = { onPaneChange(paneSettings.copy(regimeShadeMode = it)) }
    )

    HorizontalDivider(color = ElevatedBorder)
    SectionHeader("Streaming & Context")
    Text("Chart Tick Conflation Cadence (100–250ms)", color = GrayText, fontSize = 10.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(100L, 150L, 200L, 250L).forEach { ms ->
            val sel = paneSettings.conflationCadenceMs == ms
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (sel) AccentBlue.copy(alpha = 0.28f) else CardBackground)
                    .border(1.dp, if (sel) AccentBlue else ElevatedBorder, RoundedCornerShape(6.dp))
                    .clickable { onPaneChange(paneSettings.copy(conflationCadenceMs = ms)) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${ms}ms",
                    color = if (sel) LightText else GrayText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
    ToggleRow("Include BTC Passive Context", paneSettings.includeBtcContext) {
        onPaneChange(paneSettings.copy(includeBtcContext = it))
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        color = SkyExit,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold
    )
}

@Composable
private fun PaneAssignmentStrip(
    inPane2: Boolean,
    inPane3: Boolean,
    onAssignPane2: () -> Unit,
    onAssignPane3: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("Display In", color = GrayText, fontSize = 10.5.sp, modifier = Modifier.weight(1f))
        Surface(
            shape = RoundedCornerShape(5.dp),
            color = if (inPane2) AccentBlue.copy(alpha = 0.24f) else CardBackground,
            border = BorderStroke(1.dp, if (inPane2) AccentBlue else ElevatedBorder),
            modifier = Modifier.clickable { onAssignPane2() }
        ) {
            Text(
                text = if (inPane2) "Pane 2 ✓" else "Show in P2",
                color = if (inPane2) LightText else GrayText,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        Surface(
            shape = RoundedCornerShape(5.dp),
            color = if (inPane3) AccentBlue.copy(alpha = 0.24f) else CardBackground,
            border = BorderStroke(1.dp, if (inPane3) AccentBlue else ElevatedBorder),
            modifier = Modifier.clickable { onAssignPane3() }
        ) {
            Text(
                text = if (inPane3) "Pane 3 ✓" else "Show in P3",
                color = if (inPane3) LightText else GrayText,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = LightText, fontSize = 11.5.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SeriesToggleRow(
    label: String,
    swatchColor: Color,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(swatchColor)
        )
        Text(label, color = LightText, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun <T> ChipSelectorRow(
    label: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = GrayText, fontSize = 10.sp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            options.forEach { opt ->
                val isSel = opt == selected
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isSel) AccentBlue.copy(alpha = 0.25f) else CardBackground,
                    border = BorderStroke(1.dp, if (isSel) AccentBlue else ElevatedBorder),
                    modifier = Modifier.clickable { onSelect(opt) }
                ) {
                    Text(
                        text = labelOf(opt),
                        color = if (isSel) LightText else GrayText,
                        fontSize = 10.5.sp,
                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveIntField(
    label: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    resetVersion: Int,
    onValidValue: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var text by remember(resetVersion) { mutableStateOf(value.toString()) }
    var lastEmitted by remember(resetVersion) { mutableIntStateOf(value) }
    LaunchedEffect(value, resetVersion) {
        if (value != lastEmitted) {
            text = value.toString()
            lastEmitted = value
        }
    }
    val parsed = text.trim().toIntOrNull()
    val isError = parsed == null || parsed !in minValue..maxValue

    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            text = raw
            val v = raw.trim().toIntOrNull()
            if (v != null && v in minValue..maxValue) {
                lastEmitted = v
                onValidValue(v)
            }
        },
        label = { Text(label, fontSize = 10.sp) },
        isError = isError,
        singleLine = true,
        textStyle = TextStyle(color = LightText, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AccentBlue,
            unfocusedBorderColor = ElevatedBorder,
            errorBorderColor = CoralNegative,
            focusedLabelColor = SkyExit,
            unfocusedLabelColor = GrayText
        ),
        modifier = modifier
    )
}

@Composable
private fun LiveDoubleField(
    label: String,
    value: Double,
    minValue: Double,
    maxValue: Double,
    resetVersion: Int,
    onValidValue: (Double) -> Unit,
    modifier: Modifier = Modifier
) {
    var text by remember(resetVersion) { mutableStateOf(fmtPlain(value)) }
    var lastEmitted by remember(resetVersion) { mutableDoubleStateOf(value) }
    LaunchedEffect(value, resetVersion) {
        if (kotlin.math.abs(value - lastEmitted) > 1e-9) {
            text = fmtPlain(value)
            lastEmitted = value
        }
    }
    val parsed = text.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
    val isError = parsed == null || parsed < minValue || parsed > maxValue

    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            text = raw
            val v = raw.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
            if (v != null && v in minValue..maxValue) {
                lastEmitted = v
                onValidValue(v)
            }
        },
        label = { Text(label, fontSize = 10.sp) },
        isError = isError,
        singleLine = true,
        textStyle = TextStyle(color = LightText, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AccentBlue,
            unfocusedBorderColor = ElevatedBorder,
            errorBorderColor = CoralNegative,
            focusedLabelColor = SkyExit,
            unfocusedLabelColor = GrayText
        ),
        modifier = modifier
    )
}

@Composable
private fun ColorSwatchHexRow(
    label: String,
    selectedHex: String,
    resetVersion: Int,
    onSelectHex: (String) -> Unit
) {
    var hexText by remember(resetVersion) { mutableStateOf(selectedHex) }
    var lastEmitted by remember(resetVersion) { mutableStateOf(selectedHex) }
    LaunchedEffect(selectedHex, resetVersion) {
        if (!selectedHex.equals(lastEmitted, ignoreCase = true)) {
            hexText = selectedHex
            lastEmitted = selectedHex
        }
    }

    val normalizedCandidate = remember(hexText) {
        val trimmed = hexText.trim()
        if (trimmed.isEmpty()) "" else if (trimmed.startsWith("#")) trimmed else "#$trimmed"
    }
    val isHexValid = sanitizeColorHex(normalizedCandidate, "").isNotEmpty()
    val previewColor = Color(parseColorHexToArgb(selectedHex, 0xFFFFFFFFL))

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(label, color = LightText, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(previewColor)
                    .border(1.dp, ElevatedBorder, CircleShape)
            )
            Box(
                modifier = Modifier
                    .width(96.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(AppBackground)
                    .border(
                        width = 1.dp,
                        color = if (isHexValid) ElevatedBorder else CoralNegative,
                        shape = RoundedCornerShape(5.dp)
                    )
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                BasicTextField(
                    value = hexText,
                    onValueChange = { raw ->
                        val accepted = acceptHexColorInput(raw) ?: return@BasicTextField
                        val (display, sanitized) = accepted
                        hexText = display
                        if (sanitized != null) {
                            lastEmitted = sanitized
                            onSelectHex(sanitized)
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = if (isHexValid) LightText else CoralNegative,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(AccentBlue),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SWATCH_PALETTE.forEach { hex ->
                val c = Color(parseColorHexToArgb(hex, 0xFFFFFFFFL))
                val isSel = selectedHex.equals(hex, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(c)
                        .border(
                            width = if (isSel) 2.5.dp else 1.dp,
                            color = if (isSel) Color.White else ElevatedBorder,
                            shape = CircleShape
                        )
                        .clickable {
                            hexText = hex
                            lastEmitted = hex
                            onSelectHex(hex)
                        }
                )
            }
        }
    }
}

private fun fmtPlain(value: Double): String {
    if (!value.isFinite()) return ""
    val s = String.format(Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
    return if (s.isEmpty() || s == "-0") "0" else s
}
