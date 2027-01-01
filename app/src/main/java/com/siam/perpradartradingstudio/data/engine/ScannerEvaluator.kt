package com.siam.perpradartradingstudio.data.engine

import com.siam.perpradartradingstudio.data.model.BearSubStage
import com.siam.perpradartradingstudio.data.model.Card3SmpeState
import com.siam.perpradartradingstudio.data.model.Card6OiFlowRegimeState
import com.siam.perpradartradingstudio.data.model.Card7OrderFlowRegimeState
import com.siam.perpradartradingstudio.data.model.Card8FlowConsensusState
import com.siam.perpradartradingstudio.data.model.CleanGateChecklist
import com.siam.perpradartradingstudio.data.model.GateCheckItem
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.ScannerRowState
import com.siam.perpradartradingstudio.data.model.StageHysteresisState
import com.siam.perpradartradingstudio.data.model.StagePolarity
import com.siam.perpradartradingstudio.data.model.StageTransitionEvent
import com.siam.perpradartradingstudio.data.model.ValtVolatilityState
import com.siam.perpradartradingstudio.data.model.WarningFlag
import com.siam.perpradartradingstudio.data.model.stagePolarityOf
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class StageHysteresisTracker {
    private val states = HashMap<Pair<String, String>, StageHysteresisState>()
    private val eventIdCounter = AtomicLong(1L)

    @Synchronized
    fun clear() {
        states.clear()
    }

    @Synchronized
    fun remove(symbol: String, timeframe: String) {
        states.remove(symbol to timeframe)
    }

    @Synchronized
    fun getState(symbol: String, timeframe: String): StageHysteresisState? =
        states[symbol to timeframe]

    /**
     * Previews the active directional polarity and effective `polarityAgeBars` for the upcoming
     * closed bar without mutating tracker state. Used to feed chronological maturity into
     * `FlowConsensusEngine.evaluate(...)` before committing hysteresis.
     */
    @Synchronized
    fun previewPolarityContext(
        symbol: String,
        timeframe: String,
        latestClosedBarCloseTimeMs: Long?
    ): Pair<StagePolarity?, Int> {
        val existing = states[symbol to timeframe] ?: return null to 0
        val polarity = stagePolarityOf(existing.confirmedStage)
        if (polarity == StagePolarity.NEUTRAL) {
            return StagePolarity.NEUTRAL to 0
        }
        val isNewClosedBar = isDistinctNewClosedBar(
            existingLastCloseMs = existing.lastClosedBarCloseTimeMs,
            latestClosedBarCloseTimeMs = latestClosedBarCloseTimeMs
        )
        val effectiveAge = if (isNewClosedBar) {
            existing.polarityAgeBars + 1
        } else {
            existing.polarityAgeBars
        }
        return polarity to effectiveAge
    }

    @Synchronized
    fun update(
        symbol: String,
        timeframe: String,
        rawStage: String,
        crowdingRiskScore: Int,
        tradeabilityScore: Int,
        tradeabilityTier: String,
        price: Double,
        nowMs: Long = System.currentTimeMillis(),
        latestClosedBarCloseTimeMs: Long? = null,
        structuralDirectionScore: Int? = null,
        tacticalDirectionScore: Int? = null
    ): Pair<StageHysteresisState, StageTransitionEvent?> {
        val key = symbol to timeframe
        val existing = states[key]

        if (existing == null) {
            val initialBearSub = deriveBearSubStage(
                campaignStage = rawStage,
                crowdingRiskScore = crowdingRiskScore,
                polarityAgeBars = 0
            )
            val initial = StageHysteresisState(
                confirmedStage = rawStage,
                confirmedBearSubStage = initialBearSub,
                pendingStage = null,
                pendingBearSubStage = null,
                pendingCount = 0,
                polarityAgeBars = 0,
                lastClosedBarCloseTimeMs = latestClosedBarCloseTimeMs
            )
            states[key] = initial
            return initial to null
        }

        val isNewClosedBar = isDistinctNewClosedBar(
            existingLastCloseMs = existing.lastClosedBarCloseTimeMs,
            latestClosedBarCloseTimeMs = latestClosedBarCloseTimeMs
        )
        if (!isNewClosedBar) {
            return existing to null
        }

        val nextLastCloseMs = latestClosedBarCloseTimeMs ?: existing.lastClosedBarCloseTimeMs
        val currentPolarity = stagePolarityOf(existing.confirmedStage)
        val effectiveAgeBars = if (currentPolarity == StagePolarity.NEUTRAL) {
            0
        } else {
            existing.polarityAgeBars + 1
        }

        val isBearSqueezeExit = existing.confirmedStage == "LATE-STAGE BEAR / SQUEEZE RISK" &&
            ((structuralDirectionScore != null && structuralDirectionScore >= 45) ||
                (tacticalDirectionScore != null && tacticalDirectionScore > 55))

        val targetStage = resolveTargetStage(
            confirmedStage = existing.confirmedStage,
            rawStage = rawStage,
            effectiveAgeBars = effectiveAgeBars,
            isBearSqueezeExit = isBearSqueezeExit,
            hasClosedBarClock = latestClosedBarCloseTimeMs != null
        )
        val bearSubAgeForDerivation = if (currentPolarity == StagePolarity.BEAR) effectiveAgeBars else 0
        val targetBearSub = if (
            existing.confirmedStage == "LATE-STAGE BEAR / SQUEEZE RISK" &&
            targetStage == "EARLY / ESTABLISHED BEAR"
        ) {
            BearSubStage.ESTABLISHED_BEAR
        } else {
            deriveBearSubStage(
                campaignStage = targetStage,
                crowdingRiskScore = crowdingRiskScore,
                polarityAgeBars = bearSubAgeForDerivation
            )
        }

        val matchesConfirmed = targetStage == existing.confirmedStage &&
            targetBearSub == existing.confirmedBearSubStage

        if (matchesConfirmed) {
            val updated = existing.copy(
                pendingStage = null,
                pendingBearSubStage = null,
                pendingCount = 0,
                polarityAgeBars = effectiveAgeBars,
                lastClosedBarCloseTimeMs = nextLastCloseMs
            )
            states[key] = updated
            return updated to null
        }

        val isBullExhaustionFastExit = targetStage == "BULL EXHAUSTION" &&
            (existing.confirmedStage == "ESTABLISHED BULL" ||
                existing.confirmedStage == "LATE-STAGE BULL")
        val isBearSqueezeFastExit = existing.confirmedStage == "LATE-STAGE BEAR / SQUEEZE RISK" &&
            targetStage == "RANGEBOUND / ROTATION" &&
            isBearSqueezeExit
        val requiredBars = if (isBullExhaustionFastExit || isBearSqueezeFastExit) 1 else 2

        val matchesPending = targetStage == existing.pendingStage &&
            targetBearSub == existing.pendingBearSubStage
        val nextCount = if (matchesPending) existing.pendingCount + 1 else 1

        return if (nextCount >= requiredBars) {
            val fromLabel = formatStageLabel(existing.confirmedStage, existing.confirmedBearSubStage)
            val toLabel = formatStageLabel(targetStage, targetBearSub)
            val nextPolarity = stagePolarityOf(targetStage)
            val committedAgeBars = if (nextPolarity == StagePolarity.NEUTRAL || nextPolarity != currentPolarity) {
                0
            } else {
                effectiveAgeBars
            }
            val committed = StageHysteresisState(
                confirmedStage = targetStage,
                confirmedBearSubStage = targetBearSub,
                pendingStage = null,
                pendingBearSubStage = null,
                pendingCount = 0,
                polarityAgeBars = committedAgeBars,
                lastClosedBarCloseTimeMs = nextLastCloseMs
            )
            states[key] = committed
            val event = StageTransitionEvent(
                id = eventIdCounter.getAndIncrement(),
                timestampMs = nowMs,
                symbol = symbol,
                timeframe = timeframe,
                fromStage = fromLabel,
                toStage = toLabel,
                tradeabilityScore = tradeabilityScore,
                tradeabilityTier = tradeabilityTier,
                price = price
            )
            committed to event
        } else {
            val updated = existing.copy(
                pendingStage = targetStage,
                pendingBearSubStage = targetBearSub,
                pendingCount = nextCount,
                polarityAgeBars = effectiveAgeBars,
                lastClosedBarCloseTimeMs = nextLastCloseMs
            )
            states[key] = updated
            updated to null
        }
    }

    private fun isDistinctNewClosedBar(
        existingLastCloseMs: Long?,
        latestClosedBarCloseTimeMs: Long?
    ): Boolean = when {
        latestClosedBarCloseTimeMs == null && existingLastCloseMs == null -> true
        latestClosedBarCloseTimeMs == null -> false
        existingLastCloseMs == null -> true
        else -> latestClosedBarCloseTimeMs > existingLastCloseMs
    }

    private fun resolveTargetStage(
        confirmedStage: String,
        rawStage: String,
        effectiveAgeBars: Int,
        isBearSqueezeExit: Boolean,
        hasClosedBarClock: Boolean
    ): String {
        val fromPolarity = stagePolarityOf(confirmedStage)
        val rawPolarity = stagePolarityOf(rawStage)

        if (isBearSqueezeExit) {
            return "RANGEBOUND / ROTATION"
        }

        // Strict cross-polarity bridge: BEAR <-> BULL must step through NEUTRAL first
        if (fromPolarity == StagePolarity.BEAR && rawPolarity == StagePolarity.BULL) {
            return "RANGEBOUND / ROTATION"
        }
        if (fromPolarity == StagePolarity.BULL && rawPolarity == StagePolarity.BEAR) {
            return "RANGEBOUND / ROTATION"
        }

        // From NEUTRAL (RANGEBOUND / ROTATION or DISTRIBUTION): no same-side stage skipping
        if (fromPolarity == StagePolarity.NEUTRAL) {
            return when (rawStage) {
                "ESTABLISHED BULL", "LATE-STAGE BULL" -> "EARLY BULL"
                "BULL EXHAUSTION" -> confirmedStage
                "LATE-STAGE BEAR / SQUEEZE RISK" -> "EARLY / ESTABLISHED BEAR"
                else -> rawStage
            }
        }

        // Same-side BULL progression & age guards
        if (fromPolarity == StagePolarity.BULL && rawPolarity == StagePolarity.BULL) {
            // Mature bull stages cannot regress backwards into EARLY BULL without cycling through NEUTRAL
            if (rawStage == "EARLY BULL" && confirmedStage != "EARLY BULL") {
                return "ESTABLISHED BULL"
            }
            if (rawStage == "ESTABLISHED BULL" &&
                confirmedStage == "EARLY BULL" &&
                hasClosedBarClock &&
                effectiveAgeBars < 2
            ) {
                return "EARLY BULL"
            }
            if (rawStage == "BULL EXHAUSTION") {
                val maturedBull = confirmedStage == "ESTABLISHED BULL" ||
                    confirmedStage == "LATE-STAGE BULL"
                if (!maturedBull && effectiveAgeBars < 2) {
                    return "RANGEBOUND / ROTATION"
                }
            }
            if (rawStage == "LATE-STAGE BULL" && confirmedStage != "LATE-STAGE BULL") {
                if (effectiveAgeBars < 4) {
                    return if (confirmedStage == "ESTABLISHED BULL" || effectiveAgeBars >= 2) {
                        "ESTABLISHED BULL"
                    } else {
                        "EARLY BULL"
                    }
                }
                if (confirmedStage == "EARLY BULL") {
                    return "ESTABLISHED BULL"
                }
            }
        }

        // Same-side BEAR progression & age guard
        if (fromPolarity == StagePolarity.BEAR && rawPolarity == StagePolarity.BEAR) {
            if (rawStage == "LATE-STAGE BEAR / SQUEEZE RISK" &&
                confirmedStage != "LATE-STAGE BEAR / SQUEEZE RISK" &&
                effectiveAgeBars < 4
            ) {
                return "EARLY / ESTABLISHED BEAR"
            }
        }

        return rawStage
    }

    companion object {
        fun deriveBearSubStage(
            campaignStage: String,
            crowdingRiskScore: Int,
            polarityAgeBars: Int = 0
        ): BearSubStage {
            if (campaignStage != "EARLY / ESTABLISHED BEAR") return BearSubStage.NONE
            return if (polarityAgeBars < 2 && crowdingRiskScore < 40) {
                BearSubStage.EARLY_BEAR
            } else {
                BearSubStage.ESTABLISHED_BEAR
            }
        }

        fun formatStageLabel(stage: String, bearSub: BearSubStage): String =
            if (stage == "EARLY / ESTABLISHED BEAR" && bearSub != BearSubStage.NONE) {
                bearSub.label
            } else {
                stage
            }
    }
}

