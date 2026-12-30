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
    val errorMessage: String? = null
)

/** An entry of a night as it is exported: a row in the table, and a file of what was recorded. */
data class ExportedEntry(
    val entry: NightEntry,
    val sessionStart: Long,
    /** Null for time without snoring. */
    val grade: IntensityGrade?,
    val sound: EntrySound?
)

/** See [History.toExport]. */
class HistoryExport(
    val entries: List<ExportedEntry> = emptyList(),
    val nights: List<NightSummary> = emptyList()
) {
    /** What the recordings take, about. */
    val bytes: Long get() = entries.sumOf { exported -> exported.sound?.let { SoundFile.sizeOf(it.parts) } ?: 0 }
}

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
     * A name that tells when it was and whether it was snoring, and works on every system, for example
     * SnoreDetector_2026-08-18_23-41-12.aac, SnoreDetector_2026-08-18_23-43-58_NoSnoring.aac or, for a part that was
     * marked, SnoreDetector_2026-08-18_23-52-03_Part.aac. It is the time at which [entry] begins, or its [sound] if that
     * is later, because only a part of it was recorded.
     * @param number tells recordings of the same second apart.
     */
    fun formatAudioFileName(entry: NightEntry?, sound: EntrySound, number: Int = 0): String {
        val event = (entry as? NightEntry.Snoring)?.event
        val date = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(maxOf(event?.timestamp ?: entry?.startMillis ?: 0, sound.startMillis)))
        val kind = if (entry == null) "_Part" else if (event == null) "_NoSnoring" else ""
        val suffix = if (number > 0) "_$number" else ""
        return "SnoreDetector_$date$kind$suffix.${SoundFile.typeOf(sound.parts)}"
    }

    /** A name for each of [entries], or null if there is nothing to hear. */
    private fun fileNames(entries: List<ExportedEntry>): List<String?> {
        val used = HashMap<String, Int>()
        return entries.map { exported ->
            val sound = exported.sound?.takeIf { sound -> sound.parts.all { it.file.length() > 0 } } ?: return@map null
            val name = formatAudioFileName(exported.entry, sound)
            val number = used.getOrDefault(name, 0)
            used[name] = number + 1
            if (number == 0) name else formatAudioFileName(exported.entry, sound, number)
        }
    }

    /** Copies a recording of its own, and cuts out a piece of a whole night. */
    private fun write(sound: EntrySound, output: OutputStream) =
        SoundFile.join(sound.parts, output, isForPeople = true)

    /**
     * Generates standard CSV text for entries of the history.
     * References the deterministic audio filename in the AudioClip column.
     * Session_Start holds the start of the entry's session: comment lines are not part of the
     * CSV format and break many parsers, while a column lets tools filter or group by session.
     * Time without snoring has no snores, and "No snoring" as its intensity.
     */
    fun generateCsvContent(entries: List<ExportedEntry>): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val csvBuilder = StringBuilder()
        csvBuilder.append("Timestamp,Datetime,Duration_Seconds,dB_Level,Loudest_dB,Above_Room_dB,Likeness_Percent,Snores,Intensity,AudioClip,Session_Start\n")

        fun decimal(value: Float?) = value?.let { String.format(Locale.US, "%.1f", it) } ?: ""

        for ((exported, name) in entries zip fileNames(entries)) {
            val event = (exported.entry as? NightEntry.Snoring)?.event
            val start = event?.timestamp ?: exported.entry.startMillis
            csvBuilder.append(
                listOf(
                    start, "\"${sdf.format(Date(start))}\"", event?.durationSeconds ?: exported.entry.seconds, decimal(event?.maxDb), decimal(event?.loudestDb),
                    decimal(event?.aboveRoomDb), decimal(event?.likeness), if (event == null) 0 else event.snoreCount ?: "",
                    if (event == null) "No snoring" else exported.grade?.label ?: "", "\"${name ?: "None"}\"", "\"${sdf.format(Date(exported.sessionStart))}\""
                ).joinToString(",")
            ).append('\n')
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
                "Above_Room_dB,Average_dB,Loudest_dB,Room_dB,Score,Status,App_Version,Detection_Settings,Judged_By,Tags\n"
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
                    // For example TOGETHER, or TOGETHER+CLASSIC if the AI has not heard all of it
                    n.judges.sortedDescending().joinToString("+"),
                    "\"${n.tags.sorted().joinToString("; ").replace("\"", "\"\"")}\""
                ).joinToString(",")
            ).append('\n')
        }
        return csvBuilder.toString()
    }

    /** For sharing the recording of [piece] with another app. Null if it is not there any more. */
    fun createShareAudioIntent(context: Context, piece: NightPiece, sound: EntrySound): Intent? = try {
        if (sound.file.length() == 0L) null else {
            val file = exportFile(context, formatAudioFileName(piece.entry, sound)).also { file ->
                file.outputStream().buffered().use { write(sound, it) }
            }
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "audio/*"
                putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file))
                putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.app_name))
                val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(piece.times.first))
                val event = (piece.entry as? NightEntry.Snoring)?.event
                putExtra(
                    Intent.EXTRA_TEXT,
                    if (event != null) context.getString(R.string.share_text, time, event.loudestDb.roundToInt())
                    else context.getString(if (piece.entry == null) R.string.share_text_part else R.string.share_text_quiet, time)
                )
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
    fun createShareTableIntent(context: Context, entries: List<ExportedEntry>): Intent? = try {
        val file = exportFile(context, "SnoreDetector_History.csv")
        file.writeText(generateCsvContent(entries))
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

    /** Saves what was recorded of a night in [range] as one file. The rest of the time is left out, as in playing. */
    fun exportNightToUri(context: Context, parts: List<SoundPart>, range: LongRange, destinationUri: Uri): Boolean =
        write(context, destinationUri) { output -> output.buffered().let { SoundFile.join(parts, it, range.first, range.last, isForPeople = true); it.flush() } }

    /** The name to offer for it. It says when the first sound in the file was. */
    fun nightFileName(parts: List<SoundPart>, range: LongRange): String {
        val start = maxOf(range.first, (parts.firstOrNull { it.endMillis > range.first } ?: parts.first()).startMillis)
        return "SnoreDetector_Night_${SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(start))}.${SoundFile.typeOf(parts)}"
    }

    fun exportCsvToUri(context: Context, entries: List<ExportedEntry>, destinationUri: Uri): Boolean =
        write(context, destinationUri) { it.write(generateCsvContent(entries).toByteArray()) }

    fun exportNightCsvToUri(context: Context, nights: List<NightSummary>, destinationUri: Uri): Boolean =
        write(context, destinationUri) { it.write(generateNightCsv(nights).toByteArray()) }

    /**
     * Exports the recordings into a ZIP package written to a Document Uri, with the tables of the entries and of their
     * nights if [includeTables] is true.
     */
    fun exportZipArchiveToUri(
        context: Context,
        export: HistoryExport,
        destinationUri: Uri,
        includeTables: Boolean = true,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): ExportSummary {
        val entries = export.entries
        var exportedAudio = 0

        try {
            val outputStream: OutputStream = context.contentResolver.openOutputStream(destinationUri, "wt")
                ?: return ExportSummary(false, 0, 0, context.getString(R.string.file_not_written))

            ZipOutputStream(outputStream).use { zipOut ->
                fun write(name: String, table: String) {
                    zipOut.putNextEntry(ZipEntry(name))
                    zipOut.write(table.toByteArray(Charsets.UTF_8))
                    zipOut.closeEntry()
                }
                if (includeTables) {
                    write("snoring_events.csv", generateCsvContent(entries))
                    write("nightly_summaries.csv", generateNightCsv(export.nights))
                }

                fileNames(entries).forEachIndexed { index, name ->
                    onProgress?.invoke(index + 1, entries.size)
                    val sound = entries[index].sound
                    if (name == null || sound == null) return@forEachIndexed
                    zipOut.putNextEntry(ZipEntry(if (includeTables) "audio/$name" else name))
                    write(sound, zipOut)
                    zipOut.closeEntry()
                    exportedAudio++
                }
                zipOut.finish()
            }

            return ExportSummary(success = true, exportedAudioCount = exportedAudio, missingAudioCount = entries.size - exportedAudio)
        } catch (e: Exception) {
            Log.e(TAG, "Error writing ZIP export archive", e)
            return ExportSummary(
                success = false,
                exportedAudioCount = exportedAudio,
                missingAudioCount = entries.size - exportedAudio,
                errorMessage = context.getString(R.string.file_not_written)
            )
        }
    }
}
