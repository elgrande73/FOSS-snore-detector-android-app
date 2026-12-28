package com.aistudio.snoredetector.afkwd.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.data.ChangeKind
import com.aistudio.snoredetector.afkwd.data.ChangeMarker
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightStatus
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.NightTags
import com.aistudio.snoredetector.afkwd.data.PeriodComparison
import com.aistudio.snoredetector.afkwd.data.ScoreBreakdown
import com.aistudio.snoredetector.afkwd.data.SnoreScore
import com.aistudio.snoredetector.afkwd.data.TagComparison
import com.aistudio.snoredetector.afkwd.data.TrendPoint
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class TrendPeriod(val label: String, val days: Int) {
    WEEK("Week", 7),
    MONTH("Month", 30),
    THREE_MONTHS("3 months", 90),
    YEAR("Year", 365)
}

private const val RECENT_NIGHTS_SHOWN = 7

/** Night dates are UTC-based day numbers, so they must be formatted in UTC to stay on that date. */
private fun formatNight(epochDay: Long, pattern: String): String =
    SimpleDateFormat(pattern, Locale.getDefault())
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(NightStats.epochDayToUtcMillis(epochDay)))

@Composable
fun StatisticsTab(viewModel: SnoreViewModel) {
    val nights by viewModel.nights.collectAsState()
    val context = LocalContext.current

    val csvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            viewModel.exportNightSummaries(uri) { success ->
                val message = if (success) "Nightly summaries saved" else "Failed to save nightly summaries"
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    StatisticsContent(
        nights = nights,
        today = NightStats.nightEpochDay(System.currentTimeMillis()),
        onTagsChange = viewModel::setNightTags,
        onExportCsv = { csvLauncher.launch("snore_nightly_summaries.csv") }
    )
}

/**
 * The tab's content. [today] is the night number of the current date; the trend windows end on it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StatisticsContent(
    nights: List<NightSummary>,
    today: Long,
    onTagsChange: (NightSummary, Set<String>) -> Unit = { _, _ -> },
    onExportCsv: () -> Unit
) {
    var period by rememberSaveable { mutableStateOf(TrendPeriod.MONTH) }
    var includeShort by rememberSaveable { mutableStateOf(false) }

    var editedNight by rememberSaveable { mutableStateOf<Long?>(null) }
    nights.firstOrNull { it.epochDay == editedNight }?.let { night ->
        TagDialog(
            title = formatNight(night.epochDay, "EEE d MMM"),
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
    val markers = remember(nights) { NightStats.changeMarkers(nights) }
    val comparison = remember(trend, today) { NightStats.comparePeriods(trend, today) }
    val startDay = today - period.days + 1
    val range = startDay..today

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("statistics_tab"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Statistics", fontSize = 22.sp, color = MaterialTheme.colorScheme.onBackground)

        val lastNight = nights.lastOrNull()
        if (lastNight == null) {
            SettingCard("no_statistics_card") {
                SettingText("No nights yet. Your score appears here after a night of monitoring.")
            }
        } else {
            LastNightCard(lastNight, onEditTags = { editedNight = lastNight.epochDay })

            SettingCard("score_card") {
                SettingTitle("Score over time")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TrendPeriod.entries.forEach { option ->
                        FilterChip(
                            selected = period == option,
                            onClick = { period = option },
                            label = { Text(option.label) }
                        )
                    }
                }
                ScoreTrendChart(
                    nights = trend.filter { it.epochDay in range },
                    average = average.filter { it.epochDay in range },
                    markers = markers.filter { it.epochDay in range },
                    startDay = startDay,
                    endDay = today
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SettingText(formatNight(startDay, "d MMM"))
                    SettingText(formatNight(today, "d MMM"))
                }
                ChartLegend(showMarkerKey = markers.any { it.epochDay in range })
                SwitchRow(
                    title = "Include short nights",
                    text = "Nights under ${(NightStats.MIN_RELIABLE_MINUTES / 60).roundToInt()} hours say little.",
                    checked = includeShort,
                    onCheckedChange = { includeShort = it },
                    testTag = "include_short_nights"
                )
                val unscored = nights.count { it.status == NightStatus.NO_MONITORED_TIME }
                if (unscored > 0) {
                    SettingText("$unscored earlier nights have no score, because older versions didn't record how long monitoring ran.")
                }
            }

            ComparisonCard(comparison)
            TagComparisonCard(remember(trend) { NightStats.compareTags(trend) })
            RecentNightsCard(nights, onEditTags = { editedNight = it.epochDay })

            OutlinedButton(onClick = onExportCsv, modifier = Modifier.fillMaxWidth()) {
                Text("Export all nights as a table (.csv)")
            }
        }
    }
}

private fun statusNote(status: NightStatus): String? = when (status) {
    NightStatus.OK -> null
    NightStatus.TOO_SHORT -> "Too short for a reliable score"
    NightStatus.NO_MONITORED_TIME -> "No score, because the monitored time was not recorded"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LastNightCard(night: NightSummary, onEditTags: () -> Unit) {
    var showsCalculation by rememberSaveable { mutableStateOf(false) }

    SettingCard("last_night_statistics") {
        SettingTitle(nightTitle(night))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = night.score?.toString() ?: "–",
                fontSize = 44.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("last_night_score")
            )
            SettingText("Snore score, 0 to 100. Lower is better.", Modifier.padding(bottom = 8.dp))
        }
        statusNote(night.status)?.let { SettingTitle(it) }

        val breakdown = night.breakdown
        LabelValueRow(
            "Snoring",
            formatDuration(night.totalSnoreMinutes * 60) + (breakdown?.let { " of ${formatDuration(night.monitoredMinutes * 60)}" } ?: "")
        )
        breakdown?.loudness?.let { LabelValueRow("Loudness", "${it.roundToInt()} dB above the room") }
        LabelValueRow("Episodes", night.snoreEventCount.toString())
        LabelValueRow("Tags", night.tags.sorted().joinToString(", ").ifEmpty { "None" })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onEditTags, modifier = Modifier.testTag("edit_tags_button")) {
                Text(if (night.tags.isEmpty()) "Add tags" else "Edit tags")
            }
            if (breakdown != null) {
                TextButton(onClick = { showsCalculation = !showsCalculation }, modifier = Modifier.testTag("score_calculation_button")) {
                    Text("How is the score calculated?")
                }
            }
        }
        if (breakdown != null && showsCalculation) {
            SettingText(scoreExplanation(breakdown), Modifier.testTag("score_calculation"))
        }
        SettingText("The score only sums up recorded sound. It is not a medical diagnosis and cannot detect sleep apnea.")
    }
}

/** The formula with the numbers of this night. */
internal fun scoreExplanation(breakdown: ScoreBreakdown): String {
    fun number(value: Double) = String.format(Locale.getDefault(), "%.1f", value)
    val time = "Each percent of the night spent snoring counts ${SnoreScore.POINTS_PER_PERCENT.roundToInt()} points. " +
        "Here: ${number(breakdown.snoringPercent)}%, so ${number(breakdown.timePoints)} points."
    val loudness = breakdown.loudness ?: return time
    return "$time\nFaint snoring counts half, very loud snoring one and a half times. " +
        "Here: ${loudness.roundToInt()} dB above the room, so ${number(breakdown.loudnessFactor)} times."
}

@Composable
private fun ScoreTrendChart(
    nights: List<NightSummary>,
    average: List<TrendPoint>,
    markers: List<ChangeMarker>,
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
        "Snore score chart: no nights in this period."
    } else {
        "Snore score chart: ${nights.size} nights, average " +
            "${nights.mapNotNull { it.score }.average().roundToInt()} out of 100."
    }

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

        fun xOf(day: Long) = left + (day - startDay) / daySpan * (right - left)
        fun yOf(score: Double) = bottom - (score / 100.0).toFloat() * (bottom - top)

        for (gridScore in listOf(0, 50, 100)) {
            val y = yOf(gridScore.toDouble())
            drawLine(gridColor, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
            val label = textMeasurer.measure(gridScore.toString(), labelStyle)
            drawText(label, topLeft = Offset(0f, y - label.size.height / 2f))
        }

        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        for (marker in markers) {
            val x = xOf(marker.epochDay)
            drawLine(markerColor, Offset(x, top), Offset(x, bottom), strokeWidth = 1.dp.toPx(), pathEffect = dash)
            val isUpdate = marker.kind == ChangeKind.APP_UPDATE
            val label = textMeasurer.measure(if (isUpdate) "A" else "S", labelStyle)
            val labelX = if (isUpdate) x - label.size.width - 2.dp.toPx() else x + 2.dp.toPx()
            drawText(label, topLeft = Offset(labelX, 0f))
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
private fun ChartLegend(showMarkerKey: Boolean) {
    val lineColor = MaterialTheme.colorScheme.primary
    val dotColor = lineColor.copy(alpha = 0.45f)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(modifier = Modifier.size(12.dp)) {
                    drawCircle(dotColor, radius = 3.dp.toPx())
                }
                Spacer(modifier = Modifier.width(6.dp))
                SettingText("Each night")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(modifier = Modifier.size(width = 18.dp, height = 12.dp)) {
                    val y = size.height / 2
                    drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
                }
                Spacer(modifier = Modifier.width(6.dp))
                SettingText("${NightStats.MOVING_AVERAGE_DAYS}-day average")
            }
        }
        if (showMarkerKey) {
            SettingText("A: app updated. S: detection settings changed.")
        }
    }
}

