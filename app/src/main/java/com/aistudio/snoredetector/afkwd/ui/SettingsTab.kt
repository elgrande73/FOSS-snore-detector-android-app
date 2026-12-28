package com.aistudio.snoredetector.afkwd.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.aistudio.snoredetector.afkwd.BuildConfig
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.schedule.AutoStopMode
import com.aistudio.snoredetector.afkwd.schedule.ScheduleSettings
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.service.QuickStart
import com.aistudio.snoredetector.afkwd.ui.theme.ThemeMode
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import kotlinx.coroutines.launch

/** The groups of settings, in the order in which most people need them. */
private enum class SettingsSection(@param:StringRes val title: Int, val icon: ImageVector) {
    MICROPHONE(R.string.section_microphone, AppIcons.Microphone),
    DETECTION(R.string.section_detection, Icons.AutoMirrored.Filled.List),
    NIGHT(R.string.section_night, Icons.Default.DateRange),
    RECORDINGS(R.string.section_recordings, Icons.Default.PlayArrow),
    BACKUP(R.string.section_backup, AppIcons.Save),
    APP(R.string.section_app, Icons.Default.Settings)
}

@Composable
fun SettingsTab(viewModel: SnoreViewModel) {
    val detection by viewModel.detection.collectAsState()
    val microphone by viewModel.selectedAudioInputName.collectAsState()
    val savesClips by viewModel.saveAudioClips.collectAsState()
    val savesSessions by viewModel.recordFullSession.collectAsState()
    val alerts by viewModel.notifyOnSnore.collectAsState()
    val schedule by viewModel.scheduleSettings.collectAsState()
    val weeklyBackup by viewModel.weeklyBackup.collectAsState()
    val themeMode by viewModel.themeMode.collectAsState()

    // What each section says about itself while it is closed
    val microphoneState = microphoneName(microphone)
    val detectionState = stringResource(DetectionPreset.of(detection)?.label ?: R.string.own_values)
    val nightState = nightState(alerts, schedule)
    val recordingsState = stringResource(recordingsState(savesClips, savesSessions))
    val backupState = stringResource(if (weeklyBackup.folder != null) R.string.every_week else R.string.no_automatic_backup)
    val appState = stringResource(R.string.theme_state, stringResource(themeMode.label))

    val open = rememberSaveable { mutableStateOf(emptyList<String>()) }
    StopSetupCheckWhenLeaving(onLeave = viewModel.setupCheck::stop)

    fun LazyListScope.section(section: SettingsSection, state: String, content: LazyListScope.() -> Unit) {
        val isOpen = section.name in open.value
        item(key = "header_${section.name}") {
            SettingsSectionHeader(
                title = stringResource(section.title),
                state = state,
                icon = section.icon,
                expanded = isOpen,
                onToggle = { open.value = if (isOpen) open.value - section.name else open.value + section.name },
                testTag = "section_${section.name.lowercase()}"
            )
        }
        if (isOpen) content()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "setup_check") { SetupCheckCard(viewModel) }

        section(SettingsSection.MICROPHONE, microphoneState) {
            item(key = "microphone") { MicrophoneCard(viewModel) }
        }
        section(SettingsSection.DETECTION, detectionState) {
            detectionCriteria(detection, viewModel::updateDetection)
        }
        section(SettingsSection.NIGHT, nightState) {
            item(key = "alerts") { AlertsCard(alerts, viewModel::updateNotifyOnSnore) }
            item(key = "media_pause") {
                SettingCard("media_coexistence_card") {
                    SwitchRow(
                        title = stringResource(R.string.media_switch),
                        text = stringResource(R.string.media_switch_text),
                        checked = detection.ignoreDuringMediaPlayback,
                        onCheckedChange = viewModel::updateIgnoreDuringMediaPlayback,
                        testTag = "ignore_during_media_playback_switch"
                    )
                }
            }
            item(key = "schedule") { ScheduleSettingsCard(schedule, viewModel::updateScheduleSettings) }
            item(key = "quick_start") { QuickStartCard() }
            item(key = "reliability") { MonitoringReliabilityCard() }
        }
        section(SettingsSection.RECORDINGS, recordingsState) {
            item(key = "clips") {
                SettingCard("save_audio_card") {
                    SwitchRow(
                        title = stringResource(R.string.record_snores),
                        text = stringResource(R.string.record_snores_text, ClipStorage.KEPT_PER_NIGHT),
                        checked = savesClips,
                        onCheckedChange = viewModel::updateSaveAudioClips,
                        testTag = "save_audio_clips_switch"
                    )
                    KeepRecordingsPicker(viewModel)
                }
            }
            item(key = "full_sessions") { SessionRecordingCard(viewModel) }
        }
        section(SettingsSection.BACKUP, backupState) {
            item(key = "backup") { BackupRestoreCard(viewModel) }
        }
        section(SettingsSection.APP, appState) {
            item(key = "theme") { ThemeCard(viewModel) }
            item(key = "keyboard") {
                val shortcut by viewModel.monitoringShortcut.collectAsState()
                KeyboardShortcutsCard(shortcut, viewModel::updateMonitoringShortcut)
            }
            item(key = "automation") {
                val isEnabled by viewModel.automationControlEnabled.collectAsState()
                AutomationSettingsCard(isEnabled, viewModel::updateAutomationControlEnabled)
            }
        }
        item(key = "reset") { ResetAndVersion(onReset = viewModel::resetAllSettingsToDefaults) }
    }
}

