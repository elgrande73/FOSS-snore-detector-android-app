package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.pow

/**
 * Snores that follow each other, oldest first, until none came for [SnoreMonitor.EPISODE_PAUSE_SECONDS]
 * seconds: one entry in the history.
 */
class SnoreEpisode(
    val snores: List<Sound>,
    /** See [MicrophoneHiss.correction]. */
    correction: Float
) {
    val startMillis = snores.first().startMillis

    /** From the first snore to the end of the last one. */
    val seconds = (snores.last().endMillis - startMillis) / 1000.0
    val snoringSeconds = snores.snoringMillis({ it.startMillis }, { it.endMillis }) / 1000.0
    val loudest: Sound = snores.maxBy { it.loudestLevel }

    /** Average level of the snores without the pauses between them. */
    val averageDb = LevelScale.toDecibels(
        decibels((snores.sumOf { it.seconds * 10.0.pow(it.averageLevel / 10.0) } / snores.sumOf { it.seconds.toDouble() }).toFloat()),
        correction
    )
    val loudestDb = LevelScale.toDecibels(loudest.loudestLevel, correction)
    val loudness = snores.map { it.loudness }.average().toFloat()
    val likeness = snores.map { it.likeness }.average().toFloat()
}

/** What is known about an episode by now. An episode is reported with its first snore and again as it goes on. */
class EpisodeUpdate(
    /** Tells the episodes of a session apart. */
    val number: Int,
    val episode: SnoreEpisode,
    val isNew: Boolean,
    /** Nothing can change any more. */
    val isFinished: Boolean,
    /** Numbers of episodes reported before that turned out to belong to this one. Their sound is in [audio]. */
    val absorbed: List<Int>,
    /** What its recording goes on with. Null if there is nothing new, or recordings are off. */
    val audio: SoundPiece?,
    /** Whether [audio] takes the place of what came before, because it is stronger. */
    val replacesAudio: Boolean = false
)

/** Splits snores, oldest first, wherever there is a pause of [pauseMillis] or more. */
fun <T> List<T>.groupIntoEpisodes(
    startMillis: (T) -> Long,
    endMillis: (T) -> Long,
    pauseMillis: Long = SnoreMonitor.EPISODE_PAUSE_SECONDS * 1000L
): List<List<T>> {
    val episodes = ArrayList<MutableList<T>>()
    for (snore in this) {
        val current = episodes.lastOrNull()
        val isNew = current == null || startMillis(snore) - endMillis(current.last()) >= pauseMillis
        if (isNew) episodes += mutableListOf(snore) else current!! += snore
    }
    return episodes
}

/** How long the snoring went on, without the pauses that are longer than those between two breaths. */
fun <T> List<T>.snoringMillis(startMillis: (T) -> Long, endMillis: (T) -> Long): Long =
    groupIntoEpisodes(startMillis, endMillis, SnoreMonitor.BREATH_PAUSE_SECONDS * 1000L).sumOf { endMillis(it.last()) - startMillis(it.first()) }

/** What stopped a sound from counting as a snore. */
enum class Rejection { TOO_QUIET, UNSTEADY, VOICE, LENGTH, BREATHING, NOT_REPEATED }

/** Why [this] did not count as a snore, or null if it did. */
fun Sound.rejection(config: DetectionConfig): Rejection? = if (isSnore) null else missing(config) ?: Rejection.NOT_REPEATED

/** Which criterion [this] misses with these settings, or null if it meets them all. */
fun Sound.missing(config: DetectionConfig): Rejection? = when {
    loudness < config.minLoudness -> Rejection.TOO_QUIET
    likeness < config.minLikeness -> deductions.largest()
    series < config.minSeries -> Rejection.NOT_REPEATED
    else -> null
}

private fun Deductions.largest(): Rejection = listOf(
    unsteady to Rejection.UNSTEADY, voice to Rejection.VOICE, length to Rejection.LENGTH, breathing to Rejection.BREATHING
).maxBy { it.first }.second

