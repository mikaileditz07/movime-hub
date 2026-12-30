package com.movime.hub.data.anime

import android.util.Base64
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamType
import com.movime.hub.model.extractLanguagesArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeUnit

data class SniffedVideoStream(
    val url: String,
    val headers: Map<String, String>,
    val referer: String = headers["Referer"].orEmpty(),
    val isHls: Boolean = true,
    val embeddedAudioLanguages: List<String> = emptyList(),
    val offlineDownloadId: String = "",
    val qualityVariants: List<com.movime.hub.model.AnimeStreamQualityVariant> = emptyList(),
    val audioTrackUrl: String = "",
    val audioTrackMap: Map<String, String> = emptyMap(),
    val subtitles: List<com.movime.hub.model.AnimeSubtitleTrack> = emptyList()
)

data class RareResolvedMedia(
    val directUrl: String? = null,
    val embedUrl: String? = null,
    val pageUrl: String = "",
    val qualityLabel: String? = null,
    val directReferer: String = "",
    val headers: Map<String, String> = emptyMap(),
    val embeddedAudioLanguages: List<String> = emptyList()
)

object AnimeStreamResolver {

    const val MOBILE_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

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

    private val dohIpCache = java.util.concurrent.ConcurrentHashMap<String, List<InetAddress>>()
    private val dohFailedAtCache = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @Volatile
    private var dohEnabled: Boolean = true

    fun setDohEnabled(enabled: Boolean) {
        dohEnabled = enabled
        com.movime.hub.data.network.MovimeDnsManager.applyMode(
            if (enabled) com.movime.hub.data.network.MovimeDnsManager.getMode().let {
                if (it == com.movime.hub.data.network.DohMode.SYSTEM) com.movime.hub.data.network.DohMode.CLOUDFLARE else it
            } else com.movime.hub.data.network.DohMode.SYSTEM
        )
    }

    fun setDohMode(modeId: String) {
        val mode = com.movime.hub.data.network.DohMode.fromId(modeId)
        dohEnabled = mode != com.movime.hub.data.network.DohMode.SYSTEM
        com.movime.hub.data.network.MovimeDnsManager.applyMode(mode)
        dohIpCache.clear()
        dohFailedAtCache.clear()
    }

    fun isDohEnabled(): Boolean = dohEnabled

