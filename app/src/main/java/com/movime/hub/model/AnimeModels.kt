package com.movime.hub.model

import android.net.Uri
import java.util.Locale

data class AnimeCharacterCast(
    val characterName: String,
    val role: String = "",
    val characterImageUrl: String = "",
    val voiceActorName: String = "",
    val voiceActorImageUrl: String = ""
)

data class AnimeMeta(
    val anilistId: Int = 0,
    val malId: Int = 0,
    val episodeCount: Int = 0,
    val format: String = "TV",
    val score: String = "",
    val year: String = "",
    val runtimeMinutes: Int = 0,
    val imdbId: String = "",
    val genres: List<String> = emptyList(),
    val overview: String = "",
    val cast: List<AnimeCharacterCast> = emptyList(),
    val altTitles: List<String> = emptyList()
)

data class AnimeCatalogItem(
    val id: String = "",
    val rawTitle: String,
    val url: String = "",
    val sitePoster: String = "",
    val overridePoster: String = "",
    val overrideBackdrop: String = "",
    val aspectRatio: String = "2:3",
    val focusX: Int = 50,
    val focusY: Int = 50,
    val backdropZoom: Float = 1.0f,
    val sourceName: String = "",
    val sourceUrls: List<String> = emptyList(),
    val extraSourceUrls: List<String> = emptyList(),
    val availableLanguages: List<String> = emptyList(),
    val isMovieHint: Boolean = false,
    val isSeriesHint: Boolean = false
) {
    val stableId: String
        get() = id.ifBlank {
            val seed = url.ifBlank { rawTitle }
            "media_${seed.hashCode().toUInt()}"
        }

    val allSourceUrls: List<String>
        get() = buildList {
            if (url.isNotBlank()) add(url)
            sourceUrls.forEach { u ->
                if (u.isNotBlank() && u !in this) add(u)
            }
            extraSourceUrls.forEach { u ->
                if (u.isNotBlank() && u !in this) add(u)
            }
        }
}

data class EnrichedAnimeEntry(
    val item: AnimeCatalogItem,
    val meta: AnimeMeta? = null,
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val displayCleanName: Boolean = false
) {
    val isMovie: Boolean
        get() = item.isMovieHint ||
            item.extraSourceUrls.any { MOVIE_URL_REGEX.containsMatchIn(it) } ||
            isMovieEntry(item.rawTitle, item.url, meta)

    val isWebSeries: Boolean
        get() = !isMovie && (
            item.isSeriesHint ||
                item.sourceName.equals("HDHub4u", ignoreCase = true) ||
                SERIES_MARKER_REGEX.containsMatchIn(item.rawTitle)
            )

    val mediaTypeBadge: String?
        get() = when {
            isMovie -> "Movie"
            item.isSeriesHint || item.sourceName.equals("HDHub4u", ignoreCase = true) -> "Series"
            else -> null
        }

    val cleanTitleText: String
        get() = cleanAnimeTitle(item.rawTitle).ifBlank { item.rawTitle }

    val allSearchTitles: List<String>
        get() = buildList {
            cleanTitleText.trim().takeIf { it.isNotBlank() }?.let { add(it) }
            item.rawTitle.trim().takeIf { it.isNotBlank() }?.let { add(it) }
            meta?.altTitles.orEmpty().forEach { alt ->
                val t = alt.trim()
                if (t.isNotBlank()) add(t)
            }
        }.distinctBy { it.lowercase(Locale.US) }

    val displayTitle: String
        get() = if (displayCleanName) cleanTitleText else item.rawTitle

    val ratingLabel: String
        get() = meta?.score?.takeIf { it.isNotBlank() } ?: "HD"

    val yearLabel: String
        get() = meta?.year?.takeIf { it.isNotBlank() } ?: if (isMovie) "Movie" else "Series"

    val langTag: String
        get() {
            val langs = item.availableLanguages
            return when {
                langs.size >= 3 -> "Multi-Audio"
                langs.any { it.equals("Bengali", ignoreCase = true) } && langs.size == 1 -> "Bengali Dub"
                langs.any { it.equals("Bengali", ignoreCase = true) } &&
                    langs.any { it.equals("Hindi", ignoreCase = true) } -> "Hindi • Bengali"
                else -> detectLangTag(item.rawTitle)
            }
        }

    val shortLangTag: String
        get() {
            val langs = item.availableLanguages
            return when {
                langs.any { it.equals("Bengali", ignoreCase = true) } &&
                    langs.any { it.equals("Hindi", ignoreCase = true) } -> "Multi"
                langs.any { it.equals("Bengali", ignoreCase = true) } -> "Bengali"
                langs.size >= 3 -> "Multi"
                langs.any { it.equals("Hindi", ignoreCase = true) } &&
                    langs.any { it.equals("English", ignoreCase = true) } -> "Multi"
                langs.any { it.equals("Hindi", ignoreCase = true) } -> "Hindi"
                langs.any { it.equals("English", ignoreCase = true) } -> "English"
                else -> detectShortLangTag(item.rawTitle)
            }
        }

    val primaryGenreSubtitle: String
        get() {
            val parts = mutableListOf<String>()
            meta?.year?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
            val genrePart = meta?.genres.orEmpty().take(2).joinToString(" • ")
            if (genrePart.isNotBlank()) {
                parts.add(genrePart)
            } else {
                parts.add(if (isMovie) "Movie" else if (isWebSeries) "Web Series" else "Anime")
            }
            return parts.joinToString(" | ")
        }

    val resolvedBackdrop: String
        get() = backdropUrl.ifBlank { posterUrl.ifBlank { item.sitePoster } }

    val resolvedPoster: String
        get() = posterUrl.ifBlank { item.sitePoster.ifBlank { backdropUrl } }

    fun chosenImageForRatio(ratio: String): String {
        return if (ratio == "16:9") {
            backdropUrl.ifBlank { posterUrl.ifBlank { item.sitePoster } }
        } else {
            posterUrl.ifBlank { item.sitePoster.ifBlank { backdropUrl } }
        }
    }
}

