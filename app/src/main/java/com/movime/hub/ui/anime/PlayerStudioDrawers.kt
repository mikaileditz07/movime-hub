package com.movime.hub.ui.anime

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SubtitlesOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.movime.hub.data.subtitles.OnlineSubtitleFetcher
import com.movime.hub.data.subtitles.OnlineSubtitleItem
import com.movime.hub.data.subtitles.SubtitleFontGallery
import com.movime.hub.model.AnimeSeason
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Live subtitle styling preferences for Subtitle Studio (Style & Position tab).
 */
data class SubtitleStyleConfig(
    val fontSizeSp: Float = 18f,
    val bottomPaddingFraction: Float = 0.08f,
    val bgOpacity: Float = 0.55f,
    val textColor: Color = Color.White,
    val fontId: String = "default"
)

private val JUNK_EP_TITLE_REGEX = Regex(
    """^(mini\s*anime|watch\s*online|hd|fhd|hindi|english|tamil|telugu|multi|full\s*episode|full\s*movie|movie|offline\s*movie)$""",
    RegexOption.IGNORE_CASE
)

/**
 * Produces a clean 2-line player header:
 * - Movies: Line 1 = movie title only, Line 2 = `Movie • 2013` (or `Movie` if year missing). Never repeats the title!
 * - Series/Anime: Line 1 = episode title only (filters junk like "Mini Anime"; falls back to showTitle or "Episode X"),
 *   Line 2 = strictly `S1-E4` (hyphenated).
 */
fun formatCleanEpisodeHeader(
    showTitle: String,
    rawEpLabel: String,
    seasonNum: Int,
    epNum: Int,
    isMovie: Boolean,
    movieYear: String = ""
): Pair<String, String> {
    val cleanShow = showTitle.trim()
    if (isMovie) {
        val yr = movieYear.filter { it.isDigit() }.take(4)
        val line1 = cleanShow.ifBlank { "Movie" }
        val line2 = if (yr.isNotBlank()) "Movie • $yr" else "Movie"
        return line1 to line2
    }
    val cleanedEp = rawEpLabel
        .replace(Regex("""^(Offline\s*[•·\-]\s*)""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""^S\d+\s*[•\-·]?\s*E(P)?\s*\d+\s*[:\-•·—]?\s*""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""^Episode\s*\d+\s*[:\-•·—]?\s*""", RegexOption.IGNORE_CASE), "")
        .trim()
    val validEpTitle = cleanedEp.takeIf {
        it.isNotBlank() &&
            !JUNK_EP_TITLE_REGEX.matches(it) &&
            !it.equals("Select Episode", ignoreCase = true)
    }
    val line1 = validEpTitle ?: cleanShow.ifBlank { "Episode ${epNum.coerceAtLeast(1)}" }
    val line2 = "S${seasonNum.coerceAtLeast(1)}-E${epNum.coerceAtLeast(1)}"
    return line1 to line2
}

/**
 * Compact right-aligned Play Source / Server Switcher side drawer (`widthIn(max = 360.dp)`).
 * Ranks valid working servers (Hindi + 1080p/720p first). Never marks empty/dead servers as "Best".
 */
