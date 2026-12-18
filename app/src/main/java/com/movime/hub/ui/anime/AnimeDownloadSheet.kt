package com.movime.hub.ui.anime

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.movime.hub.R
import com.movime.hub.data.anime.AnimeDownloadController
import com.movime.hub.data.settings.AppSettingsRepository
import com.movime.hub.model.AnimeDetailUiState
import com.movime.hub.model.AnimeDownloadQuality
import com.movime.hub.model.AnimeDownloadStatus
import com.movime.hub.model.AnimeEpisode
import com.movime.hub.model.buildAnimeDownloadId
import com.movime.hub.model.formatBytesHuman
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.emeraldGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
import java.util.Locale

/**
 * MovieBox-style Multi-Episode Download Bottom Sheet strictly styled in Movime Hub's
 * Black & White Liquid Glassmorphism theme (pitch black, frosted dark glass, crisp white CTA).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnimeDownloadBottomSheet(
    detailState: AnimeDetailUiState,
    onSelectSeasonForDownload: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val downloadController = remember(context) { AnimeDownloadController.getInstance(context) }
    val allDownloadRecords by downloadController.records.collectAsStateWithLifecycle()

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val entry = detailState.entry ?: return
    val animeId = entry.item.stableId
    val isMovie = detailState.isMovie

    val availableAudioOptions = remember(
        detailState.audioTracks,
        detailState.streams,
        entry.item.availableLanguages
    ) {
        buildList {
            detailState.audioTracks.forEach { if (it.isNotBlank() && it !in this) add(it) }
            detailState.streams.flatMap { it.langs }.forEach { if (it.isNotBlank() && it !in this) add(it) }
            entry.item.availableLanguages.forEach { if (it.isNotBlank() && it !in this) add(it) }
            if (isEmpty()) {
                add("Hindi")
                add("English")
                add("Japanese")
            }
        }
    }

    var selectedAudio by remember(animeId) {
        mutableStateOf(
            detailState.selectedAudioTrack.ifBlank {
                detailState.userPreferredAudioLanguage.ifBlank {
                    availableAudioOptions.firstOrNull() ?: "Hindi"
                }
            }
        )
    }
    var selectedSeasonNum by remember(animeId) {
        mutableIntStateOf(detailState.browsingSeasonNum.coerceAtLeast(1))
    }
    val settingsState by remember(context) { AppSettingsRepository.getInstance(context).settings }.collectAsStateWithLifecycle()
    var selectedQuality by remember(animeId) {
        mutableStateOf(AnimeDownloadQuality.fromLabel(settingsState.defaultQuality))
    }
    var selectedEpNumbers by remember(animeId, selectedSeasonNum) {
        mutableStateOf(setOf<Int>())
    }
    var showAudioMenu by remember { mutableStateOf(false) }
    var showSeasonMenu by remember { mutableStateOf(false) }

    // Pre-download MB/GB size preview: instant fallback on open, refined by real HLS/MP4 check
    var qualitySizeBytes by remember(animeId, isMovie, detailState.currentPlaybackDurationMs) {
        mutableStateOf(
            downloadController.getInstantEstimatedBytesPerQuality(
                isMovie = isMovie,
                knownDurationMs = detailState.currentPlaybackDurationMs
            )
        )
    }
    var isRealMeasuredSize by remember(animeId) { mutableStateOf(false) }

    LaunchedEffect(animeId, detailState.streams, detailState.currentPlaybackDurationMs) {
        val (refinedSizes, measured) = downloadController.fetchRealQualityByteSizes(
            streams = detailState.streams,
            isMovie = isMovie,
            knownDurationMs = detailState.currentPlaybackDurationMs
        )
        qualitySizeBytes = refinedSizes
        isRealMeasuredSize = measured
    }

    val sizePrefix = if (isRealMeasuredSize) "" else "~"
    val perEpisodeBytes = qualitySizeBytes[selectedQuality] ?: 0L
    val perEpisodeSizeLabel = if (perEpisodeBytes > 0L) {
        "$sizePrefix${formatBytesHuman(perEpisodeBytes)}"
    } else {
        ""
    }

    val seasonEpisodes = remember(detailState.seasonsMap, selectedSeasonNum, isMovie) {
        if (isMovie) {
            listOf(
                detailState.playingEpisodes.firstOrNull()
                    ?: detailState.browsingEpisodes.firstOrNull()
                    ?: AnimeEpisode(epNum = 1, title = detailState.cleanTitle.ifBlank { "Full Movie" })
            )
        } else {
            detailState.seasonsMap[selectedSeasonNum]?.episodes.orEmpty().sortedBy { it.epNum }
        }
    }

    var perEpisodeSizes by remember(animeId, selectedSeasonNum) {
        mutableStateOf<Map<Int, Map<AnimeDownloadQuality, Long>>>(emptyMap())
    }
    LaunchedEffect(animeId, selectedSeasonNum, seasonEpisodes) {
        if (seasonEpisodes.isEmpty()) return@LaunchedEffect
        val preResolved = if (
            selectedSeasonNum == detailState.playingSeasonNum &&
            detailState.playingEpIndex in detailState.playingEpisodes.indices &&
            detailState.streams.isNotEmpty()
        ) {
            mapOf(detailState.playingEpisodes[detailState.playingEpIndex].epNum to detailState.streams)
        } else emptyMap()
        val probed = downloadController.fetchPerEpisodeSizes(
            episodes = seasonEpisodes,
            cleanTitle = detailState.cleanTitle.ifBlank { entry.cleanTitleText },
            seasonNumber = selectedSeasonNum,
            isMovie = isMovie,
            preResolvedByEpNum = preResolved,
            knownDurationMs = detailState.currentPlaybackDurationMs
        )
        if (probed.isNotEmpty()) {
            perEpisodeSizes = probed
        }
    }

    val totalSelectedBytes = selectedEpNumbers.sumOf { epNum ->
        perEpisodeSizes[epNum]?.get(selectedQuality) ?: perEpisodeBytes
    }

    // Pre-select the movie by default if not already downloaded
    LaunchedEffect(isMovie, seasonEpisodes) {
        if (isMovie && seasonEpisodes.isNotEmpty()) {
            val movieId = buildAnimeDownloadId(animeId, 1, 1, isMovie = true)
            val existing = allDownloadRecords.firstOrNull { it.downloadId == movieId }
            if (existing == null || existing.status == AnimeDownloadStatus.FAILED) {
                selectedEpNumbers = setOf(seasonEpisodes.first().epNum)
            }
        }
    }

    val recordByDownloadId = remember(allDownloadRecords) {
        allDownloadRecords.associateBy { it.downloadId }
    }

    val selectableEpNums = remember(seasonEpisodes, recordByDownloadId, animeId, selectedSeasonNum, isMovie) {
        seasonEpisodes.mapNotNull { ep ->
            val dlId = buildAnimeDownloadId(animeId, selectedSeasonNum, ep.epNum, isMovie)
            val rec = recordByDownloadId[dlId]
            val alreadyInProgressOrDone = rec != null && rec.status != AnimeDownloadStatus.FAILED
            if (alreadyInProgressOrDone) null else ep.epNum
        }
    }

    val allSelectableChecked = selectableEpNums.isNotEmpty() &&
        selectableEpNums.all { it in selectedEpNumbers }

    fun startSelectedDownloads() {
        val chosenEps = seasonEpisodes.filter { it.epNum in selectedEpNumbers }
        if (chosenEps.isEmpty()) return

        val preResolved = if (
            selectedSeasonNum == detailState.playingSeasonNum &&
            detailState.playingEpIndex in detailState.playingEpisodes.indices &&
            detailState.streams.isNotEmpty()
        ) {
            val playingEp = detailState.playingEpisodes[detailState.playingEpIndex]
            mapOf(playingEp.epNum to detailState.streams)
        } else {
            emptyMap()
        }

        downloadController.enqueueEpisodes(
            entry = entry,
            rawPostTitle = detailState.rawPostTitle,
            cleanTitle = detailState.cleanTitle,
            isMovie = isMovie,
            seasonNumber = selectedSeasonNum,
            episodes = chosenEps,
            quality = selectedQuality,
            preferredAudio = selectedAudio,
            preResolvedStreamsByEpNum = preResolved
        )

        val msg = if (isMovie) {
            "Downloading ${detailState.cleanTitle} (${selectedQuality.label})…"
        } else {
            "Queued ${chosenEps.size} episode(s) in background (${selectedQuality.label})"
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        onDismiss()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Always start download regardless of notification grant
        startSelectedDownloads()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF50B0B0F),
        contentColor = AnimeTextPrimary,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 0.75.dp,
                    brush = SpecularGlassBorderBrush,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
                )
                .navigationBarsPadding()
                .padding(top = 14.dp, bottom = 14.dp)
                .testTag("anime_download_bottom_sheet")
        ) {
            // Sheet Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.anime_download_action),
                        color = AnimeTextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = detailState.cleanTitle.ifBlank { entry.cleanTitleText },
                        color = AnimeTextSecondary,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("anime_download_sheet_close_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close download sheet",
                        tint = AnimeTextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Audio / Dub + Season Selector Dropdowns
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Audio / Dub dropdown
                Box {
                    Row(
                        modifier = Modifier
                            .emeraldGlassSurface(shape = RoundedCornerShape(12.dp), fillColor = GlassChipFill)
                            .liquidGlassTouchFeedback()
                            .clickable { showAudioMenu = true }
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                            .testTag("anime_dl_audio_dropdown"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = selectedAudio.ifBlank { "Multi" },
                            color = AnimeTextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Select Audio or Dub",
                            tint = AnimeTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showAudioMenu,
                        onDismissRequest = { showAudioMenu = false },
                        containerColor = Color(0xFF15151C)
                    ) {
                        availableAudioOptions.forEach { lang ->
                            val isChosen = lang.equals(selectedAudio, ignoreCase = true)
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = lang,
                                        color = if (isChosen) AnimeTextPrimary else AnimeTextSecondary,
                                        fontWeight = if (isChosen) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                trailingIcon = if (isChosen) {
                                    {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = AnimeTextPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else null,
                                onClick = {
                                    selectedAudio = lang
                                    showAudioMenu = false
                                }
                            )
                        }
                    }
                }

                // Season dropdown (Series / Anime only)
                if (!isMovie && detailState.sortedSeasonNumbers.isNotEmpty()) {
                    val activeSeasonLabel = detailState.seasonsMap[selectedSeasonNum]?.label
                        ?: String.format(Locale.US, "Season %02d", selectedSeasonNum)
                    Box {
                        Row(
                            modifier = Modifier
                                .emeraldGlassSurface(shape = RoundedCornerShape(12.dp), fillColor = GlassChipFill)
                                .liquidGlassTouchFeedback()
                                .clickable { showSeasonMenu = true }
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                                .testTag("anime_dl_season_dropdown"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = activeSeasonLabel,
                                color = AnimeTextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Select Season",
                                tint = AnimeTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = showSeasonMenu,
                            onDismissRequest = { showSeasonMenu = false },
                            containerColor = Color(0xFF15151C)
                        ) {
                            detailState.sortedSeasonNumbers.forEach { sNum ->
                                val sLabel = detailState.seasonsMap[sNum]?.label
                                    ?: String.format(Locale.US, "Season %02d", sNum)
                                val isSel = sNum == selectedSeasonNum
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = sLabel,
                                            color = if (isSel) AnimeTextPrimary else AnimeTextSecondary,
                                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                                        )
                                    },
                                    trailingIcon = if (isSel) {
                                        {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = AnimeTextPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else null,
                                    onClick = {
                                        showSeasonMenu = false
                                        selectedSeasonNum = sNum
                                        selectedEpNumbers = emptySet()
                                        onSelectSeasonForDownload(sNum)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Quality Chips Row: 360p, 480p, 720p, 1080p (strict monochrome liquid glass)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val allVariants = remember(detailState.streams) {
                    detailState.streams.flatMap { it.qualityVariants }
                }
                val hasHlsAdaptive = remember(detailState.streams) {
                    detailState.streams.any { it.kind == com.movime.hub.model.AnimeStreamKind.HLS }
                }
                val displayedQualities = remember(allVariants, hasHlsAdaptive) {
                    if (allVariants.isNotEmpty() && !hasHlsAdaptive) {
                        val maxAvailableH = allVariants.maxOf { v ->
                            val l = v.label.lowercase(Locale.US)
                            when {
                                l.contains("2160") || l.contains("4k") || l.contains("1080") -> 1080
                                l.contains("720") -> 720
                                l.contains("480") -> 480
                                l.contains("360") -> 360
                                else -> 720
                            }
                        }
                        AnimeDownloadQuality.entries.filter { it.maxHeight <= maxAvailableH }
                            .ifEmpty { AnimeDownloadQuality.entries }
                    } else {
                        AnimeDownloadQuality.entries
                    }
                }
                if (selectedQuality !in displayedQualities && displayedQualities.isNotEmpty()) {
                    selectedQuality = displayedQualities.last()
                }
                displayedQualities.forEach { quality ->
                    val isSelected = selectedQuality == quality
                    val chipBytes = qualitySizeBytes[quality] ?: 0L
                    val chipSizeText = if (chipBytes > 0L) "$sizePrefix${formatBytesHuman(chipBytes)}" else ""
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) Color.White else GlassChipFill,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isSelected) Color.White else AnimeBorderSubtle
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .liquidGlassTouchFeedback()
                            .clickable { selectedQuality = quality }
                            .testTag("anime_dl_quality_${quality.label}")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 7.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = quality.label.uppercase(Locale.US),
                                color = if (isSelected) Color.Black else AnimeTextPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            if (chipSizeText.isNotBlank()) {
                                Text(
                                    text = chipSizeText,
                                    color = if (isSelected) Color(0xCC000000) else AnimeTextSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = AnimeBorderSubtle)

            // Multi-select Episode List
            if (detailState.isLoadingBrowsingSeason && seasonEpisodes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp)
                    )
                }
            } else if (seasonEpisodes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No episodes available for this season.",
                        color = AnimeTextSecondary,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 330.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = seasonEpisodes,
                        key = { "${selectedSeasonNum}_${it.epNum}" }
                    ) { ep ->
                        val dlId = buildAnimeDownloadId(animeId, selectedSeasonNum, ep.epNum, isMovie)
                        val existing = recordByDownloadId[dlId]
                        val isCompleted = existing?.status == AnimeDownloadStatus.COMPLETED
                        val isInQueue = existing != null &&
                            existing.status != AnimeDownloadStatus.COMPLETED &&
                            existing.status != AnimeDownloadStatus.FAILED
                        val isChecked = ep.epNum in selectedEpNumbers

                        val codeLabel = if (isMovie) {
                            "Full Movie"
                        } else {
                            String.format(Locale.US, "S%02d E%02d", selectedSeasonNum, ep.epNum)
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isChecked) Color(0x26FFFFFF) else Color(0x80121216)
                                )
                                .border(
                                    width = 0.75.dp,
                                    color = if (isChecked) Color.White.copy(alpha = 0.65f) else AnimeBorderSubtle,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable(enabled = !isCompleted && !isInQueue) {
                                    selectedEpNumbers = if (isChecked) {
                                        selectedEpNumbers - ep.epNum
                                    } else {
                                        selectedEpNumbers + ep.epNum
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("anime_dl_ep_row_${ep.epNum}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Monochrome circular checkbox or downloaded icon
                            when {
                                isCompleted -> {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(Color(0x29FFFFFF)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DownloadDone,
                                            contentDescription = "Downloaded",
                                            tint = Color.White,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                                isInQueue -> {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                isChecked -> {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(Color.White),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = "Selected",
                                            tint = Color.Black,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                                else -> {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .border(1.5.dp, AnimeTextSecondary, CircleShape)
                                    )
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = codeLabel,
                                    color = AnimeTextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subtitle = when {
                                    isCompleted -> {
                                        val actualBytes = existing?.bytesDownloaded ?: 0L
                                        val sizePart = if (actualBytes > 0L) " • ${formatBytesHuman(actualBytes)}" else ""
                                        "Downloaded • ${existing?.qualityLabel.orEmpty()}$sizePart"
                                    }
                                    isInQueue -> {
                                        val pct = existing?.percentDownloaded?.toInt() ?: 0
                                        if (existing?.status == AnimeDownloadStatus.DOWNLOADING) {
                                            "Downloading $pct%…"
                                        } else if (existing?.status == AnimeDownloadStatus.PAUSED) {
                                            "Paused • $pct%"
                                        } else {
                                            "Queued for download…"
                                        }
                                    }
                                    ep.title.isNotBlank() && !ep.title.equals("Episode ${ep.epNum}", ignoreCase = true) ->
                                        ep.title
                                    else -> "${selectedQuality.label} • ${selectedAudio.ifBlank { "Multi" }}"
                                }
                                Text(
                                    text = subtitle,
                                    color = AnimeTextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            val epMeasuredBytes = perEpisodeSizes[ep.epNum]?.get(selectedQuality)
                            val rowSizeText = if (epMeasuredBytes != null && epMeasuredBytes > 0L) {
                                formatBytesHuman(epMeasuredBytes)
                            } else {
                                perEpisodeSizeLabel
                            }
                            if (!isCompleted && !isInQueue && rowSizeText.isNotBlank()) {
                                Text(
                                    text = rowSizeText,
                                    color = if (isChecked) Color.White else AnimeTextSecondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isChecked) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = AnimeBorderSubtle)
            Spacer(modifier = Modifier.height(12.dp))

            // Bottom Action Bar: Select All toggle + Crisp White Primary Download CTA
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!isMovie) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = selectableEpNums.isNotEmpty()) {
                                selectedEpNumbers = if (allSelectableChecked) {
                                    emptySet()
                                } else {
                                    selectableEpNums.toSet()
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 10.dp)
                            .testTag("anime_dl_select_all_btn"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(if (allSelectableChecked) Color.White else Color.Transparent)
                                .border(
                                    1.5.dp,
                                    if (allSelectableChecked) Color.White else AnimeTextSecondary,
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (allSelectableChecked) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "All selected",
                                    tint = Color.Black,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.anime_download_select_all),
                            color = AnimeTextPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                val selectedCount = selectedEpNumbers.size
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            startSelectedDownloads()
                        }
                    },
                    enabled = selectedCount > 0,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black,
                        disabledContainerColor = Color(0x33FFFFFF),
                        disabledContentColor = AnimeTextMuted
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("anime_dl_start_cta_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (selectedCount > 0) {
                            val totalLabel = if (totalSelectedBytes > 0L) {
                                " • $sizePrefix${formatBytesHuman(totalSelectedBytes)}"
                            } else {
                                ""
                            }
                            "${stringResource(R.string.anime_download_action)} ($selectedCount)$totalLabel"
                        } else {
                            stringResource(R.string.anime_download_action)
                        },
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
