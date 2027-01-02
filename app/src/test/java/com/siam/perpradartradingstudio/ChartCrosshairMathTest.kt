package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.ui.chart.ChartCrosshairMath
import com.siam.perpradartradingstudio.ui.chart.CrosshairPane
import com.siam.perpradartradingstudio.ui.chart.HudHorizontalSide
import com.siam.perpradartradingstudio.ui.chart.OhlcvCandle
import com.siam.perpradartradingstudio.ui.chart.PaneScaleMetrics
import com.siam.perpradartradingstudio.ui.chart.SubPaneValueFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin JVM unit tests for multi-pane crosshair math, inline Range/Measure badge math,
 * floating HUD horizontal auto-flip logic, and edge auto-scroll math.
 */
class ChartCrosshairMathTest {

    private fun makeCandles(
        count: Int,
        stepMs: Long = 300_000L, // 5m
        baseOpenMs: Long = 1_700_000_000_000L
    ): List<OhlcvCandle> = (0 until count).map { idx ->
        val openMs = baseOpenMs + idx * stepMs
        val base = 0.10000 + idx * 0.00100
        OhlcvCandle(
            openTimeMs = openMs,
            closeTimeMs = openMs + stepMs - 1L,
            open = base,
            high = base + 0.00200,
            low = base - 0.00150,
            close = base + 0.00050,
            volume = 1_000_000.0 + idx * 50_000.0,
            isClosed = true,
            takerBuyBaseVolume = 580_000.0
        )
    }

    // -------------------------------------------------------------------------
    // 1. Sub-pane Y-to-value conversion across Volume, OI/Flow, TSI, and SMPE
    // -------------------------------------------------------------------------

    @Test
    fun subPaneYToValue_volume_mapsLinearlyClampsAndFormats() {
        val volPane = PaneScaleMetrics(
            pane = CrosshairPane.VOLUME,
            paneTop = 500f,
            paneH = 100f,
            plotTop = 510f,
            plotH = 88f,
            minVal = 0.0,
            maxVal = 2_000_000.0
        )

        // Top of volume plot -> maxVol
        val topVal = ChartCrosshairMath.valueForSubPaneY(510f, volPane)!!
        assertEquals(2_000_000.0, topVal, 1e-3)
        assertEquals("2.00M", ChartCrosshairMath.formatSubPaneValue(topVal, SubPaneValueFormat.VOLUME))

        // 9% down from top -> 1.82M
        val y182m = 510f + (1.0 - 1_820_000.0 / 2_000_000.0).toFloat() * 88f
        val v182m = ChartCrosshairMath.valueForSubPaneY(y182m, volPane)!!
        assertEquals(1_820_000.0, v182m, 200.0)
        assertEquals("1.82M", ChartCrosshairMath.formatSubPaneValue(v182m, SubPaneValueFormat.VOLUME))
        assertEquals(y182m, ChartCrosshairMath.yForSubPaneValue(v182m, volPane)!!, 0.05f)

        // Bottom of plot -> 0.0
        assertEquals(0.0, ChartCrosshairMath.valueForSubPaneY(598f, volPane)!!, 1e-6)

        // Touch inside top title inset (paneTop..plotTop) clamps cleanly to maxVal
        assertEquals(2_000_000.0, ChartCrosshairMath.valueForSubPaneY(502f, volPane)!!, 1e-3)
        // Touch below plotBottom clamps cleanly to 0.0 (never negative volume)
        assertEquals(0.0, ChartCrosshairMath.valueForSubPaneY(605f, volPane)!!, 1e-6)
    }

