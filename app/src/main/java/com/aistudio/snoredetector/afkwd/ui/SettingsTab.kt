package com.aistudio.snoredetector.afkwd.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.aistudio.snoredetector.afkwd.BuildConfig
import com.aistudio.snoredetector.afkwd.schedule.AutoStopMode
import com.aistudio.snoredetector.afkwd.schedule.ScheduleSettings
import com.aistudio.snoredetector.afkwd.service.DetectionPreset
import com.aistudio.snoredetector.afkwd.ui.theme.ThemeMode
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel
import java.util.Locale

/** The groups of settings, in the order in which most people need them. */
private enum class SettingsSection(val title: String, val icon: ImageVector) {
    MICROPHONE("Microphone", AppIcons.Microphone),
    DETECTION("Snore detection", Icons.AutoMirrored.Filled.List),
    NIGHT("During the night", Icons.Default.DateRange),
    RECORDINGS("Recordings", Icons.Default.PlayArrow),
    BACKUP("Backup", AppIcons.Save),
    APP("Appearance, keyboard and automation", Icons.Default.Settings)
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

    val open = rememberSaveable { mutableStateOf(emptyList<String>()) }
    StopSetupCheckWhenLeaving(onLeave = viewModel.setupCheck::stop)

    fun LazyListScope.section(section: SettingsSection, state: String, content: LazyListScope.() -> Unit) {
        val isOpen = section.name in open.value
        item(key = "header_${section.name}") {
            SettingsSectionHeader(
                title = section.title,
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

        section(SettingsSection.MICROPHONE, microphone.ifBlank { "Phone microphone" }) {
            item(key = "microphone") { MicrophoneCard(viewModel) }
        }
        section(SettingsSection.DETECTION, DetectionPreset.of(detection)?.label ?: "Your own values") {
            detectionCriteria(detection, viewModel::updateDetection)
        }
        section(SettingsSection.NIGHT, nightState(alerts, schedule)) {
            item(key = "alerts") { AlertsCard(alerts, viewModel::updateNotifyOnSnore) }
            item(key = "media_pause") {
                SettingCard("media_coexistence_card") {
                    SwitchRow(
                        title = "Pause while media plays",
                        text = "Nothing counts as a snore while this phone plays music, a podcast or a video. Detection goes on by itself afterwards.",
                        checked = detection.ignoreDuringMediaPlayback,
                        onCheckedChange = viewModel::updateIgnoreDuringMediaPlayback,
                        testTag = "ignore_during_media_playback_switch"
                    )
                }
            }
            item(key = "schedule") { ScheduleSettingsCard(schedule, viewModel::updateScheduleSettings) }
            item(key = "reliability") { MonitoringReliabilityCard() }
        }
        section(SettingsSection.RECORDINGS, recordingsState(savesClips, savesSessions)) {
            item(key = "clips") {
                SettingCard("save_audio_card") {
                    SwitchRow(
                        title = "Record snores",
                        text = "Keeps up to 12 seconds of every snoring episode, to listen to in History. The recordings stay on this phone.",
                        checked = savesClips,
                        onCheckedChange = viewModel::updateSaveAudioClips,
                        testTag = "save_audio_clips_switch"
                    )
                }
            }
            item(key = "full_sessions") { SessionRecordingCard(viewModel) }
        }
        section(SettingsSection.BACKUP, if (weeklyBackup.folder != null) "Every week" else "No automatic backup") {
            item(key = "backup") { BackupRestoreCard(viewModel) }
        }
        section(SettingsSection.APP, "${themeMode.label} theme") {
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

private fun nightState(alerts: Boolean, schedule: ScheduleSettings): String {
    val stop = when {
        !schedule.autoStopEnabled -> "stops by hand"
        schedule.stopMode == AutoStopMode.AT_TIME ->
            String.format(Locale.US, "stops at %02d:%02d", schedule.stopMinuteOfDay / 60, schedule.stopMinuteOfDay % 60)
        else -> String.format(Locale.US, "stops after %d:%02d h", schedule.stopDurationMinutes / 60, schedule.stopDurationMinutes % 60)
    }
    return "Alerts ${if (alerts) "on" else "off"}, $stop"
}

private fun recordingsState(clips: Boolean, sessions: Boolean): String = when {
    clips && sessions -> "Snores and whole nights"
    clips -> "Snores only"
    sessions -> "Whole nights only"
    else -> "Off"
}

private val ThemeMode.label: String get() = name.lowercase().replaceFirstChar(Char::uppercase)

@Composable
private fun AlertsCard(isOn: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            Toast.makeText(context, "Alerts need the notification permission. You can allow it in Android's settings.", Toast.LENGTH_LONG).show()
        }
    }
    SettingCard("notify_on_snore_card") {
        SwitchRow(
            title = "Snore alerts",
            text = "Sends a notification when snoring starts, which a smartwatch can pass on. It comes about 20 seconds late, because similar snores have to follow first.",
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeCard(viewModel: SnoreViewModel) {
    val themeMode by viewModel.themeMode.collectAsState()
    val dynamicColor by viewModel.dynamicColor.collectAsState()
    SettingCard("theme_settings_card") {
        SettingTitle("Theme")
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(
                    selected = themeMode == mode,
                    onClick = { viewModel.updateThemeMode(mode) },
                    label = { Text(mode.label) },
                    modifier = Modifier.testTag("theme_chip_${mode.name.lowercase()}")
                )
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SwitchRow(
                title = "Colors of the wallpaper",
                text = "Uses the colors Android derives from your wallpaper.",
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
        ) { Text("Restore default settings") }
        SettingText("Snore Detector ${BuildConfig.VERSION_NAME}. Free and open source, without internet access.")
    }
    if (asks) {
        AlertDialog(
            onDismissRequest = { asks = false },
            title = { Text("Restore default settings?") },
            text = { Text("All settings go back to their defaults, including the microphone. Your history and recordings stay.") },
            confirmButton = {
                Button(
                    onClick = {
                        onReset()
                        asks = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("confirm_reset_button")
                ) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { asks = false }) { Text("Cancel") } }
        )
    }
}

/** Always visible next to the snore alert switch, on or off, so that nobody finds out at 3 a.m. */
@Composable
fun SnoreAlertWarning(modifier: Modifier = Modifier) {
    Text(
        text = "⚠ May disturb your sleep. Alerts can wake you or your partner. This is not a treatment for snoring.",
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
