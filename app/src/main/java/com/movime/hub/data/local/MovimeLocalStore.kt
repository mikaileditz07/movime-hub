package com.movime.hub.data.local

import android.content.Context
import android.content.SharedPreferences
import com.movime.hub.model.AnimeDownloadQuality
import com.movime.hub.model.AnimeSavedItem
import com.movime.hub.model.AnimeWatchHistoryItem
import com.movime.hub.model.EnrichedAnimeEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class MovimeUpdateInfo(
    val latestVersionCode: Int = 1,
    val latestVersionName: String = "v1.0.0",
    val apkUrl: String = "",
    val releaseNotes: String = "",
    val forceUpdate: Boolean = false
)

data class MovimeNote(
    val id: String = UUID.randomUUID().toString(),
    val mediaTitle: String,
    val mediaType: String = "Anime",
    val title: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis()
)

data class MovimeAppSettings(
    val defaultQuality: AnimeDownloadQuality = AnimeDownloadQuality.P720,
    val preferredDubLanguage: String = "Hindi",
    val autoPlayNextEpisode: Boolean = true,
    val defaultScreenFit: String = "Fit",
    val wifiOnlyDownloads: Boolean = false,
    val enableDohIpv4Dns: Boolean = true
)

/**
 * 100% On-Device Local Repository for Saved items, Watch History, Notes, Recent Searches,
 * and App Settings — ZERO Firebase dependencies, with full JSON Backup Export & Import.
 */
class MovimeLocalStore private constructor(context: Context) {