@Composable
private fun nightState(alerts: Boolean, schedule: ScheduleSettings): String {
    val stop = when {
        !schedule.autoStopEnabled -> stringResource(R.string.stops_by_hand)
        schedule.stopMode == AutoStopMode.AT_TIME -> stringResource(R.string.stops_at, formatMinuteOfDay(LocalContext.current, schedule.stopMinuteOfDay))
        else -> stringResource(R.string.stops_after, formatDuration(schedule.stopDurationMinutes * 60.0))
    }
    return stringResource(if (alerts) R.string.night_alerts_on else R.string.night_alerts_off, stop)
}

@StringRes
private fun recordingsState(clips: Boolean, sessions: Boolean): Int = when {
    clips && sessions -> R.string.recordings_both
    clips -> R.string.recordings_snores
    sessions -> R.string.recordings_nights
    else -> R.string.off
}

@get:StringRes
private val ThemeMode.label: Int
    get() = when (this) {
        ThemeMode.SYSTEM -> R.string.theme_system
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
    }

@get:StringRes
private val KeepRecordings.label: Int
    get() = when (this) {
        KeepRecordings.WEEK -> R.string.keep_week
        KeepRecordings.MONTH -> R.string.keep_month
        KeepRecordings.QUARTER -> R.string.keep_quarter
        KeepRecordings.ALWAYS -> R.string.keep_always
    }

/** Asks before anything is deleted at once. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeepRecordingsPicker(viewModel: SnoreViewModel) {
    val keep by viewModel.keepRecordings.collectAsState()
    val bytes by viewModel.recordingBytes.collectAsState()
    val scope = rememberCoroutineScope()
    var asksAbout by remember { mutableStateOf<Pair<KeepRecordings, Int>?>(null) }
    LaunchedEffect(Unit) { viewModel.refreshClipStorage() }

    SettingTitle(stringResource(R.string.keep_recordings))
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        KeepRecordings.entries.forEach { option ->
            FilterChip(
                selected = keep == option,
                onClick = {
                    scope.launch {
                        val old = viewModel.countRecordingsOlderThan(option)
                        if (old > 0) asksAbout = option to old else viewModel.updateKeepRecordings(option)
                    }
                },
                label = { Text(stringResource(option.label)) },
                modifier = Modifier.testTag("keep_${option.name.lowercase()}")
            )
        }
    }
    SettingText(stringResource(R.string.recordings_size, SessionRecordingStore.formatSize(bytes)))

    asksAbout?.let { (option, old) ->
        ConfirmDeleteDialog(
            title = pluralStringResource(R.plurals.delete_recordings_question, old, old),
            text = stringResource(R.string.delete_old_text, stringResource(option.label)),
            onConfirm = { viewModel.updateKeepRecordings(option) },
            onDismiss = { asksAbout = null }
        )
    }
}

@Composable
private fun AlertsCard(isOn: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            Toast.makeText(context, R.string.alerts_need_permission, Toast.LENGTH_LONG).show()
        }
    }
    SettingCard("notify_on_snore_card") {
        SwitchRow(
            title = stringResource(R.string.snore_alerts),
            text = stringResource(R.string.snore_alerts_text),
            checked = isOn,
            onCheckedChange = { enable ->
                onChange(enable)
                val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                if (enable && needsPermission) permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            testTag = "notify_on_snore_switch"
        )
        SnoreAlertWarning()
    }
}

@Composable
private fun QuickStartCard() {
    val context = LocalContext.current
    SettingCard("quick_start_card") {
        SettingTitle(stringResource(R.string.quick_start))
        SettingText(
            stringResource(if (QuickStart.canOfferTile) R.string.quick_start_text else R.string.quick_start_text_old, stringResource(R.string.app_name))
        )
        if (QuickStart.canOfferTile) {
            TextButton(onClick = { QuickStart.offerTile(context) }, modifier = Modifier.testTag("add_tile_button")) { Text(stringResource(R.string.add_tile)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeCard(viewModel: SnoreViewModel) {
    val themeMode by viewModel.themeMode.collectAsState()
    val dynamicColor by viewModel.dynamicColor.collectAsState()
    SettingCard("theme_settings_card") {
        SettingTitle(stringResource(R.string.theme))
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(
                    selected = themeMode == mode,
                    onClick = { viewModel.updateThemeMode(mode) },
                    label = { Text(stringResource(mode.label)) },
                    modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}")
                )
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SwitchRow(
                title = stringResource(R.string.wallpaper_colors),
                text = stringResource(R.string.wallpaper_colors_text),
                checked = dynamicColor,
                onCheckedChange = viewModel::updateDynamicColor,
                testTag = "dynamic_color_switch"
            )
        }
    }
}

@Composable
private fun ResetAndVersion(onReset: () -> Unit) {
    var asks by remember { mutableStateOf(false) }
    SettingCard("reset_settings_card") {
        OutlinedButton(
            onClick = { asks = true },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("restore_defaults_button")
        ) { Text(stringResource(R.string.restore_defaults)) }
        SettingText(stringResource(R.string.version, BuildConfig.VERSION_NAME))
    }
    if (asks) {
        AlertDialog(
            onDismissRequest = { asks = false },
            title = { Text(stringResource(R.string.restore_defaults_question)) },
            text = { Text(stringResource(R.string.restore_defaults_text)) },
            confirmButton = {
                Button(
                    onClick = {
                        onReset()
                        asks = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_reset_button")
                ) { Text(stringResource(R.string.restore)) }
            },
            dismissButton = { TextButton(onClick = { asks = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

/** Always visible next to the snore alert switch, on or off, so that nobody finds out at 3 a.m. */
@Composable
fun SnoreAlertWarning(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.snore_alerts_warning),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("snore_alert_warning")
    )
}
