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

    @Test
    fun equityConservation_zeroJumpAcrossOpenFundingPartialCloseFullCloseAndLiq() {
        var now = 1_700_000_000_000L
        val engine = PaperTradingEngine(clockMs = { now })

        val openRes = engine.placeOrder(
            symbol = "BTCUSDT", timeframe = "5m", side = OrderSide.LONG, orderType = OrderType.MARKET,
            leverage = 5, marginUsd = 1_000.0, marketPrice = 100.0, limitPrice = null,
            stopLossPrice = 85.0, takeProfitPrice = 120.0,
            entryTag = EntryTag.BREAKOUT, note = "", decisionBarCloseTimeMs = now - 1_000L
        ) as OrderActionResult.Opened
        val pos = openRes.position

        fun assertEquityConserved(label: String) {
            val a = engine.account.value
            val expected = a.initialBalanceUsd + a.realizedNetPnlUsd + a.unrealizedNetPnlUsd
            assertEquals("$label: equity must match initial + realized + unrealized", expected, a.totalEquityUsd, 1e-6)
        }

        // Immediate open: equity == 10000 - entryFee (2.5) - estExitFee (2.5)
        assertEquals(9_995.0, engine.account.value.totalEquityUsd, 1e-6)
        assertEquityConserved("after open")

        // Immediate close at entry price must produce ZERO equity jump
        val eqBeforeClose = engine.account.value.totalEquityUsd
        engine.closePosition(pos.id, exitPrice = 100.0, exitTag = ExitTag.TIME_STOP, fraction = 1.0)
        assertEquals(eqBeforeClose, engine.account.value.totalEquityUsd, 1e-6)
        assertEquityConserved("after flat close")

        // Re-open, apply positive funding, partial close 50%, then full liquidation
        val p2 = (engine.placeOrder(
            symbol = "ETHUSDT", timeframe = "5m", side = OrderSide.LONG, orderType = OrderType.MARKET,
            leverage = 5, marginUsd = 1_000.0, marketPrice = 100.0, limitPrice = null,
            stopLossPrice = null, takeProfitPrice = null,
            entryTag = EntryTag.BREAKOUT, note = "", decisionBarCloseTimeMs = now - 1_000L
        ) as OrderActionResult.Opened).position
        now += 29_000_000L
        engine.onMarketPriceTick("ETHUSDT", markPrice = 102.0, fundingRate = 0.0002)
        assertEquityConserved("after funding")
        assertEquals(1.0, engine.account.value.openPositions.first().fundingPaidUsd, 1e-6)

        engine.closePosition(p2.id, exitPrice = 102.0, exitTag = ExitTag.TRAILING_EXIT, fraction = 0.5)
        assertEquityConserved("after partial close")
        val remPos = engine.account.value.openPositions.first()
        val expectedRemNet = remPos.grossUnrealizedPnlUsd - (remPos.entryFeeUsd * 0.5) -
            (remPos.remainingNotionalUsd * 0.0005) - (remPos.fundingPaidUsd * 0.5)
        assertEquals(expectedRemNet, remPos.netUnrealizedPnlUsd, 1e-6)

        // Force severe liquidation below isolated liq price
        engine.onMarketPriceTick("ETHUSDT", markPrice = 50.0)
        assertTrue(engine.account.value.openPositions.isEmpty())
        assertEquityConserved("after liquidation")
    }

    @Test
    fun funding_firesOnceWhenBinanceRollsNextFundingTimeForward() {
        val boundary08 = 1_700_006_400_000L // exact multiple of 28_800_000
        var now = boundary08 - 300_000L // 07:55
        val engine = PaperTradingEngine(clockMs = { now })
        engine.placeOrder(
            symbol = "BTCUSDT", timeframe = "5m", side = OrderSide.SHORT, orderType = OrderType.MARKET,
            leverage = 2, marginUsd = 1_000.0, marketPrice = 100.0, limitPrice = null,
            stopLossPrice = null, takeProfitPrice = null,
            entryTag = EntryTag.FADE_EXHAUSTION, note = "", decisionBarCloseTimeMs = now - 1_000L,
            nextFundingTimeMs = boundary08
        )

        // Binance rolls nextFundingTimeMs to 16:00 immediately at 08:00:02
        now = boundary08 + 2_000L
        val rolled16 = boundary08 + 28_800_000L
        engine.onMarketPriceTick("BTCUSDT", markPrice = 100.0, fundingRate = 0.0001, nextFundingTimeMs = rolled16)
        // SHORT receives positive funding rebate (-0.20 paid)
        assertEquals(-0.20, engine.account.value.openPositions.first().fundingPaidUsd, 1e-6)

        // Next tick 2s later must NOT double-settle
        now += 2_000L
        engine.onMarketPriceTick("BTCUSDT", markPrice = 100.0, fundingRate = 0.0001, nextFundingTimeMs = rolled16)
        assertEquals(-0.20, engine.account.value.openPositions.first().fundingPaidUsd, 1e-6)
    }

    @Test
    fun limitOrder_reservesRefundsFeeAndUsesLatestClosedBarOnFill() {
        var now = 1_700_000_000_000L
        val engine = PaperTradingEngine(clockMs = { now })
        val ord1 = (engine.placeOrder(
            symbol = "BTCUSDT", timeframe = "5m", side = OrderSide.LONG, orderType = OrderType.LIMIT,
            leverage = 4, marginUsd = 1_000.0, marketPrice = 100.0, limitPrice = 95.0,
            stopLossPrice = 90.0, takeProfitPrice = 110.0,
            entryTag = EntryTag.RANGE_REJECTION, note = "", decisionBarCloseTimeMs = 1_000L
        ) as OrderActionResult.LimitPlaced).order
        assertEquals(2.0, ord1.reservedFeeUsd, 1e-6) // 4000 * 0.05%
        assertEquals(8_998.0, engine.account.value.freeEquityUsd, 1e-6)
        assertEquals(10_000.0, engine.account.value.totalEquityUsd, 1e-6)

        // Cancel refunds both margin and reserved fee
        assertTrue(engine.cancelLimitOrder(ord1.id))
        assertEquals(10_000.0, engine.account.value.freeEquityUsd, 1e-6)

        // Place again and fill on a later bar close
        engine.placeOrder(
            symbol = "BTCUSDT", timeframe = "5m", side = OrderSide.LONG, orderType = OrderType.LIMIT,
            leverage = 4, marginUsd = 1_000.0, marketPrice = 100.0, limitPrice = 95.0,
            stopLossPrice = 90.0, takeProfitPrice = 110.0,
            entryTag = EntryTag.RANGE_REJECTION, note = "", decisionBarCloseTimeMs = 1_000L
        )
        now += 600_000L
        engine.onMarketPriceTick("BTCUSDT", markPrice = 94.5, latestClosedBarCloseTimeMs = 599_999L)
        val filled = engine.account.value.openPositions.first()
        assertEquals(599_999L, filled.decisionBarCloseTimeMs)
        assertEquals(8_998.0, engine.account.value.freeEquityUsd, 1e-6) // no double debit
        assertEquals(-2.0, engine.account.value.realizedNetPnlUsd, 1e-6)
        val expectedEq = engine.account.value.initialBalanceUsd +
            engine.account.value.realizedNetPnlUsd +
            engine.account.value.unrealizedNetPnlUsd
        assertEquals(expectedEq, engine.account.value.totalEquityUsd, 1e-6)
    }

    @Test
    fun updateSlTp_preservesExistingOnInvalidNonNullAndClearsOnNull() {
        val now = 1_700_000_000_000L
        val engine = PaperTradingEngine(clockMs = { now })
        val pos = (engine.placeOrder(
            symbol = "BTCUSDT", timeframe = "5m", side = OrderSide.LONG, orderType = OrderType.MARKET,
            leverage = 2, marginUsd = 500.0, marketPrice = 100.0, limitPrice = null,
            stopLossPrice = 95.0, takeProfitPrice = 110.0,
            entryTag = EntryTag.BREAKOUT, note = "", decisionBarCloseTimeMs = now - 500L
        ) as OrderActionResult.Opened).position

        // Invalid non-null values (0, NaN, wrong side) must return false and preserve existing SL/TP
        assertEquals(false, engine.updateSlTp(pos.id, 0.0, Double.NaN))
        assertEquals(95.0, engine.account.value.openPositions.first().stopLossPrice!!, 1e-6)
        assertEquals(110.0, engine.account.value.openPositions.first().takeProfitPrice!!, 1e-6)

        assertEquals(false, engine.updateSlTp(pos.id, 105.0, 99.0))
        assertEquals(95.0, engine.account.value.openPositions.first().stopLossPrice!!, 1e-6)
        assertEquals(110.0, engine.account.value.openPositions.first().takeProfitPrice!!, 1e-6)

        // Null explicitly clears
        assertTrue(engine.updateSlTp(pos.id, null, null))
        assertEquals(null, engine.account.value.openPositions.first().stopLossPrice)
        assertEquals(null, engine.account.value.openPositions.first().takeProfitPrice)
    }
}
