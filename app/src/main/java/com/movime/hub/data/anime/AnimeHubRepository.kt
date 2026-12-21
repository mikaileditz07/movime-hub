package com.movime.hub.data.anime

import android.content.Context
import com.movime.hub.MovimeHubApp
import com.movime.hub.data.moviebox.MovieBoxProvider
import com.movime.hub.model.AnimeCatalogItem
import com.movime.hub.model.AnimeCategorySection
import com.movime.hub.model.AnimeCharacterCast
import com.movime.hub.model.AnimeEpisode
import com.movime.hub.model.AnimeEpisodeServer
import com.movime.hub.model.AnimeMeta
import com.movime.hub.model.AnimeSeason
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamQualityVariant
import com.movime.hub.model.AnimeSyncStatus
import com.movime.hub.model.AppUpdateInfo
import com.movime.hub.model.DefaultAnimeCategories
import com.movime.hub.model.EnrichedAnimeEntry
import com.movime.hub.model.GistRawAnimeEntry
import com.movime.hub.model.ScraperDomainInfo
import com.movime.hub.model.getAnimeFranchiseKey
import com.movime.hub.model.isJunkOrWesternCartoon
import com.movime.hub.model.isSafeHttpUrl
import com.movime.hub.model.normalizeAnimeAspectRatio
import com.movime.hub.model.parseAnimeBackdropZoom
import com.movime.hub.model.parseAnimeFocusX
import com.movime.hub.model.parseAnimeFocusY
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
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class AnimeRemoteConfigResult(
    val baseUrl: String,
    val animeSaltBaseUrl: String = AnimeSaltScraper.FALLBACK_BASE_URL,
    val watchAnimeWorldBaseUrl: String = WatchAnimeWorldScraper.FALLBACK_BASE_URL,
    val hiAnimeBaseUrl: String = HiAnimeScraper.FALLBACK_BASE_URL,
    val hdHub4uBaseUrl: String = HDHub4uScraper.FALLBACK_BASE_URL,
    val syncStatus: AnimeSyncStatus,
    val updateInfo: AppUpdateInfo? = null,
    val gistHeroes: List<GistRawAnimeEntry>,
    val gistSections: List<AnimeCategorySection>
)

data class AnimeHomeFeedResult(
    val syncStatus: AnimeSyncStatus,
    val baseUrl: String,
    val heroSlides: List<EnrichedAnimeEntry>,
    val categories: List<AnimeCategorySection>,
    val pendingCategories: List<AnimeCategorySection> = emptyList(),
    val updateInfo: AppUpdateInfo? = null,
    val scraperDomains: List<ScraperDomainInfo> = emptyList()
)

typealias UnifiedMediaRepository = AnimeHubRepository

data class AnimeEpisodeStreamResolution(
    val streams: List<AnimeStream>,
    val fallbackExternalLinks: List<AnimeEpisodeServer>,
    val detectedAudioTracks: List<String> = emptyList()
)

