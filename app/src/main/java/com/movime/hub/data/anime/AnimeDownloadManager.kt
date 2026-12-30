package com.movime.hub.data.anime

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadHelper
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.movime.hub.data.settings.AppSettingsRepository
import com.movime.hub.model.AnimeDownloadQuality
import com.movime.hub.model.AnimeDownloadRecord
import com.movime.hub.model.AnimeDownloadStatus
import com.movime.hub.model.AnimeDownloadedGroupItem
import com.movime.hub.model.AnimeEpisode
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.EnrichedAnimeEntry
import com.movime.hub.model.buildAnimeDownloadId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Coordinates MovieBox-style multi-episode background downloads using AndroidX Media3
 * [DownloadManager] (`HlsDownloader` for `.m3u8` + `ProgressiveDownloader` for `.mp4`/`.mkv`),
 * app-private [SimpleCache], and strict Movie vs. Series-Folder grouping with ascending
 * `(seasonNumber, episodeNumber)` sorting.
 */
@OptIn(UnstableApi::class)
class AnimeDownloadController private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "AnimeDownloadCtrl"
        private const val PREFS_NAME = "movime_hub_offline_downloads_v1"
        private const val KEY_RECORDS_JSON = "KEY_ANIME_DOWNLOAD_RECORDS_JSON"
        private const val CACHE_DIR_NAME = "anime_offline_media_cache"
        private const val STOP_REASON_USER_PAUSED = 101

        @Volatile
        private var instance: AnimeDownloadController? = null

        fun getInstance(context: Context): AnimeDownloadController {
            return instance ?: synchronized(this) {
                instance ?: AnimeDownloadController(context.applicationContext).also { instance = it }
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val hubRepository = AnimeHubRepository()

    private val databaseProvider = StandaloneDatabaseProvider(appContext)
    val downloadCache: SimpleCache = SimpleCache(
        File(appContext.filesDir, CACHE_DIR_NAME).apply { mkdirs() },
        NoOpCacheEvictor(),
        databaseProvider
    )

    private val upstreamDataSourceFactory = AnimeIpv4DownloadDataSource.Factory()

    val downloadManager: DownloadManager = DownloadManager(
        appContext,
        databaseProvider,
        downloadCache,
        upstreamDataSourceFactory,
        Executors.newFixedThreadPool(6)
    ).apply {
        // Download up to 3 episodes/segments concurrently with 5 retries for 5G stability
        maxParallelDownloads = 3
        minRetryCount = 5
        val wifiOnly = runCatching {
            AppSettingsRepository.getInstance(appContext).settings.value.wifiOnlyDownloads
        }.getOrDefault(false)
        requirements = Requirements(
            if (wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK
        )
    }

    fun setWifiOnlyDownloads(wifiOnly: Boolean) {
        downloadManager.requirements = Requirements(
            if (wifiOnly) Requirements.NETWORK_UNMETERED else Requirements.NETWORK
        )
    }

    fun getOfflineStorageUsageBytes(): Long {
        val offlineDir = File(appContext.filesDir, CACHE_DIR_NAME)
        val offlineSize = dirSizeBytes(offlineDir)
        val cacheSize = dirSizeBytes(appContext.cacheDir)
        return offlineSize + cacheSize
    }

    fun clearTempCache(): Long {
        val cacheSize = dirSizeBytes(appContext.cacheDir)
        runCatching {
            appContext.cacheDir.listFiles()?.forEach { child ->
                child.deleteRecursively()
            }
        }
        return cacheSize
    }

    private fun dirSizeBytes(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var sum = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) sum += f.length()
        }
        return sum
    }

    private val _records = MutableStateFlow<List<AnimeDownloadRecord>>(emptyList())
    val records: StateFlow<List<AnimeDownloadRecord>> = _records.asStateFlow()

    val activeQueue: StateFlow<List<AnimeDownloadRecord>> = _records
        .map { list ->
            // Strictly preserve the original queue sequence even when #1 is paused and #2 is downloading.
            // Items only leave this queue when completed (moving into Downloaded).
            list.filter { it.isActiveQueueItem }
                .sortedWith(
                    compareBy<AnimeDownloadRecord>(
                        { it.addedAt },
                        { it.seasonNumber },
                        { it.episodeNumber }
                    )
                )
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val activeDownloadCount: StateFlow<Int> = _records
        .map { list ->
            list.count {
                it.status == AnimeDownloadStatus.RESOLVING ||
                    it.status == AnimeDownloadStatus.QUEUED ||
                    it.status == AnimeDownloadStatus.DOWNLOADING
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, 0)

    /**
     * Completed downloads grouped strictly as:
     * - Movies -> single playable [AnimeDownloadedGroupItem.MovieEntry]
     * - Series/Anime -> single [AnimeDownloadedGroupItem.SeriesFolder] with episodes
     *   strictly sorted ascending by `(seasonNumber, episodeNumber)`.
     */
    val groupedCompletedDownloads: StateFlow<List<AnimeDownloadedGroupItem>> = _records
        .map { list -> buildGroupedLibrary(list) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val lastBytesByDownloadId = ConcurrentHashMap<String, Pair<Long, Long>>()

    init {
        val loaded = loadRecordsFromPrefs()
        loaded.forEach { rec ->
            if (rec.streamUrl.isNotBlank() && rec.streamHeaders.isNotEmpty()) {
                AnimeIpv4DownloadDataSource.registerHeaders(rec.streamUrl, rec.streamHeaders)
            }
        }
        _records.value = loaded
        reconcileWithDownloadIndex()

        downloadManager.addListener(object : DownloadManager.Listener {
            override fun onDownloadChanged(
                downloadManager: DownloadManager,
                download: Download,
                finalException: Exception?
            ) {
                syncSingleDownloadState(download, finalException)
            }

            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
                removeRecordLocal(download.request.id)
            }
        })

        // Live progress & speed poller while any download is running
        scope.launch {
            while (true) {
                val current = downloadManager.currentDownloads
                if (current.isNotEmpty()) {
                    current.forEach { dl -> syncSingleDownloadState(dl, null) }
                    delay(850L)
                } else {
                    delay(1800L)
                }
            }
        }
    }

    fun getRecordById(downloadId: String): AnimeDownloadRecord? {
        return _records.value.firstOrNull { it.downloadId == downloadId }
    }

    fun findCompletedDownload(downloadId: String): AnimeDownloadRecord? {
        val rec = _records.value.firstOrNull {
            it.downloadId == downloadId && it.status == AnimeDownloadStatus.COMPLETED
        } ?: return null
        val dmEntry = runCatching { downloadManager.downloadIndex.getDownload(downloadId) }.getOrNull()
        return if (dmEntry != null && dmEntry.state == Download.STATE_COMPLETED) rec else null
    }

    fun findCompletedDownload(animeId: String, seasonNumber: Int, episodeNumber: Int, isMovie: Boolean): AnimeDownloadRecord? {
        val id = buildAnimeDownloadId(animeId, seasonNumber, episodeNumber, isMovie)
        return findCompletedDownload(id)
    }

    fun getCompletedMediaItem(downloadId: String): MediaItem? {
        val dmEntry = runCatching { downloadManager.downloadIndex.getDownload(downloadId) }.getOrNull() ?: return null
        if (dmEntry.state != Download.STATE_COMPLETED) return null
        return dmEntry.request.toMediaItem()
    }

    fun buildOfflineCacheDataSourceFactory(): CacheDataSource.Factory {
        return CacheDataSource.Factory()
            .setCache(downloadCache)
            .setUpstreamDataSourceFactory(null)
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    fun getTotalDownloadedBytes(): Long {
        return _records.value
            .filter { it.status == AnimeDownloadStatus.COMPLETED }
            .sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
    }

    /**
     * Instant fallback size estimates per quality (`360p`, `480p`, `720p`, `1080p`) so the
     * Download Sheet shows MB/GB sizes immediately with zero waiting.
     */
    fun getInstantEstimatedBytesPerQuality(
        isMovie: Boolean,
        knownDurationMs: Long = 0L
    ): Map<AnimeDownloadQuality, Long> {
        val durationSec = if (knownDurationMs >= 60_000L) {
            knownDurationMs / 1000.0
        } else if (isMovie) {
            100.0 * 60.0 // ~100 min standard anime movie
        } else {
            24.0 * 60.0 // ~24 min standard anime episode
        }
        // Typical H.264/AAC anime HLS bitrates (video + audio bits/sec)
        val bitrateByQuality = mapOf(
            AnimeDownloadQuality.P360 to 420_000.0,
            AnimeDownloadQuality.P480 to 720_000.0,
            AnimeDownloadQuality.P720 to 1_350_000.0,
            AnimeDownloadQuality.P1080 to 2_450_000.0
        )
        return bitrateByQuality.mapValues { (_, bps) ->
            ((bps * durationSec) / 8.0).toLong().coerceAtLeast(15L * 1024L * 1024L)
        }
    }

    /**
     * Inspects the real HLS master playlist (`#EXT-X-STREAM-INF` `BANDWIDTH` + `RESOLUTION`) or
     * progressive MP4 `Content-Length` over IPv4 to refine per-quality MB/GB estimates accurately.
     * Returns `(sizesMap, isRealMeasured)`.
     */
    suspend fun fetchRealQualityByteSizes(
        streams: List<AnimeStream>,
        isMovie: Boolean,
        knownDurationMs: Long = 0L
    ): Pair<Map<AnimeDownloadQuality, Long>, Boolean> = withContext(Dispatchers.IO) {
        val fallback = getInstantEstimatedBytesPerQuality(isMovie, knownDurationMs)
        val target = streams.firstOrNull {
            (it.kind == AnimeStreamKind.HLS || it.kind == AnimeStreamKind.VIDEO) &&
                it.url.startsWith("http", ignoreCase = true)
        } ?: return@withContext fallback to false

        val durationSec = if (knownDurationMs >= 60_000L) {
            knownDurationMs / 1000.0
        } else if (isMovie) {
            100.0 * 60.0
        } else {
            24.0 * 60.0
        }

        val lowerUrl = target.url.lowercase(Locale.US)
        val isDash = com.movime.hub.data.providers.JsCatalogBridge.isDashUrl(target.url)
        val isHls = !isDash && (
            target.kind == AnimeStreamKind.HLS ||
                lowerUrl.contains(".m3u8") ||
                lowerUrl.contains("m3u8") ||
                lowerUrl.contains("master.txt") ||
                lowerUrl.contains("/hls/") ||
                lowerUrl.contains("/manifest")
            )

        val headers = buildStreamHeaders(target)

        if (!isHls && !isDash) {
            val headLen = runCatching {
                val reqBuilder = okhttp3.Request.Builder().url(target.url).head()
                headers.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
                AnimeStreamResolver.ipv4StreamHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    resp.header("Content-Length")?.toLongOrNull() ?: -1L
                }
            }.getOrDefault(-1L)
            if (headLen > 5L * 1024L * 1024L) {
                val scaled = mapOf(
                    AnimeDownloadQuality.P360 to (headLen * 0.35).toLong().coerceAtLeast(15L * 1024L * 1024L),
                    AnimeDownloadQuality.P480 to (headLen * 0.58).toLong().coerceAtLeast(25L * 1024L * 1024L),
                    AnimeDownloadQuality.P720 to headLen,
                    AnimeDownloadQuality.P1080 to headLen
                )
                return@withContext scaled to true
            }
            return@withContext fallback to false
        }

        val manifest = runCatching {
            val reqBuilder = okhttp3.Request.Builder().url(target.url).get()
            headers.forEach { (k, v) -> if (v.isNotBlank()) reqBuilder.header(k, v) }
            AnimeStreamResolver.ipv4StreamHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
        }.getOrDefault("")

        if (!manifest.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
            return@withContext fallback to false
        }

        val hasSeparateAudio = manifest.contains("#EXT-X-MEDIA:TYPE=AUDIO", ignoreCase = true)
        val audioOverheadBps = if (hasSeparateAudio) 128_000.0 else 0.0
        val avgBwRegex = Regex("""AVERAGE-BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
        val bwRegex = Regex("""(?:^|,)BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
        val resRegex = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)

        val variants = mutableListOf<Pair<Int, Long>>() // (height, totalBps)
        manifest.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                val bw = avgBwRegex.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: bwRegex.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: return@forEach
                val height = resRegex.find(line)?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                variants.add(height to (bw + audioOverheadBps.toLong()))
            }
        }

        if (variants.isEmpty()) {
            return@withContext fallback to false
        }

        val sortedVariants = variants.sortedBy { it.second }
        val refined = LinkedHashMap<AnimeDownloadQuality, Long>()
        AnimeDownloadQuality.entries.forEach { quality ->
            val matchingByHeight = sortedVariants
                .filter { it.first in 1..quality.maxHeight }
                .maxByOrNull { it.first }
            val chosenBps = matchingByHeight?.second ?: when (quality) {
                AnimeDownloadQuality.P360 -> sortedVariants.first().second
                AnimeDownloadQuality.P480 -> sortedVariants.getOrElse(sortedVariants.size / 3) { sortedVariants.first() }.second
                AnimeDownloadQuality.P720 -> sortedVariants.getOrElse((sortedVariants.size * 2) / 3) { sortedVariants.last() }.second
                AnimeDownloadQuality.P1080 -> sortedVariants.last().second
            }
            val bytes = ((chosenBps.toDouble() * durationSec) / 8.0)
                .toLong()
                .coerceAtLeast(15L * 1024L * 1024L)
            refined[quality] = bytes
        }

        refined to true
    }

    /**
     * Probes real per-episode file sizes (in bytes) across qualities for the download sheet
     * so each episode row reflects its own actual stream size rather than duplicating one value.
     */
    suspend fun fetchPerEpisodeSizes(
        episodes: List<AnimeEpisode>,
        cleanTitle: String,
        seasonNumber: Int,
        isMovie: Boolean,
        preResolvedByEpNum: Map<Int, List<AnimeStream>> = emptyMap(),
        knownDurationMs: Long = 0L
    ): Map<Int, Map<AnimeDownloadQuality, Long>> = withContext(Dispatchers.IO) {
        if (episodes.isEmpty()) return@withContext emptyMap()
        val repo = AnimeHubRepository()
        coroutineScope {
            episodes.take(12).map { ep ->
                async {
                    withTimeoutOrNull(5000L) {
                        val pre = preResolvedByEpNum[ep.epNum].orEmpty()
                        val epStreams = pre.ifEmpty {
                            repo.resolveEpisodeStreams(
                                episode = ep,
                                activeRawPostTitle = cleanTitle,
                                cleanTitle = cleanTitle,
                                seasonNumber = seasonNumber,
                                isMovie = isMovie
                            ).streams
                        }
                        if (epStreams.isNotEmpty()) {
                            val (sizes, measured) = fetchRealQualityByteSizes(
                                streams = epStreams,
                                isMovie = isMovie,
                                knownDurationMs = knownDurationMs
                            )
                            if (measured) ep.epNum to sizes else null
                        } else null
                    }
                }
            }.awaitAll().filterNotNull().toMap()
        }
    }

    private fun sumExtInfSeconds(playlistText: String): Double {
        var total = 0.0
        val regex = Regex("""#EXTINF:([0-9]+(?:\.[0-9]+)?)""")
        for (match in regex.findAll(playlistText)) {
            total += match.groupValues[1].toDoubleOrNull() ?: 0.0
        }
        return total
    }

    private fun probeHlsDurationSeconds(
        masterOrMediaUrl: String,
        manifestText: String,
        headers: Map<String, String>
    ): Double {
        val directSum = sumExtInfSeconds(manifestText)
        if (directSum > 30.0) return directSum

        val lines = manifestText.lineSequence().map { it.trim() }.toList()
        var expectUri = false
        var firstVariantUrl = ""
        for (line in lines) {
            if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                expectUri = true
                continue
            }
            if (expectUri && line.isNotEmpty() && !line.startsWith("#")) {
                firstVariantUrl = runCatching {
                    java.net.URI(masterOrMediaUrl).resolve(line).toString()
                }.getOrDefault("")
                if (firstVariantUrl.startsWith("http", ignoreCase = true)) break
                expectUri = false
            }
        }
        if (firstVariantUrl.isBlank()) return 0.0

        val mediaBody = runCatching {
            val rb = okhttp3.Request.Builder().url(firstVariantUrl).get()
            headers.forEach { (k, hv) -> if (hv.isNotBlank()) rb.header(k, hv) }
            AnimeStreamResolver.ipv4ProbeHttpClient.newCall(rb.build()).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
        }.getOrDefault("")
        return if (mediaBody.isNotBlank()) sumExtInfSeconds(mediaBody) else 0.0
    }

    /**
     * Probes real available qualities and exact byte sizes for a given stream list
     * without inventing fake/duplicate sizes for unavailable tiers.
     */
    suspend fun probeRealQualitiesForStream(
        streams: List<AnimeStream>,
        preferredAudio: String,
        isMovie: Boolean,
        knownDurationMs: Long = 0L
    ): List<Triple<AnimeDownloadQuality, Long, Boolean>> = withContext(Dispatchers.IO) {
        val playable = streams.filter {
            (it.kind == AnimeStreamKind.HLS || it.kind == AnimeStreamKind.VIDEO) &&
                it.url.startsWith("http", ignoreCase = true)
        }
        if (playable.isEmpty()) return@withContext emptyList()

        val fallbackDurationSec = if (knownDurationMs >= 60_000L) {
            knownDurationMs / 1000.0
        } else if (isMovie) {
            110.0 * 60.0
        } else {
            24.0 * 60.0
        }

        val pref = preferredAudio.trim().lowercase(Locale.US)
        val resultMap = LinkedHashMap<AnimeDownloadQuality, Pair<Long, Boolean>>()

        // 1. Check explicit multi-quality MP4/MKV/HLS variants from the stream (e.g. MovieBox / 4KHDHub / PulseHD)
        val targetStream = playable.firstOrNull { st ->
            pref.isNotBlank() && st.langs.any { it.lowercase(Locale.US).contains(pref) }
        } ?: playable.first()

        val matchingVariants = if (targetStream.qualityVariants.isNotEmpty()) {
            val langFiltered = if (pref.isNotBlank()) {
                targetStream.qualityVariants.filter {
                    it.language.lowercase(Locale.US).contains(pref) ||
                        pref.contains(it.language.lowercase(Locale.US))
                }
            } else emptyList()
            langFiltered.ifEmpty { targetStream.qualityVariants }
        } else emptyList()

        fun isLikelyVideoContentType(ct: String?): Boolean {
            val lower = ct.orEmpty().lowercase(Locale.US)
            if (lower.isBlank()) return true
            if (lower.contains("text/html") ||
                lower.contains("mpegurl") ||
                lower.contains("dash+xml") ||
                lower.contains("application/json") ||
                lower.contains("text/plain")
            ) {
                return false
            }
            return true
        }

        val minRealVideoBytes = 5L * 1024L * 1024L

        if (matchingVariants.isNotEmpty() && matchingVariants.none { it.isHls }) {
            for (v in matchingVariants) {
                val q = AnimeDownloadQuality.fromLabel(v.label)
                if (resultMap.containsKey(q)) continue
                val reportedSize = v.sizeBytes.takeIf { it >= minRealVideoBytes }
                if (reportedSize != null) {
                    resultMap[q] = reportedSize to true
                    continue
                }
                val headers = buildStreamHeaders(targetStream) + v.headers
                val len = runCatching {
                    val rb = okhttp3.Request.Builder().url(v.url).head()
                    headers.forEach { (k, hv) -> if (hv.isNotBlank()) rb.header(k, hv) }
                    AnimeStreamResolver.ipv4StreamHttpClient.newCall(rb.build()).execute().use { resp ->
                        if (!resp.isSuccessful || !isLikelyVideoContentType(resp.header("Content-Type"))) {
                            -1L
                        } else {
                            resp.header("Content-Length")?.toLongOrNull() ?: -1L
                        }
                    }
                }.getOrDefault(-1L)
                if (len >= minRealVideoBytes) {
                    resultMap[q] = len to true
                } else {
                    resultMap[q] = 0L to false
                }
            }
            if (resultMap.isNotEmpty()) {
                return@withContext resultMap.entries
                    .sortedByDescending { it.key.maxHeight }
                    .map { Triple(it.key, it.value.first, it.value.second) }
            }
        }

        // 2. Check HLS master playlist for REAL available resolutions and bandwidths
        val lowerUrl = targetStream.url.lowercase(Locale.US)
        val isDash = com.movime.hub.data.providers.JsCatalogBridge.isDashUrl(targetStream.url)
        val isHls = !isDash && (
            targetStream.kind == AnimeStreamKind.HLS ||
                lowerUrl.contains(".m3u8") ||
                lowerUrl.contains("m3u8") ||
                lowerUrl.contains("master.txt") ||
                lowerUrl.contains("/hls/") ||
                lowerUrl.contains("/manifest")
            )
        val headers = buildStreamHeaders(targetStream)

        if (isHls) {
            val manifest = runCatching {
                val rb = okhttp3.Request.Builder().url(targetStream.url).get()
                headers.forEach { (k, hv) -> if (hv.isNotBlank()) rb.header(k, hv) }
                AnimeStreamResolver.ipv4StreamHttpClient.newCall(rb.build()).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")

            if (manifest.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
                val exactDurationSec = probeHlsDurationSeconds(targetStream.url, manifest, headers)
                val durationSec = if (exactDurationSec > 30.0) exactDurationSec else fallbackDurationSec
                val hasSeparateAudio = manifest.contains("#EXT-X-MEDIA:TYPE=AUDIO", ignoreCase = true)
                val audioBps = if (hasSeparateAudio) 128_000.0 else 0.0
                val avgBwRegex = Regex("""AVERAGE-BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
                val bwRegex = Regex("""(?:^|,)BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
                val resRegex = Regex("""RESOLUTION=(\d+)x(\d+)""", RegexOption.IGNORE_CASE)

                manifest.lineSequence().forEach { rawLine ->
                    val line = rawLine.trim()
                    if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
                        val rm = resRegex.find(line)
                        val w = rm?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        val h = rm?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                        val fallbackBps = when {
                            h >= 2160 || w >= 3800 -> 8_000_000L
                            h >= 1440 || w >= 2500 -> 4_500_000L
                            h >= 1080 || w >= 1900 -> 2_600_000L
                            h >= 720 || w >= 1200 -> 1_300_000L
                            h >= 480 || w >= 800 -> 650_000L
                            else -> 400_000L
                        }
                        val bw = avgBwRegex.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull()
                            ?: bwRegex.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull()
                            ?: fallbackBps
                        val normLbl = AnimeStreamResolver.normalizeResolutionLabel(w, h)
                        val q = AnimeDownloadQuality.fromLabel(normLbl)
                        val estBytes = (((bw.toDouble() + audioBps) * durationSec) / 8.0).toLong()
                            .coerceAtLeast(minRealVideoBytes)
                        val existing = resultMap[q]?.first ?: 0L
                        if (estBytes > existing) {
                            resultMap[q] = estBytes to true
                        }
                    }
                }
                if (resultMap.isNotEmpty()) {
                    return@withContext resultMap.entries
                        .sortedByDescending { it.key.maxHeight }
                        .map { Triple(it.key, it.value.first, it.value.second) }
                }
            }
        }

        // 3. Fallback: single progressive file HEAD request for exact Content-Length
        val headLen = if (isHls || isDash) {
            -1L
        } else {
            runCatching {
                val rb = okhttp3.Request.Builder().url(targetStream.url).head()
                headers.forEach { (k, hv) -> if (hv.isNotBlank()) rb.header(k, hv) }
                AnimeStreamResolver.ipv4StreamHttpClient.newCall(rb.build()).execute().use { resp ->
                    if (!resp.isSuccessful || !isLikelyVideoContentType(resp.header("Content-Type"))) {
                        -1L
                    } else {
                        resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    }
                }
            }.getOrDefault(-1L)
        }
        val validHeadLen = headLen.takeIf { it >= minRealVideoBytes } ?: 0L
        val singleQ = AnimeDownloadQuality.fromLabel(targetStream.qualityLabel.ifBlank { "720P" })
        listOf(Triple(singleQ, validHeadLen, validHeadLen >= minRealVideoBytes))
    }

    /**
     * Resolves and enqueues one or more selected episodes for background offline download.
     */
    fun enqueueEpisodes(
        entry: EnrichedAnimeEntry,
        rawPostTitle: String,
        cleanTitle: String,
        isMovie: Boolean,
        seasonNumber: Int,
        episodes: List<AnimeEpisode>,
        quality: AnimeDownloadQuality,
        preferredAudio: String,
        preResolvedStreamsByEpNum: Map<Int, List<AnimeStream>> = emptyMap()
    ) {
        if (episodes.isEmpty()) return
        val animeId = entry.item.stableId
        val posterUrl = entry.resolvedPoster
        val backdropUrl = entry.resolvedBackdrop
        val seriesUrl = entry.item.url
        val sourceName = entry.item.sourceName
        val nowBase = System.currentTimeMillis()

        // Sort queued batch ascending so episodes queue neatly in episode order
        val orderedEpisodes = episodes.sortedBy { it.epNum }

        orderedEpisodes.forEachIndexed { idx, ep ->
            val downloadId = buildAnimeDownloadId(animeId, seasonNumber, ep.epNum, isMovie)
            val existingCompleted = findCompletedDownload(downloadId)
            if (existingCompleted != null) return@forEachIndexed

            val initialRecord = AnimeDownloadRecord(
                downloadId = downloadId,
                animeId = animeId,
                animeTitle = cleanTitle.ifBlank { entry.cleanTitleText },
                rawTitle = rawPostTitle.ifBlank { entry.item.rawTitle },
                posterUrl = posterUrl,
                backdropUrl = backdropUrl,
                seriesUrl = seriesUrl,
                sourceName = sourceName,
                isMovie = isMovie,
                seasonNumber = if (isMovie) 1 else seasonNumber.coerceAtLeast(1),
                episodeNumber = if (isMovie) 1 else ep.epNum.coerceAtLeast(1),
                episodeTitle = ep.title.ifBlank { if (isMovie) cleanTitle else "Episode ${ep.epNum}" },
                qualityLabel = quality.label,
                audioLanguage = preferredAudio.ifBlank { "Multi" },
                status = AnimeDownloadStatus.RESOLVING,
                addedAt = nowBase + idx
            )
            upsertRecord(initialRecord)

            scope.launch {
                resolveAndStartDownload(
                    record = initialRecord,
                    episode = ep,
                    entry = entry,
                    quality = quality,
                    preferredAudio = preferredAudio,
                    preResolvedStreams = preResolvedStreamsByEpNum[ep.epNum].orEmpty()
                )
            }
        }
    }

    private suspend fun resolveAndStartDownload(
        record: AnimeDownloadRecord,
        episode: AnimeEpisode,
        entry: EnrichedAnimeEntry,
        quality: AnimeDownloadQuality,
        preferredAudio: String,
        preResolvedStreams: List<AnimeStream>
    ) {
        try {
            val candidateStreams = if (preResolvedStreams.isNotEmpty()) {
                preResolvedStreams
            } else {
                hubRepository.resolveEpisodeStreams(
                    episode = episode,
                    activeRawPostTitle = record.rawTitle,
                    cleanTitle = record.animeTitle,
                    seasonNumber = record.seasonNumber,
                    isMovie = record.isMovie,
                    altTitles = entry.allSearchTitles,
                    anilistId = entry.meta?.anilistId ?: 0,
                    malId = entry.meta?.malId ?: 0
                ).streams
            }

            // Pick best direct HLS or VIDEO stream matching preferredAudio when possible
            val directStreams = candidateStreams.filter {
                (it.kind == AnimeStreamKind.HLS || it.kind == AnimeStreamKind.VIDEO) &&
                    it.url.startsWith("http", ignoreCase = true)
            }
            val baseChosen = pickBestDirectStream(directStreams, preferredAudio)
                ?: tryResolveFromEmbedFallback(candidateStreams, preferredAudio)

            if (baseChosen == null) {
                upsertRecord(
                    record.copy(
                        status = AnimeDownloadStatus.FAILED,
                        errorMessage = "Direct stream unavailable for offline download on this server."
                    )
                )
                return
            }

            // Pick exact quality + language variant when stream carries qualityVariants (MovieBox / 4KHDHub / Dramachi)
            val chosenStream = if (baseChosen.qualityVariants.isNotEmpty()) {
                val pref = preferredAudio.trim()
                val langFiltered = if (pref.isNotBlank() && !pref.equals("Multi", true) && !pref.equals("Auto", true)) {
                    baseChosen.qualityVariants.filter {
                        it.language.equals(pref, true) || it.language.contains(pref, true) || pref.contains(it.language, true)
                    }.ifEmpty { baseChosen.qualityVariants }
                } else baseChosen.qualityVariants

                fun variantHeight(label: String): Int {
                    val l = label.lowercase(Locale.US)
                    return when {
                        l.contains("2160") || l.contains("4k") -> 2160
                        l.contains("1080") -> 1080
                        l.contains("720") -> 720
                        l.contains("480") -> 480
                        l.contains("360") -> 360
                        else -> 720
                    }
                }
                val bestVariant = langFiltered
                    .filter { variantHeight(it.label) <= quality.maxHeight }
                    .maxByOrNull { variantHeight(it.label) }
                    ?: langFiltered.minByOrNull { variantHeight(it.label) }
                if (bestVariant != null) {
                    baseChosen.copy(
                        url = bestVariant.url,
                        headers = bestVariant.headers.ifEmpty { baseChosen.headers },
                        kind = if (bestVariant.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO
                    )
                } else baseChosen
            } else baseChosen

            val headers = buildStreamHeaders(chosenStream)
            AnimeIpv4DownloadDataSource.registerHeaders(chosenStream.url, headers)

            val lowerUrl = chosenStream.url.lowercase(Locale.US)
            val isDash = com.movime.hub.data.providers.JsCatalogBridge.isDashUrl(chosenStream.url)
            val isHls = !isDash && (
                chosenStream.kind == AnimeStreamKind.HLS ||
                    lowerUrl.contains(".m3u8") ||
                    lowerUrl.contains("m3u8") ||
                    lowerUrl.contains("master.txt") ||
                    lowerUrl.contains("/hls/") ||
                    lowerUrl.contains("/manifest")
                )
            val mimeType = when {
                isDash -> MimeTypes.APPLICATION_MPD
                isHls -> MimeTypes.APPLICATION_M3U8
                else -> MimeTypes.VIDEO_MP4
            }

            val updatedRecord = record.copy(
                streamUrl = chosenStream.url,
                streamMimeType = mimeType,
                streamHeaders = headers,
                isHls = isHls,
                status = AnimeDownloadStatus.QUEUED,
                errorMessage = ""
            )
            upsertRecord(updatedRecord)

            val downloadRequest = buildDownloadRequest(
                downloadId = updatedRecord.downloadId,
                streamUrl = chosenStream.url,
                isHls = isHls,
                mimeType = mimeType,
                quality = quality,
                preferredAudio = preferredAudio
            )

            withContext(Dispatchers.Main) {
                DownloadService.sendAddDownload(
                    appContext,
                    AnimeDownloadService::class.java,
                    downloadRequest,
                    /* foreground = */ true
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to resolve/start download ${record.downloadId}: ${t.message}", t)
            upsertRecord(
                record.copy(
                    status = AnimeDownloadStatus.FAILED,
                    errorMessage = t.message?.take(90) ?: "Failed to start download."
                )
            )
        }
    }

    private fun pickBestDirectStream(streams: List<AnimeStream>, preferredAudio: String): AnimeStream? {
        if (streams.isEmpty()) return null
        val fullStreams = streams.filterNot { it.url.contains("/preview/", ignoreCase = true) }.ifEmpty { streams }
        val pref = preferredAudio.trim()
        if (pref.isNotBlank() && !pref.equals("Multi", ignoreCase = true) && !pref.equals("Auto", ignoreCase = true)) {
            fullStreams.firstOrNull { st ->
                st.langs.any { it.equals(pref, ignoreCase = true) || it.contains(pref, ignoreCase = true) } ||
                    st.label.contains(pref, ignoreCase = true)
            }?.let { return it }
        }
        return fullStreams.firstOrNull { it.kind == AnimeStreamKind.HLS } ?: fullStreams.first()
    }

    private suspend fun tryResolveFromEmbedFallback(
        streams: List<AnimeStream>,
        preferredAudio: String
    ): AnimeStream? {
        val ordered = if (preferredAudio.isNotBlank()) {
            streams.sortedByDescending { st ->
                if (st.langs.any { it.contains(preferredAudio, ignoreCase = true) } ||
                    st.label.contains(preferredAudio, ignoreCase = true)
                ) 1 else 0
            }
        } else {
            streams
        }
        for (st in ordered.take(3)) {
            val candidates = buildList {
                if (st.embedPageUrl.isNotBlank()) add(st.embedPageUrl)
                if (st.url.isNotBlank() && st.url !in this) add(st.url)
                st.backupEmbedUrls.forEach { if (it.isNotBlank() && it !in this) add(it) }
            }
            for (targetEmbed in candidates.take(2)) {
                if (!targetEmbed.startsWith("http", ignoreCase = true)) continue
                val ravokSniffed = runCatching {
                    AnimeStreamResolver.resolveRavokStreamUrl(
                        rawUrl = targetEmbed,
                        pageReferer = st.refererUrl
                    )
                }.getOrNull()
                if (ravokSniffed != null && ravokSniffed.url.startsWith("http", ignoreCase = true)) {
                    return st.copy(
                        url = ravokSniffed.url,
                        kind = if (ravokSniffed.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                        refererUrl = ravokSniffed.referer.ifBlank { st.refererUrl },
                        headers = ravokSniffed.headers.ifEmpty { st.headers }
                    )
                }
                val resolved = runCatching {
                    AnimeStreamResolver.resolveServerToAnimeStream(
                        AnimeSaltServer(
                            name = st.label,
                            embedUrl = targetEmbed,
                            language = preferredAudio.ifBlank { st.langs.joinToString(", ") },
                            sourceName = st.sourceName
                        )
                    )
                }.getOrNull()
                if (resolved != null &&
                    (resolved.kind == AnimeStreamKind.HLS || resolved.kind == AnimeStreamKind.VIDEO) &&
                    resolved.url.startsWith("http", ignoreCase = true)
                ) {
                    return resolved
                }
            }
        }
        return null
    }

    private fun buildStreamHeaders(stream: AnimeStream): Map<String, String> {
        val explicitRef = stream.refererUrl.ifBlank { stream.embedPageUrl }
        val origin = runCatching {
            val u = Uri.parse(explicitRef)
            if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) "${u.scheme}://${u.host}" else ""
        }.getOrDefault("")
        return buildMap {
            putAll(stream.headers)
            put("User-Agent", stream.userAgent.ifBlank { AnimeStreamResolver.MOBILE_USER_AGENT })
            if (explicitRef.isNotBlank() && !containsKey("Referer")) {
                put("Referer", explicitRef)
            }
            if (origin.isNotBlank() && !containsKey("Origin")) {
                put("Origin", origin)
            }
        }
    }

    /**
     * Uses Media3 [DownloadHelper] for HLS playlists to filter stream keys to the user's chosen
     * video resolution (`360p`/`480p`/`720p`/`1080p`) and preferred audio track (`Hindi`/`English`/`Japanese`).
     * Falls back cleanly to a direct [DownloadRequest] if preparation times out.
     */
    private suspend fun buildDownloadRequest(
        downloadId: String,
        streamUrl: String,
        isHls: Boolean,
        mimeType: String,
        quality: AnimeDownloadQuality,
        preferredAudio: String
    ): DownloadRequest {
        val uri = Uri.parse(streamUrl)
        val fallbackRequest = DownloadRequest.Builder(downloadId, uri)
            .setMimeType(mimeType)
            .build()

        val isDash = mimeType == MimeTypes.APPLICATION_MPD
        if (!isHls && !isDash) return fallbackRequest

        val mediaItem = MediaItem.Builder()
            .setUri(uri)
            .setMimeType(if (isDash) MimeTypes.APPLICATION_MPD else MimeTypes.APPLICATION_M3U8)
            .build()

        return withTimeoutOrNull(24_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<DownloadRequest> { cont ->
                    val helper = try {
                        DownloadHelper.forMediaItem(
                            appContext,
                            mediaItem,
                            DefaultRenderersFactory(appContext),
                            upstreamDataSourceFactory
                        )
                    } catch (t: Throwable) {
                        Log.w(TAG, "DownloadHelper create failed: ${t.message}")
                        if (cont.isActive) cont.resume(fallbackRequest)
                        return@suspendCancellableCoroutine
                    }

                    cont.invokeOnCancellation {
                        runCatching { helper.release() }
                    }

                    helper.prepare(object : DownloadHelper.Callback {
                        override fun onPrepared(preparedHelper: DownloadHelper) {
                            try {
                                val maxWidthPx = when (quality) {
                                    AnimeDownloadQuality.P360 -> 640
                                    AnimeDownloadQuality.P480 -> 854
                                    AnimeDownloadQuality.P720 -> 1280
                                    AnimeDownloadQuality.P1080 -> 1920
                                }
                                val maxBitrateBps = when (quality) {
                                    AnimeDownloadQuality.P360 -> 950_000
                                    AnimeDownloadQuality.P480 -> 1_800_000
                                    AnimeDownloadQuality.P720 -> 3_800_000
                                    AnimeDownloadQuality.P1080 -> Int.MAX_VALUE
                                }
                                val paramsBuilder = DefaultTrackSelector.Parameters.Builder(appContext)
                                    .setMaxVideoSize(maxWidthPx, quality.maxHeight)
                                    .setMaxVideoBitrate(maxBitrateBps)
                                    .setForceLowestBitrate(quality == AnimeDownloadQuality.P360)

                                val isoCodes = mapAudioNameToIsoCodes(preferredAudio)
                                if (isoCodes.isNotEmpty()) {
                                    paramsBuilder.setPreferredAudioLanguages(*isoCodes.toTypedArray())
                                }

                                // Strictly pick AT MOST ONE video track matching the selected quality tier
                                // (prevents cinemascope or multi-track playlists from downloading 1GB instead of 400MB)
                                for (periodIdx in 0 until preparedHelper.periodCount) {
                                    val mappedTracks = preparedHelper.getTracks(periodIdx)
                                    val videoCandidates = mutableListOf<Triple<androidx.media3.common.TrackGroup, Int, Pair<Int, Int>>>()
                                    val audioCandidates = mutableListOf<Triple<androidx.media3.common.TrackGroup, Int, String>>()
                                    for (group in mappedTracks.groups) {
                                        if (group.type == androidx.media3.common.C.TRACK_TYPE_VIDEO) {
                                            for (ti in 0 until group.length) {
                                                val fmt = group.getTrackFormat(ti)
                                                val h = fmt.height.coerceAtLeast(0)
                                                val br = fmt.bitrate.coerceAtLeast(0)
                                                videoCandidates.add(Triple(group.mediaTrackGroup, ti, h to br))
                                            }
                                        } else if (group.type == androidx.media3.common.C.TRACK_TYPE_AUDIO) {
                                            for (ti in 0 until group.length) {
                                                val fmt = group.getTrackFormat(ti)
                                                val tag = "${fmt.language.orEmpty()} ${fmt.label.orEmpty()}".lowercase(Locale.US)
                                                audioCandidates.add(Triple(group.mediaTrackGroup, ti, tag))
                                            }
                                        }
                                    }

                                    val pBuilder = paramsBuilder.build().buildUpon().clearOverrides()
                                    val fittingVideo = videoCandidates
                                        .filter { it.third.first in 1..quality.maxHeight && (it.third.second <= 0 || it.third.second <= maxBitrateBps) }
                                        .maxWithOrNull(compareBy({ it.third.first }, { it.third.second }))
                                        ?: videoCandidates.minByOrNull { if (it.third.first > 0) it.third.first else Int.MAX_VALUE }
                                    if (fittingVideo != null) {
                                        pBuilder.addOverride(
                                            androidx.media3.common.TrackSelectionOverride(fittingVideo.first, fittingVideo.second)
                                        )
                                    }
                                    if (audioCandidates.isNotEmpty()) {
                                        val prefAudioLow = preferredAudio.lowercase(Locale.US).trim()
                                        val matchedAudio = audioCandidates.firstOrNull { cand ->
                                            isoCodes.any { code -> cand.third.contains(code) } ||
                                                (prefAudioLow.isNotBlank() && cand.third.contains(prefAudioLow))
                                        } ?: audioCandidates.first()
                                        pBuilder.addOverride(
                                            androidx.media3.common.TrackSelectionOverride(matchedAudio.first, matchedAudio.second)
                                        )
                                    }
                                    preparedHelper.clearTrackSelections(periodIdx)
                                    preparedHelper.addTrackSelection(periodIdx, pBuilder.build())
                                }

                                val builtReq = preparedHelper.getDownloadRequest(downloadId, null)
                                preparedHelper.release()
                                if (cont.isActive) cont.resume(builtReq)
                            } catch (t: Throwable) {
                                Log.w(TAG, "Track filtering fallback for $downloadId: ${t.message}")
                                runCatching { preparedHelper.release() }
                                if (cont.isActive) cont.resume(fallbackRequest)
                            }
                        }

                        override fun onPrepareError(preparedHelper: DownloadHelper, e: IOException) {
                            Log.w(TAG, "DownloadHelper prepare failed for $downloadId: ${e.message}")
                            runCatching { preparedHelper.release() }
                            if (cont.isActive) cont.resume(fallbackRequest)
                        }
                    })
                }
            }
        } ?: fallbackRequest
    }

    private fun mapAudioNameToIsoCodes(preferredAudio: String): List<String> {
        val low = preferredAudio.lowercase(Locale.US).trim()
        return when {
            low.contains("hindi") -> listOf("hi", "hin", "hindi")
            low.contains("bengali") || low.contains("bangla") -> listOf("bn", "ben", "bengali")
            low.contains("english") -> listOf("en", "eng", "english")
            low.contains("japanese") || low.contains("japan") -> listOf("ja", "jpn", "japanese")
            low.contains("tamil") -> listOf("ta", "tam", "tamil")
            low.contains("telugu") -> listOf("te", "tel", "telugu")
            low.contains("malayalam") -> listOf("ml", "mal", "malayalam")
            else -> emptyList()
        }
    }

    fun pauseDownload(downloadId: String) {
        scope.launch(Dispatchers.Main) {
            runCatching {
                DownloadService.sendSetStopReason(
                    appContext,
                    AnimeDownloadService::class.java,
                    downloadId,
                    STOP_REASON_USER_PAUSED,
                    /* foreground = */ false
                )
            }
        }
        _records.value.firstOrNull { it.downloadId == downloadId }?.let { rec ->
            upsertRecord(rec.copy(status = AnimeDownloadStatus.PAUSED, speedBytesPerSec = 0L))
        }
    }

    fun resumeDownload(downloadId: String) {
        val rec = _records.value.firstOrNull { it.downloadId == downloadId } ?: return
        if (rec.streamUrl.isNotBlank() && rec.streamHeaders.isNotEmpty()) {
            AnimeIpv4DownloadDataSource.registerHeaders(rec.streamUrl, rec.streamHeaders)
        }
        if (rec.status == AnimeDownloadStatus.FAILED && rec.streamUrl.isNotBlank()) {
            val req = DownloadRequest.Builder(downloadId, Uri.parse(rec.streamUrl))
                .setMimeType(rec.streamMimeType.ifBlank {
                    if (rec.isHls) MimeTypes.APPLICATION_M3U8 else MimeTypes.VIDEO_MP4
                })
                .build()
            upsertRecord(rec.copy(status = AnimeDownloadStatus.QUEUED, errorMessage = ""))
            scope.launch(Dispatchers.Main) {
                runCatching {
                    DownloadService.sendAddDownload(
                        appContext,
                        AnimeDownloadService::class.java,
                        req,
                        /* foreground = */ true
                    )
                }
            }
            return
        }
        upsertRecord(rec.copy(status = AnimeDownloadStatus.QUEUED, errorMessage = ""))
        scope.launch(Dispatchers.Main) {
            runCatching {
                DownloadService.sendSetStopReason(
                    appContext,
                    AnimeDownloadService::class.java,
                    downloadId,
                    Download.STOP_REASON_NONE,
                    /* foreground = */ true
                )
            }
        }
    }

    fun cancelOrDeleteDownload(downloadId: String) {
        lastBytesByDownloadId.remove(downloadId)
        removeRecordLocal(downloadId)
        scope.launch(Dispatchers.Main) {
            runCatching {
                DownloadService.sendRemoveDownload(
                    appContext,
                    AnimeDownloadService::class.java,
                    downloadId,
                    /* foreground = */ false
                )
            }
        }
    }

    fun deleteSeriesFolder(animeId: String) {
        val matchingIds = _records.value.filter { it.animeId == animeId }.map { it.downloadId }
        matchingIds.forEach { cancelOrDeleteDownload(it) }
    }

    private fun reconcileWithDownloadIndex() {
        runCatching {
            val cursor = downloadManager.downloadIndex.getDownloads()
            cursor.use { c ->
                while (c.moveToNext()) {
                    syncSingleDownloadState(c.download, null)
                }
            }
        }
    }

    private fun syncSingleDownloadState(download: Download, finalException: Exception?) {
        val id = download.request.id
        val existing = _records.value.firstOrNull { it.downloadId == id } ?: return
        val now = System.currentTimeMillis()
        val bytes = download.bytesDownloaded.coerceAtLeast(0L)
        val pct = download.percentDownloaded.let { if (it == C.PERCENTAGE_UNSET.toFloat() || it.isNaN()) 0f else it.coerceIn(0f, 100f) }

        val prev = lastBytesByDownloadId[id]
        val speed = if (download.state == Download.STATE_DOWNLOADING && prev != null && now > prev.second) {
            val deltaBytes = (bytes - prev.first).coerceAtLeast(0L)
            val deltaMs = (now - prev.second).coerceAtLeast(1L)
            (deltaBytes * 1000L) / deltaMs
        } else {
            0L
        }
        if (download.state == Download.STATE_DOWNLOADING) {
            lastBytesByDownloadId[id] = bytes to now
        } else {
            lastBytesByDownloadId.remove(id)
        }

        val mappedStatus = when (download.state) {
            Download.STATE_COMPLETED -> AnimeDownloadStatus.COMPLETED
            Download.STATE_DOWNLOADING -> AnimeDownloadStatus.DOWNLOADING
            Download.STATE_QUEUED, Download.STATE_RESTARTING -> AnimeDownloadStatus.QUEUED
            Download.STATE_STOPPED -> AnimeDownloadStatus.PAUSED
            Download.STATE_FAILED -> AnimeDownloadStatus.FAILED
            Download.STATE_REMOVING -> {
                removeRecordLocal(id)
                return
            }
            else -> existing.status
        }

        val updated = existing.copy(
            status = mappedStatus,
            percentDownloaded = if (mappedStatus == AnimeDownloadStatus.COMPLETED) 100f else pct,
            bytesDownloaded = bytes,
            contentLength = download.contentLength,
            speedBytesPerSec = speed,
            errorMessage = if (mappedStatus == AnimeDownloadStatus.FAILED) {
                finalException?.message?.take(90) ?: "Download interrupted. Tap Retry."
            } else {
                ""
            },
            completedAt = if (mappedStatus == AnimeDownloadStatus.COMPLETED && existing.completedAt == 0L) {
                now
            } else {
                existing.completedAt
            }
        )
        upsertRecord(updated)
    }

    private fun buildGroupedLibrary(list: List<AnimeDownloadRecord>): List<AnimeDownloadedGroupItem> {
        val completed = list.filter { it.status == AnimeDownloadStatus.COMPLETED }
        if (completed.isEmpty()) return emptyList()

        val result = mutableListOf<AnimeDownloadedGroupItem>()

        // Movies appear directly as single playable items
        completed.filter { it.isMovie }.forEach { movieRec ->
            result.add(AnimeDownloadedGroupItem.MovieEntry(movieRec))
        }

        // Series / Anime are grouped into one folder per show, with episodes strictly sorted
        // in ascending order by (seasonNumber, episodeNumber)
        completed.filter { !it.isMovie }
            .groupBy { it.animeId }
            .values
            .forEach { eps ->
                val sortedEps = eps.sortedWith(
                    compareBy<AnimeDownloadRecord>({ it.seasonNumber }, { it.episodeNumber })
                )
                val head = sortedEps.first()
                result.add(
                    AnimeDownloadedGroupItem.SeriesFolder(
                        animeId = head.animeId,
                        animeTitle = head.animeTitle,
                        posterUrl = sortedEps.firstNotNullOfOrNull { it.posterUrl.takeIf(String::isNotBlank) }.orEmpty(),
                        backdropUrl = sortedEps.firstNotNullOfOrNull { it.backdropUrl.takeIf(String::isNotBlank) }.orEmpty(),
                        seriesUrl = head.seriesUrl,
                        sourceName = head.sourceName,
                        episodes = sortedEps,
                        totalBytes = sortedEps.sumOf { it.bytesDownloaded.coerceAtLeast(0L) }
                    )
                )
            }

        return result.sortedByDescending { it.latestTimestamp }
    }

    @Synchronized
    private fun upsertRecord(record: AnimeDownloadRecord) {
        val current = _records.value.toMutableList()
        val idx = current.indexOfFirst { it.downloadId == record.downloadId }
        if (idx >= 0) {
            current[idx] = record
        } else {
            current.add(0, record)
        }
        _records.value = current
        saveRecordsToPrefs(current)
    }

    @Synchronized
    private fun removeRecordLocal(downloadId: String) {
        val updated = _records.value.filterNot { it.downloadId == downloadId }
        if (updated.size != _records.value.size) {
            _records.value = updated
            saveRecordsToPrefs(updated)
        }
    }

    private fun saveRecordsToPrefs(list: List<AnimeDownloadRecord>) {
        runCatching {
            val arr = JSONArray()
            list.forEach { rec ->
                val headersObj = JSONObject()
                rec.streamHeaders.forEach { (k, v) -> headersObj.put(k, v) }
                arr.put(
                    JSONObject().apply {
                        put("downloadId", rec.downloadId)
                        put("animeId", rec.animeId)
                        put("animeTitle", rec.animeTitle)
                        put("rawTitle", rec.rawTitle)
                        put("posterUrl", rec.posterUrl)
                        put("backdropUrl", rec.backdropUrl)
                        put("seriesUrl", rec.seriesUrl)
                        put("sourceName", rec.sourceName)
                        put("isMovie", rec.isMovie)
                        put("seasonNumber", rec.seasonNumber)
                        put("episodeNumber", rec.episodeNumber)
                        put("episodeTitle", rec.episodeTitle)
                        put("qualityLabel", rec.qualityLabel)
                        put("audioLanguage", rec.audioLanguage)
                        put("streamUrl", rec.streamUrl)
                        put("streamMimeType", rec.streamMimeType)
                        put("streamHeaders", headersObj)
                        put("isHls", rec.isHls)
                        put("status", rec.status.name)
                        put("percentDownloaded", rec.percentDownloaded.toDouble())
                        put("bytesDownloaded", rec.bytesDownloaded)
                        put("contentLength", rec.contentLength)
                        put("errorMessage", rec.errorMessage)
                        put("addedAt", rec.addedAt)
                        put("completedAt", rec.completedAt)
                    }
                )
            }
            prefs.edit().putString(KEY_RECORDS_JSON, arr.toString()).apply()
        }
    }

    private fun loadRecordsFromPrefs(): List<AnimeDownloadRecord> {
        val raw = prefs.getString(KEY_RECORDS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val headersMap = buildMap {
                        val hObj = o.optJSONObject("streamHeaders")
                        if (hObj != null) {
                            val keys = hObj.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                val v = hObj.optString(k, "")
                                if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                            }
                        }
                    }
                    val statusEnum = runCatching {
                        AnimeDownloadStatus.valueOf(o.optString("status", AnimeDownloadStatus.QUEUED.name))
                    }.getOrDefault(AnimeDownloadStatus.QUEUED)
                    add(
                        AnimeDownloadRecord(
                            downloadId = o.optString("downloadId"),
                            animeId = o.optString("animeId"),
                            animeTitle = o.optString("animeTitle"),
                            rawTitle = o.optString("rawTitle", o.optString("animeTitle")),
                            posterUrl = o.optString("posterUrl"),
                            backdropUrl = o.optString("backdropUrl"),
                            seriesUrl = o.optString("seriesUrl"),
                            sourceName = o.optString("sourceName"),
                            isMovie = o.optBoolean("isMovie", false),
                            seasonNumber = o.optInt("seasonNumber", 1),
                            episodeNumber = o.optInt("episodeNumber", 1),
                            episodeTitle = o.optString("episodeTitle"),
                            qualityLabel = o.optString("qualityLabel", "720p"),
                            audioLanguage = o.optString("audioLanguage", "Multi"),
                            streamUrl = o.optString("streamUrl"),
                            streamMimeType = o.optString("streamMimeType"),
                            streamHeaders = headersMap,
                            isHls = o.optBoolean("isHls", true),
                            status = if (statusEnum == AnimeDownloadStatus.RESOLVING) AnimeDownloadStatus.FAILED else statusEnum,
                            percentDownloaded = o.optDouble("percentDownloaded", 0.0).toFloat(),
                            bytesDownloaded = o.optLong("bytesDownloaded", 0L),
                            contentLength = o.optLong("contentLength", -1L),
                            errorMessage = o.optString("errorMessage"),
                            addedAt = o.optLong("addedAt", System.currentTimeMillis()),
                            completedAt = o.optLong("completedAt", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
} 
