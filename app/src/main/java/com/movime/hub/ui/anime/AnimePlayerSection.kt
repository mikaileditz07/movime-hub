package com.movime.hub.ui.anime

import com.movime.hub.data.anime.AnimeStreamResolver
import com.movime.hub.data.anime.HDHub4uScraper
import com.movime.hub.data.settings.AppSettingsRepository
import com.movime.hub.model.ScreenFitOption
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subtitles
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.CaptionStyleCompat
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntOffset
import com.movime.hub.model.AnimeSeason
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.emeraldGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.movime.hub.data.anime.SniffedVideoStream
import com.movime.hub.model.AnimeDetailUiState
import com.movime.hub.model.AnimeEpisodeServer
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.isSafeHttpUrl
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlin.math.roundToInt

private const val PLAYER_UA =
    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

private val BLOCKED_AD_DOMAINS = listOf(
    "doubleclick.net", "googlesyndication.com", "googleadservices.com",
    "adnxs.com", "popads.net", "popcash.net", "propellerads.com",
    "exoclick.com", "juicyads.com", "trafficjunky.net", "adsterra.com",
    "onclickads.net", "hilltopads.net", "clickadu.com", "bidvertiser.com",
    "revcontent.com", "mgid.com", "taboola.com", "outbrain.com",
    "1xbet", "bet365", "parimatch", "melbet", "mostbet", "4rabet",
    "acscdn.com", "usrpubtrk.com", "tsyndicate.com", "syndication.exdynsrv.com"
)

private fun isBlockedAdOrTrackerUrl(url: String): Boolean {
    val l = url.lowercase(Locale.US)
    if (l.startsWith("intent:") || l.startsWith("market:") || l.startsWith("mailto:") || l.startsWith("tel:")) {
        return true
    }
    return BLOCKED_AD_DOMAINS.any { l.contains(it) }
}

private data class PlayerTrackOption(
    val label: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val isSelected: Boolean,
    val height: Int = 0,
    val rawLabel: String = "",
    val langCode: String = ""
)

private enum class GestureIndicatorType {
    NONE,
    VOLUME,
    BRIGHTNESS
}

/**
 * Custom IPv4-only OkHttp Media3 DataSource that shares [AnimeStreamResolver.ipv4StreamHttpClient]
 * (ensuring IP-bound CDN stream tokens match the IPv4 address used during stream resolution)
 * and automatically retries HTTP 403/401 responses across alternative Referer/Origin header profiles.
 */
@OptIn(UnstableApi::class)
private class Ipv4OkHttpDataSource(
    private val client: OkHttpClient,
    private val userAgent: String,
    private val defaultHeaders: Map<String, String>
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(
        private val client: OkHttpClient,
        private val userAgent: String,
        private val defaultHeaders: Map<String, String>
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            return Ipv4OkHttpDataSource(client, userAgent, defaultHeaders)
        }
    }

    private var dataSpec: DataSpec? = null
    private var response: Response? = null
    private var inputStream: InputStream? = null
    private var currentUri: Uri? = null
    private var responseHeadersMap: Map<String, List<String>> = emptyMap()
    private var opened = false
    private var bytesToRead = 0L
    private var bytesRead = 0L

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        this.bytesRead = 0L
        this.bytesToRead = 0L
        transferInitializing(dataSpec)

        val targetUrl = dataSpec.uri.toString()
        val selfOrigin = runCatching {
            val u = Uri.parse(targetUrl)
            if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) "${u.scheme}://${u.host}" else ""
        }.getOrDefault("")
        val selfReferer = if (selfOrigin.isNotBlank()) "$selfOrigin/" else ""

        val rangeValue = if (dataSpec.position > 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
            val end = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                (dataSpec.position + dataSpec.length - 1).toString()
            } else ""
            "bytes=${dataSpec.position}-$end"
        } else null

        val baseMerged = LinkedHashMap<String, String>().apply {
            put("User-Agent", userAgent)
            put("Accept", "*/*")
            put("Accept-Language", "en-US,en;q=0.9")
            putAll(defaultHeaders)
            putAll(dataSpec.httpRequestHeaders)
            if (containsKey("Origin") && !containsKey("Sec-Fetch-Mode")) {
                val originHost = runCatching { Uri.parse(get("Origin").orEmpty()).host.orEmpty() }.getOrDefault("")
                val targetHost = runCatching { Uri.parse(targetUrl).host.orEmpty() }.getOrDefault("")
                val sameOrigin = originHost.isNotBlank() && originHost.equals(targetHost, ignoreCase = true)
                put("Sec-Fetch-Dest", "empty")
                put("Sec-Fetch-Mode", "cors")
                put("Sec-Fetch-Site", if (sameOrigin) "same-origin" else "cross-site")
            }
        }

        // Build fallback header profiles in case a segment/sub-playlist CDN rejects Origin, Cookie, or foreign Referer with 403
        val profiles = buildList {
            // Profile 1: Exact configured headers (with CORS Sec-Fetch-* if Origin is set)
            add(LinkedHashMap(baseMerged))
            // Profile 2: Same Referer + Origin + Sec-Fetch-* but without Cookie header
            if (baseMerged.containsKey("Cookie")) {
                add(LinkedHashMap(baseMerged).apply { remove("Cookie") })
            }
            // Profile 3: Same Referer/Cookie but without Origin / Sec-Fetch-* headers
            if (baseMerged.containsKey("Origin")) {
                add(
                    LinkedHashMap(baseMerged).apply {
                        remove("Origin")
                        remove("Sec-Fetch-Dest")
                        remove("Sec-Fetch-Mode")
                        remove("Sec-Fetch-Site")
                    }
                )
            }
            // Profile 4: Target's own origin as Referer + Origin
            if (selfReferer.isNotBlank() && baseMerged["Referer"] != selfReferer) {
                add(
                    LinkedHashMap(baseMerged).apply {
                        put("Referer", selfReferer)
                        put("Origin", selfOrigin)
                        put("Sec-Fetch-Dest", "empty")
                        put("Sec-Fetch-Mode", "cors")
                        put("Sec-Fetch-Site", "same-origin")
                    }
                )
                // Profile 5: Target's own origin as Referer without Origin
                add(
                    LinkedHashMap(baseMerged).apply {
                        put("Referer", selfReferer)
                        remove("Origin")
                        remove("Sec-Fetch-Dest")
                        remove("Sec-Fetch-Mode")
                        remove("Sec-Fetch-Site")
                    }
                )
            }
            // Profile 6: Minimal headers (User-Agent + Accept only)
            if (baseMerged.containsKey("Referer") || baseMerged.containsKey("Origin")) {
                add(
                    LinkedHashMap(baseMerged).apply {
                        remove("Referer")
                        remove("Origin")
                        remove("Cookie")
                        remove("Sec-Fetch-Dest")
                        remove("Sec-Fetch-Mode")
                        remove("Sec-Fetch-Site")
                    }
                )
            }
        }

        var lastResponse: Response? = null
        var lastException: IOException? = null

        for ((idx, profileHeaders) in profiles.withIndex()) {
            try {
                val reqBuilder = Request.Builder()
                    .url(targetUrl)
                    .get()
                for ((k, v) in profileHeaders) {
                    if (v.isNotBlank()) {
                        reqBuilder.header(k, v)
                    }
                }
                if (rangeValue != null) {
                    reqBuilder.header("Range", rangeValue)
                }

                val resp = client.newCall(reqBuilder.build()).execute()
                if ((resp.code == 403 || resp.code == 401 || resp.code == 428 || resp.code == 429) && idx < profiles.lastIndex) {
                    resp.close()
                    continue
                }
                lastResponse = resp
                break
            } catch (e: IOException) {
                lastException = e
                if (idx == profiles.lastIndex) {
                    throw HttpDataSource.HttpDataSourceException.createForIOException(
                        e,
                        dataSpec,
                        HttpDataSource.HttpDataSourceException.TYPE_OPEN
                    )
                }
            }
        }

        val resp = lastResponse ?: throw HttpDataSource.HttpDataSourceException.createForIOException(
            lastException ?: IOException("Unable to open stream"),
            dataSpec,
            HttpDataSource.HttpDataSourceException.TYPE_OPEN
        )

        val responseCode = resp.code
        responseHeadersMap = resp.headers.toMultimap()
        currentUri = Uri.parse(resp.request.url.toString())

        if (!resp.isSuccessful) {
            val msg = resp.message
            resp.close()
            throw HttpDataSource.InvalidResponseCodeException(
                responseCode,
                msg,
                null,
                responseHeadersMap,
                dataSpec,
                ByteArray(0)
            )
        }

        this.response = resp
        val body = resp.body
        val stream = body?.byteStream() ?: run {
            resp.close()
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                IOException("Empty response body"),
                dataSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )
        }
        this.inputStream = stream

        val bytesToSkip = if (responseCode == 200 && dataSpec.position > 0L) dataSpec.position else 0L
        if (bytesToSkip > 0L) {
            try {
                var skippedTotal = 0L
                while (skippedTotal < bytesToSkip) {
                    val skipped = stream.skip(bytesToSkip - skippedTotal)
                    if (skipped > 0L) {
                        skippedTotal += skipped
                    } else {
                        val b = stream.read()
                        if (b == -1) break
                        skippedTotal += 1L
                    }
                }
            } catch (e: IOException) {
                closeConnectionQuietly()
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    e,
                    dataSpec,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }
        }

        bytesToRead = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else {
            val contentLength = body.contentLength()
            if (contentLength != -1L) (contentLength - bytesToSkip).coerceAtLeast(0L) else C.LENGTH_UNSET.toLong()
        }

        opened = true
        transferStarted(dataSpec)
        return bytesToRead
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesToRead != C.LENGTH_UNSET.toLong()) {
            val bytesRemaining = bytesToRead - bytesRead
            if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        }
        val maxRead = if (bytesToRead == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesToRead - bytesRead).toInt()
        }
        val stream = inputStream ?: return C.RESULT_END_OF_INPUT
        val readCount = try {
            stream.read(buffer, offset, maxRead)
        } catch (e: IOException) {
            val spec = dataSpec ?: DataSpec(Uri.EMPTY)
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                e,
                spec,
                HttpDataSource.HttpDataSourceException.TYPE_READ
            )
        }
        if (readCount == -1) {
            return C.RESULT_END_OF_INPUT
        }
        bytesRead += readCount
        bytesTransferred(readCount)
        return readCount
    }

    override fun getUri(): Uri? = currentUri

    override fun getResponseHeaders(): Map<String, List<String>> = responseHeadersMap

    override fun close() {
        closeConnectionQuietly()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeConnectionQuietly() {
        runCatching { inputStream?.close() }
        inputStream = null
        runCatching { response?.close() }
        response = null
    }
}

/**
 * Edge-to-edge native Pro Video Player stage + LumiSniffer WebView fallback.
 * Strictly zero rounded corner gap (RoundedCornerShape(0.dp)), no outer border,
 * and zero vertical swipe volume/brightness gestures.
 */
@Composable
fun AnimePlayerStage(
    detailState: AnimeDetailUiState,
    isFullscreen: Boolean,
    isPipMode: Boolean = false,
    onToggleFullscreen: () -> Unit,
    onMinimizeToPip: () -> Unit = onToggleFullscreen,
    onExpandFromPip: () -> Unit = onToggleFullscreen,
    onClosePip: () -> Unit = onToggleFullscreen,
    onEpisodeEnded: () -> Unit,
    onPositionChanged: (Long) -> Unit = {},
    onProgressUpdated: (Long, Long) -> Unit = { _, _ -> },
    onSelectStream: (Int) -> Unit = {},
    onSelectAudioTrack: (String) -> Unit = {},
    onEmbeddedAudioTracksChanged: (List<String>, String) -> Unit = { _, _ -> },
    onRescueWithHiAnime: () -> Unit = {},
    onSelectSeason: (Int) -> Unit = {},
    onSelectEpisode: (Int, Int) -> Unit = { _, _ -> },
    onRetryStream: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val activeStream = detailState.activeStream
    var sniffedStream by remember(activeStream?.url, activeStream?.offlineDownloadId) { mutableStateOf<SniffedVideoStream?>(null) }
    var forceWebPlayer by remember(activeStream?.url, activeStream?.offlineDownloadId) { mutableStateOf(false) }
    var disableWebSniffer by remember(activeStream?.url, activeStream?.offlineDownloadId) { mutableStateOf(false) }
    var backupUrlIndex by remember(activeStream?.url, activeStream?.offlineDownloadId) { mutableIntStateOf(-1) }
    var showEmptyServerDrawer by remember { mutableStateOf(false) }

    val activeEpNum = detailState.playingEpisodes
        .getOrNull(detailState.playingEpIndex)
        ?.epNum
        ?: (detailState.playingEpIndex + 1).coerceAtLeast(1)
    val movieYear = detailState.entry?.meta?.year.orEmpty()
    val (headerTitle, headerSubtitle) = remember(
        detailState.cleanTitle,
        detailState.nowPlayingLabel,
        detailState.playingSeasonNum,
        activeEpNum,
        detailState.isMovie,
        movieYear
    ) {
        formatCleanEpisodeHeader(
            showTitle = detailState.cleanTitle,
            rawEpLabel = detailState.nowPlayingLabel,
            seasonNum = detailState.playingSeasonNum,
            epNum = activeEpNum,
            isMovie = detailState.isMovie,
            movieYear = movieYear
        )
    }

    val effectiveDirectStream: SniffedVideoStream? = remember(activeStream, sniffedStream, forceWebPlayer) {
        if (forceWebPlayer) {
            null
        } else if (sniffedStream != null) {
            sniffedStream
        } else if (activeStream != null && activeStream.offlineDownloadId.isNotBlank()) {
            SniffedVideoStream(
                url = activeStream.url.ifBlank { "offline://${activeStream.offlineDownloadId}" },
                headers = activeStream.headers,
                referer = activeStream.refererUrl,
                isHls = activeStream.kind == AnimeStreamKind.HLS,
                embeddedAudioLanguages = activeStream.langs,
                offlineDownloadId = activeStream.offlineDownloadId
            )
        } else if (activeStream != null &&
            (activeStream.kind == AnimeStreamKind.HLS || activeStream.kind == AnimeStreamKind.VIDEO) &&
            isSafeHttpUrl(activeStream.url) &&
            !AnimeStreamResolver.isBlockedLandingPageUrl(activeStream.url)
        ) {
            val explicitRef = activeStream.refererUrl.trim()
            val headers = if (activeStream.headers.isNotEmpty()) {
                buildMap {
                    put("User-Agent", activeStream.userAgent.ifBlank { PLAYER_UA })
                    putAll(activeStream.headers)
                }
            } else {
                buildMap {
                    put("User-Agent", activeStream.userAgent.ifBlank { PLAYER_UA })
                    if (explicitRef.isNotBlank()) {
                        put("Referer", explicitRef)
                        runCatching {
                            val u = Uri.parse(explicitRef)
                            if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) {
                                put("Origin", "${u.scheme}://${u.host}")
                            }
                        }
                    }
                }
            }
            SniffedVideoStream(
                url = activeStream.url,
                headers = headers,
                referer = explicitRef,
                isHls = activeStream.kind == AnimeStreamKind.HLS,
                embeddedAudioLanguages = activeStream.langs,
                qualityVariants = activeStream.qualityVariants,
                audioTrackUrl = activeStream.audioTrackUrl,
                audioTrackMap = activeStream.audioTrackMap
            )
        } else {
            null
        }
    }

    val stageModifier = when {
        isPipMode -> modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
        isFullscreen -> modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(0.dp))
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
        else -> modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(0.dp))
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    }

    Box(
        modifier = stageModifier.testTag("anime_player_stage"),
        contentAlignment = Alignment.Center
    ) {
        if (detailState.backdropUrl.isNotBlank() && activeStream == null && !isPipMode) {
            AsyncImage(
                model = detailState.backdropUrl,
                contentDescription = detailState.cleanTitle,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                alpha = 0.28f
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0x800B0B10),
                                Color(0xD90B0B10),
                                Color(0xFA0B0B10)
                            )
                        )
                    )
            )
        }

        when {
            detailState.isLoadingSeasons || detailState.isResolvingStream -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(if (isPipMode) 8.dp else 20.dp)
                ) {
                    CircularProgressIndicator(
                        color = AnimeEmerald,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(if (isPipMode) 22.dp else 38.dp)
                    )
                    if (!isPipMode) {
                        Text(
                            text = detailState.playerStatusMessage.ifBlank { "Loading stream…" },
                            color = AnimeTextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            effectiveDirectStream != null -> {
                key(effectiveDirectStream.offlineDownloadId.ifBlank { effectiveDirectStream.url }) {
                    LumiNativeProVideoPlayer(
                        stream = effectiveDirectStream,
                        headerTitle = headerTitle,
                        headerSubtitle = headerSubtitle,
                        mediaTitle = detailState.cleanTitle.ifBlank { detailState.rawPostTitle },
                        imdbId = detailState.entry?.meta?.imdbId.orEmpty(),
                        playingEpNum = activeEpNum,
                        isMovie = detailState.isMovie,
                        isFullscreen = isFullscreen,
                        isPipMode = isPipMode,
                        resumePositionMs = detailState.savedPlaybackPositionMs,
                        resumeToken = detailState.resumePositionToken,
                        preferredAudioLanguage = detailState.userPreferredAudioLanguage.ifBlank { detailState.selectedAudioTrack },
                        availableAudioLanguages = detailState.audioTracks,
                        allStreams = detailState.streams,
                        activeStreamIndex = detailState.activeStreamIndex,
                        seasonsMap = detailState.seasonsMap,
                        browsingSeasonNum = detailState.browsingSeasonNum,
                        playingSeasonNum = detailState.playingSeasonNum,
                        playingEpIndex = detailState.playingEpIndex,
                        isLoadingSeason = detailState.isLoadingBrowsingSeason,
                        onToggleFullscreen = onToggleFullscreen,
                        onMinimizeToPip = onMinimizeToPip,
                        onExpandFromPip = onExpandFromPip,
                        onClosePip = onClosePip,
                        onEpisodeEnded = onEpisodeEnded,
                        onPositionChanged = onPositionChanged,
                        onProgressUpdated = onProgressUpdated,
                        onSelectStream = onSelectStream,
                        onSelectSeason = onSelectSeason,
                        onSelectEpisode = onSelectEpisode,
                        onSelectAudioLanguage = onSelectAudioTrack,
                        onEmbeddedAudioTracksChanged = onEmbeddedAudioTracksChanged,
                        onStreamErrorOrTimeout = {
                            val nextBackupIdx = backupUrlIndex + 1
                            val nextIdx = detailState.activeStreamIndex + 1
                            if (sniffedStream != null) {
                                sniffedStream = null
                                forceWebPlayer = true
                                disableWebSniffer = true
                            } else if (activeStream != null && nextBackupIdx in activeStream.backupEmbedUrls.indices) {
                                backupUrlIndex = nextBackupIdx
                                forceWebPlayer = true
                                disableWebSniffer = false
                            } else if (nextIdx in detailState.streams.indices) {
                                onSelectStream(nextIdx)
                            } else if (activeStream != null &&
                                activeStream.embedPageUrl.isNotBlank() &&
                                !AnimeStreamResolver.isBlockedLandingPageUrl(activeStream.embedPageUrl) &&
                                !AnimeStreamResolver.isDirectVideoStreamUrl(activeStream.embedPageUrl)
                            ) {
                                forceWebPlayer = true
                                disableWebSniffer = false
                            } else if (!detailState.hasTriedHiAnimeRescue) {
                                onRescueWithHiAnime()
                            }
                        }
                    )
                }
            }

            activeStream != null -> {
                val activeBackupUrl = activeStream.backupEmbedUrls.getOrNull(backupUrlIndex)
                val webTargetUrl = activeBackupUrl?.takeIf { it.isNotBlank() }
                    ?: activeStream.embedPageUrl.ifBlank { activeStream.url }
                val isAllowedEmbed = isSafeHttpUrl(webTargetUrl) && (
                    activeStream.sourceName.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true) ||
                        !AnimeStreamResolver.isBlockedLandingPageUrl(webTargetUrl)
                    )
                if (isAllowedEmbed) {
                    key(webTargetUrl, forceWebPlayer, disableWebSniffer, backupUrlIndex) {
                        LumiSnifferWebPlayer(
                            embedUrl = webTargetUrl,
                            refererUrl = activeStream.refererUrl,
                            streamHeaders = activeStream.headers,
                            title = headerTitle,
                            headerSubtitle = headerSubtitle,
                            isMovie = detailState.isMovie,
                            isPipMode = isPipMode,
                            allStreams = detailState.streams,
                            activeStreamIndex = detailState.activeStreamIndex,
                            seasonsMap = detailState.seasonsMap,
                            browsingSeasonNum = detailState.browsingSeasonNum,
                            playingSeasonNum = detailState.playingSeasonNum,
                            playingEpIndex = detailState.playingEpIndex,
                            isLoadingSeason = detailState.isLoadingBrowsingSeason,
                            resumePositionMs = detailState.savedPlaybackPositionMs,
                            preferredAudioLanguage = detailState.userPreferredAudioLanguage.ifBlank { detailState.selectedAudioTrack },
                            availableAudioLanguages = detailState.audioTracks,
                            enableSniffing = !disableWebSniffer,
                            isFullscreen = isFullscreen,
                            onToggleFullscreen = onToggleFullscreen,
                            onMinimizeToPip = onMinimizeToPip,
                            onExpandFromPip = onExpandFromPip,
                            onClosePip = onClosePip,
                            onSelectStream = onSelectStream,
                            onSelectSeason = onSelectSeason,
                            onSelectEpisode = onSelectEpisode,
                            onEpisodeEnded = onEpisodeEnded,
                            onPositionChanged = onPositionChanged,
                            onSelectAudioLanguage = onSelectAudioTrack,
                            onStreamSniffed = { found ->
                                forceWebPlayer = false
                                sniffedStream = found
                            },
                            onEmbedErrorOrTimeout = {
                                val nextBackupIdx = backupUrlIndex + 1
                                val nextIdx = detailState.activeStreamIndex + 1
                                if (nextBackupIdx in activeStream.backupEmbedUrls.indices) {
                                    backupUrlIndex = nextBackupIdx
                                    forceWebPlayer = true
                                    disableWebSniffer = false
                                    sniffedStream = null
                                } else if (nextIdx in detailState.streams.indices) {
                                    forceWebPlayer = false
                                    disableWebSniffer = false
                                    sniffedStream = null
                                    onSelectStream(nextIdx)
                                } else if (!detailState.hasTriedHiAnimeRescue) {
                                    onRescueWithHiAnime()
                                }
                            }
                        )
                    }
                } else {
                    LaunchedEffect(webTargetUrl, detailState.activeStreamIndex, detailState.streams.size, backupUrlIndex) {
                        val nextBackupIdx = backupUrlIndex + 1
                        val nextIdx = detailState.activeStreamIndex + 1
                        if (nextBackupIdx in activeStream.backupEmbedUrls.indices) {
                            backupUrlIndex = nextBackupIdx
                        } else if (nextIdx in detailState.streams.indices) {
                            onSelectStream(nextIdx)
                        } else if (!detailState.hasTriedHiAnimeRescue) {
                            onRescueWithHiAnime()
                        }
                    }
                    AnimePlayerPlaceholderMessage(
                        message = "Stream unavailable right now",
                        fallbackLinks = detailState.fallbackExternalLinks,
                        onRetry = onRetryStream,
                        onSwitchServer = { showEmptyServerDrawer = true },
                        onBack = if (isFullscreen) onMinimizeToPip else null
                    )
                }
            }

            else -> {
                AnimePlayerPlaceholderMessage(
                    message = detailState.playerStatusMessage.ifBlank { "Stream unavailable right now" },
                    fallbackLinks = detailState.fallbackExternalLinks,
                    onRetry = onRetryStream,
                    onSwitchServer = if (detailState.streams.isNotEmpty()) { { showEmptyServerDrawer = true } } else null,
                    onBack = if (isFullscreen) onMinimizeToPip else null
                )
            }
        }

        // Seamless episode switching overlay: keeps current video playing smoothly underneath
        AnimatedVisibility(
            visible = detailState.isSwitchingEpisode && !isPipMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 18.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.78f),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = AnimeEmerald,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = detailState.switchingEpisodeLabel.ifBlank { "LOADING EPISODE..." },
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp
                    )
                }
            }
        }

        if (showEmptyServerDrawer && !isPipMode) {
            PlayerServerDrawer(
                streams = detailState.streams,
                activeStreamIndex = detailState.activeStreamIndex,
                onSelectStream = { idx ->
                    showEmptyServerDrawer = false
                    onSelectStream(idx)
                },
                onDismiss = { showEmptyServerDrawer = false }
            )
        }
    }
}

