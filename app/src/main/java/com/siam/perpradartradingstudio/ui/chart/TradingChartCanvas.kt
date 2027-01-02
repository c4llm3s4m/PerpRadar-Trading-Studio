package com.siam.perpradartradingstudio.ui.chart

import android.os.SystemClock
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.siam.perpradartradingstudio.data.model.AlignedPaneBar
import com.siam.perpradartradingstudio.data.model.ChartAxisTimezone
import com.siam.perpradartradingstudio.data.model.ChartIndicatorBundle
import com.siam.perpradartradingstudio.data.model.ChartPaneSettings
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
import kotlin.math.round

private object StudioChartColors {
    val Bg = Color(0xFF121316)
    val Grid = Color(0x1894A3B8)
    val GridRef = Color(0x3894A3B8)
    val AxisText = Color(0xFF9CA3AF)
    val Divider = Color(0xFF2E313A)
    val Bull = Color(0xFF00C853)
    val Bear = Color(0xFFFF5252)
    val VolBull = Color(0x6600C853)
    val VolBear = Color(0x66FF5252)
    val VolPillBull = Color(0xFF1E7E4A)
    val VolPillBear = Color(0xFFB83B3B)
    val Cyan = Color(0xFF00E6FF)
    val GrayLowAdx = Color(0x88787B86)
    val CrosshairLine = Color(0xCC94A3B8)
    val CrosshairPillBg = Color(0xFF334155)
    val CrosshairPillText = Color(0xFFFFFFFF)
    val CrosshairDeltaPos = Color(0xFF6EE7B7)
    val CrosshairDeltaNeg = Color(0xFFFCA5A5)
    val QuickOrderBg = Color(0xFF2B3D54)
    val QuickOrderBorder = Color(0xFF60A5FA)
    val HudCardBg = Color(0xDE161A22)
    val HudCardBorder = Color(0xFF3B475C)
    val HudLabelMuted = Color(0xFF94A3B8)
    val RangeBadgePosBg = Color(0xEB103824)
    val RangeBadgeNegBg = Color(0xEB45161B)
    val PillDarkText = Color(0xFF0E1117)
    val Sky = Color(0xFF38BDF8)
    val Gold = Color(0xFFFFB300)
    val Purple = Color(0xFFA855F7)
    val Orange = Color(0xFFFF9800)
    val GreenBright = Color(0xFF00E676)
}

private data class RightAxisStyle(
    val axisLabelX: Float,
    val pillLeft: Float,
    val pillWidth: Float,
    val pillCornerPx: Float,
    val pillTextPadX: Float,
    val axisStyle: TextStyle,
    val pillStyleLight: TextStyle,
    val pillStyleDark: TextStyle
) {
    fun pillStyleFor(bgColor: Color): TextStyle =
        if (bgColor.luminance() >= 0.43f) pillStyleDark else pillStyleLight
}

private data class Pane1AxisPillVisual(
    val bgColor: Color,
    val primaryText: TextLayoutResult,
    val secondaryText: TextLayoutResult? = null,
    val topPadPx: Float = 2f,
    val lineGapPx: Float = 2f,
    val leftPadPx: Float = 4f
)

private data class PreparedSubPanePill(
    val res: TextLayoutResult,
    val bgColor: Color,
    val top: Float,
    val height: Float
) {
    val bottom: Float get() = top + height
}

/**
 * Mutable per-frame pane geometry & scale holder shared cleanly between the Canvas draw pass
 * and the long-lived `pointerInput(Unit)` gesture handler without triggering recomposition.
 */
private class ChartLayoutMetrics {
    var usableH: Float = 100f
    var plotW: Float = 100f
    var main: PaneScaleMetrics = PaneScaleMetrics(CrosshairPane.MAIN, 0f, 100f, 0f, 100f, 0.0, 1.0)
    var volume: PaneScaleMetrics = PaneScaleMetrics(CrosshairPane.VOLUME)
    var pane2: PaneScaleMetrics = PaneScaleMetrics(CrosshairPane.PANE_2)
    var pane3: PaneScaleMetrics = PaneScaleMetrics(CrosshairPane.PANE_3)
    var pane2HeaderRect: Rect? = null
    var pane3HeaderRect: Rect? = null
    var quickOrderBadgeCenter: Offset? = null
    var quickOrderBadgeRadiusPx: Float = 0f

    fun allPanes(): List<PaneScaleMetrics> = listOf(main, volume, pane2, pane3)
}