    private val dohBootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(1500, TimeUnit.MILLISECONDS)
            .readTimeout(1500, TimeUnit.MILLISECONDS)
            .callTimeout(1800, TimeUnit.MILLISECONDS)
            .build()
    }

    private fun isValidPublicIpv4(addr: InetAddress): Boolean {
        if (addr !is Inet4Address) return false
        val b = addr.address
        if (b.size != 4) return false
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        if (b0 == 0 || b0 == 127 || b0 == 10) return false
        if (b0 == 172 && b1 in 16..31) return false
        if (b0 == 192 && b1 == 168) return false
        if (b0 == 169 && b1 == 254) return false
        if (b0 == 100 && b1 in 64..127) return false
        return !addr.isAnyLocalAddress &&
            !addr.isLoopbackAddress &&
            !addr.isLinkLocalAddress &&
            !addr.isSiteLocalAddress
    }

    private fun parseIpv4Bytes(ipStr: String): ByteArray? {
        val parts = ipStr.trim().split(".")
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0..3) {
            val n = parts[i].toIntOrNull() ?: return null
            if (n !in 0..255) return null
            bytes[i] = n.toByte()
        }
        val b0 = bytes[0].toInt() and 0xFF
        if (b0 == 0 || b0 == 127) return null
        return bytes
    }

    private fun resolveViaDohIpv4(hostname: String): List<InetAddress> {
        val cleanHost = hostname.trim().lowercase(Locale.US)
        val lastFail = dohFailedAtCache[cleanHost] ?: 0L
        if (System.currentTimeMillis() - lastFail < 20_000L) {
            return emptyList()
        }
        val enc = URLEncoder.encode(cleanHost, "UTF-8")
        val dohUrls = listOf(
            "https://1.1.1.1/dns-query?name=$enc&type=A",
            "https://1.0.0.1/dns-query?name=$enc&type=A",
            "https://8.8.8.8/resolve?name=$enc&type=A"
        )
        for (dohUrl in dohUrls) {
            try {
                val req = Request.Builder()
                    .url(dohUrl)
                    .get()
                    .header("Accept", "application/dns-json")
                    .header("User-Agent", MOBILE_USER_AGENT)
                    .build()
                dohBootstrapClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    if (!body.trimStart().startsWith("{")) return@use
                    val root = JSONObject(body)
                    val answers = root.optJSONArray("Answer") ?: return@use
                    val resolved = mutableListOf<InetAddress>()
                    for (i in 0 until answers.length()) {
                        val ans = answers.optJSONObject(i) ?: continue
                        if (ans.optInt("type") == 1) {
                            val ipData = ans.optString("data", "").trim()
                            val bytes = parseIpv4Bytes(ipData)
                            if (bytes != null) {
                                val inet = InetAddress.getByAddress(cleanHost, bytes)
                                if (isValidPublicIpv4(inet)) {
                                    resolved.add(inet)
                                }
                            }
                        }
                    }
                    if (resolved.isNotEmpty()) {
                        dohFailedAtCache.remove(cleanHost)
                        return resolved
                    }
                }
            } catch (_: Throwable) {
            }
        }
        dohFailedAtCache[cleanHost] = System.currentTimeMillis()
        return emptyList()
    }

    /**
     * Refreshes a host's cached IP via DNS-over-HTTPS when an HTTP connection fails or resets
     * due to ISP transparent proxy or DNS sinkholing.
     */
    fun refreshHostViaDoh(urlOrHost: String): Boolean {
        val cleanHost = runCatching {
            if (urlOrHost.startsWith("http://", true) || urlOrHost.startsWith("https://", true)) {
                URL(urlOrHost).host.orEmpty()
            } else {
                urlOrHost
            }
        }.getOrDefault(urlOrHost).trim().lowercase(Locale.US)
        if (cleanHost.isBlank()) return false
        com.movime.hub.data.network.MovimeDnsManager.evictHost(cleanHost)
        dohFailedAtCache.remove(cleanHost)
        val dohList = resolveViaDohIpv4(cleanHost)
        return if (dohList.isNotEmpty()) {
            dohIpCache[cleanHost] = dohList
            true
        } else {
            false
        }
    }

    /**
     * DoH-FIRST IPv4 resolver powered by [MovimeDnsManager] (Cloudflare 1.1.1.1 / Google 8.8.8.8 / AdGuard).
     * Queries encrypted DNS BEFORE ISP DNS so Indian 5G carriers cannot serve fake block-page public IPs.
     */
    val ipv4Dns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val cleanHost = hostname.trim().lowercase(Locale.US)
            if (cleanHost.isBlank()) return emptyList()
            if (!dohEnabled) {
                return runCatching { Dns.SYSTEM.lookup(cleanHost) }.getOrDefault(emptyList())
            }
            return runCatching {
                com.movime.hub.data.network.MovimeDnsManager.lookup(cleanHost)
            }.getOrElse {
                val fallback = resolveViaDohIpv4(cleanHost)
                if (fallback.isNotEmpty()) fallback
                else runCatching { Dns.SYSTEM.lookup(cleanHost) }.getOrDefault(emptyList())
            }
        }
    }

    /**
     * Shared high-speed IPv4-only OkHttpClient with tight mobile timeouts
     * (connect = 5s, read = 8s, write = 5s), HTTP/2 multiplexing, connection pooling,
     * and Cloudflare DoH-first DNS (https://1.1.1.1/dns-query).
     */
    val ipv4HttpClient: OkHttpClient by lazy {
        val fastDispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 20
        }
        OkHttpClient.Builder()
            .dispatcher(fastDispatcher)
            .dns(ipv4Dns)
            .protocols(listOf(okhttp3.Protocol.HTTP_2, okhttp3.Protocol.HTTP_1_1))
            .connectionPool(okhttp3.ConnectionPool(16, 2, TimeUnit.MINUTES))
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Fast IPv4 client for probing stream headers so dead candidates fail quickly while giving real mobile networks enough headroom.
     */
    val ipv4ProbeHttpClient: OkHttpClient by lazy {
        ipv4HttpClient.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3500, TimeUnit.MILLISECONDS)
            .callTimeout(4000, TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * Shared IPv4-only OkHttpClient for ExoPlayer media streaming (shares connection pool & ipv4Dns with [ipv4HttpClient]).
     */
    val ipv4StreamHttpClient: OkHttpClient by lazy {
        ipv4HttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Dedicated high-throughput IPv4-only OkHttpClient for offline Media3 downloads with
     * generous 45s read timeout, expanded ConnectionPool (16 connections), and 16 per-host
     * concurrent segment slots so large MP4/HLS downloads never stall or drop near completion.
     */
    val ipv4DownloadHttpClient: OkHttpClient by lazy {
        val dlDispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }
        ipv4HttpClient.newBuilder()
            .dispatcher(dlDispatcher)
            .connectionPool(okhttp3.ConnectionPool(16, 2, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val NON_STREAMABLE_OR_BLOCKED_HOSTS = listOf(
        "vikingfile.", "gdflix.", "filepress.", "gdtot.", "hubcloud.",
        "katdrive.", "driveleech.", "driveseed.", "pixeldrain.", "mega.nz",
        "mega.co.nz", "1fichier.", "gofile.io", "mediafire.com", "terabox.",
        "workupload.", "send.cm", "drop.download", "usersdrive.", "hexupload.",
        "clicknupload.", "bowfile.", "filebee.", "fastdl.", "bollyflix",
        "dlbeta.", "dl.rare", "t.me/", "telegram."
    )

    private val NON_STREAMABLE_SERVER_LABEL_KEYWORDS = listOf(
        "hubcloud", "dlbeta", "gdflix", "filepress", "gdtot", "mega",
        "pixeldrain", "katdrive", "driveleech", "driveseed", "1fichier",
        "mediafire", "terabox", "fastdl", "vikingfile", "telegram", "fast cloud"
    )

    fun isDownloadOrVerificationLabel(label: String): Boolean {
        val lower = label.lowercase(Locale.US).trim()
        if (lower.isBlank()) return false
        if (lower.contains("megacloud")) return false
        return NON_STREAMABLE_SERVER_LABEL_KEYWORDS.any { lower.contains(it) }
    }

    private val FIREPLAYER_VIDEO_HASH_REGEX = Regex("""/video/([A-Za-z0-9_-]{8,})""")

    fun isHDHub4uMovieStreamHost(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("playdrive") ||
            lower.contains("hubcloud") ||
            lower.contains("pixeldrain") ||
            lower.contains("fsl") ||
            lower.contains("hubdrive") ||
            lower.contains("hdstream4u") ||
            lower.contains("hubcdn") ||
            lower.contains("gamerxyt") ||
            lower.contains("hblinks") ||
            lower.contains("gadgetsweb") ||
            lower.contains("greenmotors") ||
            lower.contains("advtpe") ||
            lower.contains("streamtape") ||
            lower.contains("hbplay.pages.dev") ||
            lower.contains("play4u.pages.dev") ||
            lower.contains("r2.cloudflarestorage.com") ||
            lower.contains("r2.dev/")
    }

    fun isNonStreamableFileHost(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return NON_STREAMABLE_OR_BLOCKED_HOSTS.any { lower.contains(it.trim()) }
    }

    fun isHiAnimeEmbedHost(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("zokoanime") ||
            lower.contains("zokostream") ||
            lower.contains("megacloud") ||
            lower.contains("vidstreaming") ||
            lower.contains("vidcloud") ||
            lower.contains("rapid-cloud") ||
            lower.contains("dokicloud") ||
            lower.contains("rabbitstream") ||
            lower.contains("hianime.")
    }

    /**
     * Returns true if the URL is a file-download locker or a raw scraper post page
     * that should never be loaded inside the video player.
     */
    fun isBlockedLandingPageUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US).trim()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return true
        if (isHiAnimeEmbedHost(lower)) return false
        if (isNonStreamableFileHost(lower)) return true
        if (lower.contains("rareanimes.") &&
            !lower.contains("argon.") &&
            !lower.contains("zipper") &&
            !lower.contains("streambeta") &&
            !lower.contains("razorshell") &&
            !lower.contains("animetoonhindi") &&
            !lower.contains("watch") &&
            !lower.contains("player") &&
            !lower.contains("embed") &&
            !lower.contains("video") &&
            !isDirectVideoStreamUrl(lower)
        ) {
            return true
        }
        if ((lower.contains("animesalt.") || lower.contains("watchanimeworld.")) &&
            !lower.contains("player.php") &&
            !lower.contains("trembed=") &&
            !lower.contains("/embed/") &&
            !lower.contains("/video/") &&
            !isDirectVideoStreamUrl(lower)
        ) {
            return true
        }
        return false
    }

    fun isIframeOnlyBlobHost(url: String): Boolean {
        val u = url.lowercase(Locale.US)
        return u.contains("short.icu") ||
            u.contains("abysscdn") ||
            u.contains("abyss.") ||
            u.contains("hydrax")
    }

    fun isRareServerUrl(url: String): Boolean {
        val u = url.lowercase(Locale.US)
        return u.contains("animetoonhindi") ||
            u.contains("razorshell") ||
            u.contains("rareanimes") ||
            u.contains("raretoons") ||
            u.contains("zipper") ||
            u.contains("streambeta") ||
            u.contains("argon")
    }

    fun isRavokOrZephyrixDirectServer(url: String, name: String = ""): Boolean {
        val u = url.lowercase(Locale.US)
        val n = name.lowercase(Locale.US)
        if (FIREPLAYER_VIDEO_HASH_REGEX.containsMatchIn(u)) return true
        return u.contains("/video/") &&
            (u.contains("ravok") ||
                u.contains("cybervynx") ||
                u.contains("zephyrix") ||
                u.contains("zephyrflick") ||
                u.contains("ascdn") ||
                u.contains("as-cdn") ||
                u.contains("smoothpre") ||
                u.contains("watchanimeworld") ||
                n.contains("ravok") ||
                n.contains("zephyrix") ||
                n.contains("cybervynx"))
    }

    fun isDirectVideoStreamUrl(rawUrl: String): Boolean {
        val u = rawUrl.lowercase(Locale.US)
        if (!u.startsWith("http://") && !u.startsWith("https://")) return false
        val noise = listOf(
            ".js", ".css", ".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg", ".woff", ".ttf",
            ".vtt", ".srt", ".ts", ".m4s", ".aac", ".key", ".json", "seg-", "segment", "chunk-",
            "/api/playlist", "doubleclick", "googlesyndication", "popads", "adsterra",
            "propeller", "exoclick", "analytics", "favicon"
        )
        if (noise.any { u.contains(it) }) return false
        return u.contains(".m3u8") ||
            u.contains("m3u8") ||
            u.contains(".mp4") ||
            u.contains(".mkv") ||
            u.contains(".webm") ||
            u.contains("/hls/") ||
            u.contains("/manifest") ||
            u.contains("master.txt") ||
            u.contains("videoplayback") ||
            u.contains("fast4speed") ||
            u.contains("wixmp.com") ||
            u.contains("wixstatic.com") ||
            u.contains("sharepoint.com") ||
            u.contains("r2.dev/") ||
            u.contains("r2.cloudflarestorage.com/") ||
            u.contains("response-content-disposition=") ||
            u.contains("workers.dev/") ||
            u.contains("/api/file/")
    }

    fun filterAndPrioritizeServers(servers: List<AnimeSaltServer>): List<AnimeSaltServer> {
        val streamable = servers.filterNot { srv ->
            val isMovieHostAllowed = srv.sourceName.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true) &&
                (isHDHub4uMovieStreamHost(srv.embedUrl) || isDirectVideoStreamUrl(srv.embedUrl))
            if (isMovieHostAllowed) {
                false
            } else {
                isNonStreamableFileHost(srv.embedUrl) ||
                    isBlockedLandingPageUrl(srv.embedUrl) ||
                    isDownloadOrVerificationLabel(srv.name)
            }
        }
        return streamable.sortedByDescending { srv ->
            val u = srv.embedUrl.lowercase(Locale.US)
            val n = srv.name.lowercase(Locale.US)
            when {
                srv.sourceName.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true) -> when {
                    u.contains("pixeldrain") || n.contains("pixeldrain") -> 102
                    u.contains("fsl") || n.contains("fsl") -> 100
                    u.contains("hubcloud") || n.contains("hubcloud") -> 98
                    u.contains("playdrive") || n.contains("playdrive") -> 95
                    u.contains("hubdrive") || n.contains("hubdrive") -> 90
                    else -> 85
                }
                n.contains("ravok") || u.contains("ravok") || u.contains("ascdn") || u.contains("as-cdn") -> 100
                n.contains("zephyrix") || u.contains("zephyrix") || u.contains("zephyrflick") -> 95
                FIREPLAYER_VIDEO_HASH_REGEX.containsMatchIn(u) -> 92
                u.contains("cybervynx") || u.contains("smoothpre") -> 80
                isIframeOnlyBlobHost(u) -> 15
                isRareServerUrl(u) ||
                    srv.sourceName.equals(RareAnimesScraper.SOURCE_NAME, ignoreCase = true) ||
                    n.contains("watchmult") ||
                    n.contains("multiquality") ||
                    n.contains("multquality") -> 75
                srv.sourceName.equals(HiAnimeScraper.SOURCE_NAME, ignoreCase = true) ||
                    n.contains("hianime") -> when {
                    n.contains("dub") && n.contains("zokoanime") -> 70
                    n.contains("dub") && n.contains("hd-1") -> 69
                    n.contains("dub") -> 68
                    n.contains("zokoanime") -> 64
                    n.contains("hd-1") -> 63
                    else -> 62
                }
                else -> 20
            }
        }
    }

    private fun mergeCookieHeaders(vararg cookieStrings: String): String {
        val map = LinkedHashMap<String, String>()
        for (raw in cookieStrings) {
            if (raw.isBlank()) continue
            raw.split(";").forEach { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val k = trimmed.substring(0, eq).trim()
                    val v = trimmed.substring(eq + 1).trim()
                    if (k.isNotBlank()) {
                        map[k] = v
                    }
                }
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /**
     * Extracts real embedded audio track languages from an HLS master playlist (`#EXT-X-MEDIA:TYPE=AUDIO`).
     */
    fun parseHlsManifestAudioLanguages(manifestText: String): List<String> {
        if (!manifestText.contains("#EXT-X-MEDIA", ignoreCase = true)) return emptyList()
        val found = mutableListOf<String>()
        val nameRegex = Regex("""NAME="([^"]+)"""", RegexOption.IGNORE_CASE)
        val langRegex = Regex("""LANGUAGE="([^"]+)"""", RegexOption.IGNORE_CASE)

        for (rawLine in manifestText.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("#EXT-X-MEDIA", ignoreCase = true)) continue
            if (!line.contains("TYPE=AUDIO", ignoreCase = true)) continue

            val rawName = nameRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val rawLang = langRegex.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val normalized = normalizeAudioLanguageLabel(rawName, rawLang)
            if (normalized.isNotBlank() && found.none { it.equals(normalized, ignoreCase = true) }) {
                found.add(normalized)
            }
        }
        return found
    }

    fun normalizeAudioLanguageLabel(rawName: String, rawLangCode: String = ""): String {
        val combined = "$rawName $rawLangCode".lowercase(Locale.US)
        return when {
            combined.contains("hindi") || rawLangCode.equals("hi", true) || rawLangCode.equals("hin", true) -> "Hindi"
            combined.contains("english") || rawLangCode.equals("en", true) || rawLangCode.equals("eng", true) -> "English"
            combined.contains("japanese") || rawLangCode.equals("ja", true) || rawLangCode.equals("jpn", true) -> "Japanese"
            combined.contains("tamil") || rawLangCode.equals("ta", true) || rawLangCode.equals("tam", true) -> "Tamil"
            combined.contains("telugu") || rawLangCode.equals("te", true) || rawLangCode.equals("tel", true) -> "Telugu"
            combined.contains("malayalam") || rawLangCode.equals("ml", true) || rawLangCode.equals("mal", true) -> "Malayalam"
            combined.contains("kannada") || rawLangCode.equals("kn", true) || rawLangCode.equals("kan", true) -> "Kannada"
            combined.contains("bengali") || combined.contains("bangla") || rawLangCode.equals("bn", true) || rawLangCode.equals("ben", true) -> "Bengali"
            combined.contains("korean") || rawLangCode.equals("ko", true) || rawLangCode.equals("kor", true) -> "Korean"
            rawName.isNotBlank() && !rawName.equals("und", true) -> rawName
            rawLangCode.isNotBlank() && !rawLangCode.equals("und", true) -> {
                Locale(rawLangCode).getDisplayLanguage(Locale.US).replaceFirstChar { it.uppercase() }
            }
            else -> ""
        }
    }

    /**
     * Probes a candidate direct stream URL over IPv4 across candidate Referer/Origin header profiles
     * and returns a verified [SniffedVideoStream] whose headers respond with HTTP 200/206 (never 403),
     * including any real `#EXT-X-MEDIA:TYPE=AUDIO` tracks parsed directly from the HLS master playlist.
     */
    fun probeStreamWithBestHeaders(
        candidateUrl: String,
        candidateReferers: List<String>,
        cookies: String = ""
    ): SniffedVideoStream? {
        if (!candidateUrl.startsWith("http://", ignoreCase = true) &&
            !candidateUrl.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        val lowerUrl = candidateUrl.lowercase(Locale.US)
        val isLikelyHls = lowerUrl.contains(".m3u8") ||
            lowerUrl.contains("m3u8") ||
            lowerUrl.contains("master.txt") ||
            lowerUrl.contains("/hls/") ||
            lowerUrl.contains("/manifest")

        val candidateHost = runCatching { URL(candidateUrl).host.orEmpty() }.getOrDefault("")
        val selfOriginRef = runCatching {
            val u = URL(candidateUrl)
            "${u.protocol}://${u.host}/"
        }.getOrDefault("")

        val distinctReferers = (candidateReferers + listOf(selfOriginRef, ""))
            .map { it.trim() }
            .distinct()

        for (ref in distinctReferers) {
            val refHost = if (ref.isNotBlank()) {
                runCatching { URL(ref).host.orEmpty() }.getOrDefault("")
            } else ""
            val refOrigin = if (ref.isNotBlank()) {
                runCatching {
                    val u = URL(ref)
                    "${u.protocol}://${u.host}"
                }.getOrDefault("")
            } else ""
            val isSameOrigin = candidateHost.isNotBlank() && candidateHost.equals(refHost, ignoreCase = true)
            val secFetchSite = if (isSameOrigin) "same-origin" else "cross-site"

            val headerProfiles = buildList {
                if (ref.isNotBlank()) {
                    // Profile 1: Full browser XHR headers (Referer + Origin + Sec-Fetch-*)
                    add(
                        buildMap {
                            put("User-Agent", MOBILE_USER_AGENT)
                            put("Accept", "*/*")
                            put("Accept-Language", "en-US,en;q=0.9")
                            put("Referer", ref)
                            if (refOrigin.isNotBlank()) put("Origin", refOrigin)
                            put("Sec-Fetch-Dest", "empty")
                            put("Sec-Fetch-Mode", "cors")
                            put("Sec-Fetch-Site", secFetchSite)
                            if (cookies.isNotBlank()) put("Cookie", cookies)
                        }
                    )
                    // Profile 2: Referer only (no Origin header)
                    add(
                        buildMap {
                            put("User-Agent", MOBILE_USER_AGENT)
                            put("Accept", "*/*")
                            put("Accept-Language", "en-US,en;q=0.9")
                            put("Referer", ref)
                            if (cookies.isNotBlank()) put("Cookie", cookies)
                        }
                    )
                } else {
                    // Profile 3: Minimal headers (User-Agent + Cookie only)
                    add(
                        buildMap {
                            put("User-Agent", MOBILE_USER_AGENT)
                            put("Accept", "*/*")
                            put("Accept-Language", "en-US,en;q=0.9")
                            if (cookies.isNotBlank()) put("Cookie", cookies)
                        }
                    )
                }
            }

            for (headers in headerProfiles) {
                try {
                    val reqBuilder = Request.Builder()
                        .url(candidateUrl)
                        .get()
                    for ((k, v) in headers) {
                        reqBuilder.header(k, v)
                    }
                    if (!isLikelyHls) {
                        reqBuilder.header("Range", "bytes=0-2047")
                    }
                    ipv4ProbeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.code in 200..299) {
                            val contentType = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                            val effectiveUrl = resp.request.url.toString().ifBlank { candidateUrl }
                            if (!isLikelyHls && !contentType.contains("mpegurl") && !contentType.contains("m3u8")) {
                                // Reject HTML error pages pretending to be MP4
                                if (contentType.contains("text/html")) {
                                    return@use
                                }
                                return SniffedVideoStream(
                                    url = effectiveUrl,
                                    headers = headers,
                                    referer = headers["Referer"].orEmpty(),
                                    isHls = false,
                                    embeddedAudioLanguages = emptyList()
                                )
                            }

                            val headText = resp.body?.source()?.let { src ->
                                src.request(16384)
                                src.buffer.clone().readString(
                                    minOf(16384L, src.buffer.size),
                                    Charsets.UTF_8
                                )
                            }.orEmpty().trimStart()

                            val isActualHls = headText.startsWith("#EXTM3U", ignoreCase = true)
                            if (isLikelyHls && !isActualHls) {
                                // Reject fake 200 responses like "security error" or HTML error pages
                                return@use
                            }
                            val parsedAudioLangs = if (isActualHls) {
                                parseHlsManifestAudioLanguages(headText)
                            } else {
                                emptyList()
                            }
                            return SniffedVideoStream(
                                url = effectiveUrl,
                                headers = headers,
                                referer = headers["Referer"].orEmpty(),
                                isHls = isActualHls || isLikelyHls,
                                embeddedAudioLanguages = parsedAudioLangs
                            )
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }
        return null
    }

    /**
     * Dedicated IPv4 client with automatic redirects disabled so [fetchHtmlIpv4] can manually follow
     * up to 6 HTTP 3xx hops and update the `Referer` header on every hop—matching Samir's LumiPlay 1:1.
     */
    private val ipv4ManualRedirectClient: OkHttpClient by lazy {
        ipv4HttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Fetches a sub-frame HTML page over IPv4 without following 3xx redirects (so Chromium WebView handles
     * redirects like `short.icu` -> `abysscdn.com` natively and updates the iframe origin), and when the
     * final `200 OK` `text/html` player document arrives, injects `<script>[scriptToInject]</script>` into
     * `<head>` while stripping `Content-Security-Policy` headers so the Custom ExoPlayer bridge runs inside the iframe!
     */
    fun fetchSubframeHtmlWithInjectedScript(
        reqUrl: String,
        requestHeaders: Map<String, String>,
        fallbackReferer: String,
        cookies: String,
        scriptToInject: String
    ): Triple<String, Map<String, String>, ByteArray>? {
        val lower = reqUrl.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val pathOnly = lower.substringBefore("?").substringBefore("#")
        val skipExtensions = listOf(
            ".js", ".css", ".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg", ".ico",
            ".woff", ".woff2", ".ttf", ".eot", ".mp4", ".m3u8", ".ts", ".m4s", ".aac",
            ".vtt", ".srt", ".wasm", ".json", ".xml", ".mp3"
        )
        if (skipExtensions.any { pathOnly.endsWith(it) }) return null

        val acceptHeader = requestHeaders["Accept"] ?: requestHeaders["accept"] ?: ""
        val secFetchDest = requestHeaders["Sec-Fetch-Dest"] ?: requestHeaders["sec-fetch-dest"] ?: ""
        val isLikelyDocument = secFetchDest.equals("iframe", ignoreCase = true) ||
            secFetchDest.equals("document", ignoreCase = true) ||
            acceptHeader.contains("text/html", ignoreCase = true) ||
            acceptHeader.isBlank()
        if (!isLikelyDocument) return null

        return try {
            val reqBuilder = Request.Builder()
                .url(reqUrl)
                .get()
            var hasReferer = false
            var hasUserAgent = false
            for ((k, v) in requestHeaders) {
                if (k.equals("Accept-Encoding", ignoreCase = true)) continue
                if (k.equals("Referer", ignoreCase = true)) hasReferer = true
                if (k.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
                reqBuilder.header(k, v)
            }
            if (!hasUserAgent) {
                reqBuilder.header("User-Agent", MOBILE_USER_AGENT)
            }
            if (!hasReferer && fallbackReferer.isNotBlank()) {
                reqBuilder.header("Referer", fallbackReferer)
            }
            if (cookies.isNotBlank() && requestHeaders.keys.none { it.equals("Cookie", ignoreCase = true) }) {
                reqBuilder.header("Cookie", cookies)
            }

            ipv4ManualRedirectClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code in 300..399) {
                    // Let Chromium WebView follow 3xx redirects natively so the iframe's window.location updates
                    return null
                }
                if (resp.code !in 200..299) {
                    return null
                }
                val contentType = resp.header("Content-Type").orEmpty()
                if (!contentType.contains("text/html", ignoreCase = true)) {
                    return null
                }
                val rawHtml = resp.body?.string().orEmpty()
                if (rawHtml.isBlank()) return null

                val injectionTag = "<script>$scriptToInject</script>"
                val modifiedHtml = when {
                    rawHtml.contains("<head>", ignoreCase = true) ->
                        rawHtml.replaceFirst(Regex("(?i)<head>"), "<head>$injectionTag")
                    rawHtml.contains("<body", ignoreCase = true) ->
                        "$injectionTag$rawHtml"
                    else ->
                        "$injectionTag$rawHtml"
                }

                val filteredHeaders = LinkedHashMap<String, String>()
                for (name in resp.headers.names()) {
                    val lowerName = name.lowercase(Locale.US)
                    if (lowerName == "content-security-policy" ||
                        lowerName == "content-security-policy-report-only" ||
                        lowerName == "x-frame-options" ||
                        lowerName == "content-length" ||
                        lowerName == "content-encoding" ||
                        lowerName == "transfer-encoding"
                    ) {
                        continue
                    }
                    val value = resp.header(name)
                    if (!value.isNullOrBlank()) {
                        filteredHeaders[name] = value
                    }
                }
                val encoding = contentType.substringAfter("charset=", "UTF-8").substringBefore(";").trim().ifBlank { "UTF-8" }
                Triple(encoding, filteredHeaders, modifiedHtml.toByteArray(Charsets.UTF_8))
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isEmptyOrIspBlockedHtml(html: String): Boolean {
        val trimmed = html.trim()
        if (trimmed.isBlank()) return true
        val lower = trimmed.lowercase(Locale.US)
        if (trimmed.length < 180 &&
            !lower.contains("<a") &&
            !lower.contains("<iframe") &&
            !lower.contains("<article") &&
            !lower.contains("<script") &&
            !lower.contains("{")
        ) {
            return true
        }
        val isShortPage = trimmed.length < 12_000
        if (isShortPage && (
                lower.contains("site has been blocked") ||
                lower.contains("access to this site has been blocked") ||
                lower.contains("department of telecommunications") ||
                lower.contains("as per the instructions of competent authority") ||
                lower.contains("blocked as per the order") ||
                lower.contains("url has been blocked") ||
                lower.contains("website is blocked") ||
                lower.contains("this site can't be reached") ||
                (lower.contains("blocked") && (lower.contains("jio") || lower.contains("airtel") || lower.contains("dot ") || lower.contains("court order")))
            )
        ) {
            return true
        }
        return false
    }

    /**
     * Exact OkHttp IPv4 equivalent of Samir's LumiPlay `fetchHtmlIpv4`:
     * Manually follows up to 6 HTTP 3xx redirects over IPv4 while updating `Referer` (`ref = current`)
     * on each hop and never sending `Sec-Fetch-Dest: iframe` on shortlink/page requests.
     *
     * Automatically calls [refreshHostViaDoh] and retries ONCE over DoH IPv4 whenever the initial
     * request fails, times out, returns a non-2xx status, or yields an empty / ISP-blocked page
     * (common on Indian 5G mobile networks).
     */
    fun fetchHtmlIpv4(startUrl: String, initialReferer: String = ""): Pair<String, String> {
        if (!startUrl.startsWith("http://", ignoreCase = true) &&
            !startUrl.startsWith("https://", ignoreCase = true)
        ) {
            return startUrl to ""
        }

        fun executeManualRedirects(): Triple<String, String, Int> {
            var current = startUrl
            var ref = initialReferer
            for (hop in 0 until 6) {
                val reqBuilder = Request.Builder()
                    .url(current)
                    .get()
                    .header("User-Agent", MOBILE_USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                if (ref.isNotBlank()) {
                    reqBuilder.header("Referer", ref)
                }
                ipv4ManualRedirectClient.newCall(reqBuilder.build()).execute().use { resp ->
                    val code = resp.code
                    if (code in 300..399) {
                        val loc = resp.header("Location").orEmpty().trim()
                        if (loc.isBlank()) return Triple(current, "", code)
                        val nextUrl = runCatching {
                            URL(URL(current), loc).toString()
                        }.getOrDefault(loc)
                        ref = current
                        current = nextUrl
                    } else {
                        val body = if (code in 200..299) resp.body?.string().orEmpty() else ""
                        return Triple(current, body, code)
                    }
                }
            }
            return Triple(current, "", 0)
        }

        val firstAttempt = try {
            executeManualRedirects()
        } catch (_: Throwable) {
            null
        }

        if (firstAttempt != null) {
            val (finalUrl, body, code) = firstAttempt
            if (code in 200..299 && !isEmptyOrIspBlockedHtml(body)) {
                return finalUrl to body
            }
            // Retry once via DoH IPv4 when ISP returned an empty/blocked/error page on mobile data
            val refreshed = refreshHostViaDoh(startUrl) ||
                (finalUrl != startUrl && refreshHostViaDoh(finalUrl))
            if (refreshed) {
                val retryAttempt = try {
                    executeManualRedirects()
                } catch (_: Throwable) {
                    null
                }
                if (retryAttempt != null && retryAttempt.third in 200..299 && !isEmptyOrIspBlockedHtml(retryAttempt.second)) {
                    return retryAttempt.first to retryAttempt.second
                }
            }
            return finalUrl to (if (isEmptyOrIspBlockedHtml(body)) "" else body)
        }

        // Initial request threw (timeout / reset / DNS failure): refresh via DoH and retry once
        if (refreshHostViaDoh(startUrl)) {
            return try {
                val retryAttempt = executeManualRedirects()
                val body = if (retryAttempt.third in 200..299 && !isEmptyOrIspBlockedHtml(retryAttempt.second)) {
                    retryAttempt.second
                } else {
                    ""
                }
                retryAttempt.first to body
            } catch (_: Throwable) {
                startUrl to ""
            }
        }
        return startUrl to ""
    }

    /**
     * Executes an HTTP POST form request over IPv4 using [ipv4HttpClient],
     * with automatic DoH IPv4 refresh + 1 retry on network failure or empty/error response.
     */
    fun postFormIpv4(
        url: String,
        formFields: Map<String, String>,
        referer: String = "",
        extraHeaders: Map<String, String> = emptyMap()
    ): String {
        fun buildReq(): Request {
            val formBuilder = FormBody.Builder()
            for ((k, v) in formFields) {
                formBuilder.add(k, v)
            }
            val reqBuilder = Request.Builder()
                .url(url)
                .post(formBuilder.build())
                .header("User-Agent", MOBILE_USER_AGENT)
                .header("Accept", "*/*")
                .header("Accept-Language", "en-US,en;q=0.9")
            if (referer.isNotBlank()) {
                reqBuilder.header("Referer", referer)
            }
            for ((k, v) in extraHeaders) {
                reqBuilder.header(k, v)
            }
            return reqBuilder.build()
        }
        val firstResult = try {
            ipv4HttpClient.newCall(buildReq()).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
        } catch (_: Throwable) {
            null
        }
        if (!firstResult.isNullOrBlank()) return firstResult
        if (refreshHostViaDoh(url)) {
            return try {
                ipv4HttpClient.newCall(buildReq()).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
            } catch (_: Throwable) {
                ""
            }
        }
        return ""
    }

    /**
     * Resolves Ravok / Zephyrix / Cybervynx / AsCDN / Smoothpre `/video/{hash}` URLs
     * via `GET /video/{hash}` (to establish session cookies & follow CDN redirects) +
     * `POST /player/index.php?data={hash}&do=getVideo` over IPv4, prioritizing the signed
     * `securedLink` first and probing both header profiles in parallel.
     */
    suspend fun resolveRavokStreamUrl(
        rawUrl: String,
        pageReferer: String
    ): SniffedVideoStream? = withContext(Dispatchers.IO) {
        try {
            val effectivePageRef = pageReferer.ifBlank { "${AnimeSaltScraper.FALLBACK_BASE_URL}/" }
            var targetVideoUrl = rawUrl.trim()
            var initialCookies = ""
            val mediaType = "application/x-www-form-urlencoded; charset=UTF-8".toMediaType()

            fun extractHash(urlStr: String): String {
                return FIREPLAYER_VIDEO_HASH_REGEX.find(urlStr)?.groupValues?.getOrNull(1)
                    ?: urlStr
                        .substringAfter("/video/", "")
                        .substringBefore("?")
                        .substringBefore("#")
                        .trimEnd('/')
            }

            fun executeGetVideoPost(videoUrl: String, cookies: String): Pair<String, String> {
                val parsed = URL(videoUrl)
                val origin = "${parsed.protocol}://${parsed.host}"
                val h = extractHash(videoUrl)
                if (h.length < 8) return "" to ""
                val encH = URLEncoder.encode(h, "UTF-8")
                val encR = URLEncoder.encode(effectivePageRef, "UTF-8")
                val postUrl = "$origin/player/index.php?data=$encH&do=getVideo"
                val formPayload = "hash=$encH&r=$encR"

                val reqBuilder = Request.Builder()
                    .url(postUrl)
                    .post(formPayload.toRequestBody(mediaType))
                    .header("User-Agent", MOBILE_USER_AGENT)
                    .header("Referer", videoUrl)
                    .header("Origin", origin)
                    .header("X-Requested-With", "XMLHttpRequest")
                    .header("Accept", "*/*")
                    .header("Sec-Fetch-Dest", "empty")
                    .header("Sec-Fetch-Mode", "cors")
                    .header("Sec-Fetch-Site", "same-origin")
                if (cookies.isNotBlank()) {
                    reqBuilder.header("Cookie", cookies)
                }

                return ipv4HttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use "" to ""
                    val setCookies = resp.headers("Set-Cookie")
                        .mapNotNull { it.substringBefore(";").trim().takeIf { c -> c.isNotBlank() } }
                        .joinToString("; ")
                    resp.body?.string().orEmpty() to setCookies
                }
            }

            fun parseCandidatesFromJson(jsonText: String, originUrl: String): List<String> {
                if (jsonText.isBlank() || !jsonText.trimStart().startsWith("{")) return emptyList()
                return runCatching {
                    val obj = JSONObject(jsonText)
                    val securedLink = obj.optString("securedLink").trim().replace("\\/", "/")
                    val videoSource = obj.optString("videoSource").trim().replace("\\/", "/")
                    val isZephyrix = originUrl.contains("zephyrix", ignoreCase = true) ||
                        originUrl.contains("zephyrflick", ignoreCase = true)
                    val ordered = if (isZephyrix) {
                        listOf(securedLink, videoSource)
                    } else {
                        listOf(videoSource, securedLink)
                    }
                    ordered.mapNotNull { candidate ->
                        val norm = when {
                            candidate.startsWith("http://") || candidate.startsWith("https://") -> candidate
                            candidate.startsWith("//") -> "https:$candidate"
                            candidate.startsWith("/") -> "$originUrl$candidate"
                            else -> ""
                        }
                        norm.takeIf { it.isNotBlank() }
                    }.distinct()
                }.getOrDefault(emptyList())
            }

            fun performInitialCookieHandshake() {
                runCatching {
                    val getReq = Request.Builder()
                        .url(rawUrl)
                        .header("User-Agent", MOBILE_USER_AGENT)
                        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                        .header("Accept-Language", "en-US,en;q=0.9")
                        .header("Referer", effectivePageRef)
                        .build()
                    ipv4HttpClient.newCall(getReq).execute().use { resp ->
                        val redirected = resp.request.url.toString()
                        if (FIREPLAYER_VIDEO_HASH_REGEX.containsMatchIn(redirected)) {
                            targetVideoUrl = redirected
                        }
                        initialCookies = resp.headers("Set-Cookie")
                            .mapNotNull { it.substringBefore(";").trim().takeIf { c -> c.isNotBlank() } }
                            .joinToString("; ")
                    }
                }
            }

            // Fast Step 1: Call POST /player/index.php?data={hash}&do=getVideo directly first (~400ms, 1 round-trip!)
            var (respBody, postCookies) = runCatching {
                executeGetVideoPost(targetVideoUrl, "")
            }.getOrDefault("" to "")

            var parsedTarget = URL(targetVideoUrl)
            var hostOrigin = "${parsedTarget.protocol}://${parsedTarget.host}"
            var normalizedCandidates = parseCandidatesFromJson(respBody, hostOrigin)

            // Fallback Step 1b: If direct POST didn't return JSON or returned blank securedLink/videoSource, do GET /video/{hash} for redirect/cookies and retry POST
            if (normalizedCandidates.isEmpty()) {
                performInitialCookieHandshake()
                val retryResult = runCatching {
                    executeGetVideoPost(targetVideoUrl, initialCookies)
                }.getOrDefault("" to "")
                respBody = retryResult.first
                postCookies = retryResult.second
                parsedTarget = URL(targetVideoUrl)
                hostOrigin = "${parsedTarget.protocol}://${parsedTarget.host}"
                normalizedCandidates = parseCandidatesFromJson(respBody, hostOrigin)
            }

            if (normalizedCandidates.isEmpty()) return@withContext null

            val allCookies = mergeCookieHeaders(initialCookies, postCookies)
            val streamReferer = "$hostOrigin/"
            val primaryCandidate = normalizedCandidates.first()
            val primaryHeaders = buildMap {
                put("User-Agent", MOBILE_USER_AGENT)
                put("Accept", "*/*")
                put("Accept-Language", "en-US,en;q=0.9")
                put("Referer", streamReferer)
                put("Origin", hostOrigin)
                if (allCookies.isNotBlank()) put("Cookie", allCookies)
            }

            // Quick non-blocking manifest peek (~900ms max) solely to detect embedded #EXT-X-MEDIA audio track names;
            // if the peek times out on slow mobile data, return primaryCandidate immediately just like LumiPlay!
            val peeked = kotlinx.coroutines.withTimeoutOrNull(1100L) {
                fastProbeFirePlayerManifest(
                    candidateUrl = primaryCandidate,
                    headers = primaryHeaders,
                    referer = streamReferer
                )
            }
            if (peeked != null) {
                return@withContext peeked
            }

            return@withContext SniffedVideoStream(
                url = primaryCandidate,
                headers = primaryHeaders,
                referer = streamReferer,
                isHls = true,
                embeddedAudioLanguages = emptyList()
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun fastProbeFirePlayerManifest(
        candidateUrl: String,
        headers: Map<String, String>,
        referer: String
    ): SniffedVideoStream? {
        return try {
            val reqBuilder = Request.Builder()
                .url(candidateUrl)
                .get()
            for ((k, v) in headers) {
                reqBuilder.header(k, v)
            }
            ipv4ProbeHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code !in 200..299) return null
                val headText = resp.body?.source()?.let { src ->
                    src.request(16384)
                    src.buffer.clone().readString(
                        minOf(16384L, src.buffer.size),
                        Charsets.UTF_8
                    )
                }.orEmpty().trimStart()

                val isActualHls = headText.startsWith("#EXTM3U", ignoreCase = true)
                if (!isActualHls) return null
                val parsedAudioLangs = parseHlsManifestAudioLanguages(headText)
                val effectiveUrl = resp.request.url.toString().ifBlank { candidateUrl }
                SniffedVideoStream(
                    url = effectiveUrl,
                    headers = headers,
                    referer = referer,
                    isHls = true,
                    embeddedAudioLanguages = parsedAudioLangs
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Unpacks Dean Edwards `eval(function(p,a,c,k,e,d)...)` packed JS blocks and extracts
     * direct `.m3u8` / `.mp4` streams from Cybervynx / Smoothpre / StreamWish / VidMoly embed pages.
     */
    private fun unpackJsPacker(packedHtml: String): String {
        val regex = Regex(
            """eval\(function\(p,a,c,k,e,[dr]\)\{.*?\}\(\s*['"](.*?)['"]\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*['"](.*?)['"]\.split\(['"]\|['"]\)""",
            RegexOption.DOT_MATCHES_ALL
        )
        val match = regex.find(packedHtml) ?: return ""
        return try {
            var payload = match.groupValues[1]
            val radix = match.groupValues[2].toIntOrNull() ?: 36
            val count = match.groupValues[3].toIntOrNull() ?: 0
            val symtab = match.groupValues[4].split("|")
            if (radix < 2 || radix > 36 || symtab.isEmpty()) return ""

            for (i in (count - 1) downTo 0) {
                val word = i.toString(radix)
                val replacement = symtab.getOrNull(i).orEmpty()
                if (replacement.isNotBlank()) {
                    payload = payload.replace(Regex("\\b${Regex.escape(word)}\\b"), replacement)
                }
            }
            payload.replace("\\/", "/")
        } catch (_: Throwable) {
            ""
        }
    }

    /**
     * Attempts to extract a direct `.m3u8` or `.mp4` stream from a general player embed HTML page
     * (such as Cybervynx / Smoothpre / VidMoly / Argon / StreamBeta) over IPv4.
     */
    suspend fun extractDirectStreamFromEmbedHtml(
        embedUrl: String,
        refererUrl: String
    ): SniffedVideoStream? = withContext(Dispatchers.IO) {
        if (isBlockedLandingPageUrl(embedUrl)) return@withContext null
        try {
            val (finalUrl, html) = fetchHtmlIpv4(embedUrl, refererUrl)
            if (html.isBlank()) return@withContext null

            val unescapedHtml = html.replace("\\/", "/")
            val firePlayerMatch = Regex("""(?:https?:)?//[^"'\s<>\\]+/video/[A-Za-z0-9_-]{8,}""")
                .find(unescapedHtml)
                ?.value
                ?.let { if (it.startsWith("//")) "https:$it" else it }
            if (!firePlayerMatch.isNullOrBlank()) {
                resolveRavokStreamUrl(firePlayerMatch, finalUrl)?.let { return@withContext it }
            }

            val originRef = runCatching {
                val u = URL(finalUrl)
                "${u.protocol}://${u.host}/"
            }.getOrDefault(refererUrl)

            if (html.contains("_juicycodes")) {
                decodeJuicyCodesFromHtml(html, finalUrl)?.let { (m3u8, ref) ->
                    probeStreamWithBestHeaders(
                        candidateUrl = m3u8,
                        candidateReferers = listOf(ref, finalUrl, originRef, refererUrl)
                    )?.let { return@withContext it }
                    val fallbackRef = ref.ifBlank { originRef }
                    return@withContext SniffedVideoStream(
                        url = m3u8,
                        headers = buildMap {
                            put("User-Agent", MOBILE_USER_AGENT)
                            put("Accept", "*/*")
                            if (fallbackRef.isNotBlank()) {
                                put("Referer", fallbackRef)
                                put("Origin", fallbackRef.trimEnd('/'))
                            }
                        },
                        referer = fallbackRef,
                        isHls = true
                    )
                }
            }

            val unpacked = if (html.contains("eval(function(p,a,c,k,e,")) unpackJsPacker(html) else ""
            val combinedSource = "$unpacked\n${html.replace("\\/", "/")}"

            val m3u8Match = Regex(
                """https?://[^"'\s<>\\]+\.m3u8(?:\?[^"'\s<>\\]*)?""",
                RegexOption.IGNORE_CASE
            ).find(combinedSource)?.value
                ?: Regex(
                    """["'](?:file|hls\d*|src|url)["']\s*:\s*["'](https?://[^"'\s]+(?:\.m3u8|\.mp4|master\.txt)[^"'\s]*)["']""",
                    RegexOption.IGNORE_CASE
                ).find(combinedSource)?.groupValues?.getOrNull(1)

            if (!m3u8Match.isNullOrBlank() && !isBlockedLandingPageUrl(m3u8Match)) {
                probeStreamWithBestHeaders(
                    candidateUrl = m3u8Match,
                    candidateReferers = listOf(finalUrl, originRef, refererUrl)
                )?.let { return@withContext it }
                val isHls = m3u8Match.contains(".m3u8", ignoreCase = true) ||
                    m3u8Match.contains("master.txt", ignoreCase = true) ||
                    m3u8Match.contains("/hls/", ignoreCase = true)
                return@withContext SniffedVideoStream(
                    url = m3u8Match,
                    headers = buildMap {
                        put("User-Agent", MOBILE_USER_AGENT)
                        put("Accept", "*/*")
                        if (originRef.isNotBlank()) {
                            put("Referer", finalUrl.ifBlank { originRef })
                            put("Origin", originRef.trimEnd('/'))
                        }
                    },
                    referer = finalUrl.ifBlank { originRef },
                    isHls = isHls
                )
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeJuicyCodesFromHtml(html: String, finalEmbedUrl: String): Pair<String, String>? {
        return try {
            val jcMatch = Regex("""_juicycodes\s*\((.*?)\)""", RegexOption.DOT_MATCHES_ALL).find(html) ?: return null
            val parts = Regex("""["']([^"']+)["']""").findAll(jcMatch.groupValues[1]).map { it.groupValues[1] }.toList()
            val raw = parts.joinToString("")
            if (raw.length <= 3) return null

            val payload = raw.dropLast(3)
            val saltStr = raw.takeLast(3)
            val salt = saltStr.map { it.code - 100 }.joinToString("").toIntOrNull() ?: return null

            var b64 = payload.replace('_', '+').replace('-', '/')
            val pad = (4 - (b64.length % 4)) % 4
            if (pad > 0) b64 += "=".repeat(pad)

            val syms = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
            val symMap = charArrayOf('`', '%', '-', '+', '*', '$', '!', '_', '^', '=')
            val digits = StringBuilder(syms.length)
            for (c in syms) {
                val idx = symMap.indexOf(c)
                if (idx >= 0) digits.append(idx)
            }

            val out = StringBuilder(digits.length / 4)
            var i = 0
            while (i + 4 <= digits.length) {
                val num = digits.substring(i, i + 4).toIntOrNull()
                if (num != null) {
                    val ch = (num % 1000) - salt
                    if (ch in 1..65535) out.append(ch.toChar())
                }
                i += 4
            }

            val decoded = out.toString().replace("\\/", "/")
            val m3u8 = Regex("""https?://[^"'\s<>]+\.m3u8(?:\?[^"'\s<>]*)?""", RegexOption.IGNORE_CASE)
                .find(decoded)?.value ?: return null
            val originRef = try {
                val u = URL(finalEmbedUrl)
                "${u.protocol}://${u.host}/"
            } catch (_: Throwable) {
                "https://argon.razorshell.space/"
            }
            m3u8 to originRef
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Exact port of LumiPlay's `extractArgonHlsUrl` (`_juicycodes` symbol-map + 4-digit modulo-1000 salt cipher).
     */
    fun extractArgonHlsUrl(embedUrl: String, referer: String): Pair<String, String>? {
        return try {
            val (finalEmbed, html) = fetchHtmlIpv4(embedUrl, referer.ifBlank { "https://animetoonhindi.com/" })
            decodeJuicyCodesFromHtml(html, finalEmbed)
        } catch (_: Throwable) {
            null
        }
    }

    fun isVerifiedStreamingPlayerHost(url: String): Boolean {
        val u = url.lowercase(Locale.US).trim()
        if (!u.startsWith("http://") && !u.startsWith("https://")) return false
        if (isNonStreamableFileHost(u) || isBlockedLandingPageUrl(u)) return false
        if (u.contains("dlbeta") || u.contains("hubcloud") || u.contains("gdflix") || u.contains("mega.") || u.contains("filepress")) {
            return false
        }
        return u.contains("animetoonhindi") ||
            u.contains("razorshell") ||
            u.contains("argon") ||
            u.contains("streambeta") ||
            u.contains("zipper") ||
            u.contains("short.icu") ||
            u.contains("abysscdn") ||
            u.contains("abyss") ||
            u.contains("hydrax") ||
            u.contains("cybervynx") ||
            u.contains("smoothpre") ||
            u.contains("vidmoly") ||
            u.contains("streamwish") ||
            u.contains("filelions") ||
            u.contains("zephyr") ||
            u.contains("ravok") ||
            u.contains("as-cdn") ||
            u.contains("ascdn") ||
            u.contains("dood") ||
            u.contains("mixdrop") ||
            u.contains("mp4upload") ||
            u.contains("ok.ru") ||
            u.contains("voe.") ||
            u.contains("streamtape") ||
            u.contains("filemoon") ||
            u.contains("lulustream") ||
            u.contains("awstream") ||
            u.contains("vtube") ||
            u.contains("/embed/") ||
            u.contains("/video/") ||
            u.contains("player")
    }

    private fun extractNextRedirectOrPlayerUrl(html: String, currentUrl: String): String? {
        if (html.isBlank()) return null
        val unescaped = html.replace("\\/", "/")
        val origin = runCatching {
            val u = URL(currentUrl)
            "${u.protocol}://${u.host}"
        }.getOrDefault("")

        fun normalizeCandidate(raw: String): String? {
            val cleaned = raw.trim()
                .replace("&amp;", "&")
                .replace("&#038;", "&")
            val full = when {
                cleaned.startsWith("http://") || cleaned.startsWith("https://") -> cleaned
                cleaned.startsWith("//") -> "https:$cleaned"
                cleaned.startsWith("/") && origin.isNotBlank() -> "$origin$cleaned"
                else -> ""
            }
            if (full.isBlank() || full.equals(currentUrl, ignoreCase = true)) return null
            if (isNonStreamableFileHost(full)) return null
            return full
        }

        // 1. Direct known player host URL inside HTML/JS (including short.icu, abysscdn, hydrax, streambeta, argon)
        Regex(
            """https?://[^"'\s<>\\]*(?:animetoonhindi|razorshell|argon|streambeta|short\.icu|abysscdn|abyss|hydrax|cybervynx|smoothpre|zephyrix|zephyrflick|ravok|as-cdn|ascdn|vidmoly|streamwish|filelions|dood|mixdrop|mp4upload|ok\.ru|voe\.sx|filemoon|lulustream)[^"'\s<>\\]*""",
            RegexOption.IGNORE_CASE
        ).find(unescaped)?.value?.let { normalizeCandidate(it) }?.let { return it }

        // 2. Base64 atob("...") redirect URL inside zipper / shortlink scripts
        val atobRegex = Regex("""atob\s*\(\s*["']([A-Za-z0-9+/=_-]{16,})["']\s*\)""", RegexOption.IGNORE_CASE)
        for (m in atobRegex.findAll(unescaped)) {
            val decoded = runCatching {
                String(Base64.decode(m.groupValues[1], Base64.DEFAULT), Charsets.UTF_8).trim()
            }.getOrDefault("")
            if (decoded.startsWith("http://") || decoded.startsWith("https://")) {
                normalizeCandidate(decoded)?.let { return it }
            } else {
                Regex("""https?://[^"'\s<>\\]+""").find(decoded)?.value?.let { normalizeCandidate(it) }?.let { return it }
            }
        }

        // 3. Meta refresh redirect
        Regex(
            """<meta[^>]+http-equiv=["']?refresh["']?[^>]+content=["'][^"']*url=([^"'\s>]+)""",
            RegexOption.IGNORE_CASE
        ).find(unescaped)?.groupValues?.getOrNull(1)?.let { normalizeCandidate(it) }?.let { return it }

        // 4. JS window.location / location.href / location.replace redirect
        Regex(
            """(?:window\.)?location(?:\.href|\.replace|\s*=)\s*\(?\s*["'](https?://[^"']+|/[^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).find(unescaped)?.groupValues?.getOrNull(1)?.let { normalizeCandidate(it) }?.let { return it }

        // 5. Player iframe embedded on the intermediate page
        Regex(
            """<iframe[^>]+(?:data-litespeed-src|data-lazy-src|data-src|src)=["'](https?://[^"']+|//[^"']+)["']""",
            RegexOption.IGNORE_CASE
        ).findAll(unescaped)
            .map { it.groupValues[1] }
            .firstOrNull { candidate ->
                !candidate.contains("googletagmanager", true) &&
                    !candidate.contains("google.com", true) &&
                    !candidate.contains("facebook.com", true) &&
                    !candidate.contains("disqus.com", true) &&
                    !isNonStreamableFileHost(candidate)
            }?.let { normalizeCandidate(it) }?.let { return it }

        // 6. Explicit watch / stream / continue anchor link on a zipper/shortlink landing page
        val anchorRegex = Regex(
            """<a[^>]+href=["']([^"']+)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (m in anchorRegex.findAll(unescaped)) {
            val href = m.groupValues[1]
            val text = m.groupValues[2].replace(Regex("<[^>]+>"), "").trim().lowercase(Locale.US)
            if (text.contains("watch") || text.contains("stream") || text.contains("player") ||
                text.contains("continue") || text.contains("click here") ||
                href.contains("animetoonhindi", true) ||
                href.contains("streambeta", true) || href.contains("argon", true) ||
                href.contains("razorshell", true) || href.contains("short.icu", true) ||
                href.contains("abysscdn", true) || href.contains("abyss", true) ||
                href.contains("hydrax", true)
            ) {
                normalizeCandidate(href)?.let { return it }
            }
        }
        return null
    }

    /**
     * Exact port of Samir's LumiPlay `resolveRareStreamSources` with fast direct extraction:
     * 1. Follows up to 6 HTTP redirects via [fetchHtmlIpv4] (updating `Referer` hop-by-hop).
     * 2. Extracts `fastDirectUrl` and `slowDirectUrl` from `playerSourcesB64` and `embedUrl` (`mqPlayerIframe` / `razorshell` / `argon`).
     * 3. Returns `fastDirectUrl` immediately with `directReferer = ""` (matching LumiPlay line 3539) without blocking on multi-referer probe loops.
     * 4. If `fastDirectUrl` is absent, decodes Argon/Razorshell `_juicycodes` (`extractArgonHlsUrl`) or falls back to `slowDirectUrl` / `embedUrl`.
     */
    suspend fun resolveRareStreamSources(
        rawUrl: String,
        rareBaseUrl: String = RareAnimesScraper.FALLBACK_BASE_URL
    ): RareResolvedMedia = withContext(Dispatchers.IO) {
        val cleanBase = rareBaseUrl.trim().trimEnd('/').ifBlank { RareAnimesScraper.FALLBACK_BASE_URL }
        if (rawUrl.contains("razorshell", ignoreCase = true) || rawUrl.contains("argon", ignoreCase = true)) {
            val argon = extractArgonHlsUrl(rawUrl, "$cleanBase/")
                ?: extractArgonHlsUrl(rawUrl, "https://animetoonhindi.com/")
            if (argon != null) {
                val fallbackRef = argon.second.ifBlank { "https://argon.razorshell.space/" }
                return@withContext RareResolvedMedia(
                    directUrl = argon.first,
                    embedUrl = rawUrl,
                    pageUrl = rawUrl,
                    qualityLabel = null,
                    directReferer = fallbackRef,
                    headers = mapOf(
                        "User-Agent" to MOBILE_USER_AGENT,
                        "Accept" to "*/*",
                        "Referer" to fallbackRef,
                        "Origin" to fallbackRef.trimEnd('/')
                    )
                )
            }
            return@withContext RareResolvedMedia(null, rawUrl, rawUrl)
        }
        try {
            var (current, html) = fetchHtmlIpv4(rawUrl, "$cleanBase/")

            // If initial URL was an HTML/JS zipper redirect page, unwrap up to 2 hops to reach the player page
            var hop = 0
            while (hop < 2 &&
                !html.contains("playerSourcesB64") &&
                !html.contains("_juicycodes") &&
                !html.contains("mqPlayerIframe", ignoreCase = true) &&
                !html.contains(".m3u8", ignoreCase = true) &&
                !html.contains("eval(function(p,a,c,k,e,")
            ) {
                val nextTarget = extractNextRedirectOrPlayerUrl(html, current) ?: break
                val (nextUrl, nextHtml) = fetchHtmlIpv4(nextTarget, current)
                if (nextHtml.isBlank()) {
                    current = nextTarget
                    break
                }
                current = nextUrl
                html = nextHtml
                hop++
            }

            val currentOriginRef = runCatching {
                val u = URL(current)
                "${u.protocol}://${u.host}/"
            }.getOrDefault("$cleanBase/")

            var fastDirectUrl: String? = null
            var slowDirectUrl: String? = null
            val qualityLabel = Regex("\"currentQuality\"\\s*:\\s*\"([^\"]+)\"").find(html)
                ?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
            val b64Match = Regex("\"playerSourcesB64\"\\s*:\\s*\"([^\"]+)\"").find(html)
                ?: Regex("playerSourcesB64\\s*=\\s*[\"']([A-Za-z0-9+/=_\\-]+)[\"']").find(html)
            if (b64Match != null) {
                try {
                    val rawB64 = b64Match.groupValues[1].replace("\\/", "/")
                    val decoded = String(Base64.decode(rawB64, Base64.DEFAULT), Charsets.UTF_8)
                    val arr = JSONArray(decoded)
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val u = item.optString("url")
                            .ifBlank { item.optString("file") }
                            .ifBlank { item.optString("src") }
                            .ifBlank { item.optString("link") }
                            .trim()
                            .replace("\\/", "/")
                        if (u.startsWith("http://") || u.startsWith("https://")) {
                            val isSlow = item.optBoolean("is_slow", false)
                            if (!isSlow && fastDirectUrl == null) {
                                fastDirectUrl = u
                            } else if (isSlow && slowDirectUrl == null) {
                                slowDirectUrl = u
                            } else if (slowDirectUrl == null) {
                                slowDirectUrl = u
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }

            val unescapedHtml = html.replace("\\/", "/")
            val embedUrl = Regex(
                """<iframe[^>]+id=["']mqPlayerIframe["'][^>]+(?:data-litespeed-src|data-lazy-src|data-src|src)=["']([^"']+)["']""",
                RegexOption.IGNORE_CASE
            ).find(unescapedHtml)?.groupValues?.getOrNull(1)
                ?: Regex(
                    """<iframe[^>]+(?:data-litespeed-src|data-lazy-src|data-src|src)=["']([^"']+)["'][^>]+id=["']mqPlayerIframe["']""",
                    RegexOption.IGNORE_CASE
                ).find(unescapedHtml)?.groupValues?.getOrNull(1)
                ?: Regex(
                    """https?://[^"'\s<>\\]*(?:razorshell|argon|animetoonhindi|streambeta|short\.icu|abysscdn|abyss|hydrax|cybervynx|smoothpre|zephyrix|zephyrflick|ravok|vidmoly|streamwish|filelions|dood|mixdrop|mp4upload|ok\.ru|voe\.sx|filemoon|lulustream)[^"'\s<>\\]*""",
                    RegexOption.IGNORE_CASE
                ).find(unescapedHtml)?.value
                ?: Regex(
                    """<iframe[^>]+(?:data-litespeed-src|data-lazy-src|data-src|src)=["']((?:https?:)?//[^"']+)["']""",
                    RegexOption.IGNORE_CASE
                ).findAll(unescapedHtml)
                    .map { raw -> if (raw.groupValues[1].startsWith("//")) "https:${raw.groupValues[1]}" else raw.groupValues[1] }
                    .firstOrNull { candidate ->
                        !candidate.contains("googletagmanager", true) &&
                            !candidate.contains("google.com", true) &&
                            !candidate.contains("facebook.com", true) &&
                            !candidate.contains("disqus.com", true) &&
                            !isNonStreamableFileHost(candidate)
                    }

            // 1. Exact LumiPlay priority #1: fastDirectUrl from playerSourcesB64 with empty directReferer ("")
            if (!fastDirectUrl.isNullOrBlank()) {
                return@withContext RareResolvedMedia(
                    directUrl = fastDirectUrl,
                    embedUrl = embedUrl,
                    pageUrl = current,
                    qualityLabel = qualityLabel,
                    directReferer = "",
                    headers = mapOf(
                        "User-Agent" to MOBILE_USER_AGENT,
                        "Accept" to "*/*"
                    )
                )
            }

            // 2. Exact LumiPlay priority #2: Argon / Razorshell mqPlayerIframe via _juicycodes (extractArgonHlsUrl)
            if (!embedUrl.isNullOrBlank() &&
                (embedUrl.contains("razorshell", ignoreCase = true) || embedUrl.contains("argon", ignoreCase = true))
            ) {
                val argon = extractArgonHlsUrl(embedUrl, current)
                if (argon != null) {
                    val fallbackRef = argon.second.ifBlank { currentOriginRef }
                    return@withContext RareResolvedMedia(
                        directUrl = argon.first,
                        embedUrl = embedUrl,
                        pageUrl = current,
                        qualityLabel = qualityLabel,
                        directReferer = fallbackRef,
                        headers = mapOf(
                            "User-Agent" to MOBILE_USER_AGENT,
                            "Accept" to "*/*",
                            "Referer" to fallbackRef,
                            "Origin" to fallbackRef.trimEnd('/')
                        )
                    )
                }
            }

            // 3. Inline _juicycodes on the current page
            if (html.contains("_juicycodes")) {
                decodeJuicyCodesFromHtml(html, current)?.let { (m3u8, ref) ->
                    val fallbackRef = ref.ifBlank { currentOriginRef }
                    return@withContext RareResolvedMedia(
                        directUrl = m3u8,
                        embedUrl = embedUrl ?: current,
                        pageUrl = current,
                        qualityLabel = qualityLabel,
                        directReferer = fallbackRef,
                        headers = mapOf(
                            "User-Agent" to MOBILE_USER_AGENT,
                            "Accept" to "*/*",
                            "Referer" to fallbackRef,
                            "Origin" to fallbackRef.trimEnd('/')
                        )
                    )
                }
            }

            // 4. Exact LumiPlay priority #3: slowDirectUrl from playerSourcesB64 with empty directReferer ("")
            if (!slowDirectUrl.isNullOrBlank()) {
                return@withContext RareResolvedMedia(
                    directUrl = slowDirectUrl,
                    embedUrl = embedUrl,
                    pageUrl = current,
                    qualityLabel = qualityLabel,
                    directReferer = "",
                    headers = mapOf(
                        "User-Agent" to MOBILE_USER_AGENT,
                        "Accept" to "*/*"
                    )
                )
            }

            // 5. Inline FirePlayer `/video/{hash}` or packed JS `.m3u8` on the page
            val firePlayerMatch = Regex("""(?:https?:)?//[^"'\s<>\\]+/video/[A-Za-z0-9_-]{8,}""")
                .find(unescapedHtml)
                ?.value
                ?.let { if (it.startsWith("//")) "https:$it" else it }
            if (!firePlayerMatch.isNullOrBlank()) {
                resolveRavokStreamUrl(firePlayerMatch, current)?.let { resolvedFire ->
                    return@withContext RareResolvedMedia(
                        directUrl = resolvedFire.url,
                        embedUrl = embedUrl ?: firePlayerMatch,
                        pageUrl = current,
                        qualityLabel = qualityLabel,
                        directReferer = resolvedFire.referer,
                        headers = resolvedFire.headers,
                        embeddedAudioLanguages = resolvedFire.embeddedAudioLanguages
                    )
                }
            }

            val unpacked = if (html.contains("eval(function(p,a,c,k,e,")) unpackJsPacker(html) else ""
            val combinedSource = "$unpacked\n$unescapedHtml"
            val inlineM3u8 = Regex(
                """https?://[^"'\s<>\\]+\.m3u8(?:\?[^"'\s<>\\]*)?""",
                RegexOption.IGNORE_CASE
            ).find(combinedSource)?.value
                ?: Regex(
                    """["'](?:file|hls\d*|src|url)["']\s*:\s*["'](https?://[^"'\s]+(?:\.m3u8|\.mp4|master\.txt)[^"'\s]*)["']""",
                    RegexOption.IGNORE_CASE
                ).find(combinedSource)?.groupValues?.getOrNull(1)
            if (!inlineM3u8.isNullOrBlank() && !isBlockedLandingPageUrl(inlineM3u8)) {
                return@withContext RareResolvedMedia(
                    directUrl = inlineM3u8,
                    embedUrl = embedUrl,
                    pageUrl = current,
                    qualityLabel = qualityLabel,
                    directReferer = currentOriginRef,
                    headers = mapOf(
                        "User-Agent" to MOBILE_USER_AGENT,
                        "Accept" to "*/*",
                        "Referer" to current,
                        "Origin" to currentOriginRef.trimEnd('/')
                    )
                )
            }

            RareResolvedMedia(
                directUrl = null,
                embedUrl = embedUrl,
                pageUrl = current,
                qualityLabel = qualityLabel,
                directReferer = ""
            )
        } catch (_: Throwable) {
            RareResolvedMedia(null, null, rawUrl)
        }
    }

    /**
     * Converts an [AnimeSaltServer] into a ready-to-play [AnimeStream], resolving direct `.m3u8`/`.mp4`
     * streams via `resolveRavokStreamUrl`, `resolveRareStreamSources`, or `extractDirectStreamFromEmbedHtml`,
     * and ALWAYS providing a playable WebView Sniffer / Embed stream fallback if direct extraction misses.
     */
    suspend fun resolveServerToAnimeStream(
        server: AnimeSaltServer,
        rareBaseUrl: String = RareAnimesScraper.FALLBACK_BASE_URL,
        saltBaseUrl: String = AnimeSaltScraper.FALLBACK_BASE_URL,
        watchBaseUrl: String = WatchAnimeWorldScraper.FALLBACK_BASE_URL,
        hiAnimeBaseUrl: String = HiAnimeScraper.FALLBACK_BASE_URL,
        hdHub4uBaseUrl: String = HDHub4uScraper.FALLBACK_BASE_URL
    ): AnimeStream? = withContext(Dispatchers.IO) {
        val rawUrl = server.embedUrl.trim()
        if (!rawUrl.startsWith("http", ignoreCase = true)) {
            return@withContext null
        }

        // -1. HDHub4u Movie & Web-Series Resolver (allows hubcloud / pixeldrain / fsl / hubdrive / playdrive)
        if (server.sourceName.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true)) {
            return@withContext HDHub4uScraper.resolveServerToAnimeStream(
                server = server,
                hdHubBaseUrl = hdHub4uBaseUrl
            )
        }

        if (isNonStreamableFileHost(rawUrl) ||
            isBlockedLandingPageUrl(rawUrl) ||
            isDownloadOrVerificationLabel(server.name)
        ) {
            return@withContext null
        }

        val explicitLangs = buildList {
            if (server.language.isNotBlank()) {
                addAll(extractLanguagesArray(server.language))
            }
            addAll(extractLanguagesArray(server.name))
        }.distinct()

        // 0. 4th-Priority HiAnime Fallback (English DUB first, then Japanese SUB)
        if (server.sourceName.equals(HiAnimeScraper.SOURCE_NAME, ignoreCase = true)) {
            val hiOrigin = hiAnimeBaseUrl.trim().trimEnd('/').ifBlank { HiAnimeScraper.FALLBACK_BASE_URL }
            val hiRef = "$hiOrigin/"
            val isSub = server.language.equals("Japanese", ignoreCase = true) ||
                server.name.contains("Japanese", ignoreCase = true) ||
                server.name.contains("Sub", ignoreCase = true)
            val defaultLangs = explicitLangs.ifEmpty {
                if (isSub) listOf("Japanese") else listOf("English")
            }
            val displayLabel = server.name.ifBlank {
                if (isSub) "HiAnime Japanese Sub" else "HiAnime English Dub"
            }

            if (isDirectVideoStreamUrl(rawUrl)) {
                val probed = kotlinx.coroutines.withTimeoutOrNull(2800L) {
                    probeStreamWithBestHeaders(
                        candidateUrl = rawUrl,
                        candidateReferers = listOf(hiRef, "")
                    )
                }
                if (probed != null) {
                    return@withContext AnimeStream(
                        label = displayLabel,
                        langs = defaultLangs,
                        url = probed.url,
                        type = AnimeStreamType.VIDEO,
                        kind = if (probed.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                        refererUrl = probed.referer,
                        embedPageUrl = rawUrl,
                        userAgent = MOBILE_USER_AGENT,
                        sourceName = server.sourceName,
                        headers = probed.headers
                    )
                }
                val isHls = rawUrl.contains(".m3u8", true) || rawUrl.contains("/hls/", true)
                return@withContext AnimeStream(
                    label = displayLabel,
                    langs = defaultLangs,
                    url = rawUrl,
                    type = AnimeStreamType.VIDEO,
                    kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                    refererUrl = hiRef,
                    embedPageUrl = rawUrl,
                    userAgent = MOBILE_USER_AGENT,
                    sourceName = server.sourceName,
                    headers = buildMap {
                        put("User-Agent", MOBILE_USER_AGENT)
                        put("Accept", "*/*")
                        put("Referer", hiRef)
                        put("Origin", hiOrigin)
                    }
                )
            }

            // Fast attempt to extract direct .m3u8 from non-SPA HiAnime embeds (skip static HTML probe for
            // zokoanime.video/stream/ since it dynamically loads its HLS playlist via JS XHR/Fetch inside LumiSnifferWebPlayer)
            val isDynamicZokoStream = rawUrl.contains("zokoanime.video/stream/", ignoreCase = true)
            val extractedFromEmbed = if (isDynamicZokoStream) {
                null
            } else {
                kotlinx.coroutines.withTimeoutOrNull(3500L) {
                    extractDirectStreamFromEmbedHtml(rawUrl, hiRef)
                }
            }
            if (extractedFromEmbed != null) {
                android.util.Log.d("HiAnimeScraper", "Extracted direct stream for $displayLabel -> ${extractedFromEmbed.url}")
                return@withContext AnimeStream(
                    label = displayLabel,
                    langs = defaultLangs,
                    url = extractedFromEmbed.url,
                    type = AnimeStreamType.VIDEO,
                    kind = if (extractedFromEmbed.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                    refererUrl = extractedFromEmbed.referer.ifBlank { hiRef },
                    embedPageUrl = rawUrl,
                    userAgent = MOBILE_USER_AGENT,
                    sourceName = server.sourceName,
                    headers = extractedFromEmbed.headers
                )
            }

            // Seamless fallback to LumiSnifferWebPlayer (sniffs .m3u8 automatically into Custom ExoPlayer or plays cleanly inside Custom HUD)
            android.util.Log.d("HiAnimeScraper", "Handing off embed player for $displayLabel -> $rawUrl (referer=$hiRef)")
            return@withContext AnimeStream(
                label = displayLabel,
                langs = defaultLangs,
                url = rawUrl,
                type = AnimeStreamType.IFRAME,
                kind = AnimeStreamKind.EMBED,
                refererUrl = hiRef,
                embedPageUrl = rawUrl,
                userAgent = MOBILE_USER_AGENT,
                sourceName = server.sourceName,
                headers = buildMap {
                    put("User-Agent", MOBILE_USER_AGENT)
                    if (hiRef.isNotBlank()) put("Referer", hiRef)
                    if (hiOrigin.isNotBlank()) put("Origin", hiOrigin)
                }
            )
        }

        // 1. Already a direct video/HLS stream URL
        if (isDirectVideoStreamUrl(rawUrl)) {
            val defaultReferer = when {
                rawUrl.contains("zephyrix", true) || rawUrl.contains("zephyrflick", true) ->
                    "${watchBaseUrl.trimEnd('/')}/"
                isRareServerUrl(rawUrl) -> ""
                else -> "${saltBaseUrl.trimEnd('/')}/"
            }
            val isHls = rawUrl.contains(".m3u8", true) || rawUrl.contains("/hls/", true) || rawUrl.contains("master.txt", true)
            return@withContext AnimeStream(
                label = server.name.ifBlank { "Direct Stream" },
                langs = explicitLangs,
                url = rawUrl,
                type = AnimeStreamType.VIDEO,
                kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                refererUrl = defaultReferer,
                embedPageUrl = rawUrl,
                userAgent = MOBILE_USER_AGENT,
                sourceName = server.sourceName,
                headers = buildMap {
                    put("User-Agent", MOBILE_USER_AGENT)
                    if (defaultReferer.isNotBlank()) put("Referer", defaultReferer)
                }
            )
        }

        // 2. Ravok / Zephyrix / Cybervynx / AsCDN / Smoothpre `/video/{hash}` direct getVideo POST API + Embed fallback
        if (isRavokOrZephyrixDirectServer(rawUrl, server.name)) {
            val pageRef = if (rawUrl.contains("zephyrix", ignoreCase = true) ||
                rawUrl.contains("zephyrflick", ignoreCase = true) ||
                server.name.contains("Zephyrix", ignoreCase = true) ||
                server.sourceName.equals(WatchAnimeWorldScraper.SOURCE_NAME, ignoreCase = true)
            ) {
                "${watchBaseUrl.trimEnd('/')}/"
            } else {
                "${saltBaseUrl.trimEnd('/')}/"
            }
            val resolved = resolveRavokStreamUrl(rawUrl, pageRef)
            if (resolved != null) {
                val realLangs = resolved.embeddedAudioLanguages.ifEmpty {
                    if (explicitLangs.size == 1) explicitLangs else emptyList()
                }
                return@withContext AnimeStream(
                    label = server.name.ifBlank { "Ravok" },
                    langs = realLangs,
                    url = resolved.url,
                    type = AnimeStreamType.VIDEO,
                    kind = if (resolved.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                    refererUrl = resolved.referer,
                    embedPageUrl = rawUrl,
                    userAgent = MOBILE_USER_AGENT,
                    sourceName = server.sourceName,
                    headers = resolved.headers
                )
            }
            // If direct getVideo POST was blocked or didn't return an .m3u8, fall back to playing the embed player directly in WebView!
            return@withContext AnimeStream(
                label = server.name.ifBlank { "Ravok" },
                langs = explicitLangs,
                url = rawUrl,
                type = AnimeStreamType.IFRAME,
                kind = AnimeStreamKind.EMBED,
                refererUrl = pageRef,
                embedPageUrl = rawUrl,
                userAgent = MOBILE_USER_AGENT,
                sourceName = server.sourceName,
                headers = mapOf(
                    "User-Agent" to MOBILE_USER_AGENT,
                    "Referer" to pageRef
                )
            )
        }

        // 3. 3rd-Priority RareToons / WatchMultQuality / WatchNow (RareAnimes / AnimeToonHindi / Argon / Razorshell / short.icu / abysscdn)
        if (isRareServerUrl(rawUrl) || server.sourceName.equals(RareAnimesScraper.SOURCE_NAME, ignoreCase = true)) {
            val rareResolved = resolveRareStreamSources(rawUrl, rareBaseUrl)
            val direct = rareResolved.directUrl
            val normalizedRareLabel = server.name.trim().ifBlank { "WatchMultQuality" }
            val fallbackEmbedTarget = rareResolved.embedUrl?.takeIf { it.isNotBlank() && !isNonStreamableFileHost(it) }
                ?: rareResolved.pageUrl.takeIf { it.startsWith("http") && !isNonStreamableFileHost(it) }
                ?: rawUrl

            if (!direct.isNullOrBlank()) {
                val isHls = direct.contains(".m3u8", ignoreCase = true) ||
                    direct.contains("/hls/", ignoreCase = true) ||
                    direct.contains("master.txt", ignoreCase = true)
                val realLangs = rareResolved.embeddedAudioLanguages.ifEmpty {
                    explicitLangs
                }
                val effectiveHeaders = rareResolved.headers.ifEmpty {
                    buildMap {
                        put("User-Agent", MOBILE_USER_AGENT)
                        put("Accept", "*/*")
                        if (rareResolved.directReferer.isNotBlank()) {
                            put("Referer", rareResolved.directReferer)
                            put("Origin", rareResolved.directReferer.trimEnd('/'))
                        }
                    }
                }
                return@withContext AnimeStream(
                    label = normalizedRareLabel,
                    langs = realLangs,
                    url = direct,
                    type = AnimeStreamType.VIDEO,
                    kind = if (isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                    // Preserve empty directReferer ("") for fastDirectUrl/slowDirectUrl just like LumiPlay!
                    refererUrl = rareResolved.directReferer,
                    embedPageUrl = fallbackEmbedTarget,
                    userAgent = MOBILE_USER_AGENT,
                    sourceName = RareAnimesScraper.SOURCE_NAME,
                    headers = effectiveHeaders
                )
            }

            // Guaranteed WebView Sniffer / Embed Player fallback (matching LumiPlay lines 4122-4131):
            // NEVER drop a Rare server when direct extraction misses; load rareArgonFallbackUrl or currentServer.url in LumiSnifferWebPlayer!
            val hasArgonFallback = !rareResolved.embedUrl.isNullOrBlank() && !isNonStreamableFileHost(rareResolved.embedUrl)
            val refForEmbed = if (hasArgonFallback) {
                rareResolved.pageUrl.takeIf { it.startsWith("http") && it != rareResolved.embedUrl }
                    ?: "https://animetoonhindi.com/"
            } else {
                "${rareBaseUrl.trimEnd('/')}/"
            }
            return@withContext AnimeStream(
                label = normalizedRareLabel,
                langs = explicitLangs,
                url = fallbackEmbedTarget,
                type = AnimeStreamType.IFRAME,
                kind = AnimeStreamKind.EMBED,
                refererUrl = refForEmbed,
                embedPageUrl = fallbackEmbedTarget,
                userAgent = MOBILE_USER_AGENT,
                sourceName = RareAnimesScraper.SOURCE_NAME,
                headers = mapOf(
                    "User-Agent" to MOBILE_USER_AGENT,
                    "Referer" to refForEmbed
                )
            )
        }

        // 4. General Embed URL (e.g. Cybervynx / Smoothpre / VidMoly / short.icu / abysscdn)
        val defaultRef = when {
            rawUrl.contains("zephyrix", true) || rawUrl.contains("zephyrflick", true) ->
                "${watchBaseUrl.trimEnd('/')}/"
            server.sourceName.equals(RareAnimesScraper.SOURCE_NAME, true) -> "${rareBaseUrl.trimEnd('/')}/"
            else -> "${saltBaseUrl.trimEnd('/')}/"
        }

        // Fast-path: iframe-only blob hosts (short.icu / abysscdn / hydrax) never expose direct .m3u8 in raw HTML;
        // skip the slow HTTP HTML fetch so the Custom ExoPlayer HUD over WebView starts instantly!
        if (isIframeOnlyBlobHost(rawUrl)) {
            return@withContext AnimeStream(
                label = server.name.ifBlank { "Server" },
                langs = if (explicitLangs.size == 1) explicitLangs else emptyList(),
                url = rawUrl,
                type = AnimeStreamType.IFRAME,
                kind = AnimeStreamKind.EMBED,
                refererUrl = defaultRef,
                embedPageUrl = rawUrl,
                userAgent = MOBILE_USER_AGENT,
                sourceName = server.sourceName,
                headers = mapOf(
                    "User-Agent" to MOBILE_USER_AGENT,
                    "Referer" to defaultRef
                )
            )
        }

        val directExtracted = extractDirectStreamFromEmbedHtml(rawUrl, defaultRef)
        if (directExtracted != null) {
            val realLangs = directExtracted.embeddedAudioLanguages.ifEmpty {
                if (explicitLangs.size == 1) explicitLangs else emptyList()
            }
            return@withContext AnimeStream(
                label = server.name.ifBlank { "Server" },
                langs = realLangs,
                url = directExtracted.url,
                type = AnimeStreamType.VIDEO,
                kind = if (directExtracted.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                refererUrl = directExtracted.referer,
                embedPageUrl = rawUrl,
                userAgent = MOBILE_USER_AGENT,
                sourceName = server.sourceName,
                headers = directExtracted.headers
            )
        }

        if (isBlockedLandingPageUrl(rawUrl) || isNonStreamableFileHost(rawUrl)) {
            return@withContext null
        }

        AnimeStream(
            label = server.name.ifBlank { "Server" },
            langs = if (explicitLangs.size == 1) explicitLangs else emptyList(),
            url = rawUrl,
            type = AnimeStreamType.IFRAME,
            kind = AnimeStreamKind.EMBED,
            refererUrl = defaultRef,
            embedPageUrl = rawUrl,
            userAgent = MOBILE_USER_AGENT,
            sourceName = server.sourceName,
            headers = mapOf(
                "User-Agent" to MOBILE_USER_AGENT,
                "Referer" to defaultRef
            )
        )
    }
}