object ScannerEvaluator {

    fun computeWarningFlags(
        card6: Card6OiFlowRegimeState,
        card7: Card7OrderFlowRegimeState,
        card8: Card8FlowConsensusState,
        stageOverride: String = card8.campaignStage,
        valtState: ValtVolatilityState = ValtVolatilityState.activeDefault()
    ): List<WarningFlag> {
        val flags = mutableListOf<WarningFlag>()

        if (valtState.isDeadMarket) {
            flags.add(WarningFlag.DEAD_MARKET)
        }

        if (card8.tradeabilityScore <= 40) {
            flags.add(WarningFlag.LOW_TRADEABILITY)
        }

        val isLongTrap = card8.consensusState == "LONG TRAP" ||
            card8.intentState == "BULL TRAP FORMING" ||
            card7.activeRegime == "LONG TRAP" ||
            (card6.activeRegime == "NEW LONGS" && card7.deltaPct <= -3.0)
        if (isLongTrap) {
            flags.add(WarningFlag.LONG_TRAP)
        }

        val isSqueezeRisk = stageOverride == "LATE-STAGE BEAR / SQUEEZE RISK" ||
            stageOverride == "LATE-STAGE BULL" ||
            card8.crowdingRiskScore >= 60 ||
            card8.consensusState in listOf("SHORT SQUEEZE", "CAPITULATION REVERSAL") ||
            (card8.consensusState == "SHORT TRAP" && stageOverride != "EARLY BULL") ||
            card8.intentState == "SHORT SQUEEZE" ||
            (card6.exitClassification.isApplicable &&
                card6.exitClassification.classification == "SHORT SQUEEZE")
        if (isSqueezeRisk) {
            flags.add(WarningFlag.SQUEEZE_RISK)
        }

        if (card8.isLeveragedStandoff) {
            flags.add(WarningFlag.LEVERAGED_STANDOFF)
        }

        return flags
    }

