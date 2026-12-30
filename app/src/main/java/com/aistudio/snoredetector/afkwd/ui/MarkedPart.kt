package com.aistudio.snoredetector.afkwd.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.EntrySound
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.NightPiece
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel

/** The two ends of a part that is marked. */
enum class Border(@param:StringRes val label: Int, @param:StringRes val earlier: Int, @param:StringRes val later: Int) {
    START(R.string.part_start, R.string.start_earlier, R.string.start_later),
    END(R.string.part_end, R.string.end_earlier, R.string.end_later);

    fun of(range: LongRange): Long = if (this == START) range.first else range.last
}

/** What lies between two borders that the user has set in the charts of a night. See "Marking a part" in CONCEPT.md. */
@Stable
class MarkedPart(private val viewModel: SnoreViewModel, val night: HistoryNight, private val window: ChartWindow) : ChartSelection {
    val range: LongRange? get() = window.visible.marked
    private val sound: EntrySound? get() = range?.let { night.sound?.between(it) }
    override val hasLine: Boolean get() = window.line.hasLine
    override val isPlaying: Boolean get() = window.line.isPlaying
    override val canPlay: Boolean get() = sound != null

    override fun canSkip(step: Int): Boolean = false
    override fun skip(step: Int) = Unit

    /** From the line on, if that is between the borders, and only up to the second one. */
    override fun playOrPause() {
        if (isPlaying) viewModel.stopAudio() else sound?.let(viewModel::playPart)
    }

    /** How far the line is into the part, in seconds, or null if it isn't there. */
    val passedSeconds: Long? get() = range?.let { part -> window.line.place?.takeIf { isPlaying || it in part.first + 1_000..part.last }?.let { (it - part.first).coerceIn(0, part.length) / 1000 } }
}

/** Says below a chart what is marked in it. Its borders can be moved here too, by a second with each tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarkedPartBox(viewModel: SnoreViewModel, marked: MarkedPart, visible: VisiblePart) {
    val range = marked.range ?: return
    val actions = rememberSectionActions(viewModel, onDelete = visible::unmark)
    val runningId by SnoreDetectionService.activeSessionId.collectAsState()
    val piece = remember(marked, range) { NightPiece(marked.night, range) }
    val passed by remember(marked) { derivedStateOf { marked.passedSeconds } }
    val length = passed?.let { positionText(it, range.length / 1000) } ?: formatDuration(range.length / 1000 * 1.0)
    val text = "${stringResource(R.string.marked_part)}, $length".withWholeNumbers()
    BackHandler(onBack = visible::unmark)
    SelectionBox(
        marked, "part", timesText(range), if (piece.sound == null) stringResource(R.string.not_recorded_at, text) else text, color = null, arrows = null,
        trailing = {
            IconButton(onClick = visible::unmark, modifier = Modifier.testTag("stop_marking_button")) { Icon(Icons.Default.Close, contentDescription = stringResource(R.string.stop_marking)) }
        },
        controls = {
            FlowRow(Modifier.padding(start = 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for (border in Border.entries) BorderSteps(border) { visible.moveBorder(border, border.of(range) + it) }
            }
        }
    ) {
        if (piece.sound != null) {
            SelectionAction(R.string.share, "share_part_button") { actions.share(piece) }
            SelectionAction(R.string.save, "save_part_button") { actions.save(piece) }
        }
        // What is still being recorded has to stay
        if (marked.night.sessions.none { it.isRunning(runningId) && it.startMillis < range.last }) SelectionAction(R.string.delete, "delete_part_button") { actions.delete(piece) }
        if (range != visible.limits) SelectionAction(R.string.whole_night, "mark_all_button") { visible.mark(visible.limits) }
    }
}

@Composable
private fun BorderSteps(border: Border, onMove: (Long) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    val tag = border.name.lowercase()
    SettingText(stringResource(border.label))
    IconButton(onClick = { onMove(-1_000) }, modifier = Modifier.testTag("${tag}_earlier_button")) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(border.earlier))
    }
    IconButton(onClick = { onMove(1_000) }, modifier = Modifier.testTag("${tag}_later_button")) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(border.later))
    }
}

/** The frame around the marked part, with something to take hold of at both of its borders. For the rest see [drawFrame]. */
fun DrawScope.drawMarked(color: Color, grip: Color, from: Float, until: Float, left: Float = 0f) {
    drawFrame(color, from, until, left, fill = 0.12f)
    val size = Size(10.dp.toPx(), 28.dp.toPx())
    for (x in listOf(from, until)) if (x >= left && x <= this.size.width) {
        val corner = Offset((x - size.width / 2).coerceIn(left, this.size.width - size.width), (this.size.height - size.height) / 2)
        drawRoundRect(color, corner, size, CornerRadius(size.width / 2))
        drawLine(grip, corner + Offset(size.width / 2, size.height * 0.3f), corner + Offset(size.width / 2, size.height * 0.7f), 1.5.dp.toPx())
    }
}
