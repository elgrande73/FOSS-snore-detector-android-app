package com.aistudio.snoredetector.afkwd.dsp

/** A sound with its values for the three criteria, while it is heard as well as from a stored night. */
interface HeardSound {
    val startMillis: Long
    val endMillis: Long

    /** Loudest moment above the background, in dB. */
    val loudness: Float

    /** How much it sounds like a snore, 0 to 100 percent, for the [Listener] in use. */
    val likeness: Float

    /** What speaks most against a snore. Null if nothing does, or if nobody knows. */
    val flaw: Rejection? get() = null

    /** How many such sounds follow each other, this one included, for the [Listener] in use. */
    val series: Int

    /** What the network says about it. Null if it has not listened. */
    val hearing: Hearing? get() = null

    /** The two criteria that say something about the sound itself. */
    fun isLikeSnore(config: DetectionConfig) = loudness >= config.minLoudness && likeness >= config.minLikeness
}

/**
 * Times in tenths of a second, because that is how a night is stored. So the same sounds are the same episodes
 * while they are heard and whenever somebody looks at that night again.
 */
private val HeardSound.begin: Long get() = startMillis / 100
private val HeardSound.end: Long get() = begin + (endMillis - startMillis) / 100

/** Two slow breaths, or one that made no sound in between. Without a snore for longer, there is a break. */
const val BREATH_SECONDS = 10

/** How far back an episode can begin before there are enough similar sounds. In real nights it was never more than a minute. */
const val LOOK_BACK_SECONDS = 80

/** After this time nothing can change any more: neither whether a sound is a snore, nor which episode it belongs to. */
const val DECIDED_SECONDS = 180

/**
 * The snoring in a night: every episode with its snores, oldest first. This is the only place that
 * knows what an episode is, see CONCEPT.md. Everything else works with the result.
 *
 * @receiver sounds in the order in which they began
 */
fun <T : HeardSound> List<T>.findEpisodes(config: DetectionConfig): List<List<T>> =
    findEpisodes(config.maxBreak, isLikeSnore = { it.isLikeSnore(config) }, isRepeated = { it.series >= config.minSeries })

/**
 * @param maxBreak for how many seconds no snore can come before the episode is over. Breathing pauses last
 *     24 seconds on average, and with 30 the snoring that they interrupt is still one episode. With less, the
 *     number of episodes grows quickly, with more it hardly changes. See ARCHITECTURE.md.
 * @param isRepeated only asked for sounds that are like a snore
 */
fun <T : HeardSound> List<T>.findEpisodes(maxBreak: Int, isLikeSnore: (T) -> Boolean, isRepeated: (T) -> Boolean): List<List<T>> {
    val sounds = filter(isLikeSnore)
    val episodes = ArrayList<MutableList<T>>()
    var next = 0 // behind the last snore of the last episode
    var first = 0
    while (first < sounds.size) {
        // Sounds that belong together, because each of them starts soon after the one before
        var last = first
        while (last + 1 < sounds.size && sounds[last + 1].begin - sounds[last].begin <= BREATH_SECONDS * 10) last++

        val repeated = (first..last).firstOrNull { isRepeated(sounds[it]) }
        if (repeated != null) {
            // Then all of them are snores, also those before and after
            val start = (first..repeated).first { sounds[repeated].begin - sounds[it].begin <= LOOK_BACK_SECONDS * 10 }
            val before = episodes.lastOrNull()
            if (before != null && sounds[start].begin - before.last().end < maxBreak * 10) before += sounds.subList(next, last + 1)
            else episodes += sounds.subList(start, last + 1).toMutableList()
            next = last + 1
        }
        first = last + 1
    }
    return episodes
}

/** Where no snore came for a while although the episode of these snores went on. The sound alone can't tell why. */
fun <T : HeardSound> List<T>.breaks(): List<LongRange> =
    zipWithNext { before, after -> before.endMillis..after.startMillis }.filter { it.last - it.first >= BREATH_SECONDS * 1000L }
