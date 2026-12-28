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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.service.MonitorControlActivity

/**
 * Opt-in for [MonitorControlActivity], showing the values automation apps need once it is enabled.
 */
@Composable
fun AutomationSettingsCard(enabled: Boolean, onEnabledChange: (Boolean) -> Unit) {
    SettingCard("automation_control_card") {
        SwitchRow(
            title = stringResource(R.string.automation),
            text = stringResource(R.string.automation_text),
            checked = enabled,
            onCheckedChange = onEnabledChange,
            testTag = "automation_control_switch"
        )

        if (enabled) {
            Text(
                text = stringResource(R.string.automation_intent),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            SelectionContainer {
                Column(
                    modifier = Modifier.testTag("automation_control_details"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AutomationValue(stringResource(R.string.automation_package), LocalContext.current.packageName)
                    AutomationValue(stringResource(R.string.automation_class), MonitorControlActivity::class.java.name)
                    AutomationValue(stringResource(R.string.automation_start), MonitorControl.ACTION_START_MONITORING)
                    AutomationValue(stringResource(R.string.automation_stop), MonitorControl.ACTION_STOP_MONITORING)
                }
            }
            Text(
                text = stringResource(R.string.automation_overlay),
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
