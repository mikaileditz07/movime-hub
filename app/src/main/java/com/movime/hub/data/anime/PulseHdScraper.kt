package com.movime.hub.data.anime

import android.net.Uri
import android.util.Base64
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamType
import com.movime.hub.model.AnimeStreamQualityVariant
import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/**
 * Fast native HLS provider for Bollywood, Hollywood, Marvel, and Dual-Audio Web-Series.
 * Uses direct search API + native SHA-256 PoW unsealing (pure Kotlin, zero WebView, ~30ms)
 * to return adaptive 1080p / 720p / 480p Multi-Audio `.m3u8` streams straight into ExoPlayer.
 */
class PulseHdScraper(
    private val baseUrlProvider: () -> String = { DEFAULT_BASE_URL }
) {
    companion object {
        const val SOURCE_NAME = "PulseHD"
        const val DEFAULT_BASE_URL = "https://hdplay4u.net"
        private const val EP_PREFIX = "pulsehdep://"
        private const val SEAL_KEY_DEFAULT = "pa4u-stream-seal-v1"
        private const val SEAL_DIGEST_HEX =
            "f7329be5140bfa12d1865b74cb5b39a310bf83344e86a977dce89065d549f926"
        private const val HEX_DIGITS = "0123456789abcdef"
        private const val STREAM_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        fun normalizeResolutionLabel(width: Int, height: Int): String {
            return when {
                width >= 3200 || height >= 1800 -> "4K"
                width >= 2200 || height >= 1200 -> "1440P"
                width >= 1600 || height >= 750 -> "1080P"
                width >= 1000 || height >= 500 -> "720P"
                width >= 640 || height >= 280 -> "480P"
                height > 0 -> "360P"
                else -> "AUTO"
            }
        }

        fun isPulseHdUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val l = url.lowercase(Locale.US)
            return l.startsWith(EP_PREFIX) || l.contains("hdplay4u.")
        }

        fun encodeEpisodeUrl(pageUrl: String): String {
            return "${EP_PREFIX}ep?u=${Uri.encode(pageUrl)}"
        }

        fun decodePageUrl(epUrl: String): String {
            if (!epUrl.startsWith(EP_PREFIX, ignoreCase = true)) return epUrl.trim()
            val normalized = if (epUrl.contains("?")) epUrl else epUrl.replace("://", "://ep?")
            return runCatching { Uri.parse(normalized).getQueryParameter("u").orEmpty() }
                .getOrDefault("")
                .trim()
        }
    }

    @Volatile
    private var lastLiveOrigin: String = ""

    private val activeBaseUrl: String
        get() = lastLiveOrigin.takeIf { isSafeHttpUrl(it) }
            ?: baseUrlProvider().trim().trimEnd('/').takeIf { isSafeHttpUrl(it) }
            ?: DEFAULT_BASE_URL

    private fun extractOrigin(url: String): String {
        val m = Regex("""^(https?://[^/?#]+)""", RegexOption.IGNORE_CASE).find(url.trim())
        return m?.groupValues?.getOrNull(1).orEmpty().trimEnd('/')
    }

    private fun fetchTextWithFinalUrl(url: String, referer: String = "$activeBaseUrl/"): Pair<String, String> {
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", STREAM_UA)
                .header("Referer", referer)
                .header("Accept", "application/json, text/html, */*")
                .build()
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                val finalUrl = resp.request.url.toString().ifBlank { url }
                val origin = extractOrigin(finalUrl)
                if (origin.contains("hdplay4u.", ignoreCase = true)) {
                    lastLiveOrigin = origin
                }
                if (!resp.isSuccessful) finalUrl to "" else finalUrl to resp.body?.string().orEmpty()
            }
        } catch (_: Throwable) {
            url to ""
        }
    }

    private fun fetchText(url: String, referer: String = "$activeBaseUrl/"): String {
        return fetchTextWithFinalUrl(url, referer).second
    }

    private fun normalizePoster(raw: String?, size: String = "w500"): String {
        val s = raw?.trim().orEmpty()
        if (s.isBlank()) return ""
        return when {
            s.startsWith("http://", true) || s.startsWith("https://", true) -> s
            s.startsWith("/") -> "https://image.tmdb.org/t/p/$size$s"
            else -> ""
        }
    }

    private fun pad2(n: Int): String = if (n < 10) "0$n" else n.toString()

    suspend fun searchMoviesAndSeries(query: String): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val cleanQ = query.trim()
        if (cleanQ.isBlank()) return@withContext emptyList()
        val encQ = URLEncoder.encode(cleanQ, "UTF-8")
        val body = fetchText("$activeBaseUrl/api/search.php?q=$encQ&page=1")
        if (!body.trimStart().startsWith("{")) return@withContext emptyList()

        val root = runCatching { JSONObject(body) }.getOrNull() ?: return@withContext emptyList()
        val arr = root.optJSONArray("items") ?: return@withContext emptyList()

        val results = mutableListOf<AnimeSaltItem>()
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            val mediaType = it.optString("media_type", it.optString("type", "")).lowercase(Locale.US)
            val isSeries = mediaType == "series" || mediaType == "tv" || it.optBoolean("series_season", false)
            val key = it.optString("key", it.optString("imdb_id", it.optString("imdb", it.optString("id", "")))).trim()
            var watchPath = it.optString("watch", it.optString("watch_url", "")).trim()
            if (watchPath.isBlank() && key.isNotBlank()) {
                watchPath = (if (isSeries) "/series/" else "/watch/") + key
            }
            if (watchPath.isBlank()) continue
            val fullUrl = when {
                watchPath.startsWith("http://", true) || watchPath.startsWith("https://", true) -> watchPath
                watchPath.startsWith("/") -> "$activeBaseUrl$watchPath"
                else -> "$activeBaseUrl/$watchPath"
            }
            val title = it.optString("title", "").trim()
            if (title.isBlank()) continue
            val poster = normalizePoster(
                it.optString("poster_url").ifBlank { it.optString("poster").ifBlank { it.optString("poster_path") } },
                "w500"
            ).ifBlank { normalizePoster(it.optString("backdrop"), "w780") }
            val year = it.optString("year", "").take(4)

            val langs = mutableListOf<String>()
            val rawLangs = it.optJSONArray("languages") ?: it.optJSONArray("langs")
            if (rawLangs != null) {
                for (li in 0 until rawLangs.length()) {
                    val elem = rawLangs.opt(li)
                    val name = when (elem) {
                        is String -> elem.trim()
                        is JSONObject -> elem.optString("name", elem.optString("code", "")).trim()
                        else -> ""
                    }
                    if (name.isNotBlank() && name !in langs) langs.add(name)
                }
            }

            results.add(
                AnimeSaltItem(
                    id = "pulse_${key.ifBlank { fullUrl }.hashCode().toUInt()}",
                    title = title,
                    imageUrl = poster,
                    url = fullUrl,
                    type = if (isSeries) "SERIES" else "MOVIE",
                    year = year,
                    availableLanguages = langs.ifEmpty { listOf("Hindi", "English") }
                )
            )
        }

        results.sortedByDescending { UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) }
    }

    suspend fun fetchDetails(postUrl: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val target = if (postUrl.startsWith("http", true)) postUrl else "$activeBaseUrl/${postUrl.trimStart('/')}"
        val html = fetchText(target)
        if (html.isBlank()) return@withContext null

        val playObj = extractWindowJson(html, "__PA_PLAY__") ?: JSONObject()
        val seriesObj = extractWindowJson(html, "__PA_SERIES__")
        val itemObj = playObj.optJSONObject("item") ?: JSONObject()
        val movieObj = playObj.optJSONObject("movie") ?: JSONObject()

        val isSeries = seriesObj != null || itemObj.optBoolean("is_series", false) || target.contains("/series/", true)
        val key = seriesObj?.optString("key")?.ifBlank { seriesObj.optString("imdb_id") }
            ?.ifBlank { null }
            ?: itemObj.optString("key").ifBlank { itemObj.optString("imdb_id") }
                .ifBlank { movieObj.optString("imdb_id") }
                .ifBlank { target }

        val title = seriesObj?.optString("title")?.takeIf { it.isNotBlank() }
            ?: itemObj.optString("show_title").takeIf { it.isNotBlank() }
            ?: movieObj.optString("title").takeIf { it.isNotBlank() }
            ?: itemObj.optString("title").takeIf { it.isNotBlank() }
            ?: return@withContext null

        val poster = normalizePoster(
            seriesObj?.optString("poster")?.takeIf { it.isNotBlank() }
                ?: itemObj.optString("poster").takeIf { it.isNotBlank() }
                ?: itemObj.optString("portrait").takeIf { it.isNotBlank() }
                ?: movieObj.optString("poster_url"),
            "w500"
        )
        val overview = seriesObj?.optString("overview")?.takeIf { it.isNotBlank() }
            ?: movieObj.optString("overview").takeIf { it.isNotBlank() }
            ?: itemObj.optString("overview")
        val year = movieObj.optString("release_date").ifBlank { itemObj.optString("release_date") }.take(4)

        val langs = extractLanguages(itemObj.optJSONArray("languages"))
        val genres = mutableListOf<String>()
        itemObj.optJSONArray("categories")?.let { cats ->
            for (i in 0 until cats.length()) {
                val c = cats.opt(i)
                val name = if (c is JSONObject) c.optString("name") else c?.toString().orEmpty()
                if (name.isNotBlank() && name !in genres) genres.add(name)
            }
        }

        val episodes = mutableListOf<AnimeSaltEpisode>()
        val seasonsJson = seriesObj?.optJSONObject("seasons")
        if (seasonsJson != null) {
            val sKeys = seasonsJson.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: 0 }
            for (sk in sKeys) {
                val sObj = seasonsJson.optJSONObject(sk) ?: continue
                val sNum = sObj.optInt("number", sk.toIntOrNull() ?: 1).coerceAtLeast(1)
                val epsObj = sObj.optJSONObject("episodes") ?: continue
                val eKeys = epsObj.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: 0 }
                for (ek in eKeys) {
                    val eObj = epsObj.optJSONObject(ek) ?: continue
                    val eNum = eObj.optInt("number", ek.toIntOrNull() ?: 1).coerceAtLeast(1)
                    val epTitle = eObj.optString("title", "Episode $eNum").trim().ifBlank { "Episode $eNum" }
                    val epPageUrl = "$activeBaseUrl/series/${Uri.encode(key)}/s-${pad2(sNum)}/ep-${pad2(eNum)}"
                    val thumb = normalizePoster(eObj.optString("still").ifBlank { eObj.optString("thumbnail") }, "w342")
                        .ifBlank { poster }
                    episodes.add(
                        AnimeSaltEpisode(
                            number = eNum.toString(),
                            title = epTitle,
                            url = encodeEpisodeUrl(epPageUrl),
                            imageUrl = thumb,
                            seasonNumber = sNum
                        )
                    )
                }
            }
        }

        if (episodes.isEmpty()) {
            episodes.add(
                AnimeSaltEpisode(
                    number = "1",
                    title = if (isSeries) "Episode 1" else "Full Movie",
                    url = encodeEpisodeUrl(target),
                    imageUrl = poster,
                    seasonNumber = 1
                )
            )
        }

        val sortedEps = episodes.sortedWith(compareBy({ it.seasonNumber }, { it.number.toIntOrNull() ?: 1 }))
        val availableSeasons = sortedEps.map { it.seasonNumber.coerceAtLeast(1) }.distinct().sorted()

        AnimeSaltDetails(
            id = "pulse_${key.hashCode().toUInt()}",
            title = title,
            imageUrl = poster,
            synopsis = overview,
            type = if (isSeries || sortedEps.size > 1) "SERIES" else "MOVIE",
            year = year,
            duration = "",
            genres = genres.ifEmpty { listOf(if (isSeries) "Web-Series" else "Movie") },
            languages = langs.ifEmpty { listOf("Hindi", "English") },
            totalSeasons = availableSeasons.size,
            totalEpisodes = sortedEps.size,
            episodes = sortedEps,
            availableSeasons = availableSeasons,
            relatedItems = emptyList(),
            seriesUrl = target
        )
    }

    suspend fun resolveEpisodeStreams(epUrl: String): List<AnimeStream> = withContext(Dispatchers.IO) {
        val pageUrl = decodePageUrl(epUrl)
        if (!isSafeHttpUrl(pageUrl)) return@withContext emptyList()

        val (finalPageUrl, html) = fetchTextWithFinalUrl(pageUrl)
        if (html.isBlank()) return@withContext emptyList()
        val liveOrigin = extractOrigin(finalPageUrl).takeIf { isSafeHttpUrl(it) } ?: activeBaseUrl

        val playObj = extractWindowJson(html, "__PA_PLAY__") ?: return@withContext emptyList()
        val sealKey = Regex("""window\.__PA_SEAL_KEY__\s*=\s*["']([^"']+)["']""")
            .find(html)?.groupValues?.getOrNull(1).orEmpty().ifBlank { SEAL_KEY_DEFAULT }

        val m3u8Urls = LinkedHashSet<String>()
        val backupOrigins = LinkedHashSet<String>()

        playObj.optJSONObject("k")?.let { kObj ->
            val unsealedText = unsealPayload(kObj, sealKey)
            if (unsealedText.startsWith("[")) {
                runCatching {
                    val entries = JSONArray(unsealedText)
                    for (i in 0 until entries.length()) {
                        val pair = entries.optJSONArray(i) ?: continue
                        if (pair.length() < 2) continue
                        val pathArr = pair.optJSONArray(0) ?: continue
                        val valAny = pair.opt(1)
                        val lastKey = if (pathArr.length() > 0) pathArr.optString(pathArr.length() - 1) else ""
                        var hasRv = false
                        for (pi in 0 until pathArr.length()) {
                            if (pathArr.optString(pi) == "rv") hasRv = true
                        }
                        if (valAny is String && valAny.startsWith("http", true) &&
                            (lastKey == "m3u8_url" || lastKey == "video_url")
                        ) {
                            m3u8Urls.add(valAny)
                        } else if (hasRv) {
                            when (valAny) {
                                is String -> if (valAny.startsWith("http", true)) backupOrigins.add(valAny)
                                is JSONArray -> {
                                    for (ri in 0 until valAny.length()) {
                                        val rv = valAny.optString(ri)
                                        if (rv.startsWith("http", true)) backupOrigins.add(rv)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Plain fallback if server returns unsealed URL
        if (m3u8Urls.isEmpty()) {
            playObj.optJSONArray("streams")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val u = arr.optJSONObject(i)?.optString("m3u8_url").orEmpty()
                    if (u.startsWith("http", true)) m3u8Urls.add(u)
                }
            }
        }
        if (m3u8Urls.isEmpty()) {
            val u = playObj.optJSONObject("item")?.optString("video_url").orEmpty()
            if (u.startsWith("http", true)) m3u8Urls.add(u)
        }
        if (m3u8Urls.isEmpty()) return@withContext emptyList()

        val langs = extractLanguages(
            playObj.optJSONArray("streams")?.optJSONObject(0)?.optJSONArray("languages")
                ?: playObj.optJSONObject("item")?.optJSONArray("languages")
        ).ifEmpty { listOf("Hindi", "English") }

        val headers = mapOf(
            "User-Agent" to STREAM_UA,
            "Referer" to "$liveOrigin/",
            "Origin" to liveOrigin
        )

        val backupUrls = mutableListOf<String>()
        val primaryUrl = m3u8Urls.first()
        m3u8Urls.drop(1).forEach { backupUrls.add(it) }
        for (origin in backupOrigins.take(2)) {
            val swapped = swapOrigin(primaryUrl, origin)
            if (swapped.isNotBlank() && swapped != primaryUrl && swapped !in backupUrls) {
                backupUrls.add(swapped)
            }
        }

        // Fetch master m3u8 ONCE to parse both max quality label and variants (never block playback if slow)
        val (qualityLabel, qualityVariants) = parseMasterPlaylistOnce(primaryUrl, headers)

        listOf(
            AnimeStream(
                label = SOURCE_NAME,
                langs = langs,
                url = primaryUrl,
                type = AnimeStreamType.VIDEO,
                kind = AnimeStreamKind.HLS,
                refererUrl = "$liveOrigin/",
                embedPageUrl = finalPageUrl.ifBlank { pageUrl },
                userAgent = STREAM_UA,
                sourceName = SOURCE_NAME,
                qualityLabel = qualityLabel,
                qualityVariants = qualityVariants,
                headers = headers,
                backupEmbedUrls = backupUrls
            )
        )
    }

    suspend fun resolveByTitle(
        queryTitle: String,
        seasonNumber: Int,
        targetEpNum: Int,
        isMovieHint: Boolean
    ): List<AnimeStream> = withContext(Dispatchers.IO) {
        val cleanQ = com.movime.hub.model.cleanAnimeTitle(
            queryTitle.substringBefore("(").substringBefore("[").substringBefore("|")
        ).ifBlank { queryTitle.substringBefore("(").substringBefore("[").trim() }
        if (cleanQ.isBlank()) return@withContext emptyList()

        val candidates = searchMoviesAndSeries(cleanQ).ifEmpty {
            val shortQ = cleanQ.split(" ").filter { it.isNotBlank() }.take(3).joinToString(" ")
            if (shortQ.isNotBlank() && shortQ != cleanQ) searchMoviesAndSeries(shortQ) else emptyList()
        }
        val best = candidates.firstOrNull {
            UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) >= 65
        } ?: return@withContext emptyList()

        val isSeries = !isMovieHint && best.type.equals("SERIES", true)
        if (isSeries) {
            val det = fetchDetails(best.url) ?: return@withContext emptyList()
            val ep = det.episodes.firstOrNull {
                it.seasonNumber == seasonNumber &&
                    (it.number.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 1) == targetEpNum
            } ?: det.episodes.firstOrNull() ?: return@withContext emptyList()
            resolveEpisodeStreams(ep.url)
        } else {
            resolveEpisodeStreams(encodeEpisodeUrl(best.url))
        }
    }

    private fun extractLanguages(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val el = arr.opt(i)
            val name = when (el) {
                is String -> el.trim()
                is JSONObject -> el.optString("name", el.optString("code", "")).trim()
                else -> ""
            }
            if (name.isNotBlank()) out.add(name)
        }
        return out.toList()
    }

    private fun swapOrigin(url: String, newOrigin: String): String {
        val cleanOrigin = newOrigin.trim().trimEnd('/')
        if (!cleanOrigin.startsWith("http", true)) return ""
        return url.replace(Regex("""^https?://[^/?#]+""", RegexOption.IGNORE_CASE), cleanOrigin)
    }

    private fun extractWindowJson(html: String, varName: String): JSONObject? {
        val markers = listOf("window.$varName = ", "window.$varName=")
        var idx = -1
        for (m in markers) {
            val pos = html.indexOf(m)
            if (pos >= 0) {
                idx = pos + m.length
                break
            }
        }
        if (idx < 0) return null
        while (idx < html.length && html[idx].isWhitespace()) idx++
        if (idx >= html.length || html[idx] != '{') return null

        var depth = 0
        var inStr = false
        var esc = false
        for (i in idx until html.length) {
            val ch = html[i]
            if (inStr) {
                if (esc) esc = false
                else if (ch == '\\') esc = true
                else if (ch == '"') inStr = false
                continue
            }
            when (ch) {
                '"' -> inStr = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return runCatching { JSONObject(html.substring(idx, i + 1)) }.getOrNull()
                    }
                }
            }
        }
        return null
    }

    private fun unsealPayload(kObj: JSONObject, sealKey: String): String {
        return try {
            val salt = kObj.optString("s", "").trim()
            val challengeHex = kObj.optString("c", "").trim()
            val encoded = kObj.optString("b", "").replace("\n", "").replace("\r", "").trim()
            val maxIter = kObj.optInt("m", 200_000).coerceIn(1, 500_000)
            if (salt.isEmpty() || challengeHex.length != 64 || encoded.isEmpty()) return ""

            val target = hexToBytes(challengeHex) ?: return ""
            val md = MessageDigest.getInstance("SHA-256")
            val saltBytes = salt.toByteArray(Charsets.UTF_8)
            val numBuf = ByteArray(12)

            var foundN = -1
            for (n in 0..maxIter) {
                md.reset()
                md.update(saltBytes)
                val len = writeAsciiInt(n, numBuf)
                md.update(numBuf, numBuf.size - len, len)
                if (md.digest().contentEquals(target)) {
                    foundN = n
                    break
                }
            }
            if (foundN < 0) return ""

            val rawBytes = runCatching {
                Base64.decode(encoded, Base64.DEFAULT)
            }.getOrElse {
                runCatching { Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_PADDING) }.getOrNull()
                    ?: return ""
            }
            if (rawBytes.isEmpty()) return ""

            val secrets = LinkedHashSet<String>()
            secrets.add(SEAL_DIGEST_HEX)
            if (sealKey.isNotBlank()) {
                secrets.add(sha256Hex(md, sealKey))
                secrets.add(sealKey)
            }

            val out = ByteArray(rawBytes.size)
            val ctrBuf = ByteArray(4)
            for (secret in secrets) {
                md.reset()
                val master = md.digest("$salt:$foundN:$secret".toByteArray(Charsets.UTF_8))
                var off = 0
                var ctr = 0
                while (off < rawBytes.size) {
                    ctrBuf[0] = (ctr ushr 24).toByte()
                    ctrBuf[1] = (ctr ushr 16).toByte()
                    ctrBuf[2] = (ctr ushr 8).toByte()
                    ctrBuf[3] = ctr.toByte()
                    md.reset()
                    md.update(master)
                    md.update(ctrBuf)
                    val blk = md.digest()
                    val chunk = minOf(32, rawBytes.size - off)
                    for (j in 0 until chunk) {
                        out[off + j] = (rawBytes[off + j].toInt() xor blk[j].toInt()).toByte()
                    }
                    off += 32
                    ctr++
                }
                val text = String(out, Charsets.UTF_8).trim()
                if (text.startsWith("[") || text.startsWith("{")) return text
            }
            ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun writeAsciiInt(value: Int, buf: ByteArray): Int {
        var v = value
        var idx = buf.size
        if (v == 0) {
            buf[--idx] = '0'.code.toByte()
            return 1
        }
        while (v > 0) {
            buf[--idx] = ('0'.code + (v % 10)).toByte()
            v /= 10
        }
        return buf.size - idx
    }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun sha256Hex(md: MessageDigest, text: String): String {
        md.reset()
        val digest = md.digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_DIGITS[v ushr 4])
            sb.append(HEX_DIGITS[v and 0x0F])
        }
        return sb.toString()
    }

    private fun parseMasterPlaylistOnce(
        m3u8Url: String,
        headers: Map<String, String>
    ): Pair<String, List<AnimeStreamQualityVariant>> {
        val m3u8Body = try {
            val builder = Request.Builder()
                .url(m3u8Url)
                .get()
            headers.forEach { (k, v) -> builder.header(k, v) }
            val fastClient = AnimeStreamResolver.ipv4HttpClient.newBuilder()
                .connectTimeout(3500L, java.util.concurrent.TimeUnit.MILLISECONDS)
                .readTimeout(3500L, java.util.concurrent.TimeUnit.MILLISECONDS)
                .build()
            fastClient.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return "AUTO" to emptyList()
                resp.body?.string().orEmpty()
            }
        } catch (_: Throwable) {
            return "AUTO" to emptyList()
        }
        if (m3u8Body.isBlank()) return "AUTO" to emptyList()

        val qualityRank = { lbl: String ->
            when (lbl) {
                "4K" -> 2160
                "1440P" -> 1440
                "1080P" -> 1080
                "720P" -> 720
                "480P" -> 480
                "360P" -> 360
                else -> 0
            }
        }

        var maxLabel = "AUTO"
        var maxRank = 0
        val resRegex = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)
        for (m in resRegex.findAll(m3u8Body)) {
            val w = m.groupValues[1].toIntOrNull() ?: 0
            val h = m.groupValues[2].toIntOrNull() ?: 0
            val lbl = normalizeResolutionLabel(w, h)
            val rank = qualityRank(lbl)
            if (rank > maxRank) {
                maxRank = rank
                maxLabel = lbl
            }
        }
        if (maxRank == 0) {
            maxLabel = when {
                m3u8Body.contains("1080p", ignoreCase = true) -> "1080P"
                m3u8Body.contains("720p", ignoreCase = true) -> "720P"
                m3u8Body.contains("480p", ignoreCase = true) -> "480P"
                else -> "AUTO"
            }
        }

        val variants = mutableListOf<AnimeStreamQualityVariant>()
        val lines = m3u8Body.lines()
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val resMatch = resRegex.find(line)
                val w = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                val h = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                val qLbl = normalizeResolutionLabel(w, h)
                var nextIdx = i + 1
                while (nextIdx < lines.size && lines[nextIdx].trim().isBlank()) nextIdx++
                if (nextIdx < lines.size) {
                    val rawNext = lines[nextIdx].trim()
                    val resolvedUrl = when {
                        rawNext.startsWith("http", true) -> rawNext
                        rawNext.isNotBlank() && !rawNext.startsWith("#") -> runCatching {
                            java.net.URI(m3u8Url).resolve(rawNext).toString()
                        }.getOrDefault("")
                        else -> ""
                    }
                    if (resolvedUrl.startsWith("http", true)) {
                        variants.add(
                            AnimeStreamQualityVariant(
                                label = qLbl,
                                url = resolvedUrl,
                                headers = headers,
                                language = "Multi",
                                isHls = true
                            )
                        )
                    }
                }
            }
        }

        val sortedVariants = variants
            .distinctBy { "${it.label}|${it.language}" }
            .sortedByDescending { qualityRank(it.label) }
        return maxLabel to sortedVariants
    }
}
