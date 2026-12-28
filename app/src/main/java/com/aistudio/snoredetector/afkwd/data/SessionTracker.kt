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
    /** When the app did not listen, oldest first. */
    private val gaps = ArrayList<SessionGap>()

    /** Until when it is known what happened. */
    private var knownUntil = 0L

    /** Why there is no audio after that, as far as that is known. At first, the microphone has to be opened. */
    private var missing: Gap? = Gap.MICROPHONE
    private val roomLevels = IntArray(MAX_DB + 1)

    private var traceStart = 0L
    private val points = ArrayList<TracePoint>()

    /** The sounds of the last minutes, which can still change, see [SnoreMonitor.takeSounds]. */
    private val recent = ArrayDeque<Sound>()
    private var config = DetectionConfig()
    private val roomDb = ArrayList<Float>()

    /** The session begins at [millis], even if there is no audio for a while. */
    @Synchronized
    fun start(millis: Long) {
        if (knownUntil == 0L) knownUntil = millis
    }

    /**
     * @param roomDb level of the room without the sounds in it.
     * @param silentSince since when the microphone has given nothing but silence, or null if it works.
     */
    @Synchronized
    fun onAudio(durationMs: Double, nowMillis: Long, roomDb: Float, silentSince: Long? = null) {
        val start = nowMillis - durationMs.toLong()
        start(start)
        if (start - knownUntil >= SessionGap.SHORTEST_MILLIS) gaps.extend(knownUntil, start, missing ?: Gap.INTERRUPTED)
        if (silentSince != null) gaps.extend(silentSince, nowMillis, Gap.MICROPHONE)
        knownUntil = maxOf(knownUntil, nowMillis)
        missing = null

        if (traceStart == 0L) traceStart = nowMillis
        // Minutes without listening are filled, so that every entry stands for its minute
        val minute = ((nowMillis - traceStart) / Trace.ROOM_STEP_MILLIS).toInt()
        while (this.roomDb.size < minute.coerceAtMost(MAX_MINUTES)) {
            val begin = traceStart + this.roomDb.size * Trace.ROOM_STEP_MILLIS
            this.roomDb += Trace.gapValue(gaps.lastOrNull { it.startMillis <= begin }?.reason ?: Gap.MICROPHONE)
        }
        if (silentSince != null) return
        roomLevels[roomDb.toInt().coerceIn(0, MAX_DB)]++
        // The last one of a minute, because it is found from what came before
        if (this.roomDb.size == minute + 1) this.roomDb[minute] = roomDb else if (this.roomDb.size == minute && minute < MAX_MINUTES) this.roomDb += roomDb
    }

    /** From now on there is no audio because of [reason], until it comes again or the reason changes. */
    @Synchronized
    fun expectNoAudio(reason: Gap, nowMillis: Long) {
        if (reason != missing && nowMillis - knownUntil >= SessionGap.SHORTEST_MILLIS) {
            gaps.extend(knownUntil, nowMillis, missing ?: Gap.MICROPHONE)
            knownUntil = nowMillis
        }
        missing = reason
    }

    /** When the app did not listen from the start of the session until [until]. */
    @Synchronized
    fun gaps(until: Long): List<SessionGap> = ArrayList(gaps).apply {
        if (until - knownUntil >= SessionGap.SHORTEST_MILLIS) extend(knownUntil, until, missing ?: Gap.MICROPHONE)
    }

    /** Adds a gap, or makes the last one longer if there was nothing worth a section in between. */
    private fun MutableList<SessionGap>.extend(from: Long, until: Long, reason: Gap) {
        val last = lastOrNull()
        if (last != null && last.reason == reason && from - last.endMillis < SessionGap.SHORTEST_MILLIS) this[lastIndex] = last.copy(endMillis = maxOf(last.endMillis, until))
        else this += SessionGap(maxOf(from, last?.endMillis ?: from), until, reason)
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
        knownUntil = session.endTime
        missing = Gap.INTERRUPTED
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
        const val MAX_DB = 120
        const val MAX_POINTS = 60_000
        const val MAX_MINUTES = 24 * 60
    }
}
