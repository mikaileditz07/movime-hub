package com.movime.hub.data.anime

import android.util.Log
import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 4th-Priority HiAnime Fallback Engine (reads base URL dynamically from config.json `hiAnimeBaseUrl`,
 * defaulting to `https://hianime.ba`).
 *
 * Used automatically whenever Tier 1 (Ravok / AnimeSalt), Tier 2 (Zephyrix / WatchAnimeWorld),
 * and Tier 3 (RareAnimes / WatchNow) have no episodes or no playable stream for an anime.
 *
 * Audio priority:
 * 1. English DUB (`dub`) first (auto-plays by default)
 * 2. Japanese SUB (`sub`) second (available immediately in Audio / Server picker)
 */
class HiAnimeScraper(
    private val baseUrlProvider: () -> String = { FALLBACK_BASE_URL }
) {
    companion object {
        private const val TAG = "HiAnimeScraper"
        const val SOURCE_NAME = "HiAnime"
        const val FALLBACK_BASE_URL = "https://hianime.ba"
        const val VIRTUAL_EP_PREFIX = "hianimeep://"
        const val ZOKO_EP_PREFIX = "hianimezoko://"
        private const val ZOKO_STREAM_BASE = "https://zokoanime.video/stream"
        private const val ANILIST_GRAPHQL_URL = "https://graphql.anilist.co"
        private const val JIKAN_SEARCH_URL = "https://api.jikan.moe/v4/anime"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val IGNORED_PATH_PREFIXES = setOf(
            "genre", "genres", "category", "type", "az-list", "home",
            "login", "register", "user", "community", "contact", "terms",
            "dmca", "privacy", "search", "filter", "most-popular",
            "top-airing", "movie", "tv", "ova", "ona", "special",
            "subbed-anime", "dubbed-anime", "recently-updated", "recently-added"
        )

        fun isHiAnimeEpisodeUrl(url: String): Boolean {
            return url.startsWith(VIRTUAL_EP_PREFIX, ignoreCase = true) ||
                url.startsWith(ZOKO_EP_PREFIX, ignoreCase = true)
        }

        fun isZokoEpisodeUrl(url: String): Boolean {
            return url.startsWith(ZOKO_EP_PREFIX, ignoreCase = true)
        }
    }

    private data class HiAnimeSearchResult(
        val animeId: String,
        val slug: String,
        val rawPath: String,
        val title: String,
        val jTitle: String,
        val posterUrl: String,
        val type: String,
        val hasDub: Boolean,
        val hasSub: Boolean,
        val seasonNumber: Int
    )

    private data class HiAnimeServerEntry(
        val dataId: String,
        val serverName: String,
        val isDub: Boolean,
        val directEmbedUrl: String = ""
    )

    private data class ZokoSeasonEntry(
        val seasonNumber: Int,
        val anilistId: Int,
        val malId: Int,
        val episodeCount: Int,
        val title: String,
        val posterUrl: String,
        val isMovie: Boolean
    )

    private val detailsCache = ConcurrentHashMap<String, AnimeSaltDetails>()
    private val episodeCache = ConcurrentHashMap<String, List<AnimeSaltEpisode>>()
    private val serverListCache = ConcurrentHashMap<String, List<AnimeSaltServer>>()
    private val zokoPlanCache = ConcurrentHashMap<String, List<ZokoSeasonEntry>>()
    @Volatile
    private var htmlBlockedUntilMs: Long = 0L

    private fun isHtmlProbeCoolingDown(): Boolean = System.currentTimeMillis() < htmlBlockedUntilMs

    val activeBaseUrl: String
        get() = baseUrlProvider().trim().trimEnd('/').takeIf { isSafeHttpUrl(it) } ?: FALLBACK_BASE_URL

    fun matchesUrl(url: String, currentBaseUrl: String = activeBaseUrl): Boolean {
        val lower = url.lowercase(Locale.US)
        if (lower.startsWith(VIRTUAL_EP_PREFIX) || lower.startsWith(ZOKO_EP_PREFIX)) return true
        val baseHost = currentBaseUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
        return (baseHost.isNotBlank() && lower.contains(baseHost.lowercase(Locale.US))) ||
            lower.contains("hianime.") ||
            lower.contains("zokoanime.video")
    }

    private fun fetchHtml(url: String, referer: String = "$activeBaseUrl/"): String {
        if (!isSafeHttpUrl(url)) return ""
        val (_, html) = AnimeStreamResolver.fetchHtmlIpv4(url, referer)
        return html
    }

    private fun fetchAjaxJson(url: String, referer: String = "$activeBaseUrl/"): JSONObject? {
        if (!isSafeHttpUrl(url)) return null
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
                .header("Referer", referer)
                .header("Origin", activeBaseUrl)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .build()
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty().trim()
                if (body.startsWith("{")) {
                    JSONObject(body)
                } else if (body.contains("<a") || body.contains("server-item") || body.contains("ep-item") || body.contains("ssl-item")) {
                    JSONObject().apply { put("html", body) }
                } else {
                    null
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isNumericId(value: String): Boolean {
        return value.isNotBlank() && value.all { it.isDigit() }
    }

    private fun extractAnimeIdFromSlug(slugOrHref: String): String {
        val clean = slugOrHref.substringBefore("?").substringBefore("#").trimEnd('/')
        val segment = clean.substringAfterLast('/')
        return Regex("""-(\d+)$""").find(segment)?.groupValues?.getOrNull(1).orEmpty()
    }

    /**
     * Safely normalizes any HiAnime card href (full URL, `/anime/slug-123`, `/watch/slug-123`,
     * `/watch/slug-123/ep-1`, `/slug-123`) into `(normalizedRawPath, cleanSlug)` without ever
     * dropping valid paths just because they contain `/`.
     */
    private fun extractSlugAndPath(rawHref: String): Pair<String, String>? {
        val trimmed = rawHref.trim()
        if (trimmed.isBlank() || trimmed.startsWith("#") || trimmed.startsWith("javascript:", true)) {
            return null
        }

        val pathOnly = try {
            if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                URI(trimmed).path.orEmpty()
            } else if (trimmed.startsWith("//")) {
                URI("https:$trimmed").path.orEmpty()
            } else {
                trimmed.substringBefore("?").substringBefore("#")
            }
        } catch (_: Throwable) {
            trimmed.substringBefore("?").substringBefore("#")
        }.trim('/')

        if (pathOnly.isBlank()) return null

        val segments = pathOnly.split('/').filter { it.isNotBlank() }
        if (segments.isEmpty()) return null

        val firstSeg = segments.first().lowercase(Locale.US)
        if (firstSeg in IGNORED_PATH_PREFIXES) return null

        val strippedSegments = when (firstSeg) {
            "anime", "watch", "info", "detail", "series", "show" -> segments.drop(1)
            else -> segments
        }
        if (strippedSegments.isEmpty()) return null

        val slug = strippedSegments.first().trim()
        if (slug.isBlank() || slug.lowercase(Locale.US) in IGNORED_PATH_PREFIXES) return null

        val rawPath = "/$pathOnly"
        return rawPath to slug
    }

    private fun extractSeasonNumber(text: String): Int {
        val lower = text.lowercase(Locale.US)
        Regex("""(?:season|s)\s*0*(\d+)""").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            if (it in 1..30) return it
        }
        Regex("""\b(\d+)(?:st|nd|rd|th)\s+season\b""").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            if (it in 1..30) return it
        }
        if (lower.contains("the final") || lower.contains("final season")) return 3
        Regex("""\b(?:iii|3)\s*$""").find(lower.trim())?.let {
            if (lower.contains("season") || lower.endsWith(" iii")) return 3
        }
        Regex("""\b(?:ii|2)\s*$""").find(lower.trim())?.let {
            if (lower.contains("season") || lower.endsWith(" ii")) return 2
        }
        return 1
    }

    private fun resolveUrl(raw: String): String {
        val t = raw.trim()
        return when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.startsWith("//") -> "https:$t"
            t.startsWith("/") -> "$activeBaseUrl$t"
            else -> t
        }
    }

    private fun parseSearchResultsDoc(doc: Document): List<HiAnimeSearchResult> {
        val list = mutableListOf<HiAnimeSearchResult>()
        val seenKeys = HashSet<String>()

        val cards = doc.select(
            ".flw-item, .film_list-wrap .flw-item, .nav-item, .anime-item, .item-list .item, article.film-item"
        )
        for (card in cards) {
            val linkEl = card.selectFirst(
                "h3.film-name a, .film-name a, a.film-poster-ahref, a.dynamic-name, a.nav-item, a[href]"
            ) ?: if (card.tagName().equals("a", true) && card.hasAttr("href")) card else null
            if (linkEl == null) continue

            val rawHref = linkEl.attr("href").trim()
            val (rawPath, slug) = extractSlugAndPath(rawHref) ?: continue

            val dataId = card.attr("data-id").trim()
                .ifBlank { linkEl.attr("data-id").trim() }
                .ifBlank { card.selectFirst("[data-id]")?.attr("data-id")?.trim().orEmpty() }
                .ifBlank { extractAnimeIdFromSlug(slug) }

            val dedupKey = dataId.ifBlank { slug.lowercase(Locale.US) }
            if (!seenKeys.add(dedupKey)) continue

            val nameEl = card.selectFirst("h3.film-name a, .film-name a, .film-name, .dynamic-name, h3, h2")
            val title = nameEl?.text()?.trim()
                ?.ifBlank { linkEl.attr("title").trim() }
                ?.ifBlank { slug.substringBeforeLast("-").replace("-", " ") }
                .orEmpty()
            if (title.isBlank()) continue

            val jTitle = nameEl?.attr("data-jname")?.trim().orEmpty()
                .ifBlank { linkEl.attr("data-jname").trim() }
            val imgEl = card.selectFirst("img")
            val poster = resolveUrl(
                imgEl?.attr("data-src").orEmpty()
                    .ifBlank { imgEl?.attr("src").orEmpty() }
            )
            val typeText = card.selectFirst(".fdi-item, .tick-item.tick-type")?.text()?.trim()?.uppercase(Locale.US).orEmpty()
            val type = if (typeText.contains("MOVIE")) "MOVIE" else "SERIES"
            val hasDub = card.selectFirst(".tick-dub") != null
            val hasSub = card.selectFirst(".tick-sub") != null || !hasDub

            list.add(
                HiAnimeSearchResult(
                    animeId = dataId,
                    slug = slug,
                    rawPath = rawPath,
                    title = title,
                    jTitle = jTitle,
                    posterUrl = poster,
                    type = type,
                    hasDub = hasDub,
                    hasSub = hasSub,
                    seasonNumber = extractSeasonNumber(title)
                )
            )
        }
        return list
    }

    private fun buildSearchQueries(titles: List<String>): List<String> {
        return buildList {
            for (raw in titles) {
                val clean = UnifiedAnimeMerger.stripSeasonAndTags(raw).ifBlank { raw.trim() }
                if (clean.length < 2) continue
                add(clean)
                val noPunct = clean
                    .replace(Regex("""['’`‘]"""), "")
                    .replace(Regex("""[;:\-–—]+"""), " ")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                if (noPunct.length >= 2) add(noPunct)
                val beforeColon = clean.substringBefore(":").substringBefore(";").trim()
                if (beforeColon.length >= 3) add(beforeColon)
                val noThe = noPunct.removePrefix("The ").removePrefix("the ").trim()
                if (noThe.length >= 3) add(noThe)
            }
        }.distinctBy { it.lowercase(Locale.US) }.take(5)
    }

    private fun searchHiAnimeCandidates(titles: List<String>): List<HiAnimeSearchResult> {
        if (isHtmlProbeCoolingDown()) return emptyList()
        val queries = buildSearchQueries(titles).take(2)
        if (queries.isEmpty()) return emptyList()

        Log.d(TAG, "Searching on baseUrl=$activeBaseUrl queries=$queries")
        val accumulated = linkedMapOf<String, HiAnimeSearchResult>()

        for (q in queries) {
            val encoded = URLEncoder.encode(q, "UTF-8")

            // 1) Try /search?keyword=
            val searchHtml = fetchHtml("$activeBaseUrl/search?keyword=$encoded")
            if (searchHtml.isNotBlank()) {
                val parsed = parseSearchResultsDoc(Jsoup.parse(searchHtml, "$activeBaseUrl/"))
                Log.d(TAG, "GET /search?keyword=$q -> htmlLen=${searchHtml.length}, parsed=${parsed.size}")
                parsed.forEach { accumulated.putIfAbsent(it.animeId.ifBlank { it.slug }, it) }
            }

            // 2) Try /filter?keyword= only if /search returned HTML (skip wasting time when Cloudflare 403 returned empty)
            if (searchHtml.isNotBlank() && accumulated.values.none { bestScoreAgainstTitles(titles, it) >= 84 }) {
                val filterHtml = fetchHtml("$activeBaseUrl/filter?keyword=$encoded")
                if (filterHtml.isNotBlank()) {
                    val parsed = parseSearchResultsDoc(Jsoup.parse(filterHtml, "$activeBaseUrl/"))
                    Log.d(TAG, "GET /filter?keyword=$q -> htmlLen=${filterHtml.length}, parsed=${parsed.size}")
                    parsed.forEach { accumulated.putIfAbsent(it.animeId.ifBlank { it.slug }, it) }
                }
            }

            // 3) Try /ajax/search/suggest?keyword=
            if (accumulated.isEmpty()) {
                val suggestJson = fetchAjaxJson("$activeBaseUrl/ajax/search/suggest?keyword=$encoded")
                val suggestHtml = suggestJson?.optString("html", "").orEmpty()
                if (suggestHtml.isNotBlank()) {
                    val parsed = parseSearchResultsDoc(Jsoup.parse(suggestHtml, "$activeBaseUrl/"))
                    Log.d(TAG, "GET /ajax/search/suggest?keyword=$q -> parsed=${parsed.size}")
                    parsed.forEach { accumulated.putIfAbsent(it.animeId.ifBlank { it.slug }, it) }
                }
            }

            // If site returned empty HTML (Cloudflare 403 block), remember for 10 mins so future anime open in ~250ms!
            if (searchHtml.isBlank() && accumulated.isEmpty()) {
                htmlBlockedUntilMs = System.currentTimeMillis() + 600_000L
                Log.d(TAG, "Empty response on $activeBaseUrl (Cloudflare 403) — cached 10m skip; using AniList/ZokoAnime engine")
                break
            }

            if (accumulated.values.any { cand -> bestScoreAgainstTitles(titles, cand) >= 84 }) {
                break
            }
        }
        Log.d(TAG, "Total search candidates=${accumulated.size} for titles=$titles")
        return accumulated.values.toList()
    }

    private fun bestScoreAgainstTitles(titles: List<String>, cand: HiAnimeSearchResult): Int {
        var best = 0
        for (t in titles) {
            if (t.isBlank()) continue
            val s1 = UnifiedAnimeMerger.computeTitleMatchScore(t, cand.title)
            val s2 = if (cand.jTitle.isNotBlank()) UnifiedAnimeMerger.computeTitleMatchScore(t, cand.jTitle) else 0
            val slugTitle = cand.slug.replace(Regex("""-\d+$"""), "").replace("-", " ")
            val s3 = UnifiedAnimeMerger.computeTitleMatchScore(t, slugTitle)
            val score = maxOf(s1, s2, s3)
            if (score > best) best = score
        }
        return best
    }

    private fun extractAnimeIdFromHtml(doc: Document, html: String): String {
        val wrapperId = doc.selectFirst("#wrapper[data-id], [data-movie-id], .detail_page-watch[data-id], #watch-block[data-id]")
            ?.let { el -> el.attr("data-id").ifBlank { el.attr("data-movie-id") } }
            ?.trim()
            .orEmpty()
        if (isNumericId(wrapperId)) return wrapperId

        val syncScript = doc.selectFirst("script#syncData")?.data().orEmpty()
        if (syncScript.trimStart().startsWith("{")) {
            runCatching {
                val obj = JSONObject(syncScript)
                val id = obj.optString("anime_id", "").ifBlank { obj.optString("id", "") }.trim()
                if (isNumericId(id)) return id
            }
        }

        val regexes = listOf(
            Regex("""(?:const|let|var)\s+(?:movie_id|anime_id)\s*=\s*['"]?(\d+)['"]?""", RegexOption.IGNORE_CASE),
            Regex("""data-(?:movie-)?id\s*=\s*["'](\d+)["']""", RegexOption.IGNORE_CASE),
            Regex("""/ajax/(?:v2/)?episode/list/(\d+)""", RegexOption.IGNORE_CASE)
        )
        for (rx in regexes) {
            val found = rx.find(html)?.groupValues?.getOrNull(1).orEmpty()
            if (isNumericId(found)) return found
        }
        return ""
    }

    private fun parseEpisodesFromDocument(
        doc: Document,
        animeId: String,
        slug: String,
        seasonNumber: Int,
        posterUrl: String
    ): List<AnimeSaltEpisode> {
        val epEls = doc.select(
            "a.ep-item, a.ssl-item.ep-item, a.ssl-item[data-number], a[data-id][data-number], a[href*='ep=']"
        )
        if (epEls.isEmpty()) return emptyList()

        val encodedSlug = URLEncoder.encode(slug, "UTF-8")
        val safeAnimeId = animeId.ifBlank { slug }
        val episodes = mutableListOf<AnimeSaltEpisode>()
        val seenNums = HashSet<Int>()

        for ((idx, el) in epEls.withIndex()) {
            val href = el.attr("href").trim()
            val epIdFromHref = Regex("""[?&]ep=(\d+)""").find(href)?.groupValues?.getOrNull(1).orEmpty()
            val epId = el.attr("data-id").trim().ifBlank { epIdFromHref }
            val epNumFromAttr = el.attr("data-number").trim().toIntOrNull()
            val epNumFromText = el.selectFirst(".ssli-order, .order, .ep-num")?.text()?.trim()?.toIntOrNull()
                ?: Regex("""^\s*(\d{1,4})\b""").find(el.text().trim())?.groupValues?.getOrNull(1)?.toIntOrNull()
            val epNum = epNumFromAttr ?: epNumFromText ?: (idx + 1)
            if (epId.isBlank() && href.isBlank()) continue
            if (!seenNums.add(epNum)) continue

            val rawEpTitle = el.attr("title").trim()
                .ifBlank { el.selectFirst(".ep-name, .e-dynamic-name, .ssli-detail")?.text()?.trim().orEmpty() }
            val epTitle = if (rawEpTitle.isNotBlank() && !rawEpTitle.equals(epNum.toString())) {
                rawEpTitle
            } else {
                "Episode $epNum"
            }

            val finalEpId = epId.ifBlank { "page-$epNum" }
            val virtualUrl = "$VIRTUAL_EP_PREFIX$safeAnimeId/$finalEpId/$seasonNumber/$epNum/$encodedSlug"
            episodes.add(
                AnimeSaltEpisode(
                    number = epNum.toString(),
                    title = epTitle,
                    url = virtualUrl,
                    imageUrl = posterUrl,
                    seasonNumber = seasonNumber
                )
            )
        }
        return episodes.sortedBy { it.number.toIntOrNull() ?: 1 }
    }

    private fun fetchRelatedSeasonsFromPage(slug: String, rawPath: String, primaryId: String): List<Pair<Int, HiAnimeSearchResult>> {
        val candidateUrls = listOf(
            resolveUrl(rawPath),
            "$activeBaseUrl/$slug",
            "$activeBaseUrl/anime/$slug"
        ).distinct()

        var html = ""
        for (u in candidateUrls) {
            html = fetchHtml(u)
            if (html.contains("os-list", true) || html.contains("ep-item", true)) break
        }
        if (html.isBlank()) return emptyList()
        val doc = Jsoup.parse(html, "$activeBaseUrl/")
        val seasonLinks = doc.select(".os-list a.os-item")
        if (seasonLinks.isEmpty()) return emptyList()

        val results = mutableListOf<Pair<Int, HiAnimeSearchResult>>()
        var fallbackSeasonCounter = 1
        for (el in seasonLinks) {
            val href = el.attr("href").trim()
            val (sPath, cleanSlug) = extractSlugAndPath(href) ?: continue
            val id = extractAnimeIdFromSlug(cleanSlug)
            val label = el.selectFirst(".title")?.text()?.trim().orEmpty().ifBlank { el.text().trim() }
            val lower = label.lowercase(Locale.US)
            if (lower.contains("ova") || lower.contains("special") || lower.contains("recap")) continue
            val sNum = Regex("""(?:season|s)\s*0*(\d+)""", RegexOption.IGNORE_CASE)
                .find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: fallbackSeasonCounter
            fallbackSeasonCounter = maxOf(fallbackSeasonCounter + 1, sNum + 1)
            results.add(
                sNum to HiAnimeSearchResult(
                    animeId = id,
                    slug = cleanSlug,
                    rawPath = sPath,
                    title = label.ifBlank { cleanSlug.replace("-", " ") },
                    jTitle = "",
                    posterUrl = "",
                    type = if (lower.contains("movie")) "MOVIE" else "SERIES",
                    hasDub = true,
                    hasSub = true,
                    seasonNumber = sNum
                )
            )
        }
        if (primaryId.isNotBlank() && results.none { it.second.animeId == primaryId || it.second.slug == slug }) {
            return emptyList()
        }
        return results.distinctBy { it.first }
    }

    private fun fetchEpisodesForTarget(
        target: HiAnimeSearchResult,
        seasonNumber: Int,
        posterUrl: String
    ): List<AnimeSaltEpisode> {
        val cacheKey = "${target.animeId.ifBlank { target.slug }}|$seasonNumber"
        episodeCache[cacheKey]?.let { if (it.isNotEmpty()) return it }

        var animeId = target.animeId
        val slug = target.slug
        val watchUrl = "$activeBaseUrl/watch/$slug"

        // 1) Try standard AJAX v2 / v1 endpoints when we have a numeric animeId
        if (isNumericId(animeId)) {
            val ajaxJson = fetchAjaxJson("$activeBaseUrl/ajax/v2/episode/list/$animeId", referer = watchUrl)
                ?: fetchAjaxJson("$activeBaseUrl/ajax/episode/list/$animeId", referer = watchUrl)
            val ajaxHtml = ajaxJson?.optString("html", "").orEmpty()
            if (ajaxHtml.isNotBlank()) {
                val parsed = parseEpisodesFromDocument(
                    doc = Jsoup.parse(ajaxHtml, "$activeBaseUrl/"),
                    animeId = animeId,
                    slug = slug,
                    seasonNumber = seasonNumber,
                    posterUrl = posterUrl
                )
                Log.d(TAG, "AJAX episode list animeId=$animeId -> count=${parsed.size}")
                if (parsed.isNotEmpty()) {
                    episodeCache[cacheKey] = parsed
                    return parsed
                }
            } else {
                Log.d(TAG, "AJAX episode list returned empty for animeId=$animeId, trying watch-page HTML fallback")
            }
        }

        // 2) Direct Watch-Page HTML Fallback (handles hianime.ba clone structure & non-numeric slugs)
        val candidateWatchUrls = listOf(
            watchUrl,
            resolveUrl(target.rawPath),
            "$activeBaseUrl/anime/$slug"
        ).distinct()

        for (pageUrl in candidateWatchUrls) {
            val html = fetchHtml(pageUrl, referer = "$activeBaseUrl/")
            if (html.isBlank()) continue
            val doc = Jsoup.parse(html, "$activeBaseUrl/")

            // If we discover a numeric animeId inside the page HTML that we didn't try yet, try AJAX first
            val discoveredId = extractAnimeIdFromHtml(doc, html)
            if (isNumericId(discoveredId) && discoveredId != animeId) {
                animeId = discoveredId
                Log.d(TAG, "Discovered numeric animeId=$animeId from $pageUrl")
                val ajaxJson = fetchAjaxJson("$activeBaseUrl/ajax/v2/episode/list/$animeId", referer = pageUrl)
                    ?: fetchAjaxJson("$activeBaseUrl/ajax/episode/list/$animeId", referer = pageUrl)
                val ajaxHtml = ajaxJson?.optString("html", "").orEmpty()
                if (ajaxHtml.isNotBlank()) {
                    val ajaxParsed = parseEpisodesFromDocument(
                        doc = Jsoup.parse(ajaxHtml, "$activeBaseUrl/"),
                        animeId = animeId,
                        slug = slug,
                        seasonNumber = seasonNumber,
                        posterUrl = posterUrl
                    )
                    if (ajaxParsed.isNotEmpty()) {
                        Log.d(TAG, "AJAX episode list (post-discovery) animeId=$animeId -> count=${ajaxParsed.size}")
                        episodeCache[cacheKey] = ajaxParsed
                        return ajaxParsed
                    }
                }
            }

            // Parse episodes directly from watch page HTML (.ep-item, .ssl-item, a[href*="ep="])
            val directParsed = parseEpisodesFromDocument(
                doc = doc,
                animeId = animeId,
                slug = slug,
                seasonNumber = seasonNumber,
                posterUrl = posterUrl
            )
            if (directParsed.isNotEmpty()) {
                Log.d(TAG, "Direct watch-page HTML episodes from $pageUrl -> count=${directParsed.size}")
                episodeCache[cacheKey] = directParsed
                return directParsed
            }

            // If this page already contains server buttons or a player iframe (e.g., movie/single-ep watch page),
            // emit Episode 1 pointing directly to this watch page!
            val hasPlayerOnPage = doc.selectFirst(".server-item, [data-server-id], iframe#iframe-embed, .servers-sub, .servers-dub") != null
            if (hasPlayerOnPage) {
                val encodedSlug = URLEncoder.encode(slug, "UTF-8")
                val singleEp = listOf(
                    AnimeSaltEpisode(
                        number = "1",
                        title = if (target.type == "MOVIE") "Full Movie" else "Episode 1",
                        url = "$VIRTUAL_EP_PREFIX${animeId.ifBlank { slug }}/watchpage/$seasonNumber/1/$encodedSlug",
                        imageUrl = posterUrl,
                        seasonNumber = seasonNumber
                    )
                )
                Log.d(TAG, "Single watch-page player detected at $pageUrl -> emitted Episode 1")
                episodeCache[cacheKey] = singleEp
                return singleEp
            }
        }

        Log.d(TAG, "0 episodes found for slug=$slug animeId=$animeId")
        return emptyList()
    }

    private fun postAniListGraphQl(query: String, variables: JSONObject): JSONObject? {
        return try {
            val payload = JSONObject().apply {
                put("query", query)
                put("variables", variables)
            }
            val req = Request.Builder()
                .url(ANILIST_GRAPHQL_URL)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
                .build()
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (body.trimStart().startsWith("{")) JSONObject(body) else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseZokoMediaNode(node: JSONObject, seasonNumber: Int, fallbackTitle: String): ZokoSeasonEntry? {
        val aniId = node.optInt("id", 0)
        val malId = node.optInt("idMal", 0)
        if (aniId <= 0 && malId <= 0) return null

        val format = node.optString("format", "").uppercase(Locale.US)
        val isMovie = format == "MOVIE"
        val totalEps = node.optInt("episodes", 0)
        val nextAiring = node.optJSONObject("nextAiringEpisode")?.optInt("episode", 0) ?: 0
        val epCount = when {
            isMovie -> 1
            totalEps > 0 -> totalEps.coerceIn(1, 1500)
            nextAiring > 1 -> (nextAiring - 1).coerceIn(1, 1500)
            else -> 12
        }
        val titleObj = node.optJSONObject("title")
        val title = listOf(
            titleObj?.optString("english", "").orEmpty(),
            titleObj?.optString("romaji", "").orEmpty(),
            fallbackTitle
        ).firstOrNull { it.isNotBlank() && !it.equals("null", ignoreCase = true) }.orEmpty()
        val cover = node.optJSONObject("coverImage")?.let { c ->
            c.optString("large", "").ifBlank { c.optString("extraLarge", "") }
        }.orEmpty()

        return ZokoSeasonEntry(
            seasonNumber = seasonNumber,
            anilistId = aniId,
            malId = malId,
            episodeCount = epCount,
            title = title,
            posterUrl = cover,
            isMovie = isMovie
        )
    }

    private fun fetchAniListZokoPlan(
        allTitles: List<String>,
        anilistId: Int = 0,
        malId: Int = 0,
        episodeCount: Int = 0,
        isMovieHint: Boolean = false
    ): List<ZokoSeasonEntry> {
        val primaryTitle = allTitles.firstOrNull().orEmpty()
        val cacheKey = when {
            anilistId > 0 -> "al_$anilistId"
            malId > 0 -> "mal_$malId"
            else -> "q_${UnifiedAnimeMerger.normalizeSeriesKey(primaryTitle).ifBlank { primaryTitle.lowercase(Locale.US) }}"
        }
        zokoPlanCache[cacheKey]?.let { if (it.isNotEmpty()) return it }

        var primaryMedia: JSONObject? = null

        // 1) Direct exact lookup by AniList ID (100% accurate, zero title ambiguity!)
        if (anilistId > 0) {
            val idQuery = """
                query (${'$'}id: Int) {
                  Media(id: ${'$'}id, type: ANIME) {
                    id
                    idMal
                    format
                    episodes
                    nextAiringEpisode { episode }
                    title { english romaji }
                    coverImage { large extraLarge }
                    relations {
                      edges {
                        relationType
                        node {
                          id
                          idMal
                          type
                          format
                          episodes
                          nextAiringEpisode { episode }
                          title { english romaji }
                          coverImage { large }
                        }
                      }
                    }
                  }
                }
            """.trimIndent()
            val resp = postAniListGraphQl(idQuery, JSONObject().apply { put("id", anilistId) })
            primaryMedia = resp?.optJSONObject("data")?.optJSONObject("Media")
        }

        // 2) Title search on AniList GraphQL if we didn't have anilistId or direct lookup missed
        if (primaryMedia == null && allTitles.isNotEmpty()) {
            val searchQuery = """
                query (${'$'}search: String) {
                  Page(page: 1, perPage: 8) {
                    media(search: ${'$'}search, type: ANIME, sort: [SEARCH_MATCH, POPULARITY_DESC]) {
                      id
                      idMal
                      format
                      episodes
                      nextAiringEpisode { episode }
                      title { english romaji }
                      synonyms
                      coverImage { large extraLarge }
                      relations {
                        edges {
                          relationType
                          node {
                            id
                            idMal
                            type
                            format
                            episodes
                            nextAiringEpisode { episode }
                            title { english romaji }
                            coverImage { large }
                          }
                        }
                      }
                    }
                  }
                }
            """.trimIndent()
            val queries = buildSearchQueries(allTitles).take(2)
            for (q in queries) {
                val resp = postAniListGraphQl(searchQuery, JSONObject().apply { put("search", q) })
                val arr = resp?.optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("media")
                if (arr != null && arr.length() > 0) {
                    var bestObj: JSONObject? = null
                    var bestScore = -1
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val fmt = obj.optString("format", "").uppercase(Locale.US)
                        val tObj = obj.optJSONObject("title")
                        val names = buildList {
                            tObj?.optString("english", "")?.takeIf { it.isNotBlank() && !it.equals("null", true) }?.let { add(it) }
                            tObj?.optString("romaji", "")?.takeIf { it.isNotBlank() && !it.equals("null", true) }?.let { add(it) }
                            val syns = obj.optJSONArray("synonyms")
                            if (syns != null) {
                                for (s in 0 until syns.length()) {
                                    syns.optString(s, "").takeIf { it.isNotBlank() }?.let { add(it) }
                                }
                            }
                        }
                        var matchScore = 0
                        for (t in allTitles) {
                            for (n in names) {
                                val sc = UnifiedAnimeMerger.computeTitleMatchScore(t, n)
                                if (sc > matchScore) matchScore = sc
                            }
                        }
                        val formatBonus = when {
                            isMovieHint && fmt == "MOVIE" -> 12
                            !isMovieHint && fmt in setOf("TV", "OVA", "ONA") -> 8
                            fmt == "MUSIC" -> -40
                            else -> 0
                        }
                        val total = matchScore + formatBonus
                        if (total > bestScore) {
                            bestScore = total
                            bestObj = obj
                        }
                    }
                    if (bestObj != null && bestScore >= 60) {
                        primaryMedia = bestObj
                        break
                    }
                }
            }
        }

        val seasons = mutableListOf<ZokoSeasonEntry>()
        if (primaryMedia != null) {
            val s1 = parseZokoMediaNode(primaryMedia, seasonNumber = 1, fallbackTitle = primaryTitle)
            if (s1 != null) {
                seasons.add(s1)
                // Discover immediate sequel TV season if this is a TV series
                if (!s1.isMovie) {
                    val edges = primaryMedia.optJSONObject("relations")?.optJSONArray("edges")
                    if (edges != null) {
                        var nextSeasonNum = 2
                        for (i in 0 until edges.length()) {
                            val edge = edges.optJSONObject(i) ?: continue
                            if (!edge.optString("relationType", "").equals("SEQUEL", ignoreCase = true)) continue
                            val relNode = edge.optJSONObject("node") ?: continue
                            if (!relNode.optString("type", "").equals("ANIME", ignoreCase = true)) continue
                            val relFmt = relNode.optString("format", "").uppercase(Locale.US)
                            if (relFmt != "TV" && relFmt != "ONA") continue
                            val parsedSeq = parseZokoMediaNode(relNode, seasonNumber = nextSeasonNum, fallbackTitle = primaryTitle)
                            if (parsedSeq != null && seasons.none { it.anilistId == parsedSeq.anilistId }) {
                                seasons.add(parsedSeq)
                                nextSeasonNum++
                                if (nextSeasonNum > 4) break
                            }
                        }
                    }
                }
            }
        }

        // 3) Jikan MAL API fallback if AniList failed/rate-limited
        if (seasons.isEmpty() && primaryTitle.isNotBlank()) {
            try {
                val encoded = URLEncoder.encode(buildSearchQueries(allTitles).firstOrNull() ?: primaryTitle, "UTF-8")
                val req = Request.Builder()
                    .url("$JIKAN_SEARCH_URL?q=$encoded&limit=5")
                    .get()
                    .header("Accept", "application/json")
                    .header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
                    .build()
                AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val dataArr = if (body.trimStart().startsWith("{")) JSONObject(body).optJSONArray("data") else null
                        if (dataArr != null && dataArr.length() > 0) {
                            val first = dataArr.optJSONObject(0)
                            val jMalId = first?.optInt("mal_id", 0) ?: 0
                            if (jMalId > 0) {
                                val typeStr = first.optString("type", "").uppercase(Locale.US)
                                val isMov = isMovieHint || typeStr == "MOVIE"
                                val eps = first.optInt("episodes", 0).let {
                                    when {
                                        isMov -> 1
                                        it > 0 -> it.coerceIn(1, 1500)
                                        else -> 12
                                    }
                                }
                                val title = first.optString("title_english", "").ifBlank { first.optString("title", primaryTitle) }
                                val img = first.optJSONObject("images")?.optJSONObject("jpg")?.optString("large_image_url", "").orEmpty()
                                seasons.add(
                                    ZokoSeasonEntry(
                                        seasonNumber = 1,
                                        anilistId = anilistId,
                                        malId = jMalId,
                                        episodeCount = eps,
                                        title = title,
                                        posterUrl = img,
                                        isMovie = isMov
                                    )
                                )
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        // 4) Guaranteed fallback if caller already supplied anilistId or malId from catalog metadata
        if (seasons.isEmpty() && (anilistId > 0 || malId > 0)) {
            seasons.add(
                ZokoSeasonEntry(
                    seasonNumber = 1,
                    anilistId = anilistId,
                    malId = malId,
                    episodeCount = when {
                        isMovieHint -> 1
                        episodeCount > 0 -> episodeCount.coerceIn(1, 1500)
                        else -> 12
                    },
                    title = primaryTitle,
                    posterUrl = "",
                    isMovie = isMovieHint
                )
            )
        }

        if (seasons.isNotEmpty()) {
            zokoPlanCache[cacheKey] = seasons
            Log.d(TAG, "AniList/Zoko plan ready for '$primaryTitle': seasons=${seasons.size}, s1=(al=${seasons.first().anilistId}, mal=${seasons.first().malId}, eps=${seasons.first().episodeCount})")
        }
        return seasons
    }

    private fun buildZokoDetailsFromPlan(plan: List<ZokoSeasonEntry>, fallbackTitle: String): AnimeSaltDetails? {
        if (plan.isEmpty()) return null
        val primary = plan.first()
        val episodes = mutableListOf<AnimeSaltEpisode>()
        for (season in plan) {
            val count = season.episodeCount.coerceIn(1, 1500)
            for (epNum in 1..count) {
                val epLabel = if (season.isMovie && count == 1) "Full Movie" else "Episode $epNum"
                val virtualUrl = "$ZOKO_EP_PREFIX${season.anilistId}/${season.malId}/${season.seasonNumber}/$epNum"
                episodes.add(
                    AnimeSaltEpisode(
                        number = epNum.toString(),
                        title = epLabel,
                        url = virtualUrl,
                        imageUrl = season.posterUrl.ifBlank { primary.posterUrl },
                        seasonNumber = season.seasonNumber
                    )
                )
            }
        }
        val availableSeasons = plan.map { it.seasonNumber }.distinct().sorted()
        val primaryIdStr = if (primary.anilistId > 0) "al${primary.anilistId}" else "mal${primary.malId}"
        return AnimeSaltDetails(
            id = "hianime_zoko_$primaryIdStr",
            title = primary.title.ifBlank { fallbackTitle },
            imageUrl = primary.posterUrl,
            synopsis = "",
            type = if (primary.isMovie) "MOVIE" else "SERIES",
            year = "",
            duration = "",
            genres = emptyList(),
            languages = listOf("English", "Japanese"),
            totalSeasons = availableSeasons.size.coerceAtLeast(1),
            totalEpisodes = episodes.size,
            episodes = episodes,
            availableSeasons = availableSeasons,
            relatedItems = emptyList(),
            seriesUrl = "$ZOKO_EP_PREFIX${primary.anilistId}/${primary.malId}",
            postId = primaryIdStr
        )
    }

    private fun buildZokoServersForIds(anilistId: Int, malId: Int, epNum: Int): List<AnimeSaltServer> {
        val safeEp = epNum.coerceAtLeast(1)
        val out = mutableListOf<AnimeSaltServer>()
        // Strict priority: English DUB first, then Japanese SUB (matching hianime.ba's ZokoAnime player)
        if (anilistId > 0) {
            out.add(
                AnimeSaltServer(
                    name = "HiAnime English Dub • ZokoAnime",
                    embedUrl = "$ZOKO_STREAM_BASE/anilist/$anilistId/$safeEp/dub?autoplay=1&resume=0",
                    language = "English",
                    sourceName = SOURCE_NAME
                )
            )
        }
        if (malId > 0) {
            out.add(
                AnimeSaltServer(
                    name = "HiAnime English Dub • ZokoAnime (MAL)",
                    embedUrl = "$ZOKO_STREAM_BASE/mal/$malId/$safeEp/dub?autoplay=1&resume=0",
                    language = "English",
                    sourceName = SOURCE_NAME
                )
            )
        }
        if (anilistId > 0) {
            out.add(
                AnimeSaltServer(
                    name = "HiAnime Japanese Sub • ZokoAnime",
                    embedUrl = "$ZOKO_STREAM_BASE/anilist/$anilistId/$safeEp/sub?autoplay=1&resume=0",
                    language = "Japanese",
                    sourceName = SOURCE_NAME
                )
            )
            out.add(
                AnimeSaltServer(
                    name = "HiAnime Japanese Sub • ZokoAnime (HardSub)",
                    embedUrl = "$ZOKO_STREAM_BASE/anilist/$anilistId/$safeEp/hsub?autoplay=1&resume=0",
                    language = "Japanese",
                    sourceName = SOURCE_NAME
                )
            )
        }
        if (malId > 0) {
            out.add(
                AnimeSaltServer(
                    name = "HiAnime Japanese Sub • ZokoAnime (MAL)",
                    embedUrl = "$ZOKO_STREAM_BASE/mal/$malId/$safeEp/sub?autoplay=1&resume=0",
                    language = "Japanese",
                    sourceName = SOURCE_NAME
                )
            )
        }
        return out
    }

    suspend fun fetchAnimeDetailsByTitle(
        animeTitle: String,
        altTitles: List<String> = emptyList(),
        anilistId: Int = 0,
        malId: Int = 0,
        episodeCount: Int = 0,
        isMovieHint: Boolean = false
    ): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val allTitles = (listOf(animeTitle) + altTitles)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.US) }
        if (allTitles.isEmpty() && anilistId <= 0 && malId <= 0) return@withContext null

        val normKey = when {
            anilistId > 0 -> "al_$anilistId"
            else -> UnifiedAnimeMerger.normalizeSeriesKey(allTitles.firstOrNull().orEmpty())
                .ifBlank { allTitles.firstOrNull().orEmpty().lowercase(Locale.US) }
        }
        detailsCache[normKey]?.let { return@withContext it }

        // Run Path 1 (HiAnime HTML, skipped in 0ms if Cloudflare 403 cooldown is active) AND
        // Path 2 (Zero-Cloudflare AniList/MAL -> ZokoAnime) IN PARALLEL so episode lists return in ~250ms!
        val resultDetails = coroutineScope {
            val zokoDef = async {
                withTimeoutOrNull(4200L) {
                    val zokoPlan = fetchAniListZokoPlan(
                        allTitles = allTitles,
                        anilistId = anilistId,
                        malId = malId,
                        episodeCount = episodeCount,
                        isMovieHint = isMovieHint
                    )
                    buildZokoDetailsFromPlan(zokoPlan, animeTitle)
                }
            }

            val htmlDef = if (allTitles.isNotEmpty() && !isHtmlProbeCoolingDown()) {
                async {
                    withTimeoutOrNull(2200L) {
                        val candidates = searchHiAnimeCandidates(allTitles)
                        if (candidates.isEmpty()) return@withTimeoutOrNull null

                        val scored = candidates
                            .map { cand -> cand to bestScoreAgainstTitles(allTitles, cand) }
                            .filter { it.second >= 66 }
                            .sortedWith(
                                compareByDescending<Pair<HiAnimeSearchResult, Int>> { it.second }
                                    .thenByDescending { it.first.hasDub }
                                    .thenBy { it.first.seasonNumber }
                            )

                        val primaryPair = scored.firstOrNull() ?: return@withTimeoutOrNull null
                        val primary = primaryPair.first
                        Log.d(TAG, "Matched title='${primary.title}' slug='${primary.slug}' id='${primary.animeId}' score=${primaryPair.second}")

                        val seasonTargets = linkedMapOf<Int, HiAnimeSearchResult>()
                        val pageSeasons = withTimeoutOrNull(1200L) {
                            fetchRelatedSeasonsFromPage(primary.slug, primary.rawPath, primary.animeId)
                        }.orEmpty()
                        if (pageSeasons.size > 1) {
                            for ((sNum, target) in pageSeasons) {
                                seasonTargets.putIfAbsent(sNum, target)
                            }
                        } else {
                            seasonTargets[primary.seasonNumber.coerceAtLeast(1)] = primary
                            for ((cand, score) in scored) {
                                if (score >= 76 && cand.type == primary.type) {
                                    seasonTargets.putIfAbsent(cand.seasonNumber.coerceAtLeast(1), cand)
                                }
                            }
                        }

                        val orderedSeasons = seasonTargets.entries.sortedBy { it.key }.take(6)
                        val allEpisodes = coroutineScope {
                            orderedSeasons.map { (sNum, target) ->
                                async {
                                    withTimeoutOrNull(1800L) {
                                        fetchEpisodesForTarget(
                                            target = target,
                                            seasonNumber = sNum,
                                            posterUrl = target.posterUrl.ifBlank { primary.posterUrl }
                                        )
                                    }.orEmpty()
                                }
                            }.awaitAll().flatten()
                        }

                        if (allEpisodes.isEmpty()) return@withTimeoutOrNull null

                        val availableSeasons = allEpisodes.map { it.seasonNumber.coerceAtLeast(1) }.distinct().sorted()
                        val langs = buildList {
                            if (primary.hasDub || scored.any { it.first.hasDub }) add("English")
                            add("Japanese")
                        }.distinct()

                        AnimeSaltDetails(
                            id = "hianime_${primary.animeId.ifBlank { primary.slug }}",
                            title = primary.title,
                            imageUrl = primary.posterUrl,
                            synopsis = "",
                            type = primary.type,
                            year = "",
                            duration = "",
                            genres = emptyList(),
                            languages = langs,
                            totalSeasons = availableSeasons.size.coerceAtLeast(1),
                            totalEpisodes = allEpisodes.size,
                            episodes = allEpisodes,
                            availableSeasons = availableSeasons,
                            relatedItems = emptyList(),
                            seriesUrl = "$VIRTUAL_EP_PREFIX${primary.animeId.ifBlank { primary.slug }}",
                            postId = primary.animeId.ifBlank { primary.slug }
                        )
                    }
                }
            } else null

            val htmlRes = htmlDef?.await()
            if (htmlRes != null && htmlRes.episodes.isNotEmpty()) {
                zokoDef.cancel()
                htmlRes
            } else {
                zokoDef.await()
            }
        }

        if (resultDetails != null && resultDetails.episodes.isNotEmpty()) {
            detailsCache[normKey] = resultDetails
            return@withContext resultDetails
        }

        null
    }

    private fun serverNamePriority(name: String): Int {
        val n = name.lowercase(Locale.US)
        return when {
            n.contains("zokoanime") -> 100
            n.contains("hd-1") || n.contains("hd 1") || n.contains("vidstreaming") -> 95
            n.contains("zokostream") -> 90
            n.contains("hd-2") || n.contains("hd 2") || n.contains("megacloud") -> 85
            n.contains("streamsb") || n.contains("streamtape") -> 60
            else -> 75
        }
    }

    private fun parseServerEntries(doc: Document): List<HiAnimeServerEntry> {
        val entries = mutableListOf<HiAnimeServerEntry>()
        val seenKeys = HashSet<String>()

        val items = doc.select(
            ".server-item, .ps__-list .item[data-id], [data-type][data-id], [data-server-id], .servers-sub .item, .servers-dub .item"
        )
        for (el in items) {
            val dataId = el.attr("data-id").trim()
                .ifBlank { el.attr("data-server-id").trim() }
            val directEmbed = listOf(
                el.attr("data-embed"),
                el.attr("data-src"),
                el.attr("data-url"),
                el.attr("data-link")
            ).firstOrNull { it.trim().startsWith("http") || it.trim().startsWith("//") }
                ?.trim()
                ?.let { if (it.startsWith("//")) "https:$it" else it }
                .orEmpty()

            if (dataId.isBlank() && directEmbed.isBlank()) continue

            // Skip download buttons (DL / Kiwi Sub / Kiwi Dub)
            val parentClasses = el.parents().joinToString(" ") { it.className().lowercase(Locale.US) }
            val text = el.text().trim()
            val lowerText = text.lowercase(Locale.US)
            if (parentClasses.contains("servers-dl") ||
                parentClasses.contains("download") ||
                lowerText.contains("kiwi") ||
                lowerText.contains("download")
            ) {
                continue
            }

            val rawType = el.attr("data-type").trim().lowercase(Locale.US)
            val isDub = rawType == "dub" ||
                (rawType.isBlank() && parentClasses.contains("servers-dub"))
            if (rawType == "raw") continue

            val cleanName = text.ifBlank { "HD-1" }
            val dedupKey = "${if (isDub) "dub" else "sub"}|${dataId.ifBlank { directEmbed }}|${cleanName.lowercase(Locale.US)}"
            if (!seenKeys.add(dedupKey)) continue

            entries.add(
                HiAnimeServerEntry(
                    dataId = dataId,
                    serverName = cleanName,
                    isDub = isDub,
                    directEmbedUrl = directEmbed
                )
            )
        }
        return entries
    }

    private fun extractDirectIframesFromWatchDoc(doc: Document): List<AnimeSaltServer> {
        val out = mutableListOf<AnimeSaltServer>()
        val iframes = doc.select("iframe#iframe-embed[src], .player-embed iframe[src], iframe[src]")
        for ((idx, frame) in iframes.withIndex()) {
            val rawSrc = frame.attr("src").trim().ifBlank { frame.attr("data-src").trim() }
            val normUrl = when {
                rawSrc.startsWith("http://") || rawSrc.startsWith("https://") -> rawSrc
                rawSrc.startsWith("//") -> "https:$rawSrc"
                else -> ""
            }
            if (normUrl.isBlank() || AnimeStreamResolver.isBlockedLandingPageUrl(normUrl)) continue
            val lower = normUrl.lowercase(Locale.US)
            if (lower.contains("google") || lower.contains("disqus") || lower.contains("facebook") || lower.contains("twitter") || lower.contains("recaptcha")) {
                continue
            }
            val serverLabel = when {
                lower.contains("zokoanime") -> "ZokoAnime"
                lower.contains("zokostream") -> "ZokoStream"
                lower.contains("megacloud") -> "MegaCloud"
                lower.contains("vidstreaming") || lower.contains("vidcloud") -> "HD-1"
                else -> "Server ${idx + 1}"
            }
            val isDub = lower.contains("/dub") || lower.contains("type=dub")
            out.add(
                AnimeSaltServer(
                    name = if (isDub) "HiAnime English Dub • $serverLabel" else "HiAnime Japanese Sub • $serverLabel",
                    embedUrl = normUrl,
                    language = if (isDub) "English" else "Japanese",
                    sourceName = SOURCE_NAME
                )
            )
        }
        return out
    }

    private fun resolveSourceUrlForServer(entry: HiAnimeServerEntry, referer: String): String {
        if (entry.directEmbedUrl.startsWith("http")) {
            return entry.directEmbedUrl
        }
        if (entry.dataId.isBlank()) return ""

        val json = fetchAjaxJson("$activeBaseUrl/ajax/v2/episode/sources?id=${entry.dataId}", referer = referer)
            ?: fetchAjaxJson("$activeBaseUrl/ajax/episode/sources?id=${entry.dataId}", referer = referer)
            ?: return ""

        val directLink = json.optString("link", "").trim()
            .ifBlank { json.optString("url", "").trim() }
            .replace("\\/", "/")
        if (directLink.startsWith("http://") || directLink.startsWith("https://")) {
            return directLink
        }
        if (directLink.startsWith("//")) {
            return "https:$directLink"
        }

        val sourcesArr = json.optJSONArray("sources")
        if (sourcesArr != null && sourcesArr.length() > 0) {
            val first = sourcesArr.optJSONObject(0)
            val fileUrl = first?.optString("file", "").orEmpty()
                .ifBlank { first?.optString("url", "").orEmpty() }
                .replace("\\/", "/")
                .trim()
            if (fileUrl.startsWith("http://") || fileUrl.startsWith("https://")) {
                return fileUrl
            }
        }
        return ""
    }

    /**
     * Resolves HiAnime DUB & SUB servers for an episode.
     * Always prioritizes English DUB first, followed by Japanese SUB.
     */
    suspend fun fetchServersForEpisode(
        episodeUrl: String = "",
        animeTitle: String = "",
        altTitles: List<String> = emptyList(),
        seasonNumber: Int = 1,
        episodeNumber: Int = 1,
        anilistId: Int = 0,
        malId: Int = 0,
        isMovieHint: Boolean = false
    ): List<AnimeSaltServer> = withContext(Dispatchers.IO) {
        // Fast Path: Direct ZokoAnime virtual URL (`hianimezoko://anilistId/malId/season/ep`)
        if (isZokoEpisodeUrl(episodeUrl)) {
            val parts = episodeUrl.removePrefix(ZOKO_EP_PREFIX).split("/")
            val parsedAl = parts.getOrNull(0)?.toIntOrNull() ?: anilistId
            val parsedMal = parts.getOrNull(1)?.toIntOrNull() ?: malId
            val parsedEp = parts.getOrNull(3)?.toIntOrNull() ?: episodeNumber
            val zokoServers = buildZokoServersForIds(parsedAl, parsedMal, parsedEp)
            if (zokoServers.isNotEmpty()) {
                Log.d(TAG, "Direct ZokoAnime servers for al=$parsedAl mal=$parsedMal ep=$parsedEp -> ${zokoServers.size}")
                return@withContext zokoServers
            }
        }

        var epId = ""
        var slug = ""
        var zokoFallbackServers: List<AnimeSaltServer> = emptyList()

        if (episodeUrl.startsWith(VIRTUAL_EP_PREFIX, ignoreCase = true)) {
            val parts = episodeUrl.removePrefix(VIRTUAL_EP_PREFIX).split("/")
            if (parts.size >= 2) {
                epId = parts[1].trim()
                slug = parts.getOrNull(4)?.let {
                    runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
                }.orEmpty()
            }
        }

        if (epId.isBlank() && (animeTitle.isNotBlank() || anilistId > 0 || malId > 0)) {
            val details = fetchAnimeDetailsByTitle(
                animeTitle = animeTitle,
                altTitles = altTitles,
                anilistId = anilistId,
                malId = malId,
                isMovieHint = isMovieHint
            )
            if (details != null) {
                val matchedEp = details.episodes.firstOrNull { ep ->
                    val n = ep.number.filter { it.isDigit() }.toIntOrNull() ?: 1
                    ep.seasonNumber == seasonNumber && n == episodeNumber
                } ?: details.episodes.firstOrNull { ep ->
                    val n = ep.number.filter { it.isDigit() }.toIntOrNull() ?: 1
                    n == episodeNumber
                } ?: details.episodes.firstOrNull()

                if (matchedEp != null) {
                    if (isZokoEpisodeUrl(matchedEp.url)) {
                        val parts = matchedEp.url.removePrefix(ZOKO_EP_PREFIX).split("/")
                        val parsedAl = parts.getOrNull(0)?.toIntOrNull() ?: anilistId
                        val parsedMal = parts.getOrNull(1)?.toIntOrNull() ?: malId
                        val parsedEp = parts.getOrNull(3)?.toIntOrNull() ?: episodeNumber
                        zokoFallbackServers = buildZokoServersForIds(parsedAl, parsedMal, parsedEp)
                        if (zokoFallbackServers.isNotEmpty()) {
                            return@withContext zokoFallbackServers
                        }
                    } else if (matchedEp.url.startsWith(VIRTUAL_EP_PREFIX, ignoreCase = true)) {
                        val parts = matchedEp.url.removePrefix(VIRTUAL_EP_PREFIX).split("/")
                        epId = parts.getOrNull(1).orEmpty().trim()
                        slug = parts.getOrNull(4)?.let {
                            runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
                        }.orEmpty()
                    }
                }
            }
        }

        if (epId.isBlank() && slug.isBlank()) {
            // Final zero-Cloudflare ZokoAnime rescue using AniList / MAL IDs
            val allTitles = (listOf(animeTitle) + altTitles).filter { it.isNotBlank() }
            val plan = fetchAniListZokoPlan(
                allTitles = allTitles,
                anilistId = anilistId,
                malId = malId,
                isMovieHint = isMovieHint
            )
            val targetSeason = plan.firstOrNull { it.seasonNumber == seasonNumber } ?: plan.firstOrNull()
            if (targetSeason != null) {
                return@withContext buildZokoServersForIds(targetSeason.anilistId, targetSeason.malId, episodeNumber)
            }
            Log.d(TAG, "fetchServersForEpisode: missing epId, slug, and AniList/MAL IDs for title='$animeTitle'")
            return@withContext emptyList()
        }

        val cacheKey = "$slug|$epId"
        serverListCache[cacheKey]?.let { cached ->
            if (cached.isNotEmpty()) return@withContext cached
        }

        val watchReferer = when {
            slug.isNotBlank() && isNumericId(epId) -> "$activeBaseUrl/watch/$slug?ep=$epId"
            slug.isNotBlank() -> "$activeBaseUrl/watch/$slug"
            else -> "$activeBaseUrl/watch"
        }

        var parsedEntries: List<HiAnimeServerEntry> = emptyList()
        var directPageIframes: List<AnimeSaltServer> = emptyList()

        // 1) Try standard AJAX v2 / v1 servers endpoints when epId is numeric
        if (isNumericId(epId)) {
            val serversJson = fetchAjaxJson(
                "$activeBaseUrl/ajax/v2/episode/servers?episodeId=$epId",
                referer = watchReferer
            ) ?: fetchAjaxJson(
                "$activeBaseUrl/ajax/episode/servers?episodeId=$epId",
                referer = watchReferer
            )
            val serversHtml = serversJson?.optString("html", "").orEmpty()
            if (serversHtml.isNotBlank()) {
                parsedEntries = parseServerEntries(Jsoup.parse(serversHtml, "$activeBaseUrl/"))
                Log.d(TAG, "AJAX servers epId=$epId -> count=${parsedEntries.size}")
            }
        }

        // 2) Direct Watch-Page HTML Fallback if AJAX servers returned empty (or non-numeric epId)
        if (parsedEntries.isEmpty() && slug.isNotBlank()) {
            val watchHtml = fetchHtml(watchReferer, referer = "$activeBaseUrl/")
            if (watchHtml.isNotBlank()) {
                val watchDoc = Jsoup.parse(watchHtml, "$activeBaseUrl/")
                parsedEntries = parseServerEntries(watchDoc)
                directPageIframes = extractDirectIframesFromWatchDoc(watchDoc)
                Log.d(TAG, "Watch-page HTML servers ($watchReferer) -> buttons=${parsedEntries.size}, iframes=${directPageIframes.size}")
            }
        }

        val resolvedServers = if (parsedEntries.isNotEmpty()) {
            val dubEntries = parsedEntries
                .filter { it.isDub }
                .sortedByDescending { serverNamePriority(it.serverName) }
                .take(3)
            val subEntries = parsedEntries
                .filter { !it.isDub }
                .sortedByDescending { serverNamePriority(it.serverName) }
                .take(3)

            val orderedToResolve = dubEntries + subEntries
            coroutineScope {
                orderedToResolve.map { entry ->
                    async {
                        val embedLink = withTimeoutOrNull(4000L) {
                            resolveSourceUrlForServer(entry, watchReferer)
                        }.orEmpty()
                        Log.d(TAG, "Resolved [${if (entry.isDub) "DUB" else "SUB"}] ${entry.serverName} (id=${entry.dataId}) -> $embedLink")
                        if (embedLink.isBlank() || AnimeStreamResolver.isBlockedLandingPageUrl(embedLink)) {
                            null
                        } else {
                            val langLabel = if (entry.isDub) "English" else "Japanese"
                            val displayName = if (entry.isDub) {
                                "HiAnime English Dub • ${entry.serverName}"
                            } else {
                                "HiAnime Japanese Sub • ${entry.serverName}"
                            }
                            AnimeSaltServer(
                                name = displayName,
                                embedUrl = embedLink,
                                language = langLabel,
                                sourceName = SOURCE_NAME
                            )
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        } else {
            emptyList()
        }

        val finalServers = resolvedServers.ifEmpty { directPageIframes }.ifEmpty {
            val allTitles = (listOf(animeTitle) + altTitles).filter { it.isNotBlank() }
            val plan = fetchAniListZokoPlan(
                allTitles = allTitles,
                anilistId = anilistId,
                malId = malId,
                isMovieHint = isMovieHint
            )
            val targetSeason = plan.firstOrNull { it.seasonNumber == seasonNumber } ?: plan.firstOrNull()
            if (targetSeason != null) {
                buildZokoServersForIds(targetSeason.anilistId, targetSeason.malId, episodeNumber)
            } else {
                emptyList()
            }
        }

        if (finalServers.isNotEmpty()) {
            serverListCache[cacheKey] = finalServers
        }
        Log.d(TAG, "Final resolved HiAnime servers count=${finalServers.size} for epId=$epId")
        finalServers
    }
}
