package com.movime.hub.data.metadata

import com.movime.hub.data.anime.AnimeStreamResolver
import com.movime.hub.model.AnimeCharacterCast
import com.movime.hub.model.cleanAnimeTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class CinemetaMovieInfo(
    val imdbId: String = "",
    val rating: String = "",
    val year: String = "",
    val genres: List<String> = emptyList(),
    val synopsis: String = "",
    val cast: List<AnimeCharacterCast> = emptyList(),
    val poster: String = "",
    val background: String = ""
)

/**
 * Zero-API-key movie & web-series metadata enricher powered by Stremio Cinemeta.
 * Fetches IMDb rating, cast, genres, year, and synopsis in ~200ms.
 */
object CinemetaMovieHelper {
    private const val BASE = "https://v3-cinemeta.strem.io"
    private val cache = ConcurrentHashMap<String, CinemetaMovieInfo>()

    suspend fun fetchInfo(
        title: String,
        yearHint: String = "",
        isMovie: Boolean = true
    ): CinemetaMovieInfo? = withContext(Dispatchers.IO) {
        val clean = cleanAnimeTitle(
            title.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { title.trim() }
        if (clean.length < 2) return@withContext null

        val primaryType = if (isMovie) "movie" else "series"
        val cacheKey = "$primaryType|${clean.lowercase()}"
        cache[cacheKey]?.let { return@withContext it }

        val imdbId = searchImdbId(primaryType, clean, yearHint)
            ?: searchImdbId(if (isMovie) "series" else "movie", clean, yearHint)
            ?: return@withContext null

        val info = fetchMetaById(primaryType, imdbId)
            ?: fetchMetaById(if (isMovie) "series" else "movie", imdbId)
            ?: return@withContext null

        cache[cacheKey] = info
        info
    }

    private fun searchImdbId(type: String, cleanTitle: String, yearHint: String): String? {
        return runCatching {
            val enc = URLEncoder.encode(cleanTitle, "UTF-8")
            val req = Request.Builder()
                .url("$BASE/catalog/$type/top/search=$enc.json")
                .get()
                .build()
            AnimeStreamResolver.ipv4ProbeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return null
                val metas = JSONObject(body).optJSONArray("metas") ?: return null
                var fallbackId: String? = null
                for (i in 0 until metas.length()) {
                    val m = metas.optJSONObject(i) ?: continue
                    val id = m.optString("id", "").trim()
                    if (!id.startsWith("tt")) continue
                    if (fallbackId == null) fallbackId = id
                    val yr = m.optString("releaseInfo", "").take(4)
                    if (yearHint.isNotBlank() && yr == yearHint.take(4)) {
                        return id
                    }
                }
                fallbackId
            }
        }.getOrNull()
    }

    private fun fetchMetaById(type: String, imdbId: String): CinemetaMovieInfo? {
        return runCatching {
            val req = Request.Builder()
                .url("$BASE/meta/$type/$imdbId.json")
                .get()
                .build()
            AnimeStreamResolver.ipv4ProbeHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return null
                val meta = JSONObject(body).optJSONObject("meta") ?: return null
                val rating = meta.optString("imdbRating", "").trim()
                    .takeIf { it.isNotBlank() && it != "0" && it != "0.0" }.orEmpty()
                val year = meta.optString("releaseInfo", meta.optString("year", "")).take(4)
                val synopsis = meta.optString("description", "").trim()
                val genres = buildList {
                    meta.optJSONArray("genres")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val g = arr.optString(i, "").trim()
                            if (g.isNotBlank()) add(g)
                        }
                    }
                }
                val directors = buildList {
                    meta.optJSONArray("director")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val d = arr.optString(i, "").trim()
                            if (d.isNotBlank()) add(d)
                        }
                    }
                }
                val cast = buildList {
                    meta.optJSONArray("cast")?.let { arr ->
                        for (i in 0 until minOf(arr.length(), 14)) {
                            val name = arr.optString(i, "").trim()
                            if (name.isNotBlank()) {
                                add(
                                    AnimeCharacterCast(
                                        characterName = name,
                                        role = "Cast",
                                        voiceActorName = directors.firstOrNull().orEmpty()
                                    )
                                )
                            }
                        }
                    }
                }
                val poster = meta.optString("poster", "").trim()
                val background = meta.optString("background", "").trim()
                CinemetaMovieInfo(
                    imdbId = imdbId,
                    rating = rating,
                    year = year,
                    genres = genres,
                    synopsis = synopsis,
                    cast = cast,
                    poster = poster,
                    background = background
                )
            }
        }.getOrNull()
    }
}
