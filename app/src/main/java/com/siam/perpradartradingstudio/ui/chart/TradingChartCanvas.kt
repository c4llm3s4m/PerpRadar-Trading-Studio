package com.siam.perpradartradingstudio.ui.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.perpradartradingstudio.data.model.AlignedPaneBar
import com.siam.perpradartradingstudio.data.model.ChartIndicatorBundle
import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.Pane2Mode
import com.siam.perpradartradingstudio.data.model.Pane3Mode
import com.siam.perpradartradingstudio.data.model.RavvPoint
import com.siam.perpradartradingstudio.data.model.RawIntensityPoint
import com.siam.perpradartradingstudio.data.model.RegimeShadeMode
import com.siam.perpradartradingstudio.data.model.TsiPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private object StudioChartColors {
    val Bg = Color(0xFF121316)
    val Grid = Color(0x1894A3B8)
    val AxisText = Color(0xFF9CA3AF)
    val Divider = Color(0xFF2E313A)
    val Bull = Color(0xFF00C853)
    val Bear = Color(0xFFFF5252)
    val VolBull = Color(0x6600C853)
    val VolBear = Color(0x66FF5252)
    val Cyan = Color(0xFF00E6FF)
    val GrayLowAdx = Color(0x88787B86)
    val CrosshairLine = Color(0xCC94A3B8)
    val CrosshairPillBg = Color(0xFF334155)
    val CrosshairPillText = Color(0xFFFFFFFF)
    val Sky = Color(0xFF38BDF8)
    val Gold = Color(0xFFFFB300)
    val Purple = Color(0xFFA855F7)
    val Orange = Color(0xFFFF9800)
    val GreenBright = Color(0xFF00E676)
    val Lime = Color(0xFFB2FF59)
    val Yellow = Color(0xFFFFEB3B)
}

private const val CROSSHAIR_LONG_PRESS_MS = 200L

/**
 * Pure Jetpack Compose DPR-scaled multi-pane Canvas trading chart ported from DMIATRL2.
 *
 * Features:
 * - Zero WebView / zero external charting libraries.
 * - `pointerInput(Unit)` + `rememberUpdatedState` so live ticks never cancel gestures.
 * - Pre-Phase-1 Y-hit test (`16.dp`) for smooth draggable SL/TP lines with live preview.
 * - Shared `xForIndex(i)` across Main Price + Volume + Switchable Pane 2 + Switchable Pane 3.
 * - RAVV ADX-Anchored VWAP Matrix V1.2 with Execution Zone cloud fills (`u2-u3`, `l2-l3`).
 * - Background regime shading strictly inside `clipRect`.
 * - Trade markers keyed by `openTimeMs` resolved via [ChartCrosshairMath.resolveCandleIndex].
 * - `OiAvailabilityStatus` label on TSI panes.
 * - `"Latest →"` scroll UX via `returnToLatestToken` and `onScrolledAwayChanged`.
 */
