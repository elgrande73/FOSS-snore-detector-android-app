package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.Details
import com.aistudio.snoredetector.afkwd.data.FirstStart
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.UpdateNote
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a new installation begins with. Nobody else's choice changes. See "What can be heard" and "What is shown first" in CONCEPT.md. */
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
        FirstStart.prepare(app, prefs)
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
    fun detailsAreClosedInANewInstallationAndOpenForEverybodyElse() {
        start()
        assertEquals("A new installation", emptyList<Details>(), Details.entries.filter { it.isOpen(prefs) })
        Details.NIGHT.remember(prefs, true)
        start()
        assertEquals("What somebody opens stays open", listOf(Details.NIGHT), Details.entries.filter { it.isOpen(prefs) })
        prefs.edit().clear().putString(ClipStorage.KEY, KeepRecordings.WEEK.name).commit()
        start()
        assertEquals("After an update from 2.0", Details.entries.toList(), Details.entries.filter { it.isOpen(prefs) })
    }

    @Test
    fun onlyTheUpdateFromVersion1IsAnnouncedAndOnlyOnce() {
        start()
        start()
        assertFalse("A new installation", UpdateNote.isDue(prefs))
        prefs.edit().clear().commit()
        database.parentFile!!.mkdirs()
        database.createNewFile()
        start()
        prefs.edit { putString(ClipStorage.KEY, KeepRecordings.ALWAYS.name) }
        start()
        assertTrue("Until somebody has seen it", UpdateNote.isDue(prefs))
        UpdateNote.close(prefs)
        prefs.edit { remove(ClipStorage.KEY) }
        start()
        assertFalse(UpdateNote.isDue(prefs))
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
