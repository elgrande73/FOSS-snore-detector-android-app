package com.aistudio.snoredetector.afkwd

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.parseDetectionSnapshot
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.keyboard.FocusRing
import com.aistudio.snoredetector.afkwd.keyboard.KeyChord
import com.aistudio.snoredetector.afkwd.keyboard.ShortcutAction
import com.aistudio.snoredetector.afkwd.keyboard.Shortcuts
import com.aistudio.snoredetector.afkwd.schedule.ScheduleAlarms
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.ui.AppIcons
import com.aistudio.snoredetector.afkwd.ui.AppNavigation
import com.aistudio.snoredetector.afkwd.ui.AppTab
import com.aistudio.snoredetector.afkwd.ui.AppliedSettingsMessage
import com.aistudio.snoredetector.afkwd.ui.DashboardTab
import com.aistudio.snoredetector.afkwd.ui.GuideTab
import com.aistudio.snoredetector.afkwd.ui.HistoryTab
import com.aistudio.snoredetector.afkwd.ui.SettingsTab
import com.aistudio.snoredetector.afkwd.ui.ShortcutListDialog
import com.aistudio.snoredetector.afkwd.ui.StatisticsTab
import com.aistudio.snoredetector.afkwd.ui.color
import com.aistudio.snoredetector.afkwd.ui.theme.MyApplicationTheme
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: SnoreViewModel by viewModels()
    private var startMonitoringOnResume = false

    // Held here rather than in the composition, because keyboard shortcuts reach the activity first
    private var selectedTab by mutableStateOf(AppTab.DASHBOARD)
    private var isShortcutListOpen by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Not on rotation or restore: those bring back the reminder's intent, but no new tap
        startMonitoringOnResume = savedInstanceState == null && ScheduleAlarms.isStartMonitoringIntent(intent)
        savedInstanceState?.getString(STATE_TAB)?.let { name -> // survives rotation (#11)
            selectedTab = AppTab.entries.firstOrNull { it.name == name } ?: AppTab.DASHBOARD
        }
        parseDetectionSnapshot(savedInstanceState?.getString(STATE_TRIED))?.let(viewModel::tryDetection)
        savedInstanceState?.getLongArray(STATE_PLACE)?.let(viewModel::restorePlace)
        enableEdgeToEdge()
        setContent {
            val themeMode by viewModel.themeMode.collectAsState()
            val dynamicColor by viewModel.dynamicColor.collectAsState()
            val monitoringShortcut by viewModel.monitoringShortcut.collectAsState()

            MyApplicationTheme(
                themeMode = themeMode,
                dynamicColor = dynamicColor
            ) {
                val context = LocalContext.current
                var wasMicRefused by rememberSaveable { mutableStateOf(false) }
                var hasMicPermission by remember { mutableStateOf(isGranted(context, Manifest.permission.RECORD_AUDIO)) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { permissions ->
                    hasMicPermission = permissionAfterResult(
                        permissions, Manifest.permission.RECORD_AUDIO, hasMicPermission
                    )
                    viewModel.refreshAvailableInputDevices()
                    if (Manifest.permission.RECORD_AUDIO in permissions) wasMicRefused = !hasMicPermission
                }
                // It can also be allowed in Android's settings
                LifecycleResumeEffect(Unit) {
                    hasMicPermission = isGranted(context, Manifest.permission.RECORD_AUDIO)
                    onPauseOrDispose { }
                }

                // The microphone is needed for everything, notifications only for alerts, so those are
                // asked for once. Bluetooth is asked for when a Bluetooth microphone is chosen.
                LaunchedEffect(Unit) {
                    val missing = buildList {
                        if (!hasMicPermission) add(Manifest.permission.RECORD_AUDIO)
                        if (shouldAskForNotifications(context)) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
                }

                BackHandler(enabled = selectedTab != AppTab.DASHBOARD) { open(AppTab.DASHBOARD) }
                KeepScreenOnWhilePlaying(viewModel)
                val states = rememberSaveableStateHolder()
                FocusRing {
                    AppNavigation(selected = selectedTab, onSelect = ::open) {
                        // Older nights, their backup and the guide are there without it
                        if (!hasMicPermission && selectedTab == AppTab.DASHBOARD) {
                            PermissionExplanationScreen(
                                onTriggerRequest = { permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) },
                                onOpenSettings = if (wasMicRefused) ({ openAppSettings(context) }) else null
                            )
                        } else Box {
                            when (selectedTab) {
                                // The analysis shows the same night, so what plays can go on
                                AppTab.DASHBOARD -> DashboardTab(viewModel, onOpenHistory = { selectedTab = AppTab.HISTORY })
                                AppTab.HISTORY -> states.SaveableStateProvider(AppTab.HISTORY) { HistoryTab(viewModel) }
                                AppTab.STATISTICS -> StatisticsTab(viewModel)
                                AppTab.SETTINGS -> SettingsTab(viewModel)
                                AppTab.GUIDE -> GuideTab()
                            }
                            AppliedSettingsMessage(viewModel, Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
                if (isShortcutListOpen) {
                    ShortcutListDialog(monitoringShortcut) { isShortcutListOpen = false }
                }
            }
        }
    }

    /** A recording only plays while it is on the screen, see CONCEPT.md. */
    private fun open(tab: AppTab) {
        if (tab != selectedTab) {
            viewModel.stopAudio()
            if (tab == AppTab.HISTORY) viewModel.comeBackToHistory()
        } else if (tab == AppTab.HISTORY) viewModel.toNewestNight()
        selectedTab = tab
    }

    private var hasChosenFocus = false
    private var isSpaceDown = false

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_TAB, selectedTab.name)
        outState.putString(STATE_TRIED, viewModel.tried.value?.toSnapshot())
        outState.putLongArray(STATE_PLACE, viewModel.place)
    }

    @SuppressLint("RestrictedApi") // Overriding this framework method is public API; lint reports it by mistake
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val action = Shortcuts.beforeFocus(KeyChord.of(event), viewModel.monitoringShortcut.value)
            ?: return playWithSpace(event) || super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) perform(action)
        return true // the release too, or the focused control would get half a key press
    }

    /**
     * The first key press after touching the screen makes Android focus some control. Space would
     * press that one, although nobody chose it, so until focus was moved with a key Space plays.
     */
    private fun playWithSpace(event: KeyEvent): Boolean {
        if (event.keyCode in FOCUS_KEYS) hasChosenFocus = true
        if (event.keyCode != KeyEvent.KEYCODE_SPACE || hasChosenFocus) return false
        val action = Shortcuts.afterFocus(KeyChord.of(event), null, viewModel.hasPlaybackKeys) ?: return false
        // That first press never gets here, because Android uses it up. Only its release does.
        val isRelease = event.action == KeyEvent.ACTION_UP
        if (if (isRelease) !isSpaceDown else event.repeatCount == 0) perform(action)
        isSpaceDown = !isRelease
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        hasChosenFocus = false
        return super.dispatchTouchEvent(event)
    }

    /** Only gets the keys that the focused control did not use. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val action = Shortcuts.afterFocus(
            KeyChord.of(event), event.unicodeChar.toChar(), viewModel.hasPlaybackKeys
        ) ?: return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) perform(action)
        return true
    }

    private fun perform(action: ShortcutAction) {
        when (action) {
            ShortcutAction.TOGGLE_MONITORING -> toggleMonitoring()
            ShortcutAction.SHOW_HELP -> isShortcutListOpen = true
            ShortcutAction.TAB_1, ShortcutAction.TAB_2, ShortcutAction.TAB_3, ShortcutAction.TAB_4, ShortcutAction.TAB_5 ->
                open(AppTab.entries[action.ordinal - ShortcutAction.TAB_1.ordinal])
            ShortcutAction.PLAY_OR_PAUSE -> viewModel.playOrPause()
            ShortcutAction.NEXT -> viewModel.playNeighbour(1)
            ShortcutAction.PREVIOUS -> viewModel.playNeighbour(-1)
            ShortcutAction.AUTOPLAY -> if (viewModel.isEpisodeListOpen) viewModel.toggleAutoplay()
        }
    }

    private fun toggleMonitoring() {
        val message = when {
            !isGranted(this, Manifest.permission.RECORD_AUDIO) -> R.string.allow_microphone_first
            SnoreDetectionService.isServiceRunning.value -> R.string.monitoring_stopped
            BackupManager.isRestoring.value -> R.string.start_after_restore
            else -> R.string.monitoring_started
        }
        if (isGranted(this, Manifest.permission.RECORD_AUDIO) && !BackupManager.isRestoring.value) viewModel.toggleMonitoring()
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) viewModel.stopAudio()
    }

    override fun onRestart() {
        super.onRestart()
        if (selectedTab == AppTab.HISTORY) viewModel.comeBackToHistory()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        startMonitoringOnResume = ScheduleAlarms.isStartMonitoringIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (startMonitoringOnResume) {
            startMonitoringOnResume = false
            // Waits for onResume because the microphone service must start while the app is visible
            if (isGranted(this, Manifest.permission.RECORD_AUDIO) && !SnoreDetectionService.isServiceRunning.value) {
                viewModel.startServiceDetection()
            }
        }
    }
}

        private val FOCUS_KEYS = setOf(
            KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT
        )
private const val STATE_TAB = "selectedTab"
private const val STATE_TRIED = "triedSettings"
private const val STATE_PLACE = "playPlace"
private const val PREF_NOTIFICATIONS_ASKED = "notificationPermissionAsked"

/** Otherwise Android would switch it off after a while, often after 30 seconds, and that would pause the recording. */
@Composable
private fun KeepScreenOnWhilePlaying(viewModel: SnoreViewModel) {
    val isPlaying by viewModel.isPlaying.collectAsState()
    val view = LocalView.current
    DisposableEffect(isPlaying) {
        view.keepScreenOn = isPlaying
        onDispose { view.keepScreenOn = false }
    }
}

