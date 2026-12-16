package com.movime.hub.data

import com.movime.hub.data.anime.AnimeMetadataService
import com.movime.hub.data.anime.AnimeSaltScraper
import com.movime.hub.data.anime.AnimeStreamResolver
import com.movime.hub.data.anime.HDHub4uScraper
import com.movime.hub.data.anime.HDHubMovieCard
import com.movime.hub.data.anime.HiAnimeScraper
import com.movime.hub.data.anime.RareAnimesScraper
import com.movime.hub.data.anime.UnifiedAnimeMerger
import com.movime.hub.data.anime.WatchAnimeWorldScraper
import com.movime.hub.data.local.MovimeUpdateInfo
import com.movime.hub.model.AnimeCatalogItem
import com.movime.hub.model.AnimeCategorySection
import com.movime.hub.model.AnimeEpisode
import com.movime.hub.model.AnimeEpisodeServer
import com.movime.hub.model.AnimeMeta
import com.movime.hub.model.AnimeSeason
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeSyncStatus
import com.movime.hub.model.EnrichedAnimeEntry
import com.movime.hub.model.GistRawAnimeEntry
import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class MovimeRemoteSnapshot(
    val rareAnimesBaseUrl: String,
    val animeSaltBaseUrl: String,
    val watchAnimeWorldBaseUrl: String,
    val hiAnimeBaseUrl: String,
    val hdHub4uBaseUrl: String,
    val syncStatus: AnimeSyncStatus,
    val updateInfo: MovimeUpdateInfo,
    val heroBanners: List<GistRawAnimeEntry>,
    val categories: List<AnimeCategorySection>
)

/**
 * Unified Repository for Movime Hub:
 * 1. Fetches live scraper domains from `mikaileditz07/anime-app-config/main/config.json` (zero APK update needed).
 * 2. Fetches live catalog + in-app update info from Gist `aec4daef0c060c479f938488e2b3a997` (`movime_hub_config.json`).
 * 3. Unifies 4-Tier Anime scrapers (Ravok -> Zephyrix -> WatchNow -> HiAnime/ZokoAnime) with `HDHub4uScraper`
 *    for Movies, Marvel, Bollywood/Hollywood, and Web-Series (ZERO TMDB anywhere).
 */
