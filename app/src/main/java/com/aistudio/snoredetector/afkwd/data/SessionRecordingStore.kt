package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import kotlin.math.roundToInt

/** What was recorded of a night, oldest part first: all of it, or only its episodes. */
data class SessionRecording(val startTimeMillis: Long, val parts: List<SoundPart>, val isWhole: Boolean = true) {
    val sizeBytes: Long get() = parts.sumOf { it.file.length() }
    val endTimeMillis: Long get() = parts.last().endMillis
}

/**
 * Where recordings live and how much space they take. They belong to a time, not to an episode, see
 * "What can be heard" in CONCEPT.md.
 *
 * Every recording is a folder. That of a whole night has parts of [PART_MINUTES] minutes, because players
 * have to read through a file to find a moment in it, which would take seconds for a whole night. That
 * of the episodes has a part for each of them. The name of a part is its start and its length:
 * `1790000000000-1200000.aac`. A part that is being written has no length yet. Up to beta 11 the
 * recording of a whole night was a single WAV file.
 *
 * They are kept in noBackupFilesDir: a single night is above Android Auto Backup's 25 MB per-app quota
 * and would stop the rest of the app being backed up.
 */
object SessionRecordingStore {
    /** What an hour takes, compressed. */
    const val BYTES_PER_HOUR = 15_000_000L

    /** Recording stops when free space falls below this, so episodes and the database can still be written. */
    const val MIN_FREE_BYTES = 500_000_000L

    const val PART_MINUTES = 20

    /** Less than this is only the edge of a recording. */
    private const val SHORTEST_REST_MILLIS = 2_000L

    /**
     * A block of AAC also has something of the block before it, and an encoder is late by about two of them. So this much
     * more is cut out, and nothing is left of what was deleted.
     */
    private const val EDGE_MILLIS = 200L

    private const val DIRECTORY_NAME = "session_recordings"
    private const val WHOLE = "session_"
    private const val EPISODES = "episodes_"
    private const val OLD_SUFFIX = ".wav"

    fun directory(context: Context): File = File(context.noBackupFilesDir, DIRECTORY_NAME)

    /** The folder for the parts of a new recording. */
    fun newRecording(directory: File, startTimeMillis: Long, isWhole: Boolean = true): File =
        File(directory, (if (isWhole) WHOLE else EPISODES) + startTimeMillis)

    /** The name of a finished part tells its exact start and its length, so that nobody has to read the file to find out. */
    fun finishPart(file: File, startMillis: Long, millis: Long): File {
        val named = File(file.parentFile, partName(startMillis, millis, file.extension))
        return if (file.renameTo(named)) named else file
    }

    /** Recordings in [directory], newest first. Files that are not recordings are ignored. */
    fun list(directory: File): List<SessionRecording> = directory.listFiles().orEmpty().mapNotNull(::recording).sortedByDescending { it.startTimeMillis }

    private fun recording(file: File): SessionRecording? {
        val isWhole = file.name.startsWith(WHOLE)
        if (!isWhole && !file.name.startsWith(EPISODES)) return null
        val start = file.name.substringAfter('_').removeSuffix(OLD_SUFFIX).toLongOrNull() ?: return null
        val parts = if (file.isDirectory) file.listFiles().orEmpty().mapNotNull { part(it, isWhole) }.sortedBy { it.startMillis }
        else listOf(SoundPart(file, start, start + SoundFile.millis(file), isOfWholeNight = true))
        return if (parts.isEmpty()) null else SessionRecording(start, parts, isWhole)
    }

    private fun part(file: File, isWhole: Boolean): SoundPart? {
        val start = file.name.substringBefore('.').substringBefore('-').toLongOrNull() ?: return null
        val length = file.name.substringBefore('.').substringAfter('-', "").toLongOrNull() ?: SoundFile.millis(file)
        return if (length <= 0) null else SoundPart(file, start, start + length, isOfWholeNight = isWhole)
    }

    /** Recordings that belong to a session, which can be several if the microphone was changed. */
    fun of(directory: File, session: MonitoringSession): List<SessionRecording> = list(directory).filter { isOf(session, it) }

    /** Not by their starts, because Android can correct the clock in between. */
    fun isOf(session: MonitoringSession, recording: SessionRecording): Boolean =
        recording.startTimeMillis < session.endTime && recording.endTimeMillis > session.startTime

    fun delete(directory: File, recording: SessionRecording) {
        newRecording(directory, recording.startTimeMillis, recording.isWhole).deleteRecursively()
        if (recording.isWhole) File(directory, "$WHOLE${recording.startTimeMillis}$OLD_SUFFIX").delete()
    }

    /**
     * Takes what was recorded in these [times] out of all recordings. What else is in the same file stays.
     *
     * @param open for tests of a full disk
     */
    fun cutOut(directory: File, times: List<LongRange>, open: (File) -> OutputStream = ::FileOutputStream) {
        val cuts = times.map { it.first - EDGE_MILLIS..it.last + EDGE_MILLIS }
        for (part in list(directory).flatMap { it.parts }) {
            val whole = part.startMillis..part.endMillis
            if (times.none { it.overlaps(whole) }) continue
            val folder = part.file.parentFile!!
            val rests = whole.without(cuts).filter { it.last - it.first >= SHORTEST_REST_MILLIS }
                .map { EntrySound(listOf(part.between(it.first, it.last))) }.associateBy { File(folder, partName(it)) }
            try {
                for ((file, rest) in rests) open(file).buffered().use { SoundFile.join(rest.parts, it) }
                part.file.delete()
            } catch (_: IOException) {
                rests.keys.forEach { it.delete() }
                // On a full disk, there is only room for them when the file is gone. Until then, they wait in the memory
                val waiting = rests.mapValues { (_, rest) -> ByteArrayOutputStream().also { SoundFile.join(rest.parts, it) } }
                part.file.delete()
                for ((file, bytes) in waiting) open(file).use(bytes::writeTo)
            }
            // Only an empty folder can be deleted like this
            folder.delete()
        }
    }

    /** The name of a file with [sound] and nothing else. */
    fun partName(sound: EntrySound) = partName(sound.startMillis, sound.endMillis - sound.startMillis, SoundFile.typeOf(sound.parts))

    private fun partName(startMillis: Long, millis: Long, type: String) = "$startMillis-$millis.$type"

    /** Puts [file] with [sound] of the time that began at [startMillis] to the others. @return whether that worked */
    fun moveHere(file: File, directory: File, recordingStart: Long, startMillis: Long, millis: Long): Boolean {
        val folder = newRecording(directory, recordingStart, isWhole = false).apply { mkdirs() }
        return file.renameTo(File(folder, partName(startMillis, millis, file.extension)))
    }

    /** @param before leaves out whole nights that went on later, such as the one that is being recorded */
    fun deleteAll(directory: File, before: Long = Long.MAX_VALUE) =
        list(directory).filter { !it.isWhole || it.endTimeMillis < before }.forEach { delete(directory, it) }

    /** Folders in which nothing arrived, because the app was ended at once, and what an interrupted restore left. Leaves out new ones. */
    fun deleteLeftovers(directory: File, before: Long) = directory.listFiles().orEmpty()
        .filter { it.isDirectory && it.lastModified() < before && recording(it) == null }.forEach { it.deleteRecursively() }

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