@Composable
private fun ComparisonCard(comparison: PeriodComparison) {
    val recent = comparison.recentAverage ?: return
    val days = NightStats.COMPARISON_DAYS
    SettingCard("comparison_card") {
        SettingTitle("Last $days days")
        LabelValueRow("Average score", "${recent.roundToInt()} (${count(comparison.recentNights, "night")})")
        val previous = comparison.previousAverage
        if (previous == null) {
            SettingText("There are no nights from the $days days before to compare with.")
        } else {
            LabelValueRow("The $days days before", "${previous.roundToInt()} (${count(comparison.previousNights, "night")})")
            val change = recent.roundToInt() - previous.roundToInt()
            SettingText(
                when {
                    change < 0 -> "${count(-change, "point")} better"
                    change > 0 -> "${count(change, "point")} worse"
                    else -> "No change"
                },
                Modifier.testTag("score_change")
            )
        }
    }
}

@Composable
private fun TagComparisonCard(comparisons: List<TagComparison>) {
    if (comparisons.isEmpty()) return
    SettingCard("tag_comparison_card") {
        SettingTitle("Average score with and without your tags")
        comparisons.forEach { tag ->
            Column(modifier = Modifier.testTag("tag_comparison_${tag.tag}")) {
                Text(tag.tag, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                LabelValueRow("With", "${tag.averageWith.roundToInt()} (${count(tag.nightsWith, "night")})")
                LabelValueRow("Without", "${tag.averageWithout.roundToInt()} (${count(tag.nightsWithout, "night")})")
            }
        }
        SettingText("A few nights can differ by chance, and a difference doesn't show what caused it.")
    }
}

@Composable
private fun RecentNightsCard(nights: List<NightSummary>, onEditTags: (NightSummary) -> Unit) {
    SettingCard("recent_nights_card") {
        SettingTitle("Recent nights")
        SettingText("Tap a night to add tags.")
        nights.takeLast(RECENT_NIGHTS_SHOWN).asReversed().forEach { night ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = "Edit tags") { onEditTags(night) }
                    .padding(vertical = 6.dp)
            ) {
                LabelValueRow(formatNight(night.epochDay, "EEE d MMM"), night.score?.toString() ?: "–")
                if (night.tags.isNotEmpty()) SettingText(night.tags.sorted().joinToString(", "))
                statusNote(night.status)?.let { SettingText(it) }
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
        title = { Text("Tags for $title", style = MaterialTheme.typography.titleLarge) },
        text = {
            TagPicker(
                offered = (NightTags.SUGGESTED + known.sorted() + selected).distinct(),
                selected = selected,
                onSelectedChange = { selected = it },
                typed = typed,
                onTypedChange = { typed = it }
            )
        },
        confirmButton = {
            // A tag typed but not added is still meant to be saved
            TextButton(onClick = { onSave(selected + setOfNotNull(NightTags.clean(typed))) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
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
            label = { Text("Your own tag") },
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
