package com.aistudio.snoredetector.afkwd.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aistudio.snoredetector.afkwd.BuildConfig
import com.aistudio.snoredetector.afkwd.MainActivity
import com.aistudio.snoredetector.afkwd.R
import com.aistudio.snoredetector.afkwd.audio.AudioInputDevice
import com.aistudio.snoredetector.afkwd.audio.AudioInputManager
import com.aistudio.snoredetector.afkwd.audio.MicrophoneMemory
import com.aistudio.snoredetector.afkwd.audio.PauseDetector
import com.aistudio.snoredetector.afkwd.audio.SessionRecorder
import com.aistudio.snoredetector.afkwd.audio.TrainedEar
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.BackupManager
import com.aistudio.snoredetector.afkwd.data.ClipStorage
import com.aistudio.snoredetector.afkwd.data.EarModel
import com.aistudio.snoredetector.afkwd.data.EpisodeWriter
import com.aistudio.snoredetector.afkwd.data.ErrorLogger
import com.aistudio.snoredetector.afkwd.data.Gap
import com.aistudio.snoredetector.afkwd.data.LiveTrace
import com.aistudio.snoredetector.afkwd.data.LiveTraceRecorder
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.NightCounter
import com.aistudio.snoredetector.afkwd.data.RecordingMode
import com.aistudio.snoredetector.afkwd.data.SessionGap
import com.aistudio.snoredetector.afkwd.data.SessionProgress
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SessionTracker
import com.aistudio.snoredetector.afkwd.data.SnoreRepository
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.LiveReading
import com.aistudio.snoredetector.afkwd.dsp.MicrophoneHiss
import com.aistudio.snoredetector.afkwd.dsp.SnoreMonitor
import com.aistudio.snoredetector.afkwd.schedule.ScheduleSettings
import com.aistudio.snoredetector.afkwd.schedule.ScheduleTime
import com.aistudio.snoredetector.afkwd.schedule.StopPlan
import com.aistudio.snoredetector.afkwd.ui.pausedText
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the network does in the session that is going on. It is absent if it was not on this phone when the session began. */
enum class AiInSession { ABSENT, LISTENING, FAILED }

/**
 * Foreground Service that continuously tracks breathing and snoring audio patterns in the background.
 * Optimized for up to 12 hours of offline operation.
 */
