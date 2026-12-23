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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.TextButton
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
import com.movime.hub.data.anime.AnimeHubRepository
import com.movime.hub.model.AnimeDetailUiState
import com.movime.hub.model.AnimeDownloadQuality
import com.movime.hub.model.AnimeDownloadStatus
import com.movime.hub.model.AnimeEpisode
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.buildAnimeDownloadId
import com.movime.hub.model.formatBytesHuman
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.emeraldGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
import java.util.Locale

/**
 * Clean Download Bottom Sheet:
 * - Shows ONLY Audio/Dub & Season selectors inside the sheet.
 * - Lists every episode as `S01 E01` (+ episode title if available), or `Full Movie` for movies.
 * - Each episode/movie row has its own Download button.
 * - Tapping Download probes the REAL available qualities & exact MB/GB size for THAT item.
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

    // Strictly deduplicated real audio tracks from the active server first (never merging 28 fake tracks!)
    val availableAudioOptions = remember(
        detailState.audioTracks,
        detailState.activeStream,
        entry.item.availableLanguages
    ) {
        val cleanList = mutableListOf<String>()
        val seenLower = HashSet<String>()
        fun addIfReal(raw: String) {
            val t = raw.trim()
            val l = t.lowercase(Locale.US)
            if (t.isBlank() || l == "unknown" || l == "audio" || l == "und" || l == "undetermined") return
            if (seenLower.add(l)) cleanList.add(t)
        }
        detailState.audioTracks.forEach { addIfReal(it) }
        if (cleanList.isEmpty()) {
            detailState.activeStream?.langs?.forEach { addIfReal(it) }
        }
        if (cleanList.isEmpty()) {
            entry.item.availableLanguages.forEach { addIfReal(it) }
        }
        if (cleanList.isEmpty()) {
            addIfReal("Default")
        }
        cleanList
    }

    var selectedAudio by remember(animeId, availableAudioOptions) {
        val preferred = detailState.selectedAudioTrack.ifBlank {
            detailState.userPreferredAudioLanguage
        }
        val matched = availableAudioOptions.firstOrNull { it.equals(preferred, ignoreCase = true) }
            ?: availableAudioOptions.firstOrNull()
            ?: "Default"
        mutableStateOf(matched)
    }

    var selectedSeasonNum by remember(animeId) {
        mutableIntStateOf(detailState.browsingSeasonNum.coerceAtLeast(1))
    }
    var showAudioMenu by remember { mutableStateOf(false) }
    var showSeasonMenu by remember { mutableStateOf(false) }

    // Quality picker modal state for a specific tapped episode / movie
    var qualityPickerTargetEp by remember { mutableStateOf<AnimeEpisode?>(null) }
    var isProbingQualities by remember { mutableStateOf(false) }
    var probedOptions by remember { mutableStateOf<List<Triple<AnimeDownloadQuality, Long, Boolean>>>(emptyList()) }
    var probedStreams by remember { mutableStateOf<List<AnimeStream>>(emptyList()) }
    var pendingDownloadPair by remember { mutableStateOf<Pair<AnimeEpisode, AnimeDownloadQuality>?>(null) }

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

    val recordByDownloadId = remember(allDownloadRecords) {
        allDownloadRecords.associateBy { it.downloadId }
    }

    fun executeDownload(ep: AnimeEpisode, quality: AnimeDownloadQuality) {
        val preResolved = if (probedStreams.isNotEmpty()) {
            mapOf(ep.epNum to probedStreams)
        } else if (
            selectedSeasonNum == detailState.playingSeasonNum &&
            detailState.playingEpIndex in detailState.playingEpisodes.indices &&
            detailState.playingEpisodes[detailState.playingEpIndex].epNum == ep.epNum &&
            detailState.streams.isNotEmpty()
        ) {
            mapOf(ep.epNum to detailState.streams)
        } else {
            emptyMap()
        }

        downloadController.enqueueEpisodes(
            entry = entry,
            rawPostTitle = detailState.rawPostTitle,
            cleanTitle = detailState.cleanTitle,
            isMovie = isMovie,
            seasonNumber = selectedSeasonNum,
            episodes = listOf(ep),
            quality = quality,
            preferredAudio = selectedAudio,
            preResolvedStreamsByEpNum = preResolved
        )

        val label = if (isMovie) {
            "Downloading ${detailState.cleanTitle} (${quality.label})…"
        } else {
            "Downloading S${String.format(Locale.US, "%02d", selectedSeasonNum)} E${String.format(Locale.US, "%02d", ep.epNum)} (${quality.label})…"
        }
        Toast.makeText(context, label, Toast.LENGTH_SHORT).show()
        qualityPickerTargetEp = null
        onDismiss()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        pendingDownloadPair?.let { (ep, q) ->
            pendingDownloadPair = null
            executeDownload(ep, q)
        }
    }

    fun startDownloadWithPermission(ep: AnimeEpisode, quality: AnimeDownloadQuality) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownloadPair = ep to quality
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            executeDownload(ep, quality)
        }
    }

    // Probe REAL available qualities & exact MB/GB size when user taps Download on an episode/movie
    LaunchedEffect(qualityPickerTargetEp, selectedAudio) {
        val targetEp = qualityPickerTargetEp ?: return@LaunchedEffect
        isProbingQualities = true
        probedOptions = emptyList()
        probedStreams = emptyList()

        val epStreams = if (
            selectedSeasonNum == detailState.playingSeasonNum &&
            detailState.playingEpIndex in detailState.playingEpisodes.indices &&
            detailState.playingEpisodes[detailState.playingEpIndex].epNum == targetEp.epNum &&
            detailState.streams.isNotEmpty()
        ) {
            detailState.streams
        } else {
            runCatching {
                AnimeHubRepository().resolveEpisodeStreams(
                    episode = targetEp,
                    activeRawPostTitle = detailState.rawPostTitle.ifBlank { entry.item.rawTitle },
                    cleanTitle = detailState.cleanTitle.ifBlank { entry.cleanTitleText },
                    seasonNumber = selectedSeasonNum,
                    isMovie = isMovie
                ).streams
            }.getOrDefault(emptyList())
        }

        probedStreams = epStreams
        probedOptions = downloadController.probeRealQualitiesForStream(
            streams = epStreams,
            preferredAudio = selectedAudio,
            isMovie = isMovie,
            knownDurationMs = detailState.currentPlaybackDurationMs
        )
        isProbingQualities = false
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
                .padding(top = 14.dp, bottom = 18.dp)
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

            // Audio / Dub + Season Selector Dropdowns ONLY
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
                            text = selectedAudio.ifBlank { "Default" },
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
                                        onSelectSeasonForDownload(sNum)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = AnimeBorderSubtle)

            // Episode / Movie List with per-item Download button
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
                        .heightIn(min = 100.dp, max = 380.dp),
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

                        val codeLabel = if (isMovie) {
                            "Full Movie"
                        } else {
                            String.format(Locale.US, "S%02d E%02d", selectedSeasonNum, ep.epNum)
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0x80121216))
                                .border(
                                    width = 0.75.dp,
                                    color = AnimeBorderSubtle,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable(enabled = !isCompleted && !isInQueue) {
                                    qualityPickerTargetEp = ep
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("anime_dl_ep_row_${ep.epNum}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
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
                                        when (existing?.status) {
                                            AnimeDownloadStatus.DOWNLOADING -> "Downloading $pct%…"
                                            AnimeDownloadStatus.PAUSED -> "Paused • $pct%"
                                            else -> "Queued for download…"
                                        }
                                    }
                                    ep.title.isNotBlank() &&
                                        !ep.title.equals("Episode ${ep.epNum}", ignoreCase = true) &&
                                        !ep.title.equals("Full Movie", ignoreCase = true) -> ep.title
                                    else -> selectedAudio.ifBlank { "Default" }
                                }
                                Text(
                                    text = subtitle,
                                    color = AnimeTextSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            when {
                                isCompleted -> {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(Color(0x29FFFFFF)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DownloadDone,
                                            contentDescription = "Downloaded",
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                isInQueue -> {
                                    Box(
                                        modifier = Modifier.size(36.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                else -> {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color.White,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .liquidGlassTouchFeedback()
                                            .clickable { qualityPickerTargetEp = ep }
                                            .testTag("anime_dl_ep_btn_${ep.epNum}")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Download,
                                                contentDescription = "Download",
                                                tint = Color.Black,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = "Download",
                                                color = Color.Black,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold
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

    // Per-Episode / Movie REAL Quality & Exact MB/GB Picker Dialog
    val targetEp = qualityPickerTargetEp
    if (targetEp != null) {
        val headerTitle = if (isMovie) {
            detailState.cleanTitle.ifBlank { "Full Movie" }
        } else {
            val code = String.format(Locale.US, "S%02d E%02d", selectedSeasonNum, targetEp.epNum)
            if (targetEp.title.isNotBlank() && !targetEp.title.equals("Episode ${targetEp.epNum}", ignoreCase = true)) {
                "$code • ${targetEp.title}"
            } else {
                code
            }
        }
        AlertDialog(
            onDismissRequest = { qualityPickerTargetEp = null },
            containerColor = Color(0xFF121218),
            title = {
                Column {
                    Text(
                        text = "Select Quality",
                        color = AnimeTextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "$headerTitle • $selectedAudio",
                        color = AnimeTextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            text = {
                when {
                    isProbingQualities -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 18.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Checking real qualities & size…",
                                color = AnimeTextSecondary,
                                fontSize = 13.sp
                            )
                        }
                    }
                    probedOptions.isEmpty() -> {
                        Text(
                            text = "No downloadable stream found for this item right now.",
                            color = AnimeTextSecondary,
                            fontSize = 13.sp
                        )
                    }
                    else -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            probedOptions.forEach { (quality, bytes, isExact) ->
                                val sizeLabel = when {
                                    bytes > 0L && isExact -> formatBytesHuman(bytes)
                                    bytes > 0L -> "~${formatBytesHuman(bytes)}"
                                    else -> "Size unavailable"
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = GlassChipFill,
                                    border = BorderStroke(1.dp, AnimeBorderSubtle),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { startDownloadWithPermission(targetEp, quality) }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = quality.label.uppercase(Locale.US),
                                            color = AnimeTextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = sizeLabel,
                                            color = Color.White,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { qualityPickerTargetEp = null }) {
                    Text(text = "Cancel", color = AnimeTextSecondary)
                }
            }
        )
    }
}