    @Suppress("UNUSED_PARAMETER")
    fun isValtVolatilityGatePassed(
        valtState: ValtVolatilityState,
        timeframe: String = "5m"
    ): Boolean = !valtState.isDeadMarket && valtState.volScaleFactor >= 1.0

    fun evaluateCleanEarlyBull(
        confirmedStage: String,
        card6: Card6OiFlowRegimeState,
        card7: Card7OrderFlowRegimeState,
        card8: Card8FlowConsensusState,
        warningFlags: List<WarningFlag>,
        valtState: ValtVolatilityState = ValtVolatilityState.activeDefault(),
        timeframe: String = "5m"
    ): CleanGateChecklist {
        val gate1 = confirmedStage == "EARLY BULL" && card8.crowdingRiskScore < 40
        val gate1Detail = "Stage=$confirmedStage | Struct ${card8.structuralDirectionScore} (>55), " +
            "Tact ${card8.tacticalDirectionScore} (>=55), Crowd ${card8.crowdingRiskScore} (<40)"

        val oiFreshBull = card6.activeRegime == "NEW LONGS" || card6.oiRegime20 == "NEW LONG EXPANSION"
        val notSqueezeExit = card6.activeRegime != "SHORT EXIT" && card6.oiRegime20 != "SHORT COVERING RALLY"
        val flowBull = card7.activeRegime in listOf(
            "EXPANSIVE BUYING",
            "THIN-ASK DRIFT",
            "BID ABSORPTION",
            "SHORT TRAP"
        )
        val tradeable = card8.tradeabilityScore >= 61
        val gate2 = oiFreshBull && notSqueezeExit && flowBull && tradeable
        val gate2Detail = "OI: ${card6.activeRegime} / ${card6.oiRegime20} (${formatSignedPct(card6.oiDeltaPercent)}), " +
            "Flow: ${card7.activeRegime} (${"%.2f".format(Locale.US, card7.debugState.effortRatio)}x), " +
            "Trade: ${card8.tradeabilityScore} (${card8.tradeabilityTier})"

        val noStandoff = !card8.isLeveragedStandoff
        val noTraps = WarningFlag.LONG_TRAP !in warningFlags && WarningFlag.SQUEEZE_RISK !in warningFlags
        val invClean = card8.inventoryScore >= 50 &&
            card8.invVsFlowBias != "BEARISH" &&
            card8.invVsFlowBias != "STRONG BEARISH"
        val valtPassed = isValtVolatilityGatePassed(valtState, timeframe)
        val gate3 = noStandoff && noTraps && invClean && valtPassed
        val gate3Detail = "Standoff=${card8.isLeveragedStandoff}, LongTrap=${WarningFlag.LONG_TRAP in warningFlags}, " +
            "SqueezeRisk=${WarningFlag.SQUEEZE_RISK in warningFlags}, Inv=${card8.inventoryScore} (${card8.invVsFlowBias}), " +
            "VolScale=${"%.2f".format(Locale.US, valtState.volScaleFactor)}x, " +
            "Raw=${"%.2f".format(Locale.US, valtState.rawIntensityYardstick)}%, " +
            "Active Range=${"%.2f".format(Locale.US, valtState.targetVolPct)}%..${"%.2f".format(Locale.US, valtState.highIntensityPct)}%, " +
            "HighInt=${valtState.isHighIntensity}"

        return CleanGateChecklist(
            isClean = gate1 && gate2 && gate3,
            gate1Passed = gate1,
            gate2Passed = gate2,
            gate3Passed = gate3,
            gates = listOf(
                GateCheckItem("Gate 1: V5 Early Bull Stage", gate1, gate1Detail),
                GateCheckItem("Gate 2: Fresh Longs + Flow + Trade>=61", gate2, gate2Detail),
                GateCheckItem("Gate 3: Clean Risk & Volatility Gate", gate3, gate3Detail)
            )
        )
    }

