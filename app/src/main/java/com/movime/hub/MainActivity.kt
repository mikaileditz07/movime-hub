package com.movime.hub

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.movime.hub.data.UnifiedMediaRepository
import com.movime.hub.data.anime.AnimeDownloadController
import com.movime.hub.data.anime.MovimeStreamResolverPolicy
import com.movime.hub.data.local.MovimeLocalStore
import com.movime.hub.data.local.MovimeUpdateInfo
import com.movime.hub.ui.MovimeFloatingLiquidNavBar
import com.movime.hub.ui.MovimeLibraryScreen
import com.movime.hub.ui.MovimeNotesScreen
import com.movime.hub.ui.MovimeSettingsScreen
import com.movime.hub.ui.MovimeTab
import com.movime.hub.ui.MovimeUpdateDialog
import com.movime.hub.ui.rememberNavbarCollapseConnection
import com.movime.hub.ui.anime.AnimeDetailOverlay
import com.movime.hub.ui.anime.AnimeHubScreen
import com.movime.hub.ui.anime.AnimeHubViewModel
import com.movime.hub.ui.theme.MovimeHubTheme
import com.movime.hub.ui.theme.PitchBlack
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            MovimeHubTheme {
                val scope = rememberCoroutineScope()
                val localStore = remember { MovimeLocalStore.getInstance(applicationContext) }
                val downloadController = remember { AnimeDownloadController.getInstance(applicationContext) }
                val unifiedRepo = remember { UnifiedMediaRepository() }
                val animeViewModel: AnimeHubViewModel = viewModel()

                val detailState by animeViewModel.detailState.collectAsStateWithLifecycle()
                val settings by localStore.settings.collectAsStateWithLifecycle()

                var selectedTab by remember { mutableStateOf(MovimeTab.HOME) }
                var isNavCollapsed by remember { mutableStateOf(false) }
                var homeScrollTopSignal by remember { mutableIntStateOf(0) }
                var activeUpdatePopup by remember { mutableStateOf<MovimeUpdateInfo?>(null) }
                var domainList by remember {
                    mutableStateOf(
                        listOf(
                            "AnimeSalt" to unifiedRepo.animeSaltBaseUrl,
                            "WatchAnimeWorld" to unifiedRepo.watchAnimeWorldBaseUrl,
                            "RareAnimes" to unifiedRepo.rareAnimesBaseUrl,
                            "HiAnime" to unifiedRepo.hiAnimeBaseUrl,
                            "HDHub4u" to unifiedRepo.hdHub4uBaseUrl
                        )
                    )
                }

                LaunchedEffect(settings.enableDohIpv4Dns) {
                    MovimeStreamResolverPolicy.isDohEnabled = settings.enableDohIpv4Dns
                }

                LaunchedEffect(Unit) {
                    val snapshot = unifiedRepo.syncRemoteConfigAndGist()
                    domainList = listOf(
                        "AnimeSalt" to snapshot.animeSaltBaseUrl,
                        "WatchAnimeWorld" to snapshot.watchAnimeWorldBaseUrl,
                        "RareAnimes" to snapshot.rareAnimesBaseUrl,
                        "HiAnime" to snapshot.hiAnimeBaseUrl,
                        "HDHub4u" to snapshot.hdHub4uBaseUrl
                    )
                    if (snapshot.updateInfo.latestVersionCode > BuildConfig.VERSION_CODE) {
                        activeUpdatePopup = snapshot.updateInfo
                    }
                }

                val collapseConnection = rememberNavbarCollapseConnection { collapsed ->
                    if (selectedTab == MovimeTab.HOME) {
                        isNavCollapsed = collapsed
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(PitchBlack)
                        .nestedScroll(collapseConnection)
                ) {
                    when (selectedTab) {
                        MovimeTab.HOME -> {
                            AnimeHubScreen(
                                animeViewModel = animeViewModel,
                                onOpenProfile = { selectedTab = MovimeTab.SETTINGS },
                                onOpenLibrary = { selectedTab = MovimeTab.LIBRARY },
                                scrollToTopSignal = homeScrollTopSignal,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        MovimeTab.LIBRARY -> {
                            MovimeLibraryScreen(
                                localStore = localStore,
                                downloadController = downloadController,
                                onOpenSavedOrHistory = { entry, sNum, eNum, posMs ->
                                    animeViewModel.openDetail(
                                        entry = entry,
                                        resumeSeasonNum = sNum,
                                        resumeEpisodeNum = eNum,
                                        resumePositionMs = posMs
                                    )
                                },
                                onOpenOfflineRecord = { record, siblings ->
                                    animeViewModel.openOfflineDownload(record, siblings)
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        MovimeTab.NOTES -> {
                            MovimeNotesScreen(
                                localStore = localStore,
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        MovimeTab.SETTINGS -> {
                            MovimeSettingsScreen(
                                localStore = localStore,
                                downloadController = downloadController,
                                activeDomainsSummary = domainList,
                                onManualSync = {
                                    scope.launch {
                                        val snap = unifiedRepo.syncRemoteConfigAndGist()
                                        domainList = listOf(
                                            "AnimeSalt" to snap.animeSaltBaseUrl,
                                            "WatchAnimeWorld" to snap.watchAnimeWorldBaseUrl,
                                            "RareAnimes" to snap.rareAnimesBaseUrl,
                                            "HiAnime" to snap.hiAnimeBaseUrl,
                                            "HDHub4u" to snap.hdHub4uBaseUrl
                                        )
                                        animeViewModel.refreshHomeFeed()
                                        Toast.makeText(this@MainActivity, "Synced live domains & Gist!", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onCheckUpdates = {
                                    scope.launch {
                                        val snap = unifiedRepo.syncRemoteConfigAndGist()
                                        if (snap.updateInfo.latestVersionCode > BuildConfig.VERSION_CODE) {
                                            activeUpdatePopup = snap.updateInfo
                                        } else {
                                            Toast.makeText(this@MainActivity, "You are on the latest version!", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    if (!detailState.isOpen) {
                        MovimeFloatingLiquidNavBar(
                            selectedTab = selectedTab,
                            isCollapsed = isNavCollapsed && selectedTab == MovimeTab.HOME,
                            onSelectTab = { tab ->
                                if (tab == MovimeTab.HOME && selectedTab == MovimeTab.HOME) {
                                    homeScrollTopSignal += 1
                                }
                                selectedTab = tab
                                isNavCollapsed = false
                            },
                            onExpandFromCollapsed = { isNavCollapsed = false },
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }

                    AnimeDetailOverlay(
                        detailState = detailState,
                        onClose = { animeViewModel.closeDetail() },
                        onSelectSeason = { animeViewModel.selectSeason(it) },
                        onSelectEpisode = { animeViewModel.selectEpisode(it) },
                        onStepEpisode = { animeViewModel.stepEpisode(it) },
                        onSelectStream = { animeViewModel.selectStream(it) },
                        onSelectAudioTrack = { animeViewModel.selectAudioTrack(it) },
                        onOpenPicker = { animeViewModel.openPicker(it) },
                        onClosePicker = { animeViewModel.closePicker() },
                        onOpenRelated = { animeViewModel.openDetail(it) },
                        onPlaybackPositionChanged = { animeViewModel.updatePlaybackPosition(it) },
                        onPlaybackProgressChanged = { pos, dur -> animeViewModel.updatePlaybackProgress(pos, dur) },
                        onEmbeddedAudioTracksChanged = { tracks, active ->
                            animeViewModel.onEmbeddedAudioTracksDetected(tracks, active)
                        },
                        onRescueWithHiAnime = { animeViewModel.rescueActiveEpisodeWithHiAnime() }
                    )

                    activeUpdatePopup?.let { info ->
                        MovimeUpdateDialog(
                            updateInfo = info,
                            onDismiss = { activeUpdatePopup = null }
                        )
                    }
                }
            }
        }
    }
}