class AnimeHubRepository(
    private val metadataService: AnimeMetadataService = AnimeMetadataService(),
    private val httpClient: OkHttpClient = defaultClient
) {
    companion object {
        private const val GITHUB_CONFIG_URL =
            "https://raw.githubusercontent.com/mikaileditz07/anime-app-config/main/config.json"
        private const val DEFAULT_BASE_URL = "https://rareanimes.foo"
        private const val DEFAULT_CATALOG_GIST_ID = "aec4daef0c060c479f938488e2b3a997"
        private const val DEFAULT_GIST_FILENAME = "movime_hub_config.json"
        private const val DEFAULT_CATALOG_API_URL =
            "https://api.github.com/gists/$DEFAULT_CATALOG_GIST_ID"
        private const val DEFAULT_CATALOG_RAW_URL =
            "https://gist.githubusercontent.com/mikaileditz07/$DEFAULT_CATALOG_GIST_ID/raw/$DEFAULT_GIST_FILENAME"

        private const val PREFS_NAME = "movime_hub_catalog_cache"
        private const val KEY_HOME_FEED_JSON = "cached_home_feed_v12"

        private val UNHOSTED_HOME_TITLE_KEYS = emptySet<String>()

        fun isUnhostedHomeTitle(rawTitle: String): Boolean {
            return false
        }

        @Volatile
        private var memoryCachedHomeFeed: AnimeHomeFeedResult? = null

        private val defaultClient: OkHttpClient by lazy {
            AnimeStreamResolver.ipv4HttpClient
        }

        fun streamServerPriority(stream: AnimeStream): Int {
            return when {
                stream.sourceName.equals(PulseHdScraper.SOURCE_NAME, ignoreCase = true) -> 96
                stream.sourceName.equals(NetMirrorScraper.SOURCE_NAME, ignoreCase = true) -> 92
                stream.sourceName.equals(FourKHdHubScraper.SOURCE_NAME, ignoreCase = true) -> 88
                stream.sourceName.equals(SkymoviesHdScraper.SOURCE_NAME, ignoreCase = true) -> 86
                stream.sourceName.equals(DramachiScraper.SOURCE_NAME, ignoreCase = true) -> 84
                else -> UnifiedAnimeMerger.serverPriorityScore(
                    label = stream.label,
                    url = stream.url,
                    embedUrl = stream.embedPageUrl
                )
            }
        }
    }

    @Volatile
    var baseUrl: String = DEFAULT_BASE_URL
        private set

    @Volatile
    var animeSaltBaseUrl: String = AnimeSaltScraper.FALLBACK_BASE_URL
        private set

    @Volatile
    var watchAnimeWorldBaseUrl: String = WatchAnimeWorldScraper.FALLBACK_BASE_URL
        private set

    @Volatile
    var hiAnimeBaseUrl: String = HiAnimeScraper.FALLBACK_BASE_URL
        private set

    @Volatile
    var hdHub4uBaseUrl: String = HDHub4uScraper.FALLBACK_BASE_URL
        private set

    @Volatile
    var pulseHdBaseUrl: String = PulseHdScraper.DEFAULT_BASE_URL
        private set

    @Volatile
    var fourKHdHubBaseUrl: String = FourKHdHubScraper.DEFAULT_BASE_URL
        private set

    @Volatile
    var skymoviesHdBaseUrl: String = SkymoviesHdScraper.DEFAULT_BASE_URL
        private set

    @Volatile
    var dramachiBaseUrl: String = DramachiScraper.DEFAULT_BASE_URL
        private set

    @Volatile
    var netMirrorApiBaseUrl: String = NetMirrorScraper.FALLBACK_API_BASE
        private set

    @Volatile
    var lastConfigFetchSucceeded: Boolean = false
        private set

    val animeSaltScraper = AnimeSaltScraper(
        baseUrlProvider = { animeSaltBaseUrl }
    )

    val rareAnimesScraper = RareAnimesScraper(
        baseUrlProvider = { baseUrl }
    )

    val watchAnimeWorldScraper = WatchAnimeWorldScraper(
        baseUrlProvider = { watchAnimeWorldBaseUrl }
    )

    val hiAnimeScraper = HiAnimeScraper(
        baseUrlProvider = { hiAnimeBaseUrl }
    )

    val hdHub4uScraper = HDHub4uScraper(
        baseUrlProvider = { hdHub4uBaseUrl }
    )

    val movieBoxProvider = MovieBoxProvider()

    val pulseHdScraper = PulseHdScraper(
        baseUrlProvider = { pulseHdBaseUrl }
    )

    val fourKHdHubScraper = FourKHdHubScraper(
        baseUrlProvider = { fourKHdHubBaseUrl }
    )
    val dramachiScraper = DramachiScraper(
        baseUrlProvider = { dramachiBaseUrl }
    )
    val skymoviesHdScraper = SkymoviesHdScraper(
        baseUrlProvider = { skymoviesHdBaseUrl }
    )
    val netMirrorScraper = NetMirrorScraper(
        baseUrlProvider = { netMirrorApiBaseUrl }
    )

    fun getScraperDomainsStatus(): List<ScraperDomainInfo> = listOf(
        ScraperDomainInfo("AnimeSalt (Ravok)", "animeSaltBaseUrl", animeSaltBaseUrl, lastConfigFetchSucceeded),
        ScraperDomainInfo("WatchAnimeWorld (Zephyrix)", "watchAnimeWorldBaseUrl", watchAnimeWorldBaseUrl, lastConfigFetchSucceeded),
        ScraperDomainInfo("RareAnimes (WatchNow)", "rareAnimesBaseUrl", baseUrl, lastConfigFetchSucceeded),
        ScraperDomainInfo("HiAnime (Fallback)", "hiAnimeBaseUrl", hiAnimeBaseUrl, lastConfigFetchSucceeded),
        ScraperDomainInfo("HDHub4u (Movies & Series)", "hdHub4uBaseUrl", hdHub4uBaseUrl, lastConfigFetchSucceeded),
        ScraperDomainInfo("PulseHD (1080p HLS)", "pulseHdBaseUrl", pulseHdBaseUrl, lastConfigFetchSucceeded),
        ScraperDomainInfo("4KHDHub (1080p/4K)", "fourKHdHubBaseUrl", fourKHdHubBaseUrl, lastConfigFetchSucceeded),
        ScraperDomainInfo("SkymoviesHD (Dual Audio)", "skymoviesHdBaseUrl", skymoviesHdBaseUrl, lastConfigFetchSucceeded),
        ScraperDomainInfo("Dramachi (K-Drama/Series)", "dramachiBaseUrl", dramachiBaseUrl, lastConfigFetchSucceeded),
        ScraperDomainInfo("NetMirror (NF/PV/HS)", "netMirrorApiBaseUrl", netMirrorApiBaseUrl, lastConfigFetchSucceeded)
    )

    val unifiedMerger = UnifiedAnimeMerger(
        animeSaltScraper = animeSaltScraper,
        rareAnimesScraper = rareAnimesScraper,
        watchAnimeWorldScraper = watchAnimeWorldScraper,
        hiAnimeScraper = hiAnimeScraper
    )

    private val enrichedCatalogCache = ConcurrentHashMap<String, EnrichedAnimeEntry>()

    // ==================== Fast Parallel Live Admin Gist Sync (9e194288.../catalog.json) ====================

    suspend fun loadRemoteConfigAndGist(): AnimeRemoteConfigResult = coroutineScope {
        var resolvedBase = DEFAULT_BASE_URL
        var resolvedSaltBase = AnimeSaltScraper.FALLBACK_BASE_URL
        var resolvedWatchWorldBase = WatchAnimeWorldScraper.FALLBACK_BASE_URL
        var resolvedHiAnimeBase = HiAnimeScraper.FALLBACK_BASE_URL
        var resolvedHdHubBase = HDHub4uScraper.FALLBACK_BASE_URL
        var customGistLayoutUrl = ""
        val nowMs = System.currentTimeMillis()

        // Run config fetch, GitHub Gist API fetch (0 CDN lag), and Gist Raw fetch concurrently!
        val configDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(1800L) {
                fetchTextDirect("$GITHUB_CONFIG_URL?t=$nowMs")
            }
        }
        val gistApiDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(2400L) {
                fetchCatalogJsonFromGistApi(nowMs)
            }
        }
        val gistRawDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(2400L) {
                fetchTextDirect("$DEFAULT_CATALOG_RAW_URL?t=$nowMs")
            }
        }

        try {
            val cfgBody = configDeferred.await()
            if (!cfgBody.isNullOrBlank() && cfgBody.trimStart().startsWith("{")) {
                lastConfigFetchSucceeded = true
                val data = JSONObject(cfgBody)
                val cfgBase = data.optString("rareAnimesBaseUrl", "").trim().trimEnd('/')
                if (isSafeHttpUrl(cfgBase)) resolvedBase = cfgBase

                val cfgSalt = listOf(
                    data.optString("animeSaltBaseUrl", ""),
                    data.optString("animesaltBaseUrl", "")
                ).firstOrNull { isSafeHttpUrl(it) }?.trim()?.trimEnd('/').orEmpty()
                if (cfgSalt.isNotBlank()) resolvedSaltBase = cfgSalt

                val cfgWatchWorld = listOf(
                    data.optString("watchAnimeWorldBaseUrl", ""),
                    data.optString("watchanimeworldBaseUrl", "")
                ).firstOrNull { isSafeHttpUrl(it) }?.trim()?.trimEnd('/').orEmpty()
                if (cfgWatchWorld.isNotBlank()) resolvedWatchWorldBase = cfgWatchWorld

                val cfgHiAnime = listOf(
                    data.optString("hiAnimeBaseUrl", ""),
                    data.optString("hianimeBaseUrl", ""),
                    data.optString("hianimeUrl", ""),
                    data.optString("hiAnimeUrl", ""),
                    data.optString("hianime", "")
                ).firstOrNull { isSafeHttpUrl(it) }?.trim()?.trimEnd('/').orEmpty()
                if (cfgHiAnime.isNotBlank()) resolvedHiAnimeBase = cfgHiAnime

                val cfgHdHub = listOf(
                    data.optString("hdHub4uBaseUrl", ""),
                    data.optString("hdhub4uBaseUrl", ""),
                    data.optString("hdhub4uUrl", "")
                ).firstOrNull { isSafeHttpUrl(it) }?.trim()?.trimEnd('/').orEmpty()
                if (cfgHdHub.isNotBlank()) resolvedHdHubBase = cfgHdHub

                listOf(
                    data.optString("pulseHdBaseUrl", ""),
                    data.optString("hdPlay4uBaseUrl", ""),
                    data.optString("hdplay4uBaseUrl", "")
                ).firstOrNull { isSafeHttpUrl(it) }?.trim()?.trimEnd('/')?.let { pulseHdBaseUrl = it }

                listOf(
                    data.optString("fourKHdHubBaseUrl", ""),
                    data.optString("4khdhubBaseUrl", "")
                ).firstOrNull { isSafeHttpUrl(it) }?.trim()?.trimEnd('/')?.let { fourKHdHubBaseUrl = it }

                listOf(
                    data.optString("skymoviesHdBaseUrl", ""),
                    data.optString("skymoviesBaseUrl", "")
                ).firstOrNull { isSafeHttpUrl(it) }?.trim()?.trimEnd('/')?.let { skymoviesHdBaseUrl = it }

                data.optString("dramachiBaseUrl", "").takeIf { isSafeHttpUrl(it) }?.trim()?.let { dramachiBaseUrl = it }
                listOf(
                    data.optString("netMirrorApiBaseUrl", ""),
                    data.optString("netmirrorBaseUrl", "")
                ).firstOrNull { isSafeHttpUrl(it) }?.trim()?.trimEnd('/')?.let { netMirrorApiBaseUrl = it }

                customGistLayoutUrl = listOf(
                    data.optString("animeHubLayoutUrl", ""),
                    data.optString("gistRawUrl", ""),
                    data.optString("animeLayoutUrl", ""),
                    data.optString("layoutGistUrl", "")
                ).firstOrNull { isSafeHttpUrl(it) }?.trim().orEmpty()
            }
        } catch (_: Throwable) {
        }

        baseUrl = resolvedBase
        animeSaltBaseUrl = resolvedSaltBase
        watchAnimeWorldBaseUrl = resolvedWatchWorldBase
        hiAnimeBaseUrl = resolvedHiAnimeBase
        hdHub4uBaseUrl = resolvedHdHubBase

        var remoteLayoutJson: JSONObject? = null
        var isSyncedWithAdminGist = false

        // 1) If a custom override URL is set in config.json (different from default catalog.json), try it
        if (customGistLayoutUrl.isNotBlank() && customGistLayoutUrl != DEFAULT_CATALOG_RAW_URL) {
            try {
                val sep = if (customGistLayoutUrl.contains("?")) "&" else "?"
                val customBody = withContext(Dispatchers.IO) {
                    withTimeoutOrNull(2000L) {
                        fetchTextDirect("$customGistLayoutUrl${sep}t=$nowMs")
                    }
                }
                if (!customBody.isNullOrBlank() && customBody.trimStart().startsWith("{")) {
                    remoteLayoutJson = JSONObject(customBody)
                    isSyncedWithAdminGist = true
                }
            } catch (_: Throwable) {
            }
        }

        // 2) Primary M MUSIC Live Admin Console Gist (9e1942882078f3523b3dae895129f29e / catalog.json)
        if (remoteLayoutJson == null) {
            val apiCatalogBody = gistApiDeferred.await()
            val rawCatalogBody = if (apiCatalogBody.isNullOrBlank()) gistRawDeferred.await() else apiCatalogBody
            if (!rawCatalogBody.isNullOrBlank() && rawCatalogBody.trimStart().startsWith("{")) {
                try {
                    remoteLayoutJson = JSONObject(rawCatalogBody)
                    isSyncedWithAdminGist = true
                } catch (_: Throwable) {
                }
            } else {
                val fallbackRaw = gistRawDeferred.await()
                if (!fallbackRaw.isNullOrBlank() && fallbackRaw.trimStart().startsWith("{")) {
                    try {
                        remoteLayoutJson = JSONObject(fallbackRaw)
                        isSyncedWithAdminGist = true
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        val (heroes, sections) = extractGistSectionsAndHeroes(remoteLayoutJson)
        val updateInfo = extractUpdateInfo(remoteLayoutJson)
        val status = if (isSyncedWithAdminGist) {
            AnimeSyncStatus.SYNCED_ADMIN_GIST
        } else {
            AnimeSyncStatus.DIRECT_ANILIST
        }

        AnimeRemoteConfigResult(
            baseUrl = resolvedBase,
            animeSaltBaseUrl = resolvedSaltBase,
            watchAnimeWorldBaseUrl = resolvedWatchWorldBase,
            hiAnimeBaseUrl = resolvedHiAnimeBase,
            hdHub4uBaseUrl = resolvedHdHubBase,
            syncStatus = status,
            updateInfo = updateInfo,
            gistHeroes = heroes,
            gistSections = sections
        )
    }

    private fun extractUpdateInfo(root: JSONObject?): AppUpdateInfo? {
        val upd = root?.optJSONObject("updateInfo") ?: return null
        val versionCode = upd.optInt("latestVersionCode", 1)
        val versionName = upd.optString("latestVersionName", "v1.0.0").trim()
        val apkUrl = upd.optString("apkUrl", "").trim()
        val notes = upd.optString("releaseNotes", "").trim()
        val force = upd.optBoolean("forceUpdate", false)
        return AppUpdateInfo(
            latestVersionCode = versionCode,
            latestVersionName = versionName,
            apkUrl = apkUrl,
            releaseNotes = notes,
            forceUpdate = force
        )
    }

    private fun fetchCatalogJsonFromGistApi(timestampMs: Long): String? {
        return try {
            val apiBody = fetchTextDirect("$DEFAULT_CATALOG_API_URL?t=$timestampMs") ?: return null
            if (!apiBody.trimStart().startsWith("{")) return null
            val root = JSONObject(apiBody)
            val filesObj = root.optJSONObject("files") ?: return null
            val catalogFile = filesObj.optJSONObject(DEFAULT_GIST_FILENAME)
                ?: filesObj.optJSONObject("catalog.json")
                ?: filesObj.keys().asSequence().mapNotNull { filesObj.optJSONObject(it) }.firstOrNull()
                ?: return null

            val truncated = catalogFile.optBoolean("truncated", false)
            val inlineContent = catalogFile.optString("content", "")
            if (!truncated && inlineContent.isNotBlank() && inlineContent.trimStart().startsWith("{")) {
                return inlineContent
            }
            val commitRawUrl = catalogFile.optString("raw_url", "").trim()
            if (isSafeHttpUrl(commitRawUrl)) {
                val sep = if (commitRawUrl.contains("?")) "&" else "?"
                fetchTextDirect("$commitRawUrl${sep}t=$timestampMs")
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractGistSectionsAndHeroes(
        root: JSONObject?
    ): Pair<List<GistRawAnimeEntry>, List<AnimeCategorySection>> {
        if (root == null) return Pair(emptyList(), emptyList())

        val hubRoot = root.optJSONObject("animeHub")
            ?: root.optJSONObject("anime_hub")
            ?: root

        val rawHeroesArr = hubRoot.optJSONArray("heroBanners")
            ?: hubRoot.optJSONArray("heroItems")
            ?: hubRoot.optJSONArray("spotlight")
            ?: hubRoot.optJSONArray("featured")
            ?: root.optJSONArray("heroBanners")

        val rawSectionsArr = hubRoot.optJSONArray("categories")
            ?: hubRoot.optJSONArray("sections")
            ?: hubRoot.optJSONArray("carousels")
            ?: hubRoot.optJSONArray("rows")
            ?: root.optJSONArray("categories")

        val heroes = parseGistEntryArray(rawHeroesArr)
        val sections = buildList {
            if (rawSectionsArr != null) {
                for (i in 0 until rawSectionsArr.length()) {
                    val sec = rawSectionsArr.optJSONObject(i) ?: continue
                    val title = listOf(
                        sec.optString("title", ""),
                        sec.optString("name", ""),
                        sec.optString("categoryName", "")
                    ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                    if (title.isBlank()) continue

                    val id = sec.optString("id", "").trim().ifBlank { "gist_cat_$i" }
                    val ratio = normalizeAnimeAspectRatio(
                        firstNonBlankString(sec, "aspectRatio", "cardRatio", "ratio"),
                        "2:3"
                    )
                    val focusX = parseAnimeFocusX(
                        firstNonNullValue(sec, "focusX", "cropX", "horizontalAlign", "cropPosition", "align"),
                        50
                    )
                    val focusY = parseAnimeFocusY(
                        firstNonNullValue(sec, "focusY", "cropY", "verticalAlign", "bgPositionY"),
                        50
                    )
                    val backdropZoom = parseAnimeBackdropZoom(
                        firstNonNullValue(sec, "zoom", "backdropZoom", "coverZoom", "scale"),
                        1.0f
                    )
                    val itemsArr = sec.optJSONArray("items")
                        ?: sec.optJSONArray("anime")
                        ?: sec.optJSONArray("entries")
                    val rawItems = parseGistEntryArray(itemsArr)

                    val queries = buildList {
                        val qArr = sec.optJSONArray("queries")
                        if (qArr != null) {
                            for (qIdx in 0 until qArr.length()) {
                                val qStr = qArr.optString(qIdx, "").trim()
                                if (qStr.isNotBlank()) add(qStr)
                            }
                        } else {
                            val singleQ = sec.optString("query", "").trim()
                            if (singleQ.isNotBlank()) add(singleQ)
                        }
                    }

                    add(
                        AnimeCategorySection(
                            id = id,
                            title = title,
                            cardRatio = ratio,
                            focusX = focusX,
                            focusY = focusY,
                            backdropZoom = backdropZoom,
                            rawItems = rawItems,
                            queries = queries
                        )
                    )
                }
            }
        }

        return Pair(heroes, sections)
    }

    private fun parseGistEntryArray(arr: JSONArray?): List<GistRawAnimeEntry> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                when (val raw = arr.opt(i)) {
                    is String -> {
                        val t = raw.trim()
                        if (t.isNotBlank()) add(GistRawAnimeEntry(title = t, query = t))
                    }
                    is JSONObject -> {
                        val title = firstNonBlankString(raw, "title", "cleanTitle", "name", "query").orEmpty()
                        if (title.isBlank()) continue
                        val query = raw.optString("query", "").trim().ifBlank { title }
                        val sourceUrl = firstNonBlankString(
                            raw,
                            "sourcePageUrl",
                            "url",
                            "pageUrl",
                            "postUrl",
                            "seriesUrl",
                            "link",
                            "href"
                        )
                            .orEmpty()
                            .takeIf { isSafeHttpUrl(it) }
                            .orEmpty()
                        val poster = firstNonBlankString(raw, "posterUrl", "poster", "coverImage", "image", "thumbnail")
                            .orEmpty()
                            .takeIf { isSafeHttpUrl(it) }
                            .orEmpty()
                        val backdrop = firstNonBlankString(raw, "backdropUrl", "backdrop", "bannerImage", "banner", "heroImage")
                            .orEmpty()
                            .takeIf { isSafeHttpUrl(it) }
                            .orEmpty()
                        val ratio = firstNonBlankString(raw, "aspectRatio", "cardRatio", "ratio").orEmpty()
                        val focusRaw = firstNonNullValue(raw, "focusX", "cropX", "horizontalAlign", "cropPosition", "align")
                        val focusX = if (focusRaw != null) parseAnimeFocusX(focusRaw, 50) else null
                        val focusYRaw = firstNonNullValue(raw, "focusY", "cropY", "verticalAlign", "bgPositionY")
                        val focusY = if (focusYRaw != null) parseAnimeFocusY(focusYRaw, 50) else null
                        val zoomRaw = firstNonNullValue(raw, "zoom", "backdropZoom", "coverZoom", "scale")
                        val backdropZoom = if (zoomRaw != null) parseAnimeBackdropZoom(zoomRaw, 1.0f) else null
                        val anilistId = raw.optInt("anilistId", 0)
                        val year = firstNonBlankString(raw, "year", "seasonYear", "releaseYear").orEmpty()
                        val score = firstNonBlankString(raw, "score", "rating", "averageScore").orEmpty()
                        val synopsis = firstNonBlankString(raw, "synopsis", "description", "overview").orEmpty()
                        val format = firstNonBlankString(raw, "format", "type").orEmpty()
                        val genres = buildList {
                            val gArr = raw.optJSONArray("genres")
                            if (gArr != null) {
                                for (gIdx in 0 until gArr.length()) {
                                    val g = gArr.optString(gIdx, "").trim()
                                    if (g.isNotBlank()) add(g)
                                }
                            } else {
                                val gStr = raw.optString("genres", "").trim()
                                if (gStr.isNotBlank()) {
                                    gStr.split(",").map { it.trim() }.filter { it.isNotBlank() }.forEach { add(it) }
                                }
                            }
                        }

                        add(
                            GistRawAnimeEntry(
                                title = title,
                                query = query,
                                sourcePageUrl = sourceUrl,
                                posterUrl = poster,
                                backdropUrl = backdrop,
                                aspectRatio = ratio,
                                focusX = focusX,
                                focusY = focusY,
                                backdropZoom = backdropZoom,
                                anilistId = anilistId,
                                year = year,
                                score = score,
                                genres = genres,
                                synopsis = synopsis,
                                format = format
                            )
                        )
                    }
                }
            }
        }
    }

    private fun firstNonBlankString(obj: JSONObject, vararg keys: String): String? {
        for (k in keys) {
            if (!obj.isNull(k)) {
                val s = obj.optString(k, "").trim()
                if (s.isNotBlank()) return s
            }
        }
        return null
    }

    private fun firstNonNullValue(obj: JSONObject, vararg keys: String): Any? {
        for (k in keys) {
            if (obj.has(k) && !obj.isNull(k)) {
                val v = obj.opt(k)
                if (v != null && v.toString().isNotBlank()) return v
            }
        }
        return null
    }

    // ==================== Instant Cached Home Feed + Parallel All-Section Refresh ====================

    fun getCachedHomeFeed(): AnimeHomeFeedResult? {
        memoryCachedHomeFeed?.let { cached ->
            val hasValidPosters = cached.categories.any { cat -> cat.entries.any { it.posterUrl.isNotBlank() } }
            if (hasValidPosters && (cached.categories.isNotEmpty() || cached.heroSlides.isNotEmpty())) {
                return cached
            }
        }
        val ctx = MovimeHubApp.appContext ?: return null
        return try {
            val rawJson = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_HOME_FEED_JSON, null)
            if (rawJson.isNullOrBlank()) return null
            val parsed = deserializeHomeFeedJson(JSONObject(rawJson))
            val validCategories = parsed.categories
                .map { cat -> cat.copy(entries = cat.entries.filter { it.posterUrl.isNotBlank() }) }
                .filter { it.entries.isNotEmpty() }
            val validHeroes = parsed.heroSlides.filter { it.posterUrl.isNotBlank() || it.backdropUrl.isNotBlank() }
            val sanitized = parsed.copy(heroSlides = validHeroes, categories = validCategories)
            if (sanitized.categories.isNotEmpty() || sanitized.heroSlides.isNotEmpty()) {
                memoryCachedHomeFeed = sanitized
                sanitized.heroSlides.forEach { entry ->
                    if (entry.posterUrl.isNotBlank()) {
                        val key = "${entry.item.url.ifBlank { entry.item.rawTitle }}__16:9__${entry.item.focusX}"
                        enrichedCatalogCache.putIfAbsent(key, entry)
                    }
                }
                sanitized.categories.forEach { cat ->
                    cat.entries.forEach { entry ->
                        if (entry.posterUrl.isNotBlank()) {
                            val key = "${entry.item.url.ifBlank { entry.item.rawTitle }}__${cat.cardRatio}__${cat.focusX}"
                            enrichedCatalogCache.putIfAbsent(key, entry)
                        }
                    }
                }
                sanitized
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun saveCachedHomeFeed(result: AnimeHomeFeedResult) {
        val validCategories = result.categories
            .map { cat -> cat.copy(entries = cat.entries.filter { it.posterUrl.isNotBlank() }) }
            .filter { it.entries.isNotEmpty() }
        val validHeroes = result.heroSlides.filter { it.posterUrl.isNotBlank() || it.backdropUrl.isNotBlank() }
        if (validCategories.isEmpty() && validHeroes.isEmpty()) return
        val sanitized = result.copy(heroSlides = validHeroes, categories = validCategories)
        memoryCachedHomeFeed = sanitized
        val ctx = MovimeHubApp.appContext ?: return
        try {
            val jsonStr = serializeHomeFeedJson(sanitized).toString()
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_HOME_FEED_JSON, jsonStr)
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun serializeHomeFeedJson(result: AnimeHomeFeedResult): JSONObject {
        return JSONObject().apply {
            put("syncStatus", result.syncStatus.name)
            put("baseUrl", result.baseUrl)
            put("heroSlides", JSONArray().apply {
                result.heroSlides.forEach { put(serializeEnrichedEntry(it)) }
            })
            put("categories", JSONArray().apply {
                result.categories.forEach { cat ->
                    put(JSONObject().apply {
                        put("id", cat.id)
                        put("title", cat.title)
                        put("cardRatio", cat.cardRatio)
                        put("focusX", cat.focusX)
                        put("focusY", cat.focusY)
                        put("backdropZoom", cat.backdropZoom.toDouble())
                        put("entries", JSONArray().apply {
                            cat.entries.forEach { put(serializeEnrichedEntry(it)) }
                        })
                    })
                }
            })
        }
    }

    private fun serializeEnrichedEntry(entry: EnrichedAnimeEntry): JSONObject {
        return JSONObject().apply {
            put("id", entry.item.id)
            put("rawTitle", entry.item.rawTitle)
            put("url", entry.item.url)
            put("sitePoster", entry.item.sitePoster)
            put("overridePoster", entry.item.overridePoster)
            put("overrideBackdrop", entry.item.overrideBackdrop)
            put("aspectRatio", entry.item.aspectRatio)
            put("focusX", entry.item.focusX)
            put("focusY", entry.item.focusY)
            put("backdropZoom", entry.item.backdropZoom.toDouble())
            put("sourceName", entry.item.sourceName)
            put("extraSourceUrls", JSONArray(entry.item.extraSourceUrls))
            put("availableLanguages", JSONArray(entry.item.availableLanguages))
            put("posterUrl", entry.posterUrl)
            put("backdropUrl", entry.backdropUrl)
            put("displayCleanName", entry.displayCleanName)
            entry.meta?.let { m ->
                put("meta", JSONObject().apply {
                    put("anilistId", m.anilistId)
                    put("format", m.format)
                    put("score", m.score)
                    put("year", m.year)
                    put("genres", JSONArray(m.genres))
                    put("overview", m.overview)
                })
            }
        }
    }

    private fun deserializeHomeFeedJson(root: JSONObject): AnimeHomeFeedResult {
        val statusName = root.optString("syncStatus", AnimeSyncStatus.SYNCED_ADMIN_GIST.name)
        val status = runCatching { AnimeSyncStatus.valueOf(statusName) }
            .getOrDefault(AnimeSyncStatus.SYNCED_ADMIN_GIST)
        val bUrl = root.optString("baseUrl", DEFAULT_BASE_URL).ifBlank { DEFAULT_BASE_URL }

        val heroesArr = root.optJSONArray("heroSlides")
        val heroes = buildList {
            if (heroesArr != null) {
                for (i in 0 until heroesArr.length()) {
                    heroesArr.optJSONObject(i)?.let { obj ->
                        deserializeEnrichedEntry(obj)?.let { add(it) }
                    }
                }
            }
        }

        val catsArr = root.optJSONArray("categories")
        val categories = buildList {
            if (catsArr != null) {
                for (i in 0 until catsArr.length()) {
                    val cObj = catsArr.optJSONObject(i) ?: continue
                    val cId = cObj.optString("id", "cat_$i")
                    val cTitle = cObj.optString("title", "")
                    if (cTitle.isBlank()) continue
                    val cRatio = normalizeAnimeAspectRatio(cObj.optString("cardRatio", "2:3"), "2:3")
                    val cFocus = cObj.optInt("focusX", 50).coerceIn(0, 100)
                    val cFocusY = cObj.optInt("focusY", 50).coerceIn(0, 100)
                    val cZoom = cObj.optDouble("backdropZoom", 1.0).toFloat().coerceIn(1.0f, 2.5f)
                    val entriesArr = cObj.optJSONArray("entries")
                    val entries = buildList {
                        if (entriesArr != null) {
                            for (j in 0 until entriesArr.length()) {
                                entriesArr.optJSONObject(j)?.let { eObj ->
                                    deserializeEnrichedEntry(eObj)?.let { add(it) }
                                }
                            }
                        }
                    }
                    if (entries.isNotEmpty()) {
                        add(
                            AnimeCategorySection(
                                id = cId,
                                title = cTitle,
                                cardRatio = cRatio,
                                focusX = cFocus,
                                focusY = cFocusY,
                                backdropZoom = cZoom,
                                entries = entries
                            )
                        )
                    }
                }
            }
        }

        return AnimeHomeFeedResult(
            syncStatus = status,
            baseUrl = bUrl,
            heroSlides = heroes,
            categories = categories,
            pendingCategories = emptyList()
        )
    }

    private fun deserializeEnrichedEntry(obj: JSONObject): EnrichedAnimeEntry? {
        val rawTitle = obj.optString("rawTitle", "").trim()
        if (rawTitle.isBlank()) return null
        val extrasArr = obj.optJSONArray("extraSourceUrls")
        val extras = buildList {
            if (extrasArr != null) {
                for (i in 0 until extrasArr.length()) {
                    val s = extrasArr.optString(i, "").trim()
                    if (s.isNotBlank()) add(s)
                }
            }
        }
        val langsArr = obj.optJSONArray("availableLanguages")
        val langs = buildList {
            if (langsArr != null) {
                for (i in 0 until langsArr.length()) {
                    val s = langsArr.optString(i, "").trim()
                    if (s.isNotBlank()) add(s)
                }
            }
        }
        val metaObj = obj.optJSONObject("meta")
        val meta = metaObj?.let { m ->
            val gArr = m.optJSONArray("genres")
            val genres = buildList {
                if (gArr != null) {
                    for (i in 0 until gArr.length()) {
                        val g = gArr.optString(i, "").trim()
                        if (g.isNotBlank()) add(g)
                    }
                }
            }
            AnimeMeta(
                anilistId = m.optInt("anilistId", 0),
                format = m.optString("format", "TV"),
                score = m.optString("score", ""),
                year = m.optString("year", ""),
                genres = genres,
                overview = m.optString("overview", "")
            )
        }

        val item = AnimeCatalogItem(
            id = obj.optString("id", ""),
            rawTitle = rawTitle,
            url = obj.optString("url", ""),
            sitePoster = obj.optString("sitePoster", ""),
            overridePoster = obj.optString("overridePoster", ""),
            overrideBackdrop = obj.optString("overrideBackdrop", ""),
            aspectRatio = normalizeAnimeAspectRatio(obj.optString("aspectRatio", "2:3"), "2:3"),
            focusX = obj.optInt("focusX", 50).coerceIn(0, 100),
            focusY = obj.optInt("focusY", 50).coerceIn(0, 100),
            backdropZoom = obj.optDouble("backdropZoom", 1.0).toFloat().coerceIn(1.0f, 2.5f),
            sourceName = obj.optString("sourceName", ""),
            extraSourceUrls = extras,
            availableLanguages = langs
        )

        return EnrichedAnimeEntry(
            item = item,
            meta = meta,
            posterUrl = obj.optString("posterUrl", ""),
            backdropUrl = obj.optString("backdropUrl", ""),
            displayCleanName = obj.optBoolean("displayCleanName", false)
        )
    }

    suspend fun loadHomeFeed(forceReloadConfig: Boolean = true): AnimeHomeFeedResult = coroutineScope {
        // Prewarm all 40 curated Home feed AniList IDs in a single batched GraphQL call (~350ms) in parallel with config & scraper preview
        val prewarmDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(8500L) {
                metadataService.prewarmCuratedHomeMetadata()
            }
        }

        val configDeferred = async(Dispatchers.IO) {
            if (forceReloadConfig) {
                loadRemoteConfigAndGist()
            } else {
                AnimeRemoteConfigResult(
                    baseUrl = baseUrl,
                    animeSaltBaseUrl = animeSaltBaseUrl,
                    watchAnimeWorldBaseUrl = watchAnimeWorldBaseUrl,
                    syncStatus = AnimeSyncStatus.DIRECT_ANILIST,
                    gistHeroes = emptyList(),
                    gistSections = emptyList()
                )
            }
        }

        // Fast instant preview directly from AnimeSalt home page (uses verified AniList poster if exact-matched, else sitePoster)
        val fastHomePreviewDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(4500L) {
                val scraped = animeSaltScraper.fetchHomePreviewItems(limit = 12)
                prewarmDeferred.await()
                if (scraped.isNotEmpty()) {
                    val entries = scraped.map { it ->
                        val catItem = unifiedMerger.toCatalogItem(it)
                        val clean = UnifiedAnimeMerger.stripSeasonAndTags(catItem.rawTitle).ifBlank { catItem.rawTitle }
                        val verifiedMeta = metadataService.getCachedMetadataIfAvailable(catItem.rawTitle)
                        val bestPoster = verifiedMeta?.posterUrl?.ifBlank { catItem.sitePoster } ?: catItem.sitePoster
                        val bestBackdrop = verifiedMeta?.backdropUrl?.ifBlank { bestPoster } ?: bestPoster
                        EnrichedAnimeEntry(
                            item = catItem,
                            meta = verifiedMeta?.animeMeta,
                            posterUrl = bestPoster,
                            backdropUrl = bestBackdrop,
                            displayCleanName = true
                        ).also { entry ->
                            if (catItem.url.isNotBlank()) {
                                enrichedCatalogCache.putIfAbsent("${catItem.url}__2:3__50", entry)
                            }
                            if (clean.isNotBlank()) {
                                enrichedCatalogCache.putIfAbsent("${clean}__2:3__50", entry)
                            }
                        }
                    }
                    AnimeCategorySection(
                        id = "latest_releases",
                        title = "Latest Releases",
                        cardRatio = "2:3",
                        entries = entries
                    )
                } else null
            }
        }

        val config = configDeferred.await()
        prewarmDeferred.await()

        val activeCats = if (config.gistSections.isNotEmpty()) {
            config.gistSections
        } else {
            DefaultAnimeCategories.sections
        }

        val resolvedHeroesDeferred = async {
            withTimeoutOrNull(9500L) {
                config.gistHeroes.take(8).map { rawHero ->
                    async { resolveGistEntryToPlayable(rawHero, fallbackRatio = "16:9", fallbackFocusX = 50) }
                }.awaitAll().filterNotNull()
            }.orEmpty()
        }

        // Resolve ALL category sections concurrently (hits prewarmed memory cache in 0ms for all curated titles!)
        val allCatsDeferred = activeCats.mapIndexed { idx, cat ->
            async {
                withTimeoutOrNull(11000L) {
                    resolveCategorySection(cat, maxItems = 10, categoryIndex = idx)
                }
            }
        }

        val explicitHeroes = resolvedHeroesDeferred.await()
        val resolvedCategories = allCatsDeferred.awaitAll()
            .filterNotNull()
            .filter { it.entries.isNotEmpty() }
        val fastPreview = fastHomePreviewDeferred.await()?.takeIf { it.entries.isNotEmpty() }

        val allCategories = buildList {
            addAll(resolvedCategories)
            if (fastPreview != null && resolvedCategories.none { it.id == fastPreview.id }) {
                add(fastPreview)
            }
        }

        // Put Admin Gist Hero Banners FIRST at #1, and top up to 5 slides if fewer than 5 were added in Admin Console
        val finalHeroes = buildList {
            val seenFranchises = HashSet<String>()
            for (hero in explicitHeroes) {
                val fKey = getAnimeFranchiseKey(hero.item.rawTitle)
                if (seenFranchises.add(fKey)) {
                    add(hero)
                }
            }
            if (size < 5) {
                val pool = allCategories.flatMap { it.entries }
                val withBackdrop = pool.filter { it.backdropUrl.isNotBlank() }
                val sourcePool = if (withBackdrop.isNotEmpty()) withBackdrop else pool
                for (e in sourcePool) {
                    val fKey = getAnimeFranchiseKey(e.item.rawTitle)
                    if (seenFranchises.add(fKey)) {
                        add(e)
                    }
                    if (size >= 5) break
                }
            }
        }

        val result = AnimeHomeFeedResult(
            syncStatus = config.syncStatus,
            baseUrl = config.baseUrl,
            heroSlides = finalHeroes,
            categories = allCategories,
            pendingCategories = emptyList(),
            updateInfo = config.updateInfo,
            scraperDomains = getScraperDomainsStatus()
        )
        if (allCategories.isNotEmpty() || finalHeroes.isNotEmpty()) {
            saveCachedHomeFeed(result)
        }
        result
    }

    suspend fun resolveCategorySection(
        cat: AnimeCategorySection,
        maxItems: Int = 12,
        categoryIndex: Int = 0
    ): AnimeCategorySection = coroutineScope {
        // When the Admin Console explicitly curated items for this category (e.g. "Ghibli Studio", "Must Watch Movie"),
        // preserve EVERY Admin-added item in exact order and NEVER pad with random fallback anime/series!
        if (cat.rawItems.isNotEmpty()) {
            val adminLimit = maxOf(maxItems, 40)
            val resolvedAdmin = cat.rawItems.take(adminLimit).map { rawIt ->
                async { resolveGistEntryToPlayable(rawIt, cat.cardRatio, cat.focusX, cat.focusY, cat.backdropZoom) }
            }.awaitAll().filterNotNull()

            val dedupedAdmin = mutableListOf<EnrichedAnimeEntry>()
            val seenKeys = HashSet<String>()
            for (adminEntry in resolvedAdmin) {
                val key = adminEntry.item.rawTitle.trim().lowercase(Locale.US)
                    .ifBlank { getAnimeFranchiseKey(adminEntry.item.rawTitle) }
                if (seenKeys.add(key)) {
                    dedupedAdmin.add(adminEntry)
                }
            }
            if (dedupedAdmin.isNotEmpty()) {
                return@coroutineScope cat.copy(entries = dedupedAdmin)
            }
        }

        // Only auto-populate query-based categories that have NO explicit Admin items
        val fallbackEntries = resolveQueryBasedCategory(
            cat = cat,
            maxItems = maxItems,
            categoryIndex = categoryIndex
        )
        cat.copy(entries = fallbackEntries)
    }

    private suspend fun resolveQueryBasedCategory(
        cat: AnimeCategorySection,
        maxItems: Int = 8,
        categoryIndex: Int = 0
    ): List<EnrichedAnimeEntry> {
        // NEVER search AniList for a literal category header name like "Suggested For You", "Peak", or "Must Watch"!
        val genericHeaderNames = setOf(
            "trending", "suggested for you", "suggested", "for you", "recommended",
            "peak", "must watch", "must-watch", "popular", "beginner friendly",
            "beginner", "top anime", "latest", "movies", "series"
        )
        val validQueries = cat.queries.filter { q ->
            val cleanQ = q.trim()
            cleanQ.isNotBlank() &&
                !cleanQ.equals(cat.title.trim(), ignoreCase = true) &&
                cleanQ.lowercase(Locale.US) !in genericHeaderNames &&
                !isUnhostedHomeTitle(cleanQ)
        }
        val queries = validQueries.ifEmpty {
            fallbackQueriesForEmptyGistCategory(cat.title, categoryIndex)
        }.take(maxItems)
        val catLower = cat.title.lowercase(Locale.US)
        val isMovieCategory = catLower.contains("marvel") || catLower.contains("peak movie") ||
            catLower.contains("bollywood") || catLower.contains("hollywood")
        val isSeriesCategory = catLower.contains("webseries") || catLower.contains("web series") ||
            catLower.contains("web-series")
        val rawItems = queries.map { q ->
            AnimeCatalogItem(
                rawTitle = q,
                aspectRatio = cat.cardRatio,
                focusX = cat.focusX,
                focusY = cat.focusY,
                backdropZoom = cat.backdropZoom,
                isMovieHint = isMovieCategory,
                isSeriesHint = isSeriesCategory
            )
        }
        return enrichItems(
            items = rawItems,
            limit = maxItems,
            defaultRatio = cat.cardRatio,
            defaultFocusX = cat.focusX,
            displayCleanName = true
        )
    }

    private fun fallbackQueriesForEmptyGistCategory(
        categoryTitle: String,
        categoryIndex: Int
    ): List<String> {
        val lower = categoryTitle.lowercase(Locale.US)
        return when {
            lower.contains("marvel") -> listOf(
                "Avengers Endgame", "Spider-Man No Way Home", "Deadpool Wolverine",
                "Doctor Strange", "Iron Man", "Thor Ragnarok", "Guardians of the Galaxy"
            )
            lower.contains("webseries") || lower.contains("web series") || lower.contains("web-series") -> listOf(
                "Stranger Things", "Mirzapur", "Panchayat", "Breaking Bad",
                "Money Heist", "The Boys", "Squid Game", "Wednesday"
            )
            lower.contains("peak movie") || lower.contains("bollywood") || lower.contains("hollywood") -> listOf(
                "Interstellar", "Inception", "Pushpa 2", "Kalki 2898 AD",
                "Dune Part Two", "Oppenheimer", "Animal", "Jawan"
            )
            lower.contains("trending") -> listOf(
                "Solo Leveling", "Demon Slayer", "Jujutsu Kaisen", "Dan Da Dan",
                "Kaiju No. 8", "Chainsaw Man", "Spy x Family", "Sakamoto Days"
            )
            lower.contains("suggest") || lower.contains("recommend") || lower.contains("for you") -> listOf(
                "Frieren", "Shangri-La Frontier", "Mushoku Tensei", "Oshi no Ko",
                "Horimiya", "My Dress-Up Darling", "Blue Box", "Mashle"
            )
            lower.contains("peak anime") || lower.contains("peak") || lower.contains("top") || lower.contains("best") -> listOf(
                "Attack on Titan", "One Piece", "Bleach", "Hunter x Hunter",
                "Naruto", "Blue Lock", "Death Note", "Vinland Saga"
            )
            lower.contains("ghibli") -> listOf(
                "Spirited Away", "My Neighbor Totoro", "Howl's Moving Castle", "Kiki's Delivery Service",
                "Grave of the Fireflies", "Ponyo", "The Wind Rises", "Princess Mononoke"
            )
            lower.contains("movie") || lower.contains("film") -> listOf(
                "Your Name", "Weathering With You", "Suzume", "A Silent Voice",
                "I Want to Eat Your Pancreas", "Wolf Children", "A Whisker Away", "The Boy and the Heron"
            )
            lower.contains("must watch") || lower.contains("must-watch") || lower.contains("popular") -> listOf(
                "Your Name", "Spirited Away", "A Silent Voice", "Jujutsu Kaisen 0",
                "Suzume", "Weathering With You", "Wind Breaker", "Haikyu!!"
            )
            lower.contains("beginner") || lower.contains("starter") -> listOf(
                "Spy x Family", "My Hero Academia", "Demon Slayer", "One Punch Man",
                "Death Note", "Haikyu!!", "Naruto", "Jujutsu Kaisen"
            )
            lower.contains("action") || lower.contains("shonen") -> listOf(
                "Naruto", "Bleach", "One Piece", "Attack on Titan",
                "Dragon Ball Super", "My Hero Academia", "Hunter x Hunter", "Black Clover"
            )
            lower.contains("fantasy") || lower.contains("isekai") -> listOf(
                "Shangri-La Frontier", "Frieren", "That Time I Got Reincarnated as a Slime", "Overlord",
                "Mushoku Tensei", "The Rising of the Shield Hero", "Mashle", "Goblin Slayer"
            )
            lower.contains("romance") || lower.contains("slice") || lower.contains("drama") -> listOf(
                "Horimiya", "My Dress-Up Darling", "Kaguya-sama: Love is War", "Fruits Basket",
                "Rent-a-Girlfriend", "Oshi no Ko", "Blue Box", "Alya Sometimes Hides Her Feelings in Russian"
            )
            else -> {
                val defaults = DefaultAnimeCategories.sections
                defaults[categoryIndex.coerceAtLeast(0) % defaults.size].queries
            }
        }
    }

    private suspend fun resolveGistEntryToPlayable(
        rawObj: GistRawAnimeEntry,
        fallbackRatio: String = "2:3",
        fallbackFocusX: Int = 50,
        fallbackFocusY: Int = 50,
        fallbackZoom: Float = 1.0f
    ): EnrichedAnimeEntry? {
        val title = rawObj.title.trim()
        val effectiveQuery = rawObj.query.trim().ifBlank { title }
        if (title.isBlank()) return null

        val sourceUrl = rawObj.sourcePageUrl.trim()
        val explicitAdminPoster = rawObj.posterUrl.trim()
        val overrideBackdrop = rawObj.backdropUrl.trim()
        val aspectRatio = normalizeAnimeAspectRatio(rawObj.aspectRatio, fallbackRatio)
        val focusX = rawObj.focusX?.coerceIn(0, 100) ?: fallbackFocusX
        val focusY = rawObj.focusY?.coerceIn(0, 100) ?: fallbackFocusY
        val backdropZoom = rawObj.backdropZoom?.coerceIn(1.0f, 2.5f) ?: fallbackZoom
        val isExplicitMovie = rawObj.format.equals("MOVIE", ignoreCase = true) ||
            rawObj.format.contains("movie", ignoreCase = true)

        val cacheKey = "${sourceUrl.ifBlank { effectiveQuery }}__${aspectRatio}__${focusX}__${focusY}__${backdropZoom}"
        enrichedCatalogCache[cacheKey]?.let { cached ->
            if (cached.posterUrl.isNotBlank() && explicitAdminPoster.isBlank() && overrideBackdrop.isBlank()) {
                return cached
            }
        }

        val item = AnimeCatalogItem(
            rawTitle = effectiveQuery,
            url = sourceUrl,
            overridePoster = explicitAdminPoster,
            overrideBackdrop = overrideBackdrop,
            aspectRatio = aspectRatio,
            focusX = focusX,
            focusY = focusY,
            backdropZoom = backdropZoom,
            isMovieHint = isExplicitMovie
        )

        // Fast 0ms path if Gist item already has explicit admin poster or prewarmed cache metadata
        val cachedMeta = metadataService.getCachedMetadataIfAvailable(effectiveQuery)
        val hasGistMeta = rawObj.year.isNotBlank() ||
            rawObj.score.isNotBlank() ||
            rawObj.genres.isNotEmpty() ||
            rawObj.synopsis.isNotBlank() ||
            rawObj.anilistId > 0

        val metaRes = if (explicitAdminPoster.isNotBlank() && (hasGistMeta || cachedMeta != null)) {
            val baseMeta = cachedMeta?.animeMeta
            val combinedMeta = AnimeMeta(
                anilistId = if (rawObj.anilistId > 0) rawObj.anilistId else (baseMeta?.anilistId ?: 0),
                format = rawObj.format.ifBlank { baseMeta?.format ?: "TV" },
                score = rawObj.score.ifBlank { baseMeta?.score.orEmpty() },
                year = rawObj.year.ifBlank { baseMeta?.year.orEmpty() },
                genres = rawObj.genres.ifEmpty { baseMeta?.genres.orEmpty() },
                overview = rawObj.synopsis.ifBlank { baseMeta?.overview.orEmpty() }
            )
            ResolvedAnimeMetadata(
                animeMeta = combinedMeta,
                posterUrl = explicitAdminPoster,
                backdropUrl = overrideBackdrop.ifBlank { cachedMeta?.backdropUrl.orEmpty() }.ifBlank { explicitAdminPoster }
            )
        } else {
            val resolved = metadataService.resolveMetadataAndPoster(
                rawTitle = title,
                sitePoster = "",
                overridePoster = explicitAdminPoster,
                overrideBackdrop = overrideBackdrop
            )
            if (hasGistMeta) {
                val baseMeta = resolved.animeMeta
                resolved.copy(
                    animeMeta = AnimeMeta(
                        anilistId = if (rawObj.anilistId > 0) rawObj.anilistId else (baseMeta?.anilistId ?: 0),
                        format = rawObj.format.ifBlank { baseMeta?.format ?: "TV" },
                        score = rawObj.score.ifBlank { baseMeta?.score.orEmpty() },
                        year = rawObj.year.ifBlank { baseMeta?.year.orEmpty() },
                        genres = rawObj.genres.ifEmpty { baseMeta?.genres.orEmpty() },
                        overview = rawObj.synopsis.ifBlank { baseMeta?.overview.orEmpty() }
                    )
                )
            } else {
                resolved
            }
        }

        var resolvedPoster = metaRes.posterUrl
        var resolvedSourceUrl = sourceUrl
        var resolvedSourceName = when {
            MovieBoxProvider.isMovieBoxUrl(resolvedSourceUrl) -> MovieBoxProvider.SOURCE_NAME
            hdHub4uScraper.matchesUrl(resolvedSourceUrl) -> HDHub4uScraper.SOURCE_NAME
            else -> ""
        }
        val isSeriesHint = rawObj.format.equals("SERIES", ignoreCase = true) ||
            rawObj.format.equals("WEBSERIES", ignoreCase = true)
        if (resolvedPoster.isBlank() || (resolvedSourceUrl.isBlank() && rawObj.isMovieOrSeriesHint)) {
            val mbMatch = if (rawObj.isMovieOrSeriesHint) {
                withTimeoutOrNull(5500L) {
                    movieBoxProvider.searchCatalogItems(effectiveQuery).firstOrNull {
                        UnifiedAnimeMerger.computeTitleMatchScore(effectiveQuery, it.title) >= 70
                    }
                }
            } else null
            val hdhubMatch = if (mbMatch == null && rawObj.isMovieOrSeriesHint) {
                withTimeoutOrNull(4500L) {
                    hdHub4uScraper.searchMoviesAndSeries(effectiveQuery).firstOrNull()
                }
            } else null
            val scraperMatch = mbMatch ?: hdhubMatch ?: withTimeoutOrNull(4500L) {
                unifiedMerger.findBestPlayableByTitle(effectiveQuery)
            } ?: if (!rawObj.isMovieOrSeriesHint) {
                withTimeoutOrNull(3500L) { hdHub4uScraper.searchMoviesAndSeries(effectiveQuery).firstOrNull() }
            } else null
            if (scraperMatch != null) {
                if (resolvedPoster.isBlank()) resolvedPoster = scraperMatch.imageUrl
                if (resolvedSourceUrl.isBlank()) {
                    resolvedSourceUrl = scraperMatch.url
                    resolvedSourceName = when {
                        MovieBoxProvider.isMovieBoxUrl(resolvedSourceUrl) -> MovieBoxProvider.SOURCE_NAME
                        hdHub4uScraper.matchesUrl(resolvedSourceUrl) -> HDHub4uScraper.SOURCE_NAME
                        else -> resolvedSourceName
                    }
                }
            }
        }

        val entry = EnrichedAnimeEntry(
            item = item.copy(
                url = resolvedSourceUrl,
                sitePoster = resolvedPoster,
                sourceName = resolvedSourceName,
                isSeriesHint = isSeriesHint
            ),
            meta = metaRes.animeMeta,
            posterUrl = resolvedPoster,
            backdropUrl = metaRes.backdropUrl.ifBlank { resolvedPoster },
            displayCleanName = false
        )
        if (cacheKey.isNotBlank() && entry.posterUrl.isNotBlank()) {
            enrichedCatalogCache[cacheKey] = entry
        }
        return entry
    }

    private suspend fun enrichItems(
        items: List<AnimeCatalogItem>,
        limit: Int = 12,
        defaultRatio: String = "2:3",
        defaultFocusX: Int = 50,
        displayCleanName: Boolean = false
    ): List<EnrichedAnimeEntry> = coroutineScope {
        items.take(limit).map { item ->
            async {
                val ratio = normalizeAnimeAspectRatio(item.aspectRatio, defaultRatio)
                val focus = item.focusX.coerceIn(0, 100)
                val cacheKey = "${item.url.ifBlank { item.rawTitle }}__${ratio}__${focus}"
                enrichedCatalogCache[cacheKey]?.let { cached ->
                    if (cached.posterUrl.isNotBlank()) {
                        return@async cached.copy(displayCleanName = displayCleanName)
                    }
                }
                val metaRes = withTimeoutOrNull(7500L) {
                    metadataService.resolveMetadataAndPoster(
                        rawTitle = item.rawTitle,
                        sitePoster = item.sitePoster,
                        overridePoster = item.overridePoster,
                        overrideBackdrop = item.overrideBackdrop
                    )
                }
                var resolvedPoster = metaRes?.posterUrl?.ifBlank { item.sitePoster } ?: item.sitePoster
                var resolvedUrl = item.url
                var resolvedExtras = item.extraSourceUrls
                var resolvedSourceName = item.sourceName
                if (item.isMovieHint || item.isSeriesHint) {
                    val mbCatMatch = withTimeoutOrNull(6500L) {
                        movieBoxProvider.searchCatalogItems(item.rawTitle).firstOrNull {
                            UnifiedAnimeMerger.computeTitleMatchScore(item.rawTitle, it.title) >= 70
                        }
                    }
                    if (mbCatMatch != null) {
                        resolvedPoster = mbCatMatch.imageUrl.ifBlank { resolvedPoster }
                        resolvedUrl = mbCatMatch.url
                        resolvedSourceName = MovieBoxProvider.SOURCE_NAME
                    }
                }
                if (resolvedPoster.isBlank() || (resolvedUrl.isBlank() && !item.isMovieHint && !item.isSeriesHint)) {
                    val scraperMatch = withTimeoutOrNull(4500L) {
                        unifiedMerger.findBestPlayableByTitle(item.rawTitle)
                    }
                    if (scraperMatch != null) {
                        if (resolvedPoster.isBlank()) resolvedPoster = scraperMatch.imageUrl
                        if (resolvedUrl.isBlank()) {
                            resolvedUrl = scraperMatch.url
                            resolvedExtras = scraperMatch.extraSourceUrls
                        }
                    }
                }
                val updatedItem = item.copy(
                    url = resolvedUrl,
                    sitePoster = item.sitePoster.ifBlank { resolvedPoster },
                    sourceName = resolvedSourceName.ifBlank { item.sourceName },
                    extraSourceUrls = resolvedExtras,
                    aspectRatio = ratio,
                    focusX = focus
                )
                val entry = EnrichedAnimeEntry(
                    item = updatedItem,
                    meta = metaRes?.animeMeta,
                    posterUrl = resolvedPoster,
                    backdropUrl = metaRes?.backdropUrl?.ifBlank { resolvedPoster } ?: resolvedPoster,
                    displayCleanName = displayCleanName
                )
                if (entry.posterUrl.isNotBlank()) {
                    enrichedCatalogCache[cacheKey] = entry
                }
                entry
            }
        }.awaitAll()
    }

    // ==================== Instant Unified Search (Scraper SitePoster Parity with LumiPlay) ====================

    suspend fun searchCatalog(query: String): List<EnrichedAnimeEntry> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()

        // Step 1: Run parallel scraper search across 4-Tier Anime Merger, HDHub4u, AND MovieBox
        val animeSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(11000L) {
                unifiedMerger.searchUnified(trimmed)
            }.orEmpty()
        }
        val movieSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(9500L) {
                hdHub4uScraper.searchMoviesAndSeries(trimmed)
            }.orEmpty()
        }
        val movieBoxSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(9500L) {
                movieBoxProvider.searchCatalogItems(trimmed)
            }.orEmpty()
        }
        val fourKHdSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(8500L) {
                fourKHdHubScraper.searchMoviesAndSeries(trimmed)
            }.orEmpty()
        }
        val dramachiSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(7500L) {
                dramachiScraper.searchMoviesAndSeries(trimmed)
            }.orEmpty()
        }
        val skymoviesSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(8000L) {
                skymoviesHdScraper.searchMoviesAndSeries(trimmed)
            }.orEmpty()
        }
        val netMirrorSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(7500L) {
                netMirrorScraper.searchMoviesAndSeries(trimmed)
            }.orEmpty()
        }
        val pulseHdSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(7000L) {
                pulseHdScraper.searchMoviesAndSeries(trimmed)
            }.orEmpty()
        }
        val animeItems = animeSearchDeferred.await()
        val movieItems = movieSearchDeferred.await()
        val movieBoxItems = movieBoxSearchDeferred.await()
        val fourKHdItems = fourKHdSearchDeferred.await()
        val dramachiItems = dramachiSearchDeferred.await()
        val skymoviesItems = skymoviesSearchDeferred.await()
        val netMirrorItems = netMirrorSearchDeferred.await()
        val pulseHdItems = pulseHdSearchDeferred.await()

        val combinedItems = buildList {
            val scoredAnime = animeItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title)
                Triple(item, "ANIME", s)
            }
            val scoredMovies = movieItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title)
                Triple(item, HDHub4uScraper.SOURCE_NAME, s)
            }
            val scoredPulseHd = pulseHdItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title) + 8
                Triple(item, PulseHdScraper.SOURCE_NAME, s)
            }
            val scoredNetMirror = netMirrorItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title) + 7
                Triple(item, NetMirrorScraper.SOURCE_NAME, s)
            }
            val scoredSkymovies = skymoviesItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title) + 4
                Triple(item, SkymoviesHdScraper.SOURCE_NAME, s)
            }
            val scoredFourKHd = fourKHdItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title) + 4
                Triple(item, FourKHdHubScraper.SOURCE_NAME, s)
            }
            val scoredDramachi = dramachiItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title) + 5
                Triple(item, DramachiScraper.SOURCE_NAME, s)
            }
            val scoredMovieBox = movieBoxItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title) + 6
                Triple(item, MovieBoxProvider.SOURCE_NAME, s)
            }
            addAll((scoredPulseHd + scoredNetMirror + scoredMovieBox + scoredDramachi + scoredFourKHd + scoredSkymovies + scoredMovies + scoredAnime).sortedByDescending { it.third }.map { it.first to it.second })
        }

        // Step 2: Build cards immediately using scraper sitePoster first, falling back to verified AniList poster
        val scraperEntries = combinedItems.take(36).map { (saltItem, originSource) ->
            val isFromHdHub = originSource == HDHub4uScraper.SOURCE_NAME
            val isFromFourKHd = originSource == FourKHdHubScraper.SOURCE_NAME
            val isFromSkymovies = originSource == SkymoviesHdScraper.SOURCE_NAME
            val isFromNetMirror = originSource == NetMirrorScraper.SOURCE_NAME
            val isFromPulseHd = originSource == PulseHdScraper.SOURCE_NAME
            val isFromDramachi = originSource == DramachiScraper.SOURCE_NAME
            val isFromMovieBox = originSource == MovieBoxProvider.SOURCE_NAME
            val isNonAnimeSource = isFromHdHub || isFromFourKHd || isFromSkymovies || isFromNetMirror || isFromPulseHd || isFromDramachi || isFromMovieBox
            val catItem = unifiedMerger.toCatalogItem(saltItem).let { base ->
                when {
                    isFromPulseHd -> base.copy(
                        sourceName = PulseHdScraper.SOURCE_NAME,
                        isMovieHint = saltItem.type.equals("MOVIE", ignoreCase = true),
                        isSeriesHint = !saltItem.type.equals("MOVIE", ignoreCase = true)
                    )
                    isFromNetMirror -> base.copy(
                        sourceName = NetMirrorScraper.SOURCE_NAME,
                        isMovieHint = saltItem.type.equals("MOVIE", ignoreCase = true),
                        isSeriesHint = !saltItem.type.equals("MOVIE", ignoreCase = true)
                    )
                    isFromMovieBox -> base.copy(
                        sourceName = MovieBoxProvider.SOURCE_NAME,
                        isMovieHint = saltItem.type.equals("MOVIE", ignoreCase = true),
                        isSeriesHint = !saltItem.type.equals("MOVIE", ignoreCase = true)
                    )
                    isFromSkymovies -> base.copy(
                        sourceName = SkymoviesHdScraper.SOURCE_NAME,
                        isMovieHint = saltItem.type.equals("MOVIE", ignoreCase = true),
                        isSeriesHint = !saltItem.type.equals("MOVIE", ignoreCase = true)
                    )
                    isFromDramachi -> base.copy(
                        sourceName = DramachiScraper.SOURCE_NAME,
                        isMovieHint = saltItem.type.equals("MOVIE", ignoreCase = true),
                        isSeriesHint = !saltItem.type.equals("MOVIE", ignoreCase = true)
                    )
                    isFromFourKHd -> base.copy(
                        sourceName = FourKHdHubScraper.SOURCE_NAME,
                        isMovieHint = saltItem.type.equals("MOVIE", ignoreCase = true),
                        isSeriesHint = !saltItem.type.equals("MOVIE", ignoreCase = true)
                    )
                    isFromHdHub -> base.copy(
                        sourceName = HDHub4uScraper.SOURCE_NAME,
                        isMovieHint = saltItem.type.equals("MOVIE", ignoreCase = true),
                        isSeriesHint = !saltItem.type.equals("MOVIE", ignoreCase = true)
                    )
                    else -> base
                }
            }
            val isSaltMovie = saltItem.type.equals("MOVIE", ignoreCase = true) || catItem.isMovieHint
            val cacheKey = "${catItem.url.ifBlank { catItem.rawTitle }}__2:3__50"
            val cached = enrichedCatalogCache[cacheKey]
            val verifiedMeta = if (isNonAnimeSource) null else metadataService.getCachedMetadataIfAvailable(catItem.rawTitle)
            if (cached != null && cached.posterUrl.isNotBlank()) {
                val bestPoster = catItem.sitePoster.ifBlank {
                    verifiedMeta?.posterUrl?.ifBlank { cached.posterUrl } ?: cached.posterUrl
                }
                val baseMeta = cached.meta ?: verifiedMeta?.animeMeta
                val effectiveMeta = if (isSaltMovie) {
                    (baseMeta ?: AnimeMeta(year = saltItem.year)).copy(format = "MOVIE")
                } else {
                    baseMeta ?: if (isFromMovieBox && saltItem.year.isNotBlank()) {
                        AnimeMeta(format = "SERIES", year = saltItem.year)
                    } else {
                        null
                    }
                }
                cached.copy(
                    item = cached.item.copy(
                        url = catItem.url,
                        sitePoster = catItem.sitePoster.ifBlank { cached.item.sitePoster },
                        sourceName = catItem.sourceName.ifBlank { cached.item.sourceName },
                        extraSourceUrls = catItem.extraSourceUrls,
                        availableLanguages = catItem.availableLanguages,
                        isMovieHint = cached.item.isMovieHint || isSaltMovie,
                        isSeriesHint = cached.item.isSeriesHint || catItem.isSeriesHint
                    ),
                    meta = effectiveMeta,
                    posterUrl = bestPoster,
                    backdropUrl = verifiedMeta?.backdropUrl?.ifBlank { bestPoster } ?: cached.backdropUrl.ifBlank { bestPoster }
                )
            } else {
                val bestPoster = catItem.sitePoster.ifBlank { verifiedMeta?.posterUrl.orEmpty() }
                val bestBackdrop = verifiedMeta?.backdropUrl?.ifBlank { bestPoster } ?: bestPoster
                val baseMeta = verifiedMeta?.animeMeta
                val effectiveMeta = if (isSaltMovie) {
                    (baseMeta ?: AnimeMeta(year = saltItem.year)).copy(format = "MOVIE")
                } else {
                    baseMeta ?: if (isFromMovieBox && saltItem.year.isNotBlank()) {
                        AnimeMeta(format = "SERIES", year = saltItem.year)
                    } else {
                        null
                    }
                }
                EnrichedAnimeEntry(
                    item = catItem.copy(isMovieHint = isSaltMovie),
                    meta = effectiveMeta,
                    posterUrl = bestPoster,
                    backdropUrl = bestBackdrop,
                    displayCleanName = false
                ).also { entry ->
                    if (entry.posterUrl.isNotBlank()) {
                        enrichedCatalogCache[cacheKey] = entry
                    }
                }
            }
        }

        // Step 3: Merge any matching cached catalog entries so known titles are never dropped on transient network hiccups
        val cachedMatches = enrichedCatalogCache.values
            .filter { entry ->
                UnifiedAnimeMerger.computeTitleMatchScore(trimmed, entry.item.rawTitle) >= 68
            }
            .distinctBy { UnifiedAnimeMerger.normalizeSeriesKey(it.item.rawTitle) }

        val mergedMap = LinkedHashMap<String, EnrichedAnimeEntry>()
        fun searchDedupKey(title: String, url: String): String {
            val cleaned = com.movime.hub.model.cleanAnimeTitle(title)
                .lowercase(Locale.US)
                .replace(Regex("""\b(19\d{2}|20\d{2}|4k|1080p|720p|480p|hindi|dual|multi|audio|full|movie|web|series|hdrip|webrip|bluray|hevc|x264|x265|esubs?)\b"""), " ")
                .replace(Regex("""[^a-z0-9]"""), "")
            return if (cleaned.length >= 3) cleaned else UnifiedAnimeMerger.normalizeSeriesKey(title).ifBlank { url }
        }
        for (entry in scraperEntries) {
            val key = searchDedupKey(entry.item.rawTitle, entry.item.url)
            val existing = mergedMap[key]
            if (existing == null) {
                mergedMap[key] = entry
            } else {
                // Keep the sharpest non-blurry poster (prefer non-imgcdn or higher-res over 166px/341px thumbnails)
                val existingLowRes = existing.posterUrl.isBlank() ||
                    existing.posterUrl.contains("/166/") ||
                    existing.posterUrl.contains("/341/") ||
                    existing.posterUrl.contains("imgcdn.kim")
                val candBetterPoster = entry.posterUrl.isNotBlank() &&
                    !entry.posterUrl.contains("/166/") &&
                    !entry.posterUrl.contains("/341/") &&
                    existingLowRes
                val mergedExtras = (existing.item.extraSourceUrls + listOf(entry.item.url) + entry.item.extraSourceUrls)
                    .filter { it.isNotBlank() && it != existing.item.url }
                    .distinct()
                mergedMap[key] = existing.copy(
                    posterUrl = if (candBetterPoster) entry.posterUrl else existing.posterUrl,
                    backdropUrl = if (existing.backdropUrl.isBlank()) entry.backdropUrl else existing.backdropUrl,
                    meta = existing.meta ?: entry.meta,
                    item = existing.item.copy(
                        sitePoster = if (candBetterPoster) entry.item.sitePoster else existing.item.sitePoster,
                        extraSourceUrls = mergedExtras
                    )
                )
            }
        }
        for (cachedEntry in cachedMatches) {
            val key = searchDedupKey(cachedEntry.item.rawTitle, cachedEntry.item.url)
            val existing = mergedMap[key]
            if (existing == null) {
                mergedMap[key] = cachedEntry
            } else {
                val existingLowRes = existing.posterUrl.isBlank() ||
                    existing.posterUrl.contains("/166/") ||
                    existing.posterUrl.contains("/341/") ||
                    existing.posterUrl.contains("imgcdn.kim")
                val candBetterPoster = cachedEntry.posterUrl.isNotBlank() &&
                    !cachedEntry.posterUrl.contains("/166/") &&
                    !cachedEntry.posterUrl.contains("/341/") &&
                    existingLowRes
                mergedMap[key] = existing.copy(
                    meta = existing.meta ?: cachedEntry.meta,
                    posterUrl = if (candBetterPoster) cachedEntry.posterUrl else existing.posterUrl.ifBlank { cachedEntry.posterUrl },
                    backdropUrl = existing.backdropUrl.ifBlank { cachedEntry.backdropUrl }
                )
            }
        }

        mergedMap.values.take(24).toList()
    }

    fun deduplicateSearchResults(items: List<AnimeCatalogItem>): List<AnimeCatalogItem> {
        val seen = LinkedHashMap<String, AnimeCatalogItem>()
        for (item in items) {
            val key = UnifiedAnimeMerger.normalizeSeriesKey(item.rawTitle).ifBlank { item.url }
            val existing = seen[key]
            if (existing == null) {
                seen[key] = item
            } else {
                val mergedExtras = (existing.extraSourceUrls + item.url + item.extraSourceUrls)
                    .filter { it.isNotBlank() && it != existing.url }
                    .distinct()
                val mergedLangs = (existing.availableLanguages + item.availableLanguages).distinct()
                seen[key] = existing.copy(
                    extraSourceUrls = mergedExtras,
                    availableLanguages = mergedLangs
                )
            }
        }
        return seen.values.toList()
    }

    suspend fun resolvePostUrlIfMissing(entry: EnrichedAnimeEntry): Pair<String, List<String>> = withContext(Dispatchers.IO) {
        val currentUrl = entry.item.url.trim()
        val currentExtras = entry.item.extraSourceUrls
        if (MovieBoxProvider.isMovieBoxUrl(currentUrl) ||
            PulseHdScraper.isPulseHdUrl(currentUrl) ||
            NetMirrorScraper.isNetMirrorUrl(currentUrl) ||
            FourKHdHubScraper.is4kHdHubUrl(currentUrl) ||
            SkymoviesHdScraper.isSkymoviesUrl(currentUrl) ||
            DramachiScraper.isDramachiUrl(currentUrl)
        ) {
            return@withContext Pair(currentUrl, currentExtras)
        }
        if (currentUrl.isNotBlank() &&
            isSafeHttpUrl(currentUrl) &&
            !unifiedMerger.isWatchAnimeWorldUrl(currentUrl)
        ) {
            return@withContext Pair(currentUrl, currentExtras)
        }
        val queryTitle = entry.cleanTitleText.ifBlank { entry.item.rawTitle }
        val preferHdHub = entry.item.sourceName.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true) ||
            entry.item.sourceName.equals(MovieBoxProvider.SOURCE_NAME, ignoreCase = true) ||
            entry.isWebSeries ||
            (entry.isMovie && (entry.meta?.anilistId ?: 0) == 0)
        if (preferHdHub) {
            val mbMatch = withTimeoutOrNull(6500L) {
                movieBoxProvider.searchCatalogItems(queryTitle).firstOrNull {
                    UnifiedAnimeMerger.computeTitleMatchScore(queryTitle, it.title) >= 75
                }
            }
            if (mbMatch != null) {
                val allExtras = (listOf(currentUrl) + currentExtras).filter { it.isNotBlank() && it != mbMatch.url }.distinct()
                return@withContext Pair(mbMatch.url, allExtras)
            }
            val hdMatch = withTimeoutOrNull(6500L) {
                hdHub4uScraper.searchMoviesAndSeries(queryTitle).firstOrNull()
            }
            if (hdMatch != null) {
                val allExtras = (listOf(currentUrl) + currentExtras).filter { it.isNotBlank() && it != hdMatch.url }.distinct()
                return@withContext Pair(hdMatch.url, allExtras)
            }
        }
        val bestMatch = unifiedMerger.findBestPlayableByTitle(queryTitle, entry.allSearchTitles)
        if (bestMatch != null) {
            val allExtras = (listOf(currentUrl) + currentExtras + bestMatch.extraSourceUrls)
                .filter { it.isNotBlank() && it != bestMatch.url }
                .distinct()
            Pair(bestMatch.url, allExtras)
        } else {
            val fallbackMb = withTimeoutOrNull(5500L) {
                movieBoxProvider.searchCatalogItems(queryTitle).firstOrNull {
                    UnifiedAnimeMerger.computeTitleMatchScore(queryTitle, it.title) >= 75
                }
            }
            if (fallbackMb != null) {
                Pair(fallbackMb.url, currentExtras)
            } else {
                val fallbackHd = withTimeoutOrNull(5500L) {
                    hdHub4uScraper.searchMoviesAndSeries(queryTitle).firstOrNull()
                }
                if (fallbackHd != null) {
                    Pair(fallbackHd.url, currentExtras)
                } else {
                    Pair(currentUrl, currentExtras)
                }
            }
        }
    }

    suspend fun loadSeasonsForDetail(
        postUrl: String,
        rawTitle: String,
        cleanTitle: String,
        @Suppress("unused") defaultSeasonNum: Int,
        isMovie: Boolean,
        extraSourceUrls: List<String> = emptyList(),
        altTitles: List<String> = emptyList(),
        anilistId: Int = 0,
        malId: Int = 0,
        episodeCount: Int = 0
    ): Triple<Map<Int, AnimeSeason>, List<String>, Boolean> = withContext(Dispatchers.IO) {
        val details = when {
            PulseHdScraper.isPulseHdUrl(postUrl) -> pulseHdScraper.fetchDetails(postUrl)
            NetMirrorScraper.isNetMirrorUrl(postUrl) -> netMirrorScraper.fetchDetails(postUrl)
            MovieBoxProvider.isMovieBoxUrl(postUrl) -> movieBoxProvider.fetchAnimeSaltDetails(postUrl)
            DramachiScraper.isDramachiUrl(postUrl) -> dramachiScraper.fetchDetails(postUrl)
            SkymoviesHdScraper.isSkymoviesUrl(postUrl) -> skymoviesHdScraper.fetchDetails(postUrl)
            FourKHdHubScraper.is4kHdHubUrl(postUrl) -> fourKHdHubScraper.fetchDetails(postUrl)
            hdHub4uScraper.matchesUrl(postUrl) -> hdHub4uScraper.fetchDetails(postUrl)
            else -> unifiedMerger.fetchUnifiedDetails(
                primaryUrl = postUrl,
                extraUrls = extraSourceUrls,
                fallbackTitle = cleanTitle.ifBlank { rawTitle },
                altTitles = altTitles,
                anilistId = anilistId,
                malId = malId,
                episodeCount = episodeCount,
                isMovieHint = isMovie
            ) ?: if (isMovie || anilistId == 0) {
                val queryFallback = cleanTitle.ifBlank { rawTitle }
                movieBoxProvider.searchCatalogItems(queryFallback)
                    .firstOrNull { UnifiedAnimeMerger.computeTitleMatchScore(queryFallback, it.title) >= 75 }
                    ?.url?.let { mbUrl -> movieBoxProvider.fetchAnimeSaltDetails(mbUrl) }
                    ?: hdHub4uScraper.searchMoviesAndSeries(queryFallback)
                        .firstOrNull()?.url?.let { hdUrl -> hdHub4uScraper.fetchDetails(hdUrl) }
            } else null
        } ?: return@withContext Triple(emptyMap(), emptyList(), isMovie)

        val seasonsMap = unifiedMerger.toSeasonsMap(details)
        val totalEpisodes = seasonsMap.values.sumOf { it.episodes?.size ?: 0 }
        val firstEpTitle = seasonsMap.values.firstOrNull()?.episodes?.firstOrNull()?.title.orEmpty()
        val resolvedIsMovie = isMovie ||
            details.type.equals("MOVIE", ignoreCase = true) ||
            postUrl.contains("/movies/", ignoreCase = true) ||
            details.seriesUrl.contains("/movies/", ignoreCase = true) ||
            (seasonsMap.size == 1 && totalEpisodes <= 1 && (
                firstEpTitle.contains("Full Movie", ignoreCase = true) ||
                    com.movime.hub.model.isMovieEntry(details.title.ifBlank { rawTitle }, details.seriesUrl.ifBlank { postUrl }, null)
                ))

        val finalSeasonsMap = if (resolvedIsMovie && seasonsMap.size == 1) {
            val onlyKey = seasonsMap.keys.first()
            val onlySeason = seasonsMap.values.first()
            val updatedEps = onlySeason.episodes?.map { ep ->
                if (ep.title.equals("Episode 1", ignoreCase = true)) {
                    ep.copy(title = "Full Movie")
                } else {
                    ep
                }
            }
            mapOf(onlyKey to onlySeason.copy(label = "Movie", episodes = updatedEps))
        } else {
            seasonsMap
        }
        Triple(finalSeasonsMap, emptyList(), resolvedIsMovie)
    }

    suspend fun loadLazySeasonEpisodes(
        season: AnimeSeason,
        @Suppress("unused") isMovie: Boolean,
        cleanTitle: String,
        rawTitle: String,
        altTitles: List<String> = emptyList()
    ): List<AnimeEpisode> = withContext(Dispatchers.IO) {
        val existing = season.episodes
        val isCompleteExisting = !existing.isNullOrEmpty() &&
            (existing.size > 1 || existing.first().epNum == 1)
        if (isCompleteExisting) return@withContext existing.orEmpty()
        val onDemand = unifiedMerger.fetchLazySeasonEpisodes(
            season = season,
            fallbackTitle = cleanTitle.ifBlank { rawTitle }
        )
        if (onDemand.isNotEmpty()) return@withContext onDemand

        val candidateUrl = season.allPostUrls.firstOrNull().orEmpty()
        val details = unifiedMerger.fetchUnifiedDetails(
            primaryUrl = candidateUrl,
            extraUrls = season.allPostUrls.drop(1),
            fallbackTitle = cleanTitle.ifBlank { rawTitle },
            altTitles = altTitles
        ) ?: return@withContext emptyList()
        val map = unifiedMerger.toSeasonsMap(details)
        map[season.seasonNum]?.episodes ?: map.values.firstOrNull()?.episodes.orEmpty()
    }

    suspend fun resolveEpisodeStreams(
        episode: AnimeEpisode,
        activeRawPostTitle: String,
        cleanTitle: String = "",
        seasonNumber: Int = 1,
        isMovie: Boolean = false,
        altTitles: List<String> = emptyList(),
        anilistId: Int = 0,
        malId: Int = 0
    ): AnimeEpisodeStreamResolution = coroutineScope {
        val primaryEpUrl = episode.servers.firstOrNull()?.url.orEmpty()
        if (primaryEpUrl.isBlank()) {
            return@coroutineScope AnimeEpisodeStreamResolution(
                streams = emptyList(),
                fallbackExternalLinks = emptyList(),
                detectedAudioTracks = emptyList()
            )
        }

        val queryTitle = cleanTitle.ifBlank { activeRawPostTitle }
        val targetEpNum = episode.epNum.coerceAtLeast(1)

        // Direct PulseHD Movie / Web-Series episode resolution (fast native 1080p/720p Multi-Audio HLS + all backup servers)
        if (PulseHdScraper.isPulseHdUrl(primaryEpUrl)) {
            val phDef = async {
                withTimeoutOrNull(14000L) {
                    pulseHdScraper.resolveEpisodeStreams(primaryEpUrl)
                }.orEmpty()
            }
            val nmDef = if (queryTitle.isNotBlank()) {
                async { netMirrorScraper.resolveByTitle(queryTitle, seasonNumber, targetEpNum, isMovie) }
            } else null
            val fkDef = if (queryTitle.isNotBlank()) {
                async { fetchFourKHdHubServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val skyDef = if (queryTitle.isNotBlank() && (isMovie || targetEpNum <= 1)) {
                async { fetchSkymoviesHdServerByTitle(queryTitle) }
            } else null
            val drDef = if (queryTitle.isNotBlank()) {
                async { fetchDramachiServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val mbDef = if (queryTitle.isNotBlank()) {
                async { fetchMovieBoxServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val combined = phDef.await() + nmDef?.await().orEmpty() + listOfNotNull(fkDef?.await()) + skyDef?.await().orEmpty() + drDef?.await().orEmpty() + mbDef?.await().orEmpty()
            return@coroutineScope finalizeResolvedStreams(combined)
        }

        // Direct NetMirror Movie / Web-Series episode resolution (1080p/720p Multi-Audio HLS + all backup servers)
        if (NetMirrorScraper.isNetMirrorUrl(primaryEpUrl)) {
            val nmDef = async {
                withTimeoutOrNull(14000L) {
                    netMirrorScraper.resolveEpisodeStreams(primaryEpUrl)
                }.orEmpty()
            }
            val fkDef = if (queryTitle.isNotBlank()) {
                async { fetchFourKHdHubServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val skyDef = if (queryTitle.isNotBlank() && (isMovie || targetEpNum <= 1)) {
                async { fetchSkymoviesHdServerByTitle(queryTitle) }
            } else null
            val drDef = if (queryTitle.isNotBlank()) {
                async { fetchDramachiServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val mbDef = if (queryTitle.isNotBlank()) {
                async { fetchMovieBoxServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val combined = nmDef.await() + listOfNotNull(fkDef?.await()) + skyDef?.await().orEmpty() + drDef?.await().orEmpty() + mbDef?.await().orEmpty()
            return@coroutineScope finalizeResolvedStreams(combined)
        }

        // Direct SkymoviesHD Movie resolution (all available servers: SkymoviesHD + NetMirror + 4KHDHub + Dramachi + MovieBox)
        if (SkymoviesHdScraper.isSkymoviesUrl(primaryEpUrl)) {
            val skyDef = async {
                withTimeoutOrNull(18000L) {
                    skymoviesHdScraper.resolveEpisodeStreams(primaryEpUrl)
                }.orEmpty()
            }
            val fkDef = if (queryTitle.isNotBlank()) {
                async { fetchFourKHdHubServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val drDef = if (queryTitle.isNotBlank()) {
                async { fetchDramachiServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val mbDef = if (queryTitle.isNotBlank()) {
                async { fetchMovieBoxServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val combined = skyDef.await() + listOfNotNull(fkDef?.await()) + drDef?.await().orEmpty() + mbDef?.await().orEmpty()
            return@coroutineScope finalizeResolvedStreams(combined)
        }

        // Direct Dramachi Movie / Web-Series episode resolution (all available servers: Dramachi + 4KHDHub + SkymoviesHD + MovieBox + HDHub4u)
        if (DramachiScraper.isDramachiUrl(primaryEpUrl)) {
            val drDef = async {
                withTimeoutOrNull(18000L) {
                    dramachiScraper.resolveEpisodeStreams(primaryEpUrl)
                }.orEmpty()
            }
            val fkDef = if (queryTitle.isNotBlank()) {
                async { fetchFourKHdHubServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val mbDef = if (queryTitle.isNotBlank()) {
                async { fetchMovieBoxServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val hdDef = if (queryTitle.isNotBlank()) {
                async { fetchHdHub4uServersByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val combined = listOfNotNull(fkDef?.await()).plus(drDef.await()).plus(mbDef?.await().orEmpty()).plus(hdDef?.await().orEmpty())
            return@coroutineScope finalizeResolvedStreams(combined)
        }

        // Direct 4KHDHub Movie / Web-Series episode resolution (all available servers: 4KHDHub + Dramachi + MovieBox + HDHub4u)
        if (FourKHdHubScraper.is4kHdHubUrl(primaryEpUrl)) {
            val fkDef = async {
                withTimeoutOrNull(18000L) {
                    collapseFourKHdHubStreams(fourKHdHubScraper.resolveEpisodeStreams(primaryEpUrl))
                }.orEmpty()
            }
            val drDef = if (queryTitle.isNotBlank()) {
                async { fetchDramachiServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val mbDef = if (queryTitle.isNotBlank()) {
                async { fetchMovieBoxServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val hdDef = if (queryTitle.isNotBlank()) {
                async { fetchHdHub4uServersByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val combined = (fkDef.await() + drDef?.await().orEmpty() + mbDef?.await().orEmpty() + hdDef?.await().orEmpty())
            return@coroutineScope finalizeResolvedStreams(combined)
        }

        // Direct MovieBox Movie / Web-Series episode resolution (all available servers: MovieBox + 4KHDHub + Dramachi + HDHub4u)
        if (MovieBoxProvider.isMovieBoxUrl(primaryEpUrl)) {
            val mbDef = async {
                withTimeoutOrNull(18000L) {
                    movieBoxProvider.resolveEpisodeStreams(primaryEpUrl)
                }.orEmpty()
            }
            val phDef = if (queryTitle.isNotBlank()) {
                async {
                    withTimeoutOrNull(11000L) {
                        pulseHdScraper.resolveByTitle(queryTitle, seasonNumber, targetEpNum, isMovie)
                    }.orEmpty()
                }
            } else null
            val nmDef = if (queryTitle.isNotBlank()) {
                async { netMirrorScraper.resolveByTitle(queryTitle, seasonNumber, targetEpNum, isMovie) }
            } else null
            val fkDef = if (queryTitle.isNotBlank()) {
                async { fetchFourKHdHubServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val skyDef = if (queryTitle.isNotBlank() && (isMovie || targetEpNum <= 1)) {
                async { fetchSkymoviesHdServerByTitle(queryTitle) }
            } else null
            val drDef = if (queryTitle.isNotBlank()) {
                async { fetchDramachiServerByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null
            val hdDef = if (queryTitle.isNotBlank()) {
                async { fetchHdHub4uServersByTitle(queryTitle, seasonNumber, targetEpNum) }
            } else null

            val mbStreams = mbDef.await()
            val phStreams = phDef?.await().orEmpty()
            val nmStreams = nmDef?.await().orEmpty()
            val fkStream = fkDef?.await()
            val skyStreams = skyDef?.await().orEmpty()
            val drStreams = drDef?.await().orEmpty()
            val hdStreams = hdDef?.await().orEmpty()
            val mbIsPreviewOnly = mbStreams.isEmpty() || mbStreams.all { it.label.contains("Preview", ignoreCase = true) }

            val combined = when {
                mbIsPreviewOnly && fkStream != null -> phStreams + nmStreams + listOf(fkStream) + skyStreams + drStreams + hdStreams + mbStreams
                fkStream != null -> phStreams + nmStreams + listOf(fkStream) + skyStreams + drStreams + mbStreams + hdStreams
                else -> phStreams + nmStreams + skyStreams + drStreams + mbStreams + hdStreams
            }
            return@coroutineScope finalizeResolvedStreams(combined)
        }

        // Direct HDHub4u Movie / Web-Series episode resolution (with automatic MovieBox rescue if HDHub4u yields 0 streams)
        if (HDHub4uScraper.isHDHubEpisodeUrl(primaryEpUrl) || hdHub4uScraper.matchesUrl(primaryEpUrl)) {
            val hdBundle = withTimeoutOrNull(14000L) {
                hdHub4uScraper.fetchEpisodeMedia(primaryEpUrl)
            } ?: EpisodeMediaBundle(emptyList(), emptyList())
            val hdStreams = if (hdBundle.servers.isNotEmpty()) {
                hdBundle.servers.take(6).map { srv ->
                    async {
                        withTimeoutOrNull(15000L) {
                            AnimeStreamResolver.resolveServerToAnimeStream(
                                server = srv,
                                rareBaseUrl = baseUrl,
                                saltBaseUrl = animeSaltBaseUrl,
                                watchBaseUrl = watchAnimeWorldBaseUrl,
                                hiAnimeBaseUrl = hiAnimeBaseUrl,
                                hdHub4uBaseUrl = hdHub4uBaseUrl
                            )
                        }
                    }
                }.awaitAll().filterNotNull().ifEmpty {
                    hdBundle.servers
                        .filter {
                            val l = it.embedUrl.lowercase(Locale.US)
                            l.contains("playdrive") || l.contains("hdstream4u") ||
                                l.contains("advtpe") || l.contains("streamtape")
                        }
                        .take(3)
                        .map { srv ->
                            val ref = "${hdHub4uBaseUrl.trimEnd('/')}/"
                            AnimeStream(
                                label = srv.name.ifBlank { "PlayDrive" },
                                kind = AnimeStreamKind.EMBED,
                                type = com.movime.hub.model.AnimeStreamType.IFRAME,
                                url = srv.embedUrl,
                                embedPageUrl = srv.embedUrl,
                                refererUrl = ref,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                langs = listOf("Hindi", "English"),
                                sourceName = HDHub4uScraper.SOURCE_NAME,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Referer" to ref
                                )
                            )
                        }
                }
            } else emptyList()

            if (hdStreams.isNotEmpty()) {
                return@coroutineScope finalizeResolvedStreams(hdStreams)
            }

            if (queryTitle.isNotBlank()) {
                val cleanMbQuery = com.movime.hub.model.cleanAnimeTitle(
                    queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
                ).ifBlank {
                    queryTitle.substringBefore("(").substringBefore("[").trim()
                }
                val mbRescue = withTimeoutOrNull(15000L) {
                    val mbResults = movieBoxProvider.searchCatalogItems(cleanMbQuery).ifEmpty {
                        val shortQ = cleanMbQuery.split(" ").filter { it.isNotBlank() }.take(3).joinToString(" ")
                        if (shortQ.isNotBlank() && shortQ != cleanMbQuery) {
                            movieBoxProvider.searchCatalogItems(shortQ)
                        } else emptyList()
                    }
                    val cand = mbResults.firstOrNull {
                        UnifiedAnimeMerger.computeTitleMatchScore(cleanMbQuery, it.title) >= 68
                    } ?: mbResults.firstOrNull() ?: return@withTimeoutOrNull emptyList()
                    val mbDetails = movieBoxProvider.fetchAnimeSaltDetails(cand.url) ?: return@withTimeoutOrNull emptyList()
                    val epUrl = if (mbDetails.type.equals("MOVIE", ignoreCase = true)) {
                        mbDetails.episodes.firstOrNull()?.url.orEmpty()
                    } else {
                        mbDetails.episodes.firstOrNull {
                            it.seasonNumber == seasonNumber &&
                                (it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1) == targetEpNum
                        }?.url ?: mbDetails.episodes.firstOrNull()?.url.orEmpty()
                    }
                    if (epUrl.isNotBlank()) movieBoxProvider.resolveEpisodeStreams(epUrl) else emptyList()
                }.orEmpty()
                if (mbRescue.isNotEmpty()) {
                    return@coroutineScope finalizeResolvedStreams(mbRescue)
                }
            }
            return@coroutineScope finalizeResolvedStreams(emptyList())
        }

        var bundle = unifiedMerger.fetchEpisodeServers(
            episodeUrl = primaryEpUrl,
            animeTitle = queryTitle,
            seasonNumber = seasonNumber,
            episodeNumber = targetEpNum,
            isMovie = isMovie,
            altTitles = altTitles,
            anilistId = anilistId,
            malId = malId
        )

        // Only retry server discovery if the first call returned 0 servers
        if (bundle.servers.isEmpty()) {
            val retryBundle = unifiedMerger.fetchEpisodeServers(
                episodeUrl = primaryEpUrl,
                animeTitle = queryTitle,
                seasonNumber = seasonNumber,
                episodeNumber = targetEpNum,
                isMovie = isMovie,
                altTitles = altTitles,
                anilistId = anilistId,
                malId = malId
            )
            if (retryBundle.servers.isNotEmpty()) {
                bundle = retryBundle
            }
        }

        // Direct unfiltered emergency fallback: if bundle.servers is still empty, directly query the episode URLs
        if (bundle.servers.isEmpty()) {
            val rawUrls = UnifiedAnimeMerger.decodeMergedEpisodeUrl(primaryEpUrl)
            val directServers = mutableListOf<AnimeSaltServer>()
            for (u in rawUrls) {
                when {
                    animeSaltScraper.matchesUrl(u) -> {
                        val b = withTimeoutOrNull(6500L) { animeSaltScraper.fetchEpisodeMedia(u) }
                        if (b != null) directServers.addAll(b.servers)
                    }
                    rareAnimesScraper.matchesUrl(u) -> {
                        val b = withTimeoutOrNull(6500L) { rareAnimesScraper.fetchEpisodeMedia(u) }
                        if (b != null) directServers.addAll(b.servers)
                    }
                }
            }
            if (directServers.isNotEmpty()) {
                bundle = EpisodeMediaBundle(
                    servers = directServers.distinctBy { it.embedUrl },
                    downloads = emptyList()
                )
            }
        }

        val prioritizedServers = AnimeStreamResolver.filterAndPrioritizeServers(bundle.servers)
            .sortedByDescending { srv -> UnifiedAnimeMerger.serverPriorityScore(srv.name, srv.embedUrl) }
            .ifEmpty { bundle.servers }

        // Pick up to 2 mirrors per distinct provider (Ravok, Zephyrix, WatchNow, Cybervynx) so ALL available
        // Anime servers appear in Select Server instead of 1 provider filling all 6 slots!
        val perProviderCounts = LinkedHashMap<String, Int>()
        val diverseTopServers = mutableListOf<AnimeSaltServer>()
        for (srv in prioritizedServers) {
            val provKey = when {
                srv.sourceName.isNotBlank() -> srv.sourceName.lowercase(Locale.US)
                srv.embedUrl.contains("zephyr", true) -> "zephyrix"
                srv.embedUrl.contains("rare", true) || srv.embedUrl.contains("argon", true) -> "watchnow"
                else -> "ravok"
            }
            val count = perProviderCounts[provKey] ?: 0
            if (count < 2) {
                diverseTopServers.add(srv)
                perProviderCounts[provKey] = count + 1
            }
            if (diverseTopServers.size >= 8) break
        }
        val fastDirectServers = diverseTopServers.ifEmpty { prioritizedServers.take(6) }
        val secondaryServers = prioritizedServers.filterNot { it in fastDirectServers }

        var resolvedStreams: List<AnimeStream> = if (fastDirectServers.isNotEmpty()) {
            fastDirectServers.map { srv ->
                async {
                    withTimeoutOrNull(12000L) {
                        AnimeStreamResolver.resolveServerToAnimeStream(
                            server = srv,
                            rareBaseUrl = baseUrl,
                            saltBaseUrl = animeSaltBaseUrl,
                            watchBaseUrl = watchAnimeWorldBaseUrl,
                            hiAnimeBaseUrl = hiAnimeBaseUrl,
                            hdHub4uBaseUrl = hdHub4uBaseUrl
                        )
                    }
                }
            }.awaitAll().filterNotNull()
        } else {
            emptyList()
        }

        // Phase 1b (Escalation to #2 Zephyrix — only if Phase 1 yielded 0 playable streams)
        val alreadyTriedZephyrix = prioritizedServers.any { srv ->
            srv.embedUrl.contains("zephyrix", ignoreCase = true) ||
                srv.embedUrl.contains("zephyrflick", ignoreCase = true) ||
                srv.name.contains("Zephyrix", ignoreCase = true)
        }
        if (resolvedStreams.isEmpty() && !alreadyTriedZephyrix && queryTitle.isNotBlank()) {
            val zephyrixServers = unifiedMerger.fetchTier2ZephyrixServers(
                animeTitle = queryTitle,
                seasonNumber = seasonNumber,
                episodeNumber = targetEpNum,
                isMovie = isMovie,
                altTitles = altTitles
            )
            if (zephyrixServers.isNotEmpty()) {
                val resolvedZephyrix = zephyrixServers.take(3).map { srv ->
                    async {
                        withTimeoutOrNull(6500L) {
                            AnimeStreamResolver.resolveServerToAnimeStream(
                                server = srv,
                                rareBaseUrl = baseUrl,
                                saltBaseUrl = animeSaltBaseUrl,
                                watchBaseUrl = watchAnimeWorldBaseUrl,
                                hiAnimeBaseUrl = hiAnimeBaseUrl
                            )
                        }
                    }
                }.awaitAll().filterNotNull()
                if (resolvedZephyrix.isNotEmpty()) {
                    resolvedStreams = resolvedZephyrix + resolvedStreams
                }
            }
        }

        // Phase 2 (Escalation to #3 RareToons / secondary servers — only if no playable stream was resolved yet)
        if (resolvedStreams.isEmpty()) {
            val fallbackCandidates = secondaryServers.distinctBy { it.embedUrl }.toMutableList()
            val alreadyHasRare = prioritizedServers.any { srv ->
                AnimeStreamResolver.isRareServerUrl(srv.embedUrl) ||
                    srv.sourceName.equals(RareAnimesScraper.SOURCE_NAME, ignoreCase = true)
            }
            if (!alreadyHasRare) {
                val escalatedRare = unifiedMerger.fetchTier3RareServers(
                    episodeUrl = primaryEpUrl,
                    animeTitle = queryTitle,
                    seasonNumber = seasonNumber,
                    episodeNumber = targetEpNum,
                    isMovie = isMovie,
                    altTitles = altTitles
                )
                fallbackCandidates.addAll(escalatedRare)
            }
            val fallbackResolved = fallbackCandidates.distinctBy { it.embedUrl }.take(6).map { srv ->
                async {
                    withTimeoutOrNull(7500L) {
                        AnimeStreamResolver.resolveServerToAnimeStream(
                            server = srv,
                            rareBaseUrl = baseUrl,
                            saltBaseUrl = animeSaltBaseUrl,
                            watchBaseUrl = watchAnimeWorldBaseUrl,
                            hiAnimeBaseUrl = hiAnimeBaseUrl,
                            hdHub4uBaseUrl = hdHub4uBaseUrl
                        )
                    }
                }
            }.awaitAll().filterNotNull()
            if (fallbackResolved.isNotEmpty()) {
                resolvedStreams = fallbackResolved + resolvedStreams
            }
        }

        // Phase 3 (#4 Priority HiAnime Fallback — English DUB first, then Japanese SUB):
        // STRICT PRIORITY GATE: If Tier 1 (Ravok / AnimeSalt), Tier 2 (Zephyrix / WatchAnimeWorld),
        // or Tier 3 (RareAnimes / WatchNow) returned ANY valid stream/server, NEVER invoke HiAnime here.
        // Only invoke HiAnime when ALL primary Hindi/Multi-Audio providers returned 0 playable streams!
        // (If a primary server later fails during playback, AnimeHubViewModel silently rescues with HiAnime.)
        val alreadyHasHiAnime = resolvedStreams.any {
            it.sourceName.equals(HiAnimeScraper.SOURCE_NAME, ignoreCase = true)
        }
        if (resolvedStreams.isEmpty() && !alreadyHasHiAnime && (queryTitle.isNotBlank() || anilistId > 0 || malId > 0)) {
            val hiAnimeRescue = resolveHiAnimeRescueStreams(
                animeTitle = queryTitle,
                seasonNumber = seasonNumber,
                episodeNumber = targetEpNum,
                isMovie = isMovie,
                altTitles = altTitles,
                anilistId = anilistId,
                malId = malId
            )
            if (hiAnimeRescue.streams.isNotEmpty()) {
                resolvedStreams = hiAnimeRescue.streams
            }
        }

        // Phase 4 (Guaranteed Embed Player Fallback):
        // If all server resolvers timed out or returned null on a slow mobile connection, wrap the episode's servers
        // directly as EMBED streams for LumiSnifferWebPlayer so playback NEVER shows "No direct stream available"!
        if (resolvedStreams.isEmpty()) {
            val emergencyEmbedCandidates = prioritizedServers.ifEmpty { bundle.servers }
                .filter { isSafeHttpUrl(it.embedUrl) && !AnimeStreamResolver.isBlockedLandingPageUrl(it.embedUrl) }
                .take(4)
            if (emergencyEmbedCandidates.isNotEmpty()) {
                resolvedStreams = emergencyEmbedCandidates.map { srv ->
                    val defaultRef = when {
                        srv.sourceName.equals(HiAnimeScraper.SOURCE_NAME, ignoreCase = true) -> "${hiAnimeBaseUrl.trimEnd('/')}/"
                        srv.sourceName.equals(RareAnimesScraper.SOURCE_NAME, ignoreCase = true) ||
                            AnimeStreamResolver.isRareServerUrl(srv.embedUrl) -> "${baseUrl.trimEnd('/')}/"
                        srv.sourceName.equals(WatchAnimeWorldScraper.SOURCE_NAME, ignoreCase = true) -> "${watchAnimeWorldBaseUrl.trimEnd('/')}/"
                        else -> "${animeSaltBaseUrl.trimEnd('/')}/"
                    }
                    val defaultOrigin = defaultRef.trimEnd('/')
                    AnimeStream(
                        label = srv.name.ifBlank { "Auto Server" },
                        kind = AnimeStreamKind.EMBED,
                        type = com.movime.hub.model.AnimeStreamType.IFRAME,
                        url = srv.embedUrl,
                        embedPageUrl = srv.embedUrl,
                        refererUrl = defaultRef,
                        userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                        langs = if (srv.language.isNotBlank()) listOf(srv.language) else emptyList(),
                        sourceName = srv.sourceName,
                        headers = buildMap {
                            put("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
                            if (defaultRef.isNotBlank()) put("Referer", defaultRef)
                            if (defaultOrigin.isNotBlank()) put("Origin", defaultOrigin)
                        }
                    )
                }
            }
        }

        finalizeResolvedStreams(resolvedStreams)
    }

    /**
     * Silent runtime HiAnime rescue called by [AnimeHubViewModel] ONLY when every primary
     * Hindi/Multi-Audio server fails or times out during playback.
     */
    suspend fun resolveHiAnimeRescueStreams(
        animeTitle: String,
        seasonNumber: Int = 1,
        episodeNumber: Int = 1,
        isMovie: Boolean = false,
        altTitles: List<String> = emptyList(),
        anilistId: Int = 0,
        malId: Int = 0
    ): AnimeEpisodeStreamResolution = coroutineScope {
        val hiAnimeRescueBundle = unifiedMerger.fetchEpisodeServers(
            episodeUrl = HiAnimeScraper.VIRTUAL_EP_PREFIX,
            animeTitle = animeTitle,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            isMovie = isMovie,
            altTitles = altTitles,
            anilistId = anilistId,
            malId = malId
        )
        if (hiAnimeRescueBundle.servers.isEmpty()) {
            return@coroutineScope AnimeEpisodeStreamResolution(
                streams = emptyList(),
                fallbackExternalLinks = emptyList(),
                detectedAudioTracks = emptyList()
            )
        }
        val hiAnimeResolved = hiAnimeRescueBundle.servers.take(6).map { srv ->
            async {
                withTimeoutOrNull(7000L) {
                    AnimeStreamResolver.resolveServerToAnimeStream(
                        server = srv,
                        rareBaseUrl = baseUrl,
                        saltBaseUrl = animeSaltBaseUrl,
                        watchBaseUrl = watchAnimeWorldBaseUrl,
                        hiAnimeBaseUrl = hiAnimeBaseUrl
                    )
                }
            }
        }.awaitAll().filterNotNull()
        finalizeResolvedStreams(hiAnimeResolved)
    }

    private fun extractHostKey(url: String): String {
        return runCatching {
            java.net.URL(url).host.orEmpty().lowercase(Locale.US).removePrefix("www.")
        }.getOrDefault("")
    }

    private fun extractResolutionRank(text: String): Int {
        val l = text.lowercase(Locale.US)
        return when {
            l.contains("2160") || l.contains("4k") -> 2160
            l.contains("1080") -> 1080
            l.contains("720") -> 720
            l.contains("480") -> 480
            l.contains("360") -> 360
            else -> 720
        }
    }

    private fun extractResolutionBadge(text: String): String {
        val r = extractResolutionRank(text)
        return when (r) {
            2160 -> "4K"
            else -> "${r}P"
        }
    }

    private fun collapseFourKHdHubStreams(streams: List<AnimeStream>): List<AnimeStream> {
        if (streams.isEmpty()) return emptyList()
        val variants = streams.map { st ->
            val qLabel = st.qualityLabel.ifBlank { extractResolutionBadge(st.label) }
            val lang = st.langs.firstOrNull { !it.equals("Unknown", ignoreCase = true) }?.trim().orEmpty()
                .ifBlank { "Multi" }
            AnimeStreamQualityVariant(
                label = qLabel,
                url = st.url,
                headers = st.headers,
                language = lang,
                isHls = st.kind == AnimeStreamKind.HLS
            )
        }.sortedByDescending { extractResolutionRank(it.label) }
            .distinctBy { "${it.label.uppercase(Locale.US)}|${it.url}" }

        val best = streams.maxByOrNull { extractResolutionRank(it.label) } ?: streams.first()
        val allLangs = streams.flatMap { it.langs }
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
            .distinct()
            .ifEmpty { listOf("Hindi", "English") }

        return listOf(
            best.copy(
                label = FourKHdHubScraper.SOURCE_NAME,
                qualityLabel = variants.firstOrNull()?.label ?: "1080P",
                qualityVariants = variants,
                langs = allLangs,
                sourceName = FourKHdHubScraper.SOURCE_NAME
            )
        )
    }

    private suspend fun fetchMovieBoxServerByTitle(
        queryTitle: String,
        seasonNumber: Int,
        targetEpNum: Int
    ): List<AnimeStream> {
        val cleanQ = com.movime.hub.model.cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.substringBefore("(").substringBefore("[").trim() }
        if (cleanQ.isBlank()) return emptyList()
        return withTimeoutOrNull(18000L) {
            val mbResults = movieBoxProvider.searchCatalogItems(cleanQ).ifEmpty {
                val shortQ = cleanQ.split(" ").filter { it.isNotBlank() }.take(3).joinToString(" ")
                if (shortQ.isNotBlank() && shortQ != cleanQ) movieBoxProvider.searchCatalogItems(shortQ) else emptyList()
            }
            val cand = mbResults.firstOrNull {
                UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) >= 65
            } ?: mbResults.firstOrNull() ?: return@withTimeoutOrNull emptyList()
            val mbDetails = movieBoxProvider.fetchAnimeSaltDetails(cand.url) ?: return@withTimeoutOrNull emptyList()
            val epUrl = if (mbDetails.type.equals("MOVIE", ignoreCase = true)) {
                mbDetails.episodes.firstOrNull()?.url.orEmpty()
            } else {
                mbDetails.episodes.firstOrNull {
                    it.seasonNumber == seasonNumber &&
                        (it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1) == targetEpNum
                }?.url ?: mbDetails.episodes.firstOrNull()?.url.orEmpty()
            }
            if (epUrl.isNotBlank()) movieBoxProvider.resolveEpisodeStreams(epUrl) else emptyList()
        }.orEmpty()
    }

    private suspend fun fetchFourKHdHubServerByTitle(
        queryTitle: String,
        seasonNumber: Int,
        targetEpNum: Int
    ): AnimeStream? {
        val cleanQ = com.movime.hub.model.cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.substringBefore("(").substringBefore("[").trim() }
        if (cleanQ.isBlank()) return null
        return withTimeoutOrNull(10000L) {
            val results = fourKHdHubScraper.searchMoviesAndSeries(cleanQ).ifEmpty {
                val shortQ = cleanQ.split(" ").filter { it.isNotBlank() }.take(3).joinToString(" ")
                if (shortQ.isNotBlank() && shortQ != cleanQ) fourKHdHubScraper.searchMoviesAndSeries(shortQ) else emptyList()
            }
            val cand = results.firstOrNull {
                UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) >= 68
            } ?: return@withTimeoutOrNull null
            val details = fourKHdHubScraper.fetchDetails(cand.url) ?: return@withTimeoutOrNull null
            val epUrl = if (details.type.equals("MOVIE", ignoreCase = true)) {
                details.episodes.firstOrNull()?.url.orEmpty()
            } else {
                details.episodes.firstOrNull {
                    it.seasonNumber == seasonNumber &&
                        (it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1) == targetEpNum
                }?.url ?: details.episodes.firstOrNull()?.url.orEmpty()
            }
            if (epUrl.isBlank()) return@withTimeoutOrNull null
            val resolved = fourKHdHubScraper.resolveEpisodeStreams(epUrl)
            collapseFourKHdHubStreams(resolved).firstOrNull()
        }
    }

    private suspend fun fetchDramachiServerByTitle(
        queryTitle: String,
        seasonNumber: Int,
        targetEpNum: Int
    ): List<AnimeStream> {
        val cleanQ = com.movime.hub.model.cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.substringBefore("(").substringBefore("[").trim() }
        if (cleanQ.isBlank()) return emptyList()
        return withTimeoutOrNull(8500L) {
            val results = dramachiScraper.searchMoviesAndSeries(cleanQ).ifEmpty {
                val shortQ = cleanQ.split(" ").filter { it.isNotBlank() }.take(3).joinToString(" ")
                if (shortQ.isNotBlank() && shortQ != cleanQ) dramachiScraper.searchMoviesAndSeries(shortQ) else emptyList()
            }
            val cand = results.firstOrNull {
                UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) >= 68
            } ?: return@withTimeoutOrNull emptyList()
            val details = dramachiScraper.fetchDetails(cand.url) ?: return@withTimeoutOrNull emptyList()
            val epUrl = if (details.type.equals("MOVIE", ignoreCase = true)) {
                details.episodes.firstOrNull()?.url.orEmpty()
            } else {
                details.episodes.firstOrNull {
                    it.seasonNumber == seasonNumber &&
                        (it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1) == targetEpNum
                }?.url ?: details.episodes.firstOrNull()?.url.orEmpty()
            }
            if (epUrl.isNotBlank()) dramachiScraper.resolveEpisodeStreams(epUrl) else emptyList()
        }.orEmpty()
    }

    private suspend fun fetchSkymoviesHdServerByTitle(queryTitle: String): List<AnimeStream> {
        val cleanQ = com.movime.hub.model.cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.substringBefore("(").substringBefore("[").trim() }
        if (cleanQ.isBlank()) return emptyList()
        return withTimeoutOrNull(9000L) {
            val results = skymoviesHdScraper.searchMoviesAndSeries(cleanQ)
            val cand = results.firstOrNull {
                UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) >= 65
            } ?: return@withTimeoutOrNull emptyList()
            skymoviesHdScraper.resolveEpisodeStreams(SkymoviesHdScraper.encodeEpisodeUrl(cand.url))
        }.orEmpty()
    }

    private suspend fun fetchHdHub4uServersByTitle(
        queryTitle: String,
        seasonNumber: Int,
        targetEpNum: Int
    ): List<AnimeStream> {
        val cleanQ = com.movime.hub.model.cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.substringBefore("(").substringBefore("[").trim() }
        if (cleanQ.isBlank()) return emptyList()
        return withTimeoutOrNull(8500L) {
            val results = hdHub4uScraper.searchMoviesAndSeries(cleanQ)
            val cand = results.firstOrNull {
                UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) >= 68
            } ?: return@withTimeoutOrNull emptyList()
            val det = hdHub4uScraper.fetchDetails(cand.url) ?: return@withTimeoutOrNull emptyList()
            val ep = det.episodes.firstOrNull {
                (it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1) == targetEpNum &&
                    it.seasonNumber == seasonNumber
            } ?: det.episodes.firstOrNull() ?: return@withTimeoutOrNull emptyList()
            val b = hdHub4uScraper.fetchEpisodeMedia(ep.url)
            b.servers.take(4).mapNotNull { srv ->
                AnimeStreamResolver.resolveServerToAnimeStream(
                    server = srv,
                    rareBaseUrl = baseUrl,
                    saltBaseUrl = animeSaltBaseUrl,
                    watchBaseUrl = watchAnimeWorldBaseUrl,
                    hiAnimeBaseUrl = hiAnimeBaseUrl,
                    hdHub4uBaseUrl = hdHub4uBaseUrl
                )
            }
        }.orEmpty()
    }

    private fun formatCleanServerLabel(stream: AnimeStream): String {
        val combined = "${stream.label} ${stream.url} ${stream.embedPageUrl} ${stream.sourceName}".lowercase(Locale.US)
        val isHiAnime = stream.sourceName.equals(HiAnimeScraper.SOURCE_NAME, ignoreCase = true) ||
            combined.contains("hianime") ||
            combined.contains("zokoanime") ||
            combined.contains("zokostream")

        if (isHiAnime) {
            val isDub = combined.contains("english dub") ||
                combined.contains("/dub") ||
                combined.contains(" dub") ||
                stream.langs.any { it.contains("english", ignoreCase = true) }
            return if (isDub) "HiAnime (English Dub)" else "HiAnime (Japanese Sub)"
        }

        if (stream.sourceName.equals(MovieBoxProvider.SOURCE_NAME, ignoreCase = true) ||
            stream.sourceName.equals(PulseHdScraper.SOURCE_NAME, ignoreCase = true) ||
            stream.sourceName.equals(NetMirrorScraper.SOURCE_NAME, ignoreCase = true) ||
            stream.sourceName.equals(FourKHdHubScraper.SOURCE_NAME, ignoreCase = true) ||
            stream.sourceName.equals(SkymoviesHdScraper.SOURCE_NAME, ignoreCase = true) ||
            stream.sourceName.equals(DramachiScraper.SOURCE_NAME, ignoreCase = true)
        ) {
            return stream.label.trim().ifBlank { stream.sourceName }
        }

        if (stream.sourceName.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true)) {
            return stream.label.trim().ifBlank { "HDHub4u Stream" }
        }

        val cleanLangs = stream.langs
            .map { it.trim() }
            .filter {
                it.isNotBlank() &&
                    !it.equals("Unknown", ignoreCase = true) &&
                    !it.equals("Audio", ignoreCase = true)
            }
            .distinctBy { it.lowercase(Locale.US) }

        val baseProvider = when {
            combined.contains("ravok") || combined.contains("as-cdn") || combined.contains("ascdn") -> "Ravok"
            combined.contains("zephyrix") || combined.contains("zephyrflick") ||
                stream.sourceName.equals(WatchAnimeWorldScraper.SOURCE_NAME, ignoreCase = true) -> "Zephyrix"
            combined.contains("cybervynx") -> "Cybervynx"
            combined.contains("watchnow") || combined.contains("watchmult") ||
                combined.contains("rareanimes") || combined.contains("raretoons") ||
                combined.contains("animetoonhindi") || combined.contains("argon") ||
                combined.contains("razorshell") ||
                stream.sourceName.equals(RareAnimesScraper.SOURCE_NAME, ignoreCase = true) -> "WatchNow"
            stream.sourceName.equals(AnimeSaltScraper.SOURCE_NAME, ignoreCase = true) -> "Ravok"
            else -> stream.label
                .replace(Regex("""^(RareAnimes|AnimeSalt|WatchAnimeWorld)\s*[•\-:|]\s*""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*\([^)]*\)\s*$"""), "")
                .replace(Regex("""\s*#\d+\s*$"""), "")
                .trim()
                .ifBlank { "Server" }
        }

        val tag = when (baseProvider) {
            "Ravok", "Zephyrix" -> when {
                cleanLangs.size == 1 -> cleanLangs.first()
                else -> "Multi"
            }
            "WatchNow" -> when {
                cleanLangs.size >= 2 -> "Multi"
                cleanLangs.size == 1 -> cleanLangs.first()
                combined.contains("tamil") -> "Tamil"
                combined.contains("telugu") -> "Telugu"
                combined.contains("bengali") || combined.contains("bangla") -> "Bengali"
                combined.contains("english") -> "English"
                else -> "Hindi"
            }
            else -> when {
                cleanLangs.size >= 2 -> "Multi"
                cleanLangs.size == 1 -> cleanLangs.first()
                else -> "Multi"
            }
        }
        return "$baseProvider ($tag)"
    }

    private fun finalizeResolvedStreams(rawStreams: List<AnimeStream>): AnimeEpisodeStreamResolution {
        val uniqueByUrl = rawStreams
            .distinctBy { "${it.label.trim().lowercase(Locale.US)}|${it.url.trimEnd('/')}" }
            .distinctBy { it.url.trimEnd('/') }

        // Sort strictly by Tier 1-3 direct > HiAnime Dub direct > HiAnime Sub direct > Tier 1-3 embed > HiAnime embed
        val preSorted = uniqueByUrl.sortedWith(
            compareByDescending<AnimeStream> { st ->
                !st.label.contains("Preview", ignoreCase = true)
            }
                .thenByDescending { st ->
                val p = streamServerPriority(st)
                val isDirect = st.kind != AnimeStreamKind.EMBED
                when {
                    isDirect && p >= 75 -> 6
                    isDirect && p in 66..74 -> 5
                    isDirect && p in 60..65 -> 4
                    !isDirect && p >= 75 -> 3
                    !isDirect && p in 66..74 -> 2
                    !isDirect && p in 60..65 -> 1
                    else -> 0
                }
            }
                .thenByDescending { it.kind != AnimeStreamKind.EMBED }
                .thenByDescending { streamServerPriority(it) }
                .thenByDescending { it.langs.size > 1 }
                .thenByDescending { it.langs.size }
                .thenByDescending { st ->
                    when (st.kind) {
                        AnimeStreamKind.HLS -> 2
                        AnimeStreamKind.VIDEO -> 1
                        AnimeStreamKind.EMBED -> 0
                    }
                }
        )

        // Format short clean labels and collapse duplicates (e.g. HiAnime MAL / HardSub variants on the same host)
        // into silent `backupEmbedUrls` so the picker stays crisp: Ravok (Multi), Zephyrix (Multi), WatchNow (Hindi),
        // or at most 1 HiAnime (English Dub) and 1 HiAnime (Japanese Sub) per unique host.
        val groupedByKey = LinkedHashMap<String, MutableList<AnimeStream>>()
        for (st in preSorted) {
            val cleanLabel = formatCleanServerLabel(st)
            val isHiAnime = cleanLabel.startsWith("HiAnime (", ignoreCase = true)
            val hostKey = extractHostKey(st.embedPageUrl.ifBlank { st.url })
            val dedupKey = if (isHiAnime) {
                "${cleanLabel.lowercase(Locale.US)}|$hostKey"
            } else {
                cleanLabel.lowercase(Locale.US)
            }
            groupedByKey.getOrPut(dedupKey) { mutableListOf() }.add(st.copy(label = cleanLabel))
        }

        val collapsedStreams = groupedByKey.values.map { group ->
            val primary = group.first()
            val backupUrls = group.drop(1)
                .map { it.embedPageUrl.ifBlank { it.url } }
                .filter { it.isNotBlank() && it != primary.url && it != primary.embedPageUrl }
                .distinct()
            val mergedLangs = group.flatMap { it.langs }.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            primary.copy(
                langs = primary.langs.ifEmpty { mergedLangs },
                backupEmbedUrls = (primary.backupEmbedUrls + backupUrls).distinct()
            )
        }

        val fallbackLinks = emptyList<AnimeEpisodeServer>()
        val topStream = collapsedStreams.firstOrNull()
        val topStreamLangs = if (topStream != null && topStream.langs.size > 1) {
            topStream.langs.filter { it.isNotBlank() }.distinct()
        } else {
            collapsedStreams
                .flatMap { it.langs }
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
        }

        return AnimeEpisodeStreamResolution(
            streams = collapsedStreams,
            fallbackExternalLinks = fallbackLinks,
            detectedAudioTracks = topStreamLangs
        )
    }

    suspend fun fetchCastForDetail(entry: EnrichedAnimeEntry): List<AnimeCharacterCast> {
        return metadataService.fetchCastForDetail(
            anilistId = entry.meta?.anilistId ?: 0,
            rawTitle = entry.item.rawTitle
        )
    }

    suspend fun searchAdminAniListCandidates(
        query: String,
        maxResults: Int = 12
    ): List<AnimeAutoFetchCandidate> {
        return metadataService.searchAnimeCandidates(query, maxResults)
    }

    suspend fun enrichSingleGistEntry(
        rawObj: GistRawAnimeEntry,
        fallbackRatio: String = "2:3",
        fallbackFocusX: Int = 50
    ): EnrichedAnimeEntry? {
        return resolveGistEntryToPlayable(rawObj, fallbackRatio, fallbackFocusX)
    }

    // ==================== 15 Unique AniList-Verified High-Rated (7.5+) Official-Dub "More Like This" ====================

    private fun isOfficialDubCatalogEntry(entry: EnrichedAnimeEntry): Boolean {
        val u = entry.item.url.trim()
        if (unifiedMerger.isRareAnimesUrl(u)) return false
        if (u.contains("/cartoon/", ignoreCase = true)) return false
        return u.isBlank() || animeSaltScraper.matchesUrl(u) || unifiedMerger.isWatchAnimeWorldUrl(u)
    }

    private fun isHighRatedVerifiedJapaneseAnime(entry: EnrichedAnimeEntry): Boolean {
        if (isJunkOrWesternCartoon(entry.item.rawTitle, entry.item.url)) return false
        if (isJunkOrWesternCartoon(entry.cleanTitleText, entry.item.url)) return false
        if (!isOfficialDubCatalogEntry(entry)) return false
        val meta = entry.meta ?: return false
        if (meta.anilistId <= 0) return false
        val scoreVal = meta.score.toDoubleOrNull() ?: return false
        if (scoreVal < 7.5) return false
        val isVerifiedOfficial = metadataService.isVerifiedOfficialDubAnime(meta.anilistId, entry.cleanTitleText) ||
            animeSaltScraper.matchesUrl(entry.item.url) ||
            unifiedMerger.isWatchAnimeWorldUrl(entry.item.url)
        return isVerifiedOfficial
    }

    private fun buildEnrichedCardFromVerifiedCandidate(
        cand: AnimeAutoFetchCandidate
    ): EnrichedAnimeEntry {
        val fKey = getAnimeFranchiseKey(cand.cleanTitle)
        val cachedOfficial = enrichedCatalogCache.values.firstOrNull { cached ->
            getAnimeFranchiseKey(cached.item.rawTitle) == fKey &&
                !isJunkOrWesternCartoon(cached.item.rawTitle, cached.item.url) &&
                (animeSaltScraper.matchesUrl(cached.item.url) || unifiedMerger.isWatchAnimeWorldUrl(cached.item.url))
        }

        val resolvedMeta = AnimeMeta(
            anilistId = cand.anilistId,
            format = if (cand.isMovie) "MOVIE" else "TV",
            score = cand.score,
            year = cand.year,
            genres = cand.genres,
            overview = cand.synopsis
        )

        val bestPoster = cand.posterUrl.ifBlank { cachedOfficial?.posterUrl.orEmpty() }
        val bestBackdrop = cand.backdropUrl.ifBlank { cachedOfficial?.backdropUrl.orEmpty() }.ifBlank { bestPoster }

        val catalogItem = AnimeCatalogItem(
            id = cachedOfficial?.item?.id?.takeIf { it.isNotBlank() }
                ?: cand.id.ifBlank { "anilist_${cand.anilistId}" },
            rawTitle = cand.cleanTitle,
            url = cachedOfficial?.item?.url.orEmpty(),
            sitePoster = bestPoster,
            aspectRatio = "2:3",
            focusX = 50,
            extraSourceUrls = cachedOfficial?.item?.extraSourceUrls.orEmpty(),
            availableLanguages = cachedOfficial?.item?.availableLanguages.orEmpty()
        )

        return EnrichedAnimeEntry(
            item = catalogItem,
            meta = resolvedMeta,
            posterUrl = bestPoster,
            backdropUrl = bestBackdrop,
            displayCleanName = true
        ).also { created ->
            if (catalogItem.url.isNotBlank()) {
                enrichedCatalogCache.putIfAbsent("${catalogItem.url}__2:3__50", created)
            }
            enrichedCatalogCache.putIfAbsent("${cand.cleanTitle}__2:3__50", created)
        }
    }

    private val recommendationsByAnimeCache =
        ConcurrentHashMap<String, Pair<List<String>, List<EnrichedAnimeEntry>>>()

    private fun isLiveActionEntry(entry: EnrichedAnimeEntry): Boolean {
        val url = entry.item.url
        val src = entry.item.sourceName
        if (MovieBoxProvider.isMovieBoxUrl(url) ||
            PulseHdScraper.isPulseHdUrl(url) ||
            NetMirrorScraper.isNetMirrorUrl(url) ||
            DramachiScraper.isDramachiUrl(url) ||
            SkymoviesHdScraper.isSkymoviesUrl(url) ||
            hdHub4uScraper.matchesUrl(url) ||
            FourKHdHubScraper.is4kHdHubUrl(url) ||
            src.equals(MovieBoxProvider.SOURCE_NAME, ignoreCase = true) ||
            src.equals(PulseHdScraper.SOURCE_NAME, ignoreCase = true) ||
            src.equals(NetMirrorScraper.SOURCE_NAME, ignoreCase = true) ||
            src.equals(DramachiScraper.SOURCE_NAME, ignoreCase = true) ||
            src.equals(SkymoviesHdScraper.SOURCE_NAME, ignoreCase = true) ||
            src.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true) ||
            src.equals(FourKHdHubScraper.SOURCE_NAME, ignoreCase = true)
        ) return true
        return (entry.meta?.anilistId ?: 0) <= 0 &&
            (entry.item.isMovieHint || entry.item.isSeriesHint) &&
            !animeSaltScraper.matchesUrl(url) &&
            !rareAnimesScraper.matchesUrl(url) &&
            !unifiedMerger.isWatchAnimeWorldUrl(url) &&
            !hiAnimeScraper.matchesUrl(url)
    }

    private fun recommendationKindKey(entry: EnrichedAnimeEntry): String {
        return when {
            isLiveActionEntry(entry) && entry.isMovie -> "movie"
            isLiveActionEntry(entry) && !entry.isMovie -> "series"
            else -> "anime"
        }
    }

    fun getSameGenreRecommendations(
        currentEntry: EnrichedAnimeEntry,
        limit: Int = 15
    ): Pair<List<String>, List<EnrichedAnimeEntry>> {
        val genres = currentEntry.meta?.genres.orEmpty().take(3)
        val lowerGenres = genres.map { it.lowercase(Locale.US) }.toSet()
        val kindKey = recommendationKindKey(currentEntry)
        val currentFranchise = getAnimeFranchiseKey(currentEntry.item.rawTitle)
        val cacheKey = if (currentFranchise.isNotBlank()) "$kindKey|$currentFranchise" else ""
        if (cacheKey.isNotBlank()) {
            recommendationsByAnimeCache[cacheKey]?.let { cachedPair ->
                if (cachedPair.second.size >= limit) return cachedPair
            }
        }
        val seenFranchises = HashSet<String>().apply {
            if (currentFranchise.isNotBlank()) add(currentFranchise)
        }

        val maxReleasedYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val candidatePool = LinkedHashMap<String, EnrichedAnimeEntry>()
        if (kindKey == "movie" || kindKey == "series") {
            val wantMovie = kindKey == "movie"
            for (cached in enrichedCatalogCache.values) {
                if (!isLiveActionEntry(cached) || cached.isMovie != wantMovie) continue
                if (cached.posterUrl.isBlank()) continue
                val yr = cached.meta?.year?.filter { it.isDigit() }?.take(4)?.toIntOrNull()
                if (yr != null && yr > maxReleasedYear) continue
                val fKey = getAnimeFranchiseKey(cached.item.rawTitle)
                if (fKey.isBlank() || fKey in seenFranchises) continue
                candidatePool.putIfAbsent(fKey, cached)
            }
        } else {
            // Combine AniList-verified JP 7.5+ official dub pool + verified anime entries from catalog cache
            for (poolCand in metadataService.getOfficialDubAnimePool()) {
                if (isJunkOrWesternCartoon(poolCand.cleanTitle, "")) continue
                val fKey = getAnimeFranchiseKey(poolCand.cleanTitle)
                if (fKey.isBlank() || fKey in seenFranchises) continue
                candidatePool.putIfAbsent(fKey, buildEnrichedCardFromVerifiedCandidate(poolCand))
            }
            for (cached in enrichedCatalogCache.values) {
                if (isLiveActionEntry(cached) || !isHighRatedVerifiedJapaneseAnime(cached)) continue
                val fKey = getAnimeFranchiseKey(cached.item.rawTitle)
                if (fKey.isBlank() || fKey in seenFranchises) continue
                candidatePool.putIfAbsent(fKey, cached)
            }
        }

        val titleHashSeed = currentEntry.cleanTitleText.hashCode()
        val scored = candidatePool.values.map { candidate ->
            val candGenres = candidate.meta?.genres.orEmpty().map { it.lowercase(Locale.US) }
            val overlap = candGenres.count { it in lowerGenres }
            val sameFormatBonus = if (candidate.isMovie == currentEntry.isMovie) 260 else 0
            val scoreVal = candidate.meta?.score?.toDoubleOrNull() ?: 7.5
            val ratingBonus = (scoreVal * 65.0).toInt()
            val tieBreak = (((candidate.cleanTitleText.hashCode() * 31) xor (titleHashSeed * 17)) and 0x7FFFFFFF) % 460
            Pair(candidate, (overlap * 1000) + sameFormatBonus + ratingBonus + tieBreak)
        }.sortedByDescending { it.second }

        val finalRecs = mutableListOf<EnrichedAnimeEntry>()
        for ((candidate, _) in scored) {
            val fKey = getAnimeFranchiseKey(candidate.item.rawTitle)
            if (fKey.isNotBlank() && seenFranchises.add(fKey)) {
                finalRecs.add(
                    candidate.copy(
                        item = candidate.item.copy(aspectRatio = "2:3", focusX = 50),
                        displayCleanName = true
                    )
                )
            }
            if (finalRecs.size >= limit) break
        }
        val resultPair = Pair(genres, finalRecs)
        if (cacheKey.isNotBlank() && finalRecs.size >= limit && genres.isNotEmpty()) {
            recommendationsByAnimeCache[cacheKey] = resultPair
        }
        return resultPair
    }

    suspend fun fetchRecommendationsForDetail(
        currentEntry: EnrichedAnimeEntry,
        limit: Int = 15
    ): Pair<List<String>, List<EnrichedAnimeEntry>> = withContext(Dispatchers.IO) {
        val genres = currentEntry.meta?.genres.orEmpty().take(3)
        val lowerGenres = genres.map { it.lowercase(Locale.US) }.toSet()
        val kindKey = recommendationKindKey(currentEntry)
        val currentFranchise = getAnimeFranchiseKey(currentEntry.item.rawTitle)
        val cacheKey = if (currentFranchise.isNotBlank()) "$kindKey|$currentFranchise" else ""
        val seenFranchises = HashSet<String>().apply {
            if (currentFranchise.isNotBlank()) add(currentFranchise)
        }
        val titleHashSeed = currentEntry.cleanTitleText.hashCode()

        // Strictly match Media Type: Movies -> Movies only, Web-Series -> Web-Series only (NEVER Anime!)
        if (kindKey == "movie" || kindKey == "series") {
            val wantMovie = kindKey == "movie"
            val maxReleasedYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            val liveCandidates = LinkedHashMap<String, EnrichedAnimeEntry>()
            for (cached in enrichedCatalogCache.values) {
                if (!isLiveActionEntry(cached) || cached.isMovie != wantMovie) continue
                if (cached.posterUrl.isBlank()) continue
                val yr = cached.meta?.year?.filter { it.isDigit() }?.take(4)?.toIntOrNull()
                if (yr != null && yr > maxReleasedYear) continue
                val fKey = getAnimeFranchiseKey(cached.item.rawTitle)
                if (fKey.isBlank() || fKey in seenFranchises) continue
                liveCandidates.putIfAbsent(fKey, cached)
            }

            if (liveCandidates.size < limit) {
                val queries = buildList {
                    val g = genres.firstOrNull()?.takeIf { it.isNotBlank() }
                    if (g != null) add(g)
                    if (wantMovie) {
                        add("Action")
                        add("Marvel")
                        add("Thriller")
                    } else {
                        add("Season")
                        add("Drama")
                        add("Crime")
                    }
                }.distinct().take(3)

                val fetchedLists = queries.map { q ->
                    async {
                        val ph = withTimeoutOrNull(5500L) { pulseHdScraper.searchMoviesAndSeries(q) }.orEmpty()
                        val fk = withTimeoutOrNull(6000L) { fourKHdHubScraper.searchMoviesAndSeries(q) }.orEmpty()
                        val dr = withTimeoutOrNull(6000L) { dramachiScraper.searchMoviesAndSeries(q) }.orEmpty()
                        val hd = withTimeoutOrNull(6000L) { hdHub4uScraper.searchMoviesAndSeries(q) }.orEmpty()
                        val mb = withTimeoutOrNull(6000L) { movieBoxProvider.searchCatalogItems(q) }.orEmpty()
                        ph + fk + dr + hd + mb
                    }
                }.awaitAll().flatten()

                for (rawItem in fetchedLists) {
                    val itemIsMovie = rawItem.type.equals("MOVIE", ignoreCase = true)
                    if (itemIsMovie != wantMovie) continue
                    // Skip items without posters or unreleased future movies (e.g. 2027 Avengers: Secret Wars)
                    if (rawItem.imageUrl.isBlank()) continue
                    val yr = rawItem.year.filter { it.isDigit() }.take(4).toIntOrNull()
                    if (yr != null && yr > maxReleasedYear) continue
                    val fKey = getAnimeFranchiseKey(rawItem.title)
                    if (fKey.isBlank() || fKey in seenFranchises) continue
                    val catItem = AnimeCatalogItem(
                        id = rawItem.id,
                        rawTitle = rawItem.title,
                        url = rawItem.url,
                        sitePoster = rawItem.imageUrl,
                        overridePoster = rawItem.imageUrl,
                        overrideBackdrop = rawItem.imageUrl,
                        availableLanguages = rawItem.availableLanguages,
                        isMovieHint = wantMovie,
                        isSeriesHint = !wantMovie,
                        sourceName = when {
                            PulseHdScraper.isPulseHdUrl(rawItem.url) -> PulseHdScraper.SOURCE_NAME
                            NetMirrorScraper.isNetMirrorUrl(rawItem.url) -> NetMirrorScraper.SOURCE_NAME
                            MovieBoxProvider.isMovieBoxUrl(rawItem.url) -> MovieBoxProvider.SOURCE_NAME
                            DramachiScraper.isDramachiUrl(rawItem.url) -> DramachiScraper.SOURCE_NAME
                            SkymoviesHdScraper.isSkymoviesUrl(rawItem.url) -> SkymoviesHdScraper.SOURCE_NAME
                            FourKHdHubScraper.is4kHdHubUrl(rawItem.url) -> FourKHdHubScraper.SOURCE_NAME
                            else -> HDHub4uScraper.SOURCE_NAME
                        }
                    )
                    liveCandidates.putIfAbsent(
                        fKey,
                        EnrichedAnimeEntry(
                            item = catItem,
                            meta = AnimeMeta(
                                genres = genres.ifEmpty { listOf(if (wantMovie) "Movie" else "Web-Series") },
                                year = rawItem.year
                            ),
                            displayCleanName = true
                        )
                    )
                    if (liveCandidates.size >= limit * 2) break
                }
            }

            val finalLiveRecs = liveCandidates.values.take(limit).map {
                it.copy(
                    item = it.item.copy(aspectRatio = "2:3", focusX = 50),
                    displayCleanName = true
                )
            }
            val resolvedGenres = genres.ifEmpty { listOf(if (wantMovie) "Movie" else "Web-Series") }
            val resultPair = Pair(resolvedGenres, finalLiveRecs)
            if (cacheKey.isNotBlank() && finalLiveRecs.isNotEmpty()) {
                recommendationsByAnimeCache[cacheKey] = resultPair
            }
            return@withContext resultPair
        }

        // Ensure the 85+ AniList-verified JP 7.5+ Official Hindi-Dub pool is prewarmed (in parallel with per-anime recs)
        val prewarmDeferred = async {
            if (metadataService.getOfficialDubAnimePool().size < 40) {
                withTimeoutOrNull(3500L) {
                    metadataService.prewarmCuratedHomeMetadata()
                }
            }
        }

        // Fetch per-anime AniList Recommendations + Trending High-Rated JP Genre Pool (ZERO AnimeSalt scraping!)
        val aniCandidatesDeferred = async {
            withTimeoutOrNull(4500L) {
                metadataService.fetchRecommendationsForDetail(
                    anilistId = currentEntry.meta?.anilistId ?: 0,
                    rawTitle = currentEntry.item.rawTitle,
                    genres = genres,
                    limit = 30
                )
            }.orEmpty()
        }

        prewarmDeferred.await()
        val aniCandidates = aniCandidatesDeferred.await()

        // Track direct AniList recommendation / trending genre ranks for this specific anime
        val directRecBoostById = HashMap<Int, Int>()
        val directRecBoostByFranchise = HashMap<String, Int>()
        aniCandidates.forEachIndexed { idx, cand ->
            val boost = (5000 - (idx * 85)).coerceAtLeast(1800)
            if (cand.anilistId > 0) {
                directRecBoostById.putIfAbsent(cand.anilistId, boost)
            }
            val fk = getAnimeFranchiseKey(cand.cleanTitle)
            if (fk.isNotBlank()) {
                directRecBoostByFranchise.putIfAbsent(fk, boost)
            }
        }

        // Build strictly AniList-verified JP 7.5+ Official-Dub candidate map keyed by canonical franchise
        val verifiedCandidates = LinkedHashMap<String, EnrichedAnimeEntry>()

        // (A) Direct AniList recommendations / trending JP genre hits that are verified official dubs (score >= 7.5)
        for (cand in aniCandidates) {
            if (isJunkOrWesternCartoon(cand.cleanTitle, "")) continue
            val scoreVal = cand.score.toDoubleOrNull() ?: 0.0
            if (scoreVal < 7.5) continue
            val fKey = getAnimeFranchiseKey(cand.cleanTitle)
            if (fKey.isBlank() || fKey in seenFranchises) continue

            val hasCachedOfficialUrl = enrichedCatalogCache.values.any { cached ->
                getAnimeFranchiseKey(cached.item.rawTitle) == fKey &&
                    !isJunkOrWesternCartoon(cached.item.rawTitle, cached.item.url) &&
                    (animeSaltScraper.matchesUrl(cached.item.url) || unifiedMerger.isWatchAnimeWorldUrl(cached.item.url))
            }
            if (metadataService.isVerifiedOfficialDubAnime(cand.anilistId, cand.cleanTitle) || hasCachedOfficialUrl) {
                verifiedCandidates.putIfAbsent(fKey, buildEnrichedCardFromVerifiedCandidate(cand))
            }
        }

        // (B) Full prewarmed pool of 85+ AniList-verified JP 7.5+ Official Hindi-Dub Japanese Anime & Movies
        for (poolCand in metadataService.getOfficialDubAnimePool()) {
            if (isJunkOrWesternCartoon(poolCand.cleanTitle, "")) continue
            val scoreVal = poolCand.score.toDoubleOrNull() ?: 0.0
            if (scoreVal < 7.5) continue
            val fKey = getAnimeFranchiseKey(poolCand.cleanTitle)
            if (fKey.isBlank() || fKey in seenFranchises) continue
            verifiedCandidates.putIfAbsent(fKey, buildEnrichedCardFromVerifiedCandidate(poolCand))
        }

        // (C) Any additional AniList-verified JP 7.5+ official catalog entries already in cache
        for (cached in enrichedCatalogCache.values) {
            if (isLiveActionEntry(cached) || !isHighRatedVerifiedJapaneseAnime(cached)) continue
            val fKey = getAnimeFranchiseKey(cached.item.rawTitle)
            if (fKey.isBlank() || fKey in seenFranchises) continue
            verifiedCandidates.putIfAbsent(fKey, cached)
        }

        // Rank by: Direct AniList Rec/Trending boost -> Same Genre Overlap -> Same Format -> Score (7.5-9.5+) -> Per-Anime Variety
        val ranked = verifiedCandidates.entries.map { (fKey, entry) ->
            val anilistId = entry.meta?.anilistId ?: 0
            val directBoost = directRecBoostById[anilistId]
                ?: directRecBoostByFranchise[fKey]
                ?: 0
            val candGenres = entry.meta?.genres.orEmpty().map { it.lowercase(Locale.US) }
            val genreOverlap = candGenres.count { it in lowerGenres }
            val sameFormatBonus = if (entry.isMovie == currentEntry.isMovie) 220 else 0
            val scoreVal = entry.meta?.score?.toDoubleOrNull() ?: 7.5
            val ratingBonus = (scoreVal * 80.0).toInt()
            val varietyJitter = ((entry.cleanTitleText.hashCode() xor titleHashSeed) and 0x7FFFFFFF) % 130
            val totalScore = directBoost + (genreOverlap * 900) + sameFormatBonus + ratingBonus + varietyJitter
            Triple(fKey, entry, totalScore)
        }.sortedByDescending { it.third }

        val finalRecs = mutableListOf<EnrichedAnimeEntry>()
        for ((fKey, entry, _) in ranked) {
            if (seenFranchises.add(fKey)) {
                finalRecs.add(
                    entry.copy(
                        item = entry.item.copy(aspectRatio = "2:3", focusX = 50),
                        displayCleanName = true
                    )
                )
            }
            if (finalRecs.size >= limit) break
        }

        val resolvedGenres = genres.ifEmpty {
            finalRecs.firstOrNull()?.meta?.genres.orEmpty().take(3)
        }
        val resultPair = Pair(resolvedGenres, finalRecs.take(limit))
        if (cacheKey.isNotBlank() && resultPair.second.isNotEmpty()) {
            recommendationsByAnimeCache[cacheKey] = resultPair
        }
        resultPair
    }

    private fun fetchTextDirect(url: String): String? {
        if (!isSafeHttpUrl(url)) return null
        return try {
            val request = Request.Builder()
                .url(url)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Cache-Control", "no-store, no-cache, must-revalidate")
                .header("Accept", "application/json, text/plain, */*")
                .header("User-Agent", "M-MUSIC-Android")
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string()
            }
        } catch (_: Throwable) {
            null
        }
    }
}