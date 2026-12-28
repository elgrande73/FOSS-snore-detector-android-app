package com.aistudio.snoredetector.afkwd.dsp

/** The values of the three criteria for one sound. */
data class SoundValues(val loudness: Float, val likeness: Float, val series: Int) {
    fun meets(config: DetectionConfig) =
        loudness >= config.minLoudness && likeness >= config.minLikeness && series >= config.minSeries
}

/** Settings that fit the user's reviewed sounds better, and how much better. */
data class TuningSuggestion(
    val config: DetectionConfig,
    val snores: Int,
    val snoresFound: Int,
    val others: Int,
    val othersFound: Int
)

/**
 * Looks for settings that let the sounds marked as snoring through while still rejecting the ones
 * marked as something else. It only eases the criteria, because all of these sounds were rejected.
 */
object ThresholdTuner {
    /** Fewer marked snores than this say more about those sounds than about the bedroom. */
    const val MIN_MARKED_SNORES = 3

    fun suggest(current: DetectionConfig, snores: List<SoundValues>, others: List<SoundValues>): TuningSuggestion? {
        if (snores.size < MIN_MARKED_SNORES) return null

        // From strict to loose, so that on a tie the settings closer to the current ones win
        val likeness = listOf(current.minLikeness) + (55 downTo 25 step 5).map { it.toFloat() }.filter { it < current.minLikeness }
        // A single sound says too little, so two in a row are the least
        val series = (current.minSeries downTo minOf(2, current.minSeries)).toList()
        val candidates = series.flatMap { s -> likeness.map { current.copy(minLikeness = it, minSeries = s) } }

        val best = candidates.maxBy { score(it, snores, others) }
        if (score(best, snores, others) <= score(current, snores, others)) return null
        return TuningSuggestion(best, snores.size, snores.count { it.meets(best) }, others.size, others.count { it.meets(best) })
    }

    /** One point for finding every snore, one for rejecting everything else, and a little for changing less. */
    private fun score(config: DetectionConfig, snores: List<SoundValues>, others: List<SoundValues>): Double {
        val found = snores.count { it.meets(config) }.toDouble() / snores.size
        val rejected = if (others.isEmpty()) 1.0 else others.count { !it.meets(config) }.toDouble() / others.size
        return found + rejected + config.minLikeness * 1e-4 + config.minSeries * 1e-3
    }
}
