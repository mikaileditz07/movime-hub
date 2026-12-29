package com.movime.hub.ui.anime

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.movime.hub.model.AnimeDetailUiState
import com.movime.hub.model.EnrichedAnimeEntry

private enum class DetailsTab(val label: String) {
    EPISODES("Episodes"),
    DETAILS("Details"),
    MORE("More Like This")
}

/**
 * Clean, modern dark-glass Movie / Web Series / Anime Details Page.
 * Shown FIRST when tapping any poster in Home or Search (no direct jump into the player).
 * Zero provider badges or sparkle icons.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MovieDetailsLandingView(
    detailState: AnimeDetailUiState,
    isSaved: Boolean,
    onBack: () -> Unit,
    onToggleSave: () -> Unit,
    onPlayClick: () -> Unit,
    onDownloadClick: () -> Unit,
    onSelectSeason: (Int) -> Unit,
    onSelectEpisodeForPlay: (Int) -> Unit,
    onEpisodeDownloadClick: (Int) -> Unit,
    onOpenRelated: (EnrichedAnimeEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    val entry = detailState.entry
    val meta = entry?.meta
    val backdropUrl = detailState.backdropUrl.ifBlank { entry?.resolvedBackdrop.orEmpty() }
    val posterUrl = entry?.resolvedPoster.orEmpty().ifBlank { backdropUrl }
    val displayTitle = if (detailState.isMovie) {
        detailState.cleanTitle.ifBlank { detailState.rawPostTitle }
    } else {
        detailState.cleanTitle
    }
    val year = meta?.year.orEmpty()
    val score = meta?.score.orEmpty()
    val genres = meta?.genres.orEmpty().take(4)
    val overview = meta?.overview.orEmpty()
    val hasResume = detailState.savedPlaybackPositionMs > 15_000L
    val qualityBadge = remember(detailState.streams) {
        val topQ = detailState.streams.firstOrNull()?.qualityLabel.orEmpty().uppercase()
        when {
            topQ.contains("4K") || topQ.contains("2160") -> "4K"
            topQ.contains("1080") -> "1080p"
            topQ.contains("720") -> "720p"
            else -> "HD"
        }
    }

    val tabs = remember(detailState.isMovie) {
        if (detailState.isMovie) listOf(DetailsTab.DETAILS, DetailsTab.MORE)
        else listOf(DetailsTab.EPISODES, DetailsTab.DETAILS, DetailsTab.MORE)
    }
    var selectedTab by remember(detailState.isMovie, entry?.item?.stableId) {
        mutableStateOf(tabs.first())
    }

    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF07070A))
            .verticalScroll(scrollState)
            .navigationBarsPadding()
            .padding(bottom = 36.dp)
    ) {
        // Backdrop Hero Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
        ) {
            if (backdropUrl.isNotBlank()) {
                AsyncImage(
                    model = backdropUrl,
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF13131A))
                )
            }

            // Smooth dark vertical gradient scrim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Black.copy(alpha = 0.55f),
                            0.45f to Color.Black.copy(alpha = 0.25f),
                            1.0f to Color(0xFF07070A)
                        )
                    )
            )

            // Floating Back + Bookmark actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable(onClick = onToggleSave),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSaved) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                        contentDescription = if (isSaved) "Saved" else "Save",
                        tint = if (isSaved) AnimeEmerald else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Poster + Title + Metadata anchored to bottom of backdrop
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (posterUrl.isNotBlank()) {
                    AsyncImage(
                        model = posterUrl,
                        contentDescription = displayTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(96.dp)
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF17171F))
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = displayTitle,
                        color = Color.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 25.sp
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (score.isNotBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = null,
                                    tint = AnimeGoldStar,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = score,
                                    color = AnimeGoldStar,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        if (year.isNotBlank()) {
                            Text(
                                text = year,
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = Color.White.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = qualityBadge,
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (genres.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            genres.forEach { genre ->
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = Color.White.copy(alpha = 0.08f),
                                    border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.16f))
                                ) {
                                    Text(
                                        text = genre,
                                        color = Color.White.copy(alpha = 0.80f),
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Side-by-side primary Play / Resume & Download buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onPlayClick,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(21.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (hasResume) "Resume" else "Play",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.White.copy(alpha = 0.09f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onDownloadClick)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Download",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Clean Tab Switcher: Episodes / Details / More Like This
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            tabs.forEach { tab ->
                val isSelected = selectedTab == tab
                Column(
                    modifier = Modifier
                        .clickable { selectedTab = tab }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = tab.label,
                        color = if (isSelected) Color.White else Color.White.copy(alpha = 0.50f),
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .width(if (isSelected) 28.dp else 0.dp)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (isSelected) AnimeEmerald else Color.Transparent)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (selectedTab) {
            DetailsTab.EPISODES -> {
                // Fast Season 1, Season 2, ... chip switcher
                if (detailState.sortedSeasonNumbers.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        detailState.sortedSeasonNumbers.forEach { sNum ->
                            val isActive = sNum == detailState.browsingSeasonNum
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (isActive) AnimeEmerald.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.07f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isActive) AnimeEmerald.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.12f)
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { onSelectSeason(sNum) }
                            ) {
                                Text(
                                    text = "Season $sNum",
                                    color = if (isActive) AnimeEmerald else Color.White.copy(alpha = 0.80f),
                                    fontSize = 12.5.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                if ((detailState.isLoadingSeasons || detailState.isLoadingBrowsingSeason) &&
                    detailState.browsingEpisodes.isEmpty()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = AnimeEmerald,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        detailState.browsingEpisodes.forEachIndexed { idx, ep ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White.copy(alpha = 0.055f),
                                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.10f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onSelectEpisodeForPlay(idx) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = Color.White.copy(alpha = 0.10f)
                                        ) {
                                            Text(
                                                text = "E${ep.epNum.toString().padStart(2, '0')}",
                                                color = Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                            )
                                        }
                                        Text(
                                            text = ep.title.ifBlank { "Episode ${ep.epNum}" },
                                            color = Color.White.copy(alpha = 0.90f),
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.08f))
                                            .clickable { onEpisodeDownloadClick(idx) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Download,
                                            contentDescription = "Download Episode ${ep.epNum}",
                                            tint = Color.White.copy(alpha = 0.85f),
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            DetailsTab.DETAILS -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (overview.isNotBlank()) {
                        Text(
                            text = overview,
                            color = Color.White.copy(alpha = 0.80f),
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp
                        )
                    } else {
                        Text(
                            text = "No synopsis available yet.",
                            color = Color.White.copy(alpha = 0.50f),
                            fontSize = 13.sp
                        )
                    }

                    val cast = meta?.cast.orEmpty()
                    if (cast.isNotEmpty()) {
                        Text(
                            text = "Cast & Characters",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(cast.take(16)) { person ->
                                Column(
                                    modifier = Modifier.width(74.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    if (person.characterImageUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = person.characterImageUrl,
                                            contentDescription = person.characterName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(62.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFF1A1A22))
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(62.dp)
                                                .clip(CircleShape)
                                                .background(Color.White.copy(alpha = 0.10f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = person.characterName.take(1).uppercase(),
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 20.sp
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = person.characterName,
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (person.voiceActorName.isNotBlank()) {
                                        Text(
                                            text = person.voiceActorName,
                                            color = Color.White.copy(alpha = 0.55f),
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            DetailsTab.MORE -> {
                if (detailState.recommendations.isEmpty()) {
                    Text(
                        text = "Loading recommendations…",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                } else {
                    RelatedAnimeGrid(
                        recommendations = detailState.recommendations,
                        onOpenRelated = onOpenRelated,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        }
    }
}
