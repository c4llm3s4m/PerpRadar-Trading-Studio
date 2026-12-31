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

/**
 * Builds bar-for-bar synchronized Pane 1/2/3 chart series aligned strictly by bar timestamp
 * using Binance klines + openInterestHist + topTraderPosition + globalLongShort + premiumIndex.
 */
object BarAlignedTelemetrySeriesBuilder {

    fun build(
        candles: List<KlineCandle>,
        timeframe: String,
        openInterestHist: List<OpenInterestHistResponse>,
        topTraderPosition: List<TopTraderLongShortRatioResponse>,
        globalLongShort: List<GlobalLongShortRatioResponse>,
        premiumIndex: PremiumIndexResponse?,
        latestConfirmedStage: String,
        latestIsChoppy: Boolean,
        settings: IndicatorSettings = IndicatorSettings()
    ): ChartIndicatorBundle {
        if (candles.isEmpty()) return ChartIndicatorBundle()

        val sortedCandles = candles.sortedBy { it.openTime }
        val ravv = RavvEngine.evaluate(sortedCandles, settings)
        val rawIntensity = RawIntensityEngine.evaluate(sortedCandles, settings)
        val tsi = TsiEngine.evaluate(sortedCandles, openInterestHist, settings, timeframe = timeframe)

        val sortedOi = openInterestHist.filter { it.timestamp > 0L && it.oiContractsDouble > 0.0 }.sortedBy { it.timestamp }
        val sortedTop = topTraderPosition.filter { it.timestamp > 0L }.sortedBy { it.timestamp }
        val sortedGlobal = globalLongShort.filter { it.timestamp > 0L }.sortedBy { it.timestamp }

        val oiAtBar = TsiEngine.alignSeriesBackward(sortedCandles, sortedOi, { it.timestamp }) { it.oiContractsDouble }
        val topLongAtBar = TsiEngine.alignSeriesBackward(sortedCandles, sortedTop, { it.timestamp }) { it.effectiveLong }
        val topShortAtBar = TsiEngine.alignSeriesBackward(sortedCandles, sortedTop, { it.timestamp }) { it.effectiveShort }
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

        val aligned = ArrayList<AlignedPaneBar>(sortedCandles.size)
        for (i in sortedCandles.indices) {
            val c = sortedCandles[i]
            val oiCur = oiAtBar[i]
            val oiPrev1 = if (i >= 1) oiAtBar[i - 1] else null
            val oiPrev20 = if (i >= 20) oiAtBar[i - 20] else null

            val oiDeltaPct = if (oiCur != null && oiPrev1 != null && oiPrev1 > 0.0) {
                ((oiCur - oiPrev1) / oiPrev1) * 100.0
            } else null
            val oiDelta20Pct = if (oiCur != null && oiPrev20 != null && oiPrev20 > 0.0) {
                ((oiCur - oiPrev20) / oiPrev20) * 100.0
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

            val inferredStage = when {
                isLastBar -> latestConfirmedStage
                isDeadMarket -> "RANGEBOUND / ROTATION"
                oiDeltaPct != null && oiDeltaPct > 0.25 && c.priceChangePct > 0.15 -> "EARLY BULL"
                oiDeltaPct != null && oiDeltaPct > 0.25 && c.priceChangePct < -0.15 -> "EARLY / ESTABLISHED BEAR"
                oiDeltaPct != null && oiDeltaPct < -0.25 && c.priceChangePct > 0.15 -> "LATE-STAGE BEAR / SQUEEZE RISK"
                oiDeltaPct != null && oiDeltaPct < -0.25 && c.priceChangePct < -0.15 -> "BULL EXHAUSTION"
                else -> "RANGEBOUND / ROTATION"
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
                    crowdingRiskScore = crowdingScore,
                    ofActiveRegime = ofRegime,
                    confirmedStage = inferredStage,
                    valtIsDeadMarket = isDeadMarket,
                    isChoppy = if (isLastBar) latestIsChoppy else (crowdingScore != null && crowdingScore in 40..60 && isDeadMarket)
                )
            )
        }

        return ChartIndicatorBundle(
            candles = sortedCandles,
            ravv = ravv,
            rawIntensity = rawIntensity,
            tsi = tsi,
            alignedBars = aligned
        )
    }
}
