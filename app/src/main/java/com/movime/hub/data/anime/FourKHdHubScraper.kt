package com.movime.hub.data.anime

import android.net.Uri
import android.util.Base64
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
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 4KHDHub provider ported from `MovieBox-Tui` (`src/providers/fourkhdhub/`):
 * provides direct 1080p / 4K / 720p Hindi & Multi-Audio streams for Hollywood, Marvel,
 * Bollywood movies and Web-Series with `greenmotors`/`hubdrive`/`hubcloud` unwrapping
 * and seekable `Range: bytes=0-8191` preflight verification.
 */
class FourKHdHubScraper(
    private val baseUrlProvider: () -> String = { DEFAULT_BASE_URL }
) {
    companion object {
        const val SOURCE_NAME = "4KHDHub"
        const val DEFAULT_BASE_URL = "https://4khdhub.lol"
        private const val EP_PREFIX = "4khdhubep://"

        private val YEAR_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")
        private val PIXELDRAIN_REGEX = Regex(
            """https?://pixeldrain\.(?:dev|com)/(?:u|api/file)/([A-Za-z0-9_-]+)""",
            RegexOption.IGNORE_CASE
        )
        private val SE_REGEX_1 = Regex("""\bS0*(\d{1,2})\s*E0*(\d{1,3})\b""", RegexOption.IGNORE_CASE)
        private val SE_REGEX_2 = Regex("""\bSeason\s*0*(\d{1,2})\s*Episode\s*0*(\d{1,3})\b""", RegexOption.IGNORE_CASE)
        private val SE_REGEX_3 = Regex("""\bEpisode\s*0*(\d{1,3})\b""", RegexOption.IGNORE_CASE)
        private val EXPIRED_MARKERS = listOf(
            "failed to extract link",
            "token expired",
            "file not found",
            "404 not found",
            "link has expired",
            "downloadquotaexceeded",
            "generate link again",
            "access denied"
        )

        fun is4kHdHubUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val l = url.lowercase(Locale.US)
            return l.startsWith(EP_PREFIX) || l.contains("4khdhub.")
        }

        fun encodeEpisodeUrl(postUrl: String, season: Int, epNum: Int): String {
            return "${EP_PREFIX}ep?s=$season&e=$epNum&p=${Uri.encode(postUrl)}"
        }
    }

    private val activeBaseUrl: String
        get() = baseUrlProvider().trim().trimEnd('/').takeIf { isSafeHttpUrl(it) } ?: DEFAULT_BASE_URL

    private val pageCache = ConcurrentHashMap<String, Pair<Long, String>>()

    private suspend fun fetchCachedPage(url: String): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        pageCache[url]?.let { (ts, html) ->
            if (now - ts < 60_000L && html.isNotBlank()) return@withContext html
        }
        val (_, html) = AnimeStreamResolver.fetchHtmlIpv4(url, "$activeBaseUrl/")
        if (html.isNotBlank()) {
            pageCache[url] = now to html
        }
        html
    }

    suspend fun searchMoviesAndSeries(query: String): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val cleanQ = query.trim()
        if (cleanQ.isBlank()) return@withContext emptyList()

        val searchUrl = "$activeBaseUrl/?s=${URLEncoder.encode(cleanQ, "UTF-8")}"
        val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(searchUrl, "$activeBaseUrl/")
        if (html.isBlank()) return@withContext emptyList()

        val parseBase = finalUrl.takeIf { isSafeHttpUrl(it) } ?: activeBaseUrl
        val doc = runCatching { Jsoup.parse(html, parseBase) }.getOrNull()
            ?: return@withContext emptyList()

        val baseHost = runCatching { Uri.parse(parseBase).host.orEmpty() }.getOrDefault("")
        val results = mutableListOf<AnimeSaltItem>()
        val seen = HashSet<String>()

        doc.select("a.movie-card").forEach { card ->
            val href = card.absUrl("href").trim()
            if (!isSafeHttpUrl(href)) return@forEach
            val cardHost = runCatching { Uri.parse(href).host.orEmpty() }.getOrDefault("")
            if (baseHost.isNotBlank() &&
                !cardHost.equals(baseHost, ignoreCase = true) &&
                !cardHost.contains("4khdhub", ignoreCase = true)
            ) return@forEach
            if (!seen.add(href)) return@forEach

            val title = card.selectFirst(".movie-card-title")?.text()?.trim()
                ?: card.attr("title").trim()
            if (title.length < 2) return@forEach

            val metaText = card.selectFirst(".movie-card-meta")?.text().orEmpty()
            val year = YEAR_REGEX.find(metaText)?.groupValues?.getOrNull(1)
                ?: YEAR_REGEX.find(title)?.groupValues?.getOrNull(1)
                ?: ""
            val isSeries = href.contains("-series-", ignoreCase = true) ||
                metaText.contains("S0", ignoreCase = true) ||
                metaText.contains("Season", ignoreCase = true)
            val poster = card.selectFirst("img[src]")?.let { img ->
                img.absUrl("data-src").ifBlank { img.absUrl("src") }.trim()
            }.orEmpty()

            results.add(
                AnimeSaltItem(
                    id = "4khd_${href.hashCode().toUInt()}",
                    title = title,
                    imageUrl = poster,
                    url = href,
                    type = if (isSeries) "SERIES" else "MOVIE",
                    year = year,
                    availableLanguages = listOf("Hindi", "English")
                )
            )
        }

        results.sortedByDescending {
            UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title)
        }
    }

    suspend fun fetchDetails(postUrl: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val html = fetchCachedPage(postUrl)
        if (html.isBlank()) return@withContext null
        val doc = runCatching { Jsoup.parse(html, postUrl) }.getOrNull() ?: return@withContext null

        val rawTitle = doc.selectFirst("h1")?.text()?.trim()
            ?.ifBlank { doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim() }
            .orEmpty()
        if (rawTitle.isBlank()) return@withContext null

        val title = rawTitle.replace(Regex("""\s*\(\d{4}\)\s*$"""), "").trim()
        val isSeries = postUrl.contains("-series-", ignoreCase = true) ||
            doc.select("#episodes .episode-download-item").isNotEmpty()
        val poster = doc.selectFirst("meta[property=og:image]")?.attr("content")?.trim().orEmpty()
        val synopsis = doc.selectFirst(".content-section p.mt-4")?.text()?.trim()
            ?.ifBlank { doc.selectFirst("meta[name=description]")?.attr("content")?.trim() }
            .orEmpty()
        val genres = doc.select(".badge-outline a")
            .map { it.text().trim() }
            .filter { it.isNotBlank() && !it.contains("4KHD", true) }
            .distinct()

        var year = YEAR_REGEX.find(rawTitle)?.groupValues?.getOrNull(1).orEmpty()
        var audios = ""
        doc.select(".metadata-item").forEach { item ->
            val label = item.selectFirst(".metadata-label")?.text()?.trim().orEmpty()
            val value = item.selectFirst(".metadata-value")?.text()?.trim().orEmpty()
            if ((label.contains("Release", true) || label.contains("Last Air", true)) && year.isBlank()) {
                year = YEAR_REGEX.find(value)?.groupValues?.getOrNull(1).orEmpty()
            } else if (label.contains("Audio", true)) {
                audios = value
            }
        }
        val langs = detectLanguages(audios).ifEmpty { listOf("Hindi", "English") }

        val episodes = mutableListOf<AnimeSaltEpisode>()
        if (isSeries) {
            val seenEp = HashSet<String>()
            doc.select("#episodes .episode-download-item").forEach { epItem ->
                val filename = epItem.selectFirst(".episode-file-title")?.text()?.trim().orEmpty()
                val (se, ep) = parseSeasonEpisode(filename) ?: return@forEach
                if (seenEp.add("${se}_$ep")) {
                    episodes.add(
                        AnimeSaltEpisode(
                            number = ep.toString(),
                            title = "Episode $ep",
                            url = encodeEpisodeUrl(postUrl, se, ep),
                            imageUrl = poster,
                            seasonNumber = se
                        )
                    )
                }
            }
        }
        if (episodes.isEmpty()) {
            episodes.add(
                AnimeSaltEpisode(
                    number = "1",
                    title = if (isSeries) "Episode 1" else "Full Movie",
                    url = encodeEpisodeUrl(postUrl, if (isSeries) 1 else 0, if (isSeries) 1 else 0),
                    imageUrl = poster,
                    seasonNumber = 1
                )
            )
        }

        val sortedEps = episodes.sortedWith(compareBy({ it.seasonNumber }, { it.number.toIntOrNull() ?: 1 }))
        val seasons = sortedEps.map { it.seasonNumber.coerceAtLeast(1) }.distinct().sorted()

        AnimeSaltDetails(
            id = "4khd_${postUrl.hashCode().toUInt()}",
            title = title,
            imageUrl = poster,
            synopsis = synopsis,
            type = if (isSeries) "SERIES" else "MOVIE",
            year = year,
            duration = "",
            genres = genres,
            languages = langs,
            totalSeasons = seasons.size,
            totalEpisodes = sortedEps.size,
            episodes = sortedEps,
            availableSeasons = seasons,
            relatedItems = emptyList(),
            seriesUrl = postUrl
        )
    }

    suspend fun resolveEpisodeStreams(epUrl: String): List<AnimeStream> = coroutineScope {
        val normalizedEp = if (epUrl.contains("?")) epUrl else epUrl.replace("://", "://ep?")
        val uri = runCatching { Uri.parse(normalizedEp) }.getOrNull() ?: return@coroutineScope emptyList()
        val postUrl = uri.getQueryParameter("p").orEmpty()
        val season = uri.getQueryParameter("s")?.toIntOrNull() ?: 0
        val episode = uri.getQueryParameter("e")?.toIntOrNull() ?: 0
        if (!isSafeHttpUrl(postUrl)) return@coroutineScope emptyList()

        val html = fetchCachedPage(postUrl)
        if (html.isBlank()) return@coroutineScope emptyList()
        val doc = runCatching { Jsoup.parse(html, postUrl) }.getOrNull() ?: return@coroutineScope emptyList()

        val fallbackAudios = doc.select(".metadata-item")
            .firstOrNull { it.selectFirst(".metadata-label")?.text()?.contains("Audio", true) == true }
            ?.selectFirst(".metadata-value")?.text().orEmpty()

        data class ReleaseItem(
            val filename: String,
            val qualityHeight: Int,
            val langs: List<String>,
            val mirrors: List<String>
        )

        val candidates = mutableListOf<ReleaseItem>()
        val isSeries = season > 0 && episode > 0
        val blocks = if (isSeries) doc.select("#episodes .episode-download-item") else doc.select(".download-item")

        for (block in blocks) {
            val filename = if (isSeries) {
                block.selectFirst(".episode-file-title")?.text()?.trim().orEmpty()
            } else {
                block.selectFirst(".file-title")?.text()?.trim().orEmpty()
            }
            if (filename.isBlank()) continue
            val lowerName = filename.lowercase(Locale.US)
            if (lowerName.contains(".zip") || lowerName.contains("complete season") || lowerName.contains("season pack")) {
                continue
            }
            if (isSeries) {
                val parsedSe = parseSeasonEpisode(filename)
                if (parsedSe != (season to episode)) continue
            }

            val mirrors = block.select("a[href]")
                .map { it.absUrl("href").trim() }
                .filter { it.startsWith("https://", true) && !it.contains("logout", true) }
                .distinct()
                .take(12)
            if (mirrors.isEmpty()) continue

            val height = detectQualityHeight(filename)
            val langs = detectLanguages(filename).ifEmpty { detectLanguages(fallbackAudios) }
                .ifEmpty { listOf("Hindi", "English") }

            candidates.add(ReleaseItem(filename, height, langs, mirrors))
        }

        val tierOrder = mapOf(1080 to 4, 720 to 3, 2160 to 2, 480 to 1)
        val sortedCandidates = candidates
            .sortedByDescending { tierOrder[it.qualityHeight] ?: 0 }
            .distinctBy { it.qualityHeight }
            .take(4)
        if (sortedCandidates.isEmpty()) return@coroutineScope emptyList()

        val resolvedAll = sortedCandidates.map { rel ->
            async(Dispatchers.IO) {
                val resolvedMirrors = rel.mirrors.take(6).map { mirrorUrl ->
                    async(Dispatchers.IO) {
                        withTimeoutOrNull(8500L) { resolveMirrorUrl(mirrorUrl) }
                    }
                }.awaitAll().filterNotNull().distinct()

                if (resolvedMirrors.isEmpty()) return@async null

                val bestDirect = preflightWithSeekable(resolvedMirrors) ?: resolvedMirrors.first()
                val qualLabel = if (rel.qualityHeight > 0) "${rel.qualityHeight}p" else "HD"
                val isHls = bestDirect.contains(".m3u8", true) || bestDirect.contains("/hls/", true)
                AnimeStream(
                    label = "4KHDHub $qualLabel",
                    langs = rel.langs,
                    url = bestDirect,
                    type = AnimeStreamType.VIDEO,
                    kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                    refererUrl = "$activeBaseUrl/",
                    embedPageUrl = bestDirect,
                    userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                    sourceName = SOURCE_NAME,
                    qualityLabel = qualLabel,
                    headers = mapOf(
                        "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                        "Accept" to "*/*",
                        "Referer" to "$activeBaseUrl/"
                    )
                )
            }
        }.awaitAll().filterNotNull()

        resolvedAll
    }

    private fun resolveMirrorUrl(url: String): String? {
        val lower = url.lowercase(Locale.US)
        return when {
            lower.contains("greenmotors.") || lower.contains("greenmountmotors.") -> resolveGreenmotors(url)
            lower.contains("hubdrive.") -> resolveHubDrive(url)
            lower.contains("hubcloud.") -> resolveHubCloud(url)
            lower.contains("pixeldrain.") -> resolvePixeldrain(url)
            else -> validatePlaybackUrl(url)
        }
    }

    private fun resolveGreenmotors(url: String): String? {
        val (_, html) = AnimeStreamResolver.fetchHtmlIpv4(url, "$activeBaseUrl/")
        if (html.isBlank()) return null
        val payload = Regex("""s\(\s*['"]o['"]\s*,\s*['"]([A-Za-z0-9+/=_-]{20,})['"]""").find(html)
            ?.groupValues?.getOrNull(1) ?: return null
        val s1 = decodeB64(payload)
        val s2 = decodeB64(s1).ifBlank { s1 }
        val rot = applyRot13(s2)
        val jsonStr = decodeB64(rot)
        if (!jsonStr.trimStart().startsWith("{")) return null
        val targetRaw = runCatching { JSONObject(jsonStr).optString("o", "") }.getOrDefault("")
        val target = decodeB64(targetRaw).ifBlank { targetRaw }.trim()
        if (!isSafeHttpUrl(target)) return null
        val l = target.lowercase(Locale.US)
        return when {
            l.contains("hubcloud.") -> resolveHubCloud(target)
            l.contains("hubdrive.") -> resolveHubDrive(target)
            else -> validatePlaybackUrl(target)
        }
    }

    private fun resolveHubDrive(url: String): String? {
        val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, "$activeBaseUrl/")
        if (html.isBlank()) return null
        val doc = runCatching { Jsoup.parse(html, finalUrl.ifBlank { url }) }.getOrNull() ?: return null
        val hcUrl = doc.select("a[href]").map { it.absUrl("href").trim() }
            .firstOrNull { it.contains("hubcloud.", true) } ?: return null
        return resolveHubCloud(hcUrl)
    }

    private fun resolveHubCloud(driveUrl: String): String? {
        val (finalDrive, html1) = AnimeStreamResolver.fetchHtmlIpv4(driveUrl, "$activeBaseUrl/")
        if (html1.isBlank()) return null
        val doc1 = runCatching { Jsoup.parse(html1, finalDrive.ifBlank { driveUrl }) }.getOrNull() ?: return null

        val resolverUrl = doc1.select(
            "a#download, a.btn-primary, a.btn-success, a.btn[href*='/download/'], a[href*='/download/'], a[href*='gamerxyt.com'], a[href*='hubcloud.php']"
        ).map { it.absUrl("href").trim() }
            .firstOrNull { it.startsWith("https://", true) } ?: return null

        val (finalRes, html2) = AnimeStreamResolver.fetchHtmlIpv4(resolverUrl, finalDrive.ifBlank { driveUrl })
        if (html2.isBlank()) return null

        PIXELDRAIN_REGEX.find(html2)?.let { m ->
            val id = m.groupValues[1]
            val host = runCatching { Uri.parse(m.value).host.orEmpty() }.getOrDefault("pixeldrain.com")
            if (id.isNotBlank()) return "https://$host/api/file/$id?download"
        }

        val doc2 = runCatching { Jsoup.parse(html2, finalRes.ifBlank { resolverUrl }) }.getOrNull() ?: return null
        val candidates = mutableListOf<String>()
        for (a in doc2.select("a[href]")) {
            val href = a.absUrl("href").trim()
            if (href.contains(".pages.dev/", true) && href.contains("u=", true)) {
                val uParam = runCatching { Uri.parse(href).getQueryParameter("u").orEmpty() }.getOrDefault("")
                val decoded = decodeB64(uParam)
                validatePlaybackUrl(decoded)?.let { candidates.add(it) }
            } else {
                validatePlaybackUrl(href)?.let { candidates.add(it) }
            }
        }
        return candidates.minByOrNull { scoreUrl(it) }
    }

    private fun resolvePixeldrain(url: String): String? {
        val m = PIXELDRAIN_REGEX.find(url) ?: return null
        val id = m.groupValues[1]
        val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("pixeldrain.com")
            .ifBlank { "pixeldrain.com" }
        return if (id.isNotBlank()) "https://$host/api/file/$id?download" else null
    }

    private fun validatePlaybackUrl(url: String): String? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", true)) return null
        val lower = trimmed.lowercase(Locale.US)
        if (lower.contains(".zip") || lower.contains("login.php") || lower.contains("logout") ||
            lower.contains("greenmotors.") || lower.contains("greenmountmotors.") ||
            lower.contains("hubcloud.fans/") || lower.contains("t.me/") || lower.contains("/drive/admin")
        ) return null
        val looksLikeStream = lower.contains("r2.cloudflarestorage.com") ||
            lower.contains("r2.dev/") ||
            lower.contains("googleusercontent.com") ||
            lower.contains("googlevideo.com") ||
            lower.contains("storage.googleapis.com") ||
            lower.contains("pixeldrain") ||
            lower.contains("workers.dev/") ||
            lower.contains("hubcloud.cx/re/") ||
            lower.contains("hubcloud.fans/re/") ||
            lower.contains(".mkv") ||
            lower.contains(".mp4") ||
            lower.contains(".m3u8") ||
            lower.contains("gpdl.")
        return if (looksLikeStream) trimmed else null
    }

    private fun scoreUrl(url: String): Int {
        val l = url.lowercase(Locale.US)
        return when {
            l.contains("pixel.hubcloud.") || l.contains("googleusercontent.com") ||
                l.contains("googlevideo.com") || l.contains("cloudflarestorage.com") ||
                l.contains("r2.cloudflarestorage.com") || l.contains("r2.dev/") ||
                l.contains("fsl") || l.contains("10gbps") -> 0
            l.contains("storage.googleapis.com") || l.contains("hubcloud.cx/re/") || l.contains("hubcloud.fans/re/") -> 1
            l.contains("pixeldrain") -> 2
            l.contains("testzip.php") || l.contains("vcloud.php") || l.contains("drive.php") || l.contains("gpdl.") -> 3
            else -> 4
        }
    }

    private fun preflightWithSeekable(candidates: List<String>): String? {
        val ordered = candidates.distinct().sortedBy { scoreUrl(it) }.take(6)
        var bestFallback: Pair<Int, String>? = null
        for (cand in ordered) {
            try {
                val req = Request.Builder()
                    .url(cand)
                    .get()
                    .header("Range", "bytes=0-8191")
                    .header("Referer", activeBaseUrl)
                    .header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
                    .build()
                AnimeStreamResolver.ipv4ProbeHttpClient.newCall(req).execute().use { resp ->
                    val code = resp.code
                    val ct = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                    if (code !in 200..299) return@use
                    if (ct.contains("text/html") || ct.contains("application/zip") || ct.contains("text/plain")) {
                        val body = resp.body?.string().orEmpty().lowercase(Locale.US)
                        if (EXPIRED_MARKERS.any { body.contains(it) }) return@use
                        return@use
                    }
                    val sc = scoreUrl(cand)
                    if (code == 206 && sc == 0) return cand
                    if (bestFallback == null || sc < bestFallback!!.first) {
                        bestFallback = sc to cand
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return bestFallback?.second
    }

    private fun parseSeasonEpisode(filename: String): Pair<Int, Int>? {
        SE_REGEX_1.find(filename)?.let {
            val s = it.groupValues[1].toIntOrNull() ?: 1
            val e = it.groupValues[2].toIntOrNull() ?: 1
            return s to e
        }
        SE_REGEX_2.find(filename)?.let {
            val s = it.groupValues[1].toIntOrNull() ?: 1
            val e = it.groupValues[2].toIntOrNull() ?: 1
            return s to e
        }
        SE_REGEX_3.find(filename)?.let {
            val e = it.groupValues[1].toIntOrNull() ?: 1
            return 1 to e
        }
        return null
    }

    private fun detectQualityHeight(text: String): Int {
        val l = text.lowercase(Locale.US)
        return when {
            l.contains("2160p") || l.contains("4k") || l.contains("uhd") -> 2160
            l.contains("1440p") -> 1440
            l.contains("1080p") || l.contains("1920x1080") || l.contains("fhd") -> 1080
            l.contains("720p") || l.contains("1280x720") -> 720
            l.contains("480p") -> 480
            l.contains("360p") -> 360
            else -> 0
        }
    }

    private fun detectLanguages(text: String): List<String> {
        val l = text.lowercase(Locale.US)
        val found = mutableListOf<String>()
        if (Regex("""\b(hindi|hin)\b""").containsMatchIn(l)) found.add("Hindi")
        if (Regex("""\b(english|eng)\b""").containsMatchIn(l)) found.add("English")
        if (Regex("""\b(tamil|tam)\b""").containsMatchIn(l)) found.add("Tamil")
        if (Regex("""\b(telugu|tel)\b""").containsMatchIn(l)) found.add("Telugu")
        if (Regex("""\b(kannada|kan)\b""").containsMatchIn(l)) found.add("Kannada")
        if (Regex("""\b(malayalam|mal)\b""").containsMatchIn(l)) found.add("Malayalam")
        if (Regex("""\b(bengali|bangla|ben)\b""").containsMatchIn(l)) found.add("Bengali")
        return found.distinct()
    }

    private fun decodeB64(raw: String): String {
        if (raw.isBlank()) return ""
        var clean = raw.trim().replace('-', '+').replace('_', '/')
        val pad = (4 - (clean.length % 4)) % 4
        if (pad > 0) clean += "=".repeat(pad)
        return runCatching { String(Base64.decode(clean, Base64.DEFAULT), Charsets.UTF_8) }.getOrDefault("")
    }

    private fun applyRot13(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                in 'A'..'Z' -> append(('A'.code + ((ch.code - 'A'.code + 13) % 26)).toChar())
                in 'a'..'z' -> append(('a'.code + ((ch.code - 'a'.code + 13) % 26)).toChar())
                else -> append(ch)
            }
        }
    }
}
