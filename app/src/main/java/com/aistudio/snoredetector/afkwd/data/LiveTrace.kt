package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.LiveReading
import com.aistudio.snoredetector.afkwd.dsp.Sound

/** The loudest moment of a quarter of a second, and the level of the room at that time. */
data class LevelPoint(val timeMillis: Long, val db: Float, val roomDb: Float)

/** The last [LiveTraceRecorder.SECONDS] seconds of a running session, for the chart on the dashboard. */
class LiveTrace(val levels: List<LevelPoint> = emptyList(), val sounds: List<TracePoint> = emptyList()) {
    /** When the app did not listen in between. */
    val gaps: List<LongRange> = levels.zipWithNext { before, after -> before.timeMillis..after.timeMillis }.filter { it.last - it.first >= SessionGap.SHORTEST_MILLIS }
}

class LiveTraceRecorder {
    private val levels = ArrayDeque<LevelPoint>()

    /** The sounds themselves, because their repetitions still grow and they can still become snores. */
    private val sounds = ArrayDeque<Sound>()
    private var loudest = 0f
    private var stepStart = 0L

    fun add(reading: LiveReading, nowMillis: Long) {
        loudest = maxOf(loudest, reading.db)
        if (nowMillis - stepStart >= STEP_MILLIS) {
            levels += LevelPoint(nowMillis, loudest, reading.roomDb)
            loudest = 0f
            stepStart = nowMillis
        }
        reading.lastSound?.let { if (it !== sounds.lastOrNull()) sounds += it }
        val oldest = nowMillis - SECONDS * 1000L
        while (levels.isNotEmpty() && levels.first().timeMillis < oldest) levels.removeFirst()
        while (sounds.isNotEmpty() && sounds.first().endMillis < oldest) sounds.removeFirst()
    }

    fun snapshot(config: DetectionConfig) = LiveTrace(levels.toList(), sounds.map { TracePoint.of(it, config) })

    companion object {
        const val SECONDS = 120
        private const val STEP_MILLIS = 250L
    }
}