    fun evaluateCleanEarlyBear(
        confirmedStage: String,
        confirmedBearSubStage: BearSubStage,
        card6: Card6OiFlowRegimeState,
        card7: Card7OrderFlowRegimeState,
        card8: Card8FlowConsensusState,
        warningFlags: List<WarningFlag>,
        valtState: ValtVolatilityState = ValtVolatilityState.activeDefault(),
        timeframe: String = "5m"
    ): CleanGateChecklist {
        val gate1 = confirmedStage == "EARLY / ESTABLISHED BEAR" && confirmedBearSubStage == BearSubStage.EARLY_BEAR
        val gate1Detail = "Stage=$confirmedStage (${confirmedBearSubStage.label}) | Struct ${card8.structuralDirectionScore} (<45), " +
            "Tact ${card8.tacticalDirectionScore} (<=45), Crowd ${card8.crowdingRiskScore} (<40)"

        val oiFreshBear = card6.activeRegime == "NEW SHORTS" || card6.oiRegime20 == "NEW SHORT EXPANSION"
        val notLiqFlush = card6.activeRegime != "LONG EXIT" && card6.oiRegime20 != "LONG LIQUIDATION CASCADE"
        val flowBear = card7.activeRegime in listOf(
            "EXPANSIVE SELLING",
            "THIN-BID DROP",
            "ASK ABSORPTION",
            "LONG TRAP"
        )
        val tradeable = card8.tradeabilityScore >= 61
        val gate2 = oiFreshBear && notLiqFlush && flowBear && tradeable
        val gate2Detail = "OI: ${card6.activeRegime} / ${card6.oiRegime20} (${formatSignedPct(card6.oiDeltaPercent)}), " +
            "Flow: ${card7.activeRegime} (${"%.2f".format(Locale.US, card7.debugState.effortRatio)}x), " +
            "Trade: ${card8.tradeabilityScore} (${card8.tradeabilityTier})"

        val noStandoff = !card8.isLeveragedStandoff
        val noSqueezeOrShortTrap = WarningFlag.SQUEEZE_RISK !in warningFlags &&
            card8.consensusState != "SHORT TRAP" &&
            card7.activeRegime != "SHORT TRAP"
        val invClean = card8.inventoryScore <= 50 &&
            card8.invVsFlowBias != "BULLISH" &&
            card8.invVsFlowBias != "STRONG BULLISH"
        val valtPassed = isValtVolatilityGatePassed(valtState, timeframe)
        val gate3 = noStandoff && noSqueezeOrShortTrap && invClean && valtPassed
        val gate3Detail = "Standoff=${card8.isLeveragedStandoff}, SqueezeRisk=${WarningFlag.SQUEEZE_RISK in warningFlags}, " +
            "ShortTrap=${card8.consensusState == "SHORT TRAP" || card7.activeRegime == "SHORT TRAP"}, " +
            "Inv=${card8.inventoryScore} (${card8.invVsFlowBias}), " +
            "VolScale=${"%.2f".format(Locale.US, valtState.volScaleFactor)}x, " +
            "Raw=${"%.2f".format(Locale.US, valtState.rawIntensityYardstick)}%, " +
            "Active Range=${"%.2f".format(Locale.US, valtState.targetVolPct)}%..${"%.2f".format(Locale.US, valtState.highIntensityPct)}%, " +
            "HighInt=${valtState.isHighIntensity}"

        return CleanGateChecklist(
            isClean = gate1 && gate2 && gate3,
            gate1Passed = gate1,
            gate2Passed = gate2,
            gate3Passed = gate3,
            gates = listOf(
                GateCheckItem("Gate 1: V5 Early Bear Stage", gate1, gate1Detail),
                GateCheckItem("Gate 2: Fresh Shorts + Flow + Trade>=61", gate2, gate2Detail),
                GateCheckItem("Gate 3: Clean Risk & Volatility Gate", gate3, gate3Detail)
            )
        )
    }

