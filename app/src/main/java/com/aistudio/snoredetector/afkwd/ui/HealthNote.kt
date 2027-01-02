package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R

/**
 * Below every night without snoring. Always the same words, whatever was measured, because the app can't tell whether
 * somebody is healthy. See "What the app can't tell" in CONCEPT.md.
 *
 * @param onDoctor leads to what the Guide says about it
 */
@Composable
fun HealthNote(onDoctor: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth().testTag("health_note"), shape = RoundedCornerShape(16.dp), color = colors.surface) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
            Text(stringResource(R.string.health_note), fontSize = 14.sp, lineHeight = 20.sp, color = colors.onSurface)
            TextButton(onClick = onDoctor, contentPadding = PaddingValues(vertical = 8.dp), modifier = Modifier.testTag("see_a_doctor_button")) { Text(stringResource(R.string.guide_doctor)) }
        }
    }
}
