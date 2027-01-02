package com.siam.perpradartradingstudio.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.siam.perpradartradingstudio.data.model.ChartPaneSettings
import com.siam.perpradartradingstudio.data.model.IndicatorSettings
import com.siam.perpradartradingstudio.data.model.IndicatorSettingsTab
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Minimal key-value abstraction so [IndicatorSettingsStore] stays JVM-testable without Robolectric.
 * Mirrors DMIATRL2's IndicatorSettingsStore pattern.
 */
interface IndicatorKeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

class SharedPreferencesIndicatorKeyValueStore(
    private val prefs: SharedPreferences
) : IndicatorKeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit { putString(key, value) }
    }

    override fun remove(key: String) {
        prefs.edit { remove(key) }
    }
}

@Serializable
data class PersistedStudioSettings(
    val version: Int = CURRENT_VERSION,
    val indicatorSettings: IndicatorSettings = IndicatorSettings(),
    val chartPaneSettings: ChartPaneSettings = ChartPaneSettings()
) {
    fun validated(): PersistedStudioSettings = copy(
        version = CURRENT_VERSION,
        indicatorSettings = indicatorSettings.validated(),
        chartPaneSettings = chartPaneSettings.validated()
    )

    companion object {
        const val CURRENT_VERSION = 1
    }
}

/**
 * Versioned SharedPreferences + kotlinx.serialization JSON persistence for Studio
 * indicator parameters, colors, and chart/pane toggles.
 *
 * Guarantees:
 * - `.validated()` (including `sanitizeColorHex` & range guards) applied on both load and save.
 * - Corrupt, truncated, or schema-drifted JSON safely falls back to defaults.
 */
class IndicatorSettingsStore(
    private val kv: IndicatorKeyValueStore
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    @Synchronized
    fun load(): PersistedStudioSettings {
        val raw = kv.getString(STORAGE_KEY) ?: return PersistedStudioSettings()
        return runCatching {
            val decoded = json.decodeFromString(PersistedStudioSettings.serializer(), raw)
            decoded.validated()
        }.getOrElse {
            PersistedStudioSettings()
        }
    }

    @Synchronized
    fun save(settings: PersistedStudioSettings): PersistedStudioSettings {
        val clean = settings.validated()
        val encoded = json.encodeToString(PersistedStudioSettings.serializer(), clean)
        kv.putString(STORAGE_KEY, encoded)
        return clean
    }

    @Synchronized
    fun saveIndicatorSettings(indicatorSettings: IndicatorSettings): PersistedStudioSettings =
        save(load().copy(indicatorSettings = indicatorSettings.validated()))

    @Synchronized
    fun saveChartPaneSettings(chartPaneSettings: ChartPaneSettings): PersistedStudioSettings =
        save(load().copy(chartPaneSettings = chartPaneSettings.validated()))

    @Synchronized
    fun resetTab(tab: IndicatorSettingsTab): PersistedStudioSettings {
        val cur = load()
        val next = when (tab) {
            IndicatorSettingsTab.RAVV -> cur.copy(indicatorSettings = cur.indicatorSettings.resetRavv())
            IndicatorSettingsTab.TSI -> cur.copy(indicatorSettings = cur.indicatorSettings.resetTsi())
            IndicatorSettingsTab.RIT -> cur.copy(indicatorSettings = cur.indicatorSettings.resetRawIntensity())
            IndicatorSettingsTab.CHART_PANES -> cur.copy(chartPaneSettings = ChartPaneSettings())
        }
        return save(next)
    }

    @Synchronized
    fun resetAll(): PersistedStudioSettings {
        kv.remove(STORAGE_KEY)
        return PersistedStudioSettings()
    }

    companion object {
        const val PREFS_NAME = "perpradar_studio_indicator_settings"
        const val STORAGE_KEY = "studio_indicator_settings_v1"

        fun fromContext(context: Context): IndicatorSettingsStore {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return IndicatorSettingsStore(SharedPreferencesIndicatorKeyValueStore(prefs))
        }
    }
}
