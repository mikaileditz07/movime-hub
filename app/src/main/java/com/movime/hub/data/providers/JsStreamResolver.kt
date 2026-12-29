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

    const val PER_PROVIDER_TIMEOUT_MS = 7_000L

    suspend fun resolveInParallel(
        queryTitle: String,
        seasonNumber: Int,
        episodeNumber: Int,
        isMovie: Boolean,
        isWebSeries: Boolean = false,
        altTitles: List<String> = emptyList(),
        onFirstStreamReady: ((List<AnimeStream>) -> Unit)? = null
    ): List<AnimeStream> = withContext(Dispatchers.IO) {
        val ctx = MovimeHubApp.appContext ?: return@withContext emptyList()
        val manager = JsProviderManager.getInstance(ctx)
        val typeFilter = if (isMovie || isWebSeries) "movie" else "anime"
        val providers = manager.getActiveProviders(typeFilter)
            .ifEmpty { manager.getActiveProviders(null) }
        if (providers.isEmpty()) return@withContext emptyList()

        val firstDelivered = AtomicBoolean(false)

        val batches = coroutineScope {
            providers.map { loaded ->
                async {
                    val resolved = try {
                        withTimeoutOrNull(PER_PROVIDER_TIMEOUT_MS) {
                            JsProviderRuntime.searchAndResolveStreams(
                                loaded = loaded,
                                queryTitle = queryTitle,
                                seasonNumber = seasonNumber,
                                episodeNumber = episodeNumber,
                                isMovie = isMovie,
                                altTitles = altTitles
                            )
                        }.orEmpty()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        emptyList()
                    }

                    if (resolved.any { it.kind != AnimeStreamKind.EMBED } &&
                        firstDelivered.compareAndSet(false, true)
                    ) {
                        onFirstStreamReady?.invoke(resolved)
                    }
                    resolved
                }
            }.awaitAll()
        }

        batches
            .flatten()
            .distinctBy { it.url.trimEnd('/') }
    }
}
