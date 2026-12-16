package com.movime.hub.data.anime

import android.content.Context
import android.content.SharedPreferences
import com.movime.hub.data.notes.NotesRepository
import com.movime.hub.data.settings.AppSettingsRepository
import com.movime.hub.model.AnimeSavedItem
import com.movime.hub.model.AnimeWatchHistoryItem
import com.movime.hub.model.EnrichedAnimeEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 100% Local Offline-First Repository for Movime Hub **Saved (Bookmarks)**,
 * **Watch History**, and **Full JSON Backup Export/Import**.
 * Zero Firebase dependency — instant offline access on device.
 */
class AnimeLibraryRepository private constructor(context: Context) {

    companion object {
        private const val PREFS_NAME = "movime_hub_library_prefs_v1"
        private const val KEY_SAVED_JSON = "KEY_ANIME_SAVED_JSON"
        private const val KEY_HISTORY_JSON = "KEY_ANIME_HISTORY_JSON"
        private const val MAX_HISTORY_ITEMS = 120
        private const val LOCAL_SAVE_THROTTLE_MS = 3_500L

        @Volatile
        private var instance: AnimeLibraryRepository? = null

        fun getInstance(context: Context): AnimeLibraryRepository {
            return instance ?: synchronized(this) {
                instance ?: AnimeLibraryRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _savedItems = MutableStateFlow<List<AnimeSavedItem>>(loadSavedFromPrefs())
    val savedItems: StateFlow<List<AnimeSavedItem>> = _savedItems.asStateFlow()

    private val _watchHistory = MutableStateFlow<List<AnimeWatchHistoryItem>>(loadHistoryFromPrefs())
    val watchHistory: StateFlow<List<AnimeWatchHistoryItem>> = _watchHistory.asStateFlow()

    private val lastLocalHistoryWriteMs = ConcurrentHashMap<String, Long>()

    fun isSaved(animeId: String): Boolean {
        return _savedItems.value.any { it.animeId == animeId }
    }

    fun toggleSaved(
        entry: EnrichedAnimeEntry,
        cleanTitle: String,
        isMovie: Boolean
    ): Boolean {
        val id = entry.item.stableId
        val currentlySaved = isSaved(id)
        return if (currentlySaved) {
            removeSaved(id)
            false
        } else {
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
            saveSavedToPrefs(updated)
            true
        }
    }

    fun removeSaved(animeId: String) {
        val updated = _savedItems.value.filterNot { it.animeId == animeId }
        _savedItems.value = updated
        saveSavedToPrefs(updated)
    }

    fun getHistoryForAnime(animeId: String): AnimeWatchHistoryItem? {
        return _watchHistory.value.firstOrNull { it.animeId == animeId }
    }

    fun recordWatchProgress(
        entry: EnrichedAnimeEntry,
        cleanTitle: String,
        isMovie: Boolean,
        seasonNumber: Int,
        episodeNumber: Int,
        episodeTitle: String,
        positionMs: Long,
        durationMs: Long,
        forceSync: Boolean = false
    ) {
        val id = entry.item.stableId
        if (id.isBlank()) return
        val now = System.currentTimeMillis()
        val prevLocalTs = lastLocalHistoryWriteMs[id] ?: 0L
        if (!forceSync && (now - prevLocalTs) < LOCAL_SAVE_THROTTLE_MS) {
            return
        }
        lastLocalHistoryWriteMs[id] = now

        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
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
            positionMs = safePos,
            durationMs = safeDur,
            updatedAt = now
        )

        val updated = (listOf(item) + _watchHistory.value.filterNot { it.animeId == id })
            .take(MAX_HISTORY_ITEMS)
        _watchHistory.value = updated
        saveHistoryToPrefs(updated)
    }

    fun removeHistoryItem(animeId: String) {
        val updated = _watchHistory.value.filterNot { it.animeId == animeId }
        _watchHistory.value = updated
        saveHistoryToPrefs(updated)
    }

    fun clearAllHistory() {
        _watchHistory.value = emptyList()
        saveHistoryToPrefs(emptyList())
    }

    fun exportFullBackupJson(): String {
        val notesRepo = NotesRepository.getInstance(appContext)
        val settingsRepo = AppSettingsRepository.getInstance(appContext)
        val root = JSONObject().apply {
            put("app", "MovimeHub")
            put("exportedAt", System.currentTimeMillis())
            put("saved", JSONArray(prefs.getString(KEY_SAVED_JSON, "[]") ?: "[]"))
            put("history", JSONArray(prefs.getString(KEY_HISTORY_JSON, "[]") ?: "[]"))
            put("notes", notesRepo.exportToJsonArray())
            put("settings", settingsRepo.exportToJson())
        }
        return root.toString(2)
    }

    fun importFullBackupJson(jsonText: String): Boolean {
        return runCatching {
            val root = JSONObject(jsonText)
            root.optJSONArray("saved")?.let { arr ->
                val list = parseSavedJsonArray(arr)
                val merged = (list + _savedItems.value).distinctBy { it.animeId }.sortedByDescending { it.savedAt }
                _savedItems.value = merged
                saveSavedToPrefs(merged)
            }
            root.optJSONArray("history")?.let { arr ->
                val list = parseHistoryJsonArray(arr)
                val merged = (list + _watchHistory.value)
                    .distinctBy { it.animeId }
                    .sortedByDescending { it.updatedAt }
                    .take(MAX_HISTORY_ITEMS)
                _watchHistory.value = merged
                saveHistoryToPrefs(merged)
            }
            NotesRepository.getInstance(appContext).importFromJsonArray(root.optJSONArray("notes"))
            AppSettingsRepository.getInstance(appContext).importFromJson(root.optJSONObject("settings"))
            true
        }.getOrDefault(false)
    }

    private fun saveSavedToPrefs(list: List<AnimeSavedItem>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("animeId", item.animeId)
                        put("title", item.title)
                        put("rawTitle", item.rawTitle)
                        put("posterUrl", item.posterUrl)
                        put("backdropUrl", item.backdropUrl)
                        put("seriesUrl", item.seriesUrl)
                        put("sourceName", item.sourceName)
                        put("year", item.year)
                        put("score", item.score)
                        put("isMovie", item.isMovie)
                        put("savedAt", item.savedAt)
                    }
                )
            }
            prefs.edit().putString(KEY_SAVED_JSON, arr.toString()).apply()
        }
    }

    private fun loadSavedFromPrefs(): List<AnimeSavedItem> {
        val raw = prefs.getString(KEY_SAVED_JSON, null) ?: return emptyList()
        return runCatching { parseSavedJsonArray(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    private fun parseSavedJsonArray(arr: JSONArray): List<AnimeSavedItem> {
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").trim()
                if (title.isBlank()) continue
                add(
                    AnimeSavedItem(
                        animeId = o.optString("animeId"),
                        title = title,
                        rawTitle = o.optString("rawTitle", title),
                        posterUrl = o.optString("posterUrl"),
                        backdropUrl = o.optString("backdropUrl"),
                        seriesUrl = o.optString("seriesUrl"),
                        sourceName = o.optString("sourceName"),
                        year = o.optString("year"),
                        score = o.optString("score"),
                        isMovie = o.optBoolean("isMovie", false),
                        savedAt = o.optLong("savedAt", System.currentTimeMillis())
                    )
                )
            }
        }.sortedByDescending { it.savedAt }
    }

    private fun saveHistoryToPrefs(list: List<AnimeWatchHistoryItem>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("animeId", item.animeId)
                        put("title", item.title)
                        put("rawTitle", item.rawTitle)
                        put("posterUrl", item.posterUrl)
                        put("backdropUrl", item.backdropUrl)
                        put("seriesUrl", item.seriesUrl)
                        put("sourceName", item.sourceName)
                        put("year", item.year)
                        put("score", item.score)
                        put("isMovie", item.isMovie)
                        put("seasonNumber", item.seasonNumber)
                        put("episodeNumber", item.episodeNumber)
                        put("episodeTitle", item.episodeTitle)
                        put("positionMs", item.positionMs)
                        put("durationMs", item.durationMs)
                        put("updatedAt", item.updatedAt)
                    }
                )
            }
            prefs.edit().putString(KEY_HISTORY_JSON, arr.toString()).apply()
        }
    }

    private fun loadHistoryFromPrefs(): List<AnimeWatchHistoryItem> {
        val raw = prefs.getString(KEY_HISTORY_JSON, null) ?: return emptyList()
        return runCatching { parseHistoryJsonArray(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    private fun parseHistoryJsonArray(arr: JSONArray): List<AnimeWatchHistoryItem> {
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").trim()
                if (title.isBlank()) continue
                add(
                    AnimeWatchHistoryItem(
                        animeId = o.optString("animeId"),
                        title = title,
                        rawTitle = o.optString("rawTitle", title),
                        posterUrl = o.optString("posterUrl"),
                        backdropUrl = o.optString("backdropUrl"),
                        seriesUrl = o.optString("seriesUrl"),
                        sourceName = o.optString("sourceName"),
                        year = o.optString("year"),
                        score = o.optString("score"),
                        isMovie = o.optBoolean("isMovie", false),
                        seasonNumber = o.optInt("seasonNumber", 1).coerceAtLeast(1),
                        episodeNumber = o.optInt("episodeNumber", 1).coerceAtLeast(1),
                        episodeTitle = o.optString("episodeTitle"),
                        positionMs = o.optLong("positionMs", 0L).coerceAtLeast(0L),
                        durationMs = o.optLong("durationMs", 0L).coerceAtLeast(0L),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
        }.sortedByDescending { it.updatedAt }
    }
}
