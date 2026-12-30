package com.movime.hub.data.providers

import com.movime.hub.MovimeHubApp
import com.movime.hub.data.anime.AnimeSaltDetails
import com.movime.hub.data.anime.AnimeSaltEpisode
import com.movime.hub.data.anime.AnimeSaltItem
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.cleanAnimeTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 100%-hidden QuickJS catalog/details/stream bridge powered by the synced
 * `Moviehub-Provider` JS scripts (`movieboxwatch.js`, `animesky.js`, etc.).
 * Completely replaces the old Rust-to-Kotlin `data/moviebox/` implementation.
 */
object JsCatalogBridge {

    const val MOVIEBOX_ID = "movieboxwatch"
    const val ANIMESKY_ID = "animesky"
    const val MOVIEBOX_SOURCE_NAME = "MovieBox"
    const val ANIMESKY_SOURCE_NAME = "AnimeSky"

    private const val JS_URL_PREFIX = "js://"
    private const val SEARCH_CACHE_TTL_MS = 180_000L
    private const val DETAILS_CACHE_TTL_MS = 300_000L

    private val searchCache = ConcurrentHashMap<String, Pair<Long, List<AnimeSaltItem>>>()
    private val detailsCache = ConcurrentHashMap<String, Pair<Long, AnimeSaltDetails>>()

    fun isDashUrl(url: String): Boolean {
        val clean = url.substringBefore('#').substringBefore('?').lowercase(Locale.US)
        return clean.endsWith(".mpd") || clean.contains("/dash/")
    }

    fun isJsUrl(url: String?): Boolean =
        !url.isNullOrBlank() && url.trim().startsWith(JS_URL_PREFIX, ignoreCase = true)

    fun isMovieBoxUrl(url: String?): Boolean {
        val trimmed = url?.trim().orEmpty()
        return trimmed.startsWith("${JS_URL_PREFIX}$MOVIEBOX_ID/", ignoreCase = true) ||
            trimmed.startsWith("moviebox://", ignoreCase = true)
    }

    fun encodeJsUrl(providerId: String, rawUrl: String): String {
        val enc = runCatching { URLEncoder.encode(rawUrl, "UTF-8") }.getOrDefault(rawUrl)
        return "$JS_URL_PREFIX$providerId/$enc"
    }

    fun decodeJsUrl(jsUrl: String): Pair<String, String>? {
        val trimmed = jsUrl.trim()
        if (!trimmed.startsWith(JS_URL_PREFIX, ignoreCase = true)) return null
        val rest = trimmed.substring(JS_URL_PREFIX.length)
        val slash = rest.indexOf('/')
        if (slash <= 0) return null
        val providerId = rest.substring(0, slash).trim().lowercase(Locale.US)
        val encTarget = rest.substring(slash + 1).trim()
        if (providerId.isBlank() || encTarget.isBlank()) return null
        val target = runCatching { URLDecoder.decode(encTarget, "UTF-8") }.getOrDefault(encTarget)
        return providerId to target
    }

    private suspend fun getLoadedProvider(providerId: String): JsLoadedProvider? {
        val ctx = MovimeHubApp.appContext ?: return null
        val manager = JsProviderManager.getInstance(ctx)
        manager.getActiveProviders(null)
            .firstOrNull { it.entry.id.equals(providerId, ignoreCase = true) }
            ?.let { return it }

        // Cold first launch: trigger a quick silent sync so movieboxwatch.js / animesky.js are ready.
        withTimeoutOrNull(7_000L) {
            manager.syncNow(force = false)
        }
        return manager.getActiveProviders(null)
            .firstOrNull { it.entry.id.equals(providerId, ignoreCase = true) }
    }

    suspend fun searchCatalogItems(
        providerId: String = MOVIEBOX_ID,
        query: String,
        page: Int = 1
    ): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()

        val cacheKey = "${providerId.lowercase(Locale.US)}|${cleanQuery.lowercase(Locale.US)}|$page"
        val now = System.currentTimeMillis()
        searchCache[cacheKey]?.let { (ts, cached) ->
            if (now - ts < SEARCH_CACHE_TTL_MS) return@withContext cached
        }

        val loaded = getLoadedProvider(providerId) ?: return@withContext emptyList()
        val actionJs = """
            const sRes = await __p.search(${JSONObject.quote(cleanQuery)}, $page);
            const items = (sRes && Array.isArray(sRes.items)) ? sRes.items : (Array.isArray(sRes) ? sRes : []);
            return JSON.stringify(items);
        """.trimIndent()

        val rawJson = runCatching {
            withTimeoutOrNull(9_000L) {
                JsProviderRuntime.evaluateProviderAction(
                    loaded = loaded,
                    baseUrlOverride = loaded.baseUrl,
                    actionJs = actionJs,
                    defaultReturn = "[]"
                )
            }
        }.getOrNull().orEmpty()