data class GistRawAnimeEntry(
    val title: String,
    val query: String = title,
    val sourcePageUrl: String = "",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val aspectRatio: String = "",
    val focusX: Int? = null,
    val focusY: Int? = null,
    val backdropZoom: Float? = null,
    val anilistId: Int = 0,
    val year: String = "",
    val score: String = "",
    val genres: List<String> = emptyList(),
    val synopsis: String = "",
    val format: String = ""
) {
    val isMovieOrSeriesHint: Boolean
        get() = format.equals("MOVIE", ignoreCase = true) ||
            format.equals("SERIES", ignoreCase = true) ||
            format.equals("WEBSERIES", ignoreCase = true) ||
            sourcePageUrl.contains("hdhub4u", ignoreCase = true)
}

data class AnimeCategorySection(
    val id: String,
    val title: String,
    val cardRatio: String = "2:3",
    val focusX: Int = 50,
    val focusY: Int = 50,
    val backdropZoom: Float = 1.0f,
    val rawItems: List<GistRawAnimeEntry> = emptyList(),
    val queries: List<String> = emptyList(),
    val entries: List<EnrichedAnimeEntry> = emptyList()
) {
    val isCustomGistItems: Boolean
        get() = rawItems.isNotEmpty()
}

data class AnimeEpisodeServer(
    val label: String,
    val langHint: String = "",
    val url: String,
    val sourceName: String = ""
)

data class AnimeEpisode(
    val epNum: Int,
    val title: String,
    val servers: List<AnimeEpisodeServer> = emptyList()
)

data class AnimeSeason(
    val seasonNum: Int,
    val label: String,
    val episodes: List<AnimeEpisode>? = null,
    val postUrl: String = "",
    val sourcePostUrls: List<String> = emptyList()
) {
    val allPostUrls: List<String>
        get() = buildList {
            if (postUrl.isNotBlank()) add(postUrl)
            sourcePostUrls.forEach { u ->
                if (u.isNotBlank() && u !in this) add(u)
            }
        }
}

enum class AnimeStreamType {
    IFRAME,
    VIDEO
}