@Composable
fun PlayerServerDrawer(
    streams: List<AnimeStream>,
    activeStreamIndex: Int,
    onSelectStream: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ranked = remember(streams) {
        streams.mapIndexed { idx, st -> idx to st }
            .sortedWith(
                compareByDescending<Pair<Int, AnimeStream>> { (_, s) -> s.url.isNotBlank() && s.kind != AnimeStreamKind.EMBED }
                    .thenByDescending { (_, s) -> s.langs.any { it.contains("hindi", ignoreCase = true) } }
                    .thenByDescending { (_, s) ->
                        when {
                            s.qualityLabel.contains("1080") -> 1080
                            s.qualityLabel.contains("720") -> 720
                            s.qualityLabel.contains("480") -> 480
                            else -> 360
                        }
                    }
            )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(onClick = onDismiss)
    ) {
        Surface(
            color = Color(0xF00D0F14),
            shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(min = 280.dp, max = 360.dp)
                .align(Alignment.CenterEnd)
                .clickable(enabled = false) {}
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Play Source",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (ranked.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "No servers available",
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 13.sp
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(ranked) { pos, (origIdx, st) ->
                            val isSelected = origIdx == activeStreamIndex
                            val isWorkingDirect = st.url.isNotBlank() && st.kind != AnimeStreamKind.EMBED
                            val isBest = pos == 0 && isWorkingDirect
                            val langText = st.langs.filter { it.isNotBlank() }.joinToString(" · ")
                            val qualText = st.qualityLabel.ifBlank { if (st.kind == AnimeStreamKind.HLS) "HLS" else "HD" }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) Color(0xFF22C55E).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) Color(0xFF22C55E).copy(alpha = 0.65f) else Color.White.copy(alpha = 0.10f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        onSelectStream(origIdx)
                                        onDismiss()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = st.label.ifBlank { "Server ${pos + 1}" },
                                                color = if (isSelected) Color(0xFF22C55E) else Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (isBest) {
                                                Surface(
                                                    shape = RoundedCornerShape(4.dp),
                                                    color = Color(0xFF22C55E).copy(alpha = 0.2f)
                                                ) {
                                                    Text(
                                                        text = "BEST",
                                                        color = Color(0xFF22C55E),
                                                        fontSize = 9.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = listOf(qualText, langText).filter { it.isNotBlank() }.joinToString(" · "),
                                            color = Color.White.copy(alpha = 0.58f),
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Active",
                                            tint = Color(0xFF22C55E),
                                            modifier = Modifier.size(18.dp)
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

/**
 * Separated single-column Audio-only side drawer (NO subtitles mixed inside).
 */
@Composable
fun PlayerAudioOnlyDrawer(
    audioOptions: List<String>,
    selectedAudio: String,
    onSelectAudio: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(onClick = onDismiss)
    ) {
        Surface(
            color = Color(0xF00D0F14),
            shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(min = 250.dp, max = 320.dp)
                .align(Alignment.CenterEnd)
                .clickable(enabled = false) {}
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Audio",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (audioOptions.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Default Audio",
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 13.sp
                        )
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(audioOptions) { lang ->
                            val isSelected = selectedAudio.equals(lang, ignoreCase = true)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) Color(0xFF22C55E).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) Color(0xFF22C55E).copy(alpha = 0.6f) else Color.White.copy(alpha = 0.10f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        onSelectAudio(lang)
                                        onDismiss()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = lang,
                                        color = if (isSelected) Color(0xFF22C55E) else Color.White,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Selected",
                                            tint = Color(0xFF22C55E),
                                            modifier = Modifier.size(18.dp)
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

/**
 * 2-tab Subtitle Studio side drawer:
 * 1. `Tracks & Online`: Off, embedded/loaded tracks, online subtitle search/fetch (OpenSubtitles public), local `.srt`/`.vtt` picker.
 * 2. `Style & Position`: Font Gallery (7 fonts incl. bundled Bangla `Li Jashir`), slim sliders for Font Size, Vertical Position, Background Opacity, and Text Color presets.
 */
@Composable
fun PlayerSubtitleStudioDrawer(
    subtitleLabels: List<String>,
    selectedSubtitleIndex: Int, // -1 = Off
    styleConfig: SubtitleStyleConfig,
    mediaTitle: String = "",
    imdbId: String = "",
    isMovie: Boolean = true,
    seasonNum: Int = 1,
    epNum: Int = 1,
    onSelectSubtitle: (Int) -> Unit,
    onOnlineSubtitleSelected: (OnlineSubtitleItem) -> Unit = {},
    onLocalSubtitlePicked: (Uri) -> Unit,
    onStyleChanged: (SubtitleStyleConfig) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableIntStateOf(0) } // 0 = Tracks & Online, 1 = Style & Position
    var onlineSubs by remember(mediaTitle, seasonNum, epNum) { mutableStateOf<List<OnlineSubtitleItem>>(emptyList()) }
    var isFetchingOnline by remember { mutableStateOf(false) }
    var onlineError by remember { mutableStateOf("") }
    var loadingFontId by remember { mutableStateOf<String?>(null) }
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onLocalSubtitlePicked(uri)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(onClick = onDismiss)
    ) {
        Surface(
            color = Color(0xF00D0F14),
            shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(min = 300.dp, max = 390.dp)
                .align(Alignment.CenterEnd)
                .clickable(enabled = false) {}
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Subtitles,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Subtitle Studio",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // 2 clean toggle tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("Tracks & Online", "Style & Position").forEachIndexed { idx, label ->
                        val selected = activeTab == idx
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) Color.White else Color.Transparent)
                                .clickable { activeTab = idx }
                                .padding(vertical = 7.dp)
                        ) {
                            Text(
                                text = label,
                                color = if (selected) Color.Black else Color.White.copy(alpha = 0.78f),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (activeTab == 0) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        // Off card
                        val isOff = selectedSubtitleIndex < 0
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isOff) Color(0xFF22C55E).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                            border = BorderStroke(
                                1.dp,
                                if (isOff) Color(0xFF22C55E).copy(alpha = 0.6f) else Color.White.copy(alpha = 0.10f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectSubtitle(-1) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SubtitlesOff,
                                        contentDescription = null,
                                        tint = if (isOff) Color(0xFF22C55E) else Color.White.copy(alpha = 0.75f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "Off",
                                            color = if (isOff) Color(0xFF22C55E) else Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "Disable subtitles",
                                            color = Color.White.copy(alpha = 0.55f),
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                                if (isOff) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Selected",
                                        tint = Color(0xFF22C55E),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        subtitleLabels.forEachIndexed { idx, label ->
                            val isSelected = selectedSubtitleIndex == idx
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) Color(0xFF22C55E).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) Color(0xFF22C55E).copy(alpha = 0.6f) else Color.White.copy(alpha = 0.10f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onSelectSubtitle(idx) }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = label,
                                        color = if (isSelected) Color(0xFF22C55E) else Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Selected",
                                            tint = Color(0xFF22C55E),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        // Online Subtitles Section
                        OutlinedButton(
                            onClick = {
                                if (isFetchingOnline) return@OutlinedButton
                                isFetchingOnline = true
                                onlineError = ""
                                scope.launch {
                                    val found = OnlineSubtitleFetcher.fetchSubtitles(
                                        title = mediaTitle,
                                        imdbIdHint = imdbId,
                                        isMovie = isMovie,
                                        seasonNumber = seasonNum,
                                        episodeNumber = epNum
                                    )
                                    onlineSubs = found
                                    if (found.isEmpty()) onlineError = "No online subtitles found."
                                    isFetchingOnline = false
                                }
                            },
                            border = BorderStroke(1.dp, Color(0xFF22C55E).copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isFetchingOnline) {
                                CircularProgressIndicator(
                                    color = Color(0xFF22C55E),
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(15.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.CloudDownload,
                                    contentDescription = null,
                                    tint = Color(0xFF86EFAC),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isFetchingOnline) "Searching subtitles…" else "Find Online Subtitles",
                                color = Color(0xFF86EFAC),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        if (onlineError.isNotBlank()) {
                            Text(
                                text = onlineError,
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }

                        onlineSubs.forEach { item ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color.White.copy(alpha = 0.06f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        onOnlineSubtitleSelected(item)
                                        onDismiss()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = item.label,
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "Use",
                                        color = Color(0xFF22C55E),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = { filePicker.launch(arrayOf("*/*")) },
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Load Local .srt / .vtt File",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        // Font Gallery (7 curated fonts incl. user's bundled Bangla font)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Font Gallery",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(SubtitleFontGallery.options) { fontOpt ->
                                    val chosen = styleConfig.fontId == fontOpt.id
                                    var previewFamily by remember(fontOpt.id) {
                                        mutableStateOf(
                                            SubtitleFontGallery.getCachedTypeface(context, fontOpt.id)
                                                ?.let { FontFamily(it) }
                                                ?: FontFamily.Default
                                        )
                                    }
                                    LaunchedEffect(fontOpt.id) {
                                        if (fontOpt.assetPath != null || SubtitleFontGallery.getCachedTypeface(context, fontOpt.id) != null) {
                                            SubtitleFontGallery.getCachedTypeface(context, fontOpt.id)?.let {
                                                previewFamily = FontFamily(it)
                                            }
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (chosen) Color(0xFF22C55E).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                                        border = BorderStroke(
                                            1.dp,
                                            if (chosen) Color(0xFF22C55E).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.12f)
                                        ),
                                        modifier = Modifier
                                            .width(96.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                onStyleChanged(styleConfig.copy(fontId = fontOpt.id))
                                                if (fontOpt.downloadUrl != null &&
                                                    SubtitleFontGallery.getCachedTypeface(context, fontOpt.id) == null
                                                ) {
                                                    loadingFontId = fontOpt.id
                                                    scope.launch {
                                                        val tf = SubtitleFontGallery.loadOrDownloadTypeface(context, fontOpt.id)
                                                        previewFamily = FontFamily(tf)
                                                        loadingFontId = null
                                                        onStyleChanged(styleConfig.copy(fontId = fontOpt.id))
                                                    }
                                                }
                                            }
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                                        ) {
                                            if (loadingFontId == fontOpt.id) {
                                                CircularProgressIndicator(
                                                    color = Color(0xFF22C55E),
                                                    strokeWidth = 2.dp,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            } else {
                                                Text(
                                                    text = fontOpt.previewSample,
                                                    color = if (chosen) Color(0xFF86EFAC) else Color.White,
                                                    fontSize = 14.sp,
                                                    fontFamily = previewFamily,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1
                                                )
                                            }
                                            Text(
                                                text = fontOpt.displayName,
                                                color = Color.White.copy(alpha = 0.58f),
                                                fontSize = 9.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Ultra-slim Font Size slider
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Font Size · ${styleConfig.fontSizeSp.roundToInt()}sp",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            SlimStudioSlider(
                                value = styleConfig.fontSizeSp,
                                valueRange = 12f..32f,
                                onValueChange = { onStyleChanged(styleConfig.copy(fontSizeSp = it)) }
                            )
                        }

                        // Ultra-slim Vertical Position slider
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Vertical Position (Up / Down)",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            SlimStudioSlider(
                                value = styleConfig.bottomPaddingFraction,
                                valueRange = 0.02f..0.35f,
                                onValueChange = { onStyleChanged(styleConfig.copy(bottomPaddingFraction = it)) }
                            )
                        }

                        // Ultra-slim Background Opacity slider
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Background Opacity · ${(styleConfig.bgOpacity * 100).roundToInt()}%",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            SlimStudioSlider(
                                value = styleConfig.bgOpacity,
                                valueRange = 0f..0.95f,
                                onValueChange = { onStyleChanged(styleConfig.copy(bgOpacity = it)) }
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Text Color",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                listOf(
                                    Color.White,
                                    Color(0xFFFFE066),
                                    Color(0xFF67E8F9),
                                    Color(0xFF22C55E)
                                ).forEach { col ->
                                    val chosen = styleConfig.textColor == col
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(col)
                                            .border(
                                                width = if (chosen) 2.dp else 1.dp,
                                                color = if (chosen) Color.White else Color.White.copy(alpha = 0.35f),
                                                shape = CircleShape
                                            )
                                            .clickable { onStyleChanged(styleConfig.copy(textColor = col)) }
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = { onStyleChanged(SubtitleStyleConfig()) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White.copy(alpha = 0.12f),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Reset Style", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Ultra-slim 3.dp track slider with crisp 12.dp circular thumb for Subtitle Studio controls.
 */
@Composable
private fun SlimStudioSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val thumbSize = 12.dp

    BoxWithConstraints(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .fillMaxWidth()
            .height(26.dp)
            .pointerInput(valueRange) {
                detectTapGestures { offset ->
                    val w = size.width.coerceAtLeast(1).toFloat()
                    val f = (offset.x / w).coerceIn(0f, 1f)
                    onValueChange(valueRange.start + f * span)
                }
            }
            .pointerInput(valueRange) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val w = size.width.coerceAtLeast(1).toFloat()
                    val f = (change.position.x / w).coerceIn(0f, 1f)
                    onValueChange(valueRange.start + f * span)
                }
            }
    ) {
        val thumbOffset = ((maxWidth - thumbSize) * fraction).coerceAtLeast(0.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.22f))
        )
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(3.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF22C55E))
            )
        }
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(thumbSize)
                .clip(CircleShape)
                .background(Color.White)
                .border(1.5.dp, Color(0xFF22C55E), CircleShape)
        )
    }
}

/**
 * Floating draggable PiP mini-player hoisted at the root app container level
 * so playback persists smoothly when navigating back from Details Page to Home/Search/Library.
 */
@Composable
fun FloatingPipMiniPlayer(
    title: String,
    subtitle: String,
    isPlaying: Boolean,
    onTogglePlayPause: () -> Unit,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xF2101218),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
        shadowElevation = 10.dp,
        modifier = modifier
            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    offsetX += dragAmount.x
                    offsetY += dragAmount.y
                }
            }
            .width(236.dp)
            .clickable(onClick = onExpand)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF22C55E).copy(alpha = 0.18f))
                    .clickable(onClick = onTogglePlayPause),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title.ifBlank { "Now Playing" },
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(onClick = onExpand, modifier = Modifier.size(26.dp)) {
                Icon(
                    imageVector = Icons.Rounded.OpenInFull,
                    contentDescription = "Expand",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(15.dp)
                )
            }
            IconButton(onClick = onClose, modifier = Modifier.size(26.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close",
                    tint = Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * Compact right-aligned dark-glass Episodes side drawer (`widthIn(max = 360.dp)`) for seamless
 * in-player season/episode switching without leaving full-screen playback.
 */
@Composable
fun PlayerEpisodesDrawer(
    seasonsMap: Map<Int, AnimeSeason>,
    browsingSeasonNum: Int,
    playingSeasonNum: Int,
    playingEpIndex: Int,
    isLoadingSeason: Boolean,
    onSelectSeason: (Int) -> Unit,
    onSelectEpisode: (Int, Int) -> Unit, // (seasonNum, epIndex)
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sortedSeasonKeys = remember(seasonsMap) { seasonsMap.keys.sorted() }
    val activeSeasonKey = when {
        seasonsMap.containsKey(browsingSeasonNum) -> browsingSeasonNum
        seasonsMap.containsKey(playingSeasonNum) -> playingSeasonNum
        else -> sortedSeasonKeys.firstOrNull() ?: 1
    }
    val episodes = seasonsMap[activeSeasonKey]?.episodes.orEmpty()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.52f))
            .clickable(onClick = onDismiss)
    ) {
        Surface(
            color = Color(0xF00D0F14),
            shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(min = 290.dp, max = 360.dp)
                .align(Alignment.CenterEnd)
                .clickable(enabled = false) {}
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Episodes",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (sortedSeasonKeys.size > 1) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(sortedSeasonKeys) { sNum ->
                            val selected = sNum == activeSeasonKey
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.09f),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) Color.White else Color.White.copy(alpha = 0.14f)
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { onSelectSeason(sNum) }
                            ) {
                                Text(
                                    text = "Season $sNum",
                                    color = if (selected) Color.Black else Color.White.copy(alpha = 0.88f),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                when {
                    isLoadingSeason -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "Loading episodes…",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 12.5.sp
                            )
                        }
                    }
                    episodes.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "No episodes available",
                                color = Color.White.copy(alpha = 0.6f),
                                fontSize = 12.5.sp
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            itemsIndexed(episodes) { idx, ep ->
                                val isPlayingThis = activeSeasonKey == playingSeasonNum && idx == playingEpIndex
                                val epNumLabel = "E${ep.epNum.coerceAtLeast(idx + 1)}"
                                val cleanedTitle = ep.title
                                    .replace(Regex("""^Episode\s*\d+\s*[:\-•·—]?\s*""", RegexOption.IGNORE_CASE), "")
                                    .trim()
                                    .takeIf { it.isNotBlank() && !JUNK_EP_TITLE_REGEX.matches(it) }
                                    ?: "Episode ${ep.epNum.coerceAtLeast(idx + 1)}"

                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isPlayingThis) Color(0xFF22C55E).copy(alpha = 0.16f) else Color.White.copy(alpha = 0.06f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isPlayingThis) Color(0xFF22C55E).copy(alpha = 0.65f) else Color.White.copy(alpha = 0.10f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            onSelectEpisode(activeSeasonKey, idx)
                                            onDismiss()
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (isPlayingThis) Color(0xFF22C55E).copy(alpha = 0.25f) else Color.White.copy(alpha = 0.10f)
                                        ) {
                                            Text(
                                                text = epNumLabel,
                                                color = if (isPlayingThis) Color(0xFF22C55E) else Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = cleanedTitle,
                                                color = if (isPlayingThis) Color(0xFF22C55E) else Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = if (isPlayingThis) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "S${activeSeasonKey}-E${ep.epNum.coerceAtLeast(idx + 1)}",
                                                color = Color.White.copy(alpha = 0.55f),
                                                fontSize = 10.5.sp
                                            )
                                        }
                                        if (isPlayingThis) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Playing",
                                                tint = Color(0xFF22C55E),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.PlayArrow,
                                                contentDescription = "Play",
                                                tint = Color.White.copy(alpha = 0.65f),
                                                modifier = Modifier.size(18.dp)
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
}
