package com.movime.hub.data.providers

import com.movime.hub.MovimeHubApp
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Resolves streams in parallel across active embedded scripts with a strict per-provider
 * timeout (7 seconds). Fires [onFirstStreamReady] immediately when the first direct
 * `.m3u8`/`.mp4` stream returns so ExoPlayer can start playback without waiting for slower peers.
 */
object JsStreamResolver {

    const val PER_PROVIDER_TIMEOUT_MS = 12_000L
    const val MOVIEBOX_TIMEOUT_MS = 15_000L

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
        onFirstStreamReady: ((List<AnimeStream>) -> Unit)? = null
    ): List<AnimeStream> = withContext(Dispatchers.IO) {
        val ctx = MovimeHubApp.appContext ?: return@withContext emptyList()
        val manager = JsProviderManager.getInstance(ctx)
        var allProviders = manager.getActiveProviders(null)
        if (allProviders.isEmpty()) {
            withTimeoutOrNull(7_000L) { manager.syncNow(force = false) }
            allProviders = manager.getActiveProviders(null)
        }
        if (allProviders.isEmpty()) return@withContext emptyList()

        val typeFilter = if (isMovie || isWebSeries) "movie" else "anime"
        val typedProviders = manager.getActiveProviders(typeFilter)
        val primaryProviders = buildList {
            if (isMovie || isWebSeries) {
                allProviders.firstOrNull { it.entry.id.equals("movieboxwatch", ignoreCase = true) }?.let { add(it) }
                typedProviders.forEach { p -> if (none { it.entry.id == p.entry.id }) add(p) }
            } else {
                allProviders.firstOrNull { it.entry.id.equals("animesky", ignoreCase = true) }?.let { add(it) }
                allProviders.firstOrNull { it.entry.id.equals("animesalt", ignoreCase = true) }?.let { add(it) }
                allProviders.firstOrNull { it.entry.id.equals("movieboxwatch", ignoreCase = true) }?.let { add(it) }
                typedProviders.forEach { p -> if (none { it.entry.id == p.entry.id }) add(p) }
            }
            if (isEmpty()) addAll(allProviders)
        }

        val firstDelivered = AtomicBoolean(false)

        suspend fun runBatch(batch: List<JsLoadedProvider>): List<AnimeStream> {
            if (batch.isEmpty()) return emptyList()
            val nested = coroutineScope {
                batch.map { loaded ->
                    async {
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

                        val hasDirect = resolved.any { it.kind != AnimeStreamKind.EMBED }
                        if (hasDirect && firstDelivered.compareAndSet(false, true)) {
                            onFirstStreamReady?.invoke(sortStreamsByHindiPriority(resolved))
                        }
                        resolved
                    }
                }.awaitAll()
            }
            return nested.flatten()
        }

        val primaryStreams = runBatch(primaryProviders)
        val hasPrimaryDirect = primaryStreams.any { it.kind != AnimeStreamKind.EMBED }
        val fallbackStreams = if (!hasPrimaryDirect) {
            val primaryIds = primaryProviders.map { it.entry.id.lowercase() }.toSet()
            val remainingProviders = allProviders.filter { it.entry.id.lowercase() !in primaryIds }
            runBatch(remainingProviders)
        } else {
            emptyList()
        }

        sortStreamsByHindiPriority(
            (primaryStreams + fallbackStreams)
                .distinctBy { it.url.trimEnd('/') }
        )
    }

    private fun sortStreamsByHindiPriority(streams: List<AnimeStream>): List<AnimeStream> {
        return streams.sortedWith(
            compareByDescending<AnimeStream> { it.kind != AnimeStreamKind.EMBED }
                .thenByDescending { st ->
                    val hasHindi = st.langs.any { it.contains("hindi", ignoreCase = true) } ||
                        st.label.contains("hindi", ignoreCase = true)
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
                .thenByDescending { it.sourceName.contains("moviebox", ignoreCase = true) }
                .thenByDescending { it.subtitles.size }
                .thenByDescending { if (it.kind == AnimeStreamKind.HLS) 1 else 0 }
        )
    }
}
