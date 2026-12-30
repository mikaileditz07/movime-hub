package com.movime.hub.data.providers

import android.util.Base64
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.quickJs
import com.movime.hub.data.anime.AnimeStreamResolver
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamType
import com.movime.hub.model.AnimeSubtitleTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Embedded QuickJS execution engine modeled after GalxPlay's QuickJsProviderRuntime + GalxHostBridge.
 * Runs off the main thread (`Dispatchers.IO`) with:
 *  - Serialized runtimeMutex (matching GalxPlay) to prevent native QuickJS memory races
 *  - Cancellable OkHttp calls + HTTP/1.1 fallback on HTTP 103 / PROTOCOL_ERROR / stream reset
 *  - 5 MB UTF-8 streaming body reader
 *  - Lowercase merged response headers (preserving multi-value `set-cookie`)
 *  - Preserves provider-specified Accept header (fixes MovieBox JSON API responses)
 *  - Full host bridge (`httpGet`, `httpPost`, `htmlSelect`, `base64Decode/Encode`, `resolveUrl`, `kvStore`, `console`)
 *  - Automatic `BASE_URL_OVERRIDE` + `module.exports` + `__p.meta.baseUrl` support
 */
object JsProviderRuntime {

    private const val MAX_MEMORY_BYTES = 48L * 1024L * 1024L
    private const val MAX_STACK_BYTES = 1L * 1024L * 1024L
    private const val MAX_RESPONSE_BYTES = 5 * 1024 * 1024
    private val runtimeMutex = Mutex()

    // Per-provider in-memory KV store (caches MovieBox crypto sessions & tokens across calls)
    private val kvStorage = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()

    private val scriptHttpClient: OkHttpClient = AnimeStreamResolver.ipv4HttpClient.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val http1FallbackClient: OkHttpClient by lazy {
        scriptHttpClient.newBuilder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .build()
    }

