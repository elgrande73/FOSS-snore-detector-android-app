package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A new installation records whole nights for a week. Nobody else's choice changes. See "What can be heard" in CONCEPT.md. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirstStartTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val prefs = app.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val database = app.getDatabasePath(AppDatabase.DATABASE_NAME)

    @Before
    @After
    fun forgetEverything() {
        prefs.edit().clear().commit()
        app.deleteDatabase(AppDatabase.DATABASE_NAME)
    }

    private fun start(): Pair<RecordingMode, String?> {
        RecordingMode.chooseAtFirstStart(app, prefs)
        return RecordingMode.load(prefs) to prefs.getString(ClipStorage.KEY, null)
    }

    @Test
    fun aNewInstallationRecordsWholeNightsForAWeek() {
        val expected = RecordingMode.NIGHTS to KeepRecordings.WEEK.name
        assertEquals(expected, start())
        database.parentFile!!.mkdirs()
        database.createNewFile()
        assertEquals("The second start changes nothing", expected, start())
        RecordingMode.OFF.saveTo(prefs)
        assertEquals("Nor does it undo a choice", RecordingMode.OFF, start().first)
    }

    @Test
    fun whoeverHasTheAppKeepsWhatTheyHave() {
        // Of version 1, with nights but without a single changed setting
        database.parentFile!!.mkdirs()
        database.createNewFile()
        assertEquals(RecordingMode.EPISODES to null, start())
        database.delete()
        prefs.edit { putString("themeMode", "DARK") }
        assertEquals("With settings, but without a night", RecordingMode.EPISODES to null, start())
        prefs.edit { putBoolean(RecordingMode.OLDER_EPISODES, false) }
        assertEquals(RecordingMode.OFF, start().first)
        prefs.edit { putBoolean(RecordingMode.OLDER_NIGHTS, true) }
        assertEquals(RecordingMode.NIGHTS, start().first)
    }
}
