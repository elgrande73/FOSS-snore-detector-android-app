package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightStatus
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.NightTags
import com.aistudio.snoredetector.afkwd.data.PeriodComparison
import com.aistudio.snoredetector.afkwd.data.ScoreBreakdown
import com.aistudio.snoredetector.afkwd.data.TagComparison
import com.aistudio.snoredetector.afkwd.data.TrendPoint
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.roundToInt

private enum class TrendPeriod(@param:StringRes val label: Int, val days: Int) {
    WEEK(R.string.week, 7),
    MONTH(R.string.month, 30),
    THREE_MONTHS(R.string.three_months, 90),
    YEAR(R.string.year, 365)
}

private const val RECENT_NIGHTS_SHOWN = 7

/** Highest values of the chart. Each of them can be halved. */
private val SCORE_SCALES = listOf(20, 50, 100)

/**
 * Night dates are UTC-based day numbers, so they must be formatted in UTC to stay on that date.
 * @param parts what to show of the date, in any order: the language decides how.
 */
private fun formatNight(epochDay: Long, parts: String): String =
    SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), parts), Locale.getDefault())
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(NightStats.epochDayToUtcMillis(epochDay)))

@Composable
fun StatisticsTab(viewModel: SnoreViewModel) {
    val nights by viewModel.nights.collectAsState()
    val context = LocalContext.current

    val chooseFile = rememberFilePicker(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            viewModel.exportNightSummaries(uri) { success ->
                val message = if (success) R.string.nights_saved else R.string.nights_not_saved
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    StatisticsContent(
        allNights = nights,
        today = NightStats.nightEpochDay(System.currentTimeMillis()),
        onTagsChange = viewModel::setNightTags,
        onExportCsv = { chooseFile("snore_nightly_summaries.csv") }
    )
}

/**
 * The tab's content. [today] is the night number of the current date; the trend windows end on it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatisticsContent(
    allNights: List<NightSummary>,
    today: Long,
    onTagsChange: (NightSummary, Set<String>) -> Unit = { _, _ -> },
    onExportCsv: () -> Unit
) {
    val nights = remember(allNights) { NightStats.onePerDate(allNights) }
    var period by rememberSaveable { mutableStateOf(TrendPeriod.MONTH) }
    var includeShort by rememberSaveable { mutableStateOf(false) }

    var editedNight by rememberSaveable { mutableStateOf<Long?>(null) }
    nights.firstOrNull { it.epochDay == editedNight }?.let { night ->
        TagDialog(
            title = formatNight(night.epochDay, "EEEdMMM"),
            current = night.tags,
            known = nights.flatMap { it.tags }.toSet(),
            onSave = {
                onTagsChange(night, it)
                editedNight = null
            },
            onDismiss = { editedNight = null }
        )
    }

    val trend = remember(nights, includeShort) { NightStats.trendNights(nights, includeShort) }
    val average = remember(trend) { NightStats.movingAverage(trend) }
    val updates = remember(nights) { NightStats.updates(nights) }
    val comparison = remember(trend, today, period) { NightStats.comparePeriods(trend, today, period.days) }
    val startDay = today - period.days + 1
    val range = startDay..today
    val shown = trend.filter { it.epochDay in range }
    val tags = remember(trend) { NightStats.compareTags(trend) }
    // Once is enough, where it matters first
    val isMixed = NightStats.judgedDifferently(shown) > 0
    val compared = trend.filter { it.epochDay in startDay - period.days..today }.takeIf { !isMixed && comparison.change != null }.orEmpty()
    val tagged = trend.takeIf { !isMixed && NightStats.judgedDifferently(compared) == 0 && tags.isNotEmpty() }.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("statistics_tab"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(stringResource(R.string.statistics), fontSize = 22.sp, color = MaterialTheme.colorScheme.onBackground)

        val lastNight = nights.lastOrNull()
        if (lastNight == null) {
            SettingCard("no_statistics_card") {
                SettingText(stringResource(R.string.no_statistics))
            }
        } else {
            LastNightCard(lastNight, onEditTags = { editedNight = lastNight.epochDay })

            SettingCard("score_card") {
                SettingTitle(stringResource(R.string.score_over_time))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TrendPeriod.entries.forEach { option ->
                        FilterChip(
                            selected = period == option,
                            onClick = { period = option },
                            label = { Text(stringResource(option.label)) }
                        )
                    }
                }
                ScoreTrendChart(
                    nights = shown,
                    average = average.filter { it.epochDay in range },
                    updates = updates.filter { it in range },
                    startDay = startDay,
                    endDay = today
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SettingText(formatNight(startDay, "dMMM"))
                    SettingText(formatNight(today, "dMMM"))
                }
                ChartLegend(hasUpdates = updates.any { it in range })
                JudgedByClassic(shown)
                SwitchRow(
                    title = stringResource(R.string.include_short_nights),
                    text = stringResource(R.string.short_nights_text, (NightStats.MIN_RELIABLE_MINUTES / 60).roundToInt()),
                    checked = includeShort,
                    onCheckedChange = { includeShort = it },
                    testTag = "include_short_nights"
                )
                val unscored = nights.count { it.status == NightStatus.NO_MONITORED_TIME }
                if (unscored > 0) {
                    SettingText(pluralStringResource(R.plurals.unscored_nights, unscored, unscored))
                }
            }

            ComparisonCard(comparison, period.days) { JudgedByClassic(compared) }
            TagComparisonCard(tags) { JudgedByClassic(tagged) }
            RecentNightsCard(nights, onEditTags = { editedNight = it.epochDay })

            OutlinedButton(onClick = onExportCsv, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.export_nights))
            }
        }
    }
}

@StringRes
private fun statusNote(status: NightStatus): Int? = when (status) {
    NightStatus.OK -> null
    NightStatus.TOO_SHORT -> R.string.too_short
    NightStatus.NO_MONITORED_TIME -> R.string.no_score
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LastNightCard(night: NightSummary, onEditTags: () -> Unit) {
    var showsCalculation by rememberSaveable { mutableStateOf(false) }

    SettingCard("last_night_statistics") {
        SettingTitle(nightTitle(currentResources(), night))
        SettingText(nightSpan(LocalContext.current, night))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = night.score?.toString() ?: "–",
                fontSize = 44.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("last_night_score")
            )
            SettingText(stringResource(R.string.score_caption), Modifier.padding(bottom = 8.dp))
        }
        statusNote(night.status)?.let { SettingTitle(stringResource(it)) }

        val breakdown = night.breakdown
        LabelValueRow(
            stringResource(R.string.snoring),
            formatDuration(night.totalSnoreMinutes * 60).let {
                if (breakdown == null) it else stringResource(R.string.value_of, it, formatDuration(night.monitoredMinutes * 60))
            }
        )
        breakdown?.loudness?.let { LabelValueRow(stringResource(R.string.loudness), stringResource(R.string.above_room, it.roundToInt())) }
        LabelValueRow(stringResource(R.string.episodes), night.snoreEventCount.toString())
        LabelValueRow(stringResource(R.string.tags), night.tags.sorted().joinToString(", ").ifEmpty { stringResource(R.string.none) })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onEditTags, modifier = Modifier.testTag("edit_tags_button")) {
                Text(stringResource(if (night.tags.isEmpty()) R.string.add_tags else R.string.edit_tags))
            }
            if (breakdown != null) {
                TextButton(onClick = { showsCalculation = !showsCalculation }, modifier = Modifier.testTag("score_calculation_button")) {
                    Text(stringResource(R.string.score_question))
                }
            }
        }
        if (breakdown != null && showsCalculation) {
            SettingText(scoreExplanation(currentResources(), breakdown), Modifier.testTag("score_calculation"))
        }
        SettingText(stringResource(R.string.score_disclaimer))
    }
}

/** The formula with the numbers of this night. */
internal fun scoreExplanation(resources: Resources, breakdown: ScoreBreakdown): String {
    fun number(value: Double) = String.format(Locale.getDefault(), "%.1f", value)
    val time = resources.getString(R.string.score_time, number(breakdown.snoringPercent))
    val loudness = breakdown.loudness ?: return time
    return time + "\n" + resources.getString(R.string.score_loudness, loudness.roundToInt(), number(breakdown.loudnessFactor))
}

@Composable
private fun ScoreTrendChart(
    nights: List<NightSummary>,
    average: List<TrendPoint>,
    /** The days on which a new version was used first. */
    updates: List<Long>,
    startDay: Long,
    endDay: Long
) {
    val gridColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
    val markerColor = MaterialTheme.colorScheme.outline
    val lineColor = MaterialTheme.colorScheme.primary
    val dotColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val textMeasurer = rememberTextMeasurer()

    val summary = if (nights.isEmpty()) {
        stringResource(R.string.score_chart_empty)
    } else {
        pluralStringResource(R.plurals.score_chart, nights.size, nights.size, nights.mapNotNull { it.score }.average().roundToInt())
    }
    val updateMark = stringResource(R.string.marker_app)

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(190.dp)
            .testTag("score_trend_chart")
            .semantics { contentDescription = summary }
    ) {
        val dotRadius = 3.dp.toPx()
        val left = textMeasurer.measure("100", labelStyle).size.width + 6.dp.toPx()
        val top = 16.dp.toPx()
        val right = size.width - dotRadius
        val bottom = size.height - dotRadius
        val daySpan = (endDay - startDay).coerceAtLeast(1L).toFloat()

        // Most scores are low. The whole scale would press them together at its lower edge
        val highest = maxOf(nights.maxOfOrNull { it.score ?: 0 } ?: 100, average.maxOfOrNull { ceil(it.value).toInt() } ?: 0)
        val scale = SCORE_SCALES.first { it >= highest }

        fun xOf(day: Long) = left + (day - startDay) / daySpan * (right - left)
        fun yOf(score: Double) = bottom - (score / scale).toFloat() * (bottom - top)

        for (gridScore in listOf(0, scale / 2, scale)) {
            val y = yOf(gridScore.toDouble())
            drawLine(gridColor, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
            val label = textMeasurer.measure(gridScore.toString(), labelStyle)
            drawText(label, topLeft = Offset(0f, y - label.size.height / 2f))
        }

        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        for (day in updates) {
            val x = xOf(day)
            drawLine(markerColor, Offset(x, top), Offset(x, bottom), strokeWidth = 1.dp.toPx(), pathEffect = dash)
            val label = textMeasurer.measure(updateMark, labelStyle)
            drawText(label, topLeft = Offset(x - label.size.width - 2.dp.toPx(), 0f))
        }

        // The line breaks where no night falls inside the averaging window
        val line = Path()
        average.forEachIndexed { index, point ->
            val isGap = index == 0 || point.epochDay - average[index - 1].epochDay > NightStats.MOVING_AVERAGE_DAYS
            val x = xOf(point.epochDay)
            val y = yOf(point.value)
            if (isGap) line.moveTo(x, y) else line.lineTo(x, y)
        }
        drawPath(
            path = line,
            color = lineColor,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        for (night in nights) {
            val score = night.score ?: continue
            val center = Offset(xOf(night.epochDay), yOf(score.toDouble()))
            if (night.status == NightStatus.OK) {
                drawCircle(dotColor, radius = dotRadius, center = center)
            } else {
                drawCircle(dotColor, radius = dotRadius, center = center, style = Stroke(width = 1.dp.toPx()))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartLegend(hasUpdates: Boolean) {
    val lineColor = MaterialTheme.colorScheme.primary
    val dotColor = lineColor.copy(alpha = 0.45f)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(modifier = Modifier.size(12.dp)) {
                    drawCircle(dotColor, radius = 3.dp.toPx())
                }
                Spacer(modifier = Modifier.width(6.dp))
                SettingText(stringResource(R.string.each_night))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(modifier = Modifier.size(width = 18.dp, height = 12.dp)) {
                    val y = size.height / 2
                    drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
                }
                Spacer(modifier = Modifier.width(6.dp))
                SettingText(stringResource(R.string.average_of_days, NightStats.MOVING_AVERAGE_DAYS))
            }
        }
        if (hasUpdates) {
            SettingText(stringResource(R.string.marker_key))
        }
    }
}

/** Says that a difference between these nights can also come from who judged them. Nothing if it can't. */
@Composable
private fun JudgedByClassic(nights: List<NightSummary>) {
    val count = NightStats.judgedDifferently(nights)
    if (count > 0) Row(Modifier.testTag("judged_by_classic"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        SettingText(pluralStringResource(R.plurals.nights_by_classic, count, count, nights.size))
    }
}

@Composable
private fun ComparisonCard(comparison: PeriodComparison, days: Int, hint: @Composable () -> Unit) {
    val recent = comparison.recentAverage ?: return
    val resources = currentResources()
    SettingCard("comparison_card") {
        SettingTitle(stringResource(R.string.last_days, days))
        LabelValueRow(stringResource(R.string.average_score), scoreOfNights(recent, comparison.recentNights))
        val previous = comparison.previousAverage
        if (previous == null) {
            SettingText(stringResource(R.string.no_days_before, days))
        } else {
            LabelValueRow(stringResource(R.string.days_before, days), scoreOfNights(previous, comparison.previousNights))
            val change = recent.roundToInt() - previous.roundToInt()
            SettingText(
                when {
                    change < 0 -> resources.count(R.plurals.points_better, -change)
                    change > 0 -> resources.count(R.plurals.points_worse, change)
                    else -> resources.getString(R.string.no_change)
                },
                Modifier.testTag("score_change")
            )
            hint()
        }
    }
}

/** For example "23 (5 nights)". */
@Composable
private fun scoreOfNights(average: Double, nights: Int): String =
    stringResource(R.string.score_of_nights, average.roundToInt(), pluralStringResource(R.plurals.night_count, nights, nights))

@Composable
private fun TagComparisonCard(comparisons: List<TagComparison>, hint: @Composable () -> Unit) {
    if (comparisons.isEmpty()) return
    SettingCard("tag_comparison_card") {
        SettingTitle(stringResource(R.string.tag_comparison))
        comparisons.forEach { tag ->
            Column(modifier = Modifier.testTag("tag_comparison_${tag.tag}")) {
                Text(tag.tag, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                LabelValueRow(stringResource(R.string.with_tag), scoreOfNights(tag.averageWith, tag.nightsWith))
                LabelValueRow(stringResource(R.string.without_tag), scoreOfNights(tag.averageWithout, tag.nightsWithout))
            }
        }
        SettingText(stringResource(R.string.tag_comparison_text))
        hint()
    }
}

@Composable
private fun RecentNightsCard(nights: List<NightSummary>, onEditTags: (NightSummary) -> Unit) {
    SettingCard("recent_nights_card") {
        SettingTitle(stringResource(R.string.recent_nights))
        SettingText(stringResource(R.string.tap_for_tags))
        nights.takeLast(RECENT_NIGHTS_SHOWN).asReversed().forEach { night ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = stringResource(R.string.edit_tags)) { onEditTags(night) }
                    .padding(vertical = 6.dp)
            ) {
                LabelValueRow(formatNight(night.epochDay, "EEEdMMM"), night.score?.toString() ?: "–")
                if (night.tags.isNotEmpty()) SettingText(night.tags.sorted().joinToString(", "))
                statusNote(night.status)?.let { SettingText(stringResource(it)) }
            }
        }
    }
}

@Composable
private fun TagDialog(
    title: String,
    current: Set<String>,
    known: Set<String>,
    onSave: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var selected by remember { mutableStateOf(current) }
    var typed by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("tag_dialog"),
        title = { Text(stringResource(R.string.tags_for, title), style = MaterialTheme.typography.titleLarge) },
        text = {
            TagPicker(
                offered = (stringArrayResource(R.array.suggested_tags).toList() + known.sorted() + selected).distinct(),
                selected = selected,
                onSelectedChange = { selected = it },
                typed = typed,
                onTypedChange = { typed = it }
            )
        },
        confirmButton = {
            // A tag typed but not added is still meant to be saved
            TextButton(onClick = { onSave(selected + setOfNotNull(NightTags.clean(typed))) }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagPicker(
    offered: List<String>,
    selected: Set<String>,
    onSelectedChange: (Set<String>) -> Unit,
    typed: String,
    onTypedChange: (String) -> Unit
) {
    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            offered.forEach { tag ->
                FilterChip(
                    selected = tag in selected,
                    onClick = { onSelectedChange(if (tag in selected) selected - tag else selected + tag) },
                    label = { Text(tag) }
                )
            }
        }
        OutlinedTextField(
            value = typed,
            onValueChange = { onTypedChange(it.take(NightTags.MAX_LENGTH)) },
            label = { Text(stringResource(R.string.own_tag)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                onSelectedChange(selected + setOfNotNull(NightTags.clean(typed)))
                onTypedChange("")
            }),
            modifier = Modifier.fillMaxWidth().testTag("custom_tag_field")
        )
    }
}
