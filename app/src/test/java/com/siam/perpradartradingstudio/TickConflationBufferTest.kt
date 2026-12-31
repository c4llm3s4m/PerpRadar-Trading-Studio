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
import org.junit.Assert.assertNotNull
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
    }
}
