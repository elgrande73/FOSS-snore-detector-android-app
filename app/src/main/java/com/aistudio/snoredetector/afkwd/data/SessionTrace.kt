package com.aistudio.snoredetector.afkwd.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.HeardSound
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.findEpisodes
import com.aistudio.snoredetector.afkwd.dsp.missing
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
    override val startMillis: Long,
    val seconds: Float,
    override val loudness: Float,
    override val likeness: Float,
    override val series: Int,
    /** Why it doesn't count with the settings in use, or null for a snore. The other values never change. */
    val rejection: Rejection?,
    override val flaw: Rejection? = rejection?.takeIf { it.isFlaw }
) : HeardSound {
    override val endMillis get() = startMillis + (seconds * 1000).toLong()
    val isSnore get() = rejection == null

    companion object {
        fun of(sound: Sound, config: DetectionConfig) = TracePoint(
            sound.startMillis, sound.seconds, sound.loudness, sound.likeness, sound.series,
            rejection = if (sound.isSnore) null else sound.missing(config) ?: Rejection.NOT_REPEATED, flaw = sound.flaw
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

    companion object {
        const val ROOM_STEP_MILLIS = 60_000L

        /** Far below any level of a room. */
        fun gapValue(gap: Gap): Float = when (gap) {
            Gap.MICROPHONE -> 0f
            Gap.MEDIA -> 1f
            Gap.INTERRUPTED -> 2f
            Gap.CALL -> 3f
        }

        fun gapOf(value: Float): Gap? = Gap.entries.firstOrNull { gapValue(it) == value }
    }
}

/**
 * Packs a [Trace] into eight bytes per sound: time (0.1 s, three bytes), length (0.1 s),
 * loudness (0.25 dB), likeness (percent), length of its series, and in the last one its flaw and why it doesn't count.
 * Values are rounded down, so that a sound never reaches a threshold here that it had missed. The start of the
 * trace is rounded in the same way, and with it the sounds have the tenths that [findEpisodes] works with.
 */
object TraceCodec {
    private const val VERSION: Byte = 3

    /** Betas 5 to 8 counted the other similar sounds within half a minute, without the sound itself. */
    private const val WITHOUT_ITSELF: Byte = 1
    private const val HEADER = 1 + 8 + 4 + 4
    private const val BYTES_PER_POINT = 8
    private const val MAX_TENTHS = 0xFFFFFF

    fun encode(trace: Trace): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER + trace.points.size * BYTES_PER_POINT + trace.roomDb.size)
        val start = trace.startMillis / 100 * 100
        buffer.put(VERSION).putLong(start).putInt(trace.points.size).putInt(trace.roomDb.size)
        for (point in trace.points) {
            val tenths = ((point.startMillis - start) / 100).coerceIn(0, MAX_TENTHS.toLong()).toInt()
            buffer.put((tenths shr 16).toByte()).put((tenths shr 8).toByte()).put(tenths.toByte())
            buffer.put(byte(point.seconds * 10)).put(byte(point.loudness * 4)).put(byte(point.likeness))
            buffer.put(byte(point.series.toFloat())).put((number(point.flaw) * 16 + number(point.rejection)).toByte())
        }
        for (level in trace.roomDb) buffer.put(byte(level))
        return buffer.array()
    }

    /** @return null if the data was written by a newer version or is damaged. */
    fun decode(data: ByteArray): Trace? {
        val buffer = ByteBuffer.wrap(data)
        if (data.size < HEADER) return null
        val version = buffer.get()
        if (version !in 1..VERSION) return null
        // Up to beta 20 it was no whole tenth. Then the same sounds would be at other times after storing them again
        val start = buffer.long / 100 * 100
        val points = buffer.int
        val minutes = buffer.int
        if (points < 0 || minutes < 0 || data.size.toLong() != HEADER + points.toLong() * BYTES_PER_POINT + minutes) return null
        fun next() = buffer.get().toInt() and 0xFF
        return Trace(
            startMillis = start,
            points = List(points) {
                val tenths = (next() shl 16) or (next() shl 8) or next()
                val point = TracePoint(
                    startMillis = start + tenths * 100L,
                    seconds = next() / 10f,
                    loudness = next() / 4f,
                    likeness = next().toFloat(),
                    series = next() + if (version == WITHOUT_ITSELF) 1 else 0,
                    rejection = null
                )
                val last = next()
                // Up to beta 22, the flaw of a sound is only known if it didn't count because of it
                val rejection = rejection(last % 16)
                point.copy(rejection = rejection, flaw = rejection(last / 16) ?: rejection?.takeIf { it.isFlaw })
            },
            roomDb = List(minutes) { next().toFloat() }
        )
    }

    private fun byte(value: Float) = value.toInt().coerceIn(0, 255).toByte()
    private fun number(rejection: Rejection?) = (rejection?.ordinal ?: -1) + 1
    private fun rejection(number: Int) = Rejection.entries.getOrNull(number - 1)
}
