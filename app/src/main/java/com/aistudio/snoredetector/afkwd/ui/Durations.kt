package com.aistudio.snoredetector.afkwd.ui

import kotlin.math.roundToInt

/** A length of time in the two units that matter: "12 s", "4 min 10 s", "1 h 12 min". */
fun formatDuration(seconds: Double): String {
    val total = seconds.roundToInt()
    return when {
        total < 60 -> "$total s"
        total < 3600 -> "${total / 60} min" + if (total % 60 > 0) " ${total % 60} s" else ""
        else -> (total / 60).let { "${it / 60} h" + if (it % 60 > 0) " ${it % 60} min" else "" }
    }
}

/** "1 episode" or "2 episodes". */
fun count(number: Int, singular: String, plural: String = singular + "s"): String = "$number ${if (number == 1) singular else plural}"

/** Shorter gaps, for example a phone call, don't change the picture of a night. */
const val MIN_GAP_MINUTES = 5.0

/** For how long the app could not listen and why, or null if that is not worth a mention. */
fun gapNote(mediaMinutes: Double, microphoneMinutes: Double): String? {
    fun duration(minutes: Double) = formatDuration(minutes.roundToInt() * 60.0)
    return listOfNotNull(
        if (mediaMinutes >= MIN_GAP_MINUTES) "Paused for ${duration(mediaMinutes)} while media was playing." else null,
        if (microphoneMinutes >= MIN_GAP_MINUTES) "No sound from the microphone for ${duration(microphoneMinutes)}." else null
    ).joinToString(" ").ifEmpty { null }
}
