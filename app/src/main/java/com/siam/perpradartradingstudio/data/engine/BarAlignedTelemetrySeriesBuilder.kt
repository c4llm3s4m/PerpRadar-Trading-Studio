package com.siam.perpradartradingstudio.data.engine

import com.siam.perpradartradingstudio.data.model.AlignedPaneBar
import com.siam.perpradartradingstudio.data.model.ChartIndicatorBundle
import com.siam.perpradartradingstudio.data.model.GlobalLongShortRatioResponse
import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.OpenInterestHistResponse
import com.siam.perpradartradingstudio.data.model.PremiumIndexResponse
import com.siam.perpradartradingstudio.data.model.TopTraderLongShortRatioResponse
import com.siam.perpradartradingstudio.data.model.ValtMoveMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Builds bar-for-bar synchronized Pane 1/2/3 chart series aligned strictly by bar timestamp
 * using Binance klines + openInterestHist + topTraderPosition + globalLongShort + premiumIndex.
 *
 * Historical closed bars are replayed chronologically through a fresh local [StageHysteresisTracker]
 * with V5.2 causal scoring and closed-bar CVD slope so Pane 1 regime shading matches live V5.2
 * stage progression without overwriting [AlignedPaneBar.confirmedStage] on low-volatility dead
 * market bars.
 */
object BarAlignedTelemetrySeriesBuilder {

    private const val HISTORICAL_REPLAY_SYMBOL = "__HISTORICAL_SERIES__"

    private val bullOfRegimes = setOf(
        "EXPANSIVE BUYING",
        "ASK ABSORPTION",
        "SHORT TRAP",
        "THIN-ASK DRIFT"
    )

    private val bearOfRegimes = setOf(
        "EXPANSIVE SELLING",
        "BID ABSORPTION",
        "LONG TRAP",
        "THIN-BID DROP"
    )

    private data class SmpeHistSnap(
        val longPct: Double,
        val shortPct: Double,
        val price: Double,
        val totalNotionalOi: Double
    )

