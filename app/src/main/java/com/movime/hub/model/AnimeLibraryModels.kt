package com.movime.hub.model

import java.util.Locale

enum class AnimeLibraryTab {
    SAVED,
    HISTORY,
    DOWNLOADS
}

enum class AnimeDownloadQuality(val label: String, val maxHeight: Int) {
    P360("360p", 360),
    P480("480p", 480),
    P720("720p", 720),
    P1080("1080p", 1080);

    companion object {
        fun fromLabel(raw: String): AnimeDownloadQuality {
            return entries.firstOrNull { it.label.equals(raw.trim(), ignoreCase = true) } ?: P720
        }
    }
}

data class AnimeSavedItem(
    val animeId: String,
    val title: String,
    val rawTitle: String = title,
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val seriesUrl: String = "",
    val sourceName: String = "",
    val year: String = "",
    val score: String = "",
    val isMovie: Boolean = false,
    val savedAt: Long = System.currentTimeMillis()
) {
    fun toEnrichedAnimeEntry(): EnrichedAnimeEntry {
        return EnrichedAnimeEntry(
            item = AnimeCatalogItem(
                id = animeId,
                rawTitle = rawTitle.ifBlank { title },
                url = seriesUrl,
                sitePoster = posterUrl,
                overridePoster = posterUrl,
                overrideBackdrop = backdropUrl,
                sourceName = sourceName,
                isMovieHint = isMovie
            ),
            meta = AnimeMeta(
                format = if (isMovie) "MOVIE" else "TV",
                score = score,
                year = year
            ),
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            displayCleanName = true
        )
    }
}

data class AnimeWatchHistoryItem(
    val animeId: String,
    val title: String,
    val rawTitle: String = title,
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val seriesUrl: String = "",
    val sourceName: String = "",
    val year: String = "",
    val score: String = "",
    val isMovie: Boolean = false,
    val seasonNumber: Int = 1,
    val episodeNumber: Int = 1,
    val episodeTitle: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val episodeBadge: String
        get() = if (isMovie) {
            "Movie"
        } else {
            String.format(Locale.US, "S%02d E%02d", seasonNumber.coerceAtLeast(1), episodeNumber.coerceAtLeast(1))
        }

    val progressFraction: Float
        get() = if (durationMs > 0L) {
            (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val formattedProgress: String
        get() {
            val pos = formatDurationShort(positionMs)
            return if (durationMs > 0L) {
                "$pos / ${formatDurationShort(durationMs)}"
            } else if (positionMs > 0L) {
                pos
            } else {
                "Tap to resume"
            }
        }

    fun toEnrichedAnimeEntry(): EnrichedAnimeEntry {
        return EnrichedAnimeEntry(
            item = AnimeCatalogItem(
                id = animeId,
                rawTitle = rawTitle.ifBlank { title },
                url = seriesUrl,
                sitePoster = posterUrl,
                overridePoster = posterUrl,
                overrideBackdrop = backdropUrl,
                sourceName = sourceName,
                isMovieHint = isMovie
            ),
            meta = AnimeMeta(
                format = if (isMovie) "MOVIE" else "TV",
                score = score,
                year = year
            ),
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            displayCleanName = true
        )
    }
}

enum class AnimeDownloadStatus {
    RESOLVING,
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED
}

data class AnimeDownloadRecord(
    val downloadId: String,
    val animeId: String,
    val animeTitle: String,
    val rawTitle: String = animeTitle,
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val seriesUrl: String = "",
    val sourceName: String = "",
    val isMovie: Boolean = false,
    val seasonNumber: Int = 1,
    val episodeNumber: Int = 1,
    val episodeTitle: String = "",
    val qualityLabel: String = "720p",
    val audioLanguage: String = "Multi",
    val streamUrl: String = "",
    val streamMimeType: String = "",
    val streamHeaders: Map<String, String> = emptyMap(),
    val isHls: Boolean = true,
    val status: AnimeDownloadStatus = AnimeDownloadStatus.QUEUED,
    val percentDownloaded: Float = 0f,
    val bytesDownloaded: Long = 0L,
    val contentLength: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val errorMessage: String = "",
    val addedAt: Long = System.currentTimeMillis(),
    val completedAt: Long = 0L
) {
    val episodeCode: String
        get() = if (isMovie) {
            "Movie"
        } else {
            String.format(Locale.US, "S%02d E%02d", seasonNumber.coerceAtLeast(1), episodeNumber.coerceAtLeast(1))
        }

    val isActiveQueueItem: Boolean
        get() = status == AnimeDownloadStatus.RESOLVING ||
            status == AnimeDownloadStatus.QUEUED ||
            status == AnimeDownloadStatus.DOWNLOADING ||
            status == AnimeDownloadStatus.PAUSED ||
            status == AnimeDownloadStatus.FAILED

    fun toEnrichedAnimeEntry(): EnrichedAnimeEntry {
        return EnrichedAnimeEntry(
            item = AnimeCatalogItem(
                id = animeId,
                rawTitle = rawTitle.ifBlank { animeTitle },
                url = seriesUrl,
                sitePoster = posterUrl,
                overridePoster = posterUrl,
                overrideBackdrop = backdropUrl,
                sourceName = sourceName,
                isMovieHint = isMovie
            ),
            meta = AnimeMeta(
                format = if (isMovie) "MOVIE" else "TV"
            ),
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            displayCleanName = true
        )
    }
}

sealed interface AnimeDownloadedGroupItem {
    val stableKey: String
    val latestTimestamp: Long

    data class MovieEntry(
        val record: AnimeDownloadRecord
    ) : AnimeDownloadedGroupItem {
        override val stableKey: String = "movie_${record.downloadId}"
        override val latestTimestamp: Long = record.completedAt.coerceAtLeast(record.addedAt)
    }

    data class SeriesFolder(
        val animeId: String,
        val animeTitle: String,
        val posterUrl: String,
        val backdropUrl: String,
        val seriesUrl: String,
        val sourceName: String,
        val episodes: List<AnimeDownloadRecord>,
        val totalBytes: Long
    ) : AnimeDownloadedGroupItem {
        override val stableKey: String = "folder_$animeId"
        override val latestTimestamp: Long = episodes.maxOfOrNull { it.completedAt.coerceAtLeast(it.addedAt) } ?: 0L
    }
}

fun buildAnimeDownloadId(animeId: String, seasonNumber: Int, episodeNumber: Int, isMovie: Boolean): String {
    val cleanAnimeId = animeId.trim().replace(Regex("""[^a-zA-Z0-9_-]"""), "_").ifBlank { "anime" }
    return if (isMovie) {
        "${cleanAnimeId}_movie"
    } else {
        String.format(Locale.US, "%s_s%02d_e%03d", cleanAnimeId, seasonNumber.coerceAtLeast(1), episodeNumber.coerceAtLeast(1))
    }
}

fun formatDurationShort(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

fun formatBytesHuman(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
        else -> "$bytes B"
    }
}
