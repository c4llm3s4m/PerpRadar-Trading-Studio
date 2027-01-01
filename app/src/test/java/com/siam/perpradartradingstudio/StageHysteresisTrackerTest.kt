package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.engine.FlowConsensusEngine
import com.siam.perpradartradingstudio.data.engine.OiDeltaStreakTracker
import com.siam.perpradartradingstudio.data.engine.ScannerEvaluator
import com.siam.perpradartradingstudio.data.engine.StageHysteresisTracker
import com.siam.perpradartradingstudio.data.model.BearSubStage
import com.siam.perpradartradingstudio.data.model.Card3SmpeState
import com.siam.perpradartradingstudio.data.model.Card6OiFlowRegimeState
import com.siam.perpradartradingstudio.data.model.Card7OrderFlowRegimeState
import com.siam.perpradartradingstudio.data.model.Card8FlowConsensusState
import com.siam.perpradartradingstudio.data.model.GlobalLongShortRatioResponse
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.OpenInterestHistResponse
import com.siam.perpradartradingstudio.data.model.PremiumIndexResponse
import com.siam.perpradartradingstudio.data.model.SymbolSession
import com.siam.perpradartradingstudio.data.model.TelemetrySnapshot
import com.siam.perpradartradingstudio.data.model.TopTraderLongShortRatioResponse
import com.siam.perpradartradingstudio.data.model.ValtVolatilityState
import com.siam.perpradartradingstudio.data.model.WarningFlag
import com.siam.perpradartradingstudio.data.model.WyckoffDebugState
import com.siam.perpradartradingstudio.ui.viewmodel.TradingStudioViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StageHysteresisTrackerTest {

    private companion object {
        const val BAR_5M_MS = 300_000L
        const val T0_CLOSE_MS = 1_700_000_299_999L
    }

    private fun closedBarCloseMs(barIndex: Int): Long = T0_CLOSE_MS + barIndex * BAR_5M_MS

    private fun klinesForClosedBar(barIndex: Int): List<KlineCandle> {
        val closedClose = closedBarCloseMs(barIndex)
        val closedOpen = closedClose - BAR_5M_MS + 1L
        val formingOpen = closedClose + 1L
        val formingClose = formingOpen + BAR_5M_MS - 1L
        return listOf(
            KlineCandle(
                openTime = closedOpen,
                open = 10.0,
                high = 10.5,
                low = 9.8,
                close = 10.4,
                volume = 1_000.0,
                closeTime = closedClose,
                quoteVolume = 10_400.0,
                trades = 120L,
                takerBuyBaseVolume = 650.0,
                takerBuyQuoteVolume = 6_760.0
            ),
            KlineCandle(
                openTime = formingOpen,
                open = 10.4,
                high = 10.6,
                low = 10.3,
                close = 10.5,
                volume = 300.0,
                closeTime = formingClose,
                quoteVolume = 3_150.0,
                trades = 40L,
                takerBuyBaseVolume = 180.0,
                takerBuyQuoteVolume = 1_890.0
            )
        )
    }

    @Test
    fun twoCycleDwell_requiresTwoConsecutiveObservations_beforeFlippingAndLogging() {
        val tracker = StageHysteresisTracker()

        val (s1, ev1) = tracker.update(
            symbol = "BTCUSDT",
            timeframe = "5m",
            rawStage = "RANGEBOUND / ROTATION",
            crowdingRiskScore = 20,
            tradeabilityScore = 45,
            tradeabilityTier = "CHOPPY",
            price = 90_000.0,
            nowMs = 1_000L
        )
        assertEquals("RANGEBOUND / ROTATION", s1.confirmedStage)
        assertNull(s1.pendingStage)
        assertEquals(0, s1.pendingCount)
        assertNull(ev1)

        val (s2, ev2) = tracker.update(
            symbol = "BTCUSDT",
            timeframe = "5m",
            rawStage = "EARLY BULL",
            crowdingRiskScore = 20,
            tradeabilityScore = 72,
            tradeabilityTier = "GOOD",
            price = 90_200.0,
            nowMs = 2_000L
        )
        assertEquals("RANGEBOUND / ROTATION", s2.confirmedStage)
        assertEquals("EARLY BULL", s2.pendingStage)
        assertEquals(1, s2.pendingCount)
        assertNull(ev2)

        val (s3, ev3) = tracker.update(
            symbol = "BTCUSDT",
            timeframe = "5m",
            rawStage = "EARLY BULL",
            crowdingRiskScore = 22,
            tradeabilityScore = 76,
            tradeabilityTier = "GOOD",
            price = 90_500.0,
            nowMs = 3_000L
        )
        assertEquals("EARLY BULL", s3.confirmedStage)
        assertNull(s3.pendingStage)
        assertEquals(0, s3.pendingCount)
        assertNotNull(ev3)
        assertEquals("RANGEBOUND / ROTATION", ev3!!.fromStage)
        assertEquals("EARLY BULL", ev3.toStage)
        assertEquals(76, ev3.tradeabilityScore)
    }

    @Test
    fun singleCycleFlicker_clearsPendingWithoutFlipping() {
        val tracker = StageHysteresisTracker()

        tracker.update("ETHUSDT", "5m", "EARLY BULL", 20, 70, "GOOD", 3000.0, 1_000L)
        val (s2, ev2) = tracker.update("ETHUSDT", "5m", "ESTABLISHED BULL", 45, 65, "GOOD", 3010.0, 2_000L)
        assertEquals("EARLY BULL", s2.confirmedStage)
        assertEquals("ESTABLISHED BULL", s2.pendingStage)
        assertEquals(1, s2.pendingCount)
        assertNull(ev2)

        val (s3, ev3) = tracker.update("ETHUSDT", "5m", "EARLY BULL", 25, 72, "GOOD", 3005.0, 3_000L)
        assertEquals("EARLY BULL", s3.confirmedStage)
        assertNull(s3.pendingStage)
        assertEquals(0, s3.pendingCount)
        assertNull(ev3)
    }

    @Test
    fun closedBarHysteresis_sameBarTicksDoNotAdvancePendingOrAge_twoDistinctClosedBarsCommit() {
        val tracker = StageHysteresisTracker()
        val t0 = closedBarCloseMs(0)
        val t1 = closedBarCloseMs(1)
        val t2 = closedBarCloseMs(2)

        val (init, ev0) = tracker.update(
            symbol = "BTCUSDT",
            timeframe = "5m",
            rawStage = "RANGEBOUND / ROTATION",
            crowdingRiskScore = 20,
            tradeabilityScore = 50,
            tradeabilityTier = "CHOPPY",
            price = 90_000.0,
            nowMs = t0 + 10_000L,
            latestClosedBarCloseTimeMs = t0
        )
        assertEquals("RANGEBOUND / ROTATION", init.confirmedStage)
        assertEquals(0, init.pendingCount)
        assertEquals(0, init.polarityAgeBars)
        assertNull(ev0)

        // Repeated intra-bar ticks with same barCloseTimeMs MUST NOT advance pendingCount or polarityAgeBars
        for (tick in 1..5) {
            val (sameBar, evSame) = tracker.update(
                symbol = "BTCUSDT",
                timeframe = "5m",
                rawStage = "EARLY BULL",
                crowdingRiskScore = 20,
                tradeabilityScore = 78,
                tradeabilityTier = "GOOD",
                price = 90_100.0 + tick * 10,
                nowMs = t0 + 10_000L + tick * 20_000L,
                latestClosedBarCloseTimeMs = t0
            )
            assertEquals("RANGEBOUND / ROTATION", sameBar.confirmedStage)
            assertNull(sameBar.pendingStage)
            assertEquals(0, sameBar.pendingCount)
            assertEquals(0, sameBar.polarityAgeBars)
            assertNull(evSame)
        }

        // Distinct closed bar t1 -> pending (1/2)
        val (bar1, ev1) = tracker.update(
            symbol = "BTCUSDT",
            timeframe = "5m",
            rawStage = "EARLY BULL",
            crowdingRiskScore = 20,
            tradeabilityScore = 78,
            tradeabilityTier = "GOOD",
            price = 90_300.0,
            nowMs = t1 + 10_000L,
            latestClosedBarCloseTimeMs = t1
        )
        assertEquals("RANGEBOUND / ROTATION", bar1.confirmedStage)
        assertEquals("EARLY BULL", bar1.pendingStage)
        assertEquals(1, bar1.pendingCount)
        assertNull(ev1)

        // Repeated ticks within t1, stale t0, or null clock MUST NOT advance pendingCount to 2
        for (closeTime in listOf<Long?>(t1, t1, t0, null)) {
            val (repeatBar1, evRepeat) = tracker.update(
                symbol = "BTCUSDT",
                timeframe = "5m",
                rawStage = "EARLY BULL",
                crowdingRiskScore = 20,
                tradeabilityScore = 80,
                tradeabilityTier = "GOOD",
                price = 90_350.0,
                nowMs = t1 + 40_000L,
                latestClosedBarCloseTimeMs = closeTime
            )
            assertEquals("RANGEBOUND / ROTATION", repeatBar1.confirmedStage)
            assertEquals("EARLY BULL", repeatBar1.pendingStage)
            assertEquals(1, repeatBar1.pendingCount)
            assertNull(evRepeat)
        }

        // Distinct closed bar t2 -> commits EARLY BULL with polarityAgeBars = 0
        val (bar2, ev2) = tracker.update(
            symbol = "BTCUSDT",
            timeframe = "5m",
            rawStage = "EARLY BULL",
            crowdingRiskScore = 20,
            tradeabilityScore = 82,
            tradeabilityTier = "PREMIUM",
            price = 90_600.0,
            nowMs = t2 + 10_000L,
            latestClosedBarCloseTimeMs = t2
        )
        assertEquals("EARLY BULL", bar2.confirmedStage)
        assertNull(bar2.pendingStage)
        assertEquals(0, bar2.pendingCount)
        assertEquals(0, bar2.polarityAgeBars)
        assertNotNull(ev2)
        assertEquals("RANGEBOUND / ROTATION", ev2!!.fromStage)
        assertEquals("EARLY BULL", ev2.toStage)

        // Repeated tick within t2 MUST NOT increment polarityAgeBars
        val (bar2Repeat, ev2Repeat) = tracker.update(
            symbol = "BTCUSDT",
            timeframe = "5m",
            rawStage = "EARLY BULL",
            crowdingRiskScore = 20,
            tradeabilityScore = 82,
            tradeabilityTier = "PREMIUM",
            price = 90_650.0,
            nowMs = t2 + 45_000L,
            latestClosedBarCloseTimeMs = t2
        )
        assertEquals(0, bar2Repeat.polarityAgeBars)
        assertNull(ev2Repeat)
    }

    @Test
    fun bananaUsdtRegression_1BarBearSqueezeFastExit_includingDistributionOverride_chronologicalBullCycle_andCleanVeto() {
        val tracker = StageHysteresisTracker()
        val activeValt = ValtVolatilityState(
            targetVolPct = 1.5,
            highIntensityPct = 4.0,
            rawIntensityYardstick = 2.0,
            volScaleFactor = 1.0,
            latestRawMovePct = 1.2,
            isDeadMarket = false,
            isHighIntensity = false
        )
        val bullOi = Card6OiFlowRegimeState(
            activeRegime = "NEW LONGS",
            oiRegime20 = "NEW LONG EXPANSION",
            oiDelta20Pct = 3.5
        )
        val bullFlow = Card7OrderFlowRegimeState(
            activeRegime = "EXPANSIVE BUYING",
            deltaPct = 18.0,
            debugState = WyckoffDebugState(effortRatio = 1.5)
        )

        fun evaluateBar(
            barIdx: Int,
            nowOffsetMs: Long,
            struct: Int,
            tact: Int,
            inv: Int,
            crowd: Int,
            explicitRawStage: String? = null
        ) = run {
            val klines = klinesForClosedBar(barIdx)
            val nowMs = closedBarCloseMs(barIdx) + nowOffsetMs
            val latestClosedMs = closedBarCloseMs(barIdx)
            val (polarity, agePreview) = tracker.previewPolarityContext("BANANAUSDT", "5m", latestClosedMs)
            val candidate = explicitRawStage ?: FlowConsensusEngine.classifyCandidateStage(
                structuralDirectionScore = struct,
                tacticalDirectionScore = tact,
                inventoryScore = inv,
                crowdingRiskScore = crowd,
                polarityAgeBars = agePreview,
                currentPolarity = polarity
            )
            val card8 = Card8FlowConsensusState(
                structuralDirectionScore = struct,
                tacticalDirectionScore = tact,
                inventoryScore = inv,
                crowdingRiskScore = crowd,
                tradeabilityScore = 76,
                tradeabilityTier = "GOOD",
                campaignStage = candidate,
                invVsFlowBias = "STRONG BULLISH",
                consensusState = "STRONG BULLISH CONTINUATION"
            )
            ScannerEvaluator.buildRowState(
                symbol = "BANANAUSDT",
                timeframe = "5m",
                livePrice = 10.5,
                priceChange24hPct = 8.0,
                quoteVolume24h = 80_000_000.0,
                isPinned = false,
                card3 = Card3SmpeState(regimeLabel = "ACCUMULATION", capitalRatio = 2.0),
                card6 = bullOi,
                card7 = bullFlow,
                card8 = card8,
                valtState = activeValt,
                recentKlines = klines,
                hysteresisTracker = tracker,
                nowMs = nowMs
            )
        }

        // Bar 0: Starts in LATE-STAGE BEAR / SQUEEZE RISK with Crowd = 100
        val (row0, ev0) = evaluateBar(
            barIdx = 0,
            nowOffsetMs = 10_000L,
            struct = 20,
            tact = 20,
            inv = 25,
            crowd = 100,
            explicitRawStage = "LATE-STAGE BEAR / SQUEEZE RISK"
        )
        assertEquals("LATE-STAGE BEAR / SQUEEZE RISK", row0.confirmedStage)
        assertTrue(WarningFlag.SQUEEZE_RISK in row0.warningFlags)
        assertNull(ev0)

        // Same Bar 0 intra-bar tick flips S=70, T=100, Crowd=100 -> NO jump within same closed bar
        val (row0Intra, ev0Intra) = evaluateBar(
            barIdx = 0,
            nowOffsetMs = 45_000L,
            struct = 70,
            tact = 100,
            inv = 80,
            crowd = 100
        )
        assertEquals("LATE-STAGE BEAR / SQUEEZE RISK", row0Intra.confirmedStage)
        assertEquals(0, row0Intra.pendingCount)
        assertTrue(WarningFlag.SQUEEZE_RISK in row0Intra.warningFlags)
        assertFalse(row0Intra.cleanBullChecklist.isClean)
        assertFalse(row0Intra.isAPlusLongSignal)
        assertNull(ev0Intra)

        // Bar 1: Squeeze fast-exit when S=48, T=60, I=30 (<45 -> raw candidate is DISTRIBUTION!)
        // MUST override DISTRIBUTION and commit RANGEBOUND / ROTATION in 1 closed bar
        val (pol1, age1) = tracker.previewPolarityContext("BANANAUSDT", "5m", closedBarCloseMs(1))
        assertEquals(
            "DISTRIBUTION",
            FlowConsensusEngine.classifyCandidateStage(
                structuralDirectionScore = 48,
                tacticalDirectionScore = 60,
                inventoryScore = 30,
                crowdingRiskScore = 100,
                polarityAgeBars = age1,
                currentPolarity = pol1
            )
        )
        val (row1, ev1) = evaluateBar(barIdx = 1, nowOffsetMs = 10_000L, struct = 48, tact = 60, inv = 30, crowd = 100)
        assertEquals("RANGEBOUND / ROTATION", row1.confirmedStage)
        assertEquals(0, row1.polarityAgeBars)
        assertNotNull(ev1)
        assertEquals("LATE-STAGE BEAR / SQUEEZE RISK", ev1!!.fromStage)
        assertEquals("RANGEBOUND / ROTATION", ev1.toStage)
        assertTrue(WarningFlag.SQUEEZE_RISK in row1.warningFlags)
        assertFalse(row1.cleanBullChecklist.isClean)
        assertFalse(row1.isAPlusLongSignal)

        // Bar 2: Pending EARLY BULL (1/2)
        val (row2, ev2) = evaluateBar(barIdx = 2, nowOffsetMs = 10_000L, struct = 70, tact = 100, inv = 80, crowd = 100)
        assertEquals("RANGEBOUND / ROTATION", row2.confirmedStage)
        assertEquals("EARLY BULL", row2.pendingStage)
        assertEquals(1, row2.pendingCount)
        assertNull(ev2)
        assertTrue(WarningFlag.SQUEEZE_RISK in row2.warningFlags)

        // Bar 3: Commits EARLY BULL (NEVER jumps straight to ESTABLISHED or LATE-STAGE BULL), CLEAN & A+ vetoed
        val (row3, ev3) = evaluateBar(barIdx = 3, nowOffsetMs = 10_000L, struct = 70, tact = 100, inv = 80, crowd = 100)
        assertEquals("EARLY BULL", row3.confirmedStage)
        assertEquals(0, row3.polarityAgeBars)
        assertNotNull(ev3)
        assertEquals("RANGEBOUND / ROTATION", ev3!!.fromStage)
        assertEquals("EARLY BULL", ev3.toStage)
        assertTrue(WarningFlag.SQUEEZE_RISK in row3.warningFlags)
        assertFalse(row3.cleanBullChecklist.gate1Passed)
        assertFalse(row3.cleanBullChecklist.isClean)
        assertFalse(row3.isAPlusLongSignal)

        // Bar 4 (age = 1): Stays EARLY BULL
        val (row4, _) = evaluateBar(barIdx = 4, nowOffsetMs = 10_000L, struct = 70, tact = 100, inv = 80, crowd = 100)
        assertEquals("EARLY BULL", row4.confirmedStage)
        assertEquals(1, row4.polarityAgeBars)
        assertTrue(WarningFlag.SQUEEZE_RISK in row4.warningFlags)

        // Bar 5 (age = 2): Pending ESTABLISHED BULL (1/2), NOT LATE-STAGE BULL
        val (row5, _) = evaluateBar(barIdx = 5, nowOffsetMs = 10_000L, struct = 70, tact = 100, inv = 80, crowd = 100)
        assertEquals("EARLY BULL", row5.confirmedStage)
        assertEquals("ESTABLISHED BULL", row5.pendingStage)
        assertEquals(1, row5.pendingCount)
        assertEquals(2, row5.polarityAgeBars)
        assertTrue(WarningFlag.SQUEEZE_RISK in row5.warningFlags)

        // Bar 6 (age = 3): Commits ESTABLISHED BULL (still NOT LATE-STAGE BULL because age < 4)
        val (row6, ev6) = evaluateBar(barIdx = 6, nowOffsetMs = 10_000L, struct = 70, tact = 100, inv = 80, crowd = 100)
        assertEquals("ESTABLISHED BULL", row6.confirmedStage)
        assertEquals(3, row6.polarityAgeBars)
        assertNotNull(ev6)
        assertEquals("EARLY BULL", ev6!!.fromStage)
        assertEquals("ESTABLISHED BULL", ev6.toStage)
        assertTrue(WarningFlag.SQUEEZE_RISK in row6.warningFlags)

        // Bar 7 (age = 4): First bar where LATE-STAGE BULL is eligible -> pending (1/2)
        val (row7, ev7) = evaluateBar(barIdx = 7, nowOffsetMs = 10_000L, struct = 70, tact = 100, inv = 80, crowd = 100)
        assertEquals("ESTABLISHED BULL", row7.confirmedStage)
        assertEquals("LATE-STAGE BULL", row7.pendingStage)
        assertEquals(1, row7.pendingCount)
        assertEquals(4, row7.polarityAgeBars)
        assertNull(ev7)
        assertTrue(WarningFlag.SQUEEZE_RISK in row7.warningFlags)

        // Bar 8 (age = 5): Commits LATE-STAGE BULL after 2 closed bars at age >= 4
        val (row8, ev8) = evaluateBar(barIdx = 8, nowOffsetMs = 10_000L, struct = 70, tact = 100, inv = 80, crowd = 100)
        assertEquals("LATE-STAGE BULL", row8.confirmedStage)
        assertEquals(5, row8.polarityAgeBars)
        assertNotNull(ev8)
        assertEquals("ESTABLISHED BULL", ev8!!.fromStage)
        assertEquals("LATE-STAGE BULL", ev8.toStage)
        assertTrue(WarningFlag.SQUEEZE_RISK in row8.warningFlags)
    }

    @Test
    fun crowdingBoundaries_squeezeRiskAt60_cleanEarlyBullGate1VetoAt40_andAPlusSubsetClean() {
        val bullOi = Card6OiFlowRegimeState(
            activeRegime = "NEW LONGS",
            oiRegime20 = "NEW LONG EXPANSION",
            oiDelta20Pct = 2.0
        )
        val bullFlow = Card7OrderFlowRegimeState(
            activeRegime = "EXPANSIVE BUYING",
            deltaPct = 18.0,
            debugState = WyckoffDebugState(effortRatio = 1.5)
        )
        val valt = ValtVolatilityState(
            targetVolPct = 0.75,
            highIntensityPct = 1.5,
            rawIntensityYardstick = 1.2,
            volScaleFactor = 1.0,
            latestRawMovePct = 1.0,
            isDeadMarket = false,
            isHighIntensity = false
        )

        fun bullCard8(crowd: Int) = Card8FlowConsensusState(
            structuralDirectionScore = 85,
            tacticalDirectionScore = 80,
            inventoryScore = 80,
            crowdingRiskScore = crowd,
            tradeabilityScore = 75,
            tradeabilityTier = "GOOD",
            campaignStage = "EARLY BULL",
            invVsFlowBias = "STRONG BULLISH",
            consensusState = "STRONG BULLISH CONTINUATION"
        )

        // Crowd = 39 passes Gate 1 & CLEAN without SQUEEZE_RISK
        val c39 = bullCard8(39)
        val flags39 = ScannerEvaluator.computeWarningFlags(bullOi, bullFlow, c39, stageOverride = "EARLY BULL", valtState = valt)
        assertFalse(WarningFlag.SQUEEZE_RISK in flags39)
        val clean39 = ScannerEvaluator.evaluateCleanEarlyBull("EARLY BULL", bullOi, bullFlow, c39, flags39, valt)
        assertTrue(clean39.gate1Passed)
        assertTrue(clean39.isClean)

        // Crowd = 40..59 vetoes Gate 1 & CLEAN & A+ (A+ ⊆ CLEAN), without SQUEEZE_RISK
        for (crowd in listOf(40, 59)) {
            val c = bullCard8(crowd)
            val flags = ScannerEvaluator.computeWarningFlags(bullOi, bullFlow, c, stageOverride = "EARLY BULL", valtState = valt)
            assertFalse(WarningFlag.SQUEEZE_RISK in flags)
            val clean = ScannerEvaluator.evaluateCleanEarlyBull("EARLY BULL", bullOi, bullFlow, c, flags, valt)
            assertFalse("Gate 1 must veto Crowd=$crowd", clean.gate1Passed)
            assertFalse(clean.isClean)
            assertFalse(ScannerEvaluator.evaluateAPlusLongSignal("EARLY BULL", bullOi, bullFlow, c, flags, valt))
        }

        // Crowd >= 60 triggers SQUEEZE_RISK directly and vetoes Gate 1, Gate 3, CLEAN, and A+
        for (crowd in listOf(60, 100)) {
            val c = bullCard8(crowd)
            val flags = ScannerEvaluator.computeWarningFlags(bullOi, bullFlow, c, stageOverride = "EARLY BULL", valtState = valt)
            assertTrue("Expected SQUEEZE_RISK at Crowd=$crowd", WarningFlag.SQUEEZE_RISK in flags)
            val clean = ScannerEvaluator.evaluateCleanEarlyBull("EARLY BULL", bullOi, bullFlow, c, flags, valt)
            assertFalse(clean.gate1Passed)
            assertFalse(clean.gate3Passed)
            assertFalse(clean.isClean)
            assertFalse(ScannerEvaluator.evaluateAPlusLongSignal("EARLY BULL", bullOi, bullFlow, c, flags, valt))
        }
    }

    @Test
    fun bearSqueezeFastExit_triggersOnTacticalBounceAlone_andRequires2BarsWithoutSqueeze() {
        val tracker = StageHysteresisTracker()
        tracker.update(
            symbol = "WIFUSDT",
            timeframe = "5m",
            rawStage = "LATE-STAGE BEAR / SQUEEZE RISK",
            crowdingRiskScore = 85,
            tradeabilityScore = 60,
            tradeabilityTier = "CHOPPY",
            price = 2.0,
            nowMs = closedBarCloseMs(0) + 10_000L,
            latestClosedBarCloseTimeMs = closedBarCloseMs(0),
            structuralDirectionScore = 30,
            tacticalDirectionScore = 30
        )

        // Squeeze bounce on T > 55 even while S < 45 -> 1-bar fast-exit
        val (exited, evExit) = tracker.update(
            symbol = "WIFUSDT",
            timeframe = "5m",
            rawStage = "RANGEBOUND / ROTATION",
            crowdingRiskScore = 85,
            tradeabilityScore = 52,
            tradeabilityTier = "CHOPPY",
            price = 2.15,
            nowMs = closedBarCloseMs(1) + 10_000L,
            latestClosedBarCloseTimeMs = closedBarCloseMs(1),
            structuralDirectionScore = 38,
            tacticalDirectionScore = 58
        )
        assertEquals("RANGEBOUND / ROTATION", exited.confirmedStage)
        assertEquals(0, exited.polarityAgeBars)
        assertNotNull(evExit)

        // Without squeeze (S < 45 && T <= 55), exiting requires 2 closed bars
        val tracker2 = StageHysteresisTracker()
        tracker2.update(
            symbol = "DOGEUSDT",
            timeframe = "5m",
            rawStage = "LATE-STAGE BEAR / SQUEEZE RISK",
            crowdingRiskScore = 80,
            tradeabilityScore = 60,
            tradeabilityTier = "CHOPPY",
            price = 0.20,
            nowMs = closedBarCloseMs(0) + 10_000L,
            latestClosedBarCloseTimeMs = closedBarCloseMs(0),
            structuralDirectionScore = 35,
            tacticalDirectionScore = 40
        )
        val (pendingExit, evPending) = tracker2.update(
            symbol = "DOGEUSDT",
            timeframe = "5m",
            rawStage = "RANGEBOUND / ROTATION",
            crowdingRiskScore = 50,
            tradeabilityScore = 50,
            tradeabilityTier = "CHOPPY",
            price = 0.201,
            nowMs = closedBarCloseMs(1) + 10_000L,
            latestClosedBarCloseTimeMs = closedBarCloseMs(1),
            structuralDirectionScore = 40,
            tacticalDirectionScore = 50
        )
        assertEquals("LATE-STAGE BEAR / SQUEEZE RISK", pendingExit.confirmedStage)
        assertEquals("RANGEBOUND / ROTATION", pendingExit.pendingStage)
        assertEquals(1, pendingExit.pendingCount)
        assertNull(evPending)

        val (committedExit, evCommitted) = tracker2.update(
            symbol = "DOGEUSDT",
            timeframe = "5m",
            rawStage = "RANGEBOUND / ROTATION",
            crowdingRiskScore = 48,
            tradeabilityScore = 48,
            tradeabilityTier = "CHOPPY",
            price = 0.202,
            nowMs = closedBarCloseMs(2) + 10_000L,
            latestClosedBarCloseTimeMs = closedBarCloseMs(2),
            structuralDirectionScore = 42,
            tacticalDirectionScore = 52
        )
        assertEquals("RANGEBOUND / ROTATION", committedExit.confirmedStage)
        assertNotNull(evCommitted)
    }

    @Test
    fun bullExhaustion_fastExitsFromLateAndEstablishedBull_andIsBlockedWhenAgeBelow2OrNeutral() {
        // 1) From LATE-STAGE BULL -> commits BULL EXHAUSTION in 1 closed bar
        val lateTracker = StageHysteresisTracker()
        lateTracker.update("ETHUSDT", "5m", "LATE-STAGE BULL", 80, 65, "GOOD", 3500.0, closedBarCloseMs(0) + 10_000L, closedBarCloseMs(0))
        val (lateExhaust, evLate) = lateTracker.update("ETHUSDT", "5m", "BULL EXHAUSTION", 82, 55, "CHOPPY", 3480.0, closedBarCloseMs(1) + 10_000L, closedBarCloseMs(1))
        assertEquals("BULL EXHAUSTION", lateExhaust.confirmedStage)
        assertNotNull(evLate)
        assertEquals("LATE-STAGE BULL", evLate!!.fromStage)
        assertEquals("BULL EXHAUSTION", evLate.toStage)

        // 2) From ESTABLISHED BULL -> commits BULL EXHAUSTION in 1 closed bar
        val estabTracker = StageHysteresisTracker()
        estabTracker.update("SOLUSDT", "5m", "ESTABLISHED BULL", 55, 70, "GOOD", 200.0, closedBarCloseMs(0) + 10_000L, closedBarCloseMs(0))
        val (estabExhaust, evEstab) = estabTracker.update("SOLUSDT", "5m", "BULL EXHAUSTION", 85, 52, "CHOPPY", 198.0, closedBarCloseMs(1) + 10_000L, closedBarCloseMs(1))
        assertEquals("BULL EXHAUSTION", estabExhaust.confirmedStage)
        assertNotNull(evEstab)
        assertEquals("ESTABLISHED BULL", evEstab!!.fromStage)
        assertEquals("BULL EXHAUSTION", evEstab.toStage)

        // 3) Blocked when age < 2 (EARLY BULL at age = 1 in both classifier and tracker)
        val earlyTracker = StageHysteresisTracker()
        earlyTracker.update("AVAXUSDT", "5m", "EARLY BULL", 80, 65, "GOOD", 40.0, closedBarCloseMs(0) + 10_000L, closedBarCloseMs(0))
        val candidateAtAge1 = FlowConsensusEngine.classifyCandidateStage(
            structuralDirectionScore = 75,
            tacticalDirectionScore = 40,
            inventoryScore = 60,
            crowdingRiskScore = 85,
            polarityAgeBars = 1
        )
        assertNotEquals("BULL EXHAUSTION", candidateAtAge1)
        val (earlyBlocked, evBlocked) = earlyTracker.update("AVAXUSDT", "5m", "BULL EXHAUSTION", 85, 55, "CHOPPY", 39.5, closedBarCloseMs(1) + 10_000L, closedBarCloseMs(1))
        assertEquals("EARLY BULL", earlyBlocked.confirmedStage)
        assertNotEquals("BULL EXHAUSTION", earlyBlocked.pendingStage)
        assertNull(evBlocked)

        // 4) Completely blocked from NEUTRAL
        val neutralTracker = StageHysteresisTracker()
        neutralTracker.update("LINKUSDT", "5m", "RANGEBOUND / ROTATION", 80, 45, "CHOPPY", 18.0, closedBarCloseMs(0) + 10_000L, closedBarCloseMs(0))
        val (neutralBlocked, evNeutral) = neutralTracker.update("LINKUSDT", "5m", "BULL EXHAUSTION", 85, 45, "CHOPPY", 17.9, closedBarCloseMs(1) + 10_000L, closedBarCloseMs(1))
        assertEquals("RANGEBOUND / ROTATION", neutralBlocked.confirmedStage)
        assertNull(neutralBlocked.pendingStage)
        assertNull(evNeutral)
    }

    @Test
    fun directBullToBearBridge_distributionReset_andAgeAwareBearSubStage() {
        val tracker = StageHysteresisTracker()
        tracker.update("OPUSDT", "5m", "ESTABLISHED BULL", 30, 75, "GOOD", 2.5, closedBarCloseMs(0) + 10_000L, closedBarCloseMs(0))

        // Direct BEAR candidate from BULL bridges through RANGEBOUND / ROTATION (2 closed bars)
        val (b1, ev1) = tracker.update("OPUSDT", "5m", "LATE-STAGE BEAR / SQUEEZE RISK", 25, 70, "GOOD", 2.3, closedBarCloseMs(1) + 10_000L, closedBarCloseMs(1))
        assertEquals("ESTABLISHED BULL", b1.confirmedStage)
        assertEquals("RANGEBOUND / ROTATION", b1.pendingStage)
        assertNull(ev1)

        val (b2, ev2) = tracker.update("OPUSDT", "5m", "LATE-STAGE BEAR / SQUEEZE RISK", 25, 70, "GOOD", 2.25, closedBarCloseMs(2) + 10_000L, closedBarCloseMs(2))
        assertEquals("RANGEBOUND / ROTATION", b2.confirmedStage)
        assertEquals(0, b2.polarityAgeBars)
        assertNotNull(ev2)

        // From NEUTRAL, LATE-STAGE BEAR enters EARLY / ESTABLISHED BEAR (EARLY_BEAR) first
        tracker.update("OPUSDT", "5m", "LATE-STAGE BEAR / SQUEEZE RISK", 25, 72, "GOOD", 2.2, closedBarCloseMs(3) + 10_000L, closedBarCloseMs(3))
        val (b4, ev4) = tracker.update("OPUSDT", "5m", "LATE-STAGE BEAR / SQUEEZE RISK", 25, 72, "GOOD", 2.15, closedBarCloseMs(4) + 10_000L, closedBarCloseMs(4))
        assertEquals("EARLY / ESTABLISHED BEAR", b4.confirmedStage)
        assertEquals(BearSubStage.EARLY_BEAR, b4.confirmedBearSubStage)
        assertEquals(0, b4.polarityAgeBars)
        assertNotNull(ev4)

        // Age 1 with Crowd < 40 stays EARLY_BEAR
        val (b5, _) = tracker.update("OPUSDT", "5m", "EARLY / ESTABLISHED BEAR", 25, 72, "GOOD", 2.10, closedBarCloseMs(5) + 10_000L, closedBarCloseMs(5))
        assertEquals(BearSubStage.EARLY_BEAR, b5.confirmedBearSubStage)
        assertEquals(1, b5.polarityAgeBars)

        // Age >= 2 matures chronologically to ESTABLISHED_BEAR even with Crowd < 40
        tracker.update("OPUSDT", "5m", "EARLY / ESTABLISHED BEAR", 25, 72, "GOOD", 2.08, closedBarCloseMs(6) + 10_000L, closedBarCloseMs(6))
        val (b7, ev7) = tracker.update("OPUSDT", "5m", "EARLY / ESTABLISHED BEAR", 25, 72, "GOOD", 2.05, closedBarCloseMs(7) + 10_000L, closedBarCloseMs(7))
        assertEquals(BearSubStage.ESTABLISHED_BEAR, b7.confirmedBearSubStage)
        assertEquals(3, b7.polarityAgeBars)
        assertNotNull(ev7)
        assertEquals("EARLY BEAR", ev7!!.fromStage)
        assertEquals("ESTABLISHED BEAR", ev7.toStage)

        // BULL -> DISTRIBUTION resets polarityAgeBars = 0
        val distTracker = StageHysteresisTracker()
        distTracker.update("ARBUSDT", "5m", "ESTABLISHED BULL", 30, 75, "GOOD", 1.5, closedBarCloseMs(0) + 5_000L, closedBarCloseMs(0))
        distTracker.update("ARBUSDT", "5m", "DISTRIBUTION", 30, 50, "CHOPPY", 1.48, closedBarCloseMs(1) + 5_000L, closedBarCloseMs(1))
        val (distCommit, evDist) = distTracker.update("ARBUSDT", "5m", "DISTRIBUTION", 30, 50, "CHOPPY", 1.47, closedBarCloseMs(2) + 5_000L, closedBarCloseMs(2))
        assertEquals("DISTRIBUTION", distCommit.confirmedStage)
        assertEquals(0, distCommit.polarityAgeBars)
        assertNotNull(evDist)
    }

    @Test
    fun matureStages_cannotRegressBackwardsToEarly_andRemoveIsScopedPerSymbolTimeframe() {
        val lateTracker = StageHysteresisTracker()
        lateTracker.update("ETHUSDT", "5m", "LATE-STAGE BULL", 75, 65, "GOOD", 3500.0, closedBarCloseMs(0) + 5_000L, closedBarCloseMs(0))
        lateTracker.update("ETHUSDT", "5m", "EARLY BULL", 35, 72, "GOOD", 3510.0, closedBarCloseMs(1) + 5_000L, closedBarCloseMs(1))
        val (l2, evL2) = lateTracker.update("ETHUSDT", "5m", "EARLY BULL", 35, 72, "GOOD", 3520.0, closedBarCloseMs(2) + 5_000L, closedBarCloseMs(2))
        assertEquals("ESTABLISHED BULL", l2.confirmedStage)
        assertNotNull(evL2)

        val bearTracker = StageHysteresisTracker()
        bearTracker.update("DOGEUSDT", "5m", "LATE-STAGE BEAR / SQUEEZE RISK", 80, 60, "CHOPPY", 0.20, closedBarCloseMs(0) + 5_000L, closedBarCloseMs(0), 30, 30)
        bearTracker.update("DOGEUSDT", "5m", "EARLY / ESTABLISHED BEAR", 25, 70, "GOOD", 0.19, closedBarCloseMs(1) + 5_000L, closedBarCloseMs(1), 30, 30)
        val (br2, evBr2) = bearTracker.update("DOGEUSDT", "5m", "EARLY / ESTABLISHED BEAR", 25, 70, "GOOD", 0.18, closedBarCloseMs(2) + 5_000L, closedBarCloseMs(2), 30, 30)
        assertEquals("EARLY / ESTABLISHED BEAR", br2.confirmedStage)
        assertEquals(BearSubStage.ESTABLISHED_BEAR, br2.confirmedBearSubStage)
        assertNotNull(evBr2)

        // remove() clears only target (symbol, timeframe)
        val scoped = StageHysteresisTracker()
        scoped.update("BTCUSDT", "5m", "ESTABLISHED BULL", 30, 75, "GOOD", 90_000.0, closedBarCloseMs(0) + 5_000L, closedBarCloseMs(0))
        scoped.update("BTCUSDT", "15m", "ESTABLISHED BULL", 30, 75, "GOOD", 90_000.0, closedBarCloseMs(0) + 5_000L, closedBarCloseMs(0))
        scoped.remove("BTCUSDT", "5m")
        assertNull(scoped.getState("BTCUSDT", "5m"))
        assertNotNull(scoped.getState("BTCUSDT", "15m"))
        assertEquals(null to 0, scoped.previewPolarityContext("BTCUSDT", "5m", closedBarCloseMs(1)))
    }

    @Test
    fun deadMarket_isKeptSeparateFromConfirmedStage() {
        val tracker = StageHysteresisTracker()
        val deadValt = ValtVolatilityState(
            targetVolPct = 1.5,
            highIntensityPct = 4.0,
            rawIntensityYardstick = 0.6,
            volScaleFactor = 0.4,
            latestRawMovePct = 0.3,
            isDeadMarket = true,
            isHighIntensity = false
        )
        val bullCard8 = Card8FlowConsensusState(
            structuralDirectionScore = 82,
            tacticalDirectionScore = 76,
            inventoryScore = 75,
            crowdingRiskScore = 15,
            tradeabilityScore = 72,
            tradeabilityTier = "GOOD",
            campaignStage = "EARLY BULL",
            invVsFlowBias = "STRONG BULLISH",
            consensusState = "STRONG BULLISH CONTINUATION"
        )
        val (row, _) = ScannerEvaluator.buildRowState(
            symbol = "BTCUSDT",
            timeframe = "5m",
            livePrice = 90_000.0,
            priceChange24hPct = 0.8,
            quoteVolume24h = 2_000_000_000.0,
            isPinned = false,
            card3 = Card3SmpeState(regimeLabel = "ACCUMULATION", capitalRatio = 2.5),
            card6 = Card6OiFlowRegimeState(activeRegime = "NEW LONGS", oiRegime20 = "NEW LONG EXPANSION"),
            card7 = Card7OrderFlowRegimeState(activeRegime = "EXPANSIVE BUYING", deltaPct = 16.0),
            card8 = bullCard8,
            valtState = deadValt,
            recentKlines = klinesForClosedBar(0),
            hysteresisTracker = tracker,
            nowMs = closedBarCloseMs(0) + 10_000L
        )
        assertEquals("EARLY BULL", row.confirmedStage)
        assertTrue(row.valtState.isDeadMarket)
        assertTrue(WarningFlag.DEAD_MARKET in row.warningFlags)
        assertFalse(row.cleanBullChecklist.isClean)
    }

    @Test
    fun viewModelEvaluateSessionRow_wiresClosedBarClockPreviewPolarityAndSnapshotExposure() {
        val tracker = StageHysteresisTracker()
        val streakTracker = OiDeltaStreakTracker()
        val session = SymbolSession("BTCUSDT")

        fun makeBullBars(closedCount: Int, formingDelta: Double): List<KlineCandle> {
            val list = ArrayList<KlineCandle>(closedCount + 1)
            var price = 100.0
            for (i in 0 until closedCount) {
                val closeMs = closedBarCloseMs(i)
                val openMs = closeMs - BAR_5M_MS + 1L
                val open = price
                val close = price + 0.5
                price = close
                list.add(
                    KlineCandle(
                        openTime = openMs,
                        open = open,
                        high = close + 0.2,
                        low = open - 0.1,
                        close = close,
                        volume = 1_000.0,
                        closeTime = closeMs,
                        quoteVolume = 1_000.0 * close,
                        trades = 200L,
                        takerBuyBaseVolume = 700.0,
                        takerBuyQuoteVolume = 700.0 * close
                    )
                )
            }
            val formingClose = closedBarCloseMs(closedCount)
            val formingOpen = formingClose - BAR_5M_MS + 1L
            val buy = ((1_000.0 + formingDelta) / 2.0).coerceIn(0.0, 1_000.0)
            list.add(
                KlineCandle(
                    openTime = formingOpen,
                    open = price,
                    high = price + 0.6,
                    low = price - 0.1,
                    close = price + 0.5,
                    volume = 1_000.0,
                    closeTime = formingClose,
                    quoteVolume = 1_000.0 * (price + 0.5),
                    trades = 120L,
                    takerBuyBaseVolume = buy,
                    takerBuyQuoteVolume = buy * (price + 0.5)
                )
            )
            return list
        }

        val initialBars = makeBullBars(closedCount = 22, formingDelta = 300.0)
        session.updateTelemetry(
            timeframe = "5m",
            livePrice = initialBars.last().close,
            quoteVolume24h = 500_000_000.0,
            priceChange24hPct = 4.0,
            premiumIndex = PremiumIndexResponse("BTCUSDT", "111.0", "111.0", "0.0001", 0L),
            openInterestHist = initialBars.mapIndexed { idx, c ->
                OpenInterestHistResponse("BTCUSDT", (10_000.0 + idx * 100.0).toString(), ((10_000.0 + idx * 100.0) * c.close).toString(), c.closeTime)
            },
            globalLongShort = listOf(GlobalLongShortRatioResponse("BTCUSDT", "1.0", "0.5", "0.5", initialBars.last().closeTime)),
            topTraderPosition = listOf(
                TopTraderLongShortRatioResponse(
                    symbol = "BTCUSDT",
                    longShortRatio = "2.5",
                    longPosition = "0.71",
                    shortPosition = "0.29",
                    timestamp = initialBars.first().closeTime
                ),
                TopTraderLongShortRatioResponse(
                    symbol = "BTCUSDT",
                    longShortRatio = "3.0",
                    longPosition = "0.75",
                    shortPosition = "0.25",
                    timestamp = initialBars.last().closeTime
                )
            ),
            klines = initialBars,
            nowMs = closedBarCloseMs(21) + 15_000L
        )

        val row0 = TradingStudioViewModel.evaluateSessionRow(
            session = session,
            symbol = "BTCUSDT",
            tfStr = "5m",
            nowMs = closedBarCloseMs(21) + 15_000L,
            hysteresisTracker = tracker,
            oiStreakTracker = streakTracker
        )
        assertEquals("EARLY BULL", row0.confirmedStage)
        assertEquals(0, row0.polarityAgeBars)
        assertEquals(15, row0.card8.breakdown.cvdTrendPts)

        // Intra-bar forming-bar delta mutation on same closed bar MUST NOT change cvdTrendPts or advance age
        val mutatedForming = makeBullBars(closedCount = 22, formingDelta = -950.0)
        session.klines = mutatedForming
        val row0Intra = TradingStudioViewModel.evaluateSessionRow(
            session = session,
            symbol = "BTCUSDT",
            tfStr = "5m",
            nowMs = closedBarCloseMs(21) + 45_000L,
            hysteresisTracker = tracker,
            oiStreakTracker = streakTracker
        )
        assertEquals(15, row0Intra.card8.breakdown.cvdTrendPts)
        assertEquals(0, row0Intra.polarityAgeBars)

        // Advance 3 distinct closed bars -> polarityAgeBars progresses and exposes on TelemetrySnapshot
        for (step in 1..3) {
            val nextBars = makeBullBars(closedCount = 22 + step, formingDelta = 300.0)
            session.klines = nextBars
            session.livePrice = nextBars.last().close
            val rowNext = TradingStudioViewModel.evaluateSessionRow(
                session = session,
                symbol = "BTCUSDT",
                tfStr = "5m",
                nowMs = closedBarCloseMs(21 + step) + 15_000L,
                hysteresisTracker = tracker,
                oiStreakTracker = streakTracker
            )
            assertEquals(step, rowNext.polarityAgeBars)
            val snap = TelemetrySnapshot(
                capturedAtMs = closedBarCloseMs(21 + step) + 15_000L,
                decisionBarCloseTimeMs = closedBarCloseMs(21 + step),
                futuresDataPeriodUsed = "5m",
                closedCandle = nextBars[nextBars.lastIndex - 1],
                latestClosedIsLastCandle = false,
                hasWsTick = true,
                row = rowNext
            )
            assertEquals(step, snap.polarityAgeBars)
        }
    }

    @Test
    fun bearSubStageSplit_obeysTwoCycleDwell_andTimeframeClocksStayIsolated() {
        val tracker = StageHysteresisTracker()

        // Crowding crossing >= 40 at age < 2 requires 2-cycle dwell for EARLY_BEAR -> ESTABLISHED_BEAR
        val (s1, _) = tracker.update(
            symbol = "SOLUSDT",
            timeframe = "15m",
            rawStage = "EARLY / ESTABLISHED BEAR",
            crowdingRiskScore = 30,
            tradeabilityScore = 70,
            tradeabilityTier = "GOOD",
            price = 180.0,
            nowMs = 1_000L
        )
        assertEquals(BearSubStage.EARLY_BEAR, s1.confirmedBearSubStage)

        val (s2, ev2) = tracker.update(
            symbol = "SOLUSDT",
            timeframe = "15m",
            rawStage = "EARLY / ESTABLISHED BEAR",
            crowdingRiskScore = 45,
            tradeabilityScore = 66,
            tradeabilityTier = "GOOD",
            price = 178.0,
            nowMs = 2_000L
        )
        assertEquals(BearSubStage.EARLY_BEAR, s2.confirmedBearSubStage)
        assertEquals(BearSubStage.ESTABLISHED_BEAR, s2.pendingBearSubStage)
        assertNull(ev2)

        val (s3, ev3) = tracker.update(
            symbol = "SOLUSDT",
            timeframe = "15m",
            rawStage = "EARLY / ESTABLISHED BEAR",
            crowdingRiskScore = 48,
            tradeabilityScore = 65,
            tradeabilityTier = "GOOD",
            price = 177.0,
            nowMs = 3_000L
        )
        assertEquals(BearSubStage.ESTABLISHED_BEAR, s3.confirmedBearSubStage)
        assertNotNull(ev3)
        assertEquals("EARLY BEAR", ev3!!.fromStage)
        assertEquals("ESTABLISHED BEAR", ev3.toStage)

        // Independent closed-bar clocks per (symbol, timeframe)
        val iso = StageHysteresisTracker()
        val t0 = closedBarCloseMs(0)
        val t1 = closedBarCloseMs(1)
        val t2 = closedBarCloseMs(2)
        iso.update("BTCUSDT", "5m", "RANGEBOUND / ROTATION", 20, 50, "CHOPPY", 90_000.0, t0 + 5_000L, t0)
        iso.update("BTCUSDT", "15m", "RANGEBOUND / ROTATION", 20, 50, "CHOPPY", 90_000.0, t0 + 5_000L, t0)

        iso.update("BTCUSDT", "5m", "EARLY BULL", 20, 75, "GOOD", 90_500.0, t1 + 5_000L, t1)
        val (fiveMinCommit, ev5m) = iso.update("BTCUSDT", "5m", "EARLY BULL", 20, 78, "GOOD", 91_000.0, t2 + 5_000L, t2)
        assertEquals("EARLY BULL", fiveMinCommit.confirmedStage)
        assertNotNull(ev5m)

        // 15m clock is untouched at t0 until its own closed bar advances
        val (fifteenMinSame, ev15mSame) = iso.update("BTCUSDT", "15m", "EARLY BULL", 20, 78, "GOOD", 91_000.0, t0 + 120_000L, t0)
        assertEquals("RANGEBOUND / ROTATION", fifteenMinSame.confirmedStage)
        assertEquals(0, fifteenMinSame.pendingCount)
        assertNull(ev15mSame)
    }

    @Test
    fun viewModel_wsClosedBarResolveSettleMarginParityAndLiveRefreshGuards() {
        // Build 23 bars: bars 0..20 have vol=1000 & bull delta (+400),
        // bar 21 (just closed at closeMs(21)) has vol=5000 & huge bear delta (-4500),
        // bar 22 (open forming bar) has vol=9000 & huge bull delta (+8500).
        val bars = ArrayList<KlineCandle>(23)
        var price = 100.0
        for (i in 0..22) {
            val closeMs = closedBarCloseMs(i)
            val openMs = closeMs - BAR_5M_MS + 1L
            val vol = when (i) {
                21 -> 5_000.0
                22 -> 9_000.0
                else -> 1_000.0
            }
            val buy = when (i) {
                21 -> 250.0   // delta = -4500 (-90%)
                22 -> 8_750.0 // delta = +8500 (+94.4%)
                else -> 700.0 // delta = +400 (+40%)
            }
            val open = price
            val close = price + 0.5
            price = close
            bars.add(
                KlineCandle(
                    openTime = openMs,
                    open = open,
                    high = close + 0.2,
                    low = open - 0.1,
                    close = close,
                    volume = vol,
                    closeTime = closeMs,
                    quoteVolume = vol * close,
                    trades = 100L,
                    takerBuyBaseVolume = buy,
                    takerBuyQuoteVolume = buy * close
                )
            )
        }

        // 1) Inside 2,000ms settle window after bar 21 closes (nowMs = bar21.closeTime + 500ms):
        //    - Without WS confirmation, resolveEffectiveClosedCandle selects bar 20 (settled).
        //    - With WS confirmation (lastConfirmedClosedOpenTimeMs = bar21.openTime), it preserves bar 21!
        val settleWindowNowMs = bars[21].closeTime + 500L
        assertEquals(
            bars[20].openTime,
            TradingStudioViewModel.resolveEffectiveClosedCandle(bars, settleWindowNowMs, lastConfirmedClosedOpenTimeMs = null)?.openTime
        )
        assertEquals(
            bars[21].openTime,
            TradingStudioViewModel.resolveEffectiveClosedCandle(bars, settleWindowNowMs, lastConfirmedClosedOpenTimeMs = bars[21].openTime)?.openTime
        )

        // 2) Settle-margin parity in evaluateSessionRow(explicitClosedCandle = null) at bar21.closeTime + 500ms:
        //    ALL closed-bar metrics (cvdTrendPts, closedDeltaPct, closedEffortRatio, maxClosedEffortRatio20)
        //    MUST exclude unsettled bar 21 (vol=5000, effort=5.0x, delta=-90%) and evaluate through bar 20 (vol=1000, effort=1.0x, delta=+40%).
        val session = SymbolSession("BTCUSDT")
        session.updateTelemetry(
            timeframe = "5m",
            livePrice = bars.last().close,
            quoteVolume24h = 500_000_000.0,
            priceChange24hPct = 2.0,
            premiumIndex = PremiumIndexResponse("BTCUSDT", "111.0", "111.0", "0.0001", 0L),
            openInterestHist = bars.mapIndexed { idx, c ->
                OpenInterestHistResponse("BTCUSDT", (10_000.0 + idx * 100.0).toString(), ((10_000.0 + idx * 100.0) * c.close).toString(), c.closeTime)
            },
            globalLongShort = listOf(GlobalLongShortRatioResponse("BTCUSDT", "1.0", "0.5", "0.5", bars.last().closeTime)),
            topTraderPosition = listOf(
                TopTraderLongShortRatioResponse(
                    symbol = "BTCUSDT",
                    longShortRatio = "2.0",
                    longPosition = "0.67",
                    shortPosition = "0.33",
                    timestamp = bars.last().closeTime
                )
            ),
            klines = bars,
            nowMs = settleWindowNowMs
        )
        val rowUnsettled = TradingStudioViewModel.evaluateSessionRow(
            session = session,
            symbol = "BTCUSDT",
            tfStr = "5m",
            nowMs = settleWindowNowMs,
            hysteresisTracker = StageHysteresisTracker(),
            oiStreakTracker = OiDeltaStreakTracker(),
            explicitClosedCandle = null
        )
        assertEquals(15, rowUnsettled.card8.breakdown.cvdTrendPts)
        assertEquals(40.0, rowUnsettled.closedDeltaPct!!, 1e-3)
        assertEquals(1.0, rowUnsettled.closedEffortRatio!!, 1e-3)
        assertEquals(1.0, rowUnsettled.maxClosedEffortRatio20!!, 1e-3)

        // 3) Explicit closed bar pinning: evaluating explicitClosedCandle = bar21 even if nowMs jumped
        //    past bar22.closeTime + 10_000ms MUST stay strictly pinned to bar21 (must NOT leak bar22's vol=9000 / delta=+8500!)
        val rowPinnedBar21 = TradingStudioViewModel.evaluateSessionRow(
            session = session,
            symbol = "BTCUSDT",
            tfStr = "5m",
            nowMs = bars[22].closeTime + 10_000L,
            hysteresisTracker = StageHysteresisTracker(),
            oiStreakTracker = OiDeltaStreakTracker(),
            explicitClosedCandle = bars[21]
        )
        assertEquals(-90.0, rowPinnedBar21.closedDeltaPct!!, 1e-3)
        assertEquals(5.0, rowPinnedBar21.closedEffortRatio!!, 1e-3)
        assertEquals(5.0, rowPinnedBar21.maxClosedEffortRatio20!!, 1e-3)
        // Over bars 2..21: 19 * (+400) + (-4500) = +3100 over totalVol 24000 = +12.917% -> +12 pts
        // (if bar22 leaked, net would jump above +15% -> +15 pts and maxClosedEffortRatio20 would be 7.5x+)
        assertEquals(12, rowPinnedBar21.card8.breakdown.cvdTrendPts)

        // 4) Live buffer refresh guard rejects stale timeframe & loading state
        val snap5m = TelemetrySnapshot(
            capturedAtMs = settleWindowNowMs,
            decisionBarCloseTimeMs = bars[20].closeTime,
            futuresDataPeriodUsed = "5m",
            closedCandle = bars[20],
            latestClosedIsLastCandle = false,
            hasWsTick = true,
            row = rowUnsettled
        )
        assertFalse(
            TradingStudioViewModel.shouldRefreshActiveTelemetryBufferLive(
                isLoadingChart = true,
                activeSymbol = "BTCUSDT",
                activeTimeframe = "15m",
                targetSymbol = "BTCUSDT",
                targetTimeframe = "15m",
                cachedSnapshot = snap5m
            )
        )
        assertFalse(
            TradingStudioViewModel.shouldRefreshActiveTelemetryBufferLive(
                isLoadingChart = false,
                activeSymbol = "BTCUSDT",
                activeTimeframe = "15m",
                targetSymbol = "BTCUSDT",
                targetTimeframe = "15m",
                cachedSnapshot = snap5m
            )
        )
        assertTrue(
            TradingStudioViewModel.shouldRefreshActiveTelemetryBufferLive(
                isLoadingChart = false,
                activeSymbol = "BTCUSDT",
                activeTimeframe = "5m",
                targetSymbol = "BTCUSDT",
                targetTimeframe = "5m",
                cachedSnapshot = snap5m
            )
        )
    }
}
