package com.movime.hub.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.movime.hub.BuildConfig
import com.movime.hub.data.anime.AnimeDownloadController
import com.movime.hub.data.local.MovimeLocalStore
import com.movime.hub.data.local.MovimeNote
import com.movime.hub.data.local.MovimeUpdateInfo
import com.movime.hub.model.AnimeDownloadQuality
import com.movime.hub.model.AnimeDownloadRecord
import com.movime.hub.model.AnimeDownloadedGroupItem
import com.movime.hub.model.AnimeLibraryTab
import com.movime.hub.model.formatBytesHuman
import com.movime.hub.ui.theme.GlassCardFill
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.GlassElevatedFill
import com.movime.hub.ui.theme.GlassInputFill
import com.movime.hub.ui.theme.PitchBlack
import com.movime.hub.ui.theme.PureWhite
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.TextMuted
import com.movime.hub.ui.theme.TextSecondary
import com.movime.hub.ui.theme.ambientGlassBackdrop
import com.movime.hub.ui.theme.liquidGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback

enum class MovimeTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Default.Home),
    LIBRARY("Library", Icons.Default.Bookmark),
    NOTES("Notes", Icons.Default.EditNote),
    SETTINGS("Settings", Icons.Default.Settings)
}

/**
 * MovieBox-style slim 40.dp pill Search Bar for Movime Hub header.
 */
@Composable
fun MovimeSlimSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    onFocusClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(40.dp)
                .liquidGlassSurface(shape = RoundedCornerShape(50), fillColor = GlassInputFill)
                .clickable { onFocusClick() }
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = "Search",
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search Anime, Movies, Web-Series...",
                            color = TextMuted,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                        textStyle = TextStyle(color = PureWhite, fontSize = 13.sp, fontWeight = FontWeight.Medium),
                        cursorBrush = SolidColor(PureWhite),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = onClear, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear",
                            tint = TextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(50),
            color = PureWhite,
            modifier = Modifier
                .height(40.dp)
                .liquidGlassTouchFeedback()
                .clickable { onSearch() }
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 15.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Search",
                    color = PitchBlack,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}

/**
 * N-Zik style Scroll-Collapsing Floating Liquid Glass Bottom Navigation Bar:
 * - Expanded: 4-tab frosted pill (Home, Library, Notes, Settings) with smooth active pill indicator.
 * - Collapsed (on downward scroll): smoothly shrinks with spring physics into a compact circular Home pill.
 */
