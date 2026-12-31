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
        altTitles: List<String> = emptyList(),
        expectedYear: String = "",
        expectedRuntimeMin: Int = 0,
        imdbId: String = "",
        tmdbId: String = "",
        expectedIsAnimation: Boolean = false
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
                    altTitles = altTitles,
                    expectedYear = expectedYear.filter { it.isDigit() }.take(4),
                    expectedRuntimeMin = expectedRuntimeMin.coerceAtLeast(0),
                    imdbId = imdbId.trim(),
                    tmdbId = tmdbId.trim(),
                    expectedIsAnimation = expectedIsAnimation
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
        altTitles: List<String>,
        expectedYear: String = "",
        expectedRuntimeMin: Int = 0,
        imdbId: String = "",
        tmdbId: String = "",
        expectedIsAnimation: Boolean = false
    ): List<AnimeStream> {
        val queryJson = JSONObject.quote(queryTitle)
        val altJson = JSONArray(
            buildList {
                add(queryTitle)
                val stripped = queryTitle.replace(Regex("""[:\-–—]"""), " ").replace(Regex("""\s+"""), " ").trim()
                if (stripped.isNotBlank()) add(stripped)
                altTitles.forEach { if (it.isNotBlank()) add(it.trim()) }
            }.distinctBy { it.lowercase(Locale.US) }.take(5)
        ).toString()
        val yearJson = JSONObject.quote(expectedYear)
        val imdbJson = JSONObject.quote(imdbId)
        val tmdbJson = JSONObject.quote(tmdbId)
        val actionJs = """
            const targetQuery = $queryJson;
            const altList = $altJson;
            const wantSeason = $seasonNumber;
            const wantEp = $episodeNumber;
            const wantMovie = ${if (isMovie) "true" else "false"};
            const wantYearStr = $yearJson;
            const wantYear = wantYearStr && /^\d{4}$/.test(wantYearStr) ? parseInt(wantYearStr, 10) : 0;
            const wantRuntimeMin = $expectedRuntimeMin;
            const wantImdb = String($imdbJson || "").trim().toLowerCase();
            const wantTmdb = String($tmdbJson || "").trim();
            const wantIsAnim = ${if (expectedIsAnimation) "true" else "false"};
            const providerId = String((__p && __p.meta && __p.meta.id) || "").toLowerCase();

            const NOISE_RE = /\b(hindi\s*dubbed|hindi|english|bengali|bangla|tamil|telugu|malayalam|kannada|season\s*\d+|s\d{1,2}|episode\s*\d+|ep\s*\d+|full\s*movie|watch\s*online|download|dual\s*audio|multi\s*audio|multi|org|esubs?|msubs?|web[\s\-]*dl|webrip|bluray|brrip|hdrip|hdtc|hdts|camrip|cam|pre[\s\-]*dvd|dvdscr|x264|x265|hevc|10bit|aac|av1|ddp?5\.1|480p|720p|1080p|2160p|4k|hd|fhd|imax|uncut|extended|remastered|hq|v[1-9])\b/gi;
            const BAD_MOVIE_RE = /\b(cartoon|animated|lego|motion\s*comic|parody|spoof|trailer|teaser|clip|promo|recap|behind\s*the\s*scenes|making\s*of|featurette|preview|short\s*film|avengers\s*assemble|super\s*hero\s*squad|chhota\s*bheem)\b/i;

            function extractYear(raw) {
              const m = String(raw || "").match(/\b(19\d{2}|20\d{2})\b/);
              return m ? parseInt(m[1], 10) : 0;
            }

            function stripYears(s) {
              return String(s || "").replace(/\b(19\d{2}|20\d{2})\b/g, " ");
            }

            function normTitle(s) {
              return stripYears(
                String(s || "")
                  .replace(/\[[^\]]*\]/g, " ")
                  .replace(/\([^)]*\)/g, " ")
                  .replace(NOISE_RE, " ")
              )
                .toLowerCase()
                .replace(/[^a-z0-9]+/g, " ")
                .trim();
            }

            function parseDurationMinutes(raw) {
              if (raw === null || raw === undefined) return 0;
              if (typeof raw === "number") {
                if (raw > 500) return Math.round(raw / 60); // seconds
                return raw > 0 ? Math.round(raw) : 0;
              }
              const s = String(raw || "").toLowerCase().trim();
              if (!s) return 0;
              const hm = s.match(/(\d+)\s*h(?:ours?|rs?)?\s*(\d+)?\s*m?/);
              if (hm) {
                return (parseInt(hm[1], 10) || 0) * 60 + (parseInt(hm[2], 10) || 0);
              }
              const mm = s.match(/(\d+)\s*(?:min|mins|minute|minutes|m)\b/);
              if (mm) return parseInt(mm[1], 10) || 0;
              const num = parseInt(s, 10);
              if (!isNaN(num)) {
                if (num > 500) return Math.round(num / 60);
                if (num > 0) return num;
              }
              return 0;
            }

            function hasAnimationGenre(obj) {
              if (!obj) return false;
              const g = obj.genres || obj.genre;
              if (Array.isArray(g)) {
                for (let i = 0; i < g.length; i++) {
                  const gs = String(g[i] || "").toLowerCase();
                  if (gs.indexOf("animation") !== -1 || gs.indexOf("cartoon") !== -1 || gs === "anime") return true;
                }
              } else if (typeof g === "string") {
                const gs = g.toLowerCase();
                if (gs.indexOf("animation") !== -1 || gs.indexOf("cartoon") !== -1 || gs.indexOf("anime") !== -1) return true;
              }
              return false;
            }

            function getSeqTokens(tokens) {
              const out = [];
              for (let i = 0; i < tokens.length; i++) {
                const t = tokens[i];
                if (/^\d+$/.test(t) || t === "ii" || t === "iii" || t === "iv" || t === "v") {
                  out.push(t);
                }
              }
              return out.join(",");
            }

            function scoreCandidate(it, queries) {
              if (!it || !it.url) return -1;
              const rawTitle = String(it.title || it.name || "");
              const rawUrl = String(it.url || "").toLowerCase();
              const rawId = String(it.id || "").toLowerCase();

              // Direct IMDB/TMDB ID match wins immediately
              if (wantImdb && (rawId.indexOf(wantImdb) !== -1 || rawUrl.indexOf(wantImdb) !== -1)) {
                return 500;
              }
              if (wantTmdb && (rawId === wantTmdb || rawId === ("movie_" + wantTmdb) || rawId === ("tv_" + wantTmdb) || rawUrl.indexOf("/" + wantTmdb) !== -1)) {
                return 500;
              }

              const itType = String(it.type || "").toLowerCase();
              const isCandSeries = itType === "series" || itType === "tv" || itType === "show" || itType === "anime_series" || itType === "episode" || itType === "season";
              const isCandMovie = itType === "movie" || itType === "film";
              if (wantMovie && isCandSeries) return -1;
              if (!wantMovie && isCandMovie) return -1;

              // Reject obvious cartoon/short/trailer titles for live-action movie queries
              if (wantMovie && !wantIsAnim && BAD_MOVIE_RE.test(rawTitle)) return -1;

              // Strict year check (±1 year tolerance when both years are known)
              const candYear = extractYear(it.year) || extractYear(rawTitle);
              let yearScore = 0;
              if (wantYear > 0 && candYear > 0) {
                const diff = Math.abs(candYear - wantYear);
                if (diff > 1) return -1;
                yearScore = diff === 0 ? 40 : 22;
              }

              const cNorm = normTitle(rawTitle);
              if (!cNorm) return -1;
              const ct = cNorm.split(/\s+/).filter(Boolean);
              const cSeq = getSeqTokens(ct);

              let bestTitleScore = -1;
              for (let qi = 0; qi < queries.length; qi++) {
                const qNorm = normTitle(queries[qi]);
                if (!qNorm) continue;
                if (cNorm === qNorm) {
                  bestTitleScore = Math.max(bestTitleScore, 120);
                  continue;
                }
                const qt = qNorm.split(/\s+/).filter(Boolean);
                const qSeq = getSeqTokens(qt);
                // Reject sequel/part number mismatch (e.g. "Dune" vs "Dune 2")
                if (qSeq !== cSeq) continue;

                // Require EVERY significant query token to appear in the candidate title
                const sigQ = qt.filter(function (w) { return w.length >= 2 || /^\d+$/.test(w); });
                if (!sigQ.length) continue;
                let hits = 0;
                for (let k = 0; k < sigQ.length; k++) {
                  if (ct.indexOf(sigQ[k]) !== -1) hits++;
                }
                if (hits < sigQ.length) continue;

                // Reject heavily padded unrelated titles
                const extraWords = ct.length - qt.length;
                if (extraWords > 5 && cNorm.indexOf(qNorm) !== 0) continue;

                if (cNorm.indexOf(qNorm) === 0 && extraWords <= 3) {
                  bestTitleScore = Math.max(bestTitleScore, 95 - (extraWords * 4));
                } else {
                  bestTitleScore = Math.max(bestTitleScore, 82 - Math.max(0, extraWords) * 4);
                }
              }

              if (bestTitleScore < 68) return -1;
              const typeBonus = (wantMovie && isCandMovie) || (!wantMovie && isCandSeries) ? 10 : 0;
              return bestTitleScore + yearScore + typeBonus;
            }

            async function tryDetailsAndStreams(itemUrl, itemObj) {
              let details = null;
              try {
                details = await __p.getDetails(itemUrl);
              } catch (e) {
                return null;
              }
              if (!details) return null;

              const dItem = details.item || itemObj || {};
              const dTitle = String(dItem.title || dItem.name || "");
              const dYear = extractYear(dItem.year) || extractYear(dTitle) || extractYear(itemObj && itemObj.year);
              if (wantYear > 0 && dYear > 0 && Math.abs(dYear - wantYear) > 1) {
                return null;
              }

              const eps = Array.isArray(details.episodes) ? details.episodes : [];
              const dType = String(dItem.type || details.type || "").toLowerCase();
              const isExplicitSeries = dType === "series" || dType === "tv" || dType === "show" || dType === "anime_series";
              if (wantMovie) {
                if (isExplicitSeries && eps.length > 2) return null;
                if (!isExplicitSeries && eps.length > 8) return null;
                const hasEpisodeMarkers = eps.length > 1 && eps.some(function (ep) {
                  const sn = Number(ep && (ep.seasonNumber || ep.season) || 0);
                  const en = Number(ep && (ep.number || ep.ep || ep.episode) || 0);
                  return sn >= 1 && en >= 2;
                });
                if (hasEpisodeMarkers && eps.length > 4) return null;
                if (!wantIsAnim) {
                  if (hasAnimationGenre(dItem) || BAD_MOVIE_RE.test(dTitle)) return null;
                }
                const durMin = parseDurationMinutes(dItem.duration || dItem.runtime || details.duration || details.runtime);
                if (durMin > 0) {
                  if (wantRuntimeMin >= 60 && (durMin < 45 || durMin < Math.floor(wantRuntimeMin * 0.55))) {
                    return null;
                  }
                  if (wantRuntimeMin === 0 && durMin < 45) {
                    return null;
                  }
                }
              }

              let playUrl = "";
              if (wantMovie || eps.length === 0) {
                playUrl = (dItem && dItem.url) ? dItem.url : (eps[0] ? eps[0].url : itemUrl);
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

              if (!playUrl) return null;

              let stRes = null;
              try {
                stRes = await __p.getStreams(playUrl);
              } catch (e) {
                return null;
              }
              const streams = (stRes && Array.isArray(stRes.streams)) ? stRes.streams : (Array.isArray(stRes) ? stRes : []);
              if (!streams.length) return null;
              return streams;
            }

            // 1. Direct TMDB lookup for providers that natively address by TMDB ID (e.g., pvrplay)
            if (wantTmdb && providerId === "pvrplay") {
              const pvrBase = String((__p.meta && __p.meta.baseUrl) || "").replace(/\/+$/, "");
              if (pvrBase) {
                const directUrl = pvrBase + (wantMovie ? ("/movie/" + wantTmdb) : ("/tv/" + wantTmdb));
                const directStreams = await tryDetailsAndStreams(directUrl, { url: directUrl, type: wantMovie ? "MOVIE" : "SERIES" });
                if (directStreams && directStreams.length) return JSON.stringify(directStreams);
              }
            }

            const queries = [];
            for (let i = 0; i < altList.length; i++) {
              const q = String(altList[i] || "").trim();
              if (q && queries.indexOf(q) === -1) queries.push(q);
            }
            if (!queries.length && targetQuery) queries.push(targetQuery);

            const scoredPool = [];
            const seenUrls = {};

            for (let qi = 0; qi < Math.min(3, queries.length); qi++) {
              let sRes = null;
              try {
                sRes = await __p.search(queries[qi], 1);
              } catch (e) {
                sRes = null;
              }
              const items = (sRes && Array.isArray(sRes.items)) ? sRes.items : (Array.isArray(sRes) ? sRes : []);
              for (let j = 0; j < items.length; j++) {
                const it = items[j];
                if (!it || !it.url || seenUrls[it.url]) continue;
                const sc = scoreCandidate(it, queries);
                if (sc >= 72) {
                  seenUrls[it.url] = true;
                  scoredPool.push({ item: it, score: sc });
                }
              }
              if (scoredPool.some(function (x) { return x.score >= 150; })) break;
            }

            scoredPool.sort(function (a, b) { return b.score - a.score; });

            // Try top 4 strictly-matched candidates until one passes year/runtime/animation check & returns real streams
            const limit = Math.min(4, scoredPool.length);
            for (let ci = 0; ci < limit; ci++) {
              const found = await tryDetailsAndStreams(scoredPool[ci].item.url, scoredPool[ci].item);
              if (found && found.length) {
                return JSON.stringify(found);
              }
            }
            return "[]";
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

        val evalOut = withTimeout(18_000L) {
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
