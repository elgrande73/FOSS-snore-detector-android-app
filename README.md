# Snore Detector

[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![F-Droid](https://img.shields.io/badge/F--Droid-FOSS-green.svg)](https://f-droid.org/)
[![API](https://img.shields.io/badge/API-24%2B-brightgreen.svg?style=flat)](https://developer.android.com/tools/releases/platforms#7.0)

**Snore Detector** is a privacy-first, 100% open-source Android application for real-time acoustic snore monitoring and sleep analysis.

Designed from the ground up for privacy and performance, all digital signal processing (DSP) happens completely on-device without telemetry, tracking, or cloud dependencies.

---

## 🌟 Key Features

* **Snore Detection You Can Follow**
  A sound counts as a snore when it stands out from the room, is like a snore, and similar sounds come in a row as they do with breathing. No black box: the dashboard shows how the last sound did on each of the three criteria, and when it meets all of them, it counts at that moment. See [how it works](ARCHITECTURE.md#3-snore-detection).
  
* **Detection With or Without AI**
  "Classic" judges every sound with clear rules. With "Classic with AI", a neural network judges too. That finds more light and uneven snoring and makes fewer mistakes with talking, pets and movement. Your browser downloads its file once (4 MB, YAMNet by Google, Apache 2.0), and it runs on your phone. The app itself still has no internet access. The analysis shows what each of them finds in your own nights, also in older ones that were recorded as a whole. If you like, the AI can also decide alone. See [how well it works](ARCHITECTURE.md#who-listens).

* **Real-Time Snoring Alerts & Smartwatch Vibration**
  Optional notification when snoring starts, enabling vibration on connected smartwatches and fitness bands via Gadgetbridge or notification sync tools. Off by default: alerts can wake you or your partner, and they are not a treatment for snoring.
  
* **Audio Input Selection** 
  Choose the microphone used for detection, including Bluetooth, USB, or the built-in mic, with automatic device discovery and fallback. Bluetooth input is designed to work alongside media playback and controls.

* **Pauses by Itself**
  While media plays, if you want that, and during calls, the microphone is off, and monitoring goes on by itself afterwards. The night says when, for how long and why, for example "Not monitored, 4 min (paused for a call)". That needs no permission.

* **Screen-Free Start and Stop**
  An optional setting lets apps such as Tasker or MacroDroid start and stop monitoring, for example from a button, a timer, or a Bluetooth device. See [Automation](#-automation).

* **100% On-Device & Private**
  Zero external network calls or tracking analytics. Your audio and sleep data never leave your device.

* **Simple Settings**
  Choose "Sensitive", "Balanced" or "Loud only". Whoever wants to go further finds a slider for each criterion below "Fine-tuning". You see at once what that does to your last night, and "Apply" counts all nights with it. So nights can always be compared. The same values fit the phone's microphone, headsets and Bluetooth, because sounds are compared with the room.

* **One Night, One Chart**
  A night at a glance, from start to end, as if it were the waveform of a recording: the last one on the dashboard, and every night in History. Red is snoring, grey is no snoring, hatched is time that was not monitored. Tap a section or an episode to see what it was, listen to it, share it or delete it. This needs no recording: how loud every sound was is always stored.

* **A Complete History**
  Every night from start to stop, without a missing second: the snoring episodes with their length, number of snores and loudness, the time without snoring between them, and when and why the app did not listen. The durations add up and match the dashboard and the statistics. A switch turns the charts into a list with the same entries, the newest at the top, where you can show only the snoring or only the time without it, and select several. The dB follow human hearing and are corrected for how sensitive the microphone is.

* **Analysis**
  Shows why every sound of a night counted or not, with its values for the three criteria, for the whole night or a single minute. The slider below each chart tries another setting, and you see at once what it finds in that night. That works without any recording. Nothing changes until you apply it, and you can undo that.

* **Intensity Grades**
  Marks every snoring episode in History as light, moderate, strong or very strong, compared with the room and your usual snoring.

* **Setup Test**
  A 40-second test in Settings shows how loud your room is and whether snores from your bed are recognized. Its result follows the sliders. Nothing is saved.

* **Recordings the Way You Want Them**
  Only the episodes, from the first to the last snore, whatever interrupts them (about 15 MB per hour), whole nights (about 120 MB for 8 hours) or nothing. You choose how long recordings are kept. A new installation starts with whole nights and keeps them for a week. With whole nights you can listen from any moment. Mark any part in the chart to save it as `.aac`, or to delete it.

* **Play Line**
  A line in the charts shows which moment of the night you hear. Drag it, or tap somewhere, to listen from there: in the night chart, in the analysis and in the list. A recording only plays while you see it. If you leave the app or change the tab, it pauses, and you can go on where you were.

* **Start With One Tap**
  A tile in Android's quick settings and a shortcut on the app icon start monitoring without opening the app. If it stops by itself in the morning, a silent notification tells how the night was.

* **Autoplay**
  In a chart, playing goes on with the next episode. The list in History plays all recordings one after another, the newest first, highlighting the current one and scrolling along.

* **Keyboard Support**
  Start and stop monitoring, switch screens and play recordings from a keyboard. See [Keyboard Shortcuts](#%EF%B8%8F-keyboard-shortcuts).

* **Any Font and Screen Size**
  Layouts adapt to fonts up to 200%, small and large phones, foldables, tablets and landscape.

* **Nightly Score & Trends**
  A snore score for each night, from how much of it you snored and how loud, with the calculation shown in the app. A chart over weeks and months, and a comparison with the period before. If you stop monitoring and go on later, it is still one night. Tag nights, for example "Alcohol", to compare their scores. It summarizes recorded sound and is not a medical diagnosis.

* **Honest About Your Health**
  The app hears snoring, not your health. After a night without snoring it says that this does not rule out sleep apnea, and for which signs you should see a doctor.

* **Data Export & Sovereignty**
  Export your detection history and recordings as a complete `.zip` bundle (CSV and sound files) or CSV format for personal analysis or medical consultation: all episodes, or just what you select. That can also be time without snoring. A full backup saves to a `.zip` file you can restore after a reinstall or on a new phone, on demand or every week. It has your history, your settings and the recordings you choose: none, those of all episodes, or everything including whole nights. Android's cloud backup only ever receives your settings.

* **Modern Material 3 UI**
  Built with Jetpack Compose following the Sleek Interface theme, edge-to-edge layout, and dark/light adaptive design.

---

## ⌨️ Keyboard Shortcuts

| Keys | Action |
| :--- | :--- |
| `Ctrl+M` | Start or stop monitoring. Can be changed in **Settings → Appearance, keyboard and automation** |
| `Ctrl+1` … `Ctrl+5` | Dashboard, History, Stats, Settings, Guide |
| `Space` | Play or pause: a night, a sound in the analysis or the list in History |
| `N` / `P` | Next or previous episode, or sound in the analysis |
| `←` / `→` | In the night chart: previous or next section. On the handle of the play line: 5 seconds back or forward |
| `A` | History: autoplay on or off |
| `Tab`, arrows, `Enter` | Move to a control and press it |
| `?` | List the shortcuts |

Shortcuts work while the app is on screen. To start monitoring from a key or Bluetooth button at any other time, let a key-remapping app send the intents below.

---

## 🤖 Automation

Turn on **Automation** in **Settings → Appearance, keyboard and automation**, then have your automation app send an intent with the target set to **Activity**:

| Field | Value |
| :--- | :--- |
| Package | `com.aistudio.snoredetector.afkwd` |
| Class | `com.aistudio.snoredetector.afkwd.service.MonitorControlActivity` |
| Start action | `com.aistudio.snoredetector.afkwd.action.START_MONITORING` |
| Stop action | `com.aistudio.snoredetector.afkwd.action.STOP_MONITORING` |

Sessions always use the settings saved in the app, and any extras in the intent are ignored.

* The automation app needs the **Display over other apps** permission, otherwise Android blocks the request without an error.
* A broadcast will not work: Android only allows microphone recording to begin while the app is in the foreground, so the target has to be an activity.
* Starting from a sleeping phone turns the screen on for a moment, for the same reason.
* While Automation is on, any app installed on the phone can start or stop monitoring. It cannot read your recordings or history.

---

## 📱 Anti-Features & F-Droid Compliance

Snore Detector adheres strictly to F-Droid Free and Open Source Software guidelines.

* **No Analytics / Telemetry**
  No Google Analytics, Firebase, or tracking SDKs.

* **No Ads**
  Completely free of advertising networks.

* **No Non-Free Dependencies**
  Built strictly with standard open-source Android Jetpack, Kotlin Coroutines, Room and LiteRT libraries.

* **No Model Inside**
  The neural network is optional and not a part of the app. The app doesn't download it: it opens the link in your browser, and you choose the file. The file has a free license (Apache 2.0) and is checked before it is used.

* **Offline First**
  Requires only the `RECORD_AUDIO` and `FOREGROUND_SERVICE` permissions to function locally. The optional schedule reminder also uses `RECEIVE_BOOT_COMPLETED` and `SCHEDULE_EXACT_ALARM`.

---

## 🛠️ Architecture & Technologies

| Component              | Technology                                                                                                                 |
| ---------------------- | -------------------------------------------------------------------------------------------------------------------------- |
| **Language**           | Kotlin 100%                                                                                                                |
| **UI Framework**       | Jetpack Compose (Material 3)                                                                                               |
| **Local Database**     | Room DB with KSP symbol processing                                                                                         |
| **Asynchronous Flow**  | Kotlin Coroutines & `StateFlow`                                                                                            |
| **Signal Processing**  | On-device Android `AudioRecord` PCM 16-bit buffer processing with FFT spectral decomposition                               |
| **Neural Network**     | Optional: YAMNet, run by LiteRT on the phone                                                                              |
| **Foreground Service** | Persistent foreground monitoring service ensuring continuous overnight tracking without OS background execution throttling |

[`CONCEPT.md`](CONCEPT.md) says on one page how the app sees a night, and what every screen has to stick to. See [`ARCHITECTURE.md`](ARCHITECTURE.md) for the complete arc42-aligned System & Software Architecture documentation and diagrams.

---

## 🚀 Building From Source

### Prerequisites

* Android Studio Ladybug or newer
* JDK 17+
* Android SDK 35 (Minimum SDK 24 / Android 7.0)

### Build Commands

Clone the repository and build using Gradle:

```bash
git clone https://github.com/elgrande73/FOSS-snore-detector-android-app
cd FOSS-snore-detector-android-app
./gradlew assembleRelease
```

---

### Translations

All texts are in [`app/src/main/res/values/strings.xml`](app/src/main/res/values/strings.xml). To add a language, copy the file to `values-xx` (`xx` being the language code, `values-de` is German) and translate the texts. Missing ones appear in English, so a translation can grow step by step. `./gradlew testDebugUnitTest --tests '*LanguageTest'` checks that nothing got lost that the app fills in. The texts for the store page are in `fastlane/metadata/android`.

### Releases

[`RELEASE.md`](RELEASE.md) says step by step how a version gets to GitHub and F-Droid, and how to change the texts and pictures there.

## 📦 All Releases

* **[View All Releases](https://github.com/elgrande73/FOSS-snore-detector-android-app/releases)** on GitHub

---

## 📄 Contact

```text
Copyright 2026 elgrande73
For questions, contact: elgrande.github@gmail.com
Made with love in Estonia 🇪🇪
```