@Composable
private fun AnimePlayerPlaceholderMessage(
    message: String,
    fallbackLinks: List<AnimeEpisodeServer>,
    onRetry: (() -> Unit)? = null,
    onSwitchServer: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    Box(modifier = Modifier.fillMaxSize()) {
        if (onBack != null) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 24.dp, vertical = 16.dp)
        ) {
            Text(
                text = message.ifBlank { "Stream unavailable right now" },
                color = AnimeTextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onRetry != null) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onRetry)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Retry",
                                tint = Color.Black,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Retry",
                                color = Color.Black,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                if (onSwitchServer != null) {
                    Surface(
                        color = Color.White.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(50),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onSwitchServer)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Public,
                                contentDescription = "Switch Server",
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Switch Server",
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            if (fallbackLinks.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    fallbackLinks.take(3).forEach { server ->
                        Surface(
                            color = AnimeAccentPurple.copy(alpha = 0.22f),
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .border(1.dp, AnimeAccentPurple.copy(alpha = 0.5f), RoundedCornerShape(50))
                                .clickable { openExternalUrlSafely(context, server.url) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.OpenInNew,
                                    contentDescription = "Open external stream",
                                    tint = AnimeTextPrimary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = server.label.ifBlank { "Open Stream" },
                                    color = AnimeTextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun LumiNativeProVideoPlayer(
    stream: SniffedVideoStream,
    headerTitle: String,
    headerSubtitle: String,
    mediaTitle: String = "",
    imdbId: String = "",
    playingEpNum: Int = 1,
    isMovie: Boolean = false,
    isFullscreen: Boolean,
    isPipMode: Boolean = false,
    resumePositionMs: Long,
    resumeToken: Long,
    preferredAudioLanguage: String,
    availableAudioLanguages: List<String> = emptyList(),
    allStreams: List<AnimeStream> = emptyList(),
    activeStreamIndex: Int = 0,
    seasonsMap: Map<Int, AnimeSeason> = emptyMap(),
    browsingSeasonNum: Int = 1,
    playingSeasonNum: Int = 1,
    playingEpIndex: Int = 0,
    isLoadingSeason: Boolean = false,
    onToggleFullscreen: () -> Unit,
    onMinimizeToPip: () -> Unit = onToggleFullscreen,
    onExpandFromPip: () -> Unit = onToggleFullscreen,
    onClosePip: () -> Unit = onToggleFullscreen,
    onEpisodeEnded: () -> Unit,
    onPositionChanged: (Long) -> Unit,
    onProgressUpdated: (Long, Long) -> Unit = { _, _ -> },
    onSelectStream: (Int) -> Unit = {},
    onSelectSeason: (Int) -> Unit = {},
    onSelectEpisode: (Int, Int) -> Unit = { _, _ -> },
    onSelectAudioLanguage: (String) -> Unit = {},
    onEmbeddedAudioTracksChanged: (List<String>, String) -> Unit = { _, _ -> },
    onStreamErrorOrTimeout: () -> Unit
) {
    val context = LocalContext.current
    val appSettings = remember(context) { AppSettingsRepository.getInstance(context).settings.value }
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnEnded by rememberUpdatedState(onEpisodeEnded)
    val latestOnPositionChanged by rememberUpdatedState(onPositionChanged)
    val latestOnProgressUpdated by rememberUpdatedState(onProgressUpdated)
    val latestOnSelectAudioLanguage by rememberUpdatedState(onSelectAudioLanguage)
    val latestOnEmbeddedAudioTracksChanged by rememberUpdatedState(onEmbeddedAudioTracksChanged)
    val latestOnStreamError by rememberUpdatedState(onStreamErrorOrTimeout)
    val latestPreferredAudioLanguage by rememberUpdatedState(preferredAudioLanguage)

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var hasRenderedFirstFrame by remember { mutableStateOf(false) }
    var currentPos by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var showControls by remember { mutableStateOf(true) }
    var isScreenLocked by remember { mutableStateOf(false) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var isHold2xActive by remember { mutableStateOf(false) }
    var resizeMode by remember {
        mutableIntStateOf(
            when (appSettings.defaultScreenFit) {
                ScreenFitOption.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                ScreenFitOption.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                ScreenFitOption.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        )
    }
    var seekAnimText by remember { mutableStateOf<String?>(null) }

    var showSpeedDialog by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showAudioSubDialog by remember { mutableStateOf(false) }
    var showServerDrawer by remember { mutableStateOf(false) }
    var showEpisodesDrawer by remember { mutableStateOf(false) }
    var showAudioOnlyDrawer by remember { mutableStateOf(false) }
    var showSubtitleStudioDrawer by remember { mutableStateOf(false) }
    var subtitleStyleConfig by remember { mutableStateOf(SubtitleStyleConfig()) }
    var isScrubbing by remember { mutableStateOf(false) }
    var isSubtitleDisabled by remember { mutableStateOf(false) }
    var isAutoQualitySelected by remember { mutableStateOf(true) }
    var volumeBoostLevel by remember { mutableFloatStateOf(0.5f) } // 0f..2f (0%..200%)
    var useSoftwareDecoder by remember(stream.url, stream.offlineDownloadId) { mutableStateOf(false) }
    var decoderFallbackSeekMs by remember(stream.url, stream.offlineDownloadId) { mutableLongStateOf(-1L) }
    var hasAutoFallenBackToSw by remember(stream.url, stream.offlineDownloadId) { mutableStateOf(false) }
    var decoderNoticeText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(decoderNoticeText) {
        if (decoderNoticeText != null) {
            delay(2200L)
            decoderNoticeText = null
        }
    }

    // Fullscreen vertical swipe gesture state (Right = Volume, Left = Brightness)
    var activeGestureType by remember { mutableStateOf(GestureIndicatorType.NONE) }
    var gestureLevel by remember { mutableFloatStateOf(0.5f) }
    var gestureReleaseToken by remember { mutableLongStateOf(0L) }

    var videoQualities by remember { mutableStateOf<List<PlayerTrackOption>>(emptyList()) }
    var audioTracks by remember { mutableStateOf<List<PlayerTrackOption>>(emptyList()) }
    var subtitleTracks by remember { mutableStateOf<List<PlayerTrackOption>>(emptyList()) }
    var currentTracksSnapshot by remember { mutableStateOf<Tracks?>(null) }
    var appliedResumeToken by remember { mutableLongStateOf(-1L) }

    // Automatically unlock screen and close drawers when leaving fullscreen or entering PiP
    LaunchedEffect(isFullscreen, isPipMode) {
        if (!isFullscreen || isPipMode) {
            isScreenLocked = false
            showSpeedDialog = false
            showAudioSubDialog = false
            showQualityDialog = false
            showServerDrawer = false
            showEpisodesDrawer = false
            showAudioOnlyDrawer = false
            showSubtitleStudioDrawer = false
        }
    }

    // Hide Volume/Brightness pill 900ms after swipe gesture finishes
    LaunchedEffect(gestureReleaseToken) {
        if (gestureReleaseToken > 0L) {
            delay(900L)
            activeGestureType = GestureIndicatorType.NONE
        }
    }

    var selectedVariant by remember(stream.url, stream.offlineDownloadId) {
        val pref = preferredAudioLanguage?.trim().orEmpty()
        val initial = if (pref.isNotBlank() && stream.qualityVariants.isNotEmpty()) {
            stream.qualityVariants.firstOrNull {
                it.language.equals(pref, ignoreCase = true) ||
                    it.language.contains(pref, ignoreCase = true) ||
                    pref.contains(it.language, ignoreCase = true)
            }
        } else null
        mutableStateOf<com.movime.hub.model.AnimeStreamQualityVariant?>(initial)
    }
    var pendingVariantSeekMs by remember(stream.url, stream.offlineDownloadId) {
        mutableLongStateOf(-1L)
    }

    val activePlayUrl = selectedVariant?.url ?: stream.url
    val activePlayHeaders = selectedVariant?.headers?.ifEmpty { stream.headers } ?: stream.headers
    val activePlayIsHls = selectedVariant?.isHls ?: stream.isHls

    val exoPlayer = remember(stream.offlineDownloadId, activePlayUrl, useSoftwareDecoder) {
        val downloadController = com.movime.hub.data.anime.AnimeDownloadController.getInstance(context)
        val offlineMediaItem = if (stream.offlineDownloadId.isNotBlank()) {
            downloadController.getCompletedMediaItem(stream.offlineDownloadId)
        } else {
            null
        }

        val dataSourceFactory: DataSource.Factory
        val mediaItem: MediaItem

        if (offlineMediaItem != null) {
            dataSourceFactory = downloadController.buildOfflineCacheDataSourceFactory()
            mediaItem = offlineMediaItem
        } else {
            val mergedHeaders = buildMap {
                putAll(activePlayHeaders)
                val cookieMgr = runCatching { CookieManager.getInstance() }.getOrNull()
                if (cookieMgr != null && !containsKey("Cookie")) {
                    val streamCookie = runCatching { cookieMgr.getCookie(activePlayUrl) }.getOrNull().orEmpty()
                    val sameHostAsRef = runCatching {
                        val sHost = Uri.parse(activePlayUrl).host.orEmpty()
                        val rHost = Uri.parse(stream.referer).host.orEmpty()
                        sHost.isNotBlank() && sHost.equals(rHost, ignoreCase = true)
                    }.getOrDefault(false)
                    val refCookie = if (sameHostAsRef && stream.referer.isNotBlank()) {
                        runCatching { cookieMgr.getCookie(stream.referer) }.getOrNull().orEmpty()
                    } else ""
                    val bestCookie = streamCookie.ifBlank { refCookie }
                    if (bestCookie.isNotBlank()) {
                        put("Cookie", bestCookie)
                    }
                }
            }
            val requestProps = mergedHeaders.filterKeys { !it.equals("User-Agent", ignoreCase = true) }

            dataSourceFactory = Ipv4OkHttpDataSource.Factory(
                client = AnimeStreamResolver.ipv4StreamHttpClient,
                userAgent = mergedHeaders["User-Agent"] ?: PLAYER_UA,
                defaultHeaders = requestProps
            )

            val lowerUrl = activePlayUrl.lowercase(Locale.US)
            val isDashUrl = com.movime.hub.data.providers.JsCatalogBridge.isDashUrl(activePlayUrl)
            val isHlsUrl = !isDashUrl && (
                activePlayIsHls ||
                    lowerUrl.contains(".m3u8") ||
                    lowerUrl.contains("m3u8") ||
                    lowerUrl.contains("master.txt") ||
                    lowerUrl.contains("/hls/") ||
                    lowerUrl.contains("/manifest")
                )

            val subtitleConfigs = stream.subtitles
                .filter { isSafeHttpUrl(it.url) }
                .map { sub ->
                    val subLower = sub.url.lowercase(Locale.US)
                    val mime = sub.mimeType.ifBlank {
                        when {
                            subLower.contains(".srt") -> androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
                            subLower.contains(".ass") || subLower.contains(".ssa") -> androidx.media3.common.MimeTypes.TEXT_SSA
                            else -> androidx.media3.common.MimeTypes.TEXT_VTT
                        }
                    }
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                        .setMimeType(mime)
                        .setLanguage(sub.language.ifBlank { "en" })
                        .setLabel(sub.label.ifBlank { "English" })
                        .build()
                }

            mediaItem = MediaItem.Builder()
                .setUri(Uri.parse(activePlayUrl))
                .apply {
                    when {
                        isDashUrl -> setMimeType(androidx.media3.common.MimeTypes.APPLICATION_MPD)
                        isHlsUrl -> setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
                    }
                    if (subtitleConfigs.isNotEmpty()) {
                        setSubtitleConfigurations(subtitleConfigs)
                    }
                }
                .build()
        }

        val animeAudioAttributes = androidx.media3.common.AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val smoothLoadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 50_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val msFactory = DefaultMediaSourceFactory(context).setDataSourceFactory(dataSourceFactory)
        val prefAudioStr = preferredAudioLanguage?.trim().orEmpty()
        val wantsMovieBoxSync = prefAudioStr.contains("MovieBox Sync", ignoreCase = true) ||
            (prefAudioStr.isNotBlank() && stream.audioTrackMap.keys.any { it.equals(prefAudioStr, ignoreCase = true) })
        val syncedExternalAudioUrl = if (wantsMovieBoxSync) {
            stream.audioTrackMap.entries
                .firstOrNull { (k, u) ->
                    u.isNotBlank() && u != activePlayUrl &&
                        (k.equals(prefAudioStr, ignoreCase = true) || k.contains("MovieBox Sync", ignoreCase = true))
                }?.value ?: stream.audioTrackUrl.takeIf { it.isNotBlank() && it != activePlayUrl }.orEmpty()
        } else {
            ""
        }

        val renderersFactory = DefaultRenderersFactory(context).apply {
            setEnableDecoderFallback(true)
            if (useSoftwareDecoder) {
                setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                setMediaCodecSelector(
                    MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                        MediaCodecSelector.DEFAULT
                            .getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
                            .sortedByDescending { info ->
                                val lower = info.name.lowercase(Locale.US)
                                info.softwareOnly ||
                                    lower.startsWith("c2.android.") ||
                                    lower.startsWith("omx.google.") ||
                                    lower.contains(".sw.") ||
                                    lower.contains("software")
                            }
                    }
                )
            } else {
                setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            }
        }

        val initialSeekMs = when {
            decoderFallbackSeekMs > 500L -> decoderFallbackSeekMs
            pendingVariantSeekMs > 500L -> pendingVariantSeekMs
            else -> resumePositionMs
        }

        ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(smoothLoadControl)
            .setMediaSourceFactory(msFactory)
            .setAudioAttributes(animeAudioAttributes, /* handleAudioFocus = */ true)
            .build().apply {
                if (syncedExternalAudioUrl.startsWith("http", ignoreCase = true) && offlineMediaItem == null) {
                    val merged = runCatching {
                        val videoSrc = msFactory.createMediaSource(mediaItem)
                        val extAudioItem = MediaItem.Builder()
                            .setUri(Uri.parse(syncedExternalAudioUrl))
                            .build()
                        val audioSrc = msFactory.createMediaSource(extAudioItem)
                        MergingMediaSource(videoSrc, audioSrc)
                    }.getOrNull()
                    if (merged != null) {
                        setMediaSource(merged)
                    } else {
                        setMediaItem(mediaItem)
                    }
                } else if (mediaItem.localConfiguration?.mimeType == androidx.media3.common.MimeTypes.APPLICATION_M3U8) {
                    setMediaSource(HlsMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem))
                } else {
                    setMediaItem(mediaItem)
                }
                if (initialSeekMs > 500L) {
                    seekTo(initialSeekMs)
                }
                playbackParameters = PlaybackParameters(playbackSpeed)
                prepare()
                playWhenReady = true
            }
    }

    // Attach Android LoudnessEnhancer for 100% -> 200% audio boost (0 mB .. 1800 mB)
    val loudnessEnhancer = remember(exoPlayer) {
        runCatching {
            val sid = exoPlayer.audioSessionId
            if (sid > 0 && sid != C.AUDIO_SESSION_ID_UNSET) {
                LoudnessEnhancer(sid).apply { enabled = false }
            } else null
        }.getOrNull()
    }
    DisposableEffect(loudnessEnhancer) {
        onDispose {
            runCatching { loudnessEnhancer?.release() }
        }
    }

    // Pause anime playback immediately when the app goes to background or is minimized
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
                isPlaying = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Apply seamless resume position whenever resumeToken updates (e.g. language/server switch)
    LaunchedEffect(exoPlayer, resumeToken) {
        if (resumeToken != appliedResumeToken && resumePositionMs > 500L) {
            appliedResumeToken = resumeToken
            if (kotlin.math.abs(exoPlayer.currentPosition - resumePositionMs) > 1200L) {
                exoPlayer.seekTo(resumePositionMs)
            }
        }
    }

    var exoErrorRetryCount by remember(stream.url) { mutableIntStateOf(0) }

    // Apply preferred audio track via TrackSelectionOverride across all audio track groups
    LaunchedEffect(currentTracksSnapshot, preferredAudioLanguage) {
        val tracks = currentTracksSnapshot ?: return@LaunchedEffect
        applyAudioTrackSelection(exoPlayer, tracks, preferredAudioLanguage)
    }

    // Startup watchdog: only switch server if the manifest itself failed to load after 20s
    // (Never switch away from Ravok once its HLS manifest and 7 audio tracks have already loaded!)
    LaunchedEffect(exoPlayer) {
        if (decoderFallbackSeekMs > 0L) {
            decoderFallbackSeekMs = -1L
        }
        delay(6_000L)
        val hasLoadedManifestOrTracks = currentTracksSnapshot != null ||
            audioTracks.isNotEmpty() ||
            videoQualities.isNotEmpty() ||
            exoPlayer.bufferedPosition > 0L
        if (!hasRenderedFirstFrame && !hasLoadedManifestOrTracks && isBuffering && exoPlayer.currentPosition < 500L) {
            latestOnStreamError()
        }
    }

    // Position ticker
    LaunchedEffect(exoPlayer) {
        while (true) {
            val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
            if (!isScrubbing) {
                currentPos = pos
            }
            duration = exoPlayer.duration.coerceAtLeast(0L)
            isPlaying = exoPlayer.isPlaying
            if (pos > 0L) {
                hasRenderedFirstFrame = true
                latestOnPositionChanged(pos)
                latestOnProgressUpdated(pos, duration)
            }
            delay(500L)
        }
    }

    // Auto-hide controls after 3.8s when playing and no overlay drawer is open
    LaunchedEffect(
        showControls,
        isPlaying,
        isScrubbing,
        showSpeedDialog,
        showQualityDialog,
        showAudioSubDialog,
        showServerDrawer,
        showEpisodesDrawer,
        showAudioOnlyDrawer,
        showSubtitleStudioDrawer
    ) {
        if (showControls &&
            isPlaying &&
            !isScrubbing &&
            !showSpeedDialog &&
            !showQualityDialog &&
            !showAudioSubDialog &&
            !showServerDrawer &&
            !showEpisodesDrawer &&
            !showAudioOnlyDrawer &&
            !showSubtitleStudioDrawer
        ) {
            delay(3800L)
            showControls = false
        }
    }

    LaunchedEffect(seekAnimText) {
        if (seekAnimText != null) {
            delay(650L)
            seekAnimText = null
        }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    hasRenderedFirstFrame = true
                } else if (playbackState == Player.STATE_ENDED) {
                    if (appSettings.autoPlayNextEpisode) {
                        latestOnEnded()
                    }
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) hasRenderedFirstFrame = true
            }

            override fun onPlayerError(error: PlaybackException) {
                val isDecoderOrParseFailure = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
                    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
                    PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> true
                    else -> {
                        val errText = buildString {
                            append(error.message.orEmpty()).append(' ')
                            append(error.cause?.javaClass?.simpleName.orEmpty()).append(' ')
                            append(error.cause?.message.orEmpty())
                        }.lowercase(Locale.US)
                        errText.contains("mediacodec") ||
                            errText.contains("decoder") ||
                            errText.contains("codec") ||
                            errText.contains("hevc") ||
                            errText.contains("10bit") ||
                            errText.contains("10-bit")
                    }
                }

                // Smart HW -> SW automatic fallback at exact playback position
                if (!useSoftwareDecoder && !hasAutoFallenBackToSw && isDecoderOrParseFailure) {
                    decoderFallbackSeekMs = exoPlayer.currentPosition.coerceAtLeast(currentPos).coerceAtLeast(0L)
                    exoErrorRetryCount = 0
                    hasAutoFallenBackToSw = true
                    useSoftwareDecoder = true
                    decoderNoticeText = "Switched to SW decoder"
                    android.widget.Toast.makeText(
                        context,
                        "Switched to SW decoder",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    return
                }

                // Auto-retry in place inside custom ExoPlayer before ever switching servers
                if (exoErrorRetryCount < 2 || hasRenderedFirstFrame) {
                    exoErrorRetryCount += 1
                    val savedPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    exoPlayer.prepare()
                    if (savedPos > 1000L) {
                        exoPlayer.seekTo(savedPos)
                    }
                    exoPlayer.playWhenReady = true
                } else {
                    latestOnStreamError()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                currentTracksSnapshot = tracks
                val vList = mutableListOf<PlayerTrackOption>()
                val aList = mutableListOf<PlayerTrackOption>()
                val sList = mutableListOf<PlayerTrackOption>()

                tracks.groups.forEachIndexed { gIndex, group ->
                    when (group.type) {
                        C.TRACK_TYPE_VIDEO -> {
                            for (i in 0 until group.length) {
                                val format = group.getTrackFormat(i)
                                if (format.height > 0 || format.width > 0) {
                                    val label = AnimeStreamResolver.normalizeResolutionLabel(format.width, format.height)
                                    val normRank = when (label) {
                                        "4K" -> 2160
                                        "1440P" -> 1440
                                        "1080P" -> 1080
                                        "720P" -> 720
                                        "480P" -> 480
                                        "360P" -> 360
                                        else -> format.height
                                    }
                                    vList.add(
                                        PlayerTrackOption(
                                            label = label,
                                            groupIndex = gIndex,
                                            trackIndex = i,
                                            isSelected = group.isTrackSelected(i),
                                            height = normRank
                                        )
                                    )
                                }
                            }
                        }

                        C.TRACK_TYPE_AUDIO -> {
                            for (i in 0 until group.length) {
                                val format = group.getTrackFormat(i)
                                val label = formatAudioTrackName(format, aList.size + 1)
                                aList.add(
                                    PlayerTrackOption(
                                        label = label,
                                        groupIndex = gIndex,
                                        trackIndex = i,
                                        isSelected = group.isTrackSelected(i),
                                        rawLabel = format.label.orEmpty(),
                                        langCode = format.language.orEmpty()
                                    )
                                )
                            }
                        }

                        C.TRACK_TYPE_TEXT -> {
                            for (i in 0 until group.length) {
                                val format = group.getTrackFormat(i)
                                val label = format.label
                                    ?: format.language?.let { Locale(it).displayLanguage }
                                    ?: "Subtitle ${sList.size + 1}"
                                sList.add(
                                    PlayerTrackOption(
                                        label = label,
                                        groupIndex = gIndex,
                                        trackIndex = i,
                                        isSelected = group.isTrackSelected(i)
                                    )
                                )
                            }
                        }
                    }
                }
                videoQualities = vList
                    .sortedWith(compareByDescending<PlayerTrackOption> { it.isSelected }.thenByDescending { it.height })
                    .distinctBy { it.label.trim().uppercase(Locale.US) }
                    .sortedByDescending { it.height }
                audioTracks = aList
                    .sortedByDescending { it.isSelected }
                    .distinctBy { it.label.trim().lowercase(Locale.US) }
                subtitleTracks = sList
                    .filterNot { sub ->
                        val lower = sub.label.lowercase(Locale.US)
                        lower.contains("visit -") ||
                            lower.contains("visit ") ||
                            lower.contains("raretoons") ||
                            lower.contains("rareanimes") ||
                            lower.contains("telegram") ||
                            lower.contains("t.me/") ||
                            lower.contains("for more anime") ||
                            lower.contains("join us") ||
                            lower.contains("subscribe") ||
                            lower.contains("watermark")
                    }
                    .sortedByDescending { it.isSelected }
                    .distinctBy { it.label.trim().lowercase(Locale.US) }
                isSubtitleDisabled = C.TRACK_TYPE_TEXT in exoPlayer.trackSelectionParameters.disabledTrackTypes
                if (aList.isNotEmpty()) {
                    val realLabels = aList.map { it.label }.distinct()
                    val desired = latestPreferredAudioLanguage.trim()
                    val matchedDesired = if (desired.isNotBlank()) {
                        aList.firstOrNull {
                            audioTrackMatchesTarget(
                                formattedLabel = it.label,
                                rawLabel = it.rawLabel,
                                langCode = it.langCode,
                                targetLanguage = desired
                            )
                        }
                    } else null

                    if (matchedDesired != null && !matchedDesired.isSelected) {
                        applyAudioTrackSelection(exoPlayer, tracks, desired)
                    }

                    val activeLabel = matchedDesired?.label
                        ?: aList.firstOrNull { it.isSelected }?.label
                        ?: realLabels.first()
                    latestOnEmbeddedAudioTracksChanged(realLabels, activeLabel)
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(preferredAudioLanguage, stream.url) {
        val pref = preferredAudioLanguage?.trim().orEmpty()
        if (pref.isNotBlank() && stream.qualityVariants.isNotEmpty()) {
            val matching = stream.qualityVariants.filter {
                it.language.equals(pref, ignoreCase = true) ||
                    it.language.contains(pref, ignoreCase = true) ||
                    pref.contains(it.language, ignoreCase = true)
            }
            if (matching.isNotEmpty()) {
                val curLabel = selectedVariant?.label
                val target = matching.firstOrNull { curLabel != null && it.label.equals(curLabel, ignoreCase = true) }
                    ?: matching.first()
                if (target.url != activePlayUrl) {
                    val pos = exoPlayer.currentPosition
                    if (pos > 1000L) pendingVariantSeekMs = pos
                    selectedVariant = target
                }
            }
        }
    }

    LaunchedEffect(exoPlayer) {
        if (pendingVariantSeekMs > 0L) {
            exoPlayer.seekTo(pendingVariantSeekMs)
            pendingVariantSeekMs = -1L
        }
    }

    val activeQualityButtonText = remember(videoQualities, isAutoQualitySelected, selectedVariant, stream.qualityVariants) {
        val realTrackLabel = videoQualities.firstOrNull { it.isSelected }?.label
            ?: videoQualities.firstOrNull()?.label
        val variantLabel = selectedVariant?.label
            ?: stream.qualityVariants.firstOrNull { it.url == activePlayUrl }?.label
            ?: stream.qualityVariants.firstOrNull()?.label
        when {
            !realTrackLabel.isNullOrBlank() && (isAutoQualitySelected || variantLabel.equals("AUTO", ignoreCase = true)) ->
                realTrackLabel
            !variantLabel.isNullOrBlank() && !variantLabel.equals("AUTO", ignoreCase = true) ->
                variantLabel
            !realTrackLabel.isNullOrBlank() -> realTrackLabel
            else -> "Auto"
        }
    }

    val fitLabel = remember(resizeMode) {
        when (resizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Zoom"
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Stretch"
            else -> "Fit"
        }
    }

    val cycleResizeMode: () -> Unit = {
        resizeMode = when (resizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    }

    val rewind10s: () -> Unit = {
        val target = (exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)
        exoPlayer.seekTo(target)
        currentPos = target
        seekAnimText = "-10s"
    }

    val forward10s: () -> Unit = {
        val maxDur = exoPlayer.duration.coerceAtLeast(0L)
        val target = if (maxDur > 0L) {
            (exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur)
        } else {
            exoPlayer.currentPosition + 10_000L
        }
        exoPlayer.seekTo(target)
        currentPos = target
        seekAnimText = "+10s"
    }

    val togglePlayPause: () -> Unit = {
        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
        isPlaying = exoPlayer.isPlaying
    }

    val applySpeed: (Float) -> Unit = { newSpeed ->
        val stepped = ((newSpeed * 20f).roundToInt() / 20f).coerceIn(0.25f, 2.0f)
        playbackSpeed = stepped
        exoPlayer.playbackParameters = PlaybackParameters(stepped)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(
                isPipMode,
                isScreenLocked,
                showSpeedDialog,
                showQualityDialog,
                showAudioSubDialog,
                showServerDrawer,
                showEpisodesDrawer,
                showAudioOnlyDrawer,
                showSubtitleStudioDrawer
            ) {
                val blocked = isPipMode || isScreenLocked || showSpeedDialog || showQualityDialog ||
                    showAudioSubDialog || showServerDrawer || showEpisodesDrawer ||
                    showAudioOnlyDrawer || showSubtitleStudioDrawer
                if (blocked) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.position.x < size.width * 0.5f) {
                        return@awaitEachGesture
                    }
                    val cancelledBeforeLongPress = withTimeoutOrNull(450L) {
                        while (true) {
                            val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            val allUp = ev.changes.none { it.pressed }
                            val moved = ev.changes.any { change ->
                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                (dx * dx + dy * dy) > (viewConfiguration.touchSlop * viewConfiguration.touchSlop)
                            }
                            if (allUp || moved) return@withTimeoutOrNull true
                        }
                        @Suppress("UNREACHABLE_CODE")
                        true
                    } ?: false

                    if (!cancelledBeforeLongPress) {
                        isHold2xActive = true
                        exoPlayer.playbackParameters = PlaybackParameters(2.0f)
                        try {
                            do {
                                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                        } finally {
                            isHold2xActive = false
                            exoPlayer.playbackParameters = PlaybackParameters(playbackSpeed)
                        }
                    }
                }
            }
            .pointerInput(
                isPipMode,
                isFullscreen,
                isScreenLocked,
                showSpeedDialog,
                showQualityDialog,
                showAudioSubDialog,
                showServerDrawer,
                showEpisodesDrawer,
                showAudioOnlyDrawer,
                showSubtitleStudioDrawer
            ) {
                if (isPipMode) return@pointerInput
                val anyDrawerOpen = showServerDrawer || showEpisodesDrawer ||
                    showAudioOnlyDrawer || showSubtitleStudioDrawer
                detectTapGestures(
                    onTap = {
                        when {
                            showServerDrawer -> showServerDrawer = false
                            showEpisodesDrawer -> showEpisodesDrawer = false
                            showAudioOnlyDrawer -> showAudioOnlyDrawer = false
                            showSubtitleStudioDrawer -> showSubtitleStudioDrawer = false
                            showAudioSubDialog -> showAudioSubDialog = false
                            showQualityDialog -> showQualityDialog = false
                            showSpeedDialog -> showSpeedDialog = false
                            else -> showControls = !showControls
                        }
                    },
                    onDoubleTap = { offset ->
                        if (isScreenLocked || anyDrawerOpen || showAudioSubDialog || showQualityDialog || showSpeedDialog) {
                            return@detectTapGestures
                        }
                        val width = size.width
                        if (offset.x < width * 0.42f) {
                            rewind10s()
                        } else if (offset.x > width * 0.58f) {
                            forward10s()
                        } else {
                            togglePlayPause()
                        }
                    }
                )
            }
            .pointerInput(
                isPipMode,
                isFullscreen,
                isScreenLocked,
                showSpeedDialog,
                showQualityDialog,
                showAudioSubDialog,
                showServerDrawer,
                showEpisodesDrawer,
                showAudioOnlyDrawer,
                showSubtitleStudioDrawer
            ) {
                if (isPipMode || !isFullscreen || isScreenLocked || showSpeedDialog || showQualityDialog ||
                    showAudioSubDialog || showServerDrawer || showEpisodesDrawer ||
                    showAudioOnlyDrawer || showSubtitleStudioDrawer
                ) {
                    return@pointerInput
                }
                var isRightSideGesture = true
                var dragFractionAccumulator = 0.5f

                detectVerticalDragGestures(
                    onDragStart = { startOffset ->
                        isRightSideGesture = startOffset.x >= size.width * 0.5f
                        if (isRightSideGesture) {
                            val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                            val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC)?.coerceIn(0, maxVol) ?: 8
                            val baseFrac = curVol.toFloat() / maxVol.toFloat()
                            dragFractionAccumulator = if (baseFrac >= 0.99f && volumeBoostLevel > 1f) volumeBoostLevel else baseFrac
                            gestureLevel = dragFractionAccumulator
                            activeGestureType = GestureIndicatorType.VOLUME
                        } else {
                            val winBrightness = activity?.window?.attributes?.screenBrightness ?: -1f
                            val initialBrightness = if (winBrightness in 0.0f..1.0f) {
                                winBrightness
                            } else {
                                val sys = runCatching {
                                    Settings.System.getInt(
                                        context.contentResolver,
                                        Settings.System.SCREEN_BRIGHTNESS,
                                        128
                                    )
                                }.getOrDefault(128)
                                (sys / 255f).coerceIn(0.05f, 1.0f)
                            }
                            dragFractionAccumulator = initialBrightness
                            gestureLevel = dragFractionAccumulator
                            activeGestureType = GestureIndicatorType.BRIGHTNESS
                        }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        val heightPx = size.height.coerceAtLeast(1).toFloat()
                        val delta = (-dragAmount) / (heightPx * 0.72f)
                        if (isRightSideGesture) {
                            dragFractionAccumulator = (dragFractionAccumulator + delta * 1.45f).coerceIn(0f, 2f)
                            gestureLevel = dragFractionAccumulator
                            volumeBoostLevel = dragFractionAccumulator
                            activeGestureType = GestureIndicatorType.VOLUME
                            audioManager?.let { am ->
                                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                val normFrac = dragFractionAccumulator.coerceIn(0f, 1f)
                                val targetVol = (normFrac * maxVol).roundToInt().coerceIn(0, maxVol)
                                am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                            }
                            val boostFrac = (dragFractionAccumulator - 1f).coerceIn(0f, 1f)
                            runCatching {
                                loudnessEnhancer?.let { le ->
                                    le.enabled = boostFrac > 0.01f
                                    le.setTargetGain((boostFrac * 1800f).roundToInt())
                                }
                            }
                        } else {
                            dragFractionAccumulator = (dragFractionAccumulator + delta).coerceIn(0f, 1f)
                            gestureLevel = dragFractionAccumulator
                            activeGestureType = GestureIndicatorType.BRIGHTNESS
                            activity?.window?.let { win ->
                                val lp = win.attributes
                                lp.screenBrightness = dragFractionAccumulator.coerceIn(0.02f, 1.0f)
                                win.attributes = lp
                            }
                        }
                    },
                    onDragEnd = {
                        gestureReleaseToken = System.currentTimeMillis()
                    },
                    onDragCancel = {
                        gestureReleaseToken = System.currentTimeMillis()
                    }
                )
            }
    ) {
        AndroidView(
            factory = { ctx ->
                (android.view.LayoutInflater.from(ctx)
                    .inflate(com.movime.hub.R.layout.movime_player_view, null, false) as PlayerView)
                    .apply {
                        player = exoPlayer
                        useController = false
                        this.resizeMode = resizeMode
                        keepScreenOn = true
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
            },
            update = { view ->
                view.player = exoPlayer
                if (view.resizeMode != resizeMode) {
                    view.resizeMode = resizeMode
                    view.requestLayout()
                }
                view.subtitleView?.let { sv ->
                    val chosenTypeface = com.movime.hub.data.subtitles.SubtitleFontGallery
                        .getCachedTypeface(context, subtitleStyleConfig.fontId)
                    sv.setApplyEmbeddedStyles(false)
                    sv.setApplyEmbeddedFontSizes(false)
                    sv.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subtitleStyleConfig.fontSizeSp)
                    sv.setBottomPaddingFraction(subtitleStyleConfig.bottomPaddingFraction)
                    sv.setStyle(
                        CaptionStyleCompat(
                            subtitleStyleConfig.textColor.toArgb(),
                            Color.Black.copy(alpha = subtitleStyleConfig.bgOpacity).toArgb(),
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            chosenTypeface
                        )
                    )
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        if (isBuffering) {
            CircularProgressIndicator(
                color = AnimeEmerald,
                strokeWidth = if (isPipMode) 2.dp else 3.dp,
                modifier = Modifier
                    .size(if (isPipMode) 22.dp else 42.dp)
                    .align(Alignment.Center)
            )
        }

        if (isPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(onClick = onExpandFromPip)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                ) {
                    IconButton(
                        onClick = onExpandFromPip,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Expand",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    IconButton(
                        onClick = onClosePip,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
                IconButton(
                    onClick = togglePlayPause,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f))
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }

        // Top-Center Floating 2x Hold Speed Pill
        AnimatedVisibility(
            visible = isHold2xActive,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 24.dp)
        ) {
            Surface(
                color = Color(0xD91A1D24),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(999.dp))
            ) {
                Text(
                    text = "2x Speed >>",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                )
            }
        }

        // Top-Center Brief Decoder Mode Indicator Pill (auto SW fallback / manual toggle)
        AnimatedVisibility(
            visible = !isPipMode && decoderNoticeText != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 60.dp)
        ) {
            Surface(
                color = Color(0xE614181F),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.border(
                    1.dp,
                    if (useSoftwareDecoder) Color(0xFF22C55E).copy(alpha = 0.55f) else Color.White.copy(alpha = 0.22f),
                    RoundedCornerShape(999.dp)
                )
            ) {
                Text(
                    text = decoderNoticeText.orEmpty(),
                    color = if (useSoftwareDecoder) Color(0xFF86EFAC) else Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // Top-Center Floating Volume / Brightness Pill Indicator (Fullscreen Swipe Feedback)
        AnimatedVisibility(
            visible = activeGestureType != GestureIndicatorType.NONE,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 24.dp)
        ) {
            Surface(
                color = Color(0xD91A1D24),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    val icon = when (activeGestureType) {
                        GestureIndicatorType.BRIGHTNESS -> Icons.Default.WbSunny
                        else -> if (gestureLevel <= 0.01f) {
                            Icons.AutoMirrored.Filled.VolumeOff
                        } else {
                            Icons.AutoMirrored.Filled.VolumeUp
                        }
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Box(
                        modifier = Modifier
                            .width(116.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.25f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(gestureLevel.coerceIn(0f, 1f))
                                .clip(RoundedCornerShape(50))
                                .background(Color.White)
                        )
                        if (activeGestureType == GestureIndicatorType.VOLUME && gestureLevel > 1f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth((gestureLevel - 1f).coerceIn(0f, 1f))
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0xFF22C55E))
                            )
                        }
                    }
                }
            }
        }

        seekAnimText?.let { feedback ->
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = feedback,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Main HUD Overlay (Portrait vs Fullscreen + Tap-to-Lock)
        AnimatedVisibility(
            visible = !isPipMode &&
                showControls &&
                !showSpeedDialog &&
                !showQualityDialog &&
                !showAudioSubDialog &&
                !showServerDrawer &&
                !showEpisodesDrawer &&
                !showAudioOnlyDrawer &&
                !showSubtitleStudioDrawer,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            if (isFullscreen && isScreenLocked) {
                // Locked Mode: ONLY show the left-side Unlock button when screen is tapped
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 24.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .border(1.dp, AnimeEmerald.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                            .clickable {
                                isScreenLocked = false
                                showControls = true
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("player_tap_to_unlock_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Unlock Screen",
                            tint = AnimeEmerald,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Tap to Unlock",
                            color = Color.White,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else if (!isFullscreen) {
                // ==================== PORTRAIT (NON-FULLSCREEN) CLEAN HUD ====================
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.10f),
                                    Color.Black.copy(alpha = 0.18f),
                                    Color.Black.copy(alpha = 0.68f)
                                )
                            )
                        )
                ) {
                    // Lightly transparent (halka transparent) Center Controls: -10s | Play/Pause | +10s
                    HalkaTransparentCenterControls(
                        isPlaying = isPlaying,
                        isFullscreen = false,
                        onRewind10s = rewind10s,
                        onTogglePlayPause = togglePlayPause,
                        onForward10s = forward10s,
                        modifier = Modifier.align(Alignment.Center)
                    )

                    // Clean Single-Row Bottom Bar: Play/Pause | Emerald Seekbar | 20:03/23:41 | Fit | Fullscreen
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = togglePlayPause,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        SlimVideoSeekBar(
                            value = if (duration > 0L) (currentPos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f,
                            onScrubbingChange = { isScrubbing = it },
                            onValueChange = { fraction ->
                                if (duration > 0L) {
                                    currentPos = (fraction * duration).toLong()
                                }
                            },
                            onValueChangeFinished = { fraction ->
                                if (duration > 0L) {
                                    val newPos = (fraction * duration).toLong()
                                    currentPos = newPos
                                    exoPlayer.seekTo(newPos)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )

                        Text(
                            text = "${formatDurationMs(currentPos)}/${formatDurationMs(duration)}",
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )

                        IconButton(
                            onClick = cycleResizeMode,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AspectRatio,
                                contentDescription = "Screen Fit: $fitLabel",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        IconButton(
                            onClick = onToggleFullscreen,
                            modifier = Modifier
                                .size(28.dp)
                                .testTag("player_fullscreen_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fullscreen,
                                contentDescription = "Enter Fullscreen",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            } else {
                // ==================== FULLSCREEN CINEMA HUD ====================
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.62f),
                                    Color.Black.copy(alpha = 0.18f),
                                    Color.Black.copy(alpha = 0.18f),
                                    Color.Black.copy(alpha = 0.72f)
                                )
                            )
                        )
                ) {
                    // Fullscreen Top Bar: < Back + Clean 2-Line Title | Globe Server + Episodes pill
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onMinimizeToPip,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Minimize to PiP",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = headerTitle,
                                color = Color.White,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (headerSubtitle.isNotBlank()) {
                                Text(
                                    text = headerSubtitle,
                                    color = Color.White.copy(alpha = 0.62f),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (useSoftwareDecoder) Color(0xFF22C55E).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.14f),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (useSoftwareDecoder) Color(0xFF22C55E).copy(alpha = 0.65f) else Color.White.copy(alpha = 0.22f)
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    val savedPos = exoPlayer.currentPosition.coerceAtLeast(currentPos).coerceAtLeast(0L)
                                    decoderFallbackSeekMs = savedPos
                                    exoErrorRetryCount = 0
                                    val nextSw = !useSoftwareDecoder
                                    if (nextSw) hasAutoFallenBackToSw = true
                                    useSoftwareDecoder = nextSw
                                    decoderNoticeText = if (nextSw) "Switched to SW decoder" else "Switched to HW decoder"
                                }
                                .testTag("player_hw_sw_toggle")
                        ) {
                            Text(
                                text = if (useSoftwareDecoder) "SW" else "HW",
                                color = if (useSoftwareDecoder) Color(0xFF86EFAC) else Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                showControls = false
                                showServerDrawer = true
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Public,
                                contentDescription = "Switch Server",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        if (!isMovie) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.14f),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable {
                                        showControls = false
                                        showEpisodesDrawer = true
                                    }
                            ) {
                                Text(
                                    text = "Episodes",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    // Left-Side "Tap to Lock" Control
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 24.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.26f))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                            .clickable {
                                isScreenLocked = true
                                showControls = false
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("player_tap_to_lock_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.LockOpen,
                            contentDescription = "Tap to Lock",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Tap to Lock",
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // Lightly transparent (halka transparent) Center Controls: -10s | Play/Pause | +10s
                    HalkaTransparentCenterControls(
                        isPlaying = isPlaying,
                        isFullscreen = true,
                        onRewind10s = rewind10s,
                        onTogglePlayPause = togglePlayPause,
                        onForward10s = forward10s,
                        modifier = Modifier.align(Alignment.Center)
                    )

                    // Fullscreen 2-Row Bottom Deck
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        // Row 1: currentPos | Emerald Green Seekbar | duration
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = formatDurationMs(currentPos),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            SlimVideoSeekBar(
                                value = if (duration > 0L) (currentPos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f,
                                onScrubbingChange = { isScrubbing = it },
                                onValueChange = { fraction ->
                                    if (duration > 0L) {
                                        currentPos = (fraction * duration).toLong()
                                    }
                                },
                                onValueChangeFinished = { fraction ->
                                    if (duration > 0L) {
                                        val newPos = (fraction * duration).toLong()
                                        currentPos = newPos
                                        exoPlayer.seekTo(newPos)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )

                            Text(
                                text = formatDurationMs(duration),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        // Row 2: Next Episode on left | Fit, Language, Speed (1x), Quality (480P/1080P) on right
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                IconButton(
                                    onClick = togglePlayPause,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { latestOnEnded() },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("player_next_episode_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SkipNext,
                                        contentDescription = "Next Episode",
                                        tint = Color.White,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(18.dp)
                            ) {
                                // Fit Toggle ([ ] Fit)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { cycleResizeMode() }
                                        .padding(horizontal = 6.dp, vertical = 5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AspectRatio,
                                        contentDescription = "Screen Fit",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = fitLabel,
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                // Separated Audio button
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            showControls = false
                                            showAudioOnlyDrawer = true
                                        }
                                        .padding(horizontal = 6.dp, vertical = 5.dp)
                                        .testTag("player_audio_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Audiotrack,
                                        contentDescription = "Audio",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Audio",
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                // Separated Subtitle (CC) button -> opens 2-tab Subtitle Studio
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            showControls = false
                                            showSubtitleStudioDrawer = true
                                        }
                                        .padding(horizontal = 6.dp, vertical = 5.dp)
                                        .testTag("player_subtitle_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Subtitles,
                                        contentDescription = "Subtitles",
                                        tint = if (!isSubtitleDisabled && subtitleTracks.any { it.isSelected }) Color(0xFF22C55E) else Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "CC",
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                // Playback Speed (1x -> opens Samir-style 0.05x Playback Speed modal)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            showControls = false
                                            showSpeedDialog = true
                                        }
                                        .padding(horizontal = 6.dp, vertical = 5.dp)
                                        .testTag("player_speed_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Speed,
                                        contentDescription = "Playback Speed",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = formatSpeedShort(playbackSpeed),
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                // Quality (480P / 1080P / Auto -> opens right-side Quality drawer)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            showControls = false
                                            showQualityDialog = true
                                        }
                                        .padding(horizontal = 6.dp, vertical = 5.dp)
                                        .testTag("player_quality_btn")
                                ) {
                                    Text(
                                        text = activeQualityButtonText,
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                IconButton(
                                    onClick = onToggleFullscreen,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .testTag("player_fullscreen_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FullscreenExit,
                                        contentDescription = "Exit Fullscreen",
                                        tint = Color.White,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ==================== 1. IN-PLAYER TWO-COLUMN AUDIO & SUBTITLE OVERLAY ====================
        AnimatedVisibility(
            visible = showAudioSubDialog,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .clickable { showAudioSubDialog = false }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .widthIn(max = 560.dp)
                        .align(Alignment.CenterEnd)
                        .clickable(enabled = false) {}
                        .padding(horizontal = 28.dp, vertical = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp)
                ) {
                    // Left Column: Audio Tracks
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Text(
                            text = "Audio",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )

                        val mergedAudioOptions = remember(audioTracks, availableAudioLanguages, preferredAudioLanguage) {
                            val list = mutableListOf<String>()
                            audioTracks.forEach { t ->
                                if (t.label.isNotBlank() && list.none { it.equals(t.label, ignoreCase = true) }) {
                                    list.add(t.label)
                                }
                            }
                            availableAudioLanguages.forEach { lang ->
                                if (lang.isNotBlank() && list.none { it.equals(lang, ignoreCase = true) }) {
                                    list.add(lang)
                                }
                            }
                            list
                        }

                        val currentSelectedAudioLabel = remember(audioTracks, preferredAudioLanguage, mergedAudioOptions) {
                            preferredAudioLanguage.takeIf { pref ->
                                pref.isNotBlank() && mergedAudioOptions.any { it.equals(pref, ignoreCase = true) }
                            } ?: audioTracks.firstOrNull { it.isSelected }?.label
                                ?: mergedAudioOptions.firstOrNull().orEmpty()
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (mergedAudioOptions.isEmpty()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(vertical = 8.dp)
                                ) {
                                    Text(
                                        text = "Original Audio",
                                        color = AnimeEmerald,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = AnimeEmerald,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else {
                                mergedAudioOptions.forEach { label ->
                                    val isSelected = label.equals(currentSelectedAudioLabel, ignoreCase = true)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                val tracks = currentTracksSnapshot ?: exoPlayer.currentTracks
                                                applyAudioTrackSelection(exoPlayer, tracks, label)
                                                if (mergedAudioOptions.isNotEmpty()) {
                                                    latestOnEmbeddedAudioTracksChanged(mergedAudioOptions, label)
                                                }
                                                latestOnSelectAudioLanguage(label)
                                                showAudioSubDialog = false
                                            }
                                            .padding(vertical = 9.dp, horizontal = 4.dp)
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (isSelected) AnimeEmerald else Color.White.copy(alpha = 0.88f),
                                            fontSize = 14.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "Selected",
                                                tint = AnimeEmerald,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Right Column: Subtitles
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Subtitle",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(
                                onClick = { showAudioSubDialog = false },
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Close",
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        val anySubSelected = !isSubtitleDisabled && subtitleTracks.any { it.isSelected }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                            .buildUpon()
                                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                            .build()
                                        isSubtitleDisabled = true
                                        showAudioSubDialog = false
                                    }
                                    .padding(vertical = 9.dp, horizontal = 4.dp)
                            ) {
                                Text(
                                    text = "Off",
                                    color = if (!anySubSelected) AnimeEmerald else Color.White.copy(alpha = 0.88f),
                                    fontSize = 14.sp,
                                    fontWeight = if (!anySubSelected) FontWeight.Bold else FontWeight.Medium
                                )
                                if (!anySubSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = AnimeEmerald,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }

                            subtitleTracks.forEach { sub ->
                                val isSubSelected = !isSubtitleDisabled && sub.isSelected
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            val group = exoPlayer.currentTracks.groups.getOrNull(sub.groupIndex)
                                            if (group != null) {
                                                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                                    .buildUpon()
                                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                                    .setOverrideForType(
                                                        TrackSelectionOverride(group.mediaTrackGroup, sub.trackIndex)
                                                    )
                                                    .build()
                                                isSubtitleDisabled = false
                                            }
                                            showAudioSubDialog = false
                                        }
                                        .padding(vertical = 9.dp, horizontal = 4.dp)
                                ) {
                                    Text(
                                        text = sub.label,
                                        color = if (isSubSelected) AnimeEmerald else Color.White.copy(alpha = 0.88f),
                                        fontSize = 14.sp,
                                        fontWeight = if (isSubSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    if (isSubSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Selected",
                                            tint = AnimeEmerald,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ==================== SEPARATED SERVER / EPISODES / AUDIO / SUBTITLE STUDIO DRAWERS ====================
        if (showServerDrawer) {
            val fallbackSingle = remember(stream, availableAudioLanguages) {
                listOf(
                    AnimeStream(
                        label = "Active Server",
                        langs = availableAudioLanguages,
                        url = stream.url,
                        type = com.movime.hub.model.AnimeStreamType.VIDEO,
                        kind = if (stream.isHls) com.movime.hub.model.AnimeStreamKind.HLS else com.movime.hub.model.AnimeStreamKind.VIDEO,
                        refererUrl = stream.referer,
                        embedPageUrl = stream.url,
                        userAgent = stream.headers["User-Agent"].orEmpty(),
                        sourceName = "",
                        qualityLabel = stream.qualityVariants.firstOrNull()?.label.orEmpty(),
                        headers = stream.headers
                    )
                )
            }
            val serverList = if (allStreams.isNotEmpty()) allStreams else fallbackSingle
            PlayerServerDrawer(
                streams = serverList,
                activeStreamIndex = if (allStreams.isNotEmpty()) activeStreamIndex else 0,
                onSelectStream = { idx ->
                    if (allStreams.isNotEmpty()) {
                        onSelectStream(idx)
                    } else {
                        onStreamErrorOrTimeout()
                    }
                },
                onDismiss = { showServerDrawer = false }
            )
        }

        if (showEpisodesDrawer && !isMovie) {
            PlayerEpisodesDrawer(
                seasonsMap = seasonsMap,
                browsingSeasonNum = browsingSeasonNum,
                playingSeasonNum = playingSeasonNum,
                playingEpIndex = playingEpIndex,
                isLoadingSeason = isLoadingSeason,
                onSelectSeason = onSelectSeason,
                onSelectEpisode = onSelectEpisode,
                onDismiss = { showEpisodesDrawer = false }
            )
        }

        if (showAudioOnlyDrawer) {
            val audioOpts = remember(audioTracks, availableAudioLanguages) {
                buildList<String> {
                    audioTracks.forEach { if (it.label.isNotBlank() && none { e -> e.equals(it.label, true) }) add(it.label) }
                    availableAudioLanguages.forEach { if (it.isNotBlank() && none { e -> e.equals(it, true) }) add(it) }
                }
            }
            PlayerAudioOnlyDrawer(
                audioOptions = audioOpts,
                selectedAudio = preferredAudioLanguage.ifBlank { audioOpts.firstOrNull().orEmpty() },
                onSelectAudio = { lang ->
                    val tracks = currentTracksSnapshot ?: exoPlayer.currentTracks
                    applyAudioTrackSelection(exoPlayer, tracks, lang)
                    if (audioOpts.isNotEmpty()) {
                        latestOnEmbeddedAudioTracksChanged(audioOpts, lang)
                    }
                    latestOnSelectAudioLanguage(lang)
                },
                onDismiss = { showAudioOnlyDrawer = false }
            )
        }

        if (showSubtitleStudioDrawer) {
            val subLabels = remember(subtitleTracks) { subtitleTracks.map { it.label } }
            val activeSubIdx = if (isSubtitleDisabled) -1 else subtitleTracks.indexOfFirst { it.isSelected }
            PlayerSubtitleStudioDrawer(
                subtitleLabels = subLabels,
                selectedSubtitleIndex = activeSubIdx,
                styleConfig = subtitleStyleConfig,
                mediaTitle = mediaTitle.ifBlank { headerTitle },
                imdbId = imdbId,
                isMovie = isMovie,
                seasonNum = playingSeasonNum,
                epNum = playingEpNum,
                onSelectSubtitle = { idx ->
                    if (idx < 0) {
                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                            .build()
                        isSubtitleDisabled = true
                    } else {
                        subtitleTracks.getOrNull(idx)?.let { sub ->
                            val grp = (currentTracksSnapshot ?: exoPlayer.currentTracks)
                                .groups
                                .getOrNull(sub.groupIndex)
                                ?.mediaTrackGroup
                            if (grp != null) {
                                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                    .buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                    .addOverride(TrackSelectionOverride(grp, listOf(sub.trackIndex)))
                                    .build()
                                isSubtitleDisabled = false
                            }
                        }
                    }
                },
                onOnlineSubtitleSelected = { item ->
                    runCatching {
                        val subUri = Uri.parse(item.url)
                        val lower = item.url.lowercase(Locale.US)
                        val subCfg = MediaItem.SubtitleConfiguration.Builder(subUri)
                            .setMimeType(
                                if (lower.contains(".vtt"))
                                    androidx.media3.common.MimeTypes.TEXT_VTT
                                else
                                    androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
                            )
                            .setLanguage(item.languageCode.ifBlank { "en" })
                            .setLabel(item.label)
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build()
                        val curPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                        val curItem = exoPlayer.currentMediaItem ?: return@runCatching
                        val existing = curItem.localConfiguration?.subtitleConfigurations.orEmpty()
                            .filterNot { it.uri == subUri }
                        val updatedItem = curItem.buildUpon()
                            .setSubtitleConfigurations(existing + subCfg)
                            .build()
                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setPreferredTextLanguage(item.languageCode.ifBlank { "en" })
                            .build()
                        exoPlayer.setMediaItem(updatedItem, curPos)
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = true
                        isSubtitleDisabled = false
                        android.widget.Toast.makeText(
                            context,
                            "Loaded ${item.label}",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onLocalSubtitlePicked = { uri ->
                    runCatching {
                        val subCfg = MediaItem.SubtitleConfiguration.Builder(uri)
                            .setMimeType(
                                if (uri.toString().lowercase(Locale.US).contains(".vtt"))
                                    androidx.media3.common.MimeTypes.TEXT_VTT
                                else
                                    androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
                            )
                            .setLanguage("en")
                            .setLabel("Local Subtitle")
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build()
                        val curPos = exoPlayer.currentPosition
                        val curItem = exoPlayer.currentMediaItem ?: return@runCatching
                        val updatedItem = curItem.buildUpon()
                            .setSubtitleConfigurations(
                                (curItem.localConfiguration?.subtitleConfigurations.orEmpty()) + subCfg
                            )
                            .build()
                        exoPlayer.setMediaItem(updatedItem, curPos)
                        exoPlayer.prepare()
                        isSubtitleDisabled = false
                    }
                },
                onStyleChanged = { subtitleStyleConfig = it },
                onDismiss = { showSubtitleStudioDrawer = false }
            )
        }

        // ==================== 2. IN-PLAYER RIGHT-SIDE QUALITY DRAWER ====================
        AnimatedVisibility(
            visible = showQualityDialog,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable { showQualityDialog = false }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(210.dp)
                        .align(Alignment.CenterEnd)
                        .background(Color.Black.copy(alpha = 0.84f))
                        .clickable(enabled = false) {}
                        .padding(horizontal = 24.dp, vertical = 20.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                    .buildUpon()
                                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                                    .build()
                                isAutoQualitySelected = true
                                showQualityDialog = false
                            }
                            .padding(vertical = 12.dp, horizontal = 8.dp)
                    ) {
                        Text(
                            text = "Auto",
                            color = if (isAutoQualitySelected) AnimeEmerald else Color.White.copy(alpha = 0.88f),
                            fontSize = 15.sp,
                            fontWeight = if (isAutoQualitySelected) FontWeight.ExtraBold else FontWeight.SemiBold
                        )
                        if (isAutoQualitySelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = AnimeEmerald,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }

                    val activeVariantPool = remember(stream.qualityVariants, selectedVariant, preferredAudioLanguage) {
                        if (stream.qualityVariants.isEmpty()) {
                            emptyList()
                        } else {
                            val activeLang = selectedVariant?.language
                                ?: preferredAudioLanguage?.trim()?.takeIf { it.isNotBlank() }
                                ?: stream.qualityVariants.firstOrNull { it.url == activePlayUrl }?.language
                            val langMatches = if (!activeLang.isNullOrBlank()) {
                                stream.qualityVariants.filter {
                                    it.language.equals(activeLang, ignoreCase = true) ||
                                        it.language.contains(activeLang, ignoreCase = true)
                                }
                            } else emptyList()
                            val rawPool = if (langMatches.isNotEmpty()) langMatches else stream.qualityVariants
                            val resRegex = Regex("""(\d{3,4}[Pp]|4K|2K)""")
                            rawPool
                                .sortedWith(
                                    compareByDescending<com.movime.hub.model.AnimeStreamQualityVariant> {
                                        it.url == activePlayUrl || (selectedVariant == null && it.url == stream.url)
                                    }.thenByDescending { it.isHls }
                                )
                                .distinctBy { v ->
                                    val clean = v.label.trim().uppercase(Locale.US)
                                    resRegex.find(clean)?.value?.uppercase(Locale.US) ?: clean
                                }
                                .sortedByDescending { v ->
                                    val clean = v.label.trim().uppercase(Locale.US)
                                    when {
                                        clean.contains("4K") || clean.contains("2160") -> 2160
                                        clean.contains("2K") || clean.contains("1440") -> 1440
                                        else -> Regex("""\d{3,4}""").find(clean)?.value?.toIntOrNull() ?: 0
                                    }
                                }
                        }
                    }

                    if (activeVariantPool.isNotEmpty()) {
                        activeVariantPool.forEach { variant ->
                            val isVSelected = variant.url == activePlayUrl ||
                                (selectedVariant == null && variant.url == stream.url)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        if (variant.url != activePlayUrl) {
                                            val pos = exoPlayer.currentPosition
                                            if (pos > 1000L) pendingVariantSeekMs = pos
                                            selectedVariant = variant
                                        }
                                        showQualityDialog = false
                                    }
                                    .padding(vertical = 12.dp, horizontal = 8.dp)
                            ) {
                                Text(
                                    text = variant.label,
                                    color = if (isVSelected) AnimeEmerald else Color.White.copy(alpha = 0.88f),
                                    fontSize = 15.sp,
                                    fontWeight = if (isVSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                                )
                                if (isVSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = AnimeEmerald,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    } else videoQualities.forEach { q ->
                        val isQSelected = !isAutoQualitySelected && q.isSelected
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    val group = exoPlayer.currentTracks.groups.getOrNull(q.groupIndex)
                                    if (group != null) {
                                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                            .buildUpon()
                                            .setOverrideForType(
                                                TrackSelectionOverride(group.mediaTrackGroup, q.trackIndex)
                                            )
                                            .build()
                                        isAutoQualitySelected = false
                                    }
                                    showQualityDialog = false
                                }
                                .padding(vertical = 12.dp, horizontal = 8.dp)
                        ) {
                            Text(
                                text = q.label,
                                color = if (isQSelected) AnimeEmerald else Color.White.copy(alpha = 0.88f),
                                fontSize = 15.sp,
                                fontWeight = if (isQSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                            )
                            if (isQSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = AnimeEmerald,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // ==================== 3. SAMIR-STYLE 0.05x PLAYBACK SPEED MODAL ====================
        AnimatedVisibility(
            visible = showSpeedDialog,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable { showSpeedDialog = false },
                contentAlignment = Alignment.Center
            ) {
                SamirPlaybackSpeedCard(
                    playbackSpeed = playbackSpeed,
                    onApplySpeed = applySpeed,
                    onClose = { showSpeedDialog = false },
                    modifier = Modifier.clickable(enabled = false) {}
                )
            }
        }
    }
}

@Composable
private fun SlimVideoSeekBar(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onScrubbingChange: (Boolean) -> Unit = {},
    onValueChangeFinished: (Float) -> Unit = onValueChange
) {
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnScrubbingChange by rememberUpdatedState(onScrubbingChange)
    val latestOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    var isDragging by remember { mutableStateOf(false) }
    var lastDragFraction by remember { mutableFloatStateOf(value.coerceIn(0f, 1f)) }
    val fraction = if (isDragging) lastDragFraction else value.coerceIn(0f, 1f)
    val trackHeight = 2.dp
    val thumbSize = if (isDragging) 12.dp else 10.dp

    BoxWithConstraints(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .height(28.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val w = size.width.coerceAtLeast(1).toFloat()
                    val newFraction = (offset.x / w).coerceIn(0f, 1f)
                    lastDragFraction = newFraction
                    latestOnValueChange(newFraction)
                    latestOnValueChangeFinished(newFraction)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        isDragging = true
                        latestOnScrubbingChange(true)
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val newFraction = (startOffset.x / w).coerceIn(0f, 1f)
                        lastDragFraction = newFraction
                        latestOnValueChange(newFraction)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val w = size.width.coerceAtLeast(1).toFloat()
                        val newFraction = (change.position.x / w).coerceIn(0f, 1f)
                        lastDragFraction = newFraction
                        latestOnValueChange(newFraction)
                    },
                    onDragEnd = {
                        val finalFrac = lastDragFraction
                        isDragging = false
                        latestOnValueChangeFinished(finalFrac)
                        latestOnScrubbingChange(false)
                    },
                    onDragCancel = {
                        isDragging = false
                        latestOnScrubbingChange(false)
                    }
                )
            }
    ) {
        val totalWidth = maxWidth
        val thumbOffset = ((totalWidth - thumbSize) * fraction).coerceAtLeast(0.dp)

        // Inactive background track (2.dp height with rounded ends)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.28f))
        )

        // Active progress track (2.dp height, cyan-to-emerald gradient with rounded ends)
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(trackHeight)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color(0xFF22D3EE),
                                AnimeEmerald
                            )
                        )
                    )
            )
        }

        // Clean circular white thumb (10.dp normal, 12.dp dragged)
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(thumbSize)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

@Composable
private fun HalkaTransparentCenterControls(
    isPlaying: Boolean,
    isFullscreen: Boolean,
    onRewind10s: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward10s: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sideButtonSize = if (isFullscreen) 48.dp else 40.dp
    val sideIconSize = if (isFullscreen) 26.dp else 22.dp
    val centerButtonSize = if (isFullscreen) 58.dp else 48.dp
    val centerIconSize = if (isFullscreen) 32.dp else 26.dp
    val spacing = if (isFullscreen) 44.dp else 28.dp

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onRewind10s,
            modifier = Modifier
                .size(sideButtonSize)
                .background(Color.Black.copy(alpha = 0.24f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.26f), CircleShape)
                .testTag("player_rewind_10s_btn")
        ) {
            Icon(
                imageVector = Icons.Default.Replay10,
                contentDescription = "Rewind 10 seconds",
                tint = Color.White.copy(alpha = 0.94f),
                modifier = Modifier.size(sideIconSize)
            )
        }

        IconButton(
            onClick = onTogglePlayPause,
            modifier = Modifier
                .size(centerButtonSize)
                .background(Color.Black.copy(alpha = 0.28f), CircleShape)
                .border(1.2.dp, Color.White.copy(alpha = 0.32f), CircleShape)
                .testTag("player_play_pause_btn")
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = Color.White.copy(alpha = 0.96f),
                modifier = Modifier.size(centerIconSize)
            )
        }

        IconButton(
            onClick = onForward10s,
            modifier = Modifier
                .size(sideButtonSize)
                .background(Color.Black.copy(alpha = 0.24f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.26f), CircleShape)
                .testTag("player_forward_10s_btn")
        ) {
            Icon(
                imageVector = Icons.Default.Forward10,
                contentDescription = "Forward 10 seconds",
                tint = Color.White.copy(alpha = 0.94f),
                modifier = Modifier.size(sideIconSize)
            )
        }
    }
}

/**
 * Samir-style Playback Speed dialog card matching the reference screenshot,
 * styled with Movime Hub's signature Emerald Green (`AnimeEmerald`) highlight theme
 * and exact `0.05x` increments per `+` / `-` tap.
 */
@Composable
private fun SamirPlaybackSpeedCard(
    playbackSpeed: Float,
    onApplySpeed: (Float) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val minSpeed = 0.25f
    val maxSpeed = 2.0f
    val fraction = ((playbackSpeed - minSpeed) / (maxSpeed - minSpeed)).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .widthIn(min = 300.dp, max = 420.dp)
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xF5121B28),
                        Color(0xF80B1019)
                    )
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp))
            .padding(horizontal = 22.dp, vertical = 18.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top Row: "Playback Speed" title + Close X button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Playback Speed",
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Playback Speed",
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Center Big Readout (e.g. "1.0x", "1.05x")
            Text(
                text = formatSpeedDisplay(playbackSpeed),
                color = AnimeEmerald,
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold
            )

            // Middle Row: Circular [-] button | Thick Emerald Slider with Vertical Thumb Bar | Circular [+] button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // [-] 0.05x button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.05f))
                        .border(1.dp, AnimeEmerald.copy(alpha = 0.35f), CircleShape)
                        .clickable { onApplySpeed(playbackSpeed - 0.05f) }
                        .testTag("player_speed_minus_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = "Decrease speed by 0.05x",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Custom Thick Slider Bar with Vertical Thumb
                BoxWithConstraints(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val f = (offset.x / w).coerceIn(0f, 1f)
                                onApplySpeed(minSpeed + f * (maxSpeed - minSpeed))
                            }
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                val w = size.width.coerceAtLeast(1).toFloat()
                                val f = (change.position.x / w).coerceIn(0f, 1f)
                                onApplySpeed(minSpeed + f * (maxSpeed - minSpeed))
                            }
                        }
                ) {
                    val totalWidth = maxWidth
                    val thumbOffset = (totalWidth - 4.dp) * fraction
                    val leftWidth = (thumbOffset - 5.dp).coerceAtLeast(0.dp)
                    val rightStart = (thumbOffset + 9.dp).coerceAtMost(totalWidth)
                    val rightWidth = (totalWidth - rightStart).coerceAtLeast(0.dp)

                    // Left active Emerald pill track
                    if (leftWidth > 2.dp) {
                        Box(
                            modifier = Modifier
                                .width(leftWidth)
                                .height(13.dp)
                                .clip(RoundedCornerShape(50))
                                .background(AnimeEmerald)
                        )
                    }

                    // Right inactive grey pill track with small Emerald dot at the end
                    if (rightWidth > 2.dp) {
                        Box(
                            contentAlignment = Alignment.CenterEnd,
                            modifier = Modifier
                                .offset(x = rightStart)
                                .width(rightWidth)
                                .height(13.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFF334155))
                        ) {
                            if (rightWidth > 12.dp) {
                                Box(
                                    modifier = Modifier
                                        .padding(end = 5.dp)
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(AnimeEmerald)
                                )
                            }
                        }
                    }

                    // Vertical Emerald thumb bar
                    Box(
                        modifier = Modifier
                            .offset(x = thumbOffset)
                            .width(4.dp)
                            .height(32.dp)
                            .clip(RoundedCornerShape(50))
                            .background(AnimeEmerald)
                    )
                }

                // [+] 0.05x button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.05f))
                        .border(1.dp, AnimeEmerald.copy(alpha = 0.35f), CircleShape)
                        .clickable { onApplySpeed(playbackSpeed + 0.05f) }
                        .testTag("player_speed_plus_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Increase speed by 0.05x",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Bottom Row: Preset Pills (0.75x, 1.0x, 1.25x, 1.5x, 2.0x)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { preset ->
                    val isSelected = kotlin.math.abs(playbackSpeed - preset) < 0.01f
                    val presetLabel = formatSpeedDisplay(preset)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (isSelected) AnimeEmerald.copy(alpha = 0.24f)
                                else Color.White.copy(alpha = 0.06f)
                            )
                            .border(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) AnimeEmerald else Color.White.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(50)
                            )
                            .clickable { onApplySpeed(preset) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = presetLabel,
                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

private fun formatSpeedDisplay(speed: Float): String {
    val rounded = (speed * 20f).roundToInt() / 20f
    val hundredths = ((rounded * 100f).roundToInt()) % 10
    return if (hundredths == 0) {
        String.format(Locale.US, "%.1fx", rounded)
    } else {
        String.format(Locale.US, "%.2fx", rounded)
    }
}

private fun formatSpeedShort(speed: Float): String {
    val rounded = (speed * 20f).roundToInt() / 20f
    val frac = ((rounded * 100f).roundToInt()) % 100
    return when {
        frac == 0 -> String.format(Locale.US, "%dx", rounded.roundToInt())
        frac % 10 == 0 -> String.format(Locale.US, "%.1fx", rounded)
        else -> String.format(Locale.US, "%.2fx", rounded)
    }
}

@OptIn(UnstableApi::class)
private fun applyAudioTrackSelection(
    exoPlayer: ExoPlayer,
    tracks: Tracks,
    targetLanguage: String
): Boolean {
    val target = targetLanguage.trim()
    if (target.isBlank()) return false

    var audioTrackCounter = 0
    tracks.groups.forEach { group ->
        if (group.type == C.TRACK_TYPE_AUDIO) {
            for (i in 0 until group.length) {
                audioTrackCounter += 1
                val format = group.getTrackFormat(i)
                val formattedLabel = formatAudioTrackName(format, audioTrackCounter)
                val rawLabel = format.label.orEmpty()
                val langCode = format.language.orEmpty()
                if (audioTrackMatchesTarget(formattedLabel, rawLabel, langCode, target)) {
                    if (group.isTrackSelected(i)) {
                        return true
                    }
                    val builder = exoPlayer.trackSelectionParameters
                        .buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                        .setOverrideForType(
                            TrackSelectionOverride(group.mediaTrackGroup, listOf(i))
                        )
                    if (langCode.isNotBlank() && !langCode.equals("und", ignoreCase = true)) {
                        builder.setPreferredAudioLanguage(langCode)
                    }
                    exoPlayer.trackSelectionParameters = builder.build()
                    return true
                }
            }
        }
    }
    return false
}

private fun audioTrackMatchesTarget(
    formattedLabel: String,
    rawLabel: String,
    langCode: String,
    targetLanguage: String
): Boolean {
    val target = targetLanguage.trim().lowercase(Locale.US)
    if (target.isBlank()) return false
    val fLower = formattedLabel.trim().lowercase(Locale.US)
    val rLower = rawLabel.trim().lowercase(Locale.US)
    val lLower = langCode.trim().lowercase(Locale.US)
    val normalizedFromTrack = AnimeStreamResolver
        .normalizeAudioLanguageLabel(rawLabel, langCode)
        .lowercase(Locale.US)
    val normalizedTarget = AnimeStreamResolver
        .normalizeAudioLanguageLabel(targetLanguage, targetLanguage)
        .lowercase(Locale.US)

    return fLower == target ||
        (normalizedTarget.isNotBlank() && normalizedFromTrack == normalizedTarget) ||
        fLower.contains(target) ||
        rLower.contains(target) ||
        lLower == target ||
        (target.contains("japanese") && (lLower.startsWith("ja") || lLower == "jpn" || rLower.contains("jap"))) ||
        (target.contains("english") && (lLower.startsWith("en") || lLower == "eng" || rLower.contains("eng"))) ||
        (target.contains("hindi") && (lLower.startsWith("hi") || lLower == "hin" || rLower.contains("hin"))) ||
        (target.contains("tamil") && (lLower.startsWith("ta") || lLower == "tam" || rLower.contains("tam"))) ||
        (target.contains("telugu") && (lLower.startsWith("te") || lLower == "tel" || rLower.contains("tel"))) ||
        (target.contains("malayalam") && (lLower.startsWith("ml") || lLower == "mal" || rLower.contains("mal"))) ||
        (target.contains("kannada") && (lLower.startsWith("kn") || lLower == "kan" || rLower.contains("kan"))) ||
        (target.contains("bengali") && (lLower.startsWith("bn") || lLower == "ben" || rLower.contains("ben")))
}

private fun formatAudioTrackName(format: Format, index: Int): String {
    val rawLabel = format.label?.trim().orEmpty()
    val langCode = format.language?.trim().orEmpty()
    val normalized = AnimeStreamResolver.normalizeAudioLanguageLabel(rawLabel, langCode)
    if (normalized.isNotBlank()) {
        return normalized
    }
    val displayLang = if (langCode.isNotBlank() && !langCode.equals("und", ignoreCase = true)) {
        Locale(langCode).getDisplayLanguage(Locale.US).replaceFirstChar { it.uppercase() }
    } else ""
    return when {
        rawLabel.isNotBlank() -> rawLabel
        displayLang.isNotBlank() -> displayLang
        else -> "Audio Track $index"
    }
}

private fun formatDurationMs(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSec = ms / 1000L
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

/**
 * Dual-Layer Ad-Blocked Embed Engine:
 * Layer 1 (Hidden Auto-Play Sniffer): Hides the website embed behind a clean loading curtain,
 * automatically triggers playback via JS so lazy `.m3u8` / `.mp4` streams fire immediately,
 * and seamlessly upgrades to native `LumiNativeProVideoPlayer` (ExoPlayer) the instant a stream is sniffed.
 * Layer 2 (Custom ExoPlayer Skin over Hidden-UI HTML5 `<video>`): For `blob:` / encrypted embeds that
 * cannot run in native ExoPlayer, injects CSS to hide all third-party website controls/logos and mounts
 * our exact Custom ExoPlayer HUD on top via a two-way JS bridge (`LumiVideoBridge` + `window.__lumiPlayer`).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LumiSnifferWebPlayer(
    embedUrl: String,
    refererUrl: String,
    streamHeaders: Map<String, String> = emptyMap(),
    title: String = "",
    headerSubtitle: String = "",
    isMovie: Boolean = false,
    isPipMode: Boolean = false,
    allStreams: List<AnimeStream> = emptyList(),
    activeStreamIndex: Int = 0,
    seasonsMap: Map<Int, AnimeSeason> = emptyMap(),
    browsingSeasonNum: Int = 1,
    playingSeasonNum: Int = 1,
    playingEpIndex: Int = 0,
    isLoadingSeason: Boolean = false,
    resumePositionMs: Long = 0L,
    preferredAudioLanguage: String = "",
    availableAudioLanguages: List<String> = emptyList(),
    enableSniffing: Boolean = true,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onMinimizeToPip: () -> Unit = onToggleFullscreen,
    onExpandFromPip: () -> Unit = onToggleFullscreen,
    onClosePip: () -> Unit = onToggleFullscreen,
    onSelectStream: (Int) -> Unit = {},
    onSelectSeason: (Int) -> Unit = {},
    onSelectEpisode: (Int, Int) -> Unit = { _, _ -> },
    onEpisodeEnded: () -> Unit = {},
    onPositionChanged: (Long) -> Unit = {},
    onSelectAudioLanguage: (String) -> Unit = {},
    onStreamSniffed: (SniffedVideoStream) -> Unit,
    onEmbedErrorOrTimeout: () -> Unit = {}
) {
    val context = LocalContext.current
    val appSettings = remember(context) { AppSettingsRepository.getInstance(context).settings.value }
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnStreamSniffed by rememberUpdatedState(onStreamSniffed)
    val latestOnEmbedErrorOrTimeout by rememberUpdatedState(onEmbedErrorOrTimeout)
    val latestEnableSniffing by rememberUpdatedState(enableSniffing)
    val latestOnEnded by rememberUpdatedState(onEpisodeEnded)
    val latestOnPositionChanged by rememberUpdatedState(onPositionChanged)
    val latestOnSelectAudioLanguage by rememberUpdatedState(onSelectAudioLanguage)
    val latestResumePosMs by rememberUpdatedState(resumePositionMs)

    val effectiveUserAgent = remember(streamHeaders) {
        streamHeaders["User-Agent"]?.takeIf { it.isNotBlank() }
            ?: streamHeaders["user-agent"]?.takeIf { it.isNotBlank() }
            ?: PLAYER_UA
    }
    val effectiveBaseReferer = remember(refererUrl, streamHeaders) {
        refererUrl.takeIf { it.isNotBlank() }
            ?: streamHeaders["Referer"]?.takeIf { it.isNotBlank() }
            ?: streamHeaders["referer"]?.takeIf { it.isNotBlank() }
            ?: "https://animesalt.ac/"
    }

    val isIframeBlobHost = remember(embedUrl) {
        AnimeStreamResolver.isIframeOnlyBlobHost(embedUrl)
    }
    val effectiveEnableSniffing = enableSniffing && !isIframeBlobHost
    val latestEffectiveEnableSniffing by rememberUpdatedState(effectiveEnableSniffing)

    var isPageLoading by remember(embedUrl) { mutableStateOf(true) }
    var hasSniffed by remember(embedUrl, effectiveEnableSniffing) { mutableStateOf(false) }
    var hasTriggeredEmbedError by remember(embedUrl) { mutableStateOf(false) }
    var showSniffingCurtain by remember(embedUrl, effectiveEnableSniffing) { mutableStateOf(true) }
    var rendererRecoveryNonce by remember(embedUrl) { mutableIntStateOf(0) }
    var rendererCrashCount by remember(embedUrl) { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // Two-way bridged HTML5 <video> state
    var hasVideoBridge by remember(embedUrl) { mutableStateOf(false) }
    var isPlaying by remember(embedUrl) { mutableStateOf(false) }
    var isBuffering by remember(embedUrl) { mutableStateOf(true) }
    var currentPos by remember(embedUrl) { mutableLongStateOf(0L) }
    var duration by remember(embedUrl) { mutableLongStateOf(0L) }
    var hasTriggeredEnded by remember(embedUrl) { mutableStateOf(false) }
    var hasAppliedInitialResume by remember(embedUrl) { mutableStateOf(false) }
    var hasUserManualSeeked by remember(embedUrl) { mutableStateOf(false) }
    var zeroGuardDeadlineMs by remember(embedUrl) { mutableLongStateOf(0L) }

    // Custom ExoPlayer HUD state (matches LumiNativeProVideoPlayer 1:1)
    var showControls by remember(embedUrl) { mutableStateOf(true) }
    var isScreenLocked by remember(embedUrl) { mutableStateOf(false) }
    var playbackSpeed by remember(embedUrl) { mutableFloatStateOf(1.0f) }
    var resizeMode by remember(embedUrl) { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var seekAnimText by remember { mutableStateOf<String?>(null) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showAudioSubDialog by remember { mutableStateOf(false) }
    var showServerDrawer by remember { mutableStateOf(false) }
    var showEpisodesDrawer by remember { mutableStateOf(false) }

    // Fullscreen vertical swipe gesture state (Right = Volume, Left = Brightness)
    var activeGestureType by remember { mutableStateOf(GestureIndicatorType.NONE) }
    var gestureLevel by remember { mutableFloatStateOf(0.5f) }
    var gestureReleaseToken by remember { mutableLongStateOf(0L) }

    LaunchedEffect(isFullscreen, isPipMode) {
        if (!isFullscreen || isPipMode) {
            isScreenLocked = false
            showSpeedDialog = false
            showAudioSubDialog = false
            showServerDrawer = false
            showEpisodesDrawer = false
        }
    }

    LaunchedEffect(gestureReleaseToken) {
        if (gestureReleaseToken > 0L) {
            delay(900L)
            activeGestureType = GestureIndicatorType.NONE
        }
    }

    LaunchedEffect(seekAnimText) {
        if (seekAnimText != null) {
            delay(650L)
            seekAnimText = null
        }
    }

    // Auto-hide custom controls after 3.8s while playing
    LaunchedEffect(showControls, isPlaying, showSpeedDialog, showAudioSubDialog, showSniffingCurtain) {
        if (!showSniffingCurtain && showControls && isPlaying && !showSpeedDialog && !showAudioSubDialog) {
            delay(3800L)
            showControls = false
        }
    }

    // Smart curtain: stays up briefly while auto-tap/sniffer starts playback,
    // and dismisses immediately the instant video playback/metadata attaches (max 2.8s)
    LaunchedEffect(embedUrl, effectiveEnableSniffing) {
        delay(if (effectiveEnableSniffing) 2800L else 2600L)
        showSniffingCurtain = false
    }

    // Dead-embed watchdog: if a broken primary embed (or a Sub-only anime's /dub ZokoAnime URL)
    // fails to sniff a direct stream AND never attaches a playable <video>, auto-advance quickly to the next server.
    LaunchedEffect(embedUrl, hasSniffed, hasVideoBridge, isPlaying, duration) {
        if (hasSniffed || hasVideoBridge || isPlaying || duration > 0L) return@LaunchedEffect
        val isZokoDubAttempt = embedUrl.contains("zokoanime.video", ignoreCase = true) &&
            embedUrl.contains("/dub", ignoreCase = true)
        delay(if (isZokoDubAttempt) 4800L else 8000L)
        if (!hasSniffed && !hasVideoBridge && !isPlaying && duration <= 0L && !hasTriggeredEmbedError) {
            hasTriggeredEmbedError = true
            latestOnEmbedErrorOrTimeout()
        }
    }

    val evalJs: (String) -> Unit = { script ->
        webViewRef?.let { wv ->
            runCatching { wv.evaluateJavascript(script, null) }
        }
    }

    // Dispatches a genuine native Android finger tap (isTrusted: true in Chromium) at the center of the WebView
    // to trigger splash Play buttons on hosts like short.icu / abysscdn that ignore synthetic JS .click()
    val dispatchTrustedCenterTap: () -> Unit = {
        webViewRef?.let { wv ->
            runCatching {
                if (wv.width > 0 && wv.height > 0) {
                    val cx = wv.width * 0.5f
                    val cy = wv.height * 0.5f
                    val downTime = SystemClock.uptimeMillis()
                    val downEvent = MotionEvent.obtain(
                        downTime, downTime, MotionEvent.ACTION_DOWN, cx, cy, 0
                    )
                    wv.dispatchTouchEvent(downEvent)
                    downEvent.recycle()
                    wv.postDelayed({
                        runCatching {
                            val upTime = SystemClock.uptimeMillis()
                            val upEvent = MotionEvent.obtain(
                                downTime, upTime, MotionEvent.ACTION_UP, cx, cy, 0
                            )
                            wv.dispatchTouchEvent(upEvent)
                            upEvent.recycle()
                        }
                    }, 65L)
                }
            }
        }
    }

    // Auto-start embed players (like short.icu / abysscdn) that require a real trusted tap on their center Play button
    LaunchedEffect(embedUrl, isPageLoading, hasVideoBridge, isPlaying, duration) {
        if (hasVideoBridge && (isPlaying || duration > 0L)) return@LaunchedEffect
        val tapDelays = longArrayOf(650L, 900L, 1200L, 1500L)
        for (waitMs in tapDelays) {
            delay(waitMs)
            if (hasVideoBridge && (isPlaying || duration > 0L)) break
            dispatchTrustedCenterTap()
            evalJs("window.__lumiPlayer && window.__lumiPlayer.play();")
        }
    }

    val fitLabel = remember(resizeMode) {
        when (resizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "Zoom"
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "Stretch"
            else -> "Fit"
        }
    }

    val cycleResizeMode: () -> Unit = {
        val next = when (resizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        resizeMode = next
        val cssFit = when (next) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "cover"
            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "fill"
            else -> "contain"
        }
        evalJs("window.__lumiPlayer && window.__lumiPlayer.setFitMode('$cssFit');")
    }

    val togglePlayPause: () -> Unit = {
        if (!hasVideoBridge || duration <= 0L) {
            dispatchTrustedCenterTap()
            evalJs("window.__lumiPlayer && window.__lumiPlayer.play();")
        } else {
            evalJs("window.__lumiPlayer && window.__lumiPlayer.togglePlay();")
            isPlaying = !isPlaying
        }
    }

    val rewind10s: () -> Unit = {
        hasUserManualSeeked = true
        val target = (currentPos - 10_000L).coerceAtLeast(0L)
        currentPos = target
        seekAnimText = "-10s"
        evalJs("window.__lumiPlayer && window.__lumiPlayer.seekByMs(-10000);")
    }

    val forward10s: () -> Unit = {
        hasUserManualSeeked = true
        val target = if (duration > 0L) (currentPos + 10_000L).coerceAtMost(duration) else (currentPos + 10_000L)
        currentPos = target
        seekAnimText = "+10s"
        evalJs("window.__lumiPlayer && window.__lumiPlayer.seekByMs(10000);")
    }

    val seekToMs: (Long) -> Unit = { targetMs ->
        hasUserManualSeeked = true
        val safeTarget = if (duration > 0L) targetMs.coerceIn(0L, duration) else targetMs.coerceAtLeast(0L)
        currentPos = safeTarget
        evalJs("window.__lumiPlayer && window.__lumiPlayer.seekToMs($safeTarget);")
    }

    val applySpeed: (Float) -> Unit = { newSpeed ->
        val stepped = ((newSpeed * 20f).roundToInt() / 20f).coerceIn(0.25f, 2.0f)
        playbackSpeed = stepped
        evalJs("window.__lumiPlayer && window.__lumiPlayer.setSpeed($stepped);")
    }

    DisposableEffect(lifecycleOwner, webViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    webViewRef?.let { wv ->
                        runCatching {
                            wv.evaluateJavascript(
                                "if(window.__lumiPlayer){window.__lumiPlayer.pause();}else{var v=document.querySelectorAll('video');for(var i=0;i<v.length;i++){v[i].pause();}}",
                                null
                            )
                            wv.onPause()
                        }
                    }
                    isPlaying = false
                }
                Lifecycle.Event.ON_RESUME -> {
                    webViewRef?.let { wv ->
                        runCatching { wv.onResume() }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(embedUrl, enableSniffing, rendererRecoveryNonce) {
        onDispose {
            destroyLumiWebViewSafely(webViewRef)
            webViewRef = null
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        key(embedUrl, enableSniffing, rendererRecoveryNonce) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        webViewRef = this
                        setBackgroundColor(android.graphics.Color.BLACK)
                        keepScreenOn = true
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
                        }
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            mediaPlaybackRequiresUserGesture = false
                            loadsImagesAutomatically = true
                            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            userAgentString = effectiveUserAgent
                            setSupportMultipleWindows(false)
                            javaScriptCanOpenWindowsAutomatically = false
                        }
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                    // Layer 1: Direct Stream Sniffer JS Interface
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onStreamFound(foundUrl: String, pageRef: String) {
                                if (!latestEffectiveEnableSniffing || hasSniffed) return
                                val clean = foundUrl.trim()
                                if (AnimeStreamResolver.isDirectVideoStreamUrl(clean) && !isBlockedAdOrTrackerUrl(clean)) {
                                    post {
                                        if (!latestEffectiveEnableSniffing || hasSniffed) return@post
                                        hasSniffed = true
                                        val ref = when {
                                            pageRef.startsWith("http") && !pageRef.contains("about:blank") -> pageRef
                                            embedUrl.startsWith("http") -> embedUrl
                                            else -> effectiveBaseReferer
                                        }
                                        val origin = runCatching {
                                            val u = Uri.parse(ref)
                                            "${u.scheme}://${u.host}"
                                        }.getOrDefault("")
                                        stopLoading()
                                        loadUrl("about:blank")
                                        latestOnStreamSniffed(
                                            SniffedVideoStream(
                                                url = clean,
                                                headers = buildMap {
                                                    put("User-Agent", effectiveUserAgent)
                                                    if (ref.isNotBlank()) put("Referer", ref)
                                                    if (origin.isNotBlank()) put("Origin", origin)
                                                },
                                                referer = ref
                                            )
                                        )
                                    }
                                }
                            }

                            @JavascriptInterface
                            fun onPlayerError(reason: String) {
                                if (hasSniffed || hasVideoBridge || hasTriggeredEmbedError) return
                                post {
                                    if (!hasSniffed && !hasVideoBridge && !hasTriggeredEmbedError) {
                                        hasTriggeredEmbedError = true
                                        latestOnEmbedErrorOrTimeout()
                                    }
                                }
                            }
                        },
                        "LumiSniffer"
                    )

                    // Layer 2: Two-Way HTML5 <video> Bridge for Custom ExoPlayer HUD Control
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onVideoState(
                                currentMs: Long,
                                durationMs: Long,
                                playing: Boolean,
                                buffering: Boolean,
                                ended: Boolean,
                                attached: Boolean
                            ) {
                                post {
                                    if (hasSniffed) return@post
                                    if (attached) {
                                        hasVideoBridge = true
                                        isPlaying = playing
                                        isBuffering = buffering && !playing
                                        if (durationMs > 0L && durationMs != duration) {
                                            duration = durationMs
                                        }
                                        if (playing || currentMs > 0L || durationMs > 0L) {
                                            showSniffingCurtain = false
                                        }

                                        val nowMs = System.currentTimeMillis()
                                        var forcedZeroReset = false
                                        if (!hasAppliedInitialResume && durationMs > 5000L) {
                                            hasAppliedInitialResume = true
                                            if (latestResumePosMs > 2000L && latestResumePosMs < durationMs - 3000L) {
                                                evaluateJavascript("window.__lumiPlayer && window.__lumiPlayer.seekToMs($latestResumePosMs);", null)
                                            } else {
                                                zeroGuardDeadlineMs = nowMs + 3500L
                                                if (currentMs > 3000L) {
                                                    forcedZeroReset = true
                                                    currentPos = 0L
                                                    evaluateJavascript("window.__lumiPlayer && window.__lumiPlayer.seekToMs(0);", null)
                                                }
                                            }
                                        } else if (latestResumePosMs <= 2000L &&
                                            !hasUserManualSeeked &&
                                            zeroGuardDeadlineMs > 0L &&
                                            nowMs < zeroGuardDeadlineMs &&
                                            currentMs > 4000L
                                        ) {
                                            forcedZeroReset = true
                                            currentPos = 0L
                                            evaluateJavascript("window.__lumiPlayer && window.__lumiPlayer.seekToMs(0);", null)
                                        }

                                        if (!forcedZeroReset) {
                                            if (currentMs >= 0L && (showControls || kotlin.math.abs(currentMs - currentPos) >= 950L)) {
                                                currentPos = currentMs
                                            }
                                            if (currentMs > 1000L) {
                                                latestOnPositionChanged(currentMs)
                                            }
                                        }

                                        if (ended && !hasTriggeredEnded && durationMs > 10_000L) {
                                            hasTriggeredEnded = true
                                            latestOnEnded()
                                        }
                                    }
                                }
                            }
                        },
                        "LumiVideoBridge"
                    )

                    webChromeClient = object : WebChromeClient() {
                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: android.os.Message?
                        ): Boolean = false

                        override fun getDefaultVideoPoster(): Bitmap =
                            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val reqUrl = request?.url?.toString().orEmpty()
                            if (reqUrl.isBlank() ||
                                isBlockedAdOrTrackerUrl(reqUrl) ||
                                AnimeStreamResolver.isBlockedLandingPageUrl(reqUrl)
                            ) {
                                return true
                            }
                            if (!request!!.isForMainFrame) return false
                            val embedHost = runCatching { Uri.parse(embedUrl).host.orEmpty() }.getOrDefault("")
                            val targetHost = runCatching { request.url.host.orEmpty() }.getOrDefault("")
                            val isKnownPlayerHost = listOf(
                                "zephyrix", "zephyrflick", "ravok", "ascdn", "as-cdn", "cybervynx", "smoothpre",
                                "vidmoly", "streamwish", "filelions", "dood", "argon", "razorshell",
                                "animetoonhindi", "streambeta", "zipper", "rareanimes", "raretoons",
                                "awstream", "voe.sx", "streamtape", "mixdrop", "mp4upload", "short.icu",
                                "abysscdn", "abyss", "hydrax", "ok.ru", "filemoon", "lulustream",
                                "vtube", "allanime", "allmanga", "plyr", "vidstack",
                                "hianime", "zokoanime", "zokostream", "megacloud", "megaplay", "vidcloud",
                                "vidstreaming", "rapid-cloud", "dokicloud", "rabbitstream",
                                "sunshinerays", "breezy", "haildrop", "megafiles", "hdplay4u", "playdrive",
                                "tpead", "vidaraa"
                            ).any { targetHost.contains(it, ignoreCase = true) }
                            return !(targetHost.equals(embedHost, ignoreCase = true) || isKnownPlayerHost)
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?
                        ) {
                            super.onReceivedHttpError(view, request, errorResponse)
                            val status = errorResponse?.statusCode ?: 0
                            if (request?.isForMainFrame == true && status >= 400 &&
                                !hasSniffed && !hasVideoBridge && !hasTriggeredEmbedError
                            ) {
                                view?.post {
                                    if (!hasSniffed && !hasVideoBridge && !hasTriggeredEmbedError) {
                                        hasTriggeredEmbedError = true
                                        latestOnEmbedErrorOrTimeout()
                                    }
                                }
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true &&
                                !hasSniffed && !hasVideoBridge && !hasTriggeredEmbedError
                            ) {
                                view?.post {
                                    if (!hasSniffed && !hasVideoBridge && !hasTriggeredEmbedError) {
                                        hasTriggeredEmbedError = true
                                        latestOnEmbedErrorOrTimeout()
                                    }
                                }
                            }
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val reqUrl = request?.url?.toString().orEmpty()
                            if (isBlockedAdOrTrackerUrl(reqUrl)) {
                                return WebResourceResponse(
                                    "text/plain",
                                    "UTF-8",
                                    ByteArrayInputStream(ByteArray(0))
                                )
                            }
                            if (latestEffectiveEnableSniffing && !hasSniffed && AnimeStreamResolver.isDirectVideoStreamUrl(reqUrl)) {
                                val reqHeaders = request?.requestHeaders.orEmpty()
                                val ref = reqHeaders["Referer"]
                                    ?: reqHeaders["referer"]
                                    ?: embedUrl.takeIf { it.startsWith("http") }
                                    ?: effectiveBaseReferer
                                val origin = reqHeaders["Origin"]
                                    ?: reqHeaders["origin"]
                                    ?: runCatching {
                                        val u = Uri.parse(ref)
                                        "${u.scheme}://${u.host}"
                                    }.getOrDefault("")
                                view?.post {
                                    if (latestEffectiveEnableSniffing && !hasSniffed) {
                                        hasSniffed = true
                                        view.stopLoading()
                                        view.loadUrl("about:blank")
                                        latestOnStreamSniffed(
                                            SniffedVideoStream(
                                                url = reqUrl,
                                                headers = buildMap {
                                                    put("User-Agent", effectiveUserAgent)
                                                    if (ref.isNotBlank()) put("Referer", ref)
                                                    if (origin.isNotBlank()) put("Origin", origin)
                                                },
                                                referer = ref
                                            )
                                        )
                                    }
                                }
                            }
                            if (request != null && !request.isForMainFrame) {
                                val cookieStr = runCatching {
                                    CookieManager.getInstance().getCookie(reqUrl).orEmpty()
                                }.getOrDefault("")
                                val injectedSubframe = AnimeStreamResolver.fetchSubframeHtmlWithInjectedScript(
                                    reqUrl = reqUrl,
                                    requestHeaders = request.requestHeaders.orEmpty(),
                                    fallbackReferer = effectiveBaseReferer,
                                    cookies = cookieStr,
                                    scriptToInject = LUMI_WEB_ISOLATION_JS
                                )
                                if (injectedSubframe != null) {
                                    return WebResourceResponse(
                                        "text/html",
                                        injectedSubframe.first,
                                        200,
                                        "OK",
                                        injectedSubframe.second,
                                        ByteArrayInputStream(injectedSubframe.third)
                                    )
                                }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            view?.evaluateJavascript(
                                "try{window.DisableDevtool=function(){};Object.defineProperty(window,'DisableDevtool',{value:function(){},writable:false});}catch(_){}",
                                null
                            )
                            view?.evaluateJavascript(LUMI_WEB_ISOLATION_JS, null)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            isPageLoading = false
                            view?.evaluateJavascript(LUMI_WEB_ISOLATION_JS, null)
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: RenderProcessGoneDetail?
                        ): Boolean {
                            val didCrash = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                detail?.didCrash() == true
                            } else {
                                true
                            }
                            Log.w(
                                "LumiWebPlayer",
                                "WebView renderer gone (didCrash=$didCrash, crashCount=$rendererCrashCount) for $embedUrl"
                            )
                            val target = view ?: webViewRef
                            if (webViewRef === target) {
                                webViewRef = null
                            }
                            destroyLumiWebViewSafely(target)
                            if (!hasSniffed) {
                                if (rendererCrashCount < 1) {
                                    rendererCrashCount += 1
                                    isPageLoading = true
                                    hasVideoBridge = false
                                    isPlaying = false
                                    isBuffering = true
                                    rendererRecoveryNonce += 1
                                } else if (!hasTriggeredEmbedError) {
                                    hasTriggeredEmbedError = true
                                    latestOnEmbedErrorOrTimeout()
                                }
                            }
                            return true
                        }
                    }

                    val baseRef = effectiveBaseReferer
                    val lowerTarget = embedUrl.lowercase()
                    val requiresIframeWrapper = listOf("abyss", "abysscdn", "hydrax", "short.icu", "blob:").any {
                        lowerTarget.contains(it)
                    }
                    if (requiresIframeWrapper) {
                        val safeIframeSrc = embedUrl.replace("\"", "&quot;")
                        val iframeHtml = """
                            <!DOCTYPE html>
                            <html>
                            <head>
                            <meta name="viewport" content="width=device-width,initial-scale=1.0,maximum-scale=1.0,user-scalable=no"/>
                            <style>
                            html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;}
                            iframe{position:fixed;inset:0;width:100%;height:100%;border:0;margin:0;padding:0;background:#000;}
                            </style>
                            <script>
                            (function(){
                                function postToFrame(cmd, val) {
                                    try {
                                        var f = document.getElementById('lumi_iframe');
                                        if (f && f.contentWindow) {
                                            f.contentWindow.postMessage({ __lumiCmd: cmd, __lumiVal: val }, '*');
                                        }
                                    } catch(e) {}
                                }
                                window.__lumiPlayer = {
                                    play: function() { postToFrame('play'); },
                                    pause: function() { postToFrame('pause'); },
                                    togglePlay: function() { postToFrame('togglePlay'); },
                                    seekToMs: function(ms) { postToFrame('seekToMs', ms); },
                                    seekByMs: function(deltaMs) { postToFrame('seekByMs', deltaMs); },
                                    setSpeed: function(rate) { postToFrame('setSpeed', rate); },
                                    setFitMode: function(fitMode) { postToFrame('setFitMode', fitMode); }
                                };
                            })();
                            </script>
                            </head>
                            <body>
                            <iframe id="lumi_iframe" src="$safeIframeSrc" allowfullscreen="true" allow="autoplay; fullscreen; encrypted-media; picture-in-picture"></iframe>
                            </body>
                            </html>
                        """.trimIndent()
                        loadDataWithBaseURL(baseRef, iframeHtml, "text/html", "UTF-8", null)
                    } else {
                        val requestHeaders = buildMap {
                            streamHeaders.forEach { (k, v) ->
                                if (!k.equals("User-Agent", ignoreCase = true) && v.isNotBlank()) {
                                    put(k, v)
                                }
                            }
                            if (baseRef.isNotBlank()) {
                                put("Referer", baseRef)
                            }
                        }
                        loadUrl(embedUrl, requestHeaders)
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        }

        // ==================== LAYER 2: CUSTOM EXOPLAYER HUD OVER HIDDEN-UI WEB VIDEO ====================
        if (!showSniffingCurtain) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(isFullscreen, isScreenLocked, showSpeedDialog, showAudioSubDialog) {
                        detectTapGestures(
                            onTap = {
                                when {
                                    showSpeedDialog -> showSpeedDialog = false
                                    showAudioSubDialog -> showAudioSubDialog = false
                                    else -> showControls = !showControls
                                }
                            },
                            onDoubleTap = { offset ->
                                if (isScreenLocked || showSpeedDialog || showAudioSubDialog) return@detectTapGestures
                                val width = size.width
                                when {
                                    offset.x < width * 0.42f -> rewind10s()
                                    offset.x > width * 0.58f -> forward10s()
                                    else -> togglePlayPause()
                                }
                            }
                        )
                    }
                    .pointerInput(isFullscreen, isScreenLocked, showSpeedDialog, showAudioSubDialog) {
                        if (!isFullscreen || isScreenLocked || showSpeedDialog || showAudioSubDialog) {
                            return@pointerInput
                        }
                        var isRightSideGesture = true
                        var dragFractionAccumulator = 0.5f

                        detectVerticalDragGestures(
                            onDragStart = { startOffset ->
                                isRightSideGesture = startOffset.x >= size.width * 0.5f
                                if (isRightSideGesture) {
                                    val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                                    val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC)?.coerceIn(0, maxVol) ?: 8
                                    dragFractionAccumulator = curVol.toFloat() / maxVol.toFloat()
                                    gestureLevel = dragFractionAccumulator
                                    activeGestureType = GestureIndicatorType.VOLUME
                                } else {
                                    val winBrightness = activity?.window?.attributes?.screenBrightness ?: -1f
                                    val initialBrightness = if (winBrightness in 0.0f..1.0f) {
                                        winBrightness
                                    } else {
                                        val sys = runCatching {
                                            Settings.System.getInt(
                                                context.contentResolver,
                                                Settings.System.SCREEN_BRIGHTNESS,
                                                128
                                            )
                                        }.getOrDefault(128)
                                        (sys / 255f).coerceIn(0.05f, 1.0f)
                                    }
                                    dragFractionAccumulator = initialBrightness
                                    gestureLevel = dragFractionAccumulator
                                    activeGestureType = GestureIndicatorType.BRIGHTNESS
                                }
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                val heightPx = size.height.coerceAtLeast(1).toFloat()
                                val delta = (-dragAmount) / (heightPx * 0.72f)
                                dragFractionAccumulator = (dragFractionAccumulator + delta).coerceIn(0f, 1f)
                                gestureLevel = dragFractionAccumulator

                                if (isRightSideGesture) {
                                    activeGestureType = GestureIndicatorType.VOLUME
                                    audioManager?.let { am ->
                                        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        val targetVol = (dragFractionAccumulator * maxVol).roundToInt().coerceIn(0, maxVol)
                                        am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                    }
                                } else {
                                    activeGestureType = GestureIndicatorType.BRIGHTNESS
                                    activity?.window?.let { win ->
                                        val lp = win.attributes
                                        lp.screenBrightness = dragFractionAccumulator.coerceIn(0.02f, 1.0f)
                                        win.attributes = lp
                                    }
                                }
                            },
                            onDragEnd = { gestureReleaseToken = System.currentTimeMillis() },
                            onDragCancel = { gestureReleaseToken = System.currentTimeMillis() }
                        )
                    }
            ) {
                if (isBuffering) {
                    CircularProgressIndicator(
                        color = AnimeEmerald,
                        strokeWidth = 3.dp,
                        modifier = Modifier
                            .size(42.dp)
                            .align(Alignment.Center)
                    )
                }

                // Floating Volume / Brightness Pill Indicator
                AnimatedVisibility(
                    visible = activeGestureType != GestureIndicatorType.NONE,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 24.dp)
                ) {
                    Surface(
                        color = Color(0xD91A1D24),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            val icon = when (activeGestureType) {
                                GestureIndicatorType.BRIGHTNESS -> Icons.Default.WbSunny
                                else -> if (gestureLevel <= 0.01f) {
                                    Icons.AutoMirrored.Filled.VolumeOff
                                } else {
                                    Icons.AutoMirrored.Filled.VolumeUp
                                }
                            }
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                            Box(
                                modifier = Modifier
                                    .width(116.dp)
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.White.copy(alpha = 0.25f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(gestureLevel.coerceIn(0f, 1f))
                                        .clip(RoundedCornerShape(50))
                                        .background(Color.White)
                                )
                            }
                        }
                    }
                }

                seekAnimText?.let { feedback ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = feedback,
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                AnimatedVisibility(
                    visible = !isPipMode && showControls && !showSpeedDialog && !showAudioSubDialog && !showServerDrawer && !showEpisodesDrawer,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (isFullscreen && isScreenLocked) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .padding(start = 24.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .border(1.dp, AnimeEmerald.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                                    .clickable {
                                        isScreenLocked = false
                                        showControls = true
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("embed_player_tap_to_unlock_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "Unlock Screen",
                                    tint = AnimeEmerald,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = "Tap to Unlock",
                                    color = Color.White,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else if (!isFullscreen) {
                        // Portrait Custom ExoPlayer HUD (matches Picture 3 / image_e7e0944b.png 1:1)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Black.copy(alpha = 0.10f),
                                            Color.Black.copy(alpha = 0.18f),
                                            Color.Black.copy(alpha = 0.68f)
                                        )
                                    )
                                )
                        ) {
                            HalkaTransparentCenterControls(
                                isPlaying = isPlaying,
                                isFullscreen = false,
                                onRewind10s = rewind10s,
                                onTogglePlayPause = togglePlayPause,
                                onForward10s = forward10s,
                                modifier = Modifier.align(Alignment.Center)
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(
                                    onClick = togglePlayPause,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = if (isPlaying) "Pause" else "Play",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }

                                SlimVideoSeekBar(
                                    value = if (duration > 0L) (currentPos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f,
                                    onValueChange = { fraction ->
                                        if (duration > 0L) {
                                            seekToMs((fraction * duration).toLong())
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )

                                Text(
                                    text = "${formatDurationMs(currentPos)}/${formatDurationMs(duration)}",
                                    color = Color.White.copy(alpha = 0.92f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )

                                IconButton(
                                    onClick = cycleResizeMode,
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AspectRatio,
                                        contentDescription = "Screen Fit: $fitLabel",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                IconButton(
                                    onClick = onToggleFullscreen,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .testTag("embed_player_fullscreen_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Fullscreen,
                                        contentDescription = "Enter Fullscreen",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        // Fullscreen Custom ExoPlayer Cinema HUD (matches Demon Slayer image_b09b419e.png 1:1)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Black.copy(alpha = 0.62f),
                                            Color.Black.copy(alpha = 0.18f),
                                            Color.Black.copy(alpha = 0.18f),
                                            Color.Black.copy(alpha = 0.72f)
                                        )
                                    )
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = onMinimizeToPip,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Minimize to PiP",
                                        tint = Color.White,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        color = Color.White,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (headerSubtitle.isNotBlank()) {
                                        Text(
                                            text = headerSubtitle,
                                            color = Color.White.copy(alpha = 0.62f),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                IconButton(
                                    onClick = {
                                        showControls = false
                                        showServerDrawer = true
                                    },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Public,
                                        contentDescription = "Switch Server",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                if (!isMovie) {
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = Color.White.copy(alpha = 0.14f),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .clickable {
                                                showControls = false
                                                showEpisodesDrawer = true
                                            }
                                    ) {
                                        Text(
                                            text = "Episodes",
                                            color = Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .padding(start = 24.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.Black.copy(alpha = 0.26f))
                                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                                    .clickable {
                                        isScreenLocked = true
                                        showControls = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .testTag("embed_player_tap_to_lock_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LockOpen,
                                    contentDescription = "Tap to Lock",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Tap to Lock",
                                    color = Color.White.copy(alpha = 0.92f),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }

                            HalkaTransparentCenterControls(
                                isPlaying = isPlaying,
                                isFullscreen = true,
                                onRewind10s = rewind10s,
                                onTogglePlayPause = togglePlayPause,
                                onForward10s = forward10s,
                                modifier = Modifier.align(Alignment.Center)
                            )

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                                    .padding(horizontal = 18.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = formatDurationMs(currentPos),
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )

                                    SlimVideoSeekBar(
                                        value = if (duration > 0L) (currentPos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f,
                                        onValueChange = { fraction ->
                                            if (duration > 0L) {
                                                seekToMs((fraction * duration).toLong())
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    )

                                    Text(
                                        text = formatDurationMs(duration),
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        IconButton(
                                            onClick = togglePlayPause,
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                contentDescription = if (isPlaying) "Pause" else "Play",
                                                tint = Color.White,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = { latestOnEnded() },
                                            modifier = Modifier
                                                .size(34.dp)
                                                .testTag("embed_player_next_episode_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.SkipNext,
                                                contentDescription = "Next Episode",
                                                tint = Color.White,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                                    ) {
                                        // Fit
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { cycleResizeMode() }
                                                .padding(horizontal = 6.dp, vertical = 5.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AspectRatio,
                                                contentDescription = "Screen Fit",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = fitLabel,
                                                color = Color.White,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }

                                        // Language ([CC] Language -> opens two-column Audio & Subtitle overlay)
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    showControls = false
                                                    showAudioSubDialog = true
                                                }
                                                .padding(horizontal = 6.dp, vertical = 5.dp)
                                                .testTag("embed_player_language_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Subtitles,
                                                contentDescription = "Audio & Subtitles",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "Language",
                                                color = Color.White,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }

                                        // Playback Speed (1x -> opens Samir-style 0.05x Playback Speed modal)
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    showControls = false
                                                    showSpeedDialog = true
                                                }
                                                .padding(horizontal = 6.dp, vertical = 5.dp)
                                                .testTag("embed_player_speed_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Speed,
                                                contentDescription = "Playback Speed",
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = formatSpeedShort(playbackSpeed),
                                                color = Color.White,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }

                                        // Quality badge (720P)
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .padding(horizontal = 6.dp, vertical = 5.dp)
                                        ) {
                                            Text(
                                                text = "720P",
                                                color = Color.White,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }

                                        IconButton(
                                            onClick = onToggleFullscreen,
                                            modifier = Modifier
                                                .size(32.dp)
                                                .testTag("embed_player_fullscreen_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.FullscreenExit,
                                                contentDescription = "Exit Fullscreen",
                                                tint = Color.White,
                                                modifier = Modifier.size(21.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // In-Player Two-Column Audio & Subtitle Overlay for Embed Player
                AnimatedVisibility(
                    visible = showAudioSubDialog,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.78f))
                            .clickable { showAudioSubDialog = false }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxHeight()
                                .widthIn(max = 560.dp)
                                .align(Alignment.CenterEnd)
                                .clickable(enabled = false) {}
                                .padding(horizontal = 28.dp, vertical = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(28.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            ) {
                                Text(
                                    text = "Audio",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 12.dp)
                                )
                                val audioList = remember(availableAudioLanguages, preferredAudioLanguage) {
                                    availableAudioLanguages.filter { it.isNotBlank() }.distinct()
                                }
                                val activeAudio = remember(audioList, preferredAudioLanguage) {
                                    preferredAudioLanguage.ifBlank { audioList.firstOrNull().orEmpty() }
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (audioList.isEmpty()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.padding(vertical = 8.dp)
                                        ) {
                                            Text(
                                                text = "Multi-Audio",
                                                color = AnimeEmerald,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = "Selected",
                                                tint = AnimeEmerald,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else {
                                        audioList.forEach { label ->
                                            val isSelected = label.equals(activeAudio, ignoreCase = true)
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        latestOnSelectAudioLanguage(label)
                                                        showAudioSubDialog = false
                                                    }
                                                    .padding(vertical = 9.dp, horizontal = 4.dp)
                                            ) {
                                                Text(
                                                    text = label,
                                                    color = if (isSelected) AnimeEmerald else Color.White.copy(alpha = 0.88f),
                                                    fontSize = 14.sp,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                                )
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = "Selected",
                                                        tint = AnimeEmerald,
                                                        modifier = Modifier.size(17.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Subtitle",
                                        color = Color.White,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    IconButton(
                                        onClick = { showAudioSubDialog = false },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Close",
                                            tint = Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(vertical = 9.dp, horizontal = 4.dp)
                                ) {
                                    Text(
                                        text = "Embedded / Default",
                                        color = AnimeEmerald,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = AnimeEmerald,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Playback Speed Modal (shared Samir-style 0.05x speed dialog)
                if (showSpeedDialog) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.55f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { showSpeedDialog = false },
                        contentAlignment = Alignment.Center
                    ) {
                        SamirPlaybackSpeedCard(
                            playbackSpeed = playbackSpeed,
                            onApplySpeed = applySpeed,
                            onClose = { showSpeedDialog = false }
                        )
                    }
                }

                if (showServerDrawer && !isPipMode) {
                    PlayerServerDrawer(
                        streams = allStreams,
                        activeStreamIndex = activeStreamIndex,
                        onSelectStream = { idx ->
                            showServerDrawer = false
                            onSelectStream(idx)
                        },
                        onDismiss = { showServerDrawer = false }
                    )
                }

                if (showEpisodesDrawer && !isMovie && !isPipMode) {
                    PlayerEpisodesDrawer(
                        seasonsMap = seasonsMap,
                        browsingSeasonNum = browsingSeasonNum,
                        playingSeasonNum = playingSeasonNum,
                        playingEpIndex = playingEpIndex,
                        isLoadingSeason = isLoadingSeason,
                        onSelectSeason = onSelectSeason,
                        onSelectEpisode = onSelectEpisode,
                        onDismiss = { showEpisodesDrawer = false }
                    )
                }
            }
        }

        // Hidden Auto-Play Sniffing Curtain: keeps third-party player completely hidden while sniffing `.m3u8` or starting `<video>`
        if (showSniffingCurtain && !hasSniffed) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFA0B0B10)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    CircularProgressIndicator(
                        color = AnimeAccentTeal,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "Loading player…",
                        color = AnimeTextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        if (isPipMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(onClick = onExpandFromPip)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                ) {
                    IconButton(
                        onClick = onExpandFromPip,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Expand",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    IconButton(
                        onClick = onClosePip,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
}

private const val LUMI_WEB_ISOLATION_JS = """
(function() {
    try {
        window.open = function() { return null; };

        // Purge third-party player's cached resume timestamps (prevents jumping to stale 17:52!)
        if (!window.__lumiStorageCleaned) {
            window.__lumiStorageCleaned = true;
            try {
                var cleanStore = function(store) {
                    if (!store) return;
                    var toRemove = [];
                    for (var i = 0; i < store.length; i++) {
                        var k = store.key(i);
                        if (!k) continue;
                        var lk = k.toLowerCase();
                        var val = '';
                        try { val = String(store.getItem(k) || ''); } catch(e) {}
                        var isNumericPos = /^\d+(\.\d+)?$/.test(val.trim());
                        if (isNumericPos ||
                            lk.indexOf('time') !== -1 || lk.indexOf('pos') !== -1 ||
                            lk.indexOf('resume') !== -1 || lk.indexOf('progress') !== -1 ||
                            lk.indexOf('jw') !== -1 || lk.indexOf('player') !== -1 ||
                            lk.indexOf('video') !== -1 || lk.indexOf('watch') !== -1 ||
                            lk.indexOf('seek') !== -1 || lk.indexOf('last') !== -1 ||
                            lk.indexOf('abyss') !== -1 || lk.indexOf('hydrax') !== -1 ||
                            lk.indexOf('plyr') !== -1 || lk.indexOf('vjs') !== -1) {
                            toRemove.push(k);
                        }
                    }
                    for (var j = 0; j < toRemove.length; j++) {
                        try { store.removeItem(toRemove[j]); } catch(e) {}
                    }
                };
                cleanStore(window.localStorage);
                cleanStore(window.sessionStorage);
            } catch(e) {}
        }

        // IMPORTANT:
        // 1) NEVER force opaque background:#000 or z-index:2147483640 on <video>, because hosts like
        //    abysscdn/short.icu render video frames onto a <canvas> while keeping <video> hidden!
        // 2) Scope third-party UI hiding behind html.lumi-playing-active so splash Play buttons remain
        //    100% clickable for our native MotionEvent auto-tap until video playback actually starts!
        var style = document.getElementById('lumi-fit-style');
        if (!style && (document.head || document.documentElement)) {
            style = document.createElement('style');
            style.id = 'lumi-fit-style';
            style.innerHTML =
                'html, body { margin:0 !important; padding:0 !important; width:100vw !important; height:100vh !important; background:#000 !important; overflow:hidden !important; }' +
                'iframe { position:fixed !important; inset:0 !important; width:100vw !important; height:100vh !important; max-width:100vw !important; max-height:100vh !important; border:0 !important; margin:0 !important; padding:0 !important; }' +
                'video, canvas { object-fit:var(--lumi-fit, contain) !important; background:transparent !important; }' +
                'video::-webkit-media-controls, video::-webkit-media-controls-enclosure, video::-webkit-media-controls-panel, video::-webkit-media-controls-play-button, video::-webkit-media-controls-start-playback-button { display:none !important; opacity:0 !important; -webkit-appearance:none !important; }' +
                'html.lumi-playing-active .lumi-media-ancestor { opacity:1 !important; visibility:visible !important; }' +
                'html.lumi-playing-active .jw-controls:not(.lumi-media-ancestor), html.lumi-playing-active .jw-controlbar:not(.lumi-media-ancestor), html.lumi-playing-active .jw-display-icon-container:not(.lumi-media-ancestor), html.lumi-playing-active .jw-logo:not(.lumi-media-ancestor), html.lumi-playing-active .jw-title:not(.lumi-media-ancestor), html.lumi-playing-active .jw-nextup-container:not(.lumi-media-ancestor), html.lumi-playing-active .jw-preview:not(.lumi-media-ancestor), html.lumi-playing-active .jw-rightclick:not(.lumi-media-ancestor), html.lumi-playing-active .jw-settings-menu:not(.lumi-media-ancestor), html.lumi-playing-active .jw-floating-dismiss:not(.lumi-media-ancestor), html.lumi-playing-active .jw-controls-backdrop:not(.lumi-media-ancestor), ' +
                'html.lumi-playing-active .plyr__controls:not(.lumi-media-ancestor), html.lumi-playing-active .plyr__control--overlaid:not(.lumi-media-ancestor), html.lumi-playing-active .plyr__poster:not(.lumi-media-ancestor), ' +
                'html.lumi-playing-active .vjs-control-bar:not(.lumi-media-ancestor), html.lumi-playing-active .vjs-big-play-button:not(.lumi-media-ancestor), html.lumi-playing-active .vjs-loading-spinner:not(.lumi-media-ancestor), html.lumi-playing-active .vjs-poster:not(.lumi-media-ancestor), html.lumi-playing-active .vjs-modal-dialog:not(.lumi-media-ancestor), ' +
                'html.lumi-playing-active .art-bottom:not(.lumi-media-ancestor), html.lumi-playing-active .art-controls:not(.lumi-media-ancestor), html.lumi-playing-active .art-layer-play:not(.lumi-media-ancestor), html.lumi-playing-active .art-mask:not(.lumi-media-ancestor), html.lumi-playing-active .art-loading:not(.lumi-media-ancestor), ' +
                'html.lumi-playing-active .dplayer-controller:not(.lumi-media-ancestor), html.lumi-playing-active .dplayer-controller-mask:not(.lumi-media-ancestor), html.lumi-playing-active .dplayer-bezel:not(.lumi-media-ancestor), html.lumi-playing-active .dplayer-notice:not(.lumi-media-ancestor), ' +
                'html.lumi-playing-active .fp-controls:not(.lumi-media-ancestor), html.lumi-playing-active .fp-ui:not(.lumi-media-ancestor), html.lumi-playing-active .lumi-hidden-overlay { ' +
                'opacity:0 !important; visibility:hidden !important; pointer-events:none !important; }';
            (document.head || document.documentElement).appendChild(style);
        }

        function containsAnyMedia(node, mediaList) {
            for (var m = 0; m < mediaList.length; m++) {
                if (node === mediaList[m] || (node.contains && node.contains(mediaList[m]))) {
                    return true;
                }
            }
            return false;
        }

        function protectMediaAndHideThirdPartyUi(v) {
            try {
                if (!v) return;
                v.controls = false;
                v.removeAttribute('controls');

                var hasStarted = (!v.paused && v.readyState >= 2) ||
                    (isFinite(v.currentTime) && v.currentTime > 0.05) ||
                    (isFinite(v.duration) && v.duration > 1);
                if (!hasStarted) return;

                if (document.documentElement && !document.documentElement.classList.contains('lumi-playing-active')) {
                    document.documentElement.classList.add('lumi-playing-active');
                }

                var mediaList = [v];
                var canvases = document.querySelectorAll('canvas');
                for (var c = 0; c < canvases.length; c++) {
                    if (canvases[c].width > 40 || canvases[c].clientWidth > 40) {
                        mediaList.push(canvases[c]);
                    }
                }

                for (var m = 0; m < mediaList.length; m++) {
                    var cur = mediaList[m];
                    if (cur.classList) {
                        cur.classList.add('lumi-media-ancestor');
                        cur.classList.remove('lumi-hidden-overlay');
                    }
                    var guard = 0;
                    while (cur && cur !== document.documentElement && guard < 20) {
                        guard++;
                        var parent = cur.parentElement;
                        if (!parent) break;
                        if (parent !== document.body && parent !== document.documentElement) {
                            parent.classList.add('lumi-media-ancestor');
                            parent.classList.remove('lumi-hidden-overlay');
                        }
                        var kids = parent.children;
                        for (var i = 0; i < kids.length; i++) {
                            var sib = kids[i];
                            if (sib === cur) continue;
                            var tag = (sib.tagName || '').toUpperCase();
                            if (tag === 'VIDEO' || tag === 'CANVAS' || tag === 'SCRIPT' || tag === 'STYLE' || tag === 'LINK' || tag === 'META' || tag === 'HEAD' || tag === 'SOURCE' || tag === 'TRACK') {
                                continue;
                            }
                            if (!containsAnyMedia(sib, mediaList)) {
                                if (!sib.classList.contains('lumi-hidden-overlay')) {
                                    sib.classList.add('lumi-hidden-overlay');
                                }
                            }
                        }
                        cur = parent;
                    }
                }
            } catch(e) {}
        }

        function reportIfStream(u) {
            if (!u || typeof u !== 'string') return;
            var cleaned = u.trim().replace(/\\\//g, '/');
            if (cleaned.indexOf('//') === 0) cleaned = 'https:' + cleaned;
            var lower = cleaned.toLowerCase();
            if (lower.indexOf('http') === 0 &&
                (lower.indexOf('.m3u8') !== -1 || lower.indexOf('.mp4') !== -1 || lower.indexOf('master.txt') !== -1 || lower.indexOf('/hls/') !== -1 || lower.indexOf('index-v1-a1') !== -1) &&
                window.LumiSniffer) {
                window.LumiSniffer.onStreamFound(cleaned, location.href);
            }
        }

        function isSourcesApiUrl(u) {
            if (!u || typeof u !== 'string') return false;
            var l = u.toLowerCase();
            var clean = l.split('?')[0].split('#')[0];
            if (/\.(ts|m4s|m4v|m4a|mp4|webm|aac|mp3|ogg|key|png|jpe?g|webp|gif|svg|ico|woff2?|ttf|otf|css|js|vtt|srt|ass|ssa|wasm)$/.test(clean)) {
                return false;
            }
            if (l.indexOf('/seg-') !== -1 || l.indexOf('/chunk') !== -1 || l.indexOf('segment') !== -1) {
                return false;
            }
            return l.indexOf('getsources') !== -1 ||
                l.indexOf('/sources') !== -1 ||
                l.indexOf('ajax') !== -1 ||
                l.indexOf('embed') !== -1 ||
                l.indexOf('zoko') !== -1 ||
                l.indexOf('megacloud') !== -1 ||
                l.indexOf('playlist') !== -1 ||
                l.indexOf('stream') !== -1;
        }

        function extractStreamsFromPayload(txt) {
            try {
                if (!txt || typeof txt !== 'string' || txt.length > 500000) return;
                var unescaped = txt.replace(/\\\//g, '/');
                if (unescaped.indexOf('.m3u8') === -1 && unescaped.indexOf('master.txt') === -1 && unescaped.indexOf('/hls/') === -1) {
                    return;
                }
                var m = unescaped.match(/https?:\/\/[^"'\\\s<>]+?(?:\.m3u8|master\.txt|\/hls\/)[^"'\\\s<>]*/gi);
                if (m && m.length > 0) {
                    for (var i = 0; i < m.length; i++) {
                        reportIfStream(m[i]);
                    }
                }
            } catch(e) {}
        }

        var cachedVideoEl = null;
        function findActiveVideo() {
            try {
                if (cachedVideoEl && cachedVideoEl.isConnected) return cachedVideoEl;
                var v = document.querySelector('video');
                if (v) { cachedVideoEl = v; return v; }
                var frames = document.querySelectorAll('iframe');
                for (var j = 0; j < frames.length; j++) {
                    try {
                        var fd = frames[j].contentDocument || (frames[j].contentWindow && frames[j].contentWindow.document);
                        if (fd) {
                            var fv = fd.querySelector('video');
                            if (fv) { cachedVideoEl = fv; return fv; }
                        }
                    } catch(e) {}
                }
            } catch(e) {}
            return null;
        }

        function getJwPlayer() {
            try {
                if (typeof window.jwplayer === 'function') {
                    var jw = window.jwplayer();
                    if (jw && typeof jw.getState === 'function') return jw;
                }
            } catch(e) {}
            return null;
        }

        function clickSplashCenter() {
            try {
                var selectors = [
                    '.jw-icon-display', '.jw-display-icon-container',
                    '.plyr__control--overlaid', '.vjs-big-play-button',
                    '.art-icon-state', '.dplayer-play-icon',
                    'button[aria-label*="Play" i]', '.play-button', '.play-btn'
                ];
                for (var i = 0; i < selectors.length; i++) {
                    var btn = document.querySelector(selectors[i]);
                    if (btn && typeof btn.click === 'function') {
                        btn.click();
                        return;
                    }
                }
                var cx = Math.floor(window.innerWidth / 2);
                var cy = Math.floor(window.innerHeight / 2);
                var el = document.elementFromPoint(cx, cy);
                if (el && el !== document.body && el !== document.documentElement) {
                    if (typeof el.click === 'function') el.click();
                    try {
                        el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, clientX: cx, clientY: cy }));
                    } catch(e) {}
                }
            } catch(e) {}
        }

        function tryAutoPlay() {
            try {
                var jw = getJwPlayer();
                if (jw) {
                    var st = String(jw.getState() || '').toLowerCase();
                    if (st === 'idle' || st === 'paused') {
                        jw.play(true);
                    }
                }
                var v = findActiveVideo();
                if (v) {
                    protectMediaAndHideThirdPartyUi(v);
                    v.playsInline = true;
                    v.setAttribute('playsinline', '');
                    if (v.paused && !window.__lumiUserPaused) {
                        var p = v.play();
                        if (p && p.catch) p.catch(function(){});
                    }
                    if (!isFinite(v.duration) || v.duration <= 0) {
                        clickSplashCenter();
                    }
                } else {
                    clickSplashCenter();
                }
            } catch(e) {}
        }

        function postCmdToChildIframes(cmd, val) {
            try {
                var frames = document.querySelectorAll('iframe');
                for (var i = 0; i < frames.length; i++) {
                    if (frames[i].contentWindow) {
                        frames[i].contentWindow.postMessage({ __lumiCmd: cmd, __lumiVal: val }, '*');
                    }
                }
            } catch(e) {}
        }

        window.__lumiPlayer = {
            play: function() {
                window.__lumiUserPaused = false;
                postCmdToChildIframes('play');
                var jw = getJwPlayer();
                if (jw) { try { jw.play(true); return; } catch(e) {} }
                var v = findActiveVideo();
                if (v && isFinite(v.duration) && v.duration > 0) {
                    try { var p = v.play(); if (p && p.catch) p.catch(function(){}); return; } catch(e) {}
                }
                clickSplashCenter();
            },
            pause: function() {
                window.__lumiUserPaused = true;
                postCmdToChildIframes('pause');
                var jw = getJwPlayer();
                if (jw) { try { jw.pause(true); return; } catch(e) {} }
                var v = findActiveVideo();
                if (v) { try { v.pause(); } catch(e) {} }
            },
            togglePlay: function() {
                postCmdToChildIframes('togglePlay');
                var jw = getJwPlayer();
                if (jw) {
                    try {
                        var st = String(jw.getState() || '').toLowerCase();
                        if (st === 'playing') { window.__lumiUserPaused = true; jw.pause(true); }
                        else { window.__lumiUserPaused = false; jw.play(true); }
                        return;
                    } catch(e) {}
                }
                var v = findActiveVideo();
                if (v && isFinite(v.duration) && v.duration > 0) {
                    try {
                        if (v.paused) {
                            window.__lumiUserPaused = false;
                            var p = v.play(); if (p && p.catch) p.catch(function(){});
                        } else {
                            window.__lumiUserPaused = true;
                            v.pause();
                        }
                        return;
                    } catch(e) {}
                }
                clickSplashCenter();
            },
            seekToMs: function(ms) {
                postCmdToChildIframes('seekToMs', ms);
                var sec = Math.max(0, Number(ms || 0) / 1000.0);
                var jw = getJwPlayer();
                if (jw) { try { jw.seek(sec); return; } catch(e) {} }
                var v = findActiveVideo();
                if (v) { try { v.currentTime = sec; } catch(e) {} }
            },
            seekByMs: function(deltaMs) {
                postCmdToChildIframes('seekByMs', deltaMs);
                var deltaSec = Number(deltaMs || 0) / 1000.0;
                var jw = getJwPlayer();
                if (jw) {
                    try {
                        var cur = Number(jw.getPosition() || 0);
                        var dur = Number(jw.getDuration() || 0);
                        var next = Math.max(0, cur + deltaSec);
                        if (dur > 0) next = Math.min(dur, next);
                        jw.seek(next);
                        return;
                    } catch(e) {}
                }
                var v = findActiveVideo();
                if (v) {
                    try {
                        var c = Number(v.currentTime || 0);
                        var d = Number(v.duration || 0);
                        var n = Math.max(0, c + deltaSec);
                        if (isFinite(d) && d > 0) n = Math.min(d, n);
                        v.currentTime = n;
                    } catch(e) {}
                }
            },
            setSpeed: function(rate) {
                postCmdToChildIframes('setSpeed', rate);
                var r = Math.min(2.0, Math.max(0.25, Number(rate || 1.0)));
                var jw = getJwPlayer();
                if (jw && typeof jw.setPlaybackRate === 'function') {
                    try { jw.setPlaybackRate(r); } catch(e) {}
                }
                var v = findActiveVideo();
                if (v) { try { v.playbackRate = r; } catch(e) {} }
            },
            setFitMode: function(fitMode) {
                postCmdToChildIframes('setFitMode', fitMode);
                try {
                    document.documentElement.style.setProperty('--lumi-fit', fitMode || 'contain');
                    var v = findActiveVideo();
                    if (v) { v.style.objectFit = fitMode || 'contain'; }
                    var canvases = document.querySelectorAll('canvas');
                    for (var c = 0; c < canvases.length; c++) {
                        canvases[c].style.objectFit = fitMode || 'contain';
                    }
                } catch(e) {}
            }
        };

        if (!window.__lumiHooked) {
            window.__lumiHooked = true;
            window.__lumiUserPaused = false;
            window.__lumiAutoPlayAttempts = 0;

            window.addEventListener('message', function(ev) {
                try {
                    var d = ev && ev.data;
                    if (d && d.__lumiCmd && window.__lumiPlayer && typeof window.__lumiPlayer[d.__lumiCmd] === 'function') {
                        window.__lumiPlayer[d.__lumiCmd](d.__lumiVal);
                    }
                    if (d && typeof d === 'object' && window.LumiSniffer && window.LumiSniffer.onPlayerError) {
                        var evType = String(d.type || d.event || '').toLowerCase();
                        if (evType === 'error' || evType === 'not_found' || d.error === true || (typeof d.error === 'string' && d.error.length > 0)) {
                            window.LumiSniffer.onPlayerError(evType || String(d.error));
                        }
                    }
                } catch(e) {}
            });

            var origFetch = window.fetch;
            if (origFetch) {
                window.fetch = function(input, init) {
                    var reqUrl = '';
                    try {
                        reqUrl = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                        reportIfStream(reqUrl);
                    } catch(e) {}
                    var promise = origFetch.apply(this, arguments);
                    try {
                        if (promise && typeof promise.then === 'function' && isSourcesApiUrl(reqUrl)) {
                            promise.then(function(res) {
                                try {
                                    if (!res || !res.ok || typeof res.clone !== 'function') return;
                                    var ct = '';
                                    var cl = 0;
                                    try {
                                        if (res.headers && typeof res.headers.get === 'function') {
                                            ct = String(res.headers.get('content-type') || '').toLowerCase();
                                            cl = parseInt(res.headers.get('content-length') || '0', 10) || 0;
                                        }
                                    } catch(e) {}
                                    if (cl > 500000) return;
                                    if (ct && (
                                        ct.indexOf('video/') !== -1 ||
                                        ct.indexOf('audio/') !== -1 ||
                                        ct.indexOf('image/') !== -1 ||
                                        ct.indexOf('octet-stream') !== -1 ||
                                        ct.indexOf('font/') !== -1 ||
                                        ct.indexOf('wasm') !== -1
                                    )) {
                                        return;
                                    }
                                    if (ct &&
                                        ct.indexOf('json') === -1 &&
                                        ct.indexOf('text/') === -1 &&
                                        ct.indexOf('mpegurl') === -1 &&
                                        ct.indexOf('javascript') === -1
                                    ) {
                                        return;
                                    }
                                    res.clone().text().then(function(bodyText) {
                                        extractStreamsFromPayload(bodyText);
                                    }).catch(function(){});
                                } catch(e) {}
                            }).catch(function(){});
                        }
                    } catch(e) {}
                    return promise;
                };
            }
            var origOpen = XMLHttpRequest.prototype.open;
            if (origOpen) {
                XMLHttpRequest.prototype.open = function(method, url) {
                    try {
                        this.__lumiReqUrl = (typeof url === 'string') ? url : '';
                        reportIfStream(this.__lumiReqUrl);
                    } catch(e) {}
                    return origOpen.apply(this, arguments);
                };
            }
            var origSend = XMLHttpRequest.prototype.send;
            if (origSend) {
                XMLHttpRequest.prototype.send = function() {
                    try {
                        var xhr = this;
                        if (!xhr.__lumiLoadHooked) {
                            xhr.__lumiLoadHooked = true;
                            xhr.addEventListener('load', function() {
                                try {
                                    if (xhr.responseType && xhr.responseType !== 'text') return;
                                    var rUrl = xhr.responseURL || xhr.__lumiReqUrl || '';
                                    var ct = '';
                                    try { ct = String(xhr.getResponseHeader('content-type') || '').toLowerCase(); } catch(e) {}
                                    if (ct && (
                                        ct.indexOf('video/') !== -1 ||
                                        ct.indexOf('audio/') !== -1 ||
                                        ct.indexOf('image/') !== -1 ||
                                        ct.indexOf('octet-stream') !== -1
                                    )) {
                                        return;
                                    }
                                    var txt = xhr.responseText;
                                    if (!txt || txt.length > 500000) return;
                                    if (isSourcesApiUrl(rUrl) || txt.indexOf('.m3u8') !== -1 || txt.indexOf('master.txt') !== -1) {
                                        extractStreamsFromPayload(txt);
                                    }
                                } catch(e) {}
                            });
                        }
                    } catch(e) {}
                    return origSend.apply(this, arguments);
                };
            }

            if (window.__lumiInterval) {
                try { clearInterval(window.__lumiInterval); } catch(e) {}
            }
            window.__lumiInterval = setInterval(function() {
                try {
                    var v = findActiveVideo();
                    if (v) {
                        protectMediaAndHideThirdPartyUi(v);
                        var src = v.currentSrc || v.src;
                        reportIfStream(src);
                    }
                    var jw = getJwPlayer();
                    if (jw) {
                        if (jw.getPlaylistItem) {
                            var item = jw.getPlaylistItem();
                            if (item && item.file) reportIfStream(item.file);
                        }
                    }

                    if (window.__lumiAutoPlayAttempts < 12 && !window.__lumiUserPaused) {
                        window.__lumiAutoPlayAttempts++;
                        tryAutoPlay();
                    }

                    if (!v && window.__lumiAutoPlayAttempts >= 3 && window.LumiSniffer && window.LumiSniffer.onPlayerError && !window.__lumiDomErrSent) {
                        try {
                            var bodyTxt = String((document.body && document.body.innerText) || '').toLowerCase();
                            if (bodyTxt.length > 0 && bodyTxt.length < 600 && (
                                bodyTxt.indexOf('no sources') !== -1 ||
                                bodyTxt.indexOf('source not found') !== -1 ||
                                bodyTxt.indexOf('episode not found') !== -1 ||
                                bodyTxt.indexOf('dub not available') !== -1 ||
                                bodyTxt.indexOf('not available') !== -1 ||
                                bodyTxt.indexOf('video unavailable') !== -1 ||
                                bodyTxt.indexOf('no stream found') !== -1 ||
                                bodyTxt.indexOf('failed to load') !== -1
                            )) {
                                window.__lumiDomErrSent = true;
                                window.LumiSniffer.onPlayerError('dom-unavailable');
                            }
                        } catch(e) {}
                    }

                    if (window.LumiVideoBridge) {
                        if (v) {
                            var curMs = Math.round((isFinite(v.currentTime) ? v.currentTime : 0) * 1000);
                            var durMs = Math.round((isFinite(v.duration) && v.duration > 0 ? v.duration : 0) * 1000);
                            var playing = !v.paused && !v.ended && v.readyState >= 2;
                            var buffering = v.readyState < 3 && !v.paused && !v.ended;
                            var ended = !!v.ended;
                            if (playing || durMs > 0 || curMs > 0) {
                                if (jw && typeof jw.setControls === 'function') {
                                    try { jw.setControls(false); } catch(e) {}
                                }
                                window.LumiVideoBridge.onVideoState(curMs, durMs, playing, buffering, ended, true);
                            }
                        } else if (jw) {
                            var st = String(jw.getState() || '').toLowerCase();
                            var jCur = Math.round(Number(jw.getPosition() || 0) * 1000);
                            var jDur = Math.round(Number(jw.getDuration() || 0) * 1000);
                            if (st === 'playing' || jDur > 0 || jCur > 0) {
                                if (typeof jw.setControls === 'function') {
                                    try { jw.setControls(false); } catch(e) {}
                                }
                                window.LumiVideoBridge.onVideoState(jCur, jDur, st === 'playing', st === 'buffering', st === 'complete', true);
                            }
                        }
                    }
                } catch(e) {}
            }, 350);
        }

        tryAutoPlay();
    } catch(e) {}
})();
"""

// ==================== Controls Deck & Server Bar (Preserved UI) ====================

private val AnimeAccentTeal = AnimeEmerald
private val AnimeAccentPurple = Color(0xFF7C3AED)

@Composable
fun AnimePlayerDeck(
    detailState: AnimeDetailUiState,
    onOpenAudioPicker: () -> Unit,
    onOpenServerPicker: () -> Unit,
    isSaved: Boolean = false,
    onToggleSave: () -> Unit = {},
    onOpenDownloadSheet: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uniqueAudioTracks = remember(detailState.audioTracks) {
        detailState.audioTracks
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) && !it.equals("Audio", ignoreCase = true) }
            .distinctBy { it.lowercase(Locale.US) }
    }
    val activeAudio = detailState.selectedAudioTrack.ifBlank {
        uniqueAudioTracks.firstOrNull().orEmpty()
    }
    val trackCount = uniqueAudioTracks.size
    val rawServerLabel = detailState.activeStream?.label
        ?: if (detailState.isResolvingStream || detailState.isLoadingSeasons) "Loading..." else "Auto Server"
    val activeServerLabel = rawServerLabel
        .replace(Regex("""^(RareAnimes|AnimeSalt|WatchAnimeWorld)\s*[•\-:|]\s*""", RegexOption.IGNORE_CASE), "")
        .substringBefore("•")
        .replace(Regex("""\s*\([^)]*\)\s*$"""), "")
        .trim()
        .ifBlank { "Auto Server" }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Save / Bookmark toggle pill (strict monochrome liquid glass)
        AnimeGhostButton(
            onClick = onToggleSave,
            testTag = "anime_detail_save_btn"
        ) {
            Icon(
                imageVector = if (isSaved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                contentDescription = if (isSaved) "Saved" else "Save",
                tint = Color.White,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = if (isSaved) "Saved" else "Save",
                color = AnimeTextPrimary,
                fontSize = 12.5.sp,
                fontWeight = if (isSaved) FontWeight.Bold else FontWeight.SemiBold
            )
        }

        // MovieBox-style Multi-Episode Download pill
        AnimeGhostButton(
            onClick = onOpenDownloadSheet,
            testTag = "anime_detail_download_btn"
        ) {
            Icon(
                imageVector = Icons.Default.Download,
                contentDescription = "Download",
                tint = Color.White,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Download",
                color = AnimeTextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (trackCount > 0) {
            AnimeGhostButton(
                onClick = onOpenAudioPicker,
                testTag = "anime_audio_picker_btn"
            ) {
                Icon(
                    imageVector = Icons.Rounded.Headphones,
                    contentDescription = "Audio Track",
                    tint = AnimeEmerald,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Audio: ${activeAudio.ifBlank { "Default" }} ($trackCount)",
                    color = AnimeTextPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        AnimeGhostButton(
            onClick = onOpenServerPicker,
            testTag = "anime_server_picker_btn"
        ) {
            Icon(
                imageVector = Icons.Rounded.Language,
                contentDescription = "Server / Dub",
                tint = AnimeEmerald,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Server: $activeServerLabel",
                color = AnimeTextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun AnimeServerBar(
    detailState: AnimeDetailUiState,
    onSelectStream: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val streams = detailState.streams
    val fallbackLinks = detailState.fallbackExternalLinks
    val activeStreamIndex = detailState.activeStreamIndex
    if (streams.size <= 1 && fallbackLinks.isEmpty()) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "SERVER:",
            color = AnimeTextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )

        streams.forEachIndexed { idx, stream ->
            val isActive = idx == activeStreamIndex
            val label = stream.displayLabel(idx)
            val bgColor = if (isActive) {
                Brush.linearGradient(listOf(AnimeAccentPurple, Color(0xFF6D28D9)))
            } else {
                Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.04f), Color.White.copy(alpha = 0.04f))
                )
            }
            val borderColor = if (isActive) Color.Transparent else AnimeBorderSubtle

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(bgColor)
                    .border(1.dp, borderColor, RoundedCornerShape(50))
                    .clickable { onSelectStream(idx) }
                    .padding(horizontal = 13.dp, vertical = 6.dp)
                    .testTag("anime_server_pill_$idx")
            ) {
                Text(
                    text = label,
                    color = if (isActive) Color.White else AnimeTextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        fallbackLinks.forEachIndexed { idx, ext ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.04f))
                    .border(1.dp, AnimeBorderSubtle, RoundedCornerShape(50))
                    .clickable { openExternalUrlSafely(context, ext.url) }
                    .padding(horizontal = 13.dp, vertical = 6.dp)
                    .testTag("anime_ext_server_pill_$idx")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = ext.label.ifBlank { "External ${idx + 1}" },
                        color = AnimeTextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Icon(
                        imageVector = Icons.Default.OpenInNew,
                        contentDescription = "External",
                        tint = AnimeTextSecondary,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun AnimeGhostButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    testTag: String? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 13.dp, vertical = 7.dp),
    content: @Composable () -> Unit
) {
    val tagMod = if (testTag != null) Modifier.testTag(testTag) else Modifier
    Box(
        modifier = modifier
            .then(tagMod)
            .emeraldGlassSurface(
                shape = RoundedCornerShape(50),
                fillColor = if (enabled) GlassChipFill else Color(0x660D1813)
            )
            .liquidGlassTouchFeedback()
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            content()
        }
    }
}

fun openExternalUrlSafely(context: Context, url: String) {
    if (!isSafeHttpUrl(url)) return
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Throwable) {
    }
}

fun applyAnimeFullscreenMode(activity: Activity?, fullscreen: Boolean) {
    if (activity == null) return
    val window = activity.window ?: return
    val controller = WindowInsetsControllerCompat(window, window.decorView)
    if (fullscreen) {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    } else {
        controller.show(WindowInsetsCompat.Type.systemBars())
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
}

fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

private fun destroyLumiWebViewSafely(wv: WebView?) {
    if (wv == null || wv.tag == "LUMI_WEBVIEW_DESTROYED") return
    wv.tag = "LUMI_WEBVIEW_DESTROYED"
    runCatching {
        wv.stopLoading()
        wv.onPause()
        wv.removeJavascriptInterface("LumiSniffer")
        wv.removeJavascriptInterface("LumiVideoBridge")
        wv.webViewClient = WebViewClient()
        wv.webChromeClient = null
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.removeAllViews()
        wv.destroy()
    }
}