private const val CROSSHAIR_LONG_PRESS_MS = 200L
private const val EDGE_SCROLL_TICK_MS = 32L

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
    chartPaneSettings: ChartPaneSettings = ChartPaneSettings(),
    showIndicatorAxisPills: Boolean = true,
    priceLines: List<HorizontalPriceLine> = emptyList(),
    tradeMarkers: List<TradeChartMarker> = emptyList(),
    crosshairOpenTimeMs: Long? = null,
    crosshairPrice: Double? = null,
    crosshairPane: CrosshairPane = CrosshairPane.MAIN,
    crosshairSubPaneValue: Double? = null,
    crosshairMagnetEnabled: Boolean = false,
    crosshairLockEnabled: Boolean = false,
    measureModeEnabled: Boolean = false,
    measureRange: ChartMeasureRange? = null,
    livePrice: Double? = null,
    returnToLatestToken: Int = 0,
    clearAnnotationsToken: Int = 0,
    countdownText: String? = null,
    onCrosshairChanged: (openTimeMs: Long?, price: Double?, pane: CrosshairPane, subPaneValue: Double?) -> Unit = { _, _, _, _ -> },
    onMeasureRangeChanged: (ChartMeasureRange?) -> Unit = {},
    onPendingMeasureChanged: (Boolean) -> Unit = {},
    onQuickOrderBadgeTapped: (price: Double, anchorPx: Offset) -> Unit = { _, _ -> },
    onPaneHeaderTapped: (CrosshairPane) -> Unit = {},
    onPriceLineDragged: (id: String, newPrice: Double) -> Unit = { _, _ -> },
    onPriceLineDragEnd: (id: String, finalPrice: Double) -> Unit = { _, _ -> },
    onScrolledAwayChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current
    val minPriceAxisW = with(density) { 72.dp.toPx() }
    val axisExtraRightPadPx = with(density) { 4.dp.toPx() }
    val timeAxisH = with(density) { 20.dp.toPx() }
    val axisDividerStrokePx = with(density) { 1.dp.toPx() }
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
    val edgeScrollZonePx = with(density) { 24.dp.toPx() }
    val quickOrderOffsetXPx = with(density) { 22.dp.toPx() }
    val quickOrderBadgeRadiusPx = with(density) { 10.dp.toPx() }
    val quickOrderHitRadiusPx = with(density) { 22.dp.toPx() }
    val hudTopOffsetPx = with(density) { (26f * max(1f, fontScale)).dp.toPx() }
    val hudMarginPx = with(density) { 8.dp.toPx() }
    val hudHysteresisPx = with(density) { 14.dp.toPx() }
    val pillPadH = with(density) { 4.dp.toPx() }
    val pillPadV = with(density) { 2.dp.toPx() }
    val pillCornerPx = with(density) { 2.dp.toPx() }
    val pillTextPadX = with(density) { 3.5.dp.toPx() }
    val pillRightMarginPx = with(density) { 2.dp.toPx() }
    val axisLabelPadX = with(density) { 5.dp.toPx() }
    val pillMinGapPx = with(density) { 1.5.dp.toPx() }
    val minBarPx = with(density) { 2.dp.toPx() }
    val maxBarPx = with(density) { 28.dp.toPx() }

    var barWidthPx by remember { mutableFloatStateOf(with(density) { 7.dp.toPx() }) }
    var scrollRightOffsetBars by remember { mutableFloatStateOf(2f) }

    // Live drag preview state so dragging SL/TP updates at full frame rate before committing on drag end
    var draggingLineId by remember { mutableStateOf<String?>(null) }
    var draggingPreviewPrice by remember { mutableDoubleStateOf(0.0) }

    // Pending 1st tap anchor for two-tap RANGE / Measure mode
    var pendingMeasureAnchor by remember { mutableStateOf<Pair<Long, Double>?>(null) }

    // Non-snapshot side holder for HUD horizontal flip hysteresis (avoids recomposition inside draw)
    val lastHudSideHolder = remember { arrayOf<HudHorizontalSide?>(null) }

    LaunchedEffect(returnToLatestToken) {
        if (returnToLatestToken > 0) {
            scrollRightOffsetBars = 2f
            onScrolledAwayChanged(false)
        }
    }

    LaunchedEffect(clearAnnotationsToken) {
        if (clearAnnotationsToken > 0) {
            pendingMeasureAnchor = null
            onPendingMeasureChanged(false)
        }
    }

    LaunchedEffect(measureModeEnabled) {
        if (!measureModeEnabled && pendingMeasureAnchor != null) {
            pendingMeasureAnchor = null
            onPendingMeasureChanged(false)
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
    val curCrosshairPrice by rememberUpdatedState(crosshairPrice)
    val curCrosshairPane by rememberUpdatedState(crosshairPane)
    val curMagnet by rememberUpdatedState(crosshairMagnetEnabled)
    val curCrosshairLock by rememberUpdatedState(crosshairLockEnabled)
    val curMeasureMode by rememberUpdatedState(measureModeEnabled)
    val curPriceLines by rememberUpdatedState(priceLines)
    val curOnCrosshair by rememberUpdatedState(onCrosshairChanged)
    val curOnMeasureRange by rememberUpdatedState(onMeasureRangeChanged)
    val curOnPendingMeasure by rememberUpdatedState(onPendingMeasureChanged)
    val curOnQuickOrderTap by rememberUpdatedState(onQuickOrderBadgeTapped)
    val curOnPaneHeaderTapped by rememberUpdatedState(onPaneHeaderTapped)
    val curOnLineDragged by rememberUpdatedState(onPriceLineDragged)
    val curOnLineDragEnd by rememberUpdatedState(onPriceLineDragEnd)
    val curOnScrolledAway by rememberUpdatedState(onScrolledAwayChanged)
    val curHaptic by rememberUpdatedState(hapticFeedback)
    val headerHitMinHeightPx = with(density) { 28.dp.toPx() }
    val headerHitPadPx = with(density) { 10.dp.toPx() }

    // Latest per-pane layout & scale metrics shared cleanly with gesture handler
    val layoutMetrics = remember { ChartLayoutMetrics() }

    val axisStyle = remember {
        TextStyle(color = StudioChartColors.AxisText, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
    }
    val labelStyle = remember {
        TextStyle(color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
    val axisPillStyleLight = remember {
        TextStyle(
            color = Color.White,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
    val axisPillStyleDark = remember {
        TextStyle(
            color = StudioChartColors.PillDarkText,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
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
    val crosshairDeltaPosStyle = remember {
        TextStyle(
            color = StudioChartColors.CrosshairDeltaPos,
            fontSize = 7.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
    val crosshairDeltaNegStyle = remember {
        TextStyle(
            color = StudioChartColors.CrosshairDeltaNeg,
            fontSize = 7.5.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
    val hudTextStyle = remember {
        TextStyle(
            color = Color(0xFFF1F5F9),
            fontSize = 8.5.sp,
            fontFamily = FontFamily.Monospace
        )
    }
    val rangeBadgePrimaryStyle = remember {
        TextStyle(
            color = Color.White,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace
        )
    }
    val rangeBadgeSecondaryStyle = remember {
        TextStyle(
            color = Color(0xFFE2E8F0),
            fontSize = 8.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
    }
    val axisTimeZone = remember(chartPaneSettings.axisTimezone) {
        if (chartPaneSettings.axisTimezone == ChartAxisTimezone.UTC) {
            TimeZone.getTimeZone("UTC")
        } else {
            TimeZone.getDefault()
        }
    }
    val timeFmt = remember(axisTimeZone) {
        SimpleDateFormat("MM-dd HH:mm", Locale.US).apply { timeZone = axisTimeZone }
    }
    val reusableDate = remember { Date() }

    // Dynamically widen right-axis column only when 8-decimal prices / prefixes / large OS fontScale
    // exceed the 72.dp baseline, preventing trailing digit clipping (capped at 34% of canvas width).
    val samplePriceRef = candles.lastOrNull()?.close?.takeIf { it.isFinite() && it > 0.0 } ?: 100.0
    val samplePriceDigits = formatPriceShort(samplePriceRef, pricePrecision)
        .map { if (it.isDigit()) '8' else it }
        .joinToString("")
    val hasPriceLines = priceLines.isNotEmpty()
    val desiredPriceAxisW = remember(samplePriceDigits, hasPriceLines, density.density, density.fontScale) {
        val tickW = textMeasurer.measure(samplePriceDigits, axisStyle, maxLines = 1, softWrap = false).size.width.toFloat()
        val subPaneSampleW = textMeasurer.measure("+100.0%", axisStyle, maxLines = 1, softWrap = false).size.width.toFloat()
        val pillSample = if (hasPriceLines) "EN $samplePriceDigits" else samplePriceDigits
        val pillW = textMeasurer.measure(pillSample, axisPillStyleLight, maxLines = 1, softWrap = false).size.width.toFloat()
        val crosshairW = max(
            max(
                textMeasurer.measure(samplePriceDigits, pillStyle, maxLines = 1, softWrap = false).size.width.toFloat(),
                textMeasurer.measure("+0.0085%", pillStyle, maxLines = 1, softWrap = false).size.width.toFloat()
            ),
            textMeasurer.measure("+100.00%", crosshairDeltaPosStyle, maxLines = 1, softWrap = false).size.width.toFloat()
        )
        val neededTickW = max(tickW, subPaneSampleW) + axisLabelPadX + pillRightMarginPx + axisExtraRightPadPx
        val neededPillW = max(
            pillW + axisDividerStrokePx + pillTextPadX * 2f + pillRightMarginPx,
            crosshairW + axisDividerStrokePx + pillPadH * 2f + pillRightMarginPx
        )
        max(minPriceAxisW, max(neededTickW, neededPillW))
    }
    val curDesiredPriceAxisW by rememberUpdatedState(desiredPriceAxisW)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val listAtDown = curCandles
                    if (listAtDown.isEmpty()) return@awaitEachGesture

                    val touchSlop = viewConfiguration.touchSlop
                    val activePriceAxisW = min(curDesiredPriceAxisW, size.width * 0.34f).coerceAtLeast(1f)
                    val plotW = (size.width - activePriceAxisW).coerceAtLeast(10f)
                    val usableH = layoutMetrics.usableH.coerceAtLeast(60f)
                    val mainMetricsAtDown = layoutMetrics.main
                    val mainTop = mainMetricsAtDown.paneTop
                    val mainH = mainMetricsAtDown.paneH.coerceAtLeast(10f)
                    val minPAtDown = mainMetricsAtDown.minVal
                    val maxPAtDown = mainMetricsAtDown.maxVal

                    var lastSnappedOpenTimeMs: Long? = null

                    fun emitCrosshairAt(
                        pos: Offset,
                        triggerStepHaptic: Boolean,
                        clampToBounds: Boolean = true
                    ) {
                        val list = curCandles
                        val clampedX = pos.x.coerceIn(0f, plotW)
                        val clampedY = pos.y.coerceIn(0f, usableH)
                        val idx = if (clampToBounds) {
                            ChartCrosshairMath.mapScrubTouchToCandleIndex(
                                touchX = clampedX,
                                touchY = clampedY,
                                plotW = plotW,
                                usableH = usableH,
                                barWidthPx = barWidthPx,
                                scrollRightOffsetBars = scrollRightOffsetBars,
                                candleCount = list.size
                            )
                        } else {
                            ChartCrosshairMath.mapTouchToCandleIndex(
                                touchX = clampedX,
                                touchY = clampedY,
                                plotW = plotW,
                                usableH = usableH,
                                barWidthPx = barWidthPx,
                                scrollRightOffsetBars = scrollRightOffsetBars,
                                candleCount = list.size
                            )
                        } ?: return
                        val c = list[idx]
                        val mainM = layoutMetrics.main
                        val detectedPane = ChartCrosshairMath.detectCrosshairPane(clampedY, layoutMetrics.allPanes())
                        val hitPane = ChartCrosshairMath.resolveCrosshairTargetPane(detectedPane, mainM)
                        val price: Double?
                        val subVal: Double?
                        if (hitPane.pane == CrosshairPane.MAIN) {
                            price = ChartCrosshairMath.resolveCrosshairPrice(
                                touchY = clampedY,
                                mainTop = mainM.paneTop,
                                mainH = mainM.paneH,
                                minP = mainM.minVal,
                                maxP = mainM.maxVal,
                                candle = c,
                                magnetEnabled = curMagnet
                            )
                            subVal = null
                        } else {
                            price = c.close.takeIf { it.isFinite() && it > 0.0 }
                            subVal = ChartCrosshairMath.valueForSubPaneY(clampedY, hitPane)
                        }
                        if (triggerStepHaptic && lastSnappedOpenTimeMs != null && c.openTimeMs != lastSnappedOpenTimeMs) {
                            curHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        lastSnappedOpenTimeMs = c.openTimeMs
                        curOnCrosshair(c.openTimeMs, price, hitPane.pane, subVal)
                    }

                    fun resolveMainMeasurePoint(
                        pos: Offset,
                        clampToBounds: Boolean = true
                    ): Triple<Int, Long, Double>? {
                        val list = curCandles
                        val clampedX = pos.x.coerceIn(0f, plotW)
                        val clampedY = pos.y.coerceIn(0f, usableH)
                        val idx = if (clampToBounds) {
                            ChartCrosshairMath.mapScrubTouchToCandleIndex(
                                touchX = clampedX,
                                touchY = clampedY,
                                plotW = plotW,
                                usableH = usableH,
                                barWidthPx = barWidthPx,
                                scrollRightOffsetBars = scrollRightOffsetBars,
                                candleCount = list.size
                            )
                        } else {
                            ChartCrosshairMath.mapTouchToCandleIndex(
                                touchX = clampedX,
                                touchY = clampedY,
                                plotW = plotW,
                                usableH = usableH,
                                barWidthPx = barWidthPx,
                                scrollRightOffsetBars = scrollRightOffsetBars,
                                candleCount = list.size
                            )
                        } ?: return null
                        val c = list[idx]
                        val mainM = layoutMetrics.main
                        val clampedMainY = clampedY.coerceIn(mainM.paneTop, mainM.paneBottom)
                        val price = ChartCrosshairMath.resolveCrosshairPrice(
                            touchY = clampedMainY,
                            mainTop = mainM.paneTop,
                            mainH = mainM.paneH,
                            minP = mainM.minVal,
                            maxP = mainM.maxVal,
                            candle = c,
                            magnetEnabled = curMagnet
                        ) ?: return null
                        return Triple(idx, c.openTimeMs, price)
                    }

                    fun applyEdgeAutoScroll(nowUptimeMs: Long, lastTickUptimeMs: Long, posX: Float): Boolean {
                        val list = curCandles
                        if (list.isEmpty()) return false
                        val rawBars = ChartCrosshairMath.computeEdgeAutoScrollBars(
                            touchX = posX,
                            plotW = plotW,
                            edgeZonePx = edgeScrollZonePx,
                            maxBarsPerTick = 0.65f
                        )
                        if (rawBars == 0f) return false
                        val elapsedScale = (nowUptimeMs - lastTickUptimeMs).coerceIn(1L, 64L).toFloat() /
                            EDGE_SCROLL_TICK_MS.toFloat()
                        val delta = rawBars * elapsedScale
                        val visibleBars = (plotW / barWidthPx).coerceAtLeast(1f)
                        val hardMinOffset = -(list.size - 5).coerceAtLeast(2).toFloat()
                        val leftEdgeStopOffset = (visibleBars - (list.size - 1)).coerceAtLeast(hardMinOffset)
                        val minLeftOffset = min(scrollRightOffsetBars, leftEdgeStopOffset)
                        val maxRightOffset = max(scrollRightOffsetBars, 2f)
                        val next = (scrollRightOffsetBars + delta).coerceIn(minLeftOffset, maxRightOffset)
                        if (abs(next - scrollRightOffsetBars) < 1e-4f) return false
                        scrollRightOffsetBars = next
                        curOnScrolledAway(scrollRightOffsetBars < -2.5f)
                        return true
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

                    // Priority 0: `+` Quick-Order badge tap in Main pane (generous tablet hit radius)
                    val quickBadgeCenter = layoutMetrics.quickOrderBadgeCenter
                    val activeMainPrice = curCrosshairPrice?.takeIf { it.isFinite() && it > 0.0 }
                        ?: ChartCrosshairMath.resolveCandleIndex(listAtDown, curCrosshairTs)
                            ?.let { listAtDown[it].close.takeIf { p -> p.isFinite() && p > 0.0 } }
                    var badgeFallthroughScrub = false
                    var badgeFallthroughTransform = false
                    var badgeFallthroughPos = down.position
                    if (!curMeasureMode &&
                        quickBadgeCenter != null &&
                        curCrosshairTs != null &&
                        curCrosshairPane == CrosshairPane.MAIN &&
                        activeMainPrice != null
                    ) {
                        val hitR = max(layoutMetrics.quickOrderBadgeRadiusPx * 1.9f, quickOrderHitRadiusPx)
                        if ((down.position - quickBadgeCenter).getDistance() <= hitR) {
                            var badgeTapped = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    event.changes.forEach { it.consume() }
                                    badgeTapped = true
                                    break
                                }
                                if (pressed.size >= 2) {
                                    badgeFallthroughTransform = true
                                    break
                                }
                                val ch = pressed.first()
                                badgeFallthroughPos = ch.position
                                if ((ch.position - down.position).getDistance() > touchSlop) {
                                    if (curCrosshairLock) {
                                        badgeFallthroughScrub = true
                                    } else {
                                        badgeFallthroughTransform = true
                                    }
                                    if (ch.positionChanged()) ch.consume()
                                    break
                                }
                            }
                            if (badgeTapped) {
                                down.consume()
                                curHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                curOnQuickOrderTap(activeMainPrice, quickBadgeCenter)
                                return@awaitEachGesture
                            }
                        }
                    }

                    // Priority 0b: Pane 2 / Pane 3 header legend pill tap -> jump straight to settings tab
                    if (!badgeFallthroughScrub && !badgeFallthroughTransform) {
                        val hitHeaderPane = ChartCrosshairMath.hitTestPaneHeader(
                            touchX = down.position.x,
                            touchY = down.position.y,
                            plotW = plotW,
                            headerHitPadPx = headerHitPadPx,
                            headerHitMinHeightPx = headerHitMinHeightPx,
                            candidates = listOf(
                                Triple(
                                    CrosshairPane.PANE_2,
                                    layoutMetrics.pane2,
                                    layoutMetrics.pane2HeaderRect?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) }
                                ),
                                Triple(
                                    CrosshairPane.PANE_3,
                                    layoutMetrics.pane3,
                                    layoutMetrics.pane3HeaderRect?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) }
                                )
                            )
                        )

                        if (hitHeaderPane != null) {
                            var headerTapped = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    event.changes.forEach { it.consume() }
                                    headerTapped = true
                                    break
                                }
                                if (pressed.size >= 2) {
                                    badgeFallthroughTransform = true
                                    break
                                }
                                val ch = pressed.first()
                                badgeFallthroughPos = ch.position
                                if ((ch.position - down.position).getDistance() > touchSlop) {
                                    if (curCrosshairLock && !curMeasureMode) {
                                        badgeFallthroughScrub = true
                                    } else {
                                        badgeFallthroughTransform = true
                                    }
                                    if (ch.positionChanged()) ch.consume()
                                    break
                                }
                            }
                            if (headerTapped) {
                                down.consume()
                                curHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                curOnPaneHeaderTapped(hitHeaderPane)
                                return@awaitEachGesture
                            }
                        }
                    }

                    // Priority 1: RANGE / Measure Mode (supports drag-to-measure, 2-tap anchor, and 2-finger pinch zoom)
                    if (curMeasureMode &&
                        !badgeFallthroughTransform &&
                        down.position.x in 0f..plotW &&
                        down.position.y in 0f..usableH
                    ) {
                        val startPt = resolveMainMeasurePoint(down.position)
                        var measureTransforming = false
                        var measureDragging = false
                        var measureLastPos = down.position

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                if (startPt != null) {
                                    val anchor = pendingMeasureAnchor
                                    if (anchor == null) {
                                        pendingMeasureAnchor = startPt.second to startPt.third
                                        curOnMeasureRange(null)
                                        curOnPendingMeasure(true)
                                        curHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    } else {
                                        pendingMeasureAnchor = null
                                        curOnPendingMeasure(false)
                                        curOnMeasureRange(
                                            ChartMeasureRange(
                                                startOpenTimeMs = anchor.first,
                                                startPrice = anchor.second,
                                                endOpenTimeMs = startPt.second,
                                                endPrice = startPt.third
                                            )
                                        )
                                        curHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                }
                                return@awaitEachGesture
                            }
                            if (pressed.size >= 2) {
                                measureTransforming = true
                                break
                            }
                            val ch = pressed.first()
                            measureLastPos = ch.position
                            if ((ch.position - down.position).getDistance() > touchSlop) {
                                measureDragging = true
                                if (ch.positionChanged()) ch.consume()
                                break
                            }
                        }

                        if (measureDragging && startPt != null) {
                            pendingMeasureAnchor = null
                            curOnPendingMeasure(false)
                            lastSnappedOpenTimeMs = startPt.second
                            curHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            resolveMainMeasurePoint(measureLastPos, clampToBounds = true)?.let { endPt ->
                                curOnMeasureRange(
                                    ChartMeasureRange(startPt.second, startPt.third, endPt.second, endPt.third)
                                )
                            }
                            var lastEdgeMs = SystemClock.uptimeMillis()
                            while (true) {
                                val nearEdge = measureLastPos.x < edgeScrollZonePx || measureLastPos.x > plotW - edgeScrollZonePx
                                val event = if (nearEdge) {
                                    withTimeoutOrNull(EDGE_SCROLL_TICK_MS) { awaitPointerEvent() }
                                } else {
                                    awaitPointerEvent()
                                }
                                if (event == null) {
                                    val nowUptime = SystemClock.uptimeMillis()
                                    if (applyEdgeAutoScroll(nowUptime, lastEdgeMs, measureLastPos.x)) {
                                        resolveMainMeasurePoint(measureLastPos, clampToBounds = true)?.let { endPt ->
                                            if (lastSnappedOpenTimeMs != null && endPt.second != lastSnappedOpenTimeMs) {
                                                curHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                            lastSnappedOpenTimeMs = endPt.second
                                            curOnMeasureRange(
                                                ChartMeasureRange(startPt.second, startPt.third, endPt.second, endPt.third)
                                            )
                                        }
                                    }
                                    lastEdgeMs = nowUptime
                                    continue
                                }
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                if (pressed.size >= 2) {
                                    measureTransforming = true
                                    break
                                }
                                val ch = pressed.first()
                                measureLastPos = ch.position
                                val nowUptime = SystemClock.uptimeMillis()
                                if (measureLastPos.x < edgeScrollZonePx || measureLastPos.x > plotW - edgeScrollZonePx) {
                                    if (nowUptime - lastEdgeMs >= EDGE_SCROLL_TICK_MS) {
                                        applyEdgeAutoScroll(nowUptime, lastEdgeMs, measureLastPos.x)
                                        lastEdgeMs = nowUptime
                                    }
                                } else {
                                    lastEdgeMs = nowUptime
                                }
                                resolveMainMeasurePoint(measureLastPos, clampToBounds = true)?.let { endPt ->
                                    if (lastSnappedOpenTimeMs != null && endPt.second != lastSnappedOpenTimeMs) {
                                        curHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    lastSnappedOpenTimeMs = endPt.second
                                    curOnMeasureRange(
                                        ChartMeasureRange(startPt.second, startPt.third, endPt.second, endPt.third)
                                    )
                                }
                                if (ch.positionChanged()) ch.consume()
                            }
                        }

                        if (measureTransforming) {
                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break
                                val zoom = if (event.calculateCentroidSize(useCurrent = false) > 0f) {
                                    event.calculateZoom()
                                } else 1f
                                handleTransform(event.calculatePan().x, zoom)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                        return@awaitEachGesture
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
                    if (!badgeFallthroughScrub && !badgeFallthroughTransform &&
                        hitLine != null &&
                        (down.position.x <= handleGrabZoneW || down.position.x >= plotW)
                    ) {
                        down.consume()
                        startLineDragAtY = down.position.y
                    }

                    var isScrubbing = badgeFallthroughScrub
                    var isTransforming = badgeFallthroughTransform
                    var lastPos = badgeFallthroughPos
                    if (badgeFallthroughScrub) {
                        emitCrosshairAt(lastPos, triggerStepHaptic = false)
                    }

                    if (startLineDragAtY == null && !isScrubbing && !isTransforming) {
                        val lockActive = curCrosshairLock && down.position.x in 0f..plotW && down.position.y in 0f..usableH
                        // Phase 1: tap release, drag past slop (disambiguating SL/TP vertical drag or immediate lock scrub), pinch, or 200ms long-press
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
                                    if (lockActive) {
                                        isScrubbing = true
                                        if (change.positionChanged()) change.consume()
                                        return@withTimeoutOrNull "LOCK_SCRUB"
                                    }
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
                        } else if (phase1Result == "LOCK_SCRUB") {
                            isScrubbing = true
                            emitCrosshairAt(lastPos, triggerStepHaptic = false)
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
                                val detectedPane = ChartCrosshairMath.detectCrosshairPane(
                                    down.position.y,
                                    layoutMetrics.allPanes()
                                )
                                val tappedPane = ChartCrosshairMath.resolveCrosshairTargetPane(
                                    detectedPane,
                                    layoutMetrics.main
                                ).pane
                                if (curCrosshairTs == c.openTimeMs && curCrosshairPane == tappedPane) {
                                    curOnCrosshair(null, null, CrosshairPane.MAIN, null)
                                } else {
                                    emitCrosshairAt(down.position, triggerStepHaptic = false, clampToBounds = false)
                                }
                            } else if (curCrosshairTs != null &&
                                down.position.x in 0f..plotW &&
                                down.position.y in 0f..usableH
                            ) {
                                curOnCrosshair(null, null, CrosshairPane.MAIN, null)
                            }
                            return@awaitEachGesture
                        } else if (phase1Result == null && down.position.x in 0f..plotW && down.position.y in 0f..usableH) {
                            isScrubbing = true
                            curHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            emitCrosshairAt(lastPos, triggerStepHaptic = false)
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

                    // Phase 2: scrub (with gentle 24.dp edge auto-scroll & candle-step haptics) OR pan/zoom
                    var lastEdgeTickUptimeMs = SystemClock.uptimeMillis()
                    while (true) {
                        val nearEdgeWhileScrubbing = isScrubbing &&
                            (lastPos.x < edgeScrollZonePx || lastPos.x > plotW - edgeScrollZonePx)
                        val event = if (nearEdgeWhileScrubbing) {
                            withTimeoutOrNull(EDGE_SCROLL_TICK_MS) { awaitPointerEvent() }
                        } else {
                            awaitPointerEvent()
                        }

                        if (event == null) {
                            // Stationary finger held inside 24.dp edge zone -> gently auto-scroll & snap crosshair
                            val nowUptime = SystemClock.uptimeMillis()
                            if (applyEdgeAutoScroll(nowUptime, lastEdgeTickUptimeMs, lastPos.x)) {
                                emitCrosshairAt(lastPos, triggerStepHaptic = true)
                            }
                            lastEdgeTickUptimeMs = nowUptime
                            continue
                        }

                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (isScrubbing) {
                            if (pressed.size >= 2) {
                                isScrubbing = false
                                isTransforming = true
                            } else {
                                val change = pressed.first()
                                lastPos = change.position
                                val nowUptime = SystemClock.uptimeMillis()
                                if (lastPos.x < edgeScrollZonePx || lastPos.x > plotW - edgeScrollZonePx) {
                                    if (nowUptime - lastEdgeTickUptimeMs >= EDGE_SCROLL_TICK_MS) {
                                        applyEdgeAutoScroll(nowUptime, lastEdgeTickUptimeMs, lastPos.x)
                                        lastEdgeTickUptimeMs = nowUptime
                                    }
                                } else {
                                    lastEdgeTickUptimeMs = nowUptime
                                }
                                emitCrosshairAt(lastPos, triggerStepHaptic = true)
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
        val priceAxisW = min(desiredPriceAxisW, totalW * 0.34f).coerceAtLeast(1f)
        val plotW = (totalW - priceAxisW).coerceAtLeast(10f)
        val usableH = (totalH - timeAxisH).coerceAtLeast(80f)

        // Dynamic pane allocation: Main + Volume + visible Sub-Panes (Pane 2 & Pane 3)
        val showP2 = chartPaneSettings.showPane2
        val showP3 = chartPaneSettings.showPane3
        val pane2Frac = if (showP2) 0.20f else 0f
        val pane3Frac = if (showP3) 0.20f else 0f
        val volFrac = if (!showP2 && !showP3) 0.12f else 0.10f
        val mainFrac = (1f - volFrac - pane2Frac - pane3Frac).coerceAtLeast(0.45f)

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

        // Auto-scale Y across visible candles + visible RAVV bands (or VWAP when bands hidden)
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
                if (rb.trendActive) {
                    if (indicatorSettings.ravvShowBands || indicatorSettings.ravvShowClouds) {
                        rb.upper2?.takeIf { it.isFinite() }?.let { if (it > maxP) maxP = it }
                        rb.lower2?.takeIf { it.isFinite() }?.let { if (it < minP) minP = it }
                    } else {
                        rb.adxVwap?.takeIf { it.isFinite() }?.let {
                            if (it > maxP) maxP = it
                            if (it < minP) minP = it
                        }
                    }
                }
            }
        }
        if (minP == Double.MAX_VALUE || maxP <= minP) {
            minP = candles.last().low * 0.99
            maxP = candles.last().high * 1.01
        }
        val padP = (maxP - minP) * 0.08
        minP -= padP
        maxP += padP
        layoutMetrics.usableH = usableH
        layoutMetrics.plotW = plotW
        layoutMetrics.main = PaneScaleMetrics(
            pane = CrosshairPane.MAIN,
            paneTop = mainTop,
            paneH = mainH,
            plotTop = mainTop,
            plotH = mainH,
            minVal = minP,
            maxVal = maxP
        )
        layoutMetrics.quickOrderBadgeCenter = null

        fun yForPrice(p: Double): Float = ChartCrosshairMath.yForPrice(p, mainTop, mainH, minP, maxP)

        val axisLabelX = plotW + axisLabelPadX
        val pillLeft = plotW + axisDividerStrokePx
        val pillWidth = (priceAxisW - axisDividerStrokePx - pillRightMarginPx).coerceAtLeast(1f)
        val rightAxis = RightAxisStyle(
            axisLabelX = axisLabelX,
            pillLeft = pillLeft,
            pillWidth = pillWidth,
            pillCornerPx = pillCornerPx,
            pillTextPadX = pillTextPadX,
            axisStyle = axisStyle,
            pillStyleLight = axisPillStyleLight,
            pillStyleDark = axisPillStyleDark
        )

        // Resolve trailing candle + Crosshair anchor and Pane 1 right-axis pills up front so
        // gray grid tick labels occluded by pills are cleanly suppressed (no ghost digits peeking behind pills)
        val trailing = candles.lastOrNull()
        val effectiveLivePrice = livePrice?.takeIf { it.isFinite() && it > 0.0 }
            ?: trailing?.close?.takeIf { it.isFinite() && it > 0.0 }
        val chIdx = ChartCrosshairMath.resolveCandleIndex(candles, crosshairOpenTimeMs)
        val chCandle = chIdx?.let { candles[it] }
        val activeBarIdx = chIdx ?: candles.lastIndex
        val activeBarOpenTimeMs = candles.getOrNull(activeBarIdx)?.openTimeMs
        val chP = chCandle?.let { c -> crosshairPrice?.takeIf { it.isFinite() && it > 0.0 } ?: c.close }
        val isMainCrosshair = chIdx != null && chCandle != null && crosshairPane == CrosshairPane.MAIN

        val pane1PillRequests = ArrayList<AxisPillRequest>(14)
        val pane1PillVisuals = HashMap<String, Pane1AxisPillVisual>(14)

        if (isMainCrosshair && chP != null && chP in minP..maxP) {
            val cy = yForPrice(chP)
            val pRes = textMeasurer.measure(
                formatPriceShort(chP, pricePrecision),
                pillStyle,
                maxLines = 1,
                softWrap = false
            )
            val pctFromLive = effectiveLivePrice?.let { ChartCrosshairMath.computePctFromLivePrice(chP, it) }
            val deltaRes = pctFromLive?.let { pct ->
                textMeasurer.measure(
                    String.format(Locale.US, "%+.2f%%", pct),
                    if (pct >= 0.0) crosshairDeltaPosStyle else crosshairDeltaNegStyle,
                    maxLines = 1,
                    softWrap = false
                )
            }
            val chPillH = ChartCrosshairMath.computeLivePricePillHeight(
                priceHeightPx = pRes.size.height.toFloat(),
                countdownHeightPx = deltaRes?.size?.height?.toFloat()
            )
            pane1PillRequests.add(
                AxisPillRequest(
                    id = "CROSSHAIR",
                    desiredCenterY = cy,
                    height = chPillH,
                    priority = AxisPillPriority.CROSSHAIR,
                    suppressible = false,
                    maxNudgePx = 0f
                )
            )
            pane1PillVisuals["CROSSHAIR"] = Pane1AxisPillVisual(
                bgColor = StudioChartColors.CrosshairPillBg,
                primaryText = pRes,
                secondaryText = deltaRes,
                topPadPx = if (deltaRes != null) 3f else pillPadV,
                lineGapPx = 1.5f,
                leftPadPx = pillPadH
            )
        }

        if (trailing != null && trailing.close in minP..maxP) {
            val lpY = yForPrice(trailing.close).coerceIn(mainTop, mainTop + mainH)
            val lpColor = if (trailing.close >= trailing.open) StudioChartColors.Bull else StudioChartColors.Bear
            val lpTextStyle = rightAxis.pillStyleFor(lpColor)
            val priceRes = textMeasurer.measure(
                formatPriceShort(trailing.close, pricePrecision),
                lpTextStyle,
                maxLines = 1,
                softWrap = false
            )
            val cdRes = countdownText?.takeIf { !trailing.isClosed && it.isNotBlank() }?.let {
                textMeasurer.measure(it, lpTextStyle, maxLines = 1, softWrap = false)
            }
            val pillH = ChartCrosshairMath.computeLivePricePillHeight(
                priceHeightPx = priceRes.size.height.toFloat(),
                countdownHeightPx = cdRes?.size?.height?.toFloat()
            )
            pane1PillRequests.add(
                AxisPillRequest(
                    id = "LIVE_PRICE",
                    desiredCenterY = lpY,
                    height = pillH,
                    priority = AxisPillPriority.LIVE_PRICE,
                    suppressible = false,
                    maxNudgePx = pillH * 2f
                )
            )
            pane1PillVisuals["LIVE_PRICE"] = Pane1AxisPillVisual(
                bgColor = lpColor,
                primaryText = priceRes,
                secondaryText = cdRes,
                topPadPx = 3f,
                lineGapPx = 2f,
                leftPadPx = pillTextPadX
            )
        }

        priceLines.forEachIndexed { lineIdx, line ->
            val effectivePrice = if (draggingLineId == line.id && draggingPreviewPrice > 0.0) {
                draggingPreviewPrice
            } else line.price
            if (effectivePrice !in minP..maxP) return@forEachIndexed
            val y = yForPrice(effectivePrice)
            val lineTextStyle = rightAxis.pillStyleFor(line.color)
            val prefix = ChartCrosshairMath.formatPriceLineAxisPrefix(line.id, line.label)
            val txt = "$prefix ${formatPriceShort(effectivePrice, pricePrecision)}"
            val res = textMeasurer.measure(txt, lineTextStyle, maxLines = 1, softWrap = false)
            val pH = res.size.height + 4f
            val pillId = "LINE_${lineIdx}_${line.id}"
            pane1PillRequests.add(
                AxisPillRequest(
                    id = pillId,
                    desiredCenterY = y,
                    height = pH,
                    priority = if (draggingLineId == line.id) AxisPillPriority.PRICE_LINE_DRAGGING else AxisPillPriority.PRICE_LINE,
                    suppressible = false,
                    maxNudgePx = pH * 2.5f
                )
            )
            pane1PillVisuals[pillId] = Pane1AxisPillVisual(
                bgColor = line.color,
                primaryText = res,
                topPadPx = 2f,
                leftPadPx = pillTextPadX
            )
        }

        if (showRavv && showIndicatorAxisPills && bundle.ravv.isNotEmpty()) {
            val ravvEnd = min(lastVisibleIdx, bundle.ravv.lastIndex)
            var activeRavv: RavvPoint? = null
            if (ravvEnd >= firstVisibleIdx) {
                for (idx in ravvEnd downTo firstVisibleIdx) {
                    val rp = bundle.ravv[idx]
                    if (rp.trendActive && rp.adxVwap != null) {
                        activeRavv = rp
                        break
                    }
                }
            }
            if (activeRavv != null) {
                fun registerRavvPill(id: String, value: Double?, bg: Color, priority: Int, maxNudgeMult: Float) {
                    if (value == null || !value.isFinite() || value !in minP..maxP) return
                    val style = rightAxis.pillStyleFor(bg)
                    val res = textMeasurer.measure(
                        formatPriceShort(value, pricePrecision),
                        style,
                        maxLines = 1,
                        softWrap = false
                    )
                    val pH = res.size.height + 4f
                    pane1PillRequests.add(
                        AxisPillRequest(
                            id = id,
                            desiredCenterY = yForPrice(value),
                            height = pH,
                            priority = priority,
                            suppressible = true,
                            maxNudgePx = pH * maxNudgeMult
                        )
                    )
                    pane1PillVisuals[id] = Pane1AxisPillVisual(
                        bgColor = bg,
                        primaryText = res,
                        topPadPx = 2f,
                        leftPadPx = pillTextPadX
                    )
                }

                val vwapCol = hexColor(indicatorSettings.ravvVwapColorHex, 0xFFFFFFFFL).copy(alpha = 1f)
                val u1Col = hexColor(indicatorSettings.ravvU1ColorHex, 0xFFFFAA00L).copy(alpha = 1f)
                val u2Col = hexColor(indicatorSettings.ravvU2ColorHex, 0xFFFF5500L).copy(alpha = 1f)
                val u3Col = hexColor(indicatorSettings.ravvU3ColorHex, 0xFFFF0000L).copy(alpha = 1f)
                val l1Col = hexColor(indicatorSettings.ravvL1ColorHex, 0xFF00FFAAL).copy(alpha = 1f)
                val l2Col = hexColor(indicatorSettings.ravvL2ColorHex, 0xFF00E6FFL).copy(alpha = 1f)
                val l3Col = hexColor(indicatorSettings.ravvL3ColorHex, 0xFF0055FFL).copy(alpha = 1f)

                registerRavvPill("RAVV_VWAP", activeRavv.adxVwap, vwapCol, AxisPillPriority.RAVV_VWAP, 1.1f)
                if (indicatorSettings.ravvShowBands) {
                    registerRavvPill("RAVV_U3", activeRavv.upper3, u3Col, AxisPillPriority.RAVV_BAND, 0.85f)
                    registerRavvPill("RAVV_U2", activeRavv.upper2, u2Col, AxisPillPriority.RAVV_BAND, 0.85f)
                    registerRavvPill("RAVV_U1", activeRavv.upper1, u1Col, AxisPillPriority.RAVV_BAND, 0.85f)
                    registerRavvPill("RAVV_L1", activeRavv.lower1, l1Col, AxisPillPriority.RAVV_BAND, 0.85f)
                    registerRavvPill("RAVV_L2", activeRavv.lower2, l2Col, AxisPillPriority.RAVV_BAND, 0.85f)
                    registerRavvPill("RAVV_L3", activeRavv.lower3, l3Col, AxisPillPriority.RAVV_BAND, 0.85f)
                }
            }
        }

        val placedMainPills = ChartCrosshairMath.resolveAxisPillLayout(
            requests = pane1PillRequests,
            paneTop = mainTop,
            paneHeight = mainH,
            minGapPx = pillMinGapPx
        )

        // Main grid lines & right price labels using nice round 1 / 2 / 2.5 / 5 × 10^n ticks
        val mainTicks = ChartCrosshairMath.computeNiceTicks(minP, maxP, targetCount = 6)
        val mainTickStep = if (mainTicks.size >= 2) abs(mainTicks[1] - mainTicks[0]) else (maxP - minP)
        val mainTickPrecision = max(pricePrecision, ChartCrosshairMath.decimalsForStep(mainTickStep, maxDecimals = 8))
        var lastMainLabelBottom = Float.NEGATIVE_INFINITY
        for (p in mainTicks.asReversed()) {
            val y = yForPrice(p)
            drawLine(StudioChartColors.Grid, Offset(0f, y), Offset(plotW, y), strokeWidth = 1f)
            val res = textMeasurer.measure(
                formatPriceShort(p, mainTickPrecision),
                axisStyle,
                maxLines = 1,
                softWrap = false
            )
            val labelTop = ChartCrosshairMath.clampAxisItemTop(
                desiredTop = y - res.size.height / 2f,
                paneTop = mainTop,
                paneHeight = mainH,
                itemHeight = res.size.height.toFloat(),
                marginPx = 2f
            )
            val labelBottom = labelTop + res.size.height
            val occludedByPill = placedMainPills.any { pill ->
                ChartCrosshairMath.overlapsVerticalRange(labelTop, labelBottom, pill.top, pill.bottom, padPx = 1f)
            }
            if (!occludedByPill && labelTop >= lastMainLabelBottom + 2f) {
                clipRect(left = plotW, top = mainTop, right = totalW, bottom = mainTop + mainH) {
                    drawText(res, topLeft = Offset(axisLabelX, labelTop))
                }
                lastMainLabelBottom = labelBottom
            }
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
                        settings = indicatorSettings,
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

        // Live Last-Price Dashed Line inside plot area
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
        }

        // === PANE 1 RIGHT-AXIS PILLS (drawn in ascending priority order so Crosshair & Live Price stay on top) ===
        clipRect(left = plotW, top = mainTop, right = totalW, bottom = mainTop + mainH) {
            for (placed in placedMainPills) {
                val visual = pane1PillVisuals[placed.id] ?: continue
                drawRoundRect(
                    color = visual.bgColor,
                    topLeft = Offset(pillLeft, placed.top),
                    size = Size(pillWidth, placed.height),
                    cornerRadius = CornerRadius(pillCornerPx, pillCornerPx)
                )
                clipRect(
                    left = pillLeft,
                    top = placed.top,
                    right = pillLeft + pillWidth,
                    bottom = placed.bottom
                ) {
                    drawText(
                        visual.primaryText,
                        topLeft = Offset(pillLeft + visual.leftPadPx, placed.top + visual.topPadPx)
                    )
                    val sec = visual.secondaryText
                    if (sec != null) {
                        drawText(
                            sec,
                            topLeft = Offset(
                                pillLeft + visual.leftPadPx,
                                placed.top + visual.topPadPx + visual.primaryText.size.height + visual.lineGapPx
                            )
                        )
                    }
                }
            }
        }

        // === VOLUME HISTOGRAM STRIP ===
        drawLine(StudioChartColors.Divider, Offset(0f, volTop), Offset(totalW, volTop), strokeWidth = axisDividerStrokePx)
        val volPlotSpan = (volH - 12f).coerceAtLeast(1f)
        val volPlotTop = volTop + volH - 2f - volPlotSpan
        val volScaleMetrics = PaneScaleMetrics(
            pane = CrosshairPane.VOLUME,
            paneTop = volTop,
            paneH = volH,
            plotTop = volPlotTop,
            plotH = volPlotSpan,
            minVal = 0.0,
            maxVal = maxVol
        )
        layoutMetrics.volume = volScaleMetrics

        fun yForVol(v: Double): Float {
            if (maxVol <= 0.0) return volTop + volH - 2f
            val frac = (v.coerceIn(0.0, maxVol) / maxVol).toFloat()
            return volTop + volH - 2f - frac * volPlotSpan
        }
        if (maxVol > 0.0) {
            val midY = yForVol(maxVol * 0.5)
            drawLine(StudioChartColors.Grid, Offset(0f, midY), Offset(plotW, midY), strokeWidth = 1f)
        }
        clipRect(left = 0f, top = volTop, right = plotW, bottom = volTop + volH) {
            val bodyW = (barWidthPx * 0.68f).coerceAtLeast(2f)
            for (i in firstVisibleIdx..lastVisibleIdx) {
                val c = candles[i]
                val x = xForIndex(i)
                val isBull = c.close >= c.open
                if (maxVol > 0.0) {
                    val vh = ((c.volume / maxVol) * volPlotSpan).toFloat().coerceAtLeast(1f)
                    drawRect(
                        color = if (isBull) StudioChartColors.VolBull else StudioChartColors.VolBear,
                        topLeft = Offset(x - bodyW / 2f, volTop + volH - vh - 2f),
                        size = Size(bodyW, vh)
                    )
                }
            }
        }
        val activeVolCandle = candles.getOrNull(activeBarIdx)
        val activeVolMetrics = activeVolCandle?.let { ChartCrosshairMath.computeBarMetrics(it) }
        val volLegend = buildString {
            append("VOL ")
            append(activeVolCandle?.let { ChartCrosshairMath.formatVolumeCompact(it.volume) } ?: "—")
            activeVolMetrics?.takerBuyPct?.let { append(" · TB ${"%.0f".format(Locale.US, it)}%") }
            activeVolMetrics?.netDelta?.let { nd ->
                val sign = if (nd >= 0.0) "+" else "-"
                append(" · Δ $sign${ChartCrosshairMath.formatVolumeCompact(abs(nd))}")
            }
        }
        drawPaneTitle(volLegend, volTop, volH, plotW, textMeasurer, axisStyle)
        val volChVal = if (chIdx != null && crosshairPane == CrosshairPane.VOLUME) crosshairSubPaneValue else null
        val volChY = volChVal?.let { ChartCrosshairMath.yForSubPaneValue(it, volScaleMetrics) }
        if (volChY != null) {
            drawSubPaneCrosshairLine(
                y = volChY,
                paneTop = volTop,
                paneH = volH,
                plotW = plotW,
                strokePx = crosshairStrokePx,
                effect = crosshairEffect
            )
        }
        if (maxVol > 0.0) {
            clipRect(left = plotW, top = volTop, right = totalW, bottom = volTop + volH) {
                val liveVolPill = if (showIndicatorAxisPills) {
                    trailing?.takeIf { it.volume.isFinite() }?.let { c ->
                        val liveVolColor = if (c.close >= c.open) {
                            StudioChartColors.VolPillBull
                        } else {
                            StudioChartColors.VolPillBear
                        }
                        prepareSubPanePill(
                            text = ChartCrosshairMath.formatVolumeCompact(c.volume),
                            desiredCenterY = yForVol(c.volume),
                            paneTop = volTop,
                            paneH = volH,
                            bgColor = liveVolColor,
                            rightAxis = rightAxis,
                            textMeasurer = textMeasurer
                        )
                    }
                } else null
                val volChPill = if (volChVal != null && volChY != null) {
                    prepareSubPaneCrosshairPill(
                        text = ChartCrosshairMath.formatSubPaneValue(volChVal, SubPaneValueFormat.VOLUME),
                        desiredCenterY = volChY,
                        paneTop = volTop,
                        paneH = volH,
                        pillStyle = pillStyle,
                        textMeasurer = textMeasurer
                    )
                } else null

                val topVolRes = textMeasurer.measure(
                    ChartCrosshairMath.formatVolumeCompact(maxVol),
                    axisStyle,
                    maxLines = 1,
                    softWrap = false
                )
                val topVolY = ChartCrosshairMath.clampAxisItemTop(
                    desiredTop = volTop + 2f,
                    paneTop = volTop,
                    paneHeight = volH,
                    itemHeight = topVolRes.size.height.toFloat(),
                    marginPx = 2f
                )
                val topVolOccluded = isSubPaneTickOccluded(topVolY, topVolY + topVolRes.size.height, liveVolPill, volChPill)
                if (!topVolOccluded) {
                    drawText(topVolRes, topLeft = Offset(axisLabelX, topVolY))
                }

                val midVolRes = textMeasurer.measure(
                    ChartCrosshairMath.formatVolumeCompact(maxVol * 0.5),
                    axisStyle,
                    maxLines = 1,
                    softWrap = false
                )
                val midVolY = ChartCrosshairMath.clampAxisItemTop(
                    desiredTop = yForVol(maxVol * 0.5) - midVolRes.size.height / 2f,
                    paneTop = volTop,
                    paneHeight = volH,
                    itemHeight = midVolRes.size.height.toFloat(),
                    marginPx = 2f
                )
                val midVolOccluded = isSubPaneTickOccluded(midVolY, midVolY + midVolRes.size.height, liveVolPill, volChPill)
                if (!midVolOccluded && (topVolOccluded || midVolY >= topVolY + topVolRes.size.height + 2f)) {
                    drawText(midVolRes, topLeft = Offset(axisLabelX, midVolY))
                }

                if (liveVolPill != null) {
                    drawPreparedSubPanePill(liveVolPill, rightAxis)
                }
                if (volChPill != null) {
                    drawPreparedSubPanePill(volChPill, rightAxis)
                }
            }
        }

        // === PANE 2 (SWITCHABLE: OI + FLOW / RAW INTENSITY / TSI) ===
        val pane2ChVal = if (showP2 && chIdx != null && crosshairPane == CrosshairPane.PANE_2) crosshairSubPaneValue else null
        if (showP2 && pane2H > 1f) {
            drawLine(StudioChartColors.Divider, Offset(0f, pane2Top), Offset(totalW, pane2Top), strokeWidth = axisDividerStrokePx)
            clipRect(left = 0f, top = pane2Top, right = totalW, bottom = pane2Top + pane2H) {
                when (pane2Mode) {
                    Pane2Mode.OI_FLOW -> drawOiFlowPane(
                        paneId = CrosshairPane.PANE_2,
                        bars = bundle.alignedBars,
                        paneSettings = chartPaneSettings,
                        showLivePill = showIndicatorAxisPills,
                        activeIdx = activeBarIdx,
                        activeOpenTimeMs = activeBarOpenTimeMs,
                        start = firstVisibleIdx,
                        end = lastVisibleIdx,
                        top = pane2Top,
                        height = pane2H,
                        plotW = plotW,
                        xForIndex = ::xForIndex,
                        textMeasurer = textMeasurer,
                        rightAxis = rightAxis,
                        crosshairValue = pane2ChVal,
                        crosshairStrokePx = crosshairStrokePx,
                        crosshairEffect = crosshairEffect,
                        pillStyle = pillStyle,
                        onMetricsUpdated = { layoutMetrics.pane2 = it },
                        onHeaderRectUpdated = { layoutMetrics.pane2HeaderRect = it }
                    )
                    Pane2Mode.RAW_INTENSITY -> drawRitPane(
                        paneId = CrosshairPane.PANE_2,
                        points = bundle.rawIntensity,
                        settings = indicatorSettings,
                        showLivePill = showIndicatorAxisPills,
                        activeIdx = activeBarIdx,
                        activeOpenTimeMs = activeBarOpenTimeMs,
                        start = firstVisibleIdx,
                        end = lastVisibleIdx,
                        top = pane2Top,
                        height = pane2H,
                        plotW = plotW,
                        xForIndex = ::xForIndex,
                        textMeasurer = textMeasurer,
                        rightAxis = rightAxis,
                        crosshairValue = pane2ChVal,
                        crosshairStrokePx = crosshairStrokePx,
                        crosshairEffect = crosshairEffect,
                        pillStyle = pillStyle,
                        onMetricsUpdated = { layoutMetrics.pane2 = it },
                        onHeaderRectUpdated = { layoutMetrics.pane2HeaderRect = it }
                    )
                    Pane2Mode.TSI -> drawTsiPane(
                        paneId = CrosshairPane.PANE_2,
                        points = bundle.tsi,
                        settings = indicatorSettings,
                        showLivePill = showIndicatorAxisPills,
                        oiStatus = oiStatus,
                        activeIdx = activeBarIdx,
                        activeOpenTimeMs = activeBarOpenTimeMs,
                        start = firstVisibleIdx,
                        end = lastVisibleIdx,
                        top = pane2Top,
                        height = pane2H,
                        plotW = plotW,
                        xForIndex = ::xForIndex,
                        textMeasurer = textMeasurer,
                        rightAxis = rightAxis,
                        crosshairValue = pane2ChVal,
                        crosshairStrokePx = crosshairStrokePx,
                        crosshairEffect = crosshairEffect,
                        pillStyle = pillStyle,
                        onMetricsUpdated = { layoutMetrics.pane2 = it },
                        onHeaderRectUpdated = { layoutMetrics.pane2HeaderRect = it }
                    )
                }
            }
        } else {
            layoutMetrics.pane2 = PaneScaleMetrics(pane = CrosshairPane.PANE_2)
            layoutMetrics.pane2HeaderRect = null
        }

        // === PANE 3 (SWITCHABLE: SMPE / FUNDING / BASIS / VALT SCALE / CROWDING / TSI / RAW INT) ===
        val pane3ChVal = if (showP3 && chIdx != null && crosshairPane == CrosshairPane.PANE_3) crosshairSubPaneValue else null
        if (showP3 && pane3H > 1f) {
            drawLine(StudioChartColors.Divider, Offset(0f, pane3Top), Offset(totalW, pane3Top), strokeWidth = axisDividerStrokePx)
            clipRect(left = 0f, top = pane3Top, right = totalW, bottom = pane3Top + pane3H) {
                when (pane3Mode) {
                    Pane3Mode.SMPE_RATIO -> drawMetricLinePane(
                        paneId = CrosshairPane.PANE_3,
                        title = "SMPE RATIO",
                        bars = bundle.alignedBars,
                        valueSelector = { it.smpeCapitalRatio },
                        refLine = 1.0,
                        lineColor = StudioChartColors.Cyan,
                        unitSuffix = "x",
                        crosshairFormat = SubPaneValueFormat.MULTIPLIER_X,
                        showLivePill = showIndicatorAxisPills,
                        activeIdx = activeBarIdx,
                        activeOpenTimeMs = activeBarOpenTimeMs,
                        start = firstVisibleIdx,
                        end = lastVisibleIdx,
                        top = pane3Top,
                        height = pane3H,
                        plotW = plotW,
                        xForIndex = ::xForIndex,
                        textMeasurer = textMeasurer,
                        rightAxis = rightAxis,
                        crosshairValue = pane3ChVal,
                        crosshairStrokePx = crosshairStrokePx,
                        crosshairEffect = crosshairEffect,
                        pillStyle = pillStyle,
                        onMetricsUpdated = { layoutMetrics.pane3 = it },
                        onHeaderRectUpdated = { layoutMetrics.pane3HeaderRect = it }
                    )
                    Pane3Mode.FUNDING -> drawMetricLinePane(
                        paneId = CrosshairPane.PANE_3,
                        title = "FUNDING %",
                        bars = bundle.alignedBars,
                        valueSelector = { it.oiFundingRatePct },
                        refLine = 0.0,
                        lineColor = StudioChartColors.Gold,
                        unitSuffix = "%",
                        crosshairFormat = SubPaneValueFormat.SIGNED_PERCENT,
                        showLivePill = showIndicatorAxisPills,
                        activeIdx = activeBarIdx,
                        activeOpenTimeMs = activeBarOpenTimeMs,
                        start = firstVisibleIdx,
                        end = lastVisibleIdx,
                        top = pane3Top,
                        height = pane3H,
                        plotW = plotW,
                        xForIndex = ::xForIndex,
                        textMeasurer = textMeasurer,
                        rightAxis = rightAxis,
                        crosshairValue = pane3ChVal,
                        crosshairStrokePx = crosshairStrokePx,
                        crosshairEffect = crosshairEffect,
                        pillStyle = pillStyle,
                        onMetricsUpdated = { layoutMetrics.pane3 = it },
                        onHeaderRectUpdated = { layoutMetrics.pane3HeaderRect = it }
                    )
                    Pane3Mode.BASIS -> drawMetricLinePane(
                        paneId = CrosshairPane.PANE_3,
                        title = "MARK/IDX BASIS %",
                        bars = bundle.alignedBars,
                        valueSelector = { it.oiMarkIndexBasisPct },
                        refLine = 0.0,
                        lineColor = StudioChartColors.Sky,
                        unitSuffix = "%",
                        crosshairFormat = SubPaneValueFormat.SIGNED_PERCENT,
                        showLivePill = showIndicatorAxisPills,
                        activeIdx = activeBarIdx,
                        activeOpenTimeMs = activeBarOpenTimeMs,
                        start = firstVisibleIdx,
                        end = lastVisibleIdx,
                        top = pane3Top,
                        height = pane3H,
                        plotW = plotW,
                        xForIndex = ::xForIndex,
                        textMeasurer = textMeasurer,
                        rightAxis = rightAxis,
                        crosshairValue = pane3ChVal,
                        crosshairStrokePx = crosshairStrokePx,
                        crosshairEffect = crosshairEffect,
                        pillStyle = pillStyle,
                        onMetricsUpdated = { layoutMetrics.pane3 = it },
                        onHeaderRectUpdated = { layoutMetrics.pane3HeaderRect = it }
                    )
                    Pane3Mode.VALT_SCALE -> drawMetricLinePane(
                        paneId = CrosshairPane.PANE_3,
                        title = "VALT SCALE",
                        bars = bundle.alignedBars,
                        valueSelector = { it.valtVolScaleFactor },
                        refLine = 1.0,
                        fixedMin = 0.0,
                        fixedMax = 1.15,
                        lineColor = StudioChartColors.GreenBright,
                        colorSelector = { v -> if (v < 1.0) StudioChartColors.Bear else StudioChartColors.GreenBright },
                        unitSuffix = "x",
                        crosshairFormat = SubPaneValueFormat.MULTIPLIER_X,
                        showLivePill = showIndicatorAxisPills,
                        activeIdx = activeBarIdx,
                        activeOpenTimeMs = activeBarOpenTimeMs,
                        legendSuffixSelector = { b -> if (b.valtIsDeadMarket) " DEAD" else "" },
                        start = firstVisibleIdx,
                        end = lastVisibleIdx,
                        top = pane3Top,
                        height = pane3H,
                        plotW = plotW,
                        xForIndex = ::xForIndex,
                        textMeasurer = textMeasurer,
                        rightAxis = rightAxis,
                        crosshairValue = pane3ChVal,
                        crosshairStrokePx = crosshairStrokePx,
                        crosshairEffect = crosshairEffect,
                        pillStyle = pillStyle,
                        onMetricsUpdated = { layoutMetrics.pane3 = it },
                        onHeaderRectUpdated = { layoutMetrics.pane3HeaderRect = it }
                    )
                    Pane3Mode.CROWDING -> drawMetricLinePane(
                        paneId = CrosshairPane.PANE_3,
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
                        crosshairFormat = SubPaneValueFormat.INDEX_0_100,
                        showLivePill = showIndicatorAxisPills,
                        activeIdx = activeBarIdx,
                        activeOpenTimeMs = activeBarOpenTimeMs,
                        start = firstVisibleIdx,
                        end = lastVisibleIdx,
                        top = pane3Top,
                        height = pane3H,
                        plotW = plotW,
                        xForIndex = ::xForIndex,
                        textMeasurer = textMeasurer,
                        rightAxis = rightAxis,
                        crosshairValue = pane3ChVal,
                        crosshairStrokePx = crosshairStrokePx,
                        crosshairEffect = crosshairEffect,
                        pillStyle = pillStyle,
                        onMetricsUpdated = { layoutMetrics.pane3 = it },
                        onHeaderRectUpdated = { layoutMetrics.pane3HeaderRect = it }
                    )
                    Pane3Mode.TSI -> drawTsiPane(
                        paneId = CrosshairPane.PANE_3,
                        points = bundle.tsi,
                        settings = indicatorSettings,
                        showLivePill = showIndicatorAxisPills,
                        oiStatus = oiStatus,
                        activeIdx = activeBarIdx,
                        activeOpenTimeMs = activeBarOpenTimeMs,
                        start = firstVisibleIdx,
                        end = lastVisibleIdx,
                        top = pane3Top,
                        height = pane3H,
                        plotW = plotW,
                        xForIndex = ::xForIndex,
                        textMeasurer = textMeasurer,
                        rightAxis = rightAxis,
                        crosshairValue = pane3ChVal,
                        crosshairStrokePx = crosshairStrokePx,
                        crosshairEffect = crosshairEffect,
                        pillStyle = pillStyle,
                        onMetricsUpdated = { layoutMetrics.pane3 = it },
                        onHeaderRectUpdated = { layoutMetrics.pane3HeaderRect = it }
                    )
                    Pane3Mode.RAW_INTENSITY -> drawRitPane(
                        paneId = CrosshairPane.PANE_3,
                        points = bundle.rawIntensity,
                        settings = indicatorSettings,
                        showLivePill = showIndicatorAxisPills,
                        activeIdx = activeBarIdx,
                        activeOpenTimeMs = activeBarOpenTimeMs,
                        start = firstVisibleIdx,
                        end = lastVisibleIdx,
                        top = pane3Top,
                        height = pane3H,
                        plotW = plotW,
                        xForIndex = ::xForIndex,
                        textMeasurer = textMeasurer,
                        rightAxis = rightAxis,
                        crosshairValue = pane3ChVal,
                        crosshairStrokePx = crosshairStrokePx,
                        crosshairEffect = crosshairEffect,
                        pillStyle = pillStyle,
                        onMetricsUpdated = { layoutMetrics.pane3 = it },
                        onHeaderRectUpdated = { layoutMetrics.pane3HeaderRect = it }
                    )
                }
            }
        } else {
            layoutMetrics.pane3 = PaneScaleMetrics(pane = CrosshairPane.PANE_3)
            layoutMetrics.pane3HeaderRect = null
        }

        // Crisp 1.dp vertical axis divider separating the plot area from the right-axis column
        drawLine(
            color = StudioChartColors.Divider,
            start = Offset(plotW, 0f),
            end = Offset(plotW, usableH),
            strokeWidth = axisDividerStrokePx
        )

        // === TIME AXIS (UTC MM-dd HH:mm) ===
        drawLine(StudioChartColors.Divider, Offset(0f, usableH), Offset(totalW, usableH), strokeWidth = axisDividerStrokePx)
        val chTimePillSpan: Triple<TextLayoutResult, Float, Float>? = if (chIdx != null && chCandle != null) {
            val chAxisX = xForIndex(chIdx)
            if (chAxisX in 0f..plotW) {
                reusableDate.time = chCandle.openTimeMs
                val tRes = textMeasurer.measure(timeFmt.format(reusableDate), pillStyle, maxLines = 1, softWrap = false)
                val tPillW = tRes.size.width + pillPadH * 2f
                val tPillLeft = (chAxisX - tPillW / 2f).coerceIn(0f, (plotW - tPillW).coerceAtLeast(0f))
                Triple(tRes, tPillLeft, tPillW)
            } else null
        } else null

        val stride = max(1, (visibleBars / 4f).toInt())
        val minTimeGapPx = 6f * density.density
        var lastTimeLabelRight = Float.NEGATIVE_INFINITY
        var idx = firstVisibleIdx
        while (idx <= lastVisibleIdx) {
            val x = xForIndex(idx)
            if (x in 24f..(plotW - 40f)) {
                reusableDate.time = candles[idx].openTimeMs
                val res = textMeasurer.measure(timeFmt.format(reusableDate), axisStyle, maxLines = 1, softWrap = false)
                val labelLeft = x - res.size.width / 2f
                val labelRight = labelLeft + res.size.width
                val overlapsChPill = chTimePillSpan != null &&
                    labelLeft < chTimePillSpan.second + chTimePillSpan.third + 2f &&
                    labelRight > chTimePillSpan.second - 2f
                if (!overlapsChPill && labelLeft >= lastTimeLabelRight + minTimeGapPx && labelLeft >= 2f && labelRight <= plotW - 2f) {
                    drawText(res, topLeft = Offset(labelLeft, usableH + 4f))
                    lastTimeLabelRight = labelRight
                }
            }
            idx += stride
        }

        // Bottom-right axis corner timezone badge (`UTC` or compact local offset/code)
        val tzSampleMs = candles.lastOrNull()?.openTimeMs ?: System.currentTimeMillis()
        val tzTag = ChartCrosshairMath.formatAxisTimezoneTag(
            mode = chartPaneSettings.axisTimezone,
            timeZone = axisTimeZone,
            sampleTimeMs = tzSampleMs
        )
        val tzRes = textMeasurer.measure(tzTag, axisStyle, maxLines = 1, softWrap = false)
        val tzTop = usableH + ((totalH - usableH - tzRes.size.height) * 0.5f).coerceAtLeast(2f)
        clipRect(left = plotW + axisDividerStrokePx, top = usableH, right = totalW, bottom = totalH) {
            drawText(tzRes, topLeft = Offset(axisLabelX, tzTop))
        }

        // === RANGE / MEASURE OVERLAY & INLINE FLOATING BADGE (Pane 1) ===
        if (pendingMeasureAnchor != null || measureRange != null) {
            clipRect(left = 0f, top = mainTop, right = plotW, bottom = mainTop + mainH) {
                drawRangeMeasureOverlay(
                    candles = candles,
                    pendingAnchor = pendingMeasureAnchor,
                    measureRange = measureRange,
                    pricePrecision = pricePrecision,
                    mainTop = mainTop,
                    mainH = mainH,
                    plotW = plotW,
                    xForIndex = ::xForIndex,
                    yForPrice = ::yForPrice,
                    dashedEffect = crosshairEffect,
                    textMeasurer = textMeasurer,
                    primaryStyle = rangeBadgePrimaryStyle,
                    secondaryStyle = rangeBadgeSecondaryStyle,
                    densityPx = density.density
                )
            }
        }

        // === CROSSHAIR LINES, TIME PILL, FLOATING HUD & `+` QUICK-ORDER BADGE ===
        if (chIdx != null && chCandle != null) {
            val cx = xForIndex(chIdx)

            clipRect(left = 0f, top = 0f, right = plotW, bottom = usableH) {
                drawLine(
                    color = StudioChartColors.CrosshairLine,
                    start = Offset(cx, 0f),
                    end = Offset(cx, usableH),
                    strokeWidth = crosshairStrokePx,
                    pathEffect = crosshairEffect
                )
            }
            val mainCrosshairY = if (isMainCrosshair && chP != null && chP in minP..maxP) {
                yForPrice(chP)
            } else null
            val showQuickOrderBadge = mainCrosshairY != null && !measureModeEnabled
            if (mainCrosshairY != null) {
                clipRect(left = 0f, top = mainTop, right = plotW, bottom = mainTop + mainH) {
                    drawLine(
                        color = StudioChartColors.CrosshairLine,
                        start = Offset(0f, mainCrosshairY),
                        end = Offset(plotW, mainCrosshairY),
                        strokeWidth = crosshairStrokePx,
                        pathEffect = crosshairEffect
                    )
                }
            }

            // Auto-flipping compact floating OHLCV + telemetry HUD card inside Pane 1
            // Reserves right clearance whenever the `+` quick-order badge is displayed so HUD never covers `+`.
            val hudRightMarginPx = if (showQuickOrderBadge) {
                max(hudMarginPx, quickOrderOffsetXPx + quickOrderBadgeRadiusPx + 6f * density.density)
            } else {
                hudMarginPx
            }
            clipRect(left = 0f, top = mainTop, right = plotW, bottom = mainTop + mainH) {
                reusableDate.time = chCandle.openTimeMs
                val tzSuffix = if (chartPaneSettings.axisTimezone == ChartAxisTimezone.UTC) {
                    "UTC"
                } else {
                    axisTimeZone.getDisplayName(axisTimeZone.inDaylightTime(reusableDate), TimeZone.SHORT, Locale.US)
                }
                val utcTimeLabel = "${timeFmt.format(reusableDate)} $tzSuffix"
                val hudAligned = resolveAlignedItem(bundle.alignedBars, chIdx, chCandle.openTimeMs) { it.openTimeMs }
                val hudTsi = resolveAlignedItem(bundle.tsi, chIdx, chCandle.openTimeMs) { it.openTimeMs }
                val hudRit = resolveAlignedItem(bundle.rawIntensity, chIdx, chCandle.openTimeMs) { it.openTimeMs }
                val hudSide = drawFloatingCrosshairHud(
                    candle = chCandle,
                    utcTimeLabel = utcTimeLabel,
                    pricePrecision = pricePrecision,
                    livePrice = effectiveLivePrice,
                    crosshairPrice = chP,
                    pane2Mode = pane2Mode,
                    pane3Mode = pane3Mode,
                    paneSettings = chartPaneSettings,
                    indicatorSettings = indicatorSettings,
                    alignedBar = hudAligned,
                    tsiPoint = hudTsi,
                    ritPoint = hudRit,
                    crosshairX = cx,
                    plotW = plotW,
                    mainTop = mainTop,
                    mainH = mainH,
                    topOffsetPx = hudTopOffsetPx,
                    marginPx = hudMarginPx,
                    rightMarginPx = hudRightMarginPx,
                    previousSide = lastHudSideHolder[0],
                    hysteresisPx = hudHysteresisPx,
                    textMeasurer = textMeasurer,
                    baseStyle = hudTextStyle,
                    densityPx = density.density
                )
                lastHudSideHolder[0] = hudSide

                // Compact `+` quick-order badge drawn AFTER HUD so it is always visible and unobscured
                if (mainCrosshairY != null && !measureModeEnabled) {
                    val placedChPill = placedMainPills.firstOrNull { it.id == "CROSSHAIR" }
                    val badgeX = (plotW - quickOrderOffsetXPx).coerceIn(
                        quickOrderBadgeRadiusPx + 2f,
                        (plotW - quickOrderBadgeRadiusPx - 2f).coerceAtLeast(quickOrderBadgeRadiusPx + 2f)
                    )
                    val desiredBadgeY = placedChPill?.let { it.top + it.height / 2f } ?: mainCrosshairY
                    val badgeY = desiredBadgeY.coerceIn(
                        mainTop + quickOrderBadgeRadiusPx + 2f,
                        (mainTop + mainH - quickOrderBadgeRadiusPx - 2f).coerceAtLeast(mainTop + quickOrderBadgeRadiusPx + 2f)
                    )
                    val badgeCenter = Offset(badgeX, badgeY)
                    drawQuickOrderPlusBadge(
                        center = badgeCenter,
                        radiusPx = quickOrderBadgeRadiusPx,
                        densityPx = density.density
                    )
                    layoutMetrics.quickOrderBadgeCenter = badgeCenter
                    layoutMetrics.quickOrderBadgeRadiusPx = quickOrderBadgeRadiusPx
                }
            }

            if (chTimePillSpan != null) {
                val (tRes, tPillLeft, tPillW) = chTimePillSpan
                val tPillH = tRes.size.height + pillPadV * 2f
                val tPillTop = (usableH + 1f).coerceAtMost((totalH - tPillH).coerceAtLeast(0f))
                drawRoundRect(
                    color = StudioChartColors.CrosshairPillBg,
                    topLeft = Offset(tPillLeft, tPillTop),
                    size = Size(tPillW, tPillH),
                    cornerRadius = CornerRadius(pillCornerPx, pillCornerPx)
                )
                drawText(tRes, topLeft = Offset(tPillLeft + pillPadH, tPillTop + pillPadV))
            }
        } else {
            lastHudSideHolder[0] = null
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
    settings: IndicatorSettings,
    xForIndex: (Int) -> Float,
    yForPrice: (Double) -> Float,
    textMeasurer: TextMeasurer,
    labelStyle: TextStyle
) {
    val vwapColor = hexColor(settings.ravvVwapColorHex, 0xFFFFFFFFL)
    val u1Color = hexColor(settings.ravvU1ColorHex, 0xB3FFAA00L)
    val u2Color = hexColor(settings.ravvU2ColorHex, 0xE6FF5500L)
    val u3Color = hexColor(settings.ravvU3ColorHex, 0xFFFF0000L)
    val l1Color = hexColor(settings.ravvL1ColorHex, 0xB300FFAAL)
    val l2Color = hexColor(settings.ravvL2ColorHex, 0xE600E6FFL)
    val l3Color = hexColor(settings.ravvL3ColorHex, 0xFF0055FFL)

    // Cloud fills matching RAVV V1.2: fill(u2, u3) & fill(l2, l3)
    if (settings.ravvShowClouds) {
        val shortExecCloud = u3Color.copy(alpha = 0.15f)
        val longExecCloud = l3Color.copy(alpha = 0.15f)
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

    plotLine(vwapColor, 2.2f) { it.adxVwap }
    if (settings.ravvShowBands) {
        plotLine(u1Color, 1.2f) { it.upper1 }
        plotLine(u2Color, 1.4f) { it.upper2 }
        plotLine(u3Color, 1.5f) { it.upper3 }
        plotLine(l1Color, 1.2f) { it.lower1 }
        plotLine(l2Color, 1.4f) { it.lower2 }
        plotLine(l3Color, 1.5f) { it.lower3 }
    }

    if (settings.ravvShowLabels) {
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

private fun DrawScope.drawPaneTitle(
    title: String,
    top: Float,
    height: Float,
    plotW: Float,
    textMeasurer: TextMeasurer,
    style: TextStyle,
    showSettingsIcon: Boolean = false
): Rect {
    val res = textMeasurer.measure(title, style, maxLines = 1, softWrap = false)
    val iconSlotW = if (showSettingsIcon) 14f * density else 0f
    val pillW = min((plotW - 8f).coerceAtLeast(20f), res.size.width + 8f + iconSlotW)
    val pillH = res.size.height + 4f
    val pillLeft = 4f
    val pillTop = top + 1f
    val rect = Rect(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)
    clipRect(left = 0f, top = top, right = plotW, bottom = top + height) {
        drawRoundRect(
            color = StudioChartColors.Bg.copy(alpha = 0.84f),
            topLeft = Offset(rect.left, rect.top),
            size = Size(rect.width, rect.height),
            cornerRadius = CornerRadius(3f * density, 3f * density)
        )
        if (showSettingsIcon) {
            drawRoundRect(
                color = StudioChartColors.Divider,
                topLeft = Offset(rect.left, rect.top),
                size = Size(rect.width, rect.height),
                cornerRadius = CornerRadius(3f * density, 3f * density),
                style = Stroke(width = 0.8f * density)
            )
        }
        val textClipRight = if (showSettingsIcon) (rect.right - iconSlotW).coerceAtLeast(rect.left + 4f) else rect.right
        clipRect(left = rect.left, top = rect.top, right = textClipRight, bottom = rect.bottom) {
            drawText(res, topLeft = Offset(rect.left + 4f, rect.top + 2f))
        }
        if (showSettingsIcon && rect.width > iconSlotW + 8f) {
            // Crisp compact 2-bar Tune/Settings glyph inside the clickable pane legend pill
            val cx = rect.right - iconSlotW * 0.5f
            val cy = rect.top + rect.height * 0.5f
            val halfW = 4.2f * density
            val rowOff = 2.0f * density
            val iconCol = StudioChartColors.Sky.copy(alpha = 0.9f)
            drawLine(iconCol, Offset(cx - halfW, cy - rowOff), Offset(cx + halfW, cy - rowOff), strokeWidth = 1.0f * density)
            drawCircle(iconCol, radius = 1.5f * density, center = Offset(cx + halfW * 0.35f, cy - rowOff))
            drawLine(iconCol, Offset(cx - halfW, cy + rowOff), Offset(cx + halfW, cy + rowOff), strokeWidth = 1.0f * density)
            drawCircle(iconCol, radius = 1.5f * density, center = Offset(cx - halfW * 0.35f, cy + rowOff))
        }
    }
    return rect
}

private fun prepareSubPanePill(
    text: String,
    desiredCenterY: Float,
    paneTop: Float,
    paneH: Float,
    bgColor: Color,
    rightAxis: RightAxisStyle,
    textMeasurer: TextMeasurer
): PreparedSubPanePill {
    val style = rightAxis.pillStyleFor(bgColor)
    val res = textMeasurer.measure(text, style, maxLines = 1, softWrap = false)
    val pillH = res.size.height + 4f
    val pillTop = ChartCrosshairMath.clampAxisItemTop(
        desiredTop = desiredCenterY - pillH / 2f,
        paneTop = paneTop,
        paneHeight = paneH,
        itemHeight = pillH,
        marginPx = 0f
    )
    return PreparedSubPanePill(res = res, bgColor = bgColor, top = pillTop, height = pillH)
}

private fun DrawScope.drawPreparedSubPanePill(
    pill: PreparedSubPanePill,
    rightAxis: RightAxisStyle
) {
    drawRoundRect(
        color = pill.bgColor,
        topLeft = Offset(rightAxis.pillLeft, pill.top),
        size = Size(rightAxis.pillWidth, pill.height),
        cornerRadius = CornerRadius(rightAxis.pillCornerPx, rightAxis.pillCornerPx)
    )
    clipRect(
        left = rightAxis.pillLeft,
        top = pill.top,
        right = rightAxis.pillLeft + rightAxis.pillWidth,
        bottom = pill.bottom
    ) {
        drawText(pill.res, topLeft = Offset(rightAxis.pillLeft + rightAxis.pillTextPadX, pill.top + 2f))
    }
}

private fun <T> resolveAlignedItem(
    items: List<T>,
    preferredIdx: Int,
    targetOpenTimeMs: Long?,
    timeSelector: (T) -> Long
): T? = ChartCrosshairMath.resolveAlignedItemByTime(items, preferredIdx, targetOpenTimeMs, timeSelector)

private fun isSubPaneTickOccluded(
    tickTop: Float,
    tickBottom: Float,
    livePill: PreparedSubPanePill?,
    crosshairPill: PreparedSubPanePill?
): Boolean {
    val hitLive = livePill != null && ChartCrosshairMath.overlapsVerticalRange(
        tickTop, tickBottom, livePill.top, livePill.bottom, padPx = 1f
    )
    if (hitLive) return true
    return crosshairPill != null && ChartCrosshairMath.overlapsVerticalRange(
        tickTop, tickBottom, crosshairPill.top, crosshairPill.bottom, padPx = 1f
    )
}

private fun prepareSubPaneCrosshairPill(
    text: String,
    desiredCenterY: Float,
    paneTop: Float,
    paneH: Float,
    pillStyle: TextStyle,
    textMeasurer: TextMeasurer
): PreparedSubPanePill {
    val res = textMeasurer.measure(text, pillStyle, maxLines = 1, softWrap = false)
    val pillH = res.size.height + 4f
    val pillTop = ChartCrosshairMath.clampAxisItemTop(
        desiredTop = desiredCenterY - pillH / 2f,
        paneTop = paneTop,
        paneHeight = paneH,
        itemHeight = pillH,
        marginPx = 0f
    )
    return PreparedSubPanePill(
        res = res,
        bgColor = StudioChartColors.CrosshairPillBg,
        top = pillTop,
        height = pillH
    )
}

private fun DrawScope.drawSubPaneCrosshairLine(
    y: Float,
    paneTop: Float,
    paneH: Float,
    plotW: Float,
    strokePx: Float,
    effect: PathEffect
) {
    val clampedY = y.coerceIn(paneTop, paneTop + paneH)
    clipRect(left = 0f, top = paneTop, right = plotW, bottom = paneTop + paneH) {
        drawLine(
            color = StudioChartColors.CrosshairLine,
            start = Offset(0f, clampedY),
            end = Offset(plotW, clampedY),
            strokeWidth = strokePx,
            pathEffect = effect
        )
    }
}

private fun DrawScope.drawQuickOrderPlusBadge(
    center: Offset,
    radiusPx: Float,
    densityPx: Float
) {
    drawCircle(
        color = Color(0x66000000),
        radius = radiusPx + 1.5f * densityPx,
        center = center
    )
    drawCircle(
        color = StudioChartColors.QuickOrderBg,
        radius = radiusPx,
        center = center
    )
    drawCircle(
        color = StudioChartColors.QuickOrderBorder,
        radius = radiusPx,
        center = center,
        style = Stroke(width = 1.2f * densityPx)
    )
    val arm = radiusPx * 0.45f
    val strokeW = 1.8f * densityPx
    drawLine(
        color = Color.White,
        start = Offset(center.x - arm, center.y),
        end = Offset(center.x + arm, center.y),
        strokeWidth = strokeW,
        cap = StrokeCap.Round
    )
    drawLine(
        color = Color.White,
        start = Offset(center.x, center.y - arm),
        end = Offset(center.x, center.y + arm),
        strokeWidth = strokeW,
        cap = StrokeCap.Round
    )
}

private fun DrawScope.drawRangeMeasureOverlay(
    candles: List<OhlcvCandle>,
    pendingAnchor: Pair<Long, Double>?,
    measureRange: ChartMeasureRange?,
    pricePrecision: Int,
    mainTop: Float,
    mainH: Float,
    plotW: Float,
    xForIndex: (Int) -> Float,
    yForPrice: (Double) -> Float,
    dashedEffect: PathEffect,
    textMeasurer: TextMeasurer,
    primaryStyle: TextStyle,
    secondaryStyle: TextStyle,
    densityPx: Float
) {
    if (pendingAnchor != null && measureRange == null) {
        val idx = ChartCrosshairMath.resolveNearestCandleIndex(candles, pendingAnchor.first) ?: return
        val ax = xForIndex(idx)
        val ay = yForPrice(pendingAnchor.second).coerceIn(mainTop, mainTop + mainH)
        if (ax in 0f..plotW) {
            drawLine(
                color = StudioChartColors.Sky.copy(alpha = 0.85f),
                start = Offset(ax, mainTop),
                end = Offset(ax, mainTop + mainH),
                strokeWidth = 1.2f * densityPx,
                pathEffect = dashedEffect
            )
            drawCircle(
                color = StudioChartColors.Sky,
                radius = 4.5f * densityPx,
                center = Offset(ax, ay)
            )
            val hintRes = textMeasurer.measure("Tap end bar", secondaryStyle, maxLines = 1, softWrap = false)
            val padH = 6f * densityPx
            val padV = 3f * densityPx
            val boxW = hintRes.size.width + padH * 2f
            val boxH = hintRes.size.height + padV * 2f
            val boxL = (ax + 8f * densityPx).coerceIn(4f, (plotW - boxW - 4f).coerceAtLeast(4f))
            val boxT = (ay - boxH / 2f).coerceIn(mainTop + 4f, (mainTop + mainH - boxH - 4f).coerceAtLeast(mainTop + 4f))
            drawRoundRect(
                color = StudioChartColors.HudCardBg,
                topLeft = Offset(boxL, boxT),
                size = Size(boxW, boxH),
                cornerRadius = CornerRadius(4f * densityPx, 4f * densityPx)
            )
            drawRoundRect(
                color = StudioChartColors.Sky,
                topLeft = Offset(boxL, boxT),
                size = Size(boxW, boxH),
                cornerRadius = CornerRadius(4f * densityPx, 4f * densityPx),
                style = Stroke(width = 1f * densityPx)
            )
            drawText(hintRes, topLeft = Offset(boxL + padH, boxT + padV))
        }
        return
    }

    val range = measureRange ?: return
    val summary = ChartCrosshairMath.computeRangeMeasure(
        candles = candles,
        startOpenTimeMs = range.startOpenTimeMs,
        startPrice = range.startPrice,
        endOpenTimeMs = range.endOpenTimeMs,
        endPrice = range.endPrice
    ) ?: return
    val sIdx = ChartCrosshairMath.resolveNearestCandleIndex(candles, range.startOpenTimeMs) ?: return
    val eIdx = ChartCrosshairMath.resolveNearestCandleIndex(candles, range.endOpenTimeMs) ?: return
    val rawX1 = xForIndex(sIdx)
    val rawX2 = xForIndex(eIdx)
    if (max(rawX1, rawX2) < 0f || min(rawX1, rawX2) > plotW) return

    val x1 = rawX1.coerceIn(0f, plotW)
    val x2 = rawX2.coerceIn(0f, plotW)
    val y1 = yForPrice(range.startPrice).coerceIn(mainTop, mainTop + mainH)
    val y2 = yForPrice(range.endPrice).coerceIn(mainTop, mainTop + mainH)

    val boxLeft = min(x1, x2)
    val boxRight = max(x1, x2)
    val boxTop = min(y1, y2)
    val boxBottom = max(y1, y2)
    val boxW = max(2f * densityPx, boxRight - boxLeft)
    val boxH = max(2f * densityPx, boxBottom - boxTop)

    val accent = if (summary.isPositive) StudioChartColors.Bull else StudioChartColors.Bear
    val badgeBg = if (summary.isPositive) StudioChartColors.RangeBadgePosBg else StudioChartColors.RangeBadgeNegBg

    drawRect(
        color = accent.copy(alpha = 0.16f),
        topLeft = Offset(boxLeft, boxTop),
        size = Size(boxW, boxH)
    )
    drawRect(
        color = accent.copy(alpha = 0.85f),
        topLeft = Offset(boxLeft, boxTop),
        size = Size(boxW, boxH),
        style = Stroke(width = 1.1f * densityPx)
    )

    // Mid-axes guide lines inside range box
    val midX = (boxLeft + boxRight) / 2f
    val midY = (boxTop + boxBottom) / 2f
    drawLine(accent.copy(alpha = 0.55f), Offset(boxLeft, midY), Offset(boxRight, midY), strokeWidth = 1f * densityPx, pathEffect = dashedEffect)
    drawLine(accent.copy(alpha = 0.55f), Offset(midX, boxTop), Offset(midX, boxBottom), strokeWidth = 1f * densityPx, pathEffect = dashedEffect)

    // Start & end anchor dots
    drawCircle(accent, radius = 3.2f * densityPx, center = Offset(x1, y1))
    drawCircle(accent, radius = 3.8f * densityPx, center = Offset(x2, y2))

    // Centered floating measurement pill
    val (line1, line2) = ChartCrosshairMath.formatRangeBadgeLines(summary, pricePrecision)
    val res1 = textMeasurer.measure(line1, primaryStyle, maxLines = 1, softWrap = false)
    val res2 = textMeasurer.measure(line2, secondaryStyle, maxLines = 1, softWrap = false)
    val padH = 8f * densityPx
    val padV = 5f * densityPx
    val gapV = 2f * densityPx
    val pillW = max(res1.size.width, res2.size.width) + padH * 2f
    val pillH = res1.size.height + res2.size.height + gapV + padV * 2f
    val pillLeft = (midX - pillW / 2f).coerceIn(4f, (plotW - pillW - 4f).coerceAtLeast(4f))
    val pillTop = (midY - pillH / 2f).coerceIn(mainTop + 4f, (mainTop + mainH - pillH - 4f).coerceAtLeast(mainTop + 4f))
    val corner = CornerRadius(5f * densityPx, 5f * densityPx)

    drawRoundRect(
        color = badgeBg,
        topLeft = Offset(pillLeft, pillTop),
        size = Size(pillW, pillH),
        cornerRadius = corner
    )
    drawRoundRect(
        color = accent,
        topLeft = Offset(pillLeft, pillTop),
        size = Size(pillW, pillH),
        cornerRadius = corner,
        style = Stroke(width = 1.2f * densityPx)
    )
    clipRect(left = pillLeft, top = pillTop, right = pillLeft + pillW, bottom = pillTop + pillH) {
        drawText(res1, topLeft = Offset(pillLeft + (pillW - res1.size.width) / 2f, pillTop + padV))
        drawText(
            res2,
            topLeft = Offset(pillLeft + (pillW - res2.size.width) / 2f, pillTop + padV + res1.size.height + gapV)
        )
    }
}

private fun DrawScope.drawFloatingCrosshairHud(
    candle: OhlcvCandle,
    utcTimeLabel: String,
    pricePrecision: Int,
    livePrice: Double?,
    crosshairPrice: Double?,
    pane2Mode: Pane2Mode,
    pane3Mode: Pane3Mode,
    paneSettings: ChartPaneSettings,
    indicatorSettings: IndicatorSettings,
    alignedBar: AlignedPaneBar?,
    tsiPoint: TsiPoint?,
    ritPoint: RawIntensityPoint?,
    crosshairX: Float,
    plotW: Float,
    mainTop: Float,
    mainH: Float,
    topOffsetPx: Float,
    marginPx: Float,
    rightMarginPx: Float,
    previousSide: HudHorizontalSide?,
    hysteresisPx: Float,
    textMeasurer: TextMeasurer,
    baseStyle: TextStyle,
    densityPx: Float
): HudHorizontalSide {
    val barMetrics = ChartCrosshairMath.computeBarMetrics(candle)
    val isBull = candle.close >= candle.open
    val dirCol = if (isBull) StudioChartColors.Bull else StudioChartColors.Bear
    val mutedSpan = SpanStyle(color = StudioChartColors.HudLabelMuted)
    val valueSpan = SpanStyle(color = Color(0xFFF8FAFC), fontWeight = FontWeight.SemiBold)

    val padH = 7f * densityPx
    val padV = 5f * densityPx
    val lineGap = 2f * densityPx
    val maxCardW = (plotW - marginPx - rightMarginPx).coerceAtLeast(40f)
    val maxInnerW = (maxCardW - padH * 2f).coerceAtLeast(24f)

    val measured = ArrayList<TextLayoutResult>(8)
    fun addSingleOrSplit(combined: AnnotatedString, first: AnnotatedString, second: AnnotatedString) {
        val fullRes = textMeasurer.measure(combined, baseStyle, maxLines = 1, softWrap = false)
        if (fullRes.size.width <= maxInnerW) {
            measured.add(fullRes)
        } else {
            measured.add(textMeasurer.measure(first, baseStyle, maxLines = 1, softWrap = false))
            measured.add(textMeasurer.measure(second, baseStyle, maxLines = 1, softWrap = false))
        }
    }

    // Line 1: UTC timestamp + bar Δ% + vs Live %
    val refP = crosshairPrice ?: candle.close
    val vsLive = livePrice?.let { ChartCrosshairMath.computePctFromLivePrice(refP, it) }
    val utcPart = buildAnnotatedString {
        withStyle(SpanStyle(color = Color(0xFFE2E8F0), fontWeight = FontWeight.Bold)) {
            append(utcTimeLabel)
        }
    }
    val deltaPart = buildAnnotatedString {
        var added = false
        barMetrics.changePct?.let { pct ->
            withStyle(SpanStyle(color = if (pct >= 0.0) StudioChartColors.Bull else StudioChartColors.Bear, fontWeight = FontWeight.Bold)) {
                append(String.format(Locale.US, "%+.2f%%", pct))
            }
            added = true
        }
        if (vsLive != null) {
            if (added) append("  ")
            withStyle(mutedSpan) { append("Live ") }
            withStyle(SpanStyle(color = if (vsLive >= 0.0) StudioChartColors.CrosshairDeltaPos else StudioChartColors.CrosshairDeltaNeg, fontWeight = FontWeight.SemiBold)) {
                append(String.format(Locale.US, "%+.2f%%", vsLive))
            }
        }
    }
    if (deltaPart.isNotEmpty()) {
        val combined1 = buildAnnotatedString {
            append(utcPart)
            append("  ")
            append(deltaPart)
        }
        addSingleOrSplit(combined1, utcPart, deltaPart)
    } else {
        measured.add(textMeasurer.measure(utcPart, baseStyle, maxLines = 1, softWrap = false))
    }

    // Line 2: O / H / L / C (splits cleanly into O/H and L/C on narrow viewports or 8-decimal prices)
    val ohPart = buildAnnotatedString {
        withStyle(mutedSpan) { append("O ") }
        withStyle(valueSpan) { append(formatPriceShort(candle.open, pricePrecision)) }
        withStyle(mutedSpan) { append("  H ") }
        withStyle(valueSpan) { append(formatPriceShort(candle.high, pricePrecision)) }
    }
    val lcPart = buildAnnotatedString {
        withStyle(mutedSpan) { append("L ") }
        withStyle(valueSpan) { append(formatPriceShort(candle.low, pricePrecision)) }
        withStyle(mutedSpan) { append("  C ") }
        withStyle(SpanStyle(color = dirCol, fontWeight = FontWeight.Bold)) {
            append(formatPriceShort(candle.close, pricePrecision))
        }
    }
    val ohlcCombined = buildAnnotatedString {
        append(ohPart)
        append("  ")
        append(lcPart)
    }
    addSingleOrSplit(ohlcCombined, ohPart, lcPart)

    // Line 3: Volume & Taker Buy %
    val volLine = buildAnnotatedString {
        withStyle(mutedSpan) { append("Vol ") }
        withStyle(valueSpan) { append(ChartCrosshairMath.formatVolumeCompact(candle.volume)) }
        barMetrics.takerBuyPct?.let { tb ->
            withStyle(mutedSpan) { append("  TB ") }
            withStyle(SpanStyle(color = if (tb >= 50.0) StudioChartColors.Bull else StudioChartColors.Bear, fontWeight = FontWeight.SemiBold)) {
                append(String.format(Locale.US, "%.1f%%", tb))
            }
        }
        barMetrics.netDelta?.let { nd ->
            withStyle(mutedSpan) { append("  Δ ") }
            val sign = if (nd >= 0.0) "+" else "-"
            withStyle(SpanStyle(color = if (nd >= 0.0) StudioChartColors.Bull else StudioChartColors.Bear)) {
                append("$sign${ChartCrosshairMath.formatVolumeCompact(abs(nd))}")
            }
        }
    }
    measured.add(textMeasurer.measure(volLine, baseStyle, maxLines = 1, softWrap = false))

    // Line 4: Active Pane 2 & Pane 3 exact hovered-bar readouts (respecting pane & indicator toggles)
    val p2Label: String? = if (!paneSettings.showPane2) {
        null
    } else {
        when (pane2Mode) {
            Pane2Mode.OI_FLOW -> {
                val parts = buildList {
                    if (paneSettings.showOiDeltaHist) {
                        val oiStr = alignedBar?.oiDeltaPercent?.takeIf { it.isFinite() }?.let {
                            ChartCrosshairMath.formatSubPaneValue(it, SubPaneValueFormat.SIGNED_PERCENT)
                        } ?: "—"
                        add("OIΔ $oiStr")
                    }
                    if (paneSettings.showOi20Line) {
                        val oi20Str = alignedBar?.oiDelta20Pct?.takeIf { it.isFinite() }?.let {
                            ChartCrosshairMath.formatSubPaneValue(it, SubPaneValueFormat.SIGNED_PERCENT)
                        } ?: "—"
                        add("OI20 $oi20Str")
                    }
                    if (paneSettings.showOfDeltaLine) {
                        val ofStr = alignedBar?.ofDeltaPct?.takeIf { it.isFinite() }?.let {
                            ChartCrosshairMath.formatSubPaneValue(it, SubPaneValueFormat.SIGNED_PERCENT)
                        } ?: "—"
                        add("OFΔ $ofStr")
                    }
                    if (paneSettings.showEffortLine) {
                        val effStr = alignedBar?.ofEffortRatio?.takeIf { it.isFinite() }?.let {
                            String.format(Locale.US, "%.2fx", it)
                        } ?: "—"
                        add("Eff $effStr")
                    }
                }
                if (parts.isEmpty()) "OI+Flow off" else parts.joinToString("  ")
            }
            Pane2Mode.RAW_INTENSITY -> if (!indicatorSettings.rawEnabled) {
                "RIT off"
            } else {
                "RIT ${ritPoint?.rawMovePct?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—"}"
            }
            Pane2Mode.TSI -> if (!indicatorSettings.tsiEnabled) {
                "TSI off"
            } else {
                "TSI ${tsiPoint?.tsi?.let { String.format(Locale.US, "%.1f", it) } ?: "—"}"
            }
        }
    }
    val p3Label: String? = if (!paneSettings.showPane3) {
        null
    } else {
        when (pane3Mode) {
            Pane3Mode.SMPE_RATIO -> "SMPE ${alignedBar?.smpeCapitalRatio?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.2fx", it) } ?: "—"}"
            Pane3Mode.FUNDING -> "Fund ${alignedBar?.oiFundingRatePct?.takeIf { it.isFinite() }?.let { ChartCrosshairMath.formatSubPaneValue(it, SubPaneValueFormat.SIGNED_PERCENT) } ?: "—"}"
            Pane3Mode.BASIS -> "Basis ${alignedBar?.oiMarkIndexBasisPct?.takeIf { it.isFinite() }?.let { ChartCrosshairMath.formatSubPaneValue(it, SubPaneValueFormat.SIGNED_PERCENT) } ?: "—"}"
            Pane3Mode.VALT_SCALE -> "VALT ${alignedBar?.valtVolScaleFactor?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.2fx", it) } ?: "—"}"
            Pane3Mode.CROWDING -> "Crowd ${alignedBar?.crowdingRiskScore?.toString() ?: "—"}"
            Pane3Mode.TSI -> if (!indicatorSettings.tsiEnabled) {
                "TSI off"
            } else {
                "TSI ${tsiPoint?.tsi?.let { String.format(Locale.US, "%.1f", it) } ?: "—"}"
            }
            Pane3Mode.RAW_INTENSITY -> if (!indicatorSettings.rawEnabled) {
                "RIT off"
            } else {
                "RIT ${ritPoint?.rawMovePct?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—"}"
            }
        }
    }
    val p2Part = p2Label?.let { lbl ->
        buildAnnotatedString {
            withStyle(SpanStyle(color = StudioChartColors.Sky, fontWeight = FontWeight.SemiBold)) {
                append(lbl)
            }
        }
    }
    val p3Part = p3Label?.let { lbl ->
        buildAnnotatedString {
            withStyle(SpanStyle(color = StudioChartColors.Cyan, fontWeight = FontWeight.SemiBold)) {
                append(lbl)
            }
        }
    }
    when {
        p2Part != null && p3Part != null -> {
            val p2p3Combined = buildAnnotatedString {
                append(p2Part)
                withStyle(mutedSpan) { append("  ·  ") }
                append(p3Part)
            }
            addSingleOrSplit(p2p3Combined, p2Part, p3Part)
        }
        p2Part != null -> measured.add(textMeasurer.measure(p2Part, baseStyle, maxLines = 1, softWrap = false))
        p3Part != null -> measured.add(textMeasurer.measure(p3Part, baseStyle, maxLines = 1, softWrap = false))
    }

    // Line 5: Stage & S/T/I/C/TR scores if available for that bar
    if (alignedBar != null) {
        val stage = alignedBar.confirmedStage
        val stageCol = when {
            stage.contains("BULL") -> StudioChartColors.Bull
            stage.contains("BEAR") -> StudioChartColors.Bear
            else -> StudioChartColors.Gold
        }
        val hasScores = alignedBar.structuralDirectionScore != null ||
            alignedBar.tacticalDirectionScore != null ||
            alignedBar.inventoryScore != null ||
            alignedBar.crowdingRiskScore != null ||
            alignedBar.tradeabilityScore != null
        val stagePart = buildAnnotatedString {
            withStyle(SpanStyle(color = stageCol, fontWeight = FontWeight.Bold)) {
                append(stage)
            }
        }
        if (hasScores) {
            val scoresPart = buildAnnotatedString {
                withStyle(mutedSpan) { append("S/T/I/C/TR ") }
                val s = alignedBar.structuralDirectionScore?.toString() ?: "—"
                val t = alignedBar.tacticalDirectionScore?.toString() ?: "—"
                val inv = alignedBar.inventoryScore?.toString() ?: "—"
                val c = alignedBar.crowdingRiskScore?.toString() ?: "—"
                val tr = alignedBar.tradeabilityScore?.toString() ?: "—"
                withStyle(valueSpan) { append("$s/$t/$inv/$c/$tr") }
            }
            val stageCombined = buildAnnotatedString {
                append(stagePart)
                append("  ")
                append(scoresPart)
            }
            addSingleOrSplit(stageCombined, stagePart, scoresPart)
        } else {
            measured.add(textMeasurer.measure(stagePart, baseStyle, maxLines = 1, softWrap = false))
        }
    }

    val maxTextW = measured.maxOfOrNull { it.size.width.toFloat() } ?: 0f
    val cardW = min(maxTextW + padH * 2f, maxCardW)
    val cardH = measured.sumOf { it.size.height }.toFloat() + lineGap * (measured.size - 1).coerceAtLeast(0) + padV * 2f

    val placement = ChartCrosshairMath.computeFloatingHudPlacement(
        crosshairX = crosshairX,
        plotW = plotW,
        hudWidthPx = cardW,
        marginPx = marginPx,
        previousSide = previousSide,
        hysteresisPx = hysteresisPx,
        rightMarginPx = rightMarginPx
    )
    val cardLeft = placement.leftPx
    val maxCardTop = (mainTop + mainH - cardH - 4f).coerceAtLeast(mainTop + 2f)
    val cardTop = (mainTop + topOffsetPx).coerceIn(mainTop + 2f, maxCardTop)
    val corner = CornerRadius(6f * densityPx, 6f * densityPx)

    drawRoundRect(
        color = StudioChartColors.HudCardBg,
        topLeft = Offset(cardLeft, cardTop),
        size = Size(cardW, cardH),
        cornerRadius = corner
    )
    drawRoundRect(
        color = StudioChartColors.HudCardBorder,
        topLeft = Offset(cardLeft, cardTop),
        size = Size(cardW, cardH),
        cornerRadius = corner,
        style = Stroke(width = 1f * densityPx)
    )
    clipRect(left = cardLeft, top = cardTop, right = cardLeft + cardW, bottom = cardTop + cardH) {
        var curY = cardTop + padV
        for (res in measured) {
            drawText(res, topLeft = Offset(cardLeft + padH, curY))
            curY += res.size.height + lineGap
        }
    }
    return placement.side
}

private fun DrawScope.drawOiFlowPane(
    paneId: CrosshairPane,
    bars: List<AlignedPaneBar>,
    paneSettings: ChartPaneSettings,
    showLivePill: Boolean,
    activeIdx: Int,
    activeOpenTimeMs: Long?,
    start: Int,
    end: Int,
    top: Float,
    height: Float,
    plotW: Float,
    xForIndex: (Int) -> Float,
    textMeasurer: TextMeasurer,
    rightAxis: RightAxisStyle,
    crosshairValue: Double?,
    crosshairStrokePx: Float,
    crosshairEffect: PathEffect,
    pillStyle: TextStyle,
    onMetricsUpdated: (PaneScaleMetrics) -> Unit,
    onHeaderRectUpdated: (Rect) -> Unit
) {
    val showOiDelta = paneSettings.showOiDeltaHist
    val showOi20 = paneSettings.showOi20Line
    val showOfDelta = paneSettings.showOfDeltaLine
    val showEffort = paneSettings.showEffortLine
    val anySeriesEnabled = showOiDelta || showOi20 || showOfDelta || showEffort

    val activeBar = resolveAlignedItem(bars, activeIdx, activeOpenTimeMs) { it.openTimeMs }
    val legend = if (!anySeriesEnabled) {
        "OI + Flow (All series hidden)"
    } else if (activeBar != null) {
        val parts = buildList {
            if (showOiDelta) {
                val oiStr = activeBar.oiDeltaPercent?.takeIf { it.isFinite() }?.let {
                    ChartCrosshairMath.formatSubPaneValue(it, SubPaneValueFormat.SIGNED_PERCENT)
                } ?: "—"
                add("OIΔ $oiStr")
            }
            if (showOi20) {
                val oi20Str = activeBar.oiDelta20Pct?.takeIf { it.isFinite() }?.let {
                    ChartCrosshairMath.formatSubPaneValue(it, SubPaneValueFormat.SIGNED_PERCENT)
                } ?: "—"
                add("OI20 $oi20Str")
            }
            if (showOfDelta) {
                val ofStr = activeBar.ofDeltaPct.takeIf { it.isFinite() }?.let {
                    ChartCrosshairMath.formatSubPaneValue(it, SubPaneValueFormat.SIGNED_PERCENT)
                } ?: "—"
                add("OFΔ $ofStr")
            }
            if (showEffort) {
                val effStr = activeBar.ofEffortRatio?.takeIf { it.isFinite() }?.let {
                    String.format(Locale.US, "%.2fx", it)
                } ?: "—"
                add("Eff $effStr")
            }
        }
        parts.joinToString(" · ")
    } else {
        val parts = buildList {
            if (showOiDelta) add("OIΔ%")
            if (showOi20) add("OI20%")
            if (showOfDelta) add("OFΔ%")
            if (showEffort) add("Eff")
        }
        parts.joinToString(" · ")
    }

    if (!anySeriesEnabled || bars.isEmpty()) {
        onHeaderRectUpdated(drawPaneTitle(legend, top, height, plotW, textMeasurer, rightAxis.axisStyle, showSettingsIcon = true))
        onMetricsUpdated(PaneScaleMetrics(pane = paneId, paneTop = top, paneH = height, minVal = 0.0, maxVal = 0.0))
        return
    }

    val safeStart = max(0, start)
    val safeEnd = min(end, bars.lastIndex)
    if (safeEnd < safeStart) {
        onHeaderRectUpdated(drawPaneTitle(legend, top, height, plotW, textMeasurer, rightAxis.axisStyle, showSettingsIcon = true))
        onMetricsUpdated(PaneScaleMetrics(pane = paneId, paneTop = top, paneH = height, minVal = 0.0, maxVal = 0.0))
        return
    }

    var hasVisibleOi = false
    var maxAbsOi = 0.5
    var maxAbsFlow = 15.0
    var maxEffort = 2.0
    for (i in safeStart..safeEnd) {
        val b = bars[i]
        if (showOiDelta) {
            b.oiDeltaPercent?.takeIf { it.isFinite() }?.let {
                hasVisibleOi = true
                if (abs(it) > maxAbsOi) maxAbsOi = abs(it)
            }
        }
        if (showOi20) {
            b.oiDelta20Pct?.takeIf { it.isFinite() }?.let {
                hasVisibleOi = true
                if (abs(it) > maxAbsOi) maxAbsOi = abs(it)
            }
        }
        if (showOfDelta && b.ofDeltaPct.isFinite() && abs(b.ofDeltaPct) > maxAbsFlow) {
            maxAbsFlow = abs(b.ofDeltaPct)
        }
        if (showEffort) {
            b.ofEffortRatio?.takeIf { it.isFinite() }?.let { if (it > maxEffort) maxEffort = it }
        }
    }
    maxAbsOi *= 1.15
    maxAbsFlow *= 1.15
    maxEffort *= 1.10
    val pTop = top + 14f
    val pH = (height - 18f).coerceAtLeast(20f)
    val zeroY = pTop + pH / 2f

    fun yForOi(v: Double): Float = zeroY - ((v / maxAbsOi).toFloat() * (pH / 2f))
    fun yForFlow(v: Double): Float = zeroY - ((v / maxAbsFlow).toFloat() * (pH / 2f))
    fun yForEffort(v: Double): Float = pTop + pH - ((v.coerceAtLeast(0.0) / maxEffort).toFloat() * pH)

    val effortOnlyAxis = !hasVisibleOi && !showOfDelta && showEffort
    val axisMaxAbs = if (hasVisibleOi || !showOfDelta) maxAbsOi else maxAbsFlow
    fun yForSymAxis(v: Double): Float = zeroY - ((v / axisMaxAbs).toFloat() * (pH / 2f))

    val ticks = if (effortOnlyAxis) {
        ChartCrosshairMath.computeNiceTicks(0.0, maxEffort, targetCount = 4)
    } else {
        ChartCrosshairMath.computeNiceTicks(-axisMaxAbs, axisMaxAbs, targetCount = 3)
    }
    val tickStep = if (ticks.size >= 2) abs(ticks[1] - ticks[0]) else if (effortOnlyAxis) maxEffort else axisMaxAbs
    val paneMetrics = PaneScaleMetrics(
        pane = paneId,
        paneTop = top,
        paneH = height,
        plotTop = pTop,
        plotH = pH,
        minVal = if (effortOnlyAxis) 0.0 else -axisMaxAbs,
        maxVal = if (effortOnlyAxis) maxEffort else axisMaxAbs,
        tickStep = tickStep
    )
    onMetricsUpdated(paneMetrics)

    // Prepare live pill strictly matching the active right-axis scale (so OFΔ% never lands on an OI axis)
    val latestBar = bars.lastOrNull()
    val livePill: PreparedSubPanePill? = if (showLivePill) {
        val spec: Triple<String, Float, Color>? = when {
            effortOnlyAxis -> {
                val effLive = latestBar?.ofEffortRatio?.takeIf { it.isFinite() }
                    ?: (safeEnd downTo safeStart).firstNotNullOfOrNull { bars[it].ofEffortRatio?.takeIf { v -> v.isFinite() } }
                effLive?.let {
                    Triple(
                        String.format(Locale.US, "%.2fx", it),
                        yForEffort(it.coerceIn(0.0, maxEffort)),
                        StudioChartColors.Purple
                    )
                }
            }
            hasVisibleOi -> {
                val oiLive = if (showOiDelta) {
                    latestBar?.oiDeltaPercent?.takeIf { it.isFinite() }
                        ?: (safeEnd downTo safeStart).firstNotNullOfOrNull { bars[it].oiDeltaPercent?.takeIf { v -> v.isFinite() } }
                } else null
                val oi20Live = if (showOi20) {
                    latestBar?.oiDelta20Pct?.takeIf { it.isFinite() }
                        ?: (safeEnd downTo safeStart).firstNotNullOfOrNull { bars[it].oiDelta20Pct?.takeIf { v -> v.isFinite() } }
                } else null
                when {
                    oiLive != null -> Triple(
                        String.format(Locale.US, if (abs(oiLive) >= 10.0) "%+.1f%%" else "%+.2f%%", oiLive),
                        yForOi(oiLive.coerceIn(-maxAbsOi, maxAbsOi)),
                        if (oiLive >= 0.0) StudioChartColors.Bull else StudioChartColors.Bear
                    )
                    oi20Live != null -> Triple(
                        String.format(Locale.US, if (abs(oi20Live) >= 10.0) "%+.1f%%" else "%+.2f%%", oi20Live),
                        yForOi(oi20Live.coerceIn(-maxAbsOi, maxAbsOi)),
                        StudioChartColors.Sky
                    )
                    else -> null
                }
            }
            showOfDelta -> {
                val ofLive = latestBar?.ofDeltaPct?.takeIf { it.isFinite() }
                ofLive?.let {
                    Triple(
                        String.format(Locale.US, if (abs(it) >= 10.0) "%+.1f%%" else "%+.2f%%", it),
                        yForFlow(it.coerceIn(-maxAbsFlow, maxAbsFlow)),
                        StudioChartColors.Gold
                    )
                }
            }
            else -> null
        }
        spec?.let { (txt, cy, col) ->
            prepareSubPanePill(txt, cy, top, height, col, rightAxis, textMeasurer)
        }
    } else null

    val chY = crosshairValue?.let { ChartCrosshairMath.yForSubPaneValue(it, paneMetrics) }
    val crosshairPill = if (crosshairValue != null && chY != null) {
        val chFmt = if (effortOnlyAxis) SubPaneValueFormat.MULTIPLIER_X else SubPaneValueFormat.SIGNED_PERCENT
        prepareSubPaneCrosshairPill(
            text = ChartCrosshairMath.formatSubPaneValue(crosshairValue, chFmt, tickStep),
            desiredCenterY = chY,
            paneTop = top,
            paneH = height,
            pillStyle = pillStyle,
            textMeasurer = textMeasurer
        )
    } else null

    if (effortOnlyAxis) {
        if (1.0 in 0.0..maxEffort) {
            val oneY = yForEffort(1.0)
            drawLine(
                StudioChartColors.GridRef,
                Offset(0f, oneY),
                Offset(plotW, oneY),
                strokeWidth = 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
            )
        }
        var lastLabelBottom = Float.NEGATIVE_INFINITY
        for (tick in ticks.asReversed()) {
            val y = yForEffort(tick)
            drawLine(StudioChartColors.Grid, Offset(0f, y), Offset(plotW, y), strokeWidth = 1f)
            val txt = ChartCrosshairMath.formatMetricAxisValue(tick, tickStep, "x", isLivePill = false)
            val res = textMeasurer.measure(txt, rightAxis.axisStyle, maxLines = 1, softWrap = false)
            val labelTop = ChartCrosshairMath.clampAxisItemTop(
                desiredTop = y - res.size.height / 2f,
                paneTop = top,
                paneHeight = height,
                itemHeight = res.size.height.toFloat(),
                marginPx = 2f
            )
            val occluded = isSubPaneTickOccluded(labelTop, labelTop + res.size.height, livePill, crosshairPill)
            if (!occluded && labelTop >= lastLabelBottom + 1f) {
                drawText(res, topLeft = Offset(rightAxis.axisLabelX, labelTop))
                lastLabelBottom = labelTop + res.size.height
            }
        }
    } else {
        drawLine(
            StudioChartColors.GridRef,
            Offset(0f, zeroY),
            Offset(plotW, zeroY),
            strokeWidth = 1f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
        )

        val symDecimals = if (tickStep >= 10.0 && abs(tickStep - round(tickStep)) < 1e-6) {
            0
        } else {
            max(1, ChartCrosshairMath.decimalsForStep(tickStep, maxDecimals = 2))
        }

        var lastLabelBottom = Float.NEGATIVE_INFINITY
        for (tick in ticks.asReversed()) {
            val isZero = abs(tick) < 1e-9
            val y = if (isZero) zeroY else yForSymAxis(tick)
            if (!isZero) {
                drawLine(StudioChartColors.Grid, Offset(0f, y), Offset(plotW, y), strokeWidth = 1f)
            }
            val txt = if (isZero) "0%" else String.format(Locale.US, "%+.${symDecimals}f%%", tick)
            val res = textMeasurer.measure(txt, rightAxis.axisStyle, maxLines = 1, softWrap = false)
            val labelTop = ChartCrosshairMath.clampAxisItemTop(
                desiredTop = y - res.size.height / 2f,
                paneTop = top,
                paneHeight = height,
                itemHeight = res.size.height.toFloat(),
                marginPx = 2f
            )
            val occluded = isSubPaneTickOccluded(labelTop, labelTop + res.size.height, livePill, crosshairPill)
            if (!occluded && labelTop >= lastLabelBottom + 1f) {
                drawText(res, topLeft = Offset(rightAxis.axisLabelX, labelTop))
                lastLabelBottom = labelTop + res.size.height
            }
        }
    }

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
            if (showOiDelta) {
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
            }
            if (showOi20) {
                val oi20 = b.oiDelta20Pct
                if (oi20 != null && oi20.isFinite()) {
                    val pt = Offset(x, yForOi(oi20))
                    if (!oi20Started) { oi20Path.moveTo(pt.x, pt.y); oi20Started = true } else oi20Path.lineTo(pt.x, pt.y)
                } else oi20Started = false
            }
            if (showOfDelta) {
                val fPt = Offset(x, yForFlow(b.ofDeltaPct))
                if (!flowStarted) { flowPath.moveTo(fPt.x, fPt.y); flowStarted = true } else flowPath.lineTo(fPt.x, fPt.y)
            }
            if (showEffort) {
                val eff = b.ofEffortRatio
                if (eff != null && eff.isFinite()) {
                    val ePt = Offset(x, yForEffort(eff))
                    if (!effortStarted) { effortPath.moveTo(ePt.x, ePt.y); effortStarted = true } else effortPath.lineTo(ePt.x, ePt.y)
                } else effortStarted = false
            }
        }
        if (showOi20) drawPath(oi20Path, StudioChartColors.Sky, style = Stroke(width = 1.6f))
        if (showOfDelta) drawPath(flowPath, StudioChartColors.Gold, style = Stroke(width = 1.5f))
        if (showEffort) drawPath(effortPath, StudioChartColors.Purple.copy(alpha = 0.8f), style = Stroke(width = 1.1f))
    }

    onHeaderRectUpdated(drawPaneTitle(legend, top, height, plotW, textMeasurer, rightAxis.axisStyle, showSettingsIcon = true))
    if (chY != null) {
        drawSubPaneCrosshairLine(chY, top, height, plotW, crosshairStrokePx, crosshairEffect)
    }
    if (livePill != null) {
        drawPreparedSubPanePill(livePill, rightAxis)
    }
    if (crosshairPill != null) {
        drawPreparedSubPanePill(crosshairPill, rightAxis)
    }
}

private fun DrawScope.drawTsiPane(
    paneId: CrosshairPane,
    points: List<TsiPoint>,
    settings: IndicatorSettings,
    showLivePill: Boolean,
    oiStatus: OiAvailabilityStatus,
    activeIdx: Int,
    activeOpenTimeMs: Long?,
    start: Int,
    end: Int,
    top: Float,
    height: Float,
    plotW: Float,
    xForIndex: (Int) -> Float,
    textMeasurer: TextMeasurer,
    rightAxis: RightAxisStyle,
    crosshairValue: Double?,
    crosshairStrokePx: Float,
    crosshairEffect: PathEffect,
    pillStyle: TextStyle,
    onMetricsUpdated: (PaneScaleMetrics) -> Unit,
    onHeaderRectUpdated: (Rect) -> Unit
) {
    val activePt = resolveAlignedItem(points, activeIdx, activeOpenTimeMs) { it.openTimeMs }
    val label = if (!settings.tsiEnabled) {
        "TSI (Disabled)"
    } else if (activePt != null) {
        val statusToken = activePt.statusText.split(" ").firstOrNull().orEmpty()
        "TSI ${String.format(Locale.US, "%.1f", activePt.tsi)} ($statusToken) · VScale ${String.format(Locale.US, "%.2fx", activePt.volScaleFactor)} · ${oiStatus.label}"
    } else {
        "TSI · ${oiStatus.label}"
    }
    if (!settings.tsiEnabled || points.isEmpty()) {
        onHeaderRectUpdated(drawPaneTitle(label, top, height, plotW, textMeasurer, rightAxis.axisStyle, showSettingsIcon = true))
        onMetricsUpdated(PaneScaleMetrics(pane = paneId, paneTop = top, paneH = height, minVal = 0.0, maxVal = 0.0))
        return
    }
    val pTop = top + 14f
    val pH = (height - 18f).coerceAtLeast(20f)
    val paneMetrics = PaneScaleMetrics(
        pane = paneId,
        paneTop = top,
        paneH = height,
        plotTop = pTop,
        plotH = pH,
        minVal = 0.0,
        maxVal = 100.0,
        tickStep = 20.0
    )
    onMetricsUpdated(paneMetrics)

    fun yForTsi(v: Double): Float = pTop + (((100.0 - v.coerceIn(0.0, 100.0)) / 100.0) * pH).toFloat()

    val strongCol = hexColor(settings.tsiStrongColorHex, 0xFF00E676L)
    val modCol = hexColor(settings.tsiModColorHex, 0xFFB2FF59L)
    val neutCol = hexColor(settings.tsiNeutColorHex, 0xFFFFEB3BL)
    val deadCol = hexColor(settings.tsiDeadColorHex, 0xFFFF5252L)

    fun tierColor(tsi: Double): Color = when {
        tsi >= 80.0 -> strongCol
        tsi >= 60.0 -> modCol
        tsi >= 40.0 -> neutCol
        else -> deadCol
    }

    val livePill = if (showLivePill) {
        points.lastOrNull()?.takeIf { it.tsi.isFinite() }?.let { latest ->
            prepareSubPanePill(
                text = String.format(Locale.US, "%.1f%%", latest.tsi),
                desiredCenterY = yForTsi(latest.tsi),
                paneTop = top,
                paneH = height,
                bgColor = tierColor(latest.tsi),
                rightAxis = rightAxis,
                textMeasurer = textMeasurer
            )
        }
    } else null

    val chY = crosshairValue?.let { ChartCrosshairMath.yForSubPaneValue(it, paneMetrics) }
    val crosshairPill = if (crosshairValue != null && chY != null) {
        prepareSubPaneCrosshairPill(
            text = ChartCrosshairMath.formatSubPaneValue(crosshairValue, SubPaneValueFormat.INDEX_0_100, 20.0),
            desiredCenterY = chY,
            paneTop = top,
            paneH = height,
            pillStyle = pillStyle,
            textMeasurer = textMeasurer
        )
    } else null

    // Fixed 80 / 60 / 40 / 20 / 0 right-axis scale (threshold dashed guides toggled by tsiShowThresholds)
    var lastLabelBottom = Float.NEGATIVE_INFINITY
    for (lvl in listOf(80.0, 60.0, 40.0, 20.0, 0.0)) {
        val y = yForTsi(lvl)
        val isThreshold = lvl == 80.0 || lvl == 60.0 || lvl == 40.0
        if (settings.tsiShowThresholds) {
            val gridCol = when (lvl) {
                80.0 -> strongCol.copy(alpha = 0.35f)
                60.0 -> modCol.copy(alpha = 0.30f)
                40.0 -> neutCol.copy(alpha = 0.40f)
                else -> StudioChartColors.Grid
            }
            drawLine(gridCol, Offset(0f, y), Offset(plotW, y), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
        } else if (!isThreshold) {
            drawLine(StudioChartColors.Grid, Offset(0f, y), Offset(plotW, y), strokeWidth = 1f)
        }
        val res = textMeasurer.measure("${lvl.toInt()}%", rightAxis.axisStyle, maxLines = 1, softWrap = false)
        val labelTop = ChartCrosshairMath.clampAxisItemTop(
            desiredTop = y - res.size.height / 2f,
            paneTop = top,
            paneHeight = height,
            itemHeight = res.size.height.toFloat(),
            marginPx = 2f
        )
        val occluded = isSubPaneTickOccluded(labelTop, labelTop + res.size.height, livePill, crosshairPill)
        if (!occluded && labelTop >= lastLabelBottom + 1f) {
            drawText(res, topLeft = Offset(rightAxis.axisLabelX, labelTop))
            lastLabelBottom = labelTop + res.size.height
        }
    }

    val safeStart = max(0, start)
    val safeEnd = min(end, points.lastIndex)
    clipRect(left = 0f, top = top, right = plotW, bottom = top + height) {
        var i = safeStart
        while (i < safeEnd) {
            val a = points[i]
            val b = points[i + 1]
            drawLine(tierColor(b.tsi), Offset(xForIndex(i), yForTsi(a.tsi)), Offset(xForIndex(i + 1), yForTsi(b.tsi)), strokeWidth = 2.2f)
            i++
        }
    }

    onHeaderRectUpdated(drawPaneTitle(label, top, height, plotW, textMeasurer, rightAxis.axisStyle, showSettingsIcon = true))
    if (chY != null) {
        drawSubPaneCrosshairLine(chY, top, height, plotW, crosshairStrokePx, crosshairEffect)
    }
    if (livePill != null) {
        drawPreparedSubPanePill(livePill, rightAxis)
    }
    if (crosshairPill != null) {
        drawPreparedSubPanePill(crosshairPill, rightAxis)
    }
}

private fun DrawScope.drawRitPane(
    paneId: CrosshairPane,
    points: List<RawIntensityPoint>,
    settings: IndicatorSettings,
    showLivePill: Boolean,
    activeIdx: Int,
    activeOpenTimeMs: Long?,
    start: Int,
    end: Int,
    top: Float,
    height: Float,
    plotW: Float,
    xForIndex: (Int) -> Float,
    textMeasurer: TextMeasurer,
    rightAxis: RightAxisStyle,
    crosshairValue: Double?,
    crosshairStrokePx: Float,
    crosshairEffect: PathEffect,
    pillStyle: TextStyle,
    onMetricsUpdated: (PaneScaleMetrics) -> Unit,
    onHeaderRectUpdated: (Rect) -> Unit
) {
    val activePt = resolveAlignedItem(points, activeIdx, activeOpenTimeMs) { it.openTimeMs }
    val legend = if (!settings.rawEnabled) {
        "RIT (Disabled)"
    } else if (activePt != null) {
        val smaTxt = activePt.yardstickSma?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.2f%%", it) } ?: "—"
        val flag = when {
            activePt.isSpike -> " SPIKE"
            activePt.isDrop -> " DROP"
            else -> ""
        }
        "RIT ${String.format(Locale.US, "%.2f%%", activePt.rawMovePct)} · SMA $smaTxt$flag"
    } else {
        "RIT (VALT Style)"
    }
    if (!settings.rawEnabled || points.isEmpty()) {
        onHeaderRectUpdated(drawPaneTitle(legend, top, height, plotW, textMeasurer, rightAxis.axisStyle, showSettingsIcon = true))
        onMetricsUpdated(PaneScaleMetrics(pane = paneId, paneTop = top, paneH = height, minVal = 0.0, maxVal = 0.0))
        return
    }

    val safeStart = max(0, start)
    val safeEnd = min(end, points.lastIndex)
    var peakV = 0.5
    if (settings.rawShowThresholds) {
        if (settings.rawHighTargetPct.isFinite() && settings.rawHighTargetPct > peakV) peakV = settings.rawHighTargetPct
        if (settings.rawMinFloorPct.isFinite() && settings.rawMinFloorPct > peakV) peakV = settings.rawMinFloorPct
    }
    for (i in safeStart..safeEnd) {
        val pt = points[i]
        if (pt.rawMovePct.isFinite() && pt.rawMovePct > peakV) peakV = pt.rawMovePct
        if (settings.rawShowMaLine) {
            pt.yardstickSma?.takeIf { it.isFinite() }?.let { if (it > peakV) peakV = it }
        }
    }
    val maxV = peakV * 1.15
    val pTop = top + 14f
    val pH = (height - 18f).coerceAtLeast(20f)
    fun yForRit(v: Double): Float = pTop + (((maxV - v.coerceIn(0.0, maxV)) / maxV) * pH).toFloat()

    val riseCol = hexColor(settings.rawRiseColorHex, 0xFF00E676L)
    val fallCol = hexColor(settings.rawFallColorHex, 0xFFFF5252L)
    val maCol = hexColor(settings.rawMaColorHex, 0xFFFF9800L)

    // Clean integer / half-step ticks (e.g. 0.0%, 1.0%, 2.0%, 3.0% or 0.5% steps)
    val ticks = ChartCrosshairMath.computeNiceTicks(0.0, maxV, targetCount = 5)
    val ritStep = if (ticks.size >= 2) abs(ticks[1] - ticks[0]) else maxV
    val paneMetrics = PaneScaleMetrics(
        pane = paneId,
        paneTop = top,
        paneH = height,
        plotTop = pTop,
        plotH = pH,
        minVal = 0.0,
        maxVal = maxV,
        tickStep = ritStep
    )
    onMetricsUpdated(paneMetrics)

    val livePill = if (showLivePill) {
        points.lastOrNull()?.takeIf { it.rawMovePct.isFinite() }?.let { latest ->
            val col = if (latest.isRising) riseCol else fallCol
            prepareSubPanePill(
                text = String.format(Locale.US, "%.2f%%", latest.rawMovePct),
                desiredCenterY = yForRit(latest.rawMovePct),
                paneTop = top,
                paneH = height,
                bgColor = col,
                rightAxis = rightAxis,
                textMeasurer = textMeasurer
            )
        }
    } else null

    val chY = crosshairValue?.let { ChartCrosshairMath.yForSubPaneValue(it, paneMetrics) }
    val crosshairPill = if (crosshairValue != null && chY != null) {
        prepareSubPaneCrosshairPill(
            text = ChartCrosshairMath.formatSubPaneValue(crosshairValue, SubPaneValueFormat.PERCENT, ritStep),
            desiredCenterY = chY,
            paneTop = top,
            paneH = height,
            pillStyle = pillStyle,
            textMeasurer = textMeasurer
        )
    } else null

    var lastLabelBottom = Float.NEGATIVE_INFINITY
    for (tick in ticks.asReversed()) {
        val y = yForRit(tick)
        drawLine(StudioChartColors.Grid, Offset(0f, y), Offset(plotW, y), strokeWidth = 1f)
        val res = textMeasurer.measure(String.format(Locale.US, "%.1f%%", tick), rightAxis.axisStyle, maxLines = 1, softWrap = false)
        val labelTop = ChartCrosshairMath.clampAxisItemTop(
            desiredTop = y - res.size.height / 2f,
            paneTop = top,
            paneHeight = height,
            itemHeight = res.size.height.toFloat(),
            marginPx = 2f
        )
        val occluded = isSubPaneTickOccluded(labelTop, labelTop + res.size.height, livePill, crosshairPill)
        if (!occluded && labelTop >= lastLabelBottom + 1f) {
            drawText(res, topLeft = Offset(rightAxis.axisLabelX, labelTop))
            lastLabelBottom = labelTop + res.size.height
        }
    }

    if (settings.rawShowThresholds) {
        val floorY = yForRit(settings.rawMinFloorPct)
        val highY = yForRit(settings.rawHighTargetPct)
        drawLine(StudioChartColors.Gold.copy(alpha = 0.55f), Offset(0f, floorY), Offset(plotW, floorY), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
        drawLine(riseCol.copy(alpha = 0.45f), Offset(0f, highY), Offset(plotW, highY), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)))
    }

    clipRect(left = 0f, top = top, right = plotW, bottom = top + height) {
        val smaPath = Path()
        var started = false
        for (i in safeStart..safeEnd) {
            val b = points[i]
            val x = xForIndex(i)
            val col = if (b.isRising) riseCol else fallCol
            drawLine(col.copy(alpha = 0.8f), Offset(x, yForRit(0.0) - 2f), Offset(x, yForRit(b.rawMovePct)), strokeWidth = 2.4f)
            if (b.isSpike) drawCircle(riseCol, radius = 3.2f, center = Offset(x, yForRit(b.rawMovePct)))
            else if (b.isDrop) drawCircle(fallCol, radius = 2.8f, center = Offset(x, yForRit(b.rawMovePct)))

            if (settings.rawShowMaLine) {
                val sma = b.yardstickSma
                if (sma != null && sma.isFinite()) {
                    val pt = Offset(x, yForRit(sma))
                    if (!started) { smaPath.moveTo(pt.x, pt.y); started = true } else smaPath.lineTo(pt.x, pt.y)
                } else started = false
            }
        }
        if (settings.rawShowMaLine) {
            drawPath(smaPath, maCol, style = Stroke(width = 1.6f))
        }
    }

    onHeaderRectUpdated(drawPaneTitle(legend, top, height, plotW, textMeasurer, rightAxis.axisStyle, showSettingsIcon = true))
    if (chY != null) {
        drawSubPaneCrosshairLine(chY, top, height, plotW, crosshairStrokePx, crosshairEffect)
    }
    if (livePill != null) {
        drawPreparedSubPanePill(livePill, rightAxis)
    }
    if (crosshairPill != null) {
        drawPreparedSubPanePill(crosshairPill, rightAxis)
    }
}

private fun DrawScope.drawMetricLinePane(
    paneId: CrosshairPane,
    title: String,
    bars: List<AlignedPaneBar>,
    valueSelector: (AlignedPaneBar) -> Double?,
    refLine: Double?,
    lineColor: Color,
    unitSuffix: String,
    crosshairFormat: SubPaneValueFormat,
    showLivePill: Boolean,
    activeIdx: Int,
    activeOpenTimeMs: Long?,
    start: Int,
    end: Int,
    top: Float,
    height: Float,
    plotW: Float,
    xForIndex: (Int) -> Float,
    textMeasurer: TextMeasurer,
    rightAxis: RightAxisStyle,
    crosshairValue: Double?,
    crosshairStrokePx: Float,
    crosshairEffect: PathEffect,
    pillStyle: TextStyle,
    onMetricsUpdated: (PaneScaleMetrics) -> Unit,
    onHeaderRectUpdated: (Rect) -> Unit,
    fixedMin: Double? = null,
    fixedMax: Double? = null,
    colorSelector: ((Double) -> Color)? = null,
    legendSuffixSelector: ((AlignedPaneBar) -> String)? = null
) {
    if (bars.isEmpty()) {
        onHeaderRectUpdated(drawPaneTitle(title, top, height, plotW, textMeasurer, rightAxis.axisStyle, showSettingsIcon = true))
        onMetricsUpdated(PaneScaleMetrics(pane = paneId, paneTop = top, paneH = height, minVal = 0.0, maxVal = 0.0))
        return
    }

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

    // 3-4 nice ticks via computeNiceTicks (clamped strictly inside pane bounds)
    val ticks = ChartCrosshairMath.computeNiceTicks(minV, maxV, targetCount = 4)
    val tickStep = if (ticks.size >= 2) abs(ticks[1] - ticks[0]) else (maxV - minV)
    val paneMetrics = PaneScaleMetrics(
        pane = paneId,
        paneTop = top,
        paneH = height,
        plotTop = pTop,
        plotH = pH,
        minVal = minV,
        maxVal = maxV,
        tickStep = tickStep
    )
    onMetricsUpdated(paneMetrics)

    val activeBar = resolveAlignedItem(bars, activeIdx, activeOpenTimeMs) { it.openTimeMs }
    val activeVal = activeBar?.let(valueSelector)?.takeIf { it.isFinite() }
    val activeValTxt = activeVal?.let {
        ChartCrosshairMath.formatSubPaneValue(it, crosshairFormat, tickStep)
    } ?: "—"
    val extraSuffix = activeBar?.let { legendSuffixSelector?.invoke(it) }.orEmpty()
    val paneLegend = "$title $activeValTxt$extraSuffix"

    val liveVal = bars.lastOrNull()?.let(valueSelector)?.takeIf { it.isFinite() }
        ?: (safeEnd downTo safeStart).asSequence()
            .firstNotNullOfOrNull { valueSelector(bars[it])?.takeIf { v -> v.isFinite() } }
    val livePill = if (showLivePill) {
        liveVal?.let { v ->
            prepareSubPanePill(
                text = ChartCrosshairMath.formatMetricAxisValue(v, tickStep, unitSuffix, isLivePill = true),
                desiredCenterY = yForV(v),
                paneTop = top,
                paneH = height,
                bgColor = colorSelector?.invoke(v) ?: lineColor,
                rightAxis = rightAxis,
                textMeasurer = textMeasurer
            )
        }
    } else null

    val chY = crosshairValue?.let { ChartCrosshairMath.yForSubPaneValue(it, paneMetrics) }
    val crosshairPill = if (crosshairValue != null && chY != null) {
        prepareSubPaneCrosshairPill(
            text = ChartCrosshairMath.formatSubPaneValue(crosshairValue, crosshairFormat, tickStep),
            desiredCenterY = chY,
            paneTop = top,
            paneH = height,
            pillStyle = pillStyle,
            textMeasurer = textMeasurer
        )
    } else null

    var lastLabelBottom = Float.NEGATIVE_INFINITY
    for (tick in ticks.asReversed()) {
        val y = yForV(tick)
        drawLine(StudioChartColors.Grid, Offset(0f, y), Offset(plotW, y), strokeWidth = 1f)
        val txt = ChartCrosshairMath.formatMetricAxisValue(tick, tickStep, unitSuffix, isLivePill = false)
        val res = textMeasurer.measure(txt, rightAxis.axisStyle, maxLines = 1, softWrap = false)
        val labelTop = ChartCrosshairMath.clampAxisItemTop(
            desiredTop = y - res.size.height / 2f,
            paneTop = top,
            paneHeight = height,
            itemHeight = res.size.height.toFloat(),
            marginPx = 2f
        )
        val occluded = isSubPaneTickOccluded(labelTop, labelTop + res.size.height, livePill, crosshairPill)
        if (!occluded && labelTop >= lastLabelBottom + 1f) {
            drawText(res, topLeft = Offset(rightAxis.axisLabelX, labelTop))
            lastLabelBottom = labelTop + res.size.height
        }
    }

    refLine?.let { rl ->
        if (rl in minV..maxV) {
            val ry = yForV(rl)
            drawLine(StudioChartColors.GridRef, Offset(0f, ry), Offset(plotW, ry), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
        }
    }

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

    onHeaderRectUpdated(drawPaneTitle(paneLegend, top, height, plotW, textMeasurer, rightAxis.axisStyle, showSettingsIcon = true))
    if (chY != null) {
        drawSubPaneCrosshairLine(chY, top, height, plotW, crosshairStrokePx, crosshairEffect)
    }
    if (livePill != null) {
        drawPreparedSubPanePill(livePill, rightAxis)
    }
    if (crosshairPill != null) {
        drawPreparedSubPanePill(crosshairPill, rightAxis)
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
