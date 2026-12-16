package com.movime.hub.data.notes

import android.content.Context
import android.content.SharedPreferences
import com.movime.hub.model.MediaNoteItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class NotesRepository private constructor(context: Context) {

    companion object {
        private const val PREFS_NAME = "movime_hub_notes_v1"
        private const val KEY_NOTES_JSON = "notes_json"

        @Volatile
        private var instance: NotesRepository? = null

        fun getInstance(context: Context): NotesRepository {
            return instance ?: synchronized(this) {
                instance ?: NotesRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _notes = MutableStateFlow(loadNotes())
    val notes: StateFlow<List<MediaNoteItem>> = _notes.asStateFlow()

    fun upsertNote(
        id: String? = null,
        mediaTitle: String,
        mediaType: String,
        episodeOrTimestamp: String,
        noteBody: String
    ) {
        val cleanTitle = mediaTitle.trim()
        val cleanBody = noteBody.trim()
        if (cleanTitle.isBlank() || cleanBody.isBlank()) return
        val now = System.currentTimeMillis()
        val existing = id?.let { targetId -> _notes.value.firstOrNull { it.id == targetId } }
        val item = MediaNoteItem(
            id = existing?.id ?: UUID.randomUUID().toString(),
            mediaTitle = cleanTitle,
            mediaType = mediaType.ifBlank { "Anime" },
            episodeOrTimestamp = episodeOrTimestamp.trim(),
            noteBody = cleanBody,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        val updated = listOf(item) + _notes.value.filterNot { it.id == item.id }
        _notes.value = updated
        saveNotes(updated)
    }

    fun deleteNote(id: String) {
        val updated = _notes.value.filterNot { it.id == id }
        _notes.value = updated
        saveNotes(updated)
    }

    fun exportToJsonArray(): JSONArray {
        val arr = JSONArray()
        _notes.value.forEach { n ->
            arr.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("mediaTitle", n.mediaTitle)
                    put("mediaType", n.mediaType)
                    put("episodeOrTimestamp", n.episodeOrTimestamp)
                    put("noteBody", n.noteBody)
                    put("createdAt", n.createdAt)
                    put("updatedAt", n.updatedAt)
                }
            )
        }
        return arr
    }

    fun importFromJsonArray(arr: JSONArray?) {
        if (arr == null) return
        val parsed = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("mediaTitle").trim()
                val body = o.optString("noteBody").trim()
                if (title.isBlank() || body.isBlank()) continue
                add(
                    MediaNoteItem(
                        id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                        mediaTitle = title,
                        mediaType = o.optString("mediaType", "Anime"),
                        episodeOrTimestamp = o.optString("episodeOrTimestamp"),
                        noteBody = body,
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
        }
        val merged = (parsed + _notes.value)
            .distinctBy { it.id }
            .sortedByDescending { it.updatedAt }
        _notes.value = merged
        saveNotes(merged)
    }

    private fun saveNotes(list: List<MediaNoteItem>) {
        val arr = JSONArray()
        list.forEach { n ->
            arr.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("mediaTitle", n.mediaTitle)
                    put("mediaType", n.mediaType)
                    put("episodeOrTimestamp", n.episodeOrTimestamp)
                    put("noteBody", n.noteBody)
                    put("createdAt", n.createdAt)
                    put("updatedAt", n.updatedAt)
                }
            )
        }
        prefs.edit().putString(KEY_NOTES_JSON, arr.toString()).apply()
    }

    private fun loadNotes(): List<MediaNoteItem> {
        val raw = prefs.getString(KEY_NOTES_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("mediaTitle").trim()
                    val body = o.optString("noteBody").trim()
                    if (title.isBlank() || body.isBlank()) continue
                    add(
                        MediaNoteItem(
                            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                            mediaTitle = title,
                            mediaType = o.optString("mediaType", "Anime"),
                            episodeOrTimestamp = o.optString("episodeOrTimestamp"),
                            noteBody = body,
                            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                            updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                        )
                    )
                }
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }
}
