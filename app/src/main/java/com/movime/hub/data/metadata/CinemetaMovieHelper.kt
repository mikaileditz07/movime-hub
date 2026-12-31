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
    val title: String = "",
    val rating: String = "",
    val year: String = "",
    val runtimeMinutes: Int = 0,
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

        val hit = searchImdbHit(primaryType, clean, yearHint)
            ?: searchImdbHit(if (isMovie) "series" else "movie", clean, yearHint)
            ?: return@withContext null

        val info = fetchMetaById(hit.type, hit.imdbId)
            ?: fetchMetaById(if (hit.type == "movie") "series" else "movie", hit.imdbId)
            ?: CinemetaMovieInfo(
                imdbId = hit.imdbId,
                year = hit.year,
                poster = hit.poster,
                background = hit.background
            )

        val merged = info.copy(
            poster = info.poster.ifBlank { hit.poster },
            background = info.background.ifBlank { hit.background }.ifBlank { hit.poster },
            year = info.year.ifBlank { hit.year }
        )
        cache[cacheKey] = merged
        merged
    }

    data class CinemetaQuickItem(
        val imdbId: String,
        val title: String,
        val year: String,
        val poster: String,
        val background: String,
        val isMovie: Boolean
    )

    suspend fun searchQuickList(query: String, limit: Int = 8): List<CinemetaQuickItem> =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.length < 2) return@withContext emptyList()
            val enc = URLEncoder.encode(clean, "UTF-8").replace("+", "%20")
            val out = mutableListOf<CinemetaQuickItem>()
            for (type in listOf("movie", "series")) {
                runCatching {
                    val req = Request.Builder()
                        .url("$BASE/catalog/$type/top/search=$enc.json")
                        .get()
                        .build()
                    AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val body = resp.body?.string().orEmpty()
                        if (!body.trimStart().startsWith("{")) return@use
                        val metas = JSONObject(body).optJSONArray("metas") ?: return@use
                        for (i in 0 until minOf(metas.length(), limit)) {
                            val m = metas.optJSONObject(i) ?: continue
                            val id = m.optString("id", "").trim()
                            val name = m.optString("name", "").trim()
                            if (id.isBlank() || name.isBlank()) continue
                            out.add(
                                CinemetaQuickItem(
                                    imdbId = id,
                                    title = name,
                                    year = m.optString("releaseInfo", "").filter { it.isDigit() }.take(4),
                                    poster = m.optString("poster", "").trim(),
                                    background = m.optString("background", "").trim(),
                                    isMovie = type == "movie"
                                )
                            )
                        }
                    }
                }
            }
            out.distinctBy { it.imdbId }.take(limit * 2)
        }

    private data class SearchHit(
        val imdbId: String,
        val type: String,
        val year: String,
        val poster: String,
        val background: String
    )

    suspend fun fetchCardInfo(
        title: String,
        isMovie: Boolean = true,
        yearHint: String = ""
    ): CinemetaMovieInfo? = withContext(Dispatchers.IO) {
        val clean = cleanAnimeTitle(title)
            .replace(Regex("""\(.*?\)"""), "")
            .replace(Regex("""\[.*?]"""), "")
            .trim()
        if (clean.length < 2) return@withContext null

        val primaryType = if (isMovie) "movie" else "series"
        val cacheKey = "$primaryType|${clean.lowercase()}"
        cache[cacheKey]?.let { if (it.poster.isNotBlank()) return@withContext it }

        val cardKey = "card|$primaryType|${clean.lowercase()}"
        cache[cardKey]?.let { return@withContext it }

        val hit = searchImdbHit(primaryType, clean, yearHint)
            ?: searchImdbHit(if (isMovie) "series" else "movie", clean, yearHint)
            ?: return@withContext null

        val card = CinemetaMovieInfo(
            imdbId = hit.imdbId,
            year = hit.year,
            poster = hit.poster,
            background = hit.background.ifBlank { hit.poster }
        )
        cache[cardKey] = card
        card
    }

    private fun searchImdbHit(type: String, cleanTitle: String, yearHint: String): SearchHit? {
        return runCatching {
            val enc = URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")
            val req = Request.Builder()
                .url("$BASE/catalog/$type/top/search=$enc.json")
                .get()
                .build()
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return null
                val metas = JSONObject(body).optJSONArray("metas") ?: return null
                val normTarget = cleanTitle.trim().lowercase()
                var bestHit: SearchHit? = null
                var bestScore = -1
                for (i in 0 until metas.length()) {
                    val m = metas.optJSONObject(i) ?: continue
                    val id = m.optString("id", "").trim()
                    if (!id.startsWith("tt")) continue
                    val name = m.optString("name", "").trim()
                    val normName = name.lowercase()
                    val yr = m.optString("releaseInfo", "").take(4)
                    val poster = m.optString("poster", "").trim()
                    val bg = m.optString("background", "").trim()
                    val hit = SearchHit(id, type, yr, poster, bg)
                    var score = 0
                    if (normName == normTarget) score += 100
                    else if (normName.startsWith(normTarget)) score += 40
                    else if (normName.contains(normTarget)) score += 20
                    if (yearHint.isNotBlank() && yr == yearHint.take(4)) score += 50
                    if (poster.isNotBlank()) score += 5
                    // Prefer already-released titles over far-future entries
                    val yrInt = yr.toIntOrNull()
                    if (yrInt != null && yrInt <= 2025) score += 3
                    if (score > bestScore) {
                        bestScore = score
                        bestHit = hit
                    }
                }
                bestHit
            }
        }.getOrNull()
    }

    private fun fetchMetaById(type: String, imdbId: String): CinemetaMovieInfo? {
        return runCatching {
            val req = Request.Builder()
                .url("$BASE/meta/$type/$imdbId.json")
                .get()
                .build()
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return null
                val meta = JSONObject(body).optJSONObject("meta") ?: return null
                val canonicalTitle = meta.optString("name", "").trim()
                val rating = meta.optString("imdbRating", "").trim()
                    .takeIf { it.isNotBlank() && it != "0" && it != "0.0" }.orEmpty()
                val year = meta.optString("releaseInfo", meta.optString("year", "")).take(4)
                val runtimeMinutes = parseRuntimeMinutes(meta.optString("runtime", ""))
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
                    title = canonicalTitle,
                    rating = rating,
                    year = year,
                    runtimeMinutes = runtimeMinutes,
                    genres = genres,
                    synopsis = synopsis,
                    cast = cast,
                    poster = poster,
                    background = background
                )
            }
        }.getOrNull()
    }

    private fun parseRuntimeMinutes(raw: String): Int {
        val s = raw.lowercase().trim()
        if (s.isBlank()) return 0
        val hm = Regex("""(\d+)\s*h(?:ours?|rs?)?\s*(\d+)?\s*m?""").find(s)
        if (hm != null) {
            val h = hm.groupValues[1].toIntOrNull() ?: 0
            val m = hm.groupValues[2].toIntOrNull() ?: 0
            return h * 60 + m
        }
        val mm = Regex("""(\d+)\s*(?:min|mins|minute|minutes|m)\b""").find(s)
        if (mm != null) return mm.groupValues[1].toIntOrNull() ?: 0
        return s.filter { it.isDigit() }.toIntOrNull()?.takeIf { it in 1..600 } ?: 0
    }
}
