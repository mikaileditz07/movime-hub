package com.movime.hub.data.anime

import android.net.Uri
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamType
import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * NetMirror provider ported from `D3adlyRocket/Hindi-Nuvio/providers/netmirror.js`:
 * searches Netflix (`nf`), PrimeVideo (`pv`), and Hotstar (`hs`) in parallel without any
 * CAPTCHA, ad-verification, or TMDB dependency, returning direct 1080p / 720p / 480p
 * adaptive HLS `.m3u8` streams with Multi-Audio (Hindi, English, Tamil, Telugu, etc.).
 */
class NetMirrorScraper(
    private val baseUrlProvider: () -> String = { FALLBACK_API_BASE }
) {
    companion object {
        const val SOURCE_NAME = "NetMirror"
        private const val CONFIG_URL =
            "https://raw.githubusercontent.com/SaurabhKaperwan/Utils/refs/heads/main/urls.json"
        const val FALLBACK_API_BASE = "https://tv.imgcdn.kim/newtv"
        const val NETMIRROR_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:136.0) Gecko/20100101 Firefox/136.0 /OS.GatuNewTV v1.0"
        private const val X_REQ_WITH = "NetmirrorNewTV v1.0"

        private const val TITLE_PREFIX = "netmirror://"
        private const val EP_PREFIX = "netmirrorep://"

        private val OTT_SERVICES = listOf(
            "nf" to "Netflix",
            "pv" to "PrimeVideo",
            "hs" to "Hotstar"
        )

        fun isNetMirrorUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val l = url.lowercase(Locale.US)
            return l.startsWith(TITLE_PREFIX) || l.startsWith(EP_PREFIX)
        }

        fun encodeTitleUrl(ott: String, id: String, title: String, poster: String): String {
            return "${TITLE_PREFIX}open?ott=${Uri.encode(ott)}&id=${Uri.encode(id)}&t=${Uri.encode(title)}&p=${Uri.encode(poster)}"
        }

        fun encodeEpisodeUrl(ott: String, id: String): String {
            return "${EP_PREFIX}ep?ott=${Uri.encode(ott)}&id=${Uri.encode(id)}"
        }

        private fun safeParseUri(raw: String): Uri? {
            val normalized = if (raw.contains("?")) raw else raw.replace("://", "://x?")
            return runCatching { Uri.parse(normalized) }.getOrNull()
        }
    }

    @Volatile
    private var cachedApiBase: String = FALLBACK_API_BASE

    @Volatile
    private var cachedApiFetchedAt: Long = 0L

    private fun resolveApiBase(): String {
        val overrideUrl = baseUrlProvider().trim().trimEnd('/')
        if (isSafeHttpUrl(overrideUrl) && overrideUrl != FALLBACK_API_BASE) {
            return overrideUrl
        }
        val now = System.currentTimeMillis()
        if (now - cachedApiFetchedAt < 30 * 60_000L && isSafeHttpUrl(cachedApiBase)) {
            return cachedApiBase
        }
        try {
            val req = Request.Builder()
                .url(CONFIG_URL)
                .get()
                .header("User-Agent", NETMIRROR_UA)
                .build()
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val api = JSONObject(body).optString("nfmirror", "").trim().trimEnd('/')
                    if (isSafeHttpUrl(api)) {
                        cachedApiBase = api
                        cachedApiFetchedAt = now
                        return api
                    }
                }
            }
        } catch (_: Throwable) {
        }
        cachedApiFetchedAt = now
        return cachedApiBase
    }

    private fun fetchApiJson(url: String, ott: String): JSONObject? {
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("ott", ott)
                .header("x-requested-with", X_REQ_WITH)
                .header("user-agent", NETMIRROR_UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return null
                JSONObject(body)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchTextWithHeaders(url: String, headers: Map<String, String>): String {
        return try {
            val builder = Request.Builder().url(url).get()
            headers.forEach { (k, v) -> if (v.isNotBlank()) builder.header(k, v) }
            AnimeStreamResolver.ipv4HttpClient.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun parseHlsAudioLanguages(m3u8Text: String): List<String> {
        if (m3u8Text.isBlank()) return emptyList()
        val langs = LinkedHashSet<String>()
        val regex = Regex("""#EXT-X-MEDIA:[^\n]*TYPE=AUDIO[^\n]*NAME="([^"]+)"""", RegexOption.IGNORE_CASE)
        regex.findAll(m3u8Text).forEach { m ->
            val name = m.groupValues[1].trim()
            if (name.isNotBlank()) langs.add(name)
        }
        return langs.toList()
    }

    suspend fun searchMoviesAndSeries(query: String): List<AnimeSaltItem> = coroutineScope {
        val cleanQ = query.trim()
        if (cleanQ.isBlank()) return@coroutineScope emptyList()
        val apiBase = withContext(Dispatchers.IO) { resolveApiBase() }
        val encQ = URLEncoder.encode(cleanQ, "UTF-8")

        val perOtt = OTT_SERVICES.map { (ottCode, ottName) ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(5500L) {
                    val json = fetchApiJson("$apiBase/search.php?s=$encQ", ottCode) ?: return@withTimeoutOrNull emptyList()
                    val imgTpl = json.optString("imgcdn", "")
                    val arr = json.optJSONArray("searchResult") ?: return@withTimeoutOrNull emptyList()
                    buildList {
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            val id = obj.optString("id", "").trim()
                            val t = obj.optString("t", "").trim()
                            if (id.isBlank() || t.isBlank()) continue
                            val rawPoster = if (imgTpl.contains("------------------")) {
                                imgTpl.replace("------------------", id)
                            } else {
                                "https://imgcdn.kim/poster/700/$id.jpg"
                            }
                            val poster = rawPoster
                                .replace("/166/", "/700/")
                                .replace("/341/", "/700/")
                            add(
                                AnimeSaltItem(
                                    id = "nm_${ottCode}_$id",
                                    title = t,
                                    imageUrl = poster,
                                    url = encodeTitleUrl(ottCode, id, t, poster),
                                    type = if (ottCode == "hs" || ottCode == "nf") "MOVIE" else "SERIES",
                                    year = "",
                                    availableLanguages = listOf("Hindi", "English", ottName)
                                )
                            )
                        }
                    }
                }.orEmpty()
            }
        }.awaitAll().flatten()

        perOtt
            .distinctBy { it.title.lowercase(Locale.US) + "|" + it.url }
            .sortedByDescending { UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) }
    }

    suspend fun fetchDetails(postUrl: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val uri = safeParseUri(postUrl) ?: return@withContext null
        val ott = uri.getQueryParameter("ott").orEmpty().ifBlank { "nf" }
        val id = uri.getQueryParameter("id").orEmpty().trim()
        val fallbackTitle = uri.getQueryParameter("t").orEmpty().trim()
        val fallbackPoster = uri.getQueryParameter("p").orEmpty().trim()
        if (id.isBlank()) return@withContext null

        val apiBase = resolveApiBase()
        val postJson = fetchApiJson("$apiBase/post.php?id=${URLEncoder.encode(id, "UTF-8")}", ott)
        val title = postJson?.optString("title", "")?.trim()?.ifBlank { fallbackTitle } ?: fallbackTitle.ifBlank { "NetMirror" }
        val year = postJson?.optString("year", "")?.trim().orEmpty()
        val desc = postJson?.optString("desc", "")?.trim().orEmpty()
        val genres = postJson?.optString("genre", "")?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
        val seasonsArr = postJson?.optJSONArray("season")

        val episodes = mutableListOf<AnimeSaltEpisode>()
        val isSeries = seasonsArr != null && seasonsArr.length() > 0

        if (isSeries && seasonsArr != null) {
            for (si in 0 until seasonsArr.length()) {
                val sObj = seasonsArr.optJSONObject(si) ?: continue
                val sId = sObj.optString("id", "").trim()
                val sLabel = sObj.optString("s", "").trim()
                val sNum = Regex("""\d+""").find(sLabel)?.value?.toIntOrNull()?.coerceAtLeast(1) ?: (si + 1)
                if (sId.isBlank()) continue
                var page = 1
                while (page < 8) {
                    val epJson = fetchApiJson(
                        "$apiBase/episodes.php?id=${URLEncoder.encode(sId, "UTF-8")}&page=$page",
                        ott
                    ) ?: break
                    val epArr = epJson.optJSONArray("episodes") ?: break
                    for (ei in 0 until epArr.length()) {
                        val epObj = epArr.optJSONObject(ei) ?: continue
                        val epId = epObj.optString("id", "").trim()
                        val epNumStr = epObj.optString("ep", "").trim()
                        val epNum = epNumStr.filter { it.isDigit() }.toIntOrNull() ?: (ei + 1)
                        val epTitle = epObj.optString("t", "").trim().ifBlank { "Episode $epNum" }
                        if (epId.isNotBlank()) {
                            episodes.add(
                                AnimeSaltEpisode(
                                    number = epNum.toString(),
                                    title = epTitle,
                                    url = encodeEpisodeUrl(ott, epId),
                                    imageUrl = fallbackPoster,
                                    seasonNumber = sNum
                                )
                            )
                        }
                    }
                    if (epJson.optInt("nextPageShow", 0) != 1) break
                    page++
                }
            }
        }

        if (episodes.isEmpty()) {
            episodes.add(
                AnimeSaltEpisode(
                    number = "1",
                    title = if (isSeries) "Episode 1" else "Full Movie",
                    url = encodeEpisodeUrl(ott, id),
                    imageUrl = fallbackPoster,
                    seasonNumber = 1
                )
            )
        }

        val sortedEps = episodes.sortedWith(compareBy({ it.seasonNumber }, { it.number.toIntOrNull() ?: 1 }))
        val seasons = sortedEps.map { it.seasonNumber.coerceAtLeast(1) }.distinct().sorted()

        AnimeSaltDetails(
            id = "nm_${ott}_$id",
            title = title,
            imageUrl = fallbackPoster,
            synopsis = desc,
            type = if (isSeries) "SERIES" else "MOVIE",
            year = year,
            duration = "",
            genres = genres.ifEmpty { listOf(if (isSeries) "Web-Series" else "Movie") },
            languages = listOf("Hindi", "English"),
            totalSeasons = seasons.size,
            totalEpisodes = sortedEps.size,
            episodes = sortedEps,
            availableSeasons = seasons,
            relatedItems = emptyList(),
            seriesUrl = postUrl
        )
    }

    suspend fun resolveEpisodeStreams(epUrl: String): List<AnimeStream> = withContext(Dispatchers.IO) {
        val uri = safeParseUri(epUrl) ?: return@withContext emptyList()
        val ott = uri.getQueryParameter("ott").orEmpty().ifBlank { "nf" }
        val id = uri.getQueryParameter("id").orEmpty().trim()
        if (id.isBlank()) return@withContext emptyList()

        val apiBase = resolveApiBase()
        val playerJson = fetchApiJson("$apiBase/player.php?id=${URLEncoder.encode(id, "UTF-8")}", ott)
            ?: return@withContext emptyList()
        val videoLink = playerJson.optString("video_link", "").trim().replace("\\/", "/")
        if (!isSafeHttpUrl(videoLink)) return@withContext emptyList()

        val referer = playerJson.optString("referer", "").trim().replace("\\/", "/").ifBlank { "https://net89.cc" }
        val streamHeaders = buildMap {
            put("User-Agent", NETMIRROR_UA)
            if (referer.isNotBlank()) put("Referer", referer)
        }

        val m3u8Body = withTimeoutOrNull(2500L) {
            fetchTextWithHeaders(videoLink, streamHeaders)
        }.orEmpty()
        // Detect NetMirror rate-limit warning ("Too Many Requests in Short Period of Time")
        val lowM3u8 = m3u8Body.lowercase(Locale.US)
        if (lowM3u8.contains("too many") || lowM3u8.contains("abuse") || lowM3u8.contains("rate limit") ||
            lowM3u8.contains("netmirror.app")
        ) {
            return@withContext emptyList()
        }
        if (m3u8Body.contains("#EXTINF:", ignoreCase = true)) {
            val totalSec = Regex("""#EXTINF:([0-9.]+)""")
                .findAll(m3u8Body)
                .sumOf { it.groupValues[1].toDoubleOrNull() ?: 0.0 }
            if (totalSec in 590.0..610.0) {
                return@withContext emptyList()
            }
        }
        val parsedLangs = parseHlsAudioLanguages(m3u8Body).ifEmpty { listOf("Hindi", "English") }

        val ottLabel = when (ott) {
            "nf" -> "Netflix"
            "pv" -> "PrimeVideo"
            "hs" -> "Hotstar"
            else -> "HLS"
        }

        listOf(
            AnimeStream(
                label = "NetMirror ($ottLabel)",
                langs = parsedLangs,
                url = videoLink,
                type = AnimeStreamType.VIDEO,
                kind = AnimeStreamKind.HLS,
                refererUrl = referer,
                embedPageUrl = videoLink,
                userAgent = NETMIRROR_UA,
                sourceName = SOURCE_NAME,
                qualityLabel = "1080P",
                headers = streamHeaders
            )
        )
    }

    /**
     * Resolves matching NetMirror streams by title + optional season/episode across Netflix, PrimeVideo & Hotstar.
     */
    suspend fun resolveByTitle(
        queryTitle: String,
        seasonNumber: Int,
        targetEpNum: Int,
        isMovieHint: Boolean
    ): List<AnimeStream> = coroutineScope {
        val cleanQ = com.movime.hub.model.cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.substringBefore("(").substringBefore("[").trim() }
        if (cleanQ.isBlank()) return@coroutineScope emptyList()

        val apiBase = withContext(Dispatchers.IO) { resolveApiBase() }
        val encQ = URLEncoder.encode(cleanQ, "UTF-8")

        OTT_SERVICES.map { (ottCode, _) ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(8500L) {
                    val searchJson = fetchApiJson("$apiBase/search.php?s=$encQ", ottCode) ?: return@withTimeoutOrNull emptyList()
                    val arr = searchJson.optJSONArray("searchResult") ?: return@withTimeoutOrNull emptyList()
                    var bestId = ""
                    var bestScore = -1
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id", "").trim()
                        val t = obj.optString("t", "").trim()
                        if (id.isBlank() || t.isBlank()) continue
                        val s = UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, t)
                        if (s > bestScore) {
                            bestScore = s
                            bestId = id
                        }
                    }
                    if (bestId.isBlank() || bestScore < 65) return@withTimeoutOrNull emptyList()

                    var finalEpId = bestId
                    val postJson = fetchApiJson("$apiBase/post.php?id=${URLEncoder.encode(bestId, "UTF-8")}", ottCode)
                    val seasonsArr = postJson?.optJSONArray("season")
                    if (seasonsArr != null && seasonsArr.length() > 0 && !isMovieHint) {
                        var seasonId = ""
                        for (si in 0 until seasonsArr.length()) {
                            val sObj = seasonsArr.optJSONObject(si) ?: continue
                            val sLabel = sObj.optString("s", "").trim()
                            val sNum = Regex("""\d+""").find(sLabel)?.value?.toIntOrNull() ?: (si + 1)
                            if (sNum == seasonNumber) {
                                seasonId = sObj.optString("id", "").trim()
                                break
                            }
                        }
                        if (seasonId.isBlank()) {
                            seasonId = seasonsArr.optJSONObject(0)?.optString("id", "")?.trim().orEmpty()
                        }
                        if (seasonId.isNotBlank()) {
                            var foundEp = ""
                            var page = 1
                            while (foundEp.isBlank() && page < 6) {
                                val epJson = fetchApiJson(
                                    "$apiBase/episodes.php?id=${URLEncoder.encode(seasonId, "UTF-8")}&page=$page",
                                    ottCode
                                ) ?: break
                                val epArr = epJson.optJSONArray("episodes") ?: break
                                for (ei in 0 until epArr.length()) {
                                    val epObj = epArr.optJSONObject(ei) ?: continue
                                    val epNum = epObj.optString("ep", "").filter { it.isDigit() }.toIntOrNull() ?: (ei + 1)
                                    if (epNum == targetEpNum) {
                                        foundEp = epObj.optString("id", "").trim()
                                        break
                                    }
                                }
                                if (epJson.optInt("nextPageShow", 0) != 1) break
                                page++
                            }
                            if (foundEp.isNotBlank()) finalEpId = foundEp
                        }
                    }
                    resolveEpisodeStreams(encodeEpisodeUrl(ottCode, finalEpId))
                }.orEmpty()
            }
        }.awaitAll().flatten()
    }
}
