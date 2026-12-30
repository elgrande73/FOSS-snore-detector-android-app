package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import androidx.room.withTransaction
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.Network
import com.aistudio.snoredetector.afkwd.audio.SoundReader
import com.aistudio.snoredetector.afkwd.audio.TrainedEar
import com.aistudio.snoredetector.afkwd.dsp.AudioHistory
import com.aistudio.snoredetector.afkwd.dsp.EarWindows
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.SpectrumAnalyzer
import com.aistudio.snoredetector.afkwd.dsp.SpectrumAnalyzer.Companion.SAMPLE_RATE
import com.aistudio.snoredetector.afkwd.dsp.Yamnet
import com.aistudio.snoredetector.afkwd.service.RunningSessionStore
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** A session that the network has not heard but can still listen to, with what was recorded of it. */
class OldNight(val session: MonitoringSession, val parts: List<SoundPart>, private val points: List<TracePoint>) {
    /** The sounds that [part] holds as a whole and the network has not heard. */
    fun unheardIn(part: SoundPart): List<TracePoint> = points.filter { it.hearing == null && it in part }

    /** What there is to do, in windows of the network. */
    val work: Int = parts.sumOf { workFor(unheardIn(it)) }

    /** One that was only recorded in part would stay with Classic anyway. */
    val isAudible: Boolean get() = points.isNotEmpty() && points.count { point -> point.hearing != null || parts.any { point in it } } * 10 >= points.size * 9

    private operator fun SoundPart.contains(point: TracePoint) = point.startMillis >= startMillis && point.endMillis <= endMillis

    companion object {
        /** How much of a recording a phone reads while the network listens to one window. Estimated, because it depends on the phone. */
        private const val READ_MILLIS_PER_WINDOW = 2_000L

        /** What there is to do for these [sounds] of one part, in windows of the network. All that lies between them has to be read as well. */
        fun workFor(sounds: List<TracePoint>): Int {
            if (sounds.isEmpty()) return 0
            val windows = sounds.sumOf { EarWindows.starts(0, (it.seconds * SAMPLE_RATE).toLong()).size }
            return windows + ((sounds.last().endMillis - sounds.first().startMillis) / READ_MILLIS_PER_WINDOW).toInt()
        }
    }
}

/**
 * How well the network knows the nights so far. Each of them is counted once.
 *
 * @property audible the sessions that it can still listen to, newest first
 * @property waiting how many nights they belong to
 * @property heard nights that it has heard, or at least a part of them
 * @property left nights that stay with Classic, because they were not recorded as a whole
 */
class NightsSoFar(val audible: List<OldNight>, val waiting: Int, val heard: Int, val left: Int) {
    val all: Int get() = waiting + heard + left

    /** What there is to do, see [OldNight.work]. */
    val work: Int = audible.sumOf { it.work }

    /** How much was recorded of the nights that it can still listen to. */
    val recordedSeconds: Double = audible.sumOf { night -> night.parts.sumOf { it.endMillis - it.startMillis } } / 1000.0
    private val ids = audible.map { it.session.id }.toSet()

    /** Whether it can still listen to one of these [sessions]. */
    fun canHear(sessions: List<Long>): Boolean = sessions.any(ids::contains)
}

/**
 * Lets the network listen to nights from before it was on this phone, as far as they were recorded as a whole. After
 * that they are nights like any other. See "Who listens" in CONCEPT.md.
 *
 * @param stepMillis how long it listens before it stores what it has heard. Android can stop it at any time
 * @param pausesMillis how long to wait before it tries again. Another app can need the decoder for a moment
 */
