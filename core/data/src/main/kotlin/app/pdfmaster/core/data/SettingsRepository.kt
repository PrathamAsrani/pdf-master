package app.pdfmaster.core.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.pdfmaster.core.model.AppSettings
import app.pdfmaster.core.model.PageSize
import app.pdfmaster.core.model.Quality
import app.pdfmaster.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Preferences, on this device only. Nothing here syncs anywhere. */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val firstRunComplete = booleanPreferencesKey("first_run_complete")
        val defaultPageSize = stringPreferencesKey("default_page_size")
        val defaultQuality = stringPreferencesKey("default_quality")
        val themeMode = stringPreferencesKey("theme_mode")
    }

    val settings: Flow<AppSettings> = context.settingsStore.data.map { prefs ->
        AppSettings(
            firstRunComplete = prefs[Keys.firstRunComplete] ?: false,
            defaultPageSize = prefs[Keys.defaultPageSize]?.let { runCatching { PageSize.valueOf(it) }.getOrNull() }
                ?: PageSize.A4,
            defaultQuality = prefs[Keys.defaultQuality]?.let { runCatching { Quality.valueOf(it) }.getOrNull() }
                ?: Quality.BALANCED,
            themeMode = prefs[Keys.themeMode]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM,
        )
    }

    suspend fun setFirstRunComplete() {
        context.settingsStore.edit { it[Keys.firstRunComplete] = true }
    }

    suspend fun setDefaultPageSize(pageSize: PageSize) {
        context.settingsStore.edit { it[Keys.defaultPageSize] = pageSize.name }
    }

    suspend fun setDefaultQuality(quality: Quality) {
        context.settingsStore.edit { it[Keys.defaultQuality] = quality.name }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsStore.edit { it[Keys.themeMode] = mode.name }
    }
}
