package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The recording of a whole night, in one or more parts that follow each other. */
data class SessionRecording(val startTimeMillis: Long, val parts: List<SoundPart>) {
    val sizeBytes: Long = parts.sumOf { it.file.length() }
    val durationSeconds: Long get() = (parts.last().endMillis - parts.first().startMillis) / 1000

    /** Name offered when saving; the start time lets the audio be lined up with exported event timestamps. */
    val exportFileName: String
        get() {
            val date = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(startTimeMillis))
            return "SnoreDetector_Session_$date.${parts.first().file.extension}"
        }
}

/**
 * Where the recordings of whole nights live and how much space they take.
 *
 * Every recording is a folder with parts of [PART_MINUTES] minutes. Players have to read through a
 * file to find a moment in it, which would take seconds for a whole night. The name of a part is its
 * start and its length: `1790000000000-1200000.aac`. The part that is being written has no length
 * yet. Up to beta 11 a recording was a single WAV file.
 *
 * They are kept in noBackupFilesDir rather than next to the recordings of episodes: a single night is
 * above Android Auto Backup's 25 MB per-app quota and would stop the rest of the app being backed up.
 */
object SessionRecordingStore {
    /** What an hour takes, compressed. */
    const val BYTES_PER_HOUR = 15_000_000L

    /** Recording stops when free space falls below this, so episodes and the database can still be written. */
    const val MIN_FREE_BYTES = 500_000_000L

    /** Together less than 1 GB; a forgotten switch must not fill the device. */
    const val MAX_KEPT_RECORDINGS = 7

    const val PART_MINUTES = 20

    private const val DIRECTORY_NAME = "session_recordings"
    private const val PREFIX = "session_"
    private const val OLD_SUFFIX = ".wav"

    fun directory(context: Context): File = File(context.noBackupFilesDir, DIRECTORY_NAME)

    /** The folder for the parts of a new recording. */
    fun newRecording(directory: File, startTimeMillis: Long): File = File(directory, "$PREFIX$startTimeMillis")

    /** The name of a finished part tells its exact start and its length, so that nobody has to read the file to find out. */
    fun finishPart(file: File, startMillis: Long, millis: Long): File {
        val named = File(file.parentFile, "$startMillis-$millis.${file.extension}")
        return if (file.renameTo(named)) named else file
    }

    /** Recordings in [directory], newest first. Files that are not recordings are ignored. */
    fun list(directory: File): List<SessionRecording> = directory.listFiles().orEmpty().mapNotNull { file ->
        val start = file.name.removePrefix(PREFIX).removeSuffix(OLD_SUFFIX).toLongOrNull()
        when {
            start == null || !file.name.startsWith(PREFIX) -> null
            file.isDirectory -> SessionRecording(start, file.listFiles().orEmpty().mapNotNull(::part).sortedBy { it.startMillis })
            else -> SessionRecording(start, listOf(SoundPart(file, start, start + SoundFile.millis(file))))
        }
    }.filter { it.parts.isNotEmpty() }.sortedByDescending { it.startTimeMillis }

    private fun part(file: File): SoundPart? {
        val start = file.name.substringBefore('.').substringBefore('-').toLongOrNull() ?: return null
        val length = file.name.substringBefore('.').substringAfter('-', "").toLongOrNull() ?: SoundFile.millis(file)
        return SoundPart(file, start, start + length)
    }

    /** Recordings that belong to a session, which can be several if the microphone was changed. */
    fun of(directory: File, session: MonitoringSession): List<SessionRecording> =
        list(directory).filter { it.startTimeMillis in session.startTime - STARTS_EARLIER_MILLIS..session.endTime }

    fun delete(directory: File, recording: SessionRecording) {
        newRecording(directory, recording.startTimeMillis).deleteRecursively()
        File(directory, "$PREFIX${recording.startTimeMillis}$OLD_SUFFIX").delete()
    }

    /** Deletes the oldest recordings until at most [keep] remain, and folders in which nothing arrived. */
    fun prune(directory: File, keep: Int) {
        list(directory).drop(keep).forEach { delete(directory, it) }
        directory.listFiles().orEmpty().filter { it.isDirectory && it.list().isNullOrEmpty() }.forEach { it.delete() }
    }

    fun deleteAll(directory: File) = prune(directory, 0)

    fun formatSize(bytes: Long): String =
        if (bytes >= 1_000_000_000L) {
            String.format(Locale.getDefault(), "%.1f GB", bytes / 1_000_000_000.0)
        } else {
            "${bytes / 1_000_000L} MB"
        }

    private const val STARTS_EARLIER_MILLIS = 5_000L
}
