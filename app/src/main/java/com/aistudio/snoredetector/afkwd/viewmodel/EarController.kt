package com.aistudio.snoredetector.afkwd.viewmodel

import android.content.Context
import android.net.Uri
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.EarProblem
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.OldNights
import com.aistudio.snoredetector.afkwd.schedule.OldNightsJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Nights that the network has not heard but can still listen to.
 *
 * @property sessions their IDs
 * @property work how much there is to do, see [EarState.Ready.minutes]
 * @property isPlanned whether it does so as soon as the phone is charging
 */
data class OldNightsPlan(val nights: Int, val sessions: Set<Long>, val work: Int, val isPlanned: Boolean)

/** The AI model on this phone: how it gets here, and what else can be done with it. */
class EarController(private val context: Context, private val scope: CoroutineScope) {
    private val model = EarModel(context)

    private val _state = MutableStateFlow(model.state())
    val state = _state.asStateFlow()

    private val _problem = MutableStateFlow<EarProblem?>(null)
    /** What is wrong with the file that was chosen last. */
    val problem = _problem.asStateFlow()

    private val _oldNights = MutableStateFlow<OldNightsPlan?>(null)
    /** Null until [lookForOldNights] knows it. */
    val oldNights = _oldNights.asStateFlow()

    /** Takes the file with the network, if it is the right one and works here. */
    fun install(file: Uri) {
        if (_state.value == EarState.Checking) return
        _problem.value = null
        _state.value = EarState.Checking
        scope.launch {
            _problem.value = withContext(Dispatchers.IO) { model.install(file) }
            _state.value = model.state()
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
        scope.launch {
            _oldNights.value = withContext(Dispatchers.IO) {
                val found = OldNights(context).find()
                val nights = NightStats.groupIntoNights(found, { it.session.startTime }, { it.session.endTime }).size
                OldNightsPlan(nights, found.map { it.session.id }.toSet(), found.sumOf { it.work }, OldNightsJob.isPlanned(context))
            }
        }
    }

    fun listenToOldNights() {
        OldNightsJob.start(context)
        _oldNights.value = _oldNights.value?.copy(isPlanned = true)
    }

    fun stopListening() {
        OldNightsJob.stop(context)
        _oldNights.value = _oldNights.value?.copy(isPlanned = false)
    }
}
