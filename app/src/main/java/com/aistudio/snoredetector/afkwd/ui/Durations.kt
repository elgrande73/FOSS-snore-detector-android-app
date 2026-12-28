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
