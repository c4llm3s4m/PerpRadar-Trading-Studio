package com.siam.perpradartradingstudio

import com.siam.perpradartradingstudio.data.engine.BarAlignedTelemetrySeriesBuilder
import com.siam.perpradartradingstudio.data.engine.RavvEngine
import com.siam.perpradartradingstudio.data.engine.RawIntensityEngine
import com.siam.perpradartradingstudio.data.engine.TsiEngine
import com.siam.perpradartradingstudio.data.model.ChartAxisTimezone
import com.siam.perpradartradingstudio.data.model.ChartIndicatorBundle
import com.siam.perpradartradingstudio.data.model.ChartPaneSettings
import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.IndicatorSettingsTab
import com.siam.perpradartradingstudio.data.model.KlineCandle
import com.siam.perpradartradingstudio.data.model.OpenInterestHistResponse
import com.siam.perpradartradingstudio.data.model.Pane2Mode
import com.siam.perpradartradingstudio.data.model.Pane3Mode
import com.siam.perpradartradingstudio.data.model.RavvPriceSource
import com.siam.perpradartradingstudio.data.model.RegimeShadeMode
import com.siam.perpradartradingstudio.data.model.ValtMoveMode
import com.siam.perpradartradingstudio.data.model.acceptHexColorInput
import com.siam.perpradartradingstudio.data.model.parseColorHexToArgb
import com.siam.perpradartradingstudio.data.model.sanitizeColorHex
import com.siam.perpradartradingstudio.data.network.TickConflationBuffer
import com.siam.perpradartradingstudio.data.settings.IndicatorKeyValueStore
import com.siam.perpradartradingstudio.data.settings.IndicatorSettingsStore
import com.siam.perpradartradingstudio.data.settings.PersistedStudioSettings
import com.siam.perpradartradingstudio.ui.chart.ChartCrosshairMath
import com.siam.perpradartradingstudio.ui.chart.CrosshairPane
import com.siam.perpradartradingstudio.ui.chart.PaneScaleMetrics
import com.siam.perpradartradingstudio.ui.viewmodel.TradingStudioViewModel
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class IndicatorSettingsStoreTest {

    private class InMemoryKv : IndicatorKeyValueStore {
        val map = LinkedHashMap<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
    }

    @Test
    fun roundTripSerializationPreservesAllIndicatorAndChartPaneSettingsAcrossRestart() {
        val kv = InMemoryKv()
        val writerStore = IndicatorSettingsStore(kv)

        val customIndicators = IndicatorSettings(
            // RAVV
            ravvEnabled = false,
            ravvAdxLen = 21,
            ravvAdxThreshold = 30.5,
            ravvPriceSource = RavvPriceSource.OHLC4,
            ravvMult1 = 1.25,
            ravvMult2 = 2.0,
            ravvMult3 = 3.25,
            ravvShowBands = false,
            ravvShowClouds = false,
            ravvShowLabels = false,
            ravvShowCandleColors = false,
            ravvVwapColorHex = " #38bdf8 ",
            ravvU1ColorHex = "#ffeb3b",
            ravvU2ColorHex = "#e6ff5500",
            ravvU3ColorHex = "#ea3943",
            ravvL1ColorHex = "#16c784",
            ravvL2ColorHex = "#00e6ff",
            ravvL3ColorHex = "#0055ff",
            // Raw Intensity (RIT)
            rawEnabled = false,
            rawVolSource = ValtMoveMode.BODY_ONLY,
            rawValtPeriod = 35,
            rawMinFloorPct = 0.85,
            rawHighTargetPct = 3.4,
            rawSpikeMult = 2.3,
            rawDropMult = 0.35,
            rawShowMaLine = false,
            rawShowThresholds = false,
            rawRiseColorHex = "#00e6ff",
            rawFallColorHex = "#f59e0b",
            rawMaColorHex = "#ffffff",
            // TSI
            tsiEnabled = false,
            tsiTargetVolPct = 2.25,
            tsiVolSource = ValtMoveMode.FULL_CANDLE,
            tsiValtPeriod = 28,
            tsiAdxLen = 18,
            tsiAdxThreshold = 24.5,
            tsiZoneAtrMult = 2.1,
            tsiOiLookback = 12,
            tsiShowThresholds = false,
            tsiStrongColorHex = "#00e6ff",
            tsiModColorHex = "#16c784",
            tsiNeutColorHex = "#f59e0b",
            tsiDeadColorHex = "#a855f7"
        )
        val customChartPanes = ChartPaneSettings(
            showIndicatorAxisPills = false,
            crosshairMagnetEnabled = true,
            crosshairLockEnabled = true,
            showOiDeltaHist = false,
            showOi20Line = true,
            showOfDeltaLine = false,
            showEffortLine = true,
            showPane2 = true,
            showPane3 = false,
            pane2Mode = Pane2Mode.TSI,
            pane3Mode = Pane3Mode.RAW_INTENSITY,
            regimeShadeMode = RegimeShadeMode.ORDER_FLOW,
            axisTimezone = ChartAxisTimezone.LOCAL,
            includeBtcContext = false,
            conflationCadenceMs = 200L
        )

        writerStore.save(
            PersistedStudioSettings(
                indicatorSettings = customIndicators,
                chartPaneSettings = customChartPanes
            )
        )

        // Simulate fresh app restart using a brand new store reading the same backing storage
        val restartedStore = IndicatorSettingsStore(kv)
        val loaded = restartedStore.load()

        assertEquals(customIndicators.validated(), loaded.indicatorSettings)
        assertEquals(customChartPanes.validated(), loaded.chartPaneSettings)

        // Explicit spot checks for normalized uppercase hex & every Chart & Panes toggle
        assertEquals("#38BDF8", loaded.indicatorSettings.ravvVwapColorHex)
        assertEquals("#E6FF5500", loaded.indicatorSettings.ravvU2ColorHex)
        assertEquals("#00E6FF", loaded.indicatorSettings.tsiStrongColorHex)
        assertEquals("#FFFFFF", loaded.indicatorSettings.rawMaColorHex)
        assertEquals(RavvPriceSource.OHLC4, loaded.indicatorSettings.ravvPriceSource)
        assertFalse(loaded.chartPaneSettings.showIndicatorAxisPills)
        assertTrue(loaded.chartPaneSettings.crosshairMagnetEnabled)
        assertTrue(loaded.chartPaneSettings.crosshairLockEnabled)
        assertFalse(loaded.chartPaneSettings.showOiDeltaHist)
        assertTrue(loaded.chartPaneSettings.showOi20Line)
        assertFalse(loaded.chartPaneSettings.showOfDeltaLine)
        assertTrue(loaded.chartPaneSettings.showEffortLine)
        assertFalse(loaded.chartPaneSettings.showPane3)
        assertEquals(ChartAxisTimezone.LOCAL, loaded.chartPaneSettings.axisTimezone)
        assertEquals(200L, loaded.chartPaneSettings.conflationCadenceMs)
    }

    @Test
    fun invalidHexColorsFallbackToDefaultsAndNumericBoundsClampSafely() {
        assertEquals("#00E6FF", sanitizeColorHex("  #00e6ff ", "#FFFFFF"))
        assertEquals("#B3FFAA00", sanitizeColorHex("#b3ffaa00", "#FFFFFF"))
        assertEquals("#FFFFFF", sanitizeColorHex("00E6FF", "#FFFFFF"))
        assertEquals("#FFFFFF", sanitizeColorHex("#12345", "#FFFFFF"))
        assertEquals("#FFFFFF", sanitizeColorHex("#1234567", "#FFFFFF"))
        assertEquals("#FFFFFF", sanitizeColorHex("#GGGGGG", "#FFFFFF"))
        assertEquals("#FFFFFF", sanitizeColorHex("", "#FFFFFF"))
        assertEquals("#FFFFFF", sanitizeColorHex("   ", "#FFFFFF"))

        val kv = InMemoryKv()
        val store = IndicatorSettingsStore(kv)

        val saved = store.save(
            PersistedStudioSettings(
                indicatorSettings = IndicatorSettings(
                    ravvAdxLen = 999,
                    ravvAdxThreshold = Double.NaN,
                    ravvMult1 = 0.0,
                    ravvMult2 = Double.POSITIVE_INFINITY,
                    ravvMult3 = 99.0,
                    ravvVwapColorHex = "not-a-hex",
                    ravvU1ColorHex = "#12345",
                    ravvU2ColorHex = "FF5500",
                    ravvU3ColorHex = "#ZZZZZZ",
                    ravvL1ColorHex = "",
                    ravvL2ColorHex = "#1234567",
                    ravvL3ColorHex = "#123456789",
                    rawValtPeriod = 0,
                    rawMinFloorPct = -5.0,
                    rawHighTargetPct = 0.0,
                    rawSpikeMult = -3.0,
                    rawDropMult = 42.0,
                    rawRiseColorHex = "bad",
                    rawFallColorHex = "#12",
                    rawMaColorHex = "   ",
                    tsiTargetVolPct = Double.NaN,
                    tsiValtPeriod = 500,
                    tsiAdxLen = 1,
                    tsiAdxThreshold = 150.0,
                    tsiZoneAtrMult = -1.0,
                    tsiOiLookback = 0,
                    tsiStrongColorHex = "123456",
                    tsiModColorHex = "#12345G",
                    tsiNeutColorHex = "",
                    tsiDeadColorHex = "rgb(1,2,3)"
                ),
                chartPaneSettings = ChartPaneSettings(conflationCadenceMs = 9_999L)
            )
        )

        val ind = saved.indicatorSettings
        assertEquals(IndicatorSettings.MAX_ADX_LEN, ind.ravvAdxLen)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_ADX_THRESHOLD, ind.ravvAdxThreshold, 1e-9)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_MULT_1, ind.ravvMult1, 1e-9)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_MULT_2, ind.ravvMult2, 1e-9)
        assertEquals(IndicatorSettings.MAX_MULT, ind.ravvMult3, 1e-9)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_VWAP_COLOR_HEX, ind.ravvVwapColorHex)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_U1_COLOR_HEX, ind.ravvU1ColorHex)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_U2_COLOR_HEX, ind.ravvU2ColorHex)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_U3_COLOR_HEX, ind.ravvU3ColorHex)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_L1_COLOR_HEX, ind.ravvL1ColorHex)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_L2_COLOR_HEX, ind.ravvL2ColorHex)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_L3_COLOR_HEX, ind.ravvL3ColorHex)

        assertEquals(IndicatorSettings.MIN_PERIOD, ind.rawValtPeriod)
        assertEquals(0.0, ind.rawMinFloorPct, 1e-9)
        assertEquals(IndicatorSettings.DEFAULT_RAW_HIGH_TARGET_PCT, ind.rawHighTargetPct, 1e-9)
        assertEquals(IndicatorSettings.DEFAULT_RAW_SPIKE_MULT, ind.rawSpikeMult, 1e-9)
        assertEquals(IndicatorSettings.MAX_DROP_MULT, ind.rawDropMult, 1e-9)
        assertEquals(IndicatorSettings.DEFAULT_RAW_RISE_COLOR_HEX, ind.rawRiseColorHex)
        assertEquals(IndicatorSettings.DEFAULT_RAW_FALL_COLOR_HEX, ind.rawFallColorHex)
        assertEquals(IndicatorSettings.DEFAULT_RAW_MA_COLOR_HEX, ind.rawMaColorHex)

        assertEquals(IndicatorSettings.DEFAULT_TSI_TARGET_VOL_PCT, ind.tsiTargetVolPct, 1e-9)
        assertEquals(IndicatorSettings.MAX_PERIOD, ind.tsiValtPeriod)
        assertEquals(IndicatorSettings.MIN_ADX_LEN, ind.tsiAdxLen)
        assertEquals(IndicatorSettings.MAX_ADX_THRESHOLD, ind.tsiAdxThreshold, 1e-9)
        assertEquals(IndicatorSettings.DEFAULT_TSI_ZONE_ATR_MULT, ind.tsiZoneAtrMult, 1e-9)
        assertEquals(IndicatorSettings.MIN_PERIOD, ind.tsiOiLookback)
        assertEquals(IndicatorSettings.DEFAULT_TSI_STRONG_COLOR_HEX, ind.tsiStrongColorHex)
        assertEquals(IndicatorSettings.DEFAULT_TSI_MOD_COLOR_HEX, ind.tsiModColorHex)
        assertEquals(IndicatorSettings.DEFAULT_TSI_NEUT_COLOR_HEX, ind.tsiNeutColorHex)
        assertEquals(IndicatorSettings.DEFAULT_TSI_DEAD_COLOR_HEX, ind.tsiDeadColorHex)

        assertEquals(TickConflationBuffer.MAX_CADENCE_MS, saved.chartPaneSettings.conflationCadenceMs)
    }

    @Test
    fun corruptAndPartialJsonFallBackSafelyAndSanitizeOnLoad() {
        val kv = InMemoryKv()
        kv.putString(IndicatorSettingsStore.STORAGE_KEY, "{broken json!!!")
        val store = IndicatorSettingsStore(kv)

        assertEquals(PersistedStudioSettings(), store.load())

        // Partial JSON with unknown keys, invalid hex, and out-of-range value
        kv.putString(
            IndicatorSettingsStore.STORAGE_KEY,
            """
            {
              "version": 99,
              "futureUnusedKey": "ignore-me",
              "indicatorSettings": {
                "ravvAdxLen": 25,
                "ravvVwapColorHex": "BAD_HEX",
                "tsiAdxLen": 0
              },
              "chartPaneSettings": {
                "axisTimezone": "LOCAL",
                "conflationCadenceMs": 10
              }
            }
            """.trimIndent()
        )
        val loaded = store.load()
        assertEquals(PersistedStudioSettings.CURRENT_VERSION, loaded.version)
        assertEquals(25, loaded.indicatorSettings.ravvAdxLen)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_VWAP_COLOR_HEX, loaded.indicatorSettings.ravvVwapColorHex)
        assertEquals(IndicatorSettings.MIN_ADX_LEN, loaded.indicatorSettings.tsiAdxLen)
        assertEquals(ChartAxisTimezone.LOCAL, loaded.chartPaneSettings.axisTimezone)
        assertEquals(TickConflationBuffer.MIN_CADENCE_MS, loaded.chartPaneSettings.conflationCadenceMs)
    }

    @Test
    fun resetTabRestoresOnlyTargetTabAndResetAllClearsStorage() {
        val kv = InMemoryKv()
        val store = IndicatorSettingsStore(kv)

        store.save(
            PersistedStudioSettings(
                indicatorSettings = IndicatorSettings(
                    ravvEnabled = false,
                    ravvAdxLen = 30,
                    ravvPriceSource = RavvPriceSource.CLOSE,
                    ravvShowClouds = false,
                    ravvVwapColorHex = "#FF5252",
                    tsiEnabled = false,
                    tsiTargetVolPct = 3.0,
                    tsiShowThresholds = false,
                    tsiStrongColorHex = "#38BDF8",
                    rawEnabled = false,
                    rawValtPeriod = 40,
                    rawShowMaLine = false,
                    rawMaColorHex = "#FFFFFF"
                ),
                chartPaneSettings = ChartPaneSettings(
                    showIndicatorAxisPills = false,
                    crosshairMagnetEnabled = true,
                    crosshairLockEnabled = true,
                    showOiDeltaHist = false,
                    showEffortLine = false,
                    axisTimezone = ChartAxisTimezone.LOCAL,
                    conflationCadenceMs = 250L
                )
            )
        )

        // 1. Reset RAVV only
        val afterRavv = store.resetTab(IndicatorSettingsTab.RAVV)
        assertTrue(afterRavv.indicatorSettings.ravvEnabled)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_ADX_LEN, afterRavv.indicatorSettings.ravvAdxLen)
        assertEquals(RavvPriceSource.HLC3, afterRavv.indicatorSettings.ravvPriceSource)
        assertTrue(afterRavv.indicatorSettings.ravvShowClouds)
        assertEquals(IndicatorSettings.DEFAULT_RAVV_VWAP_COLOR_HEX, afterRavv.indicatorSettings.ravvVwapColorHex)
        // Other 3 tabs untouched
        assertFalse(afterRavv.indicatorSettings.tsiEnabled)
        assertEquals(3.0, afterRavv.indicatorSettings.tsiTargetVolPct, 1e-9)
        assertEquals(40, afterRavv.indicatorSettings.rawValtPeriod)
        assertEquals(ChartAxisTimezone.LOCAL, afterRavv.chartPaneSettings.axisTimezone)

        // 2. Reset TSI only
        val afterTsi = store.resetTab(IndicatorSettingsTab.TSI)
        assertTrue(afterTsi.indicatorSettings.tsiEnabled)
        assertEquals(IndicatorSettings.DEFAULT_TSI_TARGET_VOL_PCT, afterTsi.indicatorSettings.tsiTargetVolPct, 1e-9)
        assertTrue(afterTsi.indicatorSettings.tsiShowThresholds)
        assertEquals(IndicatorSettings.DEFAULT_TSI_STRONG_COLOR_HEX, afterTsi.indicatorSettings.tsiStrongColorHex)
        // RIT & Chart/Panes still untouched
        assertFalse(afterTsi.indicatorSettings.rawEnabled)
        assertEquals(40, afterTsi.indicatorSettings.rawValtPeriod)
        assertFalse(afterTsi.chartPaneSettings.showOiDeltaHist)

        // 3. Reset RIT only
        val afterRit = store.resetTab(IndicatorSettingsTab.RIT)
        assertTrue(afterRit.indicatorSettings.rawEnabled)
        assertEquals(IndicatorSettings.DEFAULT_RAW_VALT_PERIOD, afterRit.indicatorSettings.rawValtPeriod)
        assertTrue(afterRit.indicatorSettings.rawShowMaLine)
        assertEquals(IndicatorSettings.DEFAULT_RAW_MA_COLOR_HEX, afterRit.indicatorSettings.rawMaColorHex)
        // Chart/Panes still untouched
        assertFalse(afterRit.chartPaneSettings.showIndicatorAxisPills)
        assertEquals(ChartAxisTimezone.LOCAL, afterRit.chartPaneSettings.axisTimezone)

        // 4. Reset Chart & Panes
        val afterChart = store.resetTab(IndicatorSettingsTab.CHART_PANES)
        assertEquals(ChartPaneSettings(), afterChart.chartPaneSettings)

        // 5. Reset All removes key cleanly
        store.saveIndicatorSettings(IndicatorSettings(ravvAdxLen = 50))
        val cleared = store.resetAll()
        assertEquals(PersistedStudioSettings(), cleared)
        assertNull(kv.getString(IndicatorSettingsStore.STORAGE_KEY))
    }

    @Test
    fun recomputeDiffDistinguishesVisualOnlyVsMathChanges() {
        val base = IndicatorSettings()

        val visualOnly = base.copy(
            ravvEnabled = false,
            ravvShowBands = false,
            ravvShowClouds = false,
            ravvShowLabels = false,
            ravvShowCandleColors = false,
            ravvVwapColorHex = "#38BDF8",
            tsiEnabled = false,
            tsiShowThresholds = false,
            tsiStrongColorHex = "#38BDF8",
            rawEnabled = false,
            rawShowMaLine = false,
            rawShowThresholds = false,
            rawMaColorHex = "#38BDF8"
        )
        assertFalse(visualOnly.requiresAnyEngineRecompute(base))

        val ravvMath = base.copy(ravvPriceSource = RavvPriceSource.HIGH)
        assertTrue(ravvMath.requiresRavvRecompute(base))
        assertFalse(ravvMath.requiresRawRecompute(base))
        assertFalse(ravvMath.requiresTsiRecompute(base))

        val tsiMath = base.copy(tsiZoneAtrMult = 2.5)
        assertFalse(tsiMath.requiresRavvRecompute(base))
        assertFalse(tsiMath.requiresRawRecompute(base))
        assertTrue(tsiMath.requiresTsiRecompute(base))

        val ritMath = base.copy(rawSpikeMult = 2.5)
        assertFalse(ritMath.requiresRavvRecompute(base))
        assertTrue(ritMath.requiresRawRecompute(base))
        assertFalse(ritMath.requiresTsiRecompute(base))
    }

    @Test
    fun ravvEngineRespectsPriceSourceAndCustomMultipliers() {
        var price = 100.0
        val candles = (0 until 50).map { i ->
            val openTime = 1_700_000_000_000L + i * 300_000L
            val open = price
            val close = open + if (i < 10) 0.1 else 2.5
            val high = close + 2.0
            val low = open - 1.5
            price = close
            KlineCandle(openTime, open, high, low, close, 1_000.0 + i * 10.0, openTime + 299_999L, 100_000.0, 50, 600.0, 60_000.0)
        }

        val hlc3Pts = RavvEngine.evaluate(candles, IndicatorSettings(ravvPriceSource = RavvPriceSource.HLC3))
        val highPts = RavvEngine.evaluate(
            candles,
            IndicatorSettings(ravvPriceSource = RavvPriceSource.HIGH, ravvMult1 = 1.5, ravvMult2 = 2.5, ravvMult3 = 4.0)
        )

        val lastHlc3 = hlc3Pts.last()
        val lastHigh = highPts.last()
        assertTrue(lastHlc3.trendActive && lastHigh.trendActive)
        val hlc3Vwap = requireNotNull(lastHlc3.adxVwap)
        val highVwap = requireNotNull(lastHigh.adxVwap)
        val highDev = requireNotNull(lastHigh.dev)
        assertNotEquals(hlc3Vwap, highVwap, 1e-3)
        assertTrue("HIGH-source VWAP should exceed HLC3-source VWAP", highVwap > hlc3Vwap)
        assertEquals(highVwap + highDev * 1.5, requireNotNull(lastHigh.upper1), 1e-6)
        assertEquals(highVwap + highDev * 2.5, requireNotNull(lastHigh.upper2), 1e-6)
        assertEquals(highVwap + highDev * 4.0, requireNotNull(lastHigh.upper3), 1e-6)
    }

    @Test
    fun paneHeaderTapMapsToExpectedIndicatorSettingsTab() {
        assertEquals(
            IndicatorSettingsTab.RAVV,
            TradingStudioViewModel.resolveSettingsTabForPane(CrosshairPane.MAIN, Pane2Mode.OI_FLOW, Pane3Mode.SMPE_RATIO)
        )
        assertEquals(
            IndicatorSettingsTab.TSI,
            TradingStudioViewModel.resolveSettingsTabForPane(CrosshairPane.PANE_2, Pane2Mode.TSI, Pane3Mode.SMPE_RATIO)
        )
        assertEquals(
            IndicatorSettingsTab.RIT,
            TradingStudioViewModel.resolveSettingsTabForPane(CrosshairPane.PANE_2, Pane2Mode.RAW_INTENSITY, Pane3Mode.SMPE_RATIO)
        )
        assertEquals(
            IndicatorSettingsTab.CHART_PANES,
            TradingStudioViewModel.resolveSettingsTabForPane(CrosshairPane.PANE_2, Pane2Mode.OI_FLOW, Pane3Mode.SMPE_RATIO)
        )
        assertEquals(
            IndicatorSettingsTab.TSI,
            TradingStudioViewModel.resolveSettingsTabForPane(CrosshairPane.PANE_3, Pane2Mode.OI_FLOW, Pane3Mode.TSI)
        )
        assertEquals(
            IndicatorSettingsTab.RIT,
            TradingStudioViewModel.resolveSettingsTabForPane(CrosshairPane.PANE_3, Pane2Mode.OI_FLOW, Pane3Mode.RAW_INTENSITY)
        )
        assertEquals(
            IndicatorSettingsTab.CHART_PANES,
            TradingStudioViewModel.resolveSettingsTabForPane(CrosshairPane.PANE_3, Pane2Mode.OI_FLOW, Pane3Mode.SMPE_RATIO)
        )
    }

    @Test
    fun parseColorHexToArgbRejectsSignedAndMalformedHexStrings() {
        val fallback = 0xFF112233L
        assertEquals(0xFF00E6FFL, parseColorHexToArgb("#00e6ff", fallback))
        assertEquals(0xB3FFAA00L, parseColorHexToArgb("  #b3ffaa00 ", fallback))
        assertEquals(0xFF38BDF8L, parseColorHexToArgb("38BDF8", fallback))

        // Signed strings of length 8 must NEVER parse via Long.toLongOrNull(16)
        assertEquals(fallback, parseColorHexToArgb("-1234567", fallback))
        assertEquals(fallback, parseColorHexToArgb("+1234567", fallback))
        assertEquals(fallback, parseColorHexToArgb("#-1234567", fallback))
        assertEquals(fallback, parseColorHexToArgb("#+1234567", fallback))
        assertEquals(fallback, parseColorHexToArgb("-12345", fallback))
        assertEquals(fallback, parseColorHexToArgb("+12345", fallback))
        assertEquals(fallback, parseColorHexToArgb("", fallback))
        assertEquals(fallback, parseColorHexToArgb("#12345", fallback))
        assertEquals(fallback, parseColorHexToArgb("#GGGGGG", fallback))
    }

    @Test
    fun malformedPayloadsAndUnknownEnumsRecoverSafely() {
        val kv = InMemoryKv()
        val store = IndicatorSettingsStore(kv)

        for (bad in listOf("", "   ", "null", "[]", "123", """{"indicatorSettings":{"ravvAdxLen":"bad"}}""")) {
            kv.putString(IndicatorSettingsStore.STORAGE_KEY, bad)
            assertEquals("Expected defaults for payload: $bad", PersistedStudioSettings(), store.load())
        }

        // Unknown enum value coerces to default while preserving sibling saved fields
        kv.putString(
            IndicatorSettingsStore.STORAGE_KEY,
            """
            {
              "version": 1,
              "indicatorSettings": {
                "ravvAdxLen": 28,
                "ravvPriceSource": "FUTURE_UNKNOWN_SOURCE"
              },
              "chartPaneSettings": {
                "axisTimezone": "FUTURE_TZ",
                "showEffortLine": false
              }
            }
            """.trimIndent()
        )
        val coerced = store.load()
        assertEquals(28, coerced.indicatorSettings.ravvAdxLen)
        assertEquals(RavvPriceSource.HLC3, coerced.indicatorSettings.ravvPriceSource)
        assertEquals(ChartAxisTimezone.UTC, coerced.chartPaneSettings.axisTimezone)
        assertFalse(coerced.chartPaneSettings.showEffortLine)
    }

    @Test
    fun rebuildBundleIndicatorsPreventsLostRecomputeAcrossSequentialIndicatorEdits() {
        var price = 100.0
        val candles = (0 until 55).map { i ->
            val openTime = 1_700_000_000_000L + i * 300_000L
            val open = price
            val close = open + if (i < 12) 0.15 else 2.2
            val high = close + 2.5
            val low = open - 1.8
            price = close
            KlineCandle(openTime, open, high, low, close, 1_000.0 + i * 15.0, openTime + 299_999L, 100_000.0, 60, 650.0, 65_000.0)
        }

        val defaultSettings = IndicatorSettings()
        val initialBundle = BarAlignedTelemetrySeriesBuilder.build(
            candles = candles,
            timeframe = "5m",
            openInterestHist = emptyList(),
            topTraderPosition = emptyList(),
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "ESTABLISHED BULL",
            latestIsChoppy = false,
            settings = defaultSettings
        )
        assertEquals(defaultSettings, initialBundle.computedSettings)

        // Visual-only tweak must skip engine recomputation and preserve exact series references
        val visualOnly = defaultSettings.copy(
            ravvShowClouds = false,
            ravvVwapColorHex = "#38BDF8",
            tsiShowThresholds = false,
            rawShowMaLine = false
        )
        val afterVisual = TradingStudioViewModel.rebuildBundleIndicators(
            bundle = initialBundle,
            candles = candles,
            openInterestHist = emptyList(),
            timeframe = "5m",
            targetSettings = visualOnly
        )
        assertSame(initialBundle.ravv, afterVisual.ravv)
        assertSame(initialBundle.rawIntensity, afterVisual.rawIntensity)
        assertSame(initialBundle.tsi, afterVisual.tsi)
        assertEquals(visualOnly, afterVisual.computedSettings)

        // Simulate cancelled RAVV edit followed immediately by TSI + RIT edits before initialBundle updated:
        // bundle.computedSettings still has defaults, so ALL changed engines must recompute.
        val combinedTarget = visualOnly.copy(
            ravvPriceSource = RavvPriceSource.HIGH,
            ravvMult1 = 1.75,
            tsiTargetVolPct = 0.5,
            tsiVolSource = ValtMoveMode.FULL_CANDLE,
            rawVolSource = ValtMoveMode.BODY_ONLY,
            rawHighTargetPct = 0.6
        )
        val afterCombined = TradingStudioViewModel.rebuildBundleIndicators(
            bundle = initialBundle,
            candles = candles,
            openInterestHist = emptyList(),
            timeframe = "5m",
            targetSettings = combinedTarget
        )
        assertNotSame(initialBundle.ravv, afterCombined.ravv)
        assertNotSame(initialBundle.tsi, afterCombined.tsi)
        assertNotSame(initialBundle.rawIntensity, afterCombined.rawIntensity)
        assertEquals(combinedTarget, afterCombined.computedSettings)
        assertEquals(
            requireNotNull(RavvEngine.evaluate(candles, combinedTarget).last().adxVwap),
            requireNotNull(afterCombined.ravv.last().adxVwap),
            1e-9
        )
        assertEquals(
            TsiEngine.evaluate(candles, emptyList(), combinedTarget, timeframe = "5m").last().tsi,
            afterCombined.tsi.last().tsi,
            1e-9
        )
        assertEquals(
            RawIntensityEngine.evaluate(candles, combinedTarget).last().rawMovePct,
            afterCombined.rawIntensity.last().rawMovePct,
            1e-9
        )
        assertNotEquals(initialBundle.rawIntensity.last().rawMovePct, afterCombined.rawIntensity.last().rawMovePct, 1e-4)
        assertNotEquals(initialBundle.tsi.last().volScaleFactor, afterCombined.tsi.last().volScaleFactor, 1e-4)
    }

    @Test
    fun applyRebuiltIndicatorsIfMatchingRejectsMismatchedWindowsAndDriftedSettings() {
        var price = 100.0
        val candles = (0 until 40).map { i ->
            val openTime = 1_700_000_000_000L + i * 300_000L
            val open = price
            val close = open + 1.5
            price = close
            KlineCandle(openTime, open, close + 1.0, open - 1.0, close, 1_000.0, openTime + 299_999L, 100_000.0, 40, 600.0, 60_000.0)
        }
        val baseSettings = IndicatorSettings()
        val editedSettings = baseSettings.copy(ravvAdxLen = 21, ravvMult1 = 1.4)
        val currentBundle = BarAlignedTelemetrySeriesBuilder.build(
            candles = candles,
            timeframe = "5m",
            openInterestHist = emptyList(),
            topTraderPosition = emptyList(),
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "ESTABLISHED BULL",
            latestIsChoppy = false,
            settings = baseSettings
        )
        val rebuilt = TradingStudioViewModel.rebuildBundleIndicators(
            bundle = currentBundle,
            candles = candles,
            openInterestHist = emptyList(),
            timeframe = "5m",
            targetSettings = editedSettings
        )

        // 1. Rejects empty current bundle (never attaches orphan indicator series to empty candles)
        assertNull(
            TradingStudioViewModel.applyRebuiltIndicatorsIfMatching(
                currentBundle = ChartIndicatorBundle(),
                rebuilt = rebuilt,
                currentTargetSettings = editedSettings,
                rebuiltSettings = editedSettings
            )
        )

        // 2. Rejects concurrent bar rollover (different size / trailing openTime)
        val rolledCandles = candles + KlineCandle(
            openTime = candles.last().openTime + 300_000L,
            open = price,
            high = price + 2.0,
            low = price - 1.0,
            close = price + 1.0,
            volume = 1_200.0,
            closeTime = candles.last().openTime + 599_999L,
            quoteVolume = 120_000.0,
            trades = 50,
            takerBuyBaseVolume = 700.0,
            takerBuyQuoteVolume = 70_000.0
        )
        assertNull(
            TradingStudioViewModel.applyRebuiltIndicatorsIfMatching(
                currentBundle = currentBundle.copy(candles = rolledCandles),
                rebuilt = rebuilt,
                currentTargetSettings = editedSettings,
                rebuiltSettings = editedSettings
            )
        )

        // 3. Rejects same-size shifted window (different leading/trailing openTime)
        val shiftedCandles = rolledCandles.drop(1)
        assertEquals(candles.size, shiftedCandles.size)
        assertNull(
            TradingStudioViewModel.applyRebuiltIndicatorsIfMatching(
                currentBundle = currentBundle.copy(candles = shiftedCandles),
                rebuilt = rebuilt,
                currentTargetSettings = editedSettings,
                rebuiltSettings = editedSettings
            )
        )

        // 4. Rejects when user reverted or further edited a math parameter while rebuild ran
        assertNull(
            TradingStudioViewModel.applyRebuiltIndicatorsIfMatching(
                currentBundle = currentBundle,
                rebuilt = rebuilt,
                currentTargetSettings = baseSettings,
                rebuiltSettings = editedSettings
            )
        )

        // 5. Visual-only drift on top of matching math inputs still commits cleanly
        val visualDrift = editedSettings.copy(ravvShowClouds = false, ravvVwapColorHex = "#38BDF8")
        val committed = requireNotNull(
            TradingStudioViewModel.applyRebuiltIndicatorsIfMatching(
                currentBundle = currentBundle,
                rebuilt = rebuilt,
                currentTargetSettings = visualDrift,
                rebuiltSettings = editedSettings
            )
        )
        assertSame(rebuilt.ravv, committed.ravv)
        assertSame(rebuilt.rawIntensity, committed.rawIntensity)
        assertSame(rebuilt.tsi, committed.tsi)
        assertEquals(editedSettings, committed.computedSettings)
    }

    @Test
    fun tsiAndRawIntensityEnginesReactToCustomSettingsParameters() {
        var price = 100.0
        val candles = (0 until 50).map { i ->
            val openTime = 1_700_000_000_000L + i * 300_000L
            val open = price
            val step = if (i == 49) 2.5 else 0.8
            val close = open + step
            val high = close + 1.4
            val low = open - 0.9
            price = close
            KlineCandle(openTime, open, high, low, close, 1_500.0 + i * 20.0, openTime + 299_999L, 150_000.0, 80, 950.0, 95_000.0)
        }
        val oiHist = candles.mapIndexed { i, c ->
            OpenInterestHistResponse(
                symbol = "BTCUSDT",
                sumOpenInterest = (10_000.0 + i * 120.0 + if (i == 49) 1_500.0 else 0.0).toString(),
                sumOpenInterestValue = ((10_000.0 + i * 120.0) * c.close).toString(),
                timestamp = c.closeTime + 1L
            )
        }

        // Raw Intensity: strict highTarget & low minFloor vs generous thresholds
        val ritStrict = RawIntensityEngine.evaluate(
            candles,
            IndicatorSettings(
                rawVolSource = ValtMoveMode.FULL_CANDLE,
                rawValtPeriod = 10,
                rawMinFloorPct = 0.1,
                rawHighTargetPct = 1.0,
                rawSpikeMult = 1.2,
                rawDropMult = 0.1
            )
        ).last()
        val ritRelaxed = RawIntensityEngine.evaluate(
            candles,
            IndicatorSettings(
                rawVolSource = ValtMoveMode.BODY_ONLY,
                rawValtPeriod = 30,
                rawMinFloorPct = 10.0,
                rawHighTargetPct = 20.0,
                rawSpikeMult = 5.0,
                rawDropMult = 0.9
            )
        ).last()
        assertTrue("Full candle move should exceed body-only move", ritStrict.rawMovePct > ritRelaxed.rawMovePct)
        assertTrue("Strict target should flag spike", ritStrict.isSpike)
        assertFalse("Strict floor should not flag drop", ritStrict.isDrop)
        assertTrue("High floor should flag drop", ritRelaxed.isDrop)

        // TSI: varying targetVolPct, volSource, zoneAtrMult, oiLookback shifts TSI output
        val tsiLowTarget = TsiEngine.evaluate(
            candles,
            oiHist,
            IndicatorSettings(
                tsiTargetVolPct = 0.5,
                tsiVolSource = ValtMoveMode.FULL_CANDLE,
                tsiZoneAtrMult = 0.5,
                tsiOiLookback = 5
            ),
            timeframe = "5m"
        ).last()
        val tsiHighTarget = TsiEngine.evaluate(
            candles,
            oiHist,
            IndicatorSettings(
                tsiTargetVolPct = 8.0,
                tsiVolSource = ValtMoveMode.BODY_ONLY,
                tsiZoneAtrMult = 5.0,
                tsiOiLookback = 25
            ),
            timeframe = "5m"
        ).last()
        assertTrue("Lower target vol + full candle should produce higher TSI", tsiLowTarget.tsi > tsiHighTarget.tsi)
        assertTrue("Lower target vol should produce higher volScaleFactor", tsiLowTarget.volScaleFactor > tsiHighTarget.volScaleFactor)
    }

    @Test
    fun disabledSubPaneCrosshairFallbackAndIndicatorInvalidationWorkCleanly() {
        val mainM = PaneScaleMetrics(pane = CrosshairPane.MAIN, paneTop = 0f, paneH = 400f, minVal = 90.0, maxVal = 110.0)
        val disabledTsiPane = PaneScaleMetrics(pane = CrosshairPane.PANE_2, paneTop = 500f, paneH = 120f, minVal = 0.0, maxVal = 0.0)
        val activeTsiPane = PaneScaleMetrics(pane = CrosshairPane.PANE_2, paneTop = 500f, paneH = 120f, minVal = 0.0, maxVal = 100.0)

        assertFalse(disabledTsiPane.isValid)
        assertTrue(activeTsiPane.isValid)
        assertEquals(CrosshairPane.MAIN, ChartCrosshairMath.resolveCrosshairTargetPane(disabledTsiPane, mainM).pane)
        assertEquals(CrosshairPane.PANE_2, ChartCrosshairMath.resolveCrosshairTargetPane(activeTsiPane, mainM).pane)
        assertEquals(CrosshairPane.MAIN, ChartCrosshairMath.resolveCrosshairTargetPane(null, mainM).pane)

        val enabled = IndicatorSettings(tsiEnabled = true, rawEnabled = true)
        val tsiOff = enabled.copy(tsiEnabled = false)
        val rawOff = enabled.copy(rawEnabled = false)

        assertTrue(
            TradingStudioViewModel.shouldClearSubPaneCrosshairForIndicatorChange(
                prev = enabled, next = tsiOff,
                crosshairPane = CrosshairPane.PANE_2,
                pane2Mode = Pane2Mode.TSI, pane3Mode = Pane3Mode.SMPE_RATIO
            )
        )
        assertTrue(
            TradingStudioViewModel.shouldClearSubPaneCrosshairForIndicatorChange(
                prev = enabled, next = tsiOff,
                crosshairPane = CrosshairPane.PANE_3,
                pane2Mode = Pane2Mode.OI_FLOW, pane3Mode = Pane3Mode.TSI
            )
        )
        assertTrue(
            TradingStudioViewModel.shouldClearSubPaneCrosshairForIndicatorChange(
                prev = enabled, next = rawOff,
                crosshairPane = CrosshairPane.PANE_2,
                pane2Mode = Pane2Mode.RAW_INTENSITY, pane3Mode = Pane3Mode.TSI
            )
        )
        assertTrue(
            TradingStudioViewModel.shouldClearSubPaneCrosshairForIndicatorChange(
                prev = enabled, next = rawOff,
                crosshairPane = CrosshairPane.PANE_3,
                pane2Mode = Pane2Mode.OI_FLOW, pane3Mode = Pane3Mode.RAW_INTENSITY
            )
        )
        assertFalse(
            TradingStudioViewModel.shouldClearSubPaneCrosshairForIndicatorChange(
                prev = enabled, next = tsiOff,
                crosshairPane = CrosshairPane.PANE_2,
                pane2Mode = Pane2Mode.OI_FLOW, pane3Mode = Pane3Mode.TSI
            )
        )
        assertFalse(
            TradingStudioViewModel.shouldClearSubPaneCrosshairForIndicatorChange(
                prev = enabled, next = rawOff,
                crosshairPane = CrosshairPane.MAIN,
                pane2Mode = Pane2Mode.RAW_INTENSITY, pane3Mode = Pane3Mode.RAW_INTENSITY
            )
        )
    }

    @Test
    fun hitTestPaneHeaderClampsStrictlyInsideOwningPaneBounds() {
        // Short landscape panes where pane2H (20px) is smaller than headerHitMinHeightPx (40px)
        val pane2Metrics = PaneScaleMetrics(pane = CrosshairPane.PANE_2, paneTop = 200f, paneH = 20f, minVal = 0.0, maxVal = 100.0)
        val pane3Metrics = PaneScaleMetrics(pane = CrosshairPane.PANE_3, paneTop = 220f, paneH = 40f, minVal = 0.0, maxVal = 100.0)
        val candidates = listOf(
            Triple(CrosshairPane.PANE_2, pane2Metrics, floatArrayOf(4f, 201f, 180f, 215f)),
            Triple(CrosshairPane.PANE_3, pane3Metrics, floatArrayOf(4f, 221f, 180f, 235f))
        )

        // Tap 2px above Pane 2 divider (inside Volume pane) must NOT bleed into Pane 2
        assertNull(ChartCrosshairMath.hitTestPaneHeader(50f, 198f, 300f, 12f, 40f, candidates))

        // Tap inside Pane 2 header returns PANE_2
        assertEquals(CrosshairPane.PANE_2, ChartCrosshairMath.hitTestPaneHeader(50f, 210f, 300f, 12f, 40f, candidates))

        // Tap inside Pane 3 (y=225) must hit PANE_3, NOT bleed from Pane 2's 40px minHeight
        assertEquals(CrosshairPane.PANE_3, ChartCrosshairMath.hitTestPaneHeader(50f, 225f, 300f, 12f, 40f, candidates))

        // Tap below Pane 3 bottom (in time axis) must NOT hit PANE_3
        assertNull(ChartCrosshairMath.hitTestPaneHeader(50f, 265f, 300f, 12f, 40f, candidates))

        // Tap past plotW (in right price axis) returns null
        assertNull(ChartCrosshairMath.hitTestPaneHeader(305f, 210f, 300f, 12f, 40f, candidates))

        // Hidden Pane 2 (null rect) allows Pane 3 to match cleanly
        val hiddenP2 = listOf(
            Triple(CrosshairPane.PANE_2, PaneScaleMetrics(pane = CrosshairPane.PANE_2), null),
            Triple(CrosshairPane.PANE_3, pane3Metrics, floatArrayOf(4f, 221f, 180f, 235f))
        )
        assertNull(ChartCrosshairMath.hitTestPaneHeader(50f, 210f, 300f, 12f, 40f, hiddenP2))
        assertEquals(CrosshairPane.PANE_3, ChartCrosshairMath.hitTestPaneHeader(50f, 228f, 300f, 12f, 40f, hiddenP2))
    }

    @Test
    fun reconcileIncomingBundleWithCurrentIndicatorsPreservesFreshSameWindowOverlays() {
        var price = 100.0
        val candles = (0 until 40).map { i ->
            val openTime = 1_700_000_000_000L + i * 300_000L
            val open = price
            val close = open + 1.5
            price = close
            KlineCandle(openTime, open, close + 1.2, open - 0.8, close, 1_200.0, openTime + 299_999L, 120_000.0, 70, 700.0, 70_000.0)
        }
        val staleSettings = IndicatorSettings(ravvAdxLen = 14)
        val freshSettings = IndicatorSettings(ravvAdxLen = 24, ravvMult1 = 1.75)

        val incomingStale = BarAlignedTelemetrySeriesBuilder.build(
            candles = candles,
            timeframe = "5m",
            openInterestHist = emptyList(),
            topTraderPosition = emptyList(),
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "ESTABLISHED BULL",
            latestIsChoppy = false,
            settings = staleSettings
        )
        val currentFresh = TradingStudioViewModel.rebuildBundleIndicators(
            bundle = incomingStale,
            candles = candles,
            openInterestHist = emptyList(),
            timeframe = "5m",
            targetSettings = freshSettings
        )

        // Same candle window: fresh overlays win over lagging stale REST/closed-bar build
        val reconciled = TradingStudioViewModel.reconcileIncomingBundleWithCurrentIndicators(
            currentBundle = currentFresh,
            incomingBundle = incomingStale,
            targetSettings = freshSettings
        )
        assertSame(currentFresh.ravv, reconciled.ravv)
        assertSame(currentFresh.rawIntensity, reconciled.rawIntensity)
        assertSame(currentFresh.tsi, reconciled.tsi)
        assertEquals(freshSettings, reconciled.computedSettings)
        assertSame(incomingStale.alignedBars, reconciled.alignedBars)

        // Newer candle window (bar rollover): do NOT reuse shorter/older window overlays
        val newerCandle = KlineCandle(
            candles.last().openTime + 300_000L, price, price + 2.0, price - 0.5, price + 1.2,
            1_300.0, candles.last().closeTime + 300_000L, 130_000.0, 75, 800.0, 80_000.0
        )
        val incomingRolled = BarAlignedTelemetrySeriesBuilder.build(
            candles = candles + newerCandle,
            timeframe = "5m",
            openInterestHist = emptyList(),
            topTraderPosition = emptyList(),
            globalLongShort = emptyList(),
            premiumIndex = null,
            latestConfirmedStage = "ESTABLISHED BULL",
            latestIsChoppy = false,
            settings = staleSettings
        )
        val rolledResult = TradingStudioViewModel.reconcileIncomingBundleWithCurrentIndicators(
            currentBundle = currentFresh,
            incomingBundle = incomingRolled,
            targetSettings = freshSettings
        )
        assertSame(incomingRolled, rolledResult)
    }

    @Test
    fun acceptHexColorInputHandlesPastedWhitespaceNewlinesAndRejectsOverlong() {
        // 8-digit ARGB paste padded with spaces/newlines (>12 raw chars) must succeed
        val paddedArgb = acceptHexColorInput("   #b3ffaa00  \r\n")
        assertEquals("#b3ffaa00" to "#B3FFAA00", paddedArgb)

        // 6-digit RGB paste without leading '#'
        val noHash = acceptHexColorInput("  38bdf8 \n")
        assertEquals("38bdf8" to "#38BDF8", noHash)

        // In-progress partial typing stays editable without emitting invalid hex
        val partial = acceptHexColorInput("#38b")
        assertEquals("#38b" to null, partial)

        // Clearing input allowed without emitting
        val empty = acceptHexColorInput("")
        assertEquals("" to null, empty)

        // Overlong input (>9 trimmed chars) rejected
        assertNull(acceptHexColorInput("#1234567890"))
        assertNull(acceptHexColorInput("  #1234567890  "))
    }

    @Test
    fun formatAxisTimezoneTagFormatsUtcAndLocalTimezonesConcisely() {
        val sampleMs = 1_700_000_000_000L
        assertEquals(
            "UTC",
            ChartCrosshairMath.formatAxisTimezoneTag(ChartAxisTimezone.UTC, TimeZone.getTimeZone("GMT+06:00"), sampleMs)
        )
        assertEquals(
            "UTC+6",
            ChartCrosshairMath.formatAxisTimezoneTag(ChartAxisTimezone.LOCAL, TimeZone.getTimeZone("GMT+06:00"), sampleMs)
        )
        assertEquals(
            "UTC-4",
            ChartCrosshairMath.formatAxisTimezoneTag(ChartAxisTimezone.LOCAL, TimeZone.getTimeZone("GMT-04:00"), sampleMs)
        )
        assertEquals(
            "UTC+5:30",
            ChartCrosshairMath.formatAxisTimezoneTag(ChartAxisTimezone.LOCAL, TimeZone.getTimeZone("GMT+05:30"), sampleMs)
        )
        assertEquals(
            "UTC",
            ChartCrosshairMath.formatAxisTimezoneTag(ChartAxisTimezone.LOCAL, TimeZone.getTimeZone("UTC"), sampleMs)
        )
    }
}
