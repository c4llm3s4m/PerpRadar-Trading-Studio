package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.harvest.HarvestZipExporter
import com.siam.perpradartradingstudio.data.harvest.TelemetryHarvester
import com.siam.perpradartradingstudio.data.model.EntryTag
import com.siam.perpradartradingstudio.data.model.ExitTag
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.OrderSide
import com.siam.perpradartradingstudio.data.model.OrderType
import com.siam.perpradartradingstudio.data.model.OutcomeClass
import com.siam.perpradartradingstudio.data.model.PaperPosition
import com.siam.perpradartradingstudio.data.model.ScannerRowState
import com.siam.perpradartradingstudio.data.model.TelemetrySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

class TelemetryHarvesterExportTest {

    private fun snap(barIndex: Int): TelemetrySnapshot {
        val openTime = 1_700_000_000_000L + barIndex * 300_000L
        val closeTime = openTime + 299_999L
        val candle = KlineCandle(openTime, 100.0 + barIndex, 102.0 + barIndex, 99.0 + barIndex, 101.0 + barIndex, 1000.0, closeTime, 100_000.0, 50, 600.0, 60_000.0)
        return TelemetrySnapshot(
            capturedAtMs = closeTime + 1_200L,
            decisionBarCloseTimeMs = closeTime,
            futuresDataPeriodUsed = "5m",
            closedCandle = candle,
            latestClosedIsLastCandle = true,
            hasWsTick = true,
            row = ScannerRowState("BTCUSDT", "5m", candle.close, candle.open, 1.5, 5_000_000.0)
        )
    }

    @Test
    fun harvester_capturesPreT0PostExitDeduplicatesBaselineAndExcludesHumanNotesFromCsv() {
        val tmpDir = Files.createTempDirectory("studio_harvest_test").toFile()
        val exportDir = File(tmpDir, "exports")
        try {
            val harvester = TelemetryHarvester(harvestDir = tmpDir, preBarsCount = 5, postBarsCount = 3)
            // Feed 6 closed bars (plus 1 duplicate)
            for (i in 0..5) {
                harvester.onClosedBar(snap(i))
            }
            harvester.onClosedBar(snap(5)) // duplicate must be ignored
            assertEquals(6, harvester.status.value.baselineBarCount)

            val t0 = snap(5)
            val secretNote = "SECRET_DISCRETIONARY_NOTE_DO_NOT_PUT_IN_ML_CSV"
            val pos = PaperPosition(
                id = "trade_1",
                symbol = "BTCUSDT",
                timeframe = "5m",
                side = OrderSide.LONG,
                orderType = OrderType.MARKET,
                leverage = 3,
                initialMarginUsd = 500.0,
                remainingMarginUsd = 500.0,
                initialNotionalUsd = 1500.0,
                remainingNotionalUsd = 1500.0,
                remainingQuantity = 14.0,
                entryPrice = 106.0,
                currentPrice = 106.0,
                stopLossPrice = 103.0,
                takeProfitPrice = 112.0,
                liquidationPrice = 71.0,
                entryFeeUsd = 0.75,
                lastFundingSettledAtMs = t0.capturedAtMs,
                entryTag = EntryTag.FLUSH_ABSORPTION,
                note = secretNote,
                decisionBarCloseTimeMs = t0.decisionBarCloseTimeMs,
                entryExecutionTimeMs = t0.decisionBarCloseTimeMs + 4_200L,
                intraBarDeltaMs = 4_200L
            )
            val rec = harvester.recordTradeEntry(pos, t0)
            assertEquals(5, rec.preWindow.size)
            assertEquals(-5, rec.preWindow.first().barOffset)
            assertEquals(-1, rec.preWindow.last().barOffset)

            // Feed 4 future bars -> POST window caps at 3
            for (i in 6..9) {
                harvester.onClosedBar(snap(i))
            }
            val closedPos = pos.copy(
                exitPrice = 112.0,
                exitFeeUsd = 0.80,
                realizedGrossPnlUsd = 84.0,
                realizedNetPnlUsd = 82.45,
                realizedNetPnlPct = 16.49,
                mfePct = 17.0,
                maePct = -1.2,
                holdDurationMs = 900_000L,
                exitTag = ExitTag.PROFIT_TARGET_HIT,
                outcomeClass = OutcomeClass.POSITIVE,
                closedAtMs = snap(8).capturedAtMs,
                isOpen = false
            )
            harvester.recordTradeExit(closedPos, snap(8))

            val bundle = HarvestZipExporter.exportToZip(harvester, exportDir, activeTimeframe = "5m")
            assertTrue(bundle.zipFile.exists())
            assertEquals(10, bundle.manifest.baselineRowCount)
            assertEquals(1, bundle.manifest.tradeCount)
            assertEquals(1, bundle.manifest.closedTradeCount)
            // 5 PRE + 1 T0 + 3 POST + 1 EXIT = 10 rows
            assertEquals(10, bundle.manifest.tradeEventRowCount)

            ZipFile(bundle.zipFile).use { zip ->
                val names = zip.entries().toList().map { it.name }.toSet()
                assertTrue(names.contains("manifest.json"))
                assertTrue(names.contains("schema_studio_v1.json"))
                assertTrue(names.contains("baseline_bars.csv"))
                assertTrue(names.contains("bars_5m.csv"))
                assertTrue(names.contains("trade_events.csv"))
                assertTrue(names.contains("trades_summary.csv"))
                assertTrue(names.contains("trades_journal.json"))

                val eventsCsv = zip.getInputStream(zip.getEntry("trade_events.csv")).bufferedReader().readText()
                val summaryCsv = zip.getInputStream(zip.getEntry("trades_summary.csv")).bufferedReader().readText()
                val journalJson = zip.getInputStream(zip.getEntry("trades_journal.json")).bufferedReader().readText()

                // Strictly exclude free-text note from ML CSV feature matrices
                assertFalse(eventsCsv.contains(secretNote))
                assertFalse(summaryCsv.contains(secretNote))
                // Preserved inside human journal JSON
                assertTrue(journalJson.contains(secretNote))
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
