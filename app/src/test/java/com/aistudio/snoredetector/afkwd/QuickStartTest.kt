package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.service.quicksettings.Tile
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.service.MonitorTileService
import com.aistudio.snoredetector.afkwd.service.NightResult
import com.aistudio.snoredetector.afkwd.service.QuickStart
import com.aistudio.snoredetector.afkwd.service.QuickStartActivity
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Starting without opening the app, and the result that greets the user afterwards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickStartTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @After
    fun tearDown() = AppTestData.pretendMonitoring(false)

    private fun allowMicrophone() = shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)

    @Test
    fun itStartsWithoutTheAutomationSetting() {
        allowMicrophone()
        assertEquals(false, MonitorControl.isAutomationEnabled(app))
        Robolectric.buildActivity(QuickStartActivity::class.java, QuickStart.intent(app)).create().start().resume()
        assertEquals(SnoreDetectionService::class.java.name, shadowOf(app).nextStartedService.component!!.className)
    }

    @Test
    fun withoutTheMicrophoneItOpensTheAppToAskForIt() {
        assertEquals(MainActivity::class.java.name, QuickStart.intent(app).component!!.className)
        allowMicrophone()
        assertEquals(QuickStartActivity::class.java.name, QuickStart.intent(app).component!!.className)
    }

    @Test
    fun theIconHasAShortcut() {
        QuickStart.publishShortcut(app)
        assertEquals("Start monitoring", ShortcutManagerCompat.getDynamicShortcuts(app).single().shortLabel)
    }

    @Test
    fun theTileShowsWhetherItIsListening() {
        val tile = Robolectric.setupService(MonitorTileService::class.java)
        tile.onStartListening()
        assertEquals(Tile.STATE_INACTIVE, tile.qsTile.state)
        AppTestData.pretendMonitoring(true)
        tile.onStartListening()
        assertEquals(Tile.STATE_ACTIVE, tile.qsTile.state)
        assertEquals("Listening", tile.qsTile.subtitle)
        AppTestData.pretendPause(Gap.CALL)
        tile.onStartListening()
        assertEquals("Paused for a call", tile.qsTile.subtitle)
        tile.onClick()
        assertEquals(SnoreDetectionService::class.java.name, shadowOf(app).nextStoppedService.component!!.className)
    }

    private fun night(monitored: Double, episodes: Int = 5) = MonitoringSession(
        startTime = 1_790_000_000_000, endTime = 1_790_000_000_000 + 28_800_000, monitoredMinutes = monitored,
        snoreEventCount = episodes, totalSnoreMinutes = if (episodes == 0) 0.0 else 48.0, aboveRoomDb = 16f
    )

    private fun shownText(): String? = shadowOf(app.getSystemService(NotificationManager::class.java))
        .getNotification(NightResult.NOTIFICATION_ID)?.extras?.getString("android.text")

    @Test
    fun theResultIsToldAfterANightButNotAfterATest() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NightResult.notify(app, listOf(night(5.0)), isSafetyLimit = false)
        assertNull(shownText())
        NightResult.notify(app, listOf(night(480.0)), isSafetyLimit = false)
        assertEquals("48 min of snoring in 8 h. Snore score: 10.", shownText())
        NightResult.notify(app, listOf(night(480.0, episodes = 0)), isSafetyLimit = true)
        assertTrue(shownText()!!, shownText()!!.startsWith("No snoring was detected in 8 h. That doesn't rule out sleep apnea. Monitoring ended after 12 hours"))
    }
}
