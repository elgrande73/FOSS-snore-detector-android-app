package com.aistudio.snoredetector.afkwd

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.Note
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.data.SessionTrace
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.TraceCodec
import com.aistudio.snoredetector.afkwd.data.usesHearingScale
import com.aistudio.snoredetector.afkwd.data.withSummary
import java.io.File
import java.util.GregorianCalendar
import java.util.TimeZone
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies that upgrading from older databases keeps the user's snoring history.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatabaseMigrationTest {

    private val dbName = "migration-test.db"
    private lateinit var context: Context
    private val originalTimeZone = TimeZone.getDefault()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(dbName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
        TimeZone.setDefault(originalTimeZone)
    }

    /** Creates the database exactly as app 1.0.0 (Room schema v1) left it, with one event. */
    private fun createVersion1Database() {
        val file = context.getDatabasePath(dbName)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            createEventsTable(db)
            db.execSQL(
                "INSERT INTO snore_events (timestamp, durationSeconds, maxDb, maxRms, meanZcr, " +
                    "meanBandEnergy, meanLowFreqRatio, audioFilePath) " +
                    "VALUES (1771372800000, 2.5, 61.0, 0.04, 0.08, 0.03, 0.78, 'clip.wav')"
            )
            db.version = 1
        }
    }

    private fun createEventsTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `snore_events` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`timestamp` INTEGER NOT NULL, " +
                "`durationSeconds` REAL NOT NULL, " +
                "`maxDb` REAL NOT NULL, " +
                "`maxRms` REAL NOT NULL, " +
                "`meanZcr` REAL NOT NULL, " +
                "`meanBandEnergy` REAL NOT NULL, " +
                "`meanLowFreqRatio` REAL NOT NULL, " +
                "`audioFilePath` TEXT)"
        )
    }

    /** Creates the database exactly as app 1.1.x (Room schema v2) left it. */
    private fun createVersion2Database(eventTimes: List<Pair<Long, Double>>) {
        val file = context.getDatabasePath(dbName)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            createEventsTable(db)
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `error_logs` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`timestamp` INTEGER NOT NULL, " +
                    "`errorType` TEXT NOT NULL, " +
                    "`message` TEXT NOT NULL, " +
                    "`diagnosticDetails` TEXT NOT NULL, " +
                    "`component` TEXT NOT NULL)"
            )
            db.execSQL(
                "INSERT INTO error_logs (timestamp, errorType, message, diagnosticDetails, component) " +
                    "VALUES (1, 'TYPE', 'kept', '', 'test')"
            )
            eventTimes.forEachIndexed { index, (timestamp, seconds) ->
                db.execSQL(
                    "INSERT INTO snore_events (timestamp, durationSeconds, maxDb, maxRms, meanZcr, " +
                        "meanBandEnergy, meanLowFreqRatio, audioFilePath) VALUES (?, ?, ?, 0.04, 0.08, 0.03, 0.78, ?)",
                    arrayOf<Any>(timestamp, seconds, 60f + index, "clip$index.wav")
                )
            }
            db.version = 2
        }
    }

    private fun lisbonTime(day: Int, hour: Int, minute: Int): Long =
        GregorianCalendar(TimeZone.getTimeZone("Europe/Lisbon")).apply {
            clear()
            set(2026, 2, day, hour, minute)
        }.timeInMillis

    private fun openDatabase(): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

    @Test
    fun migrate2To3_keepsEventsAndGroupsThemIntoNights(): Unit = runBlocking {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Lisbon"))
        val beforeMidnight = lisbonTime(10, 23, 50)
        val afterMidnight = lisbonTime(11, 0, 20)
        val nextNight = lisbonTime(11, 22, 0)
        createVersion2Database(listOf(beforeMidnight to 30.0, afterMidnight to 90.0, nextNight to 10.0))

        val db = openDatabase() // Opening runs Room's schema validation against the v3 entities
        try {
            val events = db.snoreDao().getAllEvents().first().sortedBy { it.timestamp }
            assertEquals(listOf(beforeMidnight, afterMidnight, nextNight), events.map { it.timestamp })
            assertEquals("clip1.wav", events[1].audioFilePath)
            assertEquals(90.0, events[1].durationSeconds, 0.0001)
            assertEquals(1, db.errorLogDao().getAllLogs().first().size)

            val sessions = db.sessionDao().getAllSessionsOnce().sortedBy { it.startTime }
            assertEquals(2, sessions.size)
            assertEquals(sessions[0].id, events[0].sessionId)
            assertEquals(sessions[0].id, events[1].sessionId)
            assertEquals(sessions[1].id, events[2].sessionId)

            with(sessions[0]) {
                assertTrue(isBackfilled)
                assertEquals(beforeMidnight, startTime)
                assertEquals(afterMidnight + 90_000L, endTime)
                assertEquals(2, snoreEventCount)
                assertEquals(2.0, totalSnoreMinutes, 0.0001)
                assertEquals(90.0, longestEpisodeSeconds, 0.0001)
                assertEquals(60.5f, avgPeakDb!!, 0.0001f)
                assertEquals(61f, maxPeakDb!!, 0.0001f)
                // Monitored time was never recorded, so none is invented
                assertEquals(0.0, monitoredMinutes, 0.0)
                assertNull(appVersion)
                assertNull(detectionSettings)
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate2To3_handlesAnEmptyHistory(): Unit = runBlocking {
        createVersion2Database(emptyList())

        val db = openDatabase()
        try {
            assertTrue(db.sessionDao().getAllSessionsOnce().isEmpty())
            assertTrue(db.snoreDao().getAllEvents().first().isEmpty())
        } finally {
            db.close()
        }
    }

    /** The 2.0.0 betas 1 to 4 left the database like this. */
    @Test
    fun migrate3To4_keepsEverythingAndAddsEmptyValues(): Unit = runBlocking {
        createVersion2Database(listOf(1_771_372_800_000L to 30.0))
        val file = context.getDatabasePath(dbName)
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("ALTER TABLE snore_events ADD COLUMN sessionId INTEGER")
            db.execSQL("CREATE INDEX index_snore_events_sessionId ON snore_events (sessionId)")
            db.execSQL(
                "CREATE TABLE monitoring_sessions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, startTime INTEGER NOT NULL, " +
                    "endTime INTEGER NOT NULL, monitoredMinutes REAL NOT NULL, snoreEventCount INTEGER NOT NULL, " +
                    "totalSnoreMinutes REAL NOT NULL, longestEpisodeSeconds REAL NOT NULL, avgPeakDb REAL, maxPeakDb REAL, " +
                    "backgroundDb REAL, appVersion TEXT, detectionSettings TEXT, isBackfilled INTEGER NOT NULL, tags TEXT)"
            )
            db.execSQL("INSERT INTO monitoring_sessions VALUES (4, 1, 2, 480.0, 1, 0.5, 30.0, 60.0, 65.0, 41.0, '2.0.0-beta4', 'minDb=55.0', 0, 'Alcohol')")
            db.execSQL(
                "CREATE TABLE near_misses (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, " +
                    "durationSeconds REAL NOT NULL, meanDb REAL NOT NULL, meanZcr REAL NOT NULL, meanBandEnergy REAL NOT NULL, " +
                    "meanLowFreqRatio REAL NOT NULL, audioFilePath TEXT, label TEXT)"
            )
            db.execSQL("INSERT INTO near_misses VALUES (7, 5, 2.0, 60.0, 0.2, 0.02, 0.6, 'x.wav', 'SNORE')")
            db.version = 3
        }

        val db = openDatabase()
        try {
            val event = db.snoreDao().getAllEvents().first().single()
            assertEquals("clip0.wav", event.audioFilePath)
            assertNull(event.likeness)
            assertNull(event.snoreCount)
            val session = db.sessionDao().getAllSessionsOnce().single()
            assertEquals("Alcohol", session.tags)
            assertFalse(session.usesHearingScale)
            assertFalse("Near misses are gone", db.query("SELECT name FROM sqlite_master WHERE name = 'near_misses'", null).use { it.moveToFirst() })
            assertNull(db.traceDao().get(4))
            db.traceDao().save(SessionTrace(4, byteArrayOf(1, 2)))
            assertEquals(2, db.traceDao().get(4)!!.data.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate1To3_runsTheWholeChain(): Unit = runBlocking {
        createVersion1Database()

        val db = openDatabase()
        try {
            val event = db.snoreDao().getAllEvents().first().single()
            assertEquals(db.sessionDao().getAllSessionsOnce().single().id, event.sessionId)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate1To2_preservesSnoreEventsAndAddsErrorLogs(): Unit = runBlocking {
        createVersion1Database()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val events = db.snoreDao().getAllEvents().first()
            assertEquals(1, events.size)
            with(events.single()) {
                assertEquals(1771372800000L, timestamp)
                assertEquals(2.5, durationSeconds, 0.0001)
                assertEquals(61.0f, maxDb, 0.0001f)
                assertEquals("clip.wav", audioFilePath)
            }

            // The new error_logs table must be usable after the migration.
            db.errorLogDao().insertLog(
                ErrorLog(errorType = "TEST", message = "after migration", diagnosticDetails = "")
            )
        } finally {
            db.close()
        }
    }

    /** Creates the tables of [version] as Room exported them. */
    private fun createDatabase(version: Int, fill: (SQLiteDatabase) -> Unit) {
        val schema = JSONObject(File("schemas/com.aistudio.snoredetector.afkwd.data.AppDatabase/$version.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath(dbName).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices") ?: continue
                for (k in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(k).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                }
            }
            fill(db)
            db.version = version
        }
    }

    /** Beta 27 had no notes, and did not store what was heard without snoring. The next count of the nights does. */
    @Test
    fun migrate11To12_keepsTheNights(): Unit = runBlocking {
        createDatabase(11) { db ->
            db.execSQL("INSERT INTO monitoring_sessions (id, startTime, endTime, monitoredMinutes, snoreEventCount, totalSnoreMinutes, longestEpisodeSeconds, isBackfilled, detectionSettings, isHeardByNetwork, soundCount) VALUES (5, 1000, 90000, 1.5, 2, 0.5, 20.0, 0, 'minLoudness=7.0', 1, 30)")
        }
        val db = openDatabase()
        try {
            val expected = MonitoringSession(5, 1_000, 90_000, 1.5, 2, 0.5, 20.0, detectionSettings = "minLoudness=7.0", isHeardByNetwork = true, soundCount = 30, heard = null)
            assertEquals(expected, db.sessionDao().getAllSessionsOnce().single())
            db.noteDao().insert(listOf(Note(startMillis = 2_000, endMillis = 3_000, text = "cat")))
            assertEquals(listOf("cat"), db.noteDao().getAllOnce().map { it.text })
        } finally {
            db.close()
        }
    }

    /** Beta 25 did not count the sounds. The next count of the nights does. */
    @Test
    fun migrate10To11_keepsTheNights(): Unit = runBlocking {
        createDatabase(10) { db ->
            db.execSQL("INSERT INTO monitoring_sessions (id, startTime, endTime, monitoredMinutes, snoreEventCount, totalSnoreMinutes, longestEpisodeSeconds, isBackfilled, detectionSettings, isHeardByNetwork) VALUES (5, 1000, 90000, 1.5, 2, 0.5, 20, 0, 'minLoudness=7.0', 1)")
        }
        val db = openDatabase()
        try {
            val expected = MonitoringSession(5, 1_000, 90_000, 1.5, 2, 0.5, 20.0, detectionSettings = "minLoudness=7.0", isHeardByNetwork = true, soundCount = null)
            assertEquals(expected, db.sessionDao().getAllSessionsOnce().single())
        } finally {
            db.close()
        }
    }

    /** Beta 24 knew nothing of the network, so it has heard none of its nights. */
    @Test
    fun migrate9To10_keepsTheNights(): Unit = runBlocking {
        createDatabase(9) { db ->
            db.execSQL("INSERT INTO monitoring_sessions (id, startTime, endTime, monitoredMinutes, snoreEventCount, totalSnoreMinutes, longestEpisodeSeconds, isBackfilled, tags, detectionSettings) VALUES (5, 1000, 90000, 1.5, 2, 0.5, 20, 0, 'Alcohol', 'minLoudness=7.0')")
        }
        val db = openDatabase()
        try {
            val expected = MonitoringSession(5, 1_000, 90_000, 1.5, 2, 0.5, 20.0, tags = "Alcohol", detectionSettings = "minLoudness=7.0", isHeardByNetwork = false)
            assertEquals(expected, db.sessionDao().getAllSessionsOnce().single())
        } finally {
            db.close()
        }
    }

    /** The column goes, and everything else stays. */
    @Test
    fun migrate8To9_keepsTheEpisodes(): Unit = runBlocking {
        createDatabase(8) { db ->
            db.execSQL("INSERT INTO monitoring_sessions (id, startTime, endTime, monitoredMinutes, snoreEventCount, totalSnoreMinutes, longestEpisodeSeconds, isBackfilled) VALUES (5, 1000, 90000, 1.5, 1, 0.2, 9.5, 0)")
            db.execSQL(
                "INSERT INTO snore_events (id, timestamp, durationSeconds, maxDb, maxRms, meanZcr, meanBandEnergy, meanLowFreqRatio, audioFilePath, sessionId, peakDb, aboveRoomDb, likeness, snoreCount, snoringSeconds, recordingStart, recordingSeconds) " +
                    "VALUES (7, 12000, 9.5, 48, 0, 0, 0, 0, '/clips/a.aac', 5, 57, 17, 84, 6, 6.5, 11000, 11.5)"
            )
        }
        val db = openDatabase()
        try {
            val expected = SnoreEvent(7, 12_000, 9.5, 48f, audioFilePath = "/clips/a.aac", sessionId = 5, peakDb = 57f, aboveRoomDb = 17f, likeness = 84f, snoreCount = 6, recordingStart = 11_000, recordingSeconds = 11.5)
            assertEquals(expected, db.snoreDao().getAllEvents().first().single())
            assertEquals(expected, db.sessionDao().getEventsForSession(5).single())
            assertEquals("New ones go on behind it", 8L, db.snoreDao().insertEvent(expected.copy(id = 0)))
        } finally {
            db.close()
        }
    }

    /** From beta 13 on, the times of every session add up. Those of earlier betas are worked out again. */
    @Test
    fun migrate7To8_worksOutWhenOlderSessionsCouldNotListen(): Unit = runBlocking {
        val hour = 3_600_000L
        createDatabase(7) { db ->
            fun session(id: Int, start: Long, end: Long, monitored: Double, snoring: Double, isBackfilled: Int = 0) = db.execSQL(
                "INSERT INTO monitoring_sessions (id, startTime, endTime, monitoredMinutes, snoreEventCount, totalSnoreMinutes, longestEpisodeSeconds, isBackfilled) " +
                    "VALUES ($id, $start, $end, $monitored, 1, $snoring, 9.5, $isBackfilled)"
            )
            fun event(session: Int, start: Long, seconds: Double, snoring: Double?) = db.execSQL(
                "INSERT INTO snore_events (timestamp, durationSeconds, maxDb, maxRms, meanZcr, meanBandEnergy, meanLowFreqRatio, sessionId, snoringSeconds) " +
                    "VALUES ($start, $seconds, 50, 0, 0, 0, 0, $session, $snoring)"
            )
            // Eight hours, 30 minutes of them with a film. The pauses in the episode did not count
            session(1, 0, 8 * hour, monitored = 449.6, snoring = 6.5)
            event(1, hour, 600.0, 390.0)
            val levels = List(480) { if (it in 60 until 90) Trace.gapValue(Gap.MEDIA) else 31f }
            db.execSQL("INSERT INTO session_traces VALUES (1, ?)", arrayOf(TraceCodec.encode(Trace(0, emptyList(), levels))))
            // An early beta without a trace: only the length of the gap is known
            session(2, 24 * hour, 32 * hour, monitored = 420.0, snoring = 0.0)
            // Up to 1.1.1, nobody knows when the app listened
            session(3, 48 * hour, 49 * hour, monitored = 0.0, snoring = 0.1, isBackfilled = 1)
            event(3, 48 * hour, 6.0, null)
            // The process was ended before the row knew about its episodes
            session(4, 72 * hour, 73 * hour, monitored = 60.0, snoring = 0.0)
            db.execSQL("UPDATE monitoring_sessions SET snoreEventCount = 0, longestEpisodeSeconds = 0 WHERE id = 4")
            event(4, 72 * hour + 60_000, 60.0, 45.0)
            event(4, 72 * hour + 180_000, 30.0, 30.0)
            db.execSQL("UPDATE snore_events SET maxDb = 44, peakDb = 58, aboveRoomDb = 12 WHERE durationSeconds = 30")
        }

        val db = openDatabase()
        try {
            val sessions = db.sessionDao().getAllSessionsOnce().associateBy { it.id }
            val film = sessions.getValue(1)
            assertEquals(listOf(SessionGap(hour, hour + hour / 2, Gap.MEDIA)), SessionGap.decode(film.gaps))
            assertEquals("The episode counts, although the minutes of the trace overlap with it", 460.0, film.monitoredMinutes, 0.001)
            assertEquals("From the first snore to the last one", 10.0, film.totalSnoreMinutes, 0.001)
            assertEquals(20.0, film.mediaGapMinutes!!, 0.001)
            val early = sessions.getValue(2)
            assertEquals(420.0, early.monitoredMinutes, 0.001)
            assertEquals(60.0, NightEntry.of(early, emptyList()).filterIsInstance<NightEntry.NotMonitored>().single().seconds / 60, 0.001)
            val old = sessions.getValue(3)
            assertEquals(0.0, old.monitoredMinutes, 0.0)
            assertEquals(0.1, old.totalSnoreMinutes, 0.001)
            val ended = sessions.getValue(4)
            assertEquals(2, ended.snoreEventCount)
            assertEquals(1.5, ended.totalSnoreMinutes, 0.001)
            assertEquals(60.0, ended.longestEpisodeSeconds, 0.001)
            assertEquals(47f, ended.avgPeakDb!!, 0.001f)
            assertEquals(58f, ended.maxPeakDb!!, 0.001f)
            assertEquals(12f, ended.aboveRoomDb!!, 0.001f)
            for (session in sessions.values.filterNot { it.isBackfilled }) assertEquals("The same as from the app itself", session.withSummary(db.sessionDao().getEventsForSession(session.id)), session)
        } finally {
            db.close()
        }
    }

    /** The 2.0.0 betas 5 to 7 left the database like this. */
    @Test
    fun migrate4To5_keepsEverythingAndAddsEmptyValues(): Unit = runBlocking {
        createDatabase(4) { db ->
            db.execSQL(
                "INSERT INTO snore_events (timestamp, durationSeconds, maxDb, maxRms, meanZcr, meanBandEnergy, meanLowFreqRatio, sessionId, likeness, snoreCount) " +
                    "VALUES (5, 9.5, 50, 0, 0, 0, 0, 3, 81, 4)"
            )
            db.execSQL(
                "INSERT INTO monitoring_sessions (id, startTime, endTime, monitoredMinutes, snoreEventCount, totalSnoreMinutes, longestEpisodeSeconds, isBackfilled) " +
                    "VALUES (3, 1, 28800001, 480, 1, 0.2, 9.5, 0)"
            )
        }

        val db = openDatabase()
        try {
            val event = db.snoreDao().getAllEvents().first().single()
            assertEquals(4, event.snoreCount)
            val session = db.sessionDao().getAllSessionsOnce().single()
            assertEquals(480.0, session.monitoredMinutes, 0.0)
            assertNull(session.aboveRoomDb)
        } finally {
            db.close()
        }
    }
}
