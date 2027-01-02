# System & Software Architecture Documentation (arc42 Aligned)

**Application:** Snore Detector for Android (FOSS / F-Droid Distribution)  
**Package:** `com.aistudio.snoredetector.afkwd`  
**Target Platform:** Android 7.0 (API Level 24) through Android 15 / 16 (API Level 36)

**Start here:** [`CONCEPT.md`](CONCEPT.md) defines on one page what a night, an episode, the settings and a recording are. This document says how that is built.

---

## 1. System Context

The application runs entirely on-device in a sandboxed, zero-telemetry environment. It interfaces directly with Android HAL audio endpoints (Internal Microphones, USB Audio interfaces, Bluetooth SCO/BLE peripherals) to capture, evaluate, and store acoustic sleep data.

### System Context Diagram

```mermaid
graph TD
    User([User / Sleeper])
    
    subgraph AndroidDevice ["Android Device Host Environment"]
        App["Snore Detector Application<br/>(com.aistudio.snoredetector.afkwd)"]
        OS["Android OS / Framework APIs<br/>(AudioManager, AudioRecord, Room SQLite)"]
        Mic["Microphone Hardware<br/>(Built-in Mic, USB Audio, BT Headset/Mask)"]
        Speaker["Media Playback Engines<br/>(Podcasts, Music Players, Audiobooks)"]
        Storage["Internal App Storage<br/>(Room DB, AAC recordings)"]
    end
    
    Companion(["Smartwatch / Gadgetbridge<br/>(Optional Bluetooth Peripheral)"])
    F_Droid["F-Droid / FOSS Repository<br/>(Distribution & Package Signing)"]
    
    User -->|Configures & Starts Session| App
    App -->|Requests Audio Stream| OS
    OS -->|Captures PCM 16kHz Audio| Mic
    Speaker -.->|Emits Playback Status| OS
    OS -.->|Media and calls| App
    App -->|Persists events & recordings| Storage
    App -->|Dispatches Snore Notifications| OS
    OS -.->|Mirrors Notifications| Companion
    F_Droid -.->|Delivers Standalone APK| User

    classDef boundary fill:#1E293B,stroke:#475569,stroke-width:2px,color:#F8FAFC;
    classDef component fill:#0F172A,stroke:#38BDF8,stroke-width:1.5px,color:#F8FAFC;
    classDef actor fill:#334155,stroke:#94A3B8,stroke-width:1.5px,color:#F8FAFC;
    class AndroidDevice boundary;
    class App,OS,Mic,Speaker,Storage component;
    class User,Companion,F_Droid actor;
```

**Context Characteristics:**
- **No Remote Backend / Cloud**: There is **no cloud server, analytics ingestion endpoint, or remote AI API**.
- **No Third-Party Tracker SDKs**: Relies strictly on standard Android Open Source Project (AOSP) APIs and Jetpack libraries.
- **Companion Notification Forwarding**: Compatible with Gadgetbridge for vibration feedback on connected smartwatches without proprietary companion apps.

---

## 2. Application Building Blocks (Decomposition View)

The application adheres to modern Android Architecture (MVVM + Foreground Service + Unidirectional Data Flow).

```mermaid
graph TB
    subgraph UI_Layer ["Presentation Layer (Jetpack Compose & Material 3)"]
        MainActivity["MainActivity<br/>(Compose Viewport & Permissions)"]
        DashboardTab["DashboardTab<br/>(Start/Stop, Live Level, Last Night)"]
        HistoryTab["HistoryTab<br/>(Night Charts, List, Analysis, Export)"]
        SettingsTab["SettingsTab<br/>(Detection Criteria & Hardware Selectors)"]
        GuideTab["GuideTab<br/>(First Steps, Detection, Troubleshooting)"]
        StatisticsTab["StatisticsTab<br/>(Nightly Score, Trend Chart, Period Comparison)"]
    end

    subgraph ViewModel_Layer ["State & Orchestration Layer"]
        SnoreViewModel["SnoreViewModel<br/>(StateFlows, SharedPreferences, Export IO)"]
    end

    subgraph Service_Layer ["Core Service & Audio Capture Engine"]
        Service["SnoreDetectionService<br/>(Foreground Service + WakeLock)"]
        InputMgr["AudioInputManager<br/>(HAL Enumeration & SCO/USB Routing)"]
        PauseDet["PauseDetector<br/>(Media and Calls)"]
    end

    subgraph DSP_Layer ["Digital Signal Processing (DSP) Engine"]
        Analyzer["SnoreMonitor<br/>(Room, Sounds, Three Criteria, Episodes)"]
        Ear["TrainedEar<br/>(Optional Neural Network, on Its Own Thread)"]
        FFTEngine["FFT<br/>(1024-point Radix-2 Cooley-Tukey)"]
        WavOut["SoundFile<br/>(AAC, or WAV without an encoder)"]
    end

    subgraph Data_Layer ["Data Persistence & Storage Layer"]
        Repo["SnoreRepository<br/>(Data Coordination & Logging Facade)"]
        RoomDB["AppDatabase (Room SQLite v11)"]
        SnoreDao["SnoreDao<br/>(snore_events CRUD)"]
        ErrorLogDao["ErrorLogDao<br/>(system_error_logs CRUD)"]
        SessionDao["SessionDao / TraceDao<br/>(monitoring_sessions, session_traces)"]
        DiskFiles["Recordings<br/>(noBackupFilesDir/session_recordings/)"]
        Model["EarModel<br/>(noBackupFilesDir/model/, Chosen by the User)"]
        ExportMgr["AudioExportManager<br/>(Storage Access Framework & ZipOutputStream)"]
    end

    MainActivity --> DashboardTab & HistoryTab & StatisticsTab & SettingsTab & GuideTab
    DashboardTab & HistoryTab & StatisticsTab & SettingsTab & GuideTab --> SnoreViewModel
    SnoreViewModel --> Repo
    SnoreViewModel -.->|Observes Singletons| Service
    Service --> InputMgr
    Service --> PauseDet
    Service --> Analyzer
    Analyzer --> FFTEngine
    Analyzer -.-> Ear
    Ear --> Model
    Service --> WavOut
    WavOut --> DiskFiles
    Service --> Repo
    Repo --> SnoreDao & ErrorLogDao & SessionDao
    SnoreDao & ErrorLogDao & SessionDao --> RoomDB
    SnoreViewModel --> ExportMgr
    ExportMgr --> DiskFiles & RoomDB

    classDef ui fill:#1e1b4b,stroke:#818cf8,color:#ffffff;
    classDef vm fill:#0f172a,stroke:#38bdf8,color:#ffffff;
    classDef srv fill:#14532d,stroke:#4ade80,color:#ffffff;
    classDef dsp fill:#701a75,stroke:#f472b6,color:#ffffff;
    classDef data fill:#312e81,stroke:#a5b4fc,color:#ffffff;
    
    class MainActivity,DashboardTab,HistoryTab,StatisticsTab,SettingsTab,GuideTab ui;
    class SnoreViewModel vm;
    class Service,InputMgr,PauseDet srv;
    class Analyzer,FFTEngine,WavOut,Ear dsp;
    class Repo,RoomDB,SnoreDao,ErrorLogDao,SessionDao,DiskFiles,ExportMgr,Model data;
```

### Component Responsibilities & Interfaces

