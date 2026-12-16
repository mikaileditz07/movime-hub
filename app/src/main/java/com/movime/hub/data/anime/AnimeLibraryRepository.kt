package com.movime.hub.data.anime

import android.content.Context
import com.movime.hub.data.local.MovimeLocalStore
import com.movime.hub.model.AnimeSavedItem
import com.movime.hub.model.AnimeWatchHistoryItem
import com.movime.hub.model.EnrichedAnimeEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Zero-Firebase drop-in replacement for legacy `AnimeLibraryRepository`.
 * Delegates 100% locally to [MovimeLocalStore] so `AnimeDetailOverlay`, `AnimeHubViewModel`,
 * and `MovimeLibraryScreen` share the exact same Saved & Watch History state with zero Firestore.
 */
class AnimeLibraryRepository private constructor(context: Context) {

    companion object {
        @Volatile
        private var instance: AnimeLibraryRepository? = null

        fun getInstance(context: Context): AnimeLibraryRepository {
            return instance ?: synchronized(this) {
                instance ?: AnimeLibraryRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    private val localStore = MovimeLocalStore.getInstance(context)

    val savedItems: StateFlow<List<AnimeSavedItem>> = localStore.savedItems
    val watchHistory: StateFlow<List<AnimeWatchHistoryItem>> = localStore.watchHistory
    val isCloudSynced: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    fun isSaved(animeId: String): Boolean = localStore.isSaved(animeId)

    fun toggleSaved(entry: EnrichedAnimeEntry, cleanTitle: String, isMovie: Boolean): Boolean {
        return localStore.toggleSaved(entry, cleanTitle, isMovie)
    }

    fun removeSaved(animeId: String) = localStore.removeSaved(animeId)

    fun getHistoryForAnime(animeId: String): AnimeWatchHistoryItem? {
        return localStore.watchHistory.value.firstOrNull { it.animeId == animeId }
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
        localStore.recordWatchProgress(
            entry = entry,
            cleanTitle = cleanTitle,
            isMovie = isMovie,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeTitle = episodeTitle,
            positionMs = positionMs,
            durationMs = durationMs,
            force = forceSync
        )
    }

    fun removeHistoryItem(animeId: String) = localStore.removeHistoryItem(animeId)

    fun clearAllHistory() = localStore.clearAllHistory()
}
