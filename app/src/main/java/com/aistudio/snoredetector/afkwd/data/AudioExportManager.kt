package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/**
 * Result data class for bulk export operations.
 */
data class ExportSummary(
    val success: Boolean,
    val exportedAudioCount: Int,
    val missingAudioCount: Int,
    val totalEventsCount: Int,
    val errorMessage: String? = null
)

/** Asks where to save a recording. The ending of the suggested name tells its type. */
class CreateRecording : ActivityResultContracts.CreateDocument("audio/aac") {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).setType(if (input.endsWith(".wav")) "audio/x-wav" else "audio/aac")
}

/**
 * Clean FOSS Audio and CSV Export Manager.
 * Operates 100% offline using standard Android platform APIs and Java standard library.
 */
object AudioExportManager {

    private const val TAG = "AudioExportManager"

    /**
     * A name that tells when the recording was made and works on every system, for example
     * SnoreDetector_2026-08-18_23-41-12.aac.
     * @param number tells recordings of the same second apart.
     */
    fun formatAudioFileName(event: SnoreEvent, sound: EntrySound, number: Int = 0): String {
        val date = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(event.timestamp))
        val suffix = if (number > 0) "_$number" else ""
        return "SnoreDetector_$date$suffix.${SoundFile.typeOf(sound.parts)}"
    }

    /** One name for each entry that can be heard, in the order of [events]. */
    private fun fileNames(events: List<SnoreEvent>, soundOf: (SnoreEvent) -> EntrySound?): Map<Int, String> {
        val used = HashMap<String, Int>()
        val names = HashMap<Int, String>()
        for (event in events) {
            val sound = soundOf(event)?.takeIf { it.file.length() > 0 } ?: continue
            val name = formatAudioFileName(event, sound)
            val number = used.getOrDefault(name, 0)
            used[name] = number + 1
            names[event.id] = if (number == 0) name else formatAudioFileName(event, sound, number)
        }
        return names
    }

    /** Copies a recording of its own, and cuts out a piece of a whole night. */
    private fun write(sound: EntrySound, output: OutputStream) =
        if (sound.isOwn) FileInputStream(sound.file).use { it.copyTo(output) }.let { } else SoundFile.join(sound.parts, output, sound.startMillis, sound.endMillis)

    /**
     * Generates standard CSV text for a list of snore events.
     * References the deterministic audio filename in the AudioClip column.
     * Session_Start holds the start of the event's session: comment lines are not part of the
     * CSV format and break many parsers, while a column lets tools filter or group by session.
     */
    fun generateCsvContent(
        events: List<SnoreEvent>,
        sessions: List<MonitoringSession> = emptyList(),
        soundOf: (SnoreEvent) -> EntrySound? = { it.soundIn(emptyList()) }
    ): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val csvBuilder = StringBuilder()
        csvBuilder.append("Timestamp,Datetime,Duration_Seconds,Snoring_Seconds,dB_Level,Loudest_dB,Above_Room_dB,Likeness_Percent,Snores,Intensity,AudioClip,Session_Start\n")

        val names = fileNames(events, soundOf)

        fun decimal(value: Float?) = value?.let { String.format(Locale.US, "%.1f", it) } ?: ""

        val nights = groupEventsIntoSessions(events, sessions)
        val intensities = IntensityGrader.grade(nights)
        for (session in nights) {
            val sessionStart = sdf.format(Date(session.startMillis))
            for (e in session.events) {
                val formattedDate = sdf.format(Date(e.timestamp))
                val clipName = names[e.id] ?: "None"
                csvBuilder.append(
                    listOf(
                        e.timestamp, "\"$formattedDate\"", e.durationSeconds, e.snoringTime, decimal(e.maxDb), decimal(e.loudestDb),
                        decimal(e.aboveRoomDb), decimal(e.likeness), e.snoreCount ?: "",
                        intensities[e.id]?.grade?.label ?: "", "\"$clipName\"", "\"$sessionStart\""
                    ).joinToString(",")
                ).append('\n')
            }
        }
        return csvBuilder.toString()
    }

    /**
     * Generates a CSV with one row per night. Score is empty when none could be calculated.
     */
    fun generateNightCsv(nights: List<NightSummary>): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val csvBuilder = StringBuilder()
        csvBuilder.append(
            "Night,Start,End,Sessions,Monitored_Minutes,Episodes,Snoring_Minutes,Snoring_Percent," +
                "Above_Room_dB,Average_dB,Loudest_dB,Room_dB,Score,Status,App_Version,Detection_Settings,Tags\n"
        )
        fun decimal(value: Double?) = value?.let { String.format(Locale.US, "%.2f", it) } ?: ""

        for (n in nights) {
            val b = n.breakdown
            csvBuilder.append(
                listOf(
                    dateFormat.format(Date(NightStats.epochDayToUtcMillis(n.epochDay))),
                    "\"${sdf.format(Date(n.startTime))}\"",
                    "\"${sdf.format(Date(n.endTime))}\"",
                    n.sessionCount,
                    decimal(n.monitoredMinutes),
                    n.snoreEventCount,
                    decimal(n.totalSnoreMinutes),
                    decimal(b?.snoringPercent),
                    decimal(b?.loudness),
                    decimal(n.avgPeakDb?.toDouble()),
                    decimal(n.maxPeakDb?.toDouble()),
                    decimal(n.backgroundDb?.toDouble()),
                    b?.score ?: "",
                    n.status.name,
                    n.appVersion ?: "",
                    "\"${n.detectionSettings ?: ""}\"",
                    "\"${n.tags.sorted().joinToString("; ").replace("\"", "\"\"")}\""
                ).joinToString(",")
            ).append('\n')
        }
        return csvBuilder.toString()
    }

    /** For sharing the recording of an entry with another app. Null if it is not there any more. */
    fun createShareAudioIntent(context: Context, event: SnoreEvent, sound: EntrySound): Intent? = try {
        if (sound.file.length() == 0L) null else {
            val file = if (sound.isOwn) sound.file else exportFile(context, formatAudioFileName(event, sound)).also { file ->
                file.outputStream().buffered().use { write(sound, it) }
            }
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "audio/*"
                putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file))
                putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.app_name))
                val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(event.timestamp))
                putExtra(Intent.EXTRA_TEXT, context.getString(R.string.share_text, time, event.loudestDb.roundToInt()))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(shareIntent, context.getString(R.string.share_recording))
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to create share audio intent", e)
        null
    }

    /** A file for another app to read. The one before it is not needed any more. */
    private fun exportFile(context: Context, name: String): File {
        val folder = File(context.cacheDir, "exports").apply { mkdirs() }
        folder.listFiles().orEmpty().forEach { it.delete() }
        return File(folder, name)
    }

    /**
     * Shares the table as a file. Android refuses to pass on texts of more than about half a megabyte,
     * and some months of snoring are longer than that.
     */
    fun createShareTableIntent(context: Context, events: List<SnoreEvent>, sessions: List<MonitoringSession>, soundOf: (SnoreEvent) -> EntrySound?): Intent? = try {
        val file = exportFile(context, "SnoreDetector_Episodes.csv")
        file.writeText(generateCsvContent(events, sessions, soundOf))
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file))
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.app_name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(shareIntent, context.getString(R.string.share_table))
    } catch (e: Exception) {
        Log.e(TAG, "Failed to create the intent for sharing the table", e)
        null
    }

    /**
     * Writes to a file that the user has chosen in the system's file picker, replacing what is in it.
     * @return whether everything arrived there.
     */
    private fun write(context: Context, destination: Uri, content: (OutputStream) -> Unit): Boolean = try {
        // "t" empties an older file first, or its end would remain behind a shorter new one
        context.contentResolver.openOutputStream(destination, "wt")?.use {
            content(it)
            it.flush()
        } != null
    } catch (e: Exception) {
        Log.e(TAG, "Could not write to the chosen file", e)
        false
    }

    /** Saves the recording of an entry to a file that the user has chosen. */
    fun exportEntryToUri(context: Context, sound: EntrySound, destinationUri: Uri): Boolean =
        sound.file.length() > 0 && write(context, destinationUri) { output -> output.buffered().let { write(sound, it); it.flush() } }

    /** Saves what was recorded of a night in [range] as one file. */
    fun exportNightToUri(context: Context, parts: List<SoundPart>, range: LongRange, destinationUri: Uri): Boolean =
        write(context, destinationUri) { output -> output.buffered().let { SoundFile.join(parts, it, range.first, range.last); it.flush() } }

    /** The name to offer for it. The time lets the sound be lined up with the times in an exported table. */
    fun nightFileName(parts: List<SoundPart>, range: LongRange): String {
        val start = maxOf(range.first, parts.first().startMillis)
        return "SnoreDetector_Night_${SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(start))}.${SoundFile.typeOf(parts)}"
    }

    fun exportCsvToUri(
        context: Context,
        events: List<SnoreEvent>,
        destinationUri: Uri,
        sessions: List<MonitoringSession> = emptyList(),
        soundOf: (SnoreEvent) -> EntrySound? = { it.soundIn(emptyList()) }
    ): Boolean = write(context, destinationUri) { it.write(generateCsvContent(events, sessions, soundOf).toByteArray()) }

    fun exportNightCsvToUri(context: Context, nights: List<NightSummary>, destinationUri: Uri): Boolean =
        write(context, destinationUri) { it.write(generateNightCsv(nights).toByteArray()) }

    /**
     * Exports audio recordings into a ZIP package written to a Document Uri.
     * Optionally includes the CSV index file if [includeCsv] is true, and [nightlyCsv] next to it.
     */
    fun exportZipArchiveToUri(
        context: Context,
        events: List<SnoreEvent>,
        destinationUri: Uri,
        includeCsv: Boolean = true,
        includeAudio: Boolean = true,
        nightlyCsv: String? = null,
        sessions: List<MonitoringSession> = emptyList(),
        soundOf: (SnoreEvent) -> EntrySound? = { it.soundIn(emptyList()) },
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): ExportSummary {
        var exportedAudio = 0
        var missingAudio = 0
        val total = events.size

        try {
            val outputStream: OutputStream = context.contentResolver.openOutputStream(destinationUri, "wt")
                ?: return ExportSummary(false, 0, 0, total, context.getString(R.string.file_not_written))

            ZipOutputStream(outputStream).use { zipOut ->
                // 1. Optionally write CSV index file at the root of the ZIP
                if (includeCsv) {
                    val csvContent = generateCsvContent(events, sessions, soundOf)
                    val csvEntry = ZipEntry("snoring_events.csv")
                    zipOut.putNextEntry(csvEntry)
                    zipOut.write(csvContent.toByteArray(Charsets.UTF_8))
                    zipOut.closeEntry()

                    if (nightlyCsv != null) {
                        zipOut.putNextEntry(ZipEntry("nightly_summaries.csv"))
                        zipOut.write(nightlyCsv.toByteArray(Charsets.UTF_8))
                        zipOut.closeEntry()
                    }
                }

                // 2. Optionally write audio files in audio/ subfolder
                if (includeAudio) {
                    val names = fileNames(events, soundOf)
                    events.forEachIndexed { index, event ->
                        onProgress?.invoke(index + 1, total)
                        val name = names[event.id]
                        val sound = soundOf(event)
                        if (name != null && sound != null) {
                            zipOut.putNextEntry(ZipEntry(if (includeCsv) "audio/$name" else name))
                            write(sound, zipOut)
                            zipOut.closeEntry()
                            exportedAudio++
                        } else {
                            missingAudio++
                        }
                    }
                }
                zipOut.finish()
            }

            return ExportSummary(
                success = true,
                exportedAudioCount = exportedAudio,
                missingAudioCount = missingAudio,
                totalEventsCount = total
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error writing ZIP export archive", e)
            return ExportSummary(
                success = false,
                exportedAudioCount = exportedAudio,
                missingAudioCount = missingAudio,
                totalEventsCount = total,
                errorMessage = context.getString(R.string.file_not_written)
            )
        }
    }
}
