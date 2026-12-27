package com.aistudio.snoredetector.afkwd.data

import androidx.compose.runtime.Immutable
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import com.aistudio.snoredetector.afkwd.dsp.SoundFeatures
import kotlinx.coroutines.flow.Flow

/** The user's verdict on a [NearMiss]. */
enum class NearMissLabel { SNORE, NOT_SNORE }

/**
 * A sound that was loud and long enough to be a snore but failed another detection criterion.
 * Saved only when the user opts in, because it is often not snoring at all, for example speech.
 */
@Immutable
@Entity(tableName = "near_misses")
data class NearMiss(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,                       // Start time (Epoch Millis)
    val durationSeconds: Double,
    val meanDb: Float,
    val meanZcr: Float,
    val meanBandEnergy: Float,
    val meanLowFreqRatio: Float,
    val audioFilePath: String? = null,
    val label: String? = null                  // NearMissLabel name, null until reviewed
) {
    val features: SoundFeatures get() = SoundFeatures(meanDb, meanZcr, meanBandEnergy, meanLowFreqRatio)
}

val SnoreEvent.features: SoundFeatures get() = SoundFeatures(maxDb, meanZcr, meanBandEnergy, meanLowFreqRatio)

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
