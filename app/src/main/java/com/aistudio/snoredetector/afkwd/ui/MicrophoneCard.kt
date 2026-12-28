package com.aistudio.snoredetector.afkwd.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.AudioInputDevice
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel

/** Chooses the microphone. The list follows what is connected. */
@Composable
fun MicrophoneCard(viewModel: SnoreViewModel) {
    val context = LocalContext.current
    val devices by viewModel.availableInputDevices.collectAsState()
    val selectedId by viewModel.selectedAudioInputId.collectAsState()
    val selectedName by viewModel.selectedAudioInputName.collectAsState()
    val isMonitoring by SnoreDetectionService.isServiceRunning.collectAsState()
    val activeName by SnoreDetectionService.activeInputDeviceName.collectAsState()

    // Android 12+ needs a permission to use a Bluetooth microphone; everyone else is never asked (#22)
    var pendingDevice by remember { mutableStateOf<AudioInputDevice?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val device = pendingDevice
        pendingDevice = null
        if (granted && device != null) {
            viewModel.refreshAvailableInputDevices()
            viewModel.updateSelectedAudioInput(device)
        } else if (!granted) {
            Toast.makeText(context, R.string.bluetooth_permission, Toast.LENGTH_LONG).show()
        }
    }
    val select: (AudioInputDevice) -> Unit = { device ->
        val needsPermission = device.isBluetooth && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingDevice = device
            permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            viewModel.updateSelectedAudioInput(device)
        }
    }
    // A headset may have been connected in Android's settings meanwhile
    LifecycleResumeEffect(Unit) {
        viewModel.refreshAvailableInputDevices()
        onPauseOrDispose { }
    }

    SettingCard("audio_input_source_card") {
        SettingText(stringResource(R.string.microphone_text))
        Column {
            devices.forEach { device ->
                val isSelected = selectedId == device.id || (selectedId == -1 && device.id == -1)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = isSelected, role = Role.RadioButton) { select(device) }
                        .padding(vertical = 8.dp)
                        .testTag("audio_input_device_${device.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RadioButton(selected = isSelected, onClick = null)
                    Column {
                        Text(
                            text = microphoneName(device.name),
                            fontSize = 14.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        device.kind?.let { Text(stringResource(it), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
        if (selectedId != -1 && devices.none { it.id == selectedId }) {
            Text(
                text = stringResource(R.string.microphone_not_connected, selectedName),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error
            )
        }
        if (isMonitoring) SettingText(stringResource(R.string.microphone_in_use, microphoneName(activeName)))
        if (devices.size == 1) {
            SettingText(stringResource(R.string.microphone_connect_hint))
        }
    }
}

/** How it is connected, unless the name says so. */
@get:StringRes
private val AudioInputDevice.kind: Int?
    get() = when {
        isBluetooth -> R.string.type_bluetooth
        isUsb -> R.string.type_usb
        isWired -> R.string.type_wired
        else -> null
    }
