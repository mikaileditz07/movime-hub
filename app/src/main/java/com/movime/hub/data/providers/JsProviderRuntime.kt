package com.movime.hub.data.providers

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
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Isolated QuickJS execution engine running off the main thread (`Dispatchers.IO`).
 * Binds only minimal HTTP/URL helpers compatible with the provider script contract
 * and enforces tight per-call timeouts and coroutine cancellation.
 */
object JsProviderRuntime {

    private const val MAX_MEMORY_BYTES = 32L * 1024L * 1024L
    private const val MAX_STACK_BYTES = 1L * 1024L * 1024L
    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024

    private val scriptHttpClient = AnimeStreamResolver.ipv4HttpClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .callTimeout(7, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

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
        val baseOverrideJs = if (baseUrlOverride.isNotBlank()) {
            "var BASE_URL_OVERRIDE = ${JSONObject.quote(baseUrlOverride)};\n"
        } else {
            ""
        }

        val runnerScript = """
            $baseOverrideJs
            ${loaded.scriptSource}

            (async function() {
              if (typeof provider === "undefined" || !provider) return "[]";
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
                  sRes = await provider.search(queries[qi], 1);
                } catch (e) {
                  sRes = null;
                }
                const items = (sRes && Array.isArray(sRes.items)) ? sRes.items : [];
                for (let j = 0; j < items.length; j++) {
                  const it = items[j];
                  if (!it || !it.url) continue;
                  const sc = Math.max(
                    scoreTitle(targetQuery, it.title || it.name || ""),
                    scoreTitle(queries[qi], it.title || it.name || "")
                  );
                  if (sc > bestScore) {
                    bestScore = sc;
                    bestItem = it;
                  }
                }
                if (bestScore >= 75) break;
              }

              if (!bestItem || bestScore < 45) return "[]";

              let details = null;
              try {
                details = await provider.getDetails(bestItem.url);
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
                stRes = await provider.getStreams(playUrl);
              } catch (e) {
                return "[]";
              }
              const streams = (stRes && Array.isArray(stRes.streams)) ? stRes.streams : [];
              return JSON.stringify(streams);
            })();
        """.trimIndent()

        val rawJson = quickJs(Dispatchers.IO) {
            memoryLimit = MAX_MEMORY_BYTES
            maxStackSize = MAX_STACK_BYTES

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
                function("resolveUrl") { args ->
                    val base = args.getOrNull(0)?.toString().orEmpty()
                    val rel = args.getOrNull(1)?.toString().orEmpty()
                    resolveUrlSafe(base, rel)
                }
                function("log") { _ ->
                    // Intentionally silent in production UI
                    Unit
                }
            }

            evaluate<String>(runnerScript)
        }

        return parseStreamsJson(
            rawJson = rawJson,
            providerName = loaded.entry.name,
            defaultReferer = baseUrlOverride.ifBlank { loaded.baseUrl }.let {
                if (it.isNotBlank()) "${it.trimEnd('/')}/" else ""
            }
        )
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
            return@withContext JSONObject()
                .put("status", 0)
                .put("ok", false)
                .put("url", url)
                .put("body", "")
                .put("headers", JSONObject())
                .toString()
        }

        runCatching {
            val reqBuilder = Request.Builder().url(url)
            var contentType: String? = null
            var hasUa = false

            if (headersJson.isNotBlank()) {
                val hdrObj = JSONObject(headersJson)
                val keys = hdrObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = hdrObj.optString(k, "")
                    if (k.isBlank() || v.isBlank()) continue
                    if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
                    if (k.equals("Content-Type", ignoreCase = true)) contentType = v
                    reqBuilder.header(k, v)
                }
            }
            if (!hasUa) {
                reqBuilder.header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
            }

            if (method == "POST") {
                val mediaType = (contentType ?: "application/x-www-form-urlencoded; charset=UTF-8")
                    .toMediaTypeOrNull()
                reqBuilder.post((body ?: "").toRequestBody(mediaType))
            } else {
                reqBuilder.get()
            }

            scriptHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val respHeaders = JSONObject()
                for (name in resp.headers.names()) {
                    resp.header(name)?.let { respHeaders.put(name, it) }
                }
                val source = resp.body?.source()
                val text = if (source != null) {
                    source.request(MAX_RESPONSE_BYTES.toLong())
                    val readLen = minOf(MAX_RESPONSE_BYTES.toLong(), source.buffer.size)
                    source.buffer.readUtf8(readLen)
                } else {
                    ""
                }
                JSONObject()
                    .put("status", resp.code)
                    .put("ok", resp.isSuccessful)
                    .put("url", resp.request.url.toString().ifBlank { url })
                    .put("body", text)
                    .put("headers", respHeaders)
                    .toString()
            }
        }.getOrElse {
            JSONObject()
                .put("status", 0)
                .put("ok", false)
                .put("url", url)
                .put("body", "")
                .put("headers", JSONObject())
                .toString()
        }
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

    private fun parseStreamsJson(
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
            val isDirectVideo = lowerUrl.contains(".m3u8") ||
                lowerUrl.contains(".mp4") ||
                lowerUrl.contains(".mkv") ||
                lowerUrl.contains(".webm") ||
                lowerUrl.contains(".mpd") ||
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
                    subtitles = subtitles
                )
            )
        }
        return results
    }
}
