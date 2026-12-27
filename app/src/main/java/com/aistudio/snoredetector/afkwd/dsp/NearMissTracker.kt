package com.aistudio.snoredetector.afkwd.dsp

/** The four measured values that the detection thresholds are compared with. */
data class SoundFeatures(val db: Float, val zcr: Float, val bandEnergy: Float, val lowFreqRatio: Float)

/** A loud sound that the detector rejected, with its averages and its first seconds of audio. */
class NearMissCandidate(
    val startMillis: Long,
    val durationSeconds: Double,
    val features: SoundFeatures,
    val frames: List<ShortArray>
)

/**
 * Finds sounds that met the volume threshold for long enough but were not logged as snoring.
 *
 * It uses the detector's own rules (a 2.5 s gap ends an event, then the minimum duration applies), so
 * a sound is either a logged snore or a candidate here, never both. A noise that never stops, such as
 * a fan above the volume threshold, is reported once and then ignored until it goes quiet.
 */
class NearMissTracker {
    private var active = false
    private var reported = false
    private var startMillis = 0L
    private var lastLoudMillis = 0L
    private var snoreRunStart = 0L
    private var snoreRunLast = 0L
    private var loggedAsSnore = false
    private var count = 0
    private var sumDb = 0.0
    private var sumZcr = 0.0
    private var sumBand = 0.0
    private var sumLow = 0.0
    private val frames = ArrayList<ShortArray>()

    /** Returns a candidate when one has just ended. [samples] must not be modified afterwards. */
    fun onFrame(nowMillis: Long, samples: ShortArray, result: AnalysisResult, minDurationSeconds: Float): NearMissCandidate? {
        if (!result.rmsThresholdMet) {
            if (!active) return null
            if (nowMillis - lastLoudMillis < EVENT_GAP_MS) {
                keep(samples)
                return null
            }
            return finish(minDurationSeconds).also { reset() }
        }

        if (!active) {
            active = true
            startMillis = nowMillis
        }
        lastLoudMillis = nowMillis
        if (reported) return null

        if (result.isSnoring) {
            if (snoreRunLast == 0L || nowMillis - snoreRunLast >= EVENT_GAP_MS) snoreRunStart = nowMillis
            snoreRunLast = nowMillis
            if ((snoreRunLast - snoreRunStart) / 1000.0 >= minDurationSeconds) loggedAsSnore = true
        }
        count++
        sumDb += result.db
        sumZcr += result.zcr
        sumBand += result.bandEnergy
        sumLow += result.lowFreqEnergyRatio
        keep(samples)

        if (nowMillis - startMillis >= MAX_EVENT_MS) {
            return finish(minDurationSeconds).also {
                reported = true
                frames.clear()
            }
        }
        return null
    }

    /** Forgets the sound in progress, for example when media playback starts. */
    fun reset() {
        active = false
        reported = false
        loggedAsSnore = false
        snoreRunLast = 0L
        count = 0
        sumDb = 0.0
        sumZcr = 0.0
        sumBand = 0.0
        sumLow = 0.0
        frames.clear()
    }

    private fun keep(samples: ShortArray) {
        if (!reported && frames.size < MAX_CLIP_FRAMES) frames.add(samples)
    }

    private fun finish(minDurationSeconds: Float): NearMissCandidate? {
        val seconds = (lastLoudMillis - startMillis) / 1000.0
        if (reported || loggedAsSnore || count == 0 || seconds < minDurationSeconds) return null
        return NearMissCandidate(
            startMillis = startMillis,
            durationSeconds = seconds,
            features = SoundFeatures(
                db = (sumDb / count).toFloat(),
                zcr = (sumZcr / count).toFloat(),
                bandEnergy = (sumBand / count).toFloat(),
                lowFreqRatio = (sumLow / count).toFloat()
            ),
            frames = ArrayList(frames)
        )
    }

    private companion object {
        const val EVENT_GAP_MS = 2500L
        const val MAX_EVENT_MS = 60_000L
        const val MAX_CLIP_FRAMES = 187 // ~12 s, the same as snore clips
    }
}
