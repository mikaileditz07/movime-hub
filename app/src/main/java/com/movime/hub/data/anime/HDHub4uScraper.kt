package com.movime.hub.data.anime

import android.net.Uri
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamType
import com.movime.hub.model.extractLanguagesArray
import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

class HDHub4uScraper(
    private val baseUrlProvider: () -> String = { FALLBACK_BASE_URL }
) {
    companion object {
        const val SOURCE_NAME = "HDHub4u"
        const val FALLBACK_BASE_URL = "https://new18.hdhub4u.cl"
        private const val HDHUB_EP_PREFIX = "hdhubep://"

        private val SERIES_HINT_REGEX = Regex(
            """\b(season\s*\d+|s\d{1,2}|episodes?|ep\s*\d+|complete\s*series|web[\s\-]*series)\b""",
            RegexOption.IGNORE_CASE
        )
        private val SEASON_HEADING_REGEX = Regex("""\b(?:season|s)\s*0*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
        private val EPISODE_LABEL_REGEX = Regex("""\b(?:episode|ep|e)\s*0*(\d{1,3})\b""", RegexOption.IGNORE_CASE)
        private val YEAR_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")
        private val PIXELDRAIN_ID_REGEX = Regex("""pixeldrain\.(?:com|dev|net)/(?:u|d|file)/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)

        fun isHDHubEpisodeUrl(url: String): Boolean {
            return url.startsWith(HDHUB_EP_PREFIX, ignoreCase = true)
        }

        fun encodeEpisodeUrl(postUrl: String, season: Int, epNum: Int, directLinks: List<String>): String {
            val encodedLinks = directLinks.joinToString("||") { Uri.encode(it) }
            return "${HDHUB_EP_PREFIX}s=${season}&e=${epNum}&p=${Uri.encode(postUrl)}&l=$encodedLinks"
        }

        fun decodeEpisodeLinks(epUrl: String): List<String> {
            val uri = runCatching { Uri.parse(epUrl) }.getOrNull() ?: return emptyList()
            val raw = uri.getQueryParameter("l").orEmpty()
            if (raw.isBlank()) return emptyList()
            return raw.split("||").mapNotNull { seg ->
                val decoded = Uri.decode(seg).trim()
                decoded.takeIf { isSafeHttpUrl(it) }
            }.distinct()
        }

        fun isSupportedMovieHost(url: String): Boolean {
            val l = url.lowercase(Locale.US)
            return l.contains("playdrive") ||
                l.contains("hubcloud") ||
                l.contains("pixeldrain") ||
                l.contains("fsl") ||
                l.contains("hubdrive") ||
                l.contains("gadgetsweb") ||
                l.contains("hblinks") ||
                l.contains("hdstream4u") ||
                l.contains("hubcdn") ||
                l.contains("gamerxyt") ||
                AnimeStreamResolver.isDirectVideoStreamUrl(l)
        }

        suspend fun resolveServerToAnimeStream(
            server: AnimeSaltServer,
            hdHubBaseUrl: String = FALLBACK_BASE_URL
        ): AnimeStream? = withContext(Dispatchers.IO) {
            val rawUrl = server.embedUrl.trim()
            if (!isSafeHttpUrl(rawUrl)) return@withContext null
            val baseRef = "${hdHubBaseUrl.trim().trimEnd('/')}/"
            val explicitLangs = extractLanguagesArray("${server.language} ${server.name}").ifEmpty {
                listOf("Hindi", "English")
            }

            // 1. Direct .mkv / .mp4 / .m3u8 / pixeldrain api link
            directVideoStreamIfReady(rawUrl, server.name, explicitLangs, baseRef)?.let { return@withContext it }

            // 2. Unwrap redirector/shortener hops (gadgetsweb / hblinks / hdstream4u -> hubdrive/hubcloud/playdrive/pixeldrain)
            val unwrappedUrls = unwrapRedirectorPage(rawUrl, baseRef)
            val candidateQueue = (unwrappedUrls + rawUrl).distinct()

            for (candidate in candidateQueue) {
                directVideoStreamIfReady(candidate, server.name, explicitLangs, baseRef)?.let { return@withContext it }

                val lower = candidate.lowercase(Locale.US)
                when {
                    lower.contains("pixeldrain") -> {
                        resolvePixeldrainDirectUrl(candidate)?.let { pdDirect ->
                            return@withContext AnimeStream(
                                label = "Pixeldrain",
                                langs = explicitLangs,
                                url = pdDirect,
                                type = AnimeStreamType.VIDEO,
                                kind = AnimeStreamKind.VIDEO,
                                refererUrl = "https://pixeldrain.com/",
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Accept" to "*/*"
                                )
                            )
                        }
                    }

                    lower.contains("hubdrive") -> {
                        val hdResolved = resolveHubDriveToStream(candidate, baseRef)
                        if (hdResolved != null) {
                            val isHls = hdResolved.first.contains(".m3u8", true)
                            return@withContext AnimeStream(
                                label = if (hdResolved.first.contains("pixeldrain", true)) "Pixeldrain" else "HubDrive",
                                langs = explicitLangs,
                                url = hdResolved.first,
                                type = AnimeStreamType.VIDEO,
                                kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                                refererUrl = hdResolved.second,
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Referer" to hdResolved.second,
                                    "Accept" to "*/*"
                                )
                            )
                        }
                    }

                    lower.contains("hubcloud") || lower.contains("gamerxyt") || lower.contains("hubcdn") -> {
                        val hcResolved = resolveHubCloudToDirect(candidate, baseRef)
                        if (hcResolved != null) {
                            val isHls = hcResolved.first.contains(".m3u8", true)
                            val label = when {
                                hcResolved.first.contains("fsl", true) -> "FSL"
                                hcResolved.first.contains("pixeldrain", true) -> "Pixeldrain"
                                else -> "HubCloud"
                            }
                            return@withContext AnimeStream(
                                label = label,
                                langs = explicitLangs,
                                url = hcResolved.first,
                                type = AnimeStreamType.VIDEO,
                                kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                                refererUrl = hcResolved.second,
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Referer" to hcResolved.second,
                                    "Accept" to "*/*"
                                )
                            )
                        }
                    }

                    lower.contains("fsl") -> {
                        val fslResolved = resolveFslDirect(candidate, baseRef)
                        if (fslResolved != null) {
                            return@withContext AnimeStream(
                                label = "FSL",
                                langs = explicitLangs,
                                url = fslResolved,
                                type = AnimeStreamType.VIDEO,
                                kind = if (fslResolved.contains(".m3u8", true)) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                                refererUrl = candidate,
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Accept" to "*/*"
                                )
                            )
                        }
                    }

                    lower.contains("playdrive") -> {
                        val extracted = AnimeStreamResolver.extractDirectStreamFromEmbedHtml(candidate, baseRef)
                        if (extracted != null) {
                            return@withContext AnimeStream(
                                label = "PlayDrive",
                                langs = explicitLangs,
                                url = extracted.url,
                                type = AnimeStreamType.VIDEO,
                                kind = if (extracted.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                                refererUrl = extracted.referer.ifBlank { candidate },
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = extracted.headers
                            )
                        }
                        return@withContext AnimeStream(
                            label = "PlayDrive",
                            langs = explicitLangs,
                            url = candidate,
                            type = AnimeStreamType.IFRAME,
                            kind = AnimeStreamKind.EMBED,
                            refererUrl = baseRef,
                            embedPageUrl = candidate,
                            userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                            sourceName = SOURCE_NAME,
                            headers = mapOf(
                                "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                "Referer" to baseRef
                            )
                        )
                    }
                }
            }

            // Fallback: if any candidate looks like an embed/player, let LumiSnifferWebPlayer sniff it cleanly
            val embedFallback = candidateQueue.firstOrNull { u ->
                val l = u.lowercase(Locale.US)
                l.contains("playdrive") || l.contains("/embed") || l.contains("/e/") || l.contains("player")
            } ?: return@withContext null

            AnimeStream(
                label = server.name.ifBlank { "PlayDrive" },
                langs = explicitLangs,
                url = embedFallback,
                type = AnimeStreamType.IFRAME,
                kind = AnimeStreamKind.EMBED,
                refererUrl = baseRef,
                embedPageUrl = embedFallback,
                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                sourceName = SOURCE_NAME,
                headers = mapOf(
                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                    "Referer" to baseRef
                )
            )
        }

        private fun directVideoStreamIfReady(
            url: String,
            serverName: String,
            langs: List<String>,
            referer: String
        ): AnimeStream? {
            val l = url.lowercase(Locale.US)
            if (l.contains("pixeldrain") && PIXELDRAIN_ID_REGEX.containsMatchIn(l)) {
                val id = PIXELDRAIN_ID_REGEX.find(url)?.groupValues?.getOrNull(1).orEmpty()
                if (id.isNotBlank()) {
                    return AnimeStream(
                        label = "Pixeldrain",
                        langs = langs,
                        url = "https://pixeldrain.com/api/file/$id?download",
                        type = AnimeStreamType.VIDEO,
                        kind = AnimeStreamKind.VIDEO,
                        refererUrl = "https://pixeldrain.com/",
                        embedPageUrl = url,
                        userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                        sourceName = SOURCE_NAME,
                        headers = mapOf("User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT, "Accept" to "*/*")
                    )
                }
            }
            if (!AnimeStreamResolver.isDirectVideoStreamUrl(url)) return null
            val isHls = l.contains(".m3u8") || l.contains("/hls/") || l.contains("master.txt")
            val label = when {
                serverName.isNotBlank() -> serverName
                l.contains("fsl") -> "FSL"
                l.contains("pixeldrain") -> "Pixeldrain"
                l.contains("hubcloud") -> "HubCloud"
                else -> "Direct Stream"
            }
            return AnimeStream(
                label = label,
                langs = langs,
                url = url,
                type = AnimeStreamType.VIDEO,
                kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                refererUrl = referer,
                embedPageUrl = url,
                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                sourceName = SOURCE_NAME,
                headers = mapOf(
                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                    "Accept" to "*/*"
                )
            )
        }

        private fun resolvePixeldrainDirectUrl(url: String): String? {
            val id = PIXELDRAIN_ID_REGEX.find(url)?.groupValues?.getOrNull(1).orEmpty()
            return if (id.isNotBlank()) "https://pixeldrain.com/api/file/$id?download" else null
        }

        private fun unwrapRedirectorPage(url: String, referer: String): List<String> {
            val l = url.lowercase(Locale.US)
            val isRedirector = l.contains("gadgetsweb") || l.contains("hblinks") || l.contains("hdstream4u") || l.contains("hdhub4u")
            if (!isRedirector) return emptyList()
            val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, referer)
            if (html.isBlank()) return listOfNotNull(finalUrl.takeIf { it.isNotBlank() && it != url })
            val doc = Jsoup.parse(html, finalUrl.ifBlank { url })
            val out = mutableListOf<String>()
            if (finalUrl.isNotBlank() && finalUrl != url && isSupportedMovieHost(finalUrl)) {
                out.add(finalUrl)
            }
            doc.select("a[href], iframe[src]").forEach { el ->
                val href = el.absUrl("href").ifBlank { el.absUrl("src") }.trim()
                if (isSafeHttpUrl(href) && isSupportedMovieHost(href)) {
                    out.add(href)
                }
            }
            // Extract JS window.location / atob / reurl redirects
            Regex("""https?://[^"'\s<>]+""", RegexOption.IGNORE_CASE).findAll(html).forEach { m ->
                val u = m.value.replace("\\/", "/")
                if (isSafeHttpUrl(u) && isSupportedMovieHost(u) && !u.contains("hdhub4u", true)) {
                    out.add(u)
                }
            }
            return out.distinct().take(12)
        }

        private fun resolveHubDriveToStream(url: String, referer: String): Pair<String, String>? {
            val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, referer)
            if (html.isBlank()) return null
            val doc = Jsoup.parse(html, finalUrl.ifBlank { url })
            val candidates = doc.select("a[href]").mapNotNull { a ->
                val href = a.absUrl("href").trim()
                href.takeIf { isSafeHttpUrl(it) }
            }
            // Prefer direct .mkv/.mp4 or pixeldrain or hubcloud
            candidates.firstOrNull { AnimeStreamResolver.isDirectVideoStreamUrl(it) }?.let {
                return it to finalUrl.ifBlank { url }
            }
            candidates.firstOrNull { it.contains("pixeldrain", true) }?.let { pd ->
                resolvePixeldrainDirectUrl(pd)?.let { return it to "https://pixeldrain.com/" }
            }
            candidates.firstOrNull { it.contains("hubcloud", true) || it.contains("gamerxyt", true) }?.let { hc ->
                resolveHubCloudToDirect(hc, finalUrl.ifBlank { url })?.let { return it }
            }
            candidates.firstOrNull { it.contains("fsl", true) }?.let { fsl ->
                resolveFslDirect(fsl, finalUrl.ifBlank { url })?.let { return it to finalUrl.ifBlank { url } }
            }
            return null
        }

        private fun resolveHubCloudToDirect(url: String, referer: String): Pair<String, String>? {
            var currentUrl = url
            var currentRef = referer
            repeat(3) {
                val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(currentUrl, currentRef)
                if (finalUrl.isNotBlank() && AnimeStreamResolver.isDirectVideoStreamUrl(finalUrl)) {
                    return finalUrl to currentRef
                }
                if (html.isBlank()) return null
                val doc = Jsoup.parse(html, finalUrl.ifBlank { currentUrl })
                val links = doc.select("a[href]").mapNotNull { el ->
                    val href = el.absUrl("href").trim()
                    href.takeIf { isSafeHttpUrl(it) }
                }

                // Direct video link on page
                links.firstOrNull { AnimeStreamResolver.isDirectVideoStreamUrl(it) }?.let {
                    return it to finalUrl.ifBlank { currentUrl }
                }
                // Pixeldrain button
                links.firstOrNull { it.contains("pixeldrain", true) }?.let { pd ->
                    resolvePixeldrainDirectUrl(pd)?.let { return it to "https://pixeldrain.com/" }
                }
                // FSL / HubCDN button
                links.firstOrNull {
                    it.contains("fsl", true) || it.contains("hubcdn", true) || it.contains("cdn.", true)
                }?.let { fsl ->
                    resolveFslDirect(fsl, finalUrl.ifBlank { currentUrl })?.let {
                        return it to finalUrl.ifBlank { currentUrl }
                    }
                }
                // Follow "Generate Direct Download Link" / gamerxyt / hubcloud next step
                val nextHop = doc.select("a#download[href], a.btn[href], a[href*=gamerxyt], a[href*=hubcloud]")
                    .mapNotNull { it.absUrl("href").trim().takeIf(::isSafeHttpUrl) }
                    .firstOrNull { it != currentUrl && it != finalUrl }
                if (nextHop != null) {
                    currentRef = finalUrl.ifBlank { currentUrl }
                    currentUrl = nextHop
                } else {
                    // Check regex direct .mkv / .mp4 / .m3u8 inside inline JS
                    val regexDirect = Regex(
                        """https?://[^"'\s<>]+\.(?:mkv|mp4|m3u8)(?:\?[^"'\s<>]*)?""",
                        RegexOption.IGNORE_CASE
                    ).find(html.replace("\\/", "/"))?.value
                    if (!regexDirect.isNullOrBlank() && isSafeHttpUrl(regexDirect)) {
                        return regexDirect to finalUrl.ifBlank { currentUrl }
                    }
                    return null
                }
            }
            return null
        }

        private fun resolveFslDirect(url: String, referer: String): String? {
            if (AnimeStreamResolver.isDirectVideoStreamUrl(url)) return url
            val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, referer)
            if (AnimeStreamResolver.isDirectVideoStreamUrl(finalUrl)) return finalUrl
            if (html.isBlank()) return null
            val doc = Jsoup.parse(html, finalUrl.ifBlank { url })
            val direct = doc.select("a[href], source[src], video[src]")
                .mapNotNull { el ->
                    el.absUrl("href").ifBlank { el.absUrl("src") }.trim().takeIf { isSafeHttpUrl(it) }
                }
                .firstOrNull { AnimeStreamResolver.isDirectVideoStreamUrl(it) }
            if (!direct.isNullOrBlank()) return direct
            return Regex(
                """https?://[^"'\s<>]+\.(?:mkv|mp4|m3u8)(?:\?[^"'\s<>]*)?""",
                RegexOption.IGNORE_CASE
            ).find(html.replace("\\/", "/"))?.value?.takeIf(::isSafeHttpUrl)
        }
    }

    val activeBaseUrl: String
        get() = baseUrlProvider().trim().trimEnd('/').takeIf { isSafeHttpUrl(it) } ?: FALLBACK_BASE_URL

    fun matchesUrl(url: String, currentBaseUrl: String = activeBaseUrl): Boolean {
        val lower = url.lowercase(Locale.US)
        val baseHost = currentBaseUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
        return (baseHost.isNotBlank() && lower.contains(baseHost.lowercase(Locale.US))) ||
            lower.contains("hdhub4u") ||
            isHDHubEpisodeUrl(url)
    }

    private fun fetchDocument(url: String): Document? {
        if (!isSafeHttpUrl(url)) return null
        val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, "$activeBaseUrl/")
        if (html.isBlank()) return null
        return runCatching { Jsoup.parse(html, finalUrl.ifBlank { url }) }.getOrNull()
    }

    private fun resolveImage(el: Element?): String {
        if (el == null) return ""
        for (attr in listOf("data-src", "data-lazy-src", "data-original", "src")) {
            val raw = el.absUrl(attr).ifBlank { el.attr(attr) }.trim()
            if (raw.isNotBlank() && !raw.startsWith("data:image")) {
                return when {
                    raw.startsWith("//") -> "https:$raw"
                    raw.startsWith("/") -> "$activeBaseUrl$raw"
                    else -> raw
                }
            }
        }
        return ""
    }

    suspend fun searchMoviesAndSeries(query: String): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val cleanQ = UnifiedAnimeMerger.normalizeTitleForSearch(query).ifBlank { query.trim() }
        if (cleanQ.isBlank()) return@withContext emptyList()
        val encoded = URLEncoder.encode(cleanQ, "UTF-8")
        val doc = fetchDocument("$activeBaseUrl/?s=$encoded") ?: return@withContext emptyList()
        parseCatalogDocument(doc, query = cleanQ)
    }

    suspend fun fetchHomePreviewItems(limit: Int = 12): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val doc = fetchDocument(activeBaseUrl) ?: return@withContext emptyList()
        parseCatalogDocument(doc, query = "").take(limit)
    }

    private fun parseCatalogDocument(doc: Document, query: String): List<AnimeSaltItem> {
        val candidates = doc.select("ul.recent-movies li, .movie-grid article, article.post, .thumb, .bw_postlist li")
        val results = mutableListOf<AnimeSaltItem>()
        val seenUrls = HashSet<String>()

        fun addAnchor(anchor: Element, imgEl: Element?, containerText: String) {
            val href = anchor.absUrl("href").trim()
            if (!isSafeHttpUrl(href) || !seenUrls.add(href)) return
            val lowerHref = href.lowercase(Locale.US)
            if (lowerHref.contains("/category/") || lowerHref.contains("/tag/") ||
                lowerHref.contains("/page/") || lowerHref.contains("how-to-download") ||
                lowerHref.contains("t.me/")
            ) {
                return
            }
            val rawTitle = anchor.attr("title").ifBlank { anchor.text() }
                .ifBlank { containerText }
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (rawTitle.length < 3) return
            val poster = resolveImage(imgEl)
            val isSeries = SERIES_HINT_REGEX.containsMatchIn(rawTitle) || SERIES_HINT_REGEX.containsMatchIn(href)
            val year = YEAR_REGEX.find(rawTitle)?.groupValues?.getOrNull(1).orEmpty()
            val langs = extractLanguagesArray(rawTitle).ifEmpty {
                if (rawTitle.contains("dual", true) || rawTitle.contains("multi", true)) {
                    listOf("Hindi", "English")
                } else {
                    listOf("Hindi")
                }
            }
            results.add(
                AnimeSaltItem(
                    id = "hdhub_${href.hashCode().toUInt()}",
                    title = rawTitle,
                    imageUrl = poster,
                    url = href,
                    type = if (isSeries) "SERIES" else "MOVIE",
                    year = year,
                    availableLanguages = langs
                )
            )
        }

        if (candidates.isNotEmpty()) {
            candidates.forEach { card ->
                val anchor = card.selectFirst("a[href]") ?: return@forEach
                val img = card.selectFirst("img")
                addAnchor(anchor, img, card.text())
            }
        } else {
            doc.select("a[href]:has(img)").forEach { anchor ->
                addAnchor(anchor, anchor.selectFirst("img"), anchor.text())
            }
        }

        if (query.isBlank()) return results.take(24)
        return results.sortedByDescending { item ->
            UnifiedAnimeMerger.computeTitleMatchScore(query, item.title)
        }.take(24)
    }

    suspend fun fetchDetails(postUrl: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val doc = fetchDocument(postUrl) ?: return@withContext null
        val title = doc.selectFirst("h1.entry-title, h1.page-title, h1")?.text()?.trim()
            ?.ifBlank { doc.title().substringBefore(" - ") }.orEmpty()
        if (title.isBlank()) return@withContext null

        val content = doc.selectFirst(".entry-content, main, article") ?: doc.body()
        val poster = resolveImage(
            doc.selectFirst("meta[property=og:image]")?.let { null } ?: content.selectFirst("img")
        ).ifBlank {
            doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty()
        }
        val year = YEAR_REGEX.find(title)?.groupValues?.getOrNull(1).orEmpty()
        val genres = doc.select("a[rel=category tag], .post-categories a")
            .map { it.text().trim() }
            .filter { it.isNotBlank() && !it.contains("HDHub", true) }
            .distinct()
            .take(6)

        val synopsis = content.select("p")
            .map { it.text().trim() }
            .firstOrNull { it.length in 40..900 && !it.contains("download", true) && !it.contains("telegram", true) }
            .orEmpty()

        val languages = extractLanguagesArray("${title} ${content.text().take(1000)}").ifEmpty {
            listOf("Hindi", "English")
        }

        // Parse links inside content into Seasons / Episodes or Movie Servers
        val parsedEpisodes = mutableListOf<AnimeSaltEpisode>()
        val movieServers = mutableListOf<AnimeSaltServer>()
        var currentSeason = detectSeasonFromRaw(title)

        val elements = content.select("h2, h3, h4, p, div, a[href]")
        val seenEpisodeKeys = HashSet<String>()
        val seenMovieLinks = HashSet<String>()

        elements.forEach { el ->
            val tag = el.tagName().lowercase(Locale.US)
            val text = el.text().trim()
            if (tag in setOf("h2", "h3", "h4", "p") && text.length < 140) {
                SEASON_HEADING_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { sNum ->
                    if (sNum in 1..40) currentSeason = sNum
                }
            }

            if (tag == "a" || el.selectFirst("a[href]") != null) {
                val anchors = if (tag == "a") listOf(el) else el.select("a[href]")
                val epMatch = EPISODE_LABEL_REGEX.find(text)
                if (epMatch != null && anchors.isNotEmpty()) {
                    val epNum = epMatch.groupValues.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    val streamUrls = anchors.mapNotNull { a ->
                        val href = a.absUrl("href").trim()
                        href.takeIf { isSafeHttpUrl(it) && isSupportedMovieHost(it) }
                    }.distinct()
                    if (streamUrls.isNotEmpty() && seenEpisodeKeys.add("s${currentSeason}_e$epNum")) {
                        parsedEpisodes.add(
                            AnimeSaltEpisode(
                                number = epNum.toString(),
                                title = "Episode $epNum",
                                url = encodeEpisodeUrl(postUrl, currentSeason, epNum, streamUrls),
                                imageUrl = poster,
                                seasonNumber = currentSeason
                            )
                        )
                    }
                } else {
                    anchors.forEach { a ->
                        val href = a.absUrl("href").trim()
                        if (isSafeHttpUrl(href) && isSupportedMovieHost(href) && seenMovieLinks.add(href)) {
                            val labelText = a.text().trim().ifBlank { "Stream" }
                            movieServers.add(
                                AnimeSaltServer(
                                    name = normalizeMovieServerLabel(labelText, href),
                                    embedUrl = href,
                                    language = languages.joinToString(", "),
                                    sourceName = SOURCE_NAME
                                )
                            )
                        }
                    }
                }
            }
        }

        val isSeries = parsedEpisodes.size >= 2 || SERIES_HINT_REGEX.containsMatchIn(title)
        val finalEpisodes = if (parsedEpisodes.isNotEmpty()) {
            parsedEpisodes.sortedWith(compareBy({ it.seasonNumber }, { it.number.toIntOrNull() ?: 1 }))
        } else {
            val movieLinks = movieServers.map { it.embedUrl }.distinct()
            if (movieLinks.isEmpty()) emptyList() else listOf(
                AnimeSaltEpisode(
                    number = "1",
                    title = if (isSeries) "Episode 1" else "Full Movie",
                    url = encodeEpisodeUrl(postUrl, currentSeason, 1, movieLinks),
                    imageUrl = poster,
                    seasonNumber = currentSeason
                )
            )
        }

        val seasonsList = finalEpisodes.map { it.seasonNumber }.distinct().sorted().ifEmpty { listOf(1) }

        AnimeSaltDetails(
            id = "hdhub_${postUrl.hashCode().toUInt()}",
            title = title,
            imageUrl = poster,
            synopsis = synopsis,
            type = if (isSeries) "SERIES" else "MOVIE",
            year = year,
            duration = "",
            genres = genres,
            languages = languages,
            totalSeasons = seasonsList.size,
            totalEpisodes = finalEpisodes.size,
            episodes = finalEpisodes,
            availableSeasons = seasonsList,
            relatedItems = emptyList(),
            seriesUrl = postUrl
        )
    }

    suspend fun fetchEpisodeMedia(epUrl: String): EpisodeMediaBundle = withContext(Dispatchers.IO) {
        val rawLinks = if (isHDHubEpisodeUrl(epUrl)) {
            decodeEpisodeLinks(epUrl)
        } else {
            listOf(epUrl).filter { isSafeHttpUrl(it) }
        }
        if (rawLinks.isEmpty()) return@withContext EpisodeMediaBundle(emptyList(), emptyList())

        val expandedServers = coroutineScope {
            rawLinks.take(6).map { link ->
                async {
                    val lower = link.lowercase(Locale.US)
                    if (lower.contains("gadgetsweb") || lower.contains("hblinks") || lower.contains("hdstream4u")) {
                        val (_, html) = AnimeStreamResolver.fetchHtmlIpv4(link, "$activeBaseUrl/")
                        val found = mutableListOf<AnimeSaltServer>()
                        if (html.isNotBlank()) {
                            val doc = Jsoup.parse(html, link)
                            doc.select("a[href]").forEach { a ->
                                val href = a.absUrl("href").trim()
                                if (isSafeHttpUrl(href) && isSupportedMovieHost(href) && !href.contains("hdhub4u", true)) {
                                    found.add(
                                        AnimeSaltServer(
                                            name = normalizeMovieServerLabel(a.text().trim(), href),
                                            embedUrl = href,
                                            sourceName = SOURCE_NAME
                                        )
                                    )
                                }
                            }
                        }
                        if (found.isNotEmpty()) found else listOf(
                            AnimeSaltServer(
                                name = normalizeMovieServerLabel("", link),
                                embedUrl = link,
                                sourceName = SOURCE_NAME
                            )
                        )
                    } else {
                        listOf(
                            AnimeSaltServer(
                                name = normalizeMovieServerLabel("", link),
                                embedUrl = link,
                                sourceName = SOURCE_NAME
                            )
                        )
                    }
                }
            }.awaitAll().flatten()
        }

        val deduped = expandedServers
            .distinctBy { it.embedUrl }
            .sortedByDescending { srv ->
                val u = srv.embedUrl.lowercase(Locale.US)
                when {
                    u.contains("playdrive") -> 100
                    u.contains("pixeldrain") -> 95
                    u.contains("fsl") -> 92
                    u.contains("hubcloud") -> 90
                    u.contains("hubdrive") -> 85
                    else -> 60
                }
            }

        EpisodeMediaBundle(servers = deduped, downloads = emptyList())
    }

    private fun detectSeasonFromRaw(title: String): Int {
        return SEASON_HEADING_REGEX.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    }

    private fun normalizeMovieServerLabel(rawLabel: String, url: String): String {
        val l = url.lowercase(Locale.US)
        val base = when {
            l.contains("playdrive") -> "PlayDrive"
            l.contains("hubcloud") -> "HubCloud"
            l.contains("pixeldrain") -> "Pixeldrain"
            l.contains("fsl") -> "FSL"
            l.contains("hubdrive") -> "HubDrive"
            else -> rawLabel.replace(Regex("""\s+"""), " ").trim().take(24).ifBlank { "Stream" }
        }
        val quality = Regex("""\b(480p|720p|1080p|2160p|4k)\b""", RegexOption.IGNORE_CASE)
            .find(rawLabel)?.value?.uppercase(Locale.US).orEmpty()
        return if (quality.isNotBlank() && !base.contains(quality, true)) "$base $quality" else base
    }
}