    @Test
    fun subPaneYToValue_oiFlowSigned_handlesPositiveZeroNegativeAndRoundTrip() {
        val oiPane = PaneScaleMetrics(
            pane = CrosshairPane.PANE_2,
            paneTop = 600f,
            paneH = 200f,
            plotTop = 614f,
            plotH = 182f,
            minVal = -5.0,
            maxVal = 5.0,
            tickStep = 2.5
        )

        // Midpoint -> exact 0.0 (never -0.0)
        val zeroY = 614f + 91f
        val zeroVal = ChartCrosshairMath.valueForSubPaneY(zeroY, oiPane)!!
        assertEquals(0.0, zeroVal, 1e-6)
        assertEquals("0.00%", ChartCrosshairMath.formatSubPaneValue(zeroVal, SubPaneValueFormat.SIGNED_PERCENT, oiPane.tickStep))

        // Positive +1.45% round-trip
        val yPos = ChartCrosshairMath.yForSubPaneValue(1.45, oiPane)!!
        val vPos = ChartCrosshairMath.valueForSubPaneY(yPos, oiPane)!!
        assertEquals(1.45, vPos, 1e-3)
        assertEquals("+1.45%", ChartCrosshairMath.formatSubPaneValue(vPos, SubPaneValueFormat.SIGNED_PERCENT, oiPane.tickStep))

        // Negative -3.25% round-trip
        val yNeg = ChartCrosshairMath.yForSubPaneValue(-3.25, oiPane)!!
        val vNeg = ChartCrosshairMath.valueForSubPaneY(yNeg, oiPane)!!
        assertEquals(-3.25, vNeg, 1e-3)
        assertEquals("-3.25%", ChartCrosshairMath.formatSubPaneValue(vNeg, SubPaneValueFormat.SIGNED_PERCENT, oiPane.tickStep))

        // Small signed funding percentage retains 4 decimal places
        assertEquals("+0.0085%", ChartCrosshairMath.formatSubPaneValue(0.0085, SubPaneValueFormat.SIGNED_PERCENT, 0.005))
        assertEquals("-0.045%", ChartCrosshairMath.formatSubPaneValue(-0.045, SubPaneValueFormat.SIGNED_PERCENT, 0.02))
    }

    @Test
    fun subPaneYToValue_tsiFixed0To100_mapsAndFormatsCleanly() {
        val tsiPane = PaneScaleMetrics(
            pane = CrosshairPane.PANE_2,
            paneTop = 600f,
            paneH = 200f,
            plotTop = 614f,
            plotH = 182f,
            minVal = 0.0,
            maxVal = 100.0,
            tickStep = 20.0
        )

        assertEquals(100.0, ChartCrosshairMath.valueForSubPaneY(614f, tsiPane)!!, 1e-6)
        assertEquals(50.0, ChartCrosshairMath.valueForSubPaneY(705f, tsiPane)!!, 1e-6)
        assertEquals(0.0, ChartCrosshairMath.valueForSubPaneY(796f, tsiPane)!!, 1e-6)

        val y684 = ChartCrosshairMath.yForSubPaneValue(68.4, tsiPane)!!
        val v684 = ChartCrosshairMath.valueForSubPaneY(y684, tsiPane)!!
        assertEquals(68.4, v684, 1e-2)
        assertEquals("68.4", ChartCrosshairMath.formatSubPaneValue(v684, SubPaneValueFormat.INDEX_0_100, tsiPane.tickStep))

        // Out-of-bounds clamping
        assertEquals(100.0, ChartCrosshairMath.valueForSubPaneY(590f, tsiPane)!!, 1e-6)
        assertEquals(0.0, ChartCrosshairMath.valueForSubPaneY(820f, tsiPane)!!, 1e-6)
    }

