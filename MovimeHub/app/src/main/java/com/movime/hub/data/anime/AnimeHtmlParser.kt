package com.movime.hub.data.anime

import android.net.Uri
import com.movime.hub.model.AnimeCatalogItem
import com.movime.hub.model.AnimeSeason
import com.movime.hub.model.AnimeStream

/**
 * Clean stub for AnimeHtmlParser.
 * Old broken HTML scraping, season/episode tree-walk parsers, and embed extractors have been removed.
 */
object AnimeHtmlParser {

    fun extractHost(baseUrl: String): String {
        return try {
            Uri.parse(baseUrl).host.orEmpty().removePrefix("www.")
        } catch (_: Throwable) {
            ""
        }
    }

    fun parseCatalogHtml(
        @Suppress("unused") html: String,
        @Suppress("unused") baseUrl: String
    ): List<AnimeCatalogItem> = emptyList()

    fun parseSeasonsAndEpisodesFromHtml(
        @Suppress("unused") html: String,
        @Suppress("unused") postUrl: String,
        @Suppress("unused") baseUrl: String,
        @Suppress("unused") defaultSeasonNum: Int = 1,
        @Suppress("unused") isMovie: Boolean = false,
        @Suppress("unused") activeCleanTitle: String = "",
        @Suppress("unused") activeRawPostTitle: String = ""
    ): Map<Int, AnimeSeason> = emptyMap()

    suspend fun extractEmbedsFromHtml(
        @Suppress("unused") html: String,
        @Suppress("unused") baseUrl: String,
        @Suppress("unused") contextHint: String = "",
        @Suppress("unused") activeRawPostTitle: String = "",
        @Suppress("unused") dooAjaxFetcher: suspend (post: String, nume: String, type: String) -> String? = { _, _, _ -> null }
    ): List<AnimeStream> = emptyList()

    fun findInnerWatchLink(
        @Suppress("unused") html: String,
        @Suppress("unused") baseUrl: String
    ): Pair<String, String>? = null
}
