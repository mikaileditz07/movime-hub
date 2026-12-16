package com.movime.hub.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.movime.hub.BuildConfig
import com.movime.hub.MovimeApp
import com.movime.hub.data.UnifiedMediaRepository
import com.movime.hub.data.anime.AnimeHubRepository
import com.movime.hub.data.anime.HDHub4uScraper
import com.movime.hub.data.local.MovimeLocalStore
import com.movime.hub.data.local.MovimeUpdateInfo
import com.movime.hub.model.AnimeCategorySection
import com.movime.hub.model.AnimeDetailUiState
import com.movime.hub.model.AnimeDownloadRecord
import com.movime.hub.model.AnimeHubUiState
import com.movime.hub.model.AnimePickerMode
import com.movime.hub.model.EnrichedAnimeEntry
import com.movime.hub.model.getAnimeFranchiseKey
import com.movime.hub.ui.anime.AnimeHubViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MovimeViewModel : ViewModel() {

    private val unifiedRepo = UnifiedMediaRepository()
    private val animeRepo = AnimeHubRepository()
    private val delegateVm = AnimeHubViewModel(animeRepo)

    private val _uiState = MutableStateFlow(AnimeHubUiState())
    val uiState: StateFlow<AnimeHubUiState> = _uiState.asStateFlow()

    val detailState: StateFlow<AnimeDetailUiState> = delegateVm.detailState

    private val _pendingUpdate = MutableStateFlow<MovimeUpdateInfo?>(null)
    val pendingUpdate: StateFlow<MovimeUpdateInfo?> = _pendingUpdate.asStateFlow()

    private val _activeDomains = MutableStateFlow(
        listOf(
            "AnimeSalt" to unifiedRepo.animeSaltBaseUrl,
            "WatchAnimeWorld" to unifiedRepo.watchAnimeWorldBaseUrl,
            "RareAnimes" to unifiedRepo.rareAnimesBaseUrl,
            "HiAnime" to unifiedRepo.hiAnimeBaseUrl,
            "HDHub4u" to unifiedRepo.hdHub4uBaseUrl
        )
    )
    val activeDomains: StateFlow<List<Pair<String, String>>> = _activeDomains.asStateFlow()

    private var homeSyncJob: Job? = null
    private var searchJob: Job? = null

    init {
        syncHomeAndRemoteConfig(showUpdateEvenIfCurrent = false)
    }

    fun syncHomeAndRemoteConfig(showUpdateEvenIfCurrent: Boolean = false) {
        homeSyncJob?.cancel()
        val cached = animeRepo.getCachedHomeFeed()
        if (cached != null && (cached.categories.isNotEmpty() || cached.heroSlides.isNotEmpty())) {
            _uiState.update { st ->
                st.copy(
                    isHomeLoading = false,
                    heroSlides = cached.heroSlides,
                    categories = cached.categories
                )
            }
        }

        homeSyncJob = viewModelScope.launch {
            _uiState.update { st ->
                st.copy(isHomeLoading = st.categories.isEmpty(), errorMessage = null)
            }
            val snapshot = unifiedRepo.syncRemoteConfigAndGist()
            _activeDomains.value = listOf(
                "AnimeSalt" to snapshot.animeSaltBaseUrl,
                "WatchAnimeWorld" to snapshot.watchAnimeWorldBaseUrl,
                "RareAnimes" to snapshot.rareAnimesBaseUrl,
                "HiAnime" to snapshot.hiAnimeBaseUrl,
                "HDHub4u" to snapshot.hdHub4uBaseUrl
            )

            if (snapshot.updateInfo.latestVersionCode > BuildConfig.VERSION_CODE || showUpdateEvenIfCurrent) {
                if (snapshot.updateInfo.latestVersionCode > BuildConfig.VERSION_CODE) {
                    _pendingUpdate.value = snapshot.updateInfo
                }
            }

            val resolvedHeroes = snapshot.heroBanners.take(8).map { raw ->
                async { animeRepo.enrichSingleGistEntry(raw, fallbackRatio = "16:9", fallbackFocusX = 50) }
            }.awaitAll().filterNotNull()

            val resolvedCats = snapshot.categories.mapIndexed { idx, cat ->
                async { animeRepo.resolveCategorySection(cat, maxItems = 12, categoryIndex = idx) }
            }.awaitAll().filter { it.entries.isNotEmpty() }

            val finalHeroes = resolvedHeroes.ifEmpty {
                val seen = HashSet<String>()
                resolvedCats.flatMap { it.entries }
                    .filter { seen.add(getAnimeFranchiseKey(it.item.rawTitle)) }
                    .take(5)
            }

            _uiState.update { st ->
                st.copy(
                    syncStatus = snapshot.syncStatus,
                    isHomeLoading = false,
                    heroSlides = finalHeroes.ifEmpty { st.heroSlides },
                    categories = resolvedCats.ifEmpty { st.categories }
                )
            }
        }
    }

    fun dismissUpdateDialog() {
        _pendingUpdate.value = null
    }

    fun onSearchInputChanged(query: String) {
        _uiState.update { it.copy(searchInput = query) }
    }

    fun submitUnifiedSearch(rawQuery: String = _uiState.value.searchInput) {
        val clean = rawQuery.trim()
        if (clean.isEmpty()) {
            clearSearch()
            return
        }
        MovimeApp.appContext?.let { ctx ->
            MovimeLocalStore.getInstance(ctx).addRecentSearch(clean)
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { st ->
                st.copy(
                    searchInput = clean,
                    activeSearchQuery = clean,
                    activeCategoryView = null,
                    isSearching = true,
                    searchResults = emptyList()
                )
            }
            val results = unifiedRepo.searchUnifiedAll(clean)
            _uiState.update { st ->
                st.copy(isSearching = false, searchResults = results)
            }
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        _uiState.update { st ->
            st.copy(
                searchInput = "",
                activeSearchQuery = "",
                isSearching = false,
                searchResults = emptyList(),
                activeCategoryView = null
            )
        }
    }

    fun selectCategorySeeAll(category: AnimeCategorySection) {
        searchJob?.cancel()
        _uiState.update { st ->
            st.copy(
                searchInput = "",
                activeSearchQuery = "",
                isSearching = false,
                searchResults = emptyList(),
                activeCategoryView = category
            )
        }
    }

    fun openDetail(
        entry: EnrichedAnimeEntry,
        resumeSeasonNum: Int? = null,
        resumeEpisodeNum: Int? = null,
        resumePositionMs: Long = 0L
    ) {
        if (entry.item.sourceName.equals(HDHub4uScraper.SOURCE_NAME, ignoreCase = true) ||
            entry.item.url.contains("hdhub4u", ignoreCase = true)
        ) {
            viewModelScope.launch {
                val (seasons, streams) = unifiedRepo.resolveHdHubMovieToSeasonAndStreams(entry.item.url)
                if (seasons.isNotEmpty() && streams.isNotEmpty()) {
                    delegateVm.openDetail(entry, resumeSeasonNum, resumeEpisodeNum, resumePositionMs)
                } else {
                    delegateVm.openDetail(entry, resumeSeasonNum, resumeEpisodeNum, resumePositionMs)
                }
            }
        } else {
            delegateVm.openDetail(entry, resumeSeasonNum, resumeEpisodeNum, resumePositionMs)
        }
    }

    fun openOfflineDownload(record: AnimeDownloadRecord, siblings: List<AnimeDownloadRecord>) {
        delegateVm.openOfflineDownload(record, siblings)
    }

    fun closeDetail() = delegateVm.closeDetail()
    fun selectSeason(seasonNum: Int) = delegateVm.selectSeason(seasonNum)
    fun selectEpisode(epIndex: Int) = delegateVm.selectEpisode(epIndex)
    fun stepEpisode(delta: Int) = delegateVm.stepEpisode(delta)
    fun selectStream(index: Int) = delegateVm.selectStream(index)
    fun selectAudioTrack(lang: String) = delegateVm.selectAudioTrack(lang)
    fun openPicker(mode: AnimePickerMode) = delegateVm.openPicker(mode)
    fun closePicker() = delegateVm.closePicker()
    fun updatePlaybackProgress(pos: Long, dur: Long) = delegateVm.updatePlaybackProgress(pos, dur)
    fun onEmbeddedAudioTracksDetected(tracks: List<String>, active: String) =
        delegateVm.onEmbeddedAudioTracksDetected(tracks, active)
}
