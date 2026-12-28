package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import java.text.SimpleDateFormat
import java.util.Date

/** What went wrong, in plain words first. The technical part is for bug reports. */
@Composable
fun ProblemList(
    problems: List<ErrorLog>,
    dateFormatter: SimpleDateFormat,
    onShare: (ErrorLog) -> Unit,
    onSave: (ErrorLog) -> Unit,
    onDelete: (ErrorLog) -> Unit,
    onDeleteAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(modifier = modifier.testTag("problem_list"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "intro") {
            SettingText(stringResource(R.string.problems_intro))
        }
        items(problems, key = { it.id }) { problem ->
            var isExpanded by rememberSaveable(problem.id) { mutableStateOf(false) }
            ExpandableCard(
                isExpanded = isExpanded,
                onToggle = { isExpanded = !isExpanded },
                testTag = "problem_${problem.id}",
                edge = MaterialTheme.colorScheme.error,
                details = {
                    SelectionContainer {
                        Text(
                            text = "${problem.errorType} (${problem.component})\n${problem.diagnosticDetails}",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    EntryActions(
                        Triple(stringResource(R.string.share), "share_error_log_${problem.id}") { onShare(problem) },
                        Triple(stringResource(R.string.save), "export_error_log_${problem.id}") { onSave(problem) },
                        Triple(stringResource(R.string.delete), "delete_error_log_${problem.id}") { onDelete(problem) }
                    )
                }
            ) {
                Text(problem.message, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                SettingText(dateFormatter.format(Date(problem.timestamp)))
            }
        }
        item(key = "delete_all") {
            OutlinedButton(onClick = onDeleteAll, modifier = Modifier.testTag("clear_errors_button")) { Text(stringResource(R.string.delete_all)) }
        }
    }
}
