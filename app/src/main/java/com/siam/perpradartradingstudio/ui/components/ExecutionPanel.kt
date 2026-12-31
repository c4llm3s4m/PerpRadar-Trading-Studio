package com.siam.perpradartradingstudio.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.siam.perpradartradingstudio.data.model.EntryTag
import com.siam.perpradartradingstudio.data.model.ExitTag
import com.siam.perpradartradingstudio.data.model.OrderSide
import com.siam.perpradartradingstudio.data.model.OrderType
import com.siam.perpradartradingstudio.data.model.PaperAccountSnapshot
import com.siam.perpradartradingstudio.data.model.PaperPosition
import com.siam.perpradartradingstudio.data.model.PendingLimitOrder
import com.siam.perpradartradingstudio.data.trading.PaperTradingEngine
import com.siam.perpradartradingstudio.ui.chart.formatPriceShort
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
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExecutionPanel(
    symbol: String,
    livePrice: Double,
    priceDecimals: Int,
    account: PaperAccountSnapshot,
    activePosition: PaperPosition?,
    modifier: Modifier = Modifier,
    isLoadingChart: Boolean = false,
    openPositionsForSymbol: List<PaperPosition> = listOfNotNull(activePosition),
    otherOpenPositions: List<PaperPosition> = emptyList(),
    onSwitchSymbol: (String) -> Unit = {},
    onExecuteOrder: (
        side: OrderSide,
        orderType: OrderType,
        leverage: Int,
        marginUsd: Double,
        limitPrice: Double?,
        stopLossPrice: Double?,
        takeProfitPrice: Double?,
        entryTag: EntryTag,
        note: String
    ) -> Boolean,
    onUpdateSlTp: (positionId: String, newSl: Double?, newTp: Double?) -> Unit,
    onClosePosition: (positionId: String, exitTag: ExitTag, fraction: Double) -> Unit,
    onCancelLimitOrder: (orderId: String) -> Unit,
    onResetAccount: () -> Unit
) {
    var side by remember { mutableStateOf(OrderSide.LONG) }
    var orderType by remember { mutableStateOf(OrderType.MARKET) }
    var leverage by remember { mutableIntStateOf(3) }
    var marginText by remember { mutableStateOf("500") }
    var limitPriceText by remember(symbol) { mutableStateOf("") }
    var slText by remember(symbol) { mutableStateOf("") }
    var tpText by remember(symbol) { mutableStateOf("") }
    var entryTag by remember { mutableStateOf(EntryTag.BREAKOUT) }
    var exitTag by remember { mutableStateOf(ExitTag.THESIS_INVALIDATED) }
    var noteText by remember { mutableStateOf("") }

    val marginUsd = marginText.toDoubleOrNull() ?: 0.0
    val refPrice = if (orderType == OrderType.LIMIT) {
        limitPriceText.toDoubleOrNull()?.takeIf { it > 0.0 } ?: livePrice
    } else livePrice
    val slPrice = slText.toDoubleOrNull()?.takeIf { it > 0.0 }
    val tpPrice = tpText.toDoubleOrNull()?.takeIf { it > 0.0 }
    val notional = marginUsd * leverage
    val estLiq = PaperTradingEngine.computeLiquidationPrice(side, refPrice, leverage)
    val estRoundTripFee = PaperTradingEngine.estimateRoundTripFeeUsd(notional)
    val estRr = if (slPrice != null && tpPrice != null && refPrice > 0.0 && abs(refPrice - slPrice) > 0.0) {
        abs(tpPrice - refPrice) / abs(refPrice - slPrice)
    } else null

    // Populate sensible default SL/TP on symbol switch or side toggle helper
    fun applyPercentBracket(slPct: Double, tpPct: Double) {
        if (refPrice <= 0.0) return
        val sl = if (side == OrderSide.LONG) refPrice * (1.0 - slPct / 100.0) else refPrice * (1.0 + slPct / 100.0)
        val tp = if (side == OrderSide.LONG) refPrice * (1.0 + tpPct / 100.0) else refPrice * (1.0 - tpPct / 100.0)
        slText = fmtPrice(sl, priceDecimals)
        tpText = fmtPrice(tp, priceDecimals)
    }

    // Keep limit price primed cleanly when switching to LIMIT (wait until chart finishes loading)
    LaunchedEffect(orderType, symbol, isLoadingChart) {
        if (orderType == OrderType.LIMIT && !isLoadingChart && limitPriceText.isBlank() && livePrice > 0.0) {
            limitPriceText = fmtPrice(livePrice, priceDecimals)
        }
    }

    Column(
        modifier = modifier
            .background(DebugPanelBg)
            .verticalScroll(rememberScrollState())
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Isolated Paper Account Header
        AccountSummaryCard(account = account, onResetAccount = onResetAccount)

        // All open positions on current symbol
        for (pos in openPositionsForSymbol) {
            ActivePositionCard(
                pos = pos,
                priceDecimals = priceDecimals,
                selectedExitTag = exitTag,
                onSelectExitTag = { exitTag = it },
                onUpdateSlTp = onUpdateSlTp,
                onClose = { frac -> onClosePosition(pos.id, exitTag, frac) }
            )
        }

        // Compact overview of open positions on other symbols (click to switch)
        if (otherOpenPositions.isNotEmpty()) {
            OtherOpenPositionsCard(
                positions = otherOpenPositions,
                onSwitchSymbol = onSwitchSymbol
            )
        }

        // Pending Limit Orders
        val symbolPending = account.pendingOrders.filter { it.symbol == symbol }
        if (symbolPending.isNotEmpty()) {
            PendingOrdersCard(
                orders = symbolPending,
                priceDecimals = priceDecimals,
                onCancel = onCancelLimitOrder
            )
        }

        HorizontalDivider(color = ElevatedBorder, thickness = 1.dp)

        Text(
            text = "Manual Execution · Isolated (1x–5x)",
            color = LightText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )

        // Side toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SideTogglePill(
                label = "LONG",
                selected = side == OrderSide.LONG,
                activeColor = GreenPositive,
                onClick = { side = OrderSide.LONG },
                modifier = Modifier.weight(1f)
            )
            SideTogglePill(
                label = "SHORT",
                selected = side == OrderSide.SHORT,
                activeColor = CoralNegative,
                onClick = { side = OrderSide.SHORT },
                modifier = Modifier.weight(1f)
            )
        }

        // Order type toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OrderType.entries.forEach { ot ->
                val sel = orderType == ot
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (sel) AccentBlue.copy(alpha = 0.25f) else CardBackground)
                        .border(1.dp, if (sel) AccentBlue else ElevatedBorder, RoundedCornerShape(6.dp))
                        .clickable { orderType = ot }
                        .padding(vertical = 5.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(ot.label, color = if (sel) LightText else GrayText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (orderType == OrderType.LIMIT) {
            OutlinedTextField(
                value = limitPriceText,
                onValueChange = { limitPriceText = it },
                label = { Text("Limit Price", fontSize = 10.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Margin input + quick % equity pills
        OutlinedTextField(
            value = marginText,
            onValueChange = { marginText = it },
            label = { Text("Isolated Margin (USD)", fontSize = 10.sp) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(0.10, 0.25, 0.50, 0.95).forEach { pct ->
                val label = if (pct > 0.9) "MAX" else "${(pct * 100).toInt()}%"
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(CardBackground)
                        .clickable {
                            val amt = (account.freeEquityUsd * pct).coerceAtLeast(0.0)
                            marginText = "%.0f".format(Locale.US, amt)
                        }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, color = GrayText, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // Leverage slider (1x..5x hard cap)
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Leverage (Isolated Cap)", color = GrayText, fontSize = 10.sp)
                Text(
                    "${leverage}x  (Notional $${"%.0f".format(Locale.US, notional)})",
                    color = LightText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    style = TabularStyle
                )
            }
            Slider(
                value = leverage.toFloat(),
                onValueChange = { leverage = it.toInt().coerceIn(PaperPosition.MIN_LEVERAGE, PaperPosition.MAX_LEVERAGE) },
                valueRange = 1f..5f,
                steps = 3,
                colors = SliderDefaults.colors(thumbColor = AccentBlue, activeTrackColor = AccentBlue)
            )
        }

        // SL / TP Inputs + Quick R:R buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = slText,
                onValueChange = { slText = it },
                label = { Text("SL Price", fontSize = 10.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = tpText,
                onValueChange = { tpText = it },
                label = { Text("TP Price", fontSize = 10.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(Triple("1%/2%", 1.0, 2.0), Triple("1.5%/3%", 1.5, 3.0), Triple("2%/5%", 2.0, 5.0)).forEach { (lbl, sl, tp) ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(CardBackground)
                        .clickable { applyPercentBracket(sl, tp) }
                        .padding(vertical = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(lbl, color = GrayText, fontSize = 9.sp)
                }
            }
        }

        // Readout metrics: Liq, RT Fee, R:R
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(CardBackground)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Liq ${if (estLiq > 0.0) fmtPrice(estLiq, priceDecimals) else "—"}",
                color = AmberWarning,
                fontSize = 10.sp,
                style = TabularStyle
            )
            Text(
                text = "Fee ~$${"%.2f".format(Locale.US, estRoundTripFee)}",
                color = GrayText,
                fontSize = 10.sp,
                style = TabularStyle
            )
            Text(
                text = "R:R ${estRr?.let { "%.2f".format(Locale.US, it) } ?: "—"}",
                color = LightText,
                fontSize = 10.sp,
                style = TabularStyle
            )
        }

        // Low-Cardinality ENTRY_TAGS (6 max enum values per Spec §6)
        Text("Entry Intent Tag (ML Feature)", color = GrayText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            EntryTag.entries.forEach { tag ->
                val sel = entryTag == tag
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (sel) AccentBlue.copy(alpha = 0.28f) else CardBackground)
                        .border(1.dp, if (sel) AccentBlue else ElevatedBorder, RoundedCornerShape(5.dp))
                        .clickable { entryTag = tag }
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = tag.label,
                        color = if (sel) LightText else GrayText,
                        fontSize = 10.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }

        // Human-only journal note (excluded from ML CSV matrix)
        OutlinedTextField(
            value = noteText,
            onValueChange = { noteText = it },
            label = { Text("Note (Human only · excluded from ML)", fontSize = 9.sp) },
            maxLines = 2,
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            onClick = {
                val accepted = onExecuteOrder(
                    side,
                    orderType,
                    leverage,
                    marginUsd,
                    limitPriceText.toDoubleOrNull(),
                    slPrice,
                    tpPrice,
                    entryTag,
                    noteText
                )
                if (accepted) {
                    noteText = ""
                }
            },
            enabled = !isLoadingChart && marginUsd > 0.0 && refPrice > 0.0,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (side == OrderSide.LONG) GreenPositive else CoralNegative,
                contentColor = Color(0xFF0A0C0E)
            ),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
        ) {
            Text(
                text = "${orderType.label} ${side.label} ${leverage}x · Capture t₀",
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
private fun AccountSummaryCard(
    account: PaperAccountSnapshot,
    onResetAccount: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(CardBackground)
            .border(1.dp, ElevatedBorder, RoundedCornerShape(8.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Paper Equity", color = GrayText, fontSize = 10.sp)
            Text(
                text = "Reset",
                color = AccentBlue,
                fontSize = 10.sp,
                modifier = Modifier.clickable { onResetAccount() }
            )
        }
        Text(
            text = "$${"%,.2f".format(Locale.US, account.totalEquityUsd)}",
            color = LightText,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            style = TabularStyle
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Free $${"%.0f".format(Locale.US, account.freeEquityUsd)}", color = GrayText, fontSize = 9.sp, style = TabularStyle)
            Text("Lock $${"%.0f".format(Locale.US, account.lockedMarginUsd)}", color = GrayText, fontSize = 9.sp, style = TabularStyle)
            val uColor = if (account.unrealizedNetPnlUsd >= 0.0) GreenPositive else CoralNegative
            Text(
                "uPnL ${if (account.unrealizedNetPnlUsd >= 0) "+" else ""}${"%.2f".format(Locale.US, account.unrealizedNetPnlUsd)}",
                color = uColor,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                style = TabularStyle
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Fees $${"%.2f".format(Locale.US, account.totalFeesPaidUsd)}", color = MutedText, fontSize = 9.sp, style = TabularStyle)
            Text("Fund $${"%.2f".format(Locale.US, account.totalFundingPaidUsd)}", color = MutedText, fontSize = 9.sp, style = TabularStyle)
            val rColor = if (account.realizedNetPnlUsd >= 0.0) GreenPositive else CoralNegative
            Text(
                "rPnL ${if (account.realizedNetPnlUsd >= 0) "+" else ""}${"%.2f".format(Locale.US, account.realizedNetPnlUsd)}",
                color = rColor,
                fontSize = 9.sp,
                style = TabularStyle
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivePositionCard(
    pos: PaperPosition,
    priceDecimals: Int,
    selectedExitTag: ExitTag,
    onSelectExitTag: (ExitTag) -> Unit,
    onUpdateSlTp: (String, Double?, Double?) -> Unit,
    onClose: (Double) -> Unit
) {
    val isLong = pos.side == OrderSide.LONG
    val pnlColor = if (pos.netUnrealizedPnlUsd >= 0.0) GreenPositive else CoralNegative
    var slEdit by remember(pos.id, pos.stopLossPrice) { mutableStateOf(pos.stopLossPrice?.let { fmtPrice(it, priceDecimals) } ?: "") }
    var tpEdit by remember(pos.id, pos.takeProfitPrice) { mutableStateOf(pos.takeProfitPrice?.let { fmtPrice(it, priceDecimals) } ?: "") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(CardBackground)
            .border(1.dp, if (isLong) GreenPositive.copy(alpha = 0.5f) else CoralNegative.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${pos.side.label} ${pos.leverage}x · ${pos.entryTag.label}",
                color = if (isLong) GreenPositive else CoralNegative,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Δt ${pos.intraBarDeltaMs}ms",
                color = MutedText,
                fontSize = 9.sp,
                style = TabularStyle
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Entry ${fmtPrice(pos.entryPrice, priceDecimals)}", color = GrayText, fontSize = 10.sp, style = TabularStyle)
            Text("Liq ${fmtPrice(pos.liquidationPrice, priceDecimals)}", color = AmberWarning, fontSize = 10.sp, style = TabularStyle)
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "Gross ${if (pos.grossUnrealizedPnlUsd >= 0) "+" else ""}${"%.2f".format(Locale.US, pos.grossUnrealizedPnlUsd)}",
                color = GrayText,
                fontSize = 10.sp,
                style = TabularStyle
            )
            Text(
                "Net ${if (pos.netUnrealizedPnlUsd >= 0) "+" else ""}${"%.2f".format(Locale.US, pos.netUnrealizedPnlUsd)} (${"%+.2f".format(Locale.US, pos.unrealizedPnlPct)}%)",
                color = pnlColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                style = TabularStyle
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("MFE ${"%+.2f".format(Locale.US, pos.mfePct)}%", color = GreenPositive, fontSize = 9.sp, style = TabularStyle)
            Text("MAE ${"%+.2f".format(Locale.US, pos.maePct)}%", color = CoralNegative, fontSize = 9.sp, style = TabularStyle)
            Text("Hold ${formatDuration(pos.holdDurationMs)}", color = GrayText, fontSize = 9.sp, style = TabularStyle)
        }

        // Inline editable SL/TP (synced with chart drag handles)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = slEdit,
                onValueChange = { slEdit = it },
                label = { Text("SL", fontSize = 9.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = tpEdit,
                onValueChange = { tpEdit = it },
                label = { Text("TP", fontSize = 9.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = {
                    val parsedSl = if (slEdit.isBlank()) null else slEdit.toDoubleOrNull() ?: pos.stopLossPrice
                    val parsedTp = if (tpEdit.isBlank()) null else tpEdit.toDoubleOrNull() ?: pos.takeProfitPrice
                    onUpdateSlTp(pos.id, parsedSl, parsedTp)
                }
            ) {
                Text("Set", fontSize = 10.sp, color = AccentBlue)
            }
        }

        Text("Exit Reason Tag", color = GrayText, fontSize = 9.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ExitTag.entries.filter { it != ExitTag.LIQUIDATION }.forEach { tag ->
                val sel = selectedExitTag == tag
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (sel) AmberWarning.copy(alpha = 0.25f) else DebugPanelBg)
                        .border(1.dp, if (sel) AmberWarning else ElevatedBorder, RoundedCornerShape(4.dp))
                        .clickable { onSelectExitTag(tag) }
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text(tag.label, color = if (sel) LightText else GrayText, fontSize = 9.sp)
                }
            }
        }

        // Partial & Full Exit buttons
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(0.25 to "25%", 0.50 to "50%", 0.75 to "75%").forEach { (frac, lbl) ->
                OutlinedButton(
                    onClick = { onClose(frac) },
                    modifier = Modifier.weight(1f).height(30.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                ) {
                    Text(lbl, fontSize = 10.sp, color = LightText)
                }
            }
            Button(
                onClick = { onClose(1.0) },
                colors = ButtonDefaults.buttonColors(containerColor = AmberWarning, contentColor = Color(0xFF0A0C0E)),
                modifier = Modifier.weight(1.3f).height(30.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
            ) {
                Text("CLOSE", fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun PendingOrdersCard(
    orders: List<PendingLimitOrder>,
    priceDecimals: Int,
    onCancel: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(CardBackground)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("Pending Limit Orders", color = GrayText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        for (ord in orders) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${ord.side.label} ${ord.leverage}x @ ${fmtPrice(ord.limitPrice, priceDecimals)}",
                    color = LightText,
                    fontSize = 10.sp,
                    style = TabularStyle
                )
                Text(
                    "Cancel",
                    color = CoralNegative,
                    fontSize = 10.sp,
                    modifier = Modifier.clickable { onCancel(ord.id) }
                )
            }
        }
    }
}

@Composable
private fun OtherOpenPositionsCard(
    positions: List<PaperPosition>,
    onSwitchSymbol: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(CardBackground)
            .border(1.dp, ElevatedBorder, RoundedCornerShape(6.dp))
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("Other Open Positions (${positions.size})", color = GrayText, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        for (pos in positions) {
            val isLong = pos.side == OrderSide.LONG
            val pnlCol = if (pos.netUnrealizedPnlUsd >= 0.0) GreenPositive else CoralNegative
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { onSwitchSymbol(pos.symbol) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${pos.symbol} · ${pos.side.label} ${pos.leverage}x",
                    color = if (isLong) GreenPositive else CoralNegative,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "${if (pos.netUnrealizedPnlUsd >= 0.0) "+" else ""}${"%.2f".format(Locale.US, pos.netUnrealizedPnlUsd)}",
                    color = pnlCol,
                    fontSize = 10.sp,
                    style = TabularStyle
                )
            }
        }
    }
}

@Composable
private fun SideTogglePill(
    label: String,
    selected: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) activeColor.copy(alpha = 0.25f) else CardBackground)
            .border(1.dp, if (selected) activeColor else ElevatedBorder, RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) activeColor else GrayText,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

private fun fmtPrice(price: Double, decimals: Int): String =
    formatPriceShort(price, decimals)

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) "${h}h ${m}m" else if (m > 0) "${m}m ${s}s" else "${s}s"
}