    @Test
    fun subPaneYToValue_smpeMultiplier_mapsAndFormatsCleanly() {
        val smpePane = PaneScaleMetrics(
            pane = CrosshairPane.PANE_3,
            paneTop = 800f,
            paneH = 200f,
            plotTop = 814f,
            plotH = 182f,
            minVal = 0.50,
            maxVal = 2.50,
            tickStep = 0.50
        )

        val y152 = ChartCrosshairMath.yForSubPaneValue(1.52, smpePane)!!
        val v152 = ChartCrosshairMath.valueForSubPaneY(y152, smpePane)!!
        assertEquals(1.52, v152, 1e-3)
        assertEquals("1.52x", ChartCrosshairMath.formatSubPaneValue(v152, SubPaneValueFormat.MULTIPLIER_X, smpePane.tickStep))

        // High-precision tight SMPE step retains precision up to 4 decimals
        assertEquals("1.0025x", ChartCrosshairMath.formatSubPaneValue(1.0025, SubPaneValueFormat.MULTIPLIER_X, 0.0025))
    }

    @Test
    fun detectCrosshairPane_andInvalidSubPaneMetrics_handleBoundariesAndDegenerates() {
        val panes = listOf(
            PaneScaleMetrics(CrosshairPane.MAIN, paneTop = 0f, paneH = 500f, minVal = 90.0, maxVal = 110.0),
            PaneScaleMetrics(CrosshairPane.VOLUME, paneTop = 500f, paneH = 100f, minVal = 0.0, maxVal = 1_000.0),
            PaneScaleMetrics(CrosshairPane.PANE_2, paneTop = 600f, paneH = 200f, minVal = -5.0, maxVal = 5.0),
            PaneScaleMetrics(CrosshairPane.PANE_3, paneTop = 800f, paneH = 200f, minVal = 0.5, maxVal = 2.5)
        )

        assertEquals(CrosshairPane.MAIN, ChartCrosshairMath.detectCrosshairPane(0f, panes)?.pane)
        assertEquals(CrosshairPane.MAIN, ChartCrosshairMath.detectCrosshairPane(499.9f, panes)?.pane)
        assertEquals(CrosshairPane.VOLUME, ChartCrosshairMath.detectCrosshairPane(500f, panes)?.pane)
        assertEquals(CrosshairPane.PANE_2, ChartCrosshairMath.detectCrosshairPane(600f, panes)?.pane)
        assertEquals(CrosshairPane.PANE_3, ChartCrosshairMath.detectCrosshairPane(800f, panes)?.pane)
        assertEquals(CrosshairPane.PANE_3, ChartCrosshairMath.detectCrosshairPane(1000f, panes)?.pane)

        // Outside usable chart area (above top or on time axis)
        assertNull(ChartCrosshairMath.detectCrosshairPane(-1f, panes))
        assertNull(ChartCrosshairMath.detectCrosshairPane(1001f, panes))
        assertNull(ChartCrosshairMath.detectCrosshairPane(Float.NaN, panes))

        // Degenerate sub-pane scales return null / "--" safely
        val flatPane = PaneScaleMetrics(CrosshairPane.VOLUME, paneTop = 500f, paneH = 100f, minVal = 0.0, maxVal = 0.0)
        val zeroHeightPane = PaneScaleMetrics(CrosshairPane.PANE_2, paneTop = 600f, paneH = 0f, minVal = 0.0, maxVal = 100.0)
        assertNull(ChartCrosshairMath.valueForSubPaneY(550f, flatPane))
        assertNull(ChartCrosshairMath.yForSubPaneValue(50.0, zeroHeightPane))
        assertNull(ChartCrosshairMath.valueForSubPaneY(Float.NaN, panes[1]))
        assertEquals("--", ChartCrosshairMath.formatSubPaneValue(Double.NaN, SubPaneValueFormat.VOLUME))
        assertEquals("--", ChartCrosshairMath.formatSubPaneValue(Double.POSITIVE_INFINITY, SubPaneValueFormat.MULTIPLIER_X))
    }

    // -------------------------------------------------------------------------
    // 2. Measurement badge calculation (ΔPrice, Δ%, bar count, duration)
    // -------------------------------------------------------------------------

