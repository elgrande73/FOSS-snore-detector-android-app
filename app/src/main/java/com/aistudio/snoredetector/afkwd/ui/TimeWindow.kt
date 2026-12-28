package com.aistudio.snoredetector.afkwd.ui

import java.util.TimeZone
import kotlin.math.roundToLong

// Which part of a session a chart shows, as a range of epoch milliseconds.

val LongRange.length: Long get() = last - first

/** Zooms in by [factor] (out if it is below 1) and keeps [at] in its place on the screen. */
fun LongRange.zoomed(factor: Float, at: Long, limits: LongRange, shortest: Long = 20_000L): LongRange {
    val newLength = (length / factor.toDouble()).roundToLong().coerceIn(minOf(shortest, limits.length), limits.length)
    val before = ((at - first).toDouble() / length.coerceAtLeast(1) * newLength).roundToLong()
    return (at - before..at - before + newLength).within(limits)
}

/** Where the moments of [window] are on something that is [width] pixels wide, of which the first [inset] are taken. */
class TimeScale(private val window: LongRange, private val inset: Float, private val width: Float) {
    private val room = (width - inset).coerceAtLeast(1f)

    fun x(millis: Long): Float = inset + (millis - window.first).toFloat() / window.length.coerceAtLeast(1) * room
    fun millis(x: Float): Long = window.first + millisIn(x - inset).coerceIn(0, window.length)

    /** How much time [pixels] stand for. */
    fun millisIn(pixels: Float): Long = (pixels / room * window.length).toLong()
}

/** Moves the window by [millis] without leaving [limits]. */
fun LongRange.moved(millis: Long, limits: LongRange): LongRange = (first + millis..last + millis).within(limits)

private fun LongRange.within(limits: LongRange): LongRange = when {
    first < limits.first -> limits.first..limits.first + length
    last > limits.last -> limits.last - length..limits.last
    else -> this
}

private val TICK_SECONDS = longArrayOf(1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600, 7200, 10800, 14400, 21600)

/** Round times inside the window, [most] at the most, for labelling its time axis. */
fun LongRange.ticks(most: Int, zone: TimeZone = TimeZone.getDefault()): List<Long> {
    val step = 1000L * (TICK_SECONDS.firstOrNull { length / (it * 1000L) < most } ?: TICK_SECONDS.last())
    // Counted from local midnight, so that every other hour is an even one
    val offset = zone.getOffset(first)
    val start = Math.floorDiv(first + offset + step - 1, step) * step - offset
    return generateSequence(start) { it + step }.takeWhile { it <= last }.toList()
}
