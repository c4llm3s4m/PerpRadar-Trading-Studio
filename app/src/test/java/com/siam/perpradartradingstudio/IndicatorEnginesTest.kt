package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.engine.RavvEngine
import com.siam.perpradartradingstudio.data.engine.RawIntensityEngine
import com.siam.perpradartradingstudio.data.engine.TsiEngine
import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.OpenInterestHistResponse
import com.siam.perpradartradingstudio.data.model.ValtMoveMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorEnginesTest {

    private fun makeTrendingCandles(count: Int): List<KlineCandle> {
        var price = 100.0
        return (0 until count).map { i ->
            val openTime = 1_700_000_000_000L + i * 300_000L
            val open = price
            val move = if (i < 15) 0.1 else 2.5
            val close = open + move
            val high = close + 0.8
            val low = open - 0.3
            price = close
            KlineCandle(
                openTime = openTime,
                open = open,
                high = high,
                low = low,
                close = close,
                volume = 1000.0 + i * 20.0,
                closeTime = openTime + 299_999L,
                quoteVolume = (1000.0 + i * 20.0) * close,
                trades = 100,
                takerBuyBaseVolume = 700.0,
                takerBuyQuoteVolume = 700.0 * close
            )
        }
    }

    @Test
    fun ravv_anchorsVwapAndBuildsSymmetricFibZonesDuringTrend() {
        val candles = makeTrendingCandles(60)
        val points = RavvEngine.evaluate(candles, IndicatorSettings(ravvAdxLen = 14, ravvAdxThreshold = 25.0))
        assertEquals(60, points.size)
        // Before DMI warmup completes, ADX is null
        assertNull(points.first().adx)
        // Once strong directional trend runs, RAVV must activate with symmetric Fib bands
        val active = points.last()
        assertTrue("Expected trendActive on strong uptrend", active.trendActive)
        assertNotNull(active.adxVwap)
        assertNotNull(active.dev)
        val vwap = active.adxVwap!!
        val dev = active.dev!!
        assertEquals(vwap + dev * 1.0, active.upper1!!, 1e-6)
        assertEquals(vwap - dev * 1.0, active.lower1!!, 1e-6)
        assertEquals(vwap + dev * 1.618, active.upper2!!, 1e-6)
        assertEquals(vwap - dev * 1.618, active.lower2!!, 1e-6)
        assertEquals(vwap + dev * 2.618, active.upper3!!, 1e-6)
        assertEquals(vwap - dev * 2.618, active.lower3!!, 1e-6)
    }

    @Test
    fun rawIntensity_computesYardstickSpikeAndDrop() {
        val baseCandles = (0 until 25).map { i ->
            val t = 1_700_000_000_000L + i * 300_000L
            val high = if (i == 24) 105.0 else 101.0
            val low = if (i == 24) 99.0 else 99.0
            KlineCandle(t, 100.0, high, low, 100.0, 500.0, t + 299_999L, 50_000.0, 50, 250.0, 25_000.0)
        }
        val pts = RawIntensityEngine.evaluate(
            baseCandles,
            IndicatorSettings(rawVolSource = ValtMoveMode.FULL_CANDLE, rawValtPeriod = 20, rawMinFloorPct = 1.5, rawHighTargetPct = 2.0)
        )
        assertEquals(25, pts.size)
        // Bar 0 has 2% range ((101-99)/100*100)
        assertEquals(2.0, pts[0].rawMovePct, 1e-6)
        assertNull(pts[18].yardstickSma)
        assertNotNull(pts[19].yardstickSma)
        assertEquals(2.0, pts[19].yardstickSma!!, 1e-6)
        // Bar 24 spikes to 6% range
        assertTrue(pts[24].isSpike)
        assertTrue(pts[24].isRising)
    }

    @Test
    fun tsi_attenuatesByVolScaleAndUsesOiDelta() {
        val candles = makeTrendingCandles(50)
        val oiHist = candles.mapIndexed { idx, c ->
            OpenInterestHistResponse(
                symbol = "BTCUSDT",
                sumOpenInterest = (10_000.0 + idx * 150.0).toString(),
                sumOpenInterestValue = ((10_000.0 + idx * 150.0) * c.close).toString(),
                timestamp = c.closeTime
            )
        }
        val pts = TsiEngine.evaluate(candles, oiHist, IndicatorSettings(tsiTargetVolPct = 1.4))
        assertEquals(50, pts.size)
        val last = pts.last()
        assertTrue("Expected positive volScaleFactor", last.volScaleFactor in 0.0..1.0)
        assertEquals(last.tsiRaw * last.volScaleFactor, last.tsi, 1e-6)
        assertTrue("Expected high retention on monotonically rising OI", last.retentionScore >= 99.0)
        assertTrue(last.tsi in 0.0..100.0)
    }
}
