package com.aistudio.snoredetector.afkwd.data

import androidx.compose.runtime.Immutable
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** The user's verdict on a [NearMiss]. */
enum class NearMissLabel { SNORE, NOT_SNORE }

/**
 * A sound that was loud enough and came close to counting as a snore.
 * Saved only when the user opts in, because it is often not snoring at all, for example speech.
 * The values from version 2.0 on are null for sounds that an early test version saved.
 */
@Immutable
@Entity(tableName = "near_misses")
data class NearMiss(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,                       // Start time (Epoch Millis)
    val durationSeconds: Double,
    val meanDb: Float,                         // Average level in dB
    val meanZcr: Float = 0f,                   // Unused since 2.0
    val meanBandEnergy: Float = 0f,            // Unused since 2.0
    val meanLowFreqRatio: Float = 0f,          // Unused since 2.0
    val audioFilePath: String? = null,
    val label: String? = null,                 // NearMissLabel name, null until reviewed
    val aboveRoomDb: Float? = null,            // The three criteria: loudness, ...
    val likeness: Float? = null,               // ... likeness 0..100 ...
    val repeats: Int? = null,                  // ... and the length of its series of similar sounds
    val reason: String? = null                 // Rejection name: what stopped it from counting
)

@Dao
interface NearMissDao {
    @Query("SELECT * FROM near_misses ORDER BY timestamp DESC")
    fun getAll(): Flow<List<NearMiss>>

    @Query("SELECT * FROM near_misses ORDER BY timestamp DESC")
    suspend fun getAllOnce(): List<NearMiss>

    @Insert
    suspend fun insert(nearMiss: NearMiss): Long

    @Query("UPDATE near_misses SET label = :label WHERE id = :id")
    suspend fun setLabel(id: Long, label: String?)

    @Query("DELETE FROM near_misses WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM near_misses")
    suspend fun deleteAll()

    /** The oldest unreviewed rows beyond the newest [keep]. Reviewed ones stay: they are the user's work. */
    @Query("SELECT * FROM near_misses WHERE label IS NULL ORDER BY timestamp DESC LIMIT -1 OFFSET :keep")
    suspend fun getSurplus(keep: Int): List<NearMiss>
}
