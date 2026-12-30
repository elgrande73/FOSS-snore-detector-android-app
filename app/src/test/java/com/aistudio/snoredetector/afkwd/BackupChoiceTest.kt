package com.aistudio.snoredetector.afkwd

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupContent
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore.formatSize
import com.aistudio.snoredetector.afkwd.schedule.WeeklyBackup
import com.aistudio.snoredetector.afkwd.ui.BackupRestoreCard
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a backup contains is a choice, and each one says how much room it takes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xxhdpi")
class BackupChoiceTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun setUp() {
        AppTestData.resetDatabase()
        AppTestData.seed()
        AppTestData.seedLongNight(1_790_100_000_000L)
        app.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().putString("weeklyBackupFolder", "content://cards/tree/1").commit()
        val model = AppTestData.viewModel(app)
        compose.setContent { MyApplicationTheme { Column(Modifier.verticalScroll(rememberScrollState())) { BackupRestoreCard(model) } } }
    }

    @After
    fun tearDown() = AppTestData.resetDatabase()

    private fun text(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString().replace('\u00a0', ' ')

    @Test
    fun everyChoiceSaysHowLargeItIs() {
        val sizes = runBlocking { AppDatabase.getDatabase(app).let { ClipStorage(app, it.snoreDao(), it.sessionDao()) }.backupBytes() }
        val (episodes, everything) = listOf(BackupContent.EPISODES, BackupContent.EVERYTHING).map(sizes::getValue)
        assertTrue("$sizes", episodes in 50_001 until everything)
        // Each card gets them on its own
        compose.waitUntil(10_000) { listOf("backup_episodes", "weekly_backup_episodes").all { "MB" in text(it) } }
        assertEquals(
            listOf("No recordings", "Episodes (${formatSize(episodes)})", "Everything, including whole nights (${formatSize(everything)})"),
            listOf("backup_no_recordings", "backup_episodes", "backup_everything").map(::text)
        )
        // The folder needs room for all that are kept
        assertEquals("Episodes (${formatSize(4 * episodes)} for 4 backups)", text("weekly_backup_episodes"))
        assertEquals("Everything, including whole nights (${formatSize(4 * everything)} for 4 backups)", text("weekly_backup_everything"))
    }

    @Test
    fun byHandAndEveryWeekCanDiffer() {
        for (kind in listOf("backup", "weekly_backup")) compose.onNodeWithTag("${kind}_episodes").assertIsSelected()
        compose.onNodeWithTag("backup_everything").performClick().assertIsSelected()
        compose.onNodeWithTag("backup_episodes").assertIsNotSelected()
        compose.onNodeWithTag("weekly_backup_no_recordings").performScrollTo().performClick().assertIsSelected()
        assertEquals(BackupContent.NO_RECORDINGS, WeeklyBackup.state(app).content)
        compose.onNodeWithTag("backup_everything").assertIsSelected()
    }
}