    @Test
    fun computeRangeMeasure_positiveMove_matchesExpectedPricePctBarsAndDuration() {
        val candles = makeCandles(count = 30, stepMs = 300_000L) // 5m bars
        val startCandle = candles[5]
        val endCandle = candles[19] // 14 bars * 5m = 70m = 1h 10m

        val summary = ChartCrosshairMath.computeRangeMeasure(
            candles = candles,
            startOpenTimeMs = startCandle.openTimeMs,
            startPrice = 0.10491,
            endOpenTimeMs = endCandle.openTimeMs,
            endPrice = 0.11731
        )
        assertNotNull(summary)
        summary!!
        assertTrue(summary.isPositive)
        assertEquals(0.01240, summary.priceDelta, 1e-6)
        assertEquals((0.01240 / 0.10491) * 100.0, summary.pctDelta, 1e-4)
        assertEquals(14, summary.barCount)
        assertEquals(70 * 60_000L, summary.durationMs)
        assertEquals("1h 10m", summary.formattedDuration)

        val (line1, line2) = ChartCrosshairMath.formatRangeBadgeLines(summary, precision = 5)
        assertEquals("+0.01240 (+11.82%)", line1)
        assertEquals("14 bars · 1h 10m", line2)
    }

    @Test
    fun computeRangeMeasure_negativeReverseAndSingleBarCases() {
        val candles = makeCandles(count = 20, stepMs = 300_000L)

        // Negative move (price drops from 64000 to 62400 -> -1600 (-2.50%))
        val down = ChartCrosshairMath.computeRangeMeasure(
            candles = candles,
            startOpenTimeMs = candles[2].openTimeMs,
            startPrice = 64_000.0,
            endOpenTimeMs = candles[10].openTimeMs,
            endPrice = 62_400.0
        )!!
        assertFalse(down.isPositive)
        assertEquals(-1_600.0, down.priceDelta, 1e-6)
        assertEquals(-2.5, down.pctDelta, 1e-6)
        assertEquals(8, down.barCount)
        assertEquals("40m", down.formattedDuration)
        val (downL1, downL2) = ChartCrosshairMath.formatRangeBadgeLines(down, precision = 2)
        assertEquals("-1600.00 (-2.50%)", downL1)
        assertEquals("8 bars · 40m", downL2)

        // Reverse chronological drag (end earlier than start -> barCount & duration stay positive, price delta stays directional)
        val rev = ChartCrosshairMath.computeRangeMeasure(
            candles = candles,
            startOpenTimeMs = candles[12].openTimeMs,
            startPrice = 100.0,
            endOpenTimeMs = candles[11].openTimeMs,
            endPrice = 105.0
        )!!
        assertTrue(rev.isPositive)
        assertEquals(1, rev.barCount)
        assertEquals("5m", rev.formattedDuration)
        val (_, revL2) = ChartCrosshairMath.formatRangeBadgeLines(rev, precision = 2)
        assertEquals("1 bar · 5m", revL2)

        // Same-bar wick measurement (0 bars, 0m)
        val sameBar = ChartCrosshairMath.computeRangeMeasure(
            candles = candles,
            startOpenTimeMs = candles[4].openTimeMs,
            startPrice = 100.0,
            endOpenTimeMs = candles[4].openTimeMs,
            endPrice = 102.5
        )!!
        assertEquals(0, sameBar.barCount)
        assertEquals("0m", sameBar.formattedDuration)
    }

    @Test
    fun computeRangeMeasure_durationFormattingAndInvalidInputs() {
        assertEquals("0m", ChartCrosshairMath.formatElapsedDuration(0L))
        assertEquals("0m", ChartCrosshairMath.formatElapsedDuration(-5_000L))
        assertEquals("45s", ChartCrosshairMath.formatElapsedDuration(45_000L))
        assertEquals("15m", ChartCrosshairMath.formatElapsedDuration(15 * 60_000L))
        assertEquals("1h 10m", ChartCrosshairMath.formatElapsedDuration(70 * 60_000L))
        assertEquals("2h", ChartCrosshairMath.formatElapsedDuration(120 * 60_000L))
        assertEquals("1d", ChartCrosshairMath.formatElapsedDuration(24 * 3_600_000L))
        assertEquals("1d 4h", ChartCrosshairMath.formatElapsedDuration(28 * 3_600_000L))
        assertEquals("2d 3h 15m", ChartCrosshairMath.formatElapsedDuration((51 * 60L + 15L) * 60_000L))

        val candles = makeCandles(5)
        assertNull(ChartCrosshairMath.computeRangeMeasure(emptyList(), 0L, 100.0, 300_000L, 110.0))
        assertNull(ChartCrosshairMath.computeRangeMeasure(candles, candles[0].openTimeMs, 0.0, candles[1].openTimeMs, 110.0))
        assertNull(ChartCrosshairMath.computeRangeMeasure(candles, candles[0].openTimeMs, -10.0, candles[1].openTimeMs, 110.0))
        assertNull(ChartCrosshairMath.computeRangeMeasure(candles, candles[0].openTimeMs, Double.NaN, candles[1].openTimeMs, 110.0))
        assertNull(ChartCrosshairMath.computeRangeMeasure(candles, candles[0].openTimeMs, 100.0, candles[1].openTimeMs, Double.POSITIVE_INFINITY))

        // % from live price helper
        assertEquals(5.0, ChartCrosshairMath.computePctFromLivePrice(105.0, 100.0)!!, 1e-6)
        assertEquals(-2.5, ChartCrosshairMath.computePctFromLivePrice(97.5, 100.0)!!, 1e-6)
        assertEquals(0.0, ChartCrosshairMath.computePctFromLivePrice(100.0, 100.0)!!, 1e-6)
        assertNull(ChartCrosshairMath.computePctFromLivePrice(100.0, 0.0))
        assertNull(ChartCrosshairMath.computePctFromLivePrice(Double.NaN, 100.0))
    }

    // -------------------------------------------------------------------------
    // 3. Floating HUD horizontal flip logic based on cx vs plotW
    // -------------------------------------------------------------------------

    @Test
    fun computeFloatingHudPlacement_flipsAwayFromCrosshairXAndRespectsBounds() {
        val plotW = 1000f
        val hudW = 260f
        val margin = 8f

        // Crosshair on left half -> HUD placed on RIGHT so finger never covers readout
        val whenLeft = ChartCrosshairMath.computeFloatingHudPlacement(
            crosshairX = 220f,
            plotW = plotW,
            hudWidthPx = hudW,
            marginPx = margin
        )
        assertEquals(HudHorizontalSide.RIGHT, whenLeft.side)
        assertEquals(plotW - hudW - margin, whenLeft.leftPx, 1e-3f)

        // Crosshair on right half -> HUD placed on LEFT
        val whenRight = ChartCrosshairMath.computeFloatingHudPlacement(
            crosshairX = 780f,
            plotW = plotW,
            hudWidthPx = hudW,
            marginPx = margin
        )
        assertEquals(HudHorizontalSide.LEFT, whenRight.side)
        assertEquals(margin, whenRight.leftPx, 1e-3f)

        // Exact midpoint -> deterministically LEFT
        val atMid = ChartCrosshairMath.computeFloatingHudPlacement(
            crosshairX = 500f,
            plotW = plotW,
            hudWidthPx = hudW,
            marginPx = margin
        )
        assertEquals(HudHorizontalSide.LEFT, atMid.side)
        assertEquals(margin, atMid.leftPx, 1e-3f)

        // Off-screen crosshair X values still flip cleanly
        assertEquals(
            HudHorizontalSide.RIGHT,
            ChartCrosshairMath.computeFloatingHudPlacement(-50f, plotW, hudW, margin).side
        )
        assertEquals(
            HudHorizontalSide.LEFT,
            ChartCrosshairMath.computeFloatingHudPlacement(1200f, plotW, hudW, margin).side
        )
    }

