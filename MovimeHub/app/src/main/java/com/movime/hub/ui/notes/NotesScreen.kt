package com.movime.hub.ui.notes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.movime.hub.data.notes.NotesRepository
import com.movime.hub.model.MediaNoteItem
import com.movime.hub.ui.anime.AnimeBgDark
import com.movime.hub.ui.anime.AnimeBorderSubtle
import com.movime.hub.ui.anime.AnimeSurfaceCard
import com.movime.hub.ui.anime.AnimeTextMuted
import com.movime.hub.ui.anime.AnimeTextPrimary
import com.movime.hub.ui.anime.AnimeTextSecondary
import com.movime.hub.ui.theme.GlassChipFill
import com.movime.hub.ui.theme.GlassInputFill
import com.movime.hub.ui.theme.SpecularGlassBorderBrush
import com.movime.hub.ui.theme.ambientMonochromeBackdrop
import com.movime.hub.ui.theme.liquidGlassSurface
import com.movime.hub.ui.theme.liquidGlassTouchFeedback
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NotesScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val notesRepo = remember(context) { NotesRepository.getInstance(context) }
    val notes by notesRepo.notes.collectAsStateWithLifecycle()

    var searchQuery by remember { mutableStateOf("") }
    var editingNote by remember { mutableStateOf<MediaNoteItem?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    val filteredNotes = remember(notes, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.US)
        if (q.isEmpty()) notes else notes.filter {
            it.mediaTitle.lowercase(Locale.US).contains(q) ||
                it.noteBody.lowercase(Locale.US).contains(q) ||
                it.episodeOrTimestamp.lowercase(Locale.US).contains(q)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AnimeBgDark)
            .ambientMonochromeBackdrop()
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Notes",
                    color = AnimeTextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Watch order, timestamps & theories",
                    color = AnimeTextSecondary,
                    fontSize = 12.sp
                )
            }
            Button(
                onClick = {
                    editingNote = null
                    showEditor = true
                },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier.liquidGlassTouchFeedback()
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("New Note", fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold)
            }
        }

        // Search Notes Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(40.dp)
                .liquidGlassSurface(shape = RoundedCornerShape(50), fillColor = GlassInputFill)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = AnimeTextSecondary, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (searchQuery.isEmpty()) {
                        Text("Search notes by title or text…", color = AnimeTextSecondary, fontSize = 12.5.sp)
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(color = AnimeTextPrimary, fontSize = 13.sp),
                        cursorBrush = SolidColor(Color.White),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Clear", tint = AnimeTextSecondary, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = AnimeBorderSubtle)

        if (filteredNotes.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.EditNote, contentDescription = null, tint = AnimeTextMuted, modifier = Modifier.size(44.dp))
                    Text(
                        text = if (searchQuery.isBlank()) "No Personal Notes Yet" else "No Matching Notes",
                        color = AnimeTextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Tap New Note to save episode timestamps, filler skips, or watch orders.",
                        color = AnimeTextSecondary,
                        fontSize = 13.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 108.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filteredNotes, key = { it.id }) { note ->
                    NoteCard(
                        note = note,
                        onEdit = {
                            editingNote = note
                            showEditor = true
                        },
                        onDelete = { notesRepo.deleteNote(note.id) }
                    )
                }
            }
        }
    }

    if (showEditor) {
        NoteEditorDialog(
            initial = editingNote,
            onDismiss = { showEditor = false },
            onSave = { title, type, tag, body ->
                notesRepo.upsertNote(
                    id = editingNote?.id,
                    mediaTitle = title,
                    mediaType = type,
                    episodeOrTimestamp = tag,
                    noteBody = body
                )
                showEditor = false
            }
        )
    }
}

@Composable
private fun NoteCard(
    note: MediaNoteItem,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val dateLabel = remember(note.updatedAt) {
        SimpleDateFormat("MMM dd • HH:mm", Locale.US).format(Date(note.updatedAt))
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = AnimeSurfaceCard,
        border = BorderStroke(0.85.dp, SpecularGlassBorderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .liquidGlassTouchFeedback()
            .clickable(onClick = onEdit)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0x26FFFFFF),
                        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.25f))
                    ) {
                        Text(
                            text = note.mediaType,
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = note.mediaTitle,
                        color = AnimeTextPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete note", tint = AnimeTextSecondary, modifier = Modifier.size(18.dp))
                }
            }

            if (note.episodeOrTimestamp.isNotBlank()) {
                Text(
                    text = note.episodeOrTimestamp,
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Text(
                text = note.noteBody,
                color = AnimeTextSecondary,
                fontSize = 13.sp,
                lineHeight = 18.5.sp,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = "Updated $dateLabel",
                color = AnimeTextMuted,
                fontSize = 10.5.sp
            )
        }
    }
}

@Composable
private fun NoteEditorDialog(
    initial: MediaNoteItem?,
    onDismiss: () -> Unit,
    onSave: (title: String, type: String, tag: String, body: String) -> Unit
) {
    var title by remember(initial) { mutableStateOf(initial?.mediaTitle.orEmpty()) }
    var type by remember(initial) { mutableStateOf(initial?.mediaType ?: "Anime") }
    var tag by remember(initial) { mutableStateOf(initial?.episodeOrTimestamp.orEmpty()) }
    var body by remember(initial) { mutableStateOf(initial?.noteBody.orEmpty()) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color(0xF50E0E13),
            border = BorderStroke(1.dp, SpecularGlassBorderBrush),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 460.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (initial == null) "Create Note" else "Edit Note",
                        color = AnimeTextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = AnimeTextSecondary)
                    }
                }

                // Type selector pills
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Anime", "Movie", "Web-Series").forEach { option ->
                        val selected = type == option
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (selected) Color.White else GlassChipFill,
                            border = BorderStroke(0.85.dp, if (selected) Color.White else AnimeBorderSubtle),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { type = option }
                        ) {
                            Text(
                                text = option,
                                color = if (selected) Color.Black else AnimeTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title (Anime / Movie / Series)", color = AnimeTextSecondary, fontSize = 12.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = AnimeTextPrimary,
                        unfocusedTextColor = AnimeTextPrimary,
                        focusedBorderColor = Color.White,
                        unfocusedBorderColor = AnimeBorderSubtle
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = tag,
                    onValueChange = { tag = it },
                    label = { Text("Episode / Timestamp (Optional)", color = AnimeTextSecondary, fontSize = 12.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = AnimeTextPrimary,
                        unfocusedTextColor = AnimeTextPrimary,
                        focusedBorderColor = Color.White,
                        unfocusedBorderColor = AnimeBorderSubtle
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("Note", color = AnimeTextSecondary, fontSize = 12.sp) },
                    minLines = 4,
                    maxLines = 8,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = AnimeTextPrimary,
                        unfocusedTextColor = AnimeTextPrimary,
                        focusedBorderColor = Color.White,
                        unfocusedBorderColor = AnimeBorderSubtle
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = { onSave(title, type, tag, body) },
                    enabled = title.isNotBlank() && body.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    Text("Save Note", fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}
