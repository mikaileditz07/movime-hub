package com.movime.hub.data.moviebox

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import kotlin.math.pow

/**
 * JSON adapters, DASH CloudFront/Edge-Cache policy manifest resolution,
 * deprecation clip filtering, and URL safety guards ported from `MovieBox-Tui`
 * (`adapt.rs`, `player.rs`, `proxy.rs`).
 */
object MovieBoxAdapt {

    private val STANDARD_HEIGHTS = setOf(2160L, 1440L, 1080L, 720L, 480L, 360L, 240L)

    fun isDashUrl(url: String): Boolean {
        val clean = url.substringBefore('#').substringBefore('?').lowercase(Locale.US)
        return clean.endsWith(".mpd") || clean.contains("/dash/")
    }

    fun isSafeProxyUrl(rawUrl: String): Boolean {
        val parsed = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase(Locale.US) ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = parsed.host?.trim()?.lowercase(Locale.US)?.trimStart('[')?.trimEnd(']') ?: return false
        if (host.isEmpty()) return false
        return !isForbiddenProxyHost(host)
    }

    private fun isForbiddenProxyHost(host: String): Boolean {
        if (host == "localhost" ||
            host.endsWith(".localhost") ||
            host.endsWith(".local") ||
            host.endsWith(".internal")
        ) {
            return true
        }
        // Check literal IPv4 addresses without performing blocking DNS
        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            val c = ipv4Parts[2].toInt()
            if (a == 0) return true // 0.0.0.0/8 unspecified
            if (a == 127) return true // 127.0.0.0/8 loopback
            if (a == 10) return true // 10.0.0.0/8 private
            if (a == 172 && b in 16..31) return true // 172.16.0.0/12 private
            if (a == 192 && b == 168) return true // 192.168.0.0/16 private
            if (a == 169 && b == 254) return true // 169.254.0.0/16 link-local
            if (a == 192 && b == 0 && c == 2) return true // TEST-NET-1
            if (a == 198 && b == 51 && c == 100) return true // TEST-NET-2
            if (a == 203 && b == 0 && c == 113) return true // TEST-NET-3
            if (a == 255) return true
        }
        // Literal IPv6 checks
        if (host.contains(':')) {
            if (host == "::1" || host == "::" || host.startsWith("fe80:") ||
                host.startsWith("fc") || host.startsWith("fd") || host.startsWith("::ffff:")
            ) {
                return true
            }
        }
        return false
    }

    private fun extract4DigitYear(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return Regex("""\b(19\d{2}|20\d{2})\b""").find(raw)?.groupValues?.getOrNull(1).orEmpty()
    }

    private fun optIdStr(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val raw = obj.opt(key) ?: continue
            val str = when (raw) {
                is Number -> raw.toLong().toString()
                is String -> raw.trim()
                else -> null
            }
            if (!str.isNullOrEmpty()) return str
        }
        return null
    }

    private fun optNumLong(obj: JSONObject, vararg keys: String): Long? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val raw = obj.opt(key) ?: continue
            when (raw) {
                is Number -> return raw.toLong()
                is String -> raw.trim().toLongOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun optNumDouble(obj: JSONObject, vararg keys: String): Double? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val raw = obj.opt(key) ?: continue
            when (raw) {
                is Number -> return raw.toDouble()
                is String -> raw.trim().toDoubleOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun optCleanStr(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val raw = obj.opt(key)
            if (raw is String && raw.isNotBlank()) return raw
        }
        return null
    }

    fun captionsJsonToOptions(payload: JSONObject): List<MovieBoxSubtitleOption> {
        val captions = payload.optJSONArray("extCaptions")
            ?: payload.optJSONObject("data")?.optJSONArray("extCaptions")
            ?: return emptyList()

        val seenUrls = HashSet<String>()
        val result = mutableListOf<MovieBoxSubtitleOption>()

        for (i in 0 until captions.length()) {
            val cap = captions.optJSONObject(i) ?: continue
            val url = cap.optString("url", "")
            if (url.isEmpty() || url.contains("aa348f2541d13ffe")) continue

            val size = optNumLong(cap, "size") ?: 0L
            if (size in 1..50) continue

            val rawName = optCleanStr(cap, "lanName")?.takeIf { it.isNotBlank() }
                ?: optCleanStr(cap, "lan")
                ?: "Unknown"

            if (rawName.equals("in", ignoreCase = true) && size <= 100) continue
            if (!seenUrls.add(url)) continue

            result.add(MovieBoxSubtitleOption(name = rawName, url = url))
        }
        return result
    }

    fun movieboxSubjectJsonToCatalogItem(s: JSONObject): MovieBoxCatalogItem? {
        val idStr = optIdStr(s, "subjectId", "id") ?: return null
        val title = optCleanStr(s, "title", "name") ?: "Unknown"
        val stype = optNumLong(s, "subjectType", "stype") ?: 1L
        val mediaType = if (stype == 2L) MovieBoxMediaType.SERIES else MovieBoxMediaType.MOVIE

        val yearRaw = optCleanStr(s, "releaseDate", "year", "releaseInfo")
        val year = extract4DigitYear(yearRaw).takeIf { it.isNotEmpty() }

        val posterUrl = s.optJSONObject("cover")?.optString("url", "")?.takeIf { it.isNotBlank() }
            ?: optCleanStr(s, "coverUrl", "poster", "pic")

        val seasonCount = optNumLong(s, "season")?.toInt()

        return MovieBoxCatalogItem(
            id = idStr,
            title = title,
            mediaType = mediaType,
            year = year,
            posterUrl = posterUrl,
            seasonCount = seasonCount
        )
    }

    fun movieboxSearchJsonToCatalog(payload: JSONObject): List<MovieBoxCatalogItem> {
        val data = payload.optJSONObject("data") ?: payload
        val resultsArr = data.optJSONArray("results")
        val firstSubjects = resultsArr?.optJSONObject(0)?.optJSONArray("subjects")
        val subjectsArr = firstSubjects ?: data.optJSONArray("list") ?: return emptyList()

        val items = ArrayList<MovieBoxCatalogItem>(subjectsArr.length())
        for (i in 0 until subjectsArr.length()) {
            val s = subjectsArr.optJSONObject(i) ?: continue
            movieboxSubjectJsonToCatalogItem(s)?.let { items.add(it) }
        }
        return items
    }

    fun movieboxHomepageJsonToCatalog(payload: Any): List<MovieBoxCatalogItem> {
        val groupsArr: JSONArray = when (payload) {
            is JSONObject -> payload.optJSONArray("items") ?: return emptyList()
            is JSONArray -> payload
            else -> return emptyList()
        }

        val items = mutableListOf<MovieBoxCatalogItem>()
        val seenIds = HashSet<String>()

        for (gIdx in 0 until groupsArr.length()) {
            val group = groupsArr.optJSONObject(gIdx) ?: continue
            val groupSubjects = mutableListOf<JSONObject>()

            group.optJSONObject("banner")?.optJSONArray("banners")?.let { banners ->
                for (i in 0 until banners.length()) {
                    banners.optJSONObject(i)?.optJSONObject("subject")?.let { groupSubjects.add(it) }
                }
            }
            group.optJSONObject("customData")?.optJSONArray("items")?.let { customItems ->
                for (i in 0 until customItems.length()) {
                    customItems.optJSONObject(i)?.optJSONObject("subject")?.let { groupSubjects.add(it) }
                }
            }
            group.optJSONArray("subjects")?.let { subjects ->
                for (i in 0 until subjects.length()) {
                    subjects.optJSONObject(i)?.let { groupSubjects.add(it) }
                }
            }

            for (subjectObj in groupSubjects) {
                val catItem = movieboxSubjectJsonToCatalogItem(subjectObj) ?: continue
                if (seenIds.add(catItem.id)) {
                    items.add(catItem)
                }
            }
        }
        return items
    }

    fun movieboxDetailsJsonToMediaDetails(payload: JSONObject): MovieBoxMediaDetails? {
        val subject = payload.optJSONObject("data")?.optJSONObject("subject")
            ?: payload.optJSONObject("subject")
            ?: payload

        val idStr = optIdStr(subject, "subjectId", "id") ?: return null
        val title = optCleanStr(subject, "title") ?: "Unknown"
        val stype = optNumLong(subject, "subjectType", "stype") ?: 1L
        val mediaType = if (stype == 2L) MovieBoxMediaType.SERIES else MovieBoxMediaType.MOVIE

        val year = extract4DigitYear(optCleanStr(subject, "releaseDate", "year"))
            .takeIf { it.isNotEmpty() }

        val description = optCleanStr(subject, "description", "intro")
        val tagline = optCleanStr(subject, "tagline")

        val ratingDouble = optNumDouble(subject, "imdbRatingValue", "rating")
        val imdbRating = ratingDouble?.let { String.format(Locale.US, "%.1f", it) }
            ?: optCleanStr(subject, "imdbRatingValue", "rating")

        val director = optCleanStr(subject, "director")
        val stars = optCleanStr(subject, "stars")
        val prints = optCleanStr(subject, "prints")
        val audios = optCleanStr(subject, "audios")
        val posterUrl = subject.optJSONObject("cover")?.optString("url", "")?.takeIf { it.isNotBlank() }
            ?: optCleanStr(subject, "coverUrl")

        val duration = optNumLong(subject, "duration")?.let { sec ->
            if (sec > 0) "${sec / 60}m" else null
        } ?: optCleanStr(subject, "duration")?.trim()?.takeIf {
            it.isNotEmpty() && it != "0m" && it != "0"
        }

        val genres = mutableListOf<String>()
        val genreArr = subject.optJSONArray("genre") ?: subject.optJSONArray("genres")
        if (genreArr != null) {
            for (i in 0 until genreArr.length()) {
                genreArr.optString(i, "").takeIf { it.isNotBlank() }?.let { genres.add(it) }
            }
        } else {
            optCleanStr(subject, "genre", "genres")?.split(',')?.forEach { part ->
                val clean = part.trim()
                if (clean.isNotEmpty()) genres.add(clean)
            }
        }

        val seasons = mutableListOf<MovieBoxSeason>()
        val seasonsNode = subject.opt("seasons")
        val seasonsArr = when (seasonsNode) {
            is JSONObject -> seasonsNode.optJSONArray("seasons")
            is JSONArray -> seasonsNode
            else -> null
        }
        if (seasonsArr != null) {
            val count = seasonsArr.length().coerceAtMost(100)
            for (i in 0 until count) {
                val s = seasonsArr.optJSONObject(i) ?: continue
                val seNum = optNumLong(s, "se")?.toInt()?.takeIf { it >= 0 } ?: continue
                val episodes = mutableListOf<MovieBoxEpisode>()
                val epArr = s.optJSONArray("episodeNumbers")
                if (epArr != null) {
                    val seen = HashSet<Int>()
                    for (j in 0 until epArr.length().coerceAtMost(10_000)) {
                        val raw = epArr.opt(j)
                        val epNum = when (raw) {
                            is Number -> raw.toInt()
                            is String -> raw.trim().toIntOrNull()
                            else -> null
                        }
                        if (epNum != null && epNum >= 0 && seen.add(epNum)) {
                            episodes.add(MovieBoxEpisode(season = seNum, number = epNum))
                        }
                    }
                    episodes.sortBy { it.number }
                } else {
                    val maxEp = optNumLong(s, "maxEp")?.toInt()?.takeIf { it in 1..10_000 }
                    if (maxEp != null) {
                        for (epNum in 1..maxEp) {
                            episodes.add(MovieBoxEpisode(season = seNum, number = epNum))
                        }
                    }
                }
                seasons.add(MovieBoxSeason(number = seNum, episodes = episodes))
            }
        }

        val dubs = mutableListOf<MovieBoxAudioTrackOption>()
        subject.optJSONArray("dubs")?.let { dubsArr ->
            for (i in 0 until dubsArr.length()) {
                val d = dubsArr.optJSONObject(i) ?: continue
                val subId = optIdStr(d, "subjectId", "id").orEmpty()
                val lang = optCleanStr(d, "lanName", "language", "lang") ?: "Unknown"
                val label = optCleanStr(d, "title", "name", "lanName") ?: lang
                dubs.add(MovieBoxAudioTrackOption(subjectId = subId, language = lang, label = label))
            }
        }

        return MovieBoxMediaDetails(
            id = idStr,
            title = title,
            mediaType = mediaType,
            year = year,
            description = description,
            tagline = tagline,
            imdbRating = imdbRating,
            director = director,
            stars = stars,
            prints = prints,
            audios = audios,
            posterUrl = posterUrl,
            duration = duration,
            genres = genres,
            seasons = seasons,
            dubs = dubs
        )
    }

    fun movieboxResourceItemToRelease(item: JSONObject): MovieBoxRelease {
        val filename = optCleanStr(item, "fileName", "title") ?: "Unknown Release"
        val resNum = optNumLong(item, "resolution")
        val resolution = resNum?.let { "${it}p" } ?: optCleanStr(item, "resolution")
        val codec = optCleanStr(item, "codecName", "codec")
        val language = optCleanStr(item, "language", "lanName")
        val sizeBytes = optNumLong(item, "size")
        val season = optNumLong(item, "se")?.toInt()
        val episode = optNumLong(item, "ep")?.toInt()
        val resourceId = optIdStr(item, "resourceId", "id")

        val mirrors = mutableListOf<MovieBoxSourceMirror>()
        val rawLink = optCleanStr(item, "resourceLink", "url")
        if (rawLink != null && !isDeprecationNoticeUrl(rawLink) && isSafeProxyUrl(rawLink)) {
            val label = optCleanStr(item, "uploadBy", "source") ?: "Direct"
            mirrors.add(
                MovieBoxSourceMirror(
                    label = label,
                    resolverUrl = rawLink,
                    headers = emptyList(),
                    directFile = false
                )
            )
        }

        return MovieBoxRelease(
            filename = filename,
            quality = resolution,
            codec = codec,
            language = language,
            sizeBytes = sizeBytes,
            season = season,
            episode = episode,
            mirrors = mirrors,
            resourceId = resourceId
        )
    }

    fun movieboxResourcePositionJsonToRelease(
        payload: JSONObject,
        original: MovieBoxRelease,
        userAgent: String
    ): MovieBoxRelease? {
        val resourceId = original.resourceId ?: return null
        val data = payload.optJSONObject("data") ?: payload
        val items = data.optJSONArray("list") ?: return null

        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val candidate = movieboxResourceItemToRelease(item)
            if (candidate.resourceId != resourceId ||
                candidate.season != original.season ||
                candidate.episode != original.episode
            ) {
                continue
            }
            val url = candidate.directUrl() ?: continue
            if (!isSafeProxyUrl(url)) continue

            val updatedMirrors = candidate.mirrors.map { m ->
                m.copy(
                    directFile = true,
                    headers = listOf("User-Agent" to userAgent)
                )
            }
            return original.copy(
                mirrors = updatedMirrors,
                sizeBytes = candidate.sizeBytes ?: original.sizeBytes
            )
        }
        return null
    }

    fun movieboxDetectorJsonToReleases(
        details: JSONObject,
        season: Int,
        episode: Int,
        userAgent: String
    ): List<MovieBoxRelease> {
        val data = details.optJSONObject("data") ?: details
        val detectors = data.optJSONArray("resourceDetectors") ?: return emptyList()
        val title = data.optString("title", "")

        val items = mutableListOf<JSONObject>()
        for (i in 0 until detectors.length()) {
            val detector = detectors.optJSONObject(i) ?: continue
            val resList = detector.optJSONArray("resolutionList")
            if (resList != null && resList.length() > 0) {
                for (j in 0 until resList.length()) {
                    resList.optJSONObject(j)?.let { items.add(it) }
                }
                continue
            }
            val downloadUrl = detector.optString("downloadUrl", "").takeIf { it.isNotBlank() }
                ?: continue
            val source = detector.optString("resourceLink", "")
            val synthetic = JSONObject().apply {
                put("title", title)
                put("resourceLink", downloadUrl)
                put("se", season)
                put("ep", episode)
                if (detector.has("firstSize")) put("size", detector.opt("firstSize"))
                if (detector.has("codecName")) put("codecName", detector.opt("codecName"))
                if (detector.has("resourceId")) put("resourceId", detector.opt("resourceId"))
                if (detector.has("uploadBy")) put("uploadBy", detector.opt("uploadBy"))
                resolutionFromSourceLink(source)?.let { put("resolution", it) }
            }
            items.add(synthetic)
        }

        val releases = mutableListOf<MovieBoxRelease>()
        for (item in items) {
            val release = movieboxResourceItemToRelease(item)
            if ((release.season ?: 0) != season || (release.episode ?: 0) != episode) continue
            val url = release.directUrl() ?: continue
            if (!isSafeProxyUrl(url)) continue
            val updatedMirrors = release.mirrors.map { m ->
                m.copy(
                    directFile = true,
                    headers = listOf("User-Agent" to userAgent)
                )
            }
            releases.add(release.copy(mirrors = updatedMirrors))
        }
        return releases
    }

    private fun resolutionFromSourceLink(link: String): Long? {
        val upper = link.uppercase(Locale.US)
        var idx = upper.indexOf('P')
        while (idx >= 0) {
            var start = idx
            while (start > 0 && upper[start - 1].isDigit()) {
                start--
            }
            val digits = upper.substring(start, idx)
            if (digits.length in 3..4) {
                return digits.toLongOrNull()
            }
            idx = upper.indexOf('P', idx + 1)
        }
        return null
    }

    fun isDeprecationNoticeUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.US)
        return lower.contains("1c7de0bd3393702d9191801f15f88f8d") ||
            lower.contains("9a0461bc39da389663bf3dbb17091d3f") ||
            lower.contains("b164fbfb4347792950bdfbfb563d39d9") ||
            lower.contains("/notice.mp4") ||
            (lower.contains("macdn.aoneroom.com") && lower.contains("/other/"))
    }

    private fun toDashMpd(urlStr: String): String? {
        val base = urlStr.trim().trimEnd('*').trimEnd('/')
        if (base.isEmpty() ||
            !(base.startsWith("http://") || base.startsWith("https://")) ||
            !isSafeProxyUrl(base)
        ) {
            return null
        }
        if (base.split('/').any { it == "hls" }) return null

        val afterScheme = base.removePrefix("https://").removePrefix("http://")
        val slashIdx = afterScheme.indexOf('/')
        if (slashIdx <= 0) return null
        val hostPart = afterScheme.substring(0, slashIdx)
        val pathPart = afterScheme.substring(slashIdx + 1)
        if (!hostPart.contains('.') || pathPart.isEmpty()) return null

        if (base.endsWith(".mpd")) return base
        val lastSegment = base.substringAfterLast('/')
        if (lastSegment.contains('.')) return null
        return "$base/index.mpd"
    }

    private fun statementRenditionHeight(resource: String): Long {
        var best = 0L
        val run = StringBuilder()
        for (ch in "$resource/") {
            if (ch.isDigit()) {
                run.append(ch)
            } else if (run.isNotEmpty()) {
                val v = run.toString().toLongOrNull()
                if (v != null && STANDARD_HEIGHTS.contains(v)) {
                    best = maxOf(best, v)
                }
                run.clear()
            }
        }
        return best
    }

    private fun decodeBase64Padded(raw: String): ByteArray? {
        val clean = raw.trim()
        val pad = (4 - (clean.length % 4)) % 4
        val padded = if (pad > 0) clean + "=".repeat(pad) else clean
        return runCatching { Base64.decode(padded, Base64.DEFAULT) }.getOrNull()
    }

    fun resolveDashManifestFromPolicy(signCookie: String): String? {
        for (part in signCookie.split(';')) {
            val trimmed = part.trim()
            val urlPrefixIdx = trimmed.indexOf("urlprefix=")
            if (urlPrefixIdx >= 0) {
                val prefixPart = trimmed.substring(urlPrefixIdx + "urlprefix=".length)
                val b64Token = prefixPart.substringBefore(':').trim()
                val normalized = b64Token.replace('-', '+').replace('_', '/')
                val decodedBytes = decodeBase64Padded(normalized)
                if (decodedBytes != null) {
                    val urlStr = String(decodedBytes, Charsets.UTF_8)
                    val mpd = toDashMpd(urlStr)
                    if (mpd != null) return mpd
                }
            }
            if (trimmed.startsWith("CloudFront-Policy=")) {
                val policyClean = trimmed.removePrefix("CloudFront-Policy=").trim()
                val normalized = policyClean
                    .replace('-', '+')
                    .replace('_', '=')
                    .replace('~', '/')
                val decodedBytes = decodeBase64Padded(normalized) ?: continue
                val json = runCatching { JSONObject(String(decodedBytes, Charsets.UTF_8)) }.getOrNull()
                    ?: continue

                var bestHeight = -1L
                var bestMpd: String? = null
                val statements = json.optJSONArray("Statement") ?: continue
                for (i in 0 until statements.length()) {
                    val st = statements.optJSONObject(i) ?: continue
                    val resource = st.optString("Resource", "").takeIf { it.isNotEmpty() } ?: continue
                    val mpd = toDashMpd(resource) ?: continue
                    val height = statementRenditionHeight(resource)
                    if (bestMpd == null || height > bestHeight) {
                        bestHeight = height
                        bestMpd = mpd
                    }
                }
                if (bestMpd != null) return bestMpd
            }
        }
        return null
    }

    fun movieboxPlayInfoJsonToReleases(
        payload: JSONObject,
        season: Int,
        episode: Int,
        userAgent: String
    ): List<MovieBoxRelease> {
        val data = payload.optJSONObject("data") ?: payload
        val rawTitlePrefix = data.optString("title", "MovieBox Stream").ifBlank { "MovieBox Stream" }
        val titlePrefix = MovieBoxTitle.cleanMovieBoxTitle(rawTitlePrefix)
        val streams = data.optJSONArray("streams") ?: return emptyList()

        val releases = mutableListOf<MovieBoxRelease>()

        for (i in 0 until streams.length()) {
            val stream = streams.optJSONObject(i) ?: continue
            val streamId = optIdStr(stream, "id")
            val formatType = stream.optString("format", "MP4").ifBlank { "MP4" }
            val codec = optCleanStr(stream, "codecName", "codec")
            val sizeBytes = optNumLong(stream, "size")

            val resolutionsStr = optCleanStr(stream, "resolutions")
                ?: optCleanStr(data, "displayResolutions")
                ?: ""

            val signCookie = stream.optString("signCookie", "")
            val streamUrl = stream.optString("url", "")

            val playableUrl = resolveDashManifestFromPolicy(signCookie) ?: run {
                if (isDeprecationNoticeUrl(streamUrl)) null
                else if (streamUrl.startsWith("http") && isSafeProxyUrl(streamUrl)) streamUrl
                else null
            } ?: continue

            val headers = mutableListOf(
                "Referer" to MovieBoxProvider.STREAM_REFERER,
                "User-Agent" to userAgent
            )
            if (signCookie.isNotEmpty()) {
                val cleanCookie = signCookie.trimEnd(';')
                    .split(';')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString("; ")
                if (cleanCookie.isNotEmpty()) {
                    headers.add("Cookie" to cleanCookie)
                }
            }

            val parsedResolutions = resolutionsStr
                .split(',')
                .mapNotNull { it.trim().toIntOrNull() }
                .distinct()
                .sortedDescending()

            val ownRes = stream.optString("resolutions", "")
                .split(',')
                .mapNotNull { it.trim().toIntOrNull() }
                .maxOrNull()
                ?.takeIf { it > 0 }

            val isDash = isDashUrl(playableUrl)
            val resOptions: List<Int?> = if (isDash) {
                if (parsedResolutions.isEmpty()) listOf(null) else parsedResolutions
            } else {
                listOf(ownRes)
            }

            val codecDisp = codec ?: formatType
            val highestRes = parsedResolutions.firstOrNull()?.toDouble() ?: 0.0
            val directQuality = if (isDash) null else ownRes?.let { "${it}p" }

            for (resOpt in resOptions) {
                val resLabel = resOpt?.let { "${it}p" }.orEmpty()
                val labelParts = if (resLabel.isEmpty()) codecDisp else "$resLabel $codecDisp"
                val filename = if (season > 0 && episode > 0) {
                    "$titlePrefix S${"%02d".format(Locale.US, season)}E${"%02d".format(Locale.US, episode)} $labelParts"
                } else {
                    "$titlePrefix $labelParts"
                }

                val mirror = MovieBoxSourceMirror(
                    label = labelParts,
                    resolverUrl = playableUrl,
                    headers = headers.toList(),
                    directFile = true
                )

                val scaledSize = sizeBytes?.let { total ->
                    if (resOpt != null && highestRes > 0.0 && resOpt.toDouble() < highestRes) {
                        val scale = (resOpt.toDouble() / highestRes).pow(1.6).coerceIn(0.15, 1.0)
                        (total.toDouble() * scale).toLong()
                    } else {
                        total
                    }
                }

                releases.add(
                    MovieBoxRelease(
                        filename = filename,
                        quality = if (isDash) resOpt?.let { "${it}p" } else directQuality,
                        codec = codec,
                        language = null,
                        sizeBytes = scaledSize,
                        season = if (season > 0) season else null,
                        episode = if (episode > 0) episode else null,
                        mirrors = listOf(mirror),
                        resourceId = streamId
                    )
                )
            }
        }
        return releases
    }
}
