package com.movime.hub.ui.anime

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.movime.hub.R
import com.movime.hub.model.AnimeCharacterCast
import com.movime.hub.model.AnimeDetailUiState
import com.movime.hub.model.AnimePickerMode
import com.movime.hub.model.EnrichedAnimeEntry
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.ambientEmeraldBackdrop
import com.movime.hub.ui.theme.emeraldGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AnimeDetailOverlay(
    detailState: AnimeDetailUiState,
    onClose: () -> Unit,
    onSelectSeason: (Int) -> Unit,
    onSelectEpisode: (Int) -> Unit,
    onStepEpisode: (Int) -> Unit,
    onSelectStream: (Int) -> Unit,
    onSelectAudioTrack: (String) -> Unit,
    onOpenPicker: (AnimePickerMode) -> Unit,
    onClosePicker: () -> Unit,
    onOpenRelated: (EnrichedAnimeEntry) -> Unit,
    onPlaybackPositionChanged: (Long) -> Unit = {},
    onPlaybackProgressChanged: (Long, Long) -> Unit = { _, _ -> },
    onEmbeddedAudioTracksChanged: (List<String>, String) -> Unit = { _, _ -> },
    onRescueWithHiAnime: () -> Unit = {},
    onOpenPlaySourceSheet: () -> Unit = {},
    onOpenPlaySourceSheetForEpisode: (Int) -> Unit = { idx -> onSelectEpisode(idx); onOpenPlaySourceSheet() },
    onRetryStreams: () -> Unit = {},
    onDismissPlaySourceSheet: () -> Unit = {},
    onPlaySelectedSource: (Int, String?, String?) -> Unit = { idx, _, _ -> onSelectStream(idx) },
    onCollapsePlayer: () -> Unit = onClose,
    onLaunchDirectPlayback: (Int?) -> Unit = { _ -> onOpenPlaySourceSheet() },
    modifier: Modifier = Modifier
) {
    if (!detailState.isOpen || detailState.isPlayerExpanded) return

    val context = LocalContext.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val libraryRepo = remember(context) { com.movime.hub.data.anime.AnimeLibraryRepository.getInstance(context) }
    val savedItems by libraryRepo.savedItems.collectAsStateWithLifecycle()
    val currentAnimeId = detailState.entry?.item?.stableId.orEmpty()
    val isSaved = remember(savedItems, currentAnimeId) {
        currentAnimeId.isNotBlank() && savedItems.any { it.animeId == currentAnimeId }
    }
    var showDownloadSheet by remember { mutableStateOf(false) }

    // Clear any focused TextField/BasicTextField behind the overlay (prevents stray Paste | Select all popup)
    LaunchedEffect(detailState.isOpen, detailState.entry?.item?.stableId) {
        showDownloadSheet = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    BackHandler(enabled = true) {
        when {
            detailState.showPlaySourceSheet -> onDismissPlaySourceSheet()
            showDownloadSheet -> showDownloadSheet = false
            detailState.pickerMode != AnimePickerMode.NONE -> onClosePicker()
            else -> onClose()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF07070A))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        MovieDetailsLandingView(
            detailState = detailState,
            isSaved = isSaved,
            onBack = onClose,
            onToggleSave = {
                val entry = detailState.entry ?: return@MovieDetailsLandingView
                val nowSaved = libraryRepo.toggleSaved(
                    entry = entry,
                    cleanTitle = detailState.cleanTitle,
                    isMovie = detailState.isMovie
                )
                android.widget.Toast.makeText(
                    context,
                    if (nowSaved) "Saved to My Library" else "Removed from Saved",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            },
            onPlayClick = { onOpenPlaySourceSheet() },
            onDownloadClick = { showDownloadSheet = true },
            onSelectSeason = onSelectSeason,
            onSelectEpisodeForPlay = { epIdx -> onOpenPlaySourceSheetForEpisode(epIdx) },
            onEpisodeDownloadClick = { _ -> showDownloadSheet = true },
            onOpenRelated = onOpenRelated
        )
    }

    if (detailState.showPlaySourceSheet) {
        val activeEpNum = detailState.playingEpisodes
            .getOrNull(detailState.playingEpIndex)
            ?.epNum
            ?: (detailState.playingEpIndex + 1).coerceAtLeast(1)
        val sheetSubtitle = if (detailState.isMovie) {
            val yr = detailState.entry?.meta?.year.orEmpty().filter { it.isDigit() }.take(4)
            if (yr.isNotBlank()) "Movie • $yr" else "Movie"
        } else {
            "S${detailState.playingSeasonNum.coerceAtLeast(1)}-E$activeEpNum"
        }
        PlaySourceBottomSheet(
            title = detailState.cleanTitle,
            subtitle = sheetSubtitle,
            streams = detailState.streams,
            isLoading = detailState.isResolvingStream || detailState.isLoadingSeasons,
            isDownloadMode = false,
            onRetry = onRetryStreams,
            onSelectOption = { opt ->
                onPlaySelectedSource(opt.streamIndex, opt.variant?.url, opt.stream.url)
            },
            onDismiss = onDismissPlaySourceSheet
        )
    }

    if (showDownloadSheet) {
        AnimeDownloadBottomSheet(
            detailState = detailState,
            onSelectSeasonForDownload = onSelectSeason,
            onDismiss = { showDownloadSheet = false }
        )
    }
    return
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnimeMoreDetailsSheetContent(
    detailState: AnimeDetailUiState,
    onDismiss: () -> Unit
) {
    val entry = detailState.entry
    val meta = entry?.meta
    val displayTitle = if (detailState.isMovie) {
        detailState.rawPostTitle.ifBlank { detailState.cleanTitle }
    } else {
        detailState.cleanTitle
    }
    val seasonCount = detailState.seasonsMap.size.coerceAtLeast(1)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp)
            .testTag("anime_more_details_sheet")
    ) {
        // Sheet header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "More details",
                color = AnimeTextPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("anime_details_sheet_close_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close details",
                    tint = AnimeTextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Top Row: 2:3 Poster Thumbnail + Title, Rating, Year, Seasons, Genres
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .width(92.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, AnimeBorderSubtle, RoundedCornerShape(10.dp))
            ) {
                AnimePosterArtwork(
                    title = displayTitle,
                    imageUrl = entry?.resolvedPoster.orEmpty(),
                    aspectRatio = "2:3",
                    focusX = 50,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = displayTitle,
                    color = AnimeTextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 22.sp
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!meta?.score.isNullOrBlank()) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = AnimeGoldStar,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "${meta?.score} / 10",
                            color = AnimeGoldStar,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (!meta?.year.isNullOrBlank()) {
                        Text(text = "•", color = AnimeTextMuted, fontSize = 12.sp)
                        Text(
                            text = meta?.year.orEmpty(),
                            color = AnimeTextSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(text = "•", color = AnimeTextMuted, fontSize = 12.sp)
                    Text(
                        text = if (detailState.isMovie) {
                            "Movie"
                        } else if (seasonCount == 1) {
                            "1 season"
                        } else {
                            "$seasonCount seasons"
                        },
                        color = AnimeTextSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (!meta?.genres.isNullOrEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        meta?.genres.orEmpty().forEach { genre ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = AnimeSurfaceElevated,
                                border = BorderStroke(1.dp, AnimeBorderSubtle)
                            ) {
                                Text(
                                    text = genre,
                                    color = AnimeTextPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Info / Synopsis Section
        val overview = meta?.overview.orEmpty()
        if (overview.isNotBlank()) {
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Info",
                color = AnimeTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = overview,
                color = AnimeTextSecondary,
                fontSize = 13.sp,
                lineHeight = 19.5.sp
            )
        }

        // Voice Cast / Characters Section (when available from AniList)
        val cast = meta?.cast.orEmpty()
        if (cast.isNotEmpty()) {
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Cast & Characters",
                color = AnimeTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(10.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(cast, key = { "${it.characterName}_${it.voiceActorName}" }, contentType = { "anime_cast_card" }) { member ->
                    CastMemberCard(member = member)
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun CastMemberCard(member: AnimeCharacterCast) {
    val avatarUrl = member.characterImageUrl.ifBlank { member.voiceActorImageUrl }
    Column(
        modifier = Modifier.width(74.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(CircleShape)
                .background(AnimeSurfaceElevated)
                .border(1.dp, AnimeBorderSubtle, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (avatarUrl.isNotBlank()) {
                com.movime.hub.ui.components.OptimizedAsyncImage(
                    imageUrl = avatarUrl,
                    contentDescription = member.characterName,
                    contentScale = ContentScale.Crop,
                    maxDecodeSizePx = 180,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = AnimeTextSecondary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = member.characterName,
            color = AnimeTextPrimary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        if (member.voiceActorName.isNotBlank()) {
            Text(
                text = member.voiceActorName,
                color = AnimeTextSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun EpisodeHorizontalScroller(
    detailState: AnimeDetailUiState,
    onSelectEpisode: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val episodes = detailState.browsingEpisodes
    if (episodes.isEmpty()) return
    val listState = rememberLazyListState()

    // Scroll to active playing episode when viewing the currently playing season, else start at 0
    LaunchedEffect(detailState.browsingSeasonNum, detailState.playingSeasonNum, detailState.playingEpIndex, episodes.size) {
        val targetIndex = if (detailState.browsingSeasonNum == detailState.playingSeasonNum &&
            detailState.playingEpIndex in episodes.indices
        ) {
            (detailState.playingEpIndex - 1).coerceAtLeast(0)
        } else {
            0
        }
        listState.animateScrollToItem(targetIndex)
    }

    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("anime_ep_horizontal_scroller")
    ) {
        itemsIndexed(
            items = episodes,
            key = { idx, ep -> "s${detailState.browsingSeasonNum}_ep_${ep.epNum}_$idx" }
        ) { idx, ep ->
            val isPlayingThisEp = detailState.isEpisodeCurrentlyPlaying(idx)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .emeraldGlassSurface(
                        shape = RoundedCornerShape(12.dp),
                        fillColor = GlassChipFill,
                        isSelected = isPlayingThisEp
                    )
                    .liquidGlassTouchFeedback()
                    .clickable { onSelectEpisode(idx) }
                    .testTag("anime_ep_num_btn_${ep.epNum}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = String.format(Locale.US, "%02d", ep.epNum),
                    color = if (isPlayingThisEp) AnimeEmerald else AnimeTextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
internal fun RelatedAnimeGrid(
    recommendations: List<EnrichedAnimeEntry>,
    onOpenRelated: (EnrichedAnimeEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth >= 700.dp -> 4
            else -> 3
        }
        val rows = recommendations.chunked(columns)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    rowItems.forEach { rec ->
                        AnimePosterCard(
                            entry = rec,
                            onClick = { onOpenRelated(rec) },
                            cardWidth = null,
                            categoryAspectRatio = "2:3",
                            categoryFocusX = 50,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    repeat(columns - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimePickerDialog(
    detailState: AnimeDetailUiState,
    onSelectAudio: (String) -> Unit,
    onSelectStream: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val isAudio = detailState.pickerMode == AnimePickerMode.AUDIO_TRACK
    val title = if (isAudio) {
        stringResource(R.string.anime_select_audio)
    } else {
        stringResource(R.string.anime_select_server)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xF00D0D12),
            border = BorderStroke(1.dp, SpecularGlassBorderBrush),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 440.dp)
                .testTag("anime_picker_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        color = AnimeTextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("anime_picker_close_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = AnimeTextSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isAudio) {
                        detailState.audioTracks.forEach { lang ->
                            val isSelected = lang == detailState.selectedAudioTrack
                            PickerOptionItem(
                                label = lang,
                                isSelected = isSelected,
                                onClick = { onSelectAudio(lang) },
                                testTag = "anime_audio_opt_$lang"
                            )
                        }
                    } else {
                        if (detailState.streams.isEmpty()) {
                            Text(
                                text = "No servers available for this episode.",
                                color = AnimeTextSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        } else {
                            detailState.streams.forEachIndexed { idx, st ->
                                val isSelected = idx == detailState.activeStreamIndex
                                PickerOptionItem(
                                    label = st.displayLabel,
                                    isSelected = isSelected,
                                    onClick = { onSelectStream(idx) },
                                    testTag = "anime_server_opt_$idx"
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerOptionItem(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val textColor = if (isSelected) AnimeEmerald else AnimeTextPrimary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .emeraldGlassSurface(
                shape = RoundedCornerShape(14.dp),
                fillColor = GlassChipFill,
                isSelected = isSelected
            )
            .liquidGlassTouchFeedback()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        if (isSelected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Selected",
                tint = AnimeEmerald,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
