package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/** The recording of a whole night, in one or more parts that follow each other. */
data class SessionRecording(val startTimeMillis: Long, val parts: List<SoundPart>) {
    val sizeBytes: Long get() = parts.sumOf { it.file.length() }
    val endTimeMillis: Long get() = parts.last().endMillis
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
    fun of(directory: File, session: MonitoringSession): List<SessionRecording> = list(directory).filter { isOf(session, it) }

    /** Not by their starts, because Android can correct the clock in between. */
    fun isOf(session: MonitoringSession, recording: SessionRecording): Boolean =
        recording.startTimeMillis < session.endTime && recording.endTimeMillis > session.startTime

    fun delete(directory: File, recording: SessionRecording) {
        newRecording(directory, recording.startTimeMillis).deleteRecursively()
        File(directory, "$PREFIX${recording.startTimeMillis}$OLD_SUFFIX").delete()
    }

    /** @param before leaves out what was recorded later, such as the night that is going on */
    fun deleteAll(directory: File, before: Long = Long.MAX_VALUE) =
        list(directory).filter { it.endTimeMillis < before }.forEach { delete(directory, it) }

    /** Folders in which nothing arrived, because the app was ended at once, and what an interrupted restore left. Leaves out new ones. */
    fun deleteLeftovers(directory: File, before: Long) = directory.listFiles().orEmpty()
        .filter { it.isDirectory && it.lastModified() < before && (it.list().isNullOrEmpty() || !it.name.startsWith(PREFIX)) }.forEach { it.deleteRecursively() }

    /** As exact as it matters: "0.4 MB", "16 MB", "1.4 GB". Only nothing at all is "0 MB". */
    fun formatSize(bytes: Long): String {
        val megabytes = bytes / 1_000_000.0
        fun decimal(value: Double) = String.format(Locale.getDefault(), "%.1f", value)
        return when {
            bytes <= 0 -> "0 MB"
            megabytes < 9.95 -> "${decimal(maxOf(0.1, megabytes))} MB"
            megabytes < 999.5 -> "${megabytes.roundToInt()} MB"
            else -> "${decimal(megabytes / 1000)} GB"
        }
    }
}