class SnoreDetectionService : Service() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Default + serviceJob)

    private var audioRecord: AudioRecord? = null
    private var acousticEchoCanceler: AcousticEchoCanceler? = null
    private val pauses by lazy { PauseDetector(applicationContext) }
    private val isRecording = AtomicBoolean(false)
    private var recordingJob: Job? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var repository: SnoreRepository

    // Service parameters
    @Volatile private var recording = RecordingMode.EPISODES
    private var isNotifyOnSnoreEnabled: Boolean = false
    private var selectedAudioInputId: Int = -1
    private var selectedAudioInputName: String = ""
    @Volatile private var currentConfig = DetectionConfig()
    @Volatile private var pausesForMedia = true
    private var startTimeMillis: Long = 0L
    private var watchdogJob: Job? = null
    @Volatile private var sessionRecorder: SessionRecorder? = null

    /** Stays open for the whole session, because opening it takes a while. */
    @Volatile private var trainedEar: TrainedEar? = null

    /** Not after a crash that may be its fault. Then the night goes on with Classic alone. */
    @Volatile private var trustsNetwork = true
    @Volatile private var stopPlan: StopPlan? = null

    // The stored session spans capture restarts, so it belongs to the service, not the read loop
    private val sessionTracker = SessionTracker()
    private val liveTraceRecorder = LiveTraceRecorder()
    @Volatile private var sessionId: Long? = null
    @Volatile private var resumedRowId: Long? = null

    /** The process that was killed had listened until then. */
    @Volatile private var resumedUntilMillis: Long? = null
    private var resumedFromMillis: Long? = null
    private lateinit var sessionStore: RunningSessionStore
    @Volatile
    private var isSessionOpen = false

    // Set after a system restart until real audio arrives. Android 11+ can start a service from the
    // background without giving it the microphone, which would pass for a quiet night.
    @Volatile
    private var awaitingAudioAfterRestart = false

    /** Whether to tell the result afterwards. Not if the user is in the app, because it shows there. */
    private var endsByItself = false

    private var unexpectedErrors = 0
    @Volatile private var lastAudioNanos = 0L
    private var savedMillis = 0L

    /** When the microphone failed, until it delivers audio again. */
    @Volatile private var microphoneFailedAt: Long? = null

    companion object {
        private const val TAG = "SnoreService"

        /**
         * Picks the AudioRecord source for the target input.
         *
         * Bluetooth SCO microphones need VOICE_RECOGNITION to be routed reliably. All other inputs
         * use the raw MIC source, as in 1.0.0: VOICE_RECOGNITION applies device-specific gain and
         * voice tuning (often a low-frequency cut), which shifted dB readings by ~20 dB and
         * removed the low-frequency snoring energy the detector relies on (issues #9, #12).
         */
        fun selectAudioSource(isBluetoothTarget: Boolean): Int =
            if (isBluetoothTarget) MediaRecorder.AudioSource.VOICE_RECOGNITION else MediaRecorder.AudioSource.MIC

        /** How often to look whether there is a reason to pause, or still one. */
        @VisibleForTesting
        internal var pauseCheckMillis = 500L

        /** For so many checks, 5 seconds, a pause goes on after its end: music has short breaks between two songs. */
        private const val CALM_CHECKS = 10

        const val NOTIFICATION_ID = 54321
        private const val SAMPLE_RATE = 16000
        const val EVENT_NOTIFICATION_ID = 54322
        const val CHANNEL_ID = "snore_detector_service_channel"
        const val STOPPED_NOTIFICATION_ID = 54323
        const val CHANNEL_EVENT_ID = "snore_detector_events_channel"

        // Duration of background operation limit: 12 Hours
        internal const val LIMIT_DURATION_MS = ScheduleTime.SAFETY_LIMIT_MS

        // ~10 seconds of 64 ms frames. Real microphones are never digitally silent for this long.
        private const val SILENT_FRAME_LIMIT = 156

        // A quarter of a second. Then Android knows whether it gives the microphone to another app
        private const val SILENCED_FRAMES = 4

        private const val MAX_UNEXPECTED_ERRORS = 20

        /** After this long without any audio, the microphone is opened again. */
        @VisibleForTesting
        internal var noAudioLimitMillis = 10_000L

        /** Audio comes about 15 times a second. After this long, the read hangs. */
        private const val HANGING_MILLIS = 1_000L

        /** How long to wait before opening a failed microphone again. The last one is repeated all night. */
        private val RETRY_DELAYS_MS = longArrayOf(500, 2_000, 5_000, 15_000, 30_000)

        /** How long the loop can be held up without losing sound. */
        private const val BUFFER_SECONDS = 4

        // How much of a session can be lost if the process dies without a clean stop
        private const val SESSION_CHECKPOINT_MS = 60 * 1000L

        private val isSaveDue = AtomicBoolean(false)

        /** Somebody looks at the session that is going on in History, so it should not wait for the next checkpoint. */
        fun saveSoon() = isSaveDue.set(true)

        // Outlives the service: the final session update runs after onDestroy cancels serviceScope
        private val sessionCloseScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private const val MAX_RECORDER_WAIT_MILLIS = 5_000L

        // Singleton Flows for real-time Dashboard UI consumption
        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning = _isServiceRunning.asStateFlow()

        private val _sessionStartTime = MutableStateFlow(0L)
        val sessionStartTime = _sessionStartTime.asStateFlow()

        private val _sessionEventCount = MutableStateFlow(0)
        val sessionEventCount = _sessionEventCount.asStateFlow()

        private val _sessionSnoreCount = MutableStateFlow(0)
        val sessionSnoreCount = _sessionSnoreCount.asStateFlow()

        private val _activeSessionId = MutableStateFlow<Long?>(null)
        val activeSessionId = _activeSessionId.asStateFlow()

        private val _liveReading = MutableStateFlow<LiveReading?>(null)
        val liveReading = _liveReading.asStateFlow()

        private val _isCurrentlySnoring = MutableStateFlow(false)
        val isCurrentlySnoring = _isCurrentlySnoring.asStateFlow()

        private val _liveTrace = MutableStateFlow(LiveTrace())
        /** The last two minutes, renewed twice a second. */
        val liveTrace = _liveTrace.asStateFlow()

        private val _configuredInputDeviceName = MutableStateFlow(AudioInputDevice.PHONE_MIC.name)
        val configuredInputDeviceName = _configuredInputDeviceName.asStateFlow()

        private val _activeInputDeviceName = MutableStateFlow(AudioInputDevice.PHONE_MIC.name)
        val activeInputDeviceName = _activeInputDeviceName.asStateFlow()

        private val _isFallbackActive = MutableStateFlow(false)
        val isFallbackActive = _isFallbackActive.asStateFlow()

        private val _pausedFor = MutableStateFlow<Gap?>(null)
        /** Why the microphone is switched off at the moment: media, a call, or null. */
        val pausedFor = _pausedFor.asStateFlow()

        private val _monitoredSeconds = MutableStateFlow(0L)
        /** For how long the app has listened, the same as what the night will say. It stands still during a pause. */
        val monitoredSeconds = _monitoredSeconds.asStateFlow()

        private val _isMicrophoneSilent = MutableStateFlow(false)
        /** The microphone failed, or Android lets nothing but silence through. */
        val isMicrophoneSilent = _isMicrophoneSilent.asStateFlow()

        private val _aiInSession = MutableStateFlow(AiInSession.ABSENT)
        /** Whether the network listens along at the moment. Who judges is another matter, see "Who listens" in CONCEPT.md. */
        val aiInSession = _aiInSession.asStateFlow()

        private val _serviceError = MutableStateFlow<String?>(null)
        val serviceError = _serviceError.asStateFlow()

        /** When the audio just read was recorded. Tests replace it to play a night in seconds. */
        @VisibleForTesting
        internal var clock: () -> Long = System::currentTimeMillis

        /**
         * Helper command to easily stop the service externally.
         */
        const val ACTION_STOP_SERVICE = "com.aistudio.snoredetector.afkwd.action.STOP_SERVICE"
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service created")
        
        // Initialize local Room repository
        val database = AppDatabase.getDatabase(applicationContext)
        repository = SnoreRepository(
            database.snoreDao(), database.errorLogDao(), database.sessionDao(), database.traceDao()
        )
        sessionStore = RunningSessionStore(applicationContext)

        // Acquire WakeLock to hold CPU running continuously overnight
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SnoreDetector::WakeLock").apply {
            setReferenceCounted(false)
            acquire(LIMIT_DURATION_MS)
        }
        
        _isServiceRunning.value = true
        QuickStart.refreshTile(this)
        _liveTrace.value = LiveTrace()
        _serviceError.value = null
        startTimeMillis = clock()
        _sessionStartTime.value = startTimeMillis
        _sessionEventCount.value = 0
        _sessionSnoreCount.value = 0
        _monitoredSeconds.value = 0L
        savedMillis = startTimeMillis
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            Log.d(TAG, "Stop command received via action")
            endsByItself = true
            stopSelf()
            return START_NOT_STICKY
        }

        Log.d(TAG, "Service starting with onStartCommand")
        
        // Parse configurations passed from VM/UI
        intent?.let {
            recording = RecordingMode.readFrom(it)
            isNotifyOnSnoreEnabled = it.getBooleanExtra("notifyOnSnore", false)
            selectedAudioInputId = it.getIntExtra("audioInputId", -1)
            selectedAudioInputName = it.getStringExtra("audioInputName") ?: ""
            
            currentConfig = DetectionSettings.readFrom(it)
            pausesForMedia = it.getBooleanExtra(MonitorControl.PAUSE_FOR_MEDIA, true)

            // If audio capture is already running and the selected device configuration changed, restart capture with new hardware routing
            val newConfiguredName = if (selectedAudioInputName.isNotBlank()) selectedAudioInputName else AudioInputDevice.PHONE_MIC.name
            if (isRecording.get() && _configuredInputDeviceName.value != newConfiguredName) {
                Log.i(TAG, "Input device selection changed while recording (from \"${_configuredInputDeviceName.value}\" to \"$newConfiguredName\"). Re-routing audio capture...")
                stopAudioCapture()
            }
        }

        // Setup Foreground Notification Channel and start foreground
        createNotificationChannel()
        val isInForeground = enterForeground()

        if (!isSessionOpen && !openSession(flags, isInForeground)) {
            _isServiceRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        // Start real-time audio capturing & analysis
        startAudioCapture()

        // Every settings change while running arrives here too, so the plan always follows the settings
        updateStopPlan()
        startWatchdog()

        return START_REDELIVER_INTENT
    }

    /**
     * Recomputes when this session ends. After a system restart the time is seen from the moment the
     * old process died, so a stop time that passed in the gap ends the session now, not tomorrow.
     */
    private fun updateStopPlan() {
        val seenFrom = resumedFromMillis ?: System.currentTimeMillis()
        resumedFromMillis = null
        stopPlan = ScheduleTime.stopPlan(
            ScheduleSettings.load(applicationContext),
            startTimeMillis,
            seenFrom,
            TimeZone.getDefault()
        )
    }

    /** One loop per session: writes the heartbeat and stops the session when [stopPlan] is due. */
    private fun startWatchdog() {
        if (watchdogJob != null) return
        watchdogJob = serviceScope.launch {
            while (isActive) {
                val plan = stopPlan ?: break
                val now = System.currentTimeMillis()
                sessionStore.heartbeat(now)
                val remaining = plan.stopAtMillis - now
                if (remaining <= 0) {
                    Log.d(TAG, "Automatic stop reached (safety limit: ${plan.isSafetyLimit}).")
                    endsByItself = true
                    stopSelf()
                    break
                }
                // Wake at least every 30 seconds to pick up changed settings or a changed clock
                delay(remaining.coerceIn(1000L, 30000L))
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    /**
     * Apps may not enter the foreground from the background on Android 12+, and a microphone service
     * may not on Android 14+. Both apply to a system restart, where an unguarded call crashes the app.
     */
    private fun enterForeground(): Boolean = try {
        startForeground(NOTIFICATION_ID, buildNotification())
        true
    } catch (e: IllegalStateException) {
        Log.w(TAG, "Not allowed to enter the foreground", e)
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "Not allowed to enter the foreground", e)
        false
    }

    /**
     * Reconciles this start with whatever the previous process left behind.
     * @return false when this start must not capture audio.
     */
    private fun openSession(flags: Int, isInForeground: Boolean): Boolean {
        val now = System.currentTimeMillis()
        val isSystemRestart = flags and (START_FLAG_REDELIVERY or START_FLAG_RETRY) != 0

        when (val start = decideSessionStart(sessionStore.activeSession(), isSystemRestart, now, LIMIT_DURATION_MS)) {
            is SessionStart.Fresh -> {
                start.abandoned?.let { recordGap(it, now) }
                sessionStore.clear()
                if (!isInForeground) {
                    failForegroundStart()
                    return false
                }
                if (BackupManager.isRestoring.value) {
                    _serviceError.value = getString(R.string.start_after_restore)
                    return false
                }
                sessionStore.begin(now)
            }
            is SessionStart.Resume -> {
                val session = start.session
                if (!isInForeground) {
                    reportStoppedUnexpectedly(
                        MonitoringInterruptions.restartRefusedMessage(applicationContext, session.lastActiveAt),
                        session
                    )
                    return false
                }
                val message = MonitoringInterruptions.resumedMessage(applicationContext, session.lastActiveAt, now)
                MonitoringInterruptions.record(applicationContext, sessionStore, message, session)
                sessionStore.heartbeat(now)
                startTimeMillis = session.startedAt
                _sessionStartTime.value = session.startedAt
                resumedRowId = session.rowId
                resumedUntilMillis = session.lastActiveAt
                resumedFromMillis = session.lastActiveAt
                awaitingAudioAfterRestart = true
                trustsNetwork = !MonitoringInterruptions.wasNativeCrash(applicationContext)
            }
            is SessionStart.Refuse -> {
                start.expired?.let { recordGap(it, now) }
                sessionStore.clear()
                return false
            }
        }
        isSessionOpen = true
        return true
    }

    private fun recordGap(session: RunningSession, now: Long) {
        session.rowId?.let { id -> sessionCloseScope.launch { repository.extendSession(id, session.lastActiveAt) } }
        val end = interruptionEnd(session, now, LIMIT_DURATION_MS)
        val message = MonitoringInterruptions.gapMessage(applicationContext, session.lastActiveAt, end)
        MonitoringInterruptions.record(applicationContext, sessionStore, message, session)
    }

    private fun failForegroundStart() {
        val errorStr = getString(R.string.start_not_allowed)
        _serviceError.value = errorStr
        ErrorLogger.log(
            context = applicationContext,
            errorType = "FOREGROUND_START_ERROR",
            message = errorStr,
            component = "Service"
        )
    }

    /**
     * Ends the session for good. The notification is deliberately on the quiet service channel:
     * it should be there in the morning, not wake anyone up at the moment it happens.
     */
    private fun reportStoppedUnexpectedly(message: String, session: RunningSession?) {
        MonitoringInterruptions.record(applicationContext, sessionStore, message, session)
        sessionStore.clear()
        isSessionOpen = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "POST_NOTIFICATIONS permission not granted; skipping stopped notification")
            return
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.stopped_unexpectedly))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setSmallIcon(R.drawable.ic_notification)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(STOPPED_NOTIFICATION_ID, notification)
    }

    /**
     * Set up and start the AudioRecord mic-capturing loop on dispatch thread.
     */
    private fun startAudioCapture() {
        if (isRecording.getAndSet(true)) {
            Log.d(TAG, "Capture already active")
            return
        }

        recordingJob = serviceScope.launchCapture()
    }

    private fun pauseReason(): Gap? = pauses.reason(pausesForMedia)

    /**
     * Keeps the microphone off for as long as there is a reason, see CONCEPT.md. The reason can change:
     * a call comes in while music plays.
     */
    private suspend fun CoroutineScope.pause(first: Gap) {
        ensureSessionStarted() // The night counts from here, even if it starts with an audiobook
        // A classic Bluetooth headset can't play media while its microphone is in use (issue #8), and a call needs it too
        AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)
        _liveReading.value = null
        _isMicrophoneSilent.value = false
        microphoneFailedAt?.let(::reportRecovery)

        var reason: Gap? = first
        var calmChecks = 0
        while (true) {
            if (reason != null) {
                calmChecks = 0
                if (reason != _pausedFor.value) {
                    Log.i(TAG, "Paused: $reason")
                    _pausedFor.value = reason
                    sessionTracker.expectNoAudio(reason, clock())
                    updateNotification()
                }
            } else {
                // Whoever has just switched the pause off doesn't want to wait
                if (++calmChecks > CALM_CHECKS || !pausesForMedia) break
            }
            saveIfDue(clock())
            delay(pauseCheckMillis)
            reason = pauseReason()
        }
        Log.i(TAG, "The pause is over")
        _pausedFor.value = null
        updateNotification()
    }

    /**
     * Runs one capture pass. A pass that has to pause, or whose microphone fails, starts the next one as
     * a child coroutine, so cancelling [recordingJob] always reaches whichever pass is current.
     *
     * @param attempt how often in a row the microphone could not be used, or 0 for the first pass of a
     *     session. If that one can't open the microphone, there is no night to save. Every later one
     *     tries again and again: the night is not over yet.
     */
    private fun CoroutineScope.launchCapture(attempt: Int = 0): Job =
        launch(Dispatchers.Default) {
            val sampleRate = SAMPLE_RATE
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioFormat = AudioFormat.ENCODING_PCM_16BIT

            val configuredName = if (selectedAudioInputName.isNotBlank()) selectedAudioInputName else AudioInputDevice.PHONE_MIC.name
            _configuredInputDeviceName.value = configuredName

            pauseReason()?.let { reason ->
                pause(reason)
                launchCapture(attempt = maxOf(attempt, 1))
                return@launch
            }

            // Resolve target device to determine if Bluetooth communication routing is needed
            val targetDeviceInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                AudioInputManager.findMatchingDeviceInfo(this@SnoreDetectionService, selectedAudioInputId, selectedAudioInputName)
                    ?: AudioInputManager.getBuiltInMicrophoneDeviceInfo(this@SnoreDetectionService)
            } else null

            val isBluetoothTarget = targetDeviceInfo != null && AudioInputManager.isBluetoothType(targetDeviceInfo.type)

            // Setup or clear Bluetooth communication routing (SCO / communication device)
            if (isBluetoothTarget) {
                Log.i(TAG, "Target is Bluetooth input (\"${targetDeviceInfo?.productName}\"). Activating Bluetooth communication routing...")
                AudioInputManager.enableBluetoothCommunicationRouting(applicationContext, targetDeviceInfo)
            } else {
                Log.i(TAG, "Target is Non-Bluetooth input ($configuredName). Ensuring Bluetooth communication routing is cleared...")
                AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)
            }

            // Select AudioSource: VOICE_RECOGNITION for Bluetooth SCO microphones, MIC for built-in/USB/wired.
            // Falls back to MIC if VOICE_RECOGNITION is unsupported by custom hardware.
            val audioSource = selectAudioSource(isBluetoothTarget)

            val minBufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)
            if (minBufferSize == AudioRecord.ERROR || minBufferSize == AudioRecord.ERROR_BAD_VALUE) {
                val errorStr = getString(R.string.microphone_unsupported)
                if (attempt == 0) _serviceError.value = errorStr
                if (attempt <= 1) ErrorLogger.log(
                    context = applicationContext,
                    errorType = "AUDIO_BUFFER_ERROR",
                    message = errorStr,
                    component = "AudioRecord",
                    additionalDiagnostics = mapOf(
                        "SampleRate" to sampleRate.toString(),
                        "MinBufferSize" to minBufferSize.toString()
                    )
                )
                failOrRetry(attempt)
                return@launch
            }

            // Room for some seconds, so that nothing is lost while the phone is busy with something else
            val finalBufferSize = (minBufferSize * 2).coerceAtLeast(BUFFER_SECONDS * 2 * sampleRate)

            var record: AudioRecord? = null
            var openError: Exception? = null
            try {
                record = AudioRecord(
                    audioSource,
                    sampleRate,
                    channelConfig,
                    audioFormat,
                    finalBufferSize
                )
            } catch (e: SecurityException) {
                val errorStr = getString(R.string.microphone_not_allowed)
                _serviceError.value = errorStr
                ErrorLogger.log(
                    context = applicationContext,
                    errorType = "PERMISSION_DENIED",
                    message = errorStr,
                    throwable = e,
                    component = "Service"
                )
                _isServiceRunning.value = false
                AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)
                stopSelf()
                return@launch
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize AudioRecord with audioSource=$audioSource", e)
                openError = e
                // Fallback to standard MIC audio source if VOICE_RECOGNITION initialization fails
                if (audioSource != MediaRecorder.AudioSource.MIC) {
                    try {
                        record = AudioRecord(
                            MediaRecorder.AudioSource.MIC,
                            sampleRate,
                            channelConfig,
                            audioFormat,
                            finalBufferSize
                        )
                    } catch (e2: Exception) {
                        Log.e(TAG, "Failed fallback AudioRecord initialization", e2)
                        openError = e2
                    }
                }
            }

            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                val errorStr = getString(R.string.microphone_not_opened)
                if (attempt == 0) _serviceError.value = errorStr
                if (attempt <= 1) ErrorLogger.log(
                    context = applicationContext,
                    errorType = "AUDIO_HARDWARE_BUSY",
                    message = errorStr,
                    throwable = openError,
                    component = "AudioRecord",
                    additionalDiagnostics = mapOf(
                        "AudioSource" to audioSource.toString(),
                        "ConfiguredInput" to _configuredInputDeviceName.value,
                        "RecordState" to (record?.state?.toString() ?: "null")
                    )
                )
                try { record?.release() } catch (_: Exception) {}
                failOrRetry(attempt)
                return@launch
            }

            audioRecord = record

            // Attach AcousticEchoCanceler to prevent USB/speaker loopback bleed.
            // No NoiseSuppressor: it is tuned for speech and filters out steady low-frequency snoring.
            attachAudioEffects(record.audioSessionId)

            // Apply user's selected input device routing
            applyPreferredAudioDevice(record, selectedAudioInputId, selectedAudioInputName, targetDeviceInfo)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                try {
                    record.addOnRoutingChangedListener({ routedRecord ->
                        val currentRecord = routedRecord as? AudioRecord
                        val routed = currentRecord?.routedDevice
                        val eval = AudioInputManager.evaluateAudioRouting(
                            configuredId = selectedAudioInputId,
                            configuredName = selectedAudioInputName,
                            routedDevice = routed,
                            targetDevice = targetDeviceInfo
                        )
                        val addressStr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && routed != null) routed.address ?: "N/A" else "N/A"
                        Log.i(
                            TAG,
                            """
                            |=== AudioRecord OnRoutingChanged ===
                            | Configured input: ${eval.configuredDisplayName}
                            | Actual routed input: ${routed?.productName ?: "N/A"} (id=${routed?.id ?: "N/A"}, type=${routed?.type ?: "N/A"}, address=$addressStr)
                            | Active UI input: ${eval.activeDisplayName} (Fallback: ${eval.isFallback})
                            | AudioRecord State: ${currentRecord?.state}, RecordingState: ${currentRecord?.recordingState}
                            |===================================
                            """.trimMargin()
                        )
                        _configuredInputDeviceName.value = eval.configuredDisplayName
                        _activeInputDeviceName.value = eval.activeDisplayName
                        _isFallbackActive.value = eval.isFallback
                    }, null)
                } catch (e: Exception) {
                    Log.w(TAG, "RoutingChangedListener not supported: ${e.message}")
                }
            }

            try {
                record.startRecording()
            } catch (e: Exception) {
                val errorStr = getString(R.string.microphone_not_started)
                if (attempt == 0) _serviceError.value = errorStr
                if (attempt <= 1) ErrorLogger.log(
                    context = applicationContext,
                    errorType = "AUDIO_LOCK_ERROR",
                    message = errorStr,
                    throwable = e,
                    component = "AudioRecord"
                )
                try { record.release() } catch (_: Exception) {}
                audioRecord = null
                failOrRetry(attempt)
                return@launch
            }

            // Log verified routing diagnostics immediately after startRecording
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val preferred = record.preferredDevice
                val routed = record.routedDevice
                val eval = AudioInputManager.evaluateAudioRouting(
                    configuredId = selectedAudioInputId,
                    configuredName = selectedAudioInputName,
                    routedDevice = routed ?: preferred ?: targetDeviceInfo,
                    targetDevice = targetDeviceInfo
                )

                Log.i(
                    TAG,
                    """
                    |======================================================
                    | Recording Started - Audio Routing Diagnostics
                    | Configured input: ${eval.configuredDisplayName}
                    | Preferred device: ${preferred?.productName} (id=${preferred?.id ?: "null"})
                    | Actual routed device: ${routed?.productName} (id=${routed?.id ?: "pending"})
                    | Active UI Device Name: ${eval.activeDisplayName} (Fallback: ${eval.isFallback})
                    | AudioRecord State: ${record.state}, RecordingState: ${record.recordingState}
                    |======================================================
                    """.trimMargin()
                )
                _configuredInputDeviceName.value = eval.configuredDisplayName
                _activeInputDeviceName.value = eval.activeDisplayName
                _isFallbackActive.value = eval.isFallback
            }

            Log.d(TAG, "AudioRecord started successfully with audioSource=$audioSource")
            
            var liveTraceMillis = 0L
            var microphone = record.routedDevice ?: targetDeviceInfo
            val hiss = MicrophoneHiss(MicrophoneMemory.load(applicationContext, microphone))
            // It listens whoever is chosen, so that the choice can change later
            if (trainedEar == null && trustsNetwork) {
                trainedEar = EarModel(applicationContext).open(onFailure = { _aiInSession.value = AiInSession.FAILED })
                if (trainedEar != null) _aiInSession.value = AiInSession.LISTENING
            }
            val monitor = SnoreMonitor(currentConfig, recordsEpisodes = recording == RecordingMode.EPISODES, hiss, trainedEar)
            val writer = EpisodeWriter(applicationContext, repository, sessionCloseScope, startTimeMillis) { sessionId }
            var wasSnoring = false

            // Pre-allocate reading buffer (N=1024 samples)
            val audioBuffer = ShortArray(1024)

            // Diagnostic logging counters for non-zero audio verification
            var diagnosticFrameCount = 0
            var consecutiveZeroFrames = 0
            var silentSince = 0L
            var isSilent = false
            var isSilenced = false
            lastAudioNanos = System.nanoTime()
            var lastAudioMillis = clock()
            var hasMicrophoneFailed = false
            var failuresInARow = attempt
            var pauseCheckedMillis = 0L
            var isPausing = false

            // One recording per microphone. After a pause or a failure it goes on, or every podcast would push
            // an older night out of the kept recordings.
            var recorder = sessionRecorder.takeIf { attempt > 0 } ?: if (recording == RecordingMode.NIGHTS) startSessionRecorder() else null
            sessionRecorder = recorder

            var endPriority: () -> Unit = {}
            val watcher = launch { endHangingRead(record) }
            try {
                ensureSessionStarted()

                // Nothing in the loop suspends, so it stays on this thread
                endPriority = goFirst()
                while (isActive && isRecording.get()) {
                    val readResult = try {
                        record.read(audioBuffer, 0, audioBuffer.size)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error reading audio buffer", e)
                        -1
                    }

                    if (!isRecording.get() || !isActive) break

                    val currentMillis = clock()
                    // A call can also take the microphone away
                    if (readResult <= 0 || currentMillis - pauseCheckedMillis >= pauseCheckMillis) {
                        pauseCheckedMillis = currentMillis
                        isPausing = pauseReason() != null
                        if (isPausing) break
                        _monitoredSeconds.value = (currentMillis - startTimeMillis - sessionTracker.gaps(currentMillis).sumOf { it.millis }) / 1000
                    }

                    if (readResult <= 0) {
                        // A dead recorder never comes back by itself. Everything else gets a little time.
                        hasMicrophoneFailed = readResult == AudioRecord.ERROR_DEAD_OBJECT || millisWithoutAudio() > noAudioLimitMillis
                        if (hasMicrophoneFailed) {
                            Log.e(TAG, "The microphone stopped delivering audio (read result $readResult)")
                            break
                        }
                        Thread.sleep(10)
                        continue
                    }
                    lastAudioNanos = System.nanoTime()
                    lastAudioMillis = currentMillis
                    failuresInARow = 0
                    microphoneFailedAt?.let(::reportRecovery)

                    // Inspect PCM samples for non-zero audio content
                    var maxAbsSample = 0
                    var hasNonZeroAudio = false
                    for (i in 0 until readResult) {
                        val abs = kotlin.math.abs(audioBuffer[i].toInt())
                        if (abs > maxAbsSample) maxAbsSample = abs
                        if (audioBuffer[i].toInt() != 0) hasNonZeroAudio = true
                    }

                    if (hasNonZeroAudio) {
                        if (isSilent || isSilenced) monitor.restart()
                        isSilenced = false
                        consecutiveZeroFrames = 0
                        awaitingAudioAfterRestart = false
                        isSilent = false
                    } else {
                        if (consecutiveZeroFrames++ == 0) silentSince = currentMillis - readResult * 1000L / sampleRate
                        if (consecutiveZeroFrames == SILENCED_FRAMES) isSilenced = isSilencedByAndroid(record)
                        // Bluetooth headsets with noise reduction are digitally silent between sounds
                        if (consecutiveZeroFrames % SILENT_FRAME_LIMIT == 0) isSilent = !isBluetoothTarget || isSilencedByAndroid(record)
                        if (awaitingAudioAfterRestart && consecutiveZeroFrames >= SILENT_FRAME_LIMIT) {
                            reportStoppedUnexpectedly(
                                MonitoringInterruptions.silentRestartMessage(applicationContext, currentMillis),
                                sessionStore.activeSession()
                            )
                            _isServiceRunning.value = false
                            stopSelf()
                            break
                        }
                    }

                    // Can be switched on and off while monitoring
                    val recordsNight = recording == RecordingMode.NIGHTS
                    if (recordsNight != (recorder != null)) {
                        recorder?.close()
                        recorder = if (recordsNight) startSessionRecorder() else null
                        sessionRecorder = recorder
                    }
                    recorder?.write(audioBuffer.copyOf(readResult), currentMillis)

                    monitor.config = currentConfig
                    monitor.recordsEpisodes = recording == RecordingMode.EPISODES
                    _sessionSnoreCount.value += monitor.process(audioBuffer, readResult, currentMillis).size
                    val reading = monitor.reading
                    _liveReading.value = reading

                    if (_isMicrophoneSilent.value != isSilent) {
                        _isMicrophoneSilent.value = isSilent
                        updateNotification()
                    }
                    sessionTracker.onAudio(
                        durationMs = readResult * 1000.0 / sampleRate,
                        nowMillis = currentMillis,
                        roomDb = reading.roomDb,
                        silentSince = silentSince.takeIf { isSilent }
                    )
                    sessionTracker.onSounds(monitor.takeSounds(), monitor.config)

                    if (reading.isSnoring != wasSnoring) {
                        wasSnoring = reading.isSnoring
                        _isCurrentlySnoring.value = wasSnoring
                        updateNotification()
                    }

                    val updates = monitor.takeEpisodes()
                    for (update in updates) {
                        writer.save(update)
                        _sessionEventCount.value += (if (update.isNew) 1 else 0) - update.absorbed.size
                        if (update.isNew && isNotifyOnSnoreEnabled) sendSnoreEventNotification()
                    }
                    // Whatever ends the app, the sounds of an episode must be known, or it could not be counted again
                    if (updates.isNotEmpty()) launch { saveSessionProgress() }
                    if (saveIfDue(currentMillis)) MicrophoneMemory.save(applicationContext, microphone, hiss)

                    // Diagnostic logging every ~5 seconds (~75 frames)
                    diagnosticFrameCount++
                    if (diagnosticFrameCount % 78 == 0) {
                        val routed = record.routedDevice
                        if (routed != null && routed.id != microphone?.id) {
                            MicrophoneMemory.save(applicationContext, microphone, hiss)
                            microphone = routed
                            hiss.switchTo(MicrophoneMemory.load(applicationContext, routed))
                            monitor.restart()
                        }
                        val routedName = routed?.productName?.takeIf { it.isNotBlank() }?.toString()
                            ?: routed?.let { AudioInputManager.getDeviceTypeName(it.type) }
                            ?: _activeInputDeviceName.value
                        Log.d(
                            TAG,
                            "Audio: $routedName (type=${routed?.type ?: "N/A"}), source $audioSource, peak $maxAbsSample, " +
                                "level ${reading.db.toInt()} dB, room ${reading.roomDb.toInt()} dB, hiss ${hiss.level}, " +
                                "zero frames $consecutiveZeroFrames"
                        )
                    }

                    liveTraceRecorder.add(reading, currentMillis)
                    // Nobody watches for most of the night
                    if (currentMillis - liveTraceMillis >= 500L && _liveTrace.subscriptionCount.value > 0) {
                        liveTraceMillis = currentMillis
                        _liveTrace.value = liveTraceRecorder.snapshot(currentConfig)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Whatever it was, the night must go on. A mistake that comes again and again must show, though.
                if (++unexpectedErrors > MAX_UNEXPECTED_ERRORS) throw e
                hasMicrophoneFailed = true
                ErrorLogger.log(
                    context = applicationContext,
                    errorType = "CAPTURE_ERROR",
                    message = getString(R.string.listening_interrupted),
                    throwable = e,
                    component = "SnoreDetectionService"
                )
            } finally {
                endPriority()
                watcher.cancel()
                // First of all: a call may be waiting for the microphone
                releaseAudioEffects()
                try {
                    if (record.state == AudioRecord.STATE_INITIALIZED) {
                        record.stop()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error stopping AudioRecord in finally", e)
                }
                try {
                    record.release()
                } catch (e: Exception) {
                    Log.e(TAG, "Error releasing AudioRecord in finally", e)
                }
                if (audioRecord == record) {
                    audioRecord = null
                }
                Log.d(TAG, "Record thread loop finished & hardware released safely")

                // Before the suspending database insert below, which throws once this job is cancelled
                if (!isPausing && !hasMicrophoneFailed) recorder?.close()

                // A stop cancels this job, and a plain suspend call here would drop the last episode
                withContext(NonCancellable) {
                    monitor.takeEpisodes(all = true).forEach(writer::save)
                    sessionTracker.onSounds(monitor.takeSounds(), monitor.config)
                    writer.finish()
                }
                MicrophoneMemory.save(applicationContext, microphone, hiss)
                _isCurrentlySnoring.value = false
            }

            if (isPausing) launchCapture(attempt = 1)
            if (hasMicrophoneFailed) failOrRetry(failuresInARow + 1, since = lastAudioMillis)
        }

    private fun millisWithoutAudio(): Long = (System.nanoTime() - lastAudioNanos) / 1_000_000

    /**
     * Reading from the microphone can hang, for as long as a call lasts or for good. Then the loop can't
     * notice anything. Stopping the recorder ends the read, and the loop finds out what the matter is.
     */
    private suspend fun endHangingRead(record: AudioRecord) {
        do delay(pauseCheckMillis)
        while (millisWithoutAudio().let { it < HANGING_MILLIS || pauseReason() == null && it <= noAudioLimitMillis })
        Log.w(TAG, "The microphone hangs")
        try {
            record.stop()
        } catch (e: IllegalStateException) {
            Log.w(TAG, "It was already released", e)
        }
    }

    /** Lets this thread go first: sound that it does not fetch in time is lost. @return how to end that */
    private fun goFirst(): () -> Unit = try {
        val thread = Process.myTid()
        val usual = Process.getThreadPriority(thread)
        Process.setThreadPriority(thread, Process.THREAD_PRIORITY_AUDIO);
        { Process.setThreadPriority(thread, usual) }
    } catch (e: RuntimeException) {
        Log.w(TAG, "The microphone has no priority", e);
        {}
    }

    private fun startSessionRecorder() = SessionRecorder(
        directory = SessionRecordingStore.directory(applicationContext),
        onFailure = { message, cause ->
            ErrorLogger.log(
                context = applicationContext,
                errorType = "SESSION_RECORDING_ERROR",
                message = getString(message, SessionRecordingStore.formatSize(SessionRecordingStore.MIN_FREE_BYTES)),
                throwable = cause,
                component = "SessionRecorder"
            )
        }
    ).also { it.start() }

    /** Ends a session whose microphone could never be opened, and keeps trying in one that was running. */
    private fun CoroutineScope.failOrRetry(attempt: Int, since: Long = clock()) {
        AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)
        if (attempt == 0) {
            _isServiceRunning.value = false
            stopSelf()
            return
        }
        if (microphoneFailedAt == null) microphoneFailedAt = since
        sessionTracker.expectNoAudio(Gap.MICROPHONE, clock())
        _isMicrophoneSilent.value = true
        _liveReading.value = null
        updateNotification()
        launch {
            delay(RETRY_DELAYS_MS[minOf(attempt, RETRY_DELAYS_MS.size) - 1])
            launchCapture(attempt + 1)
        }
    }

    /** The microphone is not missing any more. The user should know that a part of the night is. */
    private fun reportRecovery(failedAt: Long) {
        microphoneFailedAt = null
        updateNotification()
        val now = clock()
        if (now - failedAt < SessionGap.SHORTEST_MILLIS) return
        MonitoringInterruptions.record(
            applicationContext, sessionStore, MonitoringInterruptions.microphoneMessage(applicationContext, failedAt, now), sessionStore.activeSession()
        )
    }

    /** Whether another app or the privacy setting keeps the microphone from us. Before Android 10 there is no telling. */
    private fun isSilencedByAndroid(record: AudioRecord): Boolean = try {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && record.activeRecordingConfiguration?.isClientSilenced == true
    } catch (e: RuntimeException) {
        // Seen while the audio system itself is in trouble
        Log.w(TAG, "Could not ask whether the microphone is silenced", e)
        false
    }

    private suspend fun ensureSessionStarted() {
        if (sessionId != null) return
        sessionTracker.start(startTimeMillis)
        try {
            resumedRowId?.let { rowId ->
                resumedUntilMillis?.let { repository.extendSession(rowId, it) }
                val row = repository.getSession(rowId)
                resumedRowId = null
                // The history was cleared in the meantime: then the rest gets a new row
                if (row == null) return@let
                sessionTracker.restore(row, repository.getTrace(rowId))
                _sessionEventCount.value += row.snoreEventCount
                _sessionSnoreCount.value += repository.countSnores(rowId)
                sessionId = rowId
                _activeSessionId.value = rowId
                return
            }
            val id = repository.startSession(
                MonitoringSession(
                    startTime = startTimeMillis,
                    endTime = clock(),
                    monitoredMinutes = 0.0,
                    appVersion = BuildConfig.VERSION_NAME,
                    detectionSettings = currentConfig.toSnapshot()
                )
            )
            sessionId = id
            _activeSessionId.value = id
            if (id != null && isSessionOpen) sessionStore.linkRow(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Losing the session summary must not stop the night's recording
            Log.e(TAG, "Failed to start monitoring session", e)
            ErrorLogger.log(
                context = applicationContext,
                errorType = "SESSION_SAVE_ERROR",
                message = getString(R.string.session_not_saved),
                throwable = e,
                component = "SnoreDetectionService"
            )
        }
    }

    /** Once a minute, and as soon as somebody looks at the session in History. @return whether it was time */
    private fun CoroutineScope.saveIfDue(now: Long): Boolean {
        if (now - savedMillis < SESSION_CHECKPOINT_MS && !isSaveDue.getAndSet(false)) return false
        savedMillis = now
        launch { saveSessionProgress() }
        return true
    }

    private suspend fun saveSessionProgress(now: Long = clock()) {
        val id = sessionId ?: return
        try {
            repository.updateSession(
                id,
                SessionProgress(
                    endTime = now,
                    gaps = sessionTracker.gaps(now),
                    backgroundDb = sessionTracker.backgroundDb,
                    detectionSettings = currentConfig.toSnapshot()
                )
            )
            sessionTracker.trace()?.let { repository.saveTrace(id, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save monitoring session", e)
            ErrorLogger.log(
                context = applicationContext,
                errorType = "SESSION_SAVE_ERROR",
                message = getString(R.string.session_not_saved),
                throwable = e,
                component = "SnoreDetectionService"
            )
        }
    }

    /**
     * Waits for [captureJob] so that the event flushed by its finally block is counted, and for the
     * [recorder], because the files must have their final names when the app shows the night.
     */
    private fun closeSession(captureJob: Job?, recorder: SessionRecorder?) {
        val tellsResult = endsByItself
        val stoppedAt = clock()
        val ear = trainedEar
        trainedEar = null
        sessionCloseScope.launch {
            captureJob?.join()
            ear?.close()
            recorder?.awaitFinished(MAX_RECORDER_WAIT_MILLIS)
            // Stopped before a resumed session could go on
            resumedRowId?.let { rowId -> resumedUntilMillis?.let { repository.extendSession(rowId, it) } }
            val id = sessionId ?: return@launch
            saveSessionProgress(stoppedAt)
            NightCounter(applicationContext).update(finished = id)
            _activeSessionId.compareAndSet(id, null)
            if (tellsResult) NightResult.notify(applicationContext, repository.getAllSessions(), isSafetyLimit = stopPlan?.isSafetyLimit == true)
            AppDatabase.getDatabase(applicationContext).let { ClipStorage(applicationContext, it.snoreDao(), it.sessionDao()) }.cleanUp()
        }
    }

    private fun attachAudioEffects(audioSessionId: Int) {
        releaseAudioEffects()
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                acousticEchoCanceler = AcousticEchoCanceler.create(audioSessionId)?.apply {
                    enabled = true
                }
                Log.i(TAG, "AcousticEchoCanceler enabled on audioSessionId $audioSessionId (success=${acousticEchoCanceler?.enabled})")
            } else {
                Log.d(TAG, "AcousticEchoCanceler is not supported on this device/HAL")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialize AcousticEchoCanceler on audioSessionId $audioSessionId: ${e.message}")
        }
    }

    private fun releaseAudioEffects() {
        try {
            acousticEchoCanceler?.apply {
                enabled = false
                release()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing AcousticEchoCanceler: ${e.message}")
        }
        acousticEchoCanceler = null
    }

    private fun stopAudioCaptureInternal() {
        releaseAudioEffects()
        try {
            audioRecord?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping AudioRecord in internal stop", e)
        }
        try {
            audioRecord?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing AudioRecord in internal stop", e)
        }
        audioRecord = null
        recordingJob?.cancel()
        recordingJob = null
        // During a pause, there is no read loop that could close it
        sessionRecorder?.close()
        sessionRecorder = null
    }

    private fun stopAudioCapture() {
        if (!isRecording.getAndSet(false)) return
        stopAudioCaptureInternal()
        AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)
    }

    private fun updateNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    /**
     * Send an immediate Android notification when a snoring incident is confirmed.
     * Delivered on a dedicated high-priority channel suitable for notification-forwarding tools (e.g. Gadgetbridge).
     */
    private fun sendSnoreEventNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                Log.w(TAG, "POST_NOTIFICATIONS permission not granted; skipping event notification")
                return
            }
        }

        val mainIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            1,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_EVENT_ID)
            .setContentTitle(getString(R.string.you_are_snoring))
            .setContentText(getString(R.string.new_episode))
            .setSmallIcon(R.drawable.ic_notification)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .build()

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(EVENT_NOTIFICATION_ID, notification)
    }

    private fun buildNotification(): Notification {
        val text = when {
            _isMicrophoneSilent.value -> R.string.no_microphone_sound
            _isCurrentlySnoring.value -> R.string.snoring
            else -> _pausedFor.value?.pausedText ?: R.string.listening
        }
        val stopIntent = Intent(this, SnoreDetectionService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val mainIntent = Intent(this, MainActivity::class.java)
        val mainPendingIntent = PendingIntent.getActivity(
            this, 0, mainIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(text))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(mainPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.stop), stopPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            // Foreground Service Channel (Low importance, persistent)
            val serviceChannel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_monitoring),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_monitoring_text)
            }
            manager.createNotificationChannel(serviceChannel)

            // Real-Time Snoring Event Alerts Channel (High importance, forwardable to companion smartwatches)
            val eventChannel = NotificationChannel(
                CHANNEL_EVENT_ID,
                getString(R.string.snore_alerts),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.channel_alerts_text)
                enableVibration(true)
            }
            manager.createNotificationChannel(eventChannel)
        }
    }

    /**
     * Apply preferred audio input device to AudioRecord without affecting media audio routing or audio focus.
     */
    private fun applyPreferredAudioDevice(
        record: AudioRecord,
        deviceId: Int,
        deviceName: String,
        resolvedTarget: AudioDeviceInfo? = null
    ): Boolean {
        val configuredName = if (deviceName.isNotBlank()) deviceName else AudioInputDevice.PHONE_MIC.name
        _configuredInputDeviceName.value = configuredName

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val targetDevice = resolvedTarget
                ?: AudioInputManager.findMatchingDeviceInfo(this, deviceId, deviceName)
                ?: AudioInputManager.getBuiltInMicrophoneDeviceInfo(this)

            if (targetDevice != null) {
                try {
                    val addressStr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) targetDevice.address ?: "N/A" else "N/A"
                    val setOk = record.setPreferredDevice(targetDevice)
                    val activePreferred = record.preferredDevice
                    val currentRouted = record.routedDevice

                    val eval = AudioInputManager.evaluateAudioRouting(
                        configuredId = deviceId,
                        configuredName = deviceName,
                        routedDevice = currentRouted ?: activePreferred ?: targetDevice,
                        targetDevice = targetDevice
                    )

                    val channelCountsStr = targetDevice.channelCounts.let { if (it.isEmpty()) "Standard/All" else it.joinToString(", ") }
                    val sampleRatesStr = targetDevice.sampleRates.let { if (it.isEmpty()) "Standard/Resampled" else it.joinToString(", ") { r -> "${r}Hz" } }
                    val encodingsStr = targetDevice.encodings.let { if (it.isEmpty()) "Standard/PCM16" else it.joinToString(", ") }

                    Log.i(
                        TAG,
                        """
                        |=== [Audio Input Device Inspection & Configuration] ===
                        |  * Configured input: ${eval.configuredDisplayName}
                        |  * Target Device ID: ${targetDevice.id}
                        |  * Target Type: ${targetDevice.type} (${AudioInputManager.getDeviceTypeName(targetDevice.type)})
                        |  * Target Product Name: "${targetDevice.productName}"
                        |  * Target Address: $addressStr
                        |  * Supported Channel Counts: [$channelCountsStr]
                        |  * Supported Sample Rates: [$sampleRatesStr]
                        |  * Supported Encodings: [$encodingsStr]
                        |  * Preferred Device Set Result: $setOk
                        |  * AudioRecord.getPreferredDevice(): "${activePreferred?.productName}" (id=${activePreferred?.id ?: "null"})
                        |  * AudioRecord.getRoutedDevice(): "${currentRouted?.productName}" (id=${currentRouted?.id ?: "pending"})
                        |  * AudioRecord.getState(): ${record.state} (STATE_INITIALIZED=${AudioRecord.STATE_INITIALIZED})
                        |  * AudioRecord.getRecordingState(): ${record.recordingState} (RECORDSTATE_RECORDING=${AudioRecord.RECORDSTATE_RECORDING})
                        |  * Active UI Device Name: ${eval.activeDisplayName} (Fallback: ${eval.isFallback})
                        |======================================================
                        """.trimMargin()
                    )

                    _configuredInputDeviceName.value = eval.configuredDisplayName
                    _activeInputDeviceName.value = eval.activeDisplayName
                    _isFallbackActive.value = eval.isFallback
                    return setOk
                } catch (e: Exception) {
                    Log.e(TAG, "Error setting preferred audio device to target", e)
                    val eval = AudioInputManager.evaluateAudioRouting(deviceId, deviceName, null)
                    _configuredInputDeviceName.value = eval.configuredDisplayName
                    _activeInputDeviceName.value = eval.activeDisplayName
                    _isFallbackActive.value = eval.isFallback
                    return false
                }
            } else {
                Log.w(TAG, "No valid AudioDeviceInfo found; keeping Phone Microphone")
                val eval = AudioInputManager.evaluateAudioRouting(deviceId, deviceName, null)
                _configuredInputDeviceName.value = eval.configuredDisplayName
                _activeInputDeviceName.value = eval.activeDisplayName
                _isFallbackActive.value = eval.isFallback
                return false
            }
        } else {
            val eval = AudioInputManager.evaluateAudioRouting(deviceId, deviceName, null)
            _configuredInputDeviceName.value = eval.configuredDisplayName
            _activeInputDeviceName.value = eval.activeDisplayName
            _isFallbackActive.value = eval.isFallback
            return false
        }
    }

    override fun onDestroy() {
        Log.d(TAG, "Service being destroyed")
        // Only a stop that reaches this point is a clean one: a killed process leaves the session behind.
        if (isSessionOpen) {
            sessionStore.clear()
            isSessionOpen = false
        }
        val captureJob = recordingJob
        val recorder = sessionRecorder
        stopAudioCapture()
        closeSession(captureJob, recorder)
        releaseAudioEffects()
        AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }

        serviceJob.cancel()
        
        // Release WakeLock safely
        try {
            wakeLock?.apply {
                if (isHeld) {
                    release()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing WakeLock", e)
        }
        wakeLock = null

        _isServiceRunning.value = false
        QuickStart.refreshTile(this)
        _isCurrentlySnoring.value = false
        _liveReading.value = null
        _sessionStartTime.value = 0L
        _sessionEventCount.value = 0
        _sessionSnoreCount.value = 0
        _monitoredSeconds.value = 0L
        _pausedFor.value = null
        _isMicrophoneSilent.value = false
        _aiInSession.value = AiInSession.ABSENT
        _configuredInputDeviceName.value = AudioInputDevice.DEFAULT_DEVICE.name
        _activeInputDeviceName.value = AudioInputDevice.DEFAULT_DEVICE.name
        _isFallbackActive.value = false
        super.onDestroy()
    }
}

