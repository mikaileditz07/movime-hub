package com.movime.hub.data.subtitles

import com.movime.hub.data.anime.AnimeStreamResolver
import com.movime.hub.data.metadata.CinemetaMovieHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale

data class OnlineSubtitleItem(
    val id: String,
    val label: String,
    val languageCode: String,
    val url: String
)

/**
 * Zero-API-key online subtitle fetcher powered by OpenSubtitles Stremio v3 public endpoint.
 * Fetches direct `.srt`/`.vtt` subtitle URLs for movies, web series, and anime.
 */
object OnlineSubtitleFetcher {

    private const val BASE = "https://opensubtitles-v3.strem.io/subtitles"

    suspend fun fetchSubtitles(
        title: String,
        imdbIdHint: String = "",
        isMovie: Boolean = true,
        seasonNumber: Int = 1,
        episodeNumber: Int = 1
    ): List<OnlineSubtitleItem> = withContext(Dispatchers.IO) {
        val resolvedImdb = imdbIdHint.trim().takeIf { it.startsWith("tt", ignoreCase = true) }
            ?: CinemetaMovieHelper.fetchCardInfo(title = title, isMovie = isMovie)?.imdbId
                ?.takeIf { it.startsWith("tt", ignoreCase = true) }
            ?: return@withContext emptyList()

        val endpoint = if (isMovie) {
            "$BASE/movie/$resolvedImdb.json"
        } else {
            val s = seasonNumber.coerceAtLeast(1)
            val e = episodeNumber.coerceAtLeast(1)
            "$BASE/series/$resolvedImdb:$s:$e.json"
        }

        val req = Request.Builder()
            .url(endpoint)
            .header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
            .get()
            .build()

        runCatching {
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return@withContext emptyList()
                val arr = JSONObject(body).optJSONArray("subtitles") ?: return@withContext emptyList()
                val out = mutableListOf<OnlineSubtitleItem>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val url = obj.optString("url", "").trim()
                    if (!url.startsWith("http", ignoreCase = true)) continue
                    val rawLang = obj.optString("lang", "en").trim().lowercase(Locale.US)
                    val prettyLang = prettyLanguageName(rawLang)
                    val id = obj.optString("id", "${rawLang}_$i")
                    out.add(
                        OnlineSubtitleItem(
                            id = id,
                            label = "$prettyLang (Online)",
                            languageCode = rawLang.take(2).ifBlank { "en" },
                            url = url
                        )
                    )
                }
                // Prioritize Bengali, Hindi, and English first, keeping clean variety
                out.sortedBy { item ->
                    when {
                        item.label.startsWith("Bengali", true) -> 0
                        item.label.startsWith("Hindi", true) -> 1
                        item.label.startsWith("English", true) -> 2
                        else -> 10
                    }
                }
                    .groupBy { it.languageCode }
                    .flatMap { (_, list) -> list.take(2) }
                    .take(18)
            }
        }.getOrDefault(emptyList())
    }

    private fun prettyLanguageName(code: String): String = when (code) {
        "ben", "bn" -> "Bengali"
        "hin", "hi" -> "Hindi"
        "eng", "en" -> "English"
        "spa", "es" -> "Spanish"
        "fre", "fra", "fr" -> "French"
        "ger", "deu", "de" -> "German"
        "jpn", "ja" -> "Japanese"
        "kor", "ko" -> "Korean"
        "ara", "ar" -> "Arabic"
        "por", "pt", "pob" -> "Portuguese"
        "ind", "id" -> "Indonesian"
        "tam", "ta" -> "Tamil"
        "tel", "te" -> "Telugu"
        "mal", "ml" -> "Malayalam"
        else -> code.uppercase(Locale.US).ifBlank { "EN" }
    }
}
