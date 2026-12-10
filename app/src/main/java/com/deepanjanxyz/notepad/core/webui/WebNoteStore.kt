package com.deepanjanxyz.notepad.core.webui

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A note as the browser sees it. The rest of a note stays in Elite Memo Pro. */
data class WebNote(
    val id: String,
    val title: String,
    val content: String,
    val label: String,
    val updatedAt: Long,
    val colorIndex: Int = 0,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val tags: String = ""
)

/**
 * Holds the snapshot Elite Memo Pro published for the browser and forwards title edits back.
 *
 * Keeping the snapshot here is what makes the web view possible without giving Elite Memo Pro
 * any permission: the phone app publishes, the companion serves.
 */
class WebNoteStore {
    private val lock = Any()
    private var notes: List<WebNote> = emptyList()

    @Volatile
    var editEnabled: Boolean = false

    /** Set while a session is connected; returns true when the phone app accepted the edit. */
    @Volatile
    var onTitleEdit: ((noteId: String, title: String) -> Boolean)? = null

    val size: Int
        get() = synchronized(lock) { notes.size }

    fun replaceAll(notesJson: String) {
        val parsed = parse(notesJson)
        synchronized(lock) { notes = parsed }
    }

    fun snapshot(): List<WebNote> = synchronized(lock) { notes }

    fun get(id: String): WebNote? = synchronized(lock) { notes.firstOrNull { it.id == id } }

    fun updateTitle(noteId: String, title: String): Boolean {
        val editor = onTitleEdit
        if (editor == null || !editEnabled) return false
        if (!editor(noteId, title)) return false
        synchronized(lock) {
            notes = notes.map { if (it.id == noteId) it.copy(title = title) else it }
        }
        return true
    }

    private fun parse(notesJson: String): List<WebNote> {
        if (notesJson.isBlank()) return emptyList()
        val array = try {
            JSONArray(notesJson)
        } catch (exception: JSONException) {
            return emptyList()
        }
        val parsed = mutableListOf<WebNote>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.optString("id")
            if (id.isBlank()) continue
            parsed += WebNote(
                id = id,
                title = item.optString("title"),
                content = item.optString("content"),
                label = item.optString("label"),
                updatedAt = item.optLong("updatedAt", 0L),
                colorIndex = item.optInt("colorIndex", 0),
                pinned = item.optBoolean("pinned", false),
                archived = item.optBoolean("archived", false),
                tags = item.optString("tags")
            )
        }
        return parsed
    }

    companion object {
        fun notesJson(notes: List<WebNote>): String {
            val array = JSONArray()
            notes.forEach { note ->
                array.put(
                    JSONObject()
                        .put("id", note.id)
                        .put("title", note.title)
                        .put("content", note.content)
                        .put("label", note.label)
                        .put("updatedAt", note.updatedAt)
                        .put("colorIndex", note.colorIndex)
                        .put("pinned", note.pinned)
                        .put("archived", note.archived)
                        .put("tags", note.tags)
                )
            }
            return array.toString()
        }
    }
}
