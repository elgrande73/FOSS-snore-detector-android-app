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
import android.view.accessibility.AccessibilityManager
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
import com.aistudio.snoredetector.afkwd.data.BackupContent
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.BackupResult
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.Deletion
import com.aistudio.snoredetector.afkwd.data.Details
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.EarState
import com.aistudio.snoredetector.afkwd.data.EntryFilter
import com.aistudio.snoredetector.afkwd.data.EntrySound
import com.aistudio.snoredetector.afkwd.data.Eraser
import com.aistudio.snoredetector.afkwd.data.ErrorLog
import com.aistudio.snoredetector.afkwd.data.ErrorLogger
import com.aistudio.snoredetector.afkwd.data.ExportSummary
import com.aistudio.snoredetector.afkwd.data.FirstStart
import com.aistudio.snoredetector.afkwd.data.Heard
import com.aistudio.snoredetector.afkwd.data.History
import com.aistudio.snoredetector.afkwd.data.HistoryExport
import com.aistudio.snoredetector.afkwd.data.HistoryFilter
import com.aistudio.snoredetector.afkwd.data.HistoryNight
import com.aistudio.snoredetector.afkwd.data.HistoryView
import com.aistudio.snoredetector.afkwd.data.KeepRecordings
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.NightEntry
import com.aistudio.snoredetector.afkwd.data.NightPiece
import com.aistudio.snoredetector.afkwd.data.NightSound
import com.aistudio.snoredetector.afkwd.data.NightStats
import com.aistudio.snoredetector.afkwd.data.NightSummary
import com.aistudio.snoredetector.afkwd.data.NightTrace
import com.aistudio.snoredetector.afkwd.data.PlaybackOrder
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.RecordingSpace
import com.aistudio.snoredetector.afkwd.data.Selection
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreRepository
import com.aistudio.snoredetector.afkwd.data.SnoreSession
import com.aistudio.snoredetector.afkwd.data.SoundPart
import com.aistudio.snoredetector.afkwd.data.ToDelete
import com.aistudio.snoredetector.afkwd.data.UpdateNote
import com.aistudio.snoredetector.afkwd.data.hasResult
import com.aistudio.snoredetector.afkwd.data.soundIn
import com.aistudio.snoredetector.afkwd.data.upToDate
import com.aistudio.snoredetector.afkwd.data.usesHearingScale
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.Listener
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The analysis of sessions of one night. [focus] is what to look at first, or null for everything. */
data class OpenedAnalysis(val sessionIds: List<Long>, val focus: LongRange? = null)

/**
 * What "Apply" did: [nights] are counted with other settings than [before]. Those of version 1 stay as they were.
 *
 * @property lacksModel whether the AI was chosen but is not on this phone, so that Classic still judges
 * @property judges null unless the AI has a say
 */
data class AppliedSettings(val nights: Int, val hasOlderNights: Boolean, val before: DetectionConfig, val lacksModel: Boolean = false, val judges: AppliedJudges? = null)

/**
 * Who judges the nights so far.
 *
 * @property heard nights that the chosen [listener] judges
 * @property waiting nights that the AI is going to listen to
 * @property left nights that stay with Classic
 * @property isNew whether the AI only listens to them because of these settings
 */
data class AppliedJudges(val listener: Listener, val heard: Int, val waiting: Int, val left: Int, val isNew: Boolean)

/** What keys can do with the player of a night. */
interface NightPlayerKeys {
    /** Whether the play line stands in this night. */
    val hasLine: Boolean

    fun playOrPause()
    fun skip(step: Int)
}

/**
 * Android Architecture ViewModel managing user interactions, configurations, data exports, and audio playbacks.
 */
class SnoreViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    // A new setting must also be added to the lists in BackupManager to survive a backup.
    private val prefs = context.getSharedPreferences(BackupManager.PREFERENCES_NAME, Context.MODE_PRIVATE).also { FirstStart.prepare(context, it) }
    private val _showsUpdateNote = MutableStateFlow(UpdateNote.isDue(prefs))
    val showsUpdateNote: StateFlow<Boolean> = _showsUpdateNote.asStateFlow()
    private val repository: SnoreRepository
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    val errorLogs: StateFlow<List<ErrorLog>>
    /** Null while it is being worked out, which takes a moment after a year of nights. */
    val history: StateFlow<History?>
    val nights: StateFlow<List<NightSummary>>

    // Media Player state
    private val player = SoundPlayer(context) { stopAudio() }
    private var positionJob: Job? = null
    private var lastPlayedEventId: Int? = null

    /** What the playback keys work on: the list in History, or the nights on the screen that have a player. */
    var isEpisodeListOpen = false
    val nightPlayers = ArrayList<NightPlayerKeys>()
    private val nightPlayer get() = nightPlayers.firstOrNull { it.hasLine } ?: nightPlayers.firstOrNull()
    val hasPlaybackKeys get() = isEpisodeListOpen || nightPlayers.isNotEmpty()
    private val _playingEventId = MutableStateFlow<Int?>(null)
    val playingEventId = _playingEventId.asStateFlow()

    private val _playPosition = MutableStateFlow<Long?>(null)
    /** The moment of the night at which the play line stands. It stays there when playback stops. */
    val playPosition = _playPosition.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying = _isPlaying.asStateFlow()

    private val _playedQuiet = MutableStateFlow<Long?>(null)
    /** The time without snoring that was played last from the list in History, by its start. Null if it was something else. */
    val playedQuiet = _playedQuiet.asStateFlow()

    /** What is being played at the moment, so that it can go on from somewhere else. */
    private var played: Playback? = null

    /** Where the play line stands and what was chosen from the list, for the time after Android has closed the app in the background. */
    val place: LongArray? get() = _playPosition.value?.let { longArrayOf(it, _playedQuiet.value ?: -1, lastPlayedEventId?.toLong() ?: -1) }

    fun restorePlace(place: LongArray) {
        // After turning the phone, everything is still here
        if (_playPosition.value != null) return
        val (position, quiet, event) = place
        _playPosition.value = position
        _playedQuiet.value = quiet.takeIf { it >= 0 }
        lastPlayedEventId = event.toInt().takeIf { it >= 0 }
    }

    private val _isAutoplaying = MutableStateFlow(false)
    val isAutoplaying = _isAutoplaying.asStateFlow()

    private val _selection = MutableStateFlow<Selection?>(null)
    /** What is ticked in History, or null if nothing is being selected. */
    val selection = _selection.asStateFlow()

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
    /** The settings in use, with which all nights are counted. See "One set of settings" in CONCEPT.md. */
    val detection = _detection.asStateFlow()

    private val _tried = MutableStateFlow<DetectionConfig?>(null)
    /** Other settings that the user tries, the same ones on every screen. Null if there are none. */
    val tried = _tried.asStateFlow()

    private val nightCounter = NightCounter(context)
    private var counting: Job? = null
    private val _isCounting = MutableStateFlow(false)
    /** While the nights are counted with new settings. */
    val isCounting = _isCounting.asStateFlow()
    private val _applied = MutableStateFlow<AppliedSettings?>(null)
    /** Until the user has seen it. */
    val applied = _applied.asStateFlow()

    private val _pausesForMedia = MutableStateFlow(MonitorControl.pausesForMedia(prefs))
    val pausesForMedia: StateFlow<Boolean> = _pausesForMedia.asStateFlow()

    private val _recording = MutableStateFlow(RecordingMode.load(prefs))
    val recording = _recording.asStateFlow()

    private val _notifyOnSnore = MutableStateFlow(prefs.getBoolean("notifyOnSnore", false))
    val notifyOnSnore = _notifyOnSnore.asStateFlow()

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

    private val _openDetails = MutableStateFlow(loadOpenDetails())
    /** The places whose details are open, on every screen that has them. */
    val openDetails = _openDetails.asStateFlow()

    private val clipStorage: ClipStorage
    private val _keepRecordings = MutableStateFlow(KeepRecordings.MONTH)
    val keepRecordings = _keepRecordings.asStateFlow()
    private val _recordingSpace = MutableStateFlow(RecordingSpace())
    val recordingSpace = _recordingSpace.asStateFlow()

    private val nightRecordings = SessionRecordingStore.directory(context)

    /** Counts up when files were deleted without a change in the database. */
    private val deletions = MutableStateFlow(0)

    private val _openedAnalysis = MutableStateFlow<OpenedAnalysis?>(null)
    /** What History shows instead of the list. */
    val openedAnalysis = _openedAnalysis.asStateFlow()

    /** Whether monitoring was started since the analysis was opened. */
    private var hasNewerNight = false

    private val _wantsNewestNight = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Somebody chose History again. */
    val wantsNewestNight = _wantsNewestNight.asSharedFlow()

    private val _historyView = MutableStateFlow(loadHistoryView())
    val historyView = _historyView.asStateFlow()

    private val _historyFilter = MutableStateFlow(EntryFilter())
    /** What the list shows. */
    val historyFilter = _historyFilter.asStateFlow()

    private val _openNights = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** See [History.isOpen]. */
    val openNights = _openNights.asStateFlow()

    init {
        val database = AppDatabase.getDatabase(context)
        repository = SnoreRepository(
            database.snoreDao(), database.errorLogDao(), database.sessionDao(), database.traceDao(), database.noteDao()
        )

        // Expose error log stream to view (empty during normal, error-free operation)
        errorLogs = repository.allErrorLogs.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

        history = combine(repository.allEvents, repository.allSessions, repository.allNotes, deletions) { events, sessions, notes, _ -> History.of(events, sessions, SessionRecordingStore.list(nightRecordings), notes) }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

        // Nights for the Statistics tab; a session still recording has no final numbers yet
        nights = combine(repository.allSessions, SnoreDetectionService.activeSessionId) { sessions, activeId ->
            NightStats.summarize(sessions.filter { it.id != activeId })
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        // However it was started, the app must not listen to itself
        viewModelScope.launch {
            SnoreDetectionService.isServiceRunning.collect { isRunning ->
                if (isRunning) {
                    stopAudio()
                    hasNewerNight = true
                }
            }
        }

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

        clipStorage = ClipStorage(context, database.snoreDao(), database.sessionDao())
        val abandoned = MonitoringInterruptions.reportAbandonedSession(context)
        viewModelScope.launch {
            withContext(Dispatchers.IO) { abandoned?.rowId?.let { repository.extendSession(it, abandoned.lastActiveAt) } }
            // After an update, or if a session had no end
            nightCounter.update()
            clipStorage.cleanUp()
            refreshClipStorage()
        }

        // Alarms don't survive a force-stop, and no broadcast announces the return from one
        ScheduleAlarms.reschedule(context)

        DetectionSettings.removeOutdated(prefs)
    }

    fun closeUpdateNote() {
        UpdateNote.close(prefs)
        _showsUpdateNote.value = false
    }

    // --- SERVICE CONTROLS ---

    // The setup check holds the microphone, so monitoring only starts once it has let go.
    fun startServiceDetection() = setupCheck.stopThen { MonitorControl.startMonitoring(context) }

    fun stopServiceDetection() {
        MonitorControl.stopMonitoring(context)
    }

    // --- SETUP CHECK ---

    /** The AI model on this phone. */
    val ear = EarController(context, viewModelScope)

    val setupCheck = SetupCheckController(
        scope = viewModelScope,
        isMonitoring = SnoreDetectionService.isServiceRunning,
        hasMicPermission = {
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        },
        openSource = {
            AudioRecordSetupCheckSource.open(context, _selectedAudioInputId.value, _selectedAudioInputName.value, _pausesForMedia.value)
        },
        openEar = { EarModel(context).open() }
    )

    fun startSetupCheck() {
        setupCheck.start(_tried.value ?: _detection.value)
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

    /** Shows what [config] would find, without changing anything. */
    fun tryDetection(config: DetectionConfig) {
        _tried.value = config.takeIf { it != _detection.value }
        // The message would be in the way
        _applied.value = null
    }

    /** Back to the settings in use. */
    fun resetTried() {
        _tried.value = null
    }

    /** Puts the tried settings to use, for all nights and also for the one that is going on. */
    fun applyTried() {
        val config = _tried.value ?: return
        val before = _detection.value
        useDetection(config) {
            val sessions = withContext(Dispatchers.IO) { repository.getAllSessions() }.filter { it.hasResult && it.id != SnoreDetectionService.activeSessionId.value }
            val (counted, older) = NightStats.groupIntoNights(sessions, { it.startTime }, { it.endTime }).partition { night -> night.any { it.usesHearingScale } }
            val lacksModel = config.listener.usesNetwork && ear.state.value !is EarState.Ready
            val judges = if (config.listener.usesNetwork && !lacksModel) findJudges(config, before) else null
            _applied.value = AppliedSettings(counted.size, older.isNotEmpty(), before, lacksModel, judges)
        }
    }

    /** Whoever chooses the AI wants it for all nights. So it starts to listen to those that it can still hear. */
    private suspend fun findJudges(config: DetectionConfig, before: DetectionConfig): AppliedJudges {
        val (nights, isPlanned) = ear.survey()
        // With the same listener as before, the user can have stopped it
        val isNew = !isPlanned && nights.waiting > 0 && config.listener != before.listener
        if (isNew) ear.listenToOldNights()
        val waiting = if (isPlanned || isNew) nights.waiting else 0
        return AppliedJudges(config.listener, nights.heard, waiting, nights.all - nights.heard - waiting, isNew)
    }

    /** The settings from before "Apply" are in use again. */
    fun undoApply() {
        val applied = _applied.value ?: return
        if (applied.judges?.isNew == true) ear.stopListening()
        useDetection(applied.before)
    }

    fun keepApplied() {
        _applied.value = null
    }

    /** @param onCounted when all nights are counted with [config] */
    private fun useDetection(config: DetectionConfig, onCounted: suspend () -> Unit = {}) {
        _applied.value = null
        _tried.value = null
        _detection.value = config
        DetectionSettings.save(prefs, config)
        if (SnoreDetectionService.isServiceRunning.value) startServiceDetection()
        // An episode that is ticked can be gone afterwards
        clearSelection()
        counting?.cancel()
        counting = viewModelScope.launch {
            _isCounting.value = true
            nightCounter.update()
            _isCounting.value = false
            onCounted()
        }
    }

    fun updateRecording(value: RecordingMode) {
        _recording.value = value
        value.saveTo(prefs)
        if (SnoreDetectionService.isServiceRunning.value) startServiceDetection()
    }

    fun updatePausesForMedia(value: Boolean) {
        _pausesForMedia.value = value
        prefs.edit().putBoolean(MonitorControl.PAUSE_FOR_MEDIA, value).apply()
        if (SnoreDetectionService.isServiceRunning.value) startServiceDetection()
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

    fun updateThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString("themeMode", mode.name).apply()
    }

    fun updateDynamicColor(enabled: Boolean) {
        _dynamicColor.value = enabled
        prefs.edit().putBoolean("dynamicColor", enabled).apply()
    }

    private fun loadOpenDetails() = Details.entries.filter { it.isOpen(prefs) }.toSet()

    /** Only changes what is on the screen. */
    fun showDetails(of: Details, isOpen: Boolean) {
        _openDetails.update { if (isOpen) it + of else it - of }
        of.remember(prefs, isOpen)
    }

    /** Puts every setting back to its default. */
    fun resetAllSettingsToDefaults() {
        updateSelectedAudioInput(AudioInputDevice.DEFAULT_DEVICE)
        useDetection(DetectionSettings.DEFAULTS)
        updatePausesForMedia(true)
        updateRecording(RecordingMode.DEFAULT)
        updateNotifyOnSnore(false)
        updateMonitoringShortcut(KeyChord.DEFAULT_MONITORING)
        updateAutomationControlEnabled(false)
        updateThemeMode(ThemeMode.SYSTEM)
        updateDynamicColor(true)
        updateScheduleSettings(ScheduleSettings())
    }

    // --- PLAYBACK CONTROLS ---

    private class Playback(
        val parts: List<SoundPart>,
        /** The episode, if one was chosen from the list. */
        val eventId: Int? = null,
        /** When the time without snoring began that is played from the list. */
        val quiet: Long? = null,
        val onFinished: () -> Unit
    ) {
        val end get() = parts.last().endMillis
    }

    /** What can be heard of [event]. The file of a night that is going on gets another name when it is full. */
    private fun soundOf(event: SnoreEvent): EntrySound? {
        val sounds = history.value?.sounds
        val known = if (sounds == null) null else sounds[event.id] ?: return null
        return if (known != null && known.parts.all { it.file.exists() }) known else event.soundIn(SessionRecordingStore.list(nightRecordings))
    }

    private fun soundOf(piece: NightPiece): EntrySound? = piece.sound?.upToDate(piece.entry) { SessionRecordingStore.list(nightRecordings) }

    private fun hasSound(event: SnoreEvent) = history.value?.sounds?.containsKey(event.id) == true

    /** As they follow each other in the History list. */
    private val listed: List<SnoreEvent>
        get() {
            val history = history.value ?: return emptyList()
            val filter = _historyFilter.value
            return if (!filter.isSearching) history.events else history.nights.flatMap { night -> night.entries.asReversed().filter { filter.shows(night, it) } }.mapNotNull { (it as? NightEntry.Snoring)?.event }
        }

    /** The recording [step] places further down the History list. */
    private fun neighbourOf(id: Int?, step: Int = 1) = PlaybackOrder.neighbour(listed, id, step, ::hasSound)

    /** Plays or pauses [event]. During autoplay, choosing another recording continues from there. */
    fun togglePlayback(event: SnoreEvent) {
        if (_playingEventId.value == event.id) stopAudio() else playEvent(event, resumes = true)
    }

    /** Space key: pauses what is playing, or goes on with the night on the screen or the last chosen recording. */
    fun playOrPause() {
        val night = nightPlayer
        when {
            _isPlaying.value -> stopAudio()
            night != null -> night.playOrPause()
            else -> (listed.firstOrNull { it.id == lastPlayedEventId && hasSound(it) } ?: neighbourOf(null))?.let { playEvent(it, resumes = true) }
        }
    }

    /** Plays the recording [step] places further down the History list, or the next or previous episode of the night on the screen. */
    fun playNeighbour(step: Int) {
        nightPlayer?.skip(step) ?: neighbourOf(lastPlayedEventId, step)?.let(::playEvent)
    }

    /** Whether the play line waits in the middle of [event]. */
    fun isPausedIn(event: SnoreEvent): Boolean = soundOf(event)?.let { it.startOr(_playPosition.value) != it.startMillis } == true

    /**
     * Turns autoplay of the list on or off. It goes on from the recording that is playing, else it starts with
     * the first one that has audio at or below [startAt], or below the last played one. If the play line waits
     * in it, it goes on from there.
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
        val start = startAt ?: listed.firstOrNull { it.id == lastPlayedEventId }
        val first = start?.takeIf(::hasSound) ?: neighbourOf(start?.id) ?: return
        _isAutoplaying.value = true
        playEvent(first, resumes = true)
    }

    /** @param resumes whether to go on where the play line stands, if that is somewhere in [event]. */
    private fun playEvent(event: SnoreEvent, resumes: Boolean = false) {
        val sound = soundOf(event) ?: return
        lastPlayedEventId = event.id
        showNightOf(event)
        play(Playback(sound.parts, event.id) { onEventFinished(event.id) }, sound.startOr(_playPosition.value.takeIf { resumes }))
    }

    /** Goes on at [position], if that is somewhere in it. */
    private fun EntrySound.startOr(position: Long?): Long = position?.takeIf { it >= startMillis && it < endMillis - ALMOST_OVER_MILLIS } ?: startMillis

    /** Plays or pauses time without snoring, which can only be heard if the whole night was recorded. */
    fun togglePlayback(sound: EntrySound) {
        val isSame = _playedQuiet.value == sound.startMillis
        if (isSame && _isPlaying.value) return stopAudio()
        _isAutoplaying.value = false
        play(Playback(sound.parts, quiet = sound.startMillis) { stopAudio() }, sound.startOr(_playPosition.value.takeIf { isSame }))
    }

    /** Nobody should hear something and not find it in the list. */
    private fun showNightOf(event: SnoreEvent) {
        val history = history.value ?: return
        history.nights.firstOrNull { night -> night.events.any { it.id == event.id } }?.takeIf { !history.isOpen(it, _openNights.value, _historyFilter.value.isSearching) }?.let(::toggleNight)
    }

    private fun onEventFinished(id: Int) {
        val next = if (_isAutoplaying.value) neighbourOf(id) else null
        // A recording that was deleted meanwhile has no place in the list to go on from
        if (next == null || listed.none { it.id == id }) stopAudio() else playEvent(next)
    }

    /** Reads from the disk on another thread. Whoever waits for it on the screen goes on in the main thread. */
    private suspend fun <T> load(read: suspend () -> T): T = viewModelScope.async { withContext(Dispatchers.IO) { read() } }.await()

    /** What was heard in [sessions], which can be nothing. Null for sessions of versions that did not note it. */
    suspend fun loadTrace(sessions: List<SnoreSession>): NightTrace? = load {
        val recorded = sessions.mapNotNull { it.recorded }
        if (recorded.none { it.usesHearingScale }) null
        else NightTrace.of(sessions, recorded.mapNotNull { session -> repository.getTrace(session.id)?.let { session.id to it } }.toMap())
    }

    /** Plays a night from [line] on. What was not recorded is skipped. */
    fun playNight(night: NightSound, line: Long) {
        _isAutoplaying.value = false
        play(Playback(night.parts) { stopAudio() }, night.playFrom(line))
    }

    /** Plays only what was marked, from the play line on if that is in it. */
    fun playPart(sound: EntrySound) {
        _isAutoplaying.value = false
        play(Playback(sound.parts) { stopAudio() }, sound.startOr(_playPosition.value))
    }

    /** While a finger holds the play line. [movePlayLine] follows when it lets go. */
    fun dragPlayLine(to: Long) {
        positionJob?.cancel()
        _playPosition.value = to
    }

    /** Moves the play line in what is being played, which goes on from there. */
    fun movePlayLine(to: Long) {
        val playback = played.takeIf { _isPlaying.value }
        if (playback != null) play(playback, minOf(to, playback.end - 1)) else _playPosition.value = to
    }

    /** Moves the play line in [night], which is null if nothing was recorded. Playback goes on from there if there is something to hear. */
    fun movePlayLine(to: Long, night: NightSound?) {
        if (_isPlaying.value) {
            if (night?.covers(to) == true) return playNight(night, to)
            stopAudio()
        }
        _playPosition.value = to
    }

    private fun play(playback: Playback, fromMillis: Long) {
        played = playback
        _playedQuiet.value = playback.quiet
        try {
            if (player.play(playback.parts, fromMillis) { finish(playback) }) {
                _playingEventId.value = playback.eventId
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
                additionalDiagnostics = mapOf("Files" to playback.parts.joinToString { it.file.name }.take(500))
            )
        }
        stopAudio()
    }

    private fun finish(playback: Playback) {
        // What the player says last can be a little earlier, and ▶ would only play that rest
        _playPosition.value = playback.end
        playback.onFinished()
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

    fun updateWeeklyBackup(content: BackupContent) {
        WeeklyBackup.setContent(context, content)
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

    fun delete(what: ToDelete, how: Deletion) {
        stopAudio()
        // The line stands a bit before an episode, but what is left of it is not
        if (how == Deletion.ENTRY) what.times.singleOrNull()?.let { _playPosition.value = minOf(it.first + 2_000, (it.first + it.last) / 2) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                Eraser(context).delete(what, how)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Whatever could not be deleted is still there, so it can be tried again
                ErrorLogger.log(context, "NOT_DELETED", context.getString(R.string.not_deleted), e, component = "Eraser")
            }
            deletions.update { it + 1 }
            refreshClipStorage()
        }
    }

    /** @param what is ticked in History */
    fun deleteSelected(what: ToDelete, how: Deletion) {
        delete(what, how)
        clearSelection()
    }

    fun clearAllHistory() {
        stopAudio()
        viewModelScope.launch(Dispatchers.IO) {
            File(context.filesDir, "snore_clips").deleteRecursively()
            // While monitoring, the recording of the whole night goes on
            SessionRecordingStore.deleteAll(nightRecordings, before = SnoreDetectionService.sessionStartTime.value.takeIf { it > 0 } ?: Long.MAX_VALUE)
            repository.clearHistory(SnoreDetectionService.activeSessionId.value)
            refreshClipStorage()
        }
    }

    // --- ANALYSIS ---

    /** @param focus what to look at first, otherwise everything */
    fun openAnalysis(sessionIds: List<Long>, focus: LongRange? = null) {
        // What somebody wants to look at is also what is selected
        if (focus != null && !_isPlaying.value && _playPosition.value?.let { it in focus } != true) _playPosition.value = focus.first
        _openedAnalysis.value = OpenedAnalysis(sessionIds, focus)
        hasNewerNight = false
    }

    /** Back to the nights. */
    fun closeAnalysis() {
        _openedAnalysis.value = null
    }

    /** History is as it was, but the analysis of an older night is not what people want to see after a new one. */
    fun comeBackToHistory() {
        if (hasNewerNight) closeAnalysis()
    }

    /** Back from an analysis to the nights, and from there to the newest one. */
    fun toNewestNight() {
        if (_openedAnalysis.value != null) closeAnalysis() else _wantsNewestNight.tryEmit(Unit)
    }

    // --- WHAT HISTORY SHOWS ---

    /** At first the charts, except for whoever has the screen read out. */
    private fun loadHistoryView(): HistoryView {
        val hears = (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager)?.isTouchExplorationEnabled == true
        return HistoryView.entries.firstOrNull { it.name == prefs.getString(HistoryView.KEY, null) } ?: if (hears) HistoryView.LIST else HistoryView.CHART
    }

    fun showHistoryAs(view: HistoryView) {
        _historyView.value = view
        prefs.edit().putString(HistoryView.KEY, view.name).apply()
        // Several can only be selected in the list
        if (view == HistoryView.CHART) clearSelection()
    }

    fun showInHistory(kind: HistoryFilter) = filterHistory { it.copy(kind = kind) }

    /** @param heard what the app calls like [text] */
    fun searchHistory(text: String, heard: Set<Heard> = emptySet()) = filterHistory { it.copy(text = text, heard = heard) }

    private fun filterHistory(change: (EntryFilter) -> EntryFilter) {
        _historyFilter.update(change)
        if (!_historyFilter.value.isSearching) _openNights.update { nights -> nights.filterKeys { !it.startsWith(History.FOUND) } }
        // What is ticked must be on the screen
        if (_selection.value != null) startSelecting()
    }

    /** What the user writes about an entry. Without a text, there is no note any more. */
    fun setNote(piece: NightPiece, text: String) {
        val entry = piece.entry ?: return
        viewModelScope.launch(Dispatchers.IO) { repository.setNote(piece.night.notesOf(entry), piece.night.exactTimes(entry), text) }
    }

    /** Shows or hides the entries of [night]. */
    fun toggleNight(night: HistoryNight) {
        val history = history.value ?: return
        val isSearching = _historyFilter.value.isSearching
        val isOpen = history.isOpen(night, _openNights.value, isSearching)
        _openNights.update { it + (history.keyOf(night, isSearching) to !isOpen) }
    }

    // --- KEEPING RECORDINGS ---

    fun refreshClipStorage() {
        viewModelScope.launch(Dispatchers.IO) {
            clipStorage.keep?.let { _keepRecordings.value = it }
            _recordingSpace.value = RecordingSpace(clipStorage.usedBytes(), clipStorage.backupBytes(), context.filesDir.usableSpace)
        }
    }

    /** How many recordings would be deleted at once by choosing [keep]. */
    suspend fun countRecordingsOlderThan(keep: KeepRecordings): Int = load { clipStorage.countOlder(keep) }

    fun updateKeepRecordings(keep: KeepRecordings) {
        clipStorage.setKeep(keep)
        _keepRecordings.value = keep
        stopAudio()
        viewModelScope.launch {
            clipStorage.cleanUp()
            deletions.value++
            refreshClipStorage()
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

    // --- SELECTING ENTRIES IN HISTORY ---

    /** @param entry the first one to be ticked */
    fun startSelecting(entry: NightEntry? = null) {
        _selection.value = Selection.of(entry)
    }

    fun toggleSelected(night: HistoryNight, entry: NightEntry) = _selection.update { it?.toggle(night, entry) }

    fun toggleSelected(night: HistoryNight, session: SnoreSession) = _selection.update { it?.toggle(night, session, _historyFilter.value) }

    fun toggleSelected(night: HistoryNight) = _selection.update { it?.toggle(night, SnoreDetectionService.activeSessionId.value, _historyFilter.value) }

    fun startSelecting(night: HistoryNight) {
        startSelecting()
        toggleSelected(night)
    }

    /** Everything that History shows at the moment. */
    fun selectAll() {
        _selection.value = Selection.all(history.value?.nights.orEmpty(), SnoreDetectionService.activeSessionId.value, _historyFilter.value)
    }

    fun clearSelection() {
        _selection.value = null
    }

    fun dismissExportSummary() {
        _exportSummary.value = null
    }

    // --- AUDIO & CSV EXPORT ENGINE ---

    /** Prepares the recording of an entry for another app. [onReady] gets null if it is not there any more. */
    fun shareRecording(piece: NightPiece, onReady: (Intent?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val intent = soundOf(piece)?.let { AudioExportManager.createShareAudioIntent(context, piece, it) }
            withContext(Dispatchers.Main) { onReady(intent) }
        }
    }

    /** The name to offer for the recording of [piece]. */
    fun recordingName(piece: NightPiece): String? = soundOf(piece)?.let { AudioExportManager.formatAudioFileName(piece.entry, it) }

    /** Saves the recording of [piece] to a file that the user has chosen. */
    fun exportRecording(piece: NightPiece, targetUri: Uri, onComplete: (Boolean) -> Unit) =
        exportAudio(if (piece.entry == null) "part" else "entry", onComplete) { soundOf(piece)?.let { AudioExportManager.exportEntryToUri(context, it, targetUri) } == true }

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

    /** The same, wherever the files are by now. */
    private fun HistoryExport.withPresentFiles() = HistoryExport(entries.map { it.copy(sound = it.sound?.upToDate(it.entry) { SessionRecordingStore.list(nightRecordings) }) }, nights)

    /**
     * Export CSV file directly to a user-chosen Document Uri.
     */
    fun exportCsv(export: HistoryExport, targetUri: Uri, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _exportInProgress.value = true
            _exportProgressText.value = context.getString(R.string.writing_files)
            val result = try {
                AudioExportManager.exportCsvToUri(context, export.withPresentFiles().entries, targetUri)
            } catch (e: Exception) {
                Log.e("SnoreVM", "CSV export failed", e)
                ErrorLogger.log(
                    context = context,
                    errorType = "EXPORT_CSV_ERROR",
                    message = context.getString(R.string.table_not_saved),
                    throwable = e,
                    component = "AudioExportManager",
                    additionalDiagnostics = mapOf("EntryCount" to export.entries.size.toString())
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
     * Export the one-row-per-night summary to a user-chosen Document Uri, newest first.
     */
    fun exportNightSummaries(targetUri: Uri, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val sessions = repository.getAllSessions()
            val result = AudioExportManager.exportNightCsvToUri(context, NightStats.summarize(sessions).asReversed(), targetUri)
            withContext(Dispatchers.Main) { onComplete(result) }
        }
    }

    /**
     * Export the recordings into a ZIP archive, with the tables if [includeTables] is true.
     */
    fun exportZipBundle(export: HistoryExport, targetUri: Uri, includeTables: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            _exportInProgress.value = true
            _exportProgressText.value = context.getString(R.string.writing_files)

            val summary = try {
                AudioExportManager.exportZipArchiveToUri(context, export.withPresentFiles(), targetUri, includeTables) { current, total ->
                    _exportProgressText.value = context.getString(R.string.exporting_recording, current, total)
                }
            } catch (e: Exception) {
                Log.e("SnoreVM", "ZIP export failed", e)
                ErrorLogger.log(
                    context = context,
                    errorType = "EXPORT_ZIP_ERROR",
                    message = context.getString(R.string.export_failed),
                    throwable = e,
                    component = "AudioExportManager",
                    additionalDiagnostics = mapOf("EntryCount" to export.entries.size.toString())
                )
                ExportSummary(success = false, exportedAudioCount = 0, missingAudioCount = 0, errorMessage = context.getString(R.string.file_not_written))
            }

            withContext(Dispatchers.Main) {
                _exportInProgress.value = false
                _exportProgressText.value = null
                _exportSummary.value = summary
            }
        }
    }

    /** Prepares the table for another app. [onReady] gets null if that did not work. */
    fun shareTable(export: HistoryExport, onReady: (Intent?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _exportInProgress.value = true
            _exportProgressText.value = context.getString(R.string.writing_files)
            val intent = AudioExportManager.createShareTableIntent(context, export.withPresentFiles().entries)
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
    fun exportBackup(targetUri: Uri, content: BackupContent, onComplete: (BackupResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            _backupProgressText.value = context.getString(R.string.creating_backup)
            val result = BackupManager.exportBackupToUri(context, targetUri, content) { current, total ->
                _backupProgressText.value = context.getString(R.string.backup_progress, 100 * current / total)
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
            val result = BackupManager.restoreBackupFromUri(context, sourceUri) { bytes ->
                _backupProgressText.value = context.getString(R.string.restore_progress, SessionRecordingStore.formatSize(bytes))
            }
            if (!result.success) {
                ErrorLogger.log(
                    context = context,
                    errorType = "RESTORE_ERROR",
                    message = result.errorMessage ?: context.getString(R.string.backup_unreadable),
                    component = "BackupManager"
                )
            }
            if (result.success) {
                withContext(Dispatchers.Main) { reloadSettingsFromPrefs() }
                // A backup of a beta can have other settings for some nights
                nightCounter.update()
            }
            withContext(Dispatchers.Main) {
                _backupProgressText.value = null
                onComplete(result)
            }
        }
    }

    private fun reloadSettingsFromPrefs() {
        _detection.value = DetectionSettings.load(prefs)
        _tried.value = null
        _applied.value = null
        _pausesForMedia.value = MonitorControl.pausesForMedia(prefs)
        _recording.value = RecordingMode.load(prefs)
        _notifyOnSnore.value = prefs.getBoolean("notifyOnSnore", false)
        _themeMode.value = ThemeMode.valueOf(
            prefs.getString("themeMode", "SYSTEM") ?: "SYSTEM"
        )
        _historyView.value = loadHistoryView()
        _openDetails.value = loadOpenDetails()
        _dynamicColor.value = prefs.getBoolean("dynamicColor", true)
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
