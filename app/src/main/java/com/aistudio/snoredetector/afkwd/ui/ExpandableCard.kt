package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.R

/**
 * An entry of a list: what matters at first sight, and everything else after a tap.
 *
 * @param edge a colored edge that is easy to follow while scrolling.
 * @param trailing buttons that are always there.
 * @param onClick null if a tap opens the details, otherwise what it does instead.
 * @param onLongClick with [onLongClickLabel] for screen readers.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ExpandableCard(
    isExpanded: Boolean,
    onToggle: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    edge: Color? = null,
    isHighlighted: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
    details: @Composable ColumnScope.() -> Unit,
    summary: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val toggleLabel = stringResource(if (isExpanded) R.string.hide_details else R.string.show_details)
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = if (isHighlighted) colors.primaryContainer else colors.surfaceVariant),
        border = BorderStroke(if (isHighlighted) 2.dp else 1.dp, if (isHighlighted) colors.primary else colors.outlineVariant)
    ) {
        Column(modifier = Modifier.drawBehind { if (edge != null) drawRect(edge, size = size.copy(width = 8.dp.toPx())) }) {
            val start = if (edge != null) 20.dp else 14.dp
            // Only this row, so that a screen reader reads the details one by one
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .combinedClickable(onClickLabel = toggleLabel, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel, onClick = onClick ?: onToggle)
                    .padding(start = start, end = 4.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    content = summary
                )
                trailing()
                IconButton(onClick = onToggle, modifier = Modifier.testTag("${testTag}_toggle")) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = toggleLabel,
                        tint = colors.onSurfaceVariant
                    )
                }
            }
            if (isExpanded) {
                Column(
                    modifier = Modifier
                        .padding(start = start, end = 14.dp, bottom = 10.dp)
                        .testTag("${testTag}_details"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    content = details
                )
            }
        }
    }
}

/** What can be done with an entry. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryActions(vararg actions: Triple<String, String, () -> Unit>) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((label, testTag, action) in actions) {
            TextButton(onClick = action, modifier = Modifier.testTag(testTag)) { Text(label) }
        }
    }
}
