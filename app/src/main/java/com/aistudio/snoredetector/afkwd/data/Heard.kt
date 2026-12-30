package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SoundWord

/** What was heard while nobody snored, see "What was heard without snoring" in CONCEPT.md. The names are stored. */
enum class Heard(
    /** What the network recognized. The others only say why a sound did not count. */
    val word: SoundWord? = null
) {
    TALKING(SoundWord.TALKING), BREATHING(SoundWord.BREATHING), COUGHING(SoundWord.COUGHING), NOISE(SoundWord.NOISE), MOVEMENT(SoundWord.MOVEMENT),
    TOO_QUIET, LIKE_A_VOICE, UNLIKE_A_SNORE, NOT_REPEATED,

    /** Nothing stood out from the room. */
    SILENCE;

    companion object {
        /** Null for a snore, and for a false alarm, of which nobody knows what it was. */
        fun of(sound: TracePoint): Heard? = when (sound.rejection) {
            null, Rejection.DELETED -> null
            else -> sound.hearing?.word?.let { word -> entries.first { it.word == word } } ?: when (sound.rejection) {
                Rejection.TOO_QUIET -> TOO_QUIET
                Rejection.VOICE -> LIKE_A_VOICE
                Rejection.NOT_REPEATED -> NOT_REPEATED
                else -> UNLIKE_A_SNORE
            }
        }
    }
}

/** For how many seconds something was heard in the time without snoring that began at [startMillis]. */
class QuietTime(val startMillis: Long, val seconds: Map<Heard, Int>) {
    companion object {
        fun of(quiet: NightEntry.Quiet, sounds: List<TracePoint>): QuietTime {
            val own = sounds.filter { it.startMillis >= quiet.startMillis && it.startMillis < quiet.endMillis }
            return QuietTime(quiet.startMillis, own.groupBy(Heard::of).mapNotNull { (heard, of) -> heard?.let { it to maxOf(1, of.sumOf { sound -> sound.seconds.toDouble() }.toInt()) } }.toMap())
        }

        /** For the database, for example "1790000000000 TALKING=36,TOO_QUIET=4". */
        fun encode(times: List<QuietTime>): String = times.joinToString(";") { time -> "${time.startMillis} " + time.seconds.entries.joinToString(",") { "${it.key}=${it.value}" } }

        fun decode(text: String?): List<QuietTime> = text.orEmpty().split(';').mapNotNull { time ->
            val start = time.substringBefore(' ').toLongOrNull() ?: return@mapNotNull null
            QuietTime(start, time.substringAfter(' ', "").split(',').mapNotNull { heard ->
                val known = Heard.entries.firstOrNull { it.name == heard.substringBefore('=') }
                if (known == null) null else heard.substringAfter('=').toIntOrNull()?.let { known to it }
            }.toMap())
        }
    }
}

/**
 * What to say about time without snoring: everything that the network recognized, the longest first, or else what fits most
 * of its sounds. Two of them become one if what was between them was a false alarm.
 *
 * @return nothing if nobody noted it
 */
fun List<QuietTime>.heardIn(quiet: NightEntry.Quiet): List<Heard> {
    val own = filter { it.startMillis >= quiet.startMillis && it.startMillis < quiet.endMillis }
    if (own.isEmpty()) return emptyList()
    val seconds = own.flatMap { it.seconds.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }.entries.sortedByDescending { it.value }.map { it.key }
    return seconds.filter { it.word != null }.ifEmpty { listOf(seconds.firstOrNull() ?: Heard.SILENCE) }
}
