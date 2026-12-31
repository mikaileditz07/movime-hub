package com.movime.hub.ui.anime

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.movime.hub.BuildConfig
import com.movime.hub.MovimeHubApp
import com.movime.hub.data.anime.AnimeAutoFetchCandidate
import com.movime.hub.data.anime.AnimeDownloadController
import com.movime.hub.data.anime.AnimeHubRepository
import com.movime.hub.data.anime.AnimeLibraryRepository
import com.movime.hub.data.anime.HiAnimeScraper
import com.movime.hub.data.settings.AppSettingsRepository
import com.movime.hub.model.AnimeCategorySection
import com.movime.hub.model.AnimeDetailUiState
import com.movime.hub.model.AnimeDownloadRecord
import com.movime.hub.model.AnimeEpisode
import com.movime.hub.model.AnimeHubUiState
import com.movime.hub.model.AnimeMeta
import com.movime.hub.model.AnimePickerMode
import com.movime.hub.model.AnimeSeason
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamType
import com.movime.hub.model.AnimeSyncStatus
import com.movime.hub.model.AnimeWatchHistoryItem
import com.movime.hub.model.EnrichedAnimeEntry
import com.movime.hub.model.GistRawAnimeEntry
import com.movime.hub.model.SearchFilterType
import com.movime.hub.model.detectSeasonFromTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AnimeAdminPanelUiState(
    val isOpen: Boolean = false,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val searchResults: List<AnimeAutoFetchCandidate> = emptyList(),
    val draftTitle: String = "",
    val draftPosterUrl: String = "",
    val draftBackdropUrl: String = "",
    val draftYear: String = "",
    val draftScore: String = "",
    val draftGenres: String = "",
    val draftSynopsis: String = "",
    val selectedCategoryId: String = "",
    val statusMessage: String = ""
)

