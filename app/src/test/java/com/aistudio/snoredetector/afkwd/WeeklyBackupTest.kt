package com.aistudio.snoredetector.afkwd

import android.app.job.JobScheduler
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.BackupContent
import com.aistudio.snoredetector.afkwd.schedule.WeeklyBackup
import com.aistudio.snoredetector.afkwd.schedule.WeeklyBackupState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import android.content.pm.ProviderInfo

/** Saves weekly backups through a real documents provider backed by a temporary folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WeeklyBackupTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val folder = File(context.cacheDir, "picked").apply { deleteRecursively(); mkdirs() }
    private val tree: Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "root")
    private val day = TimeUnit.DAYS.toMillis(1)

    @Before
    fun registerProvider() {
        FolderProvider.folder = folder
        Robolectric.buildContentProvider(FolderProvider::class.java).create(
            ProviderInfo().apply {
                authority = AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
                writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
            }
        )
        WeeklyBackup.enable(context, tree)
    }

    @After
    fun tearDown() = WeeklyBackup.disable(context)

    @Test
    fun savesACompleteZipAndRemembersWhen() = runBlocking {
        assertTrue(WeeklyBackup.isDue(WeeklyBackup.state(context), NOW))
        assertNull(WeeklyBackup.run(context, NOW))

        ZipFile(folder.listFiles()!!.single()).use { assertNotNull(it.getEntry("backup.json")) }
        val state = WeeklyBackup.state(context)
        assertEquals(NOW, state.lastSuccessMillis)
        assertFalse(WeeklyBackup.isDue(state, NOW + 6 * day))
        assertTrue(WeeklyBackup.isDue(state, NOW + 7 * day))
    }

    @Test
    fun keepsTheNewestBackupsAndNeverTouchesOtherFiles() = runBlocking {
        val foreign = File(folder, "SnoreDetector_Weekly_2001-01-01.zip").apply { writeText("mine") }

        repeat(WeeklyBackup.KEEP + 3) { assertNull(WeeklyBackup.run(context, NOW + it * 7 * day)) }

        assertEquals("mine", foreign.readText())
        assertEquals(WeeklyBackup.KEEP + 1, folder.list()!!.size)
    }

    @Test
    fun aFailedBackupLeavesNoFileAndStaysDue() = runBlocking {
        FolderProvider.failWrites = true
        try {
            assertNotNull(WeeklyBackup.run(context, NOW))
        } finally {
            FolderProvider.failWrites = false
        }

        assertTrue(folder.list()!!.isEmpty())
        val state = WeeklyBackup.state(context)
        assertNotNull(state.lastError)
        assertTrue(WeeklyBackup.isDue(state, NOW + 1))
        assertNull(WeeklyBackup.run(context, NOW))
        assertNull(WeeklyBackup.state(context).lastError)
    }

    @Test
    fun aFullCardIsNamedAsTheReason(): Unit = runBlocking {
        FolderProvider.isFull = true
        try {
            assertEquals("There is not enough space for the backup", WeeklyBackup.run(context, NOW))
            assertTrue(folder.list()!!.isEmpty())
            // By hand, too, and nobody finds half a file
            val file = DocumentsContract.buildDocumentUriUsingTree(tree, "by hand.zip").also { File(folder, "by hand.zip").createNewFile() }
            assertEquals("There is not enough space for the backup", BackupManager.exportBackupToUri(context, file, BackupContent.NO_RECORDINGS).errorMessage)
            assertTrue(folder.list()!!.isEmpty())
        } finally {
            FolderProvider.isFull = false
        }
    }

    @Test
    fun itHasWhatWasChosen() = runBlocking {
        val prefs = context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
        assertEquals(BackupContent.EPISODES, WeeklyBackup.state(context).content)
        // The switch up to beta 21
        for ((switch, content) in listOf(false to BackupContent.NO_RECORDINGS, true to BackupContent.EPISODES)) {
            prefs.edit().putBoolean("weeklyBackupIncludeRecordings", switch).commit()
            assertEquals(content, WeeklyBackup.state(context).content)
        }
        val directory = SessionRecordingStore.directory(context).also { it.deleteRecursively() }
        PcmFile(SessionRecordingStore.newRecording(directory, 5), "5-1000").write(ShortArray(16_000))
        for (content in BackupContent.entries) {
            WeeklyBackup.setContent(context, content)
            assertEquals(content, WeeklyBackup.state(context).content)
            assertNull(WeeklyBackup.run(context, NOW))
            ZipFile(folder.listFiles()!!.maxBy { it.lastModified() }).use { zip ->
                assertEquals(content == BackupContent.EVERYTHING, zip.getEntry("nights/session_5/5-1000.wav") != null)
            }
            folder.listFiles()!!.forEach { it.delete() }
        }
    }

    @Test
    fun theDailyCheckExistsOnlyWhileSwitchedOn() {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        assertEquals(1, scheduler.allPendingJobs.size)
        WeeklyBackup.disable(context)
        assertTrue(scheduler.allPendingJobs.isEmpty())
        assertFalse(WeeklyBackup.isDue(WeeklyBackupState(), NOW))
    }

    private companion object {
        const val AUTHORITY = "test.documents"
        const val NOW = 1_790_000_000_000L
    }

    class FolderProvider : DocumentsProvider() {
        override fun onCreate() = true
        override fun isChildDocument(parentDocumentId: String, documentId: String) = true
        override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
            File(folder, displayName).createNewFile()
            return displayName
        }
        override fun deleteDocument(documentId: String) {
            if (!File(folder, documentId).delete()) throw FileNotFoundException(documentId)
        }
        override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
            if (failWrites) throw FileNotFoundException("not available")
            if (isFull) return ParcelFileDescriptor.open(File("/dev/full"), ParcelFileDescriptor.MODE_READ_WRITE)
            return ParcelFileDescriptor.open(File(folder, documentId), ParcelFileDescriptor.parseMode(mode))
        }
        override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(emptyArray())
        override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor = MatrixCursor(emptyArray())
        override fun queryChildDocuments(parent: String, projection: Array<out String>?, sort: String?): Cursor =
            MatrixCursor(emptyArray())

        companion object {
            lateinit var folder: File
            var failWrites = false
            var isFull = false
        }
    }
}
