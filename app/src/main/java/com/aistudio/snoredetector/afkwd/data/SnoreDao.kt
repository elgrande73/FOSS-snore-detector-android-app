package com.aistudio.snoredetector.afkwd.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for handling Database operations on snoring events.
 */
@Dao
interface SnoreDao {

    @Query("SELECT * FROM snore_events ORDER BY timestamp DESC")
    fun getAllEvents(): Flow<List<SnoreEvent>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(event: SnoreEvent): Long

    @Query("DELETE FROM snore_events WHERE id = :id")
    suspend fun deleteEventById(id: Int)

    @Query("SELECT EXISTS(SELECT 1 FROM snore_events WHERE id = :id)")
    suspend fun hasEvent(id: Int): Boolean

    @Query("SELECT audioFilePath FROM snore_events WHERE audioFilePath IS NOT NULL")
    suspend fun getRecordingPaths(): List<String>

    @Query("SELECT * FROM snore_events WHERE audioFilePath IS NOT NULL AND timestamp < :timestamp")
    suspend fun getRecordedBefore(timestamp: Long): List<SnoreEvent>

    @Query("SELECT * FROM snore_events WHERE audioFilePath IS NOT NULL AND sessionId = :sessionId")
    suspend fun getRecorded(sessionId: Long): List<SnoreEvent>

    @Query("UPDATE snore_events SET audioFilePath = NULL WHERE id IN (:ids)")
    suspend fun removeRecordings(ids: List<Int>)

    @Query("DELETE FROM snore_events")
    suspend fun deleteAllEvents()
}
