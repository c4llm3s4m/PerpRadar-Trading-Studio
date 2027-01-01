package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.engine.FlowConsensusEngine
import com.siam.perpradartradingstudio.data.model.Card3SmpeState
import com.siam.perpradartradingstudio.data.model.Card6OiFlowRegimeState
import com.siam.perpradartradingstudio.data.model.Card7OrderFlowRegimeState
import com.siam.perpradartradingstudio.data.model.Card8FlowConsensusState
import com.siam.perpradartradingstudio.data.model.GlobalLongShortRatioResponse
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.OrderFlowSnapshot
import com.siam.perpradartradingstudio.data.model.PremiumIndexResponse
import com.siam.perpradartradingstudio.data.model.StagePolarity
import com.siam.perpradartradingstudio.data.model.SymbolSession
import com.siam.perpradartradingstudio.data.model.TopTraderLongShortRatioResponse
import com.siam.perpradartradingstudio.data.model.WyckoffDebugState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowConsensusEngineTest {

    private companion object {
        const val BAR_STEP_MS = 300_000L
        const val BASE_OPEN_MS = 1_700_000_000_000L
    }

    private fun buildSession(
        closedBarDelta: Double = 20.0,
        closedBarCount: Int = 20,
        formingBarDelta: Double = -80.0,
        whalePosRatio: Double = 1.60,
        globalLsRatio: Double = 1.10,
        fundingRate: Double = 0.0001,
        markPrice: Double = 100.0,
        indexPrice: Double = 100.0,
        counter5mBars: Int = 0,
        counterBullBars: Boolean = false
    ): SymbolSession {
        val session = SymbolSession("BTCUSDT")
        session.livePrice = markPrice
        session.premiumIndex = PremiumIndexResponse(
            symbol = "BTCUSDT",
            markPrice = markPrice.toString(),
            indexPrice = indexPrice.toString(),
            lastFundingRate = fundingRate.toString(),
            nextFundingTime = 0L
        )
        session.globalLongShort = listOf(
            GlobalLongShortRatioResponse(
                symbol = "BTCUSDT",
                longShortRatio = globalLsRatio.toString(),
                timestamp = BASE_OPEN_MS
            )
        )
        session.topTraderPosition = listOf(
            TopTraderLongShortRatioResponse(
                symbol = "BTCUSDT",
                longShortRatio = whalePosRatio.toString(),
                longPosition = "0.60",
                shortPosition = "0.40",
                timestamp = BASE_OPEN_MS
            )
        )
        val klines = ArrayList<KlineCandle>(closedBarCount + 1)
        for (i in 0 until closedBarCount) {
            klines.add(candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, closedBarDelta))
        }
        // Final candle is the currently forming open bar
        klines.add(candleWithDelta(BASE_OPEN_MS + closedBarCount * BAR_STEP_MS, formingBarDelta))
        session.klines = klines

        for (i in 0 until counter5mBars) {
            val regime = if (counterBullBars) "EXPANSIVE BUYING" else "EXPANSIVE SELLING"
            val dPct = if (counterBullBars) 18.0 else -18.0
            session.appendTfWindowSnapshot(
                tf = "5m",
                snapshot = OrderFlowSnapshot(
                    timestampMs = (i + 1) * BAR_STEP_MS,
                    deltaPct = dPct,
                    priceDeltaPct = if (counterBullBars) 0.25 else -0.25,
                    regimeStr = regime,
                    effortRatio = 1.5,
                    flowEfficiency = 0.15,
                    directionalEfficiency = 0.02
                ),
                dirEff = 0.02
            )
        }
        return session
    }

    private fun evalNowMsFor(closedBarCount: Int = 20): Long =
        BASE_OPEN_MS + closedBarCount * BAR_STEP_MS + 150_000L

    private fun candleWithDelta(openTime: Long, delta: Double, vol: Double = 100.0): KlineCandle {
        val buy = ((vol + delta) / 2.0).coerceIn(0.0, vol)
        return KlineCandle(
            openTime = openTime,
            open = 100.0,
            high = 101.0,
            low = 99.0,
            close = 100.5,
            volume = vol,
            closeTime = openTime + BAR_STEP_MS - 1L,
            quoteVolume = vol * 100.0,
            trades = 100L,
            takerBuyBaseVolume = buy,
            takerBuyQuoteVolume = buy * 100.0
        )
    }

    @Test
    fun exactScoringMath_and_earlyBull_premiumTier() {
        val session = buildSession(
            closedBarDelta = 20.0,
            formingBarDelta = -90.0,
            whalePosRatio = 1.60,
            globalLsRatio = 1.20,
            fundingRate = 0.00005,
            markPrice = 100.0,
            indexPrice = 100.0
        )
        val smpe = Card3SmpeState(
            regimeLabel = "ACCUMULATION",
            capitalRatio = 3.5,
            longCapitalDeltaPct = 0.40,
            shortCapitalDeltaPct = -0.10
        )
        val oi = Card6OiFlowRegimeState(
            activeRegime = "NEW LONGS",
            oiRegime20 = "NEW LONG EXPANSION",
            leverageScore = 25
        )
        val of = Card7OrderFlowRegimeState(
            activeRegime = "EXPANSIVE BUYING",
            netDelta = 20.0,
            deltaPct = 20.0,
            directionalEfficiencyBias = "BULLISH ALIGNED",
            persistenceLabel = "ESTABLISHED (4w)",
            momentumLabel = "STRENGTHENING ↑",
            debugState = WyckoffDebugState(
                flowEfficiency = 0.30,
                effortRatio = 1.6
            )
        )

        val result = FlowConsensusEngine.evaluate(
            session = session,
            smpeState = smpe,
            oiState = oi,
            ofState = of,
            timeframe = "5m",
            nowMs = evalNowMsFor()
        )

        assertEquals(15, result.breakdown.cvdTrendPts)
        assertEquals(120, result.rawStructuralScore)
        assertEquals(100, result.structuralDirectionScore)
        assertEquals("STRONG BULLISH", result.structuralDirectionLabel)
        assertEquals(100, result.flowScore)
        assertEquals("CONFIRMED BUYING", result.flowLabel)
        assertEquals(100, result.tacticalDirectionScore)
        assertEquals(100, result.inventoryScore)
        assertEquals(0, result.crowdingRiskScore)
        assertEquals(100, result.tradeabilityScore)
        assertEquals("PREMIUM", result.tradeabilityTier)
        assertEquals("EARLY BULL", result.campaignStage)
    }

    @Test
    fun v51CounterFlowDecay_and_tradeabilityDeduction_alignedVsCounter() {
        val sessionAligned = buildSession(
            closedBarDelta = 20.0,
            formingBarDelta = -95.0,
            whalePosRatio = 1.0,
            globalLsRatio = 1.60,
            fundingRate = 0.0005,
            markPrice = 100.5,
            indexPrice = 100.0,
            counter5mBars = 5
        )
        val smpeBull = Card3SmpeState(
            regimeLabel = "ACCUMULATION",
            capitalRatio = 1.2,
            longCapitalDeltaPct = 0.05,
            shortCapitalDeltaPct = 0.0
        )
        val oiBearTact = Card6OiFlowRegimeState(
            activeRegime = "NEW SHORTS",
            oiRegime20 = "BALANCED OI TRAJECTORY",
            leverageScore = 30
        )
        val ofBear = Card7OrderFlowRegimeState(
            activeRegime = "EXPANSIVE SELLING",
            netDelta = -20.0,
            deltaPct = -20.0,
            directionalEfficiencyBias = "BEARISH ALIGNED",
            persistenceLabel = "INITIAL (1w)",
            momentumLabel = "STRENGTHENING ↑",
            debugState = WyckoffDebugState(flowEfficiency = 0.30)
        )

        val alignedResult = FlowConsensusEngine.evaluate(
            session = sessionAligned,
            smpeState = smpeBull,
            oiState = oiBearTact,
            ofState = ofBear,
            timeframe = "5m",
            nowMs = evalNowMsFor()
        )

        assertEquals(15, alignedResult.breakdown.cvdTrendPts)
        assertEquals(90, alignedResult.rawStructuralScore)
        assertEquals(5, alignedResult.breakdown.counterFlowBars)
        assertEquals(15, alignedResult.breakdown.decayPts)
        assertEquals(75, alignedResult.structuralDirectionScore)
        assertEquals(90, alignedResult.crowdingRiskScore)
        assertEquals(true, alignedResult.breakdown.isAlignedWithCrowding)
        assertEquals(25.2, alignedResult.breakdown.crowdingDeduction, 0.01)
        assertEquals(6, alignedResult.breakdown.structuralFloor)

        val sessionCounter = buildSession(
            closedBarDelta = 20.0,
            formingBarDelta = -95.0,
            whalePosRatio = 1.0,
            globalLsRatio = 0.60,
            fundingRate = -0.0005,
            markPrice = 99.5,
            indexPrice = 100.0,
            counter5mBars = 8
        )
        val counterResult = FlowConsensusEngine.evaluate(
            session = sessionCounter,
            smpeState = smpeBull,
            oiState = oiBearTact,
            ofState = ofBear,
            timeframe = "5m",
            nowMs = evalNowMsFor()
        )
        assertEquals(20, counterResult.breakdown.decayPts)
        assertEquals(70, counterResult.structuralDirectionScore)
        assertEquals(false, counterResult.breakdown.isAlignedWithCrowding)
        assertEquals(13.5, counterResult.breakdown.crowdingDeduction, 0.01)
        assertEquals(0, counterResult.breakdown.structuralFloor)
    }

    @Test
    fun formingBarVolumeDeltaMutation_doesNotFlipCvdTrendPtsOrStructuralScore() {
        val smpe = Card3SmpeState(regimeLabel = "NEUTRAL", capitalRatio = 1.2)
        val oi = Card6OiFlowRegimeState(activeRegime = "NEUTRAL", oiRegime20 = "BALANCED OI TRAJECTORY")
        val of = Card7OrderFlowRegimeState(activeRegime = "BALANCED FLOW")

        val sessionBullForming = buildSession(
            closedBarDelta = -10.0,
            formingBarDelta = +95.0,
            whalePosRatio = 1.0
        )
        val sessionBearForming = buildSession(
            closedBarDelta = -10.0,
            formingBarDelta = -95.0,
            whalePosRatio = 1.0
        )
        val nowMs = evalNowMsFor()

        // 1) Explicit nowMs path strictly excludes open forming candle
        val bullWithNow = FlowConsensusEngine.evaluate(sessionBullForming, smpe, oi, of, "5m", nowMs = nowMs)
        val bearWithNow = FlowConsensusEngine.evaluate(sessionBearForming, smpe, oi, of, "5m", nowMs = nowMs)
        assertEquals(bullWithNow.breakdown.cvdTrendPts, bearWithNow.breakdown.cvdTrendPts)
        assertEquals(bullWithNow.rawStructuralScore, bearWithNow.rawStructuralScore)
        assertEquals(bullWithNow.structuralDirectionScore, bearWithNow.structuralDirectionScore)
        assertTrue(bullWithNow.breakdown.cvdTrendPts < 0)

        // 2) Fallback nowMs = null path (`klines.dropLast(1)`) also ignores klines.last()
        val bullFallback = FlowConsensusEngine.evaluate(sessionBullForming, smpe, oi, of, "5m", nowMs = null)
        val bearFallback = FlowConsensusEngine.evaluate(sessionBearForming, smpe, oi, of, "5m", nowMs = null)
        assertEquals(bullFallback.breakdown.cvdTrendPts, bearFallback.breakdown.cvdTrendPts)
        assertEquals(bullFallback.rawStructuralScore, bearFallback.rawStructuralScore)
        assertEquals(bullFallback.structuralDirectionScore, bearFallback.structuralDirectionScore)
        assertEquals(bullWithNow.breakdown.cvdTrendPts, bullFallback.breakdown.cvdTrendPts)
    }

    @Test
    fun closedBarCumulativeCvdSlope_deadbandScalingSettleMargin20BarWindowAndEdgeCases() {
        val nowMs = evalNowMsFor(closedBarCount = 25)
        // Deadband around 0 (±3% returns 0)
        val flatBars = (0 until 20).map { i -> candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, delta = 3.0) }
        assertEquals(0, FlowConsensusEngine.computeCvdTrendPts(flatBars, nowMs = nowMs))
        val negFlatBars = (0 until 20).map { i -> candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, delta = -3.0) }
        assertEquals(0, FlowConsensusEngine.computeCvdTrendPts(negFlatBars, nowMs = nowMs))

        // Mid-range linear scaling (+9% -> (9-3)/(15-3)*15 = 7.5 -> 8; -9% -> -8)
        val midPosBars = (0 until 20).map { i -> candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, delta = 9.0) }
        val midNegBars = (0 until 20).map { i -> candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, delta = -9.0) }
        assertEquals(8, FlowConsensusEngine.computeCvdTrendPts(midPosBars, nowMs = nowMs))
        assertEquals(-8, FlowConsensusEngine.computeCvdTrendPts(midNegBars, nowMs = nowMs))

        // Saturation at ±15% -> clamped in [-15..+15]
        val satPosBars = (0 until 20).map { i -> candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, delta = 15.0) }
        val satNegBars = (0 until 20).map { i -> candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, delta = -15.0) }
        assertEquals(15, FlowConsensusEngine.computeCvdTrendPts(satPosBars, nowMs = nowMs))
        assertEquals(-15, FlowConsensusEngine.computeCvdTrendPts(satNegBars, nowMs = nowMs))

        val strongPosBars = (0 until 20).map { i -> candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, delta = 45.0) }
        val strongNegBars = (0 until 20).map { i -> candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, delta = -45.0) }
        assertEquals(15, FlowConsensusEngine.computeCvdTrendPts(strongPosBars, nowMs = nowMs))
        assertEquals(-15, FlowConsensusEngine.computeCvdTrendPts(strongNegBars, nowMs = nowMs))

        // 20-bar window ignores stale candles 21+ bars ago
        val stalePlusRecent = mutableListOf<KlineCandle>()
        for (i in 0 until 5) {
            stalePlusRecent.add(candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, delta = -100.0, vol = 10_000.0))
        }
        for (i in 5 until 25) {
            stalePlusRecent.add(candleWithDelta(BASE_OPEN_MS + i * BAR_STEP_MS, delta = 20.0, vol = 100.0))
        }
        assertEquals(15, FlowConsensusEngine.computeCvdTrendPts(stalePlusRecent, nowMs = nowMs))

        // 2_000L settle margin boundary: 1_999ms ago excluded; 2_000ms ago included
        val closedBar = candleWithDelta(BASE_OPEN_MS, delta = 20.0, vol = 100.0)
        val justClosedBar = candleWithDelta(BASE_OPEN_MS + BAR_STEP_MS, delta = -1_000.0, vol = 1_000.0)
        assertEquals(
            15,
            FlowConsensusEngine.computeCvdTrendPts(
                klines = listOf(closedBar, justClosedBar),
                nowMs = justClosedBar.closeTime + 1_999L
            )
        )
        assertEquals(
            -15,
            FlowConsensusEngine.computeCvdTrendPts(
                klines = listOf(closedBar, justClosedBar),
                nowMs = justClosedBar.closeTime + 2_000L
            )
        )

        // Edge cases: empty, single bar with null nowMs, zero volume, non-finite volume
        assertEquals(0, FlowConsensusEngine.computeCvdTrendPts(emptyList(), nowMs = nowMs))
        assertEquals(0, FlowConsensusEngine.computeCvdTrendPts(listOf(closedBar), nowMs = null))
        assertEquals(0, FlowConsensusEngine.computeCvdTrendPts(listOf(candleWithDelta(BASE_OPEN_MS, 0.0, vol = 0.0)), nowMs = nowMs))
        val nanCandle = closedBar.copy(volume = Double.NaN, takerBuyBaseVolume = Double.NaN)
        assertEquals(0, FlowConsensusEngine.computeCvdTrendPts(listOf(nanCandle), nowMs = nowMs))
    }

    @Test
    fun allEightCampaignStages_v52ChronologicalPrecedenceAndBoundaries() {
        // 1. EARLY BULL (no raw Crowd ceiling at age < 2)
        assertEquals(
            "EARLY BULL",
            evalStage(structBias = "BULL_MOD", tactBias = "BULL", funding = 0.0001, age = 0).campaignStage
        )
        assertEquals(
            "EARLY BULL",
            evalStage(structBias = "BULL_STRONG", tactBias = "BULL", funding = 0.0020, age = 0).campaignStage
        )
        assertEquals(
            "EARLY BULL",
            evalStage(structBias = "BULL_STRONG", tactBias = "BULL", funding = 0.0020, age = 1).campaignStage
        )

        // 2. ESTABLISHED BULL: age >= 2, struct > 65, tact >= 50 (even with high crowding while age < 4)
        assertEquals(
            "ESTABLISHED BULL",
            evalStage(structBias = "BULL_STRONG", tactBias = "BULL", funding = 0.0005, age = 2).campaignStage
        )
        assertEquals(
            "ESTABLISHED BULL",
            evalStage(structBias = "BULL_STRONG", tactBias = "BULL", funding = 0.0020, age = 3).campaignStage
        )

        // 3. LATE-STAGE BULL: requires age >= 4, struct > 65, tact >= 50, crowd > 60
        assertEquals(
            "LATE-STAGE BULL",
            evalStage(structBias = "BULL_STRONG", tactBias = "BULL", funding = 0.0010, age = 4).campaignStage
        )
        assertEquals(
            "ESTABLISHED BULL",
            evalStage(structBias = "BULL_STRONG", tactBias = "BULL", funding = 0.0001, age = 4).campaignStage
        )

        // 4. BULL EXHAUSTION: requires age >= 2, struct > 65, tact < 50, crowd > 70; blocked if age < 2
        val blockedExhaustion = evalStage(structBias = "BULL_STRONG", tactBias = "BEAR", funding = 0.0015, age = 1)
        assertNotEquals("BULL EXHAUSTION", blockedExhaustion.campaignStage)
        assertEquals("RANGEBOUND / ROTATION", blockedExhaustion.campaignStage)
        assertEquals(
            "BULL EXHAUSTION",
            evalStage(structBias = "BULL_STRONG", tactBias = "BEAR", funding = 0.0015, age = 2).campaignStage
        )

        // 5. DISTRIBUTION: struct in 45..65, inv < 45
        assertEquals(
            "DISTRIBUTION",
            evalStage(structBias = "NEUTRAL_55", tactBias = "NEUTRAL", invLow = true, funding = 0.0001, age = 0).campaignStage
        )

        // 6. EARLY / ESTABLISHED BEAR: decoupled from Crowd < 60 while age < 4
        assertEquals(
            "EARLY / ESTABLISHED BEAR",
            evalStage(structBias = "BEAR", tactBias = "BEAR", funding = -0.0001, age = 0).campaignStage
        )
        assertEquals(
            "EARLY / ESTABLISHED BEAR",
            evalStage(structBias = "BEAR", tactBias = "BEAR", funding = -0.0015, age = 3).campaignStage
        )

        // 7. LATE-STAGE BEAR / SQUEEZE RISK: requires age >= 4, struct < 45, tact <= 55, crowd >= 60
        assertEquals(
            "LATE-STAGE BEAR / SQUEEZE RISK",
            evalStage(structBias = "BEAR", tactBias = "BEAR", funding = -0.0010, age = 4).campaignStage
        )
        // Bear tactical squeeze (T > 55) exits LATE-STAGE BEAR candidate to RANGEBOUND / ROTATION
        assertEquals(
            "RANGEBOUND / ROTATION",
            evalStage(structBias = "BEAR", tactBias = "BULL", funding = -0.0015, age = 5).campaignStage
        )

        // 8. RANGEBOUND / ROTATION: fallback
        assertEquals(
            "RANGEBOUND / ROTATION",
            evalStage(structBias = "NEUTRAL_55", tactBias = "NEUTRAL", invLow = false, funding = 0.0001, age = 0).campaignStage
        )
    }

    @Test
    fun crossPolarityAgeIsolation_preventsAgeLeakingAcrossBullAndBear() {
        val bullAfterBear = evalStage(
            structBias = "BULL_STRONG",
            tactBias = "BULL",
            funding = 0.0020,
            age = 6,
            currentPolarity = StagePolarity.BEAR
        )
        assertEquals("EARLY BULL", bullAfterBear.campaignStage)

        val bearAfterBull = evalStage(
            structBias = "BEAR",
            tactBias = "BEAR",
            funding = -0.0020,
            age = 6,
            currentPolarity = StagePolarity.BULL
        )
        assertEquals("EARLY / ESTABLISHED BEAR", bearAfterBull.campaignStage)
    }

    private fun evalStage(
        structBias: String,
        tactBias: String,
        invLow: Boolean = false,
        funding: Double = 0.0001,
        age: Int = 0,
        currentPolarity: StagePolarity? = null
    ): Card8FlowConsensusState {
        val (smpeRegime, capRatio, whaleRatio) = when (structBias) {
            "BULL_STRONG" -> Triple("SPONSORED_RALLY", 4.0, 1.60)
            "BULL_MOD" -> Triple("ACCUMULATION", 2.0, 1.20)
            "BEAR" -> Triple("ABANDONMENT", 0.5, 0.70)
            else -> Triple("NEUTRAL", 1.1, 1.0)
        }
        val session = buildSession(
            closedBarDelta = if (structBias == "BEAR") -20.0 else if (structBias == "NEUTRAL_55") 0.0 else 20.0,
            formingBarDelta = 0.0,
            whalePosRatio = whaleRatio,
            globalLsRatio = 1.0,
            fundingRate = funding,
            markPrice = 100.0,
            indexPrice = 100.0
        )
        val smpe = Card3SmpeState(
            regimeLabel = smpeRegime,
            capitalRatio = capRatio,
            longCapitalDeltaPct = if (invLow) -0.40 else if (structBias == "BEAR") -0.30 else 0.30,
            shortCapitalDeltaPct = if (invLow) 0.10 else 0.0
        )
        val oi = when (tactBias) {
            "BULL" -> Card6OiFlowRegimeState(activeRegime = "NEW LONGS", oiRegime20 = "NEW LONG EXPANSION")
            "BEAR" -> Card6OiFlowRegimeState(activeRegime = "NEW SHORTS", oiRegime20 = "NEW SHORT EXPANSION")
            else -> Card6OiFlowRegimeState(activeRegime = "NEUTRAL", oiRegime20 = if (invLow) "NEW SHORT EXPANSION" else "BALANCED OI TRAJECTORY")
        }
        val of = when (tactBias) {
            "BULL" -> Card7OrderFlowRegimeState(
                activeRegime = "EXPANSIVE BUYING",
                netDelta = 15.0,
                deltaPct = 15.0,
                directionalEfficiencyBias = "BULLISH ALIGNED",
                persistenceLabel = "ESTABLISHED (4w)",
                momentumLabel = "STRENGTHENING ↑",
                debugState = WyckoffDebugState(flowEfficiency = 0.28)
            )
            "BEAR" -> Card7OrderFlowRegimeState(
                activeRegime = "EXPANSIVE SELLING",
                netDelta = -15.0,
                deltaPct = -15.0,
                directionalEfficiencyBias = "BEARISH ALIGNED",
                persistenceLabel = "ESTABLISHED (4w)",
                momentumLabel = "STRENGTHENING ↑",
                debugState = WyckoffDebugState(flowEfficiency = 0.28)
            )
            else -> Card7OrderFlowRegimeState(
                activeRegime = "BALANCED FLOW",
                netDelta = 0.0,
                deltaPct = 0.0,
                directionalEfficiencyBias = "NEUTRAL",
                persistenceLabel = "INITIAL (1w)",
                momentumLabel = "STABLE →",
                debugState = WyckoffDebugState(flowEfficiency = 0.05)
            )
        }
        val state = FlowConsensusEngine.evaluate(
            session = session,
            smpeState = smpe,
            oiState = oi,
            ofState = of,
            timeframe = "5m",
            nowMs = evalNowMsFor(),
            polarityAgeBars = age,
            currentPolarity = currentPolarity
        )
        assertTrue(state.tradeabilityScore in 0..100)
        return state
    }
}
