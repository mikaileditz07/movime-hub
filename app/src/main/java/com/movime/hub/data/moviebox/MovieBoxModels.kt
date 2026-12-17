package com.movime.hub.data.moviebox

enum class MovieBoxMediaType {
    MOVIE,
    SERIES
}

data class MovieBoxCatalogItem(
    val id: String,
    val title: String,
    val mediaType: MovieBoxMediaType,
    val year: String? = null,
    val posterUrl: String? = null,
    val seasonCount: Int? = null
)

data class MovieBoxEpisode(
    val season: Int,
    val number: Int,
    val title: String? = null,
    val overview: String? = null
)

data class MovieBoxSeason(
    val number: Int,
    val episodes: List<MovieBoxEpisode> = emptyList()
)

data class MovieBoxAudioTrackOption(
    val subjectId: String,
    val language: String,
    val label: String
)

data class MovieBoxSubtitleOption(
    val name: String,
    val url: String
)

data class MovieBoxMediaDetails(
    val id: String,
    val title: String,
    val mediaType: MovieBoxMediaType,
    val year: String? = null,
    val description: String? = null,
    val tagline: String? = null,
    val imdbRating: String? = null,
    val director: String? = null,
    val stars: String? = null,
    val prints: String? = null,
    val audios: String? = null,
    val posterUrl: String? = null,
    val duration: String? = null,
    val genres: List<String> = emptyList(),
    val seasons: List<MovieBoxSeason> = emptyList(),
    val dubs: List<MovieBoxAudioTrackOption> = emptyList()
)

data class MovieBoxSourceMirror(
    val label: String,
    val resolverUrl: String,
    val headers: List<Pair<String, String>> = emptyList(),
    val directFile: Boolean = false
)

data class MovieBoxRelease(
    val filename: String,
    val quality: String? = null,
    val codec: String? = null,
    val language: String? = null,
    val sizeBytes: Long? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val mirrors: List<MovieBoxSourceMirror> = emptyList(),
    val resourceId: String? = null
) {
    fun directUrl(): String? = mirrors.firstOrNull()?.resolverUrl

    fun resolutionNum(): Long {
        val q = quality ?: return 0L
        val digits = q.takeWhile { it.isDigit() }
        return digits.toLongOrNull() ?: 0L
    }
}

sealed class MovieBoxException(message: String) : Exception(message) {
    class Network(message: String) : MovieBoxException(message)
    class ApiStatus(val code: Int) : MovieBoxException("HTTP status $code")
    object HostsExhausted : MovieBoxException("All hosts exhausted")
    class Json(message: String) : MovieBoxException(message)
    object MissingToken : MovieBoxException("Missing expected token")
}