/** The state of the room at this moment, for the dashboard. */
data class LiveReading(
    val timeMillis: Long,
    val db: Float,
    val roomDb: Float,
    /** How far the sound is above the room at this moment, in dB. */
    val aboveRoom: Float,
    /** The last sound that ended. */
    val lastSound: Sound?,
    val isSnoring: Boolean
)

/**
 * Follows a recording and groups the snores that [SnoreDetector] finds into episodes.
 * Knows nothing about Android, so recordings can be run through it in a test.
 *
 * The recording of an episode has everything from its first to its last snore, whatever interrupts
 * them. Whoever listens would also miss snores right before and after that did not count. So it goes
 * on as long as there are sounds that were like a snore, with pauses as in an episode, and includes
 * whatever else was loud within the next breath: a snore can hide in the end of a sentence.
 *
 * It can also be limited to the strongest seconds of each episode.
 */
class SnoreMonitor(
    config: DetectionConfig = DetectionConfig(),
    recordedSeconds: Int = WHOLE_EPISODE,
    /** What is known about the microphone from earlier sessions. */
    private val hiss: MicrophoneHiss = MicrophoneHiss()
) {
    private val detector = SnoreDetector(config, hiss)
    private var history = if (recordedSeconds > 0) AudioHistory() else null

    /** How much of an episode to hand over: [WHOLE_EPISODE], its strongest seconds, or 0 for nothing. */
    var recordedSeconds: Int = recordedSeconds
        set(value) {
            if (value != field) {
                history = if (value > 0) AudioHistory() else null
                recorded = 0L
                // Half a recording with a hole in it would mislead
                open.forEach { it.isRecorded = false }
            }
            field = value
        }

    /** Episodes that can still grow, oldest first. */
    private val open = ArrayList<OpenEpisode>()
    private var episodes = 0

    /** The last sounds, whether they count or not. */
    private val sounds = ArrayDeque<Sound>()

    /** Where the last recording ends in [history], so that nothing is in two of them. */
    private var recorded = 0L
    private var checkedMillis = 0L
    private var now = 0L
    private var isPaused = false

    var config: DetectionConfig
        get() = detector.config
        set(value) {
            detector.config = value
        }

    val reading: LiveReading
        get() = LiveReading(
            now, LevelScale.toDecibels(detector.level, hiss.correction), LevelScale.toDecibels(detector.roomLevel, hiss.correction),
            detector.aboveRoom, detector.lastSound,
            isSnoring = open.isNotEmpty() && now - open.last().endMillis < BREATH_MILLIS
        )

    /**
     * Takes in the next [count] samples; [endMillis] is when the last of them was recorded.
     * @param isPaused only follow the level and ignore every sound, for example while media plays.
     * @return snores that were confirmed just now, with the earlier ones of their series.
     */
    fun process(samples: ShortArray, count: Int, endMillis: Long, isPaused: Boolean = false): List<Sound> {
        now = endMillis
        history?.add(samples, count, endMillis)
        if (isPaused && !this.isPaused) detector.finish()
        this.isPaused = isPaused
        detector.process(samples, count, endMillis, isPaused)
        detector.lastSound?.takeIf { it !== sounds.lastOrNull() }?.let { sounds += it }
        while (sounds.size > 1 && now - sounds.first().endMillis > AudioHistory.SECONDS * 1000L) sounds.removeFirst()
        val snores = detector.takeSnores()
        snores.groupIntoEpisodes({ it.startMillis }, { it.endMillis }).forEach(::addToEpisode)
        return snores
    }

    private fun addToEpisode(snores: List<Sound>) {
        // Usually one or none. More if a series is confirmed that fills the pause between them
        val near = open.filter { snores.first().startMillis - it.endMillis < PAUSE_MILLIS && it.startMillis - snores.last().endMillis < PAUSE_MILLIS }
        val episode = near.firstOrNull() ?: OpenEpisode(++episodes).also { open += it }
        for (other in near.drop(1)) {
            open -= other
            episode.snores += other.snores
            episode.absorbed += other.absorbed
            if (!other.isNew) episode.absorbed += other.number
        }
        episode.snores += snores
        episode.snores.sortBy { it.startMillis }
        checkedMillis = 0L
    }

    /** Sounds that can't change any more, for drawing the session. */
    fun takeSettled(): List<Sound> = detector.takeSettled()

    /**
     * News about the episodes: a new one at once, one that goes on every [UPDATE_MILLIS], and one that
     * is over a last time. With [all], everything is over.
     */
    fun takeEpisodes(all: Boolean = false): List<EpisodeUpdate> {
        if (all) detector.finish()
        // Most calls come between two snores, when there is nothing to tell
        if (open.isEmpty() || (!all && now - checkedMillis < CHECK_MILLIS)) return emptyList()
        checkedMillis = now
        // The newest first, because it decides where the recording of the one before it ends
        return open.reversed().mapNotNull { episode ->
            val isFinished = all || isOver(episode)
            val hasNews = episode.snores.size != episode.reportedSnores && (episode.isNew || now - episode.reportedMillis >= UPDATE_MILLIS)
            if (!isFinished && !hasNews) null
            else if (recordedSeconds == WHOLE_EPISODE) report(episode, isFinished, nextPiece(episode, isEnd = all))
            else report(episode, isFinished, strongestPiece(episode), replacesAudio = !episode.isNew)
        }.also { updates -> open.removeAll { episode -> updates.any { it.isFinished && it.number == episode.number } } }
    }

    private fun report(episode: OpenEpisode, isFinished: Boolean, audio: SoundPiece?, replacesAudio: Boolean = false): EpisodeUpdate {
        val update = EpisodeUpdate(
            episode.number, SnoreEpisode(episode.snores.toList(), hiss.correction), episode.isNew, isFinished, episode.absorbed.toList(), audio, replacesAudio
        )
        episode.absorbed.clear()
        episode.reportedSnores = episode.snores.size
        episode.reportedMillis = now
        return update
    }

    private fun isOver(episode: OpenEpisode): Boolean {
        // From here on no snore can be confirmed that would still belong to the episode
        val wait = PAUSE_MILLIS + SnoreDetector.NEXT_SECONDS * config.minSeries * 1000L + 11_000L
        val passed = now - episode.endMillis
        // Its recording ends with sounds that are not decided yet. Not for longer than the history reaches back
        return passed >= wait + PAUSE_MILLIS || passed >= wait && likelySoundsAfter(episode).all { SnoreDetector.isSettled(it, now) }
    }

    /** The sound that goes on where the recording of [episode] ended last time, or with which it begins. */
    private fun nextPiece(episode: OpenEpisode, isEnd: Boolean): SoundPiece? {
        val history = history ?: return null
        if (!episode.isRecorded) return null
        val from = episode.recorded ?: maxOf(history.position(startWithNeighbours(episode)), recorded)
        val next = open.firstOrNull { it.number > episode.number }?.recordingStart ?: Long.MAX_VALUE
        val piece = history.cut(from, minOf(history.position(endWithNeighbours(episode, isEnd)), next))
        if (episode.recordingStart == null) episode.recordingStart = piece.end - piece.samples.size
        episode.recorded = piece.end
        recorded = maxOf(recorded, piece.end)
        return piece.takeIf { it.samples.isNotEmpty() }
    }

    /** The seconds with the most snoring, if they are stronger than those handed over before. */
    private fun strongestPiece(episode: OpenEpisode): SoundPiece? {
        val history = history ?: return null
        if (!episode.isRecorded) return null
        val recent = episode.snores.filter { now - it.startMillis < (AudioHistory.SECONDS - 1) * 1000L }
        val best = recent.map { first ->
            val start = first.startMillis - LEAD_MILLIS
            val range = start..minOf(start + recordedSeconds * 1000L, episode.endMillis + MARGIN_MILLIS, now)
            range to recent.sumOf { snore -> (minOf(snore.endMillis, range.last) - maxOf(snore.startMillis, range.first)).coerceAtLeast(0) * 10.0.pow(snore.averageLevel / 10.0) }
        }.maxWithOrNull(compareBy({ it.second }, { it.first.last })) ?: return null
        val (range, strength) = best
        // The first one is handed over before it is complete
        val isLonger = range.first == episode.strongest?.first && range.last > episode.strongest!!.last
        if (strength <= episode.strength * 1.02 && !isLonger) return null
        episode.strongest = range
        episode.strength = strength
        return history.cut(history.position(range.first), history.position(range.last)).takeIf { it.samples.isNotEmpty() }
    }

    private val loudSounds get() = sounds.filter { it.loudness >= config.minLoudness }
    private val Sound.isLikely get() = likeness >= config.minLikeness

    private fun startWithNeighbours(episode: OpenEpisode): Long {
        val before = open.filter { it.number < episode.number }.maxOfOrNull { it.endMillis } ?: Long.MIN_VALUE
        val earlier = loudSounds.filter { it.startMillis in before until episode.startMillis }
        val start = earlier.filter { it.isLikely }.asReversed().fold(episode.startMillis) { start, sound -> if (start - sound.endMillis < PAUSE_MILLIS) sound.startMillis else start }
        val hidden = earlier.firstOrNull { it.endMillis > start - BREATH_MILLIS }?.startMillis ?: start
        return minOf(start, hidden) - MARGIN_MILLIS
    }

    private fun endWithNeighbours(episode: OpenEpisode, isEnd: Boolean): Long {
        // What can still turn out to be a snore may belong to the next episode
        val end = likelySoundsAfter(episode).lastOrNull { isEnd || SnoreDetector.isSettled(it, now) }?.endMillis ?: episode.endMillis
        val hidden = loudSounds.lastOrNull { !it.isLikely && it.startMillis < end + BREATH_MILLIS }?.endMillis ?: end
        return maxOf(end, hidden) + MARGIN_MILLIS
    }

    /** Each of them less than a pause after the one before. */
    private fun likelySoundsAfter(episode: OpenEpisode): List<Sound> {
        var end = episode.endMillis
        return loudSounds.filter { it.isLikely && it.startMillis >= episode.endMillis }.takeWhile { sound -> (sound.startMillis - end < PAUSE_MILLIS).also { end = sound.endMillis } }
    }

    private class OpenEpisode(val number: Int) {
        val snores = ArrayList<Sound>()
        val startMillis get() = snores.first().startMillis
        val endMillis get() = snores.last().endMillis

        val absorbed = ArrayList<Int>()
        var reportedSnores = 0
        var reportedMillis = 0L
        val isNew get() = reportedSnores == 0

        // Positions in the history: where its recording begins, and where it goes on
        var isRecorded = true
        var recordingStart: Long? = null
        var recorded: Long? = null

        /** With only the strongest seconds: which ones these are, and how strong. */
        var strongest: LongRange? = null
        var strength = 0.0
    }

    companion object {
        /**
         * An episode is over when no snore came for this long. Breathing pauses last 24 seconds on
         * average, and snoring that they interrupt is still one episode. With less than half a minute
         * the number of episodes grows quickly, with more it hardly changes. See ARCHITECTURE.md.
         */
        const val EPISODE_PAUSE_SECONDS = 30
        private const val PAUSE_MILLIS = EPISODE_PAUSE_SECONDS * 1000L

        /** Longer pauses don't count as time spent snoring. */
        const val BREATH_PAUSE_SECONDS = SnoreDetector.NEXT_SECONDS
        private const val BREATH_MILLIS = BREATH_PAUSE_SECONDS * 1000L

        private const val CHECK_MILLIS = 1_000L
        private const val UPDATE_MILLIS = 15_000L

        /** Before the first and after the last sound of a recording. */
        private const val MARGIN_MILLIS = 1_000L

        /** Before the first snore, if only the strongest seconds are recorded. */
        private const val LEAD_MILLIS = 500L

        /** For [recordedSeconds]. */
        const val WHOLE_EPISODE = Int.MAX_VALUE
    }
}
