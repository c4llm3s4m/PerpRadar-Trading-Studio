package com.siam.perpradartradingstudio.data.harvest

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.siam.perpradartradingstudio.data.model.StudioHarvestManifest
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ExportBundleResult(
    val zipFile: File,
    val manifest: StudioHarvestManifest
)

/**
 * Exports clean `.zip` bundles compatible with PerpRadarML and PerpRadarAnalyzer (Spec §7):
 * - manifest.json
 * - schema_studio_v1.json
 * - baseline_bars.csv (idle-bar control group)
 * - bars_5m.csv (alias matching PerpRadarML `load_harvest_zips.py` loader)
 * - trade_events.csv (PRE/t0/POST/EXIT rows; NO free-text journal notes)
 * - trades_summary.csv (1 row per trade with Two-Timestamp Parity & outcome class)
 * - trades_journal.json (human journal including optional free-text notes)
 */
object HarvestZipExporter {

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    fun exportToZip(
        harvester: TelemetryHarvester,
        exportDir: File,
        activeTimeframe: String = "5m",
        nowMs: Long = System.currentTimeMillis()
    ): ExportBundleResult {
        exportDir.mkdirs()
        val tsFmt = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val zipName = "perpradar_studio_ml_${tsFmt.format(Date(nowMs))}.zip"
        val zipFile = File(exportDir, zipName)

        val baselineLines = harvester.readBaselineCsvLines()
        val baselineContent = baselineLines.joinToString("\n") + "\n"
        val tradeEventsContent = harvester.buildTradeEventsCsv()
        val tradeSummaryContent = harvester.buildTradesSummaryCsv()
        val tradeJournalContent = harvester.buildTradesJournalJson()
        val trades = harvester.tradeRecords.value

        val barCloseTimes = baselineLines.drop(1).mapNotNull { line ->
            line.split(',').getOrNull(7)?.toLongOrNull()
        }
        val eventRowCount = (tradeEventsContent.lines().count { it.isNotBlank() } - 1).coerceAtLeast(0)

        val manifest = StudioHarvestManifest(
            schemaVersion = StudioHarvestSchema.PERP_RADAR_SCHEMA_VERSION,
            studioSchemaVersion = StudioHarvestSchema.STUDIO_SCHEMA_VERSION,
            baselineHeaderFingerprint = StudioHarvestSchema.baselineHeaderFingerprint,
            tradeEventsHeaderFingerprint = StudioHarvestSchema.tradeEventsHeaderFingerprint,
            createdAtMs = nowMs,
            baselineRowCount = (baselineLines.size - 1).coerceAtLeast(0),
            tradeCount = trades.size,
            closedTradeCount = trades.count { it.isFinalized },
            tradeEventRowCount = eventRowCount,
            firstBarCloseTimeMs = barCloseTimes.minOrNull(),
            lastBarCloseTimeMs = barCloseTimes.maxOrNull()
        )

        val manifestJson = json.encodeToString(StudioHarvestManifest.serializer(), manifest)
        val schemaJson = json.encodeToString(StudioSchemaDoc.serializer(), StudioHarvestSchema.schemaDoc)
        val barsEntryName = "bars_${activeTimeframe.lowercase(Locale.US)}.csv"

        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            writeEntry(zos, "manifest.json", manifestJson)
            writeEntry(zos, "schema_studio_v1.json", schemaJson)
            writeEntry(zos, "baseline_bars.csv", baselineContent)
            writeEntry(zos, barsEntryName, baselineContent)
            writeEntry(zos, "trade_events.csv", tradeEventsContent)
            writeEntry(zos, "trades_summary.csv", tradeSummaryContent)
            writeEntry(zos, "trades_journal.json", tradeJournalContent)
        }

        harvester.markExportCompleted(zipName)
        return ExportBundleResult(zipFile = zipFile, manifest = manifest)
    }

    fun buildShareIntent(context: Context, zipFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            zipFile
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "PerpRadar Trading Studio ML Export (${zipFile.name})")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun writeEntry(zos: ZipOutputStream, name: String, content: String) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }
}
