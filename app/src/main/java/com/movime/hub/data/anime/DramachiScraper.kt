package com.movime.hub.data.anime

import android.net.Uri
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamQualityVariant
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
import java.util.concurrent.ConcurrentHashMap

/**
 * Dramachi provider ported from `MovieBox-Tui` (`src/providers/dramachi/`):
 * provides direct CDN MP4/MKV streams (720p / 1080p, Hindi Dubbed & English Subbed)
 * for Asian/Korean dramas, Web-Series, and Movies via `https://api.nodeobjects.com/`.
 */
class DramachiScraper(
    private val baseUrlProvider: () -> String = { DEFAULT_BASE_URL }
) {
    companion object {
        const val SOURCE_NAME = "Dramachi"
        const val DEFAULT_BASE_URL = "https://api.nodeobjects.com/"
        const val IMAGE_CDN_BASE = "https://static.nodeobjects.com/thumbnail/"
        private const val TITLE_PREFIX = "dramachi://"
        private const val EP_PREFIX = "dramachiep://"

        fun isDramachiUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val l = url.lowercase(Locale.US)
            return l.startsWith(TITLE_PREFIX) || l.startsWith(EP_PREFIX) || l.contains("nodeobjects.com")
        }

        fun buildTitleUrl(titleId: String): String = "$TITLE_PREFIX${Uri.encode(titleId)}"

        fun encodeEpisodeUrl(titleId: String, seasonNum: Int, epNum: Int): String {
            return "${EP_PREFIX}ep?id=${Uri.encode(titleId)}&s=$seasonNum&e=$epNum"
        }

        fun extractTitleId(url: String): String {
            if (url.startsWith(TITLE_PREFIX, ignoreCase = true)) {
                return Uri.decode(url.substring(TITLE_PREFIX.length)).trim()
            }
            if (url.startsWith(EP_PREFIX, ignoreCase = true)) {
                return runCatching { Uri.parse(url).getQueryParameter("id").orEmpty() }.getOrDefault("").trim()
            }
            return url.trim()
        }
    }

    private val activeBaseUrl: String
        get() {
            val raw = baseUrlProvider().trim().takeIf { isSafeHttpUrl(it) } ?: DEFAULT_BASE_URL
            return if (raw.endsWith("/")) raw else "$raw/"
        }

    private val titleCache = ConcurrentHashMap<String, Pair<Long, JSONObject>>()

    private fun fetchJson(url: String): JSONObject? {
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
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

    private fun fetchTitleDetailsJson(titleId: String): JSONObject? {
        val now = System.currentTimeMillis()
        titleCache[titleId]?.let { (ts, cached) ->
            if (now - ts < 60_000L) return cached
        }
        val encId = URLEncoder.encode(titleId, "UTF-8")
        val json = fetchJson("${activeBaseUrl}?interface=title_v2&id=$encId") ?: return null
        titleCache[titleId] = now to json
        return json
    }

    private fun absolutizeThumb(thumb: String?): String {
        val t = thumb?.trim().orEmpty()
        if (t.isBlank()) return ""
        return if (t.startsWith("http://", true) || t.startsWith("https://", true)) {
            t
        } else {
            "$IMAGE_CDN_BASE${t.trimStart('/')}"
        }
    }

    private fun extractLeadingSeasonNumber(name: String): Int? {
        val low = name.trim().lowercase(Locale.US)
        if (!low.startsWith("season")) return null
        val after = low.removePrefix("season").trim()
        val digits = after.takeWhile { it.isDigit() }
        return digits.toIntOrNull()?.coerceAtLeast(1)
    }

    private fun parseEpisodeNumber(fTitle: String): Int? {
        val cleaned = cleanEpisodeTitle(fTitle)
        val upper = cleaned.uppercase(Locale.US)
        for (prefix in listOf("EPISODE", "EP.", "EP", "E")) {
            var searchFrom = 0
            while (searchFrom < upper.length) {
                val pos = upper.indexOf(prefix, searchFrom)
                if (pos < 0) break
                val prev = if (pos > 0) upper[pos - 1] else null
                val validBoundary = prev == null || !prev.isLetter() || (prefix == "E" && prev.isDigit())
                val after = upper.substring(pos + prefix.length).trimStart(' ', '-', '.', '_')
                val digits = after.takeWhile { it.isDigit() }
                if (validBoundary && digits.isNotEmpty()) {
                    digits.toIntOrNull()?.let { return it }
                }
                searchFrom = pos + prefix.length
            }
        }
        cleaned.split(Regex("""\s+""")).lastOrNull()?.toIntOrNull()?.let { return it }
        return null
    }

    private fun cleanEpisodeTitle(fTitle: String): String {
        var title = fTitle.trim()
        for (suffix in listOf(" 720p", " 1080p", " 540p", " 480p", " 360p", " DUB", " hi DUB", " ENG Subbed Full")) {
            if (title.endsWith(suffix, ignoreCase = false)) {
                title = title.removeSuffix(suffix)
            }
        }
        return title.trim()
    }

    private fun detectQualityLabel(filename: String): String {
        val l = filename.lowercase(Locale.US)
        return when {
            l.contains("2160") || l.contains("4k") -> "4K"
            l.contains("1080") -> "1080P"
            l.contains("720") -> "720P"
            l.contains("480") -> "480P"
            l.contains("360") -> "360P"
            else -> "720P"
        }
    }

    private fun qualityRank(label: String): Int {
        val l = label.lowercase(Locale.US)
        return when {
            l.contains("4k") || l.contains("2160") -> 2160
            l.contains("1080") -> 1080
            l.contains("720") -> 720
            l.contains("480") -> 480
            l.contains("360") -> 360
            else -> 720
        }
    }

    private fun detectLanguageLabel(versionName: String, filename: String): String {
        val combined = "$versionName $filename".lowercase(Locale.US)
        return when {
            combined.contains("hindi") || combined.contains("hi dub") -> "Hindi"
            combined.contains("bengali") || combined.contains("bangla") -> "Bengali"
            combined.contains("tamil") -> "Tamil"
            combined.contains("telugu") -> "Telugu"
            combined.contains("english") || combined.contains("eng") -> "English"
            combined.contains("orig") -> "Original"
            versionName.isNotBlank() -> versionName.trim()
            else -> "Original"
        }
    }

    suspend fun searchMoviesAndSeries(query: String): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val cleanQ = query.trim()
        if (cleanQ.isBlank()) return@withContext emptyList()
        val encQ = URLEncoder.encode(cleanQ, "UTF-8")
        val json = fetchJson("${activeBaseUrl}?interface=search&q=$encQ&filter=all&page=1")
            ?: return@withContext emptyList()
        val arr = json.optJSONArray("data") ?: return@withContext emptyList()

        val results = mutableListOf<AnimeSaltItem>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id", "").trim()
            val title = item.optString("title", "").trim()
            if (id.isBlank() || title.isBlank()) continue
            val content = item.optString("content", "").trim().lowercase(Locale.US)
            val isMovie = content == "movies" || content == "movie"
            val year = item.optString("year", "").trim()
            val poster = absolutizeThumb(item.optString("thumb", ""))
            results.add(
                AnimeSaltItem(
                    id = "dramachi_${id.hashCode().toUInt()}",
                    title = title,
                    imageUrl = poster,
                    url = buildTitleUrl(id),
                    type = if (isMovie) "MOVIE" else "SERIES",
                    year = year,
                    availableLanguages = listOf("Multi")
                )
            )
        }
        results.sortedByDescending { UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) }
    }

    suspend fun fetchDetails(postUrl: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val rawId = extractTitleId(postUrl).substringBefore("::").trim()
        if (rawId.isBlank()) return@withContext null

        val data = fetchTitleDetailsJson(rawId) ?: return@withContext null
        val album = data.optJSONArray("album")?.optJSONObject(0) ?: return@withContext null
        val title = album.optString("title", "").trim().ifBlank { return@withContext null }
        val content = album.optString("content", "").trim().lowercase(Locale.US)
        val isMovie = content == "movies" || content == "movie"
        val poster = absolutizeThumb(album.optString("thumb", ""))
        val year = album.optString("year", "").trim()
        val synopsis = album.optString("storyline", "").trim()
        val genres = album.optString("genres", "")
            .split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val seasonsObj = data.optJSONObject("seasons")
        val episodes = mutableListOf<AnimeSaltEpisode>()
        val langs = LinkedHashSet<String>()

        if (seasonsObj != null) {
            val keys = seasonsObj.keys().asSequence().toList()
                .sortedBy { extractLeadingSeasonNumber(it) ?: Int.MAX_VALUE }

            for (sKey in keys) {
                val sNum = extractLeadingSeasonNumber(sKey) ?: 1
                val versions = seasonsObj.optJSONObject(sKey)?.optJSONArray("versions") ?: continue
                var firstRip = ""
                for (vi in 0 until versions.length()) {
                    val vObj = versions.optJSONObject(vi) ?: continue
                    val vName = vObj.optString("version_name", "").trim()
                    val rip = vObj.optString("rip", "").trim()
                    if (firstRip.isBlank() && rip.isNotBlank()) firstRip = rip
                    if (vName.isNotBlank()) langs.add(detectLanguageLabel(vName, ""))
                }
                if (!isMovie && firstRip.isNotBlank()) {
                    val encId = URLEncoder.encode(rawId, "UTF-8")
                    val encRip = URLEncoder.encode(firstRip, "UTF-8")
                    val epJson = fetchJson("${activeBaseUrl}?interface=eplist&season=$encRip&id=$encId")
                    val epArr = epJson?.optJSONArray("episode_list")
                    if (epArr != null) {
                        val seenEp = HashSet<Int>()
                        for (ei in 0 until epArr.length()) {
                            val epObj = epArr.optJSONObject(ei) ?: continue
                            val fTitle = epObj.optString("f_title", "").trim()
                            val epNum = parseEpisodeNumber(fTitle) ?: (ei + 1)
                            if (seenEp.add(epNum)) {
                                episodes.add(
                                    AnimeSaltEpisode(
                                        number = epNum.toString(),
                                        title = cleanEpisodeTitle(fTitle).ifBlank { "Episode $epNum" },
                                        url = encodeEpisodeUrl(rawId, sNum, epNum),
                                        imageUrl = poster,
                                        seasonNumber = sNum
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        if (episodes.isEmpty()) {
            episodes.add(
                AnimeSaltEpisode(
                    number = "1",
                    title = if (isMovie) "Full Movie" else "Episode 1",
                    url = encodeEpisodeUrl(rawId, if (isMovie) 0 else 1, if (isMovie) 0 else 1),
                    imageUrl = poster,
                    seasonNumber = 1
                )
            )
        }

        val sortedEps = episodes.sortedWith(compareBy({ it.seasonNumber }, { it.number.toIntOrNull() ?: 1 }))
        val seasons = sortedEps.map { it.seasonNumber.coerceAtLeast(1) }.distinct().sorted()

        AnimeSaltDetails(
            id = "dramachi_${rawId.hashCode().toUInt()}",
            title = title,
            imageUrl = poster,
            synopsis = synopsis,
            type = if (isMovie) "MOVIE" else "SERIES",
            year = year,
            duration = "",
            genres = genres,
            languages = langs.toList().ifEmpty { listOf("Multi") },
            totalSeasons = seasons.size,
            totalEpisodes = sortedEps.size,
            episodes = sortedEps,
            availableSeasons = seasons,
            relatedItems = emptyList(),
            seriesUrl = buildTitleUrl(rawId)
        )
    }

    suspend fun resolveEpisodeStreams(epUrl: String): List<AnimeStream> = coroutineScope {
        val normalizedEp = if (epUrl.contains("?")) epUrl else epUrl.replace("://", "://ep?")
        val uri = runCatching { Uri.parse(normalizedEp) }.getOrNull() ?: return@coroutineScope emptyList()
        val titleId = uri.getQueryParameter("id").orEmpty().trim()
        val season = uri.getQueryParameter("s")?.toIntOrNull() ?: 0
        val episode = uri.getQueryParameter("e")?.toIntOrNull() ?: 0
        if (titleId.isBlank()) return@coroutineScope emptyList()

        val data = withContext(Dispatchers.IO) { fetchTitleDetailsJson(titleId) } ?: return@coroutineScope emptyList()
        val seasonsObj = data.optJSONObject("seasons") ?: return@coroutineScope emptyList()

        // Find matching season key (or all keys for movies)
        val keys = seasonsObj.keys().asSequence().toList()
        val matchingKeys = if (season > 0) {
            keys.filter { (extractLeadingSeasonNumber(it) ?: 1) == season }.ifEmpty { keys.take(1) }
        } else {
            keys.take(1)
        }

        data class EpTarget(val fid: String, val disk: String, val filename: String, val langLabel: String)
        val targets = mutableListOf<EpTarget>()

        for (sKey in matchingKeys) {
            val versions = seasonsObj.optJSONObject(sKey)?.optJSONArray("versions") ?: continue
            val versionList = (0 until versions.length()).mapNotNull { versions.optJSONObject(it) }
            val epLists = versionList.take(4).map { vObj ->
                async(Dispatchers.IO) {
                    val rip = vObj.optString("rip", "").trim()
                    val vName = vObj.optString("version_name", "").trim()
                    if (rip.isBlank()) return@async emptyList<EpTarget>()
                    val encId = URLEncoder.encode(titleId, "UTF-8")
                    val encRip = URLEncoder.encode(rip, "UTF-8")
                    val epJson = fetchJson("${activeBaseUrl}?interface=eplist&season=$encRip&id=$encId")
                        ?: return@async emptyList<EpTarget>()
                    val epArr = epJson.optJSONArray("episode_list") ?: return@async emptyList<EpTarget>()
                    val matched = mutableListOf<EpTarget>()
                    for (ei in 0 until epArr.length()) {
                        val epObj = epArr.optJSONObject(ei) ?: continue
                        val fid = epObj.optString("fid", "").trim()
                        val disk = epObj.optString("disk", "").trim()
                        val fTitle = epObj.optString("f_title", "").trim()
                        if (fid.isBlank()) continue
                        val epNum = parseEpisodeNumber(fTitle) ?: (ei + 1)
                        if (episode <= 0 || epNum == episode) {
                            matched.add(EpTarget(fid, disk, fTitle, detectLanguageLabel(vName, fTitle)))
                        }
                    }
                    matched
                }
            }.awaitAll().flatten()
            targets.addAll(epLists)
        }

        if (targets.isEmpty()) return@coroutineScope emptyList()

        val variants = targets.take(8).map { tgt ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(7500L) {
                    val encFid = URLEncoder.encode(tgt.fid, "UTF-8")
                    val encDisk = URLEncoder.encode(tgt.disk, "UTF-8")
                    val fJson = fetchJson("${activeBaseUrl}?interface=getFile&fid=$encFid&findex=$encDisk")
                        ?: return@withTimeoutOrNull null
                    val host = fJson.optJSONObject("host_info")?.optString("host", "")?.trim()?.trimEnd('/')
                        .orEmpty()
                    val fInfo = fJson.optJSONArray("file_info")?.optJSONObject(0) ?: return@withTimeoutOrNull null
                    val relUrl = fInfo.optString("url", "").trim().trimStart('/')
                    if (host.isBlank() || relUrl.isBlank()) return@withTimeoutOrNull null
                    val streamUrl = "https://$host/cdn/$relUrl"
                    if (!isSafeHttpUrl(streamUrl)) return@withTimeoutOrNull null
                    val fname = fInfo.optString("filename", "").ifBlank { tgt.filename }
                    val qLabel = detectQualityLabel(fname)
                    val lang = detectLanguageLabel(tgt.langLabel, fname)
                    AnimeStreamQualityVariant(
                        label = qLabel,
                        url = streamUrl,
                        headers = mapOf("User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT),
                        language = lang,
                        isHls = streamUrl.contains(".m3u8", ignoreCase = true)
                    )
                }
            }
        }.awaitAll().filterNotNull()
            .sortedByDescending { qualityRank(it.label) }
            .distinctBy { "${it.label}|${it.language}|${it.url}" }

        if (variants.isEmpty()) return@coroutineScope emptyList()

        val primary = variants.first()
        val allLangs = variants.map { it.language }.filter { it.isNotBlank() }.distinct()
        listOf(
            AnimeStream(
                label = SOURCE_NAME,
                langs = allLangs,
                url = primary.url,
                type = AnimeStreamType.VIDEO,
                kind = if (primary.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                refererUrl = activeBaseUrl,
                embedPageUrl = primary.url,
                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                sourceName = SOURCE_NAME,
                qualityLabel = primary.label,
                headers = primary.headers,
                qualityVariants = variants
            )
        )
    }
}
