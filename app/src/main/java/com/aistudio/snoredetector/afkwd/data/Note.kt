package com.aistudio.snoredetector.afkwd.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** What the user wrote about a time of a night, see "Notes" in CONCEPT.md. */
@Entity(tableName = "notes")
data class Note(@PrimaryKey(autoGenerate = true) val id: Long = 0, val startMillis: Long, val endMillis: Long, val text: String) {
    /** Commas and new lines separate them. */
    val labels: List<String> get() = text.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    companion object {
        const val MAX_LENGTH = 200

        /** As it is stored, or null if nothing is left of it. */
        fun clean(text: String): String? = text.trim().take(MAX_LENGTH).takeIf { it.isNotEmpty() }
    }
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes ORDER BY startMillis")
    fun getAll(): Flow<List<Note>>

    @Query("SELECT * FROM notes ORDER BY startMillis")
    suspend fun getAllOnce(): List<Note>

    @Insert
    suspend fun insert(notes: List<Note>)

    @Query("DELETE FROM notes WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("DELETE FROM notes")
    suspend fun deleteAll()
}

/** The entry of these that has most of the time of [note]. Nobody listened in the others, so there is nothing to note. */
fun List<NightEntry>.entryOf(note: Note): NightEntry? = filter { it.canBeSelected }
    .maxByOrNull { minOf(it.endMillis, note.endMillis) - maxOf(it.startMillis, note.startMillis) }
    ?.takeIf { it.startMillis < note.endMillis && it.endMillis > note.startMillis }

/** What people wrote most often, however they wrote it, the most frequent one first and the newest one of those that are equal. */
fun List<Note>.commonLabels(): List<String> = sortedByDescending { it.startMillis }.flatMap { it.labels }.groupBy { it.lowercase() }.values.sortedByDescending { it.size }.map { it.first() }

/**
 * Which entries the list in History shows.
 *
 * @property text what is searched for in notes, or nothing
 * @property heard the kinds of [Heard] whose names have the same text
 */
data class EntryFilter(val kind: HistoryFilter = HistoryFilter.ALL, val text: String = "", val heard: Set<Heard> = emptySet()) {
    val isSearching: Boolean get() = text.isNotBlank()

    /** Whether nothing is left out. */
    val isAll: Boolean get() = kind == HistoryFilter.ALL && !isSearching

    fun shows(night: HistoryNight, entry: NightEntry): Boolean = kind.shows(entry) && (
        !isSearching || night.noteOf(entry)?.contains(text.trim(), ignoreCase = true) == true || entry is NightEntry.Quiet && entry.heard.any(heard::contains)
        )
}
