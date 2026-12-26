package com.movime.hub.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.movime.hub.BuildConfig
import com.movime.hub.data.anime.AnimeDownloadController
import com.movime.hub.data.anime.AnimeLibraryRepository
import com.movime.hub.data.settings.AppSettingsRepository
import com.movime.hub.model.ScraperDomainInfo
import com.movime.hub.model.ScreenFitOption
import com.movime.hub.model.formatBytesHuman
import com.movime.hub.ui.anime.AnimeBgDark
import com.movime.hub.ui.anime.AnimeBorderSubtle
import com.movime.hub.ui.anime.AnimeHubViewModel
import com.movime.hub.ui.anime.AnimeSurfaceCard
import com.movime.hub.ui.anime.AnimeTextPrimary
import com.movime.hub.ui.anime.AnimeTextSecondary
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.ambientMonochromeBackdrop
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: AnimeHubViewModel,
    scraperDomains: List<ScraperDomainInfo>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settingsRepo = remember(context) { AppSettingsRepository.getInstance(context) }
    val libraryRepo = remember(context) { AnimeLibraryRepository.getInstance(context) }
    val downloadController = remember(context) { AnimeDownloadController.getInstance(context) }

    val settings by settingsRepo.settings.collectAsStateWithLifecycle()
    var storageUsageBytes by remember { mutableLongStateOf(downloadController.getOfflineStorageUsageBytes()) }
    var isSyncingDomains by remember { mutableStateOf(false) }
    var isCheckingUpdate by remember { mutableStateOf(false) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val json = libraryRepo.exportFullBackupJson()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                Toast.makeText(context, "Backup exported successfully", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(context, "Failed to export backup", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { inp ->
                    inp.bufferedReader().readText()
                }.orEmpty()
            }.onSuccess { text ->
                val ok = libraryRepo.importFullBackupJson(text)
                Toast.makeText(
                    context,
                    if (ok) "Backup imported successfully" else "Invalid backup JSON",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure {
                Toast.makeText(context, "Failed to read backup file", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AnimeBgDark)
            .ambientMonochromeBackdrop()
            .statusBarsPadding()
    ) {
        Text(
            text = "Settings",
            color = AnimeTextPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        )
        HorizontalDivider(color = AnimeBorderSubtle)

        LazyColumn(
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            // Playback & Language
            item {
                SettingsGlassSection(title = "Playback & Audio") {
                    Text("Default Video Quality", color = AnimeTextSecondary, fontSize = 12.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("360p", "480p", "720p", "1080p").forEach { q ->
                            SettingsOptionChip(
                                label = q,
                                selected = settings.defaultQuality.equals(q, ignoreCase = true),
                                onClick = { settingsRepo.updateSettings { it.copy(defaultQuality = q) } }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text("Preferred Dub Language", color = AnimeTextSecondary, fontSize = 12.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Hindi", "English", "Japanese", "Bengali", "Multi").forEach { lang ->
                            SettingsOptionChip(
                                label = lang,
                                selected = settings.preferredDubLanguage.equals(lang, ignoreCase = true),
                                onClick = { settingsRepo.updateSettings { it.copy(preferredDubLanguage = lang) } }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text("Default Screen Fit Mode", color = AnimeTextSecondary, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScreenFitOption.entries.forEach { fit ->
                            SettingsOptionChip(
                                label = fit.label,
                                selected = settings.defaultScreenFit == fit,
                                onClick = { settingsRepo.updateSettings { it.copy(defaultScreenFit = fit) } }
                            )
                        }
                    }

                    SettingsToggleRow(
                        title = "Auto-Play Next Episode",
                        subtitle = "Automatically advance when an episode finishes",
                        checked = settings.autoPlayNextEpisode,
                        onCheckedChange = { checked ->
                            settingsRepo.updateSettings { it.copy(autoPlayNextEpisode = checked) }
                        }
                    )
                }
            }

            // Downloads & Network
            item {
                SettingsGlassSection(title = "Downloads & Network") {
                    SettingsToggleRow(
                        title = "Wi-Fi Only Downloads",
                        subtitle = "Pause queued downloads on cellular data",
                        checked = settings.wifiOnlyDownloads,
                        onCheckedChange = { checked ->
                            settingsRepo.updateSettings { it.copy(wifiOnlyDownloads = checked) }
                            downloadController.setWifiOnlyDownloads(checked)
                        }
                    )

                    val activeDoh = com.movime.hub.data.network.DohMode.fromId(
                        if (settings.useDohIpv4) settings.dohMode else "system"
                    )
                    var showDohPicker by remember { mutableStateOf(false) }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { showDohPicker = true }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Private DNS (DoH)",
                                color = AnimeTextPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "${activeDoh.label} · ${activeDoh.subtitle}",
                                color = AnimeTextSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = GlassChipFill
                        ) {
                            Text(
                                text = activeDoh.badge,
                                color = Color(0xFF4ADE80),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (showDohPicker) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { showDohPicker = false },
                            containerColor = Color(0xFF141821),
                            title = {
                                Text(
                                    "Private DNS (DoH)",
                                    color = AnimeTextPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        "Encrypt DNS queries & bypass ISP blocks on mobile data",
                                        color = AnimeTextSecondary,
                                        fontSize = 12.sp
                                    )
                                    com.movime.hub.data.network.DohMode.entries.forEach { mode ->
                                        val selected = mode == activeDoh
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable {
                                                    settingsRepo.updateSettings {
                                                        it.copy(
                                                            useDohIpv4 = mode != com.movime.hub.data.network.DohMode.SYSTEM,
                                                            dohMode = mode.id
                                                        )
                                                    }
                                                    showDohPicker = false
                                                },
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (selected) Color(0xFF103326) else Color(0xFF1E2430)
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Text(
                                                            mode.label,
                                                            color = AnimeTextPrimary,
                                                            fontSize = 13.5.sp,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text(
                                                            mode.badge,
                                                            color = if (selected) Color(0xFF4ADE80) else AnimeTextSecondary,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                    Text(
                                                        mode.subtitle,
                                                        color = AnimeTextSecondary,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                                if (selected) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = Color(0xFF4ADE80),
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                androidx.compose.material3.TextButton(onClick = { showDohPicker = false }) {
                                    Text("Close", color = AnimeTextPrimary)
                                }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Offline Storage & Cache", color = AnimeTextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(formatBytesHuman(storageUsageBytes), color = AnimeTextSecondary, fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                val freed = downloadController.clearTempCache()
                                storageUsageBytes = downloadController.getOfflineStorageUsageBytes()
                                Toast.makeText(context, "Cleared ${formatBytesHuman(freed)} cache", Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = GlassChipFill, contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Clear Cache", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Dynamic Scraper Domains
            item {
                SettingsGlassSection(title = "Active Scraper Domains (config.json)") {
                    if (scraperDomains.isEmpty()) {
                        Text("Using built-in fallback domains", color = AnimeTextSecondary, fontSize = 12.sp)
                    } else {
                        scraperDomains.forEach { domain ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (domain.isLive) Color(0xFF4ADE80) else Color(0xFFFBBF24))
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(domain.name, color = AnimeTextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = domain.url,
                                        color = AnimeTextSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    Button(
                        onClick = {
                            isSyncingDomains = true
                            viewModel.refreshHomeFeed()
                            scope.launch {
                                viewModel.checkForUpdatesManual()
                                isSyncingDomains = false
                                Toast.makeText(context, "Synced domains & live catalog", Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = !isSyncingDomains,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isSyncingDomains) {
                            CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        } else {
                            Icon(Icons.Default.CloudSync, contentDescription = null, modifier = Modifier.size(17.dp))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Manual Sync Domains & Gist", fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            // Backup & Updates
            item {
                SettingsGlassSection(title = "Backup & App Updates") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { exportBackupLauncher.launch("movime_hub_backup.json") },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GlassChipFill, contentColor = Color.White),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Export JSON", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = { importBackupLauncher.launch(arrayOf("application/json", "*/*")) },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GlassChipFill, contentColor = Color.White),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Import JSON", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    HorizontalDivider(color = AnimeBorderSubtle)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Movime Hub ${BuildConfig.VERSION_NAME}", color = AnimeTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("Build ${BuildConfig.VERSION_CODE}", color = AnimeTextSecondary, fontSize = 11.5.sp)
                        }
                        Button(
                            onClick = {
                                isCheckingUpdate = true
                                scope.launch {
                                    val upd = viewModel.checkForUpdatesManual()
                                    isCheckingUpdate = false
                                    if (upd == null || upd.latestVersionCode <= BuildConfig.VERSION_CODE) {
                                        Toast.makeText(context, "You are on the latest version!", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            enabled = !isCheckingUpdate,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                        ) {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isCheckingUpdate) "Checking…" else "Check for Updates",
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

@Composable
private fun SettingsGlassSection(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = AnimeSurfaceCard,
        border = BorderStroke(0.85.dp, SpecularGlassBorderBrush),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                color = AnimeTextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold
            )
            content()
        }
    }
}

@Composable
private fun SettingsOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) Color.White else GlassChipFill,
        border = BorderStroke(0.85.dp, if (selected) Color.White else AnimeBorderSubtle),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .liquidGlassTouchFeedback()
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = if (selected) Color.Black else AnimeTextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = AnimeTextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = AnimeTextSecondary, fontSize = 11.5.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = Color.White,
                uncheckedThumbColor = AnimeTextSecondary,
                uncheckedTrackColor = GlassChipFill
            )
        )
    }
}