    companion object {
        private const val PREFS_NAME = "movime_hub_local_store_v1"
        private const val KEY_SAVED = "saved_items_json"
        private const val KEY_HISTORY = "watch_history_json"
        private const val KEY_NOTES = "personal_notes_json"
        private const val KEY_SETTINGS = "app_settings_json"
        private const val KEY_RECENT_SEARCHES = "recent_searches_json"
        private const val MAX_HISTORY = 120
        private const val LOCAL_THROTTLE_MS = 3_500L

        @Volatile
        private var instance: MovimeLocalStore? = null

        fun getInstance(context: Context): MovimeLocalStore {
            return instance ?: synchronized(this) {
                instance ?: MovimeLocalStore(context.applicationContext).also { instance = it }
            }
        }
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lastHistoryWriteMs = ConcurrentHashMap<String, Long>()

    private val _savedItems = MutableStateFlow(loadSaved())
    val savedItems: StateFlow<List<AnimeSavedItem>> = _savedItems.asStateFlow()

    private val _watchHistory = MutableStateFlow(loadHistory())
    val watchHistory: StateFlow<List<AnimeWatchHistoryItem>> = _watchHistory.asStateFlow()

    private val _notes = MutableStateFlow(loadNotes())
    val notes: StateFlow<List<MovimeNote>> = _notes.asStateFlow()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<MovimeAppSettings> = _settings.asStateFlow()

    private val _recentSearches = MutableStateFlow(loadRecentSearches())
    val recentSearches: StateFlow<List<String>> = _recentSearches.asStateFlow()

    // ==================== Saved Bookmarks ====================

    fun isSaved(animeId: String): Boolean = _savedItems.value.any { it.animeId == animeId }

    fun toggleSaved(entry: EnrichedAnimeEntry, cleanTitle: String, isMovie: Boolean): Boolean {
        val id = entry.item.stableId
        if (isSaved(id)) {
            removeSaved(id)
            return false
        }
        val item = AnimeSavedItem(
            animeId = id,
            title = cleanTitle.ifBlank { entry.cleanTitleText },
            rawTitle = entry.item.rawTitle.ifBlank { cleanTitle },
            posterUrl = entry.resolvedPoster,
            backdropUrl = entry.resolvedBackdrop,
            seriesUrl = entry.item.url,
            sourceName = entry.item.sourceName,
            year = entry.meta?.year.orEmpty(),
            score = entry.meta?.score.orEmpty(),
            isMovie = isMovie,
            savedAt = System.currentTimeMillis()
        )
        val updated = listOf(item) + _savedItems.value.filterNot { it.animeId == id }
        _savedItems.value = updated
        persistSaved(updated)
        return true
    }

    fun removeSaved(animeId: String) {
        val updated = _savedItems.value.filterNot { it.animeId == animeId }
        _savedItems.value = updated
        persistSaved(updated)
    }

    // ==================== Watch History ====================

    fun recordWatchProgress(
        entry: EnrichedAnimeEntry,
        cleanTitle: String,
        isMovie: Boolean,
        seasonNumber: Int,
        episodeNumber: Int,
        episodeTitle: String,
        positionMs: Long,
        durationMs: Long,
        force: Boolean = false
    ) {
        val id = entry.item.stableId
        if (id.isBlank()) return
        val now = System.currentTimeMillis()
        val prev = lastHistoryWriteMs[id] ?: 0L
        if (!force && (now - prev) < LOCAL_THROTTLE_MS) return
        lastHistoryWriteMs[id] = now

        val item = AnimeWatchHistoryItem(
            animeId = id,
            title = cleanTitle.ifBlank { entry.cleanTitleText },
            rawTitle = entry.item.rawTitle.ifBlank { cleanTitle },
            posterUrl = entry.resolvedPoster,
            backdropUrl = entry.resolvedBackdrop,
            seriesUrl = entry.item.url,
            sourceName = entry.item.sourceName,
            year = entry.meta?.year.orEmpty(),
            score = entry.meta?.score.orEmpty(),
            isMovie = isMovie,
            seasonNumber = if (isMovie) 1 else seasonNumber.coerceAtLeast(1),
            episodeNumber = if (isMovie) 1 else episodeNumber.coerceAtLeast(1),
            episodeTitle = episodeTitle,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            updatedAt = now
        )
        val updated = (listOf(item) + _watchHistory.value.filterNot { it.animeId == id }).take(MAX_HISTORY)
        _watchHistory.value = updated
        persistHistory(updated)
    }

    fun removeHistoryItem(animeId: String) {
        val updated = _watchHistory.value.filterNot { it.animeId == animeId }
        _watchHistory.value = updated
        persistHistory(updated)
    }

    fun clearAllHistory() {
        _watchHistory.value = emptyList()
        persistHistory(emptyList())
    }

    // ==================== Personal Notes ====================

    fun saveNote(note: MovimeNote) {
        val stamped = note.copy(updatedAt = System.currentTimeMillis())
        val updated = listOf(stamped) + _notes.value.filterNot { it.id == stamped.id }
        _notes.value = updated
        persistNotes(updated)
    }

    fun deleteNote(noteId: String) {
        val updated = _notes.value.filterNot { it.id == noteId }
        _notes.value = updated
        persistNotes(updated)
    }

    // ==================== Recent Searches ====================

    fun addRecentSearch(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        val updated = (listOf(clean) + _recentSearches.value.filterNot { it.equals(clean, ignoreCase = true) }).take(12)
        _recentSearches.value = updated
        prefs.edit().putString(KEY_RECENT_SEARCHES, JSONArray(updated).toString()).apply()
    }

    fun clearRecentSearches() {
        _recentSearches.value = emptyList()
        prefs.edit().remove(KEY_RECENT_SEARCHES).apply()
    }

    // ==================== Settings & JSON Backup ====================

    fun updateSettings(transform: (MovimeAppSettings) -> MovimeAppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        persistSettings(next)
    }

    fun exportBackupJson(): String {
        return JSONObject().apply {
            put("app", "Movime Hub")
            put("exportedAt", System.currentTimeMillis())
            put("saved", JSONArray(prefs.getString(KEY_SAVED, "[]")))
            put("history", JSONArray(prefs.getString(KEY_HISTORY, "[]")))
            put("notes", JSONArray(prefs.getString(KEY_NOTES, "[]")))
            put("settings", JSONObject(prefs.getString(KEY_SETTINGS, "{}")))
        }.toString(2)
    }

    fun importBackupJson(rawJson: String): Boolean {
        return runCatching {
            val root = JSONObject(rawJson)
            root.optJSONArray("saved")?.let { prefs.edit().putString(KEY_SAVED, it.toString()).apply() }
            root.optJSONArray("history")?.let { prefs.edit().putString(KEY_HISTORY, it.toString()).apply() }
            root.optJSONArray("notes")?.let { prefs.edit().putString(KEY_NOTES, it.toString()).apply() }
            root.optJSONObject("settings")?.let { prefs.edit().putString(KEY_SETTINGS, it.toString()).apply() }
            _savedItems.value = loadSaved()
            _watchHistory.value = loadHistory()
            _notes.value = loadNotes()
            _settings.value = loadSettings()
            true
        }.getOrDefault(false)
    }

    // ==================== Serialization Helpers ====================

    private fun persistSaved(list: List<AnimeSavedItem>) {
        val arr = JSONArray()
        list.forEach { i ->
            arr.put(JSONObject().apply {
                put("animeId", i.animeId); put("title", i.title); put("rawTitle", i.rawTitle)
                put("posterUrl", i.posterUrl); put("backdropUrl", i.backdropUrl)
                put("seriesUrl", i.seriesUrl); put("sourceName", i.sourceName)
                put("year", i.year); put("score", i.score); put("isMovie", i.isMovie); put("savedAt", i.savedAt)
            })
        }
        prefs.edit().putString(KEY_SAVED, arr.toString()).apply()
    }

    private fun loadSaved(): List<AnimeSavedItem> {
        val raw = prefs.getString(KEY_SAVED, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title").trim()
                    if (title.isBlank()) continue
                    add(AnimeSavedItem(
                        animeId = o.optString("animeId"), title = title, rawTitle = o.optString("rawTitle", title),
                        posterUrl = o.optString("posterUrl"), backdropUrl = o.optString("backdropUrl"),
                        seriesUrl = o.optString("seriesUrl"), sourceName = o.optString("sourceName"),
                        year = o.optString("year"), score = o.optString("score"),
                        isMovie = o.optBoolean("isMovie"), savedAt = o.optLong("savedAt")
                    ))
                }
            }.sortedByDescending { it.savedAt }
        }.getOrDefault(emptyList())
    }

    private fun persistHistory(list: List<AnimeWatchHistoryItem>) {
        val arr = JSONArray()
        list.forEach { i ->
            arr.put(JSONObject().apply {
                put("animeId", i.animeId); put("title", i.title); put("rawTitle", i.rawTitle)
                put("posterUrl", i.posterUrl); put("backdropUrl", i.backdropUrl)
                put("seriesUrl", i.seriesUrl); put("sourceName", i.sourceName)
                put("year", i.year); put("score", i.score); put("isMovie", i.isMovie)
                put("seasonNumber", i.seasonNumber); put("episodeNumber", i.episodeNumber)
                put("episodeTitle", i.episodeTitle); put("positionMs", i.positionMs)
                put("durationMs", i.durationMs); put("updatedAt", i.updatedAt)
            })
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    private fun loadHistory(): List<AnimeWatchHistoryItem> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title").trim()
                    if (title.isBlank()) continue
                    add(AnimeWatchHistoryItem(
                        animeId = o.optString("animeId"), title = title, rawTitle = o.optString("rawTitle", title),
                        posterUrl = o.optString("posterUrl"), backdropUrl = o.optString("backdropUrl"),
                        seriesUrl = o.optString("seriesUrl"), sourceName = o.optString("sourceName"),
                        year = o.optString("year"), score = o.optString("score"),
                        isMovie = o.optBoolean("isMovie"), seasonNumber = o.optInt("seasonNumber", 1),
                        episodeNumber = o.optInt("episodeNumber", 1), episodeTitle = o.optString("episodeTitle"),
                        positionMs = o.optLong("positionMs"), durationMs = o.optLong("durationMs"),
                        updatedAt = o.optLong("updatedAt")
                    ))
                }
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    private fun persistNotes(list: List<MovimeNote>) {
        val arr = JSONArray()
        list.forEach { n ->
            arr.put(JSONObject().apply {
                put("id", n.id); put("mediaTitle", n.mediaTitle); put("mediaType", n.mediaType)
                put("title", n.title); put("content", n.content); put("updatedAt", n.updatedAt)
            })
        }
        prefs.edit().putString(KEY_NOTES, arr.toString()).apply()
    }

    private fun loadNotes(): List<MovimeNote> {
        val raw = prefs.getString(KEY_NOTES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(MovimeNote(
                        id = o.optString("id"), mediaTitle = o.optString("mediaTitle"),
                        mediaType = o.optString("mediaType", "Anime"), title = o.optString("title"),
                        content = o.optString("content"), updatedAt = o.optLong("updatedAt")
                    ))
                }
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    private fun persistSettings(s: MovimeAppSettings) {
        val obj = JSONObject().apply {
            put("defaultQuality", s.defaultQuality.label)
            put("preferredDubLanguage", s.preferredDubLanguage)
            put("autoPlayNextEpisode", s.autoPlayNextEpisode)
            put("defaultScreenFit", s.defaultScreenFit)
            put("wifiOnlyDownloads", s.wifiOnlyDownloads)
            put("enableDohIpv4Dns", s.enableDohIpv4Dns)
        }
        prefs.edit().putString(KEY_SETTINGS, obj.toString()).apply()
    }

    private fun loadSettings(): MovimeAppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return MovimeAppSettings()
        return runCatching {
            val o = JSONObject(raw)
            MovimeAppSettings(
                defaultQuality = AnimeDownloadQuality.fromLabel(o.optString("defaultQuality", "720p")),
                preferredDubLanguage = o.optString("preferredDubLanguage", "Hindi"),
                autoPlayNextEpisode = o.optBoolean("autoPlayNextEpisode", true),
                defaultScreenFit = o.optString("defaultScreenFit", "Fit"),
                wifiOnlyDownloads = o.optBoolean("wifiOnlyDownloads", false),
                enableDohIpv4Dns = o.optBoolean("enableDohIpv4Dns", true)
            )
        }.getOrDefault(MovimeAppSettings())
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
