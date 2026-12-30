package com.aistudio.snoredetector.afkwd.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.HeardSound
import com.aistudio.snoredetector.afkwd.dsp.Hearing
import com.aistudio.snoredetector.afkwd.dsp.Listener
import com.aistudio.snoredetector.afkwd.dsp.Opinion
import com.aistudio.snoredetector.afkwd.dsp.Rejection
import com.aistudio.snoredetector.afkwd.dsp.Sound
import com.aistudio.snoredetector.afkwd.dsp.SoundWord
import com.aistudio.snoredetector.afkwd.dsp.findEpisodes
import com.aistudio.snoredetector.afkwd.dsp.inARow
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
    /** This and [series] are what the listener in use says, see [judgedBy]. */
    override val likeness: Float,
    override val series: Int,
    /** Why it doesn't count with the settings in use, or null for a snore. */
    val rejection: Rejection?,
    override val flaw: Rejection? = rejection?.takeIf { it.isFlaw },
    /** What Classic says, whoever judges. Like [hearing], this never changes. */
    val classic: Opinion = Opinion(likeness.toInt(), series),
    override val hearing: Hearing? = null,
    /** How many sounds in a row the network takes for snoring. */
    val inARow: Int = 1
) : HeardSound {
    override val endMillis get() = startMillis + (seconds * 1000).toLong()
    val isSnore get() = rejection == null

    companion object {
        fun of(sound: Sound, config: DetectionConfig) = TracePoint(
            sound.startMillis, sound.seconds, sound.loudness, sound.likeness, sound.series,
            rejection = if (sound.isSnore) null else sound.missing(config) ?: Rejection.NOT_REPEATED, flaw = sound.flaw,
            classic = sound.classic, hearing = sound.hearing, inARow = sound.inARow
        )
    }
}

/**
 * The same sounds with the likeness and the repetition as [listener] sees them. Where the network has not listened, Classic judges.
 *
 * @receiver sounds in the order in which they began, heard without a pause
 */
fun List<TracePoint>.judgedBy(listener: Listener): List<TracePoint> {
    val inARow = if (any { it.hearing != null }) inARow() else null
    return mapIndexed { index, sound ->
        val row = inARow?.get(index) ?: 1
        val opinion = listener.judge(sound.classic, sound.hearing?.let { Opinion(it.likeness, row) })
        // Most nights stay as they are, and then nothing is copied
        if (sound.likeness.toInt() == opinion.likeness && sound.series == opinion.series && sound.inARow == row) sound
        else sound.copy(likeness = opinion.likeness.toFloat(), series = opinion.series, inARow = row)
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
            Gap.DELETED -> 4f
        }

        fun gapOf(value: Float): Gap? = Gap.entries.firstOrNull { gapValue(it) == value }
    }
}

/**
 * Packs a [Trace] into ten bytes per sound: time (0.1 s, three bytes), length (0.1 s), loudness (0.25 dB),
 * what Classic says about it (likeness in percent, and the length of its series), its flaw and why it doesn't count
 * in one byte, and what the network says (likeness, and what it hears instead of a snore). Values are rounded down, so that a sound never reaches a threshold here that it had missed. The start of the
 * trace is rounded in the same way, and with it the sounds have the tenths that [findEpisodes] works with.
 */
object TraceCodec {
    private const val VERSION: Byte = 4

    /** Until beta 24 there was only Classic. */
    private const val WITHOUT_NETWORK: Byte = 3

    /** Betas 5 to 8 counted the other similar sounds within half a minute, without the sound itself. */
    private const val WITHOUT_ITSELF: Byte = 1
    private const val HEADER = 1 + 8 + 4 + 4
    private const val BYTES_PER_POINT = 10

    /** Instead of a likeness, if the network has not listened. */
    private const val NOT_HEARD = 255
    private const val MAX_TENTHS = 0xFFFFFF

    fun encode(trace: Trace): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER + trace.points.size * BYTES_PER_POINT + trace.roomDb.size)
        val start = trace.startMillis / 100 * 100
        buffer.put(VERSION).putLong(start).putInt(trace.points.size).putInt(trace.roomDb.size)
        for (point in trace.points) {
            val tenths = ((point.startMillis - start) / 100).coerceIn(0, MAX_TENTHS.toLong()).toInt()
            buffer.put((tenths shr 16).toByte()).put((tenths shr 8).toByte()).put(tenths.toByte())
            buffer.put(byte(point.seconds * 10)).put(byte(point.loudness * 4)).put(point.classic.likeness.toByte())
            buffer.put(byte(point.classic.series.toFloat())).put((number(point.flaw) * 16 + number(point.rejection)).toByte())
            buffer.put((point.hearing?.likeness ?: NOT_HEARD).toByte()).put(((point.hearing?.word?.ordinal ?: -1) + 1).toByte())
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
        val hasNetwork = version > WITHOUT_NETWORK
        val bytesPerPoint = if (hasNetwork) BYTES_PER_POINT else BYTES_PER_POINT - 2
        if (points < 0 || minutes < 0 || data.size.toLong() != HEADER + points.toLong() * bytesPerPoint + minutes) return null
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
                val likeness = if (hasNetwork) next() else NOT_HEARD
                val word = if (hasNetwork) SoundWord.entries.getOrNull(next() - 1) else null
                point.copy(
                    rejection = rejection, flaw = rejection(last / 16) ?: rejection?.takeIf { it.isFlaw },
                    hearing = if (likeness == NOT_HEARD) null else Hearing(likeness, word)
                )
            },
            roomDb = List(minutes) { next().toFloat() }
        )
    }

    private fun byte(value: Float) = value.toInt().coerceIn(0, 255).toByte()
    private fun number(rejection: Rejection?) = (rejection?.ordinal ?: -1) + 1
    private fun rejection(number: Int) = Rejection.entries.getOrNull(number - 1)
}
