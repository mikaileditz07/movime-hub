package com.movime.hub.ui.anime

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.ViewGroup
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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.movime.hub.data.anime.AnimeDownloadController
import com.movime.hub.data.anime.AnimeStreamResolver
import com.movime.hub.data.anime.SniffedVideoStream
import com.movime.hub.model.AnimeDetailUiState
import com.movime.hub.model.AnimeEpisodeServer
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.isSafeHttpUrl
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.emeraldGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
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

@OptIn(UnstableApi::class)
private class Ipv4OkHttpDataSource(
    private val client: OkHttpClient,
    private val userAgent: String,
    private val defaultHeaders: Map<String, String>
) : BaseDataSource(true) {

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

        val profiles = buildList {
            add(LinkedHashMap(baseMerged))
            if (baseMerged.containsKey("Cookie")) {
                add(LinkedHashMap(baseMerged).apply { remove("Cookie") })
            }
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
                if ((resp.code == 403 || resp.code == 401) && idx < profiles.lastIndex) {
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

@Composable
fun AnimePlayerStage(
    detailState: AnimeDetailUiState,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onEpisodeEnded: () -> Unit,
    onPositionChanged: (Long) -> Unit = {},
    onProgressUpdated: (Long, Long) -> Unit = { _, _ -> },
    onSelectStream: (Int) -> Unit = {},
    onSelectAudioTrack: (String) -> Unit = {},
    onEmbeddedAudioTracksChanged: (List<String>, String) -> Unit = { _, _ -> },
    onRescueWithHiAnime: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val activeStream = detailState.activeStream
    var sniffedStream by remember(activeStream?.url, activeStream?.offlineDownloadId) { mutableStateOf<SniffedVideoStream?>(null) }
    var forceWebPlayer by remember(activeStream?.url, activeStream?.offlineDownloadId) { mutableStateOf(false) }
    var disableWebSniffer by remember(activeStream?.url, activeStream?.offlineDownloadId) { mutableStateOf(false) }
    var backupUrlIndex by remember(activeStream?.url, activeStream?.offlineDownloadId) { mutableIntStateOf(-1) }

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
                embeddedAudioLanguages = activeStream.langs
            )
        } else {
            null
        }
    }

    val stageModifier = if (isFullscreen) {
        modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(0.dp))
            .background(Color.Black)
    } else {
        modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(0.dp))
            .background(Color.Black)
    }

    Box(
        modifier = stageModifier.testTag("anime_player_stage"),
        contentAlignment = Alignment.Center
    ) {
        if (detailState.backdropUrl.isNotBlank() && activeStream == null) {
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
                    modifier = Modifier.padding(20.dp)
                ) {
                    CircularProgressIndicator(
                        color = AnimeAccentTeal,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(38.dp)
                    )
                    Text(
                        text = detailState.playerStatusMessage,
                        color = AnimeTextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center
                    )
                }
            }

            effectiveDirectStream != null -> {
                val fullEpisodeTitle = remember(detailState.cleanTitle, detailState.nowPlayingLabel) {
                    if (detailState.cleanTitle.isNotBlank() &&
                        !detailState.nowPlayingLabel.startsWith(detailState.cleanTitle, ignoreCase = true)
                    ) {
                        "${detailState.cleanTitle} • ${detailState.nowPlayingLabel}"
                    } else {
                        detailState.nowPlayingLabel.ifBlank { detailState.cleanTitle }
                    }
                }
                key(effectiveDirectStream.offlineDownloadId.ifBlank { effectiveDirectStream.url }) {
                    LumiNativeProVideoPlayer(
                        stream = effectiveDirectStream,
                        title = fullEpisodeTitle,
                        isFullscreen = isFullscreen,
                        resumePositionMs = detailState.savedPlaybackPositionMs,
                        resumeToken = detailState.resumePositionToken,
                        preferredAudioLanguage = detailState.userPreferredAudioLanguage.ifBlank { detailState.selectedAudioTrack },
                        availableAudioLanguages = detailState.audioTracks,
                        onToggleFullscreen = onToggleFullscreen,
                        onEpisodeEnded = onEpisodeEnded,
                        onPositionChanged = onPositionChanged,
                        onProgressUpdated = onProgressUpdated,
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
                val fullEpisodeTitle = remember(detailState.cleanTitle, detailState.nowPlayingLabel) {
                    if (detailState.cleanTitle.isNotBlank() &&
                        !detailState.nowPlayingLabel.startsWith(detailState.cleanTitle, ignoreCase = true)
                    ) {
                        "${detailState.cleanTitle} • ${detailState.nowPlayingLabel}"
                    } else {
                        detailState.nowPlayingLabel.ifBlank { detailState.cleanTitle }
                    }
                }
                val activeBackupUrl = activeStream.backupEmbedUrls.getOrNull(backupUrlIndex)
                val webTargetUrl = activeBackupUrl?.takeIf { it.isNotBlank() }
                    ?: activeStream.embedPageUrl.ifBlank { activeStream.url }
                val isAllowedEmbed = isSafeHttpUrl(webTargetUrl) &&
                    !AnimeStreamResolver.isBlockedLandingPageUrl(webTargetUrl)
                if (isAllowedEmbed) {
                    key(webTargetUrl, forceWebPlayer, disableWebSniffer, backupUrlIndex) {
                        LumiSnifferWebPlayer(
                            embedUrl = webTargetUrl,
                            refererUrl = activeStream.refererUrl,
                            streamHeaders = activeStream.headers,
                            title = fullEpisodeTitle,
                            resumePositionMs = detailState.savedPlaybackPositionMs,
                            preferredAudioLanguage = detailState.userPreferredAudioLanguage.ifBlank { detailState.selectedAudioTrack },
                            availableAudioLanguages = detailState.audioTracks,
                            enableSniffing = !disableWebSniffer,
                            isFullscreen = isFullscreen,
                            onToggleFullscreen = onToggleFullscreen,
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
                        message = "Direct stream unavailable on this host. Try another server below.",
                        fallbackLinks = detailState.fallbackExternalLinks
                    )
                }
            }

            else -> {
                AnimePlayerPlaceholderMessage(
                    message = detailState.playerStatusMessage,
                    fallbackLinks = detailState.fallbackExternalLinks
                )
            }
        }
    }
}