        val items = parseSearchItems(loaded.entry.id, rawJson)
        if (items.isNotEmpty()) {
            searchCache[cacheKey] = now to items
        }
        items
    }

    suspend fun fetchDetails(jsUrl: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val (providerId, rawItemUrl) = decodeJsUrl(jsUrl) ?: return@withContext null
        val now = System.currentTimeMillis()
        detailsCache[jsUrl]?.let { (ts, cached) ->
            if (now - ts < DETAILS_CACHE_TTL_MS) return@withContext cached
        }

        val loaded = getLoadedProvider(providerId) ?: return@withContext null
        val actionJs = """
            const details = await __p.getDetails(${JSONObject.quote(rawItemUrl)});
            return details ? JSON.stringify(details) : "null";
        """.trimIndent()

        val rawJson = runCatching {
            withTimeoutOrNull(10_000L) {
                JsProviderRuntime.evaluateProviderAction(
                    loaded = loaded,
                    baseUrlOverride = loaded.baseUrl,
                    actionJs = actionJs,
                    defaultReturn = "null"
                )
            }
        }.getOrNull().orEmpty()

        val parsed = parseDetails(loaded.entry.id, jsUrl, rawItemUrl, rawJson)
        if (parsed != null) {
            detailsCache[jsUrl] = now to parsed
        }
        parsed
    }

    suspend fun resolveEpisodeStreams(jsEpisodeUrl: String): List<AnimeStream> = withContext(Dispatchers.IO) {
        val (providerId, rawPlayUrl) = decodeJsUrl(jsEpisodeUrl) ?: return@withContext emptyList()
        val loaded = getLoadedProvider(providerId) ?: return@withContext emptyList()
        val actionJs = """
            const stRes = await __p.getStreams(${JSONObject.quote(rawPlayUrl)});
            const streams = (stRes && Array.isArray(stRes.streams)) ? stRes.streams : (Array.isArray(stRes) ? stRes : []);
            return JSON.stringify(streams);
        """.trimIndent()

        val rawJson = runCatching {
            withTimeoutOrNull(14_000L) {
                JsProviderRuntime.evaluateProviderAction(
                    loaded = loaded,
                    baseUrlOverride = loaded.baseUrl,
                    actionJs = actionJs,
                    defaultReturn = "[]"
                )
            }
        }.getOrNull().orEmpty()

        JsProviderRuntime.parseStreamsJson(
            rawJson = rawJson,
            providerName = loaded.entry.name,
            defaultReferer = loaded.baseUrl.let { if (it.isNotBlank()) "${it.trimEnd('/')}/" else "" }
        )
    }

    suspend fun resolveByTitle(
        providerId: String = MOVIEBOX_ID,
        queryTitle: String,
        seasonNumber: Int,
        episodeNumber: Int,
        isMovie: Boolean = false
    ): List<AnimeStream> = withContext(Dispatchers.IO) {
        val cleanQ = cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.substringBefore("(").substringBefore("[").trim() }
        if (cleanQ.isBlank()) return@withContext emptyList()
        val loaded = getLoadedProvider(providerId) ?: return@withContext emptyList()
        runCatching {
            withTimeoutOrNull(14_000L) {
                JsProviderRuntime.searchAndResolveStreams(
                    loaded = loaded,
                    queryTitle = cleanQ,
                    seasonNumber = seasonNumber.coerceAtLeast(1),
                    episodeNumber = episodeNumber.coerceAtLeast(1),
                    isMovie = isMovie
                )
            }.orEmpty()
        }.getOrDefault(emptyList())
    }

    suspend fun getHomeItems(
        providerId: String = MOVIEBOX_ID,
        page: Int = 1
    ): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val loaded = getLoadedProvider(providerId) ?: return@withContext emptyList()
        val actionJs = """
            if (typeof __p.getHome !== "function") return "[]";
            const hRes = await __p.getHome($page);
            const collected = [];
            if (hRes && Array.isArray(hRes.sections)) {
              for (let i = 0; i < hRes.sections.length; i++) {
                const sec = hRes.sections[i];
                if (sec && Array.isArray(sec.items)) {
                  for (let j = 0; j < sec.items.length; j++) collected.push(sec.items[j]);
                }
              }
            } else if (hRes && Array.isArray(hRes.items)) {
              for (let i = 0; i < hRes.items.length; i++) collected.push(hRes.items[i]);
            } else if (Array.isArray(hRes)) {
              for (let i = 0; i < hRes.length; i++) collected.push(hRes[i]);
            }
            return JSON.stringify(collected.slice(0, 24));
        """.trimIndent()

        val rawJson = runCatching {
            withTimeoutOrNull(9_000L) {
                JsProviderRuntime.evaluateProviderAction(
                    loaded = loaded,
                    baseUrlOverride = loaded.baseUrl,
                    actionJs = actionJs,
                    defaultReturn = "[]"
                )
            }
        }.getOrNull().orEmpty()

        parseSearchItems(loaded.entry.id, rawJson)
    }

    private fun parseSearchItems(providerId: String, rawJson: String): List<AnimeSaltItem> {
        val arr = runCatching { JSONArray(rawJson) }.getOrNull() ?: return emptyList()
        val out = ArrayList<AnimeSaltItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val rawUrl = obj.optString("url").trim()
            if (rawUrl.isBlank()) continue
            val rawTitle = obj.optString("title", obj.optString("name", "")).trim()
            if (rawTitle.isBlank()) continue
            val cleanTitle = cleanAnimeTitle(rawTitle).ifBlank { rawTitle }
            val poster = obj.optString("posterUrl")
                .ifBlank { obj.optString("poster") }
                .ifBlank { obj.optString("image") }
                .ifBlank { obj.optString("cover") }
                .trim()
            val rawType = obj.optString("type", "").trim().lowercase(Locale.US)
            val mappedType = if (rawType == "movie") "MOVIE" else "SERIES"
            val year = obj.optString("year", "").filter { it.isDigit() }.take(4)
            val id = obj.optString("id", rawUrl).trim().ifBlank { rawUrl }
            out.add(
                AnimeSaltItem(
                    id = id,
                    title = cleanTitle,
                    imageUrl = poster,
                    url = encodeJsUrl(providerId, rawUrl),
                    type = mappedType,
                    year = year,
                    availableLanguages = emptyList()
                )
            )
        }
        return out
    }

    private fun parseDetails(
        providerId: String,
        seriesJsUrl: String,
        rawItemUrl: String,
        rawJson: String
    ): AnimeSaltDetails? {
        if (rawJson.isBlank() || rawJson == "null") return null
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val itemObj = root.optJSONObject("item") ?: root

        val rawTitle = itemObj.optString("title", itemObj.optString("name", "")).trim()
        val title = cleanAnimeTitle(rawTitle).ifBlank { rawTitle.ifBlank { "Untitled" } }
        val poster = itemObj.optString("posterUrl")
            .ifBlank { itemObj.optString("poster") }
            .ifBlank { itemObj.optString("image") }
            .ifBlank { itemObj.optString("cover") }
            .trim()
        val synopsis = itemObj.optString("synopsis")
            .ifBlank { itemObj.optString("description") }
            .ifBlank { itemObj.optString("overview") }
            .trim()
        val year = itemObj.optString("year", "").filter { it.isDigit() }.take(4)
        val duration = itemObj.optString("duration", "").trim()
        val rawType = itemObj.optString("type", "").trim().lowercase(Locale.US)

        val genres = buildList {
            val gArr = itemObj.optJSONArray("genres") ?: root.optJSONArray("genres")
            if (gArr != null) {
                for (i in 0 until gArr.length()) {
                    val g = gArr.optString(i).trim()
                    if (g.isNotBlank()) add(g)
                }
            }
        }

        val epArr = root.optJSONArray("episodes") ?: JSONArray()
        val episodes = mutableListOf<AnimeSaltEpisode>()
        for (i in 0 until epArr.length()) {
            val ep = epArr.optJSONObject(i) ?: continue
            val epRawUrl = ep.optString("url").trim()
            if (epRawUrl.isBlank()) continue
            val seNum = ep.optInt("season", ep.optInt("seasonNumber", 1)).coerceAtLeast(1)
            val epNum = ep.optInt("number", ep.optInt("ep", ep.optInt("episode", i + 1))).coerceAtLeast(1)
            val epTitle = ep.optString("title", ep.optString("name", "Episode $epNum")).trim()
                .ifBlank { "Episode $epNum" }
            val epImg = ep.optString("thumbnailUrl")
                .ifBlank { ep.optString("thumbnail") }
                .ifBlank { ep.optString("image") }
                .ifBlank { poster }
                .trim()
            episodes.add(
                AnimeSaltEpisode(
                    number = epNum.toString(),
                    title = epTitle,
                    url = encodeJsUrl(providerId, epRawUrl),
                    imageUrl = epImg,
                    seasonNumber = seNum
                )
            )
        }

        val isMovie = rawType == "movie" && episodes.size <= 1
        if (episodes.isEmpty()) {
            val itemPlayUrl = itemObj.optString("url").trim().ifBlank { rawItemUrl }
            episodes.add(
                AnimeSaltEpisode(
                    number = "1",
                    title = if (isMovie) "Full Movie" else "Episode 1",
                    url = encodeJsUrl(providerId, itemPlayUrl),
                    imageUrl = poster,
                    seasonNumber = 1
                )
            )
        }

        val availableSeasons = if (isMovie) {
            listOf(1)
        } else {
            episodes.map { it.seasonNumber.coerceAtLeast(1) }.distinct().sorted().ifEmpty { listOf(1) }
        }

        val id = itemObj.optString("id", rawItemUrl).trim().ifBlank { rawItemUrl }
        return AnimeSaltDetails(
            id = id,
            title = title,
            imageUrl = poster,
            synopsis = synopsis,
            type = if (isMovie) "MOVIE" else "SERIES",
            year = year,
            duration = duration,
            genres = genres,
            languages = emptyList(),
            totalSeasons = availableSeasons.size,
            totalEpisodes = episodes.size,
            episodes = episodes,
            availableSeasons = availableSeasons,
            relatedItems = emptyList(),
            seriesUrl = seriesJsUrl,
            postId = id
        )
    }
}
