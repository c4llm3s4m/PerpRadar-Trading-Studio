package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.SymbolSession
import com.siam.perpradartradingstudio.data.network.ConflatedChartTick
import com.siam.perpradartradingstudio.ui.viewmodel.TradingStudioViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePriceSyncTest {

    private fun candle(
        idx: Int,
        close: Double,
        trades: Long = 10L,
        volume: Double = 100.0,
        quoteVolume: Double = volume * close
    ): KlineCandle {
        val openMs = 1_700_000_000_000L + idx * 300_000L
        return KlineCandle(
            openTime = openMs,
            open = 5.0,
            high = maxOf(5.0, close),
            low = minOf(5.0, close),
            close = close,
            volume = volume,
            closeTime = openMs + 299_999L,
            quoteVolume = quoteVolume,
            trades = trades,
            takerBuyBaseVolume = volume * 0.5,
            takerBuyQuoteVolume = quoteVolume * 0.5
        )
    }

    @Test
    fun isCandleFresher_comparesOpenTimeTradesVolumeAndQuoteVolume() {
        val base = candle(idx = 1, close = 5.01, trades = 50L, volume = 500.0, quoteVolume = 2505.0)
        assertTrue(SymbolSession.isCandleFresher(candle(idx = 2, close = 5.00, trades = 1L, volume = 1.0), base))
        assertFalse(SymbolSession.isCandleFresher(candle(idx = 0, close = 9.99, trades = 999L, volume = 9999.0), base))
        assertTrue(SymbolSession.isCandleFresher(candle(idx = 1, close = 5.02, trades = 51L, volume = 500.0), base))
        assertFalse(SymbolSession.isCandleFresher(candle(idx = 1, close = 5.02, trades = 49L, volume = 900.0), base))
        assertTrue(SymbolSession.isCandleFresher(candle(idx = 1, close = 5.02, trades = 50L, volume = 501.0), base))
        assertTrue(SymbolSession.isCandleFresher(candle(idx = 1, close = 5.02, trades = 50L, volume = 500.0, quoteVolume = 2510.0), base))
        assertFalse(SymbolSession.isCandleFresher(base, base))
    }

    @Test
    fun mergeKlinesPreservingFresherTrailing_protectsFresherWsBarFromLaggingRestPoll() {
        val existing = listOf(
            candle(0, 5.00000, trades = 100L, volume = 1000.0),
            candle(1, 5.01405, trades = 80L, volume = 820.0)
        )
        val laggingRest = listOf(
            candle(0, 5.00000, trades = 100L, volume = 1000.0),
            candle(1, 5.01100, trades = 60L, volume = 600.0)
        )

        val merged = SymbolSession.mergeKlinesPreservingFresherTrailing(existing, laggingRest)
        assertEquals(2, merged.size)
        assertEquals(5.01405, merged.last().close, 1e-6)
        assertEquals(80L, merged.last().trades)
    }

    @Test
    fun mergeKlinesPreservingFresherTrailing_preservesRolloverBarWhenRestLagsBehind() {
        val existing = listOf(
            candle(0, 5.00000, trades = 100L, volume = 1000.0),
            candle(1, 5.01405, trades = 120L, volume = 1200.0),
            candle(2, 5.01950, trades = 5L, volume = 40.0)
        )
        val laggingRest = listOf(
            candle(0, 5.00000, trades = 100L, volume = 1000.0),
            candle(1, 5.01200, trades = 110L, volume = 1100.0)
        )

        val merged = SymbolSession.mergeKlinesPreservingFresherTrailing(existing, laggingRest)
        assertEquals(3, merged.size)
        assertEquals(120L, merged[1].trades)
        assertEquals(5.01405, merged[1].close, 1e-6)
        assertEquals(5.01950, merged[2].close, 1e-6)
    }

    @Test
    fun mergeKlinesPreservingFresherTrailing_advancesAndHealsGapsWhenRestIsFresher() {
        val staleExisting = listOf(
            candle(0, 5.00000, trades = 100L, volume = 1000.0),
            candle(1, 5.01000, trades = 20L, volume = 200.0)
        )
        val fresherRest = listOf(
            candle(0, 5.00000, trades = 100L, volume = 1000.0),
            candle(1, 5.01405, trades = 120L, volume = 1200.0),
            candle(2, 5.02200, trades = 45L, volume = 450.0)
        )

        val merged = SymbolSession.mergeKlinesPreservingFresherTrailing(staleExisting, fresherRest)
        assertEquals(3, merged.size)
        assertEquals(5.02200, merged.last().close, 1e-6)
        assertEquals(45L, merged.last().trades)
    }

    @Test
    fun upsertLiveKlineWithResult_rejectsStaleSameBarAndOlderBarRegressions() {
        val session = SymbolSession("MAGMAUSDT")
        assertEquals(
            SymbolSession.LiveKlineUpsertResult.UPDATED,
            session.upsertLiveKlineWithResult(candle(1, 5.01405, trades = 50L, volume = 500.0))
        )
        assertEquals(
            SymbolSession.LiveKlineUpsertResult.IGNORED_STALE,
            session.upsertLiveKlineWithResult(candle(1, 5.01000, trades = 40L, volume = 400.0))
        )
        assertEquals(5.01405, session.livePrice, 1e-6)

        assertEquals(
            SymbolSession.LiveKlineUpsertResult.IGNORED_STALE,
            session.upsertLiveKlineWithResult(candle(0, 4.95000, trades = 999L, volume = 9999.0))
        )
        assertEquals(5.01405, session.livePrice, 1e-6)

        assertEquals(
            SymbolSession.LiveKlineUpsertResult.BAR_TURNED,
            session.upsertLiveKlineWithResult(candle(2, 5.01800, trades = 2L, volume = 20.0))
        )
        assertEquals(5.01800, session.livePrice, 1e-6)
        assertEquals(2, session.klines.size)
    }

    @Test
    fun resolveRestSyncLivePrice_prefersLastTradePriceOverMarkAndNeverRevertsFresherWs() {
        val barInitial = candle(1, 5.01405, trades = 50L, volume = 500.0)
        // Initial load: prefers Last Trade Price (5.01405) over divergent Mark Price (5.02406)
        assertEquals(
            5.01405,
            TradingStudioViewModel.resolveRestSyncLivePrice(
                restTrailingClose = 5.01405,
                restMarkPrice = 5.02406,
                prevTrailing = null,
                mergedTrailing = barInitial,
                prevSessionLivePrice = 0.0,
                wsLivePriceArrivedDuringFetch = false
            ),
            1e-6
        )

        // Fallback to mark price only when kline close is unavailable
        assertEquals(
            5.02406,
            TradingStudioViewModel.resolveRestSyncLivePrice(
                restTrailingClose = null,
                restMarkPrice = 5.02406,
                prevTrailing = null,
                mergedTrailing = null,
                prevSessionLivePrice = 0.0,
                wsLivePriceArrivedDuringFetch = false
            ),
            1e-6
        )

        // Lagging REST poll while WS ticked higher during fetch keeps fresher WS price
        val fresherWsBar = candle(1, 5.01900, trades = 65L, volume = 650.0)
        assertEquals(
            5.01950,
            TradingStudioViewModel.resolveRestSyncLivePrice(
                restTrailingClose = 5.01405,
                restMarkPrice = 5.02406,
                prevTrailing = fresherWsBar,
                mergedTrailing = fresherWsBar,
                prevSessionLivePrice = 5.01950,
                wsLivePriceArrivedDuringFetch = true
            ),
            1e-6
        )

        // REST poll advancing past stale WS candle updates livePrice to newer trailing close
        val newerRestBar = candle(1, 5.02800, trades = 95L, volume = 950.0)
        assertEquals(
            5.02800,
            TradingStudioViewModel.resolveRestSyncLivePrice(
                restTrailingClose = 5.02800,
                restMarkPrice = 5.03100,
                prevTrailing = barInitial,
                mergedTrailing = newerRestBar,
                prevSessionLivePrice = 5.01405,
                wsLivePriceArrivedDuringFetch = false
            ),
            1e-6
        )
    }

    @Test
    fun shouldAcceptChartTick_rejectsInvalidStaleAndClosedDowngradeTicks() {
        fun tick(
            idx: Int,
            close: Double,
            trades: Long,
            volume: Double,
            isClosed: Boolean = false
        ) = ConflatedChartTick(
            symbol = "MAGMAUSDT",
            candle = candle(idx, close, trades, volume),
            isClosed = isClosed,
            livePrice = close,
            emittedAtMs = 1_700_000_500_000L,
            droppedIntermediateTicks = 0,
            timeframe = "5m"
        )

        val current = tick(1, 5.01405, trades = 50L, volume = 500.0, isClosed = false)
        assertTrue(TradingStudioViewModel.shouldAcceptChartTick(null, current))
        assertTrue(TradingStudioViewModel.shouldAcceptChartTick(current, tick(1, 5.01500, trades = 51L, volume = 510.0)))
        assertFalse(TradingStudioViewModel.shouldAcceptChartTick(current, tick(1, 5.01000, trades = 40L, volume = 400.0)))
        assertFalse(TradingStudioViewModel.shouldAcceptChartTick(current, tick(0, 4.99000, trades = 999L, volume = 9999.0)))
        assertTrue(TradingStudioViewModel.shouldAcceptChartTick(current, tick(2, 5.01600, trades = 1L, volume = 10.0)))

        val closedBar = tick(1, 5.01405, trades = 50L, volume = 500.0, isClosed = true)
        assertTrue(TradingStudioViewModel.shouldAcceptChartTick(current, closedBar))
        // Cannot downgrade closed bar back to forming without fresher trades/volume
        assertFalse(TradingStudioViewModel.shouldAcceptChartTick(closedBar, current))

        // Invalid zero-close candle is rejected
        val invalidTick = current.copy(candle = current.candle.copy(close = 0.0))
        assertFalse(TradingStudioViewModel.shouldAcceptChartTick(null, invalidTick))
    }

    @Test
    fun shouldApplyMiniTickerPrice_blocksDuringLoadFreshKlineAndStaleServerTime() {
        val now = 1_700_000_500_000L
        // Blocked while chart is loading
        assertFalse(
            TradingStudioViewModel.shouldApplyMiniTickerPrice(
                isLoadingChart = true,
                tickerEventTimeMs = now,
                lastLivePriceServerEventMs = 0L,
                lastKlineLocalMs = 0L,
                nowMs = now
            )
        )
        // Blocked while @kline stream is actively pushing (< 2.5s ago)
        assertFalse(
            TradingStudioViewModel.shouldApplyMiniTickerPrice(
                isLoadingChart = false,
                tickerEventTimeMs = now,
                lastLivePriceServerEventMs = now - 100L,
                lastKlineLocalMs = now - 500L,
                nowMs = now
            )
        )
        // Blocked if server event timestamp steps backwards even after kline silence
        assertFalse(
            TradingStudioViewModel.shouldApplyMiniTickerPrice(
                isLoadingChart = false,
                tickerEventTimeMs = now - 500L,
                lastLivePriceServerEventMs = now,
                lastKlineLocalMs = now - 5_000L,
                nowMs = now
            )
        )
        // Allowed as fallback after >= 2.5s kline silence with monotonic server event time
        assertTrue(
            TradingStudioViewModel.shouldApplyMiniTickerPrice(
                isLoadingChart = false,
                tickerEventTimeMs = now,
                lastLivePriceServerEventMs = now - 3_000L,
                lastKlineLocalMs = now - 3_000L,
                nowMs = now
            )
        )
    }

    @Test
    fun reconcileRestSyncUiPriceAndTick_locksHeaderToFresherWsAndHealsAfterOfflineRest() {
        val restBar = candle(1, 5.01405, trades = 50L, volume = 500.0)
        val fresherWsTick = ConflatedChartTick(
            symbol = "MAGMAUSDT",
            candle = candle(1, 5.01925, trades = 68L, volume = 680.0),
            isClosed = false,
            livePrice = 5.01925,
            emittedAtMs = 1_700_000_400_000L,
            droppedIntermediateTicks = 0,
            timeframe = "5m"
        )

        // Case 1: Fresher WS tick stays locked with header when lagging REST bundle commits
        val (lockedPrice, lockedTick) = TradingStudioViewModel.reconcileRestSyncUiPriceAndTick(
            currentLivePrice = 5.01925,
            currentLiveTick = fresherWsTick,
            restResolvedLivePrice = 5.01405,
            chartBundleTrailing = restBar,
            symbol = "MAGMAUSDT",
            timeframe = "5m",
            newerWsPriceArrivedAfterMerge = false
        )
        assertEquals(5.01925, lockedPrice, 1e-6)
        assertNotNull(lockedTick)
        assertEquals(5.01925, lockedTick!!.candle.close, 1e-6)

        // Case 2: Rollover WS tick stays locked when lagging REST bundle is still on bar 1
        val rolloverTick = fresherWsTick.copy(
            candle = candle(2, 5.03100, trades = 4L, volume = 40.0),
            livePrice = 5.03100
        )
        val (rollPrice, rollTick) = TradingStudioViewModel.reconcileRestSyncUiPriceAndTick(
            currentLivePrice = 5.03100,
            currentLiveTick = rolloverTick,
            restResolvedLivePrice = 5.01405,
            chartBundleTrailing = restBar,
            symbol = "MAGMAUSDT",
            timeframe = "5m",
            newerWsPriceArrivedAfterMerge = false
        )
        assertEquals(5.03100, rollPrice, 1e-6)
        assertNotNull(rollTick)
        assertEquals(rolloverTick.candle.openTime, rollTick!!.candle.openTime)

        // Case 3: After offline/WS drop, fresher REST bundle clears stale WS tick and advances price
        val newerRestBar = candle(2, 5.04200, trades = 90L, volume = 900.0)
        val (healedPrice, healedTick) = TradingStudioViewModel.reconcileRestSyncUiPriceAndTick(
            currentLivePrice = 5.01925,
            currentLiveTick = fresherWsTick,
            restResolvedLivePrice = 5.04200,
            chartBundleTrailing = newerRestBar,
            symbol = "MAGMAUSDT",
            timeframe = "5m",
            newerWsPriceArrivedAfterMerge = false
        )
        assertEquals(5.04200, healedPrice, 1e-6)
        assertNull(healedTick)

        // Case 4: Cross-symbol or cross-timeframe tick is discarded cleanly
        val (otherTfPrice, otherTfTick) = TradingStudioViewModel.reconcileRestSyncUiPriceAndTick(
            currentLivePrice = 5.01925,
            currentLiveTick = fresherWsTick.copy(timeframe = "1m"),
            restResolvedLivePrice = 5.01405,
            chartBundleTrailing = restBar,
            symbol = "MAGMAUSDT",
            timeframe = "5m",
            newerWsPriceArrivedAfterMerge = false
        )
        assertEquals(5.01405, otherTfPrice, 1e-6)
        assertNull(otherTfTick)
    }
}