| Component | Technology | Primary Responsibility | Important Interfaces |
| :--- | :--- | :--- | :--- |
| **`MainActivity`** | Compose / AndroidX | Single-activity container, dynamic permission orchestrator (`RECORD_AUDIO`, `POST_NOTIFICATIONS`, `BLUETOOTH_CONNECT`). There is one window (`singleTask`), because a second one would show old settings. It pauses playback when the app is left or another tab is chosen, and keeps the screen on while something plays. | Compose UI hierarchy, `ActivityResultContracts` |
| **`SnoreViewModel`** | ViewModel / Coroutines | Exposes UI state, manages `SharedPreferences` persistence for the detection criteria, coordinates SAF export intents. | `StateFlow`, `viewModelScope`, `SnoreRepository` |
| **`SnoreDetectionService`** | Foreground Service | Maintains `AudioRecord` read loop, orchestrates WakeLock, controls notification channel, passes the sound to `SnoreMonitor` and what it finds to `EpisodeWriter`. | `AudioRecord.read()`, `NotificationManager` |
| **`RunningSession`** | SharedPreferences | Persists the running session with a 30 s heartbeat so a killed process leaves evidence. A system restart resumes the session, continuing its `monitoring_sessions` row, or reports it; gaps go to the dashboard and to `error_logs` as `MONITORING_INTERRUPTED`. | `decideSessionStart()`, `MonitoringInterruptions` |
| **`ScheduleAlarms` / `ScheduleReceiver`** | AlarmManager | Schedules the start reminder notification and restores it after reboot, update, and clock or time zone changes. | `setExactAndAllowWhileIdle()`, `BroadcastReceiver` |
| **`ScheduleTime`** | Pure Kotlin | Calculates the next reminder and when a session has to stop, across midnight and daylight saving. | `nextStartMillis()`, `stopPlan()` |
| **`MonitorControl`** / **`MonitorControlActivity`** | Activity / SharedPreferences | Builds the service start intent from saved settings for the UI and automation apps. The invisible exported activity accepts start and stop actions once the user opts in. | `ACTION_START_MONITORING`, `ACTION_STOP_MONITORING` |
| **`AudioInputManager`** | Android HAL API | Probes physical microphone endpoints, initiates Bluetooth SCO / `setCommunicationDevice`, handles fallback to built-in mic. | `AudioManager.getDevices()`, `AudioDeviceInfo` |
| **`PauseDetector`** | Android Audio API | Says whether the app has to pause, and why: for a call (audio mode, also of other apps) or for media (`isMusicActive()` and the active players). The service asks it twice a second. It needs no permission. | `AudioManager.getMode()`, `activePlaybackConfigurations` |
| **`SetupCheckController`** | Coroutines | Runs the 40-second setup test from Settings over its own short `AudioRecord` (same input routing and audio source as the service), never alongside monitoring, and releases the microphone on every exit path. | `start()`, `stopThen()`, `SetupCheckAudioSource` |
| **`SetupCheckAccumulator`** | Pure Kotlin | Runs a setup check through `SnoreMonitor`. Its sounds are kept as a `SetupCheck`, which says what any settings make of them, how loud the room was and, if one criterion stood in the way, which settings fit. | `add()`, `SetupCheck.report(config)` |
| **`SnoreMonitor`** | Pure Kotlin | Listens to a running session: the sounds, their episodes, and the sound that an episode is recorded with, piece by piece. | `process()`, `takeEpisodes()`, `takeSounds()` |
| **`findEpisodes`** | Pure Kotlin | The only place that knows what an episode is, for a running night as well as for one that is over. See [Episodes](#episodes). | `List<HeardSound>.findEpisodes(config)` |
| **`NightCounter`** | Coroutines / Room | Counts nights with the settings in use, so that all of them come from one place. See [One set of settings](#one-set-of-settings). | `update()` |
| **`TriedSettingsBar`** | Compose | What the settings that are tried find in a night, with "Apply" and "Reset". The same at the bottom of Settings and of the analysis. | `SnoreViewModel.tried`, `applyTried()`, `undoApply()` |
| **`SeriesCounter` / `SnoreLikeness`** | Pure Kotlin | The values of a sound that don't depend on any setting: how many similar ones follow each other, and how much it is like a snore. | `add()`, `deductions()` |
| **`Listener` / `Opinion`** | Pure Kotlin | Who judges the likeness and the repetition of a sound, and how two opinions become one. See [Who listens](#who-listens). | `Listener.judge()`, `List<HeardSound>.inARow()` |
| **`EarWindows` / `Yamnet`** | Pure Kotlin | Cut a sound into what the network can listen to, always at the same level, and turn its 521 scores into a likeness and sometimes a word. | `cut()`, `hearing()` |
| **`TrainedEar` / `LiteNetwork`** | LiteRT | Runs the network on a thread of its own with the lowest priority. If it fails or can't keep up, there is no answer, and Classic goes on alone. | `Ear.listen()`, `Network.scores()` |
| **`EarModel` / `EarController`** | SAF / SharedPreferences | The file with the network: checks the one that the user has chosen by its SHA-256, tries it out, and knows how long this phone needs. | `install()`, `open()`, `EarState` |
| **`FirstStart` / `Details`** | SharedPreferences | What a new installation begins with, and the places whose details are open. Nothing is stored about them for whoever updates from 2.0, and then they are open. See "What is shown first" in [CONCEPT.md](CONCEPT.md). | `prepare()`, `isOpen()` |
| **`OldNights` / `OldNightsJob`** | JobScheduler / MediaCodec | Let the network listen to nights that were recorded as a whole before it was there, while the phone is charging, and count how many it has heard, can still listen to or has to leave to Classic. | `find()`, `listenTo()`, `survey()` |
| **`NightPart` / `NightOrigin`** | Pure Kotlin / Compose | Who judged each session of a night, and what was recorded of it. The first comes from the session, the second from the files that are there, so it is still true after recordings were deleted or restored. | `HistoryNight.parts`, `recordingOf()` |
| **`SoundSplitter` / `RoomBackground`** | Pure Kotlin | Follow the background of the room and cut the stream into single sounds with their measurements. | `onSound(Sound)` |
| **`MicrophoneHiss` / `MicrophoneMemory`** | Pure Kotlin / SharedPreferences | Find out how sensitive a microphone is from its own hiss, and remember it. Only for the dB shown. | `update()`, `correction` |
| **`SpectrumAnalyzer` / `Bands`** | Pure Kotlin | Power in 19 frequency bands and clearness of a voice pitch, every 32 ms. | `analyze()`, `pitchClarity()` |
| **`RecordingMode`** | SharedPreferences | What is recorded: only episodes, whole nights or nothing. Only one at a time. A new installation starts with whole nights, kept for a week. | `load()`, `saveTo()`, `putInto(intent)` |
| **`EpisodeWriter`** | Coroutines / Room | Stores the episodes of a running session on its own thread and lets their recordings grow. An episode is stored with its first confirmed snore and again every 15 seconds while it goes on. | `save()`, `finish()` |
| **`FFT`** | In-place Algorithm | Cooley-Tukey Radix-2 Fast Fourier Transform computing discrete frequency magnitudes across 512 frequency bins. | `fft(real[], imag[])` |
| **`SoundFile`** | MediaCodec | A recording that grows and can always be played, also after a crash: AAC at 32 kbit/s in ADTS blocks of 64 ms, which can be cut and joined anywhere. If Android takes the encoder away, it asks for another one. While there is none it writes WAV, and joining compresses that later. | `create()`, `write()`, `join()` |
| **`Volume`** | Pure Kotlin | How much every block of a recording is raised so that people can hear it well. The recording itself is never changed. See [Recordings](#recordings). | `plan()` |
| **`AppDatabase` / `SnoreDao`** | Room / SQLite v11 | Local offline database storing snoring episodes with their values and diagnostic error logs. | Room `@Dao`, `Flow<List<SnoreEvent>>` |
| **`SessionDao` / `SessionTracker`** | Room / Pure Kotlin | Persist one row per monitoring run, inserted at capture start and refreshed every 60 s, or every 5 s while History is on the screen. After an unclean end, the last heartbeat (every 30 s) tells how long it lasted. The tracker notes exactly when the app did not listen and why, measures the background level, and collects every sound for the trace of the session. | `refreshSession()`, `onAudio()`, `onSounds()` |
| **`NightEntry` / `HistoryNight` / `historyRows`** | Pure Kotlin | Divide a night into snoring, time without it and time in which the app did not listen, group sessions into nights, and turn them into the rows that History shows for a filter. See [Every second counts once](#every-second-counts-once). | `NightEntry.of()`, `History.of()` |
| **`NightAnalysis` / `CriteriaChart`** | Compose | Every sound of a night with its values, in one panel per criterion, also used live on the dashboard. The values don't depend on the settings, so other settings can be tried on a stored night without its audio, each with a slider right below its panel. | `NightTrace.with()`, `CriterionPanel()` |
| **`ChartSelection` / `SelectionBox`** | Compose | What is selected in a chart, always what the play line stands at: a section in the night chart, a sound in the analysis. There is no second state to keep in step. The box below the chart says what it is, plays it and leads to the next one. | `playOrPause()`, `skip()` |
| **`MarkedPart`** | Compose | What lies between two borders that the user has set in a chart. `VisiblePart` keeps them, so they are the same in every chart of a night and stay when the phone is turned. Everything that can be done with a section can be done with it, because both are a `NightPiece`. | `VisiblePart.mark()`, `moveBorder()` |
| **`Note`** | Room | What the user wrote about a time. It is shown at the entry that has most of that time, so it survives other settings. | `entryOf()`, `commonLabels()` |
| **`Heard` / `QuietTime`** | Pure Kotlin | What there was in time without snoring: what the network recognized, or why most sounds did not count. `NightCounter` stores it with the session, so that the list can show and find it without reading the sounds of every night. | `heardIn()` |
| **`NightChart` / `NightChartState`** | Compose | A night as one chart, see [`CONCEPT.md`](CONCEPT.md#the-chart). `NightLevels` has the loudest sound of every bar. `NightDetails` puts the chart, the selected section and its actions together. | `NightDetails()`, `nightPicture()` |
| **`NightCharts` / `NightList`** | Compose | The two views of History. Both show `HistoryNight`s with the same header, and what is open in one is open in the other. The list alone has filters, autoplay and the selection of several entries. The newest is at the top. After another tab, both are where they were, unless something newer was measured. | `HistoryView`, `historyRows()` |
| **`VisiblePart` / `NightOverview`** | Compose | Which part of a night the charts show, from all of it to 20 seconds, and the small chart of the whole night that leads to any other part. `ChartWindow` lets it go along with the play line. | `zoomTo()`, `move()`, `center()` |
| **`LiveTraceRecorder`** | Pure Kotlin | Keeps the level and the sounds of the last two minutes for the dashboard. | `snapshot()` |
| **`TraceCodec` / `TraceDao`** | Pure Kotlin / Room | Pack all sounds of a session into ten bytes each, so a night takes well under 100 KB: what was measured, what Classic and the network say about it, what speaks most against a snore and why it doesn't count. | `encode()`, `decode()` |
| **`RoomCurve`** | Pure Kotlin | How loud the room was in the course of a night, from the level that a trace has for every minute. It is the ground of every chart of the loudness, and a night takes from it how loud the room was and when faint snores can be missing. | `at()`, `usual`, `loud` |
| **`SessionRecordingStore`** | Files | Where recordings are. Each belongs to a time, not to an episode. | `list()`, `cutOut()` |
| **`Eraser`** | Room / Files | Deletes what the user no longer wants (`ToDelete`), in every place where it was stored: the sounds in the trace, the episodes, the time and the recordings. See [Deleting](CONCEPT.md#deleting). | `delete()` |
| **`ClipStorage`** | Coroutines / Room | Deletes recordings of episodes and whole nights that are older than the user wants to keep them. Entries stay. | `deleteOld()`, `deleteOrphans()` |
| **`QuickStart` / `NightResult`** | TileService / Notification | Tile and icon shortcut that start monitoring, and a silent notification with the result when it stopped by itself. | `MonitorTileService`, `notify()` |
| **`SnoreScore` / `NightStats`** | Pure Kotlin | Fixed, documented 0–100 score: percent of the night spent snoring, times 0.5 (faint) to 1.5 (very loud). Decides which sessions are one night, see [Nights](#nights); moving average, period comparison, updates of the app. Derived from stored sessions on read, so the score is not stored. | `calculate()`, `groupIntoNights()`, `summarize()` |
| **`AudioExportManager`**| Java Zip / SAF | Writes a `HistoryExport` as ZIP or CSV via `DocumentUri`: every entry that is ticked in History (`Selection`), or all episodes. An entry is a row in the table, and a sound file if it was recorded. Time without snoring has 0 snores and `No snoring` as its intensity, and `_NoSnoring` in the name of its file. | `History.toExport()`, `ZipOutputStream`, `FileProvider` |
| **`BackupManager`** | Java Zip / SAF / Room | Writes and restores full backups: a ZIP with a database snapshot, the recordings that the user chose (`BackupContent`: none, those of all episodes, cut out of the recording of the night if there is one, or everything including whole nights) and a `backup.json` manifest with the settings. Restore validates the file and migrates a copy of the database, then replaces existing data in one transaction; a bad file changes nothing. | `ZipInputStream`, `Room`, `org.json` |
| **`WeeklyBackup` / `WeeklyBackupJob`** | JobScheduler / SAF | Writes a backup to the user's folder when the last one is a week old, and deletes only its own files beyond the newest 4. | `JobService`, `DocumentsContract` |
| **`SoundPlayer` / `NightSound`** | MediaPlayer / Pure Kotlin | Plays the parts of a night one after the other with audio focus, knows which moment can be heard, and stops when headphones are unplugged. It needs no service, because recordings only play while the app is on the screen. `NightSound` is what was recorded of a night: all of it, or its episodes. | `play(parts, fromMillis)`, `positionMillis` |
| **`PlayLine` / `PlayTrack`** | Compose | The line in the charts, and the handle of a recording in the list. There is one play position in the app (`SnoreViewModel.playPosition`), so the night charts, the analysis and the list always agree. | `rememberPlayLine()`, `movesChart()` |
| **`PlaybackOrder`** | Pure Kotlin | What autoplay plays next in the list. It skips entries without a recording. | `neighbour()` |
| **`Shortcuts` / `KeyChord` / `FocusRing`** | Pure Kotlin / Compose | Map key presses to actions, store the configurable start/stop shortcut, and outline the focused control while a keyboard is used. | `dispatchKeyEvent()` |
| **`AppNavigation` / `AdaptiveLayout`** | Compose | Bottom bar, or a side rail on low or wide windows. Shared helpers that stack or wrap content at large font sizes. | `AppTab` |

---

## 3. Snore Detection

A sound counts as a snore when it meets three criteria:

1. **Loudness**: its loudest moment stands out from the room by at least 7 dB.
2. **Snore likeness**: it is at least 55% like a snore.
3. **Repetition**: it is one of at least 3 similar sounds in a row, as breathing makes them.

Once a sound meets all three, those around it only need the first two: whatever is like a snore and no more than ten seconds away from the next one belongs to the same episode and counts as well.

The numbers are the defaults ("Balanced"). Each criterion has one slider in Settings. The three values of a sound do not depend on the settings, so the app can always show how close a sound came and what other settings would do.

This is "Classic". Every step of it can be checked by hand. Whoever wants can let a neural network judge the second and the third criterion, alone or together with Classic, see [Who listens](#who-listens).

```mermaid
flowchart LR
    Mic["Microphone<br/>16 kHz, mono, 16 bit"] --> Bands["Power in 19 bands<br/>60 Hz to 6.6 kHz, every 32 ms"]
    Bands --> Room["Background of the room<br/>per band, last 25 s"]
    Bands --> Split["Cut out single sounds<br/>that rise above the room"]
    Room --> Split
    Split --> Loud{"1. Loud enough?"}
    Loud --> Like{"2. Like a snore?"}
    Like --> Repeat{"3. Enough in a row?"}
    Repeat --> Episode["Episode, with all sounds like<br/>a snore in and around it"]
```

### Listening

| Step | How | Why |
| :--- | :--- | :--- |
| Source | `AudioSource.MIC`, `VOICE_RECOGNITION` for Bluetooth, `AcousticEchoCanceler` | Raw sound. No `NoiseSuppressor`: it is made for speech and removes snoring. |
| Bands | 1024-point FFT every 512 samples, summed into 19 bands (`Bands`) | About as finely divided as the ear hears. Rumble below 60 Hz is left out. |
| Level | Bands weighted like hearing (A-weighting), then dB | A quiet bedroom is full of rumble that nobody hears. Without the weighting it read 50 to 60 dB. |
| Room | Per band: quietest moment of every half second, nearly the lowest of the last 25 s (`RoomBackground`) | A fan becomes part of the room. Snoring doesn't, because it is quiet between breaths. |
| Start | The first second of real sound after every start of the microphone is skipped, and up to 5 s of silence before it (`SoundSplitter.restart`) | Many microphones begin with silence, a click or by fading in. Taken for the room, that would make the room itself look like a sound. |
| Sounds | Start at 6 dB above the room, end when back at the room or 14 dB below their own loudest moment for 0.25 s (`SoundSplitter`) | One snore, one word, one creak at a time. |

### Episodes

[`CONCEPT.md`](CONCEPT.md#an-episode) has the rules. They are one function, `findEpisodes`. The monitor calls it for the sounds of the last minutes whenever a new one has ended. `NightTrace.with()` calls it for all sounds of a stored night, for counting it as well as for trying other settings. `EpisodesTest` checks the rules with 300 random nights, and that a night heard bit by bit has exactly the same episodes as when it is over.

**Ten seconds between two sounds.** It is the same time as within a series of similar sounds: two slow breaths, or one that made no sound in between. In two real nights it leads back at most a minute before there are enough similar sounds. The limit is 80 seconds, so that everything is decided after three minutes.

**30 seconds without a snore end an episode.** The user can choose 10, 20 or 60 seconds instead (`DetectionConfig.maxBreak`), and try them on any night. Two things speak for 30:

- Breathing pauses last [24 seconds on average](https://pmc.ncbi.nlm.nih.gov/articles/PMC8314913). Snoring that they interrupt should stay together.
- In real nights the number of entries grows quickly below that, and changes little above it:

| Break | Night A, entries per 8 hours | Night C |
| ---: | ---: | ---: |
| 10 s | 271 | 134 |
| 20 s | 117 | 106 |
| **30 s** | **87** | **98** |
| 60 s | 50 | 87 |

The number of snores hardly changes, and the time with snoring by less than a fifth. In the first of these nights there is five times as much snoring as in the second one, but not more episodes. So the app says how much of a night was snoring and how long the longest episode was, and leaves the number of episodes to the analysis and the table.

That at least three snores in a row make an episode is also how a [study with 5,035 sleepers](https://www.nature.com/articles/s41598-022-10934-1) defined it.

An episode is stored as soon as there are enough similar sounds, and updated while it goes on. If the pause between two episodes turns out to be snoring too, they become one.

### Who listens

[`CONCEPT.md`](CONCEPT.md#who-listens) has the rules. The network is [YAMNet](https://github.com/tensorflow/models/tree/master/research/audioset/yamnet) by Google (Apache 2.0). It was trained with two million short clips and gives a score to each of 521 kinds of sounds. It runs with [LiteRT](https://github.com/google-ai-edge/LiteRT) (Apache 2.0), without Google Play services. It is not a part of the app: the browser loads the file, and the user chooses it (`EarModel`).

**What it listens to.** Only to the sounds that `SoundSplitter` has found, not to the whole night.

| Step | How | Why |
| :--- | :--- | :--- |
| Windows | 0.975 s each, as the network needs them, side by side over the whole sound (`EarWindows`) | The highest score of each kind counts, so a snore can be anywhere in them. |
| Level | The room is brought to -60 dBFS, with -15 to +30 dB | The network was trained with louder sound. On a phone with a quiet microphone it would be nearly deaf. |
| Likeness | 100 × the fourth root of the score for snoring, rounded down (`Yamnet`) | Many real snores have a low score. In this way the presets fit all three. |
| Repetition | How many sounds with a likeness of 55% or more come in a row, each starting within ten seconds of the one before, up to 10 | Classic asks for sounds that are alike in tone and length. Light snoring often isn't, but the network has told already that they are snores. |
| Classic with AI | (2 × network + Classic) / 3 for both, rounded down | Tried with weights from 1:2 to 3:1, and with the higher or the lower of both. This one was the best overall. |

The answers come about half a second after a sound, because the end of its window has to be there. `SnoreMonitor` lets nobody judge a sound before. After 20 seconds without an answer, Classic does it alone, and after five when monitoring ends. Most phones answer at once. A slow one can need many seconds for a long sound while the next ones wait behind it, and leaves out what has waited for ten seconds. In a simulation with the sounds of two real nights, nearly all of them were heard as long as a window took up to 0.7 seconds, and 84 to 92% at one second. If the phone waited for only five seconds, that would be 26 to 48%. All values are whole numbers, because that is how they are stored. So a night has the same episodes while it is heard and whenever it is counted again (`ListeningTest`).

**How well it works.** Measured with the code of the app, preset "Balanced". The first two columns are real nights of two to three hours, whose snoring people had marked in pieces of ten seconds: how much of it was found, and how many of the other pieces were in an episode too. Those are mostly breaks between two snores.

| | Much snoring | Light snoring | 720 recordings of snoring | Wrong episodes in 15 h of other sounds |
| :--- | ---: | ---: | ---: | ---: |
| Classic | 75% / 38% | 43% / 9% | 86% | 45 |
| **Classic with AI** | **82% / 43%** | **82% / 4%** | **91%** | **16** |
| AI | 82% / 42% | 85% / 6% | 88% | 29 |

The other sounds are talking, coughing, movement, pets, traffic and household noise, each at the bed and from across the room. Two nights are few, and the weights were chosen with the same recordings. So the app shows what each of the three finds in the user's own nights.

**The words.** If the network is sure of something else, the reason says what: talking (also shouting and laughter), coughing or sneezing (also clearing the throat), breathing (also sighing and gasping), steady noise (such as rain, traffic or a fan), and movement (such as steps, doors or rustling). Each word has its own limit, at which it was right in about four of five cases:

| Word | Limit | Right at the bed / across the room | How many of these sounds get it |
| :--- | ---: | ---: | ---: |
| Talking | 0.7 | 90% / 85% | 38% / 32% |
| Coughing or sneezing | 0.5 | 80% / 88% | 4% / 8% |
| Breathing | 0.3 | 84% / 80% | 19% / 23% |
| Steady noise | 0.7 | 76% / 84% | 10% / 15% |
| Movement | 0.5 | 83% / 64% | 7% / 5% |

There is no word for animals. In the first of the two nights, the network heard a cat in 69 sounds that did not count, and 88% of them were in the middle of snoring.

**What it costs.** About 25 MB of memory. A window takes [12 ms on a Pixel 6](https://ai.google.dev/edge/mediapipe/solutions/audio/audio_classifier). A night of eight hours has 9,000 windows if it is quiet and 17,500 with a thousand sounds per hour, so that is 2 to 4 minutes of computing there. Slower phones need more. When the user chooses the file, the app measures how long this phone needs, on a thread with the same low priority as at night. The battery it takes is calculated from that, not measured: with one watt for a processor core, ten minutes are about 1% of a usual battery.

**Older nights.** "Apply" starts them if the listener has changed, and so does the model if it arrives when it was chosen already. `OldNights` reads the recording of a whole night in pieces, cuts out each stored sound and asks the network. The level of the room comes from the recording as well: the loudest moment of a sound is as loud there as it was then, and the night knows how far that rose above the room. For the two nights above, that was right to 1.5 dB for nine of ten sounds. In AAC recordings of them, Classic with AI found 81% and 74% of the snoring, instead of 82% while it was heard, and AI 81% and 79%. That Android's encoder puts 128 ms before the sound makes no difference. Android has to decode the whole recording for that, which can take as long as the network itself. What it has heard is stored once a minute, because Android can stop the job at any time. If the decoder fails, for example because another app needs it, it tries again after a while. A night that can't be heard to nine tenths is not offered again.

`OldNightsJob` needs the charger, because Android only lets a job in the background work without a limit while the phone is charging. It may still [stop every job after ten minutes](https://developer.android.com/reference/android/app/job/JobScheduler), and lets a job that it has stopped wait longer each time. So the job ends by itself after eight minutes and starts a new one. Android can begin that one in the same service while it tells the last one to stop. So stopping only ends what is going on, and the service can still work. That the user wants all this is stored in `EarModel`, because Android forgets the job after "Force stop"; `EarController` starts it again when the app is opened. While monitoring, both can listen at the same time, but `TrainedEar.letLiveSoundsGoFirst()` lets the older night wait as long as a sound of this night has no answer.

How much there is to do is counted in windows of the network, with the reading of all that lies between the first and the last sound that is left. The percentage is what is done of that, and it is the same while the job runs and while it waits. How long it takes can't be told from the trial with which the model was installed: a job in the background runs on slower processor cores, and it is interrupted. So the time left comes from what the job itself has done per minute, and before that there is none.

**Why not from episodes.** The recordings of episodes hold what Classic took for snoring, with a second on both sides. In the night with much snoring that is 82% of all sounds, in the other one 16%. If the network listens to them, it takes away nearly everything that is wrong, but what Classic has missed is not there:

| Classic with AI, "Balanced" | Much snoring | Light snoring | 720 recordings of snoring | Wrong episodes in 15 h of other sounds |
| :--- | ---: | ---: | ---: | ---: |
| while it is heard | 82% / 43% | 82% / 4% | 91% | 16 |
| later, from the whole night | 81% / 38% | 74% / 2% | | |
| later, only from its episodes | 73% / 29% | 42% / 1% | 80% | 2 |

The night with light snoring would show 11 minutes instead of the 26 that there were, and Classic says 19. Next to nights that the network has heard, it would look as if the snoring had more than doubled. So such nights stay with Classic.

**Processors.** The app has the library for 32 and 64 bit ARM. On the few phones with another processor only Classic works, and the other two can't be chosen.

### One set of settings

[`CONCEPT.md`](CONCEPT.md#one-set-of-settings) has the rules. The trace of a session has every sound with what was measured, and that never changes. `NightCounter` works out everything else from it: the episodes, the summary of the session and why each sound counts or not. It runs

- when a session is over, for this one as a whole. Until then, the service stores episodes as they come,
- after "Apply", "Undo" and "Restore default settings", and after a backup was restored, for all nights,
- when the app starts, in case something was left to do: after an update, or if a session had no end.

A session remembers in `detectionSettings` with what it was counted. So only those are due whose settings differ, and running it once more changes nothing. If `findEpisodes` finds something else one day, a higher `RULE` makes all of them due.

- **Speed.** A year of 365 nights with 6,000 sounds each takes about three seconds on a computer. The newest nights come first, 40 at once in one transaction each. The message after "Apply" appears when all are done.
- **IDs.** An episode that overlaps a former one keeps its ID, so what is open or selected on the screen stays.
- **False alarms.** A sound that was counted as a snore but is in no episode belongs to one that was no snoring, as the user said. All sounds in its time are marked, and never count again.
- **Deleted time.** It is a gap of the session like a pause (`Gap.DELETED`), and its sounds are gone from the trace. So nothing can be found in it, and episodes end at its borders.
- **What isn't known.** Sessions of version 1 have no trace and stay as they are. So does an episode of which no sound was stored, because the app was ended right after it had begun. That was possible until beta 22. Now the sounds are stored together with every episode.

What the user tries is one state for the whole app (`SnoreViewModel.tried`). Settings, the analysis and the setup test show it, and nothing else knows about it.

### Recordings

The recording of an episode is the episode, with everything in between and one second more on both sides. `EpisodeRecordingTest` checks this with talking, humming, movement, coughs, music and silence in all places, and with random nights. In two real nights of five hours together, one with little and one with a lot of snoring, this took 16 and 78 MB per eight hours.

A recording belongs to a time, not to an episode, because other settings find other episodes. So all recordings are in one place, with a folder for each session: `episodes_<start>` has a file for every episode that was found while monitoring, and `session_<start>` the parts of a whole night. The name of a file is its start and its length, such as `1790000000000-126400.aac`. What can be heard of an episode is whatever was recorded in its time (`soundIn`). If both kinds were recorded, because the mode was changed while monitoring, every moment is played once.

When something is deleted, its time is cut out of all recordings. The blocks of AAC can be cut without compressing them again. 0.2 seconds more go on both sides, because a block has something of its neighbours and an encoder is late by about two blocks. The recordings are cut before the database changes. That makes room, and whatever goes wrong, an entry never disappears before its recording. On a full disk, what stays of a file waits in memory until the file is gone. In version 1 an episode had a file of its own, which goes as a whole.

A recording is raised when somebody listens to it, and stays as it is on the disk. In two real nights the room was at -56 dBFS and snoring at -49 to -40 dBFS, while music is at about -15 dBFS. An AAC block has its gain in eight bits right after its header, in steps of 1.5 dB, so it can be raised without compressing it again. `Volume` raises the room to -29 dBFS and lets nothing get above -13 dBFS. For that it needs the level of every block. It is measured while recording and stored in the header of the block, instead of how full the buffer of a decoder is, which files don't need. With Android's encoder, it was right by 2 dB for 95% of the blocks. A file for other apps gets the usual header. Recordings from before beta 28 have no level, so it is estimated from the eight bits of the gain. That was right by 5 dB for the two nights, but 14 dB too high for a recording without any noise, which is then raised less. In the two nights that made 14 to 29 dB, and 1 of 500,000 samples was cut off. `SoundPlayer` plays a raised copy in the cache, which takes less than 0.1 seconds for a part of 20 minutes, and deletes it afterwards.

A whole night is recorded in parts of 20 minutes, because Android's player reads through a file to find a moment in it. Whenever half a second or more is missing, a new part begins within five seconds, so that every moment stays at its right time. When a part of a night is saved to a file, what was not recorded is left out, as in playing. Only in a backup, silence fills the gaps, because a file there has the times of the night (`SoundFile.join`). Its episodes have no recordings of their own: History plays and exports them out of the night.

### Nights

Somebody who stops monitoring and goes on later still has one night. So two sessions belong together if

- less than four hours lie between the end of one and the start of the next, whatever the clock says. This also holds for people who sleep by day, or
- both began between 6 p.m. and 9 a.m. of the same night, for example when the battery was empty for some hours.

### Every second counts once

From the start of a session to its end, every second belongs to exactly one entry (`NightEntry`):

- an episode, from its first snore to its last one,
- time without snoring, which is whatever is left, or
- time in which the app did not listen for 5 seconds or more: during a pause for media or a call, because the microphone gave no sound, because the process was gone, or because monitoring was switched off (a break between two sessions of a night). Up to beta 17, less than a minute did not count, and calls were not known.

Everything that shows a duration takes it from these entries: the dashboard and History show the same object (`HistoryNight`), and the columns of a session in the database, from which the statistics and the score come, are worked out from its entries whenever something changes. So the numbers can't disagree. Whoever deletes an episode says that it was no snoring: its time counts as time without snoring then, and the night stays complete. `CompleteHistoryTest` checks this with hundreds of random histories, `MonitoringNightTest` with the real service in all three recording modes.

Time without snoring counts in the score and the averages, or nights would look worse than they were. Nothing is too short to be listed. Only a start that was stopped before any sound arrived leaves nothing behind. Of version 1 only the snoring is known, so its nights have no other entries and no score.

The plots of a night come from its trace, not from a recording. So they are always there, and settings can be tried on every night, with snoring or without.

### The date of a night

The date of a night is the one on which it began, and until noon that is the day before. A nap or a test in the afternoon stands for itself. In the statistics every date has one value, that of its longest entry. The dashboard, History, the statistics and the analysis all show the same nights.

### Decibels on different phones

Detection only compares sounds with the room and with each other, so the same settings fit every microphone. The dB shown need more: the same sound can arrive 20 dB louder on one phone than on another.

The starting point is the sensitivity that Android recommends to phone makers, 90 dB for an average of 2500 in 16-bit samples (`LevelScale`). `MicrophoneHiss` then corrects it. All small microphones hiss about as loud as a sound of 30 dB(A). In a quiet room there is nothing else above 2.4 kHz, so the quietest level ever heard there shows how much the phone amplifies. It is only trusted if it is equally strong at 3 and 5 kHz, as hiss is and a fan isn't. The correction is limited to +8 and -20 dB, and is remembered for each microphone (`MicrophoneMemory`). Below 28 dB nothing is shown, because no phone can measure it.

In a simulation of ten phones with different sensitivity, hiss and frequency response, the same quiet to normal bedrooms read 28 to 53 dB without the correction and 31 to 36 dB with it. Headsets, USB and Bluetooth microphones read 28 to 37 dB. These are simulated microphones, not measurements with real phones. A steady noise machine can mislead the correction until the room has been quiet once.

### Snore likeness

Every sound starts at 100% and loses points for what speaks against a snore (`SnoreLikeness`):

| Against a snore | Typical for | Points | None up to | All from |
| :--- | :--- | ---: | ---: | ---: |
| Loudness and tone jump | speech, rustling, knocks | 100 | 2.5 | 11 |
| Clear pitch | speech, humming | 60 | 60% | 90% |
| Too long for a breath | traffic, appliances | 80 | 2.5 s | 5 s |
| Too short for a breath | knocks, clicks | 40 | 0.6 s | 0.2 s |
| Quiet and not deep | breathing | 60 | 0% | 30% missing |

- **Jumps**: average change of the level within 64 ms in dB, plus 0.12 times the average change of the tone within 128 ms in percent. The tone is the distribution over the bands above 100 Hz, and its change is 1 minus the cosine similarity of the amplitudes.
- **Clear pitch**: height of the best repetition between 70 and 390 Hz in the autocorrelation of the sound above the room.
- **Not deep**: the share below 880 Hz that is missing to 70%. The required share falls to nothing between 8 and 22 dB above the room, because loud snores may be bright while quiet bright sounds are breaths.

### Repetition

A sound goes on with the series of another one when it starts 1.6 to 10 seconds after it, their tone differs by at most 6% and their length by at most a factor of 1.7. Loudness may differ, or the loudest snore of the night would not count. Other sounds in between don't matter. The third value of a sound is the length of its series, and it grows while the series goes on.

Nothing waits for a fixed time: as soon as a series is long enough, all of its sounds count, the first ones too. From then on, every snore counts a quarter of a second after it ended. The dashboard shows the state of the series and how soon the next sound has to start.

What the setting does, with the other defaults, in the half of the recordings that was kept apart:

| In a row | Snoring clips found | False entries per hour of talking | per hour of movement | Snoring noticed after |
| ---: | ---: | ---: | ---: | ---: |
| 1 | 89% | 104 | 121 | at once |
| 2 | 68% | 26 | 24 | 6 s |
| **3** | **61%** | **6** | **3** | **10 s** |
| 4 | 57% | 2 | 0 | 15 s |
| 5 | 55% | 0 | 0 | 20 s |

The betas before counted similar sounds up to 30 seconds before and after. That found the same number of snores, but one in ten was only noticed after 25 seconds, and hardly anybody could tell from the outside what the app was waiting for.

### Presets

A choice is only worth having if it makes a difference, so the three presets are far apart. Measured with 2,592 scenes on 18 simulated microphones and two real nights, one with a lot of snoring (2.7 hours) and one with little (2 hours):

| Preset | Loudness, likeness, in a row | Snoring clips found | False entries per hour of talking | Snores in the two nights |
| :--- | :--- | ---: | ---: | ---: |
| Sensitive | 6 dB, 35%, 3 | 91% | 8 | 2,073 and 273 |
| **Balanced** | **7 dB, 55%, 3** | **80%** | **4** | **1,517 and 143** |
| Loud only | 12 dB, 60%, 4 | 65% | 1 | 677 and 26 |

A repetition of two was no good for the sensitive one: it found hardly more snoring, but 31 false entries per hour of talking. The clips are often faint, so what "Loud only" leaves out here is mostly what it is meant to leave out.

### How it was tuned and tested

The numbers were set with recordings from public collections: 737 of snoring and about 5,000 of other sounds (speech, television, humming, movement, coughs, breathing, pets, traffic, appliances), plus five hours of real nights. All were also played through simulated rooms, distances, phone microphones and Bluetooth. Half of the recordings were only used to check the result. The recordings are not part of this repository, because their licenses differ. In the half kept apart, mixed into 60-second scenes on ten simulated phones, the default settings found 80% of the snoring clips. There was one false entry in 11 minutes of constant talking, in 19 minutes of humming and in 30 minutes of movement, and practically none for breathing and coughing. On headsets, USB and Bluetooth microphones it was 81%, with a similar number of false entries. Clips are harder than nights, because each has only a few seconds of often faint snoring.

To test a change with your own recordings, run `RECORDINGS=<folder with 16 kHz mono WAV files> ./gradlew testDebugUnitTest --tests '*RecordingsCheck'`, which lists every sound with its values.

---

## 4. Overnight Recording Runtime Sequence

This sequence illustrates the primary use-case: continuous overnight monitoring across app backgrounding, lock-screen transitions, snore detection, and final export.

```mermaid
sequenceDiagram
    autonumber
    actor User
    participant UI as MainActivity / UI
    participant VM as SnoreViewModel
    participant Srv as SnoreDetectionService
    participant HAL as AudioRecord / AudioInputManager
    participant DSP as SnoreMonitor
    participant DB as AppDatabase (Room)
    participant Storage as Internal Filesystem

    User->>UI: Taps "Start Monitoring"
    UI->>UI: Say what it is for, then ask for RECORD_AUDIO & notifications
    UI->>VM: startService(context)
    VM->>Srv: ContextCompat.startForegroundService(Intent)
    
    activate Srv
    Srv->>Srv: Acquire PowerManager.PARTIAL_WAKE_LOCK (12hr limit)
    Srv->>Srv: Post Ongoing Notification (NOTIFICATION_ID=54321, Channel: MONITORING)
    Srv->>HAL: Initialize AudioRecord (16kHz, Mono, 1024 samples)
    Srv->>HAL: Attach AcousticEchoCanceler
    Srv->>HAL: AudioRecord.startRecording()
    
    User->>UI: Locks phone / Screen turns off
    UI->>UI: Activity onStop() / onDestroy()
    Note over Srv,HAL: Foreground Service keeps audio thread executing continuously
    
    loop Every 64ms (Audio Read Loop)
        HAL->>Srv: read(shortBuffer, 0, 1024) [Blocking Read]
        Srv->>DSP: process(shortBuffer)
        DSP-->>Srv: Confirmed snores, settled sounds, finished episodes
        opt New episode, every 15 s while it goes on, and at its end
            Srv->>DB: EpisodeWriter: SnoreDao.insertEvent(SnoreEvent)
            opt Audio Clip Recording Enabled
                Srv->>Storage: SoundFile.write(what followed since the last time)
            end
        end
        opt Snoring starts and alerts are enabled
            Srv->>Srv: Dispatch Alert Notification (Sound/Vibrate)
        end
    end

    User->>UI: Wakes phone, unlocks and taps "Stop Monitoring"
    UI->>Srv: sendCommand(ACTION_STOP_SERVICE)
    Srv->>HAL: AudioRecord.stop() & release()
    Srv->>HAL: Release AcousticEchoCanceler
    Srv->>Srv: Release WakeLock & stopForeground(STOP_FOREGROUND_REMOVE)
    Srv->>Srv: stopSelf()
    deactivate Srv
    
    UI->>VM: Query latest session records
    VM->>DB: SnoreDao.getAllEvents()
    DB-->>UI: Display the night as a chart, and statistics
```

---

## 5. Android Lifecycle & Background Execution Architecture

```mermaid
stateDiagram-v2
    [*] --> Idle : App Launched
    
    state Foreground_Active {
        Idle --> PermissionCheck : Tap Start
        PermissionCheck --> ServiceStarting : Permissions Granted
        PermissionCheck --> Idle : Permission Denied / Error Logged
    }

    state Background_Monitoring {
        ServiceStarting --> ActiveRecording : startForeground() + WakeLock
        
        state ActiveRecording {
            [*] --> Monitoring_DSP : Audio Capture Running
            Monitoring_DSP --> Paused : Media plays, or there is a call (microphone off)
            Paused --> Monitoring_DSP : 5 s after its end
            Monitoring_DSP --> Snoring : First snores confirmed
            Snoring --> Monitoring_DSP : Pause of 10 s
            Monitoring_DSP --> MicrophoneLost : No audio for 10 s, or dead recorder
            MicrophoneLost --> Monitoring_DSP : Opened again (0.5 to 30 s between attempts)
        }
        
        ActiveRecording --> ActiveRecording : Screen Off / Doze Mode Active
        ActiveRecording --> DeviceSwitchFallback : External Mic Disconnected (USB/BT)
        DeviceSwitchFallback --> ActiveRecording : Rerouted to Built-in Mic
    }

    ActiveRecording --> ServiceStopping : Tap Stop / 12hr Auto Limit Reached
    ServiceStopping --> Idle : AudioRecord Released + WakeLock Freed
```

### Background Execution Guarantee Mechanics

1. **Foreground Service Declaration**:
   Declared with `android:foregroundServiceType="microphone"`. Binds directly to a persistent system status-bar notification, preventing Android OS low-memory killer (LMK) eviction.
2. **Partial WakeLock Management**:
   `PowerManager.WakeLock` (`PowerManager.PARTIAL_WAKE_LOCK`, tag: `SnoreDetector:WakeLock`) is acquired at session launch with an absolute safety timeout of 12 hours (`12 * 60 * 60 * 1000L`). This prevents CPU sleep when the screen turns off.
3. **Hardware Routing Resiliency**:
   If a Bluetooth headset or USB adapter disconnects during the night, `AudioInputManager` traps the routing change and falls back to `TYPE_BUILTIN_MIC` without terminating the foreground service.
4. **Scheduled Start Is a Notification**:
   A `microphone` foreground service must be started while the app is visible or from a user action on a notification. An alarm does not qualify: Android 14+ throws a `SecurityException`, and Android 11 to 13 start the service without microphone access. The schedule therefore posts a reminder, and tapping it opens `MainActivity`, which starts the service in `onResume()`.
5. **Automatic Stop**:
   The service works out its stop moment with `ScheduleTime.stopPlan()` at start and after every settings change, and stops itself no later than 12 hours after the session began. No alarm is involved: the WakeLock keeps the timer running.
6. **Starting Without The UI**:
   A microphone foreground service may only start while the app is in the foreground: API 31+ refuses background starts and API 30+ withholds the microphone from them. `MonitorControlActivity` is therefore an activity rather than a broadcast receiver. It is resumed for a moment, showing over the lock screen and turning the screen on if needed, starts the service from `onResume()`, and finishes. Stop requests need none of this and finish in `onCreate()`.
7. **Fetching Sound in Time**:
   Sound that the app does not fetch in time is lost. So the thread that reads the microphone has the priority that Android intends for audio, `THREAD_PRIORITY_AUDIO`, ahead of the thread that draws the screen, and `AudioRecord` holds back four seconds for it. Writing to files and to the database happens on other threads. The analysis itself takes 2 to 6 seconds for an hour of sound on a PC.

---

## 6. Machine Learning Is Optional

The app contains no trained model and calls no remote service. By default, detection is a short chain of measurements with limits that can be read and changed (section 3). That keeps it explainable and needs little battery.

A neural network can judge as well, if the user wants that ([Who listens](#who-listens)). It is a file under a free license that the user downloads with a browser. The app has no access to the internet, and accepts only this one file.

---

## 7. Data Architecture & Lifecycle

```mermaid
graph TD
    subgraph Volatile_Memory ["1. Volatile In-Memory Streams (Short-Lived)"]
        PCM_Buffer["Raw PCM Buffer: ShortArray(1024)<br/>• Retention: ~64 milliseconds<br/>• Cleared immediately on next read"]
        Recent_Frames["AudioHistory: ShortArray<br/>• The last 3 minutes, for cutting out recordings<br/>• Overwritten continuously"]
        Live_Timeline["liveTrace: StateFlow<LiveTrace><br/>• Level and sounds of the last two minutes"]
    end

    subgraph Persistent_Storage ["2. Local App-Private Storage (Persistent)"]
        Room_DB[("Room SQLite DB: snore_detector.db<br/>• snore_events: episodes with level, likeness, number of snores<br/>• monitoring_sessions, session_traces<br/>• error_logs: diagnostics")]
        AAC_Files["Recordings of episodes and whole nights<br/>• Location: noBackupFilesDir/session_recordings/<br/>• Format: <start>-<length>.aac<br/>• AAC-LC, mono, 16 kHz, 32 kbit/s"]
        Prefs["SharedPreferences: snore_detector_prefs<br/>• User threshold values & toggles"]
    end

    subgraph Export_Boundary ["3. Export Boundary (Storage Access Framework)"]
        ZIP_Archive["Exported ZIP Package<br/>• snoring_events.csv<br/>• nightly_summaries.csv<br/>• audio/SnoreDetector_*.aac"]
        CSV_File["Exported CSV File<br/>• Timestamp, Datetime, Duration, dB, Metrics, Session_Start"]
        TXT_Log["Exported Error Log (.txt)"]
    end

    PCM_Buffer --> Recent_Frames
    PCM_Buffer --> Live_Timeline
    Recent_Frames -->|While an episode goes on| AAC_Files
    PCM_Buffer -->|Metric Extraction| Room_DB
    
    Room_DB --> ZIP_Archive & CSV_File
    AAC_Files --> ZIP_Archive
    Room_DB --> TXT_Log

    classDef vol fill:#1e1b4b,stroke:#818cf8,color:#fff;
    classDef per fill:#064e3b,stroke:#34d399,color:#fff;
    classDef exp fill:#701a75,stroke:#f472b6,color:#fff;
    
    class PCM_Buffer,Recent_Frames,Live_Timeline vol;
    class Room_DB,AAC_Files,Prefs per;
    class ZIP_Archive,CSV_File,TXT_Log exp;
```

### Data Element Lifecycle Matrix

| Data Item | Storage Location | Retention Policy | Leaves Device? |
| :--- | :--- | :--- | :--- |
| **Raw PCM Frame (64ms)** | In-Memory (`ShortArray`) | **Volatile**: Overwritten every ~64ms. | **Never** |
| **Live level and sounds**| StateFlow (`LiveTrace`) | **Two minutes**: Older values are dropped. | **Never** |
| **Snore Incidents (Metrics)**| SQLite (`snore_events` table) | **Persistent**: Retained until user deletes manually or clears app data. | **Only via User-Initiated SAF Export or Backup** |
| **Recordings of episodes (.aac)**| App Internal Storage (`noBackupFilesDir/session_recordings/`, which Android's own backup leaves out. Those of version 1 are in `filesDir/snore_clips/`)| **Bounded**: for a week, a month, three months or for good, as the user chooses. | **Only via User-Initiated SAF / Share Intent or Backup** |
| **Monitoring Sessions** | SQLite (`monitoring_sessions` table) | **Persistent**: Cleared with the snoring history. Deleting an event or changing the settings recalculates its session. Sessions rebuilt from pre-v3 events have no monitored time and therefore no score. | **Only via User-Initiated SAF Export or Backup** |
| **Recordings of whole nights (.aac)**| In the same place | **Bounded**: as long as the recordings of episodes; written by `SessionRecorder` on its own thread in parts of 20 minutes, stops below 500 MB free. | **Only via User-Initiated SAF Export or Backup** |
| **Setup Check Audio** | RAM only (analysis results, no samples kept) | **Transient**: Discarded when the check ends. | **Never** |
| **Night Tags** | SQLite (`tags` column of `monitoring_sessions`) | **Persistent**: Deleted with the session. | **Only via User-Initiated Export or Backup** |
| **Weekly Backups (opt-in)** | Folder chosen by the user | **Bounded**: Last 4 kept. | **Wherever that folder is synced** |
| **System Error Logs** | SQLite (`error_logs` table) | **Persistent**: Anonymized local logs for on-device diagnostics. | **Only via User-Initiated Share/Export or Backup** |
| **DSP Preferences** | `SharedPreferences` | **Persistent**: Maintained across app updates. | **Via User-Initiated Backup, and Android Auto Backup if enabled on the device** (the only app data allowed in `backup_rules.xml` / `data_extraction_rules.xml`) |

---

## 8. Privacy & Security Architecture

```mermaid
graph TD
    subgraph Android_OS_Boundary ["Android OS Sandbox Boundary"]
        subgraph Permissions_Enclosure ["Permission Gating"]
            PermRecord["android.permission.RECORD_AUDIO"]
            PermFG["android.permission.FOREGROUND_SERVICE_MICROPHONE"]
            PermBT["android.permission.BLUETOOTH_CONNECT"]
        end

        subgraph Local_App_Sandbox ["Snore Detector Private Sandbox (/data/data/com.aistudio.snoredetector.afkwd/)"]
            Service["SnoreDetectionService (android:exported=false)"]
            DB["Room SQLite Database (No external access)"]
            AudioFiles["Private Internal Audio Clips (No world-readable permissions)"]
            NoNet["INTERNET Permission: OMITTED (0 Network Access)"]
        end
        
        subgraph Export_Intermediary ["Secure Sharing Boundary"]
            FileProv["androidx.core.content.FileProvider<br/>(android:exported=false, grantUriPermissions=true)"]
        end
    end

    UserApp["External Sharing Targets<br/>(Email, Files App, Cloud Backup chosen by User)"]

    PermRecord & PermFG & PermBT --> Service
    Service --> DB & AudioFiles
    AudioFiles --> FileProv
    FileProv -->|User-Explicit Content URI Grant| UserApp

    classDef sandbox fill:#0f172a,stroke:#38bdf8,stroke-width:2px,color:#fff;
    classDef perm fill:#1e1b4b,stroke:#818cf8,color:#fff;
    classDef sec fill:#064e3b,stroke:#34d399,color:#fff;
    classDef ext fill:#334155,stroke:#94a3b8,color:#fff;
    
    class Local_App_Sandbox sandbox;
    class PermRecord,PermFG,PermBT,NoNet perm;
    class Service,DB,AudioFiles,FileProv sec;
    class UserApp ext;
```

### Security & Privacy Verifications
- **Complete Air-Gap Isolation**: The `android.permission.INTERNET` permission is **explicitly omitted from `AndroidManifest.xml`**. The app cannot transmit data to the network.
- **Service Isolation**: `SnoreDetectionService` is configured with `android:exported="false"`, preventing other applications from binding to or hijacking the audio recording pipeline.
- **Automation Boundary**: `MonitorControlActivity` is exported so that automation apps can reach it, and does nothing unless the user enables Automation Control (off by default, and turned off by "Restore All Defaults"). It accepts only the start and stop actions, ignores the caller's extras so sessions always use saved settings, and returns no data. Monitoring still shows its ongoing notification.
- **Sandboxed Storage**: All SQLite data and recordings are stored in internal private app storage, inaccessible to non-root applications.
- **Export via Content URIs**: Shared audio files use standard Android `FileProvider` with temporary single-target URI grants (`FLAG_GRANT_READ_URI_PERMISSION`).

---

## 9. Deployment Architecture

```mermaid
graph TD
    subgraph Build_Distribution ["Distribution & Build Pipeline"]
        Source["Kotlin / Gradle DSL Source Code"]
        KSP["Kotlin Symbol Processing (Room Compiler)"]
        AGP["Android Gradle Plugin (Target SDK 35 / Min SDK 24)"]
        APK["Universal Offline APK / AAB"]
        FDroid["F-Droid / GitHub Releases"]
        
        Source --> KSP & AGP
        KSP & AGP --> APK
        APK --> FDroid
    end

    subgraph Device_Runtime ["End-User Android Device Target"]
        OS_Runtime["Android OS 7.0 - 16 (API 24 - 36)"]
        AppPkg["Installed App Sandbox (com.aistudio.snoredetector.afkwd)"]
        AudioHAL["Hardware Audio Subsystem"]
        
        FDroid -->|Installs| AppPkg
        AppPkg -->|Binds Foreground Service| OS_Runtime
        OS_Runtime -->|Polls Hardware Mic| AudioHAL
    end

    classDef build fill:#1e1b4b,stroke:#818cf8,color:#fff;
    classDef runtime fill:#0f172a,stroke:#38bdf8,color:#fff;
    
    class Source,KSP,AGP,APK,FDroid build;
    class OS_Runtime,AppPkg,AudioHAL runtime;
```

### End-to-end test

Most tests run on the computer, without a phone. [`e2e/end_to_end.py`](e2e/end_to_end.py) tries the finished app, as it is released, on an emulated phone:

1. The real version 1.1.1 with some nights is updated. All episodes, recordings and settings must still be there.
2. Snoring is played into the microphone. One episode must appear that can be played, and the network must have heard it.
3. A backup is saved, all data of the app is deleted, and the backup must bring everything back.

GitHub runs it for pull requests, for the tag of a release, by hand, and when the test changes (`.github/workflows/end-to-end.yml`). It takes about ten minutes. A real microphone, Bluetooth and the battery saving of real phones can only be tried by hand.

---

## 10. Failure, Resource, & Degradation Architecture

```mermaid
graph TD
    subgraph Failure_Scenarios ["Runtime Failure Scenarios"]
        Fail_Mic["Microphone Ingestion Fails<br/>(Device disconnected or hardware busy)"]
        Fail_Buffer["Audio Buffer Underflow / Zero-Frames<br/>(All samples read == 0)"]
        Fail_Media["Media plays, or there is a call"]
        Fail_Time["12-Hour Session Exceeded<br/>(Limit Duration Guard)"]
        Fail_DB["Room Database Write Error<br/>(Storage full / SQLite locked)"]
    end

    subgraph Recovery_Mechanisms ["Defensive Recovery & Resilience Paths"]
        Rec_Fallback["AudioInputManager Fallback:<br/>Reroutes automatically to Built-in Phone Mic"]
        Rec_Diag["Diagnostic Counter:<br/>Logs non-zero sample diagnostics to ErrorLogger"]
        Rec_Standby["PauseDetector:<br/>Microphone off, goes on by itself 5 s after the end"]
        Rec_Shutdown["Graceful Auto-Stop:<br/>Flushes active incident, releases WakeLock, saves DB"]
        Rec_Logger["ErrorLogger Catch-All:<br/>Wraps DAO operations in CoroutineScope with fallback"]
    end

    Fail_Mic --> Rec_Fallback
    Fail_Buffer --> Rec_Diag
    Fail_Media --> Rec_Standby
    Fail_Time --> Rec_Shutdown
    Fail_DB --> Rec_Logger

    classDef fail fill:#7f1d1d,stroke:#f87171,color:#fff;
    classDef rec fill:#064e3b,stroke:#34d399,color:#fff;
    
    class Fail_Mic,Fail_Buffer,Fail_Media,Fail_Time,Fail_DB fail;
    class Rec_Fallback,Rec_Diag,Rec_Standby,Rec_Shutdown,Rec_Logger rec;
```

---

## 11. Comprehensive arc42 Architectural Assessment

### 1. Introduction and Goals
- **Documented from Source:** The system is an on-device Android application designed to capture, classify, log, and export nocturnal snoring events using real-time DSP.
- **Primary Goals:** Low power consumption during 8–12 hour monitoring sessions, zero cloud dependencies, complete privacy, audio hardware versatility (Built-in, USB, Bluetooth SCO), and clean export capabilities (ZIP/CSV).

### 2. Constraints
- **Technical Constraints:** Android API 24+ (Android 7.0 Nougat and newer).
- **Distribution Constraints:** Distributed through F-Droid and FOSS channels; must not depend on proprietary Google Play Services APIs or closed-source tracking binaries.
- **Hardware Constraints:** Must operate across low-end mobile CPUs without thermal throttling during overnight sleep cycles.

### 3. Context and Scope
- **Scope:** Pure on-device acoustic analysis. No external cloud servers or user accounts. Audio ingestion is strictly local from the phone’s microphone subsystem.

### 4. Solution Strategy
- **MVVM Architecture:** Jetpack Compose for declarative UI, `SnoreViewModel` for UI state representation, `SnoreRepository` for Room database coordination.
- **Decoupled Background Execution:** Dedicated `SnoreDetectionService` (Foreground Service with `PARTIAL_WAKE_LOCK`) maintains continuous audio capture and DSP independent of UI lifecycle state.
- **Detection by three criteria:** Loudness above the room, snore likeness and repetition (section 3). The last two can also be judged by a neural network that the user downloads.

### 5. Building Block View
- **Presentation:** Compose UI (`MainActivity`, `DashboardTab`, `HistoryTab`, `SettingsTab`, `GuideTab`).
- **Orchestration:** `SnoreViewModel`, `AudioInputManager`, `PauseDetector`.
- **Processing:** `SnoreMonitor`, `findEpisodes`, `SeriesCounter`, `SoundSplitter`, `SpectrumAnalyzer`, `FFT`.
- **Persistence:** `AppDatabase`, `SnoreDao`, `ErrorLogDao`, `AudioExportManager`.

### 6. Runtime View
- **Lifecycle Guarantees:** Continuous overnight recording backed by foreground notification and 12-hour WakeLock safety limit.
- **Pauses:** While media plays or during a call, a capture pass ends and the microphone is off. The next pass starts 5 seconds after the end. There is only this one way, for every microphone and every recording mode. The rules are in [`CONCEPT.md`](CONCEPT.md#a-pause).

### 7. Deployment View
- Single-module APK (`app`) compiled with Kotlin DSL, Android Gradle Plugin, and KSP for Room SQLite metadata generation.

### 8. Crosscutting Concepts
- **Error Handling & Diagnostics:** `ErrorLogger` provides a unified diagnostic catch-all mechanism logging device specifications, OS build info, and stack traces to a dedicated SQLite table (`system_error_logs`).
- **Theming & Design:** Material Design 3 dynamic color scheme supporting system-wide Light and Dark themes with edge-to-edge system bar insets.
- **Texts & Languages:** Every text is a resource, in English (`res/values`) and German (`res/values-de`). Sentences are whole resources with places for numbers, because languages order their words differently. What is stored or exported stays independent of the language: the names of settings, the columns of tables and the technical part of problem reports. The build derives the list of languages for Android's settings from the folders.

### 9. Architecture Decisions Record (ADR Summary)
1. **Decision: Pure DSP by Default, a Neural Network by Choice**
   - *Rationale:* A few measurements per sound need no download, and everybody can check how a decision came about. The network finds more light snoring and makes fewer mistakes, but nobody can say why. So the user decides, and can compare both on every night. It only listens to single sounds, which costs a few minutes of computing per night.
2. **Decision: Complete Offline Isolation (No Internet Permission)**
   - *Rationale:* Total privacy for overnight bedroom audio recording; builds user trust for F-Droid distribution.
3. **Decision: Storage Access Framework (SAF) for Export**
   - *Rationale:* Eliminates risky `MANAGE_EXTERNAL_STORAGE` permissions while allowing export to user-selected locations.

### 10. Quality Requirements Evaluation
- **Battery & CPU Efficiency:** 16kHz mono sampling and 64ms frame processing keep CPU utilization minimal on modern ARM architectures.
- **Reliability:** Audio routing automatically falls back to built-in mic if external USB or Bluetooth peripherals disconnect overnight.
- **Testability:** Complete unit test suite (`PauseDetectorTest`, `AudioInputManagerTest`, `SnoreDetectorTest`, `MonitoringNightTest`, `AudioExportManagerTest`, Robolectric CUJ tests).

### 11. Risks and Technical Debt
- **Risk 1 (Device-Specific Battery Optimization):** Aggressive OEM battery killers (e.g., Xiaomi MIUI, Huawei EMUI, Samsung OneUI) may kill background processes despite the Foreground Service and WakeLock if the user does not disable battery optimization for the app.
- **Risk 2 (Microphone Gain Discrepancies):** Raw microphone input gain differs across phone hardware; the dB shown are estimates. Detection compares sounds with the room and does not depend on them.

### 12. Glossary of Terms
- **DSP:** Digital Signal Processing.
- **dB(A):** Sound level weighted by how well the ear hears each frequency.
- **Episode:** Snores that follow each other without a break of 30 seconds, or the time that the user has chosen. One entry in History.
- **Snoring time:** The length of all episodes, each from its first snore to its last one.
- **Monitored time:** The time from start to stop without the times in which the app did not listen. It is the sum of the time with and without snoring.
- **Pause:** The app does not listen on purpose, because media plays or there is a call.
- **Gap:** Time in which a session was running but the app did not listen: a pause, a microphone that gave no sound, or an app that was not running.
- **FFT (Fast Fourier Transform):** An efficient algorithm to compute the Discrete Fourier Transform (DFT), converting time-domain PCM samples into frequency-domain spectral magnitude bins.
- **SCO (Synchronous Connection-Oriented):** Bluetooth profile used for two-way voice communication and wireless microphone audio capture.
- **SAF (Storage Access Framework):** Android platform file access mechanism allowing users to save and load files without broad storage permissions.

