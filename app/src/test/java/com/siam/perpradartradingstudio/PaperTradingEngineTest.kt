package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.model.EntryTag
import com.siam.perpradartradingstudio.data.model.ExitTag
import com.siam.perpradartradingstudio.data.model.OrderSide
import com.siam.perpradartradingstudio.data.model.OrderType
import com.siam.perpradartradingstudio.data.model.OutcomeClass
import com.siam.perpradartradingstudio.data.trading.OrderActionResult
import com.siam.perpradartradingstudio.data.trading.PaperTradingEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperTradingEngineTest {

    @Test
    fun leverage_isHardCappedTo1to5AndLiquidationIsIsolated() {
        val now = 1_700_000_000_000L
        val engine = PaperTradingEngine(clockMs = { now })
        val res = engine.placeOrder(
            symbol = "BTCUSDT",
            timeframe = "5m",
            side = OrderSide.LONG,
            orderType = OrderType.MARKET,
            leverage = 25, // Must clamp to 5x
            marginUsd = 1_000.0,
            marketPrice = 100.0,
            limitPrice = null,
            stopLossPrice = 95.0,
            takeProfitPrice = 110.0,
            entryTag = EntryTag.BREAKOUT,
            note = "Human note",
            decisionBarCloseTimeMs = now - 4_500L
        )
        assertTrue(res is OrderActionResult.Opened)
        val pos = (res as OrderActionResult.Opened).position
        assertEquals(5, pos.leverage)
        assertTrue(pos.isolatedMarginOnly)
        assertEquals(5_000.0, pos.initialNotionalUsd, 1e-6)
        assertEquals(2.50, pos.entryFeeUsd, 1e-6) // 0.05% of $5,000
        // Isolated liq price = 100 * (1 - 1/5 + 0.005) = 80.5
        assertEquals(80.5, pos.liquidationPrice, 1e-6)
        assertEquals(4_500L, pos.intraBarDeltaMs)
    }

    @Test
    fun fullLifecycle_tracksFeesFundingMfeMaePartialExitAndOutcomeClass() {
        var now = 1_700_000_000_000L
        val engine = PaperTradingEngine(clockMs = { now })
        val opened = (engine.placeOrder(
            symbol = "ETHUSDT",
            timeframe = "15m",
            side = OrderSide.LONG,
            orderType = OrderType.MARKET,
            leverage = 2,
            marginUsd = 1_000.0,
            marketPrice = 2_000.0,
            limitPrice = null,
            stopLossPrice = 1_900.0,
            takeProfitPrice = 2_200.0,
            entryTag = EntryTag.FLUSH_ABSORPTION,
            note = "Swept lows",
            decisionBarCloseTimeMs = now - 1_000L
        ) as OrderActionResult.Opened).position

        // Adverse dip -> tracks MAE
        now += 60_000L
        engine.onMarketPriceTick("ETHUSDT", markPrice = 1_960.0)
        assertTrue(engine.account.value.openPositions.first().maePct < -3.9)

        // Advance across 8h funding interval with positive funding (+0.0001)
        now += 29_000_000L
        engine.onMarketPriceTick("ETHUSDT", markPrice = 2_060.0, fundingRate = 0.0001)
        val afterFund = engine.account.value.openPositions.first()
        assertEquals(0.20, afterFund.fundingPaidUsd, 1e-4) // 2000 notional * 0.0001
        assertTrue(afterFund.mfePct > 5.9)

        // Close 50% manually
        engine.closePosition(opened.id, exitPrice = 2_060.0, exitTag = ExitTag.TRAILING_EXIT, fraction = 0.5)
        assertEquals(1, engine.account.value.openPositions.size)
        assertEquals(500.0, engine.account.value.openPositions.first().remainingMarginUsd, 1e-4)

        // Hit TP automatically on remaining 50%
        now += 30_000L
        engine.onMarketPriceTick("ETHUSDT", markPrice = 2_210.0)
        assertTrue(engine.account.value.openPositions.isEmpty())
        val closed = engine.account.value.closedPositions.first()
        assertEquals(ExitTag.PROFIT_TARGET_HIT, closed.exitTag)
        assertEquals(OutcomeClass.POSITIVE, closed.outcomeClass)
        assertTrue(closed.realizedNetPnlUsd > 0.0)
        assertTrue(closed.totalFeesUsd > 1.9) // ~0.10% round trip
    }

    @Test
    fun limitOrder_fillsWhenMarketCrossesLimitPrice() {
        var now = 1_700_000_000_000L
        val engine = PaperTradingEngine(clockMs = { now })
        val placed = engine.placeOrder(
            symbol = "SOLUSDT",
            timeframe = "5m",
            side = OrderSide.SHORT,
            orderType = OrderType.LIMIT,
            leverage = 3,
            marginUsd = 500.0,
            marketPrice = 150.0,
            limitPrice = 155.0,
            stopLossPrice = 160.0,
            takeProfitPrice = 140.0,
            entryTag = EntryTag.FADE_EXHAUSTION,
            note = "",
            decisionBarCloseTimeMs = now - 500L
        )
        assertTrue(placed is OrderActionResult.LimitPlaced)
        assertEquals(1, engine.account.value.pendingOrders.size)

        // Below limit -> still pending
        engine.onMarketPriceTick("SOLUSDT", 152.0)
        assertEquals(1, engine.account.value.pendingOrders.size)

        // Crosses >= 155 -> fills SHORT @ 155
        engine.onMarketPriceTick("SOLUSDT", 155.5)
        assertEquals(0, engine.account.value.pendingOrders.size)
        assertEquals(1, engine.account.value.openPositions.size)
        assertEquals(155.0, engine.account.value.openPositions.first().entryPrice, 1e-6)
    }
}
