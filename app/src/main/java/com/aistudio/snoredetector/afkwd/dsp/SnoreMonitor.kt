package com.aistudio.snoredetector.afkwd.dsp

import kotlin.math.pow

/** Snores that follow each other without a longer pause, oldest first: one entry in the history. */
class SnoreEpisode(
    val snores: List<Sound>,
    /** See [MicrophoneHiss.correction]. */
    correction: Float,
    /** Up to [SnoreMonitor.CLIP_SECONDS] seconds around the loudest snore. Empty if no audio is kept. */
    val audio: ShortArray = ShortArray(0)
) {
    val startMillis = snores.first().startMillis
    val endMillis = snores.last().endMillis
    val seconds = (endMillis - startMillis) / 1000.0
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

/** Splits snores, oldest first, wherever there is a pause of [SnoreMonitor.MAX_PAUSE_SECONDS] seconds or more. */
fun <T> List<T>.groupIntoEpisodes(startMillis: (T) -> Long, endMillis: (T) -> Long): List<List<T>> {
    val episodes = ArrayList<MutableList<T>>()
    for (snore in this) {
        val current = episodes.lastOrNull()
        val isNew = current == null || startMillis(snore) - endMillis(current.last()) >= SnoreMonitor.MAX_PAUSE_SECONDS * 1000L
        if (isNew) episodes += mutableListOf(snore) else current!! += snore
    }
    return episodes
}

/** What stopped a sound from counting as a snore. */
enum class Rejection { TOO_QUIET, UNSTEADY, VOICE, LENGTH, BREATHING, NOT_REPEATED }

/** Why [this] is not a snore with these settings, or null if it is one. */
fun Sound.rejection(config: DetectionConfig): Rejection? = when {
    isSnore -> null
    loudness < config.minLoudness -> Rejection.TOO_QUIET
    likeness < config.minLikeness -> deductions.largest()
    else -> Rejection.NOT_REPEATED
}

private fun Deductions.largest(): Rejection = listOf(
    unsteady to Rejection.UNSTEADY, voice to Rejection.VOICE, length to Rejection.LENGTH, breathing to Rejection.BREATHING
).maxBy { it.first }.second

/** A loud sound that came close to counting as a snore. */
class NearMissSound(val sound: Sound, val averageDb: Float, val audio: ShortArray)

/** The state of the room at this moment, for the dashboard. */
data class LiveReading(
    val db: Float,
    val roomDb: Float,
    /** How far the sound is above the room at this moment, in dB. */
    val aboveRoom: Float,
    val lastSound: Sound?,
    val isSnoring: Boolean
)

/**
 * Follows a recording and sorts what [SnoreDetector] finds into snoring episodes and near misses.
 * Knows nothing about Android, so recordings can be run through it in a test.
 */
class SnoreMonitor(
    config: DetectionConfig = DetectionConfig(),
    /** Whether to cut out recordings of episodes and near misses. */
    private val keepsAudio: Boolean = true,
    /** What is known about the microphone from earlier sessions. */
    private val hiss: MicrophoneHiss = MicrophoneHiss(),
    private val collectsNearMisses: () -> Boolean = { false }
) {
    private val detector = SnoreDetector(config, hiss)
    private val history = if (keepsAudio) AudioHistory() else null

    /** Confirmed snores that don't belong to a finished episode yet, oldest first. */
    private val open = ArrayList<Sound>()

    /** Recordings around the loudest snore of each open episode. */
    private val clips = HashMap<Sound, ShortArray>()
    private val nearMisses = ArrayList<NearMissSound>()
    private var bestNearMiss: NearMissSound? = null
    private var now = 0L
    private var isPaused = false

    var config: DetectionConfig
        get() = detector.config
        set(value) {
            detector.config = value
        }

    val reading: LiveReading
        get() = LiveReading(
            LevelScale.toDecibels(detector.level, hiss.correction), LevelScale.toDecibels(detector.roomLevel, hiss.correction),
            detector.aboveRoom, detector.lastSound,
            isSnoring = open.isNotEmpty() && now - open.last().endMillis < MAX_PAUSE_MILLIS
        )

    /** The episode that is going on or has just ended, without audio. */
    val currentEpisode: SnoreEpisode? get() = episodes().lastOrNull()?.let { SnoreEpisode(it, hiss.correction) }

    /**
     * Takes in the next [count] samples; [endMillis] is when the last of them was recorded.
     * @param isPaused only follow the level and ignore every sound, for example while media plays.
     * @return snores that were confirmed just now. They can be up to 40 seconds old.
     */
    fun process(samples: ShortArray, count: Int, endMillis: Long, isPaused: Boolean = false): List<Sound> {
        now = endMillis
        history?.add(samples, count, endMillis)
        if (isPaused && !this.isPaused) detector.finish()
        this.isPaused = isPaused
        detector.process(samples, count, endMillis, isPaused)
        val snores = detector.takeSnores()
        if (snores.isNotEmpty()) {
            open += snores
            open.sortBy { it.startMillis }
        }
        keepLoudest()
        return snores
    }

    /** Sounds that can't change any more, for drawing the session. */
    fun takeSettled(): List<Sound> = detector.takeSettled().also(::collectNearMisses)

    /** Episodes that have ended. With [all], also the one that is still going on. */
    fun takeEpisodes(all: Boolean = false): List<SnoreEpisode> {
        if (all) detector.finish()
        val finished = episodes().filter { all || now - it.last().endMillis >= FINAL_MILLIS }
        return finished.map { snores ->
            open.removeAll(snores.toSet())
            val loudest = snores.maxBy { it.loudestLevel }
            SnoreEpisode(snores, hiss.correction, clip(snores, loudest) ?: clips.remove(loudest) ?: ShortArray(0))
        }
    }

    fun takeNearMisses(all: Boolean = false): List<NearMissSound> {
        if (all) closeNearMiss()
        return if (nearMisses.isEmpty()) emptyList() else nearMisses.toList().also { nearMisses.clear() }
    }

    private fun episodes(): List<List<Sound>> = open.groupIntoEpisodes({ it.startMillis }, { it.endMillis })

    /** An episode can outlast [history], so its loudest moment is cut out as soon as it is complete. */
    private fun keepLoudest() {
        if (history == null || open.isEmpty()) return
        val loudest = episodes().map { snores -> snores.maxBy { it.loudestLevel } }
        clips.keys.retainAll(loudest.toSet())
        for (snore in loudest) {
            if (snore !in clips && now >= snore.startMillis + CLIP_SECONDS * 1000L - CLIP_LEAD_MILLIS) {
                clips[snore] = history.cut(snore.startMillis - CLIP_LEAD_MILLIS, snore.startMillis - CLIP_LEAD_MILLIS + CLIP_SECONDS * 1000L)
            }
        }
    }

    /** A recording that starts with the episode if that is short, and otherwise shortly before its loudest snore. */
    private fun clip(snores: List<Sound>, loudest: Sound): ShortArray? {
        val history = history ?: return null
        val end = snores.last().endMillis + CLIP_MARGIN_MILLIS
        val from = maxOf(
            snores.first().startMillis - CLIP_MARGIN_MILLIS,
            minOf(loudest.startMillis - CLIP_LEAD_MILLIS, end - CLIP_SECONDS * 1000L)
        )
        return if (history.reachesBackTo(from)) history.cut(from, minOf(end, from + CLIP_SECONDS * 1000L)) else null
    }

    /** Keeps the best of each group of sounds: a conversation is one near miss, not fifty. */
    private fun collectNearMisses(settled: List<Sound>) {
        if (!collectsNearMisses()) return
        for (sound in settled) {
            val isClose = !sound.isSnore && sound.loudness >= config.minLoudness &&
                sound.likeness >= config.minLikeness - NEAR_MISS_LIKENESS
            if (!isClose || open.any { sound.startMillis in it.startMillis..it.endMillis }) continue
            val best = bestNearMiss
            if (best != null && sound.startMillis - best.sound.endMillis >= MAX_PAUSE_MILLIS) closeNearMiss()
            if (bestNearMiss == null || sound.likeness > bestNearMiss!!.sound.likeness) {
                val audio = history?.cut(sound.startMillis - CLIP_MARGIN_MILLIS, sound.endMillis + CLIP_MARGIN_MILLIS)
                bestNearMiss = NearMissSound(sound, LevelScale.toDecibels(sound.averageLevel, hiss.correction), audio ?: ShortArray(0))
            }
        }
        bestNearMiss?.let { if (now - it.sound.endMillis > FINAL_MILLIS + MAX_PAUSE_MILLIS) closeNearMiss() }
    }

    private fun closeNearMiss() {
        bestNearMiss?.let { nearMisses += it }
        bestNearMiss = null
    }

    companion object {
        /** A longer pause than this ends an episode. It is also what counts as a pause in breathing. */
        const val MAX_PAUSE_SECONDS = 10
        const val CLIP_SECONDS = 12

        private const val MAX_PAUSE_MILLIS = MAX_PAUSE_SECONDS * 1000L

        /** From here on no snore can be confirmed that would still belong to the episode. */
        private const val FINAL_MILLIS = MAX_PAUSE_MILLIS + SnoreDetector.REPEAT_SECONDS * 1000L + 5_000L
        private const val CLIP_LEAD_MILLIS = 3_000L
        private const val CLIP_MARGIN_MILLIS = 700L

        /** How far below the threshold a sound still counts as close. */
        private const val NEAR_MISS_LIKENESS = 25f
    }
}
