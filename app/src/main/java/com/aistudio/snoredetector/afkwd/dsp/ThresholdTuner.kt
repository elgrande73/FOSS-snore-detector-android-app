package com.aistudio.snoredetector.afkwd.dsp

/** Settings that fit the user's reviewed sounds better, and how much better. */
data class TuningSuggestion(
    val config: DetectionConfig,
    val snores: Int,
    val snoresCaughtBefore: Int,
    val snoresCaughtAfter: Int,
    val otherSounds: Int,
    val otherSoundsRejectedAfter: Int
)

/** Whether a sound with these averages meets every active threshold. */
fun SoundFeatures.meets(config: DetectionConfig): Boolean =
    db >= config.rmsDbThreshold &&
        (!config.useZcr || zcr <= config.zcrThreshold) &&
        (!config.useBandEnergy || bandEnergy >= config.bandEnergyThreshold) &&
        (!config.useLowFreqRatio || lowFreqRatio >= config.lowFreqRatioThreshold)

/**
 * Looks for thresholds that let the sounds marked as snoring through while still rejecting the ones
 * marked as something else.
 *
 * Only loosens the criteria a near miss can fail. It works on averages over a whole sound, while the
 * detector judges 64 ms frames, so the result is an estimate and is only ever offered, not applied.
 */
object ThresholdTuner {
    /** Fewer marked snores than this say more about those sounds than about the bedroom. */
    const val MIN_MARKED_SNORES = 3

    // The ranges of the sliders in Settings
    val ZCR_RANGE = 0.05f..0.35f
    val BAND_ENERGY_RANGE = 0.005f..0.04f
    val LOW_FREQ_RANGE = 0.10f..0.90f

    /**
     * How far a suggestion goes down for microphones that pick up deep sound. Near misses don't say
     * which microphone heard them, and ones from a headset would make the others far too lenient.
     */
    const val MIN_LOW_FREQ_STANDARD = 0.40f

    private const val MARGIN = 0.05f
    private const val MAX_STEPS = 12

    /** @param snores marked near misses plus logged snores. @param others marked as not snoring.
     * @param minLowFreq lowest low-frequency ratio to suggest. */
    fun suggest(
        current: DetectionConfig,
        markedSnores: List<SoundFeatures>,
        loggedSnores: List<SoundFeatures>,
        others: List<SoundFeatures>,
        minLowFreq: Float = MIN_LOW_FREQ_STANDARD
    ): TuningSuggestion? {
        if (markedSnores.size < MIN_MARKED_SNORES) return null

        val zcrSteps = steps(current.useZcr, current.zcrThreshold, markedSnores.map { it.zcr * (1 + MARGIN) }) {
            it.coerceIn(ZCR_RANGE).takeIf { v -> v > current.zcrThreshold }
        }
        val bandSteps = steps(current.useBandEnergy, current.bandEnergyThreshold, markedSnores.map { it.bandEnergy * (1 - MARGIN) }) {
            it.coerceIn(BAND_ENERGY_RANGE).takeIf { v -> v < current.bandEnergyThreshold }
        }
        val lowSteps = steps(current.useLowFreqRatio, current.lowFreqRatioThreshold, markedSnores.map { it.lowFreqRatio * (1 - MARGIN) }) {
            it.coerceIn(minLowFreq..LOW_FREQ_RANGE.endInclusive).takeIf { v -> v < current.lowFreqRatioThreshold }
        }

        var best = current
        var bestScore = score(current, markedSnores, others)
        for (zcr in zcrSteps) for (band in bandSteps) for (low in lowSteps) {
            val candidate = current.copy(zcrThreshold = zcr, bandEnergyThreshold = band, lowFreqRatioThreshold = low)
            // Steps go from strict to loose, so on a tie the settings closer to the current ones win
            val score = score(candidate, markedSnores, others)
            if (score > bestScore + 1e-9) {
                best = candidate
                bestScore = score
            }
        }
        if (best == current) return null

        val snores = markedSnores + loggedSnores
        return TuningSuggestion(
            config = best,
            snores = snores.size,
            snoresCaughtBefore = snores.count { it.meets(current) },
            snoresCaughtAfter = snores.count { it.meets(best) },
            otherSounds = others.size,
            otherSoundsRejectedAfter = others.count { !it.meets(best) }
        )
    }

    private fun score(config: DetectionConfig, snores: List<SoundFeatures>, others: List<SoundFeatures>): Double {
        val caught = snores.count { it.meets(config) }.toDouble() / snores.size
        val rejected = if (others.isEmpty()) 1.0 else others.count { !it.meets(config) }.toDouble() / others.size
        return caught + rejected
    }

    /** The current value, then at most [MAX_STEPS] looser ones taken from the marked sounds. */
    private fun steps(enabled: Boolean, current: Float, values: List<Float>, loosened: (Float) -> Float?): List<Float> {
        if (!enabled) return listOf(current)
        val looser = values.mapNotNull(loosened).distinct().sortedBy { kotlin.math.abs(it - current) }
        val picked = if (looser.size <= MAX_STEPS) looser else {
            (0 until MAX_STEPS).map { looser[it * (looser.size - 1) / (MAX_STEPS - 1)] }
        }
        return listOf(current) + picked
    }
}
