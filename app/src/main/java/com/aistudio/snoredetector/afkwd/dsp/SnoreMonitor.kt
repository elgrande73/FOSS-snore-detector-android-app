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
    val episode: SnoreEpisode,
    val isNew: Boolean,
    /** Nothing can change any more. */
    val isFinished: Boolean,
    /** Episodes reported before that turned out to belong to this one. */
    val absorbed: Int,
    /** Up to [SnoreMonitor.CLIP_SECONDS] seconds with the loudest snore. Null if the last one still fits. */
    val audio: ShortArray?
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

/** A loud sound that came close to counting as a snore. */
class NearMissSound(val sound: Sound, val averageDb: Float, val audio: ShortArray)

/** The state of the room at this moment, for the dashboard. */
data class LiveReading(
    val timeMillis: Long,
    val db: Float,
    val roomDb: Float,
    /** How far the sound is above the room at this moment, in dB. */
    val aboveRoom: Float,
    /** The sound that is going on, judged by what was heard of it so far. */
    val currentSound: Sound?,
    /** The last sound that ended. */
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

    /** What was reported about the open episodes, by a snore that belongs to them. */
    private val reports = HashMap<Sound, Report>()

    /** Recordings around the loudest snore of each open episode. */
    private val clips = HashMap<Sound, Clip>()
    private var checkedMillis = 0L
    private var preview: Sound? = null
    private var previewMillis = 0L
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
            now, LevelScale.toDecibels(detector.level, hiss.correction), LevelScale.toDecibels(detector.roomLevel, hiss.correction),
            detector.aboveRoom, currentSound(), detector.lastSound,
            isSnoring = open.isNotEmpty() && now - open.last().endMillis < BREATH_PAUSE_SECONDS * 1000L
        )

    /** Four times a second is often enough to watch, and measuring takes a moment. */
    private fun currentSound(): Sound? {
        if (now - previewMillis >= PREVIEW_MILLIS || now < previewMillis) {
            previewMillis = now
            preview = detector.soundSoFar()
        }
        return preview.takeIf { it?.startMillis != detector.lastSound?.startMillis }
    }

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
        val snores = detector.takeSnores()
        if (snores.isNotEmpty()) {
            open += snores
            open.sortBy { it.startMillis }
            checkedMillis = 0L
        }
        return snores
    }

    /** Sounds that can't change any more, for drawing the session. */
    fun takeSettled(): List<Sound> = detector.takeSettled().also(::collectNearMisses)

    /**
     * News about the episodes: a new one at once, one that goes on every [UPDATE_MILLIS], and one that
     * is over a last time. With [all], everything is over.
     */
    fun takeEpisodes(all: Boolean = false): List<EpisodeUpdate> {
        if (all) detector.finish()
        // Most calls come between two snores, when there is nothing to tell
        if (open.isEmpty() || (!all && now - checkedMillis < CHECK_MILLIS)) return emptyList()
        checkedMillis = now
        return episodes().mapNotNull { snores -> update(snores, isFinished = all || now - snores.last().endMillis >= finalMillis) }
    }

    private fun update(snores: List<Sound>, isFinished: Boolean): EpisodeUpdate? {
        val loudest = snores.maxBy { it.loudestLevel }
        val clip = clip(snores, loudest)
        val known = snores.mapNotNull { reports[it] }
        val last = known.firstOrNull()
        val hasNews = last != null && (snores.size != last.snores || clip !== last.clip) && now - last.atMillis >= UPDATE_MILLIS
        if (!isFinished && last != null && known.size == 1 && !hasNews) return null

        reports.keys.removeAll(snores.toSet())
        if (isFinished) {
            clips.remove(loudest)
            open.removeAll(snores.toSet())
        } else {
            reports[snores.first()] = Report(snores.size, clip, now)
        }
        // The end of a short episode is only certain now, so its silence can be cut off
        val length = clip?.let { ((snores.last().endMillis + CLIP_MARGIN_MILLIS - it.startMillis) * SpectrumAnalyzer.SAMPLE_RATE / 1000).toInt() } ?: 0
        val isTooLong = isFinished && clip != null && length < clip.audio.size
        return EpisodeUpdate(
            episode = SnoreEpisode(snores, hiss.correction),
            isNew = last == null,
            isFinished = isFinished,
            absorbed = (known.size - 1).coerceAtLeast(0),
            audio = if (isTooLong) clip!!.audio.copyOf(length) else clip?.audio.takeIf { clip !== last?.clip }
        )
    }

    fun takeNearMisses(all: Boolean = false): List<NearMissSound> {
        if (all) closeNearMiss()
        return if (nearMisses.isEmpty()) emptyList() else nearMisses.toList().also { nearMisses.clear() }
    }

    private fun episodes(): List<List<Sound>> = open.groupIntoEpisodes({ it.startMillis }, { it.endMillis })

    /** Starts shortly before the loudest snore, or with the episode. Grows until it is long enough. */
    private fun clip(snores: List<Sound>, loudest: Sound): Clip? {
        val history = history ?: return null
        clips.keys.removeAll { it !== loudest && it in snores }
        val known = clips[loudest]
        if (known != null && known.isComplete) return known
        val start = maxOf(snores.first().startMillis - CLIP_MARGIN_MILLIS, loudest.startMillis - CLIP_LEAD_MILLIS)
        val end = start + CLIP_SECONDS * 1000L
        return Clip(start, history.cut(start, minOf(end, now)), isComplete = now >= end).also { clips[loudest] = it }
    }

    /** Keeps the best of each group of sounds: a conversation is one near miss, not fifty. */
    private fun collectNearMisses(settled: List<Sound>) {
        if (!collectsNearMisses()) return
        for (sound in settled) {
            val isClose = !sound.isSnore && sound.loudness >= config.minLoudness &&
                sound.likeness >= config.minLikeness - NEAR_MISS_LIKENESS
            if (!isClose || open.any { sound.startMillis in it.startMillis..it.endMillis }) continue
            val best = bestNearMiss
            if (best != null && sound.startMillis - best.sound.endMillis >= EPISODE_PAUSE_SECONDS * 1000L) closeNearMiss()
            if (bestNearMiss == null || sound.likeness > bestNearMiss!!.sound.likeness) {
                val audio = history?.cut(sound.startMillis - CLIP_MARGIN_MILLIS, sound.endMillis + CLIP_MARGIN_MILLIS)
                bestNearMiss = NearMissSound(sound, LevelScale.toDecibels(sound.averageLevel, hiss.correction), audio ?: ShortArray(0))
            }
        }
        bestNearMiss?.let { if (now - it.sound.endMillis > finalMillis) closeNearMiss() }
    }

    private fun closeNearMiss() {
        bestNearMiss?.let { nearMisses += it }
        bestNearMiss = null
    }

    /** From here on no snore can be confirmed that would still belong to an episode. */
    private val finalMillis get() = (EPISODE_PAUSE_SECONDS + SnoreDetector.NEXT_SECONDS * config.minSeries) * 1000L + 11_000L

    /** What was last said about an episode. */
    private class Report(val snores: Int, val clip: Clip?, val atMillis: Long)

    private class Clip(val startMillis: Long, val audio: ShortArray, val isComplete: Boolean)

    companion object {
        /** An episode is over when no snore came for this long. */
        const val EPISODE_PAUSE_SECONDS = 60

        /** Longer pauses don't count as time spent snoring. */
        const val BREATH_PAUSE_SECONDS = SnoreDetector.NEXT_SECONDS
        const val CLIP_SECONDS = 12

        private const val CHECK_MILLIS = 1_000L
        private const val UPDATE_MILLIS = 15_000L

        private const val PREVIEW_MILLIS = 250L
        private const val CLIP_LEAD_MILLIS = 3_000L
        private const val CLIP_MARGIN_MILLIS = 700L

        /** How far below the threshold a sound still counts as close. */
        private const val NEAR_MISS_LIKENESS = 25f
    }
}
