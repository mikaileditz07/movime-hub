package com.movime.hub.ui.anime

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.movime.hub.model.AnimeStream
import com.movime.hub.model.AnimeStreamKind
import com.movime.hub.model.AnimeStreamQualityVariant
import com.movime.hub.model.formatBytesHuman
import java.util.Locale

data class CleanSourceOption(
    val streamIndex: Int,
    val stream: AnimeStream,
    val variant: AnimeStreamQualityVariant?,
    val resolutionBadge: String,
    val resolutionRank: Int,
    val sizeBytes: Long,
    val formatLabel: String,
    val hasCc: Boolean,
    val languageLabel: String
)

private val QUALITY_FILTER_CHIPS = listOf("All", "1080p", "720p", "480p", "360p")

fun buildCleanSourceOptions(streams: List<AnimeStream>): List<CleanSourceOption> {
    val minValidVideoSizeBytes = 5L * 1024L * 1024L
    val raw = mutableListOf<CleanSourceOption>()
    streams.forEachIndexed { idx, st ->
        val hasSubs = st.subtitles.isNotEmpty()
        if (st.qualityVariants.isNotEmpty()) {
            st.qualityVariants.forEach { v ->
                val normRes = normalizeQualityChip(v.label)
                val rawSize = if (v.sizeBytes > 0L) v.sizeBytes else st.sizeBytes
                val safeSize = if (rawSize >= minValidVideoSizeBytes) rawSize else 0L
                raw.add(
                    CleanSourceOption(
                        streamIndex = idx,
                        stream = st,
                        variant = v,
                        resolutionBadge = normRes,
                        resolutionRank = qualityRank(normRes),
                        sizeBytes = safeSize,
                        formatLabel = if (v.isHls) "HLS" else v.format.ifBlank { "MP4" }.uppercase(Locale.US),
                        hasCc = v.hasSubtitles || hasSubs,
                        languageLabel = v.language.takeIf { it.isNotBlank() && !it.equals("Original Audio", true) }
                            ?: st.langs.firstOrNull().orEmpty()
                    )
                )
            }
        } else if (st.kind != AnimeStreamKind.EMBED || st.offlineDownloadId.isNotBlank()) {
            val normRes = normalizeQualityChip(st.qualityLabel.ifBlank { "HD" })
            val safeSize = if (st.sizeBytes >= minValidVideoSizeBytes) st.sizeBytes else 0L
            raw.add(
                CleanSourceOption(
                    streamIndex = idx,
                    stream = st,
                    variant = null,
                    resolutionBadge = normRes,
                    resolutionRank = qualityRank(normRes),
                    sizeBytes = safeSize,
                    formatLabel = when {
                        st.offlineDownloadId.isNotBlank() -> "OFFLINE"
                        st.kind == AnimeStreamKind.HLS -> "HLS"
                        else -> "MP4"
                    },
                    hasCc = hasSubs,
                    languageLabel = st.langs.firstOrNull().orEmpty()
                )
            )
        }
    }

    // Deduplicate identical (resolution, sizeBucket, format, language) entries cleanly
    return raw
        .sortedWith(
            compareByDescending<CleanSourceOption> { it.formatLabel == "OFFLINE" }
                .thenByDescending { it.languageLabel.contains("hindi", ignoreCase = true) }
                .thenByDescending { it.resolutionRank }
                .thenByDescending { it.sizeBytes > 0L }
                .thenByDescending { it.formatLabel == "MP4" }
        )
        .distinctBy { opt ->
            val sizeKey = if (opt.sizeBytes > 0L) opt.sizeBytes / (1024L * 1024L) else -1L
            "${opt.resolutionBadge}|$sizeKey|${opt.formatLabel}|${opt.languageLabel.lowercase(Locale.US)}"
        }
}

private fun normalizeQualityChip(raw: String): String {
    val upper = raw.trim().uppercase(Locale.US)
    return when {
        upper.contains("4K") || upper.contains("2160") -> "2160p"
        upper.contains("1440") || upper.contains("2K") -> "1440p"
        upper.contains("1080") -> "1080p"
        upper.contains("720") -> "720p"
        upper.contains("480") -> "480p"
        upper.contains("360") -> "360p"
        upper.contains("240") -> "240p"
        upper.contains("AUTO") -> "Auto"
        else -> "HD"
    }
}