enum class AnimeStreamKind {
    HLS,
    VIDEO,
    EMBED
}

data class AnimeSubtitleTrack(
    val url: String,
    val label: String = "English",
    val language: String = "en",
    val mimeType: String = ""
)

data class AnimeStreamQualityVariant(
    val label: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val language: String = "",
    val isHls: Boolean = false,
    val sizeBytes: Long = 0L,
    val format: String = if (isHls) "HLS" else "MP4",
    val hasSubtitles: Boolean = false
)

data class AnimeStream(
    val label: String,
    val langs: List<String> = emptyList(),
    val url: String,
    val type: AnimeStreamType = AnimeStreamType.IFRAME,
    val kind: AnimeStreamKind = if (type == AnimeStreamType.VIDEO) AnimeStreamKind.VIDEO else AnimeStreamKind.EMBED,
    val refererUrl: String = "",
    val embedPageUrl: String = "",
    val userAgent: String = "",
    val audioTrackUrl: String = "",
    val audioTrackMap: Map<String, String> = emptyMap(),
    val sourceName: String = "",
    val headers: Map<String, String> = emptyMap(),
    val backupEmbedUrls: List<String> = emptyList(),
    val offlineDownloadId: String = "",
    val qualityLabel: String = "",
    val qualityVariants: List<AnimeStreamQualityVariant> = emptyList(),
    val subtitles: List<AnimeSubtitleTrack> = emptyList(),
    val sizeBytes: Long = 0L
) {
    val displayLabel: String
        get() = displayLabel(0)

    fun displayLabel(index: Int = 0): String {
        val cleanName = label
            .replace(Regex("""^(RareAnimes|AnimeSalt|WatchAnimeWorld|HDHub4u)\s*[•\-:|]\s*""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { "Server ${index + 1}" }
        if (cleanName.equals("MovieBox", ignoreCase = true) ||
            cleanName.equals("PulseHD", ignoreCase = true) ||
            (cleanName.contains("(") && cleanName.endsWith(")"))
        ) {
            return cleanName
        }
        val langSuffix = langs
            .filter { it.isNotBlank() && !cleanName.contains(it, ignoreCase = true) }
            .distinct()
        return when {
            langSuffix.size >= 2 -> "$cleanName (Multi)"
            langSuffix.size == 1 -> "$cleanName (${langSuffix.first()})"
            else -> cleanName
        }
    }
}

enum class AnimeSyncStatus {
    SYNCING,
    SYNCED_ADMIN_GIST,
    DIRECT_ANILIST
}

enum class AnimePickerMode {
    NONE,
    AUDIO_TRACK,
    SERVER_DUB
}

data class AnimeHubUiState(
    val syncStatus: AnimeSyncStatus = AnimeSyncStatus.SYNCING,
    val baseUrl: String = "https://rareanimes.foo",
    val isHomeLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val searchInput: String = "",
    val activeSearchQuery: String = "",
    val isSearchOverlayOpen: Boolean = false,
    val searchFilter: SearchFilterType = SearchFilterType.ALL,
    val recentSearches: List<String> = emptyList(),
    val trendingSearches: List<String> = DefaultTrendingSearches,
    val isSearching: Boolean = false,
    val selectedChipId: String = "home",
    val heroSlides: List<EnrichedAnimeEntry> = emptyList(),
    val categories: List<AnimeCategorySection> = emptyList(),
    val activeCategoryView: AnimeCategorySection? = null,
    val searchResults: List<EnrichedAnimeEntry> = emptyList(),
    val scraperDomains: List<ScraperDomainInfo> = emptyList(),
    val updateInfo: AppUpdateInfo? = null,
    val showUpdateDialog: Boolean = false,
    val errorMessage: String? = null
) {
    val isShowingSearchOrCategoryGrid: Boolean
        get() = activeSearchQuery.isNotBlank() || activeCategoryView != null

    val filteredSearchResults: List<EnrichedAnimeEntry>
        get() = when (searchFilter) {
            SearchFilterType.ALL -> searchResults
            SearchFilterType.ANIME -> searchResults.filter { !it.isMovie && !it.item.sourceName.equals("HDHub4u", true) }
            SearchFilterType.MOVIES -> searchResults.filter { it.isMovie }
            SearchFilterType.SERIES -> searchResults.filter { !it.isMovie && (it.isWebSeries || it.item.sourceName.equals("HDHub4u", true)) }
        }
}

data class AnimeDetailUiState(
    val isOpen: Boolean = false,
    val entry: EnrichedAnimeEntry? = null,
    val isMovie: Boolean = false,
    val cleanTitle: String = "",
    val rawPostTitle: String = "",
    val backdropUrl: String = "",
    val nowPlayingLabel: String = "Select Episode",
    val isLoadingSeasons: Boolean = false,
    val isLoadingBrowsingSeason: Boolean = false,
    val seasonsMap: Map<Int, AnimeSeason> = emptyMap(),
    val browsingSeasonNum: Int = 1,
    val playingSeasonNum: Int = 1,
    val playingEpIndex: Int = -1,
    val isResolvingStream: Boolean = false,
    val playerStatusMessage: String = "",
    val streams: List<AnimeStream> = emptyList(),
    val fallbackExternalLinks: List<AnimeEpisodeServer> = emptyList(),
    val activeStreamIndex: Int = 0,
    val audioTracks: List<String> = emptyList(),
    val selectedAudioTrack: String = "",
    val userPreferredAudioLanguage: String = "",
    val currentPlaybackPositionMs: Long = 0L,
    val currentPlaybackDurationMs: Long = 0L,
    val savedPlaybackPositionMs: Long = 0L,
    val resumePositionToken: Long = 0L,
    val pickerMode: AnimePickerMode = AnimePickerMode.NONE,
    val hasTriedHiAnimeRescue: Boolean = false,
    val isLoadingRecommendations: Boolean = false,
    val recommendations: List<EnrichedAnimeEntry> = emptyList(),
    val recommendationGenres: List<String> = emptyList(),
    val isPlayerExpanded: Boolean = false,
    val isPipMinimized: Boolean = false,
    val isSwitchingEpisode: Boolean = false,
    val switchingEpisodeLabel: String = "",
    val showPlaySourceSheet: Boolean = false
) {
    val sortedSeasonNumbers: List<Int>
        get() = seasonsMap.keys.sorted()

    val browsingSeason: AnimeSeason?
        get() = seasonsMap[browsingSeasonNum]

    val browsingEpisodes: List<AnimeEpisode>
        get() = browsingSeason?.episodes.orEmpty()

    val playingSeason: AnimeSeason?
        get() = seasonsMap[playingSeasonNum]

    val playingEpisodes: List<AnimeEpisode>
        get() = playingSeason?.episodes.orEmpty()

    val activeStream: AnimeStream?
        get() = streams.getOrNull(activeStreamIndex)

    fun isEpisodeCurrentlyPlaying(epIndex: Int): Boolean {
        return browsingSeasonNum == playingSeasonNum && epIndex == playingEpIndex
    }
}

val DefaultTrendingSearches = listOf(
    "Solo Leveling", "Demon Slayer", "Jujutsu Kaisen", "Avengers Endgame",
    "Spider-Man", "Pushpa 2", "Mirzapur", "Stranger Things", "Spirited Away", "One Piece"
)

object DefaultAnimeCategories {
    val sections: List<AnimeCategorySection> = listOf(
        AnimeCategorySection(
            id = "must_watch_movies",
            title = "Must Watch Movies",
            cardRatio = "2:3",
            queries = listOf(
                "Interstellar", "Oppenheimer", "Dune Part Two", "Inception",
                "Pushpa 2", "Kalki 2898 AD", "The Dark Knight", "Avengers Endgame"
            )
        ),
        AnimeCategorySection(
            id = "must_watch_anime",
            title = "Must Watch Anime",
            cardRatio = "2:3",
            queries = listOf(
                "Solo Leveling", "Demon Slayer", "Jujutsu Kaisen", "Attack on Titan",
                "Dan Da Dan", "Kaiju No. 8", "Chainsaw Man", "Death Note"
            )
        ),
        AnimeCategorySection(
            id = "peak_movie",
            title = "Peak Movies",
            cardRatio = "2:3",
            queries = listOf(
                "Gladiator", "The Godfather", "Fight Club", "Avatar The Way of Water",
                "Top Gun Maverick", "John Wick Chapter 4", "The Batman", "Mad Max Fury Road"
            )
        ),
        AnimeCategorySection(
            id = "peak_anime",
            title = "Peak Anime",
            cardRatio = "2:3",
            queries = listOf(
                "One Piece", "Naruto Shippuden", "Bleach", "Hunter x Hunter",
                "Vinland Saga", "Frieren", "Fullmetal Alchemist Brotherhood", "Dragon Ball Super"
            )
        ),
        AnimeCategorySection(
            id = "marvel",
            title = "Marvel Studios",
            cardRatio = "2:3",
            queries = listOf(
                "Avengers Endgame", "Avengers Infinity War", "Spider-Man No Way Home",
                "Deadpool Wolverine", "Doctor Strange", "Iron Man",
                "Thor Ragnarok", "Guardians of the Galaxy"
            )
        ),
        AnimeCategorySection(
            id = "hollywood",
            title = "Hollywood",
            cardRatio = "2:3",
            queries = listOf(
                "Dune Part Two", "Mission Impossible Dead Reckoning", "Barbie",
                "Fast X", "Jurassic World", "Venom", "Joker", "Deadpool"
            )
        ),
        AnimeCategorySection(
            id = "bollywood",
            title = "Bollywood",
            cardRatio = "2:3",
            queries = listOf(
                "Jawan", "Animal", "Pathaan", "Stree 2",
                "12th Fail", "Dangal", "3 Idiots", "KGF Chapter 2"
            )
        ),
        AnimeCategorySection(
            id = "tollywood",
            title = "Tollywood (Bangla)",
            cardRatio = "2:3",
            queries = listOf(
                "Kelor Kirti", "Jamai 420", "Chander Pahar", "Bohurupi",
                "Khadaan", "Baishe Srabon", "Pradhan", "Dhumketu"
            )
        ),
        AnimeCategorySection(
            id = "ghibli_studio",
            title = "Studio Ghibli",
            cardRatio = "2:3",
            queries = listOf(
                "Spirited Away", "My Neighbor Totoro", "Howl's Moving Castle",
                "Princess Mononoke", "Kiki's Delivery Service", "Ponyo",
                "The Boy and the Heron", "Grave of the Fireflies"
            )
        ),
        AnimeCategorySection(
            id = "peak_anime_movies",
            title = "Peak Anime Movies",
            cardRatio = "2:3",
            queries = listOf(
                "Your Name", "Suzume", "A Silent Voice", "Weathering with You",
                "Jujutsu Kaisen 0", "Demon Slayer Mugen Train", "I Want to Eat Your Pancreas", "Josee the Tiger and the Fish"
            )
        ),
        AnimeCategorySection(
            id = "peak_webseries",
            title = "Peak Web Series",
            cardRatio = "2:3",
            queries = listOf(
                "Game of Thrones", "Stranger Things", "Breaking Bad", "Dark",
                "Peaky Blinders", "Money Heist", "The Boys", "The Last of Us"
            )
        ),
        AnimeCategorySection(
            id = "indian_webseries",
            title = "Indian Web Series",
            cardRatio = "2:3",
            queries = listOf(
                "Mirzapur", "Panchayat", "Sacred Games", "The Family Man",
                "Paatal Lok", "Scam 1992", "Farzi", "Asur"
            )
        ),
        AnimeCategorySection(
            id = "k_drama",
            title = "K-Drama",
            cardRatio = "2:3",
            queries = listOf(
                "Squid Game", "All of Us Are Dead", "Crash Landing on You", "Vincenzo",
                "Goblin", "Weak Hero Class 1", "Business Proposal", "My Name"
            )
        )
    )
}

// ==================== Normalization, Filtering & Metadata Helpers ====================

private val BRACKETS_REGEX = Regex("""\(.*?\)|\[.*?]|\[[^\]]*$|\([^)]*$""")
private val TITLE_NOISE_REGEX = Regex(
    """\b(hindi\s*dubbed|hindi|english|bengali|tamil|telugu|malayalam|kannada|season\s*\d+|s\d{1,2}|episode\s*\d+|episodes|full\s*movie|imax|hq[\s\-]*hdtc|hdtc|hdts|cam[\s\-]*rip|camrip|cam|pre[\s\-]*dvd|predvd|dvd[\s\-]*scr|dvdscr|screener|web[\s\-]*dl|webrip|bluray|brrip|hdrip|hdcam|telesync|telecine|uncut|extended|remastered|v[1-9]|10bit|x264|x265|hevc|av1|ddp?5\.1|aac|esubs?|msubs?|org|dual\s*audio|multi\s*audio|multi|watch\s*online|download|480p|720p|1080p|2160p|4k|hd)\b|\.{2,}$""",
    RegexOption.IGNORE_CASE
)
private val TITLE_SEP_REGEX = Regex("""[-:|–—&]+""")
private val MULTI_SPACE_REGEX = Regex("""\s+""")
private val FRANCHISE_STOP_REGEX = Regex(
    """\b(part|cour|arc|chapter|final|the|shippuden|brotherhood|thousand|year|blood|war)\b""",
    RegexOption.IGNORE_CASE
)
private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")
private val JUNK_TITLE_REGEX = Regex(
    """the best site to watch|rare\s*animes\s*india|join\s*telegram|how\s*to\s*download""",
    RegexOption.IGNORE_CASE
)
private val JUNK_HREF_REGEX = Regex(
    """/(category|tag|author|page|feed|wp-login|contact|dmca|privacy|about|disclaimer|how-to-download)\b""",
    RegexOption.IGNORE_CASE
)
private val WESTERN_CARTOON_REGEX = Regex(
    """peter pan|buzz lightyear|tarzan|toy story|mickey|donald duck|tom and jerry|ben 10|scooby|frozen|moana|lion king|aladdin|cinderella|barbie|snow\s*queen|forgotten\s*island|royal\s*cat|peppa|paw\s*patrol|croods|boss\s*baby|masha\s*and|cocomelon|chhota\s*bheem|motu\s*patlu|oggy|winx|smurfs|trolls|minions|despicable\s*me|garfield""",
    RegexOption.IGNORE_CASE
)
private val MOVIE_URL_REGEX = Regex("""/movies?/""", RegexOption.IGNORE_CASE)
private val MOVIE_WORD_REGEX = Regex(
    """\b(movie|film|theatrical|bollywood|hollywood|bluray|web-dl|hdrip)\b|mugen\s+train(?!\s+arc)|infinity\s+castle|\bnobita\b|stand\s+by\s+me\s+doraemon|jujutsu\s+kaisen\s+0\b|code\s*:\s*white|dumpster\s+battle|one\s+piece\s+film|stampede|dragon\s+ball\s+super\s*:\s*(broly|super\s+hero)|ordinal\s+scale|progressive\s*:\s*(aria|scherzo)|to\s+the\s+(swordsmith\s+village|hashira\s+training)""",
    RegexOption.IGNORE_CASE
)
private val SERIES_MARKER_REGEX = Regex("""\b(season|episode|ep|tv\s+series|web\s*series|arc)\s*\d*|\bS0*\d{1,2}\b""", RegexOption.IGNORE_CASE)
private val EXPLICIT_SEASON_EP_REGEX = Regex("""\b(season|s|episode|ep)\s*0*\d+|\bepisodes\b|\bcomplete\b""", RegexOption.IGNORE_CASE)
private val SEASON_NUM_REGEX = Regex("""(?:season|s)\s*0*(\d+)""", RegexOption.IGNORE_CASE)
private val SEASON_1_REGEX = Regex("""season\s*0*1\b""", RegexOption.IGNORE_CASE)
private val HTML_TAG_REGEX = Regex("""<[^>]+>""")

fun isSafeHttpUrl(url: String?): Boolean {
    val trimmed = url?.trim().orEmpty()
    if (trimmed.isEmpty()) return false
    return try {
        val uri = Uri.parse(trimmed)
        val scheme = uri.scheme?.lowercase()
        (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    } catch (_: Throwable) {
        false
    }
}

fun cleanAnimeTitle(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return raw
        .replace(BRACKETS_REGEX, " ")
        .replace(TITLE_NOISE_REGEX, " ")
        .replace(TITLE_SEP_REGEX, " ")
        .replace(MULTI_SPACE_REGEX, " ")
        .trim()
}

fun getAnimeFranchiseKey(rawTitle: String?): String {
    val normalized = cleanAnimeTitle(rawTitle)
        .lowercase(Locale.US)
        .replace(NON_ALNUM_REGEX, " ")
        .trim()
    val canonical = when {
        normalized.startsWith("case closed") || normalized.startsWith("detective conan") || normalized.contains("meitantei conan") -> "detective conan"
        normalized.startsWith("shinchan") || normalized.startsWith("shin chan") || normalized.contains("crayon shin") -> "crayon shin chan"
        normalized.startsWith("doraemon") -> "doraemon"
        normalized.startsWith("pokemon") || normalized.startsWith("pocket monsters") -> "pokemon"
        normalized.startsWith("dragon ball") -> "dragon ball"
        normalized.startsWith("naruto") || normalized.startsWith("boruto") -> "naruto"
        normalized.startsWith("demon slayer") || normalized.startsWith("kimetsu no yaiba") -> "demon slayer"
        normalized.startsWith("jujutsu kaisen") -> "jujutsu kaisen"
        normalized.startsWith("one piece") -> "one piece"
        normalized.startsWith("attack on titan") || normalized.startsWith("shingeki no kyojin") -> "attack on titan"
        normalized.startsWith("my hero academia") || normalized.startsWith("boku no hero") -> "my hero academia"
        normalized.startsWith("spy x family") || normalized.startsWith("spy family") -> "spy x family"
        normalized.startsWith("haikyu") -> "haikyu"
        normalized.startsWith("bleach") -> "bleach"
        normalized.startsWith("solo leveling") -> "solo leveling"
        else -> {
            val stripped = normalized
                .replace(FRANCHISE_STOP_REGEX, "")
                .trim()
            val words = stripped.split(MULTI_SPACE_REGEX).filter { it.isNotBlank() }
            words.take(3).joinToString(" ").ifBlank { normalized }
        }
    }
    return canonical
}

fun isJunkOrWesternCartoon(title: String?, href: String?): Boolean {
    val t = title?.trim().orEmpty()
    if (t.length < 3) return true
    if (JUNK_TITLE_REGEX.containsMatchIn(t)) return true
    if (JUNK_HREF_REGEX.containsMatchIn(href.orEmpty())) return true
    val lowerHref = href.orEmpty().lowercase(Locale.US)
    if (lowerHref.contains("hdhub4u")) return false
    if (WESTERN_CARTOON_REGEX.containsMatchIn(t)) return true
    if (WESTERN_CARTOON_REGEX.containsMatchIn(href.orEmpty().replace("-", " "))) return true
    return false
}

fun isMovieEntry(rawTitle: String?, url: String?, animeMeta: AnimeMeta?): Boolean {
    if (animeMeta?.format.equals("MOVIE", ignoreCase = true)) return true
    val u = url.orEmpty()
    if (MOVIE_URL_REGEX.containsMatchIn(u)) return true
    val t = rawTitle.orEmpty()
    if (EXPLICIT_SEASON_EP_REGEX.containsMatchIn(t)) return false
    if (MOVIE_WORD_REGEX.containsMatchIn(t)) return true
    return false
}

fun isSeasonOneTitle(rawTitle: String?): Boolean {
    return SEASON_1_REGEX.containsMatchIn(rawTitle.orEmpty())
}

fun detectSeasonFromTitle(raw: String?): Int {
    val match = SEASON_NUM_REGEX.find(raw.orEmpty())
    return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 } ?: 1
}

fun detectLangTag(raw: String?): String {
    val t = raw.orEmpty()
    return when {
        Regex("hindi", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "Hindi Dub"
        Regex("english", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "English Dub"
        Regex("bengali|bangla", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "Bengali"
        Regex("tamil", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "Tamil"
        else -> "Multi-Audio"
    }
}

fun detectShortLangTag(raw: String?): String {
    val t = raw.orEmpty()
    return when {
        Regex("dual\\s*audio|multi\\s*audio", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "Multi"
        Regex("hindi", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "Hindi"
        Regex("english", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "English"
        Regex("bengali|bangla", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "Bengali"
        Regex("tamil", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "Tamil"
        Regex("telugu", RegexOption.IGNORE_CASE).containsMatchIn(t) -> "Telugu"
        else -> "Multi"
    }
}

fun extractLanguagesArray(text: String?): List<String> {
    val t = text.orEmpty()
    val found = mutableListOf<String>()
    fun pushIf(label: String, pattern: String) {
        if (Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(t) && label !in found) {
            found.add(label)
        }
    }
    pushIf("Japanese", """\b(japanese|jpn|jap)\b""")
    pushIf("Hindi", """\bhindi\b""")
    pushIf("Tamil", """\btamil\b""")
    pushIf("Telugu", """\btelugu\b""")
    pushIf("Bengali", """\b(bengali|bangla)\b""")
    pushIf("Malayalam", """\bmalayalam\b""")
    pushIf("English", """\benglish\b""")
    return found
}

fun stripHtmlTags(str: String?): String {
    if (str.isNullOrBlank()) return ""
    return str
        .replace(HTML_TAG_REGEX, " ")
        .replace("&quot;", "\"")
        .replace("&#039;", "'")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace(MULTI_SPACE_REGEX, " ")
        .trim()
}

fun normalizeAnimeAspectRatio(raw: String?, fallback: String = "2:3"): String {
    return when (raw.orEmpty().trim().lowercase()) {
        "16:9", "16/9", "wide", "landscape", "banner" -> "16:9"
        "2:3", "2/3", "portrait", "poster" -> "2:3"
        else -> fallback
    }
}

fun parseAnimeFocusX(rawPos: Any?, fallback: Int = 50): Int {
    when (rawPos) {
        is Number -> {
            val v = rawPos.toFloat()
            if (!v.isNaN()) return v.toInt().coerceIn(0, 100)
        }
        is String -> {
            val trimmed = rawPos.trim().lowercase()
            if (trimmed.isEmpty()) return fallback.coerceIn(0, 100)
            return when (trimmed) {
                "left" -> 0
                "right" -> 100
                "center", "middle" -> 50
                else -> {
                    val numeric = trimmed.removeSuffix("%").trim().toFloatOrNull()
                    numeric?.toInt()?.coerceIn(0, 100) ?: fallback.coerceIn(0, 100)
                }
            }
        }
    }
    return fallback.coerceIn(0, 100)
}

fun parseAnimeFocusY(rawPos: Any?, fallback: Int = 50): Int {
    when (rawPos) {
        is Number -> {
            val v = rawPos.toFloat()
            if (!v.isNaN()) return v.toInt().coerceIn(0, 100)
        }
        is String -> {
            val trimmed = rawPos.trim().lowercase()
            if (trimmed.isEmpty()) return fallback.coerceIn(0, 100)
            return when (trimmed) {
                "top" -> 0
                "bottom" -> 100
                "center", "middle" -> 50
                else -> {
                    val numeric = trimmed.removeSuffix("%").trim().toFloatOrNull()
                    numeric?.toInt()?.coerceIn(0, 100) ?: fallback.coerceIn(0, 100)
                }
            }
        }
    }
    return fallback.coerceIn(0, 100)
}

fun parseAnimeBackdropZoom(rawZoom: Any?, fallback: Float = 1.0f): Float {
    val parsed = when (rawZoom) {
        is Number -> rawZoom.toFloat()
        is String -> rawZoom.trim().removeSuffix("x").toFloatOrNull()
        else -> null
    }
    return if (parsed != null && !parsed.isNaN()) {
        parsed.coerceIn(0.5f, 2.5f)
    } else {
        fallback.coerceIn(0.5f, 2.5f)
    }
}
