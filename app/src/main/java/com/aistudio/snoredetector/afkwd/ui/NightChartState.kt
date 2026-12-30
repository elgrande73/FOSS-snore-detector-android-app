package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import com.aistudio.snoredetector.afkwd.data.EntrySound
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel

/** Whoever wants to hear a section again starts it from the beginning, even if a moment of it is left. */
private const val ALMOST_OVER_MILLIS = 300L

/** What is closer to the start of a section is still its start. */
private const val AT_START_MILLIS = 2_000L

/**
 * A night on the screen. One of its sections is always selected: the one in which the play line stands.
 * So there is nothing else that would have to be kept in step with the line.
 */
@Stable
class NightChartState(
    private val viewModel: SnoreViewModel,
    val history: History,
    val night: HistoryNight,
    private val line: PlayLine,
    val window: ChartWindow
) : ChartSelection {
    private val episodes = night.entries.filterIsInstance<NightEntry.Snoring>()
    override val hasLine: Boolean get() = line.hasLine
    val visible: VisiblePart get() = window.visible
    override val isPlaying: Boolean get() = line.isPlaying

    /** Where the line stands. At first, that is at the first snoring that can be heard. */
    val place: Long get() = line.place ?: startOf(episodes.firstOrNull(::canPlay) ?: episodes.firstOrNull() ?: night.entries.first())
    val section: NightEntry get() = night.entryAt(place)

    /** What the user has marked, if there is something. Then the buttons are about that. */
    val markedPart = MarkedPart(viewModel, night, window)
    private val isMarking: Boolean get() = visible.marked != null

    fun canPlay(entry: NightEntry): Boolean = soundOf(entry) != null
    override val canPlay: Boolean get() = if (isMarking) markedPart.canPlay else canPlay(section)

    private fun soundOf(entry: NightEntry): EntrySound? = when (entry) {
        is NightEntry.Snoring -> history.sounds[entry.event.id]
        is NightEntry.Quiet -> entry.sound
        is NightEntry.NotMonitored -> null
    }

    /** Where the line has to stand to select [entry]. What is close to an episode still belongs to it. */
    private fun startOf(entry: NightEntry): Long =
        if (entry is NightEntry.Snoring) soundOf(entry)?.startMillis ?: entry.startMillis
        else minOf(entry.startMillis + AT_START_MILLIS, (entry.startMillis + entry.endMillis) / 2)

    /** What is playing goes on from there, if there is something to hear. */
    fun moveTo(millis: Long) {
        viewModel.movePlayLine(millis, night.sound)
        if (millis !in visible.window) window.change { center(millis) }
    }

    /**
     * Most episodes are thinner than a finger, so a tap finds the one next to it as well, and starts at
     * its beginning. Where there is more room, it leads to exactly this moment.
     *
     * @param reachMillis the time that a finger covers
     */
    fun tap(millis: Long, reachMillis: Long) {
        if (isMarking) return moveTo(millis)
        // Nobody knows what was between the episodes of version 1
        val episode = night.episodeNear(millis, if (night.isComplete) reachMillis / 2 else Long.MAX_VALUE)
        val isExact = episode == null || (millis in episode.startMillis..episode.endMillis && episode.endMillis - episode.startMillis >= reachMillis)
        moveTo(if (isExact) millis else startOf(episode!!))
    }

    fun lookCloser(at: Long) = window.change { zoomToNextLevel(at) }

    /** To the next section, whatever it is. Only a pause of a few seconds is skipped. */
    fun selectNeighbour(step: Int) {
        val entries = if (step > 0) night.entries else night.entries.asReversed()
        entries.drop(entries.indexOf(section) + 1).firstOrNull { night.entryAt(startOf(it)) == it }?.let { moveTo(startOf(it)) }
    }

    /** Whether there is another section of the same color. */
    fun hasOthersLike(entry: NightEntry): Boolean = night.entries.count { NightColor.of(it) == NightColor.of(entry) } > 1

    /** To the next section of this [color], or to the last one. */
    fun select(color: NightColor) {
        val choices = night.entries.filter { NightColor.of(it) == color }
        if (NightColor.of(section) != color) (choices.firstOrNull { it.startMillis >= section.startMillis } ?: choices.lastOrNull())?.let { moveTo(startOf(it)) }
    }

    /** The section of the same color that [skip] leads to. While something is playing, only one that can be heard. */
    private fun neighbour(step: Int): NightEntry? {
        val color = NightColor.of(section)
        val choices = night.entries.filter { NightColor.of(it) == color && (!isPlaying || canPlay(it)) }
        val from = section.startMillis
        return if (step > 0) choices.firstOrNull { it.startMillis > from }
        else choices.lastOrNull { it.startMillis < from || (it.startMillis == from && place - startOf(it) > AT_START_MILLIS) }
    }

    override fun canSkip(step: Int): Boolean = neighbour(step) != null

    override fun skip(step: Int) {
        neighbour(step)?.let { moveTo(startOf(it)) }
    }

    /** From the line on, and then whatever was recorded next. */
    override fun playOrPause() {
        if (isPlaying) return viewModel.stopAudio()
        if (isMarking) return markedPart.playOrPause()
        val own = soundOf(section) ?: return
        viewModel.playNight(night.sound ?: return, place.takeIf { it >= own.startMillis && it < own.endMillis - ALMOST_OVER_MILLIS } ?: own.startMillis)
    }

    /** How far the line is into the selected section, in seconds, or null if it waits at its start. */
    val passedSeconds: Long?
        get() = (place - section.startMillis).coerceIn(0, section.endMillis - section.startMillis).takeIf { isPlaying || it > AT_START_MILLIS }?.let { it / 1000 }
}

@Composable
fun rememberNightChartState(viewModel: SnoreViewModel, history: History, night: HistoryNight): NightChartState {
    val limits = night.range
    val visible = rememberVisiblePart(night.key, limits)
    // Recordings begin a little earlier and end a little later
    val line = rememberPlayLine(viewModel, night.sound, limits.first - AT_START_MILLIS..limits.last + AT_START_MILLIS)
    val window = rememberChartWindow(visible, line)
    val state = remember(viewModel, history, night, line, window) { NightChartState(viewModel, history, night, line, window) }
    DisposableEffect(state) {
        viewModel.nightPlayers += state
        onDispose { viewModel.nightPlayers -= state }
    }
    return state
}