class OldNights(
    private val context: Context,
    private val database: AppDatabase = AppDatabase.getDatabase(context),
    private val stepMillis: Long = 60_000,
    private val pausesMillis: List<Long> = listOf(5_000, 60_000)
) {
    private val model = EarModel(context)

    /** Newest first. Not the one that is going on. */
    suspend fun find(): List<OldNight> = find(sessions())

    suspend fun survey(): NightsSoFar {
        val sessions = sessions()
        val audible = find(sessions)
        val ids = audible.map { it.session.id }.toSet()
        val (waiting, others) = NightStats.groupIntoNights(sessions.filter { it.hasResult && it.hasSounds }, { it.startTime }, { it.endTime }).partition { night -> night.any { it.id in ids } }
        val heard = others.count { night -> night.any { it.isHeardByNetwork } }
        return NightsSoFar(audible, waiting.size, heard, others.size - heard)
    }

    /** Those whose sounds are known, without the one that is going on. */
    private suspend fun sessions(): List<MonitoringSession> {
        val running = listOf(SnoreDetectionService.activeSessionId.value, RunningSessionStore(context).activeSession()?.rowId)
        return database.sessionDao().getAllSessionsOnce().filter { it.usesHearingScale && it.id !in running }
    }

    private suspend fun find(sessions: List<MonitoringSession>): List<OldNight> {
        val recordings = SessionRecordingStore.list(SessionRecordingStore.directory(context)).filter { it.isWhole }
        if (recordings.isEmpty()) return emptyList()
        val left = model.inaudible
        return sessions.filter { !it.isHeardByNetwork && it.id.toString() !in left }
            .mapNotNull { session ->
                val parts = recordings.filter { SessionRecordingStore.isOf(session, it) }.flatMap { it.parts }.sortedBy { it.startMillis }
                if (parts.isEmpty()) null else points(session.id)?.let { OldNight(session, parts, it) }?.takeIf { it.isAudible }
            }
    }

    private suspend fun points(sessionId: Long): List<TracePoint>? = trace(sessionId)?.points
    private suspend fun trace(sessionId: Long): Trace? = database.traceDao().get(sessionId)?.let { TraceCodec.decode(it.data) }

    /**
     * Listens to one night, on the thread of the caller. What is done stays, also if this is cancelled.
     *
     * @param isOver whether it is time to stop. What is left is there again in [find]
     * @param onProgress what is left to do, in the unit of [OldNight.work]
     * @return whether all of it is done
     */
    suspend fun listenTo(night: OldNight, network: Network, isOver: () -> Boolean = { false }, onProgress: (Int) -> Unit): Boolean {
        val job = currentCoroutineContext()
        val id = night.session.id
        var later = night.work
        for (part in night.parts) {
            val points = night.unheardIn(part)
            later -= OldNight.workFor(points)
            var next = 0
            var failures = 0
            // It can be deleted in the meantime
            while (next < points.size && part.file.isFile) {
                if (isOver()) return false
                try {
                    val step = hear(part, points, next, network, job::ensureActive)
                    save(id, step.heard)
                    next = step.next
                    failures = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val pause = pausesMillis.getOrNull(failures++)
                    if (pause == null) {
                        // The other parts can still be fine
                        ErrorLogger.log(context, "OLD_NIGHT_NOT_HEARD", context.getString(R.string.old_nights_failed), e, component = "OldNights")
                        break
                    }
                    delay(pause)
                }
                onProgress(later + OldNight.workFor(points.drop(next)))
            }
            onProgress(later)
        }
        countAgain(id)
        if (database.sessionDao().getSession(id)?.isHeardByNetwork == false) model.inaudible += id.toString()
        return true
    }

    /** @property heard what the network says about the sounds that begin at these times, @property next where it goes on */
    private class Step(val heard: Map<Long, Hearing>, val next: Int)

    /** Listens to [points], from the one at [first] on, until it is time to store something. */
    private fun hear(part: SoundPart, points: List<TracePoint>, first: Int, network: Network, checkActive: () -> Unit): Step {
        val end = System.nanoTime() + stepMillis * 1_000_000
        val heard = HashMap<Long, Hearing>()
        val audio = AudioHistory(AUDIO_SECONDS)
        val spectrum = SpectrumAnalyzer()
        var next = first
        fun hearNext() {
            val point = points[next++]
            TrainedEar.letLiveSoundsGoFirst()
            checkActive()
            val room = EarWindows.roomLevel(audio, point.startMillis, point.endMillis, point.loudness, spectrum)
            val windows = EarWindows.cut(audio, point.startMillis, point.endMillis, room)
            if (windows.isNotEmpty()) heard[point.startMillis] = Yamnet.hearing(TrainedEar.highest(network, windows))
        }
        var goesOn = true
        SoundReader.read(part.file, fromMillis = points[first].startMillis - part.fileStartMillis - LEAD_MILLIS) { samples, count, position ->
            checkActive()
            audio.add(samples, count, endMillis = part.fileStartMillis + (position + count) * 1000 / SAMPLE_RATE)
            while (goesOn && audio.endMillis - points[next].endMillis >= EarWindows.MARGIN_MILLIS) {
                hearNext()
                goesOn = next < points.size && System.nanoTime() < end
            }
            goesOn
        }
        if (!goesOn) return Step(heard, next)
        // The recording is over. What ends right before that can still be heard
        while (next < points.size && points[next].endMillis <= audio.endMillis) hearNext()
        return Step(heard, points.size)
    }

    /** The night can have changed in the meantime. */
    private suspend fun save(sessionId: Long, heard: Map<Long, Hearing>) = database.withTransaction {
        val trace = trace(sessionId) ?: return@withTransaction
        val points = trace.points.map { point -> heard[point.startMillis]?.let { point.copy(hearing = it) } ?: point }
        database.traceDao().save(SessionTrace(sessionId, TraceCodec.encode(Trace(trace.startMillis, points, trace.roomDb))))
    }

    /** Lets [NightCounter] count the session again, although the settings are the same. */
    private suspend fun countAgain(sessionId: Long) {
        database.withTransaction {
            val session = database.sessionDao().getSession(sessionId) ?: return@withTransaction
            val config = parseDetectionSnapshot(session.detectionSettings) ?: return@withTransaction
            database.sessionDao().updateSession(session.copy(detectionSettings = config.toSnapshot()))
        }
        NightCounter(context, database).update()
    }

    private companion object {
        /** The longest sound, and what a decoder can give at once. */
        const val AUDIO_SECONDS = 20

        /** Windows of a short sound begin that much earlier. */
        const val LEAD_MILLIS = 1_000L
    }
}
