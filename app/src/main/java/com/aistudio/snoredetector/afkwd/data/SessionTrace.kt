package com.aistudio.snoredetector.afkwd.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.groupIntoEpisodes
import com.aistudio.snoredetector.afkwd.dsp.rejection
import java.nio.ByteBuffer

/** Everything heard during one session, packed by [TraceCodec]. A night takes well under 100 KB. */
@Entity(tableName = "session_traces")
class SessionTrace(@PrimaryKey val sessionId: Long, val data: ByteArray)

@Dao
interface TraceDao {
    @Query("SELECT * FROM session_traces WHERE sessionId = :sessionId")
    suspend fun get(sessionId: Long): SessionTrace?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(trace: SessionTrace)

    /** Traces belong to their session and go with it. */
    @Query("DELETE FROM session_traces WHERE sessionId NOT IN (SELECT id FROM monitoring_sessions)")
    suspend fun deleteOrphans()
}

/** A sound in a [Trace], with the values of the three criteria. */
data class TracePoint(
    val timeMillis: Long,
    val seconds: Float,
    val loudness: Float,
    val likeness: Float,
    /** Length of its series of similar sounds. */
    val series: Int,
    /** Null for a snore. */
    val rejection: Rejection?
) {
    val endMillis get() = timeMillis + (seconds * 1000).toLong()
    val isSnore get() = rejection == null

    fun meets(config: DetectionConfig) =
        loudness >= config.minLoudness && likeness >= config.minLikeness && series >= config.minSeries

    companion object {
        fun of(sound: Sound, config: DetectionConfig) = TracePoint(
            sound.startMillis, sound.seconds, sound.loudness, sound.likeness, sound.series, sound.rejection(config)
        )
    }
}

/**
 * What a session sounded like: every sound, oldest first, and the level of the room once a minute.
 * A minute without listening has a [gapValue] instead.
 */
class Trace(val startMillis: Long, val points: List<TracePoint>, val roomDb: List<Float>) {
    /** Times without listening, with their reason. */
    fun gaps(): List<Pair<LongRange, Gap>> {
        val gaps = ArrayList<Pair<LongRange, Gap>>()
        roomDb.forEachIndexed { minute, value ->
            val gap = gapOf(value) ?: return@forEachIndexed
            val start = startMillis + minute * ROOM_STEP_MILLIS
            val last = gaps.lastOrNull()
            if (last != null && last.first.last == start && last.second == gap) {
                gaps[gaps.lastIndex] = last.first.first..start + ROOM_STEP_MILLIS to gap
            } else {
                gaps += start..start + ROOM_STEP_MILLIS to gap
            }
        }
        return gaps
    }

    /** The episodes of snores that [isSnore] accepts, in the same way as [SnoreMonitor] forms them. */
    fun episodes(isSnore: (TracePoint) -> Boolean): List<List<TracePoint>> =
        points.filter(isSnore).groupIntoEpisodes({ it.timeMillis }, { it.endMillis })

    companion object {
        const val ROOM_STEP_MILLIS = 60_000L

        /** Far below any level of a room. Without a known reason it is the microphone. */
        fun gapValue(gap: Gap?): Float = if (gap == Gap.MEDIA) 1f else 0f

        fun gapOf(value: Float): Gap? = when (value) {
            1f -> Gap.MEDIA
            0f -> Gap.MICROPHONE
            else -> null
        }
    }
}

/**
 * Packs a [Trace] into eight bytes per sound: time (0.1 s, three bytes), length (0.1 s),
 * loudness (0.25 dB), likeness (percent), length of its series and what stopped it from being a snore.
 * Values are rounded down, so that a sound never reaches a threshold here that it had missed.
 */
object TraceCodec {
    private const val VERSION: Byte = 2

    /** Betas 5 to 8 counted the other similar sounds within half a minute, without the sound itself. */
    private const val OLDER_VERSION: Byte = 1
    private const val HEADER = 1 + 8 + 4 + 4
    private const val BYTES_PER_POINT = 8
    private const val MAX_TENTHS = 0xFFFFFF

    fun encode(trace: Trace): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER + trace.points.size * BYTES_PER_POINT + trace.roomDb.size)
        buffer.put(VERSION).putLong(trace.startMillis).putInt(trace.points.size).putInt(trace.roomDb.size)
        for (point in trace.points) {
            val tenths = ((point.timeMillis - trace.startMillis) / 100).coerceIn(0, MAX_TENTHS.toLong()).toInt()
            buffer.put((tenths shr 16).toByte()).put((tenths shr 8).toByte()).put(tenths.toByte())
            buffer.put(byte(point.seconds * 10)).put(byte(point.loudness * 4)).put(byte(point.likeness))
            buffer.put(byte(point.series.toFloat())).put(((point.rejection?.ordinal ?: -1) + 1).toByte())
        }
        for (level in trace.roomDb) buffer.put(byte(level))
        return buffer.array()
    }

    /** @return null if the data was written by a newer version or is damaged. */
    fun decode(data: ByteArray): Trace? {
        val buffer = ByteBuffer.wrap(data)
        if (data.size < HEADER) return null
        val version = buffer.get()
        if (version != VERSION && version != OLDER_VERSION) return null
        val start = buffer.long
        val points = buffer.int
        val minutes = buffer.int
        if (points < 0 || minutes < 0 || data.size.toLong() != HEADER + points.toLong() * BYTES_PER_POINT + minutes) return null
        fun next() = buffer.get().toInt() and 0xFF
        return Trace(
            startMillis = start,
            points = List(points) {
                val tenths = (next() shl 16) or (next() shl 8) or next()
                TracePoint(
                    timeMillis = start + tenths * 100L,
                    seconds = next() / 10f,
                    loudness = next() / 4f,
                    likeness = next().toFloat(),
                    series = next() + if (version == OLDER_VERSION) 1 else 0,
                    rejection = Rejection.entries.getOrNull(next() - 1)
                )
            },
            roomDb = List(minutes) { next().toFloat() }
        )
    }

    private fun byte(value: Float) = value.toInt().coerceIn(0, 255).toByte()
}