@Composable
fun MovimeFloatingLiquidNavBar(
    selectedTab: MovimeTab,
    isCollapsed: Boolean,
    onSelectTab: (MovimeTab) -> Unit,
    onExpandFromCollapsed: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pillWidth by animateDpAsState(
        targetValue = if (isCollapsed) 58.dp else 326.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "nav_pill_width"
    )

    Box(
        modifier = modifier
            .navigationBarsPadding()
            .padding(bottom = 14.dp)
            .width(pillWidth)
            .height(58.dp)
            .liquidGlassSurface(shape = CircleShape, fillColor = GlassElevatedFill),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(targetState = isCollapsed, label = "nav_collapse_content") { collapsed ->
            if (collapsed) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .liquidGlassTouchFeedback()
                        .clickable {
                            onExpandFromCollapsed()
                            onSelectTab(MovimeTab.HOME)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Home,
                        contentDescription = "Expand Navigation",
                        tint = PureWhite,
                        modifier = Modifier.size(24.dp)
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MovimeTab.entries.forEach { tab ->
                        val active = tab == selectedTab
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (active) PureWhite else Color.Transparent)
                                .liquidGlassTouchFeedback()
                                .clickable { onSelectTab(tab) }
                                .padding(horizontal = if (active) 14.dp else 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = if (active) PitchBlack else TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            AnimatedVisibility(visible = active, enter = fadeIn(), exit = fadeOut()) {
                                Text(
                                    text = tab.label,
                                    color = PitchBlack,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * NestedScrollConnection that triggers N-Zik navbar collapse on scroll-down and expand on scroll-up.
 */
@Composable
fun rememberNavbarCollapseConnection(
    onCollapseChanged: (Boolean) -> Unit
): NestedScrollConnection {
    return remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -12f) onCollapseChanged(true)
                else if (available.y > 12f) onCollapseChanged(false)
                return Offset.Zero
            }
        }
    }
}

/**
 * Library Screen: Saved Bookmarks, Watch History (with resume bar), and Downloads (Movies + Series Folders).
 */
@Composable
fun MovimeLibraryScreen(
    localStore: MovimeLocalStore,
    downloadController: AnimeDownloadController,
    onOpenSavedOrHistory: (com.movime.hub.model.EnrichedAnimeEntry, Int?, Int?, Long) -> Unit,
    onOpenOfflineRecord: (AnimeDownloadRecord, List<AnimeDownloadRecord>) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableStateOf(AnimeLibraryTab.DOWNLOADS) }
    var openSeriesFolder by remember { mutableStateOf<AnimeDownloadedGroupItem.SeriesFolder?>(null) }

    val savedItems by localStore.savedItems.collectAsStateWithLifecycle()
    val historyItems by localStore.watchHistory.collectAsStateWithLifecycle()
    val activeQueue by downloadController.activeQueue.collectAsStateWithLifecycle()
    val groupedDownloads by downloadController.groupedCompletedDownloads.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .ambientGlassBackdrop()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))
        Text(text = "My Library", color = PureWhite, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(modifier = Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AnimeLibraryTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Surface(
                    shape = CircleShape,
                    color = if (selected) PureWhite else GlassChipFill,
                    border = BorderStroke(1.dp, if (selected) PureWhite else Color(0x33FFFFFF)),
                    modifier = Modifier
                        .liquidGlassTouchFeedback()
                        .clickable {
                            activeTab = tab
                            openSeriesFolder = null
                        }
                ) {
                    Text(
                        text = tab.name.lowercase().replaceFirstChar { it.uppercase() },
                        color = if (selected) PitchBlack else PureWhite,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        when (activeTab) {
            AnimeLibraryTab.SAVED -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 100.dp)
                ) {
                    if (savedItems.isEmpty()) {
                        item { Text("No saved anime or movies yet.", color = TextSecondary, fontSize = 13.5.sp) }
                    }
                    items(savedItems, key = { it.animeId }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(RoundedCornerShape(14.dp))
                                .clickable { onOpenSavedOrHistory(item.toEnrichedAnimeEntry(), null, null, 0L) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, color = PureWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("${item.year.ifBlank { "HD" }} • ${if (item.isMovie) "Movie" else "Series"}", color = TextSecondary, fontSize = 12.sp)
                            }
                            IconButton(onClick = { localStore.removeSaved(item.animeId) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove", tint = TextSecondary)
                            }
                        }
                    }
                }
            }

            AnimeLibraryTab.HISTORY -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 100.dp)
                ) {
                    if (historyItems.isEmpty()) {
                        item { Text("Watch history is empty.", color = TextSecondary, fontSize = 13.5.sp) }
                    }
                    items(historyItems, key = { it.animeId }) { h ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(RoundedCornerShape(14.dp))
                                .clickable {
                                    onOpenSavedOrHistory(h.toEnrichedAnimeEntry(), h.seasonNumber, h.episodeNumber, h.positionMs)
                                }
                                .padding(12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(h.title, color = PureWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("${h.episodeBadge} • ${h.formattedProgress}", color = TextSecondary, fontSize = 12.sp)
                                }
                                IconButton(onClick = { localStore.removeHistoryItem(h.animeId) }) {
                                    Icon(Icons.Default.Close, contentDescription = "Delete", tint = TextSecondary)
                                }
                            }
                            if (h.progressFraction > 0f) {
                                Spacer(modifier = Modifier.height(6.dp))
                                LinearProgressIndicator(
                                    progress = { h.progressFraction },
                                    color = PureWhite,
                                    trackColor = Color(0x33FFFFFF),
                                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape)
                                )
                            }
                        }
                    }
                }
            }

            AnimeLibraryTab.DOWNLOADS -> {
                val openedFolder = openSeriesFolder
                if (openedFolder != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
                        Text(
                            text = "← ${openedFolder.animeTitle} (${openedFolder.episodes.size} eps)",
                            color = PureWhite,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { openSeriesFolder = null }
                        )
                    }
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 100.dp)
                    ) {
                        items(openedFolder.episodes, key = { it.downloadId }) { epRec ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(RoundedCornerShape(12.dp))
                                    .clickable { onOpenOfflineRecord(epRec, openedFolder.episodes) }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = PureWhite)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(epRec.episodeCode, color = PureWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("${epRec.qualityLabel} • ${formatBytesHuman(epRec.bytesDownloaded)}", color = TextSecondary, fontSize = 12.sp)
                                }
                                IconButton(onClick = { downloadController.cancelOrDeleteDownload(epRec.downloadId) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = TextSecondary)
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 100.dp)
                    ) {
                        if (activeQueue.isNotEmpty()) {
                            item { Text("Downloading Queue", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                            items(activeQueue, key = { it.downloadId }) { rec ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlassSurface(RoundedCornerShape(14.dp))
                                        .padding(12.dp)
                                ) {
                                    Text("${rec.animeTitle} • ${rec.episodeCode}", color = PureWhite, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                                    val speedTxt = if (rec.speedBytesPerSec > 0L) " • ${formatBytesHuman(rec.speedBytesPerSec)}/s" else ""
                                    Text("${rec.status.name} • ${rec.percentDownloaded.toInt()}%$speedTxt", color = TextSecondary, fontSize = 12.sp)
                                    Spacer(modifier = Modifier.height(6.dp))
                                    LinearProgressIndicator(
                                        progress = { (rec.percentDownloaded / 100f).coerceIn(0f, 1f) },
                                        color = PureWhite,
                                        trackColor = Color(0x33FFFFFF),
                                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape)
                                    )
                                }
                            }
                        }

                        if (groupedDownloads.isEmpty() && activeQueue.isEmpty()) {
                            item { Text("No offline downloads yet.", color = TextSecondary, fontSize = 13.5.sp) }
                        }

                        items(groupedDownloads, key = { it.stableKey }) { group ->
                            when (group) {
                                is AnimeDownloadedGroupItem.MovieEntry -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .liquidGlassSurface(RoundedCornerShape(14.dp))
                                            .clickable { onOpenOfflineRecord(group.record, listOf(group.record)) }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null, tint = PureWhite)
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(group.record.animeTitle, color = PureWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                            Text("Movie • ${group.record.qualityLabel} • ${formatBytesHuman(group.record.bytesDownloaded)}", color = TextSecondary, fontSize = 12.sp)
                                        }
                                        IconButton(onClick = { downloadController.cancelOrDeleteDownload(group.record.downloadId) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = TextSecondary)
                                        }
                                    }
                                }

                                is AnimeDownloadedGroupItem.SeriesFolder -> {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .liquidGlassSurface(RoundedCornerShape(14.dp))
                                            .clickable { openSeriesFolder = group }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Default.Folder, contentDescription = null, tint = PureWhite)
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(group.animeTitle, color = PureWhite, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                            Text("${group.episodes.size} Episode(s) • ${formatBytesHuman(group.totalBytes)}", color = TextSecondary, fontSize = 12.sp)
                                        }
                                        IconButton(onClick = { downloadController.deleteSeriesFolder(group.animeId) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete Folder", tint = TextSecondary)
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

/**
 * Dedicated Notes Tab: Personal notes tagged to Anime, Movies, or Web-Series.
 */
@Composable
fun MovimeNotesScreen(
    localStore: MovimeLocalStore,
    modifier: Modifier = Modifier
) {
    val notes by localStore.notes.collectAsStateWithLifecycle()
    var search by remember { mutableStateOf("") }
    var editingNote by remember { mutableStateOf<MovimeNote?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    val filtered = remember(notes, search) {
        if (search.isBlank()) notes else notes.filter {
            it.title.contains(search, true) || it.mediaTitle.contains(search, true) || it.content.contains(search, true)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .ambientGlassBackdrop()
            .statusBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Personal Notes", color = PureWhite, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                Surface(
                    shape = CircleShape,
                    color = PureWhite,
                    modifier = Modifier
                        .liquidGlassTouchFeedback()
                        .clickable {
                            editingNote = null
                            showEditor = true
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "New Note", tint = PitchBlack, modifier = Modifier.size(16.dp))
                        Text("New Note", color = PitchBlack, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search notes by anime, movie, or text...", color = TextMuted) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 110.dp)
            ) {
                if (filtered.isEmpty()) {
                    item {
                        Text("Save episode timestamps, watch order, or theories here.", color = TextSecondary, fontSize = 13.5.sp)
                    }
                }
                items(filtered, key = { it.id }) { note ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlassSurface(RoundedCornerShape(14.dp))
                            .clickable {
                                editingNote = note
                                showEditor = true
                            }
                            .padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${note.mediaType} • ${note.mediaTitle}",
                                color = TextSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { localStore.deleteNote(note.id) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete Note", tint = TextSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                        Text(note.title, color = PureWhite, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(note.content, color = TextSecondary, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    if (showEditor) {
        var mediaTitle by remember(editingNote) { mutableStateOf(editingNote?.mediaTitle.orEmpty()) }
        var mediaType by remember(editingNote) { mutableStateOf(editingNote?.mediaType ?: "Anime") }
        var title by remember(editingNote) { mutableStateOf(editingNote?.title.orEmpty()) }
        var content by remember(editingNote) { mutableStateOf(editingNote?.content.orEmpty()) }

        Dialog(onDismissRequest = { showEditor = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(RoundedCornerShape(20.dp), fillColor = GlassElevatedFill)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(if (editingNote == null) "New Note" else "Edit Note", color = PureWhite, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                OutlinedTextField(value = mediaTitle, onValueChange = { mediaTitle = it }, label = { Text("Anime / Movie / Series") }, singleLine = true)
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Note Heading") }, singleLine = true)
                OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("Notes / Timestamp") }, minLines = 3)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { showEditor = false }, modifier = Modifier.weight(1f)) {
                        Text("Cancel", color = PureWhite)
                    }
                    Button(
                        onClick = {
                            if (title.isNotBlank() || content.isNotBlank()) {
                                localStore.saveNote(
                                    (editingNote ?: MovimeNote(mediaTitle = mediaTitle, mediaType = mediaType, title = title, content = content))
                                        .copy(mediaTitle = mediaTitle.ifBlank { "General" }, mediaType = mediaType, title = title.ifBlank { "Note" }, content = content)
                                )
                                showEditor = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = PureWhite, contentColor = PitchBlack),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * Settings Tab: Quality, Dub Preference, Auto-Play, Wi-Fi Only, DoH DNS, Active Domains, Backup, Update Check.
 */
@Composable
fun MovimeSettingsScreen(
    localStore: MovimeLocalStore,
    downloadController: AnimeDownloadController,
    activeDomainsSummary: List<Pair<String, String>>,
    onManualSync: () -> Unit,
    onCheckUpdates: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val settings by localStore.settings.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .ambientGlassBackdrop()
            .statusBarsPadding()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 10.dp, bottom = 110.dp)
    ) {
        item {
            Text("Settings", color = PureWhite, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Playback & Downloads", color = PureWhite, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                SettingsToggleRow("Auto-Play Next Episode", settings.autoPlayNextEpisode) { enabled ->
                    localStore.updateSettings { it.copy(autoPlayNextEpisode = enabled) }
                }
                SettingsToggleRow("Wi-Fi Only Downloads", settings.wifiOnlyDownloads) { enabled ->
                    localStore.updateSettings { it.copy(wifiOnlyDownloads = enabled) }
                }
                SettingsToggleRow("Cloudflare / Google DoH IPv4 DNS", settings.enableDohIpv4Dns) { enabled ->
                    localStore.updateSettings { it.copy(enableDohIpv4Dns = enabled) }
                }
                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text("Offline Storage Used", color = TextSecondary, fontSize = 13.sp)
                    Text(formatBytesHuman(downloadController.getTotalDownloadedBytes()), color = PureWhite, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Live Scraper Domains", color = PureWhite, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                    IconButton(onClick = onManualSync, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = "Sync Domains", tint = PureWhite, modifier = Modifier.size(18.dp))
                    }
                }
                activeDomainsSummary.forEach { (label, domain) ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(label, color = TextSecondary, fontSize = 12.sp)
                        Text(domain, color = PureWhite, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Backup & Updates", color = PureWhite, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(localStore.exportBackupJson()))
                            Toast.makeText(context, "JSON backup copied to clipboard", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Export JSON", color = PureWhite, fontSize = 12.5.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            val pasted = clipboard.getText()?.text.orEmpty()
                            val ok = localStore.importBackupJson(pasted)
                            Toast.makeText(
                                context,
                                if (ok) "Backup restored!" else "Copy valid Movime Hub JSON first",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Import JSON", color = PureWhite, fontSize = 12.5.sp)
                    }
                }

                HorizontalDivider(color = Color(0x22FFFFFF))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = TextSecondary, fontSize = 12.5.sp)
                    Button(
                        onClick = onCheckUpdates,
                        colors = ButtonDefaults.buttonColors(containerColor = PureWhite, contentColor = PitchBlack)
                    ) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Check Updates", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = PitchBlack, checkedTrackColor = PureWhite)
        )
    }
}

/**
 * In-App Update Modal Dialog triggered whenever `updateInfo.latestVersionCode > BuildConfig.VERSION_CODE`.
 */
@Composable
fun MovimeUpdateDialog(
    updateInfo: MovimeUpdateInfo,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    Dialog(onDismissRequest = { if (!updateInfo.forceUpdate) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(RoundedCornerShape(22.dp), fillColor = GlassElevatedFill)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = PureWhite, modifier = Modifier.size(26.dp))
                Column {
                    Text("New Update Available", color = PureWhite, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                    Text(updateInfo.latestVersionName, color = TextSecondary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (updateInfo.releaseNotes.isNotBlank()) {
                Text(updateInfo.releaseNotes, color = TextSecondary, fontSize = 13.sp, lineHeight = 19.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                if (!updateInfo.forceUpdate) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text("Later", color = PureWhite)
                    }
                }
                Button(
                    onClick = {
                        if (updateInfo.apkUrl.startsWith("http", ignoreCase = true)) {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(updateInfo.apkUrl)))
                            }
                        } else {
                            Toast.makeText(context, "Update URL not configured in Gist yet.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PureWhite, contentColor = PitchBlack),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Update Now", fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}
