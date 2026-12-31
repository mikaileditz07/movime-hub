package com.movime.hub.data.anime

import android.content.Context
import com.movime.hub.MovimeHubApp
import com.movime.hub.data.providers.JsCatalogBridge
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
                stream.sourceName.equals(JsCatalogBridge.MOVIEBOX_SOURCE_NAME, ignoreCase = true) -> 98
                stream.sourceName.equals(JsCatalogBridge.ANIMESKY_SOURCE_NAME, ignoreCase = true) -> 96
                stream.sourceName.equals(PvrPlayScraper.SOURCE_NAME, ignoreCase = true) -> 95
                stream.sourceName.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true) -> 94
                stream.sourceName.equals(AnimeSaltScraper.SOURCE_NAME, ignoreCase = true) -> 88
                stream.sourceName.equals(WatchAnimeWorldScraper.SOURCE_NAME, ignoreCase = true) -> 86
                stream.sourceName.equals(RareAnimesScraper.SOURCE_NAME, ignoreCase = true) -> 84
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
    var pvrPlayBaseUrl: String = PvrPlayScraper.DEFAULT_BASE_URL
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

    val pvrPlayScraper = PvrPlayScraper(
        baseUrlProvider = { pvrPlayBaseUrl }
    )

    fun getScraperDomainsStatus(): List<ScraperDomainInfo> = emptyList()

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

                data.optString("pvrPlayBaseUrl", "")
                    .takeIf { isSafeHttpUrl(it) }?.trim()?.trimEnd('/')?.let { pvrPlayBaseUrl = it }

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

        // Gist catalog sync is turned OFF — Gist is ONLY used for app updateInfo (offline HTML admin panel).
        val updateInfo = extractUpdateInfo(remoteLayoutJson)

        AnimeRemoteConfigResult(
            baseUrl = resolvedBase,
            animeSaltBaseUrl = resolvedSaltBase,
            watchAnimeWorldBaseUrl = resolvedWatchWorldBase,
            hiAnimeBaseUrl = resolvedHiAnimeBase,
            hdHub4uBaseUrl = resolvedHdHubBase,
            syncStatus = AnimeSyncStatus.DIRECT_ANILIST,
            updateInfo = updateInfo,
            gistHeroes = emptyList(),
            gistSections = emptyList()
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
            withTimeoutOrNull(3000L) {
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

        val activeCats = DefaultAnimeCategories.sections

        // Auto-updating Hero Banner directly from MovieBox + AnimeSky live home feeds (no Gist needed!)
        val resolvedHeroesDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(9000L) {
                val mbHomeDef = async {
                    JsCatalogBridge.getHomeItems(JsCatalogBridge.MOVIEBOX_ID, page = 1)
                }
                val skyHomeDef = async {
                    JsCatalogBridge.getHomeItems(JsCatalogBridge.ANIMESKY_ID, page = 1)
                }
                val mbLive = mbHomeDef.await().filter { it.imageUrl.isNotBlank() }.take(4)
                val skyLive = skyHomeDef.await().filter { it.imageUrl.isNotBlank() }.take(4)
                val interleaved = buildList {
                    val maxLen = maxOf(mbLive.size, skyLive.size)
                    for (i in 0 until maxLen) {
                        if (i < mbLive.size) add(mbLive[i] to JsCatalogBridge.MOVIEBOX_SOURCE_NAME)
                        if (i < skyLive.size) add(skyLive[i] to JsCatalogBridge.ANIMESKY_SOURCE_NAME)
                    }
                }.distinctBy { getAnimeFranchiseKey(it.first.title) }.take(6)

                interleaved.map { (rawItem, srcName) ->
                    val isMovie = rawItem.type.equals("MOVIE", ignoreCase = true)
                    val clean = com.movime.hub.model.cleanAnimeTitle(rawItem.title).ifBlank { rawItem.title }
                    EnrichedAnimeEntry(
                        item = AnimeCatalogItem(
                            id = rawItem.id,
                            rawTitle = clean,
                            url = rawItem.url,
                            sitePoster = rawItem.imageUrl,
                            overridePoster = rawItem.imageUrl,
                            overrideBackdrop = rawItem.imageUrl,
                            isMovieHint = isMovie,
                            isSeriesHint = !isMovie,
                            sourceName = srcName,
                            aspectRatio = "16:9"
                        ),
                        meta = AnimeMeta(
                            format = if (isMovie) "MOVIE" else "SERIES",
                            year = rawItem.year
                        ),
                        posterUrl = rawItem.imageUrl,
                        backdropUrl = rawItem.imageUrl,
                        displayCleanName = true
                    )
                }
            }.orEmpty()
        }

        // Resolve ALL category sections concurrently (hits prewarmed memory cache in 0ms for all curated titles!)
        val allCatsDeferred = activeCats.mapIndexed { idx, cat ->
            async {
                withTimeoutOrNull(18_000L) {
                    resolveCategorySection(cat, maxItems = 8, categoryIndex = idx)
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
        val isAnimeCat = catLower.contains("anime") || catLower.contains("ghibli")
        val isMovieCategory = !isAnimeCat && (
            catLower.contains("marvel") || catLower.contains("movie") ||
                catLower.contains("bollywood") || catLower.contains("hollywood") ||
                catLower.contains("tollywood") || catLower.contains("bangla")
            )
        val isSeriesCategory = !isAnimeCat && (
            catLower.contains("webseries") || catLower.contains("web series") ||
                catLower.contains("web-series") || catLower.contains("k-drama") ||
                catLower.contains("drama")
            )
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
            displayCleanName = true,
            skipProviderSearch = true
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

        val isLiveActionGist = rawObj.isMovieOrSeriesHint && rawObj.anilistId <= 0
        val metaRes = if (isLiveActionGist) {
            val isMovHint = !rawObj.format.equals("SERIES", ignoreCase = true) &&
                !rawObj.format.equals("WEBSERIES", ignoreCase = true)
            val cInfo = withTimeoutOrNull(4500L) {
                com.movime.hub.data.metadata.CinemetaMovieHelper.fetchInfo(
                    title = effectiveQuery,
                    yearHint = rawObj.year,
                    isMovie = isMovHint
                )
            }
            val combinedMeta = AnimeMeta(
                anilistId = 0,
                format = rawObj.format.ifBlank { if (isMovHint) "MOVIE" else "TV" },
                score = rawObj.score.ifBlank { cInfo?.rating.orEmpty() },
                year = rawObj.year.ifBlank { cInfo?.year.orEmpty() },
                genres = rawObj.genres.ifEmpty { cInfo?.genres.orEmpty() },
                overview = rawObj.synopsis.ifBlank { cInfo?.synopsis.orEmpty() },
                cast = cInfo?.cast.orEmpty()
            )
            val p = explicitAdminPoster
            ResolvedAnimeMetadata(
                animeMeta = combinedMeta,
                posterUrl = p,
                backdropUrl = overrideBackdrop.ifBlank { p }
            )
        } else if (explicitAdminPoster.isNotBlank() && (hasGistMeta || cachedMeta != null)) {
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
            JsCatalogBridge.isJsUrl(resolvedSourceUrl) -> JsCatalogBridge.MOVIEBOX_SOURCE_NAME
            hdHub4uScraper.matchesUrl(resolvedSourceUrl) -> HDHub4uScraper.SOURCE_NAME
            else -> ""
        }
        val isSeriesHint = rawObj.format.equals("SERIES", ignoreCase = true) ||
            rawObj.format.equals("WEBSERIES", ignoreCase = true)
        if (resolvedPoster.isBlank() || (resolvedSourceUrl.isBlank() && rawObj.isMovieOrSeriesHint)) {
            val wantIsMovie = rawObj.isMovieOrSeriesHint && !isSeriesHint
            val wantYear = metaRes.animeMeta?.year.orEmpty().ifBlank { rawObj.year }
            val mbMatch = if (rawObj.isMovieOrSeriesHint) {
                withTimeoutOrNull(5500L) {
                    selectBestStrictMatch(
                        queryTitle = effectiveQuery,
                        candidates = JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, effectiveQuery),
                        expectedYear = wantYear,
                        isMovie = wantIsMovie
                    )
                }
            } else null
            val hdhubMatch = if (mbMatch == null && rawObj.isMovieOrSeriesHint) {
                withTimeoutOrNull(4500L) {
                    selectBestStrictMatch(
                        queryTitle = effectiveQuery,
                        candidates = hdHub4uScraper.searchMoviesAndSeries(effectiveQuery),
                        expectedYear = wantYear,
                        isMovie = wantIsMovie
                    )
                }
            } else null
            val scraperMatch = mbMatch ?: hdhubMatch ?: withTimeoutOrNull(4500L) {
                unifiedMerger.findBestPlayableByTitle(effectiveQuery)
            } ?: if (!rawObj.isMovieOrSeriesHint) {
                withTimeoutOrNull(3500L) {
                    selectBestStrictMatch(
                        queryTitle = effectiveQuery,
                        candidates = hdHub4uScraper.searchMoviesAndSeries(effectiveQuery),
                        expectedYear = wantYear,
                        isMovie = false
                    )
                }
            } else null
            if (scraperMatch != null) {
                if (resolvedPoster.isBlank()) resolvedPoster = scraperMatch.imageUrl
                if (resolvedSourceUrl.isBlank()) {
                    resolvedSourceUrl = scraperMatch.url
                    resolvedSourceName = when {
                        JsCatalogBridge.isJsUrl(resolvedSourceUrl) -> JsCatalogBridge.MOVIEBOX_SOURCE_NAME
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
        displayCleanName: Boolean = false,
        skipProviderSearch: Boolean = false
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
                val isLiveActionCatItem = item.isMovieHint || item.isSeriesHint
                val metaRes = if (isLiveActionCatItem) {
                    val cInfo = withTimeoutOrNull(9000L) {
                        if (skipProviderSearch) {
                            com.movime.hub.data.metadata.CinemetaMovieHelper.fetchCardInfo(
                                title = item.rawTitle,
                                isMovie = item.isMovieHint && !item.isSeriesHint
                            )
                        } else {
                            com.movime.hub.data.metadata.CinemetaMovieHelper.fetchInfo(
                                title = item.rawTitle,
                                isMovie = item.isMovieHint && !item.isSeriesHint
                            )
                        }
                    }
                    val p = item.overridePoster.ifBlank { item.sitePoster }.ifBlank { cInfo?.poster.orEmpty() }
                    ResolvedAnimeMetadata(
                        animeMeta = AnimeMeta(
                            anilistId = 0,
                            format = if (item.isMovieHint && !item.isSeriesHint) "MOVIE" else "TV",
                            score = cInfo?.rating.orEmpty(),
                            year = cInfo?.year.orEmpty(),
                            runtimeMinutes = cInfo?.runtimeMinutes ?: 0,
                            imdbId = cInfo?.imdbId.orEmpty(),
                            genres = cInfo?.genres.orEmpty(),
                            overview = cInfo?.synopsis.orEmpty(),
                            cast = cInfo?.cast.orEmpty()
                        ),
                        posterUrl = p,
                        backdropUrl = item.overrideBackdrop.ifBlank { cInfo?.background.orEmpty() }.ifBlank { p }
                    )
                } else {
                    withTimeoutOrNull(8500L) {
                        metadataService.resolveMetadataAndPoster(
                            rawTitle = item.rawTitle,
                            sitePoster = item.sitePoster,
                            overridePoster = item.overridePoster,
                            overrideBackdrop = item.overrideBackdrop
                        )
                    }
                }
                var resolvedPoster = metaRes?.posterUrl?.ifBlank { item.sitePoster } ?: item.sitePoster
                var resolvedUrl = item.url
                var resolvedExtras = item.extraSourceUrls
                var resolvedSourceName = item.sourceName
                if (!skipProviderSearch && (item.isMovieHint || item.isSeriesHint)) {
                    val mbCatMatch = withTimeoutOrNull(5000L) {
                        selectBestStrictMatch(
                            queryTitle = item.rawTitle,
                            candidates = JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, item.rawTitle),
                            expectedYear = metaRes?.animeMeta?.year.orEmpty(),
                            isMovie = item.isMovieHint && !item.isSeriesHint
                        )
                    }
                    if (mbCatMatch != null) {
                        resolvedPoster = mbCatMatch.imageUrl.ifBlank { resolvedPoster }
                        resolvedUrl = mbCatMatch.url
                        resolvedSourceName = JsCatalogBridge.MOVIEBOX_SOURCE_NAME
                    }
                }
                if (!skipProviderSearch && (resolvedPoster.isBlank() || (resolvedUrl.isBlank() && !item.isMovieHint && !item.isSeriesHint))) {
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

        // Step 1: Fast MovieBox + AnimeSky + Anime + Cinemeta parallel search so search never returns empty!
        val movieBoxSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(9_000L) {
                JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, trimmed)
            }.orEmpty()
        }
        val animeSkySearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(7_000L) {
                JsCatalogBridge.searchCatalogItems(JsCatalogBridge.ANIMESKY_ID, trimmed)
            }.orEmpty()
        }
        val animeSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(7_000L) {
                unifiedMerger.searchUnified(trimmed)
            }.orEmpty()
        }
        val cinemetaSearchDeferred = async(Dispatchers.IO) {
            withTimeoutOrNull(5_000L) {
                com.movime.hub.data.metadata.CinemetaMovieHelper.searchQuickList(trimmed, limit = 8)
            }.orEmpty()
        }
        val movieBoxItems = movieBoxSearchDeferred.await()
        val animeSkyItems = animeSkySearchDeferred.await()
        val animeItems = animeSearchDeferred.await()
        val cinemetaItems = cinemetaSearchDeferred.await().map { cm ->
            AnimeSaltItem(
                id = cm.imdbId,
                title = cm.title,
                imageUrl = cm.poster,
                url = "",
                type = if (cm.isMovie) "MOVIE" else "SERIES",
                year = cm.year,
                availableLanguages = emptyList()
            )
        }

        val combinedItems = buildList {
            val scoredMovieBox = movieBoxItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title) + 18
                Triple(item, JsCatalogBridge.MOVIEBOX_SOURCE_NAME, s)
            }
            val scoredAnimeSky = animeSkyItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title) + 12
                Triple(item, JsCatalogBridge.ANIMESKY_SOURCE_NAME, s)
            }
            val scoredAnime = animeItems.map { item ->
                val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title)
                Triple(item, "ANIME", s)
            }
            val scoredCinemeta = if (movieBoxItems.isEmpty() && animeSkyItems.isEmpty()) {
                cinemetaItems.map { item ->
                    val s = UnifiedAnimeMerger.computeTitleMatchScore(trimmed, item.title) + 5
                    Triple(item, JsCatalogBridge.MOVIEBOX_SOURCE_NAME, s)
                }
            } else emptyList()
            addAll(
                (scoredMovieBox + scoredAnimeSky + scoredAnime + scoredCinemeta)
                    .sortedByDescending { it.third }
                    .distinctBy { getAnimeFranchiseKey(it.first.title) + "|" + it.first.type }
                    .map { it.first to it.second }
            )
        }

        // Step 2: Build cards immediately using scraper sitePoster first, falling back to verified AniList poster
        val scraperEntries = combinedItems.take(36).map { (saltItem, originSource) ->
            val isFromHdHub = originSource == HDHub4uScraper.SOURCE_NAME
            val isFromPvrPlay = originSource == PvrPlayScraper.SOURCE_NAME
            val isFromMovieBox = originSource == JsCatalogBridge.MOVIEBOX_SOURCE_NAME
            val isNonAnimeSource = isFromHdHub || isFromPvrPlay || isFromMovieBox
            val catItem = unifiedMerger.toCatalogItem(saltItem).let { base ->
                when {
                    isFromPvrPlay -> base.copy(
                        sourceName = PvrPlayScraper.SOURCE_NAME,
                        isMovieHint = saltItem.type.equals("MOVIE", ignoreCase = true),
                        isSeriesHint = !saltItem.type.equals("MOVIE", ignoreCase = true)
                    )
                    isFromMovieBox -> base.copy(
                        sourceName = JsCatalogBridge.MOVIEBOX_SOURCE_NAME,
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
        if (JsCatalogBridge.isJsUrl(currentUrl) ||
            PvrPlayScraper.isPvrPlayUrl(currentUrl)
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
        val expectedYear = entry.meta?.year.orEmpty()
        val preferHdHub = entry.item.sourceName.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true) ||
            entry.item.sourceName.equals(JsCatalogBridge.MOVIEBOX_SOURCE_NAME, ignoreCase = true) ||
            entry.isWebSeries ||
            (entry.isMovie && (entry.meta?.anilistId ?: 0) == 0)
        if (preferHdHub) {
            val mbMatch = withTimeoutOrNull(6500L) {
                selectBestStrictMatch(
                    queryTitle = queryTitle,
                    candidates = JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, queryTitle),
                    expectedYear = expectedYear,
                    isMovie = entry.isMovie
                )
            }
            if (mbMatch != null) {
                val allExtras = (listOf(currentUrl) + currentExtras).filter { it.isNotBlank() && it != mbMatch.url }.distinct()
                return@withContext Pair(mbMatch.url, allExtras)
            }
            val hdMatch = withTimeoutOrNull(6500L) {
                selectBestStrictMatch(
                    queryTitle = queryTitle,
                    candidates = hdHub4uScraper.searchMoviesAndSeries(queryTitle),
                    expectedYear = expectedYear,
                    isMovie = entry.isMovie
                )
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
                selectBestStrictMatch(
                    queryTitle = queryTitle,
                    candidates = JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, queryTitle),
                    expectedYear = expectedYear,
                    isMovie = entry.isMovie
                )
            }
            if (fallbackMb != null) {
                Pair(fallbackMb.url, currentExtras)
            } else {
                val fallbackHd = withTimeoutOrNull(5500L) {
                    selectBestStrictMatch(
                        queryTitle = queryTitle,
                        candidates = hdHub4uScraper.searchMoviesAndSeries(queryTitle),
                        expectedYear = expectedYear,
                        isMovie = entry.isMovie
                    )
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
        episodeCount: Int = 0,
        expectedYear: String = ""
    ): Triple<Map<Int, AnimeSeason>, List<String>, Boolean> = withContext(Dispatchers.IO) {
        val details = when {
            PvrPlayScraper.isPvrPlayUrl(postUrl) -> pvrPlayScraper.fetchDetails(postUrl)
            JsCatalogBridge.isJsUrl(postUrl) -> JsCatalogBridge.fetchDetails(postUrl)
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
                selectBestStrictMatch(
                    queryTitle = queryFallback,
                    candidates = JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, queryFallback),
                    expectedYear = expectedYear,
                    isMovie = isMovie
                )?.url?.let { mbUrl -> JsCatalogBridge.fetchDetails(mbUrl) }
                    ?: selectBestStrictMatch(
                        queryTitle = queryFallback,
                        candidates = hdHub4uScraper.searchMoviesAndSeries(queryFallback),
                        expectedYear = expectedYear,
                        isMovie = isMovie
                    )?.url?.let { hdUrl -> hdHub4uScraper.fetchDetails(hdUrl) }
            } else null
        } ?: return@withContext Triple(emptyMap(), emptyList(), isMovie)

        val seasonsMap = unifiedMerger.toSeasonsMap(details)
        val totalEpisodes = seasonsMap.values.sumOf { it.episodes?.size ?: 0 }
        val hasMultipleEpisodes = seasonsMap.size > 1 || totalEpisodes > 1
        val firstEpTitle = seasonsMap.values.firstOrNull()?.episodes?.firstOrNull()?.title.orEmpty()
        val resolvedIsMovie = if (hasMultipleEpisodes) {
            false
        } else {
            isMovie ||
                details.type.equals("MOVIE", ignoreCase = true) ||
                postUrl.contains("/movies/", ignoreCase = true) ||
                details.seriesUrl.contains("/movies/", ignoreCase = true) ||
                (seasonsMap.size == 1 && totalEpisodes <= 1 && (
                    firstEpTitle.contains("Full Movie", ignoreCase = true) ||
                        com.movime.hub.model.isMovieEntry(details.title.ifBlank { rawTitle }, details.seriesUrl.ifBlank { postUrl }, null)
                    ))
        }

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
        malId: Int = 0,
        expectedYear: String = ""
    ): AnimeEpisodeStreamResolution = withContext(Dispatchers.IO) {
        val primaryEpUrl = episode.servers.firstOrNull()?.url.orEmpty()
        if (primaryEpUrl.isBlank()) {
            return@withContext AnimeEpisodeStreamResolution(
                streams = emptyList(),
                fallbackExternalLinks = emptyList(),
                detectedAudioTracks = emptyList()
            )
        }

        val queryTitle = cleanTitle.ifBlank { activeRawPostTitle }
        val targetEpNum = episode.epNum.coerceAtLeast(1)

        // Direct PvrPlay Movie / Web-Series episode resolution + MovieBox parallel
        if (PvrPlayScraper.isPvrPlayUrl(primaryEpUrl)) {
            val mbDef = if (queryTitle.isNotBlank()) {
                async { fetchMovieBoxServerByTitle(queryTitle, seasonNumber, targetEpNum, expectedYear, isMovie) }
            } else null
            val pvrDef = async {
                withTimeoutOrNull(10000L) {
                    pvrPlayScraper.resolveEpisodeStreams(primaryEpUrl)
                }.orEmpty()
            }
            return@withContext finalizeResolvedStreams(mbDef?.await().orEmpty() + pvrDef.await())
        }

        // Direct MovieBox entry resolution (primary source — always resolves directly!)
        if (JsCatalogBridge.isJsUrl(primaryEpUrl)) {
            val mbDef = async {
                withTimeoutOrNull(15000L) {
                    JsCatalogBridge.resolveEpisodeStreams(primaryEpUrl)
                }.orEmpty()
            }
            val hdDef = if (queryTitle.isNotBlank()) {
                async { fetchHdHub4uServersByTitle(queryTitle, seasonNumber, targetEpNum, expectedYear, isMovie) }
            } else null
            val mbStreams = mbDef.await()
            if (mbStreams.any { it.kind != AnimeStreamKind.EMBED }) {
                return@withContext finalizeResolvedStreams(mbStreams + hdDef?.await().orEmpty())
            }
            return@withContext finalizeResolvedStreams(hdDef?.await().orEmpty() + mbStreams)
        }

        // Direct HDHub4u Movie / Web-Series episode resolution + MovieBox parallel
        if (HDHub4uScraper.isHDHubEpisodeUrl(primaryEpUrl) || hdHub4uScraper.matchesUrl(primaryEpUrl)) {
            val mbDef = if (queryTitle.isNotBlank()) {
                async { fetchMovieBoxServerByTitle(queryTitle, seasonNumber, targetEpNum, expectedYear, isMovie) }
            } else null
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

            val mainStreams = mbDef?.await().orEmpty() + hdStreams
            if (mainStreams.any { it.kind != AnimeStreamKind.EMBED }) {
                return@withContext finalizeResolvedStreams(mainStreams)
            }

            if (queryTitle.isNotBlank()) {
                val cleanMbQuery = com.movime.hub.model.cleanAnimeTitle(
                    queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
                ).ifBlank {
                    queryTitle.substringBefore("(").substringBefore("[").trim()
                }
                val mbRescue = withTimeoutOrNull(15000L) {
                    val mbResults = JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, cleanMbQuery).ifEmpty {
                        val shortQ = cleanMbQuery.split(" ").filter { it.isNotBlank() }.take(3).joinToString(" ")
                        if (shortQ.isNotBlank() && shortQ != cleanMbQuery) {
                            JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, shortQ)
                        } else emptyList()
                    }
                    val cand = selectBestStrictMatch(
                        queryTitle = cleanMbQuery,
                        candidates = mbResults,
                        expectedYear = expectedYear,
                        isMovie = isMovie
                    ) ?: return@withTimeoutOrNull emptyList()
                    val mbDetails = JsCatalogBridge.fetchDetails(cand.url) ?: return@withTimeoutOrNull emptyList()
                    if (isMovie && !mbDetails.type.equals("MOVIE", ignoreCase = true) && mbDetails.episodes.size > 2) {
                        return@withTimeoutOrNull emptyList()
                    }
                    val epUrl = if (mbDetails.type.equals("MOVIE", ignoreCase = true)) {
                        mbDetails.episodes.firstOrNull()?.url.orEmpty()
                    } else {
                        mbDetails.episodes.firstOrNull {
                            it.seasonNumber == seasonNumber &&
                                (it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1) == targetEpNum
                        }?.url ?: mbDetails.episodes.firstOrNull()?.url.orEmpty()
                    }
                    if (epUrl.isNotBlank()) JsCatalogBridge.resolveEpisodeStreams(epUrl) else emptyList()
                }.orEmpty()
                if (mbRescue.isNotEmpty()) {
                    return@withContext finalizeResolvedStreams(mbRescue)
                }
            }
            return@withContext finalizeResolvedStreams(emptyList())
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

        // Phase 5 (Anime HD Video + MovieBox Hindi Audio Sync):
        // If an anime resolves to a 720p/1080p stream on Ravok/Zephyrix/WatchNow/HiAnime without Hindi audio,
        // quickly check MovieBox for a Hindi dub of the same episode and attach it as a synced audio track!
        if (resolvedStreams.isNotEmpty() && queryTitle.isNotBlank()) {
            val topAnime = resolvedStreams.first()
            val topHasHindi = topAnime.langs.any { it.contains("hindi", ignoreCase = true) }
            val topIsHdOrAnime = topAnime.kind != AnimeStreamKind.EMBED && (
                topAnime.sourceName.equals(AnimeSaltScraper.SOURCE_NAME, ignoreCase = true) ||
                    topAnime.sourceName.equals(WatchAnimeWorldScraper.SOURCE_NAME, ignoreCase = true) ||
                    topAnime.sourceName.equals(RareAnimesScraper.SOURCE_NAME, ignoreCase = true) ||
                    topAnime.sourceName.equals(HiAnimeScraper.SOURCE_NAME, ignoreCase = true)
                )
            if (topIsHdOrAnime && !topHasHindi) {
                val mbHindiSync = withTimeoutOrNull(6500L) {
                    val mbStreams = fetchMovieBoxServerByTitle(queryTitle, seasonNumber, targetEpNum)
                    mbStreams.firstOrNull()?.let { mb ->
                        mb.qualityVariants.firstOrNull {
                            it.language.contains("hindi", ignoreCase = true) &&
                                !it.url.contains("/preview/", ignoreCase = true)
                        } ?: if (mb.langs.any { it.contains("hindi", ignoreCase = true) } &&
                            !mb.url.contains("/preview/", ignoreCase = true)
                        ) {
                            AnimeStreamQualityVariant(
                                label = mb.qualityLabel.ifBlank { "AUTO" },
                                url = mb.url,
                                headers = mb.headers,
                                language = "Hindi",
                                isHls = mb.kind == AnimeStreamKind.HLS
                            )
                        } else null
                    }
                }
                if (mbHindiSync != null && mbHindiSync.url.isNotBlank()) {
                    val syncLabel = "Hindi (MovieBox Sync)"
                    val updatedTop = topAnime.copy(
                        langs = (listOf(syncLabel) + topAnime.langs).distinct(),
                        audioTrackUrl = topAnime.audioTrackUrl.ifBlank { mbHindiSync.url },
                        audioTrackMap = topAnime.audioTrackMap + (syncLabel to mbHindiSync.url)
                    )
                    resolvedStreams = listOf(updatedTop) + resolvedStreams.drop(1)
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



    private fun selectBestStrictMatch(
        queryTitle: String,
        candidates: List<AnimeSaltItem>,
        expectedYear: String = "",
        isMovie: Boolean? = null
    ): AnimeSaltItem? {
        if (candidates.isEmpty()) return null
        val noiseRe = Regex(
            """\b(hindi\s*dubbed|hindi|english|bengali|bangla|tamil|telugu|malayalam|kannada|season\s*\d+|s\d{1,2}|episode\s*\d+|ep\s*\d+|full\s*movie|watch\s*online|download|dual\s*audio|multi\s*audio|multi|org|esubs?|msubs?|web[\s\-]*dl|webrip|bluray|brrip|hdrip|hdtc|hdts|camrip|cam|pre[\s\-]*dvd|dvdscr|x264|x265|hevc|10bit|aac|av1|ddp?5\.1|480p|720p|1080p|2160p|4k|hd|fhd|imax|uncut|extended|remastered|hq|v[1-9])\b""",
            RegexOption.IGNORE_CASE
        )
        val badMovieRe = Regex(
            """\b(cartoon|animated|lego|motion\s*comic|parody|spoof|trailer|teaser|clip|promo|recap|behind\s*the\s*scenes|making\s*of|featurette|preview|short\s*film|avengers\s*assemble|super\s*hero\s*squad|chhota\s*bheem)\b""",
            RegexOption.IGNORE_CASE
        )
        val seriesHintRe = Regex(
            """(\bseason\s*\d+\b|\bs\d{1,2}\s*e\d{1,2}\b|\bcomplete\s*series\b|\ball\s*episodes\b|/tv/|/series/)""",
            RegexOption.IGNORE_CASE
        )
        val yearRe = Regex("""\b(19\d{2}|20\d{2})\b""")
        val stopWords = setOf("the", "a", "an", "of", "in", "on", "at", "and", "to", "for")

        fun norm(raw: String): String {
            return raw
                .replace(Regex("""\[[^\]]*\]"""), " ")
                .replace(Regex("""\([^)]*\)"""), " ")
                .replace(noiseRe, " ")
                .replace(yearRe, " ")
                .lowercase(Locale.US)
                .replace(Regex("""[^a-z0-9]+"""), " ")
                .trim()
        }

        fun extractPartToken(normText: String): String {
            val m = Regex("""\b(?:part|vol|chapter)?\s*(ii|iii|iv|v|vi|2|3|4|5|6|7|8)\b""").find(normText)
                ?: return ""
            return when (m.groupValues[1]) {
                "ii" -> "2"
                "iii" -> "3"
                "iv" -> "4"
                "v" -> "5"
                "vi" -> "6"
                else -> m.groupValues[1]
            }
        }

        val queryNorm = norm(queryTitle)
        if (queryNorm.isBlank()) return null
        val queryTokens = queryNorm.split(" ").filter { it.length >= 2 && it !in stopWords }.ifEmpty {
            queryNorm.split(" ").filter { it.isNotBlank() }
        }
        val queryYear = expectedYear.filter { it.isDigit() }.take(4).toIntOrNull()
            ?: yearRe.find(queryTitle)?.groupValues?.get(1)?.toIntOrNull()
            ?: 0
        val queryPart = extractPartToken(queryNorm)

        var best: AnimeSaltItem? = null
        var bestScore = -1
        for (cand in candidates) {
            val rawCand = cand.title.trim()
            if (rawCand.isBlank()) continue
            val combinedLower = "$rawCand ${cand.url}".lowercase(Locale.US)
            if (isMovie == true) {
                if (badMovieRe.containsMatchIn(rawCand) && !badMovieRe.containsMatchIn(queryTitle)) continue
                if (seriesHintRe.containsMatchIn(combinedLower) && !seriesHintRe.containsMatchIn(queryTitle)) continue
            }
            val candNorm = norm(rawCand)
            if (candNorm.isBlank()) continue
            val candPart = extractPartToken(candNorm)
            if (queryPart != candPart && (queryPart.isNotEmpty() || candPart.isNotEmpty())) {
                // Prevent "Movie" matching "Movie 2" or "Part 2" matching "Part 3"
                if (queryNorm != candNorm) continue
            }
            val candYear = yearRe.find(rawCand)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (queryYear in 1920..2035 && candYear in 1920..2035) {
                if (kotlin.math.abs(queryYear - candYear) > 1) continue
            }

            val candTokens = candNorm.split(" ").filter { it.isNotBlank() }
            val allQueryTokensPresent = queryTokens.all { qt -> candTokens.contains(qt) }
            val extraTokenCount = (candTokens.size - queryTokens.size).coerceAtLeast(0)
            var score = when {
                candNorm == queryNorm -> 120
                allQueryTokensPresent && extraTokenCount == 0 -> 110
                allQueryTokensPresent && candNorm.startsWith(queryNorm) && extraTokenCount <= 2 -> 92
                allQueryTokensPresent && extraTokenCount <= 1 -> 86
                else -> -1
            }
            if (score < 0) continue

            if (queryYear in 1920..2035 && candYear == queryYear) score += 35
            else if (queryYear in 1920..2035 && candYear > 0 && kotlin.math.abs(queryYear - candYear) == 1) score += 10
            if (rawCand.contains("hindi", ignoreCase = true) || rawCand.contains("multi", ignoreCase = true)) {
                score += 5
            }

            if (score > bestScore) {
                bestScore = score
                best = cand
            }
        }
        return best
    }

    private suspend fun fetchMovieBoxServerByTitle(
        queryTitle: String,
        seasonNumber: Int,
        targetEpNum: Int,
        expectedYear: String = "",
        isMovie: Boolean? = null
    ): List<AnimeStream> = withContext(Dispatchers.IO) {
        val cleanQ = com.movime.hub.model.cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.substringBefore("(").substringBefore("[").trim() }
        if (cleanQ.isBlank()) return@withContext emptyList()
        runCatching {
            withTimeoutOrNull(18000L) {
                val mbResults = JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, cleanQ).ifEmpty {
                    val shortQ = cleanQ.split(" ").filter { it.isNotBlank() }.take(3).joinToString(" ")
                    if (shortQ.isNotBlank() && shortQ != cleanQ) JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, shortQ) else emptyList()
                }
                val cand = selectBestStrictMatch(
                    queryTitle = cleanQ,
                    candidates = mbResults,
                    expectedYear = expectedYear,
                    isMovie = isMovie
                ) ?: return@withTimeoutOrNull emptyList()
                val mbDetails = JsCatalogBridge.fetchDetails(cand.url) ?: return@withTimeoutOrNull emptyList()
                if (isMovie == true && !mbDetails.type.equals("MOVIE", ignoreCase = true) && mbDetails.episodes.size > 2) {
                    return@withTimeoutOrNull emptyList()
                }
                val epUrl = if (mbDetails.type.equals("MOVIE", ignoreCase = true)) {
                    mbDetails.episodes.firstOrNull()?.url.orEmpty()
                } else {
                    mbDetails.episodes.firstOrNull {
                        it.seasonNumber == seasonNumber &&
                            (it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1) == targetEpNum
                    }?.url ?: mbDetails.episodes.firstOrNull()?.url.orEmpty()
                }
                if (epUrl.isNotBlank()) JsCatalogBridge.resolveEpisodeStreams(epUrl) else emptyList()
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    private suspend fun fetchHdHub4uServersByTitle(
        queryTitle: String,
        seasonNumber: Int,
        targetEpNum: Int,
        expectedYear: String = "",
        isMovie: Boolean? = null
    ): List<AnimeStream> = withContext(Dispatchers.IO) {
        val cleanQ = com.movime.hub.model.cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.substringBefore("(").substringBefore("[").trim() }
        if (cleanQ.isBlank()) return@withContext emptyList()
        runCatching {
            withTimeoutOrNull(8500L) {
                val results = hdHub4uScraper.searchMoviesAndSeries(cleanQ)
                val cand = selectBestStrictMatch(
                    queryTitle = cleanQ,
                    candidates = results,
                    expectedYear = expectedYear,
                    isMovie = isMovie
                ) ?: return@withTimeoutOrNull emptyList()
                val det = hdHub4uScraper.fetchDetails(cand.url) ?: return@withTimeoutOrNull emptyList()
                val ep = det.episodes.firstOrNull {
                    (it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1) == targetEpNum &&
                        it.seasonNumber == seasonNumber
                } ?: det.episodes.firstOrNull() ?: return@withTimeoutOrNull emptyList()
                val b = hdHub4uScraper.fetchEpisodeMedia(ep.url)
                b.servers.take(4).mapNotNull { srv ->
                    runCatching {
                        AnimeStreamResolver.resolveServerToAnimeStream(
                            server = srv,
                            rareBaseUrl = baseUrl,
                            saltBaseUrl = animeSaltBaseUrl,
                            watchBaseUrl = watchAnimeWorldBaseUrl,
                            hiAnimeBaseUrl = hiAnimeBaseUrl,
                            hdHub4uBaseUrl = hdHub4uBaseUrl
                        )
                    }.getOrNull()
                }
            }.orEmpty()
        }.getOrDefault(emptyList())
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

        if (stream.sourceName.equals(JsCatalogBridge.MOVIEBOX_SOURCE_NAME, ignoreCase = true) ||
            stream.sourceName.equals(PvrPlayScraper.SOURCE_NAME, ignoreCase = true)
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
                    !it.equals("Audio", ignoreCase = true) &&
                    !it.equals("Und", ignoreCase = true) &&
                    !it.equals("Undetermined", ignoreCase = true)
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
                .thenByDescending { st ->
                    val hasHindi = st.langs.any { it.contains("hindi", ignoreCase = true) } ||
                        st.label.contains("hindi", ignoreCase = true)
                    val isMulti = st.langs.size >= 2 || st.label.contains("multi", ignoreCase = true)
                    val isTamilOnly = st.langs.size == 1 && st.langs.first().equals("tamil", ignoreCase = true)
                    when {
                        hasHindi && isMulti -> 5
                        hasHindi -> 4
                        isMulti -> 3
                        isTamilOnly -> 0
                        else -> 2
                    }
                }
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
        val topStreamLangs = topStream?.langs
            ?.map { it.trim() }
            ?.filter {
                it.isNotBlank() &&
                    !it.equals("Unknown", ignoreCase = true) &&
                    !it.equals("Audio", ignoreCase = true) &&
                    !it.equals("Und", ignoreCase = true) &&
                    !it.equals("Undetermined", ignoreCase = true)
            }
            ?.distinctBy { it.lowercase(Locale.US) }
            .orEmpty()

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
        if (JsCatalogBridge.isJsUrl(url) ||
            PvrPlayScraper.isPvrPlayUrl(url) ||
            hdHub4uScraper.matchesUrl(url) ||
            src.equals(JsCatalogBridge.MOVIEBOX_SOURCE_NAME, ignoreCase = true) ||
            src.equals(PvrPlayScraper.SOURCE_NAME, ignoreCase = true) ||
            src.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true)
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
                        val mb = withTimeoutOrNull(6500L) { JsCatalogBridge.searchCatalogItems(JsCatalogBridge.MOVIEBOX_ID, q) }.orEmpty()
                        val hd = withTimeoutOrNull(6500L) { hdHub4uScraper.searchMoviesAndSeries(q) }.orEmpty()
                        mb + hd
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
                            JsCatalogBridge.isJsUrl(rawItem.url) -> JsCatalogBridge.MOVIEBOX_SOURCE_NAME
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