    @Test
    fun computeFloatingHudPlacement_hysteresisAndNarrowViewportClamping() {
        val plotW = 800f // midpoint = 400f
        val hudW = 240f
        val margin = 10f
        val hyst = 20f

        // Previously LEFT: slight jitter left of midpoint inside deadband stays LEFT
        val stayLeft = ChartCrosshairMath.computeFloatingHudPlacement(
            crosshairX = 385f,
            plotW = plotW,
            hudWidthPx = hudW,
            marginPx = margin,
            previousSide = HudHorizontalSide.LEFT,
            hysteresisPx = hyst
        )
        assertEquals(HudHorizontalSide.LEFT, stayLeft.side)

        // Cross past deadband (< 380f) -> flips to RIGHT
        val flipRight = ChartCrosshairMath.computeFloatingHudPlacement(
            crosshairX = 375f,
            plotW = plotW,
            hudWidthPx = hudW,
            marginPx = margin,
            previousSide = HudHorizontalSide.LEFT,
            hysteresisPx = hyst
        )
        assertEquals(HudHorizontalSide.RIGHT, flipRight.side)

        // Previously RIGHT: slight jitter right of midpoint inside deadband stays RIGHT
        val stayRight = ChartCrosshairMath.computeFloatingHudPlacement(
            crosshairX = 415f,
            plotW = plotW,
            hudWidthPx = hudW,
            marginPx = margin,
            previousSide = HudHorizontalSide.RIGHT,
            hysteresisPx = hyst
        )
        assertEquals(HudHorizontalSide.RIGHT, stayRight.side)

        // Cross past deadband (> 420f) -> flips to LEFT
        val flipLeft = ChartCrosshairMath.computeFloatingHudPlacement(
            crosshairX = 425f,
            plotW = plotW,
            hudWidthPx = hudW,
            marginPx = margin,
            previousSide = HudHorizontalSide.RIGHT,
            hysteresisPx = hyst
        )
        assertEquals(HudHorizontalSide.LEFT, flipLeft.side)

        // Ultra-narrow viewport where hudW > plotW never produces negative leftPx
        val narrow = ChartCrosshairMath.computeFloatingHudPlacement(
            crosshairX = 50f,
            plotW = 180f,
            hudWidthPx = 240f,
            marginPx = 8f
        )
        assertEquals(0f, narrow.leftPx, 1e-3f)
    }

    // -------------------------------------------------------------------------
    // 4. Edge auto-scroll velocity math (24.dp edge zones)
    // -------------------------------------------------------------------------

    @Test
    fun computeEdgeAutoScrollBars_scalesAtEdgesAndZeroInInterior() {
        val plotW = 1000f
        val zone = 48f // e.g. 24.dp at 2x density

        // Interior safe zone -> exactly 0
        assertEquals(0f, ChartCrosshairMath.computeEdgeAutoScrollBars(500f, plotW, zone), 1e-6f)
        assertEquals(0f, ChartCrosshairMath.computeEdgeAutoScrollBars(48f, plotW, zone), 1e-6f)
        assertEquals(0f, ChartCrosshairMath.computeEdgeAutoScrollBars(952f, plotW, zone), 1e-6f)

        // Left edge -> negative (scrolls older bars into view), stronger closer to 0
        val leftOuter = ChartCrosshairMath.computeEdgeAutoScrollBars(36f, plotW, zone, maxBarsPerTick = 0.8f)
        val leftDeep = ChartCrosshairMath.computeEdgeAutoScrollBars(0f, plotW, zone, maxBarsPerTick = 0.8f)
        assertTrue("Expected negative left scroll delta, got $leftOuter", leftOuter < 0f)
        assertTrue("Closer to left edge must scroll faster: $leftDeep < $leftOuter", leftDeep < leftOuter)
        assertEquals(-0.8f, leftDeep, 1e-5f)

        // Right edge -> positive (scrolls newer bars into view), symmetric magnitude
        val rightOuter = ChartCrosshairMath.computeEdgeAutoScrollBars(964f, plotW, zone, maxBarsPerTick = 0.8f)
        val rightDeep = ChartCrosshairMath.computeEdgeAutoScrollBars(1000f, plotW, zone, maxBarsPerTick = 0.8f)
        assertEquals("Symmetric edge speed", -leftOuter, rightOuter, 1e-5f)
        assertEquals(0.8f, rightDeep, 1e-5f)

        // Degenerate inputs -> 0f
        assertEquals(0f, ChartCrosshairMath.computeEdgeAutoScrollBars(Float.NaN, plotW, zone), 1e-6f)
        assertEquals(0f, ChartCrosshairMath.computeEdgeAutoScrollBars(10f, 0f, zone), 1e-6f)
        assertEquals(0f, ChartCrosshairMath.computeEdgeAutoScrollBars(10f, plotW, 0f), 1e-6f)
    }

