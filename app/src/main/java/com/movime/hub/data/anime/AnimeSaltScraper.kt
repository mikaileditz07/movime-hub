package com.movime.hub.data.anime

import android.net.Uri
import android.util.Base64
import com.movime.hub.model.isJunkOrWesternCartoon
import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Connection
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.util.Locale

data class AnimeSaltItem(
    val id: String,
    val title: String,
    val imageUrl: String,
    val url: String,
    val type: String = "SERIES",
    val year: String = "",
    val extraSourceUrls: List<String> = emptyList(),
    val availableLanguages: List<String> = emptyList()
)

data class AnimeSaltEpisode(
    val number: String,
    val title: String,
    val url: String,
    val imageUrl: String,
    val seasonNumber: Int = 1
)

data class AnimeSaltDetails(
    val id: String,
    val title: String,
    val imageUrl: String,
    val synopsis: String,
    val type: String,
    val year: String,
    val duration: String,
    val genres: List<String>,
    val languages: List<String>,
    val totalSeasons: Int,
    val totalEpisodes: Int,
    val episodes: List<AnimeSaltEpisode>,
    val availableSeasons: List<Int>,
    val relatedItems: List<AnimeSaltItem>,
    val seriesUrl: String = "",
    val postId: String = "",
    val extraSourceUrls: List<String> = emptyList()
)

data class AnimeSaltServer(
    val name: String,
    val embedUrl: String,
    val language: String = "",
    val sourceName: String = ""
)

data class AnimeSaltDownload(
    val quality: String,
    val language: String,
    val url: String
)

data class EpisodeMediaBundle(
    val servers: List<AnimeSaltServer>,
    val downloads: List<AnimeSaltDownload>
)

data class AnimeCategory(
    val title: String,
    val items: List<AnimeSaltItem>
)

