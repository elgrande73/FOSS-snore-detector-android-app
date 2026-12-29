package com.aistudio.snoredetector.afkwd.ui

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.EarProblem
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.schedule.OldNightsJob
import com.aistudio.snoredetector.afkwd.viewmodel.EarController
import com.aistudio.snoredetector.afkwd.viewmodel.OldNightsPlan
import kotlin.math.ceil

private val SIZE get() = SessionRecordingStore.formatSize(EarModel.BYTES)

/** Leads to the file with the network: the browser loads it, because the app has no internet access, and then it is chosen here. */
@Composable
fun GetModelDialog(ear: EarController, onReady: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val state by ear.state.collectAsState()
    val problem by ear.problem.collectAsState()
    val isChecking = state == EarState.Checking
    val chooseFile = rememberFilePicker(OpenDownload()) { file -> if (file != null) ear.install(file) }
    fun dismiss() {
        ear.forgetProblem()
        onDismiss()
    }
    LaunchedEffect(state) { if (state is EarState.Ready) onReady() }

    AlertDialog(
        onDismissRequest = { if (!isChecking) dismiss() },
        title = { Text(stringResource(R.string.get_model)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("get_model_dialog"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingText(stringResource(R.string.get_model_text))
                Step(1, stringResource(R.string.model_step_download), stringResource(R.string.model_step_download_text, SIZE).withWholeNumbers()) {
                    Button(
                        onClick = { openOrToast(context, Intent(Intent.ACTION_VIEW, EarModel.URL.toUri())) }, enabled = !isChecking, modifier = Modifier.testTag("download_model_button")
                    ) { Text(stringResource(R.string.open_in_browser)) }
                }
                Step(2, stringResource(R.string.model_step_choose), stringResource(R.string.model_step_choose_text, EarModel.FILE_NAME)) {
                    problem?.let {
                        Text(
                            it.text(currentResources()), fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("model_problem")
                        )
                    }
                    if (isChecking) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                        SettingText(stringResource(R.string.model_checking))
                    } else FilledTonalButton(onClick = { chooseFile(arrayOf("*/*")) }, modifier = Modifier.testTag("choose_model_button")) { Text(stringResource(R.string.choose_file)) }
                }
                HorizontalDivider()
                Costs(computing = stringResource(R.string.model_computing_usual), battery = stringResource(R.string.model_battery_low))
            }
        },
        confirmButton = { TextButton(onClick = ::dismiss, enabled = !isChecking) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun Step(number: Int, title: String, text: String, action: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(number.toString(), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SettingTitle(title)
            SettingText(text)
            action()
        }
    }
}

/** What the network needs, for people who wonder whether their phone can do it. */
@Composable
private fun Costs(computing: String, battery: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Cost(stringResource(R.string.model_storage), SIZE)
        Cost(stringResource(R.string.model_memory), stringResource(R.string.model_memory_value))
        Cost(stringResource(R.string.model_computing), computing)
        Cost(stringResource(R.string.model_battery), battery)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Cost(name: String, value: String) {
    FlowRow(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.SpaceBetween) {
        SettingText(name)
        Text(value, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** What the network needs on this phone, the older nights it can still listen to, and the way to remove it. */
@Composable
fun AboutModelDialog(ear: EarController, onDismiss: () -> Unit) {
    val state by ear.state.collectAsState()
    val oldNights by ear.oldNights.collectAsState()
    val progress by OldNightsJob.progress.collectAsState()
    var asksToRemove by rememberSaveable { mutableStateOf(false) }
    val ready = state as? EarState.Ready ?: return
    // Again when a night is done
    LaunchedEffect(progress?.night) { ear.lookForOldNights() }

    if (asksToRemove) ConfirmDeleteDialog(
        title = stringResource(R.string.remove_model_question), text = stringResource(R.string.remove_model_text), button = stringResource(R.string.remove_model),
        onConfirm = {
            ear.remove()
            onDismiss()
        },
        onDismiss = { asksToRemove = false }
    ) else AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.about_model)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("about_model_dialog"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingText(stringResource(R.string.about_model_text))
                val battery = ready.batteryPercentPerNight
                Costs(
                    computing = stringResource(R.string.model_computing_here, formatDuration(ready.minutesPerNight * 60.0)),
                    battery = if (battery < 1) stringResource(R.string.model_battery_low) else stringResource(R.string.model_battery_value, ceil(battery).toInt())
                )
                oldNights?.takeIf { it.nights > 0 }?.let {
                    HorizontalDivider()
                    OldNightsSection(ear, it, formatDuration(ready.minutes(it.work) * 60.0))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = { TextButton(onClick = { asksToRemove = true }, modifier = Modifier.testTag("remove_model_button")) { Text(stringResource(R.string.remove_model)) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OldNightsSection(ear: EarController, plan: OldNightsPlan, duration: String) {
    Column(Modifier.testTag("old_nights"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingTitle(pluralStringResource(R.plurals.old_night_count, plan.nights, plan.nights))
        SettingText(pluralStringResource(R.plurals.old_nights_text, plan.nights, plan.nights, duration).withWholeNumbers())
        OldNightsAction(ear, plan)
    }
}

/** Starts it, or says how far it is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OldNightsAction(ear: EarController, plan: OldNightsPlan) {
    val progress by OldNightsJob.progress.collectAsState()
    if (!plan.isPlanned) FilledTonalButton(onClick = ear::listenToOldNights, modifier = Modifier.testTag("old_nights_button")) { Text(stringResource(R.string.old_nights_button)) }
    else FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            progress?.let { stringResource(R.string.old_nights_progress, it.night, it.nights, (it.done * 100).toInt()) } ?: stringResource(R.string.old_nights_waiting),
            fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.align(Alignment.CenterVertically).testTag("old_nights_progress")
        )
        TextButton(onClick = ear::stopListening, modifier = Modifier.testTag("old_nights_stop")) { Text(stringResource(R.string.stop)) }
    }
}

/** Why there is nothing to compare in a night, and the way to change that if it was recorded. @param sessions of this night */
@Composable
fun NightNotHeard(ear: EarController, sessions: List<Long>) {
    val state by ear.state.collectAsState()
    val plan by ear.oldNights.collectAsState()
    val progress by OldNightsJob.progress.collectAsState()
    LaunchedEffect(state, progress?.night) { ear.lookForOldNights() }
    SettingText(stringResource(R.string.night_not_heard), Modifier.testTag("night_not_heard"))
    plan?.takeIf { state is EarState.Ready && sessions.any(it.sessions::contains) }?.let {
        SettingText(stringResource(R.string.night_can_be_heard))
        OldNightsAction(ear, it)
    }
}

private fun EarProblem.text(resources: Resources): String = when (this) {
    EarProblem.NOT_READ -> resources.getString(R.string.model_not_read)
    EarProblem.WRONG_FILE -> resources.getString(R.string.model_wrong_file, EarModel.FILE_NAME, SIZE).withWholeNumbers()
    EarProblem.NOT_WORKING -> resources.getString(R.string.model_not_working)
    EarProblem.TOO_SLOW -> resources.getString(R.string.model_too_slow)
}

/** Android's file picker. It begins in "Downloads", as far as the phone knows how to do that. */
private class OpenDownload : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent = super.createIntent(context, input).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) putExtra(DocumentsContract.EXTRA_INITIAL_URI, DOWNLOADS)
    }

    private companion object {
        val DOWNLOADS: Uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download")
    }
}
