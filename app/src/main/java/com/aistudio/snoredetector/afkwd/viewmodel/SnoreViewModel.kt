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
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.AudioInputDevice
import com.aistudio.snoredetector.afkwd.audio.AudioInputManager
import com.aistudio.snoredetector.afkwd.audio.AudioRecordSetupCheckSource
import com.aistudio.snoredetector.afkwd.audio.SetupCheckController
import com.aistudio.snoredetector.afkwd.audio.SoundPlayer
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.AudioExportManager
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.BackupResult
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.ErrorLogger
import com.aistudio.snoredetector.afkwd.data.ExportSummary
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.PlaybackOrder
import com.aistudio.snoredetector.afkwd.data.SessionRecording
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreRepository
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.data.Trace
import com.aistudio.snoredetector.afkwd.data.sound
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.keyboard.KeyChord
import com.aistudio.snoredetector.afkwd.schedule.ScheduleAlarms
import com.aistudio.snoredetector.afkwd.schedule.ScheduleSettings
import com.aistudio.snoredetector.afkwd.schedule.WeeklyBackup
import com.aistudio.snoredetector.afkwd.service.DetectionSettings
import com.aistudio.snoredetector.afkwd.service.MonitorControl
import com.aistudio.snoredetector.afkwd.service.MonitoringInterruptions
import com.aistudio.snoredetector.afkwd.service.QuickStart
import com.aistudio.snoredetector.afkwd.service.SnoreDetectionService
import com.aistudio.snoredetector.afkwd.ui.theme.ThemeMode
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    /** Null while it is being worked out, which takes a moment after a year of nights. */
    val history: StateFlow<History?>
    val nights: StateFlow<List<NightSummary>>

    // Media Player state
    private val player = SoundPlayer(context) { stopAudio() }
    private var positionJob: Job? = null
    private var lastPlayedEventId: Int? = null

    /** What the playback keys work on: the list in History, or the night whose chart is on the screen. */
    var isEpisodeListOpen = false
    var shownNight: NightSound? = null
    val hasPlaybackKeys get() = isEpisodeListOpen || shownNight != null
    private val _playingEventId = MutableStateFlow<Int?>(null)
    val playingEventId = _playingEventId.asStateFlow()

    private val _playPosition = MutableStateFlow<Long?>(null)
    /** The moment of the night at which the play line stands. It stays there when playback stops. */
    val playPosition = _playPosition.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying = _isPlaying.asStateFlow()

    /** What is being played at the moment, so that it can go on from somewhere else. */
    private var playedParts: List<SoundPart> = emptyList()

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

    private val _detection = MutableStateFlow(DetectionSettings.load(prefs))
    /** The detection criteria. */
    val detection = _detection.asStateFlow()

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

    private val _weeklyBackup = MutableStateFlow(WeeklyBackup.state(context))
    val weeklyBackup = _weeklyBackup.asStateFlow()

    private val _monitoringShortcut = MutableStateFlow(loadMonitoringShortcut())
    val monitoringShortcut = _monitoringShortcut.asStateFlow()

    private val _scheduleSettings = MutableStateFlow(ScheduleSettings.load(prefs))
    val scheduleSettings = _scheduleSettings.asStateFlow()
    private val _automationControlEnabled = MutableStateFlow(prefs.getBoolean(MonitorControl.PREF_AUTOMATION_ENABLED, false))
    val automationControlEnabled = _automationControlEnabled.asStateFlow()

    // Material 3 / Material You Theme Preferences
    private val savedThemeModeStr = prefs.getString("themeMode", "SYSTEM") ?: "SYSTEM"
    private val _themeMode = MutableStateFlow(
        try {
            ThemeMode.valueOf(savedThemeModeStr)
        } catch (e: Exception) {
            ThemeMode.SYSTEM
        }
    )
    val themeMode = _themeMode.asStateFlow()

    private val _dynamicColor = MutableStateFlow(prefs.getBoolean("dynamicColor", true))
    val dynamicColor = _dynamicColor.asStateFlow()

    private val clipStorage: ClipStorage
    private val _keepRecordings = MutableStateFlow(KeepRecordings.MONTH)
    val keepRecordings = _keepRecordings.asStateFlow()
    private val _recordingBytes = MutableStateFlow(0L)
    /** Space taken by the recordings of episodes. */
    val recordingBytes = _recordingBytes.asStateFlow()

    private val _openedSessionId = MutableStateFlow<Long?>(null)
    /** The session whose timeline History shows instead of the list. */
    val openedSessionId = _openedSessionId.asStateFlow()

    init {
        val database = AppDatabase.getDatabase(context)
        repository = SnoreRepository(
            database.snoreDao(), database.errorLogDao(), database.sessionDao(), database.traceDao()
        )
        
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

        recordedSessions = repository.allSessions
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        history = combine(repository.allEvents, repository.allSessions) { events, sessions -> History.of(events, sessions) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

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

        // The curve of the last session up to 1.1.1. Sessions keep their values in the database now.
        viewModelScope.launch(Dispatchers.IO) { File(context.filesDir, "last_measurement.txt").delete() }

        viewModelScope.launch(Dispatchers.IO) { QuickStart.publishShortcut(context) }

        clipStorage = ClipStorage(context, database.snoreDao())
        viewModelScope.launch {
            clipStorage.cleanUp()
            refreshClipStorage()
        }

        // Alarms don't survive a force-stop, and no broadcast announces the return from one
        ScheduleAlarms.reschedule(context)

        DetectionSettings.removeOutdated(prefs)

        MonitoringInterruptions.reportAbandonedSession(context)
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
        setupCheck.start(_detection.value)
    }

    // --- AUDIO INPUT DEVICE METHODS ---

    fun refreshAvailableInputDevices() {
        val devices = AudioInputManager.getAvailableInputDevices(context)
        _availableInputDevices.value = devices
        followReconnectedInput(devices)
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

    /** Takes effect immediately, also while monitoring. */
    fun updateDetection(config: DetectionConfig) {
        _detection.value = config
        DetectionSettings.save(prefs, config)
        if (SnoreDetectionService.isServiceRunning.value) {
            startServiceDetection()
        }
    }

    fun updateSaveAudioClips(value: Boolean) {
        _saveAudioClips.value = value
        prefs.edit().putBoolean("saveAudioClips", value).apply()
        if (SnoreDetectionService.isServiceRunning.value) startServiceDetection()
    }

    fun updateRecordFullSession(value: Boolean) {
        _recordFullSession.value = value
        prefs.edit().putBoolean("recordFullSession", value).apply()
        if (SnoreDetectionService.isServiceRunning.value) startServiceDetection()
    }

    fun updateIgnoreDuringMediaPlayback(value: Boolean) = updateDetection(_detection.value.copy(ignoreDuringMediaPlayback = value))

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

    fun updateThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString("themeMode", mode.name).apply()
    }

    fun updateDynamicColor(enabled: Boolean) {
        _dynamicColor.value = enabled
        prefs.edit().putBoolean("dynamicColor", enabled).apply()
    }

    /** Puts every setting back to its default. */
    fun resetAllSettingsToDefaults() {
        updateSelectedAudioInput(AudioInputDevice.DEFAULT_DEVICE)
        updateDetection(DetectionSettings.DEFAULTS)
        updateSaveAudioClips(true)
        updateNotifyOnSnore(false)
        updateRecordFullSession(false)
        updateMonitoringShortcut(KeyChord.DEFAULT_MONITORING)
        updateAutomationControlEnabled(false)
        updateThemeMode(ThemeMode.SYSTEM)
        updateDynamicColor(true)
        updateScheduleSettings(ScheduleSettings())
    }

    // --- PLAYBACK CONTROLS ---

    /** Plays or pauses [event]. During autoplay, choosing another recording continues from there. */
    fun togglePlayback(event: SnoreEvent) {
        if (_playingEventId.value == event.id) stopAudio() else playEvent(event, resumes = true)
    }

    /** Space key: pauses what is playing, or goes on with the night on the screen or the last chosen recording. */
    fun playOrPause() {
        val events = hLogs.value
        val night = shownNight
        when {
            _isPlaying.value -> stopAudio()
            night != null -> playNight(night, night.line(_playPosition.value))
            else -> (events.firstOrNull { it.id == lastPlayedEventId && PlaybackOrder.hasAudio(it) }
                ?: PlaybackOrder.neighbour(events, null))?.let { playEvent(it, resumes = true) }
        }
    }

    /** Plays the recording [step] places further down the History list, or the next or previous episode of the night on the screen. */
    fun playNeighbour(step: Int) {
        shownNight?.let { playNeighbour(it, step) } ?: PlaybackOrder.neighbour(hLogs.value, lastPlayedEventId, step)?.let(::playEvent)
    }

    fun playNeighbour(night: NightSound, step: Int) {
        night.neighbour(night.line(_playPosition.value), step)?.let { playNight(night, it) }
    }

    /**
     * Turns autoplay of the list on or off. It goes on from the recording that is playing, else it starts with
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

    /** @param resumes whether to go on where the play line stands, if that is somewhere in [event]. */
    private fun playEvent(event: SnoreEvent, resumes: Boolean = false) {
        val sound = event.sound() ?: return
        lastPlayedEventId = event.id
        val from = _playPosition.value?.takeIf { resumes && it >= sound.startMillis && it < sound.endMillis - ALMOST_OVER_MILLIS }
        play(listOf(sound), from ?: sound.startMillis) { onEventFinished(event.id) }
    }

    private fun onEventFinished(id: Int) {
        val next = if (_isAutoplaying.value) PlaybackOrder.neighbour(hLogs.value, id) else null
        // A recording that was deleted meanwhile has no place in the list to go on from
        if (next == null || hLogs.value.none { it.id == id }) stopAudio() else playEvent(next)
    }

    /** Everything that can be heard of a session, or null if nothing was recorded. */
    suspend fun loadSound(session: SnoreSession): NightSound? = withContext(Dispatchers.IO) {
        val nights = session.recorded?.let { SessionRecordingStore.of(SessionRecordingStore.directory(context), it) }.orEmpty()
        NightSound.of(nights.flatMap { it.parts }, session.events)
    }

    /** Plays a night from [line] on. What was not recorded is skipped. */
    fun playNight(night: NightSound, line: Long) {
        _isAutoplaying.value = false
        play(night.parts, night.playFrom(line)) { stopAudio() }
    }

    /** While a finger holds the play line. [movePlayLine] follows when it lets go. */
    fun dragPlayLine(to: Long) {
        positionJob?.cancel()
        _playPosition.value = to
    }

    /** Moves the play line, in [night] or in what is being played. Playback goes on from there if there is something to hear. */
    fun movePlayLine(to: Long, night: NightSound? = null) {
        when {
            !_isPlaying.value -> _playPosition.value = to
            night == null -> play(playedParts, minOf(to, playedParts.last().endMillis - 1), onPlayedToTheEnd)
            night.covers(to) -> playNight(night, to)
            else -> {
                stopAudio()
                _playPosition.value = to
            }
        }
    }

    private var onPlayedToTheEnd: () -> Unit = {}

    private fun play(parts: List<SoundPart>, fromMillis: Long, onFinished: () -> Unit) {
        playedParts = parts
        onPlayedToTheEnd = onFinished
        try {
            val isStarted = player.play(parts, fromMillis, onPart = { _playingEventId.value = it.eventId }) {
                // What the player says last can be a little earlier, and ▶ would only play that rest
                _playPosition.value = parts.last().endMillis
                onFinished()
            }
            if (isStarted) {
                _isPlaying.value = true
                followPosition()
                return
            }
        } catch (e: Exception) {
            Log.e("SnoreVM", "Playback failed", e)
            ErrorLogger.log(
                context = context,
                errorType = "PLAYBACK_ERROR",
                message = context.getString(R.string.playback_failed),
                throwable = e,
                component = "MediaPlayer",
                additionalDiagnostics = mapOf("Files" to parts.joinToString { it.file.name }.take(500))
            )
        }
        stopAudio()
    }

    private fun followPosition() {
        positionJob?.cancel()
        positionJob = viewModelScope.launch {
            while (true) {
                player.positionMillis?.let { _playPosition.value = it }
                delay(POSITION_STEP_MILLIS)
            }
        }
    }

    fun stopAudio() {
        positionJob?.cancel()
        player.stop()
        _isPlaying.value = false
        _playingEventId.value = null
        _isAutoplaying.value = false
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
            _backupProgressText.value = context.getString(R.string.saving_first_backup)
            val error = try {
                WeeklyBackup.enable(context, folder)
                WeeklyBackup.run(context)
            } catch (e: SecurityException) {
                context.getString(R.string.folder_unusable)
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

    // --- SESSION TIMELINE ---

    fun openSession(id: Long?) {
        _openedSessionId.value = id
    }

    /** Null for sessions recorded before 2.0. */
    suspend fun loadTrace(sessionId: Long): Trace? = withContext(Dispatchers.IO) { repository.getTrace(sessionId) }

    fun deleteSession(id: Long) {
        stopAudio()
        viewModelScope.launch(Dispatchers.IO) {
            val directory = SessionRecordingStore.directory(context)
            repository.getSession(id)?.let { session -> SessionRecordingStore.of(directory, session).forEach { SessionRecordingStore.delete(directory, it) } }
            repository.deleteSession(id)
            refreshSessionRecordings()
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

    // --- KEEPING RECORDINGS ---

    fun refreshClipStorage() {
        viewModelScope.launch(Dispatchers.IO) {
            clipStorage.keep?.let { _keepRecordings.value = it }
            _recordingBytes.value = clipStorage.usedBytes()
        }
    }

    /** How many recordings would be deleted at once by choosing [keep]. */
    suspend fun countRecordingsOlderThan(keep: KeepRecordings): Int = clipStorage.countOlder(keep)

    fun updateKeepRecordings(keep: KeepRecordings) {
        clipStorage.setKeep(keep)
        _keepRecordings.value = keep
        stopAudio()
        viewModelScope.launch {
            clipStorage.cleanUp()
            refreshClipStorage()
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
            SessionRecordingStore.delete(SessionRecordingStore.directory(context), recording)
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
        return Intent.createChooser(shareIntent, context.getString(R.string.share_problem))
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

    /** Saves the recording of an episode to a file that the user has chosen. */
    fun exportSingleAudio(sourcePath: String, targetUri: Uri, onComplete: (Boolean) -> Unit) =
        exportAudio(sourcePath, onComplete) { AudioExportManager.exportSingleAudioToUri(context, sourcePath, targetUri) }

    /** Saves the recording of a whole night. */
    fun exportNight(recording: SessionRecording, targetUri: Uri, onComplete: (Boolean) -> Unit) =
        exportAudio(recording.exportFileName, onComplete) { AudioExportManager.exportNightToUri(context, recording, targetUri) }

    private fun exportAudio(source: String, onComplete: (Boolean) -> Unit, export: () -> Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            _exportInProgress.value = true
            _exportProgressText.value = context.getString(R.string.writing_files)
            val isSaved = export()
            if (!isSaved) {
                ErrorLogger.log(
                    context = context,
                    errorType = "EXPORT_AUDIO_ERROR",
                    message = context.getString(R.string.recording_not_saved),
                    component = "AudioExportManager",
                    additionalDiagnostics = mapOf("Source" to source)
                )
            }
            withContext(Dispatchers.Main) {
                _exportInProgress.value = false
                _exportProgressText.value = null
                onComplete(isSaved)
            }
        }
    }

    /**
     * Export CSV file directly to a user-chosen Document Uri.
     */
    fun exportCsv(events: List<SnoreEvent>, targetUri: Uri, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _exportInProgress.value = true
            _exportProgressText.value = context.getString(R.string.writing_files)
            val result = try {
                AudioExportManager.exportCsvToUri(context, events, targetUri, repository.getAllSessions())
            } catch (e: Exception) {
                Log.e("SnoreVM", "CSV export failed", e)
                ErrorLogger.log(
                    context = context,
                    errorType = "EXPORT_CSV_ERROR",
                    message = context.getString(R.string.table_not_saved),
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
            _exportProgressText.value = context.getString(R.string.writing_files)
            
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
                        _exportProgressText.value = context.getString(R.string.exporting_recording, current, total)
                    }
                )
            } catch (e: Exception) {
                Log.e("SnoreVM", "ZIP export failed", e)
                ErrorLogger.log(
                    context = context,
                    errorType = "EXPORT_ZIP_ERROR",
                    message = context.getString(R.string.export_failed),
                    throwable = e,
                    component = "AudioExportManager",
                    additionalDiagnostics = mapOf("EventCount" to events.size.toString())
                )
                ExportSummary(
                    success = false,
                    exportedAudioCount = 0,
                    missingAudioCount = 0,
                    totalEventsCount = events.size,
                    errorMessage = context.getString(R.string.file_not_written)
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

    /** Prepares the table for another app. [onReady] gets null if that did not work. */
    fun shareTable(events: List<SnoreEvent>, onReady: (Intent?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _exportInProgress.value = true
            _exportProgressText.value = context.getString(R.string.writing_files)
            val intent = AudioExportManager.createShareTableIntent(context, events, repository.getAllSessions())
            withContext(Dispatchers.Main) {
                _exportInProgress.value = false
                _exportProgressText.value = null
                onReady(intent)
            }
        }
    }

    // --- FULL BACKUP & RESTORE ---

    /**
     * Save a restorable backup of history, error logs, settings and optionally recordings.
     */
    fun exportBackup(targetUri: Uri, includeRecordings: Boolean, onComplete: (BackupResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _backupProgressText.value = context.getString(R.string.creating_backup)
            val result = BackupManager.exportBackupToUri(context, targetUri, includeRecordings) { current, total ->
                _backupProgressText.value = context.getString(R.string.backing_up_entry, current, total)
            }
            if (!result.success) {
                ErrorLogger.log(
                    context = context,
                    errorType = "BACKUP_ERROR",
                    message = result.errorMessage ?: context.getString(R.string.backup_not_written),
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
            onComplete(BackupResult(false, errorMessage = context.getString(R.string.restore_stop_first)))
            return
        }
        stopAudio()
        viewModelScope.launch(Dispatchers.IO) {
            _backupProgressText.value = context.getString(R.string.checking_backup)
            val result = BackupManager.restoreBackupFromUri(context, sourceUri) { recordings ->
                _backupProgressText.value = context.getString(R.string.reading_recording, recordings)
            }
            if (!result.success) {
                ErrorLogger.log(
                    context = context,
                    errorType = "RESTORE_ERROR",
                    message = result.errorMessage ?: context.getString(R.string.backup_unreadable),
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

    private fun reloadSettingsFromPrefs() {
        _detection.value = DetectionSettings.load(prefs)
        _saveAudioClips.value = prefs.getBoolean("saveAudioClips", true)
        _notifyOnSnore.value = prefs.getBoolean("notifyOnSnore", false)
        _themeMode.value = ThemeMode.valueOf(
            prefs.getString("themeMode", "SYSTEM") ?: "SYSTEM"
        )
        _dynamicColor.value = prefs.getBoolean("dynamicColor", true)
        _recordFullSession.value = prefs.getBoolean("recordFullSession", false)
        _monitoringShortcut.value = loadMonitoringShortcut()
        _scheduleSettings.value = ScheduleSettings.load(prefs)
        ScheduleAlarms.reschedule(context)
    }

    private fun loadMonitoringShortcut(): KeyChord =
        KeyChord.parse(prefs.getString(BackupManager.SHORTCUT_SETTING, null))?.takeIf { it.isAllowedForMonitoring }
            ?: KeyChord.DEFAULT_MONITORING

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

    private companion object {
        const val POSITION_STEP_MILLIS = 50L

        /** Closer to the end than this, playing starts over. */
        const val ALMOST_OVER_MILLIS = 300L
    }
}
