package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import java.util.TimeZone
import kotlin.math.roundToLong

// Which part of a session a chart shows, as a range of epoch milliseconds.

val LongRange.length: Long get() = last - first

/** Zooms in by [factor] (out if it is below 1) and keeps [at] in its place on the screen. */
fun LongRange.zoomed(factor: Float, at: Long, limits: LongRange): LongRange = resized((length / factor.toDouble()).roundToLong(), at, limits)

/** Makes the window [wanted] milliseconds long, as far as that is possible, and keeps [at] in its place on the screen. */
fun LongRange.resized(wanted: Long, at: Long, limits: LongRange): LongRange {
    val newLength = wanted.coerceIn(minOf(SHORTEST_WINDOW_MILLIS, limits.length), limits.length)
    val before = ((at - first).toDouble() / length.coerceAtLeast(1) * newLength).roundToLong()
    return (at - before..at - before + newLength).within(limits)
}

private const val SHORTEST_WINDOW_MILLIS = 20_000L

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

/** The part of a night that charts show: all of it, or a window that can be moved and zoomed. In it, the user can mark a part. */
@Stable
class VisiblePart(limits: LongRange) {
    /** The whole night. Grows while it is going on. */
    var limits by mutableStateOf(limits)
    private var part by mutableStateOf<LongRange?>(null)

    val window: LongRange get() = part ?: limits
    val isAll: Boolean get() = part == null
    val middle: Long get() = window.let { (it.first + it.last) / 2 }

    /** Lengths to choose from, longest first, besides the whole night. */
    val levels: List<Long> get() = LEVELS.filter { it * 1.5 < limits.length }

    /** Zooms in by [factor], or out if it is below 1. What is at [at] stays where it is on the screen. */
    fun zoom(factor: Float, at: Long) = show(window.zoomed(factor, at, limits))

    fun zoomTo(length: Long, at: Long) = show(window.resized(length, at, limits))

    /** For a double tap. Does nothing once the shortest of [levels] is reached. */
    fun zoomToNextLevel(at: Long) {
        levels.firstOrNull { it * 1.5 < window.length }?.let { zoomTo(it, at) }
    }

    /** @return how far it went, which is less at the ends of the night */
    fun move(millis: Long): Long {
        val before = window.first
        show(window.moved(millis, limits))
        return window.first - before
    }

    fun center(at: Long) = move(at - middle)

    /** Shows [range] with a little of what was before and after it. */
    fun focusOn(range: LongRange) = show(window.resized(maxOf(range.length * 6 / 5, MINUTE), range.first, limits)).also { center((range.first + range.last) / 2) }

    fun showAll() {
        part = null
    }

    fun show(window: LongRange) {
        part = window.takeIf { it.length < limits.length }
    }

    /** What lies between two borders that the user has set, or null if nothing is marked. */
    var marked by mutableStateOf<LongRange?>(null)
        private set

    /** Puts the borders around [range], and shows it with enough room to move them. */
    fun mark(range: LongRange) {
        val from = range.first.coerceIn(limits.first, limits.last - SHORTEST_PART_MILLIS)
        val whole = from..range.last.coerceIn(from + SHORTEST_PART_MILLIS, limits.last)
        restoreMarked(whole)
        if (whole == limits) return showAll()
        val isEasyToSee = whole.first >= window.first && whole.last <= window.last && whole.length * 5 >= window.length
        if (!isEasyToSee) show(window.resized(maxOf(whole.length * 2, MINUTE), whole.first, limits)).also { center((whole.first + whole.last) / 2) }
    }

    fun restoreMarked(range: LongRange?) {
        marked = range
    }

    /** The two borders never change their places. */
    fun moveBorder(border: Border, to: Long) {
        val range = marked ?: return
        marked = when (border) {
            Border.START -> to.coerceIn(minOf(limits.first, range.first), range.last - SHORTEST_PART_MILLIS)..range.last
            Border.END -> range.first..to.coerceIn(range.first + SHORTEST_PART_MILLIS, maxOf(limits.last, range.last))
        }
    }

    fun unmark() {
        marked = null
    }

    companion object {
        private const val MINUTE = 60_000L
        private const val SHORTEST_PART_MILLIS = 1_000L
        private val LEVELS = listOf(60 * MINUTE, 10 * MINUTE, MINUTE)
    }
}

/**
 * @param key what the charts are about. For another one, everything is shown again.
 * @param focus what to show first, if that is not everything
 */
@Composable
fun rememberVisiblePart(key: String, limits: LongRange, focus: LongRange? = null): VisiblePart {
    val visible = rememberSaveable(
        key, focus,
        saver = listSaver<VisiblePart, Any>(
            save = { listOf(key, focus.toString(), it.isAll, it.window.first, it.window.last) + it.marked?.let { part -> listOf(part.first, part.last) }.orEmpty() },
            // The same place on the screen can have another night by then
            restore = { saved ->
                val (of, first, isAll, from, until) = saved
                if (of == key && first == focus.toString()) VisiblePart(limits).apply {
                    if (isAll != true) show((from as Long..until as Long).moved(0, limits))
                    if (saved.size > 5) restoreMarked(saved[5] as Long..saved[6] as Long)
                } else null
            }
        )
    ) { VisiblePart(limits).apply { focus?.let(::focusOn) } }
    SideEffect { visible.limits = limits }
    return visible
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
