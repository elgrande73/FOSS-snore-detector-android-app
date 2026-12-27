package com.aistudio.snoredetector.afkwd.viewmodel

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aistudio.snoredetector.afkwd.audio.AudioInputDevice
import com.aistudio.snoredetector.afkwd.audio.AudioInputManager
import com.aistudio.snoredetector.afkwd.audio.AudioRecordSetupCheckSource
import com.aistudio.snoredetector.afkwd.audio.SetupCheckController
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.BackupResult
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.ErrorLogger
import com.aistudio.snoredetector.afkwd.data.ExportSummary
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.audio.ClipPlayer
import com.aistudio.snoredetector.afkwd.keyboard.KeyChord
import com.aistudio.snoredetector.afkwd.schedule.WeeklyBackup
import com.aistudio.snoredetector.afkwd.dsp.TuningSuggestion
import com.aistudio.snoredetector.afkwd.data.PlaybackOrder
import com.aistudio.snoredetector.afkwd.data.NearMissLabel
import com.aistudio.snoredetector.afkwd.data.NearMiss
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.SessionRecording
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreRepository
import com.aistudio.snoredetector.afkwd.dsp.AmplitudePoint
import com.aistudio.snoredetector.afkwd.service.MonitoringInterruptions
import com.aistudio.snoredetector.afkwd.schedule.ScheduleAlarms
import com.aistudio.snoredetector.afkwd.schedule.ScheduleSettings
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.service.DetectionProfile
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Android Architecture ViewModel managing user interactions, configurations, data exports, and audio playbacks.
 */
class SnoreViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    // A new setting must also be added to the lists in BackupManager to survive a backup.
    private val prefs = context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val repository: SnoreRepository
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    // Central state synchronization of DB SnoreEvents & ErrorLogs
    val hLogs: StateFlow<List<SnoreEvent>>
    val errorLogs: StateFlow<List<ErrorLog>>
    val recordedSessions: StateFlow<List<MonitoringSession>>
    val nearMisses: StateFlow<List<NearMiss>>
    val nights: StateFlow<List<NightSummary>>

    // Media Player state
    private val clipPlayer = ClipPlayer(context) { stopAudio() }
    private var lastPlayedEventId: Int? = null

    /** Whether the playback keys have a list to work on. Set by the History screen. */
    var isEpisodeListOpen = false
    private val _playingEventId = MutableStateFlow<Int?>(null)
    val playingEventId = _playingEventId.asStateFlow()

    private val _playingNearMissId = MutableStateFlow<Long?>(null)
    val playingNearMissId = _playingNearMissId.asStateFlow()

    private val _isAutoplaying = MutableStateFlow(false)
    val isAutoplaying = _isAutoplaying.asStateFlow()

    // Multi-Selection state for selective export
    private val _isMultiSelectMode = MutableStateFlow(false)
    val isMultiSelectMode = _isMultiSelectMode.asStateFlow()

    // Audio Input Device selection state
    private val _availableInputDevices = MutableStateFlow<List<AudioInputDevice>>(listOf(AudioInputDevice.PHONE_MIC))
    val availableInputDevices = _availableInputDevices.asStateFlow()

    private val _selectedAudioInputId = MutableStateFlow(prefs.getInt("selectedAudioInputId", -1))
    val selectedAudioInputId = _selectedAudioInputId.asStateFlow()

    private val _selectedAudioInputName = MutableStateFlow(
        prefs.getString("selectedAudioInputName", AudioInputDevice.PHONE_MIC.name) ?: AudioInputDevice.PHONE_MIC.name
    )
    val selectedAudioInputName = _selectedAudioInputName.asStateFlow()

    private val audioDeviceCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                refreshAvailableInputDevices()
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                refreshAvailableInputDevices()
            }
        }
    } else null

    private val _selectedEventIds = MutableStateFlow<Set<Int>>(emptySet())
    val selectedEventIds = _selectedEventIds.asStateFlow()

    // Export progress & status state
    private val _exportInProgress = MutableStateFlow(false)
    val exportInProgress = _exportInProgress.asStateFlow()

    private val _exportProgressText = MutableStateFlow<String?>(null)
    val exportProgressText = _exportProgressText.asStateFlow()

    private val _exportSummary = MutableStateFlow<ExportSummary?>(null)
    val exportSummary = _exportSummary.asStateFlow()

    // Full backup & restore progress; the Settings tab blocks input while this is non-null
    private val _backupProgressText = MutableStateFlow<String?>(null)
    val backupProgressText = _backupProgressText.asStateFlow()

    /** Which set of detection settings the flows below show: the one for the microphone in use. */
    private val _detectionProfile = MutableStateFlow(DetectionProfile.STANDARD)
    val detectionProfile = _detectionProfile.asStateFlow()

    /** The set the last setup check ran with, so that its suggestion isn't applied to the other one. */
    private val _setupCheckProfile = MutableStateFlow(DetectionProfile.STANDARD)
    val setupCheckProfile = _setupCheckProfile.asStateFlow()

    // Threshold Config State flows
    // Amplitude dB criterion is mandatory and always active (cannot be disabled)
    private val _useRms = MutableStateFlow(true)
    val useRms = _useRms.asStateFlow()

    private val _rmsDbThreshold = MutableStateFlow(prefs.getFloat("rmsDbThreshold", 55.0f))
    val rmsDbThreshold = _rmsDbThreshold.asStateFlow()

    private val _useZcr = MutableStateFlow(prefs.getBoolean("useZcr", true))
    val useZcr = _useZcr.asStateFlow()

    private val _zcrThreshold = MutableStateFlow(prefs.getFloat("zcrThreshold", 0.15f))
    val zcrThreshold = _zcrThreshold.asStateFlow()

    private val _useBandEnergy = MutableStateFlow(prefs.getBoolean("useBandEnergy", true))
    val useBandEnergy = _useBandEnergy.asStateFlow()

    private val _bandEnergyThreshold = MutableStateFlow(prefs.getFloat("bandEnergyThreshold", 0.015f))
    val bandEnergyThreshold = _bandEnergyThreshold.asStateFlow()

    private val _useLowFreqRatio = MutableStateFlow(prefs.getBoolean("useLowFreqRatio", true))
    val useLowFreqRatio = _useLowFreqRatio.asStateFlow()

    private val _lowFreqRatioThreshold = MutableStateFlow(prefs.getFloat("lowFreqRatioThreshold", 0.65f))
    val lowFreqRatioThreshold = _lowFreqRatioThreshold.asStateFlow()

    private val _minDurationSeconds = MutableStateFlow(prefs.getFloat("minDurationSeconds", 1.0f))
    val minDurationSeconds = _minDurationSeconds.asStateFlow()

    private val _saveAudioClips = MutableStateFlow(prefs.getBoolean("saveAudioClips", true))
    val saveAudioClips = _saveAudioClips.asStateFlow()

    private val _notifyOnSnore = MutableStateFlow(prefs.getBoolean("notifyOnSnore", false))
    val notifyOnSnore = _notifyOnSnore.asStateFlow()

    private val _recordFullSession = MutableStateFlow(prefs.getBoolean("recordFullSession", false))
    val recordFullSession = _recordFullSession.asStateFlow()

    private val _sessionRecordings = MutableStateFlow<List<SessionRecording>>(emptyList())
    val sessionRecordings = _sessionRecordings.asStateFlow()

    private val _sessionStorageFreeBytes = MutableStateFlow(0L)
    val sessionStorageFreeBytes = _sessionStorageFreeBytes.asStateFlow()

    private val _saveNearMisses = MutableStateFlow(prefs.getBoolean(SnoreDetectionService.PREF_SAVE_NEAR_MISSES, false))
    val saveNearMisses = _saveNearMisses.asStateFlow()

    private val _weeklyBackup = MutableStateFlow(WeeklyBackup.state(context))
    val weeklyBackup = _weeklyBackup.asStateFlow()

    private val _monitoringShortcut = MutableStateFlow(loadMonitoringShortcut())
    val monitoringShortcut = _monitoringShortcut.asStateFlow()

    private val _ignoreDuringMediaPlayback = MutableStateFlow(prefs.getBoolean("ignoreDuringMediaPlayback", true))
    val ignoreDuringMediaPlayback = _ignoreDuringMediaPlayback.asStateFlow()

    private val _scheduleSettings = MutableStateFlow(ScheduleSettings.load(prefs))
    val scheduleSettings = _scheduleSettings.asStateFlow()
    private val _automationControlEnabled = MutableStateFlow(prefs.getBoolean(MonitorControl.PREF_AUTOMATION_ENABLED, false))
    val automationControlEnabled = _automationControlEnabled.asStateFlow()

    // Material 3 / Material You Theme Preferences
    private val savedThemeModeStr = prefs.getString("themeMode", "SYSTEM") ?: "SYSTEM"
    private val _themeMode = MutableStateFlow(
        try {
            com.aistudio.snoredetector.afkwd.ui.theme.ThemeMode.valueOf(savedThemeModeStr)
        } catch (e: Exception) {
            com.aistudio.snoredetector.afkwd.ui.theme.ThemeMode.SYSTEM
        }
    )
    val themeMode = _themeMode.asStateFlow()

    private val _dynamicColor = MutableStateFlow(prefs.getBoolean("dynamicColor", true))
    val dynamicColor = _dynamicColor.asStateFlow()

    // Last measurement timeline persistent cache
    private val _lastSavedTimeline = MutableStateFlow<List<AmplitudePoint>>(emptyList())
    val lastSavedTimeline = _lastSavedTimeline.asStateFlow()

    // Combined Live timeline state
    val timelineDisplayState: StateFlow<List<AmplitudePoint>>

    init {
        val database = AppDatabase.getDatabase(context)
        repository = SnoreRepository(database.snoreDao(), database.errorLogDao(), database.sessionDao(), database.nearMissDao())
        
        // Expose db stream directly to view
        hLogs = repository.allEvents.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        // Expose error log stream to view (empty during normal, error-free operation)
        errorLogs = repository.allErrorLogs.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        nearMisses = repository.allNearMisses
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        recordedSessions = repository.allSessions
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        // Nights for the Statistics tab; a session still recording has no final numbers yet
        nights = combine(repository.allSessions, SnoreDetectionService.activeSessionId) { sessions, activeId ->
            NightStats.summarize(sessions.filter { it.id != activeId })
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        // Enumerate currently available audio input sources
        refreshAvailableInputDevices()

        // Register dynamic hardware audio device callback for connect / disconnect events
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && audioDeviceCallback != null) {
            try {
                audioManager?.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))
            } catch (e: Exception) {
                Log.w("SnoreVM", "Failed to register audio device callback: ${e.message}")
            }
        }

        // Load cached last-measurement points from disk if any
        loadLastSavedTimelineOffline()

        // Alarms don't survive a force-stop, and no broadcast announces the return from one
        ScheduleAlarms.reschedule(context)

        // Safely handle/migrate legacy useRms setting: amplitude dB criterion is always enabled
        if (prefs.contains("useRms")) {
            prefs.edit().putBoolean("useRms", true).apply()
        }

        MonitoringInterruptions.reportAbandonedSession(context)

        // Bind timeline state combining either background service data (in-progress) or our saved historical timeline
        timelineDisplayState = combine(
            SnoreDetectionService.isServiceRunning,
            SnoreDetectionService.currentSessionData,
            _lastSavedTimeline
        ) { isRunning, liveSession, lastSaved ->
            if (isRunning) liveSession else lastSaved
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        // Monitor background service state transitions to cache completed sessions
        viewModelScope.launch {
            SnoreDetectionService.isServiceRunning.collect { isRunning ->
                if (!isRunning) {
                    val completedSession = SnoreDetectionService.currentSessionData.value
                    if (completedSession.isNotEmpty()) {
                        saveTimelineLocally(completedSession)
                    }
                }
            }
        }
    }

    // --- SERVICE CONTROLS ---

    // The setup check holds the microphone, so monitoring only starts once it has let go.
    fun startServiceDetection() = setupCheck.stopThen { MonitorControl.startMonitoring(context) }

    fun stopServiceDetection() {
        MonitorControl.stopMonitoring(context)
    }

    // --- SETUP CHECK ---

    val setupCheck = SetupCheckController(
        scope = viewModelScope,
        isMonitoring = SnoreDetectionService.isServiceRunning,
        hasMicPermission = {
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        },
        openSource = {
            AudioRecordSetupCheckSource.open(context, _selectedAudioInputId.value, _selectedAudioInputName.value)
        }
    )

    fun startSetupCheck() {
        refreshDetectionProfile()
        _setupCheckProfile.value = _detectionProfile.value
        setupCheck.start(
            DetectionConfig(
                useRms = true,
                useZcr = _useZcr.value,
                useBandEnergy = _useBandEnergy.value,
                useLowFreqRatio = _useLowFreqRatio.value,
                rmsDbThreshold = _rmsDbThreshold.value,
                zcrThreshold = _zcrThreshold.value,
                bandEnergyThreshold = _bandEnergyThreshold.value,
                lowFreqRatioThreshold = _lowFreqRatioThreshold.value,
                minDurationSeconds = _minDurationSeconds.value,
                ignoreDuringMediaPlayback = _ignoreDuringMediaPlayback.value
            )
        )
    }

    // --- AUDIO INPUT DEVICE METHODS ---

    fun refreshAvailableInputDevices() {
        val devices = AudioInputManager.getAvailableInputDevices(context)
        _availableInputDevices.value = devices
        followReconnectedInput(devices)
        refreshDetectionProfile()
    }

    /** A headset gets a new ID each time it connects. Its name still tells that it is the chosen one. */
    private fun followReconnectedInput(devices: List<AudioInputDevice>) {
        val id = _selectedAudioInputId.value
        if (id == AudioInputDevice.PHONE_MIC.id || devices.any { it.id == id }) return
        val match = AudioInputManager.findMatchingDeviceInfo(context, id, _selectedAudioInputName.value) ?: return
        val device = devices.firstOrNull { it.id == match.id } ?: return
        _selectedAudioInputId.value = device.id
        _selectedAudioInputName.value = device.name
        prefs.edit().putInt("selectedAudioInputId", device.id).putString("selectedAudioInputName", device.name).apply()
    }

    fun updateSelectedAudioInput(device: AudioInputDevice) {
        _selectedAudioInputId.value = device.id
        _selectedAudioInputName.value = device.name
        prefs.edit()
            .putInt("selectedAudioInputId", device.id)
            .putString("selectedAudioInputName", device.name)
            .apply()
        refreshDetectionProfile()

        // If background service is currently active, send updated intent to switch preferred device live
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    // --- CONFIG UPDATE METHODS ---

    fun updateNotifyOnSnore(value: Boolean) {
        _notifyOnSnore.value = value
        prefs.edit().putBoolean("notifyOnSnore", value).apply()
        // If the service is currently running, pass updated configuration intent
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateUseRms(value: Boolean) {
        // Amplitude dB criterion is always active
        _useRms.value = true
        prefs.edit().putBoolean("useRms", true).apply()
    }

    fun updateRmsDbThreshold(value: Float) {
        _rmsDbThreshold.value = value
        prefs.edit().putFloat(_detectionProfile.value.key("rmsDbThreshold"), value).apply()
        // If the service is currently running, pass updated configuration intent immediately
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateUseZcr(value: Boolean) {
        _useZcr.value = value
        prefs.edit().putBoolean(_detectionProfile.value.key("useZcr"), value).apply()
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateZcrThreshold(value: Float) {
        _zcrThreshold.value = value
        prefs.edit().putFloat(_detectionProfile.value.key("zcrThreshold"), value).apply()
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateUseBandEnergy(value: Boolean) {
        _useBandEnergy.value = value
        prefs.edit().putBoolean(_detectionProfile.value.key("useBandEnergy"), value).apply()
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateBandEnergyThreshold(value: Float) {
        _bandEnergyThreshold.value = value
        prefs.edit().putFloat(_detectionProfile.value.key("bandEnergyThreshold"), value).apply()
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateUseLowFreqRatio(value: Boolean) {
        _useLowFreqRatio.value = value
        prefs.edit().putBoolean(_detectionProfile.value.key("useLowFreqRatio"), value).apply()
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateLowFreqRatioThreshold(value: Float) {
        _lowFreqRatioThreshold.value = value
        prefs.edit().putFloat(_detectionProfile.value.key("lowFreqRatioThreshold"), value).apply()
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateMinDurationSeconds(value: Float) {
        _minDurationSeconds.value = value
        prefs.edit().putFloat(_detectionProfile.value.key("minDurationSeconds"), value).apply()
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateSaveAudioClips(value: Boolean) {
        _saveAudioClips.value = value
        prefs.edit().putBoolean("saveAudioClips", value).apply()
    }

    /** Takes effect from the next session; the card blocks changes while monitoring. */
    fun updateRecordFullSession(value: Boolean) {
        _recordFullSession.value = value
        prefs.edit().putBoolean("recordFullSession", value).apply()
    }

    fun updateIgnoreDuringMediaPlayback(value: Boolean) {
        _ignoreDuringMediaPlayback.value = value
        prefs.edit().putBoolean("ignoreDuringMediaPlayback", value).apply()
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateScheduleSettings(value: ScheduleSettings) {
        _scheduleSettings.value = value
        value.saveTo(prefs)
        ScheduleAlarms.reschedule(context)
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateAutomationControlEnabled(value: Boolean) {
        _automationControlEnabled.value = value
        prefs.edit().putBoolean(MonitorControl.PREF_AUTOMATION_ENABLED, value).apply()
    }

    fun updateThemeMode(mode: com.aistudio.snoredetector.afkwd.ui.theme.ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString("themeMode", mode.name).apply()
    }

    fun updateDynamicColor(enabled: Boolean) {
        _dynamicColor.value = enabled
        prefs.edit().putBoolean("dynamicColor", enabled).apply()
    }

    /**
     * Restore all DSP detection parameters and app preferences to their source-of-truth default values.
     */
    fun resetAllSettingsToDefaults() {
        // First, so that the values below go to the set of the phone's own microphone
        updateSelectedAudioInput(AudioInputDevice.DEFAULT_DEVICE)
        prefs.edit().apply {
            (DetectionProfile.BOOLEAN_SETTINGS + DetectionProfile.FLOAT_SETTINGS)
                .forEach { remove(DetectionProfile.BLUETOOTH.key(it)) }
        }.apply()
        val defaultConfig = com.aistudio.snoredetector.afkwd.dsp.DetectionConfig()
        updateUseRms(defaultConfig.useRms)
        updateRmsDbThreshold(defaultConfig.rmsDbThreshold)
        updateUseZcr(defaultConfig.useZcr)
        updateZcrThreshold(defaultConfig.zcrThreshold)
        updateUseBandEnergy(defaultConfig.useBandEnergy)
        updateBandEnergyThreshold(defaultConfig.bandEnergyThreshold)
        updateUseLowFreqRatio(defaultConfig.useLowFreqRatio)
        updateLowFreqRatioThreshold(defaultConfig.lowFreqRatioThreshold)
        updateMinDurationSeconds(defaultConfig.minDurationSeconds)
        updateIgnoreDuringMediaPlayback(defaultConfig.ignoreDuringMediaPlayback)
        updateSaveAudioClips(true)
        updateNotifyOnSnore(false)
        updateRecordFullSession(false)
        updateSaveNearMisses(false)
        updateMonitoringShortcut(KeyChord.DEFAULT_MONITORING)
        updateAutomationControlEnabled(false)
        updateThemeMode(com.aistudio.snoredetector.afkwd.ui.theme.ThemeMode.SYSTEM)
        updateDynamicColor(true)
        updateScheduleSettings(ScheduleSettings())
    }

    // --- PLAYBACK CONTROLS ---

    /** Plays or stops [event]. During autoplay, choosing another recording continues from there. */
    fun togglePlayback(event: SnoreEvent) {
        if (_playingEventId.value == event.id) stopAudio() else playEvent(event)
    }

    /** Space key: stops what is playing, or plays the last chosen recording again. */
    fun playOrStop() {
        val events = hLogs.value
        when {
            _playingEventId.value != null -> stopAudio()
            else -> (events.firstOrNull { it.id == lastPlayedEventId && PlaybackOrder.hasAudio(it) }
                ?: PlaybackOrder.neighbour(events, null))?.let(::playEvent)
        }
    }

    /** Plays the recording [step] places further down the History list. */
    fun playNeighbour(step: Int) {
        PlaybackOrder.neighbour(hLogs.value, lastPlayedEventId, step)?.let(::playEvent)
    }

    /**
     * Turns autoplay on or off. It goes on from the recording that is playing, else it starts with
     * the first one that has audio at or below [startAt], or below the last played one.
     */
    fun toggleAutoplay(startAt: SnoreEvent? = null) {
        if (_isAutoplaying.value) {
            stopAudio()
            return
        }
        if (_playingEventId.value != null) {
            _isAutoplaying.value = true
            return
        }
        val events = hLogs.value
        val start = startAt ?: events.firstOrNull { it.id == lastPlayedEventId }
        val first = start?.takeIf(PlaybackOrder::hasAudio) ?: PlaybackOrder.neighbour(events, start?.id) ?: return
        _isAutoplaying.value = true
        playEvent(first)
    }

    private fun playEvent(event: SnoreEvent) {
        val path = event.audioFilePath
        if (path.isNullOrEmpty()) return
        _playingNearMissId.value = null
        lastPlayedEventId = event.id
        if (playClip(path, "event #${event.id}") { onEventFinished(event.id) }) {
            _playingEventId.value = event.id
        }
    }

    private fun onEventFinished(id: Int) {
        val next = if (_isAutoplaying.value) PlaybackOrder.neighbour(hLogs.value, id) else null
        // A recording that was deleted meanwhile has no place in the list to go on from
        if (next == null || hLogs.value.none { it.id == id }) stopAudio() else playEvent(next)
    }

    fun toggleNearMissPlayback(nearMiss: NearMiss) {
        val path = nearMiss.audioFilePath
        val wasPlaying = _playingNearMissId.value == nearMiss.id
        stopAudio()
        if (wasPlaying || path.isNullOrEmpty()) return
        if (playClip(path, "near miss #${nearMiss.id}") { stopAudio() }) _playingNearMissId.value = nearMiss.id
    }

    private fun playClip(path: String, description: String, onFinished: () -> Unit): Boolean {
        try {
            if (clipPlayer.play(path, onFinished)) return true
        } catch (e: Exception) {
            Log.e("SnoreVM", "Playback failed", e)
            ErrorLogger.log(
                context = context,
                errorType = "PLAYBACK_ERROR",
                message = "Audio playback failed for $description: ${e.message}",
                throwable = e,
                component = "MediaPlayer",
                additionalDiagnostics = mapOf("FilePath" to path)
            )
        }
        stopAudio()
        return false
    }

    private fun stopAudio() {
        clipPlayer.stop()
        _playingEventId.value = null
        _playingNearMissId.value = null
        _isAutoplaying.value = false
    }

    // --- NEAR MISSES ---

    fun updateSaveNearMisses(value: Boolean) {
        _saveNearMisses.value = value
        prefs.edit().putBoolean(SnoreDetectionService.PREF_SAVE_NEAR_MISSES, value).apply()
    }

    fun labelNearMiss(nearMiss: NearMiss, label: NearMissLabel?) {
        viewModelScope.launch { repository.labelNearMiss(nearMiss.id, label) }
    }

    fun deleteNearMiss(nearMiss: NearMiss) {
        if (_playingNearMissId.value == nearMiss.id) stopAudio()
        viewModelScope.launch(Dispatchers.IO) { repository.deleteNearMiss(nearMiss) }
    }

    fun applyTuning(suggestion: TuningSuggestion) {
        updateZcrThreshold(suggestion.config.zcrThreshold)
        updateBandEnergyThreshold(suggestion.config.bandEnergyThreshold)
        updateLowFreqRatioThreshold(suggestion.config.lowFreqRatioThreshold)
    }

    // --- NIGHT TAGS ---

    fun setNightTags(night: NightSummary, tags: Set<String>) {
        viewModelScope.launch { repository.setTags(night.sessionIds, tags) }
    }

    // --- WEEKLY BACKUP ---

    fun refreshWeeklyBackup() {
        _weeklyBackup.value = WeeklyBackup.state(context)
    }

    /** Switches the weekly backup on and saves the first one straight away, so problems show up now. */
    fun enableWeeklyBackup(folder: Uri, onComplete: (error: String?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _backupProgressText.value = "Saving the first weekly backup..."
            val error = try {
                WeeklyBackup.enable(context, folder)
                WeeklyBackup.run(context)
            } catch (e: SecurityException) {
                "This folder can't be used: ${e.message}"
            }
            refreshWeeklyBackup()
            _backupProgressText.value = null
            withContext(Dispatchers.Main) { onComplete(error) }
        }
    }

    fun disableWeeklyBackup() {
        WeeklyBackup.disable(context)
        refreshWeeklyBackup()
    }

    fun updateWeeklyBackupRecordings(include: Boolean) {
        WeeklyBackup.setIncludeRecordings(context, include)
        refreshWeeklyBackup()
    }

    // --- KEYBOARD ---

    /** [chord] must be [KeyChord.isAllowedForMonitoring]. */
    fun updateMonitoringShortcut(chord: KeyChord) {
        _monitoringShortcut.value = chord
        prefs.edit().putString(BackupManager.SHORTCUT_SETTING, chord.toString()).apply()
    }

    fun toggleMonitoring() {
        if (SnoreDetectionService.isServiceRunning.value) stopServiceDetection() else startServiceDetection()
    }

    // --- DELETE LOGS ---

    fun deleteEvent(event: SnoreEvent) {
        if (_playingEventId.value == event.id) stopAudio()
        viewModelScope.launch {
            // Delete associated WAV file if exists on disk
            event.audioFilePath?.let { path ->
                try {
                    val file = File(path)
                    if (file.exists()) file.delete()
                } catch (e: Exception) {
                    Log.e("SnoreVM", "Failed to delete file $path", e)
                }
            }
            repository.deleteEventById(event.id, event.sessionId)
        }
    }

    fun clearAllHistory() {
        stopAudio()
        viewModelScope.launch {
            // Clear directory files first
            try {
                val dir = File(context.filesDir, "snore_clips")
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
            } catch (e: Exception) {
                Log.e("SnoreVM", "Failed to clear audio files", e)
            }
            repository.clearHistory(SnoreDetectionService.activeSessionId.value)
            deleteAllSessionRecordings()
        }
    }

    // --- FULL-SESSION RECORDINGS ---

    fun refreshSessionRecordings() {
        viewModelScope.launch(Dispatchers.IO) {
            _sessionRecordings.value = SessionRecordingStore.list(SessionRecordingStore.directory(context))
            _sessionStorageFreeBytes.value = context.noBackupFilesDir.usableSpace
        }
    }

    fun deleteSessionRecording(recording: SessionRecording) {
        // While monitoring, the file may be the one being written
        if (SnoreDetectionService.isServiceRunning.value) return
        viewModelScope.launch(Dispatchers.IO) {
            recording.file.delete()
            refreshSessionRecordings()
        }
    }

    private fun deleteAllSessionRecordings() {
        if (SnoreDetectionService.isServiceRunning.value) return
        viewModelScope.launch(Dispatchers.IO) {
            SessionRecordingStore.deleteAll(SessionRecordingStore.directory(context))
            refreshSessionRecordings()
        }
    }

    // --- ERROR LOG ACTIONS ---

    fun deleteErrorLog(log: ErrorLog) {
        viewModelScope.launch {
            repository.deleteErrorLogById(log.id)
        }
    }

    fun clearAllErrorLogs() {
        viewModelScope.launch {
            repository.clearErrorLogs()
        }
    }

    fun getShareErrorLogIntent(log: ErrorLog): Intent {
        val text = ErrorLogger.formatAsPlainText(log)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Snore Detector Error Log - ${log.errorType}")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        return Intent.createChooser(shareIntent, "Share Error Log")
    }

    fun exportErrorLogToUri(log: ErrorLog, targetUri: Uri, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            val success = ErrorLogger.exportErrorLogToUri(context, log, targetUri)
            withContext(Dispatchers.Main) {
                onComplete(success)
            }
        }
    }

    // --- MULTI-SELECTION FOR EXPORT ---

    fun toggleMultiSelectMode(enable: Boolean? = null) {
        val newMode = enable ?: !_isMultiSelectMode.value
        _isMultiSelectMode.value = newMode
        if (!newMode) {
            _selectedEventIds.value = emptySet()
        }
    }

    fun toggleEventSelection(eventId: Int) {
        val current = _selectedEventIds.value
        _selectedEventIds.value = if (current.contains(eventId)) {
            current - eventId
        } else {
            current + eventId
        }
        if (_selectedEventIds.value.isNotEmpty() && !_isMultiSelectMode.value) {
            _isMultiSelectMode.value = true
        }
    }

    fun selectAllEvents(events: List<SnoreEvent>) {
        _selectedEventIds.value = events.map { it.id }.toSet()
        _isMultiSelectMode.value = true
    }

    fun clearSelection() {
        _selectedEventIds.value = emptySet()
        _isMultiSelectMode.value = false
    }

    fun dismissExportSummary() {
        _exportSummary.value = null
    }

    // --- AUDIO & CSV EXPORT ENGINE ---

    /**
     * Share a single snore event audio file via standard Android ACTION_SEND.
     */
    fun getShareSingleAudioIntent(event: SnoreEvent): Intent? {
        return AudioExportManager.createShareAudioIntent(context, event)
    }

    /**
     * Export a single audio recording directly to a user-chosen Document Uri.
     */
    fun exportSingleAudio(sourcePath: String, targetUri: Uri, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _exportInProgress.value = true
            _exportProgressText.value = "Exporting audio recording..."
            val result = try {
                AudioExportManager.exportSingleAudioToUri(context, sourcePath, targetUri)
            } catch (e: Exception) {
                Log.e("SnoreVM", "Single audio export failed", e)
                ErrorLogger.log(
                    context = context,
                    errorType = "EXPORT_AUDIO_ERROR",
                    message = "Failed to export audio to selected URI: ${e.message}",
                    throwable = e,
                    component = "AudioExportManager",
                    additionalDiagnostics = mapOf("SourcePath" to sourcePath)
                )
                false
            }
            if (!result) {
                ErrorLogger.log(
                    context = context,
                    errorType = "EXPORT_AUDIO_IO_FAILURE",
                    message = "Output stream could not be written for $sourcePath",
                    component = "AudioExportManager"
                )
            }
            withContext(Dispatchers.Main) {
                _exportInProgress.value = false
                _exportProgressText.value = null
                onComplete(result)
            }
        }
    }

    /**
     * Export CSV file directly to a user-chosen Document Uri.
     */
    fun exportCsv(events: List<SnoreEvent>, targetUri: Uri, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _exportInProgress.value = true
            _exportProgressText.value = "Exporting CSV log..."
            val result = try {
                AudioExportManager.exportCsvToUri(context, events, targetUri, repository.getAllSessions())
            } catch (e: Exception) {
                Log.e("SnoreVM", "CSV export failed", e)
                ErrorLogger.log(
                    context = context,
                    errorType = "EXPORT_CSV_ERROR",
                    message = "Failed to write CSV export: ${e.message}",
                    throwable = e,
                    component = "AudioExportManager",
                    additionalDiagnostics = mapOf("EventCount" to events.size.toString())
                )
                false
            }
            withContext(Dispatchers.Main) {
                _exportInProgress.value = false
                _exportProgressText.value = null
                onComplete(result)
            }
        }
    }

    /**
     * Export the one-row-per-night summary to a user-chosen Document Uri.
     */
    fun exportNightSummaries(targetUri: Uri, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val sessions = repository.getAllSessions()
            val result = AudioExportManager.exportNightCsvToUri(context, NightStats.summarize(sessions), targetUri)
            withContext(Dispatchers.Main) { onComplete(result) }
        }
    }

    /** Nightly CSV for a ZIP export: every night, or only the selected events' nights. */
    private suspend fun nightlyCsvFor(events: List<SnoreEvent>): String {
        val isSubset = _isMultiSelectMode.value && _selectedEventIds.value.isNotEmpty()
        val sessionIds = events.mapNotNull { it.sessionId }.toSet()
        val sessions = repository.getAllSessions().filter { !isSubset || it.id in sessionIds }
        return AudioExportManager.generateNightCsv(NightStats.summarize(sessions))
    }

    /**
     * Export audio recordings or full bundle (CSV + audio) into a ZIP archive.
     */
    fun exportZipBundle(
        events: List<SnoreEvent>,
        targetUri: Uri,
        includeCsv: Boolean,
        includeAudio: Boolean,
        onComplete: (ExportSummary) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _exportInProgress.value = true
            _exportProgressText.value = "Preparing export package (0/${events.size})..."
            
            val summary = try {
                AudioExportManager.exportZipArchiveToUri(
                    context = context,
                    events = events,
                    destinationUri = targetUri,
                    includeCsv = includeCsv,
                    includeAudio = includeAudio,
                    nightlyCsv = if (includeCsv) nightlyCsvFor(events) else null,
                    sessions = repository.getAllSessions(),
                    onProgress = { current, total ->
                        _exportProgressText.value = "Exporting recording $current of $total..."
                    }
                )
            } catch (e: Exception) {
                Log.e("SnoreVM", "ZIP export failed", e)
                ErrorLogger.log(
                    context = context,
                    errorType = "EXPORT_ZIP_ERROR",
                    message = "Failed to create ZIP export archive: ${e.message}",
                    throwable = e,
                    component = "AudioExportManager",
                    additionalDiagnostics = mapOf("EventCount" to events.size.toString())
                )
                ExportSummary(
                    success = false,
                    exportedAudioCount = 0,
                    missingAudioCount = 0,
                    totalEventsCount = events.size,
                    errorMessage = e.message ?: "Failed to create ZIP package"
                )
            }

            withContext(Dispatchers.Main) {
                _exportInProgress.value = false
                _exportProgressText.value = null
                _exportSummary.value = summary
                onComplete(summary)
            }
        }
    }

    /**
     * Generate standard CSV file and retrieve share Intent.
     */
    fun getCsvShareIntent(events: List<SnoreEvent>): Intent? {
        if (events.isEmpty()) return null
        
        return try {
            val csvContent = AudioExportManager.generateCsvContent(events, recordedSessions.value)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Snore Detector Session Log")
                putExtra(Intent.EXTRA_TEXT, csvContent)
            }
            Intent.createChooser(shareIntent, "Share Snoring Log CSV")
        } catch (e: Exception) {
            Log.e("SnoreVM", "Error creating CSV share intent", e)
            ErrorLogger.log(
                context = context,
                errorType = "SHARE_CSV_ERROR",
                message = "Failed to generate CSV share payload: ${e.message}",
                throwable = e,
                component = "AudioExportManager"
            )
            null
        }
    }

    // --- FULL BACKUP & RESTORE ---

    /**
     * Save a restorable backup of history, error logs, settings and optionally recordings.
     */
    fun exportBackup(targetUri: Uri, includeRecordings: Boolean, onComplete: (BackupResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _backupProgressText.value = "Creating backup..."
            val result = BackupManager.exportBackupToUri(context, targetUri, includeRecordings) { current, total ->
                _backupProgressText.value = "Backing up entry $current of $total..."
            }
            if (!result.success) {
                ErrorLogger.log(
                    context = context,
                    errorType = "BACKUP_ERROR",
                    message = "Failed to create backup: ${result.errorMessage}",
                    component = "BackupManager"
                )
            }
            withContext(Dispatchers.Main) {
                _backupProgressText.value = null
                onComplete(result)
            }
        }
    }

    /**
     * Replace history, error logs, recordings and settings with a backup, if the file is valid.
     * Refused during detection, because the running session would lose its events and clips.
     */
    fun restoreBackup(sourceUri: Uri, onComplete: (BackupResult) -> Unit) {
        if (SnoreDetectionService.isServiceRunning.value) {
            onComplete(BackupResult(false, errorMessage = "Stop detection before restoring a backup."))
            return
        }
        stopAudio()
        viewModelScope.launch(Dispatchers.IO) {
            _backupProgressText.value = "Checking backup..."
            val result = BackupManager.restoreBackupFromUri(context, sourceUri) { recordings ->
                _backupProgressText.value = "Reading recording $recordings..."
            }
            if (!result.success) {
                ErrorLogger.log(
                    context = context,
                    errorType = "RESTORE_ERROR",
                    message = "Backup was not restored: ${result.errorMessage}",
                    component = "BackupManager"
                )
            }
            withContext(Dispatchers.Main) {
                if (result.success) {
                    reloadSettingsFromPrefs()
                }
                _backupProgressText.value = null
                onComplete(result)
            }
        }
    }

    /** Shows the settings for the microphone that is in use now. */
    private fun refreshDetectionProfile() {
        val profile = DetectionProfile.forInput(context, _selectedAudioInputId.value, _selectedAudioInputName.value)
        val config = profile.load(prefs)
        // Saving it makes the Bluetooth set independent the first time one is used
        if (profile != DetectionProfile.STANDARD) profile.save(prefs, config)
        _detectionProfile.value = profile
        _rmsDbThreshold.value = config.rmsDbThreshold
        _useZcr.value = config.useZcr
        _zcrThreshold.value = config.zcrThreshold
        _useBandEnergy.value = config.useBandEnergy
        _bandEnergyThreshold.value = config.bandEnergyThreshold
        _useLowFreqRatio.value = config.useLowFreqRatio
        _lowFreqRatioThreshold.value = config.lowFreqRatioThreshold
        _minDurationSeconds.value = config.minDurationSeconds
    }

    private fun reloadSettingsFromPrefs() {
        refreshDetectionProfile()
        _saveAudioClips.value = prefs.getBoolean("saveAudioClips", true)
        _notifyOnSnore.value = prefs.getBoolean("notifyOnSnore", false)
        _ignoreDuringMediaPlayback.value = prefs.getBoolean("ignoreDuringMediaPlayback", true)
        _themeMode.value = com.aistudio.snoredetector.afkwd.ui.theme.ThemeMode.valueOf(
            prefs.getString("themeMode", "SYSTEM") ?: "SYSTEM"
        )
        _dynamicColor.value = prefs.getBoolean("dynamicColor", true)
        _recordFullSession.value = prefs.getBoolean("recordFullSession", false)
        _saveNearMisses.value = prefs.getBoolean(SnoreDetectionService.PREF_SAVE_NEAR_MISSES, false)
        _monitoringShortcut.value = loadMonitoringShortcut()
        _scheduleSettings.value = ScheduleSettings.load(prefs)
        ScheduleAlarms.reschedule(context)
    }

    private fun loadMonitoringShortcut(): KeyChord =
        KeyChord.parse(prefs.getString(BackupManager.SHORTCUT_SETTING, null))?.takeIf { it.isAllowedForMonitoring }
            ?: KeyChord.DEFAULT_MONITORING

    // --- TIMELINE OFFLINE PERSISTENCE ---

    private fun saveTimelineLocally(points: List<AmplitudePoint>) {
        _lastSavedTimeline.value = points
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = File(context.filesDir, "last_measurement.txt")
                val serialized = points.joinToString("\n") { p ->
                    "${p.dbValue},${p.isSnore},${p.timestamp}"
                }
                file.writeText(serialized)
            } catch (e: Exception) {
                Log.e("SnoreVM", "Failed to cache timeline", e)
            }
        }
    }

    private fun loadLastSavedTimelineOffline() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = File(context.filesDir, "last_measurement.txt")
                if (file.exists()) {
                    val points = file.readLines().mapNotNull { line ->
                        val parts = line.split(",")
                        if (parts.size == 3) {
                            AmplitudePoint(
                                dbValue = parts[0].toFloatOrNull() ?: 0.0f,
                                isSnore = parts[1].toBooleanStrictOrNull() ?: false,
                                timestamp = parts[2].toLongOrNull() ?: System.currentTimeMillis()
                            )
                        } else null
                    }
                    withContext(Dispatchers.Main) {
                        _lastSavedTimeline.value = points
                    }
                }
            } catch (e: Exception) {
                Log.e("SnoreVM", "Failed to read cached timeline", e)
            }
        }
    }

    override fun onCleared() {
        stopAudio()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && audioDeviceCallback != null) {
            try {
                audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
            } catch (e: Exception) {
                Log.w("SnoreVM", "Failed to unregister audio device callback: ${e.message}")
            }
        }
        super.onCleared()
    }
}

