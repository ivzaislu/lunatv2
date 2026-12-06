package app.lunatv.player.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

private val Context.lunaSettings by preferencesDataStore(name = "luna_settings")

enum class StartSection { TV, MOVIES, SERIES, SETTINGS }

class SettingsRepository(context: Context) {
    private val store = context.applicationContext.lunaSettings
    private val start = stringPreferencesKey("start_section")
    val startSection = store.data.map { prefs ->
        StartSection.entries.firstOrNull { it.name == prefs[start] } ?: StartSection.TV
    }
    suspend fun setStartSection(value: StartSection) { store.edit { it[start] = value.name } }
}
