package com.movime.hub.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.movime.hub.data.anime.AnimeDownloadController
import com.movime.hub.data.anime.AnimeLibraryRepository
import com.movime.hub.model.AnimeDownloadRecord
import com.movime.hub.model.AnimeDownloadStatus
import com.movime.hub.model.AnimeDownloadedGroupItem
import com.movime.hub.model.AnimeLibraryTab
import com.movime.hub.model.AnimeSavedItem
import com.movime.hub.model.AnimeWatchHistoryItem
import com.movime.hub.model.EnrichedAnimeEntry
import com.movime.hub.model.formatBytesHuman
import com.movime.hub.ui.anime.AnimeBgDark
import com.movime.hub.ui.anime.AnimeBorderSubtle
import com.movime.hub.ui.anime.AnimeSurfaceCard
import com.movime.hub.ui.anime.AnimeSurfaceElevated
import com.movime.hub.ui.anime.AnimeTextMuted
import com.movime.hub.ui.anime.AnimeTextPrimary
import com.movime.hub.ui.anime.AnimeTextSecondary
import com.movime.hub.ui.components.OptimizedAsyncImage
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.ambientMonochromeBackdrop
import com.movime.hub.ui.theme.liquidGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback

@Composable
fun LibraryScreen(
    selectedTab: AnimeLibraryTab,
    onSelectTab: (AnimeLibraryTab) -> Unit,
    onOpenSavedOrSearch: (EnrichedAnimeEntry) -> Unit,
    onResumeHistory: (AnimeWatchHistoryItem) -> Unit,
    onPlayOfflineEpisode: (AnimeDownloadRecord, List<AnimeDownloadRecord>) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val libraryRepo = remember(context) { AnimeLibraryRepository.getInstance(context) }
    val downloadController = remember(context) { AnimeDownloadController.getInstance(context) }

    val savedItems by libraryRepo.savedItems.collectAsStateWithLifecycle()
    val historyItems by libraryRepo.watchHistory.collectAsStateWithLifecycle()
    val activeQueue by downloadController.activeQueue.collectAsStateWithLifecycle()
    val groupedDownloads by downloadController.groupedCompletedDownloads.collectAsStateWithLifecycle()

    var openFolderId by remember { mutableStateOf<String?>(null) }
    val openFolder = remember(groupedDownloads, openFolderId) {
        groupedDownloads.filterIsInstance<AnimeDownloadedGroupItem.SeriesFolder>()
            .firstOrNull { it.animeId == openFolderId }
    }

    BackHandler(enabled = openFolder != null && selectedTab == AnimeLibraryTab.DOWNLOADS) {
        openFolderId = null
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AnimeBgDark)
            .ambientMonochromeBackdrop()
            .statusBarsPadding()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (openFolder != null && selectedTab == AnimeLibraryTab.DOWNLOADS) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .liquidGlassSurface(shape = CircleShape, fillColor = GlassChipFill)
                            .liquidGlassTouchFeedback()
                            .clickable { openFolderId = null },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = AnimeTextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = openFolder.animeTitle,
                            color = AnimeTextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${openFolder.episodes.size} episode(s) • ${formatBytesHuman(openFolder.totalBytes)}",
                            color = AnimeTextSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }
            } else {
                Text(
                    text = "Library",
                    color = AnimeTextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            if (selectedTab == AnimeLibraryTab.HISTORY && historyItems.isNotEmpty()) {
                Text(
                    text = "Clear All",
                    color = AnimeTextSecondary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { libraryRepo.clearAllHistory() }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        // 3 Tabs Pill Row: Saved | History | Downloads
        if (openFolder == null || selectedTab != AnimeLibraryTab.DOWNLOADS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimeLibraryTab.entries.forEach { tab ->
                    val isSelected = selectedTab == tab
                    val count = when (tab) {
                        AnimeLibraryTab.SAVED -> savedItems.size
                        AnimeLibraryTab.HISTORY -> historyItems.size
                        AnimeLibraryTab.DOWNLOADS -> activeQueue.size + groupedDownloads.size
                    }
                    val label = when (tab) {
                        AnimeLibraryTab.SAVED -> "Saved ($count)"
                        AnimeLibraryTab.HISTORY -> "History ($count)"
                        AnimeLibraryTab.DOWNLOADS -> "Downloads ($count)"
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (isSelected) Color.White else GlassChipFill,
                        border = BorderStroke(0.85.dp, if (isSelected) Color.White else AnimeBorderSubtle),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(50))
                            .liquidGlassTouchFeedback()
                            .clickable { onSelectTab(tab) }
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) Color.Black else AnimeTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        HorizontalDivider(color = AnimeBorderSubtle)

        when (selectedTab) {
            AnimeLibraryTab.SAVED -> {
                if (savedItems.isEmpty()) {
                    EmptyLibraryState(
                        icon = Icons.Default.Bookmark,
                        title = "No Saved Titles",
                        subtitle = "Bookmark any Anime, Movie, or Web-Series to keep it here offline."
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 112.dp),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 108.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(savedItems, key = { it.animeId }) { item ->
                            SavedMediaCard(
                                item = item,
                                onClick = { onOpenSavedOrSearch(item.toEnrichedAnimeEntry()) },
                                onRemove = { libraryRepo.removeSaved(item.animeId) }
                            )
                        }
                    }
                }
            }

            AnimeLibraryTab.HISTORY -> {
                if (historyItems.isEmpty()) {
                    EmptyLibraryState(
                        icon = Icons.Default.History,
                        title = "No Watch History",
                        subtitle = "Anything you watch automatically saves your exact resume timestamp."
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 108.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(historyItems, key = { it.animeId }) { h ->
                            WatchHistoryCard(
                                item = h,
                                onResume = { onResumeHistory(h) },
                                onRemove = { libraryRepo.removeHistoryItem(h.animeId) }
                            )
                        }
                    }
                }
            }

            AnimeLibraryTab.DOWNLOADS -> {
                if (openFolder != null) {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 108.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(openFolder.episodes, key = { it.downloadId }) { ep ->
                            CompletedEpisodeOfflineCard(
                                record = ep,
                                onPlay = { onPlayOfflineEpisode(ep, openFolder.episodes) },
                                onDelete = { downloadController.cancelOrDeleteDownload(ep.downloadId) }
                            )
                        }
                    }
                } else if (activeQueue.isEmpty() && groupedDownloads.isEmpty()) {
                    EmptyLibraryState(
                        icon = Icons.Default.DownloadDone,
                        title = "No Offline Downloads",
                        subtitle = "Tap Download on any title to save episodes or movies for offline playback."
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 108.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (activeQueue.isNotEmpty()) {
                            item(key = "dl_queue_header") {
                                Text(
                                    text = "Active Queue (${activeQueue.size})",
                                    color = AnimeTextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                            items(activeQueue, key = { "q_${it.downloadId}" }) { rec ->
                                ActiveDownloadQueueCard(
                                    record = rec,
                                    onPause = { downloadController.pauseDownload(rec.downloadId) },
                                    onResume = { downloadController.resumeDownload(rec.downloadId) },
                                    onDelete = { downloadController.cancelOrDeleteDownload(rec.downloadId) }
                                )
                            }
                        }

                        if (groupedDownloads.isNotEmpty()) {
                            item(key = "dl_completed_header") {
                                Text(
                                    text = "Offline Library",
                                    color = AnimeTextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(top = if (activeQueue.isNotEmpty()) 6.dp else 0.dp)
                                )
                            }
                            items(groupedDownloads, key = { it.stableKey }) { group ->
                                when (group) {
                                    is AnimeDownloadedGroupItem.MovieEntry -> {
                                        CompletedMovieOfflineCard(
                                            record = group.record,
                                            onPlay = { onPlayOfflineEpisode(group.record, listOf(group.record)) },
                                            onDelete = { downloadController.cancelOrDeleteDownload(group.record.downloadId) }
                                        )
                                    }

                                    is AnimeDownloadedGroupItem.SeriesFolder -> {
                                        SeriesFolderCard(
                                            folder = group,
                                            onOpenFolder = { openFolderId = group.animeId },
                                            onDeleteFolder = { downloadController.deleteSeriesFolder(group.animeId) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedMediaCard(
    item: AnimeSavedItem,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = AnimeSurfaceCard,
        border = BorderStroke(0.85.dp, SpecularGlassBorderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .liquidGlassTouchFeedback()
            .clickable(onClick = onClick)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
            ) {
                OptimizedAsyncImage(
                    imageUrl = item.posterUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    maxDecodeSizePx = 360,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .clickable(onClick = onRemove),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Remove saved",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            Text(
                text = item.title,
                color = AnimeTextPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(8.dp)
            )
        }
    }
}

@Composable
private fun WatchHistoryCard(
    item: AnimeWatchHistoryItem,
    onResume: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = AnimeSurfaceCard,
        border = BorderStroke(0.85.dp, SpecularGlassBorderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .liquidGlassTouchFeedback()
            .clickable(onClick = onResume)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(62.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(AnimeSurfaceElevated)
            ) {
                OptimizedAsyncImage(
                    imageUrl = item.posterUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    maxDecodeSizePx = 220,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = item.title,
                    color = AnimeTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.episodeBadge} • ${item.formattedProgress}",
                    color = AnimeTextSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator(
                    progress = { item.progressFraction },
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.2f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(50))
                )
            }

            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Remove history",
                    tint = AnimeTextSecondary
                )
            }
        }
    }
}

@Composable
private fun ActiveDownloadQueueCard(
    record: AnimeDownloadRecord,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = AnimeSurfaceCard,
        border = BorderStroke(0.85.dp, SpecularGlassBorderBrush),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${record.animeTitle} • ${record.episodeCode}",
                        color = AnimeTextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val speedStr = if (record.speedBytesPerSec > 0L) {
                        " • ${formatBytesHuman(record.speedBytesPerSec)}/s"
                    } else ""
                    val statusLine = when (record.status) {
                        AnimeDownloadStatus.RESOLVING -> "Resolving stream…"
                        AnimeDownloadStatus.QUEUED -> "Queued (${record.qualityLabel})"
                        AnimeDownloadStatus.DOWNLOADING -> "${record.percentDownloaded.toInt()}% • ${formatBytesHuman(record.bytesDownloaded)}$speedStr"
                        AnimeDownloadStatus.PAUSED -> "Paused • ${record.percentDownloaded.toInt()}%"
                        AnimeDownloadStatus.FAILED -> record.errorMessage.ifBlank { "Failed • Tap Retry" }
                        AnimeDownloadStatus.COMPLETED -> "Completed"
                    }
                    Text(
                        text = statusLine,
                        color = if (record.status == AnimeDownloadStatus.FAILED) Color(0xFFFCA5A5) else AnimeTextSecondary,
                        fontSize = 11.5.sp
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (record.status == AnimeDownloadStatus.DOWNLOADING || record.status == AnimeDownloadStatus.QUEUED) {
                        IconButton(onClick = onPause, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.Pause, contentDescription = "Pause", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    } else if (record.status == AnimeDownloadStatus.PAUSED || record.status == AnimeDownloadStatus.FAILED) {
                        IconButton(onClick = onResume, modifier = Modifier.size(34.dp)) {
                            Icon(
                                imageVector = if (record.status == AnimeDownloadStatus.FAILED) Icons.Default.Refresh else Icons.Default.PlayArrow,
                                contentDescription = "Resume",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Cancel", tint = AnimeTextSecondary, modifier = Modifier.size(17.dp))
                    }
                }
            }

            LinearProgressIndicator(
                progress = { (record.percentDownloaded / 100f).coerceIn(0f, 1f) },
                color = Color.White,
                trackColor = Color.White.copy(alpha = 0.2f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
            )
        }
    }
}

@Composable
private fun CompletedMovieOfflineCard(
    record: AnimeDownloadRecord,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = AnimeSurfaceCard,
        border = BorderStroke(0.85.dp, SpecularGlassBorderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .liquidGlassTouchFeedback()
            .clickable(onClick = onPlay)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OptimizedAsyncImage(
                imageUrl = record.posterUrl,
                contentDescription = record.animeTitle,
                contentScale = ContentScale.Crop,
                maxDecodeSizePx = 220,
                modifier = Modifier
                    .width(56.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(AnimeSurfaceElevated)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = record.animeTitle,
                    color = AnimeTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Movie • ${record.qualityLabel} • ${formatBytesHuman(record.bytesDownloaded)}",
                    color = AnimeTextSecondary,
                    fontSize = 11.5.sp
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = Color.Black, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = AnimeTextSecondary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun SeriesFolderCard(
    folder: AnimeDownloadedGroupItem.SeriesFolder,
    onOpenFolder: () -> Unit,
    onDeleteFolder: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = AnimeSurfaceCard,
        border = BorderStroke(0.85.dp, SpecularGlassBorderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .liquidGlassTouchFeedback()
            .clickable(onClick = onOpenFolder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(AnimeSurfaceElevated)
            ) {
                OptimizedAsyncImage(
                    imageUrl = folder.posterUrl,
                    contentDescription = folder.animeTitle,
                    contentScale = ContentScale.Crop,
                    maxDecodeSizePx = 220,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(3.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.78f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = folder.animeTitle,
                    color = AnimeTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${folder.episodes.size} Episode(s) • ${formatBytesHuman(folder.totalBytes)}",
                    color = AnimeTextSecondary,
                    fontSize = 11.5.sp
                )
            }
            IconButton(onClick = onDeleteFolder, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete folder", tint = AnimeTextSecondary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun CompletedEpisodeOfflineCard(
    record: AnimeDownloadRecord,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = AnimeSurfaceCard,
        border = BorderStroke(0.85.dp, SpecularGlassBorderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .liquidGlassTouchFeedback()
            .clickable(onClick = onPlay)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = "Play", tint = Color.Black, modifier = Modifier.size(19.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${record.episodeCode} • ${record.episodeTitle.ifBlank { "Episode ${record.episodeNumber}" }}",
                    color = AnimeTextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${record.qualityLabel} • ${record.audioLanguage} • ${formatBytesHuman(record.bytesDownloaded)}",
                    color = AnimeTextSecondary,
                    fontSize = 11.5.sp
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "Delete episode", tint = AnimeTextSecondary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun EmptyLibraryState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = AnimeTextMuted,
                modifier = Modifier.size(42.dp)
            )
            Text(
                text = title,
                color = AnimeTextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                color = AnimeTextSecondary,
                fontSize = 13.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}