    suspend fun searchAndResolveStreams(
        loaded: JsLoadedProvider,
        queryTitle: String,
        seasonNumber: Int,
        episodeNumber: Int,
        isMovie: Boolean,
        altTitles: List<String> = emptyList()
    ): List<AnimeStream> = withContext(Dispatchers.IO) {
        val cleanQuery = queryTitle.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()

        val candidates = buildList {
            if (loaded.baseUrl.isNotBlank()) add(loaded.baseUrl)
            loaded.fallbackBaseUrls.forEach { if (it !in this) add(it) }
            if (isEmpty()) add("")
        }

        for (baseOverride in candidates) {
            val streams = try {
                runInsideQuickJs(
                    loaded = loaded,
                    baseUrlOverride = baseOverride,
                    queryTitle = cleanQuery,
                    seasonNumber = seasonNumber.coerceAtLeast(1),
                    episodeNumber = episodeNumber.coerceAtLeast(1),
                    isMovie = isMovie,
                    altTitles = altTitles
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                emptyList()
            }
            if (streams.isNotEmpty()) {
                return@withContext streams
            }
        }
        emptyList()
    }

    private suspend fun runInsideQuickJs(
        loaded: JsLoadedProvider,
        baseUrlOverride: String,
        queryTitle: String,
        seasonNumber: Int,
        episodeNumber: Int,
        isMovie: Boolean,
        altTitles: List<String>
    ): List<AnimeStream> {
        val queryJson = JSONObject.quote(queryTitle)
        val altJson = JSONArray(altTitles.distinct().take(4)).toString()
        val actionJs = """
            const targetQuery = $queryJson;
            const altList = $altJson;
            const wantSeason = $seasonNumber;
            const wantEp = $episodeNumber;
            const wantMovie = ${if (isMovie) "true" else "false"};

            function norm(s) {
              return String(s || "").toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
            }

            function scoreTitle(query, candidate) {
              const q = norm(query);
              const c = norm(candidate);
              if (!q || !c) return 0;
              if (q === c) return 100;
              if (c.indexOf(q) !== -1 || q.indexOf(c) !== -1) return 85;
              const qt = q.split(/\s+/).filter(Boolean);
              const ct = c.split(/\s+/).filter(Boolean);
              if (!qt.length || !ct.length) return 0;
              let hits = 0;
              for (let i = 0; i < qt.length; i++) {
                if (ct.indexOf(qt[i]) !== -1) hits++;
              }
              return Math.round((hits / qt.length) * 80);
            }

            const queries = [targetQuery];
            for (let i = 0; i < altList.length; i++) {
              if (altList[i] && queries.indexOf(altList[i]) === -1) queries.push(altList[i]);
            }

            let bestItem = null;
            let bestScore = 0;

            for (let qi = 0; qi < Math.min(2, queries.length); qi++) {
              let sRes = null;
              try {
                sRes = await __p.search(queries[qi], 1);
              } catch (e) {
                sRes = null;
              }
              const items = (sRes && Array.isArray(sRes.items)) ? sRes.items : (Array.isArray(sRes) ? sRes : []);
              for (let j = 0; j < items.length; j++) {
                const it = items[j];
                if (!it || !it.url) continue;
                const baseSc = Math.max(
                  scoreTitle(targetQuery, it.title || it.name || ""),
                  scoreTitle(queries[qi], it.title || it.name || "")
                );
                const itType = String(it.type || "").toLowerCase();
                const typeBonus = (wantMovie && itType === "movie") || (!wantMovie && itType && itType !== "movie") ? 10 : 0;
                const sc = baseSc + typeBonus;
                if (sc > bestScore) {
                  bestScore = sc;
                  bestItem = it;
                }
              }
              if (bestScore >= 85) break;
            }

            if (!bestItem || bestScore < 45) return "[]";

            let details = null;
            try {
              details = await __p.getDetails(bestItem.url);
            } catch (e) {
              return "[]";
            }
            if (!details) return "[]";

            const eps = Array.isArray(details.episodes) ? details.episodes : [];
            let playUrl = "";
            if (wantMovie || eps.length === 0) {
              playUrl = (details.item && details.item.url) ? details.item.url : (eps[0] ? eps[0].url : bestItem.url);
            } else {
              let match = null;
              for (let i = 0; i < eps.length; i++) {
                const ep = eps[i];
                if (!ep || !ep.url) continue;
                const sn = Number(ep.seasonNumber || ep.season || 1);
                const en = Number(ep.number || ep.ep || ep.episode || (i + 1));
                if (sn === wantSeason && en === wantEp) {
                  match = ep;
                  break;
                }
              }
              if (!match) {
                for (let i = 0; i < eps.length; i++) {
                  const ep = eps[i];
                  if (!ep || !ep.url) continue;
                  const en = Number(ep.number || ep.ep || ep.episode || (i + 1));
                  if (en === wantEp) {
                    match = ep;
                    break;
                  }
                }
              }
              playUrl = (match && match.url) ? match.url : (eps[0] && eps[0].url ? eps[0].url : "");
            }

            if (!playUrl) return "[]";

            let stRes = null;
            try {
              stRes = await __p.getStreams(playUrl);
            } catch (e) {
              return "[]";
            }
            const streams = (stRes && Array.isArray(stRes.streams)) ? stRes.streams : (Array.isArray(stRes) ? stRes : []);
            return JSON.stringify(streams);
        """.trimIndent()

        val rawJson = evaluateProviderAction(
            loaded = loaded,
            baseUrlOverride = baseUrlOverride,
            actionJs = actionJs,
            defaultReturn = "[]"
        )

        return parseStreamsJson(
            rawJson = rawJson,
            providerName = loaded.entry.name,
            defaultReferer = baseUrlOverride.ifBlank { loaded.baseUrl }.let {
                if (it.isNotBlank()) "${it.trimEnd('/')}/" else ""
            }
        )
    }

    internal suspend fun evaluateProviderAction(
        loaded: JsLoadedProvider,
        baseUrlOverride: String = loaded.baseUrl,
        actionJs: String,
        defaultReturn: String = "null"
    ): String {
        val baseOverrideLiteral = JSONObject.quote(baseUrlOverride.trim())
        val activeProviderId = java.util.concurrent.atomic.AtomicReference(loaded.entry.id)

        fun kvMap(): ConcurrentHashMap<String, String> =
            kvStorage.getOrPut(activeProviderId.get()) { ConcurrentHashMap() }

        var capturedJson: String? = null
        var capturedError: String? = null

        val runnerScript = """
            try {
              const __galxOut = await (async () => {
                const module = { exports: {} };
                const exports = module.exports;
                const BASE_URL_OVERRIDE = $baseOverrideLiteral;
                const kvStore = {
                  async get(k) {
                    const r = host.kvGetRaw(String(k || ""));
                    if (!r || r.charAt(0) !== "1") return undefined;
                    const payload = r.slice(2);
                    try { return JSON.parse(payload); } catch (_) { return payload; }
                  },
                  async set(k, v) {
                    if (v === undefined) return host.kvDelete(String(k || "")) === "1";
                    return host.kvSetRaw(String(k || ""), JSON.stringify(v)) === "1";
                  },
                  async delete(k) { return host.kvDelete(String(k || "")) === "1"; },
                  async keys() { try { return JSON.parse(host.kvKeysJson()); } catch (_) { return []; } },
                  async clear() { return host.kvClear() === "1"; }
                };
                ${loaded.scriptSource}
                const __p = (typeof provider !== "undefined"
                  ? provider
                  : (typeof globalThis.provider !== "undefined" ? globalThis.provider : module.exports));
                if (!__p || typeof __p !== "object") {
                  return ${JSONObject.quote(defaultReturn)};
                }
                if (__p.meta && typeof __p.meta === "object" && __p.meta.id) {
                  host.setProviderId(String(__p.meta.id));
                }
                if (BASE_URL_OVERRIDE && __p.meta && typeof __p.meta === "object") {
                  __p.meta = Object.assign({}, __p.meta, { baseUrl: BASE_URL_OVERRIDE });
                }
                $actionJs
              })();
              __galxResolve(__galxOut);
              __galxOut;
            } catch (__err) {
              __galxError(String(__err && __err.message ? __err.message : __err));
              ${JSONObject.quote(defaultReturn)};
            }
        """.trimIndent()

        val evalOut = runtimeMutex.withLock {
            withTimeout(14_000L) {
                quickJs(Dispatchers.IO) {
            memoryLimit = MAX_MEMORY_BYTES
            maxStackSize = MAX_STACK_BYTES

            define("console") {
                function("log") { _ -> Unit }
                function("warn") { _ -> Unit }
                function("error") { _ -> Unit }
            }

            define("host") {
                asyncFunction("httpGet") { args ->
                    val url = args.getOrNull(0)?.toString().orEmpty()
                    val headersJson = args.getOrNull(1)?.toString().orEmpty()
                    executeHttp(method = "GET", url = url, body = null, headersJson = headersJson)
                }
                asyncFunction("httpPost") { args ->
                    val url = args.getOrNull(0)?.toString().orEmpty()
                    val body = args.getOrNull(1)?.toString().orEmpty()
                    val headersJson = args.getOrNull(2)?.toString().orEmpty()
                    executeHttp(method = "POST", url = url, body = body, headersJson = headersJson)
                }
                function("htmlSelect") { args ->
                    val html = args.getOrNull(0)?.toString().orEmpty()
                    val selector = args.getOrNull(1)?.toString().orEmpty()
                    val base = args.getOrNull(2)?.toString().orEmpty()
                    htmlSelectJson(html, selector, base)
                }
                function("base64Decode") { args ->
                    val raw = args.getOrNull(0)?.toString().orEmpty()
                    runCatching {
                        String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8)
                    }.getOrDefault("")
                }
                function("base64Encode") { args ->
                    val raw = args.getOrNull(0)?.toString().orEmpty()
                    runCatching {
                        Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    }.getOrDefault("")
                }
                function("resolveUrl") { args ->
                    val base = args.getOrNull(0)?.toString().orEmpty()
                    val rel = args.getOrNull(1)?.toString().orEmpty()
                    resolveUrlSafe(base, rel)
                }
                function("log") { _ -> Unit }
                function("setProviderId") { args ->
                    val pid = args.getOrNull(0)?.toString()?.trim().orEmpty()
                    if (pid.isNotBlank()) activeProviderId.set(pid)
                    Unit
                }
                function("kvGetRaw") { args ->
                    val key = args.getOrNull(0)?.toString().orEmpty()
                    val value = kvMap()[key]
                    if (value != null) "1:$value" else "0:"
                }
                function("kvSetRaw") { args ->
                    val key = args.getOrNull(0)?.toString().orEmpty()
                    val value = args.getOrNull(1)?.toString().orEmpty()
                    if (key.isNotBlank()) {
                        kvMap()[key] = value
                        "1"
                    } else "0"
                }
                function("kvDelete") { args ->
                    val key = args.getOrNull(0)?.toString().orEmpty()
                    if (kvMap().remove(key) != null) "1" else "0"
                }
                function("kvKeysJson") { _ ->
                    JSONArray(kvMap().keys.toList()).toString()
                }
                function("kvClear") { _ ->
                    kvMap().clear()
                    "1"
                }
            }

            function("__galxResolve") { args ->
                capturedJson = args.getOrNull(0)?.toString()
            }
            function("__galxError") { args ->
                capturedError = args.getOrNull(0)?.toString()
            }

            evaluate<Any?>(runnerScript)
                }
            }
        }

        if (!capturedError.isNullOrBlank()) {
            return defaultReturn
        }
        return capturedJson ?: (evalOut as? String).orEmpty().ifBlank { defaultReturn }
    }

