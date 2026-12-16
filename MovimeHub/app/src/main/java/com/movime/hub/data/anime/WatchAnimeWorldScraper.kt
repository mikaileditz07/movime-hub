package com.movime.hub.data.anime

import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class WatchAnimeWorldScraper(
    private val baseUrlProvider: () -> String = { FALLBACK_BASE_URL }
) {
    companion object {
        const val SOURCE_NAME = "WatchAnimeWorld"
        const val FALLBACK_BASE_URL = "https://watchanimeworld.one"
        private const val UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    }

    val activeBaseUrl: String
        get() = baseUrlProvider().trim().trimEnd('/').takeIf { isSafeHttpUrl(it) } ?: FALLBACK_BASE_URL

    private data class WatchWorldMediaTarget(
        val slug: String,
        val isMoviePath: Boolean
    )

    private val targetCache = ConcurrentHashMap<String, WatchWorldMediaTarget>()

    fun matchesUrl(url: String, currentBaseUrl: String = activeBaseUrl): Boolean {
        val lower = url.lowercase(Locale.US)
        val baseHost = currentBaseUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
        return (baseHost.isNotBlank() && lower.contains(baseHost.lowercase(Locale.US))) ||
            lower.contains("watchanimeworld.")
    }

    private fun fetchHtml(url: String, referer: String = "$activeBaseUrl/"): String {
        if (!isSafeHttpUrl(url)) return ""
        return AnimeStreamResolver.fetchHtmlIpv4(url, referer).second
    }

    private fun cleanTitle(raw: String): String = UnifiedAnimeMerger.normalizeTitleForSearch(raw)

    private fun tokenize(text: String): Set<String> = UnifiedAnimeMerger.normalizeSeriesKey(text)
        .split(" ")
        .filter { it.isNotBlank() }
        .toSet()

    private fun matchScore(query: String, candidate: String): Int {
        val unifiedScore = UnifiedAnimeMerger.computeTitleMatchScore(query, candidate)
        if (unifiedScore >= 75) return unifiedScore
        val qNorm = UnifiedAnimeMerger.normalizeSeriesKey(query).replace(" ", "")
        val cNorm = UnifiedAnimeMerger.normalizeSeriesKey(candidate).replace(" ", "")
        if (qNorm.isEmpty() || cNorm.isEmpty()) return unifiedScore
        if (qNorm == cNorm) return 100
        if (cNorm.contains(qNorm) || qNorm.contains(cNorm)) return maxOf(unifiedScore, 82)
        val qTokens = tokenize(query)
        val cTokens = tokenize(candidate)
        if (qTokens.isEmpty() || cTokens.isEmpty()) return unifiedScore
        val overlap = qTokens.intersect(cTokens).size
        return maxOf(unifiedScore, ((overlap * 100) / qTokens.size.coerceAtLeast(1)).coerceAtMost(79))
    }

    private fun decodeHtmlEntities(text: String): String = text
        .replace("&amp;", "&")
        .replace("&#038;", "&")
        .replace("&quot;", "\"")
        .replace("&#8217;", "'")
        .replace("&#039;", "'")
        .replace("&#8211;", "-")
        .replace("&#189;", "1/2")
        .replace("&frac12;", "1/2")
        .replace(Regex("<[^>]+>"), "")
        .trim()

    suspend fun searchAnime(query: String): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        try {
            val queries = UnifiedAnimeMerger.buildNormalizedSearchVariants(query)
            if (queries.isEmpty()) return@withContext emptyList()

            val articleRegex = Regex("<article[^>]*>(.*?)</article>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val titleRegex = Regex("<h2[^>]*class=[\"'][^\"']*entry-title[^\"']*[\"'][^>]*>(.*?)</h2>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val linkRegex = Regex("href=[\"'](https?://[^\"']*/(series|movies)/([^/\"']+)/?)[\"']", RegexOption.IGNORE_CASE)
            val imgRegex = Regex("<img[^>]+(?:data-src|data-lazy-src|src)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)

            for (q in queries) {
                val searchUrl = "$activeBaseUrl/?s=${URLEncoder.encode(q, "UTF-8")}"
                val html = fetchHtml(searchUrl)
                if (html.isBlank()) continue

                val results = mutableListOf<AnimeSaltItem>()
                val seenUrls = HashSet<String>()
                for (match in articleRegex.findAll(html)) {
                    val block = match.groupValues[1]
                    val linkMatch = linkRegex.find(block) ?: continue
                    val fullUrl = linkMatch.groupValues[1].trim()
                    val pathKind = linkMatch.groupValues[2].lowercase(Locale.US)
                    val slug = linkMatch.groupValues[3].trim()
                    if (fullUrl.isBlank() || !seenUrls.add(fullUrl)) continue

                    val titleRaw = titleRegex.find(block)?.groupValues?.getOrNull(1) ?: slug.replace("-", " ")
                    val title = decodeHtmlEntities(titleRaw).ifBlank { slug.replace("-", " ") }
                    val rawImg = imgRegex.find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                    val imgUrl = when {
                        rawImg.startsWith("//") -> "https:$rawImg"
                        rawImg.startsWith("/") -> "$activeBaseUrl$rawImg"
                        rawImg.startsWith("http") -> rawImg
                        else -> ""
                    }
                    val isMov = pathKind == "movies"
                    targetCache.putIfAbsent(
                        cleanTitle(title).lowercase(Locale.US),
                        WatchWorldMediaTarget(slug = slug, isMoviePath = isMov)
                    )
                    results.add(
                        AnimeSaltItem(
                            id = slug,
                            title = title,
                            imageUrl = imgUrl,
                            url = fullUrl,
                            type = if (isMov) "MOVIE" else "SERIES"
                        )
                    )
                }
                if (results.isNotEmpty()) return@withContext results
            }
            emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun findMediaTarget(rawTitle: String, preferMovie: Boolean = false): WatchWorldMediaTarget? {
        val cleaned = cleanTitle(rawTitle)
        if (cleaned.isBlank()) return null
        val cacheKey = "${cleaned.lowercase(Locale.US)}|$preferMovie"
        targetCache[cacheKey]?.let { cached ->
            if (cached.slug.isNotBlank()) return cached
        }

        val queriesToTry = UnifiedAnimeMerger.buildNormalizedSearchVariants(rawTitle).take(4)

        val articleRegex = Regex("<article[^>]*>(.*?)</article>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val titleRegex = Regex("<h2[^>]*class=[\"'][^\"']*entry-title[^\"']*[\"'][^>]*>(.*?)</h2>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val pathSlugRegex = Regex("href=[\"']https?://[^\"']*/(series|movies)/([^/\"']+)/?[\"']", RegexOption.IGNORE_CASE)

        var bestTarget: WatchWorldMediaTarget? = null
        var bestScore = 0

        for (q in queriesToTry) {
            val searchUrl = "$activeBaseUrl/?s=${URLEncoder.encode(q, "UTF-8")}"
            val html = fetchHtml(searchUrl)
            if (html.isBlank()) continue

            for (match in articleRegex.findAll(html)) {
                val block = match.groupValues[1]
                val pathMatch = pathSlugRegex.find(block) ?: continue
                val kind = pathMatch.groupValues[1].lowercase(Locale.US)
                val slug = pathMatch.groupValues[2].trim()
                val isMov = kind == "movies"

                val titleRaw = titleRegex.find(block)?.groupValues?.getOrNull(1) ?: slug.replace("-", " ")
                val title = decodeHtmlEntities(titleRaw)
                var score = maxOf(
                    matchScore(cleaned, title),
                    matchScore(cleaned, slug.replace("-", " ")),
                    matchScore(q, title),
                    matchScore(q, slug.replace("-", " "))
                )
                if (preferMovie && isMov) score += 8
                if (score > bestScore) {
                    bestScore = score
                    bestTarget = WatchWorldMediaTarget(slug = slug, isMoviePath = isMov)
                }
            }
            if (bestScore >= 75) break
        }

        val accepted = if (bestScore >= 55) bestTarget else null
        if (accepted != null) {
            targetCache[cacheKey] = accepted
        }
        return accepted
    }

    suspend fun fetchAnimeDetails(seriesUrl: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        try {
            val cleanUrl = seriesUrl.trim()
            if (!isSafeHttpUrl(cleanUrl)) return@withContext null
            val html = fetchHtml(cleanUrl, referer = "$activeBaseUrl/")
            if (html.isBlank()) return@withContext null

            val isMov = cleanUrl.contains("/movies/", ignoreCase = true)
            val slug = cleanUrl.trimEnd('/').substringAfterLast('/').ifBlank { "watchworld" }
            val titleRaw = Regex("<h1[^>]*>(.*?)</h1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)
                ?: slug.replace("-", " ")
            val title = decodeHtmlEntities(titleRaw).ifBlank { slug.replace("-", " ") }

            val episodes = mutableListOf<AnimeSaltEpisode>()
            val seenEpKeys = HashSet<Pair<Int, Int>>()

            if (isMov) {
                episodes.add(
                    AnimeSaltEpisode(
                        number = "1",
                        title = "Full Movie",
                        url = cleanUrl,
                        imageUrl = "",
                        seasonNumber = 1
                    )
                )
            } else {
                val epLinkRegex = Regex(
                    """href=["'](https?://[^"']*/episode/[^"']*?(\d+)[xX](\d+)[^"']*)["']""",
                    RegexOption.IGNORE_CASE
                )
                for (m in epLinkRegex.findAll(html)) {
                    val epUrl = m.groupValues[1].trim()
                    val sNum = m.groupValues[2].toIntOrNull()?.coerceIn(1, 50) ?: 1
                    val eNum = m.groupValues[3].toIntOrNull()?.coerceIn(1, 2000) ?: continue
                    if (!seenEpKeys.add(sNum to eNum)) continue
                    episodes.add(
                        AnimeSaltEpisode(
                            number = eNum.toString(),
                            title = "Episode $eNum",
                            url = epUrl,
                            imageUrl = "",
                            seasonNumber = sNum
                        )
                    )
                }
            }

            if (episodes.isEmpty()) return@withContext null

            val sortedEps = episodes.sortedWith(
                compareBy<AnimeSaltEpisode> { it.seasonNumber }
                    .thenBy { it.number.toIntOrNull() ?: 1 }
            )
            val seasons = sortedEps.map { it.seasonNumber }.distinct().sorted()
            AnimeSaltDetails(
                id = slug,
                title = title,
                imageUrl = "",
                synopsis = "",
                type = if (isMov) "MOVIE" else "SERIES",
                year = "",
                duration = "",
                genres = emptyList(),
                languages = listOf("Hindi", "English", "Japanese"),
                totalSeasons = seasons.size.coerceAtLeast(1),
                totalEpisodes = sortedEps.size,
                episodes = sortedEps,
                availableSeasons = seasons,
                relatedItems = emptyList(),
                seriesUrl = cleanUrl
            )
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun fetchAnimeDetailsByTitle(
        animeTitle: String,
        altTitles: List<String> = emptyList(),
        isMovieHint: Boolean = false
    ): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val candidates = (listOf(animeTitle) + altTitles)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.US) }
            .take(3)
        for (titleVariant in candidates) {
            val target = findMediaTarget(titleVariant, preferMovie = isMovieHint) ?: continue
            val pathKind = if (target.isMoviePath) "movies" else "series"
            val url = "$activeBaseUrl/$pathKind/${target.slug}/"
            val details = fetchAnimeDetails(url)
            if (details != null && details.episodes.isNotEmpty()) {
                return@withContext details
            }
        }
        null
    }

    suspend fun fetchServersFromEpisodeUrl(episodeUrl: String): List<AnimeSaltServer> = withContext(Dispatchers.IO) {
        if (!isSafeHttpUrl(episodeUrl)) return@withContext emptyList()
        val html = fetchHtml(episodeUrl, referer = "$activeBaseUrl/")
        if (html.isBlank()) return@withContext emptyList()
        extractServersFromEpisodeHtml(html, episodeUrl)
    }

    suspend fun fetchServersForEpisode(
        animeTitle: String,
        seasonNumber: Int,
        episodeNumber: Int,
        isMovie: Boolean = false
    ): List<AnimeSaltServer> = withContext(Dispatchers.IO) {
        if (animeTitle.isBlank()) return@withContext emptyList()
        val baseAnime = animeTitle.substringBefore("•").trim()
        val target = findMediaTarget(baseAnime, preferMovie = isMovie) ?: return@withContext emptyList()
        val slug = target.slug

        val candidatePages = if (target.isMoviePath || isMovie) {
            listOf(
                "$activeBaseUrl/movies/$slug/" to "$activeBaseUrl/",
                "$activeBaseUrl/episode/$slug-${seasonNumber}x$episodeNumber/" to "$activeBaseUrl/series/$slug/",
                "$activeBaseUrl/series/$slug/" to "$activeBaseUrl/"
            )
        } else {
            listOf(
                "$activeBaseUrl/episode/$slug-${seasonNumber}x$episodeNumber/" to "$activeBaseUrl/series/$slug/",
                "$activeBaseUrl/movies/$slug/" to "$activeBaseUrl/"
            )
        }

        var html = ""
        var activePageUrl = "$activeBaseUrl/"
        for ((pageUrl, refUrl) in candidatePages) {
            val fetched = fetchHtml(pageUrl, referer = refUrl)
            if (fetched.contains("<iframe", ignoreCase = true) ||
                fetched.contains("trembed=", ignoreCase = true) ||
                fetched.contains("/video/", ignoreCase = true)
            ) {
                html = fetched
                activePageUrl = pageUrl
                break
            }
        }
        if (html.isBlank()) return@withContext emptyList()
        extractServersFromEpisodeHtml(html, activePageUrl)
    }

    private fun extractServersFromEpisodeHtml(html: String, activePageUrl: String): List<AnimeSaltServer> {
        val pageOrigin = runCatching {
            val u = URL(activePageUrl)
            "${u.protocol}://${u.host}"
        }.getOrDefault(activeBaseUrl).ifBlank { activeBaseUrl }

        val iframeRegex = Regex(
            "<iframe[^>]+(?:data-litespeed-src|data-lazy-src|data-original|data-src|src)=[\"']([^\"']+)[\"']",
            RegexOption.IGNORE_CASE
        )

        fun normalizeCandidateUrl(raw: String): String {
            val cleaned = raw.trim().replace("\\/", "/").replace("&amp;", "&")
            return when {
                cleaned.startsWith("http://") || cleaned.startsWith("https://") -> cleaned
                cleaned.startsWith("//") -> "https:$cleaned"
                cleaned.startsWith("/") -> "$pageOrigin$cleaned"
                cleaned.startsWith("?") -> "$pageOrigin/$cleaned"
                else -> ""
            }
        }

        val directUrls = LinkedHashSet<String>()
        val trembedQueue = LinkedHashSet<String>()

        val unescapedHtml = html.replace("\\/", "/").replace("&amp;", "&")
        iframeRegex.findAll(unescapedHtml).forEach { m ->
            val u = normalizeCandidateUrl(m.groupValues[1])
            if (u.isNotBlank()) {
                if (u.contains("trembed=", ignoreCase = true)) {
                    trembedQueue.add(u)
                } else {
                    directUrls.add(u)
                }
            }
        }

        Regex("""(?:https?://[^"'\s<>\\]+|/?)\?trembed=\d+[^"'\s<>\\]*""").findAll(unescapedHtml).forEach { m ->
            val u = normalizeCandidateUrl(m.value)
            if (u.isNotBlank()) trembedQueue.add(u)
        }

        Regex("""(?:https?:)?//[^"'\s<>\\]+/video/[A-Za-z0-9_-]{8,}""").findAll(unescapedHtml).forEach { m ->
            val u = normalizeCandidateUrl(m.value)
            if (u.isNotBlank()) directUrls.add(u)
        }

        if (trembedQueue.isNotEmpty()) {
            for (tUrl in trembedQueue.take(4)) {
                val tHtml = fetchHtml(tUrl, referer = activePageUrl).replace("\\/", "/").replace("&amp;", "&")
                if (tHtml.isBlank()) continue
                iframeRegex.findAll(tHtml).forEach { m ->
                    val inner = normalizeCandidateUrl(m.groupValues[1])
                    if (inner.isNotBlank() && !inner.contains("trembed=", ignoreCase = true)) {
                        directUrls.add(inner)
                    }
                }
                Regex("""(?:https?:)?//[^"'\s<>\\]+/video/[A-Za-z0-9_-]{8,}""").findAll(tHtml).forEach { m ->
                    val inner = normalizeCandidateUrl(m.value)
                    if (inner.isNotBlank()) directUrls.add(inner)
                }
            }
        }

        val rawUrls = directUrls
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .filterNot {
                it.contains("facebook", true) ||
                    it.contains("disqus", true) ||
                    it.contains("doubleclick", true) ||
                    it.contains("googletagmanager", true) ||
                    AnimeStreamResolver.isBlockedLandingPageUrl(it)
            }
            .distinct()
            .toList()

        if (rawUrls.isEmpty()) return emptyList()

        val sorted = rawUrls.sortedByDescending {
            it.contains("zephyrix", ignoreCase = true) ||
                it.contains("zephyrflick", ignoreCase = true) ||
                it.contains("/video/", ignoreCase = true)
        }
        var zCount = 0
        var otherCount = 0
        return sorted.map { u ->
            val isZephyr = u.contains("zephyrix", ignoreCase = true) ||
                u.contains("zephyrflick", ignoreCase = true) ||
                Regex("""https?://[^/]+/video/[A-Za-z0-9_-]{8,}""", RegexOption.IGNORE_CASE).containsMatchIn(u)
            val label = if (isZephyr) {
                zCount++
                if (zCount == 1) "Zephyrix" else "Zephyrix #$zCount"
            } else {
                otherCount++
                "Zephyrix #$otherCount"
            }
            AnimeSaltServer(
                name = label,
                embedUrl = u,
                language = "",
                sourceName = SOURCE_NAME
            )
        }
    }
}
