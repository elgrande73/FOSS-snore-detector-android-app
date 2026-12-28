package com.aistudio.snoredetector.afkwd.data

import com.aistudio.snoredetector.afkwd.dsp.LevelScale
import kotlin.math.roundToInt

/** What a level means in a bedroom at night. */
enum class RoomNoise {
    QUIET, SOME, LOUD;

    companion object {
        /** From here on, faint snores don't stand out any more. */
        const val LOUD_DB = 46f

        fun of(db: Float): RoomNoise = if (db < 36) QUIET else if (db < LOUD_DB) SOME else LOUD
    }
}

/**
 * How loud the room was in the course of a night. It is stored once a minute, see [Trace.roomDb], and went
 * from one level to the next in between. What was before a time without listening says nothing about afterwards.
 */
class RoomCurve(traces: List<Trace>) {
    private class Point(val timeMillis: Long, val db: Float, /** Nobody listened between the one before and this one. */ val isFirst: Boolean)

    private val points: List<Point> = traces.sortedBy { it.startMillis }.flatMap { trace ->
        var isFirst = true
        trace.roomDb.mapIndexedNotNull { minute, db ->
            if (Trace.gapOf(db) != null) null.also { isFirst = true }
            else Point(trace.startMillis + minute * STEP + STEP / 2, db, isFirst).also { isFirst = false }
        }
    }

    /** The level at [millis], and that of a very quiet bedroom if nobody knows. */
    fun at(millis: Long): Float {
        val index = points.binarySearchBy(millis) { it.timeMillis }.let { if (it < 0) -it - 1 else it }
        val next = points.getOrNull(index)
        val before = points.getOrNull(index - 1)
        return when {
            next == null -> before?.db ?: LevelScale.QUIETEST_DB
            before == null -> next.db
            // Half a minute around a level still belongs to it
            next.isFirst -> if (millis - before.timeMillis <= STEP / 2) before.db else next.db
            else -> before.db + (next.db - before.db) * (millis - before.timeMillis) / (next.timeMillis - before.timeMillis)
        }
    }

    /** The moments between [from] and [until] at which the line of the curve can bend. */
    fun bends(from: Long, until: Long): List<Long> = points.map { it.timeMillis }.filter { it in from..until }

    /** What it was like most of the time, in dB. Null if nobody knows. */
    val usual: Int? = points.map { it.db }.sorted().let { if (it.isEmpty()) null else it[it.size / 2].roundToInt() }

    /** Null unless it was loud for long enough to miss snoring. */
    val loud: LoudTime? = points.filter { it.db >= RoomNoise.LOUD_DB }.takeIf { it.size >= LOUD_MINUTES }?.let { loud ->
        LoudTime(loud.first().timeMillis - STEP / 2, loud.last().timeMillis + STEP / 2, loud.size, loud.maxOf { it.db }.roundToInt())
    }

    /** @param minutes for how long it was loud between its start and its end */
    data class LoudTime(val startMillis: Long, val endMillis: Long, val minutes: Int, val loudest: Int) {
        /** Whether it was loud nearly all of that time. */
        val isOneStretch: Boolean get() = minutes * STEP >= (endMillis - startMillis) * 0.8
    }

    private companion object {
        const val STEP = Trace.ROOM_STEP_MILLIS
        const val LOUD_MINUTES = 10
    }
}
