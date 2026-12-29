package com.movime.hub.data.moviebox

import com.movime.hub.data.anime.AnimeSaltDetails
import com.movime.hub.data.anime.AnimeSaltEpisode
import com.movime.hub.data.anime.AnimeSaltItem
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamQualityVariant
import com.movime.hub.model.AnimeStreamType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * MovieBox provider bridge (ported from MovieBox-Tui `mod.rs`) connecting
 * visitor-authenticated MovieBox APIs (`aoneroom.com` / `inmoviebox.com`),
 * CloudFront/Edge-Cache DASH manifest resolution, and multi-dub streams
 * directly into Movime Hub's unified repository andExoPlayer playback pipeline.
 */
class MovieBoxProvider(
    private val client: MovieBoxClient = MovieBoxClient()
) {
    companion object {
        const val SOURCE_NAME = "MovieBox"
        const val STREAM_REFERER = "https://sportslive.wine"
        const val SUBJECT_PREFIX = "moviebox://subject/"
        const val EPISODE_PREFIX = "moviebox://episode/"

        fun isMovieBoxUrl(url: String?): Boolean {
            return !url.isNullOrBlank() && url.trim().startsWith("moviebox://", ignoreCase = true)
        }

        fun extractSubjectId(url: String): String {
            val trimmed = url.trim()
            return when {
                trimmed.startsWith(SUBJECT_PREFIX, ignoreCase = true) ->
                    trimmed.substring(SUBJECT_PREFIX.length).trim().substringBefore('/')
                trimmed.startsWith(EPISODE_PREFIX, ignoreCase = true) ->
                    trimmed.substring(EPISODE_PREFIX.length).substringBefore('/').trim()
                else -> trimmed
            }
        }

        fun buildSubjectUrl(subjectId: String): String = "$SUBJECT_PREFIX$subjectId"

        fun buildEpisodeUrl(
            subjectId: String,
            season: Int,
            episode: Int,
            isMovie: Boolean
        ): String {
            val flag = if (isMovie) 1 else 0
            return "$EPISODE_PREFIX$subjectId/$season/$episode/$flag"
        }
    }

    private val dubsCache = ConcurrentHashMap<String, List<MovieBoxAudioTrackOption>>()
    private val searchCache = ConcurrentHashMap<String, Pair<Long, JSONObject>>()
    private val detailsCache = ConcurrentHashMap<String, Pair<Long, JSONObject>>()

    private fun encId(s: String): String =
        runCatching { URLEncoder.encode(s, "UTF-8").replace("+", "%20") }.getOrDefault(s)

    private fun encForm(s: String): String =
        runCatching { URLEncoder.encode(s, "UTF-8") }.getOrDefault(s)

    private fun resourcePositionPath(
        subjectId: String,
        resourceId: String,
        failedUrl: String
    ): String {
        return "/wefeed-mobile-bff/subject-api/resource-position/v2" +
            "?subjectId=${encForm(subjectId)}" +
            "&resourceId=${encForm(resourceId)}" +
            "&failUrl=${encForm(failedUrl)}" +
            "&failCode=404&resourceNum=0&isVip=true"
    }

    private fun episodeResourcePath(subjectId: String, season: Int, episode: Int): String {
        return "/wefeed-mobile-bff/subject-api/resource/v2" +
            "?subjectId=${encId(subjectId)}" +
            "&page=1&perPage=20&all=0&startPosition=1&endPosition=1" +
            "&pagerMode=2&resolution=0&se=$season&epFrom=$episode&epTo=$episode&isVip=true"
    }

    private fun resourcePagePath(
        subjectId: String,
        season: Int,
        episode: Int,
        resolution: Int,
        page: Int
    ): String {
        val resParam = if (resolution == 0) "" else "&resolution=$resolution"
        return if (season == 0 && episode == 0) {
            "/wefeed-mobile-bff/subject-api/resource?subjectId=${encId(subjectId)}&page=$page&perPage=20$resParam"
        } else {
            "/wefeed-mobile-bff/subject-api/resource?subjectId=${encId(subjectId)}&se=$season&ep=$episode&page=$page&perPage=20$resParam"
        }
    }

    suspend fun getPlayInfo(subjectId: String, season: Int, episode: Int): JSONObject {
        val path = if (season == 0 && episode == 0) {
            "/wefeed-mobile-bff/subject-api/play-info/v2?subjectId=${encId(subjectId)}"
        } else {
            "/wefeed-mobile-bff/subject-api/play-info/v2?subjectId=${encId(subjectId)}&se=$season&ep=$episode"
        }
        return client.getObject(path)
    }

    suspend fun getResourcePosition(
        subjectId: String,
        resourceId: String,
        failedUrl: String
    ): JSONObject {
        return client.getObject(resourcePositionPath(subjectId, resourceId, failedUrl))
    }

    suspend fun searchRaw(query: String, page: Int = 1): JSONObject {
        val cacheKey = "${query.trim().lowercase()}|$page"
        val now = System.currentTimeMillis()
        searchCache[cacheKey]?.let { (ts, cached) ->
            if (now - ts < 180_000L) return cached
        }
        val payload = JSONObject().apply {
            put("keyword", query)
            put("page", page)
            put("perPage", 15)
            put("subjectType", 0)
        }
        val res = client.postObject("/wefeed-mobile-bff/subject-api/search/v2", payload)
        searchCache[cacheKey] = now to res
        return res
    }

    suspend fun getDetailsRaw(subjectId: String): JSONObject {
        val now = System.currentTimeMillis()
        detailsCache[subjectId]?.let { (ts, cached) ->
            if (now - ts < 300_000L) return cached
        }
        val path = "/wefeed-mobile-bff/subject-api/get?subjectId=${encId(subjectId)}"
        val details = client.getObject(path)

        val stypeRaw = details.opt("subjectType") ?: details.opt("stype")
        val stype = when (stypeRaw) {
            is Number -> stypeRaw.toLong()
            is String -> stypeRaw.trim().toLongOrNull() ?: 1L
            else -> 1L
        }

        if (stype == 2L) {
            val seasonPath = "/wefeed-mobile-bff/subject-api/season-info?subjectId=${encId(subjectId)}"
            runCatching { client.getObject(seasonPath) }.getOrNull()?.let { seasonInfo ->
                details.put("seasons", seasonInfo)
            }
        }
        detailsCache[subjectId] = now to details
        return details
    }

    suspend fun getHomepage(tabId: String, page: Int = 1): List<MovieBoxCatalogItem> =
        withContext(Dispatchers.IO) {
            runCatching {
                val path = "/wefeed-mobile-bff/tab-operating?page=$page&tabId=${encId(tabId)}&version="
                val raw = client.get(path)
                MovieBoxAdapt.movieboxHomepageJsonToCatalog(raw)
            }.getOrDefault(emptyList())
        }

    suspend fun fetchResourcePage(
        subjectId: String,
        season: Int,
        episode: Int,
        resolution: Int = 0,
        page: Int = 1
    ): JSONArray? {
        val res = client.getObject(resourcePagePath(subjectId, season, episode, resolution, page))
        return res.optJSONArray("list")
    }

    suspend fun getExtCaptions(subjectId: String, resourceId: String): List<MovieBoxSubtitleOption> {
        return runCatching {
            val path =
                "/wefeed-mobile-bff/subject-api/get-ext-captions?subjectId=${encId(subjectId)}&resourceId=${encId(resourceId)}"
            val payload = client.getObject(path)
            MovieBoxAdapt.captionsJsonToOptions(payload)
        }.getOrDefault(emptyList())
    }

    suspend fun searchCatalogItems(query: String, page: Int = 1): List<AnimeSaltItem> =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@withContext emptyList()
            val json = runCatching { searchRaw(cleanQuery, page) }.getOrNull()
                ?: return@withContext emptyList()
            val catalog = MovieBoxAdapt.movieboxSearchJsonToCatalog(json)
            catalog.map { item ->
                val cleanTitle = MovieBoxTitle.cleanMovieBoxTitle(item.title).ifBlank { item.title }
                AnimeSaltItem(
                    id = item.id,
                    title = cleanTitle,
                    imageUrl = item.posterUrl.orEmpty(),
                    url = buildSubjectUrl(item.id),
                    type = if (item.mediaType == MovieBoxMediaType.SERIES) "SERIES" else "MOVIE",
                    year = item.year.orEmpty(),
                    availableLanguages = emptyList()
                )
            }
        }

    suspend fun fetchAnimeSaltDetails(postUrl: String): AnimeSaltDetails? =
        withContext(Dispatchers.IO) {
            val subjectId = extractSubjectId(postUrl)
            if (subjectId.isBlank()) return@withContext null

            val raw = runCatching { getDetailsRaw(subjectId) }.getOrNull() ?: return@withContext null
            val details = MovieBoxAdapt.movieboxDetailsJsonToMediaDetails(raw) ?: return@withContext null

            if (details.dubs.isNotEmpty()) {
                dubsCache[subjectId] = details.dubs
            }

            val isMovie = details.mediaType == MovieBoxMediaType.MOVIE
            val cleanTitle = MovieBoxTitle.cleanMovieBoxTitle(details.title).ifBlank { details.title }
            val availableDubLangs = details.dubs
                .map { it.language.trim() }
                .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                .distinct()

            val episodesList = mutableListOf<AnimeSaltEpisode>()
            if (isMovie) {
                episodesList.add(
                    AnimeSaltEpisode(
                        number = "1",
                        title = "Full Movie",
                        url = buildEpisodeUrl(subjectId, 0, 0, isMovie = true),
                        imageUrl = details.posterUrl.orEmpty(),
                        seasonNumber = 1
                    )
                )
            } else {
                for (season in details.seasons) {
                    val seNum = season.number.coerceAtLeast(1)
                    if (season.episodes.isEmpty()) continue
                    for (ep in season.episodes) {
                        val epNum = ep.number.coerceAtLeast(1)
                        episodesList.add(
                            AnimeSaltEpisode(
                                number = epNum.toString(),
                                title = ep.title ?: "Episode $epNum",
                                url = buildEpisodeUrl(subjectId, seNum, epNum, isMovie = false),
                                imageUrl = details.posterUrl.orEmpty(),
                                seasonNumber = seNum
                            )
                        )
                    }
                }
                if (episodesList.isEmpty()) {
                    episodesList.add(
                        AnimeSaltEpisode(
                            number = "1",
                            title = "Episode 1",
                            url = buildEpisodeUrl(subjectId, 1, 1, isMovie = false),
                            imageUrl = details.posterUrl.orEmpty(),
                            seasonNumber = 1
                        )
                    )
                }
            }

            val availableSeasons = if (isMovie) {
                listOf(1)
            } else {
                episodesList.map { it.seasonNumber.coerceAtLeast(1) }.distinct().sorted().ifEmpty { listOf(1) }
            }

            AnimeSaltDetails(
                id = subjectId,
                title = cleanTitle,
                imageUrl = details.posterUrl.orEmpty(),
                synopsis = details.description.orEmpty(),
                type = if (isMovie) "MOVIE" else "SERIES",
                year = details.year.orEmpty(),
                duration = details.duration.orEmpty(),
                genres = details.genres,
                languages = availableDubLangs,
                totalSeasons = availableSeasons.size,
                totalEpisodes = episodesList.size,
                episodes = episodesList,
                availableSeasons = availableSeasons,
                relatedItems = emptyList(),
                seriesUrl = buildSubjectUrl(subjectId),
                postId = subjectId
            )
        }

    suspend fun resolveEpisodeStreams(episodeUrl: String): List<AnimeStream> = coroutineScope {
        val trimmed = episodeUrl.trim()
        if (!trimmed.startsWith(EPISODE_PREFIX, ignoreCase = true)) return@coroutineScope emptyList()
        val parts = trimmed.substring(EPISODE_PREFIX.length).split('/')
        val primarySubjectId = parts.getOrNull(0)?.trim().orEmpty()
        if (primarySubjectId.isBlank()) return@coroutineScope emptyList()

        val se = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val ep = parts.getOrNull(2)?.toIntOrNull() ?: 0

        // Fetch primary subject streams, plus dubbed subjectIds (populating dubsCache if not yet fetched)
        val cachedDubs = dubsCache[primarySubjectId].orEmpty().ifEmpty {
            runCatching {
                fetchAnimeSaltDetails(buildSubjectUrl(primarySubjectId))
            }.getOrNull()
            dubsCache[primarySubjectId].orEmpty()
        }
        val extraDubTargets = cachedDubs
            .filter { it.subjectId.isNotBlank() && it.subjectId != primarySubjectId }
            .sortedByDescending { dub ->
                when {
                    dub.language.contains("hindi", ignoreCase = true) -> 4
                    dub.language.contains("english", ignoreCase = true) -> 3
                    dub.language.contains("bengali", ignoreCase = true) -> 2
                    dub.language.contains("tamil", ignoreCase = true) ||
                        dub.language.contains("telugu", ignoreCase = true) -> 1
                    else -> 0
                }
            }
            .take(5)

        val primaryDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(14_000L) {
                val primaryLang = cachedDubs
                    .firstOrNull { it.subjectId == primarySubjectId }
                    ?.language
                    ?.takeIf { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                fetchSubjectReleases(primarySubjectId, se, ep).map { rel ->
                    rel to (primaryLang ?: rel.language)
                }
            }.orEmpty()
        }

        val playV2Deferred = async(Dispatchers.IO) {
            withTimeoutOrNull(6_500L) {
                val primaryLang = cachedDubs
                    .firstOrNull { it.subjectId == primarySubjectId }
                    ?.language
                    ?.takeIf { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                    ?: "Original Audio"
                val rawDet = runCatching { getDetailsRaw(primarySubjectId) }.getOrNull()
                val dp = rawDet?.optString("detailPath", "").orEmpty()
                val titleHint = rawDet?.optString("title", "").orEmpty()
                MovieBoxPlayV2Client.fetchQualityVariants(
                    subjectId = primarySubjectId,
                    detailPathHint = dp,
                    titleHint = titleHint,
                    season = se,
                    episode = ep,
                    languageLabel = primaryLang
                )
            }.orEmpty()
        }

        val dubDeferreds = extraDubTargets.map { dub ->
            async(Dispatchers.IO) {
                withTimeoutOrNull(10_000L) {
                    val langClean = dub.language.takeIf { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                    fetchSubjectReleases(dub.subjectId, se, ep).map { rel ->
                        rel to (langClean ?: rel.language)
                    }
                }.orEmpty()
            }
        }

        val allPairs = primaryDeferred.await() + dubDeferreds.awaitAll().flatten()
        val playV2Variants = playV2Deferred.await()

        val rawVariants = allPairs.mapNotNull { (rel, langOverride) ->
            val mirror = rel.mirrors.firstOrNull() ?: return@mapNotNull null
            val url = mirror.resolverUrl.trim()
            if (url.isBlank()) return@mapNotNull null

            val headerMap = LinkedHashMap<String, String>()
            for ((k, v) in mirror.headers) {
                headerMap[k] = v
            }
            if (!headerMap.containsKey("User-Agent")) {
                headerMap["User-Agent"] = client.userAgent
            }

            val langName = langOverride?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                ?: "Original Audio"
            val qualLabel = rel.quality?.takeIf { it.isNotBlank() }?.uppercase() ?: "AUTO"

            Triple(
                AnimeStreamQualityVariant(
                    label = qualLabel,
                    url = url,
                    headers = headerMap,
                    language = langName,
                    isHls = false,
                    sizeBytes = rel.sizeBytes ?: 0L,
                    format = "MP4",
                    hasSubtitles = true
                ),
                rel.resolutionNum(),
                url.contains("/preview/", ignoreCase = true)
            )
        } + playV2Variants.map { v ->
            val resNum = when {
                v.label.contains("4K", true) -> 2160L
                v.label.contains("1080", true) -> 1080L
                v.label.contains("720", true) -> 720L
                v.label.contains("480", true) -> 480L
                v.label.contains("360", true) -> 360L
                else -> 720L
            }
            Triple(v, resNum, v.url.contains("/preview/", ignoreCase = true))
        }

        if (rawVariants.isEmpty()) return@coroutineScope emptyList()

        val hasFull = rawVariants.any { !it.third }
        val usableVariants = if (hasFull) rawVariants.filter { !it.third } else rawVariants

        // Order: Hindi dub first (if present) then highest resolution first, collapsing ALL resolutions & dubs
        // into ONE clean "MovieBox" server so Select Server stays clean and Player handles Quality/Audio!
        val sortedVariants = usableVariants.sortedWith(
            compareBy<Triple<AnimeStreamQualityVariant, Long, Boolean>> { it.third }
                .thenByDescending { it.first.language.contains("hindi", ignoreCase = true) }
                .thenByDescending { it.second }
        ).map { it.first }

        val primary = sortedVariants.first()
        val allLangs = sortedVariants.map { it.language }.filter { it.isNotBlank() }.distinct()
        val isPreviewOnly = !hasFull
        val serverLabel = if (isPreviewOnly) "MovieBox [15m Preview]" else SOURCE_NAME

        listOf(
            AnimeStream(
                label = serverLabel,
                langs = allLangs,
                url = primary.url,
                type = AnimeStreamType.VIDEO,
                kind = if (primary.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                refererUrl = primary.headers["Referer"].orEmpty(),
                embedPageUrl = primary.url,
                userAgent = primary.headers["User-Agent"].orEmpty(),
                sourceName = SOURCE_NAME,
                qualityLabel = primary.label,
                headers = primary.headers,
                qualityVariants = sortedVariants,
                sizeBytes = primary.sizeBytes
            )
        )
    }

    private suspend fun fetchSubjectReleases(
        subjectId: String,
        season: Int,
        episode: Int
    ): List<MovieBoxRelease> = coroutineScope {
        val resourcePath = episodeResourcePath(subjectId, season, episode)
        val detailsPath = "/wefeed-mobile-bff/subject-api/get?subjectId=${encId(subjectId)}"

        val detailsDeferred = async { runCatching { client.getObject(detailsPath) }.getOrNull() }
        val playInfoDeferred = async { runCatching { getPlayInfo(subjectId, season, episode) }.getOrNull() }
        val resourcesDeferred = async { runCatching { client.getObject(resourcePath) }.getOrNull() }

        val detailsJson = detailsDeferred.await()
        val playInfoJson = playInfoDeferred.await()
        val resourcesJson = resourcesDeferred.await()

        val releases = mutableListOf<MovieBoxRelease>()
        val seenUrls = HashSet<String>()

        if (playInfoJson != null) {
            for (rel in MovieBoxAdapt.movieboxPlayInfoJsonToReleases(playInfoJson, season, episode, client.userAgent)) {
                pushUniqueRelease(releases, seenUrls, rel)
            }
        }

        if (detailsJson != null) {
            for (rel in MovieBoxAdapt.movieboxDetectorJsonToReleases(detailsJson, season, episode, client.userAgent)) {
                pushUniqueRelease(releases, seenUrls, rel)
            }
        }

        val itemsList: List<JSONObject> = run {
            val arr = resourcesJson?.optJSONArray("list") ?: run {
                if (releases.isEmpty()) {
                    val page = (episode - 1).coerceAtLeast(0) / 20 + 1
                    runCatching { fetchResourcePage(subjectId, season, episode, 0, page) }.getOrNull()
                } else null
            }
            if (arr != null) {
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            } else {
                emptyList()
            }
        }

        for (item in itemsList) {
            var rel = MovieBoxAdapt.movieboxResourceItemToRelease(item)
            if (season != 0 || episode != 0) {
                if ((rel.season != null && rel.season != season) ||
                    (rel.episode != null && rel.episode != episode)
                ) {
                    continue
                }
                rel = rel.copy(
                    season = rel.season ?: if (season > 0) season else null,
                    episode = rel.episode ?: if (episode > 0) episode else null
                )
            }
            if (rel.mirrors.isEmpty()) {
                val origin = (item.optString("resourceLink", "").ifBlank { item.optString("url", "") })
                    .takeIf { it.isNotBlank() && MovieBoxAdapt.isDeprecationNoticeUrl(it) }
                val resId = rel.resourceId
                if (resId != null && origin != null) {
                    val payload = runCatching { getResourcePosition(subjectId, resId, origin) }.getOrNull()
                    if (payload != null) {
                        rel = MovieBoxAdapt.movieboxResourcePositionJsonToRelease(payload, rel, client.userAgent)
                            ?: continue
                    } else {
                        continue
                    }
                } else {
                    continue
                }
            }
            pushUniqueRelease(releases, seenUrls, rel)
        }

        val hasFullRelease = releases.any { rel ->
            val u = rel.directUrl().orEmpty().lowercase()
            u.isNotEmpty() && !u.contains("/preview/")
        }
        val filteredReleases = if (hasFullRelease) {
            releases.filter { rel ->
                val u = rel.directUrl().orEmpty().lowercase()
                u.isNotEmpty() && !u.contains("/preview/")
            }
        } else {
            releases
        }

        return@coroutineScope filteredReleases.sortedWith(
            compareByDescending<MovieBoxRelease> { it.resolutionNum() }
                .thenByDescending { it.sizeBytes ?: 0L }
        )
    }

    private fun hasCookieHeader(release: MovieBoxRelease): Boolean {
        return release.mirrors.any { mirror ->
            mirror.headers.any { (name, _) -> name.equals("cookie", ignoreCase = true) }
        }
    }

    private fun pushUniqueRelease(
        releases: MutableList<MovieBoxRelease>,
        seenUrls: MutableSet<String>,
        rel: MovieBoxRelease
    ) {
        val url = rel.directUrl()
        if (url != null) {
            val base = url.substringBefore('?')
            if (base.isNotEmpty() && !seenUrls.add(base)) {
                if (hasCookieHeader(rel)) {
                    val existingIdx = releases.indexOfFirst { r ->
                        !hasCookieHeader(r) &&
                            r.directUrl()?.substringBefore('?') == base
                    }
                    if (existingIdx >= 0) {
                        releases[existingIdx] = rel
                    }
                }
                return
            }
        }
        releases.add(rel)
    }
}