    fun isNearEarlyBull(
        confirmedStage: String,
        card8: Card8FlowConsensusState,
        warningFlags: List<WarningFlag>
    ): Boolean {
        if (confirmedStage == "EARLY BULL") return false
        if (card8.crowdingRiskScore >= 45) return false
        if (card8.tradeabilityScore < 41) return false
        if (WarningFlag.LONG_TRAP in warningFlags) return false

        val s = card8.structuralDirectionScore
        val t = card8.tacticalDirectionScore
        val c = card8.crowdingRiskScore

        return (s in 50..55 && t >= 52) ||
            (s > 55 && t in 48..54) ||
            (s > 55 && t >= 55 && c in 40..44)
    }

    fun evaluateAPlusLongSignal(
        confirmedStage: String,
        card6: Card6OiFlowRegimeState,
        card7: Card7OrderFlowRegimeState,
        card8: Card8FlowConsensusState,
        warningFlags: List<WarningFlag>,
        valtState: ValtVolatilityState = ValtVolatilityState.activeDefault()
    ): Boolean {
        val passesOiParticipation =
            (card6.activeRegime == "NEW LONGS" && card6.oiDelta20Pct >= 1.0) ||
                (card6.oiRegime20 == "NEW LONG EXPANSION" &&
                    card6.activeRegime in A_PLUS_LONG_PATH_B_REGIMES &&
                    card6.oiDelta20Pct >= 2.0 &&
                    card8.inventoryScore >= 90 &&
                    card8.tradeabilityScore >= 90)

        return confirmedStage == "EARLY BULL" &&
            card8.structuralDirectionScore >= 80 &&
            card8.tacticalDirectionScore >= 70 &&
            card8.inventoryScore >= 70 &&
            card8.tradeabilityScore >= 70 &&
            card8.crowdingRiskScore <= 35 &&
            passesOiParticipation &&
            card7.activeRegime in A_PLUS_LONG_FLOW_REGIMES &&
            !valtState.isDeadMarket &&
            valtState.volScaleFactor >= 1.0 &&
            valtState.rawIntensityYardstick >= 0.75 &&
            !card8.isLeveragedStandoff &&
            WarningFlag.LONG_TRAP !in warningFlags &&
            WarningFlag.SQUEEZE_RISK !in warningFlags &&
            valtState.latestRawMovePct <= 2.0
    }

