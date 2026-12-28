package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightSummary
import kotlin.math.roundToInt

/** A length of time as exact as it matters: "12 s", "4 min 10 s", "52 min", "1 h 12 min". The symbols are international. */
fun formatDuration(seconds: Double): String {
    val total = seconds.roundToInt()
    val minutes = (total + 30) / 60
    return when {
        total < 60 -> "$total s"
        total < 600 -> "${total / 60} min" + if (total % 60 > 0) " ${total % 60} s" else ""
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h" + if (minutes % 60 > 0) " ${minutes % 60} min" else ""
    }
}

/** For longer texts: no line ends in the middle of "4 h 31 min". */
fun String.withWholeDurations(): String = replace(SPACE_IN_DURATION, "\u00A0")

private val SPACE_IN_DURATION = Regex("(?<=\\d) (?=(?:h|min|s)\\b)|(?<=\\d h|\\d min) (?=\\d)")

/**
 * How long a night was, and how much of it was snoring and how much was not. Rounded in such a way that
 * they also add up as they are shown.
 */
class NightDurations(monitoredSeconds: Double, snoringSeconds: Double) {
    val monitored: String = formatDuration(monitoredSeconds)
    val snoring: String = formatDuration(snoringSeconds)
    val quiet: String = formatDuration((shown(monitoredSeconds) - shown(snoringSeconds)).coerceAtLeast(0.0))

    companion object {
        fun of(night: HistoryNight) = NightDurations(night.monitoredSeconds, night.snoringSeconds)

        /** What [formatDuration] makes of it: from ten minutes on, it leaves out the seconds. */
        private fun shown(seconds: Double): Double = seconds.roundToInt().let { if (it < 600) it else (it + 30) / 60 * 60 }.toDouble()
    }
}

/** A position in a recording as players show it: "0:07", "12:45", "1:02:03". */
fun formatClock(seconds: Long): String =
    (if (seconds >= 3600) "${seconds / 3600}:" + (seconds / 60 % 60).toString().padStart(2, '0') else "${seconds / 60}") +
        ":" + (seconds % 60).toString().padStart(2, '0')

/** Shorter gaps, for example a phone call, don't change the picture of a night. */
private const val MIN_GAP_MINUTES = 5.0

/** For how long the app could not listen and why, or null if that is not worth a mention. */
fun gapNote(resources: Resources, night: NightSummary): String? =
    listOf(R.string.media_gap to night.mediaGapMinutes, R.string.microphone_gap to night.microphoneGapMinutes, R.string.interrupted_gap to night.interruptedMinutes)
        .filter { (_, minutes) -> minutes >= MIN_GAP_MINUTES }
        .joinToString(" ") { (text, minutes) -> resources.getString(text, formatDuration(minutes * 60)) }
        .ifEmpty { null }
