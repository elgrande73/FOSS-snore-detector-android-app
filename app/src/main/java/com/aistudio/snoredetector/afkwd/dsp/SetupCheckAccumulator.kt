package com.aistudio.snoredetector.afkwd.dsp

/** The three criteria, in the order in which Settings lists them. */
enum class Criterion { LOUDNESS, LIKENESS, REPETITION }

data class CriterionResult(val criterion: Criterion, val measured: Float, val threshold: Float) {
    val isMet get() = measured >= threshold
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
    /** Settings that would have counted the test sounds, if only one criterion stood in the way. */
    val suggestion: DetectionConfig? = null
)

/**
 * What was heard during a setup check. As in a night that is over, the sounds stay the same, and the settings
 * decide what they are worth.
 */
class SetupCheck(private val roomDb: Float, private val hasSignal: Boolean, private val sounds: List<Sound>) {
    fun report(config: DetectionConfig): SetupCheckReport {
        if (!hasSignal || sounds.isEmpty()) {
            val verdict = if (hasSignal) SetupVerdict.NO_TEST_SOUND else SetupVerdict.NO_SIGNAL
            return SetupCheckReport(roomDb, verdict)
        }

        for (sound in sounds) sound.listener = config.listener
        val snores = sounds.findEpisodes(config).flatten()
        // The loudest sounds are the test: a creak in between says nothing about the snores
        val tested = snores.ifEmpty { sounds.sortedByDescending { it.loudness }.take(TEST_SOUNDS) }
        val criteria = listOf(
            CriterionResult(Criterion.LOUDNESS, median(tested.map { it.loudness }), config.minLoudness),
            CriterionResult(Criterion.LIKENESS, median(tested.map { it.likeness }), config.minLikeness),
            CriterionResult(Criterion.REPETITION, tested.maxOf { it.series }.toFloat(), config.minSeries.toFloat())
        )
        if (snores.isNotEmpty()) return SetupCheckReport(roomDb, SetupVerdict.DETECTED, criteria)
        return SetupCheckReport(
            roomDb = roomDb,
            verdict = SetupVerdict.NOT_DETECTED,
            criteria = criteria,
            rejection = tested.map { it.missing(config) ?: Rejection.NOT_REPEATED }.groupingBy { it }.eachCount().maxBy { it.value }.key,
            suggestion = suggest(criteria, config)
        )
    }

    /** Eases the one criterion that failed just enough, if that makes a test sound count. */
    private fun suggest(criteria: List<CriterionResult>, config: DetectionConfig): DetectionConfig? {
        val failed = criteria.singleOrNull { !it.isMet } ?: return null
        val eased = when (failed.criterion) {
            // Sounds below the lowest threshold are never looked at
            Criterion.LOUDNESS -> config.copy(minLoudness = maxOf(SoundSplitter.START_DB, failed.measured - 1f))
            Criterion.LIKENESS -> config.copy(minLikeness = (failed.measured * MARGIN / 5).toInt() * 5f)
            Criterion.REPETITION -> config.copy(minSeries = failed.measured.toInt())
        }
        val isSensible = eased.minLikeness >= MIN_SUGGESTED_LIKENESS && eased.minSeries >= MIN_SUGGESTED_SERIES
        return eased.takeIf { isSensible && sounds.findEpisodes(it).isNotEmpty() }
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

/**
 * Runs the audio of a setup check through [SnoreMonitor], exactly like monitoring does. Holds no Android state, so a
 * check can be replayed in a test.
 *
 * @param minLoudness from which loudness on a sound is reported as heard while the check goes on
 * @param ear the network, if there is one on this phone
 */
class SetupCheckAccumulator(private val minLoudness: Float, hiss: MicrophoneHiss = MicrophoneHiss(), ear: Ear? = null) {
    private val monitor = SnoreMonitor(recordsEpisodes = false, hiss = hiss, ear = ear)
    private val sounds = ArrayList<Sound>()
    private var samplesSeen = 0L
    private var hasSignal = false

    val elapsedSeconds: Float get() = samplesSeen.toFloat() / SpectrumAnalyzer.SAMPLE_RATE

    /** Sounds that were loud enough so far. */
    val soundsHeard: Int get() = sounds.count { it.loudness >= minLoudness }

    fun add(samples: ShortArray, count: Int) {
        samplesSeen += count
        hasSignal = hasSignal || (0 until count).any { samples[it].toInt() != 0 }
        monitor.process(samples, count, samplesSeen * 1000 / SpectrumAnalyzer.SAMPLE_RATE)
        sounds += monitor.takeSounds()
    }

    fun finish(): SetupCheck {
        // The network may still have to answer
        monitor.takeEpisodes(all = true)
        sounds += monitor.takeSounds()
        return SetupCheck(monitor.reading.roomDb, hasSignal, sounds)
    }
}
