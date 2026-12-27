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
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.aistudio.snoredetector.afkwd.BuildConfig
import com.aistudio.snoredetector.afkwd.MainActivity
import com.aistudio.snoredetector.afkwd.dsp.NearMissTracker
import com.aistudio.snoredetector.afkwd.dsp.NearMissCandidate
import com.aistudio.snoredetector.afkwd.data.NearMiss
import com.aistudio.snoredetector.afkwd.audio.AudioInputDevice
import com.aistudio.snoredetector.afkwd.audio.AudioInputManager
import com.aistudio.snoredetector.afkwd.audio.MediaPlaybackDetector
import com.aistudio.snoredetector.afkwd.audio.SessionRecorder
import com.aistudio.snoredetector.afkwd.data.AppDatabase
import com.aistudio.snoredetector.afkwd.data.ErrorLogger
import com.aistudio.snoredetector.afkwd.data.MonitoringSession
import com.aistudio.snoredetector.afkwd.data.SessionProgress
import com.aistudio.snoredetector.afkwd.data.SessionTracker
import com.aistudio.snoredetector.afkwd.data.SessionRecordingStore
import com.aistudio.snoredetector.afkwd.data.SnoreEvent
import com.aistudio.snoredetector.afkwd.data.SnoreRepository
import com.aistudio.snoredetector.afkwd.data.toSnapshot
import com.aistudio.snoredetector.afkwd.dsp.AmplitudePoint
import com.aistudio.snoredetector.afkwd.dsp.AnalysisResult
import com.aistudio.snoredetector.afkwd.dsp.DetectionConfig
import com.aistudio.snoredetector.afkwd.dsp.SnoreAnalyzer
import com.aistudio.snoredetector.afkwd.dsp.WavWriter
import kotlinx.coroutines.CancellationException
import com.aistudio.snoredetector.afkwd.schedule.ScheduleSettings
import com.aistudio.snoredetector.afkwd.schedule.ScheduleTime
import com.aistudio.snoredetector.afkwd.schedule.StopPlan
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
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground Service that continuously tracks breathing and snoring audio patterns in the background.
 * Optimized for up to 12 hours of offline operation.
 */
