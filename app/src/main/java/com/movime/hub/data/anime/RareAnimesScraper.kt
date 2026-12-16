package com.movime.hub.data.anime

import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class RareAnimesScraper(
    private val baseUrlProvider: () -> String = { FALLBACK_BASE_URL }
) {
    companion object {
        const val SOURCE_NAME = "RareAnimes"
        const val FALLBACK_BASE_URL = "https://rareanimes.foo"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    }

    private data class ParsedRareEpisode(
        val episode: Int,
        val title: String,
        val servers: MutableList<AnimeSaltServer> = mutableListOf(),
        val downloads: MutableList<AnimeSaltDownload> = mutableListOf()
    )

    private val episodeGroupsCache = ConcurrentHashMap<String, Map<Int, ParsedRareEpisode>>()

    val activeBaseUrl: String
        get() = baseUrlProvider().trim().trimEnd('/').takeIf { isSafeHttpUrl(it) } ?: FALLBACK_BASE_URL

    fun matchesUrl(url: String, currentBaseUrl: String = activeBaseUrl): Boolean {
        val lower = url.lowercase(Locale.US)
        val baseHost = currentBaseUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
        return (baseHost.isNotBlank() && lower.contains(baseHost.lowercase(Locale.US))) ||
            lower.contains("rareanimes.") ||
            lower.startsWith("rareep://")
    }

    private fun fetchDocument(url: String): Document? {
        if (!isSafeHttpUrl(url)) return null
        return try {
            var (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, "$activeBaseUrl/")
            if (html.isBlank() && url.contains("://rareanimes.foo", ignoreCase = true)) {
                val altUrl = url.replace("://rareanimes.foo", "://www.rareanimes.foo", ignoreCase = true)
                val altResult = AnimeStreamResolver.fetchHtmlIpv4(altUrl, "https://www.rareanimes.foo/")
                finalUrl = altResult.first
                html = altResult.second
            } else if (html.isBlank() && url.contains("://www.rareanimes.foo", ignoreCase = true)) {
                val altUrl = url.replace("://www.rareanimes.foo", "://rareanimes.foo", ignoreCase = true)
                val altResult = AnimeStreamResolver.fetchHtmlIpv4(altUrl, "https://rareanimes.foo/")
                finalUrl = altResult.first
                html = altResult.second
            }
            if (html.isBlank()) null else Jsoup.parse(html, finalUrl.ifBlank { url })
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveImage(el: Element?): String {
        if (el == null) return ""
        val attrs = listOf("data-src", "data-lazy-src", "data-original", "src", "srcset")
        for (attr in attrs) {
            var raw = el.absUrl(attr).ifBlank { el.attr(attr) }.trim()
            if (raw.isNotEmpty() && !raw.startsWith("data:image")) {
                if (attr == "srcset") {
                    raw = raw.substringBefore(",").trim().substringBefore(" ")
                }
                return when {
                    raw.startsWith("//") -> "https:$raw"
                    raw.startsWith("/") -> "$activeBaseUrl$raw"
                    else -> raw
                }
            }
        }
        return ""
    }

    fun cleanRareTitle(rawTitle: String): String {
        return rawTitle
            .replace(
                Regex(
                    "\\s*(?:Full\\s+Movie|Movie)?\\s*Hindi[\\s\\-–—,&/]*(?:Tamil|Telugu|Malayalam|Kannada|English|Japanese|Multi|Dual|Audio|Subbed|Dubbed|[\\s\\-–—,&/])*(?:Episodes?|Full\\s+Movie|Movie)?\\s*(?:Download|Watch\\s+Online)?\\s*(?:HD|480p|720p|1080p)?.*",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("\\s*Complete\\s*Episodes.*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^(Watch|Download)\s+""", RegexOption.IGNORE_CASE), "")
            .replace(
                Regex(
                    """\s+(?:Episodes?|Full\s+Movie|Movie)\s+(?:Hindi|Tamil|Telugu|English|Japanese|Multi\s+Audio|Dual\s+Audio|Dubbed|Subbed|Download|Watch\s+Online|HD).*$""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("""\s+in\s+(Hindi|Tamil|Telugu|Bengali|Malayalam|English|Japanese|Multi\s+Audio).*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*(480p|720p|1080p|2160p|4K|HD|WEB-DL|BluRay).*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""(?i)\s+\bmovie\s*$"""), "")
            .replace(Regex("""[\(\[\|:\-–—]+\s*$"""), "")
            .trim()
    }

    internal fun extractSeasonNumber(text: String, fallback: Int = 1): Int {
        val m = Regex("(?:season|s)\\s*0*(\\d+)", RegexOption.IGNORE_CASE).find(text)
        return m?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 50) ?: fallback
    }

    private fun detectLanguageLabel(lineText: String): String {
        val prefix = lineText
            .substringBefore("[")
            .substringBefore("–")
            .substringBefore("—")
            .substringBefore("-")
            .substringBefore(":")
            .trim()
        val sample = if (prefix.isNotBlank()) prefix else lineText
        return when {
            sample.contains("hindi dub", true) -> "Hindi Dub"
            sample.contains("hindi", true) -> "Hindi"
            sample.contains("tamil dub", true) -> "Tamil Dub"
            sample.contains("tamil", true) -> "Tamil"
            sample.contains("telugu dub", true) -> "Telugu Dub"
            sample.contains("telugu", true) -> "Telugu"
            sample.contains("bengali", true) || sample.contains("bangla", true) -> "Bengali"
            sample.contains("malayalam", true) -> "Malayalam"
            sample.contains("kannada", true) -> "Kannada"
            sample.contains("english dub", true) -> "English Dub"
            sample.contains("english", true) -> "English"
            sample.contains("japanese", true) -> "Japanese"
            else -> ""
        }
    }

    private fun languagePriority(lang: String): Int {
        val l = lang.lowercase(Locale.US)
        return when {
            l.equals("hindi") -> 0
            l.contains("hindi") -> 1
            l.contains("multi") || l.contains("untouched") -> 2
            l.contains("english") -> 3
            l.contains("tamil") -> 4
            l.contains("telugu") -> 5
            else -> 6
        }
    }

    private fun serverHostPriority(name: String): Int {
        val l = name.lowercase(Locale.US)
        return when {
            l.contains("watchmultquality") || l.contains("watchmultiquality") -> 0
            l.contains("watchnow") -> 1
            else -> 2
        }
    }

    private fun downloadHostPriority(label: String): Int {
        val l = label.lowercase(Locale.US)
        return when {
            l.contains("hubcloud") -> 0
            l.contains("dlbeta") -> 1
            l.contains("pixel") || l.contains("gdflix") -> 2
            l.contains("mega") -> 9
            else -> 4
        }
    }

    private fun parsePostCards(doc: Document): List<AnimeSaltItem> {
        val list = mutableListOf<AnimeSaltItem>()
        val seenUrls = HashSet<String>()
        for (article in doc.select("article")) {
            val linkEl = article.selectFirst("h2 a, h3 a, .entry-title a") ?: continue
            val url = linkEl.absUrl("href").ifBlank { linkEl.attr("href") }.trim()
            if (!url.startsWith("http") || url.contains("/category/") || url.contains("/tag/")) continue
            if (!seenUrls.add(url)) continue

            val rawTitle = linkEl.text().trim()
            if (rawTitle.isBlank()) continue
            val cleanTitle = cleanRareTitle(rawTitle).ifBlank { rawTitle }

            val imgEl = article.selectFirst("img")
            val imageUrl = resolveImage(imgEl)
            val isMovie = rawTitle.contains("Movie", ignoreCase = true) &&
                !rawTitle.contains("Season", ignoreCase = true) &&
                !rawTitle.contains("Episodes", ignoreCase = true)
            val yearMatch = Regex("""\b(19\d{2}|20\d{2})\b""").find(rawTitle)?.value ?: ""
            val id = url.trimEnd('/').substringAfterLast("/").ifBlank { "rare-anime" }

            list.add(
                AnimeSaltItem(
                    id = id,
                    title = cleanTitle,
                    imageUrl = imageUrl,
                    url = url,
                    type = if (isMovie) "MOVIE" else "SERIES",
                    year = yearMatch,
                    availableLanguages = emptyList()
                )
            )
        }
        return list
    }

    suspend fun searchAnime(query: String): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        try {
            val candidateQueries = UnifiedAnimeMerger.buildNormalizedSearchVariants(query)
            for (q in candidateQueries) {
                val encoded = URLEncoder.encode(q, "UTF-8")
                val doc = fetchDocument("$activeBaseUrl/?s=$encoded")
                if (doc != null) {
                    val parsed = parsePostCards(doc)
                    if (parsed.isNotEmpty()) return@withContext parsed
                }
            }
            emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun parseEpisodeGroups(doc: Document): Map<Int, ParsedRareEpisode> {
        val content = doc.selectFirst(".entry-content") ?: doc.body()
        val grouped = linkedMapOf<Int, ParsedRareEpisode>()

        val epHeaderRegex = Regex(
            """^(?:[^A-Za-z0-9]{0,8})(?:Season\s*0*\d+\s*)?(?:Episode|Ep\.?)[#\s:.\-–—]*0*(\d{1,3})\b|\bS0*\d{1,2}[\s.\-_]*E0*(\d{1,3})\b""",
            RegexOption.IGNORE_CASE
        )
        val epRangeRegex = Regex(
            """(?:Episode|Ep\.?)\s*0*\d+\s*(?:to|\-|–|—)\s*0*\d+""",
            RegexOption.IGNORE_CASE
        )
        val zipBoundaryRegex = Regex(
            "\\bzip\\b|batch\\s*file|download\\s+all\\s+episodes",
            RegexOption.IGNORE_CASE
        )

        var currentEpNum: Int? = null
        var currentLangLabel = ""

        // Split .entry-content HTML on <br> and block tag boundaries so multi-line <p> blocks
        // (e.g. Episode 01 <br> Hindi - WatchMultQuality | WatchNow <br> Hindi Dub - WatchNow <br> Tamil - WatchNow)
        // are parsed line-by-line with exact per-line language labels!
        val baseUri = doc.baseUri().ifBlank { "$activeBaseUrl/" }
        val lineFragments = content.html()
            .split(Regex("""(?i)<br\s*/?>|</?(?:p|h[1-6]|li|div|tr|blockquote|section|article|hr)\b[^>]*>"""))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        for (lineHtml in lineFragments) {
            val lineDoc = Jsoup.parseBodyFragment(lineHtml, baseUri)
            val text = lineDoc.text().trim()
            if (text.isBlank()) continue

            if (grouped.isNotEmpty() && zipBoundaryRegex.containsMatchIn(text)) {
                break
            }

            val isEpisodeSummaryLine = text.startsWith("Episodes", ignoreCase = true) ||
                text.contains("Total Episodes", ignoreCase = true) ||
                epRangeRegex.containsMatchIn(text)

            if (!isEpisodeSummaryLine) {
                val epMatch = epHeaderRegex.find(text)
                if (epMatch != null) {
                    val epNum = epMatch.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.toIntOrNull()
                    if (epNum != null && epNum in 1..500) {
                        currentEpNum = epNum
                        currentLangLabel = ""
                        val cleanEpTitle = text
                            .substringBefore("[")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                            .take(75)
                            .ifBlank { "Episode $epNum" }

                        grouped.getOrPut(epNum) {
                            ParsedRareEpisode(episode = epNum, title = cleanEpTitle)
                        }
                    }
                }
            }

            val detectedLineLang = detectLanguageLabel(text)
            if (detectedLineLang.isNotBlank()) {
                currentLangLabel = detectedLineLang
            }

            val links = lineDoc.select("a[href]")
            if (links.isEmpty()) continue

            val langLabel = detectedLineLang.ifBlank { currentLangLabel }

            for (a in links) {
                val label = a.text().trim()
                val href = a.absUrl("href").ifBlank { a.attr("href") }.trim()
                if (!href.startsWith("http")) continue
                if (label.contains("zip", ignoreCase = true) || label.contains("batch", ignoreCase = true)) continue

                val lowerHref = href.lowercase(Locale.US)
                val lowerLabel = label.lowercase(Locale.US)

                val isExplicitWatchLabel = lowerLabel.contains("watch") ||
                    lowerLabel.contains("multquality") ||
                    lowerLabel.contains("multiquality") ||
                    lowerLabel.contains("multi quality") ||
                    lowerLabel.contains("multi-quality") ||
                    lowerLabel.contains("stream") ||
                    lowerLabel.contains("player") ||
                    lowerLabel.contains("online") ||
                    lowerLabel.contains("server")

                // Only skip internal rareanimes navigation links when they are NOT watch/stream/zipper links
                if (lowerHref.contains("rareanimes.") &&
                    !lowerHref.contains("zipper") &&
                    !lowerHref.contains("streambeta") &&
                    !lowerHref.contains("argon") &&
                    !isExplicitWatchLabel
                ) {
                    continue
                }

                val isMirror = isExplicitWatchLabel ||
                    lowerHref.contains("zipper") ||
                    lowerHref.contains("streambeta") ||
                    lowerHref.contains("animetoonhindi") ||
                    lowerHref.contains("razorshell") ||
                    lowerHref.contains("argon") ||
                    lowerHref.contains("hubcloud") ||
                    lowerHref.contains("gdflix") ||
                    lowerHref.contains("pixel") ||
                    lowerHref.contains("mega") ||
                    lowerLabel.contains("hubcloud") ||
                    lowerLabel.contains("dlbeta") ||
                    lowerLabel.contains("mega") ||
                    lowerLabel.contains("480p") ||
                    lowerLabel.contains("720p") ||
                    lowerLabel.contains("1080p")
                if (!isMirror) continue

                // For Movie pages that have no "Episode 1" heading, default to Episode 1 ("Full Movie")
                val epKey = currentEpNum ?: 1.also {
                    currentEpNum = 1
                    grouped.getOrPut(1) {
                        ParsedRareEpisode(episode = 1, title = "Episode 1")
                    }
                }
                val entry = grouped.getOrPut(epKey) {
                    ParsedRareEpisode(episode = epKey, title = "Episode $epKey")
                }

                val cleanLabel = label.ifBlank { "WatchNow" }
                val serverDisplayName = if (langLabel.isNotBlank() && !cleanLabel.contains(langLabel, ignoreCase = true)) {
                    "$langLabel • $cleanLabel"
                } else {
                    cleanLabel
                }

                // CRITICAL: zipper is RareToons' streaming link shortener for WatchMultQuality & WatchNow — NEVER treat zipper or Watch labels as download mirrors!
                val isDownloadMirror = !isExplicitWatchLabel && (
                    lowerHref.contains("dlbeta") ||
                        lowerHref.contains("hubcloud") ||
                        lowerHref.contains("gdflix") ||
                        lowerHref.contains("filepress") ||
                        lowerHref.contains("mega.nz") ||
                        lowerHref.contains("mega.co") ||
                        lowerHref.contains("pixeldrain") ||
                        lowerHref.contains("fastdl") ||
                        lowerLabel.contains("dlbeta") ||
                        lowerLabel.contains("hubcloud") ||
                        lowerLabel.contains("gdflix") ||
                        lowerLabel.contains("mega") ||
                        lowerLabel.contains("pixel") ||
                        lowerLabel.contains("download") ||
                        AnimeStreamResolver.isDownloadOrVerificationLabel(serverDisplayName)
                    )

                val isStreamServer = !isDownloadMirror && (
                    isExplicitWatchLabel ||
                        lowerHref.contains("zipper") ||
                        lowerHref.contains("streambeta") ||
                        lowerHref.contains("animetoonhindi") ||
                        lowerHref.contains("razorshell") ||
                        lowerHref.contains("argon")
                    ) && !AnimeStreamResolver.isBlockedLandingPageUrl(href)

                if (isStreamServer) {
                    if (entry.servers.none { it.embedUrl == href }) {
                        entry.servers.add(
                            AnimeSaltServer(
                                name = serverDisplayName,
                                embedUrl = href,
                                language = langLabel,
                                sourceName = SOURCE_NAME
                            )
                        )
                    }
                } else if (isDownloadMirror) {
                    if (entry.downloads.none { it.url == href }) {
                        entry.downloads.add(
                            AnimeSaltDownload(
                                quality = serverDisplayName,
                                language = langLabel,
                                url = href
                            )
                        )
                    }
                }
            }
        }

        // Only capture real player iframes embedded in .entry-content (Argon / Razorshell / AnimeToonHindi / FirePlayer)
        for (iframe in content.select("iframe[src], iframe[data-src]")) {
            val rawSrc = (iframe.attr("data-src").takeIf { it.isNotBlank() } ?: iframe.attr("src")).trim()
            val normSrc = when {
                rawSrc.startsWith("//") -> "https:$rawSrc"
                rawSrc.startsWith("http") -> rawSrc
                else -> ""
            }
            val lowerIframe = normSrc.lowercase(Locale.US)
            val isRealPlayerIframe = lowerIframe.contains("animetoonhindi") ||
                lowerIframe.contains("razorshell") ||
                lowerIframe.contains("argon") ||
                lowerIframe.contains("streambeta") ||
                lowerIframe.contains("zephyr") ||
                lowerIframe.contains("ravok") ||
                lowerIframe.contains("/video/")
            if (normSrc.isNotBlank() &&
                isRealPlayerIframe &&
                !AnimeStreamResolver.isBlockedLandingPageUrl(normSrc)
            ) {
                val entry = grouped.getOrPut(1) {
                    ParsedRareEpisode(episode = 1, title = "Episode 1")
                }
                if (entry.servers.none { it.embedUrl == normSrc }) {
                    entry.servers.add(
                        0,
                        AnimeSaltServer(
                            name = "WatchMultQuality",
                            embedUrl = normSrc,
                            language = "Multi",
                            sourceName = SOURCE_NAME
                        )
                    )
                }
            }
        }

        val cleaned = linkedMapOf<Int, ParsedRareEpisode>()
        for ((epNum, item) in grouped.toSortedMap()) {
            if (item.servers.isEmpty() && item.downloads.isEmpty()) continue
            item.servers.sortWith(
                compareBy<AnimeSaltServer> { languagePriority(it.language) }
                    .thenBy { serverHostPriority(it.name) }
            )
            item.downloads.sortWith(
                compareBy<AnimeSaltDownload> { languagePriority(it.quality) }
                    .thenBy { downloadHostPriority(it.quality) }
            )
            cleaned[epNum] = item
        }
        return cleaned
    }

    private fun parseEpisodesFromDoc(
        doc: Document,
        postUrl: String,
        seasonNum: Int,
        fallbackImageUrl: String
    ): List<AnimeSaltEpisode> {
        val grouped = parseEpisodeGroups(doc)
        if (grouped.isNotEmpty()) {
            episodeGroupsCache[postUrl] = grouped
        }
        val encodedPostUrl = URLEncoder.encode(postUrl, "UTF-8")
        return grouped.values.map { ep ->
            AnimeSaltEpisode(
                number = ep.episode.toString(),
                title = ep.title,
                url = "rareep://$seasonNum/${ep.episode}|$encodedPostUrl",
                imageUrl = fallbackImageUrl,
                seasonNumber = seasonNum
            )
        }
    }

    suspend fun fetchAnimeDetails(
        url: String,
        extraSeasonUrls: Map<Int, String> = emptyMap()
    ): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        try {
            val doc = fetchDocument(url) ?: return@withContext null
            val rawHeading = (
                doc.selectFirst("h1.entry-title, .htmdb-h1, h1")?.text()
                    ?: doc.title()
                ).trim()
            val cleanTitle = cleanRareTitle(rawHeading).ifBlank { rawHeading }
            val currentSeasonNum = extractSeasonNumber("$rawHeading $url", 1)

            val ogPoster = doc.selectFirst("meta[property=og:image]")?.attr("content")?.trim()
                ?.takeIf { it.startsWith("http") }
            val posterEl = doc.selectFirst(".herald-post-thumbnail img, .htmdb-poster img, .post-thumbnail img, article img")
            val imageUrl = ogPoster ?: resolveImage(posterEl)

            val synopsis = doc.selectFirst(".htmdb-overview, .entry-content p")?.text()?.trim()
                ?.takeIf { it.length > 25 }
                ?: "Stream $cleanTitle in high definition."

            val genres = doc.select("a[rel=category tag], .htmdb-chips span")
                .map { it.text().trim() }
                .filter { it.isNotBlank() && !it.contains("Season", true) && !it.contains("Episodes", true) }
                .distinct()

            val seasonsMap = linkedMapOf<Int, List<AnimeSaltEpisode>>()
            val currentEpisodes = parseEpisodesFromDoc(doc, url, currentSeasonNum, imageUrl)
            if (currentEpisodes.isNotEmpty()) {
                seasonsMap[currentSeasonNum] = currentEpisodes
            }

            val siblingTargets = linkedMapOf<Int, String>()
            for (scard in doc.select("a.htmdb-scard[href]")) {
                val sUrl = scard.absUrl("href").ifBlank { scard.attr("href") }.trim()
                if (!sUrl.startsWith("http")) continue
                val sNum = extractSeasonNumber("${scard.text()} $sUrl")
                if (!seasonsMap.containsKey(sNum) && sUrl != url) {
                    siblingTargets.putIfAbsent(sNum, sUrl)
                }
            }
            for ((sNum, sUrl) in extraSeasonUrls) {
                if (sUrl.startsWith("http") && !seasonsMap.containsKey(sNum) && sUrl != url) {
                    siblingTargets.putIfAbsent(sNum, sUrl)
                }
            }

            if (siblingTargets.isNotEmpty()) {
                val fetchedSiblings = coroutineScope {
                    siblingTargets.entries.take(12).map { (sNum, sUrl) ->
                        async(Dispatchers.IO) {
                            val sDoc = fetchDocument(sUrl) ?: return@async sNum to emptyList<AnimeSaltEpisode>()
                            sNum to parseEpisodesFromDoc(sDoc, sUrl, sNum, imageUrl)
                        }
                    }.awaitAll()
                }
                for ((sNum, eps) in fetchedSiblings) {
                    if (eps.isNotEmpty()) {
                        seasonsMap[sNum] = eps
                    }
                }
            }

            val allEpisodes = seasonsMap.entries
                .sortedBy { it.key }
                .flatMap { it.value }
                .toMutableList()

            val isMovie = rawHeading.contains("Movie", true) && allEpisodes.size <= 1
            if (allEpisodes.isEmpty() && isMovie) {
                val encodedPostUrl = URLEncoder.encode(url, "UTF-8")
                allEpisodes.add(
                    AnimeSaltEpisode(
                        number = "1",
                        title = "$cleanTitle (Full Movie)",
                        url = "rareep://$currentSeasonNum/1|$encodedPostUrl",
                        imageUrl = imageUrl,
                        seasonNumber = currentSeasonNum
                    )
                )
            }

            val availableSeasons = allEpisodes.map { it.seasonNumber }.distinct().sorted().ifEmpty { listOf(1) }
            val finalTitle = if (availableSeasons.size > 1) {
                cleanTitle.replace(Regex("(?i)\\s*season\\s*0*\\d+\\b"), "")
                    .replace(Regex("[:\\-–—]+\\s*$"), "")
                    .trim()
                    .ifBlank { cleanTitle }
            } else {
                cleanTitle
            }

            AnimeSaltDetails(
                id = url.trimEnd('/').substringAfterLast("/"),
                title = finalTitle,
                imageUrl = imageUrl,
                synopsis = synopsis,
                type = if (isMovie) "MOVIE" else "SERIES",
                year = Regex("""\b(19\d{2}|20\d{2})\b""").find(rawHeading)?.value ?: "",
                duration = "24 min",
                genres = genres,
                languages = emptyList(),
                totalSeasons = availableSeasons.size,
                totalEpisodes = allEpisodes.size,
                episodes = allEpisodes,
                availableSeasons = availableSeasons,
                relatedItems = emptyList()
            )
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun fetchEpisodeMedia(epVirtualUrl: String): EpisodeMediaBundle = withContext(Dispatchers.IO) {
        try {
            val payload = epVirtualUrl.substringAfter("://")
            val postUrl: String
            val targetEp: Int
            if (payload.contains("|")) {
                val meta = payload.substringBefore("|")
                val encodedPostUrl = payload.substringAfter("|", "")
                postUrl = URLDecoder.decode(encodedPostUrl, "UTF-8")
                targetEp = meta.substringAfter("/").toIntOrNull() ?: 1
            } else {
                postUrl = payload.substringBefore("?")
                val query = payload.substringAfter("?", "")
                targetEp = Regex("""e=(\d+)""").find(query)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
            }

            val grouped = episodeGroupsCache[postUrl]?.takeIf { it.isNotEmpty() } ?: run {
                val doc = fetchDocument(postUrl) ?: return@withContext EpisodeMediaBundle(emptyList(), emptyList())
                parseEpisodeGroups(doc).also { parsed ->
                    if (parsed.isNotEmpty()) {
                        episodeGroupsCache[postUrl] = parsed
                    }
                }
            }
            val matched = grouped[targetEp] ?: grouped.values.firstOrNull()
                ?: return@withContext EpisodeMediaBundle(emptyList(), emptyList())

            val servers = matched.servers.filterNot {
                AnimeStreamResolver.isBlockedLandingPageUrl(it.embedUrl)
            }.toMutableList()
            val downloads = matched.downloads.toList()
            if (servers.isEmpty() && downloads.isNotEmpty()) {
                servers.addAll(
                    downloads.take(2).map {
                        AnimeSaltServer(
                            name = it.quality,
                            embedUrl = it.url,
                            language = it.language.ifBlank { "Hindi Dub" },
                            sourceName = SOURCE_NAME
                        )
                    }
                )
            }

            EpisodeMediaBundle(servers = servers, downloads = downloads)
        } catch (_: Throwable) {
            EpisodeMediaBundle(emptyList(), emptyList())
        }
    }
}
