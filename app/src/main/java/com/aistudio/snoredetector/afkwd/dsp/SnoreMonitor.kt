package com.aistudio.snoredetector.afkwd.dsp

import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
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
    val audio: SoundPiece?
)

/** What stopped a sound from counting as a snore. */
enum class Rejection(/** Whether it takes something off the likeness, see [Deductions]. */ val isFlaw: Boolean = false) {
    TOO_QUIET, UNSTEADY(isFlaw = true), VOICE(isFlaw = true), LENGTH(isFlaw = true), BREATHING(isFlaw = true), NOT_REPEATED,

    /** By the user, together with its episode. */
    DELETED,

    /** Its flaw is not known. */
    UNLIKE_SNORE
}

/**
 * Which criterion [this] misses with these settings, or null if it meets them all.
 *
 * @param listener who has judged it, if that is not the one who was chosen
 */
fun HeardSound.missing(config: DetectionConfig, listener: Listener = config.listener): Rejection? = when {
    loudness < config.minLoudness -> Rejection.TOO_QUIET
    // The flaw is what Classic found. It explains nothing if the network has judged
    likeness < config.minLikeness -> if (listener.usesNetwork && hearing != null) Rejection.UNLIKE_SNORE else flaw ?: Rejection.UNLIKE_SNORE
    series < config.minSeries -> Rejection.NOT_REPEATED
    else -> null
}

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
 * An episode is recorded from its first to its last snore with everything in between.
 */