class AnimeSaltScraper(
    private val baseUrlProvider: () -> String = { FALLBACK_BASE_URL }
) {
    companion object {
        const val SOURCE_NAME = "AnimeSalt"
        const val FALLBACK_BASE_URL = "https://animesalt.cx"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    }

    private val detailsCache = java.util.concurrent.ConcurrentHashMap<String, AnimeSaltDetails>()
    private val postIdBySeriesUrl = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val seasonEpisodesCache = java.util.concurrent.ConcurrentHashMap<String, List<AnimeSaltEpisode>>()
    private val genreItemsCache = java.util.concurrent.ConcurrentHashMap<String, List<AnimeSaltItem>>()
    private val documentCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Document>>()

    fun getCachedDetails(url: String): AnimeSaltDetails? = detailsCache[url.trim()]

    fun getCachedRelatedByTitle(cleanTitle: String): List<AnimeSaltItem> {
        val targetKey = UnifiedAnimeMerger.normalizeSeriesKey(cleanTitle)
        if (targetKey.isBlank()) return emptyList()
        return detailsCache.values.firstOrNull {
            UnifiedAnimeMerger.computeTitleMatchScore(cleanTitle, it.title) >= 75
        }?.relatedItems.orEmpty()
    }

    val activeBaseUrl: String
        get() = baseUrlProvider().trim().trimEnd('/').takeIf { isSafeHttpUrl(it) } ?: FALLBACK_BASE_URL

    fun matchesUrl(url: String, currentBaseUrl: String = activeBaseUrl): Boolean {
        val lower = url.lowercase(Locale.US)
        val baseHost = currentBaseUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
        return (baseHost.isNotBlank() && lower.contains(baseHost.lowercase(Locale.US))) ||
            lower.contains("animesalt.")
    }

    private fun fetchDocument(url: String, referer: String = "$activeBaseUrl/"): Document? {
        val cleanUrl = url.trim()
        if (!isSafeHttpUrl(cleanUrl)) return null
        val now = System.currentTimeMillis()
        documentCache[cleanUrl]?.let { (ts, cachedDoc) ->
            if (now - ts < 300_000L) return cachedDoc
        }
        for (attempt in 1..2) {
            try {
                val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(cleanUrl, referer)
                if (html.isNotBlank()) {
                    val parsed = Jsoup.parse(html, finalUrl.ifBlank { cleanUrl })
                    documentCache[cleanUrl] = now to parsed
                    return parsed
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun fetchSeasonAjax(postId: String, seasonNum: Int, refererUrl: String): Document? {
        return try {
            val docOrigin = runCatching {
                val u = java.net.URL(refererUrl)
                "${u.protocol}://${u.host}"
            }.getOrDefault(activeBaseUrl).ifBlank { activeBaseUrl }
            val ajaxUrl = "$docOrigin/wp-admin/admin-ajax.php"
            val html = AnimeStreamResolver.postFormIpv4(
                url = ajaxUrl,
                formFields = mapOf(
                    "action" to "action_select_season",
                    "season" to seasonNum.toString(),
                    "post" to postId
                ),
                referer = refererUrl,
                extraHeaders = mapOf("X-Requested-With" to "XMLHttpRequest")
            )
            if (html.isBlank() || html.trim() == "0") null else Jsoup.parse(html, docOrigin)
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun fetchHomePreviewItems(limit: Int = 12): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        try {
            val doc = fetchDocument(activeBaseUrl) ?: return@withContext emptyList()
            val articles = doc.select("article.post, li.post, .post-lst article, .post-lst li, .TPost")
            parseItemsFromElements(articles)
                .filterNot { isJunkOrWesternCartoon(it.title, it.url) || it.url.contains("/cartoon/", ignoreCase = true) }
                .take(limit)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    suspend fun fetchOfficialPoolByGenres(
        seriesUrl: String,
        genres: List<String>,
        isMovie: Boolean,
        limit: Int = 24
    ): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val combined = LinkedHashMap<String, AnimeSaltItem>()
        val cleanSeriesUrl = seriesUrl.trim()

        detailsCache[cleanSeriesUrl]?.relatedItems?.forEach { item ->
            if (item.url != cleanSeriesUrl &&
                !isJunkOrWesternCartoon(item.title, item.url) &&
                !item.url.contains("/cartoon/", ignoreCase = true)
            ) {
                combined[item.url] = item
            }
        }

        val genreSlugs = genres
            .map { g ->
                g.trim().lowercase(Locale.US)
                    .replace(Regex("""[^a-z0-9]+"""), "-")
                    .trim('-')
            }
            .filter { it.length >= 3 }
            .distinct()
            .take(2)

        val candidatePaths = buildList {
            // Never scrape /movies/ blindly because animesalt.cx/movies/ mixes Western kids cartoons & live-action films
            genreSlugs.forEach { slug ->
                add("$activeBaseUrl/category/genre/$slug/")
            }
            if (isEmpty()) add(activeBaseUrl)
        }.distinct()

        val fetchedLists = coroutineScope {
            candidatePaths.map { pathUrl ->
                async {
                    genreItemsCache[pathUrl] ?: run {
                        val doc = fetchDocument(pathUrl)
                        val parsed = if (doc != null) {
                            val articles = doc.select("article.post, li.post, .post-lst article, .post-lst li, .TPost")
                            parseItemsFromElements(articles).filterNot {
                                isJunkOrWesternCartoon(it.title, it.url) || it.url.contains("/cartoon/", ignoreCase = true)
                            }
                        } else {
                            emptyList()
                        }
                        if (parsed.isNotEmpty()) {
                            genreItemsCache[pathUrl] = parsed
                        }
                        parsed
                    }
                }
            }.awaitAll()
        }

        for (list in fetchedLists) {
            for (item in list) {
                if (item.url != cleanSeriesUrl &&
                    !isJunkOrWesternCartoon(item.title, item.url) &&
                    !item.url.contains("/cartoon/", ignoreCase = true)
                ) {
                    combined.putIfAbsent(item.url, item)
                }
                if (combined.size >= limit) break
            }
            if (combined.size >= limit) break
        }

        combined.values.take(limit).toList()
    }

    private fun resolveImage(el: Element?): String {
        if (el == null) return ""
        val candidates = listOf("data-src", "data-lazy-src", "data-original", "src")
        for (attr in candidates) {
            val raw = el.attr(attr).trim()
            if (raw.isNotEmpty() && !raw.startsWith("data:image")) {
                return when {
                    raw.startsWith("//") -> "https:$raw"
                    raw.startsWith("/") -> "$activeBaseUrl$raw"
                    else -> raw
                }
            }
        }
        return ""
    }

    private fun parseItemsFromElements(elements: List<Element>): List<AnimeSaltItem> {
        val list = mutableListOf<AnimeSaltItem>()
        val seenUrls = HashSet<String>()
        for (el in elements) {
            val linkEl = el.selectFirst("a.lnk-blk")
                ?: el.selectFirst("h2.entry-title a")
                ?: el.selectFirst("a[href]")
                ?: continue

            val rawUrl = linkEl.absUrl("href").ifBlank { linkEl.attr("href") }.trim()
            val url = when {
                rawUrl.startsWith("http") -> rawUrl
                rawUrl.startsWith("/") -> "$activeBaseUrl$rawUrl"
                else -> continue
            }
            if (url.isBlank() || !seenUrls.add(url)) continue
            if (!url.contains("/series/") && !url.contains("/movies/") && !url.contains("/cartoon/") && !url.contains("/episode/")) continue

            val title = (
                el.selectFirst(".entry-title, h2, h3, .title, .chart-title")?.text()
                    ?: linkEl.attr("title").ifBlank { linkEl.text() }
                ).trim()
            if (title.isBlank()) continue

            val imgEl = el.selectFirst("img")
            val imageUrl = resolveImage(imgEl)
            val year = el.selectFirst(".year, .Date")?.text()?.trim() ?: ""
            val type = if (url.contains("/movies/", ignoreCase = true) ||
                com.movime.hub.model.isMovieEntry(title, url, null)
            ) {
                "MOVIE"
            } else {
                "SERIES"
            }
            val id = url.trimEnd('/').substringAfterLast("/")

            list.add(
                AnimeSaltItem(
                    id = id,
                    title = title,
                    imageUrl = imageUrl,
                    url = url,
                    type = type,
                    year = year
                )
            )
        }
        return list
    }

    suspend fun searchAnime(query: String): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        try {
            val candidatesToTry = UnifiedAnimeMerger.buildNormalizedSearchVariants(query)
            for (q in candidatesToTry) {
                val encoded = URLEncoder.encode(q, "UTF-8")
                val doc = fetchDocument("$activeBaseUrl/?s=$encoded") ?: continue
                val articles = doc.select("article.post, li.post, .post-lst article, .post-lst li, .TPost, .result-item")
                val parsed = parseItemsFromElements(articles)
                if (parsed.isNotEmpty()) return@withContext parsed
            }
            emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun parseSeasonEpisode(slug: String, rawText: String, forcedSeason: Int? = null): Pair<Int, Int> {
        val sxeRegex = Regex("(\\d+)[xX](\\d+)")
        sxeRegex.find(slug)?.let {
            val s = forcedSeason ?: (it.groupValues[1].toIntOrNull() ?: 1)
            val e = it.groupValues[2].toIntOrNull() ?: 1
            return s to e
        }
        sxeRegex.find(rawText)?.let {
            val s = forcedSeason ?: (it.groupValues[1].toIntOrNull() ?: 1)
            val e = it.groupValues[2].toIntOrNull() ?: 1
            return s to e
        }
        val seRegex = Regex("[sS](\\d+)\\s*[eE](\\d+)")
        seRegex.find(rawText)?.let {
            val s = forcedSeason ?: (it.groupValues[1].toIntOrNull() ?: 1)
            val e = it.groupValues[2].toIntOrNull() ?: 1
            return s to e
        }
        val numRegex = Regex("(\\d+)$")
        val ep = numRegex.find(slug)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        return (forcedSeason ?: 1) to ep
    }

    private fun collectEpisodesFromDoc(
        doc: Document,
        epMap: MutableMap<Pair<Int, Int>, AnimeSaltEpisode>,
        forcedSeason: Int? = null,
        fallbackImageUrl: String = ""
    ) {
        val gridScoped = if (forcedSeason == null) {
            doc.select(
                "#episode_by_temp a[href*='/episode/'], ul#episode_by_temp a[href*='/episode/'], .episodes-lst a[href*='/episode/'], .TPostMv a[href*='/episode/']"
            )
        } else {
            null
        }
        val isExplicitEpisodeGrid = !gridScoped.isNullOrEmpty()
        val scopedElements = if (isExplicitEpisodeGrid) {
            gridScoped!!
        } else {
            doc.select("a[href*='/episode/']")
        }

        val docOrigin = runCatching {
            val u = java.net.URL(doc.location().ifBlank { activeBaseUrl })
            "${u.protocol}://${u.host}"
        }.getOrDefault(activeBaseUrl).ifBlank { activeBaseUrl }

        for (el in scopedElements) {
            // Only apply container exclusions when falling back to unscoped `a[href*='/episode/']`;
            // NEVER exclude `.widget` or `.owl-carousel` because Torofilm wraps `#episode_by_temp` inside `section.widget.widget_episodes`!
            if (!isExplicitEpisodeGrid && forcedSeason == null && el.parents().any { p ->
                    p.hasClass("related-posts") ||
                        p.tagName() == "aside" ||
                        p.tagName() == "footer" ||
                        p.tagName() == "nav"
                }
            ) {
                continue
            }
            val rawHref = el.absUrl("href").ifBlank { el.attr("href") }.trim()
            val epUrl = when {
                rawHref.startsWith("http") -> rawHref
                rawHref.startsWith("//") -> "https:$rawHref"
                rawHref.startsWith("/") -> "$docOrigin$rawHref"
                else -> rawHref
            }
            if (epUrl.isBlank() || !epUrl.startsWith("http")) continue
            val epSlug = epUrl.trimEnd('/').substringAfterLast('/', "")
            val rawText = el.text().trim().replace(Regex("\\s+"), " ")
            if (!isExplicitEpisodeGrid && forcedSeason == null && (
                    rawText.startsWith("first episode", ignoreCase = true) ||
                        rawText.startsWith("last episode", ignoreCase = true) ||
                        rawText.startsWith("latest episode", ignoreCase = true)
                    )
            ) {
                continue
            }
            val cardContainer = el.parents().firstOrNull { p ->
                p.tagName() == "article" || p.tagName() == "li"
            } ?: el.parent()
            val numEpiText = cardContainer?.selectFirst(".num-epi, .entry-title")?.text()?.trim().orEmpty()
            val (season, episode) = parseSeasonEpisode(epSlug, rawText.ifBlank { numEpiText }, forcedSeason)
            val key = season to episode
            if (!epMap.containsKey(key)) {
                val img = resolveImage(cardContainer?.selectFirst("img")).ifBlank { fallbackImageUrl }
                epMap[key] = AnimeSaltEpisode(
                    number = episode.toString(),
                    title = "Episode $episode",
                    url = epUrl,
                    imageUrl = img,
                    seasonNumber = season
                )
            }
        }
    }

    suspend fun fetchAnimeDetails(url: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val cleanUrl = url.trim()
        detailsCache[cleanUrl]?.let { return@withContext it }

        try {
            var effectiveSeriesUrl = cleanUrl
            var initialDoc = fetchDocument(cleanUrl)
            var directEpisodeFallbackUrl = ""

            // If caller passed an `/episode/slug-1x1/` link (e.g. from "Latest Releases" on Home),
            // resolve its parent `/series/slug/` page so all seasons and episodes load cleanly!
            if (cleanUrl.contains("/episode/", ignoreCase = true)) {
                directEpisodeFallbackUrl = cleanUrl
                val breadcrumbSeriesUrl = initialDoc
                    ?.select("a[href*='/series/']")
                    ?.mapNotNull { a -> a.absUrl("href").ifBlank { a.attr("href") }.trim().takeIf { it.contains("/series/") } }
                    ?.firstOrNull()
                val derivedSeriesUrl = cleanUrl.replace(
                    Regex("""/episode/([^/?#]+?)-\d+[xX]\d+/?$""", RegexOption.IGNORE_CASE),
                    "/series/$1/"
                ).takeIf { it != cleanUrl && it.contains("/series/") }

                val candidateSeriesUrl = breadcrumbSeriesUrl ?: derivedSeriesUrl
                if (!candidateSeriesUrl.isNullOrBlank()) {
                    val seriesDoc = fetchDocument(candidateSeriesUrl)
                    if (seriesDoc != null) {
                        initialDoc = seriesDoc
                        effectiveSeriesUrl = candidateSeriesUrl
                    }
                }
            }

            val doc = initialDoc ?: return@withContext null
            val docOrigin = runCatching {
                val u = java.net.URL(doc.location().ifBlank { effectiveSeriesUrl })
                "${u.protocol}://${u.host}"
            }.getOrDefault(activeBaseUrl).ifBlank { activeBaseUrl }

            val title = (
                doc.selectFirst("h1.entry-title, h1.Title, h1")?.text()
                    ?: doc.title().substringBefore(" - ")
                ).trim()

            val posterEl = doc.selectFirst(".post-thumbnail img, .poster img, .TPostBg img, .Image img, article img")
            val imageUrl = resolveImage(posterEl).ifBlank {
                doc.selectFirst("meta[property=og:image]")?.attr("content")?.trim() ?: ""
            }

            val synopsis = doc.selectFirst(".description p, .entry-content p")?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: "Stream $title directly in high definition."

            val genres = doc.select("a[href*=/category/genre/], a[href*=/genre/], .genres a")
                .map { it.text().trim() }
                .filter { it.isNotBlank() }
                .distinct()

            val languages = doc.select("a[href*=/category/language/], a[href*=/language/]")
                .map { it.text().trim() }
                .filter { it.isNotBlank() }
                .distinct()

            val pageText = doc.text()
            val yearMatch = Regex("""\b(19\d{2}|20\d{2})\b""").find(pageText)?.value ?: ""
            val durationMatch = Regex("""\b(\d+\s*min)\b""", RegexOption.IGNORE_CASE).find(pageText)?.value ?: "24 min"

            val epMap = linkedMapOf<Pair<Int, Int>, AnimeSaltEpisode>()

            // 1) Parse episodes present in the initial HTML document
            collectEpisodesFromDoc(
                doc = doc,
                epMap = epMap,
                forcedSeason = null,
                fallbackImageUrl = imageUrl
            )

            val seasonBtns = doc.select(".season-btn[data-post][data-season], [data-post][data-season]")
            val buttonPairs = seasonBtns.mapNotNull { btn ->
                val pId = btn.attr("data-post").trim()
                val sNum = btn.attr("data-season").trim().toIntOrNull()
                if (pId.isNotBlank() && sNum != null) pId to sNum else null
            }.distinct()

            // Remove any stray single-episode season where Episode 1 is missing (e.g. a "Last Episode: 2x12" or "2x13" link)
            // so Season 2 is NEVER falsely treated as already loaded!
            if (buttonPairs.size > 1 && epMap.isNotEmpty()) {
                val groupedBySeason = epMap.entries.groupBy { it.key.first }
                val primaryHtmlSeason = groupedBySeason.maxByOrNull { it.value.size }?.key ?: 1
                for ((sNum, entries) in groupedBySeason) {
                    val hasEp1 = entries.any { it.key.second == 1 }
                    if (sNum != primaryHtmlSeason && (!hasEp1 || entries.size <= 1)) {
                        entries.forEach { epMap.remove(it.key) }
                    }
                }
            }

            val detectedPostId = buttonPairs.firstOrNull()?.first.orEmpty().ifBlank {
                Regex("""\bpostid-(\d+)\b""").find(doc.selectFirst("body")?.className().orEmpty())
                    ?.groupValues?.getOrNull(1).orEmpty()
            }
            if (detectedPostId.isNotBlank()) {
                postIdBySeriesUrl[effectiveSeriesUrl] = detectedPostId
                postIdBySeriesUrl[cleanUrl] = detectedPostId
            }

            // 2) Eagerly fetch missing seasons via parallel AJAX when the anime has <= 4 seasons (e.g. Solo Leveling, Wind Breaker).
            val ajaxCandidates = if (buttonPairs.isNotEmpty()) {
                buttonPairs
            } else if (epMap.isEmpty() && detectedPostId.isNotBlank()) {
                listOf(detectedPostId to 1)
            } else {
                emptyList()
            }

            if (ajaxCandidates.isNotEmpty()) {
                val fullyLoadedSeasons = epMap.keys
                    .groupBy { it.first }
                    .filter { (_, keys) -> keys.size > 1 && keys.any { it.second == 1 } }
                    .keys

                val pairsToEagerFetch = when {
                    epMap.isEmpty() -> ajaxCandidates.take(2)
                    ajaxCandidates.size <= 4 -> ajaxCandidates.filter { it.second !in fullyLoadedSeasons }
                    else -> emptyList()
                }

                if (pairsToEagerFetch.isNotEmpty()) {
                    val ajaxDocs = coroutineScope {
                        pairsToEagerFetch.map { (pId, sNum) ->
                            async {
                                sNum to fetchSeasonAjax(pId, sNum, effectiveSeriesUrl)
                            }
                        }.awaitAll()
                    }
                    for ((sNum, ajaxDoc) in ajaxDocs) {
                        if (ajaxDoc != null) {
                            collectEpisodesFromDoc(
                                doc = ajaxDoc,
                                epMap = epMap,
                                forcedSeason = sNum,
                                fallbackImageUrl = imageUrl
                            )
                        }
                    }
                }
            }

            if (directEpisodeFallbackUrl.isNotBlank() && epMap.isEmpty()) {
                val epSlug = directEpisodeFallbackUrl.trimEnd('/').substringAfterLast('/', "")
                val (sNum, eNum) = parseSeasonEpisode(epSlug, "", null)
                epMap[sNum to eNum] = AnimeSaltEpisode(
                    number = eNum.toString(),
                    title = "Episode $eNum",
                    url = directEpisodeFallbackUrl,
                    imageUrl = imageUrl,
                    seasonNumber = sNum
                )
            }

            val allEpisodes = epMap.values
                .sortedWith(compareBy<AnimeSaltEpisode> { it.seasonNumber }.thenBy { it.number.toIntOrNull() ?: 1 })
                .toMutableList()

            // Cache already-loaded complete seasons for instant dropdown switching
            allEpisodes.groupBy { it.seasonNumber }.forEach { (sNum, eps) ->
                val isCompleteSeason = eps.size > 1 || (eps.size == 1 && eps.first().number == "1")
                if (eps.isNotEmpty() && isCompleteSeason) {
                    seasonEpisodesCache["${effectiveSeriesUrl}__$sNum"] = eps
                    seasonEpisodesCache["${cleanUrl}__$sNum"] = eps
                }
            }

            val isMovie = effectiveSeriesUrl.contains("/movies/", ignoreCase = true) ||
                cleanUrl.contains("/movies/", ignoreCase = true) ||
                (allEpisodes.isEmpty() && buttonPairs.isEmpty() && !effectiveSeriesUrl.contains("/series/", ignoreCase = true))
            if (allEpisodes.isEmpty() && (isMovie || directEpisodeFallbackUrl.isNotBlank())) {
                val fallbackPlaybackUrl = when {
                    directEpisodeFallbackUrl.isNotBlank() -> directEpisodeFallbackUrl
                    else -> effectiveSeriesUrl
                }
                allEpisodes.add(
                    AnimeSaltEpisode(
                        number = "1",
                        title = if (isMovie) "$title (Full Movie)" else "Episode 1",
                        url = fallbackPlaybackUrl,
                        imageUrl = imageUrl,
                        seasonNumber = 1
                    )
                )
            }

            val availableSeasons = (allEpisodes.map { it.seasonNumber } + buttonPairs.map { it.second })
                .distinct()
                .sorted()
                .ifEmpty { listOf(1) }

            val relatedArticles = doc.select(".related-posts article, .owl-carousel article, aside article, .post-lst article")
            val relatedItems = parseItemsFromElements(relatedArticles)
                .filter {
                    it.url != effectiveSeriesUrl &&
                        it.url != cleanUrl &&
                        !isJunkOrWesternCartoon(it.title, it.url) &&
                        !it.url.contains("/cartoon/", ignoreCase = true)
                }
                .take(20)

            AnimeSaltDetails(
                id = effectiveSeriesUrl.trimEnd('/').substringAfterLast("/"),
                title = title,
                imageUrl = imageUrl,
                synopsis = synopsis,
                type = if (isMovie) "MOVIE" else "SERIES",
                year = yearMatch,
                duration = durationMatch,
                genres = genres,
                languages = languages,
                totalSeasons = availableSeasons.size,
                totalEpisodes = allEpisodes.size,
                episodes = allEpisodes,
                availableSeasons = availableSeasons,
                relatedItems = relatedItems,
                seriesUrl = effectiveSeriesUrl,
                postId = detectedPostId
            ).also { details ->
                detailsCache[cleanUrl] = details
                detailsCache[effectiveSeriesUrl] = details
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Loads a specific season's episodes on demand via a single fast `action_select_season` AJAX POST
     * when the user switches to Season 2..22 in the season dropdown.
     */
    suspend fun fetchSeasonEpisodesOnDemand(
        seriesUrl: String,
        seasonNum: Int
    ): List<AnimeSaltEpisode> = withContext(Dispatchers.IO) {
        val cleanUrl = seriesUrl.trim()
        if (cleanUrl.isBlank() || !matchesUrl(cleanUrl)) return@withContext emptyList()

        val cacheKey = "${cleanUrl}__$seasonNum"
        seasonEpisodesCache[cacheKey]?.let { cached ->
            val isComplete = cached.size > 1 || (cached.size == 1 && cached.first().number == "1")
            if (cached.isNotEmpty() && isComplete) return@withContext cached
        }

        var postId = postIdBySeriesUrl[cleanUrl].orEmpty()
        var fallbackPoster = detailsCache[cleanUrl]?.imageUrl.orEmpty()

        if (postId.isBlank()) {
            val doc = fetchDocument(cleanUrl)
            if (doc != null) {
                postId = doc.selectFirst(".season-btn[data-post], [data-post][data-season]")?.attr("data-post")?.trim().orEmpty()
                if (postId.isNotBlank()) {
                    postIdBySeriesUrl[cleanUrl] = postId
                }
                if (fallbackPoster.isBlank()) {
                    fallbackPoster = resolveImage(doc.selectFirst(".post-thumbnail img, .poster img, article img"))
                }
            }
        }
        if (postId.isBlank()) return@withContext emptyList()

        val ajaxDoc = fetchSeasonAjax(postId, seasonNum, cleanUrl) ?: return@withContext emptyList()
        val epMap = linkedMapOf<Pair<Int, Int>, AnimeSaltEpisode>()
        collectEpisodesFromDoc(ajaxDoc, epMap, forcedSeason = seasonNum, fallbackImageUrl = fallbackPoster)
        val loaded = epMap.values
            .sortedBy { it.number.toIntOrNull() ?: 1 }
            .toList()
        if (loaded.isNotEmpty()) {
            seasonEpisodesCache[cacheKey] = loaded
        }
        loaded
    }

    private fun extractIframeSrc(el: Element): String {
        val attrs = listOf("data-litespeed-src", "data-lazy-src", "data-original", "data-src", "src")
        for (attr in attrs) {
            val v = el.attr(attr).trim()
            if (v.isNotBlank() &&
                !v.startsWith("about:", ignoreCase = true) &&
                !v.startsWith("javascript:", ignoreCase = true) &&
                !v.startsWith("data:", ignoreCase = true)
            ) {
                return v
            }
        }
        return ""
    }

    private fun addNormalizedPlayerServer(
        rawUrl: String,
        fallbackIndex: Int,
        servers: MutableList<AnimeSaltServer>,
        downloads: MutableList<AnimeSaltDownload>,
        trembedQueue: MutableSet<String>,
        baseOrigin: String = activeBaseUrl
    ) {
        if (rawUrl.isBlank()) return
        if (rawUrl.contains("player.php?data=", ignoreCase = true)) {
            val encoded = runCatching { Uri.parse(rawUrl).getQueryParameter("data") }.getOrNull()
                ?: rawUrl.substringAfter("data=").substringBefore("&").substringBefore("\"")
            decodeBase64PlayerData(encoded, servers, downloads)
            return
        }

        val cleanBase = baseOrigin.trimEnd('/').ifBlank { activeBaseUrl }
        val normalizedUrl = when {
            rawUrl.startsWith("//") -> "https:$rawUrl"
            rawUrl.startsWith("/") -> "$cleanBase$rawUrl"
            rawUrl.startsWith("?") -> "$cleanBase/$rawUrl"
            else -> rawUrl
        }.replace("&amp;", "&")

        if (!normalizedUrl.startsWith("http") || normalizedUrl.contains("googletagmanager")) {
            return
        }

        // If this is a Torofilm ?trembed= wrapper page, queue it for unwrapping into its inner Ravok/Zephyrix iframe
        if (normalizedUrl.contains("trembed=", ignoreCase = true)) {
            trembedQueue.add(normalizedUrl)
            return
        }

        if (AnimeStreamResolver.isBlockedLandingPageUrl(normalizedUrl)) {
            return
        }

        val name = when {
            normalizedUrl.contains("ravok", ignoreCase = true) ||
                normalizedUrl.contains("ascdn", ignoreCase = true) ||
                normalizedUrl.contains("as-cdn", ignoreCase = true) ||
                normalizedUrl.contains("zephyrflick", ignoreCase = true) -> "Ravok"
            normalizedUrl.contains("cybervynx", ignoreCase = true) ||
                normalizedUrl.contains("smoothpre", ignoreCase = true) -> "Cybervynx"
            else -> "Server $fallbackIndex"
        }
        servers.add(
            AnimeSaltServer(
                name = name,
                embedUrl = normalizedUrl,
                sourceName = SOURCE_NAME
            )
        )
    }

    suspend fun fetchEpisodeMedia(episodeUrl: String): EpisodeMediaBundle = withContext(Dispatchers.IO) {
        val servers = mutableListOf<AnimeSaltServer>()
        val downloads = mutableListOf<AnimeSaltDownload>()
        try {
            val normalizedEpisodeUrl = if (episodeUrl.contains("/series/", ignoreCase = true)) {
                val origin = runCatching {
                    val u = java.net.URL(episodeUrl)
                    "${u.protocol}://${u.host}"
                }.getOrDefault(activeBaseUrl)
                val seriesSlug = episodeUrl.trimEnd('/').substringAfterLast('/')
                "$origin/episode/$seriesSlug-1x1/"
            } else {
                episodeUrl
            }
            val doc = fetchDocument(normalizedEpisodeUrl)
                ?: return@withContext EpisodeMediaBundle(emptyList(), emptyList())
            val docOrigin = runCatching {
                val u = java.net.URL(doc.location().ifBlank { normalizedEpisodeUrl })
                "${u.protocol}://${u.host}"
            }.getOrDefault(activeBaseUrl).ifBlank { activeBaseUrl }

            val iframes = doc.select(
                "#aa-options iframe, [id*=options] iframe, .video-player iframe, .TPlayer iframe, .TPlayerTb iframe, iframe[src*=player.php], iframe[data-src*=player.php], iframe[src*=/video/], iframe[data-src*=/video/], iframe"
            )
            val trembedQueue = LinkedHashSet<String>()

            iframes.forEachIndexed { idx, el ->
                val rawUrl = extractIframeSrc(el)
                addNormalizedPlayerServer(rawUrl, idx + 1, servers, downloads, trembedQueue, docOrigin)
            }

            // Also scan raw HTML for any player.php?data=, ?trembed=, or direct FirePlayer /video/{hash} embeds
            val htmlRaw = doc.html()
            val unescapedHtml = htmlRaw.replace("\\/", "/").replace("&amp;", "&")

            Regex("""player\.php\?data=([A-Za-z0-9+/=_%\-]+)""").findAll(unescapedHtml).forEach { match ->
                decodeBase64PlayerData(match.groupValues[1], servers, downloads)
            }

            Regex("""(?:https?://[^"'\s<>\\]+|/?)\?trembed=\d+[^"'\s<>\\]*""").findAll(unescapedHtml).forEach { match ->
                val rawT = match.value.trim()
                val fullT = when {
                    rawT.startsWith("http") -> rawT
                    rawT.startsWith("/") -> "$docOrigin$rawT"
                    rawT.startsWith("?") -> "$docOrigin/$rawT"
                    else -> "$docOrigin/$rawT"
                }
                trembedQueue.add(fullT)
            }

            if (trembedQueue.isEmpty()) {
                val tridMatch = Regex("""\btrid=(\d+)""").find(unescapedHtml)?.groupValues?.getOrNull(1)
                    ?: Regex("""\bpostid-(\d+)\b""").find(doc.selectFirst("body")?.className().orEmpty())?.groupValues?.getOrNull(1)
                    ?: doc.selectFirst("[data-post]")?.attr("data-post")?.trim()
                if (!tridMatch.isNullOrBlank()) {
                    val isMov = normalizedEpisodeUrl.contains("/movies/", ignoreCase = true)
                    val trType = if (isMov) 1 else 2
                    trembedQueue.add("$docOrigin/?trembed=0&trid=$tridMatch&trtype=$trType")
                    trembedQueue.add("$docOrigin/?trembed=1&trid=$tridMatch&trtype=$trType")
                }
            }

            // Always unwrap Torofilm ?trembed= wrapper pages in parallel to get the inner Ravok / Zephyrix / video player URLs
            if (trembedQueue.isNotEmpty()) {
                val trembedDocs = coroutineScope {
                    trembedQueue.take(4).map { tUrl ->
                        async {
                            fetchDocument(tUrl, referer = normalizedEpisodeUrl)
                        }
                    }.awaitAll().filterNotNull()
                }
                val dummyQueue = LinkedHashSet<String>()
                for (tDoc in trembedDocs) {
                    tDoc.select("iframe").forEachIndexed { idx, el ->
                        val innerUrl = extractIframeSrc(el)
                        addNormalizedPlayerServer(innerUrl, idx + 1, servers, downloads, dummyQueue, docOrigin)
                    }
                    val tHtml = tDoc.html().replace("\\/", "/").replace("&amp;", "&")
                    Regex("""player\.php\?data=([A-Za-z0-9+/=_%\-]+)""").findAll(tHtml).forEach { match ->
                        decodeBase64PlayerData(match.groupValues[1], servers, downloads)
                    }
                    Regex("""(?:https?:)?//[^"'\s<>\\]+/video/[A-Za-z0-9_-]{8,}""").findAll(tHtml).forEach { match ->
                        val vUrl = match.value.trim().let { if (it.startsWith("//")) "https:$it" else it }
                        addNormalizedPlayerServer(vUrl, servers.size + 1, servers, downloads, dummyQueue, docOrigin)
                    }
                }
            }

            // Always scan episode raw HTML for direct FirePlayer /video/{hash} URLs so Ravok is never missed
            Regex("""(?:https?:)?//[^"'\s<>\\]+/video/[A-Za-z0-9_-]{8,}""").findAll(unescapedHtml).forEach { match ->
                val videoUrl = match.value.trim().let { if (it.startsWith("//")) "https:$it" else it }
                if (!AnimeStreamResolver.isBlockedLandingPageUrl(videoUrl)) {
                    val isRavok = videoUrl.contains("as-cdn", true) ||
                        videoUrl.contains("ascdn", true) ||
                        videoUrl.contains("zephyrflick", true) ||
                        videoUrl.contains("ravok", true)
                    servers.add(
                        AnimeSaltServer(
                            name = if (isRavok) "Ravok" else "Server",
                            embedUrl = videoUrl,
                            sourceName = SOURCE_NAME
                        )
                    )
                }
            }

            val seenDl = HashSet<String>()
            val rows = doc.select("tr:has(a[href*='trdownload='])")
            for (row in rows) {
                val linkEl = row.selectFirst("a[href*='trdownload=']") ?: continue
                val dlUrl = linkEl.absUrl("href").ifBlank { linkEl.attr("href") }.trim()
                if (dlUrl.isBlank() || !seenDl.add(dlUrl)) continue

                val qualityCell = row.select("td").firstOrNull { td ->
                    td.selectFirst("a") == null && td.text().contains(Regex("\\d{3,4}p", RegexOption.IGNORE_CASE))
                }
                val quality = qualityCell?.text()?.trim()?.takeIf { it.isNotBlank() }
                    ?: "Option ${downloads.size + 1}"
                downloads.add(
                    AnimeSaltDownload(
                        quality = quality,
                        language = "",
                        url = dlUrl
                    )
                )
            }
        } catch (_: Throwable) {
        }
        EpisodeMediaBundle(
            servers = servers.distinctBy { it.embedUrl },
            downloads = downloads.distinctBy { it.url }
        )
    }

    private fun decodeBase64PlayerData(
        rawB64: String,
        servers: MutableList<AnimeSaltServer>,
        downloads: MutableList<AnimeSaltDownload>
    ) {
        try {
            val cleaned = try {
                java.net.URLDecoder.decode(rawB64, "UTF-8")
            } catch (_: Throwable) {
                rawB64
            }.trim()
            val decodedBytes = try {
                Base64.decode(cleaned, Base64.DEFAULT)
            } catch (_: Throwable) {
                Base64.decode(cleaned, Base64.URL_SAFE)
            }
            val jsonStr = String(decodedBytes, Charsets.UTF_8).trim()

            if (jsonStr.startsWith("[")) {
                val arr = JSONArray(jsonStr)
                for (i in 0 until arr.length()) {
                    parsePlayerSlotObject(arr.optJSONObject(i), i + 1, servers, downloads)
                }
            } else if (jsonStr.startsWith("{")) {
                val obj = JSONObject(jsonStr)
                if (obj.has("link") || obj.has("url")) {
                    parsePlayerSlotObject(obj, 1, servers, downloads)
                } else {
                    val keys = obj.keys()
                    var i = 1
                    while (keys.hasNext()) {
                        val k = keys.next()
                        parsePlayerSlotObject(obj.optJSONObject(k), i, servers, downloads)
                        i++
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun parsePlayerSlotObject(
        slot: JSONObject?,
        index: Int,
        servers: MutableList<AnimeSaltServer>,
        downloads: MutableList<AnimeSaltDownload>
    ) {
        if (slot == null) return
        val rawLink = slot.optString("link", "").ifBlank { slot.optString("url", "") }
            .replace("\\/", "/")
            .replace("&amp;", "&")
            .trim()
        val rawUrl = when {
            rawLink.startsWith("//") -> "https:$rawLink"
            rawLink.startsWith("/") -> "${activeBaseUrl.trimEnd('/')}$rawLink"
            else -> rawLink
        }
        val rawLang = slot.optString("language", "").ifBlank { slot.optString("name", "") }.trim()
        if (rawUrl.startsWith("http") && !AnimeStreamResolver.isBlockedLandingPageUrl(rawUrl)) {
            val serverLabel = when {
                rawUrl.contains("ravok", ignoreCase = true) ||
                    rawUrl.contains("ascdn", ignoreCase = true) ||
                    rawUrl.contains("as-cdn", ignoreCase = true) ||
                    rawUrl.contains("zephyrflick", ignoreCase = true) -> "Ravok"
                rawUrl.contains("cybervynx", ignoreCase = true) ||
                    rawUrl.contains("smoothpre", ignoreCase = true) -> "Cybervynx"
                rawUrl.contains("vidmoly", ignoreCase = true) -> "VidMoly"
                rawLang.isNotBlank() && !rawLang.equals("Unknown", true) -> rawLang
                else -> "Server $index"
            }
            val finalName = if (rawLang.isNotBlank() &&
                !rawLang.equals("Unknown", true) &&
                !serverLabel.contains(rawLang, ignoreCase = true)
            ) {
                "$serverLabel • $rawLang"
            } else {
                serverLabel
            }
            servers.add(
                AnimeSaltServer(
                    name = finalName,
                    embedUrl = rawUrl,
                    language = rawLang,
                    sourceName = SOURCE_NAME
                )
            )
        }

        val dlArr = slot.optJSONArray("downloads")
        if (dlArr != null) {
            for (j in 0 until dlArr.length()) {
                val dlObj = dlArr.optJSONObject(j) ?: continue
                val q = dlObj.optString("quality", "HD").trim()
                val l = dlObj.optString("language", rawLang).trim()
                val u = dlObj.optString("url", dlObj.optString("link", ""))
                    .replace("\\/", "/")
                    .trim()
                if (u.startsWith("http")) {
                    downloads.add(
                        AnimeSaltDownload(
                            quality = q.ifBlank { "HD" },
                            language = l,
                            url = u
                        )
                    )
                }
            }
        }
    }
}
