package com.aistudio.snoredetector.afkwd.ui

import android.content.res.Resources
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreIntensity
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.formatSessionRange
import com.aistudio.snoredetector.afkwd.data.usesHearingScale

/**
 * Emits each session as a [SessionHeader] followed by its events.
 */
fun LazyListScope.sessionItems(
    sessions: List<SnoreSession>,
    intensities: Map<Int, SnoreIntensity> = emptyMap(),
    runningId: Long? = null,
    onOpenTimeline: (SnoreSession) -> Unit = {},
    eventContent: @Composable LazyItemScope.(SnoreEvent) -> Unit
) {
    sessions.forEachIndexed { index, session ->
        item(key = session.key) {
            val isRunning = runningId != null && session.recorded?.id == runningId
            SessionHeader(session, showDivider = index > 0, intensities, isRunning, onOpenTimeline = { onOpenTimeline(session) })
        }
        items(session.events, key = { it.id }) { event ->
            eventContent(event)
        }
    }
}

/** Shown above the events of a session: its time span, how it was, and the way to its timeline. */
@Composable
fun SessionHeader(
    session: SnoreSession,
    showDivider: Boolean,
    intensities: Map<Int, SnoreIntensity> = emptyMap(),
    isRunning: Boolean = false,
    onOpenTimeline: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("session_header_${session.startMillis}")
    ) {
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(top = 10.dp, bottom = 12.dp),
                color = MaterialTheme.colorScheme.outline
            )
        }
        val summary = sessionSummary(currentResources(), session, intensities)
            .let { if (isRunning) stringResource(R.string.still_running, it) else it }
        val timelineId = session.recorded?.takeIf { it.usesHearingScale }?.id
        if (isNarrowForText()) {
            SessionTexts(session, summary)
            if (timelineId != null) TimelineButton(timelineId, onOpenTimeline)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SessionTexts(session, summary, Modifier.weight(1f))
                if (timelineId != null) TimelineButton(timelineId, onOpenTimeline)
            }
        }
    }
}

@Composable
private fun SessionTexts(session: SnoreSession, summary: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Text(
            text = formatSessionRange(LocalContext.current, session),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(text = summary, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        gapNote(currentResources(), session.recorded?.mediaGapMinutes ?: 0.0, session.recorded?.microphoneGapMinutes ?: 0.0)?.let {
            Text(text = it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun TimelineButton(sessionId: Long, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag("open_timeline_$sessionId")) { Text(stringResource(R.string.timeline)) }
}

private fun sessionSummary(resources: Resources, session: SnoreSession, intensities: Map<Int, SnoreIntensity>): String {
    if (session.events.isEmpty()) return resources.getString(R.string.no_snoring_in_session)
    return (
        listOf(
            resources.count(R.plurals.episode_count, session.events.size),
            resources.getString(R.string.of_snoring, formatDuration(session.events.sumOf { it.snoringTime }))
        ) + strongCounts(resources, session.events.mapNotNull { intensities[it.id]?.grade })
        ).joinToString(", ")
}
