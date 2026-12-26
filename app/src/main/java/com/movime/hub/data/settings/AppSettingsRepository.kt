package com.movime.hub.data.settings

import android.content.Context
import android.content.SharedPreferences
import com.movime.hub.data.anime.AnimeStreamResolver
import com.movime.hub.model.AppSettingsState
import com.movime.hub.model.ScreenFitOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class AppSettingsRepository private constructor(context: Context) {

    companion object {
        private const val PREFS_NAME = "movime_hub_settings_v1"
        private const val KEY_SETTINGS_JSON = "settings_json"
        private const val KEY_RECENT_SEARCHES = "recent_searches_json"
        private const val MAX_RECENT_SEARCHES = 12

        @Volatile
        private var instance: AppSettingsRepository? = null

        fun getInstance(context: Context): AppSettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: AppSettingsRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<AppSettingsState> = _settings.asStateFlow()

    private val _recentSearches = MutableStateFlow(loadRecentSearches())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    fun updateSettings(transform: (AppSettingsState) -> AppSettingsState) {
        val next = transform(_settings.value)
        _settings.value = next
        AnimeStreamResolver.setDohMode(if (next.useDohIpv4) next.dohMode else "system")
        saveSettings(next)
    }

    fun addRecentSearch(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        val next = (listOf(clean) + _recentSearches.value.filterNot { it.equals(clean, ignoreCase = true) })
            .take(MAX_RECENT_SEARCHES)
        _recentSearches.value = next
        saveRecentSearches(next)
    }

    fun removeRecentSearch(query: String) {
        val next = _recentSearches.value.filterNot { it.equals(query, ignoreCase = true) }
        _recentSearches.value = next
        saveRecentSearches(next)
    }

    fun clearRecentSearches() {
        _recentSearches.value = emptyList()
        saveRecentSearches(emptyList())
    }

    fun exportToJson(): JSONObject {
        val s = _settings.value
        return JSONObject().apply {
            put("defaultQuality", s.defaultQuality)
            put("preferredDubLanguage", s.preferredDubLanguage)
            put("autoPlayNextEpisode", s.autoPlayNextEpisode)
            put("defaultScreenFit", s.defaultScreenFit.name)
            put("wifiOnlyDownloads", s.wifiOnlyDownloads)
            put("useDohIpv4", s.useDohIpv4)
            put("dohMode", s.dohMode)
        }
    }

    fun importFromJson(obj: JSONObject?) {
        if (obj == null) return
        val useDoh = obj.optBoolean("useDohIpv4", true)
        val rawMode = obj.optString("dohMode", if (useDoh) "cloudflare" else "system").ifBlank { "cloudflare" }
        val next = AppSettingsState(
            defaultQuality = obj.optString("defaultQuality", "720p").ifBlank { "720p" },
            preferredDubLanguage = obj.optString("preferredDubLanguage", "Hindi").ifBlank { "Hindi" },
            autoPlayNextEpisode = obj.optBoolean("autoPlayNextEpisode", true),
            defaultScreenFit = runCatching {
                ScreenFitOption.valueOf(obj.optString("defaultScreenFit", ScreenFitOption.FIT.name))
            }.getOrDefault(ScreenFitOption.FIT),
            wifiOnlyDownloads = obj.optBoolean("wifiOnlyDownloads", false),
            useDohIpv4 = rawMode != "system",
            dohMode = rawMode
        )
        _settings.value = next
        AnimeStreamResolver.setDohMode(next.dohMode)
        saveSettings(next)
    }

    private fun saveSettings(state: AppSettingsState) {
        val obj = JSONObject().apply {
            put("defaultQuality", state.defaultQuality)
            put("preferredDubLanguage", state.preferredDubLanguage)
            put("autoPlayNextEpisode", state.autoPlayNextEpisode)
            put("defaultScreenFit", state.defaultScreenFit.name)
            put("wifiOnlyDownloads", state.wifiOnlyDownloads)
            put("useDohIpv4", state.useDohIpv4)
            put("dohMode", state.dohMode)
        }
        prefs.edit().putString(KEY_SETTINGS_JSON, obj.toString()).apply()
    }

    private fun loadSettings(): AppSettingsState {
        val raw = prefs.getString(KEY_SETTINGS_JSON, null) ?: return AppSettingsState()
        return runCatching {
            val obj = JSONObject(raw)
            val useDoh = obj.optBoolean("useDohIpv4", true)
            val rawMode = obj.optString("dohMode", if (useDoh) "cloudflare" else "system").ifBlank { "cloudflare" }
            val loaded = AppSettingsState(
                defaultQuality = obj.optString("defaultQuality", "720p").ifBlank { "720p" },
                preferredDubLanguage = obj.optString("preferredDubLanguage", "Hindi").ifBlank { "Hindi" },
                autoPlayNextEpisode = obj.optBoolean("autoPlayNextEpisode", true),
                defaultScreenFit = runCatching {
                    ScreenFitOption.valueOf(obj.optString("defaultScreenFit", ScreenFitOption.FIT.name))
                }.getOrDefault(ScreenFitOption.FIT),
                wifiOnlyDownloads = obj.optBoolean("wifiOnlyDownloads", false),
                useDohIpv4 = rawMode != "system",
                dohMode = rawMode
            )
            AnimeStreamResolver.setDohMode(loaded.dohMode)
            loaded
        }.getOrDefault(AppSettingsState())
    }

    private fun saveRecentSearches(items: List<String>) {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        prefs.edit().putString(KEY_RECENT_SEARCHES, arr.toString()).apply()
    }

    private fun loadRecentSearches(): List<String> {
        val raw = prefs.getString(KEY_RECENT_SEARCHES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotBlank()) add(s)
                }
            }
        }.getOrDefault(emptyList())
    }
}
