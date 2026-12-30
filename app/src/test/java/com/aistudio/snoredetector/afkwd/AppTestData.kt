package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.media.MediaFormat
import android.os.Bundle
import androidx.activity.viewModels
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.Adts
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.HistoryView
import com.aistudio.snoredetector.afkwd.data.LevelPoint
import com.aistudio.snoredetector.afkwd.data.LiveTrace
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.data.SessionProgress
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SessionTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.parseDetectionSnapshot
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.data.withHeard
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.LiveReading
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SoundMeasures
import com.aistudio.snoredetector.afkwd.dsp.findEpisodes
import com.aistudio.snoredetector.afkwd.dsp.missing
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowMediaCodec
import org.robolectric.util.ReflectionHelpers

/** Fills the real app's storage for tests that open [MainActivity]. */
object AppTestData {
    const val NIGHTS = 3
    const val EVENTS_PER_NIGHT = 8

    /** What the view models of this process are doing. */
    private val work = CopyOnWriteArrayList<Job>()

    /** Those without a screen, which nobody else ends. */
    private val ownWork = CopyOnWriteArrayList<Job>()

    /** For a test without [MainActivity], which has to call [resetDatabase] at its end. Otherwise it would go on and miss its database. */
    fun viewModel(app: Application) = SnoreViewModel(app).also { ownWork += it.viewModelScope.coroutineContext.job }

    /**
     * The database outlives a test in the same process, but its file does not. The factory of the
     * view models keeps the first application for good, and with it the settings of an earlier test.
     */
    fun resetDatabase() {
        finishWork()
        rememberWork()
        ReflectionHelpers.setStaticField(ViewModelProvider.AndroidViewModelFactory::class.java, "_instance", null)
        ReflectionHelpers.getStaticField<AppDatabase?>(AppDatabase::class.java, "INSTANCE")?.close()
        ReflectionHelpers.setStaticField(AppDatabase::class.java, "INSTANCE", null)
    }

