package com.aistudio.snoredetector.afkwd.viewmodel

import android.content.Context
import android.net.Uri
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.EarProblem
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.data.NightsSoFar
import com.aistudio.snoredetector.afkwd.data.OldNights
import com.aistudio.snoredetector.afkwd.schedule.OldNightsJob
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** @property isPlanned whether the AI listens to older nights as soon as the phone is charging */
data class OldNightsPlan(val nights: NightsSoFar, val isPlanned: Boolean)

/** The AI model on this phone: how it gets here, and what else can be done with it. */
class EarController(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val model = EarModel(context)

    private val _state = MutableStateFlow(model.state())
    val state = _state.asStateFlow()

    private val _problem = MutableStateFlow<EarProblem?>(null)
    /** What is wrong with the file that was chosen last. */
    val problem = _problem.asStateFlow()

    private val _oldNights = MutableStateFlow<OldNightsPlan?>(null)
    /** How well the AI knows the nights so far. Null until [lookForOldNights] has found out. */
    val oldNights = _oldNights.asStateFlow()

    /** Takes the file with the network, if it is the right one and works here. */
    fun install(file: Uri) {
        if (_state.value == EarState.Checking) return
        _problem.value = null
        _state.value = EarState.Checking
        scope.launch {
            _problem.value = withContext(Dispatchers.IO) { model.install(file) }
            _state.value = model.state()
            // It was chosen before it was here, for example because the settings come from another phone
            if (_state.value is EarState.Ready && DetectionSettings.load(prefs).listener.usesNetwork) listenToOldNights()
        }
    }

    fun forgetProblem() {
        _problem.value = null
    }

    fun remove() {
        stopListening()
        model.remove()
        _state.value = model.state()
    }

    fun lookForOldNights() {
        scope.launch { survey() }
    }

    /** Finds out how well the AI knows the nights so far. */
    suspend fun survey(): OldNightsPlan {
        val nights = withContext(Dispatchers.IO) { OldNights(context).survey() }
        return OldNightsPlan(nights, OldNightsJob.isPlanned(context)).also { _oldNights.value = it }
    }

    /** The AI listens to all older nights that it can still hear, while the phone is charging. */
    fun listenToOldNights() {
        // Another start would interrupt it
        if (!OldNightsJob.isPlanned(context)) OldNightsJob.start(context)
        _oldNights.value = _oldNights.value?.copy(isPlanned = true)
    }

    fun stopListening() {
        OldNightsJob.stop(context)
        _oldNights.value = _oldNights.value?.copy(isPlanned = false)
    }
}
