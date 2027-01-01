package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.network.ConflatedChartTick
import com.siam.perpradartradingstudio.ui.chart.AxisPillPriority
import com.siam.perpradartradingstudio.ui.chart.AxisPillRequest
import com.siam.perpradartradingstudio.ui.chart.CandleWindowMerger
import com.siam.perpradartradingstudio.ui.chart.ChartCrosshairMath
import com.siam.perpradartradingstudio.ui.chart.ChartTimeframe
import com.siam.perpradartradingstudio.ui.chart.OhlcvCandle
import com.siam.perpradartradingstudio.ui.chart.formatCandleCountdown
import com.siam.perpradartradingstudio.ui.chart.formatPriceShort
import com.siam.perpradartradingstudio.ui.chart.mergeChartCandlesWithLiveTick
import com.siam.perpradartradingstudio.ui.chart.parseColorHexToArgb
import com.siam.perpradartradingstudio.ui.chart.sanitizeColorHex
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartCanvasMathTest {

    private fun bar(idx: Int, open: Double = 100.0, high: Double = 105.0, low: Double = 95.0, close: Double = 102.0, isClosed: Boolean = true): OhlcvCandle {
        val openMs = 1_700_000_000_000L + idx * 300_000L
        return OhlcvCandle(
            openTimeMs = openMs,
            closeTimeMs = openMs + 299_999L,
            open = open,
            high = high,
            low = low,
            close = close,
            volume = 1_000.0,
            isClosed = isClosed,
            takerBuyBaseVolume = 600.0
        )
    }

    @Test
    fun resolveCandleIndex_andOwningOpenTime_useBinarySearch() {
        val candles = (0 until 10).map { bar(it) }
        assertEquals(0, ChartCrosshairMath.resolveCandleIndex(candles, candles[0].openTimeMs))
        assertEquals(7, ChartCrosshairMath.resolveCandleIndex(candles, candles[7].openTimeMs))
        assertNull(ChartCrosshairMath.resolveCandleIndex(candles, candles[3].openTimeMs + 1234L))
        assertNull(ChartCrosshairMath.resolveCandleIndex(emptyList(), candles[0].openTimeMs))

        // Mid-bar execution timestamp resolves stably to bar 4's openTimeMs
        val midExec = candles[4].openTimeMs + 42_000L
        assertEquals(candles[4].openTimeMs, ChartCrosshairMath.findOwningCandleOpenTimeMs(candles, midExec))
    }

    @Test
    fun mapTouchToCandleIndex_excludesAxesAndFarEmptySpace() {
        val idx = ChartCrosshairMath.mapTouchToCandleIndex(
            touchX = 280f,
            touchY = 100f,
            plotW = 300f,
            usableH = 400f,
            barWidthPx = 10f,
            scrollRightOffsetBars = 2f,
            candleCount = 50
        )
        assertEquals(49, idx)
        // Right price axis
        assertNull(ChartCrosshairMath.mapTouchToCandleIndex(305f, 100f, 300f, 400f, 10f, 2f, 50))
        // Bottom time axis
        assertNull(ChartCrosshairMath.mapTouchToCandleIndex(200f, 410f, 300f, 400f, 10f, 2f, 50))
        // Far right empty padding
        assertNull(ChartCrosshairMath.mapTouchToCandleIndex(299f, 100f, 300f, 400f, 10f, 2f, 50))
    }

    @Test
    fun resolveCrosshairPrice_supportsFreeMagnetAndSubPaneSnap() {
        val c = bar(0, open = 100.0, high = 110.0, low = 90.0, close = 104.0)
        // Outside main pane -> snaps to close
        assertEquals(104.0, ChartCrosshairMath.resolveCrosshairPrice(250f, 0f, 200f, 80.0, 120.0, c, magnetEnabled = false)!!, 1e-6)
        // Inside main pane, free mode -> exact Y linear map (y=100 is mid of 80..120 = 100)
        assertEquals(100.0, ChartCrosshairMath.resolveCrosshairPrice(100f, 0f, 200f, 80.0, 120.0, c, magnetEnabled = false)!!, 1e-6)
        // Inside main pane, magnet near high (y=50 -> 110)
        assertEquals(110.0, ChartCrosshairMath.resolveCrosshairPrice(55f, 0f, 200f, 80.0, 120.0, c, magnetEnabled = true)!!, 1e-6)
    }

    @Test
    fun hitTestDraggablePriceLine_enforcesThresholdSkipsNonDraggableAndPicksClosest() {
        val lines = listOf(
            Triple("ENTRY", 100.0, false),
            Triple("SL", 96.0, true),
            Triple("TP", 110.0, true),
            Triple("LIQ", 85.0, false)
        )
        // mainTop=0, mainH=200, minP=80, maxP=120 => 5px per price unit
        // ENTRY (y=100) is NOT draggable -> returns null
        assertNull(ChartCrosshairMath.hitTestDraggablePriceLine(100f, 0f, 200f, 80.0, 120.0, lines, 16f))
        // SL (price=96 -> y=120), tap at y=132 (12px <= 16px) -> hits "SL"
        assertEquals("SL", ChartCrosshairMath.hitTestDraggablePriceLine(132f, 0f, 200f, 80.0, 120.0, lines, 16f))
        // Tap far away from SL/TP (y=150) -> null
        assertNull(ChartCrosshairMath.hitTestDraggablePriceLine(150f, 0f, 200f, 80.0, 120.0, lines, 16f))

        // Exact yForPrice <-> priceForY round-trip
        val y = ChartCrosshairMath.yForPrice(107.25, 20f, 300f, 90.0, 120.0)
        assertEquals(107.25, ChartCrosshairMath.priceForY(y, 20f, 300f, 90.0, 120.0), 1e-4)
    }

    @Test
    fun computeRangeVisibleBounds_cullsOffscreenEndpoints() {
        val candles = (0 until 10).map { bar(it) }
        // All bars off-screen to the left (x < 0)
        assertNull(
            ChartCrosshairMath.computeRangeVisibleBounds(
                candles = candles,
                startTimestampMs = candles[0].openTimeMs,
                endTimestampMs = candles[2].openTimeMs,
                plotW = 300f,
                xForIndex = { i -> -200f + i * 10f }
            )
        )
        // Partially visible -> clamped to [0, plotW]
        val clamped = ChartCrosshairMath.computeRangeVisibleBounds(
            candles = candles,
            startTimestampMs = candles[0].openTimeMs,
            endTimestampMs = candles[5].openTimeMs,
            plotW = 300f,
            xForIndex = { i -> -20f + i * 20f }
        )
        assertEquals(0f to 80f, clamped)
    }

    @Test
    fun colorHexHelpers_andCountdown_andMerger() {
        assertEquals("#00E6FF", sanitizeColorHex("#00e6ff", "#FFFFFF"))
        assertEquals("#FFFFFF", sanitizeColorHex("bad", "#FFFFFF"))
        assertEquals(0xFF00E6FFL, parseColorHexToArgb("#00e6ff", 0xFFFFFFFFL))
        assertEquals(0x80FF5252L, parseColorHexToArgb("#80ff5252", 0xFFFFFFFFL))
        assertEquals(0xFFFFFFFFL, parseColorHexToArgb("nope", 0xFFFFFFFFL))

        assertEquals("04:05", formatCandleCountdown(245_000L))
        assertEquals("1:02:03", formatCandleCountdown(3_723_000L))

        val b0 = bar(0, isClosed = true)
        val b0FormingDowngrade = bar(0, close = 999.0, isClosed = false)
        val b2 = bar(2, isClosed = false) // missing bar 1 -> gap
        val merged = CandleWindowMerger.merge(listOf(b0), listOf(b0FormingDowngrade, b2), ChartTimeframe.M5)
        assertEquals(1, merged.closedCandles.size)
        assertEquals(102.0, merged.closedCandles.first().close, 1e-6) // never downgraded
        assertEquals(1, merged.gaps.size)
        assertEquals(1, merged.gaps.first().missingBars)
        assertTrue(merged.formingCandle?.openTimeMs == b2.openTimeMs)
    }

    @Test
    fun formatPriceShort_supportsUpToSixDecimalsForPricesAtOrAboveOne() {
        assertEquals("5.01405", formatPriceShort(5.01405, 5))
        assertEquals("1.234567", formatPriceShort(1.234567, 6))
        assertEquals("1.234568", formatPriceShort(1.2345678, 8))
        assertEquals("51163.2", formatPriceShort(51163.2, 1))
        assertEquals("100.0", formatPriceShort(100.0, 0))
        assertEquals("0.12345", formatPriceShort(0.12345, 5))
        assertEquals("0.001234", formatPriceShort(0.001234, 4))
        assertEquals("0.0039422", formatPriceShort(0.0039422, 7))
        assertEquals("0.00001234", formatPriceShort(0.00001234, 8))
        assertEquals("0.00001235", formatPriceShort(0.000012345, 12))
        assertEquals("--", formatPriceShort(Double.NaN, 5))
        assertEquals("--", formatPriceShort(Double.POSITIVE_INFINITY, 5))
    }

    @Test
    fun mergeChartCandlesWithLiveTick_preventsStaleTickRegressionAndHandlesRollover() {
        fun kline(idx: Int, close: Double, trades: Long, volume: Double): KlineCandle {
            val openMs = 1_700_000_000_000L + idx * 300_000L
            return KlineCandle(
                openTime = openMs,
                open = 5.0,
                high = maxOf(5.0, close),
                low = minOf(5.0, close),
                close = close,
                volume = volume,
                closeTime = openMs + 299_999L,
                quoteVolume = volume * close,
                trades = trades,
                takerBuyBaseVolume = volume * 0.5,
                takerBuyQuoteVolume = volume * close * 0.5
            )
        }

        val base = listOf(kline(0, 5.00, 100L, 1000.0), kline(1, 5.01405, 50L, 500.0))

        // Fresher live tick on same bar replaces trailing bar
        val fresherTick = ConflatedChartTick(
            symbol = "MAGMAUSDT",
            candle = kline(1, 5.02111, 65L, 650.0),
            isClosed = false,
            livePrice = 5.02111,
            emittedAtMs = 1_700_000_400_000L,
            droppedIntermediateTicks = 0,
            timeframe = "5m"
        )
        val withFresher = mergeChartCandlesWithLiveTick(base, fresherTick)
        assertEquals(2, withFresher.size)
        assertEquals(5.02111, withFresher.last().close, 1e-6)
        assertFalse(withFresher.last().isClosed)

        // Stale live tick (fewer trades/volume than REST base) must NOT revert fresher base candle
        val staleTick = ConflatedChartTick(
            symbol = "MAGMAUSDT",
            candle = kline(1, 5.00500, 20L, 200.0),
            isClosed = false,
            livePrice = 5.00500,
            emittedAtMs = 1_700_000_350_000L,
            droppedIntermediateTicks = 0,
            timeframe = "5m"
        )
        val withStale = mergeChartCandlesWithLiveTick(base, staleTick)
        assertEquals(2, withStale.size)
        assertEquals(5.01405, withStale.last().close, 1e-6)

        // Older openTime live tick is ignored
        val olderBarTick = fresherTick.copy(candle = kline(0, 4.99, 200L, 2000.0))
        val withOlderBar = mergeChartCandlesWithLiveTick(base, olderBarTick)
        assertEquals(2, withOlderBar.size)
        assertEquals(5.01405, withOlderBar.last().close, 1e-6)

        // Newer openTime live tick (bar rollover) marks previous bar closed and appends new bar
        val nextBarTick = fresherTick.copy(candle = kline(2, 5.03000, 3L, 25.0), isClosed = false)
        val withRollover = mergeChartCandlesWithLiveTick(base, nextBarTick)
        assertEquals(3, withRollover.size)
        assertTrue(withRollover[1].isClosed)
        assertFalse(withRollover[2].isClosed)
        assertEquals(5.03000, withRollover[2].close, 1e-6)

        // Same trades/volume with isClosed=true marks trailing bar closed
        val closedSameBarTick = fresherTick.copy(candle = kline(1, 5.01405, 50L, 500.0), isClosed = true)
        val withClosed = mergeChartCandlesWithLiveTick(base, closedSameBarTick)
        assertTrue(withClosed.last().isClosed)

        // Empty base stays empty
        assertTrue(mergeChartCandlesWithLiveTick(emptyList(), fresherTick).isEmpty())
    }

    private fun assertNiceStep(ticks: List<Double>, minVal: Double, maxVal: Double) {
        assertTrue("Expected at least 2 ticks for [$minVal, $maxVal], got $ticks", ticks.size >= 2)
        val step = ticks[1] - ticks[0]
        assertTrue("Step must be positive, got $step", step > 0.0)
        // Verify constant uniform spacing and in-bounds values
        for (i in ticks.indices) {
            val v = ticks[i]
            assertTrue("Tick $v out of [$minVal, $maxVal]", v >= minVal - step * 1e-6 && v <= maxVal + step * 1e-6)
            if (i > 0) {
                assertEquals("Non-uniform tick spacing at index $i: $ticks", step, ticks[i] - ticks[i - 1], step * 1e-6)
            }
        }
        // Verify step mantissa is in {1, 2, 2.5, 5}
        val exp = floor(log10(step)).toInt()
        val mantissa = step / 10.0.pow(exp)
        val allowed = listOf(1.0, 2.0, 2.5, 5.0)
        assertTrue(
            "Step $step has non-nice mantissa $mantissa (ticks=$ticks)",
            allowed.any { abs(mantissa - it) < 1e-6 }
        )
    }

    @Test
    fun computeNiceTicks_producesCleanRoundStepsAcrossSmallMidAndBtcScales() {
        // 1. Small-price token (0.0004 – 0.0009)
        val small = ChartCrosshairMath.computeNiceTicks(0.0004, 0.0009, targetCount = 5)
        assertNiceStep(small, 0.0004, 0.0009)
        assertEquals(listOf(0.0004, 0.0005, 0.0006, 0.0007, 0.0008, 0.0009), small)

        // 2. Mid-price token (0.07 – 0.12)
        val mid = ChartCrosshairMath.computeNiceTicks(0.07, 0.12, targetCount = 5)
        assertNiceStep(mid, 0.07, 0.12)
        assertEquals(listOf(0.07, 0.08, 0.09, 0.10, 0.11, 0.12), mid)

        // 2b. Non-round padded mid-price range (like real chart auto-scale 0.09535 – 0.12002)
        val paddedMid = ChartCrosshairMath.computeNiceTicks(0.09535, 0.12002, targetCount = 6)
        assertNiceStep(paddedMid, 0.09535, 0.12002)
        assertEquals(listOf(0.100, 0.105, 0.110, 0.115, 0.120), paddedMid)

        // 3. BTC-scale prices (60000 – 65000)
        val btc = ChartCrosshairMath.computeNiceTicks(60000.0, 65000.0, targetCount = 5)
        assertNiceStep(btc, 60000.0, 65000.0)
        assertEquals(listOf(60000.0, 61000.0, 62000.0, 63000.0, 64000.0, 65000.0), btc)

        // 4. Signed funding / basis range crossing zero (-0.04 – 0.06)
        val funding = ChartCrosshairMath.computeNiceTicks(-0.04, 0.06, targetCount = 4)
        assertNiceStep(funding, -0.04, 0.06)
        assertTrue("Expected 0.0 tick in signed range: $funding", funding.contains(0.0))

        // 5. Sub-pane SMPE range (0.80 – 2.86)
        val smpe = ChartCrosshairMath.computeNiceTicks(0.80, 2.86, targetCount = 4)
        assertNiceStep(smpe, 0.80, 2.86)
        assertEquals(listOf(1.0, 1.5, 2.0, 2.5), smpe)

        // 6. Sub-pane Raw Intensity range (0.0 – 4.4)
        val rit = ChartCrosshairMath.computeNiceTicks(0.0, 4.4, targetCount = 5)
        assertNiceStep(rit, 0.0, 4.4)
        assertEquals(listOf(0.0, 1.0, 2.0, 3.0, 4.0), rit)
    }

    @Test
    fun computeNiceTicks_handlesFlatAndDegenerateRangesSafely() {
        // Flat ranges return single tick at exact value
        assertEquals(listOf(100.0), ChartCrosshairMath.computeNiceTicks(100.0, 100.0, targetCount = 5))
        assertEquals(listOf(0.0), ChartCrosshairMath.computeNiceTicks(0.0, 0.0, targetCount = 5))
        assertEquals(listOf(0.0), ChartCrosshairMath.computeNiceTicks(-0.0, 0.0, targetCount = 5))

        // Inverted range returns empty
        assertTrue(ChartCrosshairMath.computeNiceTicks(10.0, 5.0, targetCount = 5).isEmpty())

        // Non-finite bounds return empty
        assertTrue(ChartCrosshairMath.computeNiceTicks(Double.NaN, 10.0, targetCount = 5).isEmpty())
        assertTrue(ChartCrosshairMath.computeNiceTicks(0.0, Double.POSITIVE_INFINITY, targetCount = 5).isEmpty())
        assertTrue(ChartCrosshairMath.computeNiceTicks(Double.NEGATIVE_INFINITY, 10.0, targetCount = 5).isEmpty())

        // Zero / negative targetCount returns empty; targetCount=1 returns midpoint
        assertTrue(ChartCrosshairMath.computeNiceTicks(0.0, 10.0, targetCount = 0).isEmpty())
        assertTrue(ChartCrosshairMath.computeNiceTicks(0.0, 10.0, targetCount = -3).isEmpty())
        assertEquals(listOf(5.0), ChartCrosshairMath.computeNiceTicks(0.0, 10.0, targetCount = 1))
    }

    @Test
    fun clampAxisItemTop_andLivePricePillHeight_neverExceedPaneBounds() {
        val paneTop = 400f
        val paneH = 120f
        val paneBottom = paneTop + paneH

        // Bottom label that previously clipped past paneBottom (e.g. -2.3%, 0.83x)
        val labelH = 26f
        val clampedBottom = ChartCrosshairMath.clampAxisItemTop(paneBottom - 10f, paneTop, paneH, labelH, marginPx = 2f)
        assertTrue(clampedBottom >= paneTop + 2f)
        assertTrue(clampedBottom + labelH <= paneBottom - 2f)
        assertEquals(paneBottom - labelH - 2f, clampedBottom, 1e-4f)

        // Top label pushed above paneTop
        val clampedTop = ChartCrosshairMath.clampAxisItemTop(paneTop - 30f, paneTop, paneH, labelH, marginPx = 2f)
        assertEquals(paneTop + 2f, clampedTop, 1e-4f)

        // Tight pane where paneH >= itemH but paneH < itemH + 2 * marginPx still stays strictly inside [paneTop, paneBottom]
        val tightPaneH = 28f
        val tightTop = ChartCrosshairMath.clampAxisItemTop(paneTop + 100f, paneTop, tightPaneH, labelH, marginPx = 2f)
        assertTrue(tightTop >= paneTop)
        assertTrue(tightTop + labelH <= paneTop + tightPaneH)

        // Exact fit (paneH == itemH)
        val exactTop = ChartCrosshairMath.clampAxisItemTop(paneTop + 50f, paneTop, labelH, labelH, marginPx = 2f)
        assertEquals(paneTop, exactTop, 1e-4f)
        assertEquals(paneTop + labelH, exactTop + labelH, 1e-4f)

        // Live last-price + countdown pill height formula & clamping at bottom of Pane 1
        val singleLineH = ChartCrosshairMath.computeLivePricePillHeight(priceHeightPx = 16f, countdownHeightPx = null)
        assertEquals(22f, singleLineH, 1e-4f)
        val twoLineH = ChartCrosshairMath.computeLivePricePillHeight(priceHeightPx = 16f, countdownHeightPx = 14f)
        assertEquals(38f, twoLineH, 1e-4f) // 16 + 14 + 2 + 6

        val liveTopAtBottom = ChartCrosshairMath.clampAxisItemTop(
            desiredTop = (paneBottom - 4f) - twoLineH / 2f,
            paneTop = paneTop,
            paneHeight = paneH,
            itemHeight = twoLineH,
            marginPx = 0f
        )
        assertTrue(liveTopAtBottom >= paneTop)
        assertTrue(liveTopAtBottom + twoLineH <= paneBottom)
        assertEquals(paneBottom - twoLineH, liveTopAtBottom, 1e-4f)

        // NaN desiredTop falls back safely to paneTop
        assertEquals(paneTop, ChartCrosshairMath.clampAxisItemTop(Float.NaN, paneTop, paneH, labelH), 1e-4f)
    }

    @Test
    fun resolveAxisPillLayout_keepsHighPriorityPillsUnobstructedAndWithinPaneBounds() {
        val paneTop = 0f
        val paneH = 400f
        val minGap = 2f

        // Heavy pile-up right at y = 200: Crosshair, Live Price (+countdown), Entry, SL, VWAP, and 6 RAVV bands
        val requests = listOf(
            AxisPillRequest("RAVV_U3", desiredCenterY = 198f, height = 18f, priority = AxisPillPriority.RAVV_BAND, suppressible = true),
            AxisPillRequest("RAVV_U2", desiredCenterY = 199f, height = 18f, priority = AxisPillPriority.RAVV_BAND, suppressible = true),
            AxisPillRequest("RAVV_U1", desiredCenterY = 200f, height = 18f, priority = AxisPillPriority.RAVV_BAND, suppressible = true),
            AxisPillRequest("RAVV_VWAP", desiredCenterY = 200f, height = 18f, priority = AxisPillPriority.RAVV_VWAP, suppressible = true),
            AxisPillRequest("RAVV_L1", desiredCenterY = 201f, height = 18f, priority = AxisPillPriority.RAVV_BAND, suppressible = true),
            AxisPillRequest("RAVV_L2", desiredCenterY = 202f, height = 18f, priority = AxisPillPriority.RAVV_BAND, suppressible = true),
            AxisPillRequest("RAVV_L3", desiredCenterY = 203f, height = 18f, priority = AxisPillPriority.RAVV_BAND, suppressible = true),
            AxisPillRequest("LINE_ENTRY", desiredCenterY = 200f, height = 18f, priority = AxisPillPriority.PRICE_LINE, suppressible = false),
            AxisPillRequest("LINE_SL", desiredCenterY = 204f, height = 18f, priority = AxisPillPriority.PRICE_LINE, suppressible = false),
            AxisPillRequest("LIVE_PRICE", desiredCenterY = 200f, height = 38f, priority = AxisPillPriority.LIVE_PRICE, suppressible = false),
            AxisPillRequest("CROSSHAIR", desiredCenterY = 200f, height = 20f, priority = AxisPillPriority.CROSSHAIR, suppressible = false, maxNudgePx = 0f)
        )

        val placed = ChartCrosshairMath.resolveAxisPillLayout(requests, paneTop, paneH, minGapPx = minGap)
        val byId = placed.associateBy { it.id }

        // 1. High-priority pills MUST all be present
        val crosshair = byId["CROSSHAIR"]!!
        val live = byId["LIVE_PRICE"]!!
        assertTrue("ENTRY must remain visible", byId.containsKey("LINE_ENTRY"))
        assertTrue("SL must remain visible", byId.containsKey("LINE_SL"))

        // 2. Crosshair keeps its exact desired position (200 - 20/2 = 190) and is drawn last (highest priority)
        assertEquals(190f, crosshair.top, 1e-4f)
        assertEquals("CROSSHAIR", placed.last().id)

        // 3. Zero overlaps between ANY placed pills, and EVERY pill strictly inside [paneTop, paneTop + paneH]
        for (i in placed.indices) {
            val a = placed[i]
            assertTrue("Pill ${a.id} top ${a.top} < $paneTop", a.top >= paneTop - 1e-4f)
            assertTrue("Pill ${a.id} bottom ${a.bottom} > ${paneTop + paneH}", a.bottom <= paneTop + paneH + 1e-4f)
            for (j in (i + 1) until placed.size) {
                val b = placed[j]
                val separated = (a.bottom + minGap <= b.top + 0.05f) || (b.bottom + minGap <= a.top + 0.05f)
                assertTrue("Pills ${a.id} [${a.top}, ${a.bottom}] and ${b.id} [${b.top}, ${b.bottom}] overlap!", separated)
            }
        }

        // 4. Live price is completely unobstructed by Crosshair or lower-priority pills
        val liveClearOfCrosshair = (live.bottom + minGap <= crosshair.top + 0.05f) || (crosshair.bottom + minGap <= live.top + 0.05f)
        assertTrue("Live price pill must not collide with Crosshair pill", liveClearOfCrosshair)

        // 5. Lower-priority RAVV bands that exceed maxNudgePx are suppressed instead of drifting wildly
        val suppressedBands = requests.count { it.id.startsWith("RAVV_") && !byId.containsKey(it.id) }
        assertTrue("Expected crowded RAVV bands to be suppressed when tightly piled up", suppressedBands > 0)

        // 6. When Live Price is near the very bottom edge (y = 398), it clamps inside [0, 400] and RAVV pill above it nudges cleanly
        val edgePlaced = ChartCrosshairMath.resolveAxisPillLayout(
            requests = listOf(
                AxisPillRequest("LIVE_PRICE", desiredCenterY = 398f, height = 38f, priority = AxisPillPriority.LIVE_PRICE, suppressible = false),
                AxisPillRequest("RAVV_L1", desiredCenterY = 390f, height = 18f, priority = AxisPillPriority.RAVV_BAND, suppressible = true)
            ),
            paneTop = 0f,
            paneHeight = 400f,
            minGapPx = 2f
        )
        val edgeLive = edgePlaced.first { it.id == "LIVE_PRICE" }
        val edgeL1 = edgePlaced.first { it.id == "RAVV_L1" }
        assertEquals(362f, edgeLive.top, 1e-4f)
        assertEquals(400f, edgeLive.bottom, 1e-4f)
        assertTrue(edgeL1.bottom + 2f <= edgeLive.top + 0.05f)
        assertTrue(edgeL1.top >= 0f)

        // 7. Occlusion helper cleanly detects overlapping vs separated vertical intervals
        assertTrue(ChartCrosshairMath.overlapsVerticalRange(100f, 118f, 110f, 130f, padPx = 1f))
        assertTrue(ChartCrosshairMath.overlapsVerticalRange(100f, 110f, 110.5f, 130f, padPx = 1f))
        assertFalse(ChartCrosshairMath.overlapsVerticalRange(100f, 110f, 112f, 130f, padPx = 1f))

        // 8. Metric axis formatter adapts decimals cleanly across Funding %, SMPE, and Crowding
        assertEquals("1.50x", ChartCrosshairMath.formatMetricAxisValue(1.5, 0.5, "x"))
        assertEquals("-0.025%", ChartCrosshairMath.formatMetricAxisValue(-0.025, 0.025, "%"))
        assertEquals("0.000%", ChartCrosshairMath.formatMetricAxisValue(-0.0, 0.025, "%"))
        assertEquals("50", ChartCrosshairMath.formatMetricAxisValue(50.0, 50.0, ""))
        assertEquals("--", ChartCrosshairMath.formatMetricAxisValue(Double.NaN, 1.0, "x"))
    }

    @Test
    fun resolveAxisPillLayout_preservesPriceMonotonicityAndFloatAdjacency() {
        // Reproduces tight RAVV bands + Live Price where U2 previously jumped above U3
        // and L2 previously jumped below Live Price.
        val reqs = listOf(
            AxisPillRequest("RAVV_U3", desiredCenterY = 170f, height = 24f, priority = AxisPillPriority.RAVV_BAND, suppressible = true, maxNudgePx = 24f * 0.85f),
            AxisPillRequest("RAVV_U2", desiredCenterY = 180f, height = 24f, priority = AxisPillPriority.RAVV_BAND, suppressible = true, maxNudgePx = 24f * 0.85f),
            AxisPillRequest("RAVV_U1", desiredCenterY = 190f, height = 24f, priority = AxisPillPriority.RAVV_BAND, suppressible = true, maxNudgePx = 24f * 0.85f),
            AxisPillRequest("RAVV_VWAP", desiredCenterY = 200f, height = 24f, priority = AxisPillPriority.RAVV_VWAP, suppressible = true, maxNudgePx = 24f * 1.1f),
            AxisPillRequest("RAVV_L1", desiredCenterY = 210f, height = 24f, priority = AxisPillPriority.RAVV_BAND, suppressible = true, maxNudgePx = 24f * 0.85f),
            AxisPillRequest("RAVV_L2", desiredCenterY = 220f, height = 24f, priority = AxisPillPriority.RAVV_BAND, suppressible = true, maxNudgePx = 24f * 0.85f),
            AxisPillRequest("LIVE_PRICE", desiredCenterY = 222f, height = 42f, priority = AxisPillPriority.LIVE_PRICE, suppressible = false, maxNudgePx = 84f),
            AxisPillRequest("RAVV_L3", desiredCenterY = 230f, height = 24f, priority = AxisPillPriority.RAVV_BAND, suppressible = true, maxNudgePx = 24f * 0.85f)
        )
        val desiredById = reqs.associate { it.id to it.desiredCenterY }
        val placed = ChartCrosshairMath.resolveAxisPillLayout(reqs, paneTop = 0f, paneHeight = 400f, minGapPx = 2f)

        // Strictly monotonic: for every placed pair (a, b) with desiredY(a) < desiredY(b), a must sit strictly above b
        for (i in placed.indices) {
            for (j in placed.indices) {
                if (i == j) continue
                val a = placed[i]
                val b = placed[j]
                if (desiredById[a.id]!! < desiredById[b.id]!! - 1e-3f) {
                    assertTrue(
                        "Price-axis inversion! ${a.id} (desiredY=${desiredById[a.id]}) placed at top=${a.top} below ${b.id} (desiredY=${desiredById[b.id]}) top=${b.top}",
                        a.bottom + 2f <= b.top + 0.05f
                    )
                }
            }
        }
        assertTrue("LIVE_PRICE must always remain placed", placed.any { it.id == "LIVE_PRICE" })

        // Dragging SL line across Live Price & RAVV pills keeps Live Price unobstructed and SL visible without overlap
        val dragReqs = listOf(
            AxisPillRequest("LIVE_PRICE", desiredCenterY = 200f, height = 40f, priority = AxisPillPriority.LIVE_PRICE, suppressible = false),
            AxisPillRequest("LINE_SL", desiredCenterY = 204f, height = 20f, priority = AxisPillPriority.PRICE_LINE_DRAGGING, suppressible = false),
            AxisPillRequest("RAVV_L1", desiredCenterY = 206f, height = 20f, priority = AxisPillPriority.RAVV_BAND, suppressible = true, maxNudgePx = 17f)
        )
        val dragPlaced = ChartCrosshairMath.resolveAxisPillLayout(dragReqs, paneTop = 0f, paneHeight = 400f, minGapPx = 2f)
        val dragLive = dragPlaced.first { it.id == "LIVE_PRICE" }
        val dragSl = dragPlaced.first { it.id == "LINE_SL" }
        assertEquals(180f, dragLive.top, 1e-4f)
        assertTrue("Dragged SL (desired 204 > Live 200) must sit strictly below Live Price", dragSl.top >= dragLive.bottom + 2f - 0.05f)

        // Float32 1-ULP exact-adjacency test (fractional DPR gap & height)
        val floatReqs = listOf(
            AxisPillRequest("LIVE_PRICE", desiredCenterY = 110.25f, height = 20.3f, priority = AxisPillPriority.LIVE_PRICE, suppressible = false),
            AxisPillRequest("RAVV_U1", desiredCenterY = 98.0f, height = 20.3f, priority = AxisPillPriority.RAVV_BAND, suppressible = true, maxNudgePx = 25f)
        )
        val floatPlaced = ChartCrosshairMath.resolveAxisPillLayout(floatReqs, paneTop = 0f, paneHeight = 400f, minGapPx = 2.6666667f)
        val floatLive = floatPlaced.first { it.id == "LIVE_PRICE" }
        val floatU1 = floatPlaced.firstOrNull { it.id == "RAVV_U1" }
        assertTrue("RAVV_U1 must be accepted in exact adjacent slot above LIVE_PRICE despite Float32 rounding", floatU1 != null)
        assertEquals(floatLive.top - 2.6666667f - 20.3f, floatU1!!.top, 0.01f)
    }

    @Test
    fun computeNiceTicks_andDecimalsForStep_handleExtremeAndSymmetricRanges() {
        // Tiny sub-1e-12 range must not falsely collapse to flat
        val tiny = ChartCrosshairMath.computeNiceTicks(1e-13, 2e-13, targetCount = 5)
        assertNiceStep(tiny, 1e-13, 2e-13)

        // Overflowing finite range (-1e308..1e308) safely returns empty instead of Int overflow
        assertTrue(ChartCrosshairMath.computeNiceTicks(-1e308, 1e308, targetCount = 5).isEmpty())

        // Symmetric OI/Flow bounds always include 0.0 and remain symmetric with strong coverage
        for (bound in listOf(108.3, 40.25, 3.8, 0.575)) {
            val sym = ChartCrosshairMath.computeNiceTicks(-bound, bound, targetCount = 3)
            assertNiceStep(sym, -bound, bound)
            assertTrue("Symmetric range ±$bound must contain 0.0: $sym", sym.contains(0.0))
            assertEquals("Symmetric extremes for ±$bound: $sym", -sym.first(), sym.last(), 1e-9)
        }
        // Coverage tie-breaker selects [-2.5, 0.0, 2.5] over [-2.0, 0.0, 2.0] for ±3.8
        assertEquals(listOf(-2.5, 0.0, 2.5), ChartCrosshairMath.computeNiceTicks(-3.8, 3.8, targetCount = 3))

        // decimalsForStep handles IEEE-754 Double subtraction noise cleanly (e.g. tight BTC zoom)
        val noisyStep = 64000.10 - 64000.05 // 0.049999999995634425
        assertEquals(2, ChartCrosshairMath.decimalsForStep(noisyStep))
        assertEquals(3, ChartCrosshairMath.decimalsForStep(64000.025 - 64000.000))
        assertEquals(1, ChartCrosshairMath.decimalsForStep(0.5))
        assertEquals(0, ChartCrosshairMath.decimalsForStep(1000.0))

        // formatMetricAxisValue avoids duplicate ticks on ultra-tight 'x' ranges and avoids Int overflow
        assertEquals("1.0025x", ChartCrosshairMath.formatMetricAxisValue(1.0025, 0.0025, "x"))
        assertEquals("1000000000000", ChartCrosshairMath.formatMetricAxisValue(1e12, 1.0, ""))
    }
}
