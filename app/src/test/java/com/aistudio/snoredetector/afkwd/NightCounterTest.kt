package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.Heard
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.QuietTime
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SessionTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreRepository
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SoundWord
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NightCounterTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val directory = SessionRecordingStore.directory(app)
    private val active = ReflectionHelpers.getStaticField<MutableStateFlow<Long?>>(SnoreDetectionService::class.java, "_activeSessionId")
    private lateinit var db: AppDatabase
    private val counter by lazy { NightCounter(app, db) }
    private val start = 1_790_000_000_000L

    @Before
    fun setUp() {
        // Problems are always stored in the usual database
        AppTestData.resetDatabase()
        runBlocking { AppDatabase.getDatabase(app).errorLogDao().deleteAllLogs() }
        prefs.edit().clear().commit()
        directory.deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        active.value = null
        db.close()
        AppTestData.resetDatabase()
    }

    private fun sound(second: Int, likeness: Float = 80f, loudness: Float = 15f, flaw: Rejection? = null) = TracePoint(start + second * 1000L, 1f, loudness, likeness, 5, null, flaw)
    private fun List<TracePoint>.later(millis: Long) = map { it.copy(startMillis = it.startMillis + millis) }

    /** Clear snores for half a minute, twice, and a voice in between that is a bit like one. */
    private val sounds = (0..7).map { sound(100 + it * 4) } + (0..4).map { sound(150 + it * 4, likeness = 45f, flaw = Rejection.VOICE) } + (0..7).map { sound(300 + it * 4, loudness = 12f + it % 3) }

    /** A session as the service leaves it behind: only what was heard, with the settings at its end. */
    private suspend fun session(sounds: List<TracePoint> = this.sounds, settings: String = DetectionConfig().toSnapshot(), startTime: Long = start, gaps: List<SessionGap> = emptyList()): Long {
        val id = db.sessionDao().insertSession(MonitoringSession(startTime = startTime, endTime = startTime + 600_000, monitoredMinutes = 10.0, detectionSettings = settings, gaps = SessionGap.encode(gaps), backgroundDb = 30f))
        db.traceDao().save(SessionTrace(id, TraceCodec.encode(Trace(startTime, sounds.map { if (it.likeness < 55f) it.copy(rejection = it.flaw) else it }, List(10) { 30f }))))
        // While it goes on, episodes are stored from the first snore on. These are complete
        for ((from, until) in listOf(100 to 129, 300 to 329)) db.snoreDao().insertEvent(SnoreEvent(timestamp = startTime + from * 1000, durationSeconds = (until - from).toDouble(), maxDb = 40f, sessionId = id, snoreCount = 8))
        return id
    }

    private fun use(config: DetectionConfig) = runBlocking {
        DetectionSettings.save(prefs, config)
        counter.update()
        val problems = AppDatabase.getDatabase(app).errorLogDao().getAllLogs().first().map { it.diagnosticDetails }
        assertEquals("Nothing went wrong", emptyList<String>(), problems)
    }

    private suspend fun events(session: Long) = db.sessionDao().getEventsForSession(session).sortedBy { it.timestamp }
    private suspend fun trace(session: Long) = TraceCodec.decode(db.traceDao().get(session)!!.data)!!
    private fun List<SnoreEvent>.seconds() = map { (it.timestamp - start) / 1000 to (it.endMillis - start) / 1000 }

    /**
     * The app can open while nights are counted, for example after an update. Whoever begins to look right then must hear of the
     * result as well. With Room 2.7, some of several queries that began at once missed it.
     */
    @Test
    fun whoeverLooksDuringTheCountingSeesItsResult(): Unit = runBlocking {
        val database = AppDatabase.getDatabase(app)
        val repository = SnoreRepository(database.snoreDao(), sessionDao = database.sessionDao(), noteDao = database.noteDao())
        val id = database.sessionDao().insertSession(MonitoringSession(startTime = start, endTime = start + 600_000, monitoredMinutes = 10.0))
        for (round in 1..40) {
            val hasBegun = CompletableDeferred<Unit>()
            val counting = launch(Dispatchers.IO) {
                database.withTransaction {
                    database.sessionDao().updateSession(database.sessionDao().getSession(id)!!.copy(detectionSettings = "$round"))
                    hasBegun.complete(Unit)
                    delay(20)
                }
            }
            hasBegun.await()
            // As History does
            val shown = combine(repository.allEvents, repository.allSessions, repository.allNotes) { _, sessions, _ -> sessions.single().detectionSettings }.flowOn(Dispatchers.IO)
            assertEquals("Round $round", "$round", withTimeoutOrNull(5_000) { shown.first { it == "$round" } })
            counting.join()
        }
    }

    @Test
    fun aNightIsCountedWithTheSettingsInUse(): Unit = runBlocking {
        val id = session()
        val ids = events(id).map { it.id }
        counter.update()
        val (first, second) = events(id)
        assertEquals("They are still the same episodes", ids, listOf(first.id, second.id))
        assertEquals(listOf(100L to 129L, 300L to 329L), listOf(first, second).seconds())
        val heard = QuietTime.decode(db.sessionDao().getSession(id)!!.heard)
        assertEquals("What was heard in every time without snoring", listOf(0L to emptyMap(), 129L to mapOf(Heard.LIKE_A_VOICE to 5), 329L to emptyMap()), heard.map { (it.startMillis - start) / 1000 to it.seconds })
        assertEquals(listOf(8, 45f, 45f, 15f, 80f), listOf(first.snoreCount, first.maxDb, first.peakDb, first.aboveRoomDb, first.likeness))
        assertEquals("Loudest and average", listOf(44f, 42.875f), listOf(second.peakDb, second.maxDb))

        use(DetectionConfig(minLikeness = 40f))
        val all = events(id)
        assertEquals("The voice counts and joins the first one", listOf(100L to 167L, 300L to 329L), all.seconds())
        assertEquals(ids, all.map { it.id })
        assertEquals(13, all.first().snoreCount)
        val session = db.sessionDao().getSession(id)!!
        assertEquals(listOf(2, 96 / 60.0, 67.0), listOf(session.snoreEventCount, session.totalSnoreMinutes, session.longestEpisodeSeconds))
        assertEquals("The time without snoring is what is left", 10.0, session.monitoredMinutes, 0.0)
        assertTrue("The analysis says the same", trace(id).points.all { it.isSnore })
        assertEquals("Nothing was heard between the snores", setOf(emptyMap<Heard, Int>()), QuietTime.decode(session.heard).map { it.seconds }.toSet())

        use(DetectionConfig(minLoudness = 20f))
        assertEquals(emptyList<SnoreEvent>(), events(id))
        assertEquals(0.0, db.sessionDao().getSession(id)!!.totalSnoreMinutes, 0.0)
        assertTrue(trace(id).points.all { it.rejection == Rejection.TOO_QUIET })
        assertEquals("One time without snoring", listOf(mapOf(Heard.TOO_QUIET to 21)), QuietTime.decode(db.sessionDao().getSession(id)!!.heard).map { it.seconds })
    }

    @Test
    fun formerSettingsBringBackTheFormerResult(): Unit = runBlocking {
        val id = session(gaps = listOf(SessionGap(start + 400_000, start + 460_000, Gap.MEDIA)))
        counter.update()
        suspend fun state() = Triple(events(id).map { it.copy(id = 0) }, db.sessionDao().getSession(id)!!, trace(id).points)
        val before = state()
        for (other in listOf(DetectionConfig(6f, 35f, 1, 10), DetectionConfig(minLoudness = 24f), DetectionConfig(12f, 60f, 4), DetectionConfig(minLikeness = 40f, maxBreak = 60))) {
            use(other)
            assertNotEquals("$other", before.second, state().second)
            use(DetectionConfig())
            assertEquals("$other", before, state())
        }
        assertEquals("Also why a sound didn't count", 5, before.third.count { it.rejection == Rejection.VOICE })
    }

    /** What the network says about [sounds]: the voice in the middle is a snore, and the second episode is something else. */
    private fun hearing(sound: TracePoint) = when {
        sound.likeness < 55f -> Hearing(90)
        sound.startMillis >= start + 300_000 -> Hearing(10, SoundWord.NOISE)
        else -> Hearing(70)
    }

    @Test
    fun everyListenerFindsItsOwnInTheSameNight(): Unit = runBlocking {
        val id = session(sounds.map { it.copy(hearing = hearing(it)) })
        counter.update()
        val before = events(id).map { it.copy(id = 0) } to trace(id).points
        assertEquals(listOf(100L to 129L, 300L to 329L), events(id).seconds())
        assertTrue("It listens although Classic was chosen", db.sessionDao().getSession(id)!!.isHeardByNetwork)

        use(DetectionConfig(listener = Listener.TRAINED_EAR))
        assertEquals("The voice is a part of the first one, and the noise is none", listOf(100L to 167L), events(id).seconds())
        assertEquals("What it says is what the episode is like", (8 * 70 + 5 * 90) / 13f, events(id).single().likeness!!, 0.01f)
        assertTrue(trace(id).points.takeLast(8).all { it.rejection == Rejection.UNLIKE_SNORE && it.hearing?.word == SoundWord.NOISE })

        use(DetectionConfig(listener = Listener.TOGETHER))
        val together = listOf((2 * 70 + 80) / 3, (2 * 90 + 45) / 3, (2 * 10 + 80) / 3)
        assertEquals(listOf(73, 75, 33), together)
        assertEquals(listOf(100L to 167L), events(id).seconds())
        assertEquals((8 * 73 + 5 * 75) / 13f, events(id).single().likeness!!, 0.01f)

        use(DetectionConfig())
        assertEquals("Classic finds what it has found before", before, events(id).map { it.copy(id = 0) } to trace(id).points)
    }

    /** Or a part of the night would be measured in another way than the rest. */
    @Test
    fun aNightThatWasOnlyHeardInPartIsJudgedByClassic(): Unit = runBlocking {
        val silent = session()
        val half = session(sounds.mapIndexed { index, sound -> if (index % 2 == 0) sound.copy(hearing = Hearing(5)) else sound })
        val most = session(sounds.mapIndexed { index, sound -> if (index % 11 == 5) sound else sound.copy(hearing = hearing(sound)) })
        val without = session(emptyList())
        use(DetectionConfig(listener = Listener.TOGETHER))
        assertEquals(listOf(false, false, true, true), listOf(silent, half, most, without).map { db.sessionDao().getSession(it)!!.isHeardByNetwork })
        assertEquals("There was nothing to hear in the last one", listOf(sounds.size, sounds.size, sounds.size, 0), listOf(silent, half, most, without).map { db.sessionDao().getSession(it)!!.soundCount })
        for (id in listOf(silent, half)) assertEquals(listOf(100L to 129L, 300L to 329L), events(id).seconds())
        assertEquals("Why it didn't count is what Classic says", 5, trace(half).points.count { it.rejection == Rejection.VOICE })
        assertEquals("What the network said is not lost", 11, trace(half).points.count { it.hearing != null })
        assertEquals("Classic judges the two that it has not heard, and one of them is no noise to it", listOf(100L to 167L, 312L to 313L), events(most).seconds())
    }

    @Test
    fun whatTheUserDeletedStaysDeletedWhoeverListens(): Unit = runBlocking {
        val id = session(sounds.map { it.copy(hearing = hearing(it)) })
        counter.update()
        SnoreRepository(db.snoreDao(), db.errorLogDao(), db.sessionDao(), db.traceDao()).deleteEvents(events(id).take(1))
        use(DetectionConfig(listener = Listener.TRAINED_EAR))
        assertEquals("Only the voice, which was no part of it", listOf(150L to 167L), events(id).seconds())
        use(DetectionConfig())
        assertEquals(listOf(300L to 329L), events(id).seconds())
    }

    @Test
    fun whatTheUserDeletedStaysDeleted(): Unit = runBlocking {
        val id = session()
        val repository = SnoreRepository(db.snoreDao(), db.errorLogDao(), db.sessionDao(), db.traceDao())
        // Before the first count, as in a night of an earlier beta, and after it
        repository.deleteEvents(events(id).take(1))
        counter.update()
        assertEquals(listOf(300L to 329L), events(id).seconds())
        use(DetectionConfig(6f, 40f, 1))
        assertEquals("Only what was not a part of it", listOf(150L to 167L, 300L to 329L), events(id).seconds())
        repository.deleteEvents(events(id).take(1))
        use(DetectionConfig())
        use(DetectionConfig(6f, 20f, 1, 60))
        assertEquals(listOf(300L to 329L), events(id).seconds())
        assertEquals(13, trace(id).points.count { it.rejection == Rejection.DELETED })
    }

    @Test
    fun noEpisodeGoesOnAfterAPause(): Unit = runBlocking {
        // A call for a moment, in the middle of the first episode
        val id = session(gaps = listOf(SessionGap(start + 113_000, start + 115_500, Gap.CALL)))
        use(DetectionConfig(maxBreak = 60))
        assertEquals(listOf(100L to 113L, 116L to 129L, 300L to 329L), events(id).seconds())
        assertEquals("No sound gets lost", sounds.size, trace(id).points.size)
    }

    @Test
    fun someSessionsStayAsTheyAre(): Unit = runBlocking {
        val counted = session()
        val running = session(sounds.later(86_400_000), startTime = start + 86_400_000)
        val old = db.sessionDao().insertSession(MonitoringSession(startTime = start - 86_400_000, endTime = start - 80_000_000, monitoredMinutes = 0.0, isBackfilled = true))
        db.snoreDao().insertEvent(SnoreEvent(timestamp = start - 86_000_000, durationSeconds = 9.0, maxDb = 60f, sessionId = old, audioFilePath = "/clips/old.wav"))
        val withoutSounds = db.sessionDao().insertSession(MonitoringSession(startTime = start - 9_000_000, endTime = start - 8_000_000, monitoredMinutes = 16.0, detectionSettings = DetectionConfig().toSnapshot()))
        val before = listOf(running, old, withoutSounds).map { db.sessionDao().getSession(it) to events(it) }
        active.value = running
        use(DetectionConfig(minLoudness = 20f))
        assertEquals(before, listOf(running, old, withoutSounds).map { db.sessionDao().getSession(it) to events(it) })
        assertEquals(emptyList<SnoreEvent>(), events(counted))

        // The one that was going on is counted as a whole when it is over, also what was heard before the settings changed
        assertEquals(2, events(running).size)
        counter.update(finished = running)
        assertEquals(emptyList<SnoreEvent>(), events(running))
    }

    /** The sounds were stored once a minute, but an episode as soon as it began. */
    @Test
    fun anEpisodeWhoseSoundsNobodyKnowsStays(): Unit = runBlocking {
        val id = session(sounds.filter { it.startMillis < start + 200_000 })
        val unknown = events(id).last()
        for (config in listOf(DetectionConfig(), DetectionConfig(minLoudness = 20f), DetectionConfig(6f, 35f, 1, 60))) {
            use(config)
            assertEquals("$config", unknown, events(id).last())
        }
        assertEquals(listOf(100L to 167L, 300L to 329L), events(id).seconds())
    }

    @Test
    fun whatIsCountedIsLeftAlone(): Unit = runBlocking {
        val id = session()
        counter.update()
        // Nobody would notice this in the app
        db.sessionDao().updateSession(db.sessionDao().getSession(id)!!.copy(tags = "Alcohol", snoreEventCount = 77))
        counter.update()
        assertEquals(77, db.sessionDao().getSession(id)!!.snoreEventCount)
        use(DetectionConfig(minSeries = 4))
        assertEquals(2 to "Alcohol", db.sessionDao().getSession(id)!!.run { snoreEventCount to tags })
    }

    /** Each night had its own settings in earlier betas, and each episode its own file. */
    @Test
    fun nightsOfEarlierBetasAreBroughtUpToDateOnce(): Unit = runBlocking {
        val clips = File(app.filesDir, "snore_clips").apply { deleteRecursively(); mkdirs() }
        val id = session(settings = "minLoudness=9.0;minLikeness=45.0;minSeries=3;ignoreMedia=true")
        val (first, second) = events(id)
        val clip = PcmFile(clips, "snore_1").apply { write(ShortArray(31 * 16_000)) }.file
        db.snoreDao().insertEvent(first.copy(audioFilePath = clip.path, recordingStart = start + 99_000, recordingSeconds = 31.0))
        // Its file was deleted because of its age
        db.snoreDao().insertEvent(second.copy(audioFilePath = null, recordingStart = start + 299_000, recordingSeconds = 31.0))
        use(DetectionConfig(minLoudness = 20f))
        assertEquals(emptyList<SnoreEvent>(), events(id))
        assertEquals("The recording belongs to its time", listOf("episodes_$start/${start + 99_000}-31000.wav"), directory.walk().filter { it.isFile }.map { it.relativeTo(directory).path }.toList())
        assertEquals(0, clips.list()!!.size)
        use(DetectionConfig())
        assertEquals(2, events(id).size)
        assertTrue(events(id).all { it.audioFilePath == null && it.recordingStart == null })
    }

    @Test
    fun aRecordingThatCannotBeMovedIsNotLost(): Unit = runBlocking {
        val clips = File(app.filesDir, "snore_clips").apply { deleteRecursively(); mkdirs() }
        val id = session()
        val clip = PcmFile(clips, "snore_1").apply { write(ShortArray(16_000)) }.file
        db.snoreDao().insertEvent(events(id).first().copy(audioFilePath = clip.path, recordingStart = start + 99_000, recordingSeconds = 1.0))
        directory.parentFile!!.mkdirs()
        directory.writeText("in the way")
        use(DetectionConfig(minLoudness = 20f))
        assertEquals("The night waits", 2, events(id).size)
        assertTrue(clip.exists())
        directory.delete()
        counter.update()
        assertEquals(0, events(id).size)
        assertEquals(1, SessionRecordingStore.list(directory).single().parts.size)
    }

    @Test
    fun aYearOfNightsTakesNoMoreThanSeconds(): Unit = runBlocking {
        val night = (0 until 6_000).map { TracePoint(start + it * 4_800L, 1f, 6f + it % 15, if (it % 200 < 80) 70f else 30f, 1 + it % 6, Rejection.UNSTEADY) }
        val data = TraceCodec.encode(Trace(start, night, List(480) { 30f }))
        for (n in 0 until 365) {
            val id = db.sessionDao().insertSession(MonitoringSession(startTime = start + n * 86_400_000L, endTime = start + n * 86_400_000L + 28_800_000, monitoredMinutes = 480.0, detectionSettings = DetectionConfig().toSnapshot()))
            db.traceDao().save(SessionTrace(id, data))
        }
        val begin = System.nanoTime()
        counter.update()
        val seconds = (System.nanoTime() - begin) / 1e9
        assertEquals(1, db.sessionDao().getAllSessionsOnce().map { it.detectionSettings }.distinct().size)
        assertTrue(db.snoreDao().getAllEvents().first().size > 365)
        println("365 nights: %.1f s".format(seconds))
        assertTrue("$seconds s", seconds < 40)
    }

    @Test
    fun aSessionThatIsDeletedMeanwhileStaysAway(): Unit = runBlocking {
        val id = session()
        db.sessionDao().deleteSessionById(id)
        db.snoreDao().deleteAllEvents()
        db.traceDao().deleteOrphans()
        counter.update()
        assertNull(db.sessionDao().getSession(id))
        assertEquals(0, db.errorLogDao().getAllLogs().first().size)
    }
}
