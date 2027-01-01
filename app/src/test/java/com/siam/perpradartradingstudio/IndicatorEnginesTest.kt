package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.engine.BarAlignedTelemetrySeriesBuilder
import com.siam.perpradartradingstudio.data.engine.RavvEngine
import com.siam.perpradartradingstudio.data.engine.RawIntensityEngine
import com.siam.perpradartradingstudio.data.engine.TsiEngine
import com.siam.perpradartradingstudio.data.model.GlobalLongShortRatioResponse
import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.OpenInterestHistResponse
import com.siam.perpradartradingstudio.data.model.PremiumIndexResponse
import com.siam.perpradartradingstudio.data.model.TopTraderLongShortRatioResponse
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

    @Test
    fun tsi_alignsBinancePlus1msBoundaryWithoutShiftingBack() {
        val candles = makeTrendingCandles(3)
        // Binance `/futures/data/*` timestamps sit at closeTime + 1ms (e.g. 10:05:00.000 vs 10:04:59.999)
        val oiHist = candles.mapIndexed { idx, c ->
            OpenInterestHistResponse("BTCUSDT", (100.0 + idx * 50.0).toString(), "100000", c.closeTime + 1L)
        }
        val aligned = TsiEngine.alignSeriesBackward(candles, oiHist, { it.timestamp }) { it.oiContractsDouble }
        assertEquals(100.0, aligned[0]!!, 1e-6)
        assertEquals(150.0, aligned[1]!!, 1e-6)
        assertEquals(200.0, aligned[2]!!, 1e-6)
    }

    @Test
    fun tsi_1mSkips5mOiForwardFillSpikes() {
        val candles = makeTrendingCandles(25)
        val oiHist = candles.mapIndexed { idx, c ->
            OpenInterestHistResponse("BTCUSDT", (10_000.0 + idx * 500.0).toString(), "1000000", c.closeTime + 1L)
        }
        val pts1m = TsiEngine.evaluate(candles, oiHist, timeframe = "1m")
        assertTrue(pts1m.all { it.upperScore == 0.0 && it.retentionScore == 50.0 })
    }

    @Test
    fun seriesBuilder_preventsHistoricalFundingAndBasisLookahead() {
        val candles = makeTrendingCandles(10)
        val globalLs = candles.map { c ->
            GlobalLongShortRatioResponse("BTCUSDT", "1.0", "0.5", "0.5", c.closeTime + 1L)
        }
        val prem = PremiumIndexResponse("BTCUSDT", "105.0", "100.0", "0.001", 1_700_006_400_000L)
        val bundle = BarAlignedTelemetrySeriesBuilder.build(
            candles = candles,
            timeframe = "5m",
            openInterestHist = emptyList(),
            topTraderPosition = emptyList(),
            globalLongShort = globalLs,
            premiumIndex = prem,
            latestConfirmedStage = "RANGEBOUND / ROTATION",
            latestIsChoppy = false
        )
        for (i in 0 until bundle.alignedBars.lastIndex) {
            val bar = bundle.alignedBars[i]
            assertNull("Historical bar $i must not carry live funding", bar.oiFundingRatePct)
            assertNull("Historical bar $i must not carry live basis", bar.oiMarkIndexBasisPct)
            assertEquals("Historical crowding must reflect only globalLS (1.0 -> 0)", 0, bar.crowdingRiskScore)
        }
        val last = bundle.alignedBars.last()
        assertNotNull(last.oiFundingRatePct)
        assertNotNull(last.oiMarkIndexBasisPct)
        assertTrue("Last bar crowding should include live funding+basis", (last.crowdingRiskScore ?: 0) > 0)
    }

    @Test
    fun seriesBuilder_chronologicalStageReplay_enforcesNeutralBridgeAndAgeMaturation() {
        // 3 bearish closed bars -> 9 strong bullish closed bars -> 1 forming bar
        val candles = ArrayList<KlineCandle>(13)
        val oiHist = ArrayList<OpenInterestHistResponse>(13)
        val topPos = ArrayList<TopTraderLongShortRatioResponse>(13)
        var price = 100.0
        var oi = 10_000.0
        for (i in 0 until 13) {
            val openTime = 1_700_000_000_000L + i * 300_000L
            val closeTime = openTime + 299_999L
            val isBear = i < 3
            val open = price
            val move = if (isBear) -2.0 else 2.2
            val close = (open + move).coerceAtLeast(10.0)
            val high = maxOf(open, close) + 0.4
            val low = minOf(open, close) - 0.4
            val vol = 1_000.0 + i * 50.0
            val buy = if (isBear) vol * 0.20 else vol * 0.85
            price = close
            oi += 500.0
            candles.add(
                KlineCandle(
                    openTime = openTime,
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = vol,
                    closeTime = closeTime,
                    quoteVolume = vol * close,
                    trades = 120L,
                    takerBuyBaseVolume = buy,
                    takerBuyQuoteVolume = buy * close
                )
            )
            oiHist.add(
                OpenInterestHistResponse(
                    symbol = "BTCUSDT",
                    sumOpenInterest = oi.toString(),
                    sumOpenInterestValue = (oi * close).toString(),
                    timestamp = closeTime + 1L
                )
            )
            val (ratio, longP, shortP) = if (isBear) {
                Triple("0.60", "0.375", "0.625")
            } else {
                Triple("3.50", "0.778", "0.222")
            }
            topPos.add(
                TopTraderLongShortRatioResponse(
                    symbol = "BTCUSDT",
                    longShortRatio = ratio,
                    longPosition = longP,
                    shortPosition = shortP,
                    timestamp = closeTime + 1L
                )
            )
        }

        val bundle = BarAlignedTelemetrySeriesBuilder.build(
            candles = candles,
            timeframe = "5m",
            openInterestHist = oiHist,
            topTraderPosition = topPos,
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "ESTABLISHED BULL",
            latestIsChoppy = false,
            latestPolarityAgeBars = 4
        )

        val closedStages = bundle.alignedBars.dropLast(1).map { it.confirmedStage }
        assertEquals("EARLY / ESTABLISHED BEAR", closedStages[0])

        // Must never teleport directly from BEAR to BULL without stepping through RANGEBOUND / ROTATION
        for (i in 1 until closedStages.size) {
            val prev = closedStages[i - 1]
            val cur = closedStages[i]
            val prevBear = prev.contains("BEAR")
            val curBull = cur.contains("BULL")
            assertTrue(
                "Illegal direct BEAR -> BULL jump at bar $i ($prev -> $cur): $closedStages",
                !(prevBear && curBull)
            )
        }

        val neutralIdx = closedStages.indexOf("RANGEBOUND / ROTATION")
        val earlyBullIdx = closedStages.indexOf("EARLY BULL")
        val estabBullIdx = closedStages.indexOf("ESTABLISHED BULL")
        assertTrue("Expected neutral bridge in $closedStages", neutralIdx > 0)
        assertTrue("Expected EARLY BULL after neutral bridge in $closedStages", earlyBullIdx > neutralIdx)
        assertTrue("Expected ESTABLISHED BULL after EARLY BULL age maturation in $closedStages", estabBullIdx > earlyBullIdx)
        // Forming bar carries latestConfirmedStage & latestPolarityAgeBars
        assertEquals("ESTABLISHED BULL", bundle.alignedBars.last().confirmedStage)
        assertEquals(4, bundle.alignedBars.last().polarityAgeBars)
    }

    @Test
    fun seriesBuilder_deadMarketDoesNotOverwriteConfirmedStage() {
        // Low-vol major candles (0.2% body < 1.5% 5m VALT target -> isDeadMarket = true) with strong bull flow/SMPE/OI
        val candles = ArrayList<KlineCandle>(26)
        val oiHist = ArrayList<OpenInterestHistResponse>(26)
        val topPos = ArrayList<TopTraderLongShortRatioResponse>(26)
        var price = 100_000.0
        var oi = 50_000.0
        for (i in 0 until 26) {
            val openTime = 1_700_000_000_000L + i * 300_000L
            val closeTime = openTime + 299_999L
            val open = price
            val close = open * 1.002 // +0.20% move -> dead market on 5m VALT (minTargetVolPct = 1.5%)
            price = close
            oi *= 1.005
            candles.add(
                KlineCandle(
                    openTime = openTime,
                    open = open,
                    high = close * 1.0005,
                    low = open * 0.9995,
                    close = close,
                    volume = 1_000.0 + i * 25.0,
                    closeTime = closeTime,
                    quoteVolume = (1_000.0 + i * 25.0) * close,
                    trades = 300L,
                    takerBuyBaseVolume = (1_000.0 + i * 25.0) * 0.80,
                    takerBuyQuoteVolume = (1_000.0 + i * 25.0) * 0.80 * close
                )
            )
            oiHist.add(
                OpenInterestHistResponse(
                    symbol = "BTCUSDT",
                    sumOpenInterest = oi.toString(),
                    sumOpenInterestValue = (oi * close).toString(),
                    timestamp = closeTime + 1L
                )
            )
            topPos.add(
                TopTraderLongShortRatioResponse(
                    symbol = "BTCUSDT",
                    longShortRatio = "3.2",
                    longPosition = "0.76",
                    shortPosition = "0.24",
                    timestamp = closeTime + 1L
                )
            )
        }

        val bundle = BarAlignedTelemetrySeriesBuilder.build(
            candles = candles,
            timeframe = "5m",
            openInterestHist = oiHist,
            topTraderPosition = topPos,
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "ESTABLISHED BULL",
            latestIsChoppy = false
        )

        val tailClosed = bundle.alignedBars[bundle.alignedBars.lastIndex - 1]
        assertTrue("Expected low-vol major bar to be flagged valtIsDeadMarket=true", tailClosed.valtIsDeadMarket)
        assertTrue(
            "Expected dead market NOT to overwrite confirmedStage to RANGEBOUND / ROTATION, got ${tailClosed.confirmedStage}",
            tailClosed.confirmedStage == "EARLY BULL" || tailClosed.confirmedStage == "ESTABLISHED BULL"
        )
    }

    @Test
    fun seriesBuilder_emptyAndSingleBarEdgeCases() {
        val emptyBundle = BarAlignedTelemetrySeriesBuilder.build(
            candles = emptyList(),
            timeframe = "5m",
            openInterestHist = emptyList(),
            topTraderPosition = emptyList(),
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "EARLY BULL",
            latestIsChoppy = false
        )
        assertTrue(emptyBundle.alignedBars.isEmpty())
        assertTrue(emptyBundle.candles.isEmpty())

        val singleCandle = makeTrendingCandles(1)
        val singleBundle = BarAlignedTelemetrySeriesBuilder.build(
            candles = singleCandle,
            timeframe = "5m",
            openInterestHist = emptyList(),
            topTraderPosition = emptyList(),
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "DISTRIBUTION",
            latestIsChoppy = true,
            latestPolarityAgeBars = 0
        )
        assertEquals(1, singleBundle.alignedBars.size)
        assertEquals("DISTRIBUTION", singleBundle.alignedBars.single().confirmedStage)
        assertEquals(0, singleBundle.alignedBars.single().polarityAgeBars)
        assertTrue(singleBundle.alignedBars.single().isChoppy)
    }

    @Test
    fun seriesBuilder_formingBarMutationDoesNotAlterHistoricalClosedStages_andHandlesNanVolume() {
        val baseCandles = makeTrendingCandles(16)
        val oiHist = baseCandles.mapIndexed { idx, c ->
            OpenInterestHistResponse(
                symbol = "BTCUSDT",
                sumOpenInterest = (10_000.0 + idx * 400.0).toString(),
                sumOpenInterestValue = ((10_000.0 + idx * 400.0) * c.close).toString(),
                timestamp = c.closeTime + 1L
            )
        }
        val topPos = baseCandles.map { c ->
            TopTraderLongShortRatioResponse(
                symbol = "BTCUSDT",
                longShortRatio = "3.0",
                longPosition = "0.75",
                shortPosition = "0.25",
                timestamp = c.closeTime + 1L
            )
        }

        val bullForming = baseCandles.dropLast(1) + baseCandles.last().copy(
            takerBuyBaseVolume = baseCandles.last().volume * 0.99
        )
        val bearForming = baseCandles.dropLast(1) + baseCandles.last().copy(
            takerBuyBaseVolume = baseCandles.last().volume * 0.01
        )

        val bundleBull = BarAlignedTelemetrySeriesBuilder.build(
            candles = bullForming,
            timeframe = "5m",
            openInterestHist = oiHist,
            topTraderPosition = topPos,
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "EARLY BULL",
            latestIsChoppy = false,
            latestPolarityAgeBars = 1
        )
        val bundleBear = BarAlignedTelemetrySeriesBuilder.build(
            candles = bearForming,
            timeframe = "5m",
            openInterestHist = oiHist,
            topTraderPosition = topPos,
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "EARLY BULL",
            latestIsChoppy = false,
            latestPolarityAgeBars = 1
        )

        // All historical closed bars 0..N-2 must be strictly invariant to forming-bar delta mutations
        assertEquals(
            bundleBull.alignedBars.dropLast(1).map { it.confirmedStage to it.polarityAgeBars },
            bundleBear.alignedBars.dropLast(1).map { it.confirmedStage to it.polarityAgeBars }
        )
        // Early-window bars (< 20) still keep Pane 2 oiDelta20Pct == null
        assertNull(bundleBull.alignedBars[10].oiDelta20Pct)

        // NaN volume in one candle must not poison subsequent bars or crash stage replay
        val nanCandles = baseCandles.mapIndexed { idx, c ->
            if (idx == 5) c.copy(volume = Double.NaN, takerBuyBaseVolume = Double.NaN) else c
        }
        val nanBundle = BarAlignedTelemetrySeriesBuilder.build(
            candles = nanCandles,
            timeframe = "5m",
            openInterestHist = oiHist,
            topTraderPosition = topPos,
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "EARLY BULL",
            latestIsChoppy = false
        )
        assertEquals(nanCandles.size, nanBundle.alignedBars.size)
    }
}
