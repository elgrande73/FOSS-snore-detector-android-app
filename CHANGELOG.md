# Changelog

## 2.0.0

### New

- Keyboard support: every control can be reached with Tab or the arrow keys and shows a clear outline. `Ctrl+M` starts and stops monitoring (you can choose another shortcut in Settings), `Ctrl+1` to `Ctrl+5` switch screens, and in History `Space` plays or stops, `N` and `P` move to the next or previous recording and `A` turns autoplay on. `?` lists all shortcuts.
- Autoplay in History: plays one recording after another, highlights the current one and scrolls along. If you scroll away, "Back to current" takes you back. Playback stops for calls, other players and unplugged headphones.
- Layouts for large fonts (up to 200%) and for small, large, foldable and landscape screens.
- The snore notification setting now warns that alerts can disturb your sleep.
- Near misses (optional): sounds that were loud enough but not counted as snoring are saved in History, where you can mark them as snoring or not. After three marked snores the app suggests detection settings that fit them (#9).
- Weekly automatic backup to a folder you choose. The last 4 are kept (#18).
- Tags for nights, such as "Alcohol" or "Side sleeping", with a comparison of the average score with and without each tag (#14).
- Automation Control: apps such as Tasker or MacroDroid can start and stop monitoring (off by default).
- Setup Check: a 30-second test of the microphone and detection settings. If only the low-frequency ratio is too strict, it offers a value that fits.
- Intensity grades in History: every snore is light, moderate, strong or very strong, shown in colour and text. The grade compares the snore with the background noise and with your other snores of recent nights, so it still fits if the phone lies somewhere else. Each night lists how many strong ones it had.
- Separate detection settings for Bluetooth microphones, which pick up less of the deep sound of a snore. They start with a lower low-frequency threshold (20% instead of 65%) and are used automatically while a Bluetooth microphone records.
- Full-session recording (off by default): saves the complete audio of a session.
- Monitoring sessions are now saved, with start, end, monitored time and summary values. Nights recorded before this update are grouped by date but have no score, because their monitored time was never recorded (#14).
- New Stats tab with a nightly snore score from 0 to 100 (lower is better), an explanation of how it is calculated, a chart over a week, month, 3 months or a year with a 7-day average, markers for app updates and setting changes, and a comparison of the last 30 days with the 30 days before (#14).
- Nightly summaries can be exported as CSV and are included in the full ZIP export as `nightly_summaries.csv` (#14).
- New "Schedule & Auto-Stop" section in Settings (#13): a reminder notification on selected days that starts monitoring with one tap, and an automatic stop at a set time or after a duration. Android doesn't allow apps to turn on the microphone from the background, so monitoring can't start without that tap.
- The app now sends a notification when a session ends at the 12-hour safety limit.
- Settings > Backup & Restore: save your history, error logs, settings and optionally recordings to a `.zip` file anywhere the system file picker can reach, and restore it after a reinstall or on a new phone. A damaged or wrong file is refused and leaves your data untouched (#18).

### Changes

- Android's automatic cloud backup now only includes settings, never your history or recordings (#18).

- The dashboard shows "–" instead of a made-up decibel value while monitoring is off (#36).
- Bluetooth permission is only requested when you choose a Bluetooth microphone, and notification permission only once (#22).
- Detection settings are easier to understand: every slider gets stricter to the right, says what each direction does and whether it is at its default. Further information opens with the info symbol.
- The measured values of a snore are now under "Details" in History. The value called "Peak" was the average level, so there are now both.
- The low-frequency threshold can be set down to 10% instead of 40%.
- History and exported CSV files are grouped by monitoring session.
- Smaller app: unused code and resources are removed from release builds.

### Fixes

- Monitoring that was interrupted overnight is reported and resumed where Android allows it, and the dashboard explains how to keep the phone from stopping it.
- A chosen Bluetooth microphone is now used even if its name contains "phone", such as "Headphones". Android can give a Bluetooth microphone the name of the phone, so on a Fairphone the built-in microphone was always used instead.
- Allowing one permission no longer makes the app forget another one (#22).
- The Bluetooth microphone is released while media playback pauses detection.
- The snore in progress when monitoring stops is now saved instead of being dropped.

## 1.1.1

### Fixes

- Restored 1.0.0 audio capture for built-in, USB, and wired microphones (raw `MIC` source, no speech noise suppressor). Fixes dB readings ~20 dB too high and snoring no longer being detected (#9, #12). Bluetooth microphones still use `VOICE_RECOGNITION`.
- Upgrades now keep your snoring history: replaced the destructive database migration with a real migration from 1.0.0 (#6).
- Fixed Settings method cards stretching to a full screen with "Always Active" written one letter per line on narrow screens or larger fonts (#10).
- Rotating the screen no longer jumps back to the dashboard or loses the history list position (#11).

### Note

- dB readings return to the 1.0.0 scale. If you raised the Sound Volume threshold in 1.1.0 to compensate for the higher readings, lower it again (default: 55 dB).

## 1.1.0

### Improved audio detection and reliability

- Added support for built-in, Bluetooth, USB, and wired microphones.
- Fixed USB audio leakage that could cause media playback to be detected as snoring.
- Improved media playback handling and automatic detection resume.
- Fixed incorrect "Fallback active" status for the phone microphone.
- Added real-time snoring event notifications.
- Added automatic error logging and improved error handling.

### Improved user experience

- Reorganized the Settings screen.
- Added Material You theming and dark mode.
- Improved scrolling performance.
- Expanded data export to include snoring audio.
- Added and improved the in-app guide and documentation.
- Updated screenshots and README.