private fun qualityRank(badge: String): Int = when (badge.lowercase(Locale.US)) {
    "2160p" -> 2160
    "1440p" -> 1440
    "1080p" -> 1080
    "720p" -> 720
    "480p" -> 480
    "360p" -> 360
    "240p" -> 240
    "hd" -> 700
    else -> 500
}

/**
 * Sleek dark-glass Bottom Sheet for selecting a Play Source (or Download Option)
 * with filter chips (`All`, `1080p`, `720p`, `480p`, `360p`), exact file size,
 * format badge (`MP4` / `HLS`), and `CC` subtitle tag. No provider branding shown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaySourceBottomSheet(
    title: String,
    subtitle: String,
    streams: List<AnimeStream>,
    isLoading: Boolean,
    isDownloadMode: Boolean = false,
    onSelectOption: (CleanSourceOption) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val allOptions = remember(streams) { buildCleanSourceOptions(streams) }
    var selectedFilter by remember { mutableStateOf("All") }

    val filteredOptions = remember(allOptions, selectedFilter) {
        if (selectedFilter == "All") {
            allOptions
        } else {
            allOptions.filter { it.resolutionBadge.equals(selectedFilter, ignoreCase = true) }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF00D0D12),
        scrimColor = Color.Black.copy(alpha = 0.65f),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.25f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isDownloadMode) "Download Options" else "Play Source",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    if (subtitle.isNotBlank() || title.isNotBlank()) {
                        Text(
                            text = subtitle.ifBlank { title },
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = Color.White.copy(alpha = 0.78f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Quality filter chips: All, 1080p, 720p, 480p, 360p
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QUALITY_FILTER_CHIPS.forEach { chip ->
                    val isSelected = selectedFilter == chip
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (isSelected) Color.White else Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) Color.White else Color.White.copy(alpha = 0.14f)
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { selectedFilter = chip }
                    ) {
                        Text(
                            text = chip,
                            color = if (isSelected) Color.Black else Color.White.copy(alpha = 0.85f),
                            fontSize = 12.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            when {
                isLoading && allOptions.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = AnimeEmerald,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = "Finding fastest streams…",
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                filteredOptions.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (selectedFilter == "All") {
                                "No streams available right now."
                            } else {
                                "No $selectedFilter sources found. Try All."
                            },
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 13.sp
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(filteredOptions) { _, opt ->
                            CleanSourceRow(
                                option = opt,
                                isDownloadMode = isDownloadMode,
                                onClick = { onSelectOption(opt) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanSourceRow(
    option: CleanSourceOption,
    isDownloadMode: Boolean,
    onClick: () -> Unit
) {
    val sizeText = remember(option.sizeBytes) {
        if (option.sizeBytes > 0L) formatBytesHuman(option.sizeBytes) else ""
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color.White.copy(alpha = 0.06f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.11f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                // Resolution badge
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AnimeEmerald.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, AnimeEmerald.copy(alpha = 0.42f))
                ) {
                    Text(
                        text = option.resolutionBadge,
                        color = AnimeEmerald,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = sizeText.ifBlank { if (option.formatLabel == "HLS") "Adaptive Stream" else "Direct Stream" },
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        // Format pill (MP4 / HLS / OFFLINE)
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = Color.White.copy(alpha = 0.10f)
                        ) {
                            Text(
                                text = option.formatLabel,
                                color = Color.White.copy(alpha = 0.80f),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (option.hasCc) {
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = Color.White.copy(alpha = 0.12f),
                                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.25f))
                            ) {
                                Text(
                                    text = "CC",
                                    color = Color.White,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                )
                            }
                        }
                    }

                    if (option.languageLabel.isNotBlank()) {
                        Text(
                            text = option.languageLabel,
                            color = Color.White.copy(alpha = 0.56f),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isDownloadMode) Icons.Rounded.Download else Icons.Rounded.PlayArrow,
                    contentDescription = if (isDownloadMode) "Download" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}
