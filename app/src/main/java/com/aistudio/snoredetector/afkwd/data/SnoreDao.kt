package com.aistudio.snoredetector.afkwd.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for handling Database operations on snoring events.
 */
@Dao
interface SnoreDao {

    @Query("SELECT * FROM snore_events ORDER BY timestamp DESC")
    fun getAllEvents(): Flow<List<SnoreEvent>>

    @Query("SELECT * FROM snore_events ORDER BY timestamp DESC")
    suspend fun getAllEventsOnce(): List<SnoreEvent>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(event: SnoreEvent): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvents(events: List<SnoreEvent>)

    @Query("DELETE FROM snore_events WHERE id IN (:ids)")
    suspend fun deleteEvents(ids: List<Int>)

    /** @return 0 if the entry was deleted meanwhile */
    @Update
    suspend fun updateEvent(event: SnoreEvent): Int

    @Query("SELECT audioFilePath FROM snore_events WHERE audioFilePath IS NOT NULL")
    suspend fun getRecordingPaths(): List<String>

    @Query("SELECT * FROM snore_events WHERE audioFilePath IS NOT NULL AND timestamp < :timestamp")
    suspend fun getRecordedBefore(timestamp: Long): List<SnoreEvent>

    /** Only betas of 2.0 noted when the recording of an episode begins. */
    @Query("SELECT * FROM snore_events WHERE recordingStart IS NOT NULL")
    suspend fun getEventsOfBetas(): List<SnoreEvent>

    @Query("UPDATE snore_events SET audioFilePath = NULL WHERE id IN (:ids)")
    suspend fun removeRecordings(ids: List<Int>)

    @Query("DELETE FROM snore_events")
    suspend fun deleteAllEvents()
}
