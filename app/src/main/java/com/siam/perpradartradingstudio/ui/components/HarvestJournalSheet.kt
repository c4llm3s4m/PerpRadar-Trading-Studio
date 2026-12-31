package com.siam.perpradartradingstudio.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.siam.perpradartradingstudio.data.model.HarvestStatusSummary
import com.siam.perpradartradingstudio.data.model.OutcomeClass
import com.siam.perpradartradingstudio.data.model.TradeHarvestRecord
import com.siam.perpradartradingstudio.ui.theme.AccentBlue
import com.siam.perpradartradingstudio.ui.theme.AmberWarning
import com.siam.perpradartradingstudio.ui.theme.CardBackground
import com.siam.perpradartradingstudio.ui.theme.CoralNegative
import com.siam.perpradartradingstudio.ui.theme.DebugPanelBg
import com.siam.perpradartradingstudio.ui.theme.ElevatedBorder
import com.siam.perpradartradingstudio.ui.theme.GrayText
import com.siam.perpradartradingstudio.ui.theme.GreenPositive
import com.siam.perpradartradingstudio.ui.theme.LightText
import com.siam.perpradartradingstudio.ui.theme.MutedText
import com.siam.perpradartradingstudio.ui.theme.TabularStyle
import java.util.Locale

@Composable
fun HarvestJournalSheet(
    status: HarvestStatusSummary,
    records: List<TradeHarvestRecord>,
    onExportZip: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = DebugPanelBg,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Telemetry Harvester & Journal", color = LightText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("PerpRadarML v4-compatible ZIP bundle", color = GrayText, fontSize = 11.sp)
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = GrayText)
                    }
                }

                // KPI summary strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(CardBackground)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    StatCell("Baseline Bars", "${status.baselineBarCount}")
                    StatCell("Trades", "${status.recordedTradesCount}")
                    StatCell("Closed", "${status.closedTradesCount}")
                    StatCell("Active POST", "${status.activePostTrackersCount}")
                }

                Button(
                    onClick = onExportZip,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Export & Share PerpRadarML Bundle (.zip)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                status.lastExportZipName?.let { lastZip ->
                    Text("Last export: $lastZip", color = GreenPositive, fontSize = 10.sp)
                }

                HorizontalDivider(color = ElevatedBorder)

                if (records.isEmpty()) {
                    Text(
                        "No harvested manual trades yet. Place a paper trade to automatically capture Two-Timestamp Parity, PRE(5) / t0 / POST(12) / EXIT snapshots.",
                        color = GrayText,
                        fontSize = 12.sp
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(records, key = { it.tradeId }) { rec ->
                            TradeHarvestCard(rec)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatCell(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = LightText, fontSize = 14.sp, fontWeight = FontWeight.Bold, style = TabularStyle)
        Text(label, color = GrayText, fontSize = 9.sp)
    }
}

@Composable
private fun TradeHarvestCard(rec: TradeHarvestRecord) {
    val outcomeColor = when (rec.outcomeClass) {
        OutcomeClass.POSITIVE -> GreenPositive
        OutcomeClass.NEGATIVE -> CoralNegative
        OutcomeClass.NEUTRAL -> AmberWarning
        null -> AccentBlue
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(CardBackground)
            .border(1.dp, ElevatedBorder, RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "${rec.symbol} ${rec.timeframe} · ${rec.side.label} ${rec.leverage}x",
                color = LightText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                rec.outcomeClass?.name ?: "OPEN",
                color = outcomeColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        Text(
            "Entry: ${rec.entryTag.name}  |  Exit: ${rec.exitTag?.name ?: "—"}  |  Δt: ${rec.intraBarDeltaMs}ms",
            color = GrayText,
            fontSize = 10.sp,
            style = TabularStyle
        )
        Text(
            "t0: ${rec.t0Snapshot.row.confirmedStage} · Struct ${rec.t0Snapshot.row.card8.structuralDirectionScore} · Tact ${rec.t0Snapshot.row.card8.tacticalDirectionScore} · TSI ${rec.t0Snapshot.tsi?.let { "%.1f%%".format(Locale.US, it.tsi) } ?: "—"}",
            color = LightText,
            fontSize = 10.sp,
            style = TabularStyle
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "PRE ${rec.preWindow.size} · POST ${rec.postWindow.size}/${rec.postTargetBars} · ExitSnap ${if (rec.exitSnapshot != null) "✓" else "…"}",
                color = MutedText,
                fontSize = 9.sp,
                style = TabularStyle
            )
            rec.netPnlUsd?.let { net ->
                Text(
                    "Net ${if (net >= 0) "+" else ""}${"%.2f".format(Locale.US, net)} (${"%+.2f".format(Locale.US, rec.netPnlPct ?: 0.0)}%)",
                    color = outcomeColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    style = TabularStyle
                )
            }
        }
        if (rec.note.isNotBlank()) {
            Text(
                "Note (human only): ${rec.note}",
                color = AmberWarning,
                fontSize = 10.sp
            )
        }
    }
}