    fun evaluateAPlusShortSignal(
        confirmedStage: String,
        confirmedBearSubStage: BearSubStage,
        card6: Card6OiFlowRegimeState,
        card7: Card7OrderFlowRegimeState,
        card8: Card8FlowConsensusState,
        warningFlags: List<WarningFlag>,
        valtState: ValtVolatilityState = ValtVolatilityState.activeDefault()
    ): Boolean {
        val passesOiParticipation =
            (card6.activeRegime == "NEW SHORTS" && card6.oiDelta20Pct >= 1.0) ||
                (card6.oiRegime20 == "NEW SHORT EXPANSION" &&
                    card6.activeRegime in A_PLUS_SHORT_PATH_B_REGIMES &&
                    card6.oiDelta20Pct >= 2.0 &&
                    card8.inventoryScore <= 10 &&
                    card8.tradeabilityScore >= 90)

        return confirmedStage == "EARLY / ESTABLISHED BEAR" &&
            confirmedBearSubStage == BearSubStage.EARLY_BEAR &&
            card8.structuralDirectionScore <= 20 &&
            card8.tacticalDirectionScore <= 30 &&
            card8.inventoryScore <= 30 &&
            card8.tradeabilityScore >= 70 &&
            card8.crowdingRiskScore <= 35 &&
            passesOiParticipation &&
            card7.activeRegime in A_PLUS_SHORT_FLOW_REGIMES &&
            !valtState.isDeadMarket &&
            valtState.volScaleFactor >= 1.0 &&
            valtState.rawIntensityYardstick >= 0.75 &&
            !card8.isLeveragedStandoff &&
            WarningFlag.SQUEEZE_RISK !in warningFlags &&
            card8.consensusState != "SHORT TRAP" &&
            valtState.latestRawMovePct <= 2.0
    }

