package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.network.ConflatedChartTick
import com.siam.perpradartradingstudio.ui.chart.CandleWindowMerger
import com.siam.perpradartradingstudio.ui.chart.ChartCrosshairMath
import com.siam.perpradartradingstudio.ui.chart.ChartTimeframe
import com.siam.perpradartradingstudio.ui.chart.OhlcvCandle
import com.siam.perpradartradingstudio.ui.chart.formatCandleCountdown
import com.siam.perpradartradingstudio.ui.chart.formatPriceShort
import com.siam.perpradartradingstudio.ui.chart.mergeChartCandlesWithLiveTick
import com.siam.perpradartradingstudio.ui.chart.parseColorHexToArgb
import com.siam.perpradartradingstudio.ui.chart.sanitizeColorHex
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
}