class SnoreMonitor(
    /** Can change at any time. What has counted until then stays a snore. */
    @Volatile var config: DetectionConfig = DetectionConfig(),
    recordsEpisodes: Boolean = true,
    /** What is known about the microphone from earlier sessions. */
    private val hiss: MicrophoneHiss = MicrophoneHiss(),
    /** The network, if there is one on this phone. It listens whoever is chosen, so that the choice can change later. */
    private val ear: Ear? = null
) {
    private val splitter = SoundSplitter(hiss, ::onSound)
    private val series = SeriesCounter()
    private val row = RowCounter()
    private var history = if (recordsEpisodes) AudioHistory() else null

    /** The network also listens if nothing is recorded. */
    private val earAudio = if (ear != null) AudioHistory(EAR_SECONDS) else null

    /** Sounds that the network has not answered yet, oldest first. Nobody judges them before. */
    private val waiting = ArrayDeque<WaitingSound>()

    /** Until when everything is known. */
    private val known: Long get() = waiting.firstOrNull()?.sound?.endMillis ?: now

    /** Whether to hand over the sound of episodes. */
    var recordsEpisodes: Boolean = recordsEpisodes
        set(value) {
            if (value != field) {
                history = if (value) AudioHistory() else null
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

    val reading: LiveReading
        get() = LiveReading(
            now, LevelScale.toDecibels(splitter.level, hiss.correction), LevelScale.toDecibels(splitter.roomLevel, hiss.correction),
            splitter.aboveRoom, lastSound,
            isSnoring = open.isNotEmpty() && now - open.last().endMillis < BREATH_SECONDS * 1000L
        )

    /**
     * Takes in the next [count] samples; [endMillis] is when the last of them was recorded.
     * @return the sounds that turned out to be snores just now, oldest first.
     */
    fun process(samples: ShortArray, count: Int, endMillis: Long): List<Sound> {
        now = endMillis
        history?.add(samples, count, endMillis)
        earAudio?.add(samples, count, endMillis)
        val before = lastSound
        splitter.process(samples, count, endMillis)
        askNetwork()
        series.forget(known)
        if (lastSound === before && config == judgedBy) return emptyList()
        // Whoever lowers a limit while monitoring sees at once that the last sounds count
        judgedBy = config
        return judge()
    }

    /** The microphone gives sound again after it was silenced, or another one took over. A new monitor begins like this. */
    fun restart() {
        splitter.restart()
        row.clear()
    }

    private fun onSound(sound: Sound) {
        if (ear == null) accept(sound) else waiting += WaitingSound(sound)
    }

    private fun accept(sound: Sound) {
        series.add(sound)
        row.add(sound)
        sounds += sound
        newSounds += sound
        lastSound = sound
    }

    /** Hands over what the network can listen to, and takes its answer to the oldest sound. Only one at a time, or the chart on the dashboard would miss some. */
    private fun askNetwork() {
        for (next in waiting) if (now - next.sound.endMillis >= EarWindows.MARGIN_MILLIS) ask(next)
        val first = waiting.firstOrNull() ?: return
        if (first.answer?.isDone == true || now - first.sound.endMillis > PATIENCE_MILLIS) accept(waiting.removeFirst().answered(0))
    }

    private fun ask(next: WaitingSound) {
        val sound = next.sound
        if (next.answer == null) next.answer = ear!!.listen(EarWindows.cut(earAudio!!, sound.startMillis, sound.endMillis, roomLevel = sound.loudestLevel - sound.loudness))
    }

    /** Nothing follows any more. The last sounds get a moment, and then Classic has to do. */
    private fun finishAsking() {
        if (waiting.isEmpty()) return
        waiting.forEach(::ask)
        val end = System.nanoTime() + LAST_PATIENCE_MILLIS * 1_000_000
        while (waiting.isNotEmpty()) accept(waiting.removeFirst().answered((end - System.nanoTime()) / 1_000_000))
        judge()
    }

    private fun judge(): List<Sound> {
        val snores = ArrayList<Sound>()
        val config = judgedBy
        for (sound in sounds) sound.listener = config.listener
        for (found in sounds.findEpisodes(config.maxBreak, isLikeSnore = { it.isSnore || it.isLikeSnore(config) }, isRepeated = { it.isSnore || it.series >= config.minSeries })) {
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
        sounds.removeAll { !it.isSnore && known - it.startMillis > DECIDED_SECONDS * 1000L }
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
        if (all) finishAsking()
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
        val update = EpisodeUpdate(
            episode.number, SnoreEpisode(episode.snores, hiss.correction), episode.isNew, isFinished, episode.absorbed.toList(), audio = nextPiece(episode)
        )
        episode.absorbed.clear()
        episode.reportedSnores = episode.snores.size
        episode.reportedMillis = now
        return update
    }

    /** Whether no snore can belong to it any more. */
    private fun isOver(episode: OpenEpisode): Boolean {
        val passed = known - episode.endMillis
        // Until then, a sound that began in the break can be going on
        if (passed < config.maxBreak * 1000L + SoundSplitter.LONGEST_MILLIS) return false
        if (passed > DECIDED_SECONDS * 1000L) return true
        // Sounds like a snore that began in the break can still turn out to be snoring, with those that follow them
        var before: Sound? = null
        for (sound in sounds) {
            if (sound.startMillis <= episode.endMillis || !sound.isLikeSnore(config)) continue
            val isNext = before != null && sound.startMillis - before.startMillis <= BREATH_SECONDS * 1000L
            if (!isNext && sound.startMillis - episode.endMillis >= config.maxBreak * 1000L) break
            if (!SeriesCounter.isSettled(sound, known)) return false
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

    /** @property answer what the network says, as soon as it was asked */
    private class WaitingSound(val sound: Sound, var answer: Future<Hearing?>? = null) {
        /** The sound with the answer, if there is one within [patienceMillis]. */
        fun answered(patienceMillis: Long): Sound {
            sound.hearing = try {
                answer?.get(maxOf(0, patienceMillis), TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                answer?.cancel(false)
                null
            } catch (e: ExecutionException) {
                null
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
            return sound
        }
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
    }

    companion object {
        private const val CHECK_MILLIS = 1_000L
        private const val UPDATE_MILLIS = 15_000L

        /** The longest sound and some time before it is handed over. */
        private const val EAR_SECONDS = 15

        /**
         * How long the network can take for an answer. It usually needs less than a tenth of a second. But a slow phone can
         * need many seconds for a long sound, and those behind it have to wait as well.
         */
        private const val PATIENCE_MILLIS = 20_000L

        /** The same when monitoring ends, because then somebody waits for the result. */
        private const val LAST_PATIENCE_MILLIS = 5_000L

        /** Before the first and after the last snore, so that a recording does not cut them. */
        const val MARGIN_MILLIS = 1_000L
    }
}
