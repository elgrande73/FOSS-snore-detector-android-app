package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.DECIDED_SECONDS
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound

/**
 * Follows a running session: when the app could not listen, how loud the room was, and every sound
 * with its values. A session can span several capture runs (the microphone can be re-routed
 * overnight), so this lives as long as the service rather than the recording loop.
 */
class SessionTracker {
    /** Oldest first, also those that are too short to matter: they can still grow. */
    private val gaps = ArrayList<SessionGap>()
    private var firstAudio = 0L
    private var lastAudio = 0L

    /** Why no audio comes, from the last one on. */
    private var expected: Gap? = null
    private val roomLevels = IntArray(MAX_DB + 1)

    private var traceStart = 0L
    private val points = ArrayList<TracePoint>()

    /** The sounds of the last minutes, which can still change, see [SnoreMonitor.takeSounds]. */
    private val recent = ArrayDeque<Sound>()
    private var config = DetectionConfig()
    private val roomDb = ArrayList<Float>()

    /**
     * @param roomDb level of the room without the sounds in it.
     * @param gap why this did not count as listening, or null if it did.
     */
    @Synchronized
    fun onAudio(durationMs: Double, nowMillis: Long, roomDb: Float, gap: Gap?) {
        val start = nowMillis - durationMs.toLong()
        if (firstAudio == 0L) firstAudio = start
        if (lastAudio > 0 && start - lastAudio > LONGEST_HOLE_MILLIS) addGap(lastAudio, start, expected ?: Gap.INTERRUPTED)
        if (gap != null) addGap(start, nowMillis, gap)
        lastAudio = maxOf(lastAudio, nowMillis)
        expected = null

        if (traceStart == 0L) traceStart = nowMillis
        // Minutes without listening are filled, so that every entry stands for its minute
        val minute = ((nowMillis - traceStart) / Trace.ROOM_STEP_MILLIS).toInt()
        while (this.roomDb.size < minute.coerceAtMost(MAX_MINUTES)) this.roomDb += Trace.gapValue(gaps.lastOrNull()?.reason ?: Gap.MICROPHONE)
        if (gap != null) return
        roomLevels[roomDb.toInt().coerceIn(0, MAX_DB)]++
        if (this.roomDb.size == minute && minute < MAX_MINUTES) this.roomDb += roomDb
    }

    /** From now on no audio comes, until it does again. */
    @Synchronized
    fun expectNoAudio(reason: Gap) {
        expected = reason
    }

    /** Music has short pauses between two songs, and nobody listens to a room for that long. */
    private fun addGap(from: Long, until: Long, reason: Gap) {
        val last = gaps.lastOrNull()
        if (last != null && last.reason == reason && from - last.endMillis < SessionGap.SHORTEST_MILLIS) gaps[gaps.lastIndex] = last.copy(endMillis = until)
        else gaps += SessionGap(from, until, reason)
    }

    /** When the app could not listen between [from] and [until], the start and the end of the session. */
    @Synchronized
    fun gaps(from: Long, until: Long): List<SessionGap> {
        val missing = expected ?: Gap.MICROPHONE
        if (lastAudio == 0L) return listOf(SessionGap(from, until, missing))
        return (listOf(SessionGap(from, firstAudio, Gap.MICROPHONE)) + gaps + SessionGap(lastAudio, until, missing))
            .filter { it.endMillis - it.startMillis >= SessionGap.SHORTEST_MILLIS }
    }

    @Synchronized
    fun onSounds(sounds: List<Sound>, config: DetectionConfig) {
        if (traceStart == 0L) traceStart = sounds.firstOrNull()?.startMillis ?: return
        this.config = config
        for (sound in sounds) if (points.size + recent.size < MAX_POINTS) recent += sound
        while (recent.isNotEmpty() && recent.last().startMillis - recent.first().startMillis > DECIDED_SECONDS * 1000L) points += TracePoint.of(recent.removeFirst(), config)
    }

    /** Continues a session that a killed process left behind. */
    @Synchronized
    fun restore(session: MonitoringSession, trace: Trace?) {
        gaps += SessionGap.decode(session.gaps)
        firstAudio = session.startTime
        lastAudio = session.endTime
        // The levels are gone, so the stored median stands in for all of them
        session.backgroundDb?.let { roomLevels[it.toInt().coerceIn(0, MAX_DB)] += (session.monitoredMinutes * 60_000.0 / FRAME_MS).toInt() }
        if (trace != null && points.isEmpty()) {
            traceStart = trace.startMillis
            points += trace.points
            roomDb.clear()
            roomDb += trace.roomDb
        }
    }

    /** Median level of the room, or null if nothing was monitored. */
    val backgroundDb: Float?
        @Synchronized get() {
            val total = roomLevels.sumOf { it.toLong() }
            if (total == 0L) return null
            var seen = 0L
            roomLevels.forEachIndexed { db, count ->
                seen += count
                if (seen * 2 >= total) return db.toFloat()
            }
            return null
        }

    /** Everything heard so far, or null if there was nothing. */
    @Synchronized
    fun trace(): Trace? =
        if (points.isEmpty() && recent.isEmpty() && roomDb.isEmpty()) null else Trace(traceStart, points + recent.map { TracePoint.of(it, config) }, roomDb.toList())

    private companion object {
        const val FRAME_MS = 64.0 // 1024 samples at 16 kHz

        /** Longer than it takes to open the microphone again. */
        const val LONGEST_HOLE_MILLIS = 5_000L
        const val MAX_DB = 120
        const val MAX_POINTS = 60_000
        const val MAX_MINUTES = 24 * 60
    }
}
