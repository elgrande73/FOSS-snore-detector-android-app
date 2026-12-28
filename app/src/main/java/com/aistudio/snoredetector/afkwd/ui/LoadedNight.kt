package com.aistudio.snoredetector.afkwd.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.viewmodel.SnoreViewModel

/** What was heard in some sessions, and what can be heard of them. */
class LoadedNight(
    /** Null for sessions of versions that did not note it. */
    val trace: NightTrace?,
    /** Null if nothing was recorded. */
    val sound: NightSound?
) {
    /** Whether anything stood out from the room. */
    val hasSounds: Boolean get() = !trace?.points.isNullOrEmpty()
}

/** @return null until it is loaded. A running session changes whenever it is saved. */
@Composable
fun loadNight(viewModel: SnoreViewModel, sessions: List<SnoreSession>): LoadedNight? {
    val night by produceState<LoadedNight?>(null, sessions) { value = LoadedNight(viewModel.loadTrace(sessions), viewModel.loadSound(sessions)) }
    return night
}