@Composable
fun TradingChartCanvas(
    candles: List<OhlcvCandle>,
    bundle: ChartIndicatorBundle,
    pricePrecision: Int,
    showRavv: Boolean,
    showRavvBarColors: Boolean,
    regimeShadeMode: RegimeShadeMode,
    pane2Mode: Pane2Mode,
    pane3Mode: Pane3Mode,
    indicatorSettings: IndicatorSettings,
    oiStatus: OiAvailabilityStatus,
    priceLines: List<HorizontalPriceLine> = emptyList(),
    tradeMarkers: List<TradeChartMarker> = emptyList(),
    crosshairOpenTimeMs: Long? = null,
    crosshairPrice: Double? = null,
    crosshairMagnetEnabled: Boolean = false,
    returnToLatestToken: Int = 0,
    countdownText: String? = null,
    onCrosshairChanged: (Long?, Double?) -> Unit = { _, _ -> },
    onPriceLineDragged: (id: String, newPrice: Double) -> Unit = { _, _ -> },
    onPriceLineDragEnd: (id: String, finalPrice: Double) -> Unit = { _, _ -> },
    onScrolledAwayChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val priceAxisW = with(density) { 68.dp.toPx() }
    val timeAxisH = with(density) { 20.dp.toPx() }
    val crosshairStrokePx = with(density) { 1.dp.toPx() }
    val crosshairDashPx = with(density) { 4.dp.toPx() }
    val crosshairEffect = remember(crosshairDashPx) {
        PathEffect.dashPathEffect(floatArrayOf(crosshairDashPx, crosshairDashPx))
    }
    val dashedLineEffect = remember(crosshairDashPx) {
        PathEffect.dashPathEffect(floatArrayOf(crosshairDashPx * 1.4f, crosshairDashPx))
    }
    val dragHitThresholdPx = with(density) { 16.dp.toPx() }
    val handleGrabZoneW = with(density) { 88.dp.toPx() }
    val pillPadH = with(density) { 4.dp.toPx() }
    val pillPadV = with(density) { 2.dp.toPx() }
    val minBarPx = with(density) { 2.dp.toPx() }
    val maxBarPx = with(density) { 28.dp.toPx() }

    var barWidthPx by remember { mutableFloatStateOf(with(density) { 7.dp.toPx() }) }
    var scrollRightOffsetBars by remember { mutableFloatStateOf(2f) }

    // Live drag preview state so dragging SL/TP updates at full frame rate before committing on drag end
    var draggingLineId by remember { mutableStateOf<String?>(null) }
    var draggingPreviewPrice by remember { mutableDoubleStateOf(0.0) }

    LaunchedEffect(returnToLatestToken) {
        if (returnToLatestToken > 0) {
            scrollRightOffsetBars = 2f
            onScrolledAwayChanged(false)
        }
    }

    LaunchedEffect(candles.size) {
        if (candles.isNotEmpty() && -scrollRightOffsetBars > candles.size) {
            scrollRightOffsetBars = 2f
            onScrolledAwayChanged(false)
        }
    }

    val curCandles by rememberUpdatedState(candles)
    val curCrosshairTs by rememberUpdatedState(crosshairOpenTimeMs)
    val curMagnet by rememberUpdatedState(crosshairMagnetEnabled)
    val curPriceLines by rememberUpdatedState(priceLines)
    val curOnCrosshair by rememberUpdatedState(onCrosshairChanged)
    val curOnLineDragged by rememberUpdatedState(onPriceLineDragged)
    val curOnLineDragEnd by rememberUpdatedState(onPriceLineDragEnd)
    val curOnScrolledAway by rememberUpdatedState(onScrolledAwayChanged)

    // Latest layout metrics shared cleanly with gesture handler: [minP, maxP, mainTop, mainH, usableH]
    val layoutMetrics = remember { doubleArrayOf(0.0, 1.0, 0.0, 100.0, 100.0) }

    val axisStyle = remember {
        TextStyle(color = StudioChartColors.AxisText, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
    }
    val labelStyle = remember {
        TextStyle(color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
    val markerStyle = remember {
        TextStyle(color = Color.White, fontSize = 7.5.sp, fontWeight = FontWeight.Bold)
    }
    val pillStyle = remember {
        TextStyle(
            color = StudioChartColors.CrosshairPillText,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
    val timeFmt = remember {
        SimpleDateFormat("MM-dd HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    }
    val reusableDate = remember { Date() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val listAtDown = curCandles
                    if (listAtDown.isEmpty()) return@awaitEachGesture

                    val touchSlop = viewConfiguration.touchSlop
                    val plotW = (size.width - priceAxisW).coerceAtLeast(10f)
                    val usableH = layoutMetrics[4].toFloat().coerceAtLeast(60f)
                    val mainTop = layoutMetrics[2].toFloat()
                    val mainH = layoutMetrics[3].toFloat().coerceAtLeast(10f)
                    val minPAtDown = layoutMetrics[0]
                    val maxPAtDown = layoutMetrics[1]

                    fun emitCrosshairAt(pos: Offset) {
                        val list = curCandles
                        val idx = ChartCrosshairMath.mapTouchToCandleIndex(
                            touchX = pos.x,
                            touchY = pos.y,
                            plotW = plotW,
                            usableH = usableH,
                            barWidthPx = barWidthPx,
                            scrollRightOffsetBars = scrollRightOffsetBars,
                            candleCount = list.size
                        ) ?: return
                        val c = list[idx]
                        val price = ChartCrosshairMath.resolveCrosshairPrice(
                            touchY = pos.y,
                            mainTop = mainTop,
                            mainH = mainH,
                            minP = layoutMetrics[0],
                            maxP = layoutMetrics[1],
                            candle = c,
                            magnetEnabled = curMagnet
                        )
                        curOnCrosshair(c.openTimeMs, price)
                    }

                    fun handleTransform(panX: Float, zoom: Float) {
                        val list = curCandles
                        if (list.isEmpty()) return
                        val newBw = (barWidthPx * zoom).coerceIn(minBarPx, maxBarPx)
                        barWidthPx = newBw
                        val deltaBars = panX / newBw
                        val minOffset = -(list.size - 5).coerceAtLeast(2).toFloat()
                        scrollRightOffsetBars = (scrollRightOffsetBars - deltaBars).coerceIn(minOffset, 20f)
                        curOnScrolledAway(scrollRightOffsetBars < -2.5f)
                    }

                    // Section 5.6: Pre-Phase-1 Y-hit test for draggable SL/TP lines (16.dp threshold).
                    // Immediate grab on left handle zone or right price axis; center chart disambiguates
                    // vertical drag (SL/TP) vs horizontal pan vs multi-touch pinch.
                    val hitLineId = ChartCrosshairMath.hitTestDraggablePriceLine(
                        touchY = down.position.y,
                        mainTop = mainTop,
                        mainH = mainH,
                        minP = minPAtDown,
                        maxP = maxPAtDown,
                        lines = curPriceLines.map { Triple(it.id, it.price, it.draggable) },
                        hitThresholdPx = dragHitThresholdPx
                    )
                    val hitLine = hitLineId?.let { id -> curPriceLines.firstOrNull { it.id == id } }
                    var startLineDragAtY: Float? = null
                    if (hitLine != null && (down.position.x <= handleGrabZoneW || down.position.x >= plotW)) {
                        down.consume()
                        startLineDragAtY = down.position.y
                    }

                    var isScrubbing = false
                    var isTransforming = false
                    var lastPos = down.position

                    if (startLineDragAtY == null) {
                        // Phase 1: tap release, drag past slop (disambiguating SL/TP vertical drag), pinch, or 200ms long-press
                        val phase1Result = withTimeoutOrNull(CROSSHAIR_LONG_PRESS_MS) {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) return@withTimeoutOrNull "TAP"
                                if (pressed.size >= 2) {
                                    isTransforming = true
                                    return@withTimeoutOrNull "TRANSFORM"
                                }
                                val change = pressed.first()
                                lastPos = change.position
                                val delta = change.position - down.position
                                if (delta.getDistance() > touchSlop) {
                                    if (hitLine != null && abs(delta.y) > abs(delta.x)) {
                                        if (change.positionChanged()) change.consume()
                                        return@withTimeoutOrNull "SLTP_DRAG"
                                    }
                                    isTransforming = true
                                    handleTransform(event.calculatePan().x, event.calculateZoom())
                                    if (change.positionChanged()) change.consume()
                                    return@withTimeoutOrNull "TRANSFORM"
                                }
                            }
                        }

                        if (phase1Result == "SLTP_DRAG" && hitLine != null) {
                            startLineDragAtY = lastPos.y
                        } else if (phase1Result == "TAP") {
                            val list = curCandles
                            val tappedIdx = ChartCrosshairMath.mapTouchToCandleIndex(
                                touchX = down.position.x,
                                touchY = down.position.y,
                                plotW = plotW,
                                usableH = usableH,
                                barWidthPx = barWidthPx,
                                scrollRightOffsetBars = scrollRightOffsetBars,
                                candleCount = list.size
                            )
                            if (tappedIdx != null) {
                                val c = list[tappedIdx]
                                if (curCrosshairTs == c.openTimeMs) {
                                    curOnCrosshair(null, null)
                                } else {
                                    emitCrosshairAt(down.position)
                                }
                            }
                            return@awaitEachGesture
                        } else if (phase1Result == null && down.position.x in 0f..plotW && down.position.y in 0f..usableH) {
                            isScrubbing = true
                            emitCrosshairAt(lastPos)
                        } else if (phase1Result == null) {
                            isTransforming = true
                        }
                    }

                    if (startLineDragAtY != null && hitLine != null) {
                        draggingLineId = hitLine.id
                        var latestPrice = hitLine.price
                        draggingPreviewPrice = latestPrice
                        val clampedInitY = startLineDragAtY.coerceIn(mainTop, mainTop + mainH)
                        val initP = ChartCrosshairMath.priceForY(clampedInitY, mainTop, mainH, minPAtDown, maxPAtDown)
                        if (initP.isFinite() && initP > 0.0) {
                            latestPrice = initP
                            draggingPreviewPrice = initP
                            curOnLineDragged(hitLine.id, initP)
                        }
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) break
                                val ch = pressed.first()
                                val rawY = ch.position.y.coerceIn(mainTop, mainTop + mainH)
                                val newPrice = ChartCrosshairMath.priceForY(
                                    y = rawY,
                                    mainTop = mainTop,
                                    mainH = mainH,
                                    minP = minPAtDown,
                                    maxP = maxPAtDown
                                )
                                if (newPrice.isFinite() && newPrice > 0.0) {
                                    latestPrice = newPrice
                                    draggingPreviewPrice = newPrice
                                    curOnLineDragged(hitLine.id, newPrice)
                                }
                                ch.consume()
                            }
                            if (latestPrice.isFinite() && latestPrice > 0.0) {
                                curOnLineDragEnd(hitLine.id, latestPrice)
                            }
                        } finally {
                            draggingLineId = null
                        }
                        return@awaitEachGesture
                    }

                    // Phase 2: scrub OR pan/zoom until all pointers lift
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (isScrubbing) {
                            if (pressed.size >= 2) {
                                isScrubbing = false
                                isTransforming = true
                            } else {
                                val change = pressed.first()
                                lastPos = change.position
                                emitCrosshairAt(lastPos)
                                if (change.positionChanged()) change.consume()
                            }
                        }
                        if (isTransforming) {
                            val zoom = if (event.calculateCentroidSize(useCurrent = false) > 0f) {
                                event.calculateZoom()
                            } else 1f
                            handleTransform(event.calculatePan().x, zoom)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                }
            }
    ) {
        drawRect(StudioChartColors.Bg)
        if (candles.isEmpty()) {
            val res = textMeasurer.measure("Loading OHLCV candles…", axisStyle)
            drawText(res, topLeft = Offset((size.width - res.size.width) / 2f, size.height / 2f))
            return@Canvas
        }

        val totalW = size.width
        val totalH = size.height
        val plotW = (totalW - priceAxisW).coerceAtLeast(10f)
        val usableH = (totalH - timeAxisH).coerceAtLeast(80f)

        // Pane allocation: Main (50%) + Volume (10%) + Pane 2 (20%) + Pane 3 (20%)
        val mainFrac = 0.50f
        val volFrac = 0.10f
        val pane2Frac = 0.20f
        val pane3Frac = 0.20f

        val mainTop = 0f
        val mainH = usableH * mainFrac
        val volTop = mainTop + mainH
        val volH = usableH * volFrac
        val pane2Top = volTop + volH
        val pane2H = usableH * pane2Frac
        val pane3Top = pane2Top + pane2H
        val pane3H = usableH * pane3Frac

        val rightSlot = candles.size - 1 + scrollRightOffsetBars
        val visibleBars = (plotW / barWidthPx).coerceAtLeast(1f)
        val firstVisibleIdx = max(0, floor(rightSlot - visibleBars).toInt() - 1)
        val lastVisibleIdx = min(candles.lastIndex, ceil(rightSlot).toInt() + 1)

        fun xForIndex(i: Int): Float = plotW - (rightSlot - i) * barWidthPx

        // Auto-scale Y across visible candles + visible RAVV zone 2 bands (matches DMIATRL2)
        var minP = Double.MAX_VALUE
        var maxP = -Double.MAX_VALUE
        var maxVol = 0.0
        for (i in firstVisibleIdx..lastVisibleIdx) {
            val c = candles[i]
            if (c.low < minP) minP = c.low
            if (c.high > maxP) maxP = c.high
            if (c.volume > maxVol) maxVol = c.volume
            if (showRavv && i < bundle.ravv.size) {
                val rb = bundle.ravv[i]
                rb.upper2?.let { if (it > maxP) maxP = it }
                rb.lower2?.let { if (it < minP) minP = it }
            }
        }
        if (minP == Double.MAX_VALUE || maxP <= minP) {
            minP = candles.last().low * 0.99
            maxP = candles.last().high * 1.01
        }
        val padP = (maxP - minP) * 0.08
        minP -= padP
        maxP += padP
        layoutMetrics[0] = minP
        layoutMetrics[1] = maxP
        layoutMetrics[2] = mainTop.toDouble()
        layoutMetrics[3] = mainH.toDouble()
        layoutMetrics[4] = usableH.toDouble()

        fun yForPrice(p: Double): Float = ChartCrosshairMath.yForPrice(p, mainTop, mainH, minP, maxP)

        // Right price-axis divider
        drawLine(StudioChartColors.Divider, Offset(plotW, 0f), Offset(plotW, usableH), strokeWidth = 1f)

        // Main grid lines & right price labels
        for (step in 0..4) {
            val frac = step / 4.0
            val p = maxP - frac * (maxP - minP)
            val y = mainTop + (frac * mainH).toFloat()
            drawLine(StudioChartColors.Grid, Offset(0f, y), Offset(plotW, y), strokeWidth = 1f)
            val res = textMeasurer.measure(formatPriceShort(p, pricePrecision), axisStyle)
            drawText(
                res,
                topLeft = Offset(
                    plotW + 4f,
                    (y - res.size.height / 2f).coerceIn(0f, (mainH - res.size.height).coerceAtLeast(0f))
                )
            )
        }

        // === PANE 1: MAIN PRICE ACTION (strictly clipped) ===
        clipRect(left = 0f, top = mainTop, right = plotW, bottom = mainTop + mainH) {
            // 1a. Background Regime Shading inside clipRect
            if (regimeShadeMode != RegimeShadeMode.OFF && bundle.alignedBars.isNotEmpty()) {
                val safeEnd = min(lastVisibleIdx, bundle.alignedBars.lastIndex)
                for (i in firstVisibleIdx..safeEnd) {
                    val shadeArgb = regimeShadeArgbFor(bundle.alignedBars[i], regimeShadeMode) ?: continue
                    val x = xForIndex(i)
                    drawRect(
                        color = Color(shadeArgb),
                        topLeft = Offset(x - barWidthPx / 2f, mainTop),
                        size = Size(barWidthPx + 0.5f, mainH)
                    )
                }
            }

            // 1b. RAVV ADX-Anchored VWAP Matrix V1.2 (clouds u2-u3 / l2-l3 + lines + labels)
            if (showRavv && bundle.ravv.isNotEmpty()) {
                val safeEnd = min(lastVisibleIdx, bundle.ravv.lastIndex)
                if (safeEnd >= firstVisibleIdx) {
                    drawRavvOverlay(
                        bars = bundle.ravv,
                        candles = candles,
                        start = firstVisibleIdx,
                        end = safeEnd,
                        showLabels = indicatorSettings.ravvShowLabels,
                        xForIndex = ::xForIndex,
                        yForPrice = ::yForPrice,
                        textMeasurer = textMeasurer,
                        labelStyle = labelStyle
                    )
                }
            }

            // 1c. Candlesticks
            val bodyW = (barWidthPx * 0.68f).coerceAtLeast(2f)
            for (i in firstVisibleIdx..lastVisibleIdx) {
                val c = candles[i]
                val x = xForIndex(i)
                val isBull = c.close >= c.open
                val ravvBarHex = if (showRavv && showRavvBarColors && i < bundle.ravv.size) {
                    bundle.ravv[i].barColorHex
                } else null
                val col = when (ravvBarHex) {
                    0xFF00E6FFL -> StudioChartColors.Cyan
                    0xFF6B7280L -> StudioChartColors.GrayLowAdx
                    else -> if (isBull) StudioChartColors.Bull else StudioChartColors.Bear
                }
                drawLine(col, Offset(x, yForPrice(c.high)), Offset(x, yForPrice(c.low)), strokeWidth = 1.5f)
                val yTop = min(yForPrice(c.open), yForPrice(c.close))
                val yBot = max(yForPrice(c.open), yForPrice(c.close))
                drawRect(col, Offset(x - bodyW / 2f, yTop), Size(bodyW, max(2f, yBot - yTop)))
            }

            // 1d. Trade Entry / Exit Markers anchored by openTimeMs via ChartCrosshairMath.resolveCandleIndex
            for (marker in tradeMarkers) {
                val idx = ChartCrosshairMath.resolveCandleIndex(candles, marker.openTimeMs) ?: continue
                if (idx !in firstVisibleIdx..lastVisibleIdx) continue
                val c = candles[idx]
                val x = xForIndex(idx)
                when (marker.kind) {
                    TradeMarkerKind.ENTRY_LONG -> {
                        val baseY = yForPrice(c.low) + 6f
                        val arrow = Path().apply {
                            moveTo(x, baseY)
                            lineTo(x - 5f, baseY + 8f)
                            lineTo(x + 5f, baseY + 8f)
                            close()
                        }
                        drawPath(arrow, StudioChartColors.GreenBright)
                        val res = textMeasurer.measure(marker.label, markerStyle)
                        val maxX = (plotW - res.size.width - 2f).coerceAtLeast(2f)
                        val maxY = (mainTop + mainH - res.size.height - 2f).coerceAtLeast(mainTop + 2f)
                        drawText(res, topLeft = Offset((x - res.size.width / 2f).coerceIn(2f, maxX), (baseY + 9f).coerceIn(mainTop + 2f, maxY)))
                    }
                    TradeMarkerKind.ENTRY_SHORT -> {
                        val baseY = yForPrice(c.high) - 6f
                        val arrow = Path().apply {
                            moveTo(x, baseY)
                            lineTo(x - 5f, baseY - 8f)
                            lineTo(x + 5f, baseY - 8f)
                            close()
                        }
                        drawPath(arrow, StudioChartColors.Bear)
                        val res = textMeasurer.measure(marker.label, markerStyle)
                        val maxX = (plotW - res.size.width - 2f).coerceAtLeast(2f)
                        drawText(res, topLeft = Offset((x - res.size.width / 2f).coerceIn(2f, maxX), (baseY - 9f - res.size.height).coerceAtLeast(mainTop + 2f)))
                    }
                    TradeMarkerKind.EXIT_PROFIT, TradeMarkerKind.EXIT_LOSS -> {
                        val dotCol = if (marker.kind == TradeMarkerKind.EXIT_PROFIT) StudioChartColors.GreenBright else StudioChartColors.Orange
                        val y = yForPrice(c.high) - 10f
                        drawCircle(dotCol, radius = 4f, center = Offset(x, y))
                        val res = textMeasurer.measure(marker.label, markerStyle)
                        val maxX = (plotW - res.size.width - 2f).coerceAtLeast(2f)
                        drawText(res, topLeft = Offset((x - res.size.width / 2f).coerceIn(2f, maxX), (y - res.size.height - 3f).coerceAtLeast(mainTop + 2f)))
                    }
                }
            }

            // 1e. Multi-line ENTRY / SL / TP / LIQ HorizontalPriceLines inside clipRect
            for (line in priceLines) {
                val effectivePrice = if (draggingLineId == line.id && draggingPreviewPrice > 0.0) {
                    draggingPreviewPrice
                } else line.price
                if (effectivePrice !in minP..maxP) continue
                val y = yForPrice(effectivePrice)
                val isDragging = draggingLineId == line.id
                drawLine(
                    color = if (isDragging) line.color else line.color.copy(alpha = 0.9f),
                    start = Offset(0f, y),
                    end = Offset(plotW, y),
                    strokeWidth = if (isDragging) crosshairStrokePx * 2f else crosshairStrokePx * 1.4f,
                    pathEffect = if (line.dashed && !isDragging) dashedLineEffect else null
                )
                val tag = if (line.draggable) "⋮ ${line.label}" else line.label
                val lblRes = textMeasurer.measure(tag, labelStyle)
                val maxTagTop = (mainTop + mainH - lblRes.size.height - 4f).coerceAtLeast(mainTop + 2f)
                val tagTop = (y - lblRes.size.height - 4f).coerceIn(mainTop + 2f, maxTagTop)
                drawRect(
                    color = line.color.copy(alpha = if (isDragging) 0.95f else 0.85f),
                    topLeft = Offset(6f, tagTop),
                    size = Size(lblRes.size.width + 8f, lblRes.size.height + 3f)
                )
                drawText(lblRes, topLeft = Offset(10f, tagTop + 1.5f))
            }
        }

        // Right-axis price pills for HorizontalPriceLines (outside clipRect so readable on axis)
        for (line in priceLines) {
            val effectivePrice = if (draggingLineId == line.id && draggingPreviewPrice > 0.0) {
                draggingPreviewPrice
            } else line.price
            if (effectivePrice !in minP..maxP) continue
            val y = yForPrice(effectivePrice)
            val txt = "${line.label.take(2)} ${formatPriceShort(effectivePrice, pricePrecision)}"
            val res = textMeasurer.measure(txt, labelStyle)
            val pH = res.size.height + 4f
            val pTop = (y - pH / 2f).coerceIn(mainTop, (mainTop + mainH - pH).coerceAtLeast(mainTop))
            drawRect(color = line.color, topLeft = Offset(plotW + 1f, pTop), size = Size(priceAxisW - 2f, pH))
            drawText(res, topLeft = Offset(plotW + 3f, pTop + 2f))
        }

        // Live Last-Price Dashed Line + Right-Edge Price / Countdown Pill
        val trailing = candles.lastOrNull()
        if (trailing != null && trailing.close in minP..maxP) {
            val lpY = yForPrice(trailing.close).coerceIn(mainTop, mainTop + mainH)
            val lpColor = if (trailing.close >= trailing.open) StudioChartColors.Bull else StudioChartColors.Bear
            drawLine(
                color = lpColor.copy(alpha = 0.85f),
                start = Offset(0f, lpY),
                end = Offset(plotW, lpY),
                strokeWidth = crosshairStrokePx,
                pathEffect = dashedLineEffect
            )
            val priceRes = textMeasurer.measure(formatPriceShort(trailing.close, pricePrecision), labelStyle)
            val cdRes = countdownText?.takeIf { !trailing.isClosed && it.isNotBlank() }?.let {
                textMeasurer.measure(it, labelStyle)
            }
            val pillH = priceRes.size.height + (cdRes?.size?.height ?: 0) + 6f
            val pillTop = (lpY - pillH / 2f).coerceIn(mainTop, (mainTop + mainH - pillH).coerceAtLeast(mainTop))
            drawRect(color = lpColor, topLeft = Offset(plotW + 1f, pillTop), size = Size(priceAxisW - 2f, pillH))
            drawText(priceRes, topLeft = Offset(plotW + 4f, pillTop + 3f))
            if (cdRes != null) {
                drawText(cdRes, topLeft = Offset(plotW + 4f, pillTop + 3f + priceRes.size.height))
            }
        }

        // === VOLUME HISTOGRAM STRIP ===
        drawLine(StudioChartColors.Divider, Offset(0f, volTop), Offset(totalW, volTop), strokeWidth = 1f)
        clipRect(left = 0f, top = volTop, right = plotW, bottom = volTop + volH) {
            val bodyW = (barWidthPx * 0.68f).coerceAtLeast(2f)
            for (i in firstVisibleIdx..lastVisibleIdx) {
                val c = candles[i]
                val x = xForIndex(i)
                val isBull = c.close >= c.open
                if (maxVol > 0.0) {
                    val vh = ((c.volume / maxVol) * (volH - 12f)).toFloat().coerceAtLeast(1f)
                    drawRect(
                        color = if (isBull) StudioChartColors.VolBull else StudioChartColors.VolBear,
                        topLeft = Offset(x - bodyW / 2f, volTop + volH - vh - 2f),
                        size = Size(bodyW, vh)
                    )
                }
            }
        }
        drawText(textMeasurer.measure("VOL", axisStyle), topLeft = Offset(6f, volTop + 2f))

        // === PANE 2 (SWITCHABLE: OI + FLOW / RAW INTENSITY / TSI) ===
        drawLine(StudioChartColors.Divider, Offset(0f, pane2Top), Offset(totalW, pane2Top), strokeWidth = 1f)
        clipRect(left = 0f, top = pane2Top, right = totalW, bottom = pane2Top + pane2H) {
            when (pane2Mode) {
                Pane2Mode.OI_FLOW -> drawOiFlowPane(
                    bars = bundle.alignedBars,
                    start = firstVisibleIdx,
                    end = lastVisibleIdx,
                    top = pane2Top,
                    height = pane2H,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    textMeasurer = textMeasurer,
                    axisStyle = axisStyle
                )
                Pane2Mode.RAW_INTENSITY -> drawRitPane(
                    points = bundle.rawIntensity,
                    settings = indicatorSettings,
                    start = firstVisibleIdx,
                    end = lastVisibleIdx,
                    top = pane2Top,
                    height = pane2H,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    textMeasurer = textMeasurer,
                    axisStyle = axisStyle
                )
                Pane2Mode.TSI -> drawTsiPane(
                    points = bundle.tsi,
                    oiStatus = oiStatus,
                    start = firstVisibleIdx,
                    end = lastVisibleIdx,
                    top = pane2Top,
                    height = pane2H,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    textMeasurer = textMeasurer,
                    axisStyle = axisStyle
                )
            }
        }

        // === PANE 3 (SWITCHABLE: SMPE / FUNDING / BASIS / VALT SCALE / CROWDING / TSI / RAW INT) ===
        drawLine(StudioChartColors.Divider, Offset(0f, pane3Top), Offset(totalW, pane3Top), strokeWidth = 1f)
        clipRect(left = 0f, top = pane3Top, right = totalW, bottom = pane3Top + pane3H) {
            when (pane3Mode) {
                Pane3Mode.SMPE_RATIO -> drawMetricLinePane(
                    title = "SMPE RATIO",
                    bars = bundle.alignedBars,
                    valueSelector = { it.smpeCapitalRatio },
                    refLine = 1.0,
                    lineColor = StudioChartColors.Cyan,
                    unitSuffix = "x",
                    start = firstVisibleIdx,
                    end = lastVisibleIdx,
                    top = pane3Top,
                    height = pane3H,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    textMeasurer = textMeasurer,
                    axisStyle = axisStyle
                )
                Pane3Mode.FUNDING -> drawMetricLinePane(
                    title = "FUNDING %",
                    bars = bundle.alignedBars,
                    valueSelector = { it.oiFundingRatePct },
                    refLine = 0.0,
                    lineColor = StudioChartColors.Gold,
                    unitSuffix = "%",
                    start = firstVisibleIdx,
                    end = lastVisibleIdx,
                    top = pane3Top,
                    height = pane3H,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    textMeasurer = textMeasurer,
                    axisStyle = axisStyle
                )
                Pane3Mode.BASIS -> drawMetricLinePane(
                    title = "MARK/IDX BASIS %",
                    bars = bundle.alignedBars,
                    valueSelector = { it.oiMarkIndexBasisPct },
                    refLine = 0.0,
                    lineColor = StudioChartColors.Sky,
                    unitSuffix = "%",
                    start = firstVisibleIdx,
                    end = lastVisibleIdx,
                    top = pane3Top,
                    height = pane3H,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    textMeasurer = textMeasurer,
                    axisStyle = axisStyle
                )
                Pane3Mode.VALT_SCALE -> drawMetricLinePane(
                    title = "VALT SCALE",
                    bars = bundle.alignedBars,
                    valueSelector = { it.valtVolScaleFactor },
                    refLine = 1.0,
                    fixedMin = 0.0,
                    fixedMax = 1.15,
                    lineColor = StudioChartColors.GreenBright,
                    colorSelector = { v -> if (v < 1.0) StudioChartColors.Bear else StudioChartColors.GreenBright },
                    unitSuffix = "x",
                    start = firstVisibleIdx,
                    end = lastVisibleIdx,
                    top = pane3Top,
                    height = pane3H,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    textMeasurer = textMeasurer,
                    axisStyle = axisStyle
                )
                Pane3Mode.CROWDING -> drawMetricLinePane(
                    title = "CROWDING RISK",
                    bars = bundle.alignedBars,
                    valueSelector = { it.crowdingRiskScore?.toDouble() },
                    refLine = 60.0,
                    fixedMin = 0.0,
                    fixedMax = 100.0,
                    lineColor = StudioChartColors.Gold,
                    colorSelector = { v ->
                        when {
                            v >= 70.0 -> StudioChartColors.Bear
                            v >= 45.0 -> StudioChartColors.Gold
                            else -> StudioChartColors.Bull
                        }
                    },
                    unitSuffix = "",
                    start = firstVisibleIdx,
                    end = lastVisibleIdx,
                    top = pane3Top,
                    height = pane3H,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    textMeasurer = textMeasurer,
                    axisStyle = axisStyle
                )
                Pane3Mode.TSI -> drawTsiPane(
                    points = bundle.tsi,
                    oiStatus = oiStatus,
                    start = firstVisibleIdx,
                    end = lastVisibleIdx,
                    top = pane3Top,
                    height = pane3H,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    textMeasurer = textMeasurer,
                    axisStyle = axisStyle
                )
                Pane3Mode.RAW_INTENSITY -> drawRitPane(
                    points = bundle.rawIntensity,
                    settings = indicatorSettings,
                    start = firstVisibleIdx,
                    end = lastVisibleIdx,
                    top = pane3Top,
                    height = pane3H,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    textMeasurer = textMeasurer,
                    axisStyle = axisStyle
                )
            }
        }

        // === TIME AXIS (UTC MM-dd HH:mm) ===
        drawLine(StudioChartColors.Divider, Offset(0f, usableH), Offset(totalW, usableH), strokeWidth = 1f)
        val stride = max(1, (visibleBars / 4f).toInt())
        var idx = firstVisibleIdx
        while (idx <= lastVisibleIdx) {
            val x = xForIndex(idx)
            if (x in 24f..(plotW - 40f)) {
                reusableDate.time = candles[idx].openTimeMs
                val res = textMeasurer.measure(timeFmt.format(reusableDate), axisStyle)
                drawText(res, topLeft = Offset(x - res.size.width / 2f, usableH + 4f))
            }
            idx += stride
        }

        // === CROSSHAIR (drawn last so pills stay crisp over live price & order pills) ===
        val chIdx = ChartCrosshairMath.resolveCandleIndex(candles, crosshairOpenTimeMs)
        if (chIdx != null) {
            val cx = xForIndex(chIdx)
            val chCandle = candles[chIdx]
            val chP = crosshairPrice?.takeIf { it.isFinite() && it > 0.0 } ?: chCandle.close

            clipRect(left = 0f, top = 0f, right = plotW, bottom = usableH) {
                drawLine(
                    color = StudioChartColors.CrosshairLine,
                    start = Offset(cx, 0f),
                    end = Offset(cx, usableH),
                    strokeWidth = crosshairStrokePx,
                    pathEffect = crosshairEffect
                )
            }
            if (chP in minP..maxP) {
                val cy = yForPrice(chP)
                clipRect(left = 0f, top = mainTop, right = plotW, bottom = mainTop + mainH) {
                    drawLine(
                        color = StudioChartColors.CrosshairLine,
                        start = Offset(0f, cy),
                        end = Offset(plotW, cy),
                        strokeWidth = crosshairStrokePx,
                        pathEffect = crosshairEffect
                    )
                }
                val pRes = textMeasurer.measure(formatPriceShort(chP, pricePrecision), pillStyle)
                val pillH = pRes.size.height + pillPadV * 2f
                val pillTop = (cy - pillH / 2f).coerceIn(mainTop, (mainTop + mainH - pillH).coerceAtLeast(mainTop))
                drawRect(StudioChartColors.CrosshairPillBg, Offset(plotW + 1f, pillTop), Size(priceAxisW - 2f, pillH))
                drawText(pRes, topLeft = Offset(plotW + pillPadH, pillTop + pillPadV))
            }
            if (cx in 0f..plotW) {
                reusableDate.time = chCandle.openTimeMs
                val tRes = textMeasurer.measure(timeFmt.format(reusableDate), pillStyle)
                val tPillW = tRes.size.width + pillPadH * 2f
                val tPillH = tRes.size.height + pillPadV * 2f
                val tPillLeft = (cx - tPillW / 2f).coerceIn(0f, (plotW - tPillW).coerceAtLeast(0f))
                val tPillTop = (usableH + 1f).coerceAtMost((totalH - tPillH).coerceAtLeast(0f))
                drawRect(StudioChartColors.CrosshairPillBg, Offset(tPillLeft, tPillTop), Size(tPillW, tPillH))
                drawText(tRes, topLeft = Offset(tPillLeft + pillPadH, tPillTop + pillPadV))
            }
        }
    }
}

private fun hexColor(hex: String, fallbackArgb: Long): Color =
    Color(parseColorHexToArgb(hex, fallbackArgb))

private fun regimeShadeArgbFor(bar: AlignedPaneBar, mode: RegimeShadeMode): Long? = when (mode) {
    RegimeShadeMode.OFF -> null
    RegimeShadeMode.STAGE -> when (bar.confirmedStage) {
        "EARLY BULL", "ESTABLISHED BULL" -> 0x1A00C853L
        "LATE-STAGE BULL", "BULL EXHAUSTION" -> 0x1AFF9100L
        "EARLY / ESTABLISHED BEAR" -> 0x1AFF5252L
        "LATE-STAGE BEAR / SQUEEZE RISK" -> 0x1A38BDF8L
        else -> null
    }
    RegimeShadeMode.ORDER_FLOW -> when (bar.ofActiveRegime) {
        "EXPANSIVE BUYING", "SHORT TRAP" -> 0x1D00C853L
        "EXPANSIVE SELLING", "LONG TRAP" -> 0x1DFF5252L
        "BID ABSORPTION", "ASK ABSORPTION" -> 0x1A00E5FFL
        else -> null
    }
    RegimeShadeMode.DEAD_MARKET -> if (bar.valtIsDeadMarket) 0x226B7280L else null
    RegimeShadeMode.CHOPPY -> if (bar.isChoppy) 0x22FFB300L else null
}

private fun DrawScope.drawRavvOverlay(
    bars: List<RavvPoint>,
    candles: List<OhlcvCandle>,
    start: Int,
    end: Int,
    showLabels: Boolean,
    xForIndex: (Int) -> Float,
    yForPrice: (Double) -> Float,
    textMeasurer: TextMeasurer,
    labelStyle: TextStyle
) {
    // Cloud fills matching RAVV V1.2: fill(u2, u3, red 85%) & fill(l2, l3, blue 85%)
    val shortExecCloud = Color(0x26FF0000L)
    val longExecCloud = Color(0x260055FFL)
    var i = start
    while (i < end) {
        val a = bars[i]
        val b = bars[i + 1]
        if (a.trendActive && b.trendActive && !b.newAnchor) {
            if (a.upper2 != null && a.upper3 != null && b.upper2 != null && b.upper3 != null) {
                val p = Path().apply {
                    moveTo(xForIndex(i), yForPrice(a.upper2))
                    lineTo(xForIndex(i + 1), yForPrice(b.upper2))
                    lineTo(xForIndex(i + 1), yForPrice(b.upper3))
                    lineTo(xForIndex(i), yForPrice(a.upper3))
                    close()
                }
                drawPath(p, shortExecCloud)
            }
            if (a.lower2 != null && a.lower3 != null && b.lower2 != null && b.lower3 != null) {
                val p = Path().apply {
                    moveTo(xForIndex(i), yForPrice(a.lower2))
                    lineTo(xForIndex(i + 1), yForPrice(b.lower2))
                    lineTo(xForIndex(i + 1), yForPrice(b.lower3))
                    lineTo(xForIndex(i), yForPrice(a.lower3))
                    close()
                }
                drawPath(p, longExecCloud)
            }
        }
        i++
    }

    fun plotLine(color: Color, stroke: Float, getter: (RavvPoint) -> Double?) {
        val path = Path()
        var started = false
        for (idx in start..end) {
            val b = bars[idx]
            val v = getter(b)
            if (!b.trendActive || v == null || !v.isFinite() || b.newAnchor) {
                if (b.newAnchor && b.trendActive && v != null && v.isFinite()) {
                    path.moveTo(xForIndex(idx), yForPrice(v))
                    started = true
                } else {
                    started = false
                }
                continue
            }
            val pt = Offset(xForIndex(idx), yForPrice(v))
            if (!started) {
                path.moveTo(pt.x, pt.y)
                started = true
            } else {
                path.lineTo(pt.x, pt.y)
            }
        }
        drawPath(path, color, style = Stroke(width = stroke))
    }

    plotLine(hexColor("#FFFFFF", 0xFFFFFFFFL), 2.2f) { it.adxVwap }
    plotLine(hexColor("#B3FFAA00", 0xB3FFAA00L), 1.2f) { it.upper1 }
    plotLine(hexColor("#E6FF5500", 0xE6FF5500L), 1.4f) { it.upper2 }
    plotLine(hexColor("#FFFF0000", 0xFFFF0000L), 1.5f) { it.upper3 }
    plotLine(hexColor("#B300FFAA", 0xB300FFAAL), 1.2f) { it.lower1 }
    plotLine(hexColor("#E600E6FF", 0xE600E6FFL), 1.4f) { it.lower2 }
    plotLine(hexColor("#FF0055FF", 0xFF0055FFL), 1.5f) { it.lower3 }

    if (showLabels) {
        for (idx in start..end) {
            val b = bars[idx]
            if (!b.newAnchor && !b.trendEnded) continue
            val tag = if (b.newAnchor) "START" else "END"
            val bg = if (b.newAnchor) StudioChartColors.Bull else StudioChartColors.Bear
            val res = textMeasurer.measure(tag, labelStyle)
            val x = xForIndex(idx) - res.size.width / 2f
            val high = candles.getOrNull(idx)?.high ?: continue
            val y = (yForPrice(high) - res.size.height - 6f).coerceAtLeast(2f)
            drawRect(bg.copy(alpha = 0.85f), Offset(x - 3f, y - 2f), Size(res.size.width + 6f, res.size.height + 4f))
            drawText(res, topLeft = Offset(x, y))
        }
    }
}

private fun DrawScope.drawOiFlowPane(
    bars: List<AlignedPaneBar>,
    start: Int,
    end: Int,
    top: Float,
    height: Float,
    plotW: Float,
    xForIndex: (Int) -> Float,
    textMeasurer: TextMeasurer,
    axisStyle: TextStyle
) {
    drawText(textMeasurer.measure("OIΔ% (hist) · OI20% (sky) · OFΔ% (gold)", axisStyle), topLeft = Offset(6f, top + 2f))
    if (bars.isEmpty()) return

    val safeStart = max(0, start)
    val safeEnd = min(end, bars.lastIndex)
    if (safeEnd < safeStart) return

    var maxAbsOi = 0.5
    var maxAbsFlow = 15.0
    var maxEffort = 2.0
    for (i in safeStart..safeEnd) {
        val b = bars[i]
        b.oiDeltaPercent?.let { if (abs(it) > maxAbsOi) maxAbsOi = abs(it) }
        b.oiDelta20Pct?.let { if (abs(it) > maxAbsOi) maxAbsOi = abs(it) }
        if (abs(b.ofDeltaPct) > maxAbsFlow) maxAbsFlow = abs(b.ofDeltaPct)
        b.ofEffortRatio?.let { if (it > maxEffort) maxEffort = it }
    }
    maxAbsOi *= 1.15
    maxAbsFlow *= 1.15
    val pTop = top + 14f
    val pH = (height - 18f).coerceAtLeast(20f)
    val zeroY = pTop + pH / 2f

    fun yForOi(v: Double): Float = zeroY - ((v / maxAbsOi).toFloat() * (pH / 2f))
    fun yForFlow(v: Double): Float = zeroY - ((v / maxAbsFlow).toFloat() * (pH / 2f))
    fun yForEffort(v: Double): Float = pTop + pH - ((v.coerceAtLeast(0.0) / maxEffort).toFloat() * pH)

    drawLine(StudioChartColors.Grid, Offset(0f, zeroY), Offset(plotW, zeroY), strokeWidth = 1f)
    drawText(textMeasurer.measure(String.format(Locale.US, "%+.1f%%", maxAbsOi), axisStyle), topLeft = Offset(plotW + 4f, pTop))
    drawText(textMeasurer.measure(String.format(Locale.US, "%+.1f%%", -maxAbsOi), axisStyle), topLeft = Offset(plotW + 4f, pTop + pH - 10f))

    val bodyW = ((if (safeEnd > safeStart) abs(xForIndex(safeStart + 1) - xForIndex(safeStart)) else 6f) * 0.6f).coerceIn(2f, 16f)
    val oi20Path = Path()
    val flowPath = Path()
    val effortPath = Path()
    var oi20Started = false
    var flowStarted = false
    var effortStarted = false

    clipRect(left = 0f, top = top, right = plotW, bottom = top + height) {
        for (i in safeStart..safeEnd) {
            val b = bars[i]
            val x = xForIndex(i)
            b.oiDeltaPercent?.takeIf { it.isFinite() }?.let { oi ->
                val y = yForOi(oi)
                val rectTop = min(zeroY, y)
                val rectH = max(1f, abs(y - zeroY))
                drawRect(
                    color = if (oi >= 0.0) StudioChartColors.Bull.copy(alpha = 0.55f) else StudioChartColors.Bear.copy(alpha = 0.55f),
                    topLeft = Offset(x - bodyW / 2f, rectTop),
                    size = Size(bodyW, rectH)
                )
            }
            val oi20 = b.oiDelta20Pct
            if (oi20 != null && oi20.isFinite()) {
                val pt = Offset(x, yForOi(oi20))
                if (!oi20Started) { oi20Path.moveTo(pt.x, pt.y); oi20Started = true } else oi20Path.lineTo(pt.x, pt.y)
            } else oi20Started = false

            val fPt = Offset(x, yForFlow(b.ofDeltaPct))
            if (!flowStarted) { flowPath.moveTo(fPt.x, fPt.y); flowStarted = true } else flowPath.lineTo(fPt.x, fPt.y)

            val eff = b.ofEffortRatio
            if (eff != null && eff.isFinite()) {
                val ePt = Offset(x, yForEffort(eff))
                if (!effortStarted) { effortPath.moveTo(ePt.x, ePt.y); effortStarted = true } else effortPath.lineTo(ePt.x, ePt.y)
            } else effortStarted = false
        }
        drawPath(oi20Path, StudioChartColors.Sky, style = Stroke(width = 1.6f))
        drawPath(flowPath, StudioChartColors.Gold, style = Stroke(width = 1.5f))
        drawPath(effortPath, StudioChartColors.Purple.copy(alpha = 0.8f), style = Stroke(width = 1.1f))
    }
}

private fun DrawScope.drawTsiPane(
    points: List<TsiPoint>,
    oiStatus: OiAvailabilityStatus,
    start: Int,
    end: Int,
    top: Float,
    height: Float,
    plotW: Float,
    xForIndex: (Int) -> Float,
    textMeasurer: TextMeasurer,
    axisStyle: TextStyle
) {
    val label = "TSI · ${oiStatus.label}"
    drawText(textMeasurer.measure(label, axisStyle), topLeft = Offset(6f, top + 2f))
    if (points.isEmpty()) return

    val pTop = top + 14f
    val pH = (height - 18f).coerceAtLeast(20f)
    fun yForTsi(v: Double): Float = pTop + (((100.0 - v.coerceIn(0.0, 100.0)) / 100.0) * pH).toFloat()

    for (lvl in listOf(40.0, 50.0, 80.0)) {
        val y = yForTsi(lvl)
        drawLine(StudioChartColors.Grid, Offset(0f, y), Offset(plotW, y), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
        drawText(textMeasurer.measure("${lvl.toInt()}%", axisStyle), topLeft = Offset(plotW + 4f, y - 5f))
    }

    val safeStart = max(0, start)
    val safeEnd = min(end, points.lastIndex)
    clipRect(left = 0f, top = top, right = plotW, bottom = top + height) {
        var i = safeStart
        while (i < safeEnd) {
            val a = points[i]
            val b = points[i + 1]
            val col = when {
                b.tsi >= 80.0 -> StudioChartColors.GreenBright
                b.tsi >= 60.0 -> StudioChartColors.Lime
                b.tsi >= 40.0 -> StudioChartColors.Yellow
                else -> StudioChartColors.Bear
            }
            drawLine(col, Offset(xForIndex(i), yForTsi(a.tsi)), Offset(xForIndex(i + 1), yForTsi(b.tsi)), strokeWidth = 2.2f)
            i++
        }
    }
}

private fun DrawScope.drawRitPane(
    points: List<RawIntensityPoint>,
    settings: IndicatorSettings,
    start: Int,
    end: Int,
    top: Float,
    height: Float,
    plotW: Float,
    xForIndex: (Int) -> Float,
    textMeasurer: TextMeasurer,
    axisStyle: TextStyle
) {
    drawText(textMeasurer.measure("RIT (VALT Style)", axisStyle), topLeft = Offset(6f, top + 2f))
    if (points.isEmpty()) return

    val safeStart = max(0, start)
    val safeEnd = min(end, points.lastIndex)
    var maxV = max(settings.rawHighTargetPct, 2.0) * 1.15
    for (i in safeStart..safeEnd) {
        if (points[i].rawMovePct > maxV) maxV = points[i].rawMovePct * 1.1
    }
    val pTop = top + 14f
    val pH = (height - 18f).coerceAtLeast(20f)
    fun yForRit(v: Double): Float = pTop + (((maxV - v.coerceIn(0.0, maxV)) / maxV) * pH).toFloat()

    val floorY = yForRit(settings.rawMinFloorPct)
    val highY = yForRit(settings.rawHighTargetPct)
    drawLine(StudioChartColors.Gold.copy(alpha = 0.55f), Offset(0f, floorY), Offset(plotW, floorY), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
    drawLine(StudioChartColors.GreenBright.copy(alpha = 0.45f), Offset(0f, highY), Offset(plotW, highY), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)))
    drawText(textMeasurer.measure(String.format(Locale.US, "%.1f%%", maxV), axisStyle), topLeft = Offset(plotW + 4f, pTop))

    clipRect(left = 0f, top = top, right = plotW, bottom = top + height) {
        val smaPath = Path()
        var started = false
        for (i in safeStart..safeEnd) {
            val b = points[i]
            val x = xForIndex(i)
            val col = if (b.isRising) StudioChartColors.GreenBright else StudioChartColors.Bear
            drawLine(col.copy(alpha = 0.8f), Offset(x, yForRit(0.0) - 2f), Offset(x, yForRit(b.rawMovePct)), strokeWidth = 2.4f)
            if (b.isSpike) drawCircle(StudioChartColors.GreenBright, radius = 3.2f, center = Offset(x, yForRit(b.rawMovePct)))
            else if (b.isDrop) drawCircle(StudioChartColors.Bear, radius = 2.8f, center = Offset(x, yForRit(b.rawMovePct)))

            val sma = b.yardstickSma
            if (sma != null && sma.isFinite()) {
                val pt = Offset(x, yForRit(sma))
                if (!started) { smaPath.moveTo(pt.x, pt.y); started = true } else smaPath.lineTo(pt.x, pt.y)
            } else started = false
        }
        drawPath(smaPath, StudioChartColors.Orange, style = Stroke(width = 1.6f))
    }
}

private fun DrawScope.drawMetricLinePane(
    title: String,
    bars: List<AlignedPaneBar>,
    valueSelector: (AlignedPaneBar) -> Double?,
    refLine: Double?,
    lineColor: Color,
    unitSuffix: String,
    start: Int,
    end: Int,
    top: Float,
    height: Float,
    plotW: Float,
    xForIndex: (Int) -> Float,
    textMeasurer: TextMeasurer,
    axisStyle: TextStyle,
    fixedMin: Double? = null,
    fixedMax: Double? = null,
    colorSelector: ((Double) -> Color)? = null
) {
    drawText(textMeasurer.measure(title, axisStyle), topLeft = Offset(6f, top + 2f))
    if (bars.isEmpty()) return

    val safeStart = max(0, start)
    val safeEnd = min(end, bars.lastIndex)
    var minV = fixedMin ?: Double.MAX_VALUE
    var maxV = fixedMax ?: -Double.MAX_VALUE
    if (fixedMin == null || fixedMax == null) {
        for (i in safeStart..safeEnd) {
            val v = valueSelector(bars[i])?.takeIf { it.isFinite() } ?: continue
            if (fixedMin == null && v < minV) minV = v
            if (fixedMax == null && v > maxV) maxV = v
        }
        refLine?.let {
            if (fixedMin == null && it < minV) minV = it
            if (fixedMax == null && it > maxV) maxV = it
        }
    }
    if (minV == Double.MAX_VALUE || maxV <= minV) {
        val base = refLine ?: 0.0
        minV = base - 1.0
        maxV = base + 1.0
    } else if (fixedMin == null && fixedMax == null) {
        val pad = (maxV - minV) * 0.12
        minV -= pad
        maxV += pad
    }

    val pTop = top + 14f
    val pH = (height - 18f).coerceAtLeast(20f)
    fun yForV(v: Double): Float = pTop + (((maxV - v.coerceIn(minV, maxV)) / (maxV - minV)) * pH).toFloat()

    refLine?.let { rl ->
        if (rl in minV..maxV) {
            val ry = yForV(rl)
            drawLine(StudioChartColors.Grid, Offset(0f, ry), Offset(plotW, ry), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
        }
    }
    drawText(textMeasurer.measure(String.format(Locale.US, "%.2f%s", maxV, unitSuffix), axisStyle), topLeft = Offset(plotW + 4f, pTop))
    drawText(textMeasurer.measure(String.format(Locale.US, "%.2f%s", minV, unitSuffix), axisStyle), topLeft = Offset(plotW + 4f, pTop + pH - 10f))

    clipRect(left = 0f, top = top, right = plotW, bottom = top + height) {
        var i = safeStart
        while (i < safeEnd) {
            val va = valueSelector(bars[i])?.takeIf { it.isFinite() }
            val vb = valueSelector(bars[i + 1])?.takeIf { it.isFinite() }
            if (va != null && vb != null) {
                val col = colorSelector?.invoke(vb) ?: lineColor
                drawLine(col, Offset(xForIndex(i), yForV(va)), Offset(xForIndex(i + 1), yForV(vb)), strokeWidth = 1.9f)
            }
            i++
        }
    }
}

internal fun formatPriceShort(price: Double, precision: Int): String {
    if (!price.isFinite()) return "--"
    val p = when {
        abs(price) < 0.01 -> precision.coerceIn(6, 8)
        abs(price) < 1.0 -> precision.coerceIn(4, 8)
        else -> precision.coerceIn(1, 6)
    }
    return String.format(Locale.US, "%.${p}f", price)
}
