package com.movime.hub.data.providers

import com.movime.hub.MovimeHubApp
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Resolves streams across **all** synced embedded scripts concurrently in parallel
 * (`async`/`awaitAll` on `Dispatchers.IO`, bounded by a semaphore to keep memory and CPU
 * smooth on mobile devices). Streams incremental results via [onPartialStreamsReady]
 * (and [onFirstStreamReady]) as each provider finishes so the Play Source sheet populates
 * immediately instead of waiting on slow/dead providers.
 */
object JsStreamResolver {

    const val PER_PROVIDER_TIMEOUT_MS = 8_500L
    const val MOVIEBOX_TIMEOUT_MS = 11_000L
    private const val MAX_CONCURRENT_JS_VMS = 4

    suspend fun resolveInParallel(
        queryTitle: String,
        seasonNumber: Int,
        episodeNumber: Int,
        isMovie: Boolean,
        isWebSeries: Boolean = false,
        altTitles: List<String> = emptyList(),
        expectedYear: String = "",
        expectedRuntimeMin: Int = 0,
        imdbId: String = "",
        tmdbId: String = "",
        expectedIsAnimation: Boolean = false,
        onFirstStreamReady: ((List<AnimeStream>) -> Unit)? = null,
        onPartialStreamsReady: ((List<AnimeStream>) -> Unit)? = null
    ): List<AnimeStream> = withContext(Dispatchers.IO) {
        val ctx = MovimeHubApp.appContext ?: return@withContext emptyList()
        val manager = JsProviderManager.getInstance(ctx)
        var allProviders = manager.getActiveProviders(null)
        if (allProviders.isEmpty()) {
            withTimeoutOrNull(7_000L) { manager.syncNow(force = false) }
            allProviders = manager.getActiveProviders(null)
        }
        if (allProviders.isEmpty()) return@withContext emptyList()

        // Order preferred providers first when acquiring VM permits, while executing concurrently
        val orderedProviders = allProviders.sortedBy { loaded ->
            val id = loaded.entry.id.lowercase()
            when {
                isMovie || isWebSeries -> when (id) {
                    "movieboxwatch" -> 0
                    "hdhub4u" -> 1
                    "moviesdrive" -> 2
                    "hdplay4u" -> 3
                    "4khdhub" -> 4
                    "pvrplay" -> 5
                    else -> 10
                }
                else -> when (id) {
                    "animesky" -> 0
                    "animesalt" -> 1
                    "movieboxwatch" -> 2
                    "watchanimeworld" -> 3
                    "anikoto" -> 4
                    else -> 10
                }
            }
        }

        val firstDelivered = AtomicBoolean(false)
        val collectorMutex = Mutex()
        val vmSemaphore = Semaphore(MAX_CONCURRENT_JS_VMS)
        val collected = mutableListOf<AnimeStream>()

        val nestedResults = coroutineScope {
            orderedProviders.map { loaded ->
                async(Dispatchers.IO) {
                    vmSemaphore.withPermit {
                        val timeoutMs = if (loaded.entry.id.equals("movieboxwatch", ignoreCase = true)) {
                            MOVIEBOX_TIMEOUT_MS
                        } else {
                            PER_PROVIDER_TIMEOUT_MS
                        }
                        val resolved = try {
                            withTimeoutOrNull(timeoutMs) {
                                JsProviderRuntime.searchAndResolveStreams(
                                    loaded = loaded,
                                    queryTitle = queryTitle,
                                    seasonNumber = seasonNumber,
                                    episodeNumber = episodeNumber,
                                    isMovie = isMovie,
                                    altTitles = altTitles,
                                    expectedYear = expectedYear,
                                    expectedRuntimeMin = expectedRuntimeMin,
                                    imdbId = imdbId,
                                    tmdbId = tmdbId,
                                    expectedIsAnimation = expectedIsAnimation
                                )
                            }.orEmpty()
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            emptyList()
                        }

                        val valid = resolved.filter { it.url.isNotBlank() || it.offlineDownloadId.isNotBlank() }
                        if (valid.isNotEmpty()) {
                            val snapshot = collectorMutex.withLock {
                                collected.addAll(valid)
                                sortStreamsByBestPriority(collected.distinctBy { it.url.trimEnd('/') })
                            }
                            if (valid.any { it.kind != AnimeStreamKind.EMBED } && firstDelivered.compareAndSet(false, true)) {
                                onFirstStreamReady?.invoke(snapshot)
                            }
                            onPartialStreamsReady?.invoke(snapshot)
                        }
                        valid
                    }
                }
            }.awaitAll()
        }

        sortStreamsByBestPriority(
            nestedResults.flatten()
                .filter { it.url.isNotBlank() || it.offlineDownloadId.isNotBlank() }
                .distinctBy { it.url.trimEnd('/') }
        )
    }

    internal fun sortStreamsByBestPriority(streams: List<AnimeStream>): List<AnimeStream> {
        return streams.sortedWith(
            compareByDescending<AnimeStream> { it.offlineDownloadId.isNotBlank() }
                .thenByDescending { it.url.isNotBlank() && it.kind != AnimeStreamKind.EMBED }
                .thenByDescending { st -> bestPriorityTier(st) }
                .thenByDescending { st -> resolutionScore(st) }
                .thenByDescending { st ->
                    val hasHindi = hasHindiAudio(st)
                    val isMulti = st.langs.size >= 2 || st.label.contains("multi", ignoreCase = true)
                    val isTamilOnly = st.langs.size == 1 && st.langs.first().equals("tamil", ignoreCase = true)
                    when {
                        hasHindi && isMulti -> 5
                        hasHindi -> 4
                        isMulti -> 3
                        isTamilOnly -> 0
                        else -> 2
                    }
                }
                .thenByDescending { it.subtitles.size }
                .thenByDescending { if (it.kind == AnimeStreamKind.HLS || it.kind == AnimeStreamKind.VIDEO) 1 else 0 }
        )
    }

    private fun bestPriorityTier(st: AnimeStream): Int {
        if (st.url.isBlank() && st.offlineDownloadId.isBlank()) return 0
        val isHd = resolutionScore(st) >= 720
        val isHindi = hasHindiAudio(st)
        return when {
            isHindi && isHd -> 3 // 1. Hindi Dubbed + 1080p / 720p
            isHd -> 2            // 2. 1080p / 720p (any audio)
            else -> 1            // 3. Any other valid playable URL
        }
    }

    private fun hasHindiAudio(st: AnimeStream): Boolean {
        return st.langs.any { it.contains("hindi", ignoreCase = true) } ||
            st.label.contains("hindi", ignoreCase = true) ||
            st.qualityVariants.any { it.language.contains("hindi", ignoreCase = true) }
    }

    private fun resolutionScore(st: AnimeStream): Int {
        val text = buildString {
            append(st.qualityLabel).append(' ')
            append(st.label).append(' ')
            st.qualityVariants.forEach { append(it.label).append(' ') }
        }.lowercase()
        return when {
            text.contains("2160") || text.contains("4k") -> 2160
            text.contains("1440") || text.contains("2k") -> 1440
            text.contains("1080") -> 1080
            text.contains("720") -> 720
            text.contains("480") -> 480
            text.contains("360") -> 360
            else -> 0
        }
    }
}
