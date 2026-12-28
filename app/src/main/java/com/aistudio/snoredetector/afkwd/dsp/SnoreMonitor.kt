package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.pow

/** The snores of an episode, oldest first, and what they say together. */
class SnoreEpisode(
    val snores: List<Sound>,
    /** See [MicrophoneHiss.correction]. */
    correction: Float
) {
    val startMillis = snores.first().startMillis

    /** From the first snore to the end of the last one. */
    val seconds = (snores.last().endMillis - startMillis) / 1000.0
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

/** What stopped a sound from counting as a snore. */
enum class Rejection {
    TOO_QUIET, UNSTEADY, VOICE, LENGTH, BREATHING, NOT_REPEATED,

    /** By the user, together with its episode. */
    DELETED
}

/** Why [this] does not count as a snore, or null if it does. */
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
 * Listens to the sound of a running session: finds the single sounds in it, the episodes they make
 * ([findEpisodes]), and what is recorded of them. Knows nothing about Android, so recordings can be
 * run through it in a test.
 *
 * An episode is recorded from its first to its last snore with everything in between, or only its
 * strongest seconds.
 */
class SnoreMonitor(
    /** Can change at any time. What has counted until then stays a snore. */
    @Volatile var config: DetectionConfig = DetectionConfig(),
    recordedSeconds: Int = WHOLE_EPISODE,
    /** What is known about the microphone from earlier sessions. */
    private val hiss: MicrophoneHiss = MicrophoneHiss()
) {
    private val splitter = SoundSplitter(hiss, ::onSound)
    private val series = SeriesCounter()
    private var history = if (recordedSeconds > 0) AudioHistory() else null

    /** How much of an episode to hand over: [WHOLE_EPISODE], its strongest seconds, or 0 for nothing. */
    var recordedSeconds: Int = recordedSeconds
        set(value) {
            if (value != field) {
                history = if (value > 0) AudioHistory() else null
                // Half a recording with a hole in it would mislead
                open.forEach { it.isRecorded = false }
            }
            field = value
        }

    /** What can still matter, oldest first: the snores of the episodes in [open], and all sounds of the last minutes. */
    private val sounds = ArrayList<Sound>()

    /** For [takeSounds]. */
    private val newSounds = ArrayList<Sound>()

    /** Episodes that can still grow, oldest first. */
    private val open = ArrayList<OpenEpisode>()
    private var episodes = 0

    private var lastSound: Sound? = null
    private var judgedBy = config
    private var checkedMillis = 0L
    private var now = 0L
    private var isPaused = false

    val reading: LiveReading
        get() = LiveReading(
            now, LevelScale.toDecibels(splitter.level, hiss.correction), LevelScale.toDecibels(splitter.roomLevel, hiss.correction),
            splitter.aboveRoom, lastSound,
            isSnoring = open.isNotEmpty() && now - open.last().endMillis < BREATH_SECONDS * 1000L
        )

    /**
     * Takes in the next [count] samples; [endMillis] is when the last of them was recorded.
     * @param isPaused only follow the level and ignore every sound, for example while media plays.
     * @return the sounds that turned out to be snores just now, oldest first.
     */
    fun process(samples: ShortArray, count: Int, endMillis: Long, isPaused: Boolean = false): List<Sound> {
        now = endMillis
        this.isPaused = isPaused
        history?.add(samples, count, endMillis)
        val before = lastSound
        splitter.process(samples, count, endMillis)
        series.forget(now)
        if (lastSound === before && config == judgedBy) return emptyList()
        // Whoever lowers a limit while monitoring sees at once that the last sounds count
        judgedBy = config
        return judge()
    }

    private fun onSound(sound: Sound) {
        if (isPaused) return
        series.add(sound)
        sounds += sound
        newSounds += sound
        lastSound = sound
    }

    private fun judge(): List<Sound> {
        val snores = ArrayList<Sound>()
        val config = judgedBy
        for (found in sounds.findEpisodes(isLikeSnore = { it.isSnore || it.isLikeSnore(config) }, isRepeated = { it.isSnore || it.series >= config.minSeries })) {
            for (sound in found) if (!sound.isSnore) {
                sound.isSnore = true
                snores += sound
            }
            // Usually one or none. More if the pause between them turned out to be snoring too
            val known = open.filter { it.startMillis in found.first().startMillis..found.last().startMillis }
            val episode = known.firstOrNull() ?: OpenEpisode(++episodes).also { open += it }
            for (other in known.drop(1)) {
                open -= other
                episode.absorbed += other.absorbed
                if (!other.isNew) episode.absorbed += other.number
            }
            episode.snores = found
        }
        if (snores.isNotEmpty()) checkedMillis = 0L
        sounds.removeAll { !it.isSnore && now - it.startMillis > DECIDED_SECONDS * 1000L }
        return snores
    }

    /**
     * Sounds that ended since the last call, snores and others. For [DECIDED_SECONDS] seconds they can
     * still change: their series becomes longer, and they turn out to be snores.
     */
    fun takeSounds(): List<Sound> = if (newSounds.isEmpty()) emptyList() else newSounds.toList().also { newSounds.clear() }

    /**
     * News about the episodes: a new one at once, one that goes on every [UPDATE_MILLIS], and one that
     * is over a last time. With [all], everything is over.
     */
    fun takeEpisodes(all: Boolean = false): List<EpisodeUpdate> {
        // Most calls come between two snores, when there is nothing to tell
        if (open.isEmpty() || (!all && now - checkedMillis < CHECK_MILLIS)) return emptyList()
        checkedMillis = now
        val updates = ArrayList<EpisodeUpdate>()
        for (episode in open.toList()) {
            val isFinished = all || isOver(episode)
            val hasNews = episode.snores.size != episode.reportedSnores && (episode.isNew || now - episode.reportedMillis >= UPDATE_MILLIS)
            if (isFinished || hasNews) updates += report(episode, isFinished)
            if (isFinished) {
                open -= episode
                sounds.removeAll { it.startMillis <= episode.endMillis }
            }
        }
        return updates
    }

    private fun report(episode: OpenEpisode, isFinished: Boolean): EpisodeUpdate {
        val isWhole = recordedSeconds == WHOLE_EPISODE
        val update = EpisodeUpdate(
            episode.number, SnoreEpisode(episode.snores, hiss.correction), episode.isNew, isFinished, episode.absorbed.toList(),
            audio = if (isWhole) nextPiece(episode) else strongestPiece(episode),
            replacesAudio = !isWhole && !episode.isNew
        )
        episode.absorbed.clear()
        episode.reportedSnores = episode.snores.size
        episode.reportedMillis = now
        return update
    }

    /** Whether no snore can belong to it any more. */
    private fun isOver(episode: OpenEpisode): Boolean {
        val passed = now - episode.endMillis
        // Until then, a sound that began in the pause can be going on
        if (passed < PAUSE_SECONDS * 1000L + SoundSplitter.LONGEST_MILLIS) return false
        if (passed > DECIDED_SECONDS * 1000L) return true
        // Sounds like a snore that began in the pause can still turn out to be snoring, with those that follow them
        var before: Sound? = null
        for (sound in sounds) {
            if (sound.startMillis <= episode.endMillis || !sound.isLikeSnore(config)) continue
            val isNext = before != null && sound.startMillis - before.startMillis <= BREATH_SECONDS * 1000L
            if (!isNext && sound.startMillis - episode.endMillis >= PAUSE_SECONDS * 1000L) break
            if (!SeriesCounter.isSettled(sound, now)) return false
            before = sound
        }
        return true
    }

    /** The sound that goes on where the recording of [episode] ended last time, or with which it begins. */
    private fun nextPiece(episode: OpenEpisode): SoundPiece? {
        val history = history ?: return null
        if (!episode.isRecorded) return null
        val piece = history.cut(episode.recorded ?: history.position(episode.startMillis - MARGIN_MILLIS), history.position(episode.endMillis + MARGIN_MILLIS))
        episode.recorded = piece.end
        return piece.takeIf { it.samples.isNotEmpty() }
    }

    /** The seconds with the most snoring, if they are stronger than those handed over before. */
    private fun strongestPiece(episode: OpenEpisode): SoundPiece? {
        val history = history ?: return null
        if (!episode.isRecorded) return null
        val recent = episode.snores.filter { now - it.startMillis < (DECIDED_SECONDS - 1) * 1000L }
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

    private class OpenEpisode(val number: Int) {
        var snores: List<Sound> = emptyList()
        val startMillis get() = snores.first().startMillis
        val endMillis get() = snores.last().endMillis

        val absorbed = ArrayList<Int>()
        var reportedSnores = 0
        var reportedMillis = 0L
        val isNew get() = reportedSnores == 0

        var isRecorded = true

        /** Where its recording goes on, as a position in the history. */
        var recorded: Long? = null

        /** With only the strongest seconds: which ones these are, and how strong. */
        var strongest: LongRange? = null
        var strength = 0.0
    }

    companion object {
        private const val CHECK_MILLIS = 1_000L
        private const val UPDATE_MILLIS = 15_000L

        /** Before the first and after the last snore, so that a recording does not cut them. */
        const val MARGIN_MILLIS = 1_000L

        /** Before the first snore, if only the strongest seconds are recorded. */
        private const val LEAD_MILLIS = 500L

        /** For [recordedSeconds]. */
        const val WHOLE_EPISODE = Int.MAX_VALUE
    }
}
