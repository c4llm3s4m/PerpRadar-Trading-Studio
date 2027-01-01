package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.ScannerRowState
import com.siam.perpradartradingstudio.data.model.TelemetrySnapshot
import com.siam.perpradartradingstudio.data.network.LatestTelemetryBuffer
import com.siam.perpradartradingstudio.data.network.TickConflationBuffer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TickConflationBufferTest {

    private fun candle(close: Double, openTime: Long = 1000L, closeTime: Long = 300_999L): KlineCandle =
        KlineCandle(openTime, 100.0, close + 1.0, 99.0, close, 10.0, closeTime, 1000.0, 5, 6.0, 600.0)

    @Test
    fun cadence_isClampedTo100to250ms() = runTest(StandardTestDispatcher()) {
        val buf = TickConflationBuffer(backgroundScope, cadenceMs = 50L)
        assertEquals(100L, buf.getCadenceMs())
        buf.setCadenceMs(500L)
        assertEquals(250L, buf.getCadenceMs())
        buf.setCadenceMs(175L)
        assertEquals(175L, buf.getCadenceMs())
    }

    @Test
    fun conflation_batchesMultipleTicksIntoSingleEmit() = runTest(StandardTestDispatcher()) {
        val buf = TickConflationBuffer(backgroundScope, cadenceMs = 150L)
        val received = mutableListOf<Double>()
        var lastDropped = -1
        val collectJob = launch {
            buf.flushedTicks.collect {
                received.add(it.candle.close)
                lastDropped = it.droppedIntermediateTicks
            }
        }
        buf.start()

        buf.enqueue("BTCUSDT", candle(101.0), isClosed = false)
        buf.enqueue("BTCUSDT", candle(102.0), isClosed = false)
        buf.enqueue("BTCUSDT", candle(105.0), isClosed = false)
        advanceTimeBy(160L)

        assertEquals(1, received.size)
        assertEquals(105.0, received.first(), 1e-6)
        assertEquals(2, lastDropped)

        // Bar close flushes immediately
        buf.enqueue("BTCUSDT", candle(108.0), isClosed = true)
        testScheduler.runCurrent()
        assertEquals(2, received.size)
        assertEquals(108.0, received.last(), 1e-6)

        buf.stop()
        collectJob.cancel()
    }

    @Test
    fun latestTelemetryBuffer_readsInstantlyIndependentOfConflation() {
        val latest = LatestTelemetryBuffer()
        val snap = TelemetrySnapshot(
            capturedAtMs = 5000L,
            decisionBarCloseTimeMs = 4000L,
            futuresDataPeriodUsed = "5m",
            closedCandle = candle(123.0),
            latestClosedIsLastCandle = false,
            hasWsTick = true,
            row = ScannerRowState("BTCUSDT", "5m", 123.5, 120.0, 2.0, 1_000_000.0)
        )
        latest.publish(snap)
        val read = latest.readInstant()
        assertNotNull(read)
        assertEquals(123.5, read!!.row.livePrice, 1e-6)
        assertEquals(4000L, read.decisionBarCloseTimeMs)

        val ethSnap = snap.copy(row = ScannerRowState("ETHUSDT", "5m", 3000.0, 2990.0, 1.0, 500_000.0))
        latest.publish(ethSnap)
        latest.clearActive()
        assertEquals(null, latest.readInstant())
        assertEquals(123.5, latest.readInstantForSymbol("BTCUSDT")!!.row.livePrice, 1e-6)
        assertEquals(3000.0, latest.readInstantForSymbol("ETHUSDT")!!.row.livePrice, 1e-6)
        latest.clear()
        assertEquals(null, latest.readInstantForSymbol("BTCUSDT"))
    }

    @Test
    fun conflation_tracksTimeframeResetsCountOnChangeAndClearPending() = runTest(StandardTestDispatcher()) {
        val buf = TickConflationBuffer(backgroundScope, cadenceMs = 150L)
        buf.enqueue("BTCUSDT", candle(100.0), isClosed = false, timeframe = "5m")
        buf.enqueue("BTCUSDT", candle(101.0), isClosed = false, timeframe = "5m")
        buf.enqueue("BTCUSDT", candle(200.0), isClosed = false, timeframe = "15m")
        val flushed = buf.flushNow()
        assertNotNull(flushed)
        assertEquals("15m", flushed!!.timeframe)
        assertEquals(0, flushed.droppedIntermediateTicks)

        buf.enqueue("BTCUSDT", candle(300.0), isClosed = false, timeframe = "15m")
        buf.clearPending()
        assertEquals(null, buf.flushNow())
    }

    @Test
    fun latestTelemetryBuffer_publishIfNotRegressing_blocksStaleSameTimeframeAndAllowsTimeframeSwitch() {
        val latest = LatestTelemetryBuffer()
        val barN = TelemetrySnapshot(
            capturedAtMs = 600_150L,
            decisionBarCloseTimeMs = 599_999L,
            futuresDataPeriodUsed = "5m",
            closedCandle = candle(125.0, openTime = 300_000L, closeTime = 599_999L),
            latestClosedIsLastCandle = true,
            hasWsTick = true,
            row = ScannerRowState("BTCUSDT", "5m", 125.0, 124.0, 2.0, 1_000_000.0, confirmedStage = "EARLY BULL", polarityAgeBars = 1)
        )
        assertTrue(latest.publishIfNotRegressing(barN))

        // Lagging REST sync trying to publish bar N-1 on the same (BTCUSDT, 5m) MUST be rejected
        val staleBarPrev = barN.copy(
            capturedAtMs = 600_500L,
            decisionBarCloseTimeMs = 299_999L,
            closedCandle = candle(120.0, openTime = 0L, closeTime = 299_999L),
            row = barN.row.copy(livePrice = 120.0, confirmedStage = "RANGEBOUND / ROTATION", polarityAgeBars = 0)
        )
        assertFalse(latest.publishIfNotRegressing(staleBarPrev))
        assertEquals(599_999L, latest.readInstant()!!.decisionBarCloseTimeMs)
        assertEquals("EARLY BULL", latest.readInstantForSymbol("BTCUSDT")!!.row.confirmedStage)
        assertEquals(1, latest.readInstantForSymbol("BTCUSDT")!!.polarityAgeBars)

        // Same closed bar with refreshed live price IS accepted
        val sameBarLiveRefresh = barN.copy(
            capturedAtMs = 601_000L,
            row = barN.row.copy(livePrice = 126.5)
        )
        assertTrue(latest.publishIfNotRegressing(sameBarLiveRefresh))
        assertEquals(126.5, latest.readInstant()!!.row.livePrice, 1e-6)

        // Switching timeframe (5m -> 15m) on the same symbol IS accepted even with a different closeTime
        val snap15m = barN.copy(
            capturedAtMs = 602_000L,
            decisionBarCloseTimeMs = 299_999L,
            futuresDataPeriodUsed = "15m",
            row = barN.row.copy(timeframe = "15m", livePrice = 127.0)
        )
        assertTrue(latest.publishIfNotRegressing(snap15m))
        assertEquals("15m", latest.readInstantForSymbol("BTCUSDT")!!.row.timeframe)
        assertEquals(299_999L, latest.readInstant()!!.decisionBarCloseTimeMs)
    }
}
