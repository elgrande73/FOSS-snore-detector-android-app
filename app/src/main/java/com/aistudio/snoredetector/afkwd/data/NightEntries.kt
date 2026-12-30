package com.aistudio.snoredetector.afkwd.data

/** Why the app did not listen for a while, although a session was running. */
enum class Gap(
    /** On purpose. The others are problems that the user should know about. */
    val isPause: Boolean
) {
    /** "Pause while media plays" is on, and something was playing. */
    MEDIA(isPause = true),

    /** A phone call from the ringing on, or a call in another app. */
    CALL(isPause = true),

    /** The microphone failed, or Android let nothing but silence through. */
    MICROPHONE(isPause = false),

    /** The process was gone: Android had ended it, or the phone was off. */
    INTERRUPTED(isPause = false),

    /** By the user. The app had listened, but nothing is known about it any more. */
    DELETED(isPause = true)
}

data class SessionGap(val startMillis: Long, val endMillis: Long, val reason: Gap) {
    val millis: Long get() = endMillis - startMillis

    companion object {
        /** Opening the microphone again can take nearly this long. A pause always lasts longer. */
        const val SHORTEST_MILLIS = 5_000L

        /** For the database, for example "1790000000000-1790000360000 MEDIA". */
        fun encode(gaps: List<SessionGap>): String = gaps.joinToString(";") { "${it.startMillis}-${it.endMillis} ${it.reason}" }

        fun decode(text: String?): List<SessionGap> = text.orEmpty().split(';').mapNotNull { gap ->
            val (range, name) = gap.split(' ').takeIf { it.size == 2 } ?: return@mapNotNull null
            val (start, end) = range.split('-').mapNotNull { it.toLongOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
            SessionGap(start, end, Gap.entries.firstOrNull { it.name == name } ?: return@mapNotNull null)
        }
    }
}

/**
 * A part of a night. The entries of a night follow each other without a hole, so every second of it
 * belongs to exactly one of them, and their lengths add up. The times are whole seconds.
 */
sealed interface NightEntry {
    val startMillis: Long
    val endMillis: Long
    val seconds: Double get() = (endMillis - startMillis) / 1000.0

    /** Whether it can be ticked in History, to export or to delete it. */
    val canBeSelected: Boolean get() = this !is NotMonitored

    /** An episode, from its first snore to its last one. */
    data class Snoring(override val startMillis: Long, override val endMillis: Long, val event: SnoreEvent) : NightEntry

    /**
     * The app listened, and nothing counts as snoring.
     *
     * @property sound what was recorded nevertheless, usually only if the whole night was
     * @property heard what there was instead of snoring. Empty if nobody noted it
     */
    data class Quiet(override val startMillis: Long, override val endMillis: Long, val sound: EntrySound? = null, val heard: List<Heard> = emptyList()) : NightEntry

    /** @param reason null if monitoring was switched off for a while */
    data class NotMonitored(override val startMillis: Long, override val endMillis: Long, val reason: Gap?) : NightEntry

    companion object {
        /**
         * What happened in [session] from its start to its end. Whatever is neither one of its [events] nor
         * a gap was time without snoring. Of version 1 only the snoring is known.
         */
        fun of(session: MonitoringSession?, events: List<SnoreEvent>): List<NightEntry> {
            val snoring = events.sortedBy { it.timestamp }
            if (session == null || session.isBackfilled) return snoring.map { Snoring(second(it.timestamp), second(it.endMillis), it) }

            val gaps = SessionGap.decode(session.gaps)
            val entries = ArrayList<NightEntry>()
            // The clock of the phone can be corrected in the middle of a night
            var at = second(minOf(session.startTime, snoring.firstOrNull()?.timestamp ?: Long.MAX_VALUE))
            fun fill(until: Long) {
                for (gap in gaps) {
                    val start = second(gap.startMillis).coerceAtLeast(at)
                    val end = second(gap.endMillis).coerceAtMost(until)
                    if (end <= start) continue
                    if (start > at) entries += Quiet(at, start)
                    entries += NotMonitored(start, end, gap.reason)
                    at = end
                }
                if (until > at) entries += Quiet(at, until)
                at = maxOf(at, until)
            }
            for (event in snoring) {
                val start = second(event.timestamp).coerceAtLeast(at)
                fill(start)
                entries += Snoring(start, second(event.endMillis).coerceAtLeast(start), event)
                at = entries.last().endMillis
            }
            fill(second(session.endTime))
            return entries
        }

        private fun second(millis: Long) = Math.floorDiv(millis + 500, 1000L) * 1000
    }
}

val List<NightEntry>.snoringSeconds: Double get() = sumOf { if (it is NightEntry.Snoring) it.seconds else 0.0 }

/** With and without snoring. */
val List<NightEntry>.monitoredSeconds: Double get() = sumOf { if (it is NightEntry.NotMonitored) 0.0 else it.seconds }

fun List<NightEntry>.gapSeconds(reason: Gap): Double = sumOf { if (it is NightEntry.NotMonitored && it.reason == reason) it.seconds else 0.0 }