@Composable
private fun AnimePlayerPlaceholderMessage(
    message: String,
    fallbackLinks: List<AnimeEpisodeServer>
) {
    val context = LocalContext.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)
    ) {
        Text(
            text = message,
            color = AnimeTextSecondary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        )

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

@OptIn(UnstableApi::class)
@Composable
private fun LumiNativeProVideoPlayer(
    stream: SniffedVideoStream,
    title: String,
    isFullscreen: Boolean,
    resumePositionMs: Long,
    resumeToken: Long,
    preferredAudioLanguage: String,
    availableAudioLanguages: List<String> = emptyList(),
    onToggleFullscreen: () -> Unit,
    onEpisodeEnded: () -> Unit,
    onPositionChanged: (Long) -> Unit,
    onProgressUpdated: (Long, Long) -> Unit = { _, _ -> },
    onSelectAudioLanguage: (String) -> Unit = {},
    onEmbeddedAudioTracksChanged: (List<String>, String) -> Unit = { _, _ -> },
    onStreamErrorOrTimeout: () -> Unit
) {
    val context = LocalContext.current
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
    var resizeMode by remember { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var seekAnimText by remember { mutableStateOf<String?>(null) }

    var showSpeedDialog by remember { mutableStateOf(false) }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showAudioSubDialog by remember { mutableStateOf(false) }
    var isSubtitleDisabled by remember { mutableStateOf(false) }
    var isAutoQualitySelected by remember { mutableStateOf(true) }

    var activeGestureType by remember { mutableStateOf(GestureIndicatorType.NONE) }
    var gestureLevel by remember { mutableFloatStateOf(0.5f) }
    var gestureReleaseToken by remember { mutableLongStateOf(0L) }

    var videoQualities by remember { mutableStateOf<List<PlayerTrackOption>>(emptyList()) }
    var audioTracks by remember { mutableStateOf<List<PlayerTrackOption>>(emptyList()) }
    var subtitleTracks by remember { mutableStateOf<List<PlayerTrackOption>>(emptyList()) }
    var currentTracksSnapshot by remember { mutableStateOf<Tracks?>(null) }
    var appliedResumeToken by remember { mutableLongStateOf(-1L) }

    LaunchedEffect(isFullscreen) {
        if (!isFullscreen) {
            isScreenLocked = false
            showAudioSubDialog = false
            showQualityDialog = false
        }
    }

    LaunchedEffect(gestureReleaseToken) {
        if (gestureReleaseToken > 0L) {
            delay(900L)
            activeGestureType = GestureIndicatorType.NONE
        }
    }

    val exoPlayer = remember(stream.offlineDownloadId, stream.url) {
        val downloadController = AnimeDownloadController.getInstance(context)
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
                putAll(stream.headers)
                val cookieMgr = runCatching { CookieManager.getInstance() }.getOrNull()
                if (cookieMgr != null && !containsKey("Cookie")) {
                    val streamCookie = runCatching { cookieMgr.getCookie(stream.url) }.getOrNull().orEmpty()
                    val sameHostAsRef = runCatching {
                        val sHost = Uri.parse(stream.url).host.orEmpty()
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

            val lowerUrl = stream.url.lowercase(Locale.US)
            val isHlsUrl = stream.isHls ||
                lowerUrl.contains(".m3u8") ||
                lowerUrl.contains("m3u8") ||
                lowerUrl.contains("master.txt") ||
                lowerUrl.contains("/hls/") ||
                lowerUrl.contains("/manifest")

            mediaItem = MediaItem.Builder()
                .setUri(Uri.parse(stream.url))
                .apply {
                    if (isHlsUrl) {
                        setMimeType(MimeTypes.APPLICATION_M3U8)
                    }
                }
                .build()
        }

        val animeAudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val smoothLoadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 50_000, 1_500, 3_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        ExoPlayer.Builder(context)
            .setLoadControl(smoothLoadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(dataSourceFactory))
            .setAudioAttributes(animeAudioAttributes, true)
            .build().apply {
                setMediaItem(mediaItem)
                if (resumePositionMs > 500L) {
                    seekTo(resumePositionMs)
                }
                prepare()
                playWhenReady = true
            }
    }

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

    LaunchedEffect(exoPlayer, resumeToken) {
        if (resumeToken != appliedResumeToken && resumePositionMs > 500L) {
            appliedResumeToken = resumeToken
            if (kotlin.math.abs(exoPlayer.currentPosition - resumePositionMs) > 1200L) {
                exoPlayer.seekTo(resumePositionMs)
            }
        }
    }

    var exoErrorRetryCount by remember(stream.url) { mutableIntStateOf(0) }

    LaunchedEffect(currentTracksSnapshot, preferredAudioLanguage) {
        val tracks = currentTracksSnapshot ?: return@LaunchedEffect
        applyAudioTrackSelection(exoPlayer, tracks, preferredAudioLanguage)
    }

    LaunchedEffect(exoPlayer) {
        delay(20_000L)
        val hasLoadedManifestOrTracks = currentTracksSnapshot != null ||
            audioTracks.isNotEmpty() ||
            videoQualities.isNotEmpty() ||
            exoPlayer.bufferedPosition > 0L
        if (!hasRenderedFirstFrame && !hasLoadedManifestOrTracks && isBuffering && exoPlayer.currentPosition < 500L) {
            latestOnStreamError()
        }
    }

    LaunchedEffect(exoPlayer) {
        while (true) {
            currentPos = exoPlayer.currentPosition.coerceAtLeast(0L)
            duration = exoPlayer.duration.coerceAtLeast(0L)
            isPlaying = exoPlayer.isPlaying
            if (currentPos > 0L) {
                hasRenderedFirstFrame = true
                latestOnPositionChanged(currentPos)
                latestOnProgressUpdated(currentPos, duration)
            }
            delay(500L)
        }
    }

    LaunchedEffect(showControls, isPlaying, showSpeedDialog, showQualityDialog, showAudioSubDialog) {
        if (showControls && isPlaying && !showSpeedDialog && !showQualityDialog && !showAudioSubDialog) {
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
                    latestOnEnded()
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) hasRenderedFirstFrame = true
            }

            override fun onPlayerError(error: PlaybackException) {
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
                                if (format.height > 0) {
                                    vList.add(
                                        PlayerTrackOption(
                                            label = "${format.height}P",
                                            groupIndex = gIndex,
                                            trackIndex = i,
                                            isSelected = group.isTrackSelected(i),
                                            height = format.height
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
                videoQualities = vList.distinctBy { it.height }.sortedByDescending { it.height }
                audioTracks = aList
                subtitleTracks = sList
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

    val activeQualityButtonText = remember(videoQualities, isAutoQualitySelected) {
        videoQualities.firstOrNull { it.isSelected }?.label
            ?: videoQualities.firstOrNull()?.label
            ?: "Auto"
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
            .pointerInput(isFullscreen, isScreenLocked, showSpeedDialog, showQualityDialog, showAudioSubDialog) {
                detectTapGestures(
                    onTap = {
                        when {
                            showAudioSubDialog -> showAudioSubDialog = false
                            showQualityDialog -> showQualityDialog = false
                            showSpeedDialog -> showSpeedDialog = false
                            else -> showControls = !showControls
                        }
                    },
                    onDoubleTap = { offset ->
                        if (isScreenLocked || showAudioSubDialog || showQualityDialog || showSpeedDialog) {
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
            .pointerInput(isFullscreen, isScreenLocked, showSpeedDialog, showQualityDialog, showAudioSubDialog) {
                if (!isFullscreen || isScreenLocked || showSpeedDialog || showQualityDialog || showAudioSubDialog) {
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
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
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
                view.resizeMode = resizeMode
            },
            modifier = Modifier.fillMaxSize()
        )

        if (isBuffering) {
            CircularProgressIndicator(
                color = AnimeEmerald,
                strokeWidth = 3.dp,
                modifier = Modifier
                    .size(42.dp)
                    .align(Alignment.Center)
            )
        }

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
            visible = showControls && !showSpeedDialog && !showQualityDialog && !showAudioSubDialog,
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
                            onClick = onToggleFullscreen,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Exit Fullscreen",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = title,
                            color = Color.White,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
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
                                        .testTag("player_language_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Subtitles,
                                        contentDescription = "Audio & Subtitles",
                                        tint = Color.White,
