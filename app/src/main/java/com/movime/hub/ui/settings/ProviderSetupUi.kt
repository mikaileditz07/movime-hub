package com.movime.hub.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.window.Dialog
import com.movime.hub.data.providers.JsProviderManager
import com.movime.hub.ui.anime.AnimeEmerald
import kotlinx.coroutines.launch

/**
 * First-launch one-tap "Add Providers" popup modeled after GalxPlay's onboarding flow.
 * Strictly hides all source URLs, GitHub links, and manifest paths.
 */
@Composable
fun AddProvidersWelcomeDialog(
    onComplete: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember(context) { JsProviderManager.getInstance(context) }

    var isSyncing by remember { mutableStateOf(false) }
    var syncedCount by remember { mutableStateOf(0) }
    var done by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = { if (!isSyncing) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xF5111218),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(AnimeEmerald.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            color = AnimeEmerald,
                            strokeWidth = 2.6.dp,
                            modifier = Modifier.size(26.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = if (done) AnimeEmerald else Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = when {
                        done -> "Providers Ready!"
                        isSyncing -> "Setting Up Providers…"
                        else -> "Add Streaming Providers"
                    },
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = when {
                        done -> "$syncedCount streaming engines added and ready to play."
                        failed -> "Could not reach servers right now. Check your connection and try again."
                        isSyncing -> "Downloading and verifying your built-in movie & anime engines…"
                        else -> "Tap once to activate fast HD streaming providers for movies, series, and anime."
                    },
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )

                Spacer(modifier = Modifier.height(18.dp))

                if (done) {
                    Button(
                        onClick = {
                            manager.markSetupCompleted()
                            onComplete()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Start Watching", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Button(
                        onClick = {
                            if (isSyncing) return@Button
                            isSyncing = true
                            failed = false
                            scope.launch {
                                val ok = manager.syncNow(force = true)
                                val count = manager.getProviderSummaries().count { it.isReady }
                                isSyncing = false
                                if (count > 0 || ok) {
                                    syncedCount = count
                                    done = true
                                    manager.markSetupCompleted()
                                } else {
                                    failed = true
                                }
                            }
                        },
                        enabled = !isSyncing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (failed) "Retry Add Providers" else "Add Providers",
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (!isSyncing) {
                        TextButton(onClick = onDismiss) {
                            Text("Later", color = Color.White.copy(alpha = 0.6f), fontSize = 12.5.sp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Clean dark-glass Provider Health bottom sheet (GalxPlay-style status & test controls).
 * Zero source URLs, GitHub links, or manifest paths exposed anywhere.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProviderHealthBottomSheet(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember(context) { JsProviderManager.getInstance(context) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var summaries by remember { mutableStateOf(manager.getProviderSummaries()) }
    var isSyncing by remember { mutableStateOf(false) }
    val testingIds = remember { mutableStateMapOf<String, Boolean>() }
    val healthResults = remember { mutableStateMapOf<String, JsProviderManager.ProviderHealthResult>() }

    LaunchedEffect(Unit) {
        if (summaries.isEmpty()) {
            isSyncing = true
            manager.syncNow(force = false)
            summaries = manager.getProviderSummaries()
            isSyncing = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xF50E0F15),
        scrimColor = Color.Black.copy(alpha = 0.65f),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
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
                        text = "Streaming Providers",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    val readyCount = summaries.count { it.isReady }
                    Text(
                        text = "$readyCount of ${summaries.size} engines active",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 12.sp
                    )
                }
                OutlinedButton(
                    onClick = {
                        if (isSyncing) return@OutlinedButton
                        isSyncing = true
                        scope.launch {
                            manager.syncNow(force = true)
                            summaries = manager.getProviderSummaries()
                            isSyncing = false
                        }
                    },
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                    shape = RoundedCornerShape(50)
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            color = AnimeEmerald,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Sync", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White.copy(alpha = 0.78f))
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (summaries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isSyncing) "Adding providers…" else "No providers installed yet. Tap Sync.",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(summaries, key = { it.id }) { p ->
                        val res = healthResults[p.id]
                        val isTesting = testingIds[p.id] == true
                        val dotColor = when {
                            isTesting -> Color(0xFFFFC107)
                            res != null && res.ok -> AnimeEmerald
                            res != null && !res.ok -> Color(0xFFFF5252)
                            p.isReady -> AnimeEmerald
                            else -> Color.White.copy(alpha = 0.35f)
                        }
                        val statusLabel = when {
                            isTesting -> "Testing…"
                            res != null -> "${res.message} · ${res.elapsedMs}ms"
                            p.isReady -> "Ready"
                            else -> "Offline"
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White.copy(alpha = 0.05f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(dotColor)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = p.name,
                                                color = Color.White,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(4.dp),
                                                color = Color.White.copy(alpha = 0.10f)
                                            ) {
                                                Text(
                                                    text = if (p.type == "anime") "ANIME" else "MOVIE",
                                                    color = Color.White.copy(alpha = 0.78f),
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                                )
                                            }
                                            Text(
                                                text = "v${p.version}",
                                                color = Color.White.copy(alpha = 0.45f),
                                                fontSize = 10.5.sp
                                            )
                                        }
                                        Text(
                                            text = statusLabel,
                                            color = Color.White.copy(alpha = 0.6f),
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                OutlinedButton(
                                    onClick = {
                                        if (isTesting || !p.isReady) return@OutlinedButton
                                        testingIds[p.id] = true
                                        scope.launch {
                                            val r = manager.testProviderHealth(p.id)
                                            healthResults[p.id] = r
                                            testingIds[p.id] = false
                                        }
                                    },
                                    enabled = !isTesting && p.isReady,
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text(
                                        text = if (isTesting) "…" else "Test",
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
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