private fun isGranted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** True the first time only. A "no" is an answer, and the snore alert switch asks again if needed. */
private fun shouldAskForNotifications(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
    if (isGranted(context, Manifest.permission.POST_NOTIFICATIONS)) return false
    val prefs = context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
    if (prefs.getBoolean(PREF_NOTIFICATIONS_ASKED, false)) return false
    prefs.edit().putBoolean(PREF_NOTIFICATIONS_ASKED, true).apply()
    return true
}

/**
 * A permission result only contains the permissions in that request, so a permission that
 * wasn't requested keeps its current state instead of counting as denied.
 */
internal fun permissionAfterResult(
    results: Map<String, Boolean>,
    permission: String,
    current: Boolean
): Boolean = results[permission] ?: current

private fun openAppSettings(context: Context) =
    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))

/** @param onOpenSettings null until the microphone was refused. After two refusals Android doesn't ask any more. */
@Composable
fun PermissionExplanationScreen(onTriggerRequest: () -> Unit, onOpenSettings: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = AppIcons.Microphone,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(72.dp)
        )
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.permission_title),
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.permission_text),
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            lineHeight = 22.sp
        )
        Spacer(modifier = Modifier.height(32.dp))
        Button(
            onClick = onTriggerRequest,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .testTag("request_permission_button")
        ) {
            Text(stringResource(R.string.continue_button), fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }
        if (onOpenSettings != null) {
            TextButton(onClick = onOpenSettings, modifier = Modifier.testTag("open_app_settings_button")) {
                Text(stringResource(R.string.open_settings))
            }
        }
    }
}