class SnoreDetectionService : Service() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Default + serviceJob)

    private var audioRecord: AudioRecord? = null
    private var acousticEchoCanceler: AcousticEchoCanceler? = null
    private var mediaPlaybackDetector: MediaPlaybackDetector? = null
    private val isRecording = AtomicBoolean(false)
    private var recordingJob: Job? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var repository: SnoreRepository
    private val snoreAnalyzer = SnoreAnalyzer()

    // Service parameters
    private var isSaveClipsEnabled: Boolean = true
    private var isNotifyOnSnoreEnabled: Boolean = false
    private var isFullSessionRecordingEnabled: Boolean = false
    private var selectedAudioInputId: Int = -1
    private var selectedAudioInputName: String = ""
    @Volatile private var currentConfig = DetectionConfig()
    @Volatile private var configs: Map<DetectionProfile, DetectionConfig> = emptyMap()
    private var startTimeMillis: Long = 0L
    private var watchdogJob: Job? = null
    @Volatile private var sessionRecorder: SessionRecorder? = null
    @Volatile private var recorderPausedAtMillis: Long = 0L
    @Volatile private var stopPlan: StopPlan? = null

    // The stored session spans capture restarts, so it belongs to the service, not the read loop
    private val sessionTracker = SessionTracker()
    @Volatile private var sessionId: Long? = null
    @Volatile private var resumedRowId: Long? = null
    private var resumedFromMillis: Long? = null
    private lateinit var sessionStore: RunningSessionStore
    @Volatile
    private var isSessionOpen = false

    // Set after a system restart until real audio arrives. Android 11+ can start a service from the
    // background without giving it the microphone, which would pass for a quiet night.
    @Volatile
    private var awaitingAudioAfterRestart = false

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

        /**
         * Whether a Bluetooth microphone should give up its communication route for now.
         *
         * Bluetooth Classic headsets cannot carry A2DP media while the SCO/HFP link that the
         * microphone needs is up, so holding the route can silence playback (issue #8). While
         * triggers are paused for media every captured sample is discarded anyway, so the route
         * costs the listener their audio and gives detection nothing. With the pause disabled the
         * microphone is in use and the route has to stay.
         */
        fun shouldYieldBluetoothRoute(
            isBluetoothTarget: Boolean,
            ignoreDuringMediaPlayback: Boolean,
            isMediaPlaying: Boolean
        ): Boolean = isBluetoothTarget && ignoreDuringMediaPlayback && isMediaPlaying

        /**
         * Suspends until [isStandingBy] has stayed false for [graceMillis].
         *
         * The grace period keeps the gap between two tracks from bringing the SCO link up and
         * interrupting the next track.
         */
        suspend fun awaitMediaStandbyEnd(
            pollMillis: Long = MEDIA_STANDBY_POLL_MS,
            graceMillis: Long = MEDIA_STANDBY_GRACE_MS,
            isStandingBy: () -> Boolean
        ) {
            var idleMillis = 0L
            while (idleMillis < graceMillis) {
                delay(pollMillis)
                idleMillis = if (isStandingBy()) 0L else idleMillis + pollMillis
            }
        }

        private const val MEDIA_STANDBY_POLL_MS = 350L
        private const val MEDIA_STANDBY_GRACE_MS = 5000L

        const val NOTIFICATION_ID = 54321
        private const val SAMPLE_RATE = 16000
        const val PREF_SAVE_NEAR_MISSES = "saveNearMisses"
        const val EVENT_NOTIFICATION_ID = 54322
        const val SAFETY_STOP_NOTIFICATION_ID = 54324
        const val CHANNEL_ID = "snore_detector_service_channel"
        const val STOPPED_NOTIFICATION_ID = 54323
        const val CHANNEL_EVENT_ID = "snore_detector_events_channel"

        // Duration of background operation limit: 12 Hours
        internal const val LIMIT_DURATION_MS = ScheduleTime.SAFETY_LIMIT_MS

        // ~10 seconds of 64 ms frames. Real microphones are never digitally silent for this long.
        private const val SILENT_RESTART_FRAME_LIMIT = 156

        // How much of a session can be lost if the process dies without a clean stop
        private const val SESSION_CHECKPOINT_MS = 60 * 1000L

        // Outlives the service: the final session update runs after onDestroy cancels serviceScope
        private val sessionCloseScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        // Singleton Flows for real-time Dashboard UI consumption
        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning = _isServiceRunning.asStateFlow()

        private val _sessionStartTime = MutableStateFlow(0L)
        val sessionStartTime = _sessionStartTime.asStateFlow()

        private val _sessionEventCount = MutableStateFlow(0)
        val sessionEventCount = _sessionEventCount.asStateFlow()

        private val _activeSessionId = MutableStateFlow<Long?>(null)
        val activeSessionId = _activeSessionId.asStateFlow()

        private val _liveAnalysis = MutableStateFlow<AnalysisResult?>(null)
        val liveAnalysis = _liveAnalysis.asStateFlow()

        private val _isCurrentlySnoring = MutableStateFlow(false)
        val isCurrentlySnoring = _isCurrentlySnoring.asStateFlow()

        private val _currentSessionData = MutableStateFlow<List<AmplitudePoint>>(emptyList())
        val currentSessionData = _currentSessionData.asStateFlow()

        private val _configuredInputDeviceName = MutableStateFlow(AudioInputDevice.PHONE_MIC.name)
        val configuredInputDeviceName = _configuredInputDeviceName.asStateFlow()

        private val _activeInputDeviceName = MutableStateFlow(AudioInputDevice.PHONE_MIC.name)
        val activeInputDeviceName = _activeInputDeviceName.asStateFlow()

        private val _isFallbackActive = MutableStateFlow(false)
        val isFallbackActive = _isFallbackActive.asStateFlow()

        private val _isMediaPlaying = MutableStateFlow(false)
        val isMediaPlaying = _isMediaPlaying.asStateFlow()

        private val _isDetectionSuspendedForMedia = MutableStateFlow(false)
        val isDetectionSuspendedForMedia = _isDetectionSuspendedForMedia.asStateFlow()

        private val _serviceError = MutableStateFlow<String?>(null)
        val serviceError = _serviceError.asStateFlow()

        /**
         * Helper command to easily stop the service externally.
         */
        const val ACTION_STOP_SERVICE = "com.example.service.ACTION_STOP_SERVICE"
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "Service created")
        
        // Initialize local Room repository
        val database = AppDatabase.getDatabase(applicationContext)
        repository = SnoreRepository(database.snoreDao(), database.errorLogDao(), database.sessionDao(), database.nearMissDao())
        sessionStore = RunningSessionStore(applicationContext)

        // Acquire WakeLock to hold CPU running continuously overnight
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SnoreDetector::WakeLock").apply {
            setReferenceCounted(false)
            acquire(LIMIT_DURATION_MS)
        }
        
        _isServiceRunning.value = true
        _serviceError.value = null
        startTimeMillis = System.currentTimeMillis()
        _sessionStartTime.value = startTimeMillis
        _sessionEventCount.value = 0

        // Initialize and start monitoring system media playback
        mediaPlaybackDetector = MediaPlaybackDetector(applicationContext) { isPlaying ->
            Log.d(TAG, "System media playback change observed: isPlaying=$isPlaying")
        }.also { detector ->
            detector.startMonitoring()
            serviceScope.launch {
                detector.isMediaPlaying.collect { isPlaying ->
                    _isMediaPlaying.value = isPlaying
                    val isSuspended = isPlaying && currentConfig.ignoreDuringMediaPlayback
                    _isDetectionSuspendedForMedia.value = isSuspended
                    if (isRecording.get()) {
                        if (isSuspended) {
                            updateNotification("Media playback active — Detection on standby")
                        } else if (!_isCurrentlySnoring.value) {
                            updateNotification("Monitoring bedroom acoustics dynamically...")
                        }
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            Log.d(TAG, "Stop command received via action")
            stopSelf()
            return START_NOT_STICKY
        }

        Log.d(TAG, "Service starting with onStartCommand")
        
        // Parse configurations passed from VM/UI
        intent?.let {
            isSaveClipsEnabled = it.getBooleanExtra("saveAudioClips", true)
            isNotifyOnSnoreEnabled = it.getBooleanExtra("notifyOnSnore", false)
            isFullSessionRecordingEnabled = it.getBooleanExtra("recordFullSession", false)
            selectedAudioInputId = it.getIntExtra("audioInputId", -1)
            selectedAudioInputName = it.getStringExtra("audioInputName") ?: ""
            
            configs = DetectionProfile.entries.associateWith { profile -> profile.readFrom(it) }
            // While recording, the microphone in use can differ from the selected one
            val routed = if (isRecording.get()) runCatching { audioRecord?.routedDevice }.getOrNull() else null
            useSettingsFor(
                routed ?: AudioInputManager.findMatchingDeviceInfo(this, selectedAudioInputId, selectedAudioInputName)
            )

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
                    if (plan.isSafetyLimit) {
                        sendSafetyStopNotification()
                    }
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
        startForeground(NOTIFICATION_ID, buildNotification("Ready to analyze..."))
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
                sessionStore.begin(now)
            }
            is SessionStart.Resume -> {
                val session = start.session
                if (!isInForeground) {
                    reportStoppedUnexpectedly(
                        MonitoringInterruptions.restartRefusedMessage(session.lastActiveAt),
                        session
                    )
                    return false
                }
                val message = MonitoringInterruptions.resumedMessage(session.lastActiveAt, now)
                MonitoringInterruptions.record(applicationContext, sessionStore, message, session)
                sessionStore.heartbeat(now)
                startTimeMillis = session.startedAt
                _sessionStartTime.value = session.startedAt
                resumedRowId = session.rowId
                resumedFromMillis = session.lastActiveAt
                awaitingAudioAfterRestart = true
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
        val end = interruptionEnd(session, now, LIMIT_DURATION_MS)
        val message = MonitoringInterruptions.gapMessage(session.lastActiveAt, end)
        MonitoringInterruptions.record(applicationContext, sessionStore, message, session)
    }

    private fun failForegroundStart() {
        val errorStr = "Android did not allow monitoring to start. Open the app and try again."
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
            .setContentTitle("Monitoring stopped unexpectedly")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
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

        recordingJob = serviceScope.launchCapture(resumingAfterMediaStandby = false)
    }

    /**
     * Queries the system rather than the collected flow, which lags behind when a session starts.
     */
    private fun isBluetoothRouteYieldedToMedia(isBluetoothTarget: Boolean): Boolean {
        val isMediaPlaying = mediaPlaybackDetector?.checkCurrentPlaybackState()?.isMediaPlaying ?: false
        return shouldYieldBluetoothRoute(isBluetoothTarget, currentConfig.ignoreDuringMediaPlayback, isMediaPlaying)
    }

    /**
     * Runs one capture pass. A Bluetooth pass that yields to media restarts as a child coroutine,
     * so cancelling [recordingJob] always reaches whichever pass is current.
     */
    private fun CoroutineScope.launchCapture(resumingAfterMediaStandby: Boolean): Job =
        launch(Dispatchers.Default) {
            val sampleRate = SAMPLE_RATE
            val channelConfig = AudioFormat.CHANNEL_IN_MONO
            val audioFormat = AudioFormat.ENCODING_PCM_16BIT

            val configuredName = if (selectedAudioInputName.isNotBlank()) selectedAudioInputName else AudioInputDevice.PHONE_MIC.name
            _configuredInputDeviceName.value = configuredName

            // Resolve target device to determine if Bluetooth communication routing is needed
            val targetDeviceInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                AudioInputManager.findMatchingDeviceInfo(this@SnoreDetectionService, selectedAudioInputId, selectedAudioInputName)
                    ?: AudioInputManager.getBuiltInMicrophoneDeviceInfo(this@SnoreDetectionService)
            } else null

            val isBluetoothTarget = targetDeviceInfo != null && AudioInputManager.isBluetoothType(targetDeviceInfo.type)
            useSettingsFor(targetDeviceInfo)

            // Stay off the Bluetooth link while media plays. Nothing is recorded here, the same state
            // as having no session, and the device is resolved again once the media has finished.
            if (isBluetoothRouteYieldedToMedia(isBluetoothTarget)) {
                ensureSessionStarted() // The night counts from here, even if it starts with an audiobook
                Log.i(TAG, "Media playing with triggers paused. Releasing Bluetooth communication routing until it stops.")
                AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)
                _isDetectionSuspendedForMedia.value = true
                _liveAnalysis.value = null
                updateNotification("Media playback active — Detection on standby")
                awaitMediaStandbyEnd { isBluetoothRouteYieldedToMedia(isBluetoothTarget) }
                launchCapture(resumingAfterMediaStandby = true)
                return@launch
            }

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
                val errorStr = "Hardware microphonic recording not supported"
                _serviceError.value = errorStr
                ErrorLogger.log(
                    context = applicationContext,
                    errorType = "AUDIO_BUFFER_ERROR",
                    message = errorStr,
                    component = "AudioRecord",
                    additionalDiagnostics = mapOf(
                        "SampleRate" to sampleRate.toString(),
                        "MinBufferSize" to minBufferSize.toString()
                    )
                )
                _isServiceRunning.value = false
                AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)
                stopSelf()
                return@launch
            }

            // Ensure buffer size is larger than processing window
            val finalBufferSize = (minBufferSize * 2).coerceAtLeast(4096)

            var record: AudioRecord? = null
            try {
                record = AudioRecord(
                    audioSource,
                    sampleRate,
                    channelConfig,
                    audioFormat,
                    finalBufferSize
                )
            } catch (e: SecurityException) {
                val errorStr = "Microphone record audio permissions not granted"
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
                ErrorLogger.log(
                    context = applicationContext,
                    errorType = "AUDIO_RECORD_INIT_ERROR",
                    message = "Primary AudioRecord initialization failed with source $audioSource: ${e.message}",
                    throwable = e,
                    component = "AudioRecord",
                    additionalDiagnostics = mapOf("AudioSource" to audioSource.toString())
                )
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
                        ErrorLogger.log(
                            context = applicationContext,
                            errorType = "AUDIO_RECORD_FALLBACK_ERROR",
                            message = "Fallback AudioRecord initialization with MIC source failed: ${e2.message}",
                            throwable = e2,
                            component = "AudioRecord"
                        )
                    }
                }
            }

            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                val errorStr = "Failed to initialize microphone hardware. Device might be busy."
                _serviceError.value = errorStr
                ErrorLogger.log(
                    context = applicationContext,
                    errorType = "AUDIO_HARDWARE_BUSY",
                    message = errorStr,
                    component = "AudioRecord",
                    additionalDiagnostics = mapOf(
                        "ConfiguredInput" to _configuredInputDeviceName.value,
                        "RecordState" to (record?.state?.toString() ?: "null")
                    )
                )
                try { record?.release() } catch (_: Exception) {}
                _isServiceRunning.value = false
                AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)
                stopSelf()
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
                        if (routed != null) useSettingsFor(routed)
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
                val errorStr = "Microphone is being locked by another application."
                _serviceError.value = errorStr
                ErrorLogger.log(
                    context = applicationContext,
                    errorType = "AUDIO_LOCK_ERROR",
                    message = errorStr,
                    throwable = e,
                    component = "AudioRecord"
                )
                try { record.release() } catch (_: Exception) {}
                audioRecord = null
                _isServiceRunning.value = false
                AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)
                stopSelf()
                return@launch
            }

            // Log verified routing diagnostics immediately after startRecording
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val preferred = record.preferredDevice
                val routed = record.routedDevice
                if (routed != null) useSettingsFor(routed)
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
            
            // Temporary timeline accumulation trackers
            var timelineTimer = 0L
            val accumulatedTimelinePoints = mutableListOf<AmplitudePoint>()
            if (resumingAfterMediaStandby) {
                accumulatedTimelinePoints.addAll(_currentSessionData.value)
            } else {
                _currentSessionData.value = emptyList() // clear previous session data
            }

            // Snore state machine variables
            var isSnoringActive = false
            var snoreStartTime = 0L
            var snoreLastDetectedTime = 0L
            var hasNotifiedForCurrentEvent = false
            val snoreAudioBuffer = mutableListOf<ShortArray>()
            
            // To compute average values of parameters over a single unified snoring incident:
            var snoreSumDb = 0.0f
            var snoreSumZcr = 0.0f
            var snoreSumBandEnergy = 0.0f
            var snoreSumLowFreqRatio = 0.0f
            var snoreMaxRms = 0.0f
            var snoreBlocksCount = 0

            // Pre-allocate reading buffer (N=1024 samples)
            val audioBuffer = ShortArray(1024)

            // Diagnostic logging counters for non-zero audio verification
            var diagnosticFrameCount = 0
            var consecutiveZeroFrames = 0
            var lastPlaybackPollMillis = 0L
            var lastSessionCheckpointMillis = System.currentTimeMillis()
            var yieldedToMedia = false
            val nearMissTracker = NearMissTracker()

            // One file per microphone. A Bluetooth pass that only made room for media continues the same
            // file: otherwise every podcast would push an older night out of the kept recordings.
            val continuedRecorder = sessionRecorder.takeIf { resumingAfterMediaStandby }
            continuedRecorder?.skip(System.currentTimeMillis() - recorderPausedAtMillis)
            val recorder = continuedRecorder ?: if (isFullSessionRecordingEnabled) {
                SessionRecorder(
                    directory = SessionRecordingStore.directory(applicationContext),
                    sampleRate = sampleRate,
                    onFailure = { message, cause ->
                        ErrorLogger.log(
                            context = applicationContext,
                            errorType = "SESSION_RECORDING_ERROR",
                            message = message,
                            throwable = cause,
                            component = "SessionRecorder"
                        )
                    }
                ).also { it.start() }
            } else null
            sessionRecorder = recorder

            try {
                ensureSessionStarted()

                while (isActive && isRecording.get()) {
                    val readResult = try {
                        record.read(audioBuffer, 0, audioBuffer.size)
                    } catch (e: Exception) {
                        Log.e(TAG, "Error reading audio buffer", e)
                        -1
                    }

                    if (!isRecording.get() || !isActive) break

                    if (readResult <= 0) {
                        delay(10)
                        continue
                    }

                    val currentMillis = System.currentTimeMillis()

                    // If media is currently marked as playing, periodically poll system playback state (every ~350ms)
                    // This provides a fallback to ensure immediate resumption if a player sleep timer or background stream finished
                    if (currentConfig.ignoreDuringMediaPlayback && _isMediaPlaying.value) {
                        if (currentMillis - lastPlaybackPollMillis >= 350L) {
                            lastPlaybackPollMillis = currentMillis
                            mediaPlaybackDetector?.checkCurrentPlaybackState()
                        }
                    }

                    // Inspect PCM samples for non-zero audio content
                    var maxAbsSample = 0
                    var hasNonZeroAudio = false
                    for (i in 0 until readResult) {
                        val abs = kotlin.math.abs(audioBuffer[i].toInt())
                        if (abs > maxAbsSample) maxAbsSample = abs
                        if (audioBuffer[i].toInt() != 0) hasNonZeroAudio = true
                    }

                    if (hasNonZeroAudio) {
                        consecutiveZeroFrames = 0
                        awaitingAudioAfterRestart = false
                    } else {
                        consecutiveZeroFrames++
                        if (awaitingAudioAfterRestart && consecutiveZeroFrames >= SILENT_RESTART_FRAME_LIMIT) {
                            reportStoppedUnexpectedly(
                                MonitoringInterruptions.silentRestartMessage(currentMillis),
                                sessionStore.activeSession()
                            )
                            _isServiceRunning.value = false
                            stopSelf()
                            break
                        }
                    }

                    val frameSamples = audioBuffer.copyOf(readResult)
                    recorder?.write(frameSamples)
                    
                    // Run signal processing algorithms
                    val result = snoreAnalyzer.analyze(frameSamples, currentConfig)

                    // Evaluate active media playback coexistence
                    val isMediaActive = currentConfig.ignoreDuringMediaPlayback && _isMediaPlaying.value
                    _isDetectionSuspendedForMedia.value = isMediaActive

                    // If media playback is active, prevent snoring triggers while keeping live decibel metering active
                    val effectiveIsSnoring = if (isMediaActive) false else result.isSnoring
                    val effectiveResult = if (isMediaActive) result.copy(isSnoring = false) else result

                    sessionTracker.onFrame(
                        durationMs = readResult * 1000.0 / sampleRate,
                        db = result.db,
                        isSnoring = effectiveIsSnoring,
                        isPaused = isMediaActive || !hasNonZeroAudio
                    )
                    if (currentMillis - lastSessionCheckpointMillis >= SESSION_CHECKPOINT_MS) {
                        lastSessionCheckpointMillis = currentMillis
                        launch { saveSessionProgress() }
                    }

                    // Post real-time analytics to dashboard flow
                    _liveAnalysis.value = effectiveResult

                    // If media suddenly became active while in the middle of accumulating a snore, safely reset state
                    if (isMediaActive && isSnoringActive) {
                        isSnoringActive = false
                        hasNotifiedForCurrentEvent = false
                        snoreAudioBuffer.clear()
                        _isCurrentlySnoring.value = false
                        updateNotification("Media playback active — Detection on standby")
                    }

                    if (isMediaActive && isBluetoothTarget) {
                        yieldedToMedia = true
                        break
                    }

                    // Diagnostic logging every ~5 seconds (~75 frames)
                    diagnosticFrameCount++
                    if (diagnosticFrameCount % 78 == 0) {
                        val routed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) record.routedDevice else null
                        val routedName = routed?.productName?.takeIf { it.isNotBlank() }?.toString()
                            ?: routed?.let { AudioInputManager.getDeviceTypeName(it.type) }
                            ?: _activeInputDeviceName.value
                        Log.i(
                            TAG,
                            """
                            |--- [Audio Stream Health Diagnostics] ---
                            | Configured: ${_configuredInputDeviceName.value}
                            | Active Routed: $routedName (type=${routed?.type ?: "N/A"})
                            | Audio Source: $audioSource, Samples Read: $readResult
                            | Max Amplitude: $maxAbsSample, RMS dB: ${String.format(Locale.US, "%.1f", result.db)}
                            | Non-Zero Audio: $hasNonZeroAudio (Zero streak: $consecutiveZeroFrames frames)
                            | Media Playing: ${_isMediaPlaying.value} (Detection Suspended: $isMediaActive)
                            | Snoring State: effectiveIsSnoring=$effectiveIsSnoring (raw=${result.isSnoring})
                            | AEC Active: ${acousticEchoCanceler?.enabled ?: false}
                            |------------------------------------------
                            """.trimMargin()
                        )
                    }

                    // Aggregate timelines mapping sample dB
                    if (currentMillis - timelineTimer >= 500L) {
                        timelineTimer = currentMillis
                        val point = AmplitudePoint(
                            dbValue = result.db,
                            isSnore = effectiveIsSnoring,
                            timestamp = currentMillis
                        )
                        accumulatedTimelinePoints.add(point)
                        if (accumulatedTimelinePoints.size > 25000) {
                            accumulatedTimelinePoints.removeAt(0)
                        }
                        _currentSessionData.value = ArrayList(accumulatedTimelinePoints)
                    }

                    if (isMediaActive || !isSaveNearMissesEnabled()) {
                        nearMissTracker.reset()
                    } else {
                        nearMissTracker.onFrame(currentMillis, frameSamples, result, currentConfig.minDurationSeconds)
                            ?.let { candidate -> launch { saveNearMiss(candidate) } }
                    }

                    // --- SNORE DETECTOR DEBOUNCE STATE MACHINE ---
                    if (effectiveIsSnoring) {
                            if (!isSnoringActive) {
                                isSnoringActive = true
                                snoreStartTime = currentMillis
                                hasNotifiedForCurrentEvent = false
                                snoreAudioBuffer.clear()
                                
                                snoreSumDb = 0.0f
                                snoreSumZcr = 0.0f
                                snoreSumBandEnergy = 0.0f
                                snoreSumLowFreqRatio = 0.0f
                                snoreMaxRms = 0.0f
                                snoreBlocksCount = 0
                                
                                _isCurrentlySnoring.value = true
                                updateNotification("Snoring audio detected in progress...")
                            }

                            // Trigger real-time notification immediately when continuous duration meets minDurationSeconds
                            if (!hasNotifiedForCurrentEvent) {
                                val activeDurationMs = currentMillis - snoreStartTime
                                val targetDurationMs = (currentConfig.minDurationSeconds * 1000L).toLong()
                                if (activeDurationMs >= targetDurationMs) {
                                    hasNotifiedForCurrentEvent = true
                                    if (isNotifyOnSnoreEnabled) {
                                        sendSnoreEventNotification()
                                    }
                                }
                            }

                            if (snoreAudioBuffer.size < 187) {
                                snoreAudioBuffer.add(frameSamples)
                            }

                            snoreSumDb += result.db
                            snoreSumZcr += result.zcr
                            snoreSumBandEnergy += result.bandEnergy
                            snoreSumLowFreqRatio += result.lowFreqEnergyRatio
                            snoreMaxRms = snoreMaxRms.coerceAtLeast(result.rms)
                            snoreBlocksCount++

                            snoreLastDetectedTime = currentMillis

                        } else {
                            if (isSnoringActive) {
                                val elapsedSilenceMs = currentMillis - snoreLastDetectedTime
                                
                                if (elapsedSilenceMs >= 2500L) {
                                    val durationSec = (snoreLastDetectedTime - snoreStartTime) / 1000.0
                                    
                                    if (durationSec >= currentConfig.minDurationSeconds && snoreBlocksCount > 0) {
                                        val avgDb = snoreSumDb / snoreBlocksCount
                                        val avgZcr = snoreSumZcr / snoreBlocksCount
                                        val avgBand = snoreSumBandEnergy / snoreBlocksCount
                                        val avgLowFreq = snoreSumLowFreqRatio / snoreBlocksCount

                                        var savedAudioPath: String? = null
                                        
                                        if (isSaveClipsEnabled && snoreAudioBuffer.isNotEmpty()) {
                                            try {
                                                val dir = File(applicationContext.filesDir, "snore_clips")
                                                if (!dir.exists()) dir.mkdirs()
                                                
                                                val clipFile = File(dir, "snore_${snoreStartTime}.wav")
                                                WavWriter.saveWavFile(clipFile, sampleRate, snoreAudioBuffer)
                                                savedAudioPath = clipFile.absolutePath
                                            } catch (e: Exception) {
                                                Log.e(TAG, "WAV write failed", e)
                                                ErrorLogger.log(
                                                    context = applicationContext,
                                                    errorType = "AUDIO_CLIP_SAVE_ERROR",
                                                    message = "Failed to save snore audio clip: ${e.message}",
                                                    throwable = e,
                                                    component = "WavWriter",
                                                    additionalDiagnostics = mapOf("ClipStartTime" to snoreStartTime.toString())
                                                )
                                            }
                                        }

                                        val event = SnoreEvent(
                                            timestamp = snoreStartTime,
                                            durationSeconds = durationSec,
                                            maxDb = avgDb,
                                            maxRms = snoreMaxRms,
                                            meanZcr = avgZcr,
                                            meanBandEnergy = avgBand,
                                            meanLowFreqRatio = avgLowFreq,
                                            audioFilePath = savedAudioPath,
                                            sessionId = sessionId
                                        )
                                        
                                        launch {
                                            val rowId = repository.insertEvent(event)
                                            Log.d(TAG, "SnoreEvent saved. DB Row ID: $rowId")
                                            _sessionEventCount.value = _sessionEventCount.value + 1
                                        }
                                    }

                                    isSnoringActive = false
                                    hasNotifiedForCurrentEvent = false
                                    snoreAudioBuffer.clear()
                                    _isCurrentlySnoring.value = false
                                    updateNotification("Monitoring bedroom acoustics dynamically...")
                                } else {
                                    if (snoreAudioBuffer.size < 187) {
                                        snoreAudioBuffer.add(frameSamples)
                                    }
                                }
                            }
                        }
                }
            } finally {
                // First: the suspending database insert below throws once this job is cancelled
                if (yieldedToMedia) recorderPausedAtMillis = System.currentTimeMillis() else recorder?.close()

                if (isSnoringActive && snoreBlocksCount > 0) {
                    val durationSec = (snoreLastDetectedTime - snoreStartTime) / 1000.0
                    if (durationSec >= currentConfig.minDurationSeconds) {
                        val avgDb = snoreSumDb / snoreBlocksCount
                        val avgZcr = snoreSumZcr / snoreBlocksCount
                        val avgBand = snoreSumBandEnergy / snoreBlocksCount
                        val avgLowFreq = snoreSumLowFreqRatio / snoreBlocksCount

                        var savedAudioPath: String? = null
                        if (isSaveClipsEnabled && snoreAudioBuffer.isNotEmpty()) {
                            try {
                                val dir = File(applicationContext.filesDir, "snore_clips")
                                if (!dir.exists()) dir.mkdirs()
                                val clipFile = File(dir, "snore_${snoreStartTime}.wav")
                                WavWriter.saveWavFile(clipFile, sampleRate, snoreAudioBuffer)
                                savedAudioPath = clipFile.absolutePath
                            } catch (e: Exception) {
                                Log.e(TAG, "WAV write failed", e)
                                ErrorLogger.log(
                                    context = applicationContext,
                                    errorType = "AUDIO_CLIP_SAVE_ERROR",
                                    message = "Failed to save final snore audio clip: ${e.message}",
                                    throwable = e,
                                    component = "WavWriter",
                                    additionalDiagnostics = mapOf("ClipStartTime" to snoreStartTime.toString())
                                )
                            }
                        }

                        val event = SnoreEvent(
                            timestamp = snoreStartTime,
                            durationSeconds = durationSec,
                            maxDb = avgDb,
                            maxRms = snoreMaxRms,
                            meanZcr = avgZcr,
                            meanBandEnergy = avgBand,
                            meanLowFreqRatio = avgLowFreq,
                            audioFilePath = savedAudioPath,
                            sessionId = sessionId
                        )
                        // A stop cancels this job, and a plain suspend call here would drop the event
                        withContext(NonCancellable) { repository.insertEvent(event) }
                        _sessionEventCount.value = _sessionEventCount.value + 1
                    }
                }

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
            }

            if (yieldedToMedia) {
                launchCapture(resumingAfterMediaStandby = true)
            }
        }

    /** Read on every use, so the switch in Settings works during a session. */
    private fun isSaveNearMissesEnabled(): Boolean =
        getSharedPreferences(MonitorControl.PREFS_NAME, Context.MODE_PRIVATE).getBoolean(PREF_SAVE_NEAR_MISSES, false)

    private suspend fun saveNearMiss(candidate: NearMissCandidate) {
        try {
            val path = if (isSaveClipsEnabled && candidate.frames.isNotEmpty()) {
                val dir = File(applicationContext.filesDir, "snore_clips").apply { mkdirs() }
                File(dir, "near_miss_${candidate.startMillis}.wav")
                    .also { WavWriter.saveWavFile(it, SAMPLE_RATE, candidate.frames) }
                    .absolutePath
            } else null
            repository.insertNearMiss(
                NearMiss(
                    timestamp = candidate.startMillis,
                    durationSeconds = candidate.durationSeconds,
                    meanDb = candidate.features.db,
                    meanZcr = candidate.features.zcr,
                    meanBandEnergy = candidate.features.bandEnergy,
                    meanLowFreqRatio = candidate.features.lowFreqRatio,
                    audioFilePath = path
                )
            )
        } catch (e: IOException) {
            ErrorLogger.log(
                context = applicationContext,
                errorType = "AUDIO_CLIP_SAVE_ERROR",
                message = "Failed to save a near miss: ${e.message}",
                throwable = e,
                component = "WavWriter"
            )
        }
    }

    private suspend fun ensureSessionStarted() {
        if (sessionId != null) return
        try {
            resumedRowId?.let { rowId ->
                resumedRowId = null
                // Null when the history was cleared in the meantime: then the rest gets a new row
                val row = repository.getSession(rowId) ?: return@let
                sessionTracker.restore(row.monitoredMinutes, row.backgroundDb)
                _sessionEventCount.value += row.snoreEventCount
                sessionId = rowId
                _activeSessionId.value = rowId
                return
            }
            val id = repository.startSession(
                MonitoringSession(
                    startTime = startTimeMillis,
                    endTime = System.currentTimeMillis(),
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
                message = "Failed to create monitoring session: ${e.message}",
                throwable = e,
                component = "SnoreDetectionService"
            )
        }
    }

    private suspend fun saveSessionProgress() {
        val id = sessionId ?: return
        try {
            repository.updateSession(
                id,
                SessionProgress(
                    endTime = System.currentTimeMillis(),
                    monitoredMinutes = sessionTracker.monitoredMinutes,
                    backgroundDb = sessionTracker.backgroundDb,
                    detectionSettings = currentConfig.toSnapshot()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save monitoring session", e)
            ErrorLogger.log(
                context = applicationContext,
                errorType = "SESSION_SAVE_ERROR",
                message = "Failed to save monitoring session: ${e.message}",
                throwable = e,
                component = "SnoreDetectionService"
            )
        }
    }

    /** Waits for [captureJob] so that the event flushed by its finally block is counted. */
    private fun closeSession(captureJob: Job?) {
        sessionCloseScope.launch {
            captureJob?.join()
            val id = sessionId ?: return@launch
            saveSessionProgress()
            _activeSessionId.compareAndSet(id, null)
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
        // A pass waiting for media to end has no read loop that could close it
        sessionRecorder?.close()
        sessionRecorder = null
    }

    private fun stopAudioCapture() {
        if (!isRecording.getAndSet(false)) return
        stopAudioCaptureInternal()
        AudioInputManager.disableBluetoothCommunicationRouting(applicationContext)
    }

    private fun updateNotification(contentText: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(contentText))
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

        val mainIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            1,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_EVENT_ID)
            .setContentTitle("Snoring Detected")
            .setContentText("A snoring incident was detected.")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .build()

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(EVENT_NOTIFICATION_ID, notification)
    }

    /**
     * Tells the user why the session ended. Stays silent on the low-importance channel: it is
     * information for the morning, not worth waking someone up for.
     */
    private fun sendSafetyStopNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "POST_NOTIFICATIONS permission not granted; skipping safety limit notification")
            return
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            3,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Snore Detector")
            .setContentText("Monitoring stopped after 12 hours (safety limit)")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .build()

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(SAFETY_STOP_NOTIFICATION_ID, notification)
    }

    private fun buildNotification(text: String): Notification {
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
            .setContentTitle("Snore Detector Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setContentIntent(mainPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Monitoring", stopPendingIntent)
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
                "Acoustics Monitoring Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Real-time snoring sound detection, FFT analysis, and offline persistence"
            }
            manager.createNotificationChannel(serviceChannel)

            // Real-Time Snoring Event Alerts Channel (High importance, forwardable to companion smartwatches)
            val eventChannel = NotificationChannel(
                CHANNEL_EVENT_ID,
                "Snoring Event Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Real-time notifications sent immediately when a snoring episode is confirmed"
                enableVibration(true)
            }
            manager.createNotificationChannel(eventChannel)
        }
    }

    /** Detects with the settings made for [device], the microphone that is recording or about to. */
    private fun useSettingsFor(device: AudioDeviceInfo?) {
        configs[DetectionProfile.of(device)]?.let { currentConfig = it }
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
        mediaPlaybackDetector?.stopMonitoring()
        mediaPlaybackDetector = null
        val captureJob = recordingJob
        stopAudioCapture()
        closeSession(captureJob)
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
        _isCurrentlySnoring.value = false
        _liveAnalysis.value = null
        _sessionStartTime.value = 0L
        _sessionEventCount.value = 0
        _isMediaPlaying.value = false
        _isDetectionSuspendedForMedia.value = false
        _configuredInputDeviceName.value = AudioInputDevice.DEFAULT_DEVICE.name
        _activeInputDeviceName.value = AudioInputDevice.DEFAULT_DEVICE.name
        _isFallbackActive.value = false
        super.onDestroy()
    }
}

