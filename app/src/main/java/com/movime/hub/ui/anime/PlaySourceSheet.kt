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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
    val effectiveUrl: String,
    val resolutionBadge: String,
    val resolutionRank: Int,
    val sizeBytes: Long,
    val formatLabel: String,
    val hasCc: Boolean,
    val languageLabel: String,
    val allLanguages: List<String>,
    val isDirectPlayable: Boolean,
    val isHindiAudio: Boolean,
    val bestTier: Int
)

private val QUALITY_FILTER_CHIPS = listOf("All", "1080p", "720p", "480p", "360p")

private fun isValidPlayableUrl(url: String, offlineId: String): Boolean {
    if (offlineId.isNotBlank()) return true
    val clean = url.trim()
    return clean.startsWith("http://", ignoreCase = true) ||
        clean.startsWith("https://", ignoreCase = true) ||
        clean.startsWith("offline://", ignoreCase = true)
}

fun buildCleanSourceOptions(streams: List<AnimeStream>): List<CleanSourceOption> {
    val minValidVideoSizeBytes = 5L * 1024L * 1024L
    val raw = mutableListOf<CleanSourceOption>()
    streams.forEachIndexed { idx, st ->
        val hasSubs = st.subtitles.isNotEmpty()
        val streamLangs = st.langs
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Original Audio", true) && !it.equals("Unknown", true) }
            .distinctBy { it.lowercase(Locale.US) }

        if (st.qualityVariants.isNotEmpty()) {
            st.qualityVariants.forEach { v ->
                val effUrl = v.url.trim().ifBlank { st.url.trim() }
                if (!isValidPlayableUrl(effUrl, st.offlineDownloadId)) return@forEach
                val normRes = normalizeQualityChip(v.label)
                val rank = qualityRank(normRes)
                val rawSize = if (v.sizeBytes > 0L) v.sizeBytes else st.sizeBytes
                val safeSize = if (rawSize >= minValidVideoSizeBytes) rawSize else 0L
                val vLang = v.language.trim().takeIf { it.isNotBlank() && !it.equals("Original Audio", true) }
                val langs = buildList {
                    if (vLang != null) add(vLang)
                    streamLangs.forEach { l -> if (none { it.equals(l, true) }) add(l) }
                }
                val isHindi = langs.any { it.contains("hindi", ignoreCase = true) } ||
                    st.label.contains("hindi", ignoreCase = true)
                val isDirect = st.offlineDownloadId.isNotBlank() || v.isHls || effUrl.contains(".m3u8", true) || effUrl.contains(".mp4", true) || st.kind != AnimeStreamKind.EMBED
                val tier = when {
                    isHindi && rank >= 720 -> 3
                    rank >= 720 -> 2
                    else -> 1
                }
                raw.add(
                    CleanSourceOption(
                        streamIndex = idx,
                        stream = st,
                        variant = v,
                        effectiveUrl = effUrl,
                        resolutionBadge = normRes,
                        resolutionRank = rank,
                        sizeBytes = safeSize,
                        formatLabel = when {
                            st.offlineDownloadId.isNotBlank() -> "OFFLINE"
                            v.isHls -> "HLS"
                            else -> v.format.ifBlank { "MP4" }.uppercase(Locale.US)
                        },
                        hasCc = v.hasSubtitles || hasSubs,
                        languageLabel = langs.joinToString(" · "),
                        allLanguages = langs,
                        isDirectPlayable = isDirect,
                        isHindiAudio = isHindi,
                        bestTier = tier
                    )
                )
            }
        } else {
            val effUrl = st.url.trim().ifBlank { st.embedPageUrl.trim() }
            if (!isValidPlayableUrl(effUrl, st.offlineDownloadId)) return@forEachIndexed
            val isDirect = st.offlineDownloadId.isNotBlank() || st.kind != AnimeStreamKind.EMBED
            val normRes = normalizeQualityChip(st.qualityLabel.ifBlank { if (isDirect) "HD" else "WEB" })
            val rank = qualityRank(normRes)
            val safeSize = if (isDirect && st.sizeBytes >= minValidVideoSizeBytes) st.sizeBytes else 0L
            val isHindi = streamLangs.any { it.contains("hindi", ignoreCase = true) } ||
                st.label.contains("hindi", ignoreCase = true)
            val tier = when {
                isHindi && rank >= 720 -> 3
                rank >= 720 -> 2
                else -> 1
            }
            raw.add(
                CleanSourceOption(
                    streamIndex = idx,
                    stream = st,
                    variant = null,
                    effectiveUrl = effUrl,
                    resolutionBadge = if (isDirect) normRes else "WEB",
                    resolutionRank = if (isDirect) rank else 100,
                    sizeBytes = safeSize,
                    formatLabel = when {
                        st.offlineDownloadId.isNotBlank() -> "OFFLINE"
                        st.kind == AnimeStreamKind.HLS -> "HLS"
                        st.kind == AnimeStreamKind.VIDEO -> "MP4"
                        else -> "WEB"
                    },
                    hasCc = hasSubs,
                    languageLabel = streamLangs.joinToString(" · "),
                    allLanguages = streamLangs,
                    isDirectPlayable = isDirect,
                    isHindiAudio = isHindi,
                    bestTier = tier
                )
            )
        }
    }

    // Rank strictly:
    //   0. Offline / valid direct playable stream above web fallback
    //   1. Hindi Dubbed + 1080p / 720p (bestTier == 3)
    //   2. 1080p / 720p any audio (bestTier == 2)
    //   3. Any other valid playable stream URL (bestTier == 1)
    return raw
        .sortedWith(
            compareByDescending<CleanSourceOption> { it.formatLabel == "OFFLINE" }
                .thenByDescending { it.isDirectPlayable }
                .thenByDescending { it.bestTier }
                .thenByDescending { it.resolutionRank }
                .thenByDescending { it.isHindiAudio }
                .thenByDescending { it.sizeBytes > 0L }
                .thenByDescending { it.formatLabel == "MP4" || it.formatLabel == "HLS" }
                .thenByDescending { it.hasCc }
        )
        .distinctBy { opt ->
            val sizeKey = if (opt.sizeBytes > 0L) opt.sizeBytes / (1024L * 1024L) else -1L
            "${opt.resolutionBadge}|$sizeKey|${opt.formatLabel}|${opt.languageLabel.lowercase(Locale.US)}|${opt.effectiveUrl.substringBefore('?')}"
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
        upper.contains("WEB") -> "WEB"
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
    "auto" -> 600
    "web" -> 100
    else -> 500
}

/**
 * Sleek dark-glass Bottom Sheet for selecting a Play Source (or Download Option)
 * with quality + language filter chips (`All`, `1080p`, `720p`, `480p`, `360p`, `Hindi`, `English`, ...),
 * smart `Best · Recommended` badge, exact file size, format badge (`MP4` / `HLS`),
 * and `CC` subtitle tag. No provider branding shown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaySourceBottomSheet(
    title: String,
    subtitle: String,
    streams: List<AnimeStream>,
    isLoading: Boolean,
    isDownloadMode: Boolean = false,
    onRetry: (() -> Unit)? = null,
    onSelectOption: (CleanSourceOption) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val allOptions = remember(streams) { buildCleanSourceOptions(streams) }
    val bestOptionKey = remember(allOptions) {
        allOptions.firstOrNull { it.effectiveUrl.isNotBlank() || it.formatLabel == "OFFLINE" }?.effectiveUrl
    }
    val filterChips = remember(allOptions) {
        val detectedLangs = allOptions
            .flatMap { it.allLanguages }
            .map { it.trim() }
            .filter { it.length in 2..16 }
            .distinctBy { it.lowercase(Locale.US) }
            .sortedBy { lang ->
                when {
                    lang.equals("Hindi", true) -> 0
                    lang.equals("English", true) -> 1
                    lang.equals("Bengali", true) -> 2
                    lang.equals("Japanese", true) -> 3
                    else -> 10
                }
            }
            .take(5)
        buildList {
            addAll(QUALITY_FILTER_CHIPS)
            detectedLangs.forEach { lang ->
                if (none { it.equals(lang, ignoreCase = true) }) add(lang)
            }
        }
    }
    var selectedFilter by remember { mutableStateOf("All") }

    val filteredOptions = remember(allOptions, selectedFilter) {
        when {
            selectedFilter == "All" -> allOptions
            selectedFilter.endsWith("p", ignoreCase = true) && selectedFilter.dropLast(1).all { it.isDigit() } -> {
                allOptions.filter { it.resolutionBadge.equals(selectedFilter, ignoreCase = true) }
            }
            else -> {
                allOptions.filter { opt ->
                    opt.allLanguages.any { it.contains(selectedFilter, ignoreCase = true) } ||
                        opt.languageLabel.contains(selectedFilter, ignoreCase = true)
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF20D0D12),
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
                            text = if (title.isNotBlank() && subtitle.isNotBlank() && !subtitle.equals(title, ignoreCase = true)) {
                                "$title · $subtitle"
                            } else {
                                title.ifBlank { subtitle }
                            },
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

            // Quality + language filter chips: All, 1080p, 720p, 480p, 360p, Hindi, English, ...
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                filterChips.forEach { chip ->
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

            if (isLoading && allOptions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 2.dp)
                ) {
                    CircularProgressIndicator(
                        color = AnimeEmerald,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Checking more servers…",
                        color = Color.White.copy(alpha = 0.62f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            when {
                isLoading && allOptions.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp),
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
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(148.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
                    ) {
                        Text(
                            text = if (selectedFilter == "All") {
                                "No streams available right now"
                            } else {
                                "No $selectedFilter sources found"
                            },
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (selectedFilter != "All") {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { selectedFilter = "All" }
                            ) {
                                Text(
                                    text = "Show All",
                                    color = Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                                )
                            }
                        } else if (onRetry != null) {
                            Button(
                                onClick = onRetry,
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color.White,
                                    contentColor = Color.Black
                                )
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Retry",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Retry",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(filteredOptions) { idx, opt ->
                            val isRecommended = !isDownloadMode &&
                                bestOptionKey != null &&
                                opt.effectiveUrl == bestOptionKey &&
                                opt.effectiveUrl.isNotBlank()
                            CleanSourceRow(
                                option = opt,
                                serverNumber = idx + 1,
                                isRecommended = isRecommended,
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
    serverNumber: Int,
    isRecommended: Boolean,
    isDownloadMode: Boolean,
    onClick: () -> Unit
) {
    val sizeText = remember(option.sizeBytes) {
        if (option.sizeBytes > 0L) formatBytesHuman(option.sizeBytes) else ""
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isRecommended) AnimeEmerald.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.06f),
        border = BorderStroke(
            1.dp,
            if (isRecommended) AnimeEmerald.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.11f)
        ),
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
                    color = if (option.isDirectPlayable) AnimeEmerald.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.10f),
                    border = BorderStroke(
                        1.dp,
                        if (option.isDirectPlayable) AnimeEmerald.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.22f)
                    )
                ) {
                    Text(
                        text = option.resolutionBadge,
                        color = if (option.isDirectPlayable) AnimeEmerald else Color.White.copy(alpha = 0.85f),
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
                            text = sizeText.ifBlank { "Server $serverNumber" },
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        // Format pill (MP4 / HLS / WEB / OFFLINE)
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
                        if (isRecommended) {
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = Color(0xFF22C55E).copy(alpha = 0.22f),
                                border = BorderStroke(0.5.dp, Color(0xFF22C55E).copy(alpha = 0.65f))
                            ) {
                                Text(
                                    text = "BEST",
                                    color = Color(0xFF22C55E),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                )
                            }
                        }
                    }

                    val subLine = buildList {
                        if (isRecommended) add("Recommended")
                        if (option.languageLabel.isNotBlank()) add(option.languageLabel)
                        else if (option.isDirectPlayable) add("Direct Stream")
                        else add("Backup Player")
                    }.joinToString(" · ")
                    Text(
                        text = subLine,
                        color = if (isRecommended) Color(0xFF86EFAC) else Color.White.copy(alpha = 0.56f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(if (isRecommended) Color(0xFF22C55E).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isDownloadMode) Icons.Rounded.Download else Icons.Rounded.PlayArrow,
                    contentDescription = if (isDownloadMode) "Download" else "Play",
                    tint = if (isRecommended) Color(0xFF22C55E) else Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}