class UnifiedMediaRepository(
    private val metadataService: AnimeMetadataService = AnimeMetadataService(),
    private val httpClient: OkHttpClient = AnimeStreamResolver.ipv4HttpClient
) {
    companion object {
        const val CONFIG_JSON_URL =
            "https://raw.githubusercontent.com/mikaileditz07/anime-app-config/main/config.json"
        const val MOVIME_GIST_ID = "aec4daef0c060c479f938488e2b3a997"
        const val MOVIME_GIST_FILENAME = "movime_hub_config.json"
        const val MOVIME_GIST_API_URL = "https://api.github.com/gists/$MOVIME_GIST_ID"
        const val MOVIME_GIST_RAW_URL =
            "https://gist.githubusercontent.com/mikaileditz07/$MOVIME_GIST_ID/raw/$MOVIME_GIST_FILENAME"

        val DEFAULT_MOVIME_CATEGORIES: List<AnimeCategorySection> = listOf(
            AnimeCategorySection(
                id = "trending_now",
                title = "Trending Now",
                queries = listOf("Solo Leveling", "Demon Slayer", "Jujutsu Kaisen", "Dan Da Dan", "Kaiju No. 8", "Chainsaw Man")
            ),
            AnimeCategorySection(
                id = "peak_anime",
                title = "Peak Anime",
                queries = listOf("Attack on Titan", "One Piece", "Bleach", "Hunter x Hunter", "Vinland Saga", "Death Note")
            ),
            AnimeCategorySection(
                id = "must_watch",
                title = "Must Watch",
                queries = listOf("Frieren", "Naruto", "Spy x Family", "Blue Lock", "Oshi no Ko", "Haikyu!!")
            ),
            AnimeCategorySection(
                id = "ghibli_studio",
                title = "Ghibli Studio",
                queries = listOf("Spirited Away", "My Neighbor Totoro", "Howl's Moving Castle", "Ponyo", "Grave of the Fireflies", "The Boy and the Heron")
            ),
            AnimeCategorySection(
                id = "marvel",
                title = "Marvel",
                queries = listOf("Avengers", "Spider-Man", "Deadpool", "Iron Man", "Doctor Strange", "Guardians of the Galaxy")
            ),
            AnimeCategorySection(
                id = "peak_movie",
                title = "Peak Movie",
                queries = listOf("Your Name", "Suzume", "Weathering With You", "A Silent Voice", "Jujutsu Kaisen 0", "Interstellar")
            ),
            AnimeCategorySection(
                id = "peak_webseries",
                title = "Peak Webseries",
                queries = listOf("Stranger Things", "Breaking Bad", "Money Heist", "Squid Game", "The Boys", "Dark")
            )
        )
    }

    @Volatile var rareAnimesBaseUrl: String = RareAnimesScraper.FALLBACK_BASE_URL
        private set
    @Volatile var animeSaltBaseUrl: String = AnimeSaltScraper.FALLBACK_BASE_URL
        private set
    @Volatile var watchAnimeWorldBaseUrl: String = WatchAnimeWorldScraper.FALLBACK_BASE_URL
        private set
    @Volatile var hiAnimeBaseUrl: String = HiAnimeScraper.FALLBACK_BASE_URL
        private set
    @Volatile var hdHub4uBaseUrl: String = HDHub4uScraper.FALLBACK_BASE_URL
        private set

    val animeSaltScraper = AnimeSaltScraper(baseUrlProvider = { animeSaltBaseUrl })
    val rareAnimesScraper = RareAnimesScraper(baseUrlProvider = { rareAnimesBaseUrl })
    val watchAnimeWorldScraper = WatchAnimeWorldScraper(baseUrlProvider = { watchAnimeWorldBaseUrl })
    val hiAnimeScraper = HiAnimeScraper(baseUrlProvider = { hiAnimeBaseUrl })
    val hdHub4uScraper = HDHub4uScraper(baseUrlProvider = { hdHub4uBaseUrl })

    val unifiedAnimeMerger = UnifiedAnimeMerger(
        animeSaltScraper = animeSaltScraper,
        rareAnimesScraper = rareAnimesScraper,
        watchAnimeWorldScraper = watchAnimeWorldScraper,
        hiAnimeScraper = hiAnimeScraper
    )

    suspend fun syncRemoteConfigAndGist(): MovimeRemoteSnapshot = coroutineScope {
        val nowMs = System.currentTimeMillis()
        val configDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(2200L) { fetchText("$CONFIG_JSON_URL?t=$nowMs") }
        }
        val gistApiDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(2600L) { fetchMovimeGistViaApi(nowMs) }
        }
        val gistRawDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(2600L) { fetchText("$MOVIME_GIST_RAW_URL?t=$nowMs") }
        }

        // 1. Parse dynamic scraper domains from config.json
        configDeferred.await()?.takeIf { it.trimStart().startsWith("{") }?.let { body ->
            runCatching {
                val cfg = JSONObject(body)
                cfg.optString("rareAnimesBaseUrl").trim().trimEnd('/').takeIf { isSafeHttpUrl(it) }?.let { rareAnimesBaseUrl = it }
                cfg.optString("animeSaltBaseUrl").trim().trimEnd('/').takeIf { isSafeHttpUrl(it) }?.let { animeSaltBaseUrl = it }
                cfg.optString("watchAnimeWorldBaseUrl").trim().trimEnd('/').takeIf { isSafeHttpUrl(it) }?.let { watchAnimeWorldBaseUrl = it }
                cfg.optString("hiAnimeBaseUrl").trim().trimEnd('/').takeIf { isSafeHttpUrl(it) }?.let { hiAnimeBaseUrl = it }
                cfg.optString("hdHub4uBaseUrl").trim().trimEnd('/').takeIf { isSafeHttpUrl(it) }?.let { hdHub4uBaseUrl = it }
            }
        }

        // 2. Parse live movime_hub_config.json from Gist API (0 CDN lag) or raw fallback
        val gistBody = gistApiDeferred.await()?.takeIf { it.trimStart().startsWith("{") }
            ?: gistRawDeferred.await()?.takeIf { it.trimStart().startsWith("{") }

        var updateInfo = MovimeUpdateInfo()
        val heroes = mutableListOf<GistRawAnimeEntry>()
        val categories = mutableListOf<AnimeCategorySection>()
        var synced = false

        if (!gistBody.isNullOrBlank()) {
            runCatching {
                val root = JSONObject(gistBody)
                synced = true
                root.optJSONObject("updateInfo")?.let { u ->
                    updateInfo = MovimeUpdateInfo(
                        latestVersionCode = u.optInt("latestVersionCode", 1),
                        latestVersionName = u.optString("latestVersionName", "v1.0.0"),
                        apkUrl = u.optString("apkUrl", "").trim(),
                        releaseNotes = u.optString("releaseNotes", "").trim(),
                        forceUpdate = u.optBoolean("forceUpdate", false)
                    )
                }
                heroes.addAll(parseRawEntries(root.optJSONArray("heroBanners")))
                val catsArr = root.optJSONArray("categories")
                if (catsArr != null) {
                    for (i in 0 until catsArr.length()) {
                        val c = catsArr.optJSONObject(i) ?: continue
                        val title = c.optString("title").trim()
                        if (title.isBlank()) continue
                        categories.add(
                            AnimeCategorySection(
                                id = c.optString("id", "cat_$i").ifBlank { "cat_$i" },
                                title = title,
                                cardRatio = c.optString("cardRatio", "2:3").ifBlank { "2:3" },
                                rawItems = parseRawEntries(c.optJSONArray("items"))
                            )
                        )
                    }
                }
            }
        }

        MovimeRemoteSnapshot(
            rareAnimesBaseUrl = rareAnimesBaseUrl,
            animeSaltBaseUrl = animeSaltBaseUrl,
            watchAnimeWorldBaseUrl = watchAnimeWorldBaseUrl,
            hiAnimeBaseUrl = hiAnimeBaseUrl,
            hdHub4uBaseUrl = hdHub4uBaseUrl,
            syncStatus = if (synced) AnimeSyncStatus.SYNCED_ADMIN_GIST else AnimeSyncStatus.DIRECT_ANILIST,
            updateInfo = updateInfo,
            heroBanners = heroes,
            categories = categories.ifEmpty { DEFAULT_MOVIME_CATEGORIES }
        )
    }

    /**
     * Unified Search across 4-Tier Anime Scrapers AND HDHub4u Movies/Web-Series in parallel.
     */
    suspend fun searchUnifiedAll(query: String): List<EnrichedAnimeEntry> = coroutineScope {
        val clean = query.trim()
        if (clean.length < 2) return@coroutineScope emptyList()

        val animeDef = async(Dispatchers.IO) {
            withTimeoutOrNull(8000L) {
                unifiedAnimeMerger.searchUnified(clean).map { item ->
                    val catItem = unifiedAnimeMerger.toCatalogItem(item)
                    val meta = metadataService.getCachedMetadataIfAvailable(catItem.rawTitle)
                    EnrichedAnimeEntry(
                        item = catItem,
                        meta = meta?.animeMeta,
                        posterUrl = catItem.sitePoster.ifBlank { meta?.posterUrl.orEmpty() },
                        backdropUrl = meta?.backdropUrl?.ifBlank { catItem.sitePoster } ?: catItem.sitePoster
                    )
                }
            }.orEmpty()
        }

        val hdhubDef = async(Dispatchers.IO) {
            withTimeoutOrNull(7000L) {
                hdHub4uScraper.searchMovies(clean).map { card -> card.toEnrichedEntry() }
            }.orEmpty()
        }

        val combined = mutableListOf<EnrichedAnimeEntry>()
        val animeResults = animeDef.await()
        val movieResults = hdhubDef.await()
        val maxLen = maxOf(animeResults.size, movieResults.size)
        for (i in 0 until maxLen) {
            animeResults.getOrNull(i)?.let { combined.add(it) }
            movieResults.getOrNull(i)?.let { combined.add(it) }
        }
        combined.distinctBy { it.item.url.ifBlank { it.cleanTitleText.lowercase() } }.take(30)
    }

    /**
     * Resolves streams for an HDHub4u movie/web-series post URL while preserving `hubcloud`,
     * `pixeldrain`, `fsl`, and `playdrive` direct links (critical fix for Movies/Series).
     */
    suspend fun resolveHdHubMovieToSeasonAndStreams(
        postUrl: String
    ): Pair<Map<Int, AnimeSeason>, List<AnimeStream>> = withContext(Dispatchers.IO) {
        val details = hdHub4uScraper.fetchMovieDetails(postUrl) ?: return@withContext emptyMap<Int, AnimeSeason>() to emptyList()
        val resolvedStreams = coroutineScope {
            details.streams.take(6).map { opt ->
                async {
                    withTimeoutOrNull(7500L) {
                        hdHub4uScraper.resolveStreamOptionToAnimeStream(opt, details.postUrl)
                    }
                }
            }.awaitAll().filterNotNull()
        }

        val ep = AnimeEpisode(
            epNum = 1,
            title = if (details.isSeries) "Episode 1" else "Full Movie",
            servers = details.streams.map { opt ->
                AnimeEpisodeServer(
                    label = opt.label,
                    langHint = opt.language,
                    url = opt.url,
                    sourceName = HDHub4uScraper.SOURCE_NAME
                )
            }
        )
        val seasons = mapOf(
            1 to AnimeSeason(
                seasonNum = 1,
                label = if (details.isSeries) "Season 01" else "Movie",
                episodes = listOf(ep),
                postUrl = details.postUrl
            )
        )
        seasons to resolvedStreams
    }

    private fun HDHubMovieCard.toEnrichedEntry(): EnrichedAnimeEntry {
        val item = AnimeCatalogItem(
            id = "hdhub_$id",
            rawTitle = cleanTitle.ifBlank { title },
            url = postUrl,
            sitePoster = posterUrl,
            sourceName = HDHub4uScraper.SOURCE_NAME,
            availableLanguages = listOf(audioBadge),
            isMovieHint = !isSeries
        )
        return EnrichedAnimeEntry(
            item = item,
            meta = AnimeMeta(
                format = if (isSeries) "TV" else "MOVIE",
                score = qualityBadge,
                year = year
            ),
            posterUrl = posterUrl,
            backdropUrl = posterUrl,
            displayCleanName = true
        )
    }

    private fun fetchMovimeGistViaApi(timestampMs: Long): String? {
        return runCatching {
            val apiBody = fetchText("$MOVIME_GIST_API_URL?t=$timestampMs") ?: return null
            val files = JSONObject(apiBody).optJSONObject("files") ?: return null
            val fileObj = files.optJSONObject(MOVIME_GIST_FILENAME)
                ?: files.keys().asSequence().mapNotNull { files.optJSONObject(it) }.firstOrNull()
                ?: return null
            val content = fileObj.optString("content", "")
            if (!fileObj.optBoolean("truncated", false) && content.trimStart().startsWith("{")) {
                content
            } else {
                val rawUrl = fileObj.optString("raw_url", "")
                if (isSafeHttpUrl(rawUrl)) fetchText("$rawUrl?t=$timestampMs") else null
            }
        }.getOrNull()
    }

    private fun parseRawEntries(arr: JSONArray?): List<GistRawAnimeEntry> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").trim()
                if (title.isBlank()) continue
                val genres = buildList {
                    val gArr = o.optJSONArray("genres")
                    if (gArr != null) {
                        for (gIdx in 0 until gArr.length()) {
                            gArr.optString(gIdx).trim().takeIf { it.isNotBlank() }?.let { add(it) }
                        }
                    }
                }
                add(
                    GistRawAnimeEntry(
                        title = title,
                        query = o.optString("query", title).ifBlank { title },
                        sourcePageUrl = o.optString("sourceUrl").ifBlank { o.optString("sourcePageUrl") }.trim(),
                        posterUrl = o.optString("posterUrl").trim(),
                        backdropUrl = o.optString("backdropUrl").trim(),
                        anilistId = o.optInt("anilistId", 0),
                        year = o.optString("year").trim(),
                        score = o.optString("score").trim(),
                        genres = genres,
                        format = o.optString("type", o.optString("format", "TV")).trim()
                    )
                )
            }
        }
    }

    private fun fetchText(url: String): String? {
        if (!isSafeHttpUrl(url)) return null
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Accept", "application/json, text/plain, */*")
                .header("User-Agent", "MovimeHub-Android")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()
    }
}