class AnimeHubViewModel(
    private val repository: AnimeHubRepository = AnimeHubRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(AnimeHubUiState())
    val uiState: StateFlow<AnimeHubUiState> = _uiState.asStateFlow()

    private val _detailState = MutableStateFlow(AnimeDetailUiState())
    val detailState: StateFlow<AnimeDetailUiState> = _detailState.asStateFlow()

    private val _adminState = MutableStateFlow(AnimeAdminPanelUiState())
    val adminState: StateFlow<AnimeAdminPanelUiState> = _adminState.asStateFlow()

    private var homeJob: Job? = null
    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var streamJob: Job? = null
    private var castJob: Job? = null
    private var recsJob: Job? = null
    private var adminSearchJob: Job? = null

    init {
        MovimeHubApp.appContext?.let { ctx ->
            val settingsRepo = AppSettingsRepository.getInstance(ctx)
            _uiState.update { it.copy(recentSearches = settingsRepo.recentSearches.value) }
            viewModelScope.launch {
                settingsRepo.recentSearches.collect { recents ->
                    _uiState.update { it.copy(recentSearches = recents) }
                }
            }
        }
        loadHomeFeed(isRefresh = false)
    }

    fun dismissUpdateDialog() {
        val force = _uiState.value.updateInfo?.forceUpdate == true
        if (!force) {
            _uiState.update { it.copy(showUpdateDialog = false) }
        }
    }

    suspend fun checkForUpdatesManual(): com.movime.hub.model.AppUpdateInfo? {
        val cfg = repository.loadRemoteConfigAndGist()
        val upd = cfg.updateInfo
        val domains = repository.getScraperDomainsStatus()
        _uiState.update { state ->
            state.copy(
                scraperDomains = domains,
                updateInfo = upd ?: state.updateInfo,
                showUpdateDialog = upd != null && upd.latestVersionCode > BuildConfig.VERSION_CODE
            )
        }
        return upd
    }

    fun openSearchOverlay() {
        _uiState.update { it.copy(isSearchOverlayOpen = true) }
    }

    fun closeSearchOverlay() {
        _uiState.update { it.copy(isSearchOverlayOpen = false) }
    }

    fun setSearchFilter(filter: SearchFilterType) {
        _uiState.update { it.copy(searchFilter = filter) }
    }

    fun removeRecentSearch(query: String) {
        MovimeHubApp.appContext?.let { ctx ->
            AppSettingsRepository.getInstance(ctx).removeRecentSearch(query)
        }
    }

    fun clearRecentSearches() {
        MovimeHubApp.appContext?.let { ctx ->
            AppSettingsRepository.getInstance(ctx).clearRecentSearches()
        }
    }

    fun loadHomeFeed(isRefresh: Boolean = false) {
        homeJob?.cancel()
        val cached = repository.getCachedHomeFeed()
        if (cached != null && (cached.categories.isNotEmpty() || cached.heroSlides.isNotEmpty())) {
            _uiState.update { state ->
                state.copy(
                    syncStatus = cached.syncStatus,
                    baseUrl = cached.baseUrl,
                    isHomeLoading = false,
                    isRefreshing = isRefresh,
                    selectedChipId = "home",
                    activeCategoryView = null,
                    activeSearchQuery = "",
                    searchResults = emptyList(),
                    heroSlides = if (state.heroSlides.isEmpty()) cached.heroSlides else state.heroSlides,
                    categories = if (state.categories.isEmpty()) cached.categories else state.categories,
                    errorMessage = null
                )
            }
            _adminState.update { st ->
                val activeCats = _uiState.value.categories
                val defaultCatId = st.selectedCategoryId.takeIf { id ->
                    activeCats.any { it.id == id }
                } ?: activeCats.firstOrNull()?.id.orEmpty()
                st.copy(selectedCategoryId = defaultCatId)
            }
        }

        homeJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    syncStatus = if (state.categories.isEmpty()) AnimeSyncStatus.SYNCING else state.syncStatus,
                    isHomeLoading = !isRefresh && state.categories.isEmpty(),
                    isRefreshing = isRefresh,
                    selectedChipId = "home",
                    activeCategoryView = null,
                    activeSearchQuery = "",
                    searchResults = emptyList(),
                    errorMessage = null
                )
            }
            try {
                val result = repository.loadHomeFeed(forceReloadConfig = true)
                val resolvedCats = result.categories
                val hasUpdate = result.updateInfo != null &&
                    result.updateInfo.latestVersionCode > BuildConfig.VERSION_CODE
                if (resolvedCats.isNotEmpty() || result.heroSlides.isNotEmpty()) {
                    _uiState.update { state ->
                        state.copy(
                            syncStatus = result.syncStatus,
                            baseUrl = result.baseUrl,
                            isHomeLoading = false,
                            isRefreshing = false,
                            heroSlides = result.heroSlides.ifEmpty { state.heroSlides },
                            categories = resolvedCats.ifEmpty { state.categories },
                            scraperDomains = result.scraperDomains.ifEmpty { repository.getScraperDomainsStatus() },
                            updateInfo = result.updateInfo ?: state.updateInfo,
                            showUpdateDialog = hasUpdate,
                            errorMessage = null
                        )
                    }
                    _adminState.update { st ->
                        val defaultCatId = st.selectedCategoryId.takeIf { id ->
                            resolvedCats.any { it.id == id }
                        } ?: resolvedCats.firstOrNull()?.id.orEmpty()
                        st.copy(selectedCategoryId = defaultCatId)
                    }
                } else {
                    _uiState.update { state ->
                        state.copy(
                            syncStatus = result.syncStatus,
                            baseUrl = result.baseUrl,
                            isHomeLoading = false,
                            isRefreshing = false,
                            errorMessage = if (state.categories.isEmpty()) {
                                "No anime loaded. Check your connection or search above."
                            } else {
                                null
                            }
                        )
                    }
                }
            } catch (_: Throwable) {
                _uiState.update { state ->
                    state.copy(
                        syncStatus = AnimeSyncStatus.DIRECT_ANILIST,
                        isHomeLoading = false,
                        isRefreshing = false,
                        errorMessage = if (state.categories.isEmpty()) {
                            "Could not load Anime Hub. Tap refresh to try again."
                        } else {
                            null
                        }
                    )
                }
            }
        }
    }

    fun refreshHomeFeed() {
        loadHomeFeed(isRefresh = true)
    }

    fun onSearchInputChanged(query: String) {
        _uiState.update { it.copy(searchInput = query) }
    }

    fun submitSearch(rawQuery: String = _uiState.value.searchInput) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) {
            selectHomeChip()
            return
        }
        MovimeHubApp.appContext?.let { ctx ->
            AppSettingsRepository.getInstance(ctx).addRecentSearch(trimmed)
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    searchInput = trimmed,
                    activeSearchQuery = trimmed,
                    isSearchOverlayOpen = true,
                    selectedChipId = "",
                    activeCategoryView = null,
                    isSearching = true,
                    searchResults = emptyList()
                )
            }
            val results = try {
                repository.searchCatalog(trimmed)
            } catch (_: Throwable) {
                emptyList()
            }
            _uiState.update { state ->
                state.copy(
                    isSearching = false,
                    searchResults = results
                )
            }
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        _uiState.update { state ->
            state.copy(
                searchInput = "",
                activeSearchQuery = "",
                isSearchOverlayOpen = false,
                isSearching = false,
                searchResults = emptyList(),
                selectedChipId = "home",
                activeCategoryView = null
            )
        }
    }

    fun selectHomeChip() {
        searchJob?.cancel()
        _uiState.update { state ->
            state.copy(
                searchInput = "",
                activeSearchQuery = "",
                isSearchOverlayOpen = false,
                isSearching = false,
                searchResults = emptyList(),
                selectedChipId = "home",
                activeCategoryView = null
            )
        }
        if (_uiState.value.categories.isEmpty() && !_uiState.value.isHomeLoading) {
            loadHomeFeed(isRefresh = false)
        }
    }

    fun selectCategory(category: AnimeCategorySection) {
        searchJob?.cancel()
        _uiState.update { state ->
            state.copy(
                searchInput = "",
                activeSearchQuery = "",
                isSearching = false,
                searchResults = emptyList(),
                selectedChipId = category.id,
                activeCategoryView = category
            )
        }
    }

    // ==================== Admin Panel: AniList + Jikan Auto-Fetch (Zero API Key) ====================

    fun openAdminPanel() {
        val defaultCatId = _adminState.value.selectedCategoryId.takeIf { id ->
            _uiState.value.categories.any { it.id == id }
        } ?: _uiState.value.categories.firstOrNull()?.id.orEmpty()
        _adminState.update {
            it.copy(
                isOpen = true,
                selectedCategoryId = defaultCatId,
                statusMessage = ""
            )
        }
    }

    fun closeAdminPanel() {
        adminSearchJob?.cancel()
        _adminState.update { it.copy(isOpen = false, isSearching = false) }
    }

    fun onAdminSearchQueryChanged(query: String) {
        _adminState.update { it.copy(searchQuery = query) }
    }

    fun selectAdminCategory(categoryId: String) {
        _adminState.update { it.copy(selectedCategoryId = categoryId) }
    }

    fun updateAdminDraftFields(
        title: String = _adminState.value.draftTitle,
        posterUrl: String = _adminState.value.draftPosterUrl,
        backdropUrl: String = _adminState.value.draftBackdropUrl,
        year: String = _adminState.value.draftYear,
        score: String = _adminState.value.draftScore,
        genres: String = _adminState.value.draftGenres,
        synopsis: String = _adminState.value.draftSynopsis
    ) {
        _adminState.update {
            it.copy(
                draftTitle = title,
                draftPosterUrl = posterUrl,
                draftBackdropUrl = backdropUrl,
                draftYear = year,
                draftScore = score,
                draftGenres = genres,
                draftSynopsis = synopsis
            )
        }
    }

    fun autoFetchFromAniList(queryOverride: String? = null) {
        val q = (queryOverride ?: _adminState.value.searchQuery.ifBlank { _adminState.value.draftTitle }).trim()
        if (q.isEmpty()) {
            _adminState.update {
                it.copy(statusMessage = "Enter an anime title first to auto-fetch from AniList / Jikan.")
            }
            return
        }
        adminSearchJob?.cancel()
        adminSearchJob = viewModelScope.launch {
            _adminState.update {
                it.copy(
                    searchQuery = q,
                    isSearching = true,
                    statusMessage = "Auto-fetching from AniList GraphQL + Jikan (no API key required)…"
                )
            }
            val results = try {
                repository.searchAdminAniListCandidates(q, maxResults = 12)
            } catch (_: Throwable) {
                emptyList()
            }
            if (results.isEmpty()) {
                _adminState.update {
                    it.copy(
                        isSearching = false,
                        searchResults = emptyList(),
                        statusMessage = "No AniList / Jikan results found for \"$q\". You can still paste custom image URLs."
                    )
                }
            } else {
                val top = results.first()
                val sourceLabel = if (top.anilistId > 0) "AniList" else "Jikan"
                _adminState.update {
                    it.copy(
                        isSearching = false,
                        searchResults = results,
                        draftTitle = top.title,
                        draftPosterUrl = top.posterUrl,
                        draftBackdropUrl = top.backdropUrl.ifBlank { top.posterUrl },
                        draftYear = top.year,
                        draftScore = top.score,
                        draftGenres = top.genres.joinToString(", "),
                        draftSynopsis = top.synopsis,
                        statusMessage = "Auto-fetched ${results.size} result(s) via $sourceLabel (${top.title})."
                    )
                }
            }
        }
    }

    fun applyCandidateToAdminDraft(candidate: AnimeAutoFetchCandidate) {
        val sourceLabel = if (candidate.anilistId > 0) "AniList" else "Jikan"
        _adminState.update {
            it.copy(
                draftTitle = candidate.title,
                draftPosterUrl = candidate.posterUrl,
                draftBackdropUrl = candidate.backdropUrl.ifBlank { candidate.posterUrl },
                draftYear = candidate.year,
                draftScore = candidate.score,
                draftGenres = candidate.genres.joinToString(", "),
                draftSynopsis = candidate.synopsis,
                statusMessage = "Populated fields from $sourceLabel: ${candidate.title}"
            )
        }
    }

    fun addCandidateDirectlyToHero(candidate: AnimeAutoFetchCandidate) {
        applyCandidateToAdminDraft(candidate)
        addAdminDraftToHeroBanners()
    }

    fun addCandidateDirectlyToCategory(candidate: AnimeAutoFetchCandidate, categoryId: String) {
        applyCandidateToAdminDraft(candidate)
        addAdminDraftToCategory(categoryId)
    }

    fun addAdminDraftToHeroBanners() {
        val st = _adminState.value
        val title = st.draftTitle.trim()
        if (title.isEmpty()) {
            _adminState.update { it.copy(statusMessage = "Enter or auto-fetch a title before adding to Hero Banners.") }
            return
        }
        viewModelScope.launch {
            val rawEntry = buildAdminRawEntry(
                title = title,
                posterUrl = st.draftPosterUrl.trim(),
                backdropUrl = st.draftBackdropUrl.trim(),
                aspectRatio = "16:9"
            )
            val baseEntry = repository.enrichSingleGistEntry(
                rawObj = rawEntry,
                fallbackRatio = "16:9",
                fallbackFocusX = 50
            ) ?: return@launch
            val entry = applyAdminMetadataOverrides(baseEntry, st)

            _uiState.update { ui ->
                val filtered = ui.heroSlides.filterNot {
                    it.cleanTitleText.equals(entry.cleanTitleText, ignoreCase = true)
                }
                ui.copy(heroSlides = listOf(entry) + filtered)
            }
            _adminState.update {
                it.copy(statusMessage = "Added \"${entry.cleanTitleText}\" to Hero Banners.")
            }
        }
    }

    fun removeHeroBannerAt(index: Int) {
        _uiState.update { ui ->
            if (index !in ui.heroSlides.indices) return@update ui
            val removed = ui.heroSlides[index]
            val updated = ui.heroSlides.toMutableList().also { it.removeAt(index) }
            _adminState.update {
                it.copy(statusMessage = "Removed \"${removed.cleanTitleText}\" from Hero Banners.")
            }
            ui.copy(heroSlides = updated)
        }
    }

    fun addAdminDraftToCategory(categoryId: String = _adminState.value.selectedCategoryId) {
        val st = _adminState.value
        val title = st.draftTitle.trim()
        if (title.isEmpty()) {
            _adminState.update { it.copy(statusMessage = "Enter or auto-fetch a title before adding to a Category.") }
            return
        }
        val targetCat = _uiState.value.categories.firstOrNull { it.id == categoryId }
            ?: _uiState.value.categories.firstOrNull()
        if (targetCat == null) {
            _adminState.update { it.copy(statusMessage = "No category available.") }
            return
        }

        viewModelScope.launch {
            val rawEntry = buildAdminRawEntry(
                title = title,
                posterUrl = st.draftPosterUrl.trim(),
                backdropUrl = st.draftBackdropUrl.trim(),
                aspectRatio = targetCat.cardRatio
            )
            val baseEntry = repository.enrichSingleGistEntry(
                rawObj = rawEntry,
                fallbackRatio = targetCat.cardRatio,
                fallbackFocusX = targetCat.focusX
            ) ?: return@launch
            val entry = applyAdminMetadataOverrides(baseEntry, st)

            _uiState.update { ui ->
                val updatedCats = ui.categories.map { cat ->
                    if (cat.id != targetCat.id) {
                        cat
                    } else {
                        val filtered = cat.entries.filterNot {
                            it.cleanTitleText.equals(entry.cleanTitleText, ignoreCase = true)
                        }
                        cat.copy(entries = listOf(entry) + filtered)
                    }
                }
                val updatedActive = ui.activeCategoryView?.let { active ->
                    updatedCats.firstOrNull { it.id == active.id }
                }
                ui.copy(
                    categories = updatedCats,
                    activeCategoryView = updatedActive
                )
            }
            _adminState.update {
                it.copy(statusMessage = "Added \"${entry.cleanTitleText}\" to ${targetCat.title}.")
            }
        }
    }

    fun removeCategoryEntryAt(categoryId: String, index: Int) {
        _uiState.update { ui ->
            val updatedCats = ui.categories.map { cat ->
                if (cat.id != categoryId || index !in cat.entries.indices) {
                    cat
                } else {
                    val updatedEntries = cat.entries.toMutableList().also { it.removeAt(index) }
                    cat.copy(entries = updatedEntries)
                }
            }
            val updatedActive = ui.activeCategoryView?.let { active ->
                updatedCats.firstOrNull { it.id == active.id }
            }
            ui.copy(
                categories = updatedCats,
                activeCategoryView = updatedActive
            )
        }
    }

    private fun buildAdminRawEntry(
        title: String,
        posterUrl: String,
        backdropUrl: String,
        aspectRatio: String
    ): GistRawAnimeEntry {
        val resolvedPoster = posterUrl.ifBlank { backdropUrl }
        val resolvedBanner = backdropUrl.ifBlank { posterUrl }
        return GistRawAnimeEntry(
            title = title,
            query = title,
            posterUrl = resolvedPoster,
            backdropUrl = resolvedBanner,
            aspectRatio = aspectRatio,
            focusX = 50
        )
    }

    private fun applyAdminMetadataOverrides(
        baseEntry: EnrichedAnimeEntry,
        st: AnimeAdminPanelUiState
    ): EnrichedAnimeEntry {
        val existingMeta = baseEntry.meta ?: AnimeMeta()
        val parsedGenres = st.draftGenres.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { existingMeta.genres }

        val updatedMeta = existingMeta.copy(
            year = st.draftYear.trim().ifBlank { existingMeta.year },
            score = st.draftScore.trim().ifBlank { existingMeta.score },
            genres = parsedGenres,
            overview = st.draftSynopsis.trim().ifBlank { existingMeta.overview }
        )
        return baseEntry.copy(
            meta = updatedMeta,
            posterUrl = st.draftPosterUrl.trim().ifBlank { baseEntry.posterUrl },
            backdropUrl = st.draftBackdropUrl.trim().ifBlank { baseEntry.backdropUrl }
        )
    }

    // ==================== Detail & Playback State (Unified Scraper & Pro Player Engine) ====================

    fun openDetailFromHistory(history: AnimeWatchHistoryItem) {
        openDetail(
            entry = history.toEnrichedAnimeEntry(),
            resumeSeasonNum = history.seasonNumber,
            resumeEpisodeNum = history.episodeNumber,
            resumePositionMs = history.positionMs
        )
    }

    /**
     * Opens a downloaded Movie or Series episode 100% offline directly inside Custom ExoPlayer,
     * with sibling downloaded episodes grouped and strictly sorted ascending by `(season, episode)`.
     */
    fun openOfflineDownload(
        record: AnimeDownloadRecord,
        siblingEpisodes: List<AnimeDownloadRecord> = listOf(record)
    ) {
        flushActiveWatchHistory(forceSync = true)
        detailJob?.cancel()
        streamJob?.cancel()
        castJob?.cancel()
        recsJob?.cancel()

        val sortedSiblings = siblingEpisodes
            .ifEmpty { listOf(record) }
            .sortedWith(compareBy<AnimeDownloadRecord>({ it.seasonNumber }, { it.episodeNumber }))

        val groupedSeasons = LinkedHashMap<Int, AnimeSeason>()
        sortedSiblings.groupBy { if (record.isMovie) 1 else it.seasonNumber.coerceAtLeast(1) }
            .toSortedMap()
            .forEach { (sNum, recs) ->
                val eps = recs.map { r ->
                    AnimeEpisode(
                        epNum = if (record.isMovie) 1 else r.episodeNumber.coerceAtLeast(1),
                        title = r.episodeTitle.ifBlank { if (record.isMovie) r.animeTitle else "Episode ${r.episodeNumber}" },
                        servers = emptyList()
                    )
                }
                groupedSeasons[sNum] = AnimeSeason(
                    seasonNum = sNum,
                    label = if (record.isMovie) "Movie" else String.format(java.util.Locale.US, "Season %02d", sNum),
                    episodes = eps
                )
            }

        val targetSeason = if (record.isMovie) 1 else record.seasonNumber.coerceAtLeast(1)
        val targetSeasonEps = groupedSeasons[targetSeason]?.episodes.orEmpty()
        val targetEpIdx = targetSeasonEps.indexOfFirst { it.epNum == record.episodeNumber }.coerceAtLeast(0)

        val historyResumeMs = MovimeHubApp.appContext?.let { ctx ->
            val h = AnimeLibraryRepository.getInstance(ctx).getHistoryForAnime(record.animeId)
            if (h != null &&
                h.seasonNumber == targetSeason &&
                h.episodeNumber == record.episodeNumber &&
                h.positionMs > 1500L
            ) h.positionMs else 0L
        } ?: 0L

        val offlineStream = buildOfflineAnimeStream(record)
        val epLabel = if (record.isMovie) {
            "Offline Movie"
        } else {
            "Offline • S$targetSeason • EP ${record.episodeNumber} — ${record.episodeTitle.ifBlank { "Episode ${record.episodeNumber}" }}"
        }

        latestPlaybackPositionMs = historyResumeMs
        latestPlaybackDurationMs = 0L

        _detailState.value = AnimeDetailUiState(
            isOpen = true,
            entry = record.toEnrichedAnimeEntry(),
            isMovie = record.isMovie,
            cleanTitle = record.animeTitle,
            rawPostTitle = record.rawTitle,
            backdropUrl = record.backdropUrl.ifBlank { record.posterUrl },
            nowPlayingLabel = epLabel,
            isLoadingSeasons = false,
            isLoadingBrowsingSeason = false,
            seasonsMap = groupedSeasons,
            browsingSeasonNum = targetSeason,
            playingSeasonNum = targetSeason,
            playingEpIndex = targetEpIdx,
            isResolvingStream = false,
            playerStatusMessage = "",
            streams = listOf(offlineStream),
            fallbackExternalLinks = emptyList(),
            activeStreamIndex = 0,
            audioTracks = listOfNotNull(record.audioLanguage.takeIf { it.isNotBlank() }),
            selectedAudioTrack = record.audioLanguage,
            userPreferredAudioLanguage = record.audioLanguage,
            currentPlaybackPositionMs = historyResumeMs,
            savedPlaybackPositionMs = historyResumeMs,
            resumePositionToken = System.currentTimeMillis(),
            pickerMode = AnimePickerMode.NONE,
            hasTriedHiAnimeRescue = true,
            isLoadingRecommendations = false,
            recommendations = emptyList(),
            recommendationGenres = emptyList()
        )
    }

    private fun buildOfflineAnimeStream(record: AnimeDownloadRecord): AnimeStream {
        return AnimeStream(
            label = "Offline (${record.qualityLabel})",
            langs = listOfNotNull(record.audioLanguage.takeIf { it.isNotBlank() }),
            url = record.streamUrl.ifBlank { "offline://${record.downloadId}" },
            type = AnimeStreamType.VIDEO,
            kind = if (record.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
            sourceName = "Offline",
            headers = record.streamHeaders,
            offlineDownloadId = record.downloadId
        )
    }

    fun openDetail(
        entry: EnrichedAnimeEntry,
        resumeSeasonNum: Int? = null,
        resumeEpisodeNum: Int? = null,
        resumePositionMs: Long = 0L
    ) {
        flushActiveWatchHistory(forceSync = true)
        detailJob?.cancel()
        streamJob?.cancel()
        castJob?.cancel()
        recsJob?.cancel()

        val isMov = entry.isMovie
        val cleanTitle = entry.cleanTitleText
        val rawTitle = entry.item.rawTitle
        val initialSeason = if (isMov) 1 else (resumeSeasonNum ?: detectSeasonFromTitle(rawTitle))
        val backdrop = entry.resolvedBackdrop
        val (recGenres, immediateRecs) = repository.getSameGenreRecommendations(entry, limit = 15)
        // Render recommendations ONCE: if 15 verified same-genre official-dub anime are already ready
        // and we know the anime's genres, lock them in immediately and NEVER overwrite them 2-3s later!
        // If not ready yet (e.g. cold start before pool prewarm or missing genres), wait and render once via recsJob.
        val hasCompleteImmediateRecs = immediateRecs.size >= 15 && recGenres.isNotEmpty()
        val initialRecs = if (hasCompleteImmediateRecs) immediateRecs else emptyList()

        val defaultPrefDub = MovimeHubApp.appContext?.let { ctx ->
            AppSettingsRepository.getInstance(ctx).settings.value.preferredDubLanguage
        }.orEmpty()

        _detailState.value = AnimeDetailUiState(
            isOpen = true,
            entry = entry,
            isMovie = isMov,
            cleanTitle = cleanTitle,
            rawPostTitle = rawTitle,
            backdropUrl = backdrop,
            nowPlayingLabel = if (isMov) "Movie" else cleanTitle,
            isLoadingSeasons = true,
            isLoadingBrowsingSeason = false,
            seasonsMap = emptyMap(),
            browsingSeasonNum = initialSeason,
            playingSeasonNum = initialSeason,
            playingEpIndex = -1,
            isResolvingStream = false,
            playerStatusMessage = if (isMov) "Loading movie…" else "Loading episodes…",
            streams = emptyList(),
            fallbackExternalLinks = emptyList(),
            audioTracks = emptyList(),
            selectedAudioTrack = "",
            userPreferredAudioLanguage = defaultPrefDub,
            currentPlaybackPositionMs = 0L,
            savedPlaybackPositionMs = 0L,
            resumePositionToken = 0L,
            pickerMode = AnimePickerMode.NONE,
            isLoadingRecommendations = !hasCompleteImmediateRecs,
            recommendations = initialRecs,
            recommendationGenres = recGenres
        )

        // Load voice cast / characters (AniList/Jikan for anime, Cinemeta IMDb rating + cast for movies/series)
        val isLiveActionSource = entry.item.sourceName.equals("HDHub4u", ignoreCase = true) ||
            entry.item.sourceName.equals("PulseHD", ignoreCase = true) ||
            entry.item.sourceName.equals("PvrPlay", ignoreCase = true) ||
            entry.item.sourceName.equals("MovieBox", ignoreCase = true) ||
            entry.item.sourceName.equals("SkymoviesHD", ignoreCase = true) ||
            entry.item.sourceName.equals("Dramachi", ignoreCase = true) ||
            entry.item.sourceName.equals("NetMirror", ignoreCase = true) ||
            entry.item.isSeriesHint ||
            (entry.item.isMovieHint && entry.meta?.overview?.contains("Anime News Network", ignoreCase = true) == true)
        val isLiveActionEntry = isLiveActionSource || ((entry.meta?.anilistId ?: 0) <= 0 && (isMov || entry.isWebSeries))

        if (entry.meta?.cast.isNullOrEmpty() || entry.meta?.score.isNullOrBlank() || isLiveActionSource) {
            castJob = viewModelScope.launch {
                if (isLiveActionEntry) {
                    val safeYearHint = if (entry.meta?.overview?.contains("Anime News Network", ignoreCase = true) == true) {
                        ""
                    } else {
                        entry.meta?.year.orEmpty()
                    }
                    val info = com.movime.hub.data.metadata.CinemetaMovieHelper.fetchInfo(
                        title = cleanTitle.ifBlank { rawTitle },
                        yearHint = safeYearHint,
                        isMovie = isMov
                    )
                    if (info != null) {
                        _detailState.update { st ->
                            val currentEntry = st.entry ?: return@update st
                            val baseMeta = currentEntry.meta ?: AnimeMeta()
                            val hasBogusAnimeMeta = baseMeta.anilistId > 0 && isLiveActionSource ||
                                baseMeta.overview.contains("Anime News Network", ignoreCase = true)
                            val updatedMeta = baseMeta.copy(
                                anilistId = if (hasBogusAnimeMeta) 0 else baseMeta.anilistId,
                                score = if (hasBogusAnimeMeta) info.rating.ifBlank { baseMeta.score } else baseMeta.score.ifBlank { info.rating },
                                year = if (hasBogusAnimeMeta) info.year.ifBlank { baseMeta.year } else baseMeta.year.ifBlank { info.year },
                                runtimeMinutes = if (info.runtimeMinutes > 0) info.runtimeMinutes else baseMeta.runtimeMinutes,
                                imdbId = info.imdbId.ifBlank { baseMeta.imdbId },
                                genres = if (hasBogusAnimeMeta && info.genres.isNotEmpty()) info.genres else if (baseMeta.genres.isNotEmpty()) baseMeta.genres else info.genres,
                                overview = if (hasBogusAnimeMeta && info.synopsis.isNotBlank()) info.synopsis else if (baseMeta.overview.length >= 25) baseMeta.overview else info.synopsis.ifBlank { baseMeta.overview },
                                cast = if (hasBogusAnimeMeta && info.cast.isNotEmpty()) info.cast else if (baseMeta.cast.isNotEmpty()) baseMeta.cast else info.cast
                            )
                            st.copy(entry = currentEntry.copy(meta = updatedMeta))
                        }
                    }
                } else {
                    val castList = repository.fetchCastForDetail(entry)
                    if (castList.isNotEmpty()) {
                        _detailState.update { st ->
                            val currentEntry = st.entry ?: return@update st
                            val updatedMeta = (currentEntry.meta ?: AnimeMeta()).copy(cast = castList)
                            st.copy(entry = currentEntry.copy(meta = updatedMeta))
                        }
                    }
                }
            }
        }

        // Only launch recsJob if initialRecs was empty, so "More Like This" NEVER changes a second time after appearing!
        if (!hasCompleteImmediateRecs) {
            recsJob = viewModelScope.launch {
                val (dynamicGenres, dynamicRecs) = repository.fetchRecommendationsForDetail(entry, limit = 15)
                val finalOnceRecs = dynamicRecs.ifEmpty { immediateRecs }
                _detailState.update { st ->
                    st.copy(
                        isLoadingRecommendations = false,
                        recommendations = finalOnceRecs,
                        recommendationGenres = dynamicGenres.ifEmpty { st.recommendationGenres }
                    )
                }
            }
        }

        // Resolve post URLs and load unified seasons/episodes FIRST so video stream gets 100% network priority!
        detailJob = viewModelScope.launch {
            val (resolvedUrl, resolvedExtras) = repository.resolvePostUrlIfMissing(entry)
            val (seasonsMap, _, resolvedIsMovie) = repository.loadSeasonsForDetail(
                postUrl = resolvedUrl,
                rawTitle = rawTitle,
                cleanTitle = cleanTitle,
                defaultSeasonNum = initialSeason,
                isMovie = isMov,
                extraSourceUrls = resolvedExtras,
                altTitles = entry.allSearchTitles,
                anilistId = entry.meta?.anilistId ?: 0,
                malId = entry.meta?.malId ?: 0,
                episodeCount = entry.meta?.episodeCount ?: 0,
                expectedYear = entry.meta?.year.orEmpty()
            )

            val totalLoadedEpisodes = seasonsMap.values.sumOf { it.episodes?.size ?: 0 }
            val hasMultipleEpisodes = seasonsMap.size > 1 || totalLoadedEpisodes > 1
            val effectiveIsMovie = if (hasMultipleEpisodes) {
                false
            } else {
                isMov || resolvedIsMovie || resolvedUrl.contains("/movies/", ignoreCase = true)
            }

            if (seasonsMap.isEmpty()) {
                _detailState.update { st ->
                    st.copy(
                        isMovie = effectiveIsMovie,
                        nowPlayingLabel = if (effectiveIsMovie) "Movie" else st.nowPlayingLabel,
                        isLoadingSeasons = false,
                        playerStatusMessage = "No episodes found for this title."
                    )
                }
                return@launch
            }

            val chosenSeasonNum = when {
                seasonsMap.containsKey(initialSeason) -> initialSeason
                else -> seasonsMap.keys.sorted().first()
            }

            _detailState.update { st ->
                val updatedEntry = st.entry?.let { currentEntry ->
                    if (effectiveIsMovie) {
                        currentEntry.copy(
                            item = currentEntry.item.copy(isMovieHint = true),
                            meta = (currentEntry.meta ?: AnimeMeta()).copy(format = "MOVIE")
                        )
                    } else if (hasMultipleEpisodes) {
                        currentEntry.copy(
                            item = currentEntry.item.copy(isMovieHint = false),
                            meta = (currentEntry.meta ?: AnimeMeta()).copy(
                                format = if (currentEntry.meta?.format.equals("MOVIE", ignoreCase = true)) "TV"
                                else currentEntry.meta?.format ?: "TV"
                            )
                        )
                    } else {
                        currentEntry
                    }
                }
                st.copy(
                    entry = updatedEntry,
                    isMovie = effectiveIsMovie,
                    nowPlayingLabel = if (effectiveIsMovie) "Movie" else cleanTitle,
                    isLoadingSeasons = false,
                    seasonsMap = seasonsMap,
                    browsingSeasonNum = chosenSeasonNum,
                    playingSeasonNum = chosenSeasonNum
                )
            }

            val chosenSeason = seasonsMap[chosenSeasonNum]
            if (chosenSeason != null && !chosenSeason.episodes.isNullOrEmpty()) {
                val targetEpIdx = if (resumeEpisodeNum != null && resumeEpisodeNum > 0) {
                    chosenSeason.episodes.indexOfFirst { it.epNum == resumeEpisodeNum }.coerceAtLeast(0)
                } else {
                    0
                }
                selectEpisodeInternal(
                    seasonNum = chosenSeasonNum,
                    epIndex = targetEpIdx,
                    initialResumeMs = resumePositionMs.coerceAtLeast(0L)
                )
            }
        }
    }

    fun closeDetail() {
        flushActiveWatchHistory(forceSync = true)
        if (_detailState.value.isPipMinimized) {
            _detailState.update { it.copy(isOpen = false, isPlayerExpanded = false) }
            return
        }
        detailJob?.cancel()
        streamJob?.cancel()
        castJob?.cancel()
        recsJob?.cancel()
        _detailState.update {
            AnimeDetailUiState(isOpen = false)
        }
    }

    fun selectSeason(seasonNum: Int) {
        val currentState = _detailState.value
        val targetSeason = currentState.seasonsMap[seasonNum] ?: return
        _detailState.update { st ->
            st.copy(browsingSeasonNum = seasonNum)
        }

        val existingEps = targetSeason.episodes
        val isIncompleteSingleEp = existingEps != null && existingEps.size == 1 && existingEps.first().epNum > 1
        if (existingEps == null || isIncompleteSingleEp) {
            viewModelScope.launch {
                _detailState.update { it.copy(isLoadingBrowsingSeason = true) }
                val loadedEps = repository.loadLazySeasonEpisodes(
                    season = targetSeason.copy(episodes = null),
                    isMovie = currentState.isMovie,
                    cleanTitle = currentState.cleanTitle,
                    rawTitle = currentState.rawPostTitle,
                    altTitles = currentState.entry?.allSearchTitles.orEmpty()
                )
                _detailState.update { st ->
                    val updatedSeason = targetSeason.copy(episodes = loadedEps.ifEmpty { existingEps.orEmpty() })
                    val updatedMap = st.seasonsMap.toMutableMap().apply {
                        put(seasonNum, updatedSeason)
                    }
                    st.copy(
                        isLoadingBrowsingSeason = false,
                        seasonsMap = updatedMap
                    )
                }
            }
        }
    }

    fun selectEpisode(epIndex: Int) {
        val browsingSeasonNum = _detailState.value.browsingSeasonNum
        selectEpisodeInternal(seasonNum = browsingSeasonNum, epIndex = epIndex)
    }

    private fun selectEpisodeInternal(
        seasonNum: Int,
        epIndex: Int,
        initialResumeMs: Long = 0L
    ) {
        flushActiveWatchHistory(forceSync = true)
        val state = _detailState.value
        val season = state.seasonsMap[seasonNum] ?: return
        val episodes = season.episodes.orEmpty()
        val episode = episodes.getOrNull(epIndex) ?: return

        streamJob?.cancel()

        // Check if this exact episode is already downloaded locally for instant 100% offline playback!
        val animeId = state.entry?.item?.stableId.orEmpty()
        val offlineRecord = if (animeId.isNotBlank()) {
            MovimeHubApp.appContext?.let { ctx ->
                AnimeDownloadController.getInstance(ctx).findCompletedDownload(
                    animeId = animeId,
                    seasonNumber = seasonNum,
                    episodeNumber = episode.epNum,
                    isMovie = state.isMovie
                )
            }
        } else null

        if (offlineRecord != null && episode.servers.isEmpty()) {
            val offlineStream = buildOfflineAnimeStream(offlineRecord)
            val epLabel = if (state.isMovie) {
                "Offline Movie"
            } else {
                "Offline • S$seasonNum • EP ${episode.epNum} — ${episode.title}"
            }
            latestPlaybackPositionMs = initialResumeMs
            latestPlaybackDurationMs = 0L
            _detailState.update { st ->
                st.copy(
                    browsingSeasonNum = seasonNum,
                    playingSeasonNum = seasonNum,
                    playingEpIndex = epIndex,
                    nowPlayingLabel = epLabel,
                    isResolvingStream = false,
                    playerStatusMessage = "",
                    streams = listOf(offlineStream),
                    fallbackExternalLinks = emptyList(),
                    activeStreamIndex = 0,
                    audioTracks = listOfNotNull(offlineRecord.audioLanguage.takeIf { it.isNotBlank() }),
                    selectedAudioTrack = offlineRecord.audioLanguage,
                    hasTriedHiAnimeRescue = true,
                    currentPlaybackPositionMs = initialResumeMs,
                    currentPlaybackDurationMs = 0L,
                    savedPlaybackPositionMs = initialResumeMs,
                    resumePositionToken = st.resumePositionToken + 1L
                )
            }
            return
        }

        val epLabel = if (state.isMovie) {
            "Movie"
        } else {
            "S$seasonNum • EP ${episode.epNum} — ${episode.title}"
        }
        val isSeamlessSwitch = state.isPlayerExpanded && state.streams.any {
            it.kind != AnimeStreamKind.EMBED || it.offlineDownloadId.isNotBlank()
        }

        _detailState.update { st ->
            if (isSeamlessSwitch) {
                st.copy(
                    browsingSeasonNum = seasonNum,
                    isSwitchingEpisode = true,
                    switchingEpisodeLabel = if (state.isMovie) "LOADING MOVIE..." else "LOADING EPISODE ${episode.epNum}...",
                    playerStatusMessage = "",
                    hasTriedHiAnimeRescue = false
                )
            } else {
                st.copy(
                    browsingSeasonNum = seasonNum,
                    playingSeasonNum = seasonNum,
                    playingEpIndex = epIndex,
                    nowPlayingLabel = epLabel,
                    isResolvingStream = true,
                    isSwitchingEpisode = false,
                    switchingEpisodeLabel = "",
                    playerStatusMessage = if (state.isMovie) "Resolving movie stream…" else "Loading stream…",
                    streams = emptyList(),
                    fallbackExternalLinks = emptyList(),
                    audioTracks = emptyList(),
                    // Keep the user's chosen language across episodes & seasons of the same anime
                    selectedAudioTrack = st.userPreferredAudioLanguage,
                    activeStreamIndex = 0,
                    hasTriedHiAnimeRescue = false,
                    currentPlaybackPositionMs = initialResumeMs,
                    currentPlaybackDurationMs = 0L,
                    savedPlaybackPositionMs = initialResumeMs,
                    resumePositionToken = st.resumePositionToken + 1L
                )
            }
        }
        if (!isSeamlessSwitch) {
            latestPlaybackPositionMs = initialResumeMs
            latestPlaybackDurationMs = 0L
        }

        streamJob = viewModelScope.launch {
            val isWebSeriesEntry = state.entry?.isWebSeries == true
            val queryTitleForJs = state.cleanTitle.ifBlank { state.rawPostTitle }
            val mergeMutex = kotlinx.coroutines.sync.Mutex()
            var hasStartedPlayback = false
            val jsCollectedRef = java.util.concurrent.atomic.AtomicReference<List<AnimeStream>>(emptyList())
            val nativeResolutionRef = java.util.concurrent.atomic.AtomicReference<com.movime.hub.data.anime.AnimeEpisodeStreamResolution?>(null)

            suspend fun publishStreams(
                incomingJs: List<AnimeStream>,
                resolution: com.movime.hub.data.anime.AnimeEpisodeStreamResolution?,
                isFinal: Boolean
            ) {
                mergeMutex.lock()
                try {
                    val combinedRaw = buildList {
                        if (offlineRecord != null) add(buildOfflineAnimeStream(offlineRecord))
                        addAll(incomingJs)
                        resolution?.streams?.let { addAll(it) }
                    }.filter { it.url.isNotBlank() || it.offlineDownloadId.isNotBlank() }

                    val merged = com.movime.hub.data.providers.JsStreamResolver.sortStreamsByBestPriority(
                        combinedRaw.distinctBy { it.url.trimEnd('/') }
                    )

                    if (merged.isEmpty() && !isFinal) return
                    val curSnapshot = _detailState.value
                    val isActivelyPlaying = curSnapshot.isPlayerExpanded || curSnapshot.isPipMinimized
                    val currentlyPlayingUrl = curSnapshot.activeStream?.url.orEmpty()
                    val lockActiveStream = isActivelyPlaying && hasStartedPlayback && currentlyPlayingUrl.isNotBlank()

                    if (!isFinal && lockActiveStream) return
                    if (merged.any { it.kind != com.movime.hub.model.AnimeStreamKind.EMBED || it.offlineDownloadId.isNotBlank() }) {
                        hasStartedPlayback = true
                    }

                    val finalList = if (lockActiveStream) {
                        val existingIdx = merged.indexOfFirst { it.url.trimEnd('/') == currentlyPlayingUrl.trimEnd('/') }
                        if (existingIdx > 0) {
                            buildList {
                                add(merged[existingIdx])
                                merged.forEachIndexed { idx, s -> if (idx != existingIdx) add(s) }
                            }
                        } else {
                            merged
                        }
                    } else {
                        merged
                    }

                    _detailState.update { st ->
                        val activeNow = st.isPlayerExpanded || st.isPipMinimized
                        val stickyLang = st.userPreferredAudioLanguage.trim().ifBlank { "Hindi" }
                        val preferredStreamIdx = if (activeNow && currentlyPlayingUrl.isNotBlank()) {
                            finalList.indexOfFirst {
                                it.url.trimEnd('/') == currentlyPlayingUrl.trimEnd('/')
                            }.coerceAtLeast(0)
                        } else if (finalList.isNotEmpty()) {
                            val startIdx = if (offlineRecord != null) 1 else 0
                            val topLangs = finalList.getOrNull(startIdx)?.langs.orEmpty()
                            if (topLangs.isEmpty() || topLangs.any {
                                    it.equals(stickyLang, ignoreCase = true) ||
                                        it.contains(stickyLang, ignoreCase = true) ||
                                        stickyLang.contains(it, ignoreCase = true)
                                }
                            ) {
                                0
                            } else {
                                val altIdx = finalList.indexOfFirst { stream ->
                                    stream.langs.any {
                                        it.equals(stickyLang, ignoreCase = true) ||
                                            it.contains(stickyLang, ignoreCase = true) ||
                                            stickyLang.contains(it, ignoreCase = true)
                                    }
                                }
                                if (altIdx >= 0) altIdx else 0
                            }
                        } else {
                            0
                        }

                        val topServer = finalList.getOrNull(preferredStreamIdx) ?: finalList.firstOrNull()
                        val topServerLangs = topServer?.langs
                            .orEmpty()
                            .map { it.trim() }
                            .filter { it.isNotBlank() }
                            .distinct()
                        val verifiedTracks = if (topServerLangs.size > 1) {
                            topServerLangs
                        } else {
                            resolution?.detectedAudioTracks.orEmpty().ifEmpty { topServerLangs }
                        }
                        val preferredLang = if (stickyLang.isNotBlank()) {
                            verifiedTracks.firstOrNull {
                                it.equals(stickyLang, ignoreCase = true) ||
                                    it.contains(stickyLang, ignoreCase = true) ||
                                    stickyLang.contains(it, ignoreCase = true)
                            } ?: topServerLangs.firstOrNull()
                                ?: verifiedTracks.firstOrNull().orEmpty()
                        } else {
                            topServerLangs.firstOrNull()
                                ?: verifiedTracks.firstOrNull {
                                    it.equals(st.selectedAudioTrack, ignoreCase = true)
                                }
                                ?: verifiedTracks.firstOrNull().orEmpty()
                        }

                        st.copy(
                            playingSeasonNum = seasonNum,
                            playingEpIndex = epIndex,
                            nowPlayingLabel = epLabel,
                            isResolvingStream = if (isFinal || activeNow) false else true,
                            isSwitchingEpisode = false,
                            switchingEpisodeLabel = "",
                            streams = finalList,
                            fallbackExternalLinks = resolution?.fallbackExternalLinks ?: st.fallbackExternalLinks,
                            activeStreamIndex = if (offlineRecord != null && !lockActiveStream) 0 else preferredStreamIdx,
                            audioTracks = verifiedTracks.ifEmpty { st.audioTracks },
                            selectedAudioTrack = preferredLang.ifBlank { st.selectedAudioTrack },
                            currentPlaybackPositionMs = if (lockActiveStream) st.currentPlaybackPositionMs else initialResumeMs,
                            savedPlaybackPositionMs = if (lockActiveStream) st.savedPlaybackPositionMs else initialResumeMs,
                            resumePositionToken = if (!lockActiveStream && initialResumeMs > 0L) st.resumePositionToken + 1L else st.resumePositionToken,
                            playerStatusMessage = if (finalList.isEmpty() && isFinal) {
                                "No streams available right now"
                            } else {
                                ""
                            }
                        )
                    }
                } finally {
                    mergeMutex.unlock()
                }
            }

            kotlinx.coroutines.coroutineScope {
                val resolverScope = this
                val expectedYearVal = state.entry?.meta?.year.orEmpty()
                val expectedRuntimeVal = state.entry?.meta?.runtimeMinutes ?: 0
                val expectedImdbVal = state.entry?.meta?.imdbId.orEmpty()
                val expectedIsAnimVal = !isWebSeriesEntry && (
                    (state.entry?.meta?.anilistId ?: 0) > 0 ||
                        state.entry?.meta?.genres?.any {
                            it.equals("Animation", ignoreCase = true) || it.equals("Anime", ignoreCase = true)
                        } == true
                    )
                val jsDeferred = async(Dispatchers.IO) {
                    if (queryTitleForJs.isBlank()) return@async emptyList<AnimeStream>()
                    try {
                        com.movime.hub.data.providers.JsStreamResolver.resolveInParallel(
                            queryTitle = queryTitleForJs,
                            seasonNumber = seasonNum,
                            episodeNumber = episode.epNum.coerceAtLeast(1),
                            isMovie = state.isMovie,
                            isWebSeries = isWebSeriesEntry,
                            altTitles = state.entry?.allSearchTitles.orEmpty(),
                            expectedYear = expectedYearVal,
                            expectedRuntimeMin = expectedRuntimeVal,
                            imdbId = expectedImdbVal,
                            expectedIsAnimation = expectedIsAnimVal,
                            onPartialStreamsReady = { snapshot ->
                                jsCollectedRef.set(snapshot)
                                resolverScope.launch {
                                    publishStreams(
                                        incomingJs = snapshot,
                                        resolution = nativeResolutionRef.get(),
                                        isFinal = false
                                    )
                                }
                            }
                        )
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        emptyList()
                    }
                }

                val nativeDeferred = async(Dispatchers.IO) {
                    try {
                        repository.resolveEpisodeStreams(
                            episode = episode,
                            activeRawPostTitle = state.rawPostTitle,
                            cleanTitle = state.cleanTitle,
                            seasonNumber = seasonNum,
                            isMovie = state.isMovie,
                            altTitles = state.entry?.allSearchTitles.orEmpty(),
                            anilistId = state.entry?.meta?.anilistId ?: 0,
                            malId = state.entry?.meta?.malId ?: 0,
                            expectedYear = expectedYearVal
                        )
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        com.movime.hub.data.anime.AnimeEpisodeStreamResolution(
                            streams = emptyList(),
                            fallbackExternalLinks = emptyList(),
                            detectedAudioTracks = emptyList()
                        )
                    }
                }

                val resNative = nativeDeferred.await()
                nativeResolutionRef.set(resNative)
                if (resNative.streams.isNotEmpty()) {
                    publishStreams(
                        incomingJs = jsCollectedRef.get(),
                        resolution = resNative,
                        isFinal = false
                    )
                }

                val resJs = jsDeferred.await()
                jsCollectedRef.set(resJs)

                publishStreams(
                    incomingJs = resJs,
                    resolution = resNative,
                    isFinal = true
                )
            }
            flushActiveWatchHistory(forceSync = true)
        }
    }

    @Volatile
    private var latestPlaybackPositionMs: Long = 0L

    @Volatile
    private var latestPlaybackDurationMs: Long = 0L

    fun stepEpisode(delta: Int) {
        val st = _detailState.value
        val episodes = st.playingEpisodes
        val nextIndex = st.playingEpIndex + delta
        if (nextIndex in episodes.indices) {
            selectEpisodeInternal(seasonNum = st.playingSeasonNum, epIndex = nextIndex)
        }
    }

    fun updatePlaybackPosition(positionMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        val st = _detailState.value
        if (!st.isResolvingStream && !st.isLoadingSeasons && st.playingEpIndex >= 0) {
            latestPlaybackPositionMs = safePos
        }
    }

    fun updatePlaybackProgress(positionMs: Long, durationMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        val st = _detailState.value
        if ((!st.isOpen && !st.isPipMinimized) || st.isResolvingStream || st.isLoadingSeasons || st.playingEpIndex < 0) return
        latestPlaybackPositionMs = safePos
        if (safeDur > 0L) {
            latestPlaybackDurationMs = safeDur
            if (kotlin.math.abs(st.currentPlaybackDurationMs - safeDur) > 5_000L) {
                _detailState.update { cur -> cur.copy(currentPlaybackDurationMs = safeDur) }
            }
        }
        flushActiveWatchHistory(forceSync = false)
    }

    private fun flushActiveWatchHistory(forceSync: Boolean) {
        val st = _detailState.value
        if ((!st.isOpen && !st.isPipMinimized) || st.playingEpIndex < 0) return
        val entry = st.entry ?: return
        val ep = st.playingEpisodes.getOrNull(st.playingEpIndex) ?: return
        val ctx = MovimeHubApp.appContext ?: return
        AnimeLibraryRepository.getInstance(ctx).recordWatchProgress(
            entry = entry,
            cleanTitle = st.cleanTitle,
            isMovie = st.isMovie,
            seasonNumber = st.playingSeasonNum,
            episodeNumber = ep.epNum,
            episodeTitle = ep.title,
            positionMs = latestPlaybackPositionMs,
            durationMs = latestPlaybackDurationMs,
            forceSync = forceSync
        )
    }

    /**
     * Dynamically populates the Audio selector from ExoPlayer's `currentTracks` (`C.TRACK_TYPE_AUDIO`)
     * when playing a native `.m3u8`/`.mp4` stream so only real embedded audio tracks are shown,
     * while preserving multi-stream language choices (such as separate English Dub and Japanese Sub streams)
     * and the user's chosen `selectedAudioTrack`.
     */
    fun onEmbeddedAudioTracksDetected(realTracks: List<String>, activeTrack: String) {
        val cleaned = realTracks.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (cleaned.isEmpty()) return
        _detailState.update { st ->
            val currentStreamLangs = st.activeStream?.let { act ->
                (act.langs + act.qualityVariants.map { it.language })
                    .map { it.trim() }
                    .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                    .distinctBy { it.lowercase() }
            }.orEmpty()
            val allStreamLangs = st.streams.flatMap { s ->
                s.langs + s.qualityVariants.map { it.language }
            }
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                .distinctBy { it.lowercase() }

            val nonGenericDetected = cleaned.filter {
                !it.startsWith("Audio Track", ignoreCase = true) &&
                    !it.equals("Default", ignoreCase = true) &&
                    !it.equals("Unknown", ignoreCase = true)
            }

            // Always show ALL available languages across ALL servers for this movie/anime,
            // merging any real embedded ExoPlayer audio tracks that aren't already listed.
            val effectiveTracks = if (allStreamLangs.isNotEmpty()) {
                val merged = LinkedHashMap<String, String>()
                allStreamLangs.forEach { lang ->
                    merged.putIfAbsent(lang.lowercase(), lang)
                }
                if (nonGenericDetected.size > 1) {
                    nonGenericDetected.forEach { lang ->
                        merged.putIfAbsent(lang.lowercase(), lang)
                    }
                }
                merged.values.toList()
            } else if (nonGenericDetected.isNotEmpty()) {
                nonGenericDetected
            } else {
                currentStreamLangs.ifEmpty { cleaned }
            }

            val desiredLang = st.userPreferredAudioLanguage.ifBlank { st.selectedAudioTrack }
            val selected = if (cleaned.size <= 1 && currentStreamLangs.size == 1 && desiredLang.isBlank()) {
                currentStreamLangs.first()
            } else {
                val userChosenMatch = effectiveTracks.firstOrNull {
                    it.equals(desiredLang, ignoreCase = true)
                } ?: effectiveTracks.firstOrNull {
                    desiredLang.isNotBlank() &&
                        (it.contains(desiredLang, ignoreCase = true) ||
                            desiredLang.contains(it, ignoreCase = true))
                }
                userChosenMatch
                    ?: effectiveTracks.firstOrNull { it.equals(activeTrack, ignoreCase = true) }
                    ?: currentStreamLangs.firstOrNull()
                    ?: effectiveTracks.firstOrNull().orEmpty()
            }

            if (st.audioTracks == effectiveTracks && st.selectedAudioTrack == selected) {
                return@update st
            }

            st.copy(
                audioTracks = effectiveTracks,
                selectedAudioTrack = selected
            )
        }
    }

    fun selectStream(index: Int, currentPositionOverrideMs: Long? = null) {
        _detailState.update { st ->
            if (index !in st.streams.indices) return@update st.copy(pickerMode = AnimePickerMode.NONE)
            val resumeMs = (currentPositionOverrideMs ?: maxOf(latestPlaybackPositionMs, st.currentPlaybackPositionMs))
                .coerceAtLeast(st.savedPlaybackPositionMs)
            val nextStream = st.streams[index]
            val nextStreamLangs = (nextStream.langs + nextStream.qualityVariants.map { it.language })
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                .distinctBy { it.lowercase() }
            val allStreamLangs = st.streams.flatMap { s ->
                s.langs + s.qualityVariants.map { it.language }
            }
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                .distinctBy { it.lowercase() }
            val nextAudioTracks = allStreamLangs.ifEmpty { nextStreamLangs }
            val stickyLang = st.userPreferredAudioLanguage.trim()
            val chosenTrack = if (nextStreamLangs.size == 1) {
                nextStreamLangs.first()
            } else if (stickyLang.isNotBlank()) {
                nextAudioTracks.firstOrNull {
                    it.equals(stickyLang, ignoreCase = true) ||
                        it.contains(stickyLang, ignoreCase = true) ||
                        stickyLang.contains(it, ignoreCase = true)
                } ?: if (nextAudioTracks.isEmpty()) stickyLang else nextAudioTracks.firstOrNull().orEmpty()
            } else {
                nextAudioTracks.firstOrNull().orEmpty()
            }
            st.copy(
                activeStreamIndex = index,
                audioTracks = nextAudioTracks,
                selectedAudioTrack = chosenTrack,
                currentPlaybackPositionMs = resumeMs,
                savedPlaybackPositionMs = resumeMs,
                resumePositionToken = st.resumePositionToken + 1L,
                pickerMode = AnimePickerMode.NONE
            )
        }
    }

    /**
     * Silently rescues playback with Tier 4 HiAnime (English Dub / Japanese Sub) ONLY when
     * every primary Hindi/Multi-Audio server failed or timed out at runtime.
     */
    fun rescueActiveEpisodeWithHiAnime() {
        val st = _detailState.value
        if (!st.isOpen || st.hasTriedHiAnimeRescue || st.isResolvingStream) return
        val alreadyHasHiAnime = st.streams.any {
            it.sourceName.equals(HiAnimeScraper.SOURCE_NAME, ignoreCase = true) ||
                it.label.startsWith("HiAnime", ignoreCase = true)
        }
        if (alreadyHasHiAnime) {
            _detailState.update { it.copy(hasTriedHiAnimeRescue = true) }
            return
        }
        val seasonNum = st.playingSeasonNum
        val epIndex = st.playingEpIndex
        val episode = st.playingEpisodes.getOrNull(epIndex) ?: return
        val targetEpNum = episode.epNum.coerceAtLeast(1)
        val queryTitle = st.cleanTitle.ifBlank { st.rawPostTitle }
        val altTitles = st.entry?.allSearchTitles.orEmpty()
        val anilistId = st.entry?.meta?.anilistId ?: 0
        val malId = st.entry?.meta?.malId ?: 0
        val isMovie = st.isMovie

        _detailState.update { it.copy(hasTriedHiAnimeRescue = true) }

        viewModelScope.launch {
            val rescue = repository.resolveHiAnimeRescueStreams(
                animeTitle = queryTitle,
                seasonNumber = seasonNum,
                episodeNumber = targetEpNum,
                isMovie = isMovie,
                altTitles = altTitles,
                anilistId = anilistId,
                malId = malId
            )
            if (rescue.streams.isEmpty()) return@launch

            _detailState.update { cur ->
                // Ignore stale rescue if user already switched episodes or closed detail
                if (!cur.isOpen || cur.playingSeasonNum != seasonNum || cur.playingEpIndex != epIndex) {
                    return@update cur
                }
                val startIdx = cur.streams.size
                val mergedStreams = cur.streams + rescue.streams
                val rescueLangs = rescue.detectedAudioTracks.ifEmpty {
                    rescue.streams.flatMap { it.langs }.filter { it.isNotBlank() }.distinct()
                }
                val firstRescueLang = rescue.streams.firstOrNull()?.langs?.firstOrNull()
                    ?: rescueLangs.firstOrNull()
                    ?: cur.selectedAudioTrack
                cur.copy(
                    streams = mergedStreams,
                    activeStreamIndex = startIdx,
                    audioTracks = rescueLangs.ifEmpty { cur.audioTracks },
                    selectedAudioTrack = firstRescueLang,
                    playerStatusMessage = ""
                )
            }
        }
    }

    fun selectAudioTrack(lang: String, currentPositionOverrideMs: Long? = null) {
        _detailState.update { st ->
            val currentStream = st.activeStream
            val isNativePlayerActive = currentStream != null &&
                (currentStream.kind == AnimeStreamKind.HLS ||
                    currentStream.kind == AnimeStreamKind.VIDEO)

            val currentHasMultipleEmbeddedLangs = (currentStream?.langs?.size ?: 0) > 1
            val currentMatchesLang = currentStream?.langs?.any {
                it.equals(lang, ignoreCase = true) ||
                    it.contains(lang, ignoreCase = true) ||
                    lang.contains(it, ignoreCase = true)
            } == true || currentStream?.qualityVariants?.any {
                it.language.equals(lang, ignoreCase = true) ||
                    it.language.contains(lang, ignoreCase = true) ||
                    lang.contains(it.language, ignoreCase = true)
            } == true

            // If playing a multi-audio HLS stream (Ravok / Zephyrix) or the current stream already carries this language,
            // keep the current stream active so ExoPlayer / variant switches instantaneously!
            if (isNativePlayerActive && (currentHasMultipleEmbeddedLangs || currentMatchesLang)) {
                return@update st.copy(
                    selectedAudioTrack = lang,
                    userPreferredAudioLanguage = lang,
                    pickerMode = AnimePickerMode.NONE
                )
            }

            // Otherwise, switch to the server that carries the selected language
            val resumeMs = (currentPositionOverrideMs ?: maxOf(latestPlaybackPositionMs, st.currentPlaybackPositionMs))
                .coerceAtLeast(st.savedPlaybackPositionMs)
            val matchingIndex = st.streams.indexOfFirst { stream ->
                stream.langs.any {
                    it.equals(lang, ignoreCase = true) ||
                        it.contains(lang, ignoreCase = true) ||
                        lang.contains(it, ignoreCase = true)
                } || stream.qualityVariants.any {
                    it.language.equals(lang, ignoreCase = true) ||
                        it.language.contains(lang, ignoreCase = true) ||
                        lang.contains(it.language, ignoreCase = true)
                } || stream.label.contains(lang, ignoreCase = true)
            }
            val nextStreamIdx = if (matchingIndex >= 0) matchingIndex else st.activeStreamIndex
            st.copy(
                selectedAudioTrack = lang,
                userPreferredAudioLanguage = lang,
                activeStreamIndex = nextStreamIdx,
                currentPlaybackPositionMs = resumeMs,
                savedPlaybackPositionMs = resumeMs,
                resumePositionToken = st.resumePositionToken + 1L,
                pickerMode = AnimePickerMode.NONE
            )
        }
    }

    fun openPicker(mode: AnimePickerMode) {
        _detailState.update { it.copy(pickerMode = mode) }
    }

    fun closePicker() {
        _detailState.update { it.copy(pickerMode = AnimePickerMode.NONE) }
    }

    fun openPlaySourceSheet() {
        val st = _detailState.value
        _detailState.update { it.copy(showPlaySourceSheet = true, isPlayerExpanded = false) }
        if (st.streams.isEmpty() && !st.isResolvingStream && !st.isLoadingSeasons) {
            val targetSeason = st.playingSeasonNum.coerceAtLeast(1)
            val eps = st.seasonsMap[targetSeason]?.episodes.orEmpty()
            val targetIdx = if (st.playingEpIndex in eps.indices) st.playingEpIndex else 0
            if (eps.isNotEmpty()) {
                selectEpisode(targetIdx)
            } else {
                resolveDirectStreamsForCurrentTitle()
            }
        }
    }

    fun openPlaySourceSheetForEpisode(epIndex: Int) {
        val st = _detailState.value
        val browsingSeason = st.browsingSeasonNum.coerceAtLeast(1)
        val sameEpisode = browsingSeason == st.playingSeasonNum && epIndex == st.playingEpIndex
        _detailState.update { it.copy(showPlaySourceSheet = true, isPlayerExpanded = false) }
        if (!sameEpisode || (st.streams.isEmpty() && !st.isResolvingStream)) {
            selectEpisode(epIndex)
        }
    }

    private fun resolveDirectStreamsForCurrentTitle() {
        val st = _detailState.value
        val queryTitle = st.cleanTitle.ifBlank { st.rawPostTitle }
        if (queryTitle.isBlank()) return
        streamJob?.cancel()
        val isWebSeriesEntry = st.entry?.isWebSeries == true
        val expectedYearVal = st.entry?.meta?.year.orEmpty()
        val expectedRuntimeVal = st.entry?.meta?.runtimeMinutes ?: 0
        val expectedImdbVal = st.entry?.meta?.imdbId.orEmpty()
        val expectedIsAnimVal = !isWebSeriesEntry && (
            (st.entry?.meta?.anilistId ?: 0) > 0 ||
                st.entry?.meta?.genres?.any {
                    it.equals("Animation", ignoreCase = true) || it.equals("Anime", ignoreCase = true)
                } == true
            )
        _detailState.update {
            it.copy(
                isResolvingStream = true,
                playerStatusMessage = if (st.isMovie) "Finding movie streams…" else "Finding streams…"
            )
        }
        streamJob = viewModelScope.launch {
            val finalStreams = try {
                com.movime.hub.data.providers.JsStreamResolver.resolveInParallel(
                    queryTitle = queryTitle,
                    seasonNumber = st.playingSeasonNum.coerceAtLeast(1),
                    episodeNumber = (st.playingEpIndex + 1).coerceAtLeast(1),
                    isMovie = st.isMovie,
                    isWebSeries = isWebSeriesEntry,
                    altTitles = st.entry?.allSearchTitles.orEmpty(),
                    expectedYear = expectedYearVal,
                    expectedRuntimeMin = expectedRuntimeVal,
                    imdbId = expectedImdbVal,
                    expectedIsAnimation = expectedIsAnimVal,
                    onPartialStreamsReady = { snapshot ->
                        _detailState.update { cur ->
                            cur.copy(
                                streams = snapshot,
                                isResolvingStream = true,
                                playerStatusMessage = ""
                            )
                        }
                    }
                )
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                emptyList()
            }
            _detailState.update { cur ->
                cur.copy(
                    streams = finalStreams,
                    isResolvingStream = false,
                    activeStreamIndex = 0,
                    playerStatusMessage = if (finalStreams.isEmpty()) "No streams available right now" else ""
                )
            }
        }
    }

    fun dismissPlaySourceSheet() {
        _detailState.update { it.copy(showPlaySourceSheet = false) }
    }

    fun launchDirectPlayback(epIndex: Int? = null) {
        val st = _detailState.value
        if (epIndex != null) {
            selectEpisode(epIndex)
        } else if (st.streams.isEmpty() && !st.isResolvingStream && !st.isLoadingSeasons) {
            val targetSeason = st.playingSeasonNum.coerceAtLeast(1)
            val eps = st.seasonsMap[targetSeason]?.episodes.orEmpty()
            val targetIdx = if (st.playingEpIndex in eps.indices) st.playingEpIndex else 0
            if (eps.isNotEmpty()) {
                selectEpisode(targetIdx)
            } else {
                resolveDirectStreamsForCurrentTitle()
            }
        }
        _detailState.update {
            it.copy(
                showPlaySourceSheet = false,
                isPlayerExpanded = true,
                isPipMinimized = false
            )
        }
    }

    fun selectEpisodeFromDrawer(seasonNum: Int, epIndex: Int) {
        val targetSeason = _detailState.value.seasonsMap[seasonNum]
        if (targetSeason == null || targetSeason.episodes.isNullOrEmpty()) {
            selectSeason(seasonNum)
            return
        }
        selectEpisodeInternal(seasonNum = seasonNum, epIndex = epIndex)
    }

    fun retryActiveEpisode() {
        val st = _detailState.value
        val targetSeason = st.playingSeasonNum.coerceAtLeast(1)
        val eps = st.seasonsMap[targetSeason]?.episodes.orEmpty()
        if (eps.isNotEmpty()) {
            val targetIdx = if (st.playingEpIndex in eps.indices) st.playingEpIndex else 0
            val resumeMs = maxOf(latestPlaybackPositionMs, st.savedPlaybackPositionMs)
            selectEpisodeInternal(seasonNum = targetSeason, epIndex = targetIdx, initialResumeMs = resumeMs)
        } else {
            resolveDirectStreamsForCurrentTitle()
        }
    }

    fun expandPlayer() {
        _detailState.update {
            it.copy(
                isOpen = true,
                isPlayerExpanded = true,
                isPipMinimized = false,
                showPlaySourceSheet = false
            )
        }
    }

    fun collapsePlayer() {
        flushActiveWatchHistory(forceSync = true)
        _detailState.update {
            it.copy(
                isPlayerExpanded = false,
                isPipMinimized = it.streams.isNotEmpty(),
                isSwitchingEpisode = false,
                switchingEpisodeLabel = ""
            )
        }
    }

    fun closePip() {
        flushActiveWatchHistory(forceSync = true)
        val wasOpen = _detailState.value.isOpen
        if (!wasOpen) {
            detailJob?.cancel()
            streamJob?.cancel()
            castJob?.cancel()
            recsJob?.cancel()
            _detailState.update { AnimeDetailUiState(isOpen = false) }
        } else {
            _detailState.update {
                it.copy(
                    isPipMinimized = false,
                    isPlayerExpanded = false,
                    isSwitchingEpisode = false,
                    switchingEpisodeLabel = ""
                )
            }
        }
    }

    fun playSelectedSource(
        streamIndex: Int,
        variantUrl: String? = null,
        streamUrl: String? = null
    ) {
        _detailState.update { st ->
            if (st.streams.isEmpty()) return@update st.copy(showPlaySourceSheet = false)
            val resolvedIndex = if (!streamUrl.isNullOrBlank()) {
                st.streams.indexOfFirst { it.url.trimEnd('/') == streamUrl.trimEnd('/') }
                    .takeIf { it >= 0 }
                    ?: streamIndex.coerceIn(0, st.streams.lastIndex)
            } else {
                streamIndex.coerceIn(0, st.streams.lastIndex)
            }
            val targetStream = st.streams[resolvedIndex]
            var nextLang = st.selectedAudioTrack
            val updatedStreams = if (!variantUrl.isNullOrBlank() && targetStream.url != variantUrl) {
                val chosenVariant = targetStream.qualityVariants.firstOrNull { it.url == variantUrl }
                if (chosenVariant != null) {
                    val mergedHeaders = buildMap {
                        putAll(targetStream.headers)
                        putAll(chosenVariant.headers)
                    }
                    if (chosenVariant.language.isNotBlank() && !chosenVariant.language.equals("Original Audio", true)) {
                        nextLang = chosenVariant.language
                    }
                    val patched = targetStream.copy(
                        url = chosenVariant.url,
                        kind = if (chosenVariant.isHls) AnimeStreamKind.HLS else AnimeStreamKind.VIDEO,
                        headers = mergedHeaders,
                        qualityLabel = chosenVariant.label,
                        sizeBytes = if (chosenVariant.sizeBytes > 0L) chosenVariant.sizeBytes else targetStream.sizeBytes
                    )
                    st.streams.toMutableList().apply { set(resolvedIndex, patched) }
                } else {
                    st.streams
                }
            } else {
                st.streams
            }
            st.copy(
                streams = updatedStreams,
                activeStreamIndex = resolvedIndex,
                selectedAudioTrack = nextLang,
                isResolvingStream = false,
                playerStatusMessage = "",
                showPlaySourceSheet = false,
                isPlayerExpanded = true,
                isPipMinimized = false
            )
        }
    }
}