    fun build(
        candles: List<KlineCandle>,
        timeframe: String,
        openInterestHist: List<OpenInterestHistResponse>,
        topTraderPosition: List<TopTraderLongShortRatioResponse>,
        globalLongShort: List<GlobalLongShortRatioResponse>,
        premiumIndex: PremiumIndexResponse?,
        latestConfirmedStage: String,
        latestIsChoppy: Boolean,
        settings: IndicatorSettings = IndicatorSettings(),
        latestPolarityAgeBars: Int = 0,
        latestStructuralScore: Int? = null,
        latestTacticalScore: Int? = null,
        latestInventoryScore: Int? = null,
        latestCrowdingScore: Int? = null,
        latestTradeabilityScore: Int? = null
    ): ChartIndicatorBundle {
        if (candles.isEmpty()) return ChartIndicatorBundle()

        val sortedCandles = candles.sortedBy { it.openTime }
        val safeSettings = settings.validated()
        val ravv = RavvEngine.evaluate(sortedCandles, safeSettings)
        val rawIntensity = RawIntensityEngine.evaluate(sortedCandles, safeSettings)
        val tsi = TsiEngine.evaluate(sortedCandles, openInterestHist, safeSettings, timeframe = timeframe)

        val sortedOi = openInterestHist.filter { it.timestamp > 0L && it.oiContractsDouble > 0.0 }.sortedBy { it.timestamp }
        val sortedTop = topTraderPosition.filter { it.timestamp > 0L }.sortedBy { it.timestamp }
        val sortedGlobal = globalLongShort.filter { it.timestamp > 0L }.sortedBy { it.timestamp }

        val oiAtBar = TsiEngine.alignSeriesBackward(sortedCandles, sortedOi, { it.timestamp }) { it.oiContractsDouble }
        val oiNotionalAtBar = TsiEngine.alignSeriesBackward(sortedCandles, sortedOi, { it.timestamp }) { it.oiNotionalDouble }
        val topLongAtBar = TsiEngine.alignSeriesBackward(sortedCandles, sortedTop, { it.timestamp }) { it.effectiveLong }
        val topShortAtBar = TsiEngine.alignSeriesBackward(sortedCandles, sortedTop, { it.timestamp }) { it.effectiveShort }
        val topRatioAtBar = TsiEngine.alignSeriesBackward(sortedCandles, sortedTop, { it.timestamp }) { it.ratioDouble }
        val globalLsAtBar = TsiEngine.alignSeriesBackward(sortedCandles, sortedGlobal, { it.timestamp }) { it.ratioDouble }

        val valtSpec = ValtEngine.defaultSpecForTimeframe(timeframe)
        val valtRawMoves = sortedCandles.map { ValtEngine.rawMovePct(it, ValtMoveMode.BODY_ONLY) }
        val valtSma20 = WilderDmi.sma(valtRawMoves, ValtEngine.VALT_PERIOD)
        val volSma20 = WilderDmi.sma(sortedCandles.map { it.volume }, 20)
        val wyckoffThresholds = OrderFlowWyckoffEngine.getThresholds(timeframe)

        val fundingPct = (premiumIndex?.fundingRateDouble ?: 0.0) * 100.0
        val basisPct = premiumIndex?.let {
            if (it.indexPriceDouble > 0.0) ((it.markPriceDouble - it.indexPriceDouble) / it.indexPriceDouble) * 100.0 else 0.0
        } ?: 0.0

        val localTracker = StageHysteresisTracker()
        val ofHistory = ArrayList<Pair<String, Double>>(sortedCandles.size)
        val dirEffHistory = ArrayList<Double>(sortedCandles.size)
        val smpeSnapshots = ArrayList<SmpeHistSnap>(sortedCandles.size)
        var firstNonNullOi: Double? = null
        var runningVolSum = 0.0

        val aligned = ArrayList<AlignedPaneBar>(sortedCandles.size)
        for (i in sortedCandles.indices) {
            val c = sortedCandles[i]
            val safeVol = if (c.volume.isFinite() && c.volume >= 0.0) c.volume else 0.0
            runningVolSum += safeVol
            if (i >= 20) {
                val droppedVol = sortedCandles[i - 20].volume
                runningVolSum -= if (droppedVol.isFinite() && droppedVol >= 0.0) droppedVol else 0.0
            }
            val trailingVolAvg = (runningVolSum / (i + 1).coerceAtMost(20).toDouble()).coerceAtLeast(0.0)

            val oiCur = oiAtBar[i]
            if (firstNonNullOi == null && oiCur != null && oiCur > 0.0) {
                firstNonNullOi = oiCur
            }
            val oiPrev1 = if (i >= 1) oiAtBar[i - 1] else null
            val oiPrev20 = if (i >= 20) oiAtBar[i - 20] else null

            val oiDeltaPct = if (oiCur != null && oiPrev1 != null && oiPrev1 > 0.0) {
                ((oiCur - oiPrev1) / oiPrev1) * 100.0
            } else null
            val oiDelta20Pct = if (oiCur != null && oiPrev20 != null && oiPrev20 > 0.0) {
                ((oiCur - oiPrev20) / oiPrev20) * 100.0
            } else null
            val oiAnchor20ForEval = oiPrev20 ?: firstNonNullOi
            val oiDelta20ForEval = if (oiCur != null && oiAnchor20ForEval != null && oiAnchor20ForEval > 0.0) {
                ((oiCur - oiAnchor20ForEval) / oiAnchor20ForEval) * 100.0
            } else null

            val ofDeltaPct = TelemetryDerivedMetrics.boundedNetDeltaPct(c.takerBuyBaseVolume, c.takerSellBaseVolume)
            val avgVol = if (i >= 1) volSma20[i - 1] else null
            val ofEffortRatio = if (avgVol != null && avgVol > 0.0) c.volume / avgVol else null
            val (ofRegime, _) = OrderFlowWyckoffEngine.classifyRegime(ofDeltaPct, c.priceChangePct, wyckoffThresholds)

            val topL = topLongAtBar[i]
            val topS = topShortAtBar[i]
            val smpeRatio = if (topL != null && topS != null && topS > 0.0) topL / topS else null

            val valtYardstick = valtSma20[i] ?: 0.0
            val valtVolScale = (valtYardstick / valtSpec.minTargetVolPct).coerceIn(0.0, 1.0)
            val isDeadMarket = valtVolScale < 1.0

            val gLs = globalLsAtBar[i]
            val isLastBar = i == sortedCandles.lastIndex
            val crowdingScore = if (isLastBar && (gLs != null || premiumIndex != null)) {
                val fundingPts = if (premiumIndex != null) {
                    (abs(fundingPct) / 0.05 * 35.0).toInt().coerceIn(0, 40)
                } else 0
                val basisPts = if (premiumIndex != null) {
                    (abs(basisPct) / 0.25 * 20.0).toInt().coerceIn(0, 25)
                } else 0
                val skewPts = if (gLs != null) {
                    (abs(gLs - 1.0) * 35.0).toInt().coerceIn(0, 35)
                } else 0
                (fundingPts + basisPts + skewPts).coerceIn(0, 100)
            } else if (!isLastBar && gLs != null) {
                (abs(gLs - 1.0) * 35.0).toInt().coerceIn(0, 35)
            } else null

            // Causal per-bar SMPE scoring (Card 3)
            var longCapDeltaPct = 0.0
            var shortCapDeltaPct = 0.0
            var smpeRegimePts = 0
            var smpeDomPts = 0
            if (topL != null && topS != null) {
                val totalNotionalOi = oiNotionalAtBar[i]?.takeIf { it > 0.0 } ?: ((oiCur ?: 0.0) * c.close)
                val longCap = totalNotionalOi * topL
                val shortCap = totalNotionalOi * topS
                val baseline = smpeSnapshots.lastOrNull { snap ->
                    snap.longPct != topL || snap.shortPct != topS
                } ?: smpeSnapshots.firstOrNull()
                if (baseline != null) {
                    val baseLongCap = baseline.totalNotionalOi * baseline.longPct
                    val baseShortCap = baseline.totalNotionalOi * baseline.shortPct
                    longCapDeltaPct = if (baseLongCap > 0.0) ((longCap - baseLongCap) / baseLongCap) * 100.0 else 0.0
                    shortCapDeltaPct = if (baseShortCap > 0.0) ((shortCap - baseShortCap) / baseShortCap) * 100.0 else 0.0
                    val smpePriceDeltaPct = if (baseline.price > 0.0) ((c.close - baseline.price) / baseline.price) * 100.0 else 0.0
                    val smpeRegimeLabel = when {
                        longCapDeltaPct >= 0.20 && shortCapDeltaPct <= -0.10 && smpePriceDeltaPct > 0.10 -> "SPONSORED_RALLY"
                        longCapDeltaPct >= 0.20 && smpePriceDeltaPct in -0.25..0.75 -> "ACCUMULATION"
                        longCapDeltaPct <= -0.60 && (shortCapDeltaPct >= 0.20 || smpePriceDeltaPct < -0.20) -> "ABANDONMENT"
                        longCapDeltaPct <= -0.20 && smpePriceDeltaPct in -0.25..0.50 -> "DISTRIBUTION"
                        else -> "NEUTRAL"
                    }
                    smpeRegimePts = when (smpeRegimeLabel) {
                        "SPONSORED_RALLY" -> 25
                        "ACCUMULATION" -> 20
                        "DISTRIBUTION" -> -20
                        "ABANDONMENT" -> -25
                        else -> 0
                    }
                }
                if (smpeRatio != null) {
                    smpeDomPts = when {
                        smpeRatio > 5.0 -> 25
                        smpeRatio >= 3.0 -> 20
                        smpeRatio >= 1.5 -> 15
                        smpeRatio >= 1.0 -> 5
                        else -> -15
                    }
                }
                smpeSnapshots.add(SmpeHistSnap(topL, topS, c.close, totalNotionalOi))
            }

            // Causal closed-bar 20-bar CVD slope (V5.2 FlowConsensusEngine parity)
            val cvdStart = (i + 1 - FlowConsensusEngine.CVD_SLOPE_WINDOW_BARS).coerceAtLeast(0)
            val cvdTrendPts = FlowConsensusEngine.computeCvdTrendPts(
                klines = sortedCandles.subList(cvdStart, i + 1),
                nowMs = c.closeTime + TelemetryDerivedMetrics.CLOSE_SETTLE_MARGIN_MS
            )

            val whalePosRatio = topRatioAtBar[i] ?: smpeRatio ?: 1.0
            val whalePosPts = when {
                whalePosRatio > 1.50 -> 15
                whalePosRatio >= 1.10 -> 10
                whalePosRatio >= 0.90 -> 0
                else -> -15
            }
            val rawStructuralScore = 50 + smpeRegimePts + smpeDomPts + cvdTrendPts + whalePosPts

            // Causal Order Flow scoring (Card 7 -> Card 8)
            val normPrice = abs(c.priceChangePct) / wyckoffThresholds.scaleFactor
            val flowEff = normPrice / max(abs(ofDeltaPct), 1.0)
            val isNetBuy = c.volumeDelta >= 0.0
            val dirEff = (c.priceChangePct * (if (isNetBuy) 1.0 else -1.0)) /
                (wyckoffThresholds.scaleFactor * max(abs(ofDeltaPct), 1.0))
            ofHistory.add(ofRegime to ofDeltaPct)
            dirEffHistory.add(dirEff)

            val effSlope = if (dirEffHistory.size >= 4) {
                dirEffHistory[i] - dirEffHistory[i - 3]
            } else {
                0.0
            }
            val volSlope = if (i >= 3) {
                val baseAvgVol = max(trailingVolAvg, 1.0)
                (c.volume - sortedCandles[i - 3].volume) / baseAvgVol
            } else {
                0.0
            }
            val persistStart = (i - 5).coerceAtLeast(0)
            var persistenceCount = 0
            for (k in persistStart..i) {
                if (ofHistory[k].first == ofRegime) persistenceCount++
            }
            persistenceCount = persistenceCount.coerceAtLeast(1)

            val momentumPts = when {
                persistenceCount >= 6 && effSlope < -0.005 -> if (isNetBuy) -10 else 10
                effSlope > 0.005 || (effSlope >= -0.005 && volSlope > 0.10) -> if (isNetBuy) 10 else -10
                effSlope < -0.005 && volSlope <= 0.0 -> if (isNetBuy) -10 else 10
                else -> 0
            }

            val flowRegimePts = when (ofRegime) {
                "EXPANSIVE BUYING" -> 25
                "THIN-ASK DRIFT" -> 10
                "THIN-BID DROP" -> -10
                "EXPANSIVE SELLING" -> -25
                else -> 0
            }
            val flowEffPts = when {
                flowEff > 0.25 -> if (isNetBuy) 20 else -20
                flowEff >= 0.12 -> if (isNetBuy) 10 else -10
                flowEff >= 0.04 -> 0
                else -> if (isNetBuy) -10 else 10
            }
            val dirEffBiasPts = when {
                dirEff > 0.0 && isNetBuy -> 20
                dirEff > 0.0 && !isNetBuy -> -20
                dirEff < 0.0 -> if (isNetBuy) -10 else 10
                else -> 0
            }

            var trailingSideBars = 0
            val isBullFlow = ofRegime in bullOfRegimes
            val isBearFlow = ofRegime in bearOfRegimes
            if (isBullFlow || isBearFlow) {
                for (k in i downTo 0) {
                    val reg = ofHistory[k].first
                    val matches = if (isBullFlow) reg in bullOfRegimes else reg in bearOfRegimes
                    if (matches) trailingSideBars++ else break
                }
            }
            val persistencePts = if (trailingSideBars >= 4) {
                if (isNetBuy) 15 else -15
            } else {
                0
            }

            val rawFlowScore = (50 + flowRegimePts + flowEffPts + dirEffBiasPts + persistencePts + momentumPts)
                .coerceIn(0, 100)
            val flowDevPts = (((rawFlowScore - 50) / 50.0) * 30.0).roundToInt()

            // Causal OI scoring (Card 6 -> Card 8)
            val oiActiveRegime = if (oiDeltaPct == null || abs(c.priceChangePct) < 0.15 || abs(oiDeltaPct) < 0.25) {
                "NEUTRAL"
            } else {
                when {
                    oiDeltaPct > 0.0 && c.priceChangePct > 0.0 -> "NEW LONGS"
                    oiDeltaPct > 0.0 && c.priceChangePct < 0.0 -> "NEW SHORTS"
                    oiDeltaPct < 0.0 && c.priceChangePct > 0.0 -> "SHORT EXIT"
                    oiDeltaPct < 0.0 && c.priceChangePct < 0.0 -> "LONG EXIT"
                    else -> "NEUTRAL"
                }
            }
            val anchor20Candle = if (i >= 20) sortedCandles[i - 20] else sortedCandles[0]
            val priceDelta20Pct = if (anchor20Candle.open > 0.0) {
                ((c.close - anchor20Candle.open) / anchor20Candle.open) * 100.0
            } else {
                0.0
            }
            val oiRegime20 = when {
                oiDelta20ForEval == null -> "BALANCED OI TRAJECTORY"
                priceDelta20Pct > 0.0 && oiDelta20ForEval < -0.25 -> "SHORT COVERING RALLY"
                priceDelta20Pct > 0.0 && oiDelta20ForEval > 0.25 -> "NEW LONG EXPANSION"
                priceDelta20Pct < 0.0 && oiDelta20ForEval > 0.25 -> "NEW SHORT EXPANSION"
                priceDelta20Pct < 0.0 && oiDelta20ForEval < -0.25 -> "LONG LIQUIDATION CASCADE"
                else -> "BALANCED OI TRAJECTORY"
            }
            val oiRegimePts = when (oiActiveRegime) {
                "NEW LONGS" -> 15
                "NEW SHORTS" -> -15
                else -> when (oiRegime20) {
                    "NEW LONG EXPANSION" -> 15
                    "SHORT COVERING RALLY" -> 5
                    "LONG LIQUIDATION CASCADE" -> -15
                    "NEW SHORT EXPANSION" -> -15
                    else -> 0
                }
            }
            val oi20RegimePts = when (oiRegime20) {
                "NEW LONG EXPANSION" -> 15
                "SHORT COVERING RALLY" -> 5
                "LONG LIQUIDATION CASCADE" -> -15
                "NEW SHORT EXPANSION" -> -15
                else -> 0
            }

            val tacticalScore = (50 + flowDevPts + oiRegimePts + momentumPts).coerceIn(0, 100)

            // V5.1 counter-flow structural decay
            var counterFlowBars = 0
            if (rawStructuralScore > 55) {
                for (k in i downTo 0) {
                    val (reg, dPct) = ofHistory[k]
                    if (reg in bearOfRegimes || dPct <= -3.0) counterFlowBars++ else break
                }
            } else if (rawStructuralScore < 45) {
                for (k in i downTo 0) {
                    val (reg, dPct) = ofHistory[k]
                    if (reg in bullOfRegimes || dPct >= 3.0) counterFlowBars++ else break
                }
            }
            val decayPts = (counterFlowBars * 3).coerceAtMost(20)
            val structuralScore = when {
                rawStructuralScore > 55 && tacticalScore < 45 -> (rawStructuralScore - decayPts).coerceIn(0, 100)
                rawStructuralScore < 45 && tacticalScore > 55 -> (rawStructuralScore + decayPts).coerceIn(0, 100)
                else -> rawStructuralScore.coerceIn(0, 100)
            }

            val capDeltaSpread = longCapDeltaPct - shortCapDeltaPct
            val capDeltaPts = when {
                capDeltaSpread >= 0.15 -> 20
                capDeltaSpread <= -0.15 -> -20
                else -> ((capDeltaSpread / 0.15) * 20.0).roundToInt()
            }
            val whaleAlignPts = when {
                whalePosRatio > 1.50 -> 20
                whalePosRatio >= 1.15 -> 10
                whalePosRatio >= 0.85 -> 0
                else -> -20
            }
            val inventoryScore = (50 + capDeltaPts + oi20RegimePts + whaleAlignPts).coerceIn(0, 100)

            val crowdForEval = crowdingScore ?: 0
            val directionalEdge = ((abs(structuralScore - 50) +
                abs(tacticalScore - 50) +
                abs(inventoryScore - 50)) / 3.0) * 2.0
            val structuralFloor = if (abs(structuralScore - 50) >= 25) 6 else 0
            val tradeabilityScore = (directionalEdge - 0.15 * crowdForEval + structuralFloor)
                .roundToInt()
                .coerceIn(0, 100)
            val tradeabilityTier = when (tradeabilityScore) {
                in 81..100 -> "PREMIUM"
                in 61..80 -> "GOOD"
                in 41..60 -> "CHOPPY"
                in 21..40 -> "VERY POOR"
                else -> "DO NOT TOUCH"
            }

            // Chronological V5.2 stage hysteresis replay across closed bars (never overwritten by isDeadMarket)
            val (confirmedStage, polarityAgeBars) = if (!isLastBar) {
                val (previewPolarity, previewAge) = localTracker.previewPolarityContext(
                    symbol = HISTORICAL_REPLAY_SYMBOL,
                    timeframe = timeframe,
                    latestClosedBarCloseTimeMs = c.closeTime
                )
                val rawCandidate = FlowConsensusEngine.classifyCandidateStage(
                    structuralDirectionScore = structuralScore,
                    tacticalDirectionScore = tacticalScore,
                    inventoryScore = inventoryScore,
                    crowdingRiskScore = crowdForEval,
                    polarityAgeBars = previewAge,
                    currentPolarity = previewPolarity
                )
                val (hystState, _) = localTracker.update(
                    symbol = HISTORICAL_REPLAY_SYMBOL,
                    timeframe = timeframe,
                    rawStage = rawCandidate,
                    crowdingRiskScore = crowdForEval,
                    tradeabilityScore = tradeabilityScore,
                    tradeabilityTier = tradeabilityTier,
                    price = c.close,
                    nowMs = c.closeTime,
                    latestClosedBarCloseTimeMs = c.closeTime,
                    structuralDirectionScore = structuralScore,
                    tacticalDirectionScore = tacticalScore
                )
                hystState.confirmedStage to hystState.polarityAgeBars
            } else {
                latestConfirmedStage to latestPolarityAgeBars
            }

            aligned.add(
                AlignedPaneBar(
                    openTimeMs = c.openTime,
                    closeTimeMs = c.closeTime,
                    timeSec = c.timeSec,
                    oiDeltaPercent = oiDeltaPct,
                    oiDelta20Pct = oiDelta20Pct,
                    ofDeltaPct = ofDeltaPct,
                    ofEffortRatio = ofEffortRatio,
                    smpeCapitalRatio = smpeRatio,
                    oiFundingRatePct = if (isLastBar && premiumIndex != null) fundingPct else null,
                    oiMarkIndexBasisPct = if (isLastBar && premiumIndex != null) basisPct else null,
                    valtVolScaleFactor = valtVolScale,
                    crowdingRiskScore = if (isLastBar) (latestCrowdingScore ?: crowdingScore) else crowdingScore,
                    ofActiveRegime = ofRegime,
                    confirmedStage = confirmedStage,
                    polarityAgeBars = polarityAgeBars,
                    valtIsDeadMarket = isDeadMarket,
                    isChoppy = if (isLastBar) latestIsChoppy else (tradeabilityScore in 41..60),
                    structuralDirectionScore = if (isLastBar) (latestStructuralScore ?: structuralScore) else structuralScore,
                    tacticalDirectionScore = if (isLastBar) (latestTacticalScore ?: tacticalScore) else tacticalScore,
                    inventoryScore = if (isLastBar) (latestInventoryScore ?: inventoryScore) else inventoryScore,
                    tradeabilityScore = if (isLastBar) (latestTradeabilityScore ?: tradeabilityScore) else tradeabilityScore
                )
            )
        }

        return ChartIndicatorBundle(
            candles = sortedCandles,
            ravv = ravv,
            rawIntensity = rawIntensity,
            tsi = tsi,
            alignedBars = aligned,
            computedSettings = safeSettings
        )
    }
}
