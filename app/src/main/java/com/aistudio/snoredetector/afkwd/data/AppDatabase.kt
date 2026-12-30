package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.util.TimeZone

/**
 * App Database instance for storing snore detection assets locally and securely offline.
 *
 * Schema history:
 * - v1 (app 1.0.0): snore_events
 * - v2 (app 1.1.0): + error_logs
 * - v3 (2.0.0 betas): + monitoring_sessions, near_misses, snore_events.sessionId
 * - v4: + session_traces, and the values of the detector of 2.0 in snore_events and near_misses
 * - v5: + snore_events.snoringSeconds, and the loudness and gaps of monitoring_sessions
 * - v6: - near_misses, because the analysis of a night shows the sounds that did not count
 * - v7: + when the recording of an episode begins and how long it is, in snore_events
 * - v8: + when exactly a session could not listen, in monitoring_sessions
 * - v9: - snore_events.snoringSeconds, because an episode is snoring from its start to its end
 * - v10: + whether the network has heard a session, in monitoring_sessions
 * - v11: + how many sounds a session had, in monitoring_sessions
 * - v12: + notes, and what was heard without snoring in monitoring_sessions
 *
 * Every schema change must bump [version] and add a [Migration] to [ALL_MIGRATIONS], or an [AutoMigration].
 * There is deliberately no destructive fallback: a missing migration fails loudly
 * instead of silently wiping the user's snoring history.
 */
@Database(
    entities = [SnoreEvent::class, ErrorLog::class, MonitoringSession::class, SessionTrace::class, Note::class],
    version = 12,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 8, to = 9, spec = AppDatabase.WithoutSnoringSeconds::class), AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11), AutoMigration(from = 11, to = 12)]
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun snoreDao(): SnoreDao
    abstract fun errorLogDao(): ErrorLogDao
    abstract fun sessionDao(): SessionDao
    abstract fun traceDao(): TraceDao
    abstract fun noteDao(): NoteDao

    @DeleteColumn(tableName = "snore_events", columnName = "snoringSeconds")
    class WithoutSnoringSeconds : AutoMigrationSpec

    companion object {
        const val DATABASE_NAME = "snore_detector_database"

        /** v1 -> v2: adds the error_logs table; snore_events is unchanged. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `error_logs` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`timestamp` INTEGER NOT NULL, " +
                        "`errorType` TEXT NOT NULL, " +
                        "`message` TEXT NOT NULL, " +
                        "`diagnosticDetails` TEXT NOT NULL, " +
                        "`component` TEXT NOT NULL)"
                )
            }
        }

        /** v2 -> v3: adds monitoring_sessions and near_misses, and links existing events to rebuilt nightly sessions. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `monitoring_sessions` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`startTime` INTEGER NOT NULL, " +
                        "`endTime` INTEGER NOT NULL, " +
                        "`monitoredMinutes` REAL NOT NULL, " +
                        "`snoreEventCount` INTEGER NOT NULL, " +
                        "`totalSnoreMinutes` REAL NOT NULL, " +
                        "`longestEpisodeSeconds` REAL NOT NULL, " +
                        "`avgPeakDb` REAL, " +
                        "`maxPeakDb` REAL, " +
                        "`backgroundDb` REAL, " +
                        "`appVersion` TEXT, " +
                        "`detectionSettings` TEXT, " +
                        "`isBackfilled` INTEGER NOT NULL, " +
                        "`tags` TEXT)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `near_misses` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`timestamp` INTEGER NOT NULL, " +
                        "`durationSeconds` REAL NOT NULL, " +
                        "`meanDb` REAL NOT NULL, " +
                        "`meanZcr` REAL NOT NULL, " +
                        "`meanBandEnergy` REAL NOT NULL, " +
                        "`meanLowFreqRatio` REAL NOT NULL, " +
                        "`audioFilePath` TEXT, " +
                        "`label` TEXT)"
                )
                db.execSQL("ALTER TABLE `snore_events` ADD COLUMN `sessionId` INTEGER")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_snore_events_sessionId` ON `snore_events` (`sessionId`)")
                SessionBackfill.run(db, TimeZone.getDefault())
            }
        }

        /** v3 -> v4: adds the values of the new detector. Existing rows keep null, because they were measured differently. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("peakDb REAL", "aboveRoomDb REAL", "likeness REAL", "snoreCount INTEGER").forEach {
                    db.execSQL("ALTER TABLE snore_events ADD COLUMN $it")
                }
                listOf("aboveRoomDb REAL", "likeness REAL", "repeats INTEGER", "reason TEXT").forEach {
                    db.execSQL("ALTER TABLE near_misses ADD COLUMN $it")
                }
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `session_traces` (" +
                        "`sessionId` INTEGER NOT NULL, `data` BLOB NOT NULL, PRIMARY KEY(`sessionId`))"
                )
            }
        }

        /** v4 -> v5: an episode can contain pauses now, and a session knows when it could not listen. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE snore_events ADD COLUMN snoringSeconds REAL")
                listOf("aboveRoomDb REAL", "mediaGapMinutes REAL", "microphoneGapMinutes REAL").forEach {
                    db.execSQL("ALTER TABLE monitoring_sessions ADD COLUMN $it")
                }
            }
        }

        /** v5 -> v6: near misses are gone. [ClipStorage] deletes their recordings. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) = db.execSQL("DROP TABLE IF EXISTS near_misses")
        }

        /** v6 -> v7: a recording has a whole episode now, and can be played from any moment of it. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                listOf("recordingStart INTEGER", "recordingSeconds REAL").forEach { db.execSQL("ALTER TABLE snore_events ADD COLUMN $it") }
            }
        }

        /** v7 -> v8: every second of a session belongs to an entry in History now, see [NightEntry]. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE monitoring_sessions ADD COLUMN gaps TEXT")
                GapBackfill.run(db)
            }
        }

        val ALL_MIGRATIONS: Array<Migration> =
            arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                // Another thread can have been faster. With two of them, a screen would not notice what the other one stores
                INSTANCE ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, DATABASE_NAME)
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