    private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) {
                    cont.resumeWith(Result.success(response))
                } else {
                    response.close()
                }
            }
        })
    }

    private suspend fun executeHttp(
        method: String,
        url: String,
        body: String?,
        headersJson: String
    ): String = withContext(Dispatchers.IO) {
        if (!url.startsWith("http://", ignoreCase = true) &&
            !url.startsWith("https://", ignoreCase = true)
        ) {
            return@withContext emptyHttpResult(url)
        }

        try {
            val reqBuilder = Request.Builder().url(url)
            var contentType: String? = null
            var hasUa = false
            var hasAccept = false

            if (headersJson.isNotBlank()) {
                val hdrObj = runCatching { JSONObject(headersJson) }.getOrNull()
                if (hdrObj != null) {
                    val keys = hdrObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next().trim()
                        val v = hdrObj.optString(k, "")
                        if (k.isBlank() || v.isBlank() || k.equals("Host", ignoreCase = true)) continue
                        if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
                        if (k.equals("Accept", ignoreCase = true)) hasAccept = true
                        if (k.equals("Content-Type", ignoreCase = true)) contentType = v
                        reqBuilder.header(k, v)
                    }
                }
            }
            if (!hasUa) {
                reqBuilder.header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
            }
            if (!hasAccept) {
                reqBuilder.header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
            }

            if (method == "POST") {
                val mediaType = (contentType ?: "application/x-www-form-urlencoded; charset=UTF-8")
                    .toMediaTypeOrNull()
                reqBuilder.post((body ?: "").toRequestBody(mediaType))
            } else {
                reqBuilder.get()
            }

            val req = reqBuilder.build()

            suspend fun runWith(client: OkHttpClient): String {
                return client.newCall(req).awaitResponse().use { resp ->
                    val bodyStream = resp.body?.byteStream()
                    val text = if (bodyStream != null) {
                        readLimitedUtf8(bodyStream, MAX_RESPONSE_BYTES)
                    } else ""
                    val mergedHeaders = JSONObject()
                    val rawHeaders = resp.headers
                    val seen = LinkedHashMap<String, String>()
                    for (i in 0 until rawHeaders.size) {
                        val name = rawHeaders.name(i).lowercase(Locale.US)
                        val value = rawHeaders.value(i)
                        val existing = seen[name]
                        seen[name] = if (existing == null) value else "$existing; $value"
                    }
                    seen.forEach { (k, v) -> mergedHeaders.put(k, v) }
                    JSONObject()
                        .put("status", resp.code)
                        .put("ok", resp.isSuccessful)
                        .put("url", resp.request.url.toString().ifBlank { url })
                        .put("body", text)
                        .put("headers", mergedHeaders)
                        .toString()
                }
            }

            try {
                val first = runWith(scriptHttpClient)
                val status = runCatching { JSONObject(first).optInt("status", 200) }.getOrDefault(200)
                if (status in 100..199) runWith(http1FallbackClient) else first
            } catch (e: IOException) {
                val msg = e.message.orEmpty()
                if (msg.contains("103") ||
                    msg.contains("PROTOCOL_ERROR", ignoreCase = true) ||
                    msg.contains("stream was reset", ignoreCase = true)
                ) {
                    runWith(http1FallbackClient)
                } else {
                    emptyHttpResult(url)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyHttpResult(url)
        }
    }

    private fun readLimitedUtf8(stream: InputStream, limitBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < limitBytes) {
            val toRead = minOf(buf.size, limitBytes - total)
            val n = stream.read(buf, 0, toRead)
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun emptyHttpResult(url: String): String {
        return JSONObject()
            .put("status", 0)
            .put("ok", false)
            .put("url", url)
            .put("body", "")
            .put("headers", JSONObject())
            .toString()
    }

    private fun htmlSelectJson(html: String, selector: String, baseUrl: String): String {
        if (html.isBlank() || selector.isBlank()) return "[]"
        return runCatching {
            val doc = Jsoup.parse(html, baseUrl)
            val arr = JSONArray()
            doc.select(selector).forEach { el ->
                val attrs = JSONObject()
                el.attributes().forEach { a -> attrs.put(a.key, a.value) }
                arr.put(
                    JSONObject()
                        .put("text", el.text())
                        .put("html", el.html())
                        .put("outerHtml", el.outerHtml())
                        .put("attrs", attrs)
                        .put("href", el.absUrl("href").ifBlank { el.attr("href") })
                        .put("src", el.absUrl("src").ifBlank { el.attr("src") })
                )
            }
            arr.toString()
        }.getOrDefault("[]")
    }

    private fun resolveUrlSafe(base: String, relative: String): String {
        val raw = relative.trim()
        if (raw.isEmpty()) return ""
        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            return raw
        }
        if (raw.startsWith("//")) return "https:$raw"
        return runCatching {
            URL(URL(base.ifBlank { return raw }), raw).toString()
        }.getOrDefault(raw)
    }

    internal fun parseStreamsJson(
        rawJson: String,
        providerName: String,
        defaultReferer: String
    ): List<AnimeStream> {
        if (rawJson.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(rawJson) }.getOrNull() ?: return emptyList()
        val cleanName = providerName.trim().ifBlank { "Auto" }
        val seen = HashSet<String>()
        val results = mutableListOf<AnimeStream>()

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val url = obj.optString("url").trim()
            if (!url.startsWith("http://", ignoreCase = true) &&
                !url.startsWith("https://", ignoreCase = true)
            ) {
                continue
            }
            if (!seen.add(url)) continue

            val lowerUrl = url.lowercase(Locale.US)
            val rawQualityLower = obj.optString("quality").lowercase(Locale.US)
            val isDirectVideo = lowerUrl.contains(".m3u8") ||
                lowerUrl.contains(".mp4") ||
                lowerUrl.contains(".mkv") ||
                lowerUrl.contains(".webm") ||
                lowerUrl.contains(".mpd") ||
                lowerUrl.contains("/hls/") ||
                lowerUrl.contains("/dash/") ||
                rawQualityLower.contains("(mp4)") ||
                rawQualityLower.contains("(hls)") ||
                rawQualityLower.contains("(dash)") ||
                obj.optBoolean("isHls", false) ||
                AnimeStreamResolver.isDirectVideoStreamUrl(url)
            if (!isDirectVideo) continue

            val isHls = obj.optBoolean("isHls", false) ||
                lowerUrl.contains(".m3u8") ||
                lowerUrl.contains("/hls/") ||
                lowerUrl.contains("master.txt")

            val headersMap = LinkedHashMap<String, String>()
            val hdrObj = obj.optJSONObject("headers")
            if (hdrObj != null) {
                val keys = hdrObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = hdrObj.optString(k, "").trim()
                    if (k.isNotBlank() && v.isNotBlank()) {
                        headersMap[k] = v
                    }
                }
            }
            val referer = headersMap.entries
                .firstOrNull { it.key.equals("Referer", ignoreCase = true) }
                ?.value
                ?.ifBlank { defaultReferer }
                ?: defaultReferer
            if (referer.isNotBlank() && headersMap.keys.none { it.equals("Referer", ignoreCase = true) }) {
                headersMap["Referer"] = referer
            }
            val userAgent = headersMap.entries
                .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                ?.value
                ?.ifBlank { AnimeStreamResolver.MOBILE_USER_AGENT }
                ?: AnimeStreamResolver.MOBILE_USER_AGENT
            if (headersMap.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                headersMap["User-Agent"] = userAgent
            }

            val audioLangs = buildList {
                val lArr = obj.optJSONArray("audioLanguages")
                if (lArr != null) {
                    for (j in 0 until lArr.length()) {
                        val lang = lArr.optString(j).trim()
                        if (lang.isNotBlank() && lang !in this) add(lang)
                    }
                }
            }

            val subtitles = buildList {
                val sArr = obj.optJSONArray("subtitles")
                val seenSubs = HashSet<String>()
                if (sArr != null) {
                    for (j in 0 until sArr.length()) {
                        val sObj = sArr.optJSONObject(j) ?: continue
                        val subUrl = sObj.optString("url").trim()
                        if (!subUrl.startsWith("http", ignoreCase = true) || !seenSubs.add(subUrl)) continue
                        val label = sObj.optString("label").trim().ifBlank {
                            sObj.optString("language").trim().ifBlank { "English" }
                        }
                        val lang = sObj.optString("lang").trim()
                            .ifBlank { sObj.optString("language").trim() }
                            .ifBlank { "en" }
                        val mime = sObj.optString("mimeType").trim()
                        add(
                            AnimeSubtitleTrack(
                                url = subUrl,
                                label = label,
                                language = lang,
                                mimeType = mime
                            )
                        )
                    }
                }
            }

            val quality = obj.optString("quality").trim()
            val sizeBytes = when {
                obj.optLong("sizeBytes", 0L) > 0L -> obj.optLong("sizeBytes", 0L)
                obj.optLong("size", 0L) > 0L -> obj.optLong("size", 0L)
                else -> obj.optString("size", "").trim().toLongOrNull() ?: 0L
            }
            val label = if (quality.isNotBlank() && !quality.equals("auto", ignoreCase = true)) {
                "$cleanName • $quality"
            } else {
                cleanName
            }

            results.add(
                AnimeStream(
                    label = label,
                    langs = audioLangs,
                    url = url,
                    type = AnimeStreamType.VIDEO,
                    kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                    refererUrl = referer,
                    userAgent = userAgent,
                    sourceName = cleanName,
                    headers = headersMap,
                    qualityLabel = quality,
                    subtitles = subtitles,
                    sizeBytes = sizeBytes
                )
            )
        }
        return results
    }
}
