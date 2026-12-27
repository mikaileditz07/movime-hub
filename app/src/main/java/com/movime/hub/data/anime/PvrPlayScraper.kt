package com.movime.hub.data.anime

import android.net.Uri
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamQualityVariant
import com.movime.hub.model.AnimeStreamType
import com.movime.hub.model.cleanAnimeTitle
import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Native Kotlin port of GalxPlay's PvrPlay provider.
 * Uses TMDB-backed `/api/search`, `/api/tmdb-detail`, `/api/tmdb-season`, and queries
 * 4 parallel extract APIs (`/api/cineverse-extract`, `/api/stream`, `/api/cinemaos-extract`,
 * `/api/moviebox`) to return direct playable HLS (`.m3u8`) and MP4 streams.
 */
class PvrPlayScraper(
    private val baseUrlProvider: () -> String = { DEFAULT_BASE_URL }
) {
    companion object {
        const val SOURCE_NAME = "PvrPlay"
        const val DEFAULT_BASE_URL =
            "https://ghar-baithe-free-movies-dekho-bina-rukawat-pvrplay-hd.pvrplay.fun"
        private const val EP_PREFIX = "pvrplayep://"
        private const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun isPvrPlayUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val l = url.lowercase(Locale.US)
            return l.startsWith(EP_PREFIX) || l.contains("pvrplay.")
        }

        fun encodeEpisodeUrl(pageUrl: String): String =
            "${EP_PREFIX}ep?u=${Uri.encode(pageUrl)}"

        fun decodePageUrl(epUrl: String): String {
            if (!epUrl.startsWith(EP_PREFIX, ignoreCase = true)) return epUrl.trim()
            return runCatching { Uri.parse(epUrl).getQueryParameter("u").orEmpty() }
                .getOrDefault("")
                .trim()
        }
    }

    private val activeBaseUrl: String
        get() = baseUrlProvider().trim().trimEnd('/').takeIf { isSafeHttpUrl(it) } ?: DEFAULT_BASE_URL

    private fun extractOrigin(url: String): String =
        Regex("""^(https?://[^/?#]+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.getOrNull(1).orEmpty()

    private fun fetchText(url: String, referer: String = "$activeBaseUrl/"): String {
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", DEFAULT_UA)
                .header("Referer", referer)
                .header("Accept", "text/html,application/json,*/*")
                .build()
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private data class Target(val type: String, val tmdbId: String, val season: Int, val episode: Int)

    private fun parseTarget(url: String): Target? {
        val clean = url.substringBefore('#').substringBefore('?')
        Regex("""/watch/tv/(\d+)(?:/(\d+))?(?:/(\d+))?""", RegexOption.IGNORE_CASE).find(clean)?.let { m ->
            return Target(
                type = "tv",
                tmdbId = m.groupValues[1],
                season = m.groupValues.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                episode = m.groupValues.getOrNull(3)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            )
        }
        Regex("""/watch/movie/(\d+)""", RegexOption.IGNORE_CASE).find(clean)?.let { m ->
            return Target(type = "movie", tmdbId = m.groupValues[1], season = 0, episode = 0)
        }
        Regex("""/(?:tv|series)/(?:[^/]*-)?(\d+)$""", RegexOption.IGNORE_CASE).find(clean)?.let { m ->
            return Target(type = "tv", tmdbId = m.groupValues[1], season = 1, episode = 1)
        }
        Regex("""/movie/(?:[^/]*-)?(\d+)$""", RegexOption.IGNORE_CASE).find(clean)?.let { m ->
            return Target(type = "movie", tmdbId = m.groupValues[1], season = 0, episode = 0)
        }
        return null
    }

    private fun tmdbImg(path: String?, size: String = "w500"): String {
        val s = path?.trim().orEmpty()
        if (s.isBlank()) return ""
        return when {
            s.startsWith("http://", true) || s.startsWith("https://", true) -> s
            s.startsWith("/") -> "https://image.tmdb.org/t/p/$size$s"
            else -> ""
        }
    }

    suspend fun searchMoviesAndSeries(query: String): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext emptyList()
        val encQ = URLEncoder.encode(q, "UTF-8")
        val body = fetchText("$activeBaseUrl/api/search?q=$encQ&page=1")
        if (!body.trimStart().startsWith("{")) return@withContext emptyList()
        val arr = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull()
            ?: return@withContext emptyList()

        val out = mutableListOf<AnimeSaltItem>()
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val mediaType = it.optString("media_type", "").lowercase(Locale.US)
            if (mediaType == "person") continue
            val id = it.optString("id", "").trim()
            val title = it.optString("title", it.optString("name", "")).trim()
            if (id.isBlank() || title.isBlank()) continue
            val isSeries = mediaType == "tv" || (it.optString("title").isBlank() && it.optString("name").isNotBlank())
            val fullUrl = "$activeBaseUrl/${if (isSeries) "tv" else "movie"}/$id"
            val poster = tmdbImg(it.optString("poster_path"), "w500")
                .ifBlank { tmdbImg(it.optString("backdrop_path"), "w780") }
            val year = it.optString("release_date", it.optString("first_air_date", "")).take(4)
            out.add(
                AnimeSaltItem(
                    id = "pvr_${if (isSeries) "tv" else "mv"}_$id",
                    title = title,
                    imageUrl = poster,
                    url = fullUrl,
                    type = if (isSeries) "SERIES" else "MOVIE",
                    year = year,
                    availableLanguages = listOf("Hindi", "English")
                )
            )
        }
        out.sortedByDescending { UnifiedAnimeMerger.computeTitleMatchScore(q, it.title) }
    }

    suspend fun fetchDetails(postUrl: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val target = parseTarget(postUrl) ?: return@withContext null
        val detailBody = fetchText("$activeBaseUrl/api/tmdb-detail?type=${target.type}&id=${target.tmdbId}")
        if (!detailBody.trimStart().startsWith("{")) return@withContext null
        val d = runCatching { JSONObject(detailBody) }.getOrNull() ?: return@withContext null
        val isSeries = target.type == "tv"
        val title = d.optString("title", d.optString("name", "")).trim().ifBlank { return@withContext null }
        val poster = tmdbImg(d.optString("poster_path"), "w500")
        val year = d.optString("release_date", d.optString("first_air_date", "")).take(4)
        val synopsis = d.optString("overview", "").trim()
        val genres = buildList {
            d.optJSONArray("genres")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i)?.optString("name").orEmpty().trim()
                    if (g.isNotBlank()) add(g)
                }
            }
        }

        val episodes = mutableListOf<AnimeSaltEpisode>()
        if (isSeries) {
            val totalSeasons = d.optInt("number_of_seasons", 1).coerceIn(1, 10)
            val seasonLists = coroutineScope {
                (1..totalSeasons).map { sNum ->
                    async {
                        val sb = fetchText("$activeBaseUrl/api/tmdb-season?id=${target.tmdbId}&season=$sNum")
                        if (!sb.trimStart().startsWith("{")) return@async emptyList<AnimeSaltEpisode>()
                        val epsArr = runCatching { JSONObject(sb).optJSONArray("episodes") }.getOrNull()
                            ?: return@async emptyList<AnimeSaltEpisode>()
                        buildList {
                            for (j in 0 until epsArr.length()) {
                                val ep = epsArr.optJSONObject(j) ?: continue
                                val eNum = ep.optInt("episode_number", j + 1).coerceAtLeast(1)
                                val epUrl = "$activeBaseUrl/watch/tv/${target.tmdbId}/$sNum/$eNum"
                                add(
                                    AnimeSaltEpisode(
                                        number = eNum.toString(),
                                        title = ep.optString("name", "Episode $eNum").trim().ifBlank { "Episode $eNum" },
                                        url = encodeEpisodeUrl(epUrl),
                                        imageUrl = tmdbImg(ep.optString("still_path"), "w342").ifBlank { poster },
                                        seasonNumber = sNum
                                    )
                                )
                            }
                        }
                    }
                }.awaitAll().flatten()
            }
            episodes.addAll(seasonLists)
        } else {
            val watchUrl = "$activeBaseUrl/watch/movie/${target.tmdbId}"
            episodes.add(
                AnimeSaltEpisode(
                    number = "1",
                    title = "Full Movie",
                    url = encodeEpisodeUrl(watchUrl),
                    imageUrl = poster,
                    seasonNumber = 1
                )
            )
        }

        val seasonsList = episodes.map { it.seasonNumber }.distinct().sorted().ifEmpty { listOf(1) }
        AnimeSaltDetails(
            id = "pvr_${target.type}_${target.tmdbId}",
            title = title,
            imageUrl = poster,
            synopsis = synopsis,
            type = if (isSeries) "SERIES" else "MOVIE",
            year = year,
            duration = "",
            genres = genres,
            languages = listOf("Hindi", "English"),
            totalSeasons = seasonsList.size,
            totalEpisodes = episodes.size,
            episodes = episodes,
            availableSeasons = seasonsList,
            relatedItems = emptyList(),
            seriesUrl = postUrl
        )
    }

    suspend fun resolveEpisodeStreams(epUrl: String): List<AnimeStream> = withContext(Dispatchers.IO) {
        val pageUrl = decodePageUrl(epUrl)
        val parsed = parseTarget(pageUrl) ?: return@withContext emptyList()
        val watchUrl = if (parsed.type == "tv") {
            "$activeBaseUrl/watch/tv/${parsed.tmdbId}/${parsed.season}/${parsed.episode}"
        } else {
            "$activeBaseUrl/watch/movie/${parsed.tmdbId}"
        }
        val watchHtml = fetchText(watchUrl, "$activeBaseUrl/")
        val iframeSrc = Regex("""<iframe[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(watchHtml)?.groupValues?.getOrNull(1)?.replace("&amp;", "&")?.trim().orEmpty()
        if (iframeSrc.isBlank()) return@withContext emptyList()
        val embedOrigin = extractOrigin(iframeSrc).takeIf { isSafeHttpUrl(it) } ?: return@withContext emptyList()

        val ehtml = fetchText(iframeSrc, "$activeBaseUrl/")
        val ticket = Regex("""extractTicket\\?":\\?"([^"\\]+)""").find(ehtml)?.groupValues?.getOrNull(1).orEmpty()
        val imdbId = Regex("""imdbId\\?":\\?"(tt\d+)""").find(ehtml)?.groupValues?.getOrNull(1).orEmpty()
        val mediaTitle = Regex("""movieTitle\\?":\\?"([^"\\]+)""").find(ehtml)?.groupValues?.getOrNull(1).orEmpty()
        val mediaYear = Regex("""movieYear\\?":\\?"(\d{4})""").find(ehtml)?.groupValues?.getOrNull(1).orEmpty()

        val enc = { s: String -> URLEncoder.encode(s, "UTF-8") }
        val seasonSuffix = if (parsed.type == "tv") "&season=${parsed.season}&episode=${parsed.episode}" else ""
        val qBasic = "type=${parsed.type}&tmdb_id=${parsed.tmdbId}&t=${enc(ticket)}$seasonSuffix"
        val qFull = "$qBasic&imdb_id=${enc(imdbId)}&title=${enc(mediaTitle)}&year=${enc(mediaYear)}"

        val apiUrls = listOf(
            "$embedOrigin/api/cineverse-extract?$qBasic",
            "$embedOrigin/api/stream?$qBasic",
            "$embedOrigin/api/cinemaos-extract?$qFull",
            "$embedOrigin/api/moviebox?$qFull"
        )

        val payloads = coroutineScope {
            apiUrls.map { u -> async { fetchText(u, iframeSrc) } }.awaitAll()
        }

        val variants = mutableListOf<AnimeStreamQualityVariant>()
        val seenUrls = HashSet<String>()
        for (body in payloads) {
            if (body.isBlank() || !body.trimStart().let { it.startsWith("{") || it.startsWith("[") }) continue
            val sources = extractSourceObjects(body)
            for (src in sources) {
                val rawUrl = src.optString("url", src.optString("hlsUrl", src.optString("file", src.optString("src", "")))).trim()
                if (!rawUrl.startsWith("http", ignoreCase = true) || !seenUrls.add(rawUrl)) continue
                val rawType = src.optString("type", "").lowercase(Locale.US)
                if (rawType == "dash" || rawUrl.contains(".mpd", true)) continue
                val isHls = rawType == "hls" || rawUrl.contains(".m3u8", true) || rawUrl.contains("master.txt", true)
                val qLabel = src.optString("quality", if (isHls) "AUTO" else "HD").trim().uppercase(Locale.US)
                    .ifBlank { if (isHls) "AUTO" else "HD" }
                val hdrs = LinkedHashMap<String, String>()
                hdrs["User-Agent"] = DEFAULT_UA
                src.optJSONObject("headers")?.let { hObj ->
                    val keys = hObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = hObj.optString(k, "")
                        if (v.isNotBlank()) hdrs[k] = v
                    }
                }
                if (!hdrs.containsKey("Referer") && rawUrl.contains("workers.dev", true)) {
                    hdrs["Referer"] = "$embedOrigin/"
                }
                variants.add(
                    AnimeStreamQualityVariant(
                        label = qLabel,
                        url = rawUrl,
                        headers = hdrs,
                        language = "Multi",
                        isHls = isHls
                    )
                )
            }
        }
        if (variants.isEmpty()) return@withContext emptyList()

        val best = variants.sortedByDescending { v ->
            val r = when {
                v.label.contains("1080") -> 1080
                v.label.contains("720") -> 720
                v.label.contains("4K") || v.label.contains("2160") -> 2160
                v.label.contains("480") -> 480
                else -> 700
            }
            (if (v.isHls) 5000 else 0) + r
        }
        val primary = best.first()
        listOf(
            AnimeStream(
                label = SOURCE_NAME,
                langs = listOf("Multi"),
                url = primary.url,
                type = AnimeStreamType.VIDEO,
                kind = if (primary.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                refererUrl = primary.headers["Referer"].orEmpty().ifBlank { "$embedOrigin/" },
                embedPageUrl = watchUrl,
                userAgent = DEFAULT_UA,
                sourceName = SOURCE_NAME,
                qualityLabel = primary.label,
                headers = primary.headers,
                qualityVariants = best
            )
        )
    }

    suspend fun resolveByTitle(
        queryTitle: String,
        seasonNumber: Int,
        targetEpNum: Int,
        isMovieHint: Boolean
    ): List<AnimeStream> = withContext(Dispatchers.IO) {
        val cleanQ = cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.trim() }
        if (cleanQ.isBlank()) return@withContext emptyList()
        val candidates = searchMoviesAndSeries(cleanQ)
        val best = candidates.firstOrNull {
            UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) >= 68
        } ?: return@withContext emptyList()
        val parsed = parseTarget(best.url) ?: return@withContext emptyList()
        val epUrl = if (!isMovieHint && parsed.type == "tv") {
            encodeEpisodeUrl("$activeBaseUrl/watch/tv/${parsed.tmdbId}/$seasonNumber/$targetEpNum")
        } else {
            encodeEpisodeUrl("$activeBaseUrl/watch/movie/${parsed.tmdbId}")
        }
        resolveEpisodeStreams(epUrl)
    }

    private fun extractSourceObjects(body: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        runCatching {
            val trimmed = body.trimStart()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
            } else {
                val obj = JSONObject(trimmed)
                for (key in listOf("sources", "streams", "results", "links")) {
                    obj.optJSONArray(key)?.let { arr ->
                        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
                    }
                }
                obj.optJSONObject("data")?.let { dataObj ->
                    for (key in listOf("sources", "streams", "results")) {
                        dataObj.optJSONArray(key)?.let { arr ->
                            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
                        }
                    }
                }
                if (out.isEmpty() && obj.optString("url", obj.optString("hlsUrl")).startsWith("http", true)) {
                    out.add(obj)
                }
            }
        }
        return out
    }
}
