package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.service.MonitorControlActivity

/**
 * Opt-in for [MonitorControlActivity], showing the values automation apps need once it is enabled.
 */
@Composable
fun AutomationSettingsCard(enabled: Boolean, onEnabledChange: (Boolean) -> Unit) {
    SettingCard("automation_control_card") {
        SwitchRow(
            title = "Automation",
            text = "Lets apps such as Tasker or MacroDroid start and stop monitoring with your settings. While this is on, any app on this phone can do the same.",
            checked = enabled,
            onCheckedChange = onEnabledChange,
            testTag = "automation_control_switch"
        )

        if (enabled) {
            Text(
                text = "Send an intent with the target set to Activity:",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SelectionContainer {
                Column(
                    modifier = Modifier.testTag("automation_control_details"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AutomationValue("Package", LocalContext.current.packageName)
                    AutomationValue("Class", MonitorControlActivity::class.java.name)
                    AutomationValue("Start action", MonitorControl.ACTION_START_MONITORING)
                    AutomationValue("Stop action", MonitorControl.ACTION_STOP_MONITORING)
                }
            }
            Text(
                text = "The automation app needs the \"Display over other apps\" permission, otherwise Android blocks the request. Starting from a sleeping phone turns the screen on for a moment.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        }
}

@Composable
private fun AutomationValue(label: String, value: String) {
    Column {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