    /**
     * A view model whose test is over can still be in the middle of something. Without its database that would fail, and one of
     * the next tests would be blamed for it.
     */
    private fun finishWork() {
        ownWork.forEach { it.cancel() }
        work += ownWork
        ownWork.clear()
        val end = System.nanoTime() + 20_000_000_000L
        while (work.any { it.isCancelled && !it.isCompleted } && System.nanoTime() < end) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(2)
        }
        work.removeAll { it.isCancelled || it.isCompleted }
    }

    private fun rememberWork() = ApplicationProvider.getApplicationContext<Application>().registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStopped(activity: Activity) {
            if (activity is MainActivity) work += activity.viewModels<SnoreViewModel>().value.viewModelScope.coroutineContext.job
        }

        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    })

    fun grantPermissions() = shadowOf(ApplicationProvider.getApplicationContext<Application>())
        .grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)

    private val preferences get() = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)

    /** For tests of the list in History, which shows charts otherwise. */
    fun preferList() {
        preferences.edit().putString(HistoryView.KEY, HistoryView.LIST.name).commit()
    }

    private fun eventStart(nightStart: Long, index: Int) = nightStart + (index + 1) * 30 * MINUTE
    private fun eventMillis(index: Int) = 124_400L - 40_000 * (index % 4)

    /** Three nights of events, newest last; every third event has no recording. They are what the app finds in the sounds of the nights. */
    fun seed(now: Long = 1_790_000_000_000L, view: HistoryView = HistoryView.LIST): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.getDatabase(context)
        val hour = 3_600_000L
        for (night in 0 until NIGHTS) {
            val start = now - (NIGHTS - night) * 24 * hour
            val session = db.sessionDao().insertSession(
                MonitoringSession(
                    startTime = start, endTime = start, monitoredMinutes = 0.0,
                    appVersion = "2.0.0", tags = if (night == 1) "Alcohol\nSide sleeping" else null
                )
            )
            db.traceDao().save(SessionTrace(session, TraceCodec.encode(night(start, night))))
            val recordings = SessionRecordingStore.newRecording(SessionRecordingStore.directory(context), start, isWhole = false)
            for (i in 0 until EVENTS_PER_NIGHT) {
                val at = eventStart(start, i)
                if (i % 3 != 2) PcmFile(recordings, "${at - 1_000}-${eventMillis(i) + 2_000}").write(ShortArray(1600) { n -> (n % 200).toShort() })
                db.snoreDao().insertEvent(
                    SnoreEvent(
                        timestamp = at, durationSeconds = eventMillis(i) / 1000.0, maxDb = 43f + 4 * (i * 3 % 5), peakDb = 49f + 4 * (i * 3 % 5),
                        aboveRoomDb = 11f + 4 * (i * 3 % 5), likeness = 72f + 3 * i, snoreCount = 30 - 9 * (i % 4), sessionId = session
                    )
                )
            }
            // The rest follows from the times, as in the app
            val gaps = if (night == NIGHTS - 1) listOf(pause(start)) else emptyList()
            db.sessionDao().refreshSession(session, SessionProgress(start + 8 * hour, gaps, 31f, NightCounter.markOf(DetectionConfig())))
            db.sessionDao().updateSession(db.sessionDao().getSession(session)!!.withHeard(db.sessionDao().getEventsForSession(session), night(start, night).points))
        }
        db.errorLogDao().insertLog(
            ErrorLog(
                errorType = "MONITORING_INTERRUPTED", message = "Monitoring interrupted 02:14–07:00, then resumed.",
                diagnosticDetails = "BatteryOptimizationDisabled: false\nManufacturer: motorola", component = "SnoreDetectionService"
            )
        )
        preferences.edit().clear().putBoolean("dynamicColor", false).putString(HistoryView.KEY, view.name).commit()
    }

    /**
     * Lets the encoder make blocks of 1024 samples, as every real one does. Without this, they have any length. The sound in
     * them stays as it is. The next test has the usual ones again.
     */
    fun useRealBlocks() {
        val codec = ShadowMediaCodec.CodecConfig(2 * Adts.SAMPLES_PER_FRAME.toInt(), 2 * Adts.SAMPLES_PER_FRAME.toInt()) { input, output -> output.put(input) }
        ShadowMediaCodec.addEncoder(MediaFormat.MIMETYPE_AUDIO_AAC, codec)
        ShadowMediaCodec.addDecoder(MediaFormat.MIMETYPE_AUDIO_AAC, codec)
    }

    /** [trace] as versions before the network stored it: two bytes less for each sound. Betas 5 to 8 were [version] 1, beta 24 was 3. */
    fun traceBeforeTheNetwork(trace: Trace, version: Byte): ByteArray {
        val data = TraceCodec.encode(trace).toList()
        val header = 17
        val end = header + trace.points.size * 10
        return (data.take(header) + data.subList(header, end).chunked(10).flatMap { it.take(8) } + data.drop(end)).toByteArray().also { it[0] = version }
    }

    /** Gives every sound of a stored session an opinion of the network, as if it had listened to it. */
    fun hear(session: Long, hearing: (TracePoint) -> Hearing?): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.getDatabase(context)
        val trace = TraceCodec.decode(db.traceDao().get(session)!!.data)!!
        db.traceDao().save(SessionTrace(session, TraceCodec.encode(Trace(trace.startMillis, trace.points.map { it.copy(hearing = hearing(it)) }, trace.roomDb))))
        val row = db.sessionDao().getSession(session)!!
        db.sessionDao().updateSession(row.copy(detectionSettings = parseDetectionSnapshot(row.detectionSettings)!!.toSnapshot()))
        NightCounter(context).update()
    }

    /**
     * The longest night there can be, with a break: 12 hours and more than 10,000 sounds in two sessions.
     * All of it is recorded, in parts of 20 minutes like those of the app.
     * @return the IDs of the two sessions
     */
    fun seedLongNight(start: Long, breakAt: Long = 4 * HOUR, breakMillis: Long = 40 * MINUTE, isRecorded: Boolean = true): List<Long> = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = AppDatabase.getDatabase(context)
        listOf(start to start + breakAt, start + breakAt + breakMillis to start + 12 * HOUR).mapIndexed { index, (from, to) ->
            val random = Random(index + 7)
            val heard = ArrayList<TracePoint>()
            var time = from + 5_000
            val last = to - 5_000
            while (time < last) {
                // Snoring for 25 to 55 minutes, with half an hour to an hour of quiet after it
                val until = minOf(time + (25 + random.nextInt(30)) * MINUTE, last)
                val level = 9f + 12 * random.nextFloat()
                while (time < until) {
                    val isSnore = random.nextInt(12) > 0
                    heard += if (isSnore) TracePoint(time, 1.1f + random.nextFloat(), level + 8 * random.nextFloat(), 62f + 36 * random.nextFloat(), 4 + random.nextInt(9), null)
                    else TracePoint(time, 0.4f + random.nextFloat(), 6f + 10 * random.nextFloat(), 20f + 60 * random.nextFloat(), 1 + random.nextInt(3), Rejection.UNSTEADY)
                    time += 3_400 + random.nextLong(1_200)
                }
                val quiet = minOf(time + (30 + random.nextInt(30)) * MINUTE, last)
                while (time < quiet) {
                    heard += TracePoint(time, 0.3f + random.nextFloat(), 6f + 9 * random.nextFloat() * random.nextFloat(), 50 * random.nextFloat(), 1 + random.nextInt(4), Rejection.BREATHING)
                    time += 1_500 + random.nextLong(9_000)
                }
            }
            val room = List(((to - from) / MINUTE).toInt()) { 30f + it % 3 }
            val stored = TraceCodec.decode(TraceCodec.encode(Trace(from, heard, room)))!!.points
            val episodes = stored.findEpisodes(DetectionConfig())
            val snores = episodes.flatten().toSet()
            val trace = Trace(from, stored.map { it.copy(rejection = if (it in snores) null else it.missing(DetectionConfig()) ?: Rejection.NOT_REPEATED) }, room)
            val snoringMinutes = episodes.sumOf { it.last().endMillis - it.first().startMillis } / MINUTE.toDouble()
            val id = db.sessionDao().insertSession(
                MonitoringSession(
                    startTime = from, endTime = to, monitoredMinutes = (to - from) / MINUTE.toDouble(), snoreEventCount = episodes.size, totalSnoreMinutes = snoringMinutes,
                    longestEpisodeSeconds = episodes.maxOf { it.last().endMillis - it.first().startMillis } / 1000.0, avgPeakDb = 47f, maxPeakDb = 61f, backgroundDb = 31f,
                    detectionSettings = NightCounter.markOf(DetectionConfig()), appVersion = "2.0.0", aboveRoomDb = 17f
                )
            )
            db.traceDao().save(SessionTrace(id, TraceCodec.encode(trace)))
            for (episode in episodes) db.snoreDao().insertEvent(
                SnoreEvent(
                    timestamp = episode.first().startMillis, durationSeconds = (episode.last().endMillis - episode.first().startMillis) / 1000.0, maxDb = 45f, peakDb = 58f,
                    aboveRoomDb = episode.map { it.loudness }.average().toFloat(), likeness = 80f, snoreCount = episode.size, sessionId = id
                )
            )
            if (isRecorded) {
                val folder = SessionRecordingStore.newRecording(SessionRecordingStore.directory(context), from)
                for (part in from until to step 20 * MINUTE) PcmFile(folder, "$part-${minOf(20 * MINUTE, to - part)}").write(ShortArray(1600))
            }
            id
        }
    }

    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE

    /** Changes what the service says about itself. */
    private fun <T> set(name: String, value: T) = ReflectionHelpers.getStaticField<MutableStateFlow<T>>(SnoreDetectionService::class.java, name).run { this.value = value }

    /**
     * Lets the dashboard show a session in progress, without a microphone.
     * @param isCounted whether the last sound counts as a snore, or needs more like it.
     */
    fun pretendMonitoring(isRunning: Boolean, now: Long = System.currentTimeMillis(), isCounted: Boolean = false) {
        val sounds = (0 until 28).map { i ->
            val start = now - 118_000 + i * 4_200L
            // The last one has not come back yet
            val isSnore = i % 9 != 4 && i < 27
            val sound = Sound(
                start, 1.2f, if (i % 9 != 4) 18f + i % 5 else 9f, -58f, -52f,
                SoundMeasures(if (i % 9 != 4) 1.8f else 7f, 9f, 0.4f, 0.8f), FloatArray(19) { 1f }
            )
            TracePoint.of(sound, DetectionConfig()).copy(
                series = if (isSnore) 8 else 1, rejection = if (isSnore) null else if (i < 27) Rejection.UNSTEADY else Rejection.NOT_REPEATED
            ) to sound
        }
        set("_liveTrace", if (!isRunning) LiveTrace() else LiveTrace(
            levels = (0 until 480).map { i ->
                val time = now - 120_000 + i * 250L
                val sound = sounds.firstOrNull { (point, _) -> time in point.startMillis..point.endMillis }?.first
                LevelPoint(time, 31f + (i * 7 % 5) + (sound?.loudness ?: 0f), 31f)
            },
            sounds = sounds.map { it.first }
        ))
        set("_liveReading", if (isRunning) LiveReading(now, 52f, 31f, 21f, sounds.last().second.also { if (isCounted) it.alike = 8 }, isSnoring = true) else null)
        set("_isCurrentlySnoring", isRunning)
        set("_sessionStartTime", if (isRunning) now - 3_725_000 else 0L)
        set("_monitoredSeconds", if (isRunning) 3_725L else 0L)
        set("_sessionEventCount", if (isRunning) 7 else 0)
        set("_pausedFor", null)
        set("_sessionSnoreCount", if (isRunning) 143 else 0)
        set("_isServiceRunning", isRunning)
    }

    /** Lets the session that [pretendMonitoring] shows pause. */
    fun pretendPause(reason: Gap) {
        set("_liveReading", null)
        set("_isCurrentlySnoring", false)
        set("_pausedFor", reason)
    }

    /** In the last night. Like a real one, it neither begins nor ends with a full second. */
    private fun pause(start: Long) = SessionGap(start + 300 * MINUTE + 400, start + 395 * MINUTE - 380, Gap.MEDIA)

    /** Eight hours: the snoring of the events, from their first to their last moment, and other sounds in between. */
    private fun night(start: Long, seed: Int): Trace {
        val random = Random(seed)
        val points = ArrayList<TracePoint>()
        fun snore(time: Long, seconds: Float) = TracePoint(time, seconds, 12f + 14 * random.nextFloat(), 64f + 33 * random.nextFloat(), 5 + random.nextInt(9), null)
        for (i in 0 until EVENTS_PER_NIGHT) {
            val from = eventStart(start, i)
            val last = from + eventMillis(i) - 1_200
            var time = from
            while (time < last - 2_500) {
                points += snore(time, 1f + random.nextFloat())
                time += 3_600 + random.nextLong(900)
            }
            points += snore(last, 1.2f)
        }
        val snoring = List(EVENTS_PER_NIGHT) { eventStart(start, it) - 20_000..eventStart(start, it) + eventMillis(it) + 20_000 }
        var time = start + 20_000
        while (time < start + 8 * HOUR) {
            val likeness = 75 * random.nextFloat()
            if (snoring.none { time in it }) points += TracePoint(
                time, 0.3f + 2 * random.nextFloat(), 6f + 18 * random.nextFloat() * random.nextFloat(), likeness, 1 + random.nextInt(if (likeness < 55) 6 else 2),
                if (likeness < 55) Rejection.UNSTEADY else Rejection.NOT_REPEATED
            )
            time += 2_000 + random.nextLong(24_000)
        }
        points.sortBy { it.startMillis }
        if (seed != NIGHTS - 1) return Trace(start, points, List(480) { 30f + it % 3 })
        // Nobody listens during a pause. What plays is heard for a moment before it, and something else as soon as it is over
        val pause = pause(start)
        points.removeAll { it.endMillis > pause.startMillis - 2_000 && it.startMillis < pause.endMillis + 2_000 }
        points += TracePoint(pause.startMillis - 200, 0.2f, 14f, 20f, 1, Rejection.UNSTEADY)
        points += TracePoint(pause.endMillis - 20, 1.2f, 9f, 40f, 1, Rejection.UNSTEADY)
        return Trace(start, points.sortedBy { it.startMillis }, List(480) { if (it in 300 until 395) Trace.gapValue(Gap.MEDIA) else 30f + it % 3 })
    }
}

/** From when to when an episode of [AppTestData.seed] was recorded: from a second before it until a second after it. */
val SnoreEvent.heardFrom: Long get() = timestamp - 1_000
val SnoreEvent.heardUntil: Long get() = endMillis + 1_000
