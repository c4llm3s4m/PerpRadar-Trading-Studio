package com.siam.perpradartradingstudio.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.siam.perpradartradingstudio.ui.theme.CardBackground
import com.siam.perpradartradingstudio.ui.theme.CoralNegative
import com.siam.perpradartradingstudio.ui.theme.DebugPanelBg
import com.siam.perpradartradingstudio.ui.theme.ElevatedBorder
import com.siam.perpradartradingstudio.ui.theme.GrayText
import com.siam.perpradartradingstudio.ui.theme.GreenPositive
import com.siam.perpradartradingstudio.ui.theme.LightText
import com.siam.perpradartradingstudio.ui.theme.TabularStyle
import com.siam.perpradartradingstudio.ui.viewmodel.SymbolOption
import java.util.Locale

@Composable
fun SymbolPickerDialog(
    symbols: List<SymbolOption>,
    activeSymbol: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(symbols, query) {
        val q = query.trim().uppercase(Locale.US)
        if (q.isEmpty()) symbols.take(120)
        else symbols.filter { it.symbol.contains(q) }.take(120)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = DebugPanelBg,
            shape = RoundedCornerShape(14.dp),
            tonalElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Select USDT-M Perpetual",
                        color = LightText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = GrayText)
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search e.g. BTC, SOL, ETH...", color = GrayText) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                )
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(filtered, key = { it.symbol }) { opt ->
                        val isSelected = opt.symbol == activeSymbol
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (isSelected) CardBackground else Color.Transparent)
                                .clickable {
                                    onSelect(opt.symbol)
                                    onDismiss()
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = opt.symbol,
                                    color = LightText,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                                if (opt.quoteVolume24h > 0.0) {
                                    Text(
                                        text = "Vol ${formatCompactUsd(opt.quoteVolume24h)}",
                                        color = GrayText,
                                        fontSize = 10.sp,
                                        style = TabularStyle
                                    )
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                if (opt.lastPrice > 0.0) {
                                    Text(
                                        text = "%.4f".format(Locale.US, opt.lastPrice),
                                        color = LightText,
                                        fontSize = 12.sp,
                                        style = TabularStyle
                                    )
                                }
                                Text(
                                    text = "${if (opt.change24hPct >= 0.0) "+" else ""}${"%.2f".format(Locale.US, opt.change24hPct)}%",
                                    color = if (opt.change24hPct >= 0.0) GreenPositive else CoralNegative,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    style = TabularStyle
                                )
                            }
                        }
                        HorizontalDivider(color = ElevatedBorder, thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

private fun formatCompactUsd(v: Double): String = when {
    v >= 1_000_000_000.0 -> "$${"%.2f".format(Locale.US, v / 1_000_000_000.0)}B"
    v >= 1_000_000.0 -> "$${"%.1f".format(Locale.US, v / 1_000_000.0)}M"
    v >= 1_000.0 -> "$${"%.0f".format(Locale.US, v / 1_000.0)}K"
    else -> "$${"%.0f".format(Locale.US, v)}"
}
