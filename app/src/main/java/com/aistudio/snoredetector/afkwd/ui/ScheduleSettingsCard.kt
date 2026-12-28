package com.aistudio.snoredetector.afkwd.ui

import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.schedule.AutoStopMode
import com.aistudio.snoredetector.afkwd.schedule.ScheduleAlarms
import com.aistudio.snoredetector.afkwd.schedule.ScheduleSettings
import com.aistudio.snoredetector.afkwd.schedule.ScheduleTime
import java.text.DateFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Content of the "Schedule & Auto-Stop" section in Settings. */
@Composable
fun ScheduleSettingsCard(settings: ScheduleSettings, onChange: (ScheduleSettings) -> Unit) {
    // Permissions and the clock can change while the user is away from this screen.
    var resumeCount by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeCount++
        onPauseOrDispose { }
    }

    SettingCard("schedule_settings_card") {
        SwitchRow(
            title = stringResource(R.string.reminder_switch),
            text = stringResource(R.string.reminder_text),
            checked = settings.startReminderEnabled,
            onCheckedChange = { onChange(settings.copy(startReminderEnabled = it)) },
            testTag = "schedule_start_switch"
        )
        if (settings.startReminderEnabled) {
            ScheduleTimeRow(stringResource(R.string.reminder_time), settings.startMinuteOfDay, "schedule_start_time") {
                onChange(settings.copy(startMinuteOfDay = it))
            }
            ScheduleDayChips(settings, onChange)
            key(resumeCount) {
                val context = LocalContext.current
                ScheduleNote(nextReminderText(context, settings), "schedule_next_reminder")
                ReminderPermissionWarnings(context)
            }
        }

        HorizontalDivider()

        SwitchRow(
            title = stringResource(R.string.auto_stop_switch),
            text = stringResource(R.string.auto_stop_text),
            checked = settings.autoStopEnabled,
            onCheckedChange = { onChange(settings.copy(autoStopEnabled = it)) },
            testTag = "schedule_stop_switch"
        )
        if (settings.autoStopEnabled) {
            ScheduleModeRow(stringResource(R.string.at_set_time), settings.stopMode == AutoStopMode.AT_TIME, "schedule_stop_at_time") {
                onChange(settings.copy(stopMode = AutoStopMode.AT_TIME))
            }
            ScheduleModeRow(stringResource(R.string.after_duration), settings.stopMode == AutoStopMode.AFTER_DURATION, "schedule_stop_after_duration") {
                onChange(settings.copy(stopMode = AutoStopMode.AFTER_DURATION))
            }
            if (settings.stopMode == AutoStopMode.AT_TIME) {
                ScheduleTimeRow(stringResource(R.string.stop_time), settings.stopMinuteOfDay, "schedule_stop_time") {
                    onChange(settings.copy(stopMinuteOfDay = it))
                }
            } else {
                ScheduleDurationSlider(settings, onChange)
            }
        }

        HorizontalDivider()

        ScheduleNote(
            stringResource(R.string.session_limit),
            "schedule_safety_note"
        )
    }
}

@Composable
private fun ScheduleTimeRow(label: String, minuteOfDay: Int, testTag: String, onPicked: (Int) -> Unit) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
        OutlinedButton(
            onClick = {
                TimePickerDialog(
                    context,
                    { _, hour, minute -> onPicked(hour * 60 + minute) },
                    minuteOfDay / 60,
                    minuteOfDay % 60,
                    DateFormat.is24HourFormat(context)
                ).show()
            },
            modifier = Modifier.testTag(testTag)
        ) {
            Text(formatMinuteOfDay(context, minuteOfDay))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleDayChips(settings: ScheduleSettings, onChange: (ScheduleSettings) -> Unit) {
    val names = DateFormatSymbols.getInstance(Locale.getDefault()).shortWeekdays
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FilterChip(
            selected = settings.startDays == ScheduleSettings.ALL_DAYS,
            onClick = { onChange(settings.copy(startDays = ScheduleSettings.ALL_DAYS)) },
            label = { Text(stringResource(R.string.every_day)) },
            modifier = Modifier.testTag("schedule_every_day")
        )
        ScheduleSettings.WEEK_DAYS.forEach { day ->
            val selected = day in settings.startDays
            FilterChip(
                selected = selected,
                onClick = {
                    onChange(settings.copy(startDays = if (selected) settings.startDays - day else settings.startDays + day))
                },
                label = { Text(names[day]) },
                modifier = Modifier.testTag("schedule_day_$day")
            )
        }
    }
}

@Composable
private fun ScheduleModeRow(label: String, selected: Boolean, testTag: String, onSelect: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onSelect, modifier = Modifier.testTag(testTag))
        Text(text = label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ScheduleDurationSlider(settings: ScheduleSettings, onChange: (ScheduleSettings) -> Unit) {
    val min = ScheduleSettings.MIN_STOP_DURATION_MINUTES
    val max = ScheduleSettings.MAX_STOP_DURATION_MINUTES
    val step = ScheduleSettings.STOP_DURATION_STEP_MINUTES
    Column {
        Text(
            text = stringResource(R.string.stop_after, formatDuration(settings.stopDurationMinutes * 60.0)),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurface
        )
        Slider(
            value = settings.stopDurationMinutes.toFloat(),
            onValueChange = { onChange(settings.copy(stopDurationMinutes = it.roundToStep(step))) },
            valueRange = min.toFloat()..max.toFloat(),
            steps = (max - min) / step - 1,
            modifier = Modifier.testTag("schedule_stop_duration")
        )
    }
}

@Composable
private fun ReminderPermissionWarnings(context: Context) {
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
        ScheduleNote(
            stringResource(R.string.reminder_no_notifications),
            "schedule_notifications_warning"
        )
    }
    if (!ScheduleAlarms.canUseExactAlarms(context)) {
        ScheduleNote(
            stringResource(R.string.reminder_inexact),
            "schedule_exact_alarm_warning"
        )
        TextButton(
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.startActivity(
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                    )
                }
            },
            modifier = Modifier.testTag("schedule_exact_alarm_button")
        ) {
            Text(stringResource(R.string.allow_exact_alarms))
        }
    }
}

@Composable
private fun ScheduleNote(text: String, testTag: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(testTag)
    )
}

private fun nextReminderText(context: Context, settings: ScheduleSettings): String {
    val next = ScheduleTime.nextStartMillis(settings, System.currentTimeMillis(), TimeZone.getDefault())
        ?: return context.getString(R.string.no_days)
    val hours = if (DateFormat.is24HourFormat(context)) "Hm" else "hm"
    val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEE$hours"), Locale.getDefault())
    return context.getString(R.string.next_reminder, format.format(Date(next)))
}

internal fun formatMinuteOfDay(context: Context, minuteOfDay: Int): String {
    // A fixed date, so that today's daylight saving change can't alter the displayed time.
    val time = Calendar.getInstance().apply {
        set(2000, Calendar.JANUARY, 1, minuteOfDay / 60, minuteOfDay % 60, 0)
    }.time
    return DateFormat.getTimeFormat(context).format(time)
}

// The slider reports floats, which can land a hair below a step.
private fun Float.roundToStep(step: Int): Int = Math.round(this / step) * step
