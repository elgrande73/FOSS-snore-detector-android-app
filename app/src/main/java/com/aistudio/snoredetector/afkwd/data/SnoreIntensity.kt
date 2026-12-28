package com.aistudio.snoredetector.afkwd.data

import kotlin.math.log10

/**
 * How disturbing a snore probably was, compared with the room and with the user's usual snoring.
 * @param label for exported tables, which are the same in every language.
 */
enum class IntensityGrade(val label: String) {
    LIGHT("Light"),
    MODERATE("Moderate"),
    STRONG("Strong"),
    VERY_STRONG("Very strong")
}

/** @param aboveRoomDb how far the snore rose above the background, null if that was not measured. */
data class SnoreIntensity(val grade: IntensityGrade, val aboveRoomDb: Float?)

/**
 * Grades snores in a way that works wherever the phone lies.
 *
 * Studies find that loudness, above all that of the loudest moments, explains most of how annoying
 * snoring is. A phone can't measure true loudness, so the grade is built from differences:
 *
 * 1. Level above the room's background. The microphone's sensitivity raises both, so it cancels out.
 * 2. A bonus for duration, 1.5 dB per doubling up to a minute. That is half of what sound energy
 *    alone would give, because an episode includes the pauses between breaths.
 * 3. The distance from the user's usual snoring in this and the recent nights. That makes up for a
 *    phone that is farther away or a noisier room. The correction is limited, so that somebody who
 *    only snores quietly doesn't get the same grades as somebody who wakes the neighbours.
 *
 * Only earlier nights count for the comparison, so a finished night keeps its grades. Nights from
 * before 2.0 are compared among themselves, because their levels were measured differently.
 */
object IntensityGrader {
    fun grade(sessions: List<SnoreSession>): Map<Int, SnoreIntensity> {
        // Old nights have no measured background. Any constant works, because step 3 evens it out.
        val usualBackground = median(sessions.mapNotNull { it.recorded?.backgroundDb }) ?: FALLBACK_BACKGROUND_DB
        val grades = HashMap<Int, SnoreIntensity>()
        val recentNights = mapOf(true to ArrayDeque<List<Float>>(), false to ArrayDeque())

        for (session in sessions.filter { it.events.isNotEmpty() }.sortedBy { it.startMillis }) {
            val background = session.recorded?.backgroundDb
            val aboveRoom = session.events.map { it.aboveRoomDb ?: (level(it) - (background ?: usualBackground)) }
            val strengths = session.events.zip(aboveRoom, ::strength)
            val isNew = session.events.any { it.aboveRoomDb != null }
            val nights = recentNights.getValue(isNew)
            nights.addLast(strengths)
            if (nights.size > RECENT_NIGHTS) nights.removeFirst()

            val reference = reference(strengths, nights.flatten(), if (isNew) TYPICAL_STRENGTH else OLD_TYPICAL_STRENGTH)
            session.events.forEachIndexed { index, event ->
                val isMeasured = event.aboveRoomDb != null || background != null
                grades[event.id] = SnoreIntensity(
                    grade = gradeOf(strengths[index] - reference),
                    aboveRoomDb = if (isMeasured) aboveRoom[index].coerceAtLeast(0f) else null
                )
            }
        }
        return grades
    }

    /** Up to 1.1.1: between the average and the loudest moment, which disturbs most but can be a click. */
    private fun level(event: SnoreEvent): Float = (event.maxDb + maxOf(event.loudestDb, event.maxDb)) / 2

    private fun strength(event: SnoreEvent, aboveRoom: Float): Float =
        aboveRoom + 5f * log10(event.durationSeconds.coerceIn(1.0, 60.0)).toFloat()

    /** What counts as usual. With few recordings it stays close to [typical]. */
    private fun reference(night: List<Float>, recent: List<Float>, typical: Float): Float {
        val usual = NIGHT_WEIGHT * median(night)!! + (1 - NIGHT_WEIGHT) * median(recent)!!
        val trust = recent.size / (recent.size + 10f)
        return typical + (trust * (usual - typical)).coerceIn(-MAX_CORRECTION, MAX_CORRECTION)
    }

    private fun gradeOf(aboveUsual: Float) = when {
        aboveUsual < -3f -> IntensityGrade.LIGHT
        aboveUsual < 3f -> IntensityGrade.MODERATE
        aboveUsual < 8f -> IntensityGrade.STRONG
        else -> IntensityGrade.VERY_STRONG
    }

    private fun median(values: List<Float>): Float? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    }

    private const val FALLBACK_BACKGROUND_DB = 40f
    private const val RECENT_NIGHTS = 14
    private const val NIGHT_WEIGHT = 0.7f
    private const val TYPICAL_STRENGTH = 20f
    private const val OLD_TYPICAL_STRENGTH = 26f
    private const val MAX_CORRECTION = 8f
}
