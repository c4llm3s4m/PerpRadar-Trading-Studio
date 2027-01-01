package com.siam.perpradartradingstudio.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.ValtMoveMode
import com.siam.perpradartradingstudio.ui.theme.AccentBlue
import com.siam.perpradartradingstudio.ui.theme.CardBackground
import com.siam.perpradartradingstudio.ui.theme.DebugPanelBg
import com.siam.perpradartradingstudio.ui.theme.ElevatedBorder
import com.siam.perpradartradingstudio.ui.theme.GrayText
import com.siam.perpradartradingstudio.ui.theme.LightText

@Composable
fun IndicatorSettingsDialog(
    settings: IndicatorSettings,
    showRavvBarColors: Boolean,
    showIndicatorAxisPills: Boolean = true,
    includeBtcContext: Boolean,
    conflationCadenceMs: Long,
    onApply: (IndicatorSettings, Long) -> Unit,
    onToggleRavvBarColors: () -> Unit,
    onToggleIndicatorAxisPills: () -> Unit = {},
    onToggleBtcContext: () -> Unit,
    onDismiss: () -> Unit
) {
    var ravvAdxLen by remember { mutableStateOf(settings.ravvAdxLen.toString()) }
    var ravvAdxThresh by remember { mutableStateOf(settings.ravvAdxThreshold.toString()) }
    var ravvShowLabels by remember { mutableStateOf(settings.ravvShowLabels) }

    var rawMode by remember { mutableStateOf(settings.rawVolSource) }
    var rawFloor by remember { mutableStateOf(settings.rawMinFloorPct.toString()) }
    var rawHigh by remember { mutableStateOf(settings.rawHighTargetPct.toString()) }

    var tsiTarget by remember { mutableStateOf(settings.tsiTargetVolPct.toString()) }
    var tsiMode by remember { mutableStateOf(settings.tsiVolSource) }
    var tsiAdxThresh by remember { mutableStateOf(settings.tsiAdxThreshold.toString()) }
    var tsiOiLookback by remember { mutableStateOf(settings.tsiOiLookback.toString()) }

    var cadence by remember { mutableLongStateOf(conflationCadenceMs) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = DebugPanelBg,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Indicators & Engine Tuning", color = LightText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onDismiss) { Text("Close", color = GrayText) }
                }

                // Performance / Context
                Text("Streaming & Context", color = AccentBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("Chart Tick Conflation Cadence (100–250ms)", color = GrayText, fontSize = 10.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(100L, 150L, 200L, 250L).forEach { ms ->
                        val sel = cadence == ms
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (sel) AccentBlue.copy(alpha = 0.3f) else CardBackground)
                                .border(1.dp, if (sel) AccentBlue else ElevatedBorder, RoundedCornerShape(6.dp))
                                .clickable { cadence = ms }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("${ms}ms", color = if (sel) LightText else GrayText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                ToggleRow("Include BTC Passive Context", includeBtcContext) { onToggleBtcContext() }
                ToggleRow("RAVV ADX Bar Colors (>40 Cyan / <20 Gray)", showRavvBarColors) { onToggleRavvBarColors() }

                HorizontalDivider(color = ElevatedBorder)
                Text("RAVV: ADX-Anchored VWAP Matrix V1.2", color = AccentBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("ADX Len", ravvAdxLen, { ravvAdxLen = it }, Modifier.weight(1f))
                    NumField("Threshold", ravvAdxThresh, { ravvAdxThresh = it }, Modifier.weight(1f))
                }
                ToggleRow("Show TREND START / END Labels", ravvShowLabels) { ravvShowLabels = !ravvShowLabels }
                ToggleRow("Show RAVV Right-Axis Pills", showIndicatorAxisPills) { onToggleIndicatorAxisPills() }

                HorizontalDivider(color = ElevatedBorder)
                Text("Raw Intensity Tracker (VALT Style)", color = AccentBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                ModeRow(rawMode) { rawMode = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Min Floor %", rawFloor, { rawFloor = it }, Modifier.weight(1f))
                    NumField("High Target %", rawHigh, { rawHigh = it }, Modifier.weight(1f))
                }

                HorizontalDivider(color = ElevatedBorder)
                Text("TSI (Trend Strength Index)", color = AccentBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                ModeRow(tsiMode) { tsiMode = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Target Vol %", tsiTarget, { tsiTarget = it }, Modifier.weight(1f))
                    NumField("ADX Anchor", tsiAdxThresh, { tsiAdxThresh = it }, Modifier.weight(1f))
                    NumField("OI Lookback", tsiOiLookback, { tsiOiLookback = it }, Modifier.weight(1f))
                }

                Button(
                    onClick = {
                        val updated = settings.copy(
                            ravvAdxLen = ravvAdxLen.toIntOrNull()?.coerceIn(2, 100) ?: settings.ravvAdxLen,
                            ravvAdxThreshold = ravvAdxThresh.toDoubleOrNull()?.coerceIn(5.0, 60.0) ?: settings.ravvAdxThreshold,
                            ravvShowLabels = ravvShowLabels,
                            rawVolSource = rawMode,
                            rawMinFloorPct = rawFloor.toDoubleOrNull()?.coerceIn(0.1, 20.0) ?: settings.rawMinFloorPct,
                            rawHighTargetPct = rawHigh.toDoubleOrNull()?.coerceIn(0.2, 50.0) ?: settings.rawHighTargetPct,
                            tsiTargetVolPct = tsiTarget.toDoubleOrNull()?.coerceIn(0.1, 20.0) ?: settings.tsiTargetVolPct,
                            tsiVolSource = tsiMode,
                            tsiAdxThreshold = tsiAdxThresh.toDoubleOrNull()?.coerceIn(5.0, 60.0) ?: settings.tsiAdxThreshold,
                            tsiOiLookback = tsiOiLookback.toIntOrNull()?.coerceIn(2, 100) ?: settings.tsiOiLookback
                        )
                        onApply(updated, cadence)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Apply Indicator Settings", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = LightText, fontSize = 11.sp)
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}

@Composable
private fun ModeRow(selected: ValtMoveMode, onSelect: (ValtMoveMode) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        ValtMoveMode.entries.forEach { mode ->
            val sel = selected == mode
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (sel) AccentBlue.copy(alpha = 0.25f) else CardBackground)
                    .border(1.dp, if (sel) AccentBlue else ElevatedBorder, RoundedCornerShape(6.dp))
                    .clickable { onSelect(mode) }
                    .padding(vertical = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(mode.label, color = if (sel) LightText else GrayText, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun NumField(label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 10.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}