    // -------------------------------------------------------------------------
    // 5. Regression tests for scrub edge clamping, HUD badge clearance,
    //    aligned item lookup, limit pill prefixes, and negative-zero guards
    // -------------------------------------------------------------------------

    @Test
    fun mapScrubTouchToCandleIndex_clampsInEmptyRightAndLeftEdgeZones() {
        // Default scrollRightOffsetBars=2f puts bar 49 at x=280; x=295 is inside the right edge auto-scroll zone.
        // Tap mapping rejects far empty space, while active scrub/drag clamping smoothly snaps to the latest bar.
        assertNull(
            ChartCrosshairMath.mapTouchToCandleIndex(
                touchX = 295f,
                touchY = 100f,
                plotW = 300f,
                usableH = 400f,
                barWidthPx = 10f,
                scrollRightOffsetBars = 2f,
                candleCount = 50
            )
        )
        assertEquals(
            49,
            ChartCrosshairMath.mapScrubTouchToCandleIndex(
                touchX = 295f,
                touchY = 100f,
                plotW = 300f,
                usableH = 400f,
                barWidthPx = 10f,
                scrollRightOffsetBars = 2f,
                candleCount = 50
            )
        )
        // Far-left empty space (when candle 0 is scrolled inward) clamps cleanly to bar 0
        assertEquals(
            0,
            ChartCrosshairMath.mapScrubTouchToCandleIndex(
                touchX = 5f,
                touchY = 100f,
                plotW = 300f,
                usableH = 400f,
                barWidthPx = 10f,
                scrollRightOffsetBars = 2f,
                candleCount = 10
            )
        )
        // Out-of-bounds drag coordinates clamp into plot cleanly, degenerate inputs return null
        assertEquals(
            49,
            ChartCrosshairMath.mapScrubTouchToCandleIndex(350f, 100f, 300f, 400f, 10f, 2f, 50)
        )
        assertNull(ChartCrosshairMath.mapScrubTouchToCandleIndex(Float.NaN, 100f, 300f, 400f, 10f, 2f, 50))
        assertNull(ChartCrosshairMath.mapScrubTouchToCandleIndex(100f, 100f, 300f, 400f, 10f, 2f, 0))
    }

    @Test
    fun computeFloatingHudPlacement_reservesRightMarginForQuickOrderBadge() {
        val plotW = 1000f
        val hudW = 260f
        val leftMargin = 8f
        val rightBadgeClearance = 44f

        val rightPlaced = ChartCrosshairMath.computeFloatingHudPlacement(
            crosshairX = 200f,
            plotW = plotW,
            hudWidthPx = hudW,
            marginPx = leftMargin,
            rightMarginPx = rightBadgeClearance
        )
        assertEquals(HudHorizontalSide.RIGHT, rightPlaced.side)
        assertEquals(plotW - hudW - rightBadgeClearance, rightPlaced.leftPx, 1e-3f)
        assertTrue(
            "HUD right edge must remain left of the + badge clearance",
            rightPlaced.leftPx + hudW <= plotW - rightBadgeClearance + 1e-3f
        )

        // When placed on LEFT, leftMargin still governs cleanly
        val leftPlaced = ChartCrosshairMath.computeFloatingHudPlacement(
            crosshairX = 800f,
            plotW = plotW,
            hudWidthPx = hudW,
            marginPx = leftMargin,
            rightMarginPx = rightBadgeClearance
        )
        assertEquals(HudHorizontalSide.LEFT, leftPlaced.side)
        assertEquals(leftMargin, leftPlaced.leftPx, 1e-3f)
    }

