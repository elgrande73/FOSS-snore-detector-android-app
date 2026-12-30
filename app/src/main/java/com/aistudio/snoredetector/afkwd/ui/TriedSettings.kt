package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.viewmodel.AppliedSettings
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import kotlinx.coroutines.delay

/**
 * Says that other settings than those in use are tried and what they find in a night, with the way to keep them. It
 * is below everything else on the screen, so that whoever moves a slider sees it at once. See "One set of settings"
 * in CONCEPT.md.
 *
 * @param title which night that is, @param before how it is counted now, @param after with the tried settings. Both
 *     are null if there is no night yet
 * @param isHeard whether the AI has heard that night. Otherwise it makes no difference who is chosen
 */
@Composable
fun TriedSettingsBar(viewModel: SnoreViewModel, title: String, before: HistoryNight?, after: HistoryNight?, isHeard: Boolean) {
    val tried by viewModel.tried.collectAsState()
    val inUse by viewModel.detection.collectAsState()
    val noChange = if (!isHeard && tried != null && tried?.listener != inUse.listener) R.string.tried_not_heard else R.string.tried_no_change
    Surface(modifier = Modifier.fillMaxWidth().testTag("tried_settings")) {
        HorizontalDivider()
        BoxWithConstraints(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            // By the width alone, or the buttons would jump when a text gets shorter
            if (maxWidth >= SIDE_BY_SIDE) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TriedText(title, before, after, noChange, Modifier.weight(1f))
                TriedButtons(viewModel)
            } else Column(Modifier.fillMaxWidth()) {
                TriedText(title, before, after, noChange)
                TriedButtons(viewModel, Modifier.align(Alignment.End))
            }
        }
    }
}

private val SIDE_BY_SIDE = 560.dp

@Composable
private fun TriedText(title: String, before: HistoryNight?, after: HistoryNight?, @StringRes noChange: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val size = cappedSp(14f, maxScale = 1.5f)
    val lines = if (before == null || after == null) emptyList() else changes(before, after, noChange)
    Column(
        modifier
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .testTag("tried_settings_text")
    ) {
        Text(title.takeIf { lines.isNotEmpty() } ?: stringResource(R.string.not_applied), fontSize = size, lineHeight = size * 1.35f, fontWeight = FontWeight.Bold, color = colors.primary)
        for (line in lines) Text(line, fontSize = size, lineHeight = size * 1.35f, color = colors.onSurface)
    }
}

@Composable
private fun TriedButtons(viewModel: SnoreViewModel, modifier: Modifier = Modifier) {
    // Both have to fit next to each other on the smallest screen
    val size = cappedSp(14f, maxScale = 1.2f)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = viewModel::resetTried, modifier = Modifier.testTag("reset_tried_button")) { Text(stringResource(R.string.reset), fontSize = size, softWrap = false) }
        Button(onClick = viewModel::applyTried, contentPadding = PaddingValues(horizontal = 20.dp), modifier = Modifier.testTag("apply_tried_button")) {
            Text(stringResource(R.string.apply), fontSize = size, softWrap = false)
        }
    }
}

/** For example "1 h 58 min of snoring instead of 1 h 48 min" and "23 episodes instead of 30", with what is new in bold. */
@Composable
private fun changes(before: HistoryNight, after: HistoryNight, @StringRes noChange: Int): List<AnnotatedString> {
    val resources = currentResources()
    fun line(value: String, text: String, valueBefore: String, textBefore: String) = buildAnnotatedString {
        append((if (text == textBefore) text else resources.getString(R.string.try_result, text, valueBefore)).withWholeNumbers())
        val start = toAnnotatedString().text.indexOf(value.withWholeNumbers())
        if (start >= 0) addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, start + value.length)
    }
    val (time, timeBefore) = listOf(after, before).map { formatDuration(it.snoringSeconds) }
    val (episodes, episodesBefore) = listOf(after, before).map { resources.count(R.plurals.episode_count, it.events.size) }
    if (time == timeBefore && episodes == episodesBefore) return listOf(AnnotatedString(resources.getString(noChange)))
    return listOf(
        line(time, resources.getString(R.string.of_snoring, time), timeBefore, resources.getString(R.string.of_snoring, timeBefore)),
        line(episodes, episodes, before.events.size.toString(), episodesBefore)
    )
}

/** Says after "Apply" that the nights are counted with the new settings, whatever screen is open, and takes it back. */
@Composable
fun AppliedSettingsMessage(viewModel: SnoreViewModel, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val isCounting by viewModel.isCounting.collectAsState()
    val applied by viewModel.applied.collectAsState()
    val counting = stringResource(R.string.counting_nights)
    val message = applied?.let { appliedText(currentResources(), it) }
    val undo = stringResource(R.string.undo)
    if (isCounting) LaunchedEffect(Unit) {
        // Usually it is over before anybody could read this
        delay(COUNTING_DELAY_MILLIS)
        snackbar.showSnackbar(counting, duration = SnackbarDuration.Indefinite)
    }
    if (message != null) LaunchedEffect(applied) {
        val result = snackbar.showSnackbar(message, actionLabel = undo, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) viewModel.undoApply() else viewModel.keepApplied()
    }
    SnackbarHost(snackbar, modifier.testTag("applied_settings")) { Snackbar(it, actionOnNewLine = isNarrowForText()) }
}

/** How many nights are counted with the new settings. If the AI has not heard all of them, also who judges the others. */
private fun appliedText(resources: Resources, applied: AppliedSettings): String {
    if (applied.nights == 0 || applied.lacksModel) return resources.getString(R.string.settings_in_use)
    val judges = applied.judges?.takeIf { it.waiting + it.left > 0 }
        ?: return resources.count(if (applied.hasOlderNights) R.plurals.nights_counted_since else R.plurals.nights_counted, applied.nights)
    val name = judges.listener.nameIn(resources)
    val all = judges.heard + judges.waiting + judges.left
    return listOfNotNull(
        if (judges.heard > 0) resources.getString(R.string.judges_some_nights, name, judges.heard, all) else resources.getString(R.string.judges_new_nights, name),
        if (judges.waiting > 0) resources.count(R.plurals.ai_will_listen, judges.waiting) else null,
        when {
            judges.left == 0 -> null
            judges.waiting > 0 -> resources.getString(R.string.classic_judges_rest)
            judges.left == all -> resources.count(R.plurals.classic_judges_older, all)
            else -> resources.count(R.plurals.classic_judges_others, judges.left)
        }
    ).joinToString(" ")
}

private const val COUNTING_DELAY_MILLIS = 700L
