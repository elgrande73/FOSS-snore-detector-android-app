package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.app.job.JobScheduler
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.audio.SoundFile
import com.aistudio.snoredetector.afkwd.audio.SoundReader
import com.aistudio.snoredetector.afkwd.audio.TrainedEar
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.OldNights
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SessionTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.TracePoint
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Ear
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.SnoreEpisode
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.Yamnet
import com.aistudio.snoredetector.afkwd.schedule.OldNightsJob
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import java.io.File
import java.util.concurrent.CompletableFuture
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** The network listens to nights that were recorded before it was there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OldNightsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val directory = SessionRecordingStore.directory(app)
    private val active = ReflectionHelpers.getStaticField<MutableStateFlow<Long?>>(SnoreDetectionService::class.java, "_activeSessionId")
    private val db get() = AppDatabase.getDatabase(app)
    private val nights get() = OldNights(app)
    private val start = 1_790_000_000_000L

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        prefs.edit().clear().commit()
        directory.deleteRecursively()
        FakeNetwork.install(app)
    }

    @After
    fun tearDown() {
        active.value = null
        directory.deleteRecursively()
        FakeNetwork.forget(app)
        AppTestData.resetDatabase()
    }

    /** Snoring that Classic doesn't find, because it is much too uneven, and some that it does. */
    private val samples by lazy {
        val uneven = TestSounds(240.0).snoring(12.0, 60.0)
        for (i in 0 until 12) uneven.snore(80.0 + i * 5, seconds = if (i % 2 == 0) 0.6 else 1.9, level = 44.0 + i % 3)
        uneven.snoring(150.0, 200.0).speech(205.0, 225.0).samples()
    }

    private class Listened(val sounds: List<Sound>, val episodes: List<SnoreEpisode>)

    private fun listen(ear: Ear? = null): Listened {
        val monitor = SnoreMonitor(DetectionConfig(), recordsEpisodes = false, ear = ear)
        val buffer = ShortArray(1024)
        val sounds = ArrayList<Sound>()
        val episodes = ArrayList<SnoreEpisode>()
        for (from in 0..samples.size - 1024 step 1024) {
            monitor.process(samples.copyInto(buffer, 0, from, from + 1024), 1024, start + (from + 1024) / 16L)
            episodes += monitor.takeEpisodes().filter { it.isFinished }.map { it.episode }
            sounds += monitor.takeSounds()
        }
        episodes += monitor.takeEpisodes(all = true).map { it.episode }
        return Listened(sounds + monitor.takeSounds(), episodes)
    }

    private val listened by lazy { listen() }
    private val sounds get() = listened.sounds

    /** A night of four minutes that nobody but Classic has heard. @param parts in seconds, what was recorded of it */
    private fun night(parts: List<Pair<Int, Int>> = listOf(0 to 120, 120 to 240), isWhole: Boolean = true, later: Long = 0): Long = runBlocking {
        val begin = start + later
        val id = db.sessionDao().insertSession(MonitoringSession(startTime = begin, endTime = begin + 240_000, monitoredMinutes = 4.0, detectionSettings = DetectionConfig().toSnapshot(), backgroundDb = 30f))
        val points = sounds.map { TracePoint.of(it, DetectionConfig()) }.map { it.copy(startMillis = it.startMillis + later) }
        db.traceDao().save(SessionTrace(id, TraceCodec.encode(Trace(begin, points, List(4) { 30f }))))
        for (episode in listened.episodes) db.snoreDao().insertEvent(SnoreEvent(timestamp = episode.startMillis + later, durationSeconds = episode.seconds, maxDb = 40f, sessionId = id))
        for ((from, until) in parts) {
            PcmFile(SessionRecordingStore.newRecording(directory, begin, isWhole), "${begin + from * 1000L}-${(until - from) * 1000L}").write(samples.copyOfRange(from * 16_000, until * 16_000))
        }
        NightCounter(app).update()
        id
    }

    private fun points(id: Long): List<TracePoint> = runBlocking { TraceCodec.decode(db.traceDao().get(id)!!.data)!!.points }
    private fun session(id: Long) = runBlocking { db.sessionDao().getSession(id)!! }
    private fun problems() = runBlocking { db.errorLogDao().getAllLogs().first().map { it.message } }

    @Test
    fun aNightIsHeardAsItWouldHaveBeenAtOnce(): Unit = runBlocking {
        val id = night()
        DetectionSettings.save(prefs, DetectionConfig(listener = Listener.TRAINED_EAR))
        NightCounter(app).update()
        val before = session(id)
        assertEquals("Until then, Classic judges it", false, before.isHeardByNetwork)

        val found = nights.find().single()
        assertEquals(id, found.session.id)
        assertTrue("Every sound, and the reading: ${found.work} for ${sounds.size}", found.work in sounds.size + 120..3 * sounds.size + 120)
        val progress = ArrayList<Float>()
        nights.listenTo(found, FakeNetwork(), progress::add)
        assertTrue("$progress", progress.last() == 1f && 0.5f in progress && progress == progress.sorted())

        // Here, the night goes by much faster than a network on another thread could answer
        val network = FakeNetwork()
        val live = listen { windows -> CompletableFuture.completedFuture(Yamnet.hearing(TrainedEar.highest(network, windows))) }.sounds
        val now = points(id)
        assertEquals(live.map { it.startMillis / 100 }, now.map { it.startMillis / 100 })
        val across = now.count { it.hearing == null }
        assertTrue("One sound can lie across two files: $across", across <= 1)
        for ((sound, point) in live zip now) if (point.hearing != null) assertTrue("${sound.startMillis - start}: ${sound.hearing}, ${point.hearing}", abs(sound.hearing!!.likeness - point.hearing!!.likeness) <= 3)
        assertEquals("What Classic said stays", sounds.map { it.classic }, now.map { it.classic })

        val after = session(id)
        assertTrue("From now on it is a night like any other", after.isHeardByNetwork)
        assertTrue("With more snoring: ${before.totalSnoreMinutes}, ${after.totalSnoreMinutes}", before.totalSnoreMinutes > 1 && after.totalSnoreMinutes > before.totalSnoreMinutes + 0.3)
        assertEquals(emptyList<Any>(), nights.find())
        assertEquals(emptyList<String>(), problems())

        DetectionSettings.save(prefs, DetectionConfig())
        NightCounter(app).update()
        assertEquals("And Classic still finds what it found", before.totalSnoreMinutes, session(id).totalSnoreMinutes, 0.0)
    }

    @Test
    fun onlyNightsThatWereRecordedAsAWholeAreOffered(): Unit = runBlocking {
        val day = 86_400_000L
        night(isWhole = false)
        night(parts = listOf(0 to 120), later = day)
        night(parts = emptyList(), later = 2 * day)
        val running = night(later = 3 * day)
        val older = night(later = 4 * day)
        val newer = night(later = 5 * day)
        active.value = running
        assertEquals("Newest first", listOf(newer, older), nights.find().map { it.session.id })
        active.value = null
        assertEquals(listOf(newer, older, running), nights.find().map { it.session.id })
    }

    /** Android can stop the job at any time, for example when the phone is unplugged. */
    @Test
    fun whatIsDoneStaysDone(): Unit = runBlocking {
        val id = night()
        val all = nights.find().single().work
        val network = FakeNetwork()
        val job = async(Dispatchers.Default) { nights.listenTo(nights.find().single(), network) { if (it == 0.5f) coroutineContext.cancel() } }
        try {
            job.await()
            error("It goes on")
        } catch (_: CancellationException) {
        }
        val heard = points(id).filter { it.hearing != null }
        assertTrue("${heard.size} of ${sounds.size}", heard.isNotEmpty() && heard.size < sounds.size && heard.all { it.startMillis < start + 120_000 })
        assertEquals("Half a night is judged by Classic", false, session(id).isHeardByNetwork)
        val rest = nights.find().single()
        assertTrue("${rest.work} of $all", rest.work in 60 until all - 60)
        // Other settings in between don't forget it
        DetectionSettings.save(prefs, DetectionConfig(minLikeness = 40f, listener = Listener.TOGETHER))
        NightCounter(app).update()
        assertEquals(rest.work, nights.find().single().work)
        val second = FakeNetwork()
        nights.listenTo(nights.find().single(), second) {}
        assertEquals("Only the second part", rest.work - 60, second.windows)
        assertTrue(session(id).isHeardByNetwork)
    }

    @Test
    fun aNightThatCannotBeHeardIsNotTriedAgainAndAgain(): Unit = runBlocking {
        val broken = night()
        val fine = night(later = -86_400_000)
        // Nothing in a bedroom sounds like this
        val network = FakeNetwork { if (it.all { value -> abs(value) == abs(it[0]) }) error("cannot listen to this") else FakeNetwork.snoringIfLoud(it) }
        val part = directory.walk().first { it.name.startsWith("${start + 120_000}") }
        part.delete()
        PcmFile(part.parentFile!!, part.nameWithoutExtension).write(ShortArray(120 * 16_000) { if (it / 4_000 % 2 == 0) 32_000 else -32_000 })
        for (night in nights.find()) OldNights(app, pausesMillis = listOf(1, 1)).listenTo(night, network) {}
        assertEquals("The first half was heard", true, points(broken).any { it.hearing != null })
        assertEquals(false, session(broken).isHeardByNetwork)
        assertEquals(true, session(fine).isHeardByNetwork)
        assertEquals(emptyList<Any>(), nights.find())
        db.errorLogDao().getAllLogs().first { it.isNotEmpty() }
        assertEquals("Once", listOf("The AI could not listen to an older night."), problems())
        // Whoever removes the model and loads it again can try once more
        FakeNetwork.install(app.also { EarModel(it).remove() })
        assertEquals(listOf(broken), nights.find().map { it.session.id })
    }

    /** On a slow phone, Android stops the job long before a night is done. So little can be lost, however often that happens. */
    @Test
    fun itMakesNoDifferenceHowOftenItIsInterrupted(): Unit = runBlocking {
        val once = night()
        val often = night(later = 86_400_000)
        nights.listenTo(nights.find().last(), FakeNetwork()) {}
        val steps = ArrayList<Float>()
        OldNights(app, stepMillis = 0).listenTo(nights.find().single(), FakeNetwork(), steps::add)
        assertEquals("Stored after every sound", points(often).count { it.hearing != null }, steps.distinct().size)
        assertEquals(points(once).map { it.hearing }, points(often).map { it.hearing })
        assertEquals(session(once).totalSnoreMinutes, session(often).totalSnoreMinutes, 0.0)
    }

    /** For example because another app needs the decoder. */
    @Test
    fun whatFailsForAMomentIsTriedAgain(): Unit = runBlocking {
        val id = night()
        var windows = 0
        val network = FakeNetwork { if (++windows in listOf(3, 4, 30)) error("not now") else FakeNetwork.snoringIfLoud(it) }
        OldNights(app, stepMillis = 0, pausesMillis = listOf(1, 1)).listenTo(nights.find().single(), network) {}
        assertTrue(session(id).isHeardByNetwork)
        assertTrue(points(id).count { it.hearing == null } <= 1)
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun nightsThatAreDeletedMeanwhileStayAway(): Unit = runBlocking {
        val id = night()
        val found = nights.find().single()
        db.sessionDao().deleteSessionById(id)
        db.traceDao().deleteOrphans()
        nights.listenTo(found, FakeNetwork()) {}
        directory.deleteRecursively()
        nights.listenTo(found, FakeNetwork()) {}
        assertEquals(0, db.sessionDao().getAllSessionsOnce().size)
        assertNull(db.traceDao().get(id))
        assertEquals(emptyList<String>(), problems())
    }

    @Test
    fun theJobListensToAllOfThemWhileThePhoneIsCharging(): Unit = runBlocking {
        val ids = listOf(night(), night(later = 86_400_000))
        OldNightsJob.start(app)
        val job = (app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler).allPendingJobs.single()
        assertTrue(job.isRequireCharging && job.isPersisted)
        assertTrue(OldNightsJob.isPlanned(app))
        val told = HashSet<Int>()
        val teller = async(Dispatchers.Default) { OldNightsJob.progress.collect { progress -> progress?.let { told += it.night } } }
        OldNightsJob.listenToAll(app)
        teller.cancel()
        assertTrue(ids.all { session(it).isHeardByNetwork })
        assertTrue("$told", told.isNotEmpty() && told.all { it in 1..2 })
        OldNightsJob.stop(app)
        assertEquals(false, OldNightsJob.isPlanned(app))
    }

    @Test
    fun withoutTheModelNothingHappens(): Unit = runBlocking {
        val id = night()
        EarModel(app).remove()
        OldNightsJob.listenToAll(app)
        assertEquals(false, session(id).isHeardByNetwork)
        assertEquals(1, nights.find().size)
    }

    /** What a decoder gives back comes in pieces of any size. */
    @Test
    fun aRecordingIsReadFromAnyMomentOn() {
        val file = File(app.cacheDir, "read").apply { deleteRecursively() }
        val written = ShortArray(100_001) { (it * 31).toShort() }
        val wav = PcmFile(file, "sound").apply { write(written) }.file
        AppTestData.useRealBlocks()
        val aac = SoundFile.create(file, "sound").apply { for (from in written.indices step 3072) write(written.copyOfRange(from, minOf(from + 3072, written.size))); close() }.file
        assertEquals("aac", aac.extension)
        for (recording in listOf(wav, aac)) for (fromMillis in listOf(-500L, 0L, 1_000L, 3_333L, 6_200L)) {
            val read = ArrayList<Short>()
            var start = -1L
            SoundReader.read(recording, fromMillis) { samples, count, position ->
                if (start < 0) start = position
                assertEquals("Without a gap", start + read.size, position)
                read += samples.take(count)
                true
            }
            val from = maxOf(0, fromMillis) * 16
            assertTrue("${recording.name} from $from: $start", start in from - 5 * 1024..from)
            assertEquals(written.drop(start.toInt()).take(read.size), read)
            assertTrue("To the end: ${start + read.size}", start + read.size > written.size - 1024)
        }
        var pieces = 0
        SoundReader.read(wav) { _, _, _ -> ++pieces < 3 }
        assertEquals("As soon as nobody wants more, it ends", 3, pieces)
        SoundReader.read(wav, fromMillis = 60_000) { _, _, _ -> error("There is nothing") }
    }
}
