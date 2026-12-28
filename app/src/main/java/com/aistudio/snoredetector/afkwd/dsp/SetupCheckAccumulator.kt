package com.aistudio.snoredetector.afkwd.dsp

/** The three criteria, in the order in which Settings lists them. */
enum class Criterion { LOUDNESS, LIKENESS, REPETITION }

data class CriterionResult(val criterion: Criterion, val measured: Float, val threshold: Float) {
    val isMet get() = measured >= threshold

    /** How far the measured value got on its way to the threshold, 0 to 1. */
    val fulfillment: Float get() = if (threshold <= 0f) 1f else (measured / threshold).coerceIn(0f, 1f)
}

enum class SetupVerdict {
    /** Every sample was zero: the input is muted, blocked or not delivering audio. */
    NO_SIGNAL,

    /** Nothing rose above the background. */
    NO_TEST_SOUND,
    DETECTED,
    NOT_DETECTED
}

data class SetupCheckReport(
    /** Level of the room, in dB. */
    val roomDb: Float,
    val verdict: SetupVerdict,
    /** How the test sounds did. Empty if there were none. */
    val criteria: List<CriterionResult> = emptyList(),
    /** What stopped most of the test sounds from counting. */
    val rejection: Rejection? = null,
    /** Media was playing with "Pause while media plays" on, so detection was paused. */
    val pausedForMedia: Boolean = false,
    /** Settings that would have counted the test sounds, if only one criterion stood in the way. */
    val suggestion: DetectionConfig? = null
)

/**
 * Runs the audio of a setup check through [SnoreMonitor], exactly like monitoring does, and turns
 * the result into a [SetupCheckReport]. Holds no Android state, so a check can be replayed in a test.
 */
class SetupCheckAccumulator(private val config: DetectionConfig, hiss: MicrophoneHiss = MicrophoneHiss()) {
    private val monitor = SnoreMonitor(config, keepsAudio = false, hiss = hiss)
    private val sounds = ArrayList<Sound>()
    private var samplesSeen = 0L
    private var hasSignal = false
    private var pausedForMedia = false

    val elapsedSeconds: Float get() = samplesSeen.toFloat() / SpectrumAnalyzer.SAMPLE_RATE

    /** Sounds that were loud enough so far. */
    var soundsHeard = 0
        private set
    private var lastSound: Sound? = null

    fun add(samples: ShortArray, count: Int, mediaPlaying: Boolean = false) {
        samplesSeen += count
        hasSignal = hasSignal || (0 until count).any { samples[it].toInt() != 0 }
        val isPaused = mediaPlaying && config.ignoreDuringMediaPlayback
        pausedForMedia = pausedForMedia || isPaused
        monitor.process(samples, count, samplesSeen * 1000 / SpectrumAnalyzer.SAMPLE_RATE, isPaused)
        sounds += monitor.takeSettled()
        val last = monitor.reading.lastSound
        if (last !== lastSound) {
            lastSound = last
            if (last != null && last.loudness >= config.minLoudness) soundsHeard++
        }
    }

    fun report(): SetupCheckReport {
        monitor.takeEpisodes(all = true)
        sounds += monitor.takeSettled()
        val roomDb = monitor.reading.roomDb
        if (!hasSignal || sounds.isEmpty()) {
            val verdict = if (hasSignal) SetupVerdict.NO_TEST_SOUND else SetupVerdict.NO_SIGNAL
            return SetupCheckReport(roomDb, verdict, pausedForMedia = pausedForMedia)
        }

        val snores = sounds.filter { it.isSnore }
        // The loudest sounds are the test: a creak in between says nothing about the snores
        val tested = snores.ifEmpty { sounds.sortedByDescending { it.loudness }.take(TEST_SOUNDS) }
        val criteria = listOf(
            CriterionResult(Criterion.LOUDNESS, median(tested.map { it.loudness }), config.minLoudness),
            CriterionResult(Criterion.LIKENESS, median(tested.map { it.likeness }), config.minLikeness),
            CriterionResult(Criterion.REPETITION, tested.maxOf { it.series }.toFloat(), config.minSeries.toFloat())
        )
        return SetupCheckReport(
            roomDb = roomDb,
            verdict = if (snores.isEmpty()) SetupVerdict.NOT_DETECTED else SetupVerdict.DETECTED,
            criteria = criteria,
            rejection = tested.mapNotNull { it.rejection(config) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key,
            pausedForMedia = pausedForMedia,
            suggestion = if (snores.isEmpty() && !pausedForMedia) suggest(criteria, tested) else null
        )
    }

    /** Eases the one criterion that failed just enough, if that makes a test sound count. */
    private fun suggest(criteria: List<CriterionResult>, tested: List<Sound>): DetectionConfig? {
        val failed = criteria.singleOrNull { !it.isMet } ?: return null
        val eased = when (failed.criterion) {
            // Sounds below the lowest threshold are never looked at
            Criterion.LOUDNESS -> config.copy(minLoudness = maxOf(SoundSplitter.START_DB, failed.measured - 1f))
            Criterion.LIKENESS -> config.copy(minLikeness = (failed.measured * MARGIN / 5).toInt() * 5f)
            Criterion.REPETITION -> config.copy(minSeries = failed.measured.toInt())
        }
        val isSensible = eased.minLikeness >= MIN_SUGGESTED_LIKENESS && eased.minSeries >= MIN_SUGGESTED_SERIES
        return eased.takeIf { isSensible && tested.any { it.meets(eased) } }
    }

    private fun median(values: List<Float>) = values.sorted()[values.size / 2]

    private companion object {
        const val TEST_SOUNDS = 5

        /** Leaves room below the test sounds, because real snores vary from breath to breath. */
        const val MARGIN = 0.9f

        // Below these, most other sounds would count too
        const val MIN_SUGGESTED_LIKENESS = 35f
        const val MIN_SUGGESTED_SERIES = 2
    }
}