    @Test
    fun resolveAlignedItemByTime_neverAttributesWrongHistoricalBar() {
        val items = listOf(1000L to "A", 2000L to "B", 3000L to "C")

        // O(1) direct index match
        assertEquals("B", ChartCrosshairMath.resolveAlignedItemByTime(items, 1, 2000L) { it.first }?.second)
        // Binary search match when index shifted
        assertEquals("C", ChartCrosshairMath.resolveAlignedItemByTime(items, 0, 3000L) { it.first }?.second)
        // Newly rolled live WS bar strictly newer than last REST item falls back to latest
        assertEquals("C", ChartCrosshairMath.resolveAlignedItemByTime(items, 3, 4000L) { it.first }?.second)
        // Unaligned historical bar earlier than series start or in a timestamp gap MUST return null (never last/wrong bar)
        assertNull(ChartCrosshairMath.resolveAlignedItemByTime(items, 0, 500L) { it.first })
        assertNull(ChartCrosshairMath.resolveAlignedItemByTime(items, 1, 1500L) { it.first })
    }

    @Test
    fun formatPriceLineAxisPrefix_distinguishesPendingLimitsFromLiquidation() {
        assertEquals("LL", ChartCrosshairMath.formatPriceLineAxisPrefix("LIM_abc123", "LIM L"))
        assertEquals("LS", ChartCrosshairMath.formatPriceLineAxisPrefix("LIM_def456", "LIM S"))
        assertEquals("LI", ChartCrosshairMath.formatPriceLineAxisPrefix("LIQ", "LIQ"))
        assertEquals("EN", ChartCrosshairMath.formatPriceLineAxisPrefix("ENTRY", "ENTRY LONG 3x"))
        assertEquals("SL", ChartCrosshairMath.formatPriceLineAxisPrefix("SL", "SL"))
        assertEquals("TP", ChartCrosshairMath.formatPriceLineAxisPrefix("TP", "TP"))
    }

    @Test
    fun formatting_preventsNegativeZeroAcrossSubPaneAndRangeDeltas() {
        assertEquals("+0.00", ChartCrosshairMath.formatRangePriceDelta(-0.0001, precision = 2))
        assertEquals("0.00%", ChartCrosshairMath.formatSubPaneValue(-0.00001, SubPaneValueFormat.SIGNED_PERCENT))
        assertEquals("0.00%", ChartCrosshairMath.formatSubPaneValue(-0.001, SubPaneValueFormat.PERCENT))
        assertEquals("0.0", ChartCrosshairMath.formatSubPaneValue(-0.01, SubPaneValueFormat.INDEX_0_100))
        assertEquals("0.00x", ChartCrosshairMath.formatSubPaneValue(-0.001, SubPaneValueFormat.MULTIPLIER_X))

        val candles = makeCandles(5)
        val tinyNeg = ChartCrosshairMath.computeRangeMeasure(
            candles = candles,
            startOpenTimeMs = candles[0].openTimeMs,
            startPrice = 100.0,
            endOpenTimeMs = candles[1].openTimeMs,
            endPrice = 99.999
        )!!
        val (l1, _) = ChartCrosshairMath.formatRangeBadgeLines(tinyNeg, precision = 2)
        assertEquals("+0.00 (+0.00%)", l1)
    }
}
