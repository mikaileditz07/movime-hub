package com.movime.hub.data.anime

import android.net.Uri
import android.util.Base64
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamType
import com.movime.hub.model.extractLanguagesArray
import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.util.Locale

class HDHub4uScraper(
    private val baseUrlProvider: () -> String = { FALLBACK_BASE_URL }
) {
    companion object {
        const val SOURCE_NAME = "HDHub4u"
        const val FALLBACK_BASE_URL = "https://new19.hdhub4u.cl"
        private const val FALLBACK_PINGORA_SEARCH_URL =
            "https://search.pingora.fyi/collections/post/documents/search"
        private const val HDHUB_EP_PREFIX = "hdhubep://"
        private val DOMAIN_ENDPOINTS = listOf(
            "https://h4.suncdn.org/host/",
            "https://cdn.hub4u.cloud/host/",
            "https://points.topapii.com/host/",
            "https://ml.theapii.org/host/"
        )

        @Volatile
        private var cachedLiveBaseUrl: String = ""

        @Volatile
        private var cachedLiveBaseAtMs: Long = 0L

        @Volatile
        private var cachedPingoraSearchUrl: String = FALLBACK_PINGORA_SEARCH_URL

        private fun discoverLiveBaseUrl(): String {
            val now = System.currentTimeMillis()
            if (cachedLiveBaseUrl.isNotBlank() && (now - cachedLiveBaseAtMs) < 15 * 60_000L) {
                return cachedLiveBaseUrl
            }
            val cal = java.util.Calendar.getInstance()
            val stamp = cal.get(java.util.Calendar.YEAR) * 1000000 +
                (cal.get(java.util.Calendar.MONTH) + 1) * 10000 +
                cal.get(java.util.Calendar.DAY_OF_MONTH) * 100 +
                cal.get(java.util.Calendar.HOUR_OF_DAY) + 1
            for (ep in DOMAIN_ENDPOINTS) {
                try {
                    val (_, body) = AnimeStreamResolver.fetchHtmlIpv4("$ep?v=$stamp", "")
                    if (!body.trimStart().startsWith("{")) continue
                    val enc = JSONObject(body).optString("c", "").trim()
                    if (enc.isBlank()) continue
                    val decoded = String(
                        Base64.decode(enc, Base64.DEFAULT),
                        Charsets.UTF_8
                    ).substringBefore("?").trim().trimEnd('/')
                    if (isSafeHttpUrl(decoded)) {
                        cachedLiveBaseUrl = decoded
                        cachedLiveBaseAtMs = now
                        return decoded
                    }
                } catch (_: Throwable) {
                }
            }
            return ""
        }

        private fun extractHblinksQualityTargets(html: String, finalUrl: String): List<String> {
            data class TierPick(val res: String, val key: String, val url: String, val rank: Int)
            val tiers = LinkedHashMap<String, TierPick>()
            val chunks = html.split(Regex("""<br\s*/?>|</p>|</h[1-6]>|</div>|</li>""", RegexOption.IGNORE_CASE))
            val hrefRegex = Regex("""href=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)

            for (chunk in chunks) {
                val lowChunk = chunk.lowercase(Locale.US)
                if (!lowChunk.contains("hubcloud") && !lowChunk.contains("hubcdn") && !lowChunk.contains("hubdrive")) continue
                val plain = Jsoup.parse(chunk).text()
                val res = when {
                    Regex("""\b(2160p|4k)\b""", RegexOption.IGNORE_CASE).containsMatchIn(plain) -> "4K"
                    Regex("""\b1080p\b""", RegexOption.IGNORE_CASE).containsMatchIn(plain) -> "1080p"
                    Regex("""\b720p\b""", RegexOption.IGNORE_CASE).containsMatchIn(plain) -> "720p"
                    Regex("""\b480p\b""", RegexOption.IGNORE_CASE).containsMatchIn(plain) -> "480p"
                    else -> "HD"
                }
                val is10Bit = plain.contains("10bit", ignoreCase = true)
                val isHevc = plain.contains("hevc", ignoreCase = true) || plain.contains("x265", ignoreCase = true)
                val isWebDl = plain.contains("web-dl", ignoreCase = true)
                val tierKey = res + when {
                    is10Bit -> "_10bit"
                    isHevc -> "_hevc"
                    isWebDl -> "_webdl"
                    else -> ""
                }

                for (m in hrefRegex.findAll(chunk)) {
                    val raw = m.groupValues[1].trim()
                    val rLow = raw.lowercase(Locale.US)
                    val rank = when {
                        rLow.contains("hubcloud.") -> 0
                        rLow.contains("hubdrive.") -> 1
                        rLow.contains("hubcdn.") -> 2
                        else -> 9
                    }
                    if (rank > 2 || !isSafeHttpUrl(raw)) continue
                    val prev = tiers[tierKey]
                    if (prev == null || rank < prev.rank) {
                        tiers[tierKey] = TierPick(res, tierKey, raw, rank)
                    }
                }
            }

            if (tiers.isEmpty()) return emptyList()
            val sorted = tiers.values.sortedBy { t ->
                val base = when (t.res) {
                    "1080p" -> 10
                    "720p" -> 20
                    "4K" -> 30
                    "480p" -> 40
                    else -> 50
                }
                val sub = when {
                    t.key.endsWith("_10bit") -> 1
                    t.key.endsWith("_hevc") -> 2
                    t.key.endsWith("_webdl") -> 3
                    else -> 0
                }
                base * 10 + sub * 2 + t.rank
            }
            val selected = mutableListOf<String>()
            val resCount = HashMap<String, Int>()
            for (t in sorted) {
                if (selected.size >= 5) break
                val limit = if (t.res == "1080p" || t.res == "720p") 2 else 1
                val cur = resCount[t.res] ?: 0
                if (cur < limit) {
                    resCount[t.res] = cur + 1
                    selected.add(t.url)
                }
            }
            return selected
        }

        private val SERIES_HINT_REGEX = Regex(
            """\b(season\s*\d+|s\d{1,2}|episodes?|ep\s*\d+|complete\s*series|web[\s\-]*series|tv[\s\-]*shows?)\b""",
            RegexOption.IGNORE_CASE
        )
        private val SEASON_HEADING_REGEX = Regex("""\b(?:season|s)\s*0*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
        private val EPISODE_LABEL_REGEX = Regex("""\b(?:episode|ep|e)\s*0*(\d{1,3})\b""", RegexOption.IGNORE_CASE)
        private val YEAR_REGEX = Regex("""\b(19\d{2}|20\d{2})\b""")
        private val PIXELDRAIN_ID_REGEX = Regex("""pixeldrain\.(?:com|dev|net)/(?:u|d|file)/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)

        fun isHDHubEpisodeUrl(url: String): Boolean {
            return url.startsWith(HDHUB_EP_PREFIX, ignoreCase = true)
        }

        fun encodeEpisodeUrl(postUrl: String, season: Int, epNum: Int, directLinks: List<String>): String {
            val encodedLinks = directLinks.joinToString("||") { Uri.encode(it) }
            return "${HDHUB_EP_PREFIX}s=${season}&e=${epNum}&p=${Uri.encode(postUrl)}&l=$encodedLinks"
        }

        fun decodeEpisodeLinks(epUrl: String): List<String> {
            val uri = runCatching { Uri.parse(epUrl) }.getOrNull() ?: return emptyList()
            val raw = uri.getQueryParameter("l").orEmpty()
            if (raw.isBlank()) return emptyList()
            return raw.split("||").mapNotNull { seg ->
                val decoded = Uri.decode(seg).trim()
                decoded.takeIf { isSafeHttpUrl(it) }
            }.distinct()
        }

        fun isSupportedMovieHost(url: String): Boolean {
            val l = url.lowercase(Locale.US)
            if (l.contains("4khdhub.") && !l.contains("/file/") && !l.contains("/drive/")) return false
            if (l.contains("catimages.") || l.contains("snvhost.") || l.contains("hdhub4u.ec") ||
                l.contains("hdhub4u.eat") || l.contains("hdhub4u.hot") || l.contains("hdhub4u.ms")
            ) return false
            if (l.trimEnd('/').endsWith("hdplay4u.tv") ||
                l.trimEnd('/').endsWith("hdplay4u.net") ||
                l.trimEnd('/').endsWith("hubdrive.blog")
            ) return false
            return l.contains("hdplay4u") ||
                l.contains("playdrive") ||
                l.contains("hubcloud") ||
                l.contains("pixeldrain") ||
                l.contains("fsl") ||
                l.contains("hubdrive") ||
                l.contains("gadgetsweb") ||
                l.contains("hblinks") ||
                l.contains("hdstream4u") ||
                l.contains("hubcdn") ||
                l.contains("gamerxyt") ||
                l.contains("greenmotors") ||
                l.contains("advtpe") ||
                l.contains("streamtape") ||
                l.contains("hbplay.pages.dev") ||
                l.contains("play4u.pages.dev") ||
                l.contains("r2.cloudflarestorage.com") ||
                l.contains("r2.dev/") ||
                AnimeStreamResolver.isDirectVideoStreamUrl(l)
        }

        suspend fun resolveServerToAnimeStream(
            server: AnimeSaltServer,
            hdHubBaseUrl: String = FALLBACK_BASE_URL
        ): AnimeStream? = withContext(Dispatchers.IO) {
            val rawUrl = server.embedUrl.trim()
            if (!isSafeHttpUrl(rawUrl)) return@withContext null
            val baseRef = "${hdHubBaseUrl.trim().trimEnd('/')}/"
            val explicitLangs = extractLanguagesArray("${server.language} ${server.name}").ifEmpty {
                listOf("Hindi", "English")
            }

            // 0. Fast-path: PlayDrive / HDPlay4u embeds use encrypted window.__PA_PLAY__ + hls.js,
            // so resolve /watch/ -> /video/... if needed and hand off to LumiSnifferWebPlayer to sniff .m3u8 cleanly.
            if (rawUrl.contains("playdrive", ignoreCase = true) || rawUrl.contains("hdplay4u", ignoreCase = true)) {
                val targetEmbedUrl = if (rawUrl.contains("hdplay4u", ignoreCase = true) && !rawUrl.contains("/video/", ignoreCase = true)) {
                    val (_, watchHtml) = AnimeStreamResolver.fetchHtmlIpv4(rawUrl, baseRef)
                    Regex(""""embedUrl"\s*:\s*"(https?:[^"]+/video/[^"]+)"""")
                        .find(watchHtml)
                        ?.groupValues
                        ?.getOrNull(1)
                        ?.replace("\\/", "/")
                        ?: rawUrl
                } else {
                    rawUrl
                }
                return@withContext AnimeStream(
                    label = if (rawUrl.contains("hdplay4u", ignoreCase = true)) "HDPlay4u" else server.name.ifBlank { "PlayDrive" },
                    langs = explicitLangs,
                    url = targetEmbedUrl,
                    type = AnimeStreamType.IFRAME,
                    kind = AnimeStreamKind.EMBED,
                    refererUrl = if (rawUrl.contains("hdplay4u", ignoreCase = true)) rawUrl else baseRef,
                    embedPageUrl = targetEmbedUrl,
                    userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                    sourceName = SOURCE_NAME,
                    headers = mapOf(
                        "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                        "Referer" to if (rawUrl.contains("hdplay4u", ignoreCase = true)) rawUrl else baseRef
                    )
                )
            }

            // 1. Direct .mkv / .mp4 / .m3u8 / pixeldrain / hbplay
            directVideoStreamIfReady(rawUrl, server.name, explicitLangs, baseRef)?.let { return@withContext it }

            // 2. Unwrap redirector/shortener hops (greenmotors / gadgetsweb / hblinks -> hubdrive / hubcloud / hubcdn)
            val unwrappedUrls = unwrapRedirectorChain(rawUrl, baseRef)
            val candidateQueue = (unwrappedUrls + rawUrl).distinct()

            for (candidate in candidateQueue) {
                directVideoStreamIfReady(candidate, server.name, explicitLangs, baseRef)?.let { return@withContext it }

                val lower = candidate.lowercase(Locale.US)
                when {
                    lower.contains("pixeldrain") -> {
                        resolvePixeldrainDirectUrl(candidate)?.let { pdDirect ->
                            return@withContext AnimeStream(
                                label = "Pixeldrain",
                                langs = explicitLangs,
                                url = pdDirect,
                                type = AnimeStreamType.VIDEO,
                                kind = AnimeStreamKind.VIDEO,
                                refererUrl = "https://pixeldrain.com/",
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Accept" to "*/*"
                                )
                            )
                        }
                    }

                    lower.contains("hubcdn.") -> {
                        resolveHubCdnToDirect(candidate, baseRef)?.let { (directUrl, ref) ->
                            val isHls = directUrl.contains(".m3u8", true)
                            return@withContext AnimeStream(
                                label = "HubCDN",
                                langs = explicitLangs,
                                url = directUrl,
                                type = AnimeStreamType.VIDEO,
                                kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                                refererUrl = ref,
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Accept" to "*/*"
                                )
                            )
                        }
                    }

                    lower.contains("hubdrive") -> {
                        val hdResolved = resolveHubDriveToStream(candidate, baseRef)
                        if (hdResolved != null) {
                            val isHls = hdResolved.first.contains(".m3u8", true)
                            val label = when {
                                hdResolved.first.contains("pixeldrain", true) -> "Pixeldrain"
                                hdResolved.first.contains("r2.cloudflarestorage.com", true) -> "FSL Cloud"
                                else -> "HubDrive"
                            }
                            return@withContext AnimeStream(
                                label = label,
                                langs = explicitLangs,
                                url = hdResolved.first,
                                type = AnimeStreamType.VIDEO,
                                kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                                refererUrl = hdResolved.second,
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Accept" to "*/*"
                                )
                            )
                        }
                    }

                    lower.contains("hubcloud") || lower.contains("gamerxyt") -> {
                        val hcResolved = resolveHubCloudToDirect(candidate, baseRef)
                        if (hcResolved != null) {
                            val isHls = hcResolved.first.contains(".m3u8", true)
                            val label = when {
                                hcResolved.first.contains("pixeldrain", true) -> "Pixeldrain"
                                hcResolved.first.contains("r2.", true) || hcResolved.first.contains("fsl", true) -> "FSL Cloud"
                                else -> "HubCloud"
                            }
                            return@withContext AnimeStream(
                                label = label,
                                langs = explicitLangs,
                                url = hcResolved.first,
                                type = AnimeStreamType.VIDEO,
                                kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                                refererUrl = hcResolved.second,
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Accept" to "*/*"
                                )
                            )
                        }
                    }

                    lower.contains("fsl") -> {
                        val fslResolved = resolveFslDirect(candidate, baseRef)
                        if (fslResolved != null) {
                            return@withContext AnimeStream(
                                label = "FSL",
                                langs = explicitLangs,
                                url = fslResolved,
                                type = AnimeStreamType.VIDEO,
                                kind = if (fslResolved.contains(".m3u8", true)) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                                refererUrl = candidate,
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = mapOf(
                                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                    "Accept" to "*/*"
                                )
                            )
                        }
                    }

                    lower.contains("hdstream4u") -> {
                        val extracted = withTimeoutOrNull(4500L) {
                            AnimeStreamResolver.extractDirectStreamFromEmbedHtml(candidate, baseRef)
                        }
                        if (extracted != null) {
                            return@withContext AnimeStream(
                                label = "HDStream4u",
                                langs = explicitLangs,
                                url = extracted.url,
                                type = AnimeStreamType.VIDEO,
                                kind = if (extracted.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                                refererUrl = extracted.referer.ifBlank { candidate },
                                embedPageUrl = candidate,
                                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                                sourceName = SOURCE_NAME,
                                headers = extracted.headers
                            )
                        }
                        return@withContext AnimeStream(
                            label = "HDStream4u",
                            langs = explicitLangs,
                            url = candidate,
                            type = AnimeStreamType.IFRAME,
                            kind = AnimeStreamKind.EMBED,
                            refererUrl = baseRef,
                            embedPageUrl = candidate,
                            userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                            sourceName = SOURCE_NAME,
                            headers = mapOf(
                                "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                "Referer" to baseRef
                            )
                        )
                    }

                    lower.contains("playdrive") || lower.contains("advtpe") || lower.contains("streamtape") -> {
                        return@withContext AnimeStream(
                            label = if (lower.contains("playdrive")) "PlayDrive" else "StreamPlayer",
                            langs = explicitLangs,
                            url = candidate,
                            type = AnimeStreamType.IFRAME,
                            kind = AnimeStreamKind.EMBED,
                            refererUrl = baseRef,
                            embedPageUrl = candidate,
                            userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                            sourceName = SOURCE_NAME,
                            headers = mapOf(
                                "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                                "Referer" to baseRef
                            )
                        )
                    }
                }
            }

            val embedFallback = candidateQueue.firstOrNull { u ->
                val l = u.lowercase(Locale.US)
                l.contains("playdrive") || l.contains("hdstream4u") || l.contains("advtpe") ||
                    l.contains("streamtape") || l.contains("/embed") || l.contains("/e/")
            } ?: return@withContext null

            AnimeStream(
                label = server.name.ifBlank { "PlayDrive" },
                langs = explicitLangs,
                url = embedFallback,
                type = AnimeStreamType.IFRAME,
                kind = AnimeStreamKind.EMBED,
                refererUrl = baseRef,
                embedPageUrl = embedFallback,
                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                sourceName = SOURCE_NAME,
                headers = mapOf(
                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                    "Referer" to baseRef
                )
            )
        }

        private fun directVideoStreamIfReady(
            url: String,
            serverName: String,
            langs: List<String>,
            referer: String
        ): AnimeStream? {
            val l = url.lowercase(Locale.US)
            if ((l.contains("hbplay.pages.dev") || l.contains("play4u.pages.dev")) && l.contains("u=")) {
                val decoded = runCatching {
                    val b64 = Uri.parse(url).getQueryParameter("u").orEmpty()
                    decodeBase64Safe(b64)
                }.getOrDefault("")
                if (isSafeHttpUrl(decoded)) {
                    return directVideoStreamIfReady(decoded, "FSL Cloud", langs, referer)
                }
            }
            if (l.contains("pixeldrain") && PIXELDRAIN_ID_REGEX.containsMatchIn(l)) {
                val m = PIXELDRAIN_ID_REGEX.find(url)
                val id = m?.groupValues?.getOrNull(1).orEmpty()
                val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("pixeldrain.com")
                if (id.isNotBlank()) {
                    return AnimeStream(
                        label = "Pixeldrain",
                        langs = langs,
                        url = "https://$host/api/file/$id?download",
                        type = AnimeStreamType.VIDEO,
                        kind = AnimeStreamKind.VIDEO,
                        refererUrl = "https://$host/",
                        embedPageUrl = url,
                        userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                        sourceName = SOURCE_NAME,
                        headers = mapOf("User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT, "Accept" to "*/*")
                    )
                }
            }
            if (!AnimeStreamResolver.isDirectVideoStreamUrl(url)) return null
            val isHls = l.contains(".m3u8") || l.contains("/hls/") || l.contains("master.txt")
            val label = when {
                l.contains("r2.cloudflarestorage.com") || l.contains("fsl") -> "FSL Cloud"
                l.contains("r2.dev") -> "HubCDN"
                l.contains("pixeldrain") -> "Pixeldrain"
                l.contains("hubcloud") -> "HubCloud"
                serverName.isNotBlank() -> serverName
                else -> "Direct Stream"
            }
            return AnimeStream(
                label = label,
                langs = langs,
                url = url,
                type = AnimeStreamType.VIDEO,
                kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                refererUrl = "",
                embedPageUrl = url,
                userAgent = AnimeStreamResolver.MOBILE_USER_AGENT,
                sourceName = SOURCE_NAME,
                headers = mapOf(
                    "User-Agent" to AnimeStreamResolver.MOBILE_USER_AGENT,
                    "Accept" to "*/*"
                )
            )
        }

        private fun resolvePixeldrainDirectUrl(url: String): String? {
            val id = PIXELDRAIN_ID_REGEX.find(url)?.groupValues?.getOrNull(1).orEmpty()
            val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("pixeldrain.com")
                .ifBlank { "pixeldrain.com" }
            return if (id.isNotBlank()) "https://$host/api/file/$id?download" else null
        }

        private fun decodeBase64Safe(raw: String): String {
            if (raw.isBlank()) return ""
            var clean = raw.trim().replace('-', '+').replace('_', '/')
            val pad = (4 - (clean.length % 4)) % 4
            if (pad > 0) clean += "=".repeat(pad)
            return runCatching {
                String(Base64.decode(clean, Base64.DEFAULT), Charsets.UTF_8)
            }.getOrDefault("")
        }

        private fun applyRot13(input: String): String {
            val sb = StringBuilder(input.length)
            for (ch in input) {
                when (ch) {
                    in 'A'..'Z' -> sb.append(('A'.code + ((ch.code - 'A'.code + 13) % 26)).toChar())
                    in 'a'..'z' -> sb.append(('a'.code + ((ch.code - 'a'.code + 13) % 26)).toChar())
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        /**
         * Decodes `greenmotors.club/?id=...` instant JS obfuscation:
         * `s('o', '<b64>')` -> Base64 -> Base64 -> ROT13 -> Base64 -> JSON `.o` -> Base64 -> `https://hblinks.lol/archives/...`
         */
        private fun decodeGreenmotorsRedirect(html: String): String? {
            val b64Match = Regex("""s\(\s*['"]o['"]\s*,\s*['"]([A-Za-z0-9+/=_-]{20,})['"]""").find(html)
                ?: return null
            val step1 = decodeBase64Safe(b64Match.groupValues[1])
            val step2 = decodeBase64Safe(step1)
            val rot = applyRot13(step2.ifBlank { step1 })
            val jsonText = decodeBase64Safe(rot)
            if (jsonText.trimStart().startsWith("{")) {
                val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
                val innerO = obj.optString("o", "").trim()
                val decodedUrl = decodeBase64Safe(innerO).ifBlank { innerO }
                if (isSafeHttpUrl(decodedUrl)) return decodedUrl
                val fallbackL = obj.optString("l", "").trim()
                if (isSafeHttpUrl(fallbackL)) return fallbackL
            }
            return null
        }

        private fun unwrapRedirectorChain(startUrl: String, initialReferer: String): List<String> {
            val collected = mutableListOf<String>()
            var queue = listOf(startUrl to initialReferer)
            val visited = HashSet<String>()

            for (hop in 0 until 2) {
                val nextQueue = mutableListOf<Pair<String, String>>()
                for ((url, ref) in queue) {
                    if (!visited.add(url)) continue
                    val l = url.lowercase(Locale.US)
                    val isRedirector = l.contains("greenmotors") || l.contains("gadgetsweb") ||
                        l.contains("hblinks") || l.contains("hdhub4u")
                    if (!isRedirector) {
                        collected.add(url)
                        continue
                    }

                    val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, ref)
                    if (l.contains("greenmotors") && html.isNotBlank()) {
                        val decodedTarget = decodeGreenmotorsRedirect(html)
                        if (!decodedTarget.isNullOrBlank()) {
                            nextQueue.add(decodedTarget to url)
                            continue
                        }
                    }
                    if (finalUrl.isNotBlank() && finalUrl != url && isSupportedMovieHost(finalUrl)) {
                        nextQueue.add(finalUrl to url)
                    }
                    if (html.isNotBlank()) {
                        if (l.contains("hblinks")) {
                            val tierTargets = extractHblinksQualityTargets(html, finalUrl.ifBlank { url })
                            if (tierTargets.isNotEmpty()) {
                                collected.addAll(tierTargets)
                                continue
                            }
                        }
                        val doc = Jsoup.parse(html, finalUrl.ifBlank { url })
                        doc.select("a[href], iframe[src]").forEach { el ->
                            val href = el.absUrl("href").ifBlank { el.absUrl("src") }.trim()
                            if (isSafeHttpUrl(href) && isSupportedMovieHost(href)) {
                                if (href.contains("hblinks", true) || href.contains("gadgetsweb", true)) {
                                    nextQueue.add(href to (finalUrl.ifBlank { url }))
                                } else {
                                    collected.add(href)
                                }
                            }
                        }
                    }
                }
                queue = nextQueue
                if (queue.isEmpty()) break
            }
            collected.addAll(queue.map { it.first })
            return collected.distinct().sortedByDescending { u ->
                val l = u.lowercase(Locale.US)
                when {
                    l.contains("hubcloud") -> 100
                    l.contains("hubcdn") -> 95
                    l.contains("hubdrive") -> 90
                    l.contains("pixeldrain") -> 88
                    l.contains("playdrive") -> 80
                    else -> 50
                }
            }.take(10)
        }

        private fun resolveHubCdnToDirect(url: String, referer: String): Pair<String, String>? {
            val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, referer)
            val candidates = mutableListOf<String>()
            if (isSafeHttpUrl(finalUrl)) candidates.add(finalUrl)
            if (html.isNotBlank()) {
                Regex("""https?://[^"'\s<>]+""", RegexOption.IGNORE_CASE).findAll(html.replace("\\/", "/")).forEach { m ->
                    candidates.add(m.value)
                }
            }
            for (cand in candidates.distinct()) {
                val uri = runCatching { Uri.parse(cand) }.getOrNull() ?: continue
                val rParam = uri.getQueryParameter("r")
                if (!rParam.isNullOrBlank()) {
                    val decoded = decodeBase64Safe(rParam)
                    val innerLink = runCatching { Uri.parse(decoded).getQueryParameter("link") }.getOrNull()
                    if (!innerLink.isNullOrBlank() && isSafeHttpUrl(innerLink)) {
                        return innerLink to finalUrl.ifBlank { url }
                    }
                    if (isSafeHttpUrl(decoded) && AnimeStreamResolver.isDirectVideoStreamUrl(decoded)) {
                        return decoded to finalUrl.ifBlank { url }
                    }
                }
                val directLinkParam = uri.getQueryParameter("link")
                if (!directLinkParam.isNullOrBlank() && isSafeHttpUrl(directLinkParam)) {
                    return directLinkParam to finalUrl.ifBlank { url }
                }
                if (AnimeStreamResolver.isDirectVideoStreamUrl(cand)) {
                    return cand to finalUrl.ifBlank { url }
                }
            }
            return null
        }

        private fun resolveHubDriveToStream(url: String, referer: String): Pair<String, String>? {
            val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, referer)
            if (html.isBlank()) return null
            val doc = Jsoup.parse(html, finalUrl.ifBlank { url })
            val candidates = doc.select("a[href]").mapNotNull { a ->
                val href = a.absUrl("href").trim()
                href.takeIf { isSafeHttpUrl(it) }
            }
            candidates.firstOrNull { AnimeStreamResolver.isDirectVideoStreamUrl(it) }?.let {
                return it to finalUrl.ifBlank { url }
            }
            candidates.firstOrNull { it.contains("hubcloud", true) || it.contains("gamerxyt", true) }?.let { hc ->
                resolveHubCloudToDirect(hc, finalUrl.ifBlank { url })?.let { return it }
            }
            candidates.firstOrNull { it.contains("pixeldrain", true) }?.let { pd ->
                resolvePixeldrainDirectUrl(pd)?.let { return it to "https://pixeldrain.com/" }
            }
            candidates.firstOrNull { it.contains("hubcdn", true) }?.let { hcdn ->
                resolveHubCdnToDirect(hcdn, finalUrl.ifBlank { url })?.let { return it }
            }
            candidates.firstOrNull { it.contains("fsl", true) }?.let { fsl ->
                resolveFslDirect(fsl, finalUrl.ifBlank { url })?.let { return it to finalUrl.ifBlank { url } }
            }
            return null
        }

        private fun resolveHubCloudToDirect(url: String, referer: String): Pair<String, String>? {
            var currentUrl = url
            var currentRef = referer
            repeat(3) {
                val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(currentUrl, currentRef)
                if (finalUrl.isNotBlank() && AnimeStreamResolver.isDirectVideoStreamUrl(finalUrl)) {
                    return finalUrl to currentRef
                }
                if (html.isBlank()) return null
                val doc = Jsoup.parse(html, finalUrl.ifBlank { currentUrl })
                val links = doc.select("a[href]").mapNotNull { el ->
                    val href = el.absUrl("href").trim()
                    href.takeIf { isSafeHttpUrl(it) }
                }.filterNot {
                    val l = it.lowercase(Locale.US)
                    l.endsWith("hubcloud.fans/") || l.endsWith("hubcloud.fans") ||
                        l.contains("/drive/admin") || l.contains("t.me/") || l.contains("google.com/search")
                }

                // Direct R2 / .mkv / .mp4 / .m3u8 links on gamerxyt / hubcloud page
                links.firstOrNull {
                    val l = it.lowercase(Locale.US)
                    l.contains("r2.cloudflarestorage.com") || l.contains("r2.dev/") ||
                        AnimeStreamResolver.isDirectVideoStreamUrl(it)
                }?.let {
                    return it to finalUrl.ifBlank { currentUrl }
                }

                // hbplay.pages.dev / play4u.pages.dev/?u=<base64_mkv>
                links.firstOrNull { (it.contains("hbplay.pages.dev", true) || it.contains("play4u.pages.dev", true)) && it.contains("u=") }?.let { hb ->
                    val uParam = runCatching { Uri.parse(hb).getQueryParameter("u").orEmpty() }.getOrDefault("")
                    val decoded = decodeBase64Safe(uParam)
                    if (isSafeHttpUrl(decoded)) {
                        return decoded to finalUrl.ifBlank { currentUrl }
                    }
                }

                // Pixeldrain button (supports pixeldrain.com & pixeldrain.dev)
                links.firstOrNull { it.contains("pixeldrain", true) }?.let { pd ->
                    resolvePixeldrainDirectUrl(pd)?.let { return it to "https://pixeldrain.com/" }
                }

                // HubCDN / FSL button
                links.firstOrNull { it.contains("hubcdn", true) }?.let { hcdn ->
                    resolveHubCdnToDirect(hcdn, finalUrl.ifBlank { currentUrl })?.let { return it }
                }

                // Follow gamerxyt.com/hubcloud.php or #download button FIRST (never hubcloud.fans/)
                val nextHop = (links.firstOrNull { it.contains("gamerxyt", true) }
                    ?: doc.select("a#download[href], a.btn-primary[href], a.btn-success[href]")
                        .mapNotNull { it.absUrl("href").trim().takeIf(::isSafeHttpUrl) }
                        .firstOrNull { it != currentUrl && it != finalUrl && !it.contains("/drive/admin") })

                if (nextHop != null) {
                    currentRef = finalUrl.ifBlank { currentUrl }
                    currentUrl = nextHop
                } else {
                    val regexDirect = Regex(
                        """https?://[^"'\s<>]+\.(?:mkv|mp4|m3u8)(?:\?[^"'\s<>]*)?""",
                        RegexOption.IGNORE_CASE
                    ).find(html.replace("\\/", "/"))?.value
                    if (!regexDirect.isNullOrBlank() && isSafeHttpUrl(regexDirect)) {
                        return regexDirect to finalUrl.ifBlank { currentUrl }
                    }
                    return null
                }
            }
            return null
        }

        private fun resolveFslDirect(url: String, referer: String): String? {
            if (AnimeStreamResolver.isDirectVideoStreamUrl(url)) return url
            val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(url, referer)
            if (AnimeStreamResolver.isDirectVideoStreamUrl(finalUrl)) return finalUrl
            if (html.isBlank()) return null
            val doc = Jsoup.parse(html, finalUrl.ifBlank { url })
            val direct = doc.select("a[href], source[src], video[src]")
                .mapNotNull { el ->
                    el.absUrl("href").ifBlank { el.absUrl("src") }.trim().takeIf { isSafeHttpUrl(it) }
                }
                .firstOrNull { AnimeStreamResolver.isDirectVideoStreamUrl(it) }
            if (!direct.isNullOrBlank()) return direct
            return Regex(
                """https?://[^"'\s<>]+\.(?:mkv|mp4|m3u8)(?:\?[^"'\s<>]*)?""",
                RegexOption.IGNORE_CASE
            ).find(html.replace("\\/", "/"))?.value?.takeIf(::isSafeHttpUrl)
        }
    }

    val activeBaseUrl: String
        get() {
            val configured = baseUrlProvider().trim().trimEnd('/')
            if (isSafeHttpUrl(configured) && configured != FALLBACK_BASE_URL) {
                return configured
            }
            return discoverLiveBaseUrl().takeIf { isSafeHttpUrl(it) }
                ?: configured.takeIf { isSafeHttpUrl(it) }
                ?: FALLBACK_BASE_URL
        }

    fun matchesUrl(url: String, currentBaseUrl: String = activeBaseUrl): Boolean {
        val lower = url.lowercase(Locale.US)
        val baseHost = currentBaseUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
        return (baseHost.isNotBlank() && lower.contains(baseHost.lowercase(Locale.US))) ||
            lower.contains("hdhub4u") ||
            isHDHubEpisodeUrl(url)
    }

    private fun normalizeHdhubUrl(rawUrl: String, liveBase: String = activeBaseUrl): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        val cleanBase = liveBase.trim().trimEnd('/')
        val resolved = when {
            trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
            trimmed.startsWith("/") -> "$cleanBase$trimmed"
            else -> "$cleanBase/$trimmed"
        }
        val origin = Regex("""^(https?://[^/?#]+)""", RegexOption.IGNORE_CASE).find(cleanBase)?.groupValues?.getOrNull(1).orEmpty()
        return if (origin.isNotBlank() && Regex("""^https?://[^/]*hdhub4u\.[^/]+""", RegexOption.IGNORE_CASE).containsMatchIn(resolved)) {
            resolved.replace(Regex("""^https?://[^/]+""", RegexOption.IGNORE_CASE), origin)
        } else {
            resolved
        }
    }

    private fun fetchDocument(url: String): Document? {
        if (!isSafeHttpUrl(url)) return null
        val target = normalizeHdhubUrl(url)
        val (finalUrl, html) = AnimeStreamResolver.fetchHtmlIpv4(target, "$activeBaseUrl/")
        if (html.isBlank()) return null
        return runCatching { Jsoup.parse(html, finalUrl.ifBlank { target }) }.getOrNull()
    }

    private fun resolveImage(el: Element?): String {
        if (el == null) return ""
        for (attr in listOf("data-src", "data-lazy-src", "data-original", "src")) {
            val raw = el.absUrl(attr).ifBlank { el.attr(attr) }.trim()
            if (raw.isNotBlank() && !raw.startsWith("data:image")) {
                return when {
                    raw.startsWith("//") -> "https:$raw"
                    raw.startsWith("/") -> "$activeBaseUrl$raw"
                    else -> raw
                }
            }
        }
        return ""
    }

    /**
     * Searches HDHub4u via its live Typesense proxy API (`search.pingora.fyi` extracted from `/search.html`),
     * with `Origin` and `Referer` headers set to [activeBaseUrl] so Cloudflare allows the JSON query.
     */
    suspend fun searchMoviesAndSeries(query: String): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val cleanQ = UnifiedAnimeMerger.normalizeTitleForSearch(query).ifBlank { query.trim() }
        if (cleanQ.isBlank()) return@withContext emptyList()

        // 1. Primary: Pingora Typesense JSON Search (used by HDHub4u's /search.html)
        val pingoraResults = searchViaPingora(cleanQ)
        if (pingoraResults.isNotEmpty()) {
            return@withContext pingoraResults
        }

        // 2. Fallback: parse /?s= ONLY if items actually match the search query
        val encoded = URLEncoder.encode(cleanQ, "UTF-8")
        val doc = fetchDocument("$activeBaseUrl/?s=$encoded") ?: return@withContext emptyList()
        parseCatalogDocument(doc, query = cleanQ)
            .filter { UnifiedAnimeMerger.computeTitleMatchScore(cleanQ, it.title) >= 45 }
    }

    private fun searchViaPingora(query: String): List<AnimeSaltItem> {
        val baseOrigin = activeBaseUrl.trimEnd('/')
        val firstTry = queryPingoraOnce(query, cachedPingoraSearchUrl, baseOrigin)
        if (firstTry.isNotEmpty()) return firstTry
        val refreshed = discoverPingoraProxyUrl(baseOrigin)
        return if (refreshed != cachedPingoraSearchUrl) {
            queryPingoraOnce(query, refreshed, baseOrigin)
        } else {
            emptyList()
        }
    }

    private fun queryPingoraOnce(query: String, proxyUrl: String, baseOrigin: String): List<AnimeSaltItem> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val sep = if (proxyUrl.contains("?")) "&" else "?"
        val fullUrl = "${proxyUrl}${sep}q=$encoded" +
            "&query_by=post_title,category,stars,director,imdb_id" +
            "&query_by_weights=4,2,2,2,4" +
            "&sort_by=sort_by_date:desc" +
            "&limit=20&highlight_fields=none&use_cache=true&page=1"

        return try {
            val req = Request.Builder()
                .url(fullUrl)
                .get()
                .header("User-Agent", AnimeStreamResolver.MOBILE_USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .header("Origin", baseOrigin)
                .header("Referer", "$baseOrigin/")
                .build()
            AnimeStreamResolver.ipv4HttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return emptyList()
                val root = JSONObject(body)
                val hits = root.optJSONArray("hits") ?: return emptyList()
                buildList {
                    for (i in 0 until hits.length()) {
                        val hit = hits.optJSONObject(i) ?: continue
                        val doc = hit.optJSONObject("document") ?: continue
                        val rawTitle = doc.optString("post_title", "").trim()
                        val rawLink = doc.optString("permalink", "").trim()
                        if (rawTitle.isBlank() || rawLink.isBlank()) continue
                        val fullLink = normalizeHdhubUrl(rawLink, baseOrigin)
                        val thumb = doc.optString("post_thumbnail", "").trim()
                        val catsArr = doc.optJSONArray("category")
                        val cats = buildList {
                            if (catsArr != null) {
                                for (c in 0 until catsArr.length()) {
                                    add(catsArr.optString(c, ""))
                                }
                            }
                        }
                        val catText = cats.joinToString(" ")
                        val isSeries = SERIES_HINT_REGEX.containsMatchIn(rawTitle) ||
                            SERIES_HINT_REGEX.containsMatchIn(catText) ||
                            fullLink.contains("-series", ignoreCase = true) ||
                            fullLink.contains("season-", ignoreCase = true)
                        val year = YEAR_REGEX.find(rawTitle)?.groupValues?.getOrNull(1).orEmpty()
                        val langs = extractLanguagesArray("$rawTitle $catText").ifEmpty {
                            if (rawTitle.contains("dual", true) || rawTitle.contains("multi", true) ||
                                catText.contains("dual", true)
                            ) listOf("Hindi", "English") else listOf("Hindi")
                        }
                        add(
                            AnimeSaltItem(
                                id = "hdhub_${fullLink.hashCode().toUInt()}",
                                title = rawTitle,
                                imageUrl = thumb,
                                url = fullLink,
                                type = if (isSeries) "SERIES" else "MOVIE",
                                year = year,
                                availableLanguages = langs
                            )
                        )
                    }
                }.sortedByDescending { item ->
                    UnifiedAnimeMerger.computeTitleMatchScore(query, item.title)
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun discoverPingoraProxyUrl(baseOrigin: String): String {
        return try {
            val (_, html) = AnimeStreamResolver.fetchHtmlIpv4("$baseOrigin/search.html", "$baseOrigin/")
            val match = Regex("""proxyUrl\s*:\s*["'](https?://[^"']+)["']""").find(html)?.groupValues?.getOrNull(1)
            if (!match.isNullOrBlank() && isSafeHttpUrl(match)) {
                cachedPingoraSearchUrl = match
            }
            cachedPingoraSearchUrl
        } catch (_: Throwable) {
            cachedPingoraSearchUrl
        }
    }

    suspend fun fetchHomePreviewItems(limit: Int = 12): List<AnimeSaltItem> = withContext(Dispatchers.IO) {
        val doc = fetchDocument(activeBaseUrl) ?: return@withContext emptyList()
        parseCatalogDocument(doc, query = "").take(limit)
    }

    private fun parseCatalogDocument(doc: Document, query: String): List<AnimeSaltItem> {
        val candidates = doc.select("ul.recent-movies li, li.thumb, .movie-grid article, article.post, .bw_postlist li")
        val results = mutableListOf<AnimeSaltItem>()
        val seenUrls = HashSet<String>()

        fun addAnchor(anchor: Element, imgEl: Element?, containerText: String) {
            val href = anchor.absUrl("href").trim()
            if (!isSafeHttpUrl(href) || !seenUrls.add(href)) return
            val lowerHref = href.lowercase(Locale.US)
            if (lowerHref.contains("/category/") || lowerHref.contains("/tag/") ||
                lowerHref.contains("/page/") || lowerHref.contains("how-to-download") ||
                lowerHref.contains("t.me/") || lowerHref.endsWith("/app/")
            ) {
                return
            }
            val rawTitle = anchor.attr("title")
                .ifBlank { anchor.attr("aria-label") }
                .ifBlank { anchor.text() }
                .ifBlank { containerText }
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (rawTitle.length < 3) return
            val poster = resolveImage(imgEl)
            val isSeries = SERIES_HINT_REGEX.containsMatchIn(rawTitle) || SERIES_HINT_REGEX.containsMatchIn(href)
            val year = YEAR_REGEX.find(rawTitle)?.groupValues?.getOrNull(1).orEmpty()
            val langs = extractLanguagesArray(rawTitle).ifEmpty {
                if (rawTitle.contains("dual", true) || rawTitle.contains("multi", true)) {
                    listOf("Hindi", "English")
                } else {
                    listOf("Hindi")
                }
            }
            results.add(
                AnimeSaltItem(
                    id = "hdhub_${href.hashCode().toUInt()}",
                    title = rawTitle,
                    imageUrl = poster,
                    url = href,
                    type = if (isSeries) "SERIES" else "MOVIE",
                    year = year,
                    availableLanguages = langs
                )
            )
        }

        if (candidates.isNotEmpty()) {
            candidates.forEach { card ->
                val anchor = card.selectFirst("a[href]") ?: return@forEach
                val img = card.selectFirst("img")
                addAnchor(anchor, img, card.text())
            }
        } else {
            doc.select("a[href]:has(img)").forEach { anchor ->
                addAnchor(anchor, anchor.selectFirst("img"), anchor.text())
            }
        }

        if (query.isBlank()) return results.take(24)
        return results.sortedByDescending { item ->
            UnifiedAnimeMerger.computeTitleMatchScore(query, item.title)
        }.take(24)
    }

    suspend fun fetchDetails(postUrl: String): AnimeSaltDetails? = withContext(Dispatchers.IO) {
        val doc = fetchDocument(postUrl) ?: return@withContext null
        val title = doc.selectFirst("h1.entry-title, h1.page-title, h1")?.text()?.trim()
            ?.ifBlank { doc.title().substringBefore(" - ") }.orEmpty()
        if (title.isBlank()) return@withContext null

        val content = doc.selectFirst(".entry-content") ?: doc.selectFirst("main") ?: doc.body()
        val poster = resolveImage(content.selectFirst("img.nx-poster, img"))
            .ifBlank { doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty() }
        val year = YEAR_REGEX.find(title)?.groupValues?.getOrNull(1).orEmpty()
        val genres = doc.select("a[rel=category tag], .post-categories a")
            .map { it.text().trim() }
            .filter { it.isNotBlank() && !it.contains("HDHub", true) }
            .distinct()
            .take(6)

        val synopsis = content.select("p")
            .map { it.text().trim() }
            .firstOrNull { it.length in 40..900 && !it.contains("download", true) && !it.contains("telegram", true) }
            .orEmpty()

        val languages = extractLanguagesArray("$title ${content.text().take(1000)}").ifEmpty {
            listOf("Hindi", "English")
        }

        val parsedEpisodes = mutableListOf<AnimeSaltEpisode>()
        val movieServers = mutableListOf<AnimeSaltServer>()
        var currentSeason = detectSeasonFromRaw(title)

        // Iterate only over heading/row containers (h2, h3, h4, p, li) — NEVER outer <div> wrappers!
        val rowElements = content.select("h2, h3, h4, p, li")
        val seenEpisodeKeys = HashSet<String>()
        val seenMovieLinks = HashSet<String>()

        rowElements.forEach { el ->
            val text = el.text().trim()
            if (text.length < 120) {
                SEASON_HEADING_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { sNum ->
                    if (sNum in 1..40) currentSeason = sNum
                }
            }

            val anchors = el.select("a[href]")
            if (anchors.isNotEmpty()) {
                val epMatch = EPISODE_LABEL_REGEX.find(text)
                if (epMatch != null && text.length < 140) {
                    val epNum = epMatch.groupValues.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    val streamUrls = anchors.mapNotNull { a ->
                        val href = a.absUrl("href").trim()
                        href.takeIf { isSafeHttpUrl(it) && isSupportedMovieHost(it) }
                    }.distinct()
                    if (streamUrls.isNotEmpty() && seenEpisodeKeys.add("s${currentSeason}_e$epNum")) {
                        parsedEpisodes.add(
                            AnimeSaltEpisode(
                                number = epNum.toString(),
                                title = "Episode $epNum",
                                url = encodeEpisodeUrl(postUrl, currentSeason, epNum, streamUrls),
                                imageUrl = poster,
                                seasonNumber = currentSeason
                            )
                        )
                    }
                } else {
                    anchors.forEach { a ->
                        val href = a.absUrl("href").trim()
                        if (isSafeHttpUrl(href) && isSupportedMovieHost(href) && seenMovieLinks.add(href)) {
                            val labelText = a.text().trim().ifBlank { "Stream" }
                            movieServers.add(
                                AnimeSaltServer(
                                    name = normalizeMovieServerLabel(labelText, href),
                                    embedUrl = href,
                                    language = languages.joinToString(", "),
                                    sourceName = SOURCE_NAME
                                )
                            )
                        }
                    }
                }
            }
        }

        // Fallback if post has bare <a> tags outside h2/h3/h4/p/li
        if (parsedEpisodes.isEmpty() && movieServers.isEmpty()) {
            content.select("a[href]").forEach { a ->
                val href = a.absUrl("href").trim()
                if (isSafeHttpUrl(href) && isSupportedMovieHost(href) && seenMovieLinks.add(href)) {
                    movieServers.add(
                        AnimeSaltServer(
                            name = normalizeMovieServerLabel(a.text().trim(), href),
                            embedUrl = href,
                            language = languages.joinToString(", "),
                            sourceName = SOURCE_NAME
                        )
                    )
                }
            }
        }

        val isSeries = parsedEpisodes.size >= 2 || SERIES_HINT_REGEX.containsMatchIn(title)
        val finalEpisodes = if (parsedEpisodes.isNotEmpty()) {
            parsedEpisodes.sortedWith(compareBy({ it.seasonNumber }, { it.number.toIntOrNull() ?: 1 }))
        } else {
            val movieLinks = movieServers.map { it.embedUrl }.distinct()
            if (movieLinks.isEmpty()) emptyList() else listOf(
                AnimeSaltEpisode(
                    number = "1",
                    title = if (isSeries) "Episode 1" else "Full Movie",
                    url = encodeEpisodeUrl(postUrl, currentSeason, 1, movieLinks),
                    imageUrl = poster,
                    seasonNumber = currentSeason
                )
            )
        }

        val seasonsList = finalEpisodes.map { it.seasonNumber }.distinct().sorted().ifEmpty { listOf(1) }

        AnimeSaltDetails(
            id = "hdhub_${postUrl.hashCode().toUInt()}",
            title = title,
            imageUrl = poster,
            synopsis = synopsis,
            type = if (isSeries) "SERIES" else "MOVIE",
            year = year,
            duration = "",
            genres = genres,
            languages = languages,
            totalSeasons = seasonsList.size,
            totalEpisodes = finalEpisodes.size,
            episodes = finalEpisodes,
            availableSeasons = seasonsList,
            relatedItems = emptyList(),
            seriesUrl = postUrl
        )
    }

    suspend fun fetchEpisodeMedia(epUrl: String): EpisodeMediaBundle = withContext(Dispatchers.IO) {
        val rawLinks = if (isHDHubEpisodeUrl(epUrl)) {
            decodeEpisodeLinks(epUrl)
        } else {
            listOf(epUrl).filter { isSafeHttpUrl(it) }
        }
        if (rawLinks.isEmpty()) return@withContext EpisodeMediaBundle(emptyList(), emptyList())

        val expandedServers = coroutineScope {
            rawLinks.take(6).map { link ->
                async {
                    val lower = link.lowercase(Locale.US)
                    if (lower.contains("greenmotors") || lower.contains("gadgetsweb") || lower.contains("hblinks")) {
                        val unwrapped = unwrapRedirectorChain(link, "$activeBaseUrl/")
                        if (unwrapped.isNotEmpty()) {
                            unwrapped.map { target ->
                                AnimeSaltServer(
                                    name = normalizeMovieServerLabel("", target),
                                    embedUrl = target,
                                    sourceName = SOURCE_NAME
                                )
                            }
                        } else {
                            listOf(
                                AnimeSaltServer(
                                    name = normalizeMovieServerLabel("", link),
                                    embedUrl = link,
                                    sourceName = SOURCE_NAME
                                )
                            )
                        }
                    } else {
                        listOf(
                            AnimeSaltServer(
                                name = normalizeMovieServerLabel("", link),
                                embedUrl = link,
                                sourceName = SOURCE_NAME
                            )
                        )
                    }
                }
            }.awaitAll().flatten()
        }

        val deduped = expandedServers
            .distinctBy { it.embedUrl }
            .sortedByDescending { srv ->
                val u = srv.embedUrl.lowercase(Locale.US)
                when {
                    u.contains("hubcloud") -> 100
                    u.contains("hubcdn") -> 96
                    u.contains("pixeldrain") -> 95
                    u.contains("fsl") -> 92
                    u.contains("hdplay4u") -> 90
                    u.contains("hubdrive") -> 88
                    u.contains("playdrive") -> 85
                    u.contains("hdstream4u") -> 82
                    else -> 60
                }
            }

        EpisodeMediaBundle(servers = deduped, downloads = emptyList())
    }

    private fun detectSeasonFromRaw(title: String): Int {
        return SEASON_HEADING_REGEX.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    }

    private fun normalizeMovieServerLabel(rawLabel: String, url: String): String {
        val l = url.lowercase(Locale.US)
        val base = when {
            l.contains("hdplay4u") -> "HDPlay4u"
            l.contains("playdrive") -> "PlayDrive"
            l.contains("hdstream4u") -> "HDStream4u"
            l.contains("hubcloud") -> "HubCloud"
            l.contains("hubcdn") -> "HubCDN"
            l.contains("pixeldrain") -> "Pixeldrain"
            l.contains("fsl") -> "FSL Cloud"
            l.contains("hubdrive") -> "HubDrive"
            l.contains("advtpe") || l.contains("streamtape") -> "StreamPlayer"
            else -> rawLabel.replace(Regex("""\s+"""), " ").trim().take(24).ifBlank { "Stream" }
        }
        val quality = Regex("""\b(480p|720p|1080p|2160p|4k)\b""", RegexOption.IGNORE_CASE)
            .find(rawLabel)?.value?.uppercase(Locale.US).orEmpty()
        return if (quality.isNotBlank() && !base.contains(quality, true)) "$base $quality" else base
    }
}
