package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.schedule.ScheduleSettings
import com.aistudio.snoredetector.afkwd.service.MonitoringInterruptions
import com.aistudio.snoredetector.afkwd.service.RunningSession
import com.aistudio.snoredetector.afkwd.service.RunningSessionStore
import com.aistudio.snoredetector.afkwd.service.SessionStart
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.service.decideSessionStart
import com.aistudio.snoredetector.afkwd.service.interruptionEnd
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowAudioRecord.AudioRecordSource
import org.robolectric.shadows.ShadowService

/** Android refuses a restart from the background, as it does for microphone services on API 34+. */
@Implements(Service::class)
class RefusingForegroundShadow : ShadowService() {
    @Implementation
    override fun startForeground(id: Int, notification: android.app.Notification) {
        throw SecurityException("Starting FGS with type microphone from the background")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RunningSessionTest {

    private val hour = 60 * 60 * 1000L
    private val limit = SnoreDetectionService.LIMIT_DURATION_MS

    private lateinit var app: Application
    private lateinit var store: RunningSessionStore
    private var controller: ServiceController<SnoreDetectionService>? = null

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        store = RunningSessionStore(app)
        store.clear()
        store.pendingNotice = null
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() {
        controller?.destroy()
        controller = null
        ShadowAudioRecord.clearSource()
    }

    /** Stands in for a microphone: fills every read with [sample]. */
    private fun microphoneReturning(sample: Short) {
        ShadowAudioRecord.setSource(object : AudioRecordSource {
            override fun readInShortArray(
                audioData: ShortArray,
                offsetInShorts: Int,
                shortsToRead: Int,
                isBlocking: Boolean
            ): Int {
                audioData.fill(sample, offsetInShorts, offsetInShorts + shortsToRead)
                return shortsToRead
            }
        })
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000L
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(20)
    }

    private fun start(flags: Int): SnoreDetectionService {
        val intent = Intent(app, SnoreDetectionService::class.java)
        val built = Robolectric.buildService(SnoreDetectionService::class.java, intent).create()
        controller = built
        built.get().onStartCommand(intent, flags, 1)
        return built.get()
    }

    private fun stoppedNotification() =
        shadowOf(app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .allNotifications
            .firstOrNull {
                it.extras.getString(android.app.Notification.EXTRA_TITLE) == "Monitoring stopped unexpectedly"
            }

    @Test
    fun userStartIsFreshAndCarriesAnOlderUnfinishedSession() {
        val old = RunningSession(startedAt = 100L, lastActiveAt = 200L)
        assertEquals(SessionStart.Fresh(old), decideSessionStart(old, false, 300L, limit))
        assertEquals(SessionStart.Fresh(null), decideSessionStart(null, false, 300L, limit))
    }

    @Test
    fun systemRestartResumesOnlyInsideTheSessionLimit() {
        val session = RunningSession(startedAt = 0L, lastActiveAt = 2 * hour)
        assertEquals(SessionStart.Resume(session), decideSessionStart(session, true, limit - 1, limit))
        assertEquals(SessionStart.Refuse(session), decideSessionStart(session, true, limit, limit))
    }

    @Test
    fun systemRestartWithoutASessionMustNotStartRecording() {
        assertEquals(SessionStart.Refuse(null), decideSessionStart(null, true, 1L, limit))
    }

    @Test
    fun gapEndsWhenNoticedButNeverAfterTheSessionWouldHaveEnded() {
        val session = RunningSession(startedAt = 0L, lastActiveAt = 2 * hour)
        assertEquals(7 * hour, interruptionEnd(session, 7 * hour, limit))
        assertEquals(limit, interruptionEnd(session, 40 * hour, limit))
    }

    @Test
    fun gapEndCopesWithAClockThatMovedBackwards() {
        val session = RunningSession(startedAt = 0L, lastActiveAt = 2 * hour)
        assertEquals(2 * hour, interruptionEnd(session, hour, limit))
    }

    @Test
    fun messageShowsTheGapInLocalTime() {
        val defaultZone = TimeZone.getDefault()
        val defaultLocale = Locale.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            Locale.setDefault(Locale.US)
            val at = { h: Int, m: Int ->
                Calendar.getInstance().apply {
                    timeInMillis = 0L
                    set(Calendar.HOUR_OF_DAY, h)
                    set(Calendar.MINUTE, m)
                }.timeInMillis
            }
            assertEquals(
                "Monitoring interrupted 02:14–07:00.",
                MonitoringInterruptions.gapMessage(ApplicationProvider.getApplicationContext(), at(2, 14), at(7, 0))
            )
        } finally {
            TimeZone.setDefault(defaultZone)
            Locale.setDefault(defaultLocale)
        }
    }

    @Test
    fun appOpenReportsASessionWhoseProcessDiedAndOnlyOnce() {
        store.begin(1_000L)
        val later = 1_000L + 5 * hour

        MonitoringInterruptions.reportAbandonedSession(app, later)

        assertNull(store.activeSession())
        val notice = store.pendingNotice
        assertNotNull(notice)

        store.pendingNotice = null
        MonitoringInterruptions.reportAbandonedSession(app, later + hour)
        assertNull(store.pendingNotice)
    }

    @Test
    fun appOpenLeavesASessionTheSystemMayStillRestart() {
        store.begin(1_000L)

        MonitoringInterruptions.reportAbandonedSession(app, 1_000L + 30_000L)

        assertNotNull(store.activeSession())
        assertNull(store.pendingNotice)
    }

    @Test
    fun userStartOpensASessionAndCleanStopLeavesNoInterruption() {
        start(flags = 0)
        assertNotNull(store.activeSession())

        controller?.destroy()
        controller = null

        assertNull(store.activeSession())
        assertNull(store.pendingNotice)
    }

    @Test
    fun userStartAfterAKillReportsTheOldSessionAndStartsANewOne() {
        val oldStart = System.currentTimeMillis() - 30 * hour
        store.begin(oldStart)

        start(flags = 0)

        assertNotEquals(oldStart, store.activeSession()?.startedAt)
        assertNotNull(store.pendingNotice)
    }

    @Test
    fun systemRestartContinuesTheOriginalSession() {
        val startedAt = System.currentTimeMillis() - 3 * hour
        val lastActive = System.currentTimeMillis() - hour
        store.begin(startedAt)
        store.heartbeat(lastActive)

        val service = start(Service.START_FLAG_REDELIVERY)

        assertEquals(startedAt, SnoreDetectionService.sessionStartTime.value)
        assertEquals(startedAt, store.activeSession()?.startedAt)
        assertNotEquals(lastActive, store.activeSession()?.lastActiveAt)
        assertTrue(store.pendingNotice.orEmpty().endsWith("then resumed."))
        assertFalse(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun repeatedStartCommandsDoNotReopenTheSession() {
        val service = start(flags = 0)
        val startedAt = store.activeSession()?.startedAt

        // The view model re-sends the start intent on every settings change.
        service.onStartCommand(Intent(app, SnoreDetectionService::class.java), 0, 2)

        assertEquals(startedAt, store.activeSession()?.startedAt)
        assertNull(store.pendingNotice)
    }

    @Test
    fun systemRestartAfterTheSessionLimitStopsInsteadOfRecording() {
        store.begin(System.currentTimeMillis() - limit - hour)

        val service = start(Service.START_FLAG_REDELIVERY)

        assertTrue(shadowOf(service).isStoppedBySelf)
        assertFalse(SnoreDetectionService.isServiceRunning.value)
        assertNull(store.activeSession())
        assertNotNull(store.pendingNotice)
    }

    @Test
    fun systemRestartWithNothingToResumeStops() {
        val service = start(Service.START_FLAG_REDELIVERY)

        assertTrue(shadowOf(service).isStoppedBySelf)
        assertNull(store.activeSession())
    }

    @Test
    fun restartThatOnlyGetsSilenceEndsTheSessionInsteadOfFakingAQuietNight() {
        microphoneReturning(0)
        store.begin(System.currentTimeMillis() - 3 * hour)

        val service = start(Service.START_FLAG_REDELIVERY)
        waitFor { shadowOf(service).isStoppedBySelf }

        assertTrue(shadowOf(service).isStoppedBySelf)
        assertNull(store.activeSession())
        assertTrue(store.pendingNotice.orEmpty().contains("microphone silent"))
        assertNotNull(stoppedNotification())
    }

    @Test
    fun restartWithRealAudioKeepsRunning() {
        microphoneReturning(40)
        store.begin(System.currentTimeMillis() - 3 * hour)

        val service = start(Service.START_FLAG_REDELIVERY)
        waitFor { SnoreDetectionService.liveReading.value != null }

        assertNotNull(SnoreDetectionService.liveReading.value)
        assertFalse(shadowOf(service).isStoppedBySelf)
        assertNotNull(store.activeSession())
    }

    @Test
    fun silenceInASessionTheUserStartedIsLeftAlone() {
        microphoneReturning(0)

        val service = start(flags = 0)
        waitFor { (SnoreDetectionService.liveReading.value != null) }
        Thread.sleep(300)

        assertFalse(shadowOf(service).isStoppedBySelf)
        assertNotNull(store.activeSession())
    }

    @Test
    @Config(shadows = [RefusingForegroundShadow::class])
    fun refusedRestartDoesNotCrashAndLeavesAMorningNotification() {
        val lastActive = System.currentTimeMillis() - hour
        store.begin(System.currentTimeMillis() - 3 * hour)
        store.heartbeat(lastActive)

        val service = start(Service.START_FLAG_REDELIVERY)

        assertTrue(shadowOf(service).isStoppedBySelf)
        assertNull(store.activeSession())
        assertFalse(SnoreDetectionService.isServiceRunning.value)
        assertTrue(store.pendingNotice.orEmpty().contains("did not allow it to restart"))
        assertNotNull(stoppedNotification())
    }

    @Test
    @Config(shadows = [RefusingForegroundShadow::class])
    fun refusedUserStartReportsAnErrorInsteadOfCrashing() {
        val service = start(flags = 0)

        assertTrue(shadowOf(service).isStoppedBySelf)
        assertNull(store.activeSession())
        assertNotNull(SnoreDetectionService.serviceError.value)
        assertNull(stoppedNotification())
    }

    @Test
    fun interruptionReachesTheHistoryErrorLogWithItsBatteryState() = runBlocking {
        val powerManager = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(app.packageName, true)
        store.begin(1_000L)

        MonitoringInterruptions.reportAbandonedSession(app, 1_000L + hour)

        val log = withTimeout(5_000L) {
            AppDatabase.getDatabase(app).errorLogDao().getAllLogs()
                .map { logs -> logs.firstOrNull { it.message == store.pendingNotice } }
                .filterNotNull()
                .first()
        }
        assertEquals(MonitoringInterruptions.ERROR_TYPE, log.errorType)
        assertTrue(log.diagnosticDetails.contains("BatteryOptimizationDisabled: true"))
    }

    @Test
    fun resumedNightContinuesItsStoredRowInsteadOfAddingOne() = runBlocking {
        val sessions = AppDatabase.getDatabase(app).sessionDao()
        sessions.deleteSessionsExcept(null)
        val startedAt = System.currentTimeMillis() - 3 * hour
        val row = sessions.insertSession(
            MonitoringSession(startTime = startedAt, endTime = startedAt + 2 * hour, monitoredMinutes = 120.0, backgroundDb = 33f)
        )
        microphoneReturning(40)
        store.begin(startedAt)
        store.linkRow(row)

        start(Service.START_FLAG_REDELIVERY)
        waitFor { SnoreDetectionService.activeSessionId.value == row && SnoreDetectionService.liveReading.value != null }
        controller?.destroy()
        controller = null
        waitFor { SnoreDetectionService.activeSessionId.value == null }

        val stored = sessions.getAllSessionsOnce().single()
        assertEquals(startedAt, stored.startTime)
        assertTrue(stored.monitoredMinutes >= 120.0)
        assertTrue(stored.endTime > startedAt + 2 * hour)
    }

    @Test
    fun whatHappenedUntilTheEndOfAProcessIsKeptEvenIfTheNextOneIsStoppedAtOnce() = runBlocking {
        val sessions = AppDatabase.getDatabase(app).sessionDao()
        sessions.deleteSessionsExcept(null)
        val startedAt = System.currentTimeMillis() - 3 * hour
        val saved = startedAt + 2 * hour
        // It paused when Android ended it, half a minute after it had saved that
        val pause = SessionGap(startedAt + hour, saved, Gap.MEDIA)
        val row = sessions.insertSession(MonitoringSession(startTime = startedAt, endTime = saved, monitoredMinutes = 60.0, gaps = SessionGap.encode(listOf(pause))))
        store.begin(startedAt)
        store.linkRow(row)
        store.heartbeat(saved + 30_000)

        start(Service.START_FLAG_REDELIVERY)
        controller?.destroy()
        controller = null

        waitFor { runBlocking { sessions.getSession(row)!!.endTime >= saved + 30_000 } }
        val stored = sessions.getSession(row)!!
        assertTrue(stored.endTime >= saved + 30_000)
        assertEquals(pause.copy(endMillis = saved + 30_000), SessionGap.decode(stored.gaps).first())
        assertEquals(60.0, stored.monitoredMinutes, 0.1)
    }

    @Test
    fun stopTimeThatPassedDuringTheGapEndsTheResumedSession() {
        val now = System.currentTimeMillis()
        val prefs = app.getSharedPreferences(ScheduleSettings.PREFS_NAME, Context.MODE_PRIVATE)
        val stopAt = Calendar.getInstance().apply { timeInMillis = now - hour }
        ScheduleSettings(
            autoStopEnabled = true,
            stopMinuteOfDay = stopAt.get(Calendar.HOUR_OF_DAY) * 60 + stopAt.get(Calendar.MINUTE)
        ).saveTo(prefs)
        store.begin(now - 4 * hour)
        store.heartbeat(now - 2 * hour)

        val service = start(Service.START_FLAG_REDELIVERY)
        waitFor { shadowOf(service).isStoppedBySelf }

        assertTrue(shadowOf(service).isStoppedBySelf)
    }
}
