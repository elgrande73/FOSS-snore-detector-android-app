package com.aistudio.snoredetector.afkwd.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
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
 *
 * Every schema change must bump [version] and add a [Migration] to [ALL_MIGRATIONS].
 * There is deliberately no destructive fallback: a missing migration fails loudly
 * instead of silently wiping the user's snoring history.
 */
@Database(
    entities = [SnoreEvent::class, ErrorLog::class, MonitoringSession::class, NearMiss::class, SessionTrace::class],
    version = 5,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun snoreDao(): SnoreDao
    abstract fun errorLogDao(): ErrorLogDao
    abstract fun sessionDao(): SessionDao
    abstract fun nearMissDao(): NearMissDao
    abstract fun traceDao(): TraceDao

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

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                .addMigrations(*ALL_MIGRATIONS)
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
