package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel

/**
 * Every night as a chart, the newest one first. An open one is the same as on the dashboard. The others
 * are small, so that nights can be compared at a glance, and open with a tap.
 */
@Composable
fun NightCharts(viewModel: SnoreViewModel, history: History, state: LazyListState, onDoctor: () -> Unit, modifier: Modifier = Modifier) {
    val chosen by viewModel.openNights.collectAsState()
    val runningId by SnoreDetectionService.activeSessionId.collectAsState()
    LazyColumn(
        state = state,
        modifier = modifier.fillMaxSize().testTag("night_charts"),
        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(history.nights, key = { it.key }) { night ->
            val trace = loadTrace(viewModel, night.sessions)
            val isOpen = history.isOpen(night, chosen)
            val isRunning = night.sessions.any { it.isRunning(runningId) }
            val header: @Composable () -> Unit = {
                NightHeader(
                    night, trace, isOpen, showDivider = false, history.intensities, isRunning, viewModel.ear,
                    onToggle = { viewModel.toggleNight(night) },
                    onDoctor = onDoctor,
                    canBeSelected = night.sessions.any { !it.isRunning(runningId) },
                    // Leads to the list, where the others can be ticked too
                    onStartSelecting = { viewModel.startSelecting(night) },
                    hasGlance = !isOpen
                )
            }
            if (isOpen) SettingCard("night_card") {
                header()
                NightDetails(viewModel, history, night, trace, onAnalyse = night.tracedSessions.ifEmpty { null }?.let { ids -> { focus -> viewModel.openAnalysis(ids, focus) } })
            } else header()
        }
    }
}
