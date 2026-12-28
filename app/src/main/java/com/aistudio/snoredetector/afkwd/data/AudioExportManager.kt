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
    fun formatAudioFileName(event: SnoreEvent, number: Int = 0): String {
        val date = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(event.timestamp))
        val suffix = if (number > 0) "_$number" else ""
        return "SnoreDetector_$date$suffix.${event.audioFilePath?.substringAfterLast('.', "") ?: "wav"}"
    }

    /**
     * Generates standard CSV text for a list of snore events.
     * References the deterministic audio filename in the AudioClip column.
     * Session_Start holds the start of the event's session: comment lines are not part of the
     * CSV format and break many parsers, while a column lets tools filter or group by session.
     */
    fun generateCsvContent(events: List<SnoreEvent>, sessions: List<MonitoringSession> = emptyList()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val csvBuilder = StringBuilder()
        csvBuilder.append("Timestamp,Datetime,Duration_Seconds,Snoring_Seconds,dB_Level,Loudest_dB,Above_Room_dB,Likeness_Percent,Snores,Intensity,AudioClip,Session_Start\n")

        val usedFileNames = mutableMapOf<String, Int>()

        fun decimal(value: Float?) = value?.let { String.format(Locale.US, "%.1f", it) } ?: ""

        val nights = groupEventsIntoSessions(events, sessions)
        val intensities = IntensityGrader.grade(nights)
        for (session in nights) {
            val sessionStart = sdf.format(Date(session.startMillis))
            for (e in session.events) {
                val formattedDate = sdf.format(Date(e.timestamp))
                val clipName = if (e.audioFilePath != null && File(e.audioFilePath).exists()) {
                    val base = formatAudioFileName(e)
                    val count = usedFileNames.getOrDefault(base, 0)
                    usedFileNames[base] = count + 1
                    if (count == 0) base else formatAudioFileName(e, count)
                } else {
                    "None"
                }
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

    /**
     * Creates a standard Android ACTION_SEND intent to share an individual audio clip via FileProvider.
     */
    fun createShareAudioIntent(context: Context, event: SnoreEvent): Intent? {
        val path = event.audioFilePath ?: return null
        val sourceFile = File(path)
        if (!sourceFile.exists() || sourceFile.length() == 0L) {
            return null
        }

        return try {
            val authority = "${context.packageName}.fileprovider"
            val contentUri = FileProvider.getUriForFile(context, authority, sourceFile)

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "audio/*"
                putExtra(Intent.EXTRA_STREAM, contentUri)
                putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.app_name))
                val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(event.timestamp))
                putExtra(Intent.EXTRA_TEXT, context.getString(R.string.share_text, time, event.loudestDb.roundToInt()))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(shareIntent, context.getString(R.string.share_recording))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create share audio intent", e)
            null
        }
    }

    /**
     * Shares the table as a file. Android refuses to pass on texts of more than about half a megabyte,
     * and some months of snoring are longer than that.
     */
    fun createShareTableIntent(context: Context, events: List<SnoreEvent>, sessions: List<MonitoringSession>): Intent? = try {
        val file = File(File(context.cacheDir, "exports").apply { mkdirs() }, "SnoreDetector_Episodes.csv")
        file.writeText(generateCsvContent(events, sessions))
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

    /** Copies a single recording to a file that the user has chosen. */
    fun exportSingleAudioToUri(context: Context, sourcePath: String, destinationUri: Uri): Boolean {
        val source = File(sourcePath)
        if (!source.exists() || source.length() == 0L) return false
        return write(context, destinationUri) { output -> FileInputStream(source).use { it.copyTo(output) } }
    }

    /** Saves the recording of a whole night as one file. */
    fun exportNightToUri(context: Context, recording: SessionRecording, destinationUri: Uri): Boolean =
        write(context, destinationUri) { output -> output.buffered().let { SoundFile.join(recording.parts, it); it.flush() } }

    fun exportCsvToUri(
        context: Context,
        events: List<SnoreEvent>,
        destinationUri: Uri,
        sessions: List<MonitoringSession> = emptyList()
    ): Boolean = write(context, destinationUri) { it.write(generateCsvContent(events, sessions).toByteArray()) }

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
                    val csvContent = generateCsvContent(events, sessions)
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
                    val usedFileNames = mutableMapOf<String, Int>()

                    events.forEachIndexed { index, event ->
                        onProgress?.invoke(index + 1, total)

                        val path = event.audioFilePath
                        if (path != null) {
                            val audioFile = File(path)
                            if (audioFile.exists() && audioFile.length() > 0L) {
                                val base = formatAudioFileName(event)
                                val count = usedFileNames.getOrDefault(base, 0)
                                usedFileNames[base] = count + 1
                                val fileName = if (count == 0) base else formatAudioFileName(event, count)

                                val entryPath = if (includeCsv) "audio/$fileName" else fileName
                                val zipEntry = ZipEntry(entryPath)
                                zipOut.putNextEntry(zipEntry)

                                FileInputStream(audioFile).use { inStream ->
                                    inStream.copyTo(zipOut)
                                }
                                zipOut.closeEntry()
                                exportedAudio++
                            } else {
                                missingAudio++
                            }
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
