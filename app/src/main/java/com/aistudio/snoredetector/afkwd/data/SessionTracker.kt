package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig

/** Why the app did not listen for a while, although a session was running. */
enum class Gap {
    /** "Pause while media plays" is on, and something was playing. */
    MEDIA,

    /** The microphone failed, or Android let nothing but silence through. */
    MICROPHONE
}

/**
 * Follows a running session: how much audio was really monitored, how loud the room was, and every
 * sound with its values. A session can span several capture runs (the microphone can be re-routed
 * overnight), so this lives as long as the service rather than the recording loop.
 */
class SessionTracker {
    private var monitoredMs = 0.0
    private val gapMs = DoubleArray(Gap.entries.size)
    private val roomLevels = IntArray(MAX_DB + 1)

    private var traceStart = 0L
    private val points = ArrayList<TracePoint>()
    private val roomDb = ArrayList<Float>()

    /** Why the minutes before this one are missing, in case they are. */
    private var lastGap: Gap? = null

    /**
     * @param roomDb level of the room without the sounds in it.
     * @param gap why this did not count as listening, or null if it did.
     */
    @Synchronized
    fun onAudio(durationMs: Double, nowMillis: Long, roomDb: Float, gap: Gap?) {
        if (traceStart == 0L) traceStart = nowMillis
        if (gap != null) lastGap = gap
        // Minutes without listening are filled, so that every entry stands for its minute
        val minute = ((nowMillis - traceStart) / Trace.ROOM_STEP_MILLIS).toInt()
        while (this.roomDb.size < minute.coerceAtMost(MAX_MINUTES)) this.roomDb += Trace.gapValue(lastGap)
        if (gap != null) {
            gapMs[gap.ordinal] += durationMs
            return
        }
        monitoredMs += durationMs
        roomLevels[roomDb.toInt().coerceIn(0, MAX_DB)]++
        if (this.roomDb.size == minute && minute < MAX_MINUTES) this.roomDb += roomDb
    }

    /** Time that passed without any audio at all. */
    @Synchronized
    fun onGap(gap: Gap, durationMs: Long, nowMillis: Long) = onAudio(durationMs.toDouble(), nowMillis, 0f, gap)

    @Synchronized
    fun onSounds(sounds: List<Sound>, config: DetectionConfig) {
        if (traceStart == 0L) traceStart = sounds.firstOrNull()?.startMillis ?: return
        for (sound in sounds) {
            if (points.size >= MAX_POINTS) return
            points += TracePoint.of(sound, config)
        }
    }

    /** Continues a session that a killed process left behind. */
    @Synchronized
    fun restore(monitoredMinutes: Double, backgroundDb: Float?, trace: Trace?, gapMinutes: (Gap) -> Double = { 0.0 }) {
        monitoredMs += monitoredMinutes * 60_000.0
        for (gap in Gap.entries) gapMs[gap.ordinal] += gapMinutes(gap) * 60_000.0
        // The levels are gone, so the stored median stands in for all of them
        if (backgroundDb != null) {
            roomLevels[backgroundDb.toInt().coerceIn(0, MAX_DB)] += (monitoredMinutes * 60_000.0 / FRAME_MS).toInt()
        }
        if (trace != null && points.isEmpty()) {
            traceStart = trace.startMillis
            points += trace.points
            roomDb.clear()
            roomDb += trace.roomDb
        }
    }

    val monitoredMinutes: Double
        @Synchronized get() = monitoredMs / 60_000.0

    @Synchronized
    fun gapMinutes(gap: Gap): Double = gapMs[gap.ordinal] / 60_000.0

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
    fun trace(): Trace? = if (points.isEmpty() && roomDb.isEmpty()) null else Trace(traceStart, points.toList(), roomDb.toList())

    private companion object {
        const val FRAME_MS = 64.0 // 1024 samples at 16 kHz
        const val MAX_DB = 120
        const val MAX_POINTS = 60_000
        const val MAX_MINUTES = 24 * 60
    }
}
