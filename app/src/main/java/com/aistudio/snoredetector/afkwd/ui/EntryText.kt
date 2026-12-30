package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.IntensityGrade
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.gapSeconds

/** Shorter ones don't change the picture of a night. */
private const val LONG_GAP_SECONDS = 300.0

/**
 * What a part of a night was and for how long. The chart, the list and the analysis all say it like this:
 * "Snoring, strong, 2 min 46 s", "No snoring, 19 min" or "Not monitored, 4 min (paused for a call)".
 */
fun entryText(resources: Resources, entry: NightEntry, grade: IntensityGrade? = null, length: String = formatDuration(entry.seconds)): String =
    if (entry is NightEntry.NotMonitored) notMonitoredText(resources, entry.reason, length)
    else listOfNotNull(resources.getString(NightColor.of(entry).label), grade?.let { resources.getString(it.title).afterColon() }, length).joinToString(", ").withWholeNumbers()

/** The same for a row of the list, with what was heard instead of snoring: "No snoring, 19 min: talking". */
fun rowText(resources: Resources, entry: NightEntry): String =
    entryText(resources, entry).let { text -> heardText(resources, entry)?.let { resources.getString(R.string.title_with_limit, text, it) } ?: text }

/** @param reason null if monitoring was switched off for a while */
private fun notMonitoredText(resources: Resources, reason: Gap?, length: String): String = resources.getString(
    R.string.section_because, "${resources.getString(NightColor.NOT_MONITORED.label)}, $length".withWholeNumbers(),
    resources.getString(
        when (reason) {
            Gap.MEDIA -> R.string.because_media
            Gap.CALL -> R.string.because_call
            null -> R.string.because_switched_off
            Gap.MICROPHONE -> R.string.because_microphone
            Gap.INTERRUPTED -> R.string.because_interrupted
            Gap.DELETED -> R.string.because_deleted
        }
    )
)

/** What the dashboard and the notification say while a pause lasts. Afterwards, it is the reason in [entryText]. */
@get:StringRes
val Gap.pausedText: Int get() = if (this == Gap.CALL) R.string.paused_call else R.string.paused_media

/** Something went wrong. A pause and what was switched off are intended. */
val NightEntry.isProblem: Boolean get() = this is NightEntry.NotMonitored && reason?.isPause == false

/** Where a good part of the night went, which looks quieter than it was then. What was switched off is next to its times. */
@Composable
fun LongGaps(night: HistoryNight) {
    val colors = MaterialTheme.colorScheme
    for (reason in Gap.entries) {
        val seconds = night.entries.gapSeconds(reason)
        if (seconds >= LONG_GAP_SECONDS) Text(
            notMonitoredText(currentResources(), reason, formatDuration(seconds)), fontSize = 13.sp, lineHeight = 18.sp,
            color = if (reason.isPause) colors.onSurfaceVariant else colors.error, modifier = Modifier.testTag("gap_${reason.name.lowercase()}")
        )
    }
}
