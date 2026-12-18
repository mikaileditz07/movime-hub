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
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * SkymoviesHD scraper (`https://new6.skymovieshd.clinic/`):
 * provides 1080p, 720p, and 480p Dual-Audio (Hindi/English/Tamil/Telugu) Movie streams
 * via `howblogs.xyz` -> `HubCloud` / `HubDrive` / `Pixeldrain` / `Streamtape (tpead.net)`
 * without any CAPTCHA or human verification gate.
 */
class SkymoviesHdScraper(
    private val baseUrlProvider: () -> String = { DEFAULT_BASE_URL }
) {
    companion object {
        const val SOURCE_NAME = "SkymoviesHD"
        const val DEFAULT_BASE_URL = "https://new6.skymovieshd.clinic"
        private const val EP_PREFIX = "skymoviesep://"

        private val YEAR_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")
        private val PIXELDRAIN_REGEX = Regex(
            """https?://pixeldrain\.(?:dev|com)/(?:u|api/file)/([A-Za-z0-9_-]+)""",
            RegexOption.IGNORE_CASE
        )

        fun isSkymoviesUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val l = url.lowercase(Locale.US)
            return l.startsWith(EP_PREFIX) || l.contains("skymovieshd.")
        }

        fun encodeEpisodeUrl(postUrl: String): String = "$EP_PREFIX${Uri.encode(postUrl)}"

        fun decodePostUrl(epUrl: String): String {
            return if (epUrl.startsWith(EP_PREFIX, ignoreCase = true)) {
                Uri.decode(epUrl.substring(EP_PREFIX.length)).trim()
            } else {
                epUrl.trim()
            }
        }
    }

    private val activeBaseUrl: String
        get() = baseUrlProvider().trim().trimEnd('/').takeIf { isSafeHttpUrl(it) } ?: DEFAULT_BASE_URL

    private val pageCache = ConcurrentHashMap<String, Pair<Long, String>>()

    private fun fetchCachedPage(url: String, referer: String = "$activeBaseUrl/"): String {
        val now = System.currentTimeMillis()
        pageCache[url]?.let { (ts, html) ->
            if (now - ts < 60_000L && html.isNotBlank()) return html
        }
        val (_, html) = AnimeStreamResolver.fetchHtmlIpv4(url, referer)
        if (html.isNotBlank()) {
            pageCache[url] = now to html
        }
        return html
    }

    private fun detectQualityLabel(text: String): String {
        val l = text.lowercase(Locale.US)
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

    private fun detectLanguages(text: String): List<String> {
        val l = text.lowercase(Locale.US)
        val out = LinkedHashSet<String>()
        if (l.contains("hindi") || l.contains("hin")) out.add("Hindi")
        if (l.contains("english") || l.contains("eng")) out.add("English")
        if (l.contains("tamil") || l.contains("tam")) out.add("Tamil")
        if (l.contains("telugu") || l.contains("tel")) out.add("Telugu")
        if (l.contains("bengali") || l.contains("bangla")) out.add("Bengali")
        if (l.contains("malayalam")) out.add("Malayalam")
        if (l.contains("kannada")) out.add("Kannada")
        return out.toList().ifEmpty { listOf("Hindi", "English") }
    }

    private fun cleanMovieDisplayTitle(raw: String): String {
        return raw
            .replace(Regex("""\(\d{4}\).*$"""), "")
            .replace(Regex("""\b(1080p|720p|480p|360p|HEVC|HDRip|WEB-DL|BluRay|Dual Audio|x264|x265|ESubs|ORG\.?)\b.*""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { raw.trim() }
    }

    suspend fun searchMoviesAndSeries(query: String): List<AnimeSaltItem> = coroutineScope {
        val sanitized = query
            .replace(":", " ")
            .replace(Regex("""[^\w\s-]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (sanitized.isBlank()) return@coroutineScope emptyList()

        val queriesToTry = buildList {
            add(sanitized)
            val words = sanitized.split(" ").filter { it.length >= 2 }
            if (words.size >= 3) {
                add(words.takeLast(2).joinToString(" "))
                add(words.take(2).joinToString(" "))
            }
        }.distinct()

        val rawLinks = mutableListOf<Pair<String, String>>()
        val seenHrefs = HashSet<String>()

        for (q in queriesToTry) {
            val searchUrl = "$activeBaseUrl/search.php?search=${URLEncoder.encode(q, "UTF-8")}&cat=All"
            val html = withContext(Dispatchers.IO) { fetchCachedPage(searchUrl) }
            if (html.isBlank()) continue
            val doc = runCatching { Jsoup.parse(html, activeBaseUrl) }.getOrNull() ?: continue
            doc.select("div.L a[href*='/movie/']").forEach { a ->
                val href = a.absUrl("href").trim()
                val text = a.text().trim()
                if (isSafeHttpUrl(href) && text.length >= 3 && seenHrefs.add(href)) {
                    rawLinks.add(href to text)
                }
            }
            if (rawLinks.isNotEmpty()) break
        }

        if (rawLinks.isEmpty()) return@coroutineScope emptyList()

        // Group multiple quality variants (1080p, 720p, 480p) of the same title, prioritizing 1080p/720p
        val sortedByQuality = rawLinks.sortedByDescending { qualityRank(it.second) }
        val dedupedByCleanTitle = LinkedHashMap<String, Pair<String, String>>()
        for ((href, text) in sortedByQuality) {
            val clean = cleanMovieDisplayTitle(text).lowercase(Locale.US)
            dedupedByCleanTitle.putIfAbsent(clean, href to text)
        }

        // Fetch posters from top 4 movie pages in parallel (takes ~400ms)
        val topEntries = dedupedByCleanTitle.values.take(6)
        val posters = topEntries.take(4).map { (href, _) ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(3500L) {
                    val h = fetchCachedPage(href)
                    val d = runCatching { Jsoup.parse(h, href) }.getOrNull()
                    val img = d?.selectFirst("center img[src*='blogger'], center img[src*='googleusercontent'], div.movimage img, img[src*='poster']")
                        ?.absUrl("src")?.trim().orEmpty()
                    href to img
                }
            }
        }.awaitAll().filterNotNull().toMap()

        topEntries.map { (href, rawTitle) ->
            val year = YEAR_REGEX.find(rawTitle)?.groupValues?.getOrNull(1).orEmpty()
            val cleanTitle = cleanMovieDisplayTitle(rawTitle)
            AnimeSaltItem(
                id = "sky_${href.hashCode().toUInt()}",
                title = cleanTitle,
                imageUrl = posters[href].orEmpty(),
                url = href,
                type = "MOVIE",
                year = year,
                availableLanguages = detectLanguages(rawTitle)
            )
        }.sortedByDescending { UnifiedAnimeMerger.computeTitleMatchScore(sanitized, it.title) }
    }

    suspend fun fetchDetails(postUrl: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val html = fetchCachedPage(postUrl)
        if (html.isBlank()) return@withContext null
        val doc = runCatching { Jsoup.parse(html, postUrl) }.getOrNull() ?: return@withContext null

        val rawHeader = doc.selectFirst("div.Robiul, h1, title")?.text()?.trim()
            ?.removePrefix("Download ")
            ?.trim()
            .orEmpty()
        val cleanTitle = cleanMovieDisplayTitle(rawHeader).ifBlank { return@withContext null }
        val poster = doc.selectFirst("center img[src*='blogger'], center img[src*='googleusercontent'], div.movimage img")
            ?.absUrl("src")?.trim().orEmpty()
        val pageText = doc.body().text()
        val year = YEAR_REGEX.find(rawHeader)?.groupValues?.getOrNull(1).orEmpty()
        val langs = detectLanguages(pageText)

        AnimeSaltDetails(
            id = "sky_${postUrl.hashCode().toUInt()}",
            title = cleanTitle,
            imageUrl = poster,
            synopsis = "",
            type = "MOVIE",
            year = year,
            duration = "",
            genres = listOf("Movie"),
            languages = langs,
            totalSeasons = 1,
            totalEpisodes = 1,
            episodes = listOf(
                AnimeSaltEpisode(
                    number = "1",
                    title = "Full Movie",
                    url = encodeEpisodeUrl(postUrl),
                    imageUrl = poster,
                    seasonNumber = 1
                )
            ),
            availableSeasons = listOf(1),
            relatedItems = emptyList(),
            seriesUrl = postUrl
        )
    }

    suspend fun resolveEpisodeStreams(epUrl: String): List<AnimeStream> = coroutineScope {
        val postUrl = decodePostUrl(epUrl)
        if (!isSafeHttpUrl(postUrl)) return@coroutineScope emptyList()

        val html = withContext(Dispatchers.IO) { fetchCachedPage(postUrl) }
        if (html.isBlank()) return@coroutineScope emptyList()
        val doc = runCatching { Jsoup.parse(html, postUrl) }.getOrNull() ?: return@coroutineScope emptyList()

        val bolly = doc.selectFirst("div.Bolly") ?: doc.body()
        val pageLangs = detectLanguages(doc.text())
        val baseQuality = detectQualityLabel(postUrl + " " + doc.title())

        val directEmbeds = mutableListOf<Pair<String, String>>() // url to qualityLabel
        val howblogsUrls = mutableListOf<Pair<String, String>>() // url to qualityLabel

        bolly.select("a[href]").forEach { a ->
            val href = a.absUrl("href").trim()
            if (!isSafeHttpUrl(href)) return@forEach
            val label = a.text().trim()
            val qLabel = when {
                label.contains("1080", true) -> "1080P"
                label.contains("720", true) -> "720P"
                label.contains("480", true) -> "480P"
                else -> baseQuality
            }
            val lower = href.lowercase(Locale.US)
            when {
                lower.contains("howblogs.xyz") -> {
                    if (howblogsUrls.none { it.first == href }) {
                        howblogsUrls.add(href to qLabel)
                    }
                }
                lower.contains("tpead.net") || lower.contains("streamtape.") -> {
                    directEmbeds.add(href to qLabel)
                }
            }
        }

        // Unwrap howblogs.xyz pages in parallel (pure HTML, zero CAPTCHA)
        val unwrappedLinks = howblogsUrls.take(4).map { (hbUrl, qLabel) ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(6500L) {
                    val hbHtml = fetchCachedPage(hbUrl, postUrl)
                    val hbDoc = runCatching { Jsoup.parse(hbHtml, hbUrl) }.getOrNull() ?: return@withTimeoutOrNull emptyList()
                    hbDoc.select("a[href]").mapNotNull { link ->
                        val u = link.attr("href").trim()
                        if (isSafeHttpUrl(u) && !u.contains("howblogs.xyz", true) && !u.contains("skymovieshd", true)) {
                            u to qLabel
                        } else null
                    }
                }.orEmpty()
            }
        }.awaitAll().flatten()

        val allMirrors = (unwrappedLinks + directEmbeds).distinctBy { it.first }

        // Resolve HubCloud / HubDrive / Pixeldrain to direct MP4/MKV streams in parallel
        val resolvedVariants = allMirrors
            .filter { (u, _) ->
                val l = u.lowercase(Locale.US)
                l.contains("hubcloud.") || l.contains("hubdrive.") || l.contains("pixeldrain.")
            }
            .take(8)
            .map { (mirrorUrl, qLabel) ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(9000L) {
                        resolveDirectMirror(mirrorUrl)?.let { directUrl ->
                            AnimeStreamQualityVariant(
                                label = qLabel,
                                url = directUrl,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Accept" to "*/*"
                                ),
                                language = pageLangs.firstOrNull() ?: "Hindi",
                                isHls = directUrl.contains(".m3u8", true)
                            )
                        }
                    }
                }
            }.awaitAll().filterNotNull()
            .sortedByDescending { qualityRank(it.label) }
            .distinctBy { "${it.label}|${it.url}" }

        if (resolvedVariants.isNotEmpty()) {
            val primary = resolvedVariants.first()
            return@coroutineScope listOf(
                AnimeStream(
                    label = SOURCE_NAME,
                    langs = pageLangs,
                    url = primary.url,
                    type = AnimeStreamType.VIDEO,
                    kind = if (primary.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                    refererUrl = "$activeBaseUrl/",
                    embedPageUrl = primary.url,
                    userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                    sourceName = SOURCE_NAME,
                    qualityLabel = primary.label,
                    headers = primary.headers,
                    qualityVariants = resolvedVariants
                )
            )
        }

        // Fallback: Streamtape / tpead.net / vidaraa / voe.sx embed via LumiSnifferWebPlayer
        val embedCandidate = allMirrors.firstOrNull { (u, _) ->
            val l = u.lowercase(Locale.US)
            l.contains("tpead.net") || l.contains("streamtape.") || l.contains("voe.sx") || l.contains("vidaraa.")
        }
        if (embedCandidate != null) {
            val embedUrl = embedCandidate.first
                .replace("/v/", "/e/")
            return@coroutineScope listOf(
                AnimeStream(
                    label = SOURCE_NAME,
                    langs = pageLangs,
                    url = embedUrl,
                    type = AnimeStreamType.IFRAME,
                    kind = AnimeStreamKind.EMBED,
                    refererUrl = "$activeBaseUrl/",
                    embedPageUrl = embedUrl,
                    userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                    sourceName = SOURCE_NAME,
                    qualityLabel = embedCandidate.second,
                    headers = mapOf(
                        "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                        "Referer" to "$activeBaseUrl/"
                    )
                )
            )
        }

        emptyList()
    }

    private fun resolveDirectMirror(url: String): String? {
        val l = url.lowercase(Locale.US)
        return when {
            l.contains("pixeldrain.") -> {
                val m = PIXELDRAIN_REGEX.find(url) ?: return null
                val id = m.groupValues[1]
                val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("pixeldrain.com").ifBlank { "pixeldrain.com" }
                if (id.isNotBlank()) "https://$host/api/file/$id?download" else null
            }
            l.contains("hubdrive.") -> {
                val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, "$activeBaseUrl/")
                val doc = runCatching { Jsoup.parse(html, finalUrl.ifBlank { url }) }.getOrNull() ?: return null
                val hc = doc.select("a[href]").map { it.absUrl("href").trim() }
                    .firstOrNull { it.contains("hubcloud.", true) } ?: return null
                resolveHubCloud(hc)
            }
            l.contains("hubcloud.") -> resolveHubCloud(url)
            else -> null
        }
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
        for (a in doc2.select("a[href]")) {
            val href = a.absUrl("href").trim()
            val lower = href.lowercase(Locale.US)
            if (lower.contains("r2.dev/") || lower.contains("r2.cloudflarestorage.com") ||
                lower.contains("googleusercontent.com") || lower.contains(".mp4") || lower.contains(".mkv")
            ) {
                return href
            }
        }
        return null
    }
}