    private val A_PLUS_LONG_PATH_B_REGIMES = setOf("NEW LONGS", "NEUTRAL")

    private val A_PLUS_SHORT_PATH_B_REGIMES = setOf("NEW SHORTS", "NEUTRAL")

    private val A_PLUS_LONG_FLOW_REGIMES = setOf(
        "THIN-ASK DRIFT",
        "EXPANSIVE BUYING",
        "SHORT TRAP"
    )

    private val A_PLUS_SHORT_FLOW_REGIMES = setOf(
        "THIN-BID DROP",
        "EXPANSIVE SELLING",
        "LONG TRAP"
    )

    fun buildRowState(
        symbol: String,
        timeframe: String,
        livePrice: Double,
        activeCandleOpen: Double = 0.0,
        priceChange24hPct: Double,
        quoteVolume24h: Double,
        isPinned: Boolean,
        card3: Card3SmpeState,
        card6: Card6OiFlowRegimeState,
        card7: Card7OrderFlowRegimeState,
        card8: Card8FlowConsensusState,
        valtState: ValtVolatilityState = ValtVolatilityState.activeDefault(),
        recentKlines: List<KlineCandle> = emptyList(),
        hysteresisTracker: StageHysteresisTracker,
        nowMs: Long = System.currentTimeMillis(),
        latestClosedBarCloseTimeMs: Long? = TelemetryDerivedMetrics.selectLatestClosedCandle(
            klines = recentKlines,
            effectiveCapturedAtMs = nowMs,
            closeSettleMarginMs = TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
        )?.closeTime
    ): Pair<ScannerRowState, StageTransitionEvent?> {
        val (hyst, transition) = hysteresisTracker.update(
            symbol = symbol,
            timeframe = timeframe,
            rawStage = card8.campaignStage,
            crowdingRiskScore = card8.crowdingRiskScore,
            tradeabilityScore = card8.tradeabilityScore,
            tradeabilityTier = card8.tradeabilityTier,
            price = livePrice,
            nowMs = nowMs,
            latestClosedBarCloseTimeMs = latestClosedBarCloseTimeMs,
            structuralDirectionScore = card8.structuralDirectionScore,
            tacticalDirectionScore = card8.tacticalDirectionScore
        )

        val warningFlags = computeWarningFlags(
            card6 = card6,
            card7 = card7,
            card8 = card8,
            stageOverride = hyst.confirmedStage,
            valtState = valtState
        )
        val cleanBull = evaluateCleanEarlyBull(
            confirmedStage = hyst.confirmedStage,
            card6 = card6,
            card7 = card7,
            card8 = card8,
            warningFlags = warningFlags,
            valtState = valtState,
            timeframe = timeframe
        )
        val cleanBear = evaluateCleanEarlyBear(
            confirmedStage = hyst.confirmedStage,
            card6 = card6,
            card7 = card7,
            card8 = card8,
            warningFlags = warningFlags,
            valtState = valtState,
            timeframe = timeframe,
            confirmedBearSubStage = hyst.confirmedBearSubStage
        )
        val nearEarlyBull = isNearEarlyBull(
            confirmedStage = hyst.confirmedStage,
            card8 = card8,
            warningFlags = warningFlags
        )
        val isAPlusLong = evaluateAPlusLongSignal(
            confirmedStage = hyst.confirmedStage,
            card6 = card6,
            card7 = card7,
            card8 = card8,
            warningFlags = warningFlags,
            valtState = valtState
        )
        val isAPlusShort = evaluateAPlusShortSignal(
            confirmedStage = hyst.confirmedStage,
            confirmedBearSubStage = hyst.confirmedBearSubStage,
            card6 = card6,
            card7 = card7,
            card8 = card8,
            warningFlags = warningFlags,
            valtState = valtState
        )

        val row = ScannerRowState(
            symbol = symbol,
            timeframe = timeframe,
            livePrice = livePrice,
            activeCandleOpen = activeCandleOpen,
            priceChange24hPct = priceChange24hPct,
            quoteVolume24h = quoteVolume24h,
            isPinned = isPinned,
            card3 = card3,
            card6 = card6,
            card7 = card7,
            card8 = card8,
            valtState = valtState,
            confirmedStage = hyst.confirmedStage,
            confirmedBearSubStage = hyst.confirmedBearSubStage,
            pendingStage = hyst.pendingStage,
            pendingBearSubStage = hyst.pendingBearSubStage,
            pendingCount = hyst.pendingCount,
            polarityAgeBars = hyst.polarityAgeBars,
            warningFlags = warningFlags,
            isChoppy = card8.tradeabilityScore in 41..60,
            cleanBullChecklist = cleanBull,
            cleanBearChecklist = cleanBear,
            isAPlusLongSignal = isAPlusLong,
            isAPlusShortSignal = isAPlusShort,
            isNearEarlyBull = nearEarlyBull,
            recentKlines = recentKlines,
            updatedAtMs = nowMs
        )
        return row to transition
    }

    private fun formatSignedPct(value: Double): String =
        "${if (value >= 0) "+" else ""}${"%.2f".format(Locale.US, value)}%"
}
