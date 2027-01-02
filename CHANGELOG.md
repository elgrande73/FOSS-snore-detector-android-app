# Changelog

## 2.1.0

### Changed

- After a night without snoring, the app says that this does not rule out sleep apnea, and leads to the signs for which you should see a doctor. These signs are also described more exactly in the Guide.
- The choice between "Classic" and "Classic with AI" is now called "Detection", and the app says which one it recommends. The three sliders and "AI alone" are below "Fine-tuning", so Settings starts with what most people need.
- START says in one line who will listen and what will be recorded. While monitoring, the dashboard says who is listening, and also when the AI could not start.
- Checking older nights with the AI is called that everywhere.
- A new installation asks for the microphone only after the app has said what it needs it for.

## 2.0.0

### New

- Keyboard support: every control can be reached with Tab or the arrow keys and shows a clear outline. `Ctrl+M` starts and stops monitoring (you can choose another shortcut in Settings), `Ctrl+1` to `Ctrl+5` switch screens, `Space` plays or pauses, `N` and `P` move to the next or previous episode, and in History `A` turns autoplay on. `?` lists all shortcuts.
- Autoplay in History: plays one recording after another, the newest first, highlights the current one and scrolls along. If you scroll away, "Back to current" takes you back. Playback pauses for calls, other players and unplugged headphones.
- Layouts for large fonts (up to 200%) and for small, large, foldable and landscape screens.
- The snore notification setting now warns that alerts can disturb your sleep.
- Weekly automatic backup to a folder you choose. The last 4 are kept, and the app says how much room they take (#18).
- Tags for nights, such as "Alcohol" or "Side sleeping", with a comparison of the average score with and without each tag (#14).
- Automation: apps such as Tasker or MacroDroid can start and stop monitoring (off by default).
- New snore detection. Instead of five fixed limits it uses three criteria that adapt to the bedroom: how far a sound stands out from the room, how much it is like a snore, and whether similar sounds come in a row like breaths do. Once there are enough of them, whatever is like a snore close by counts too. Speech, humming, movement, television and coughs are filtered out far better, and more snoring is found. Three presets and one slider per criterion replace the old settings: "Sensitive" also finds quiet snoring, "Balanced" fits most bedrooms and "Loud only" counts loud, regular snoring and hardly anything else. The same values fit every microphone (#9).
- Who listens? You can let a neural network (AI) judge the sounds, which finds more light and uneven snoring and makes fewer mistakes with talking, pets and movement. "Classic with AI" combines it with the rules of the app, "AI" lets it decide alone, and "Classic" does without it. It is one file of 4 MB that your browser downloads once. The app itself still has no internet access, and everything happens on the phone. The analysis shows how much snoring each of the three finds in a night, and what both think of every sound. If a sound doesn't count, the AI often says what it sounds like, such as talking or movement. While the file is on the phone, the AI hears every night, whatever is recorded. As soon as you choose it, it also listens to older nights that were recorded as a whole, while the phone is charging. In History, every night says who judged it and what was recorded of it.
- The dashboard shows how the last sound did on each criterion. When it meets all three, it counts as a snore at that moment and the counter goes up. For the repetition it says how many more like it are needed. While monitoring is off, the dashboard sums up the last night.
- One night, one chart: the dashboard shows the last night from start to end as if it were the waveform of a recording, whatever was recorded. History shows every night like this, the newest one open and the others in small. Red is snoring, grey is no snoring, and hatched is time that was not monitored. A tap selects a section or the nearest episode, and right below you see what it was and can play, share, save or delete it, or analyse its sounds. Two fingers or a double tap look closer.
- One set of settings for all nights. If you change the snore detection in Settings, you first see what that does to your last night: "Not applied yet. Last night: 1 h 58 min of snoring instead of 1 h 48 min, 23 episodes instead of 30". The analysis of a night shows the same trial, and so does the setup test. "Apply" counts all nights again, so the dashboard, History and Stats always agree, and "Undo" takes that back. Nights from before this version stay as they are.
- Analysis of every night: each sound is a dot with its value for each of the three criteria, also if it did not count as a snore, and a tap says why. The slider right below each chart tries another setting, and you see at once what it finds in that night (#9). It works for the longest nights: from the whole night down to a minute with one tap, a double tap or two fingers, and a small chart of the night leads anywhere.
- A complete History: every night from start to stop, without a missing second: the snoring, the time without it, and when and why the app did not listen. All durations add up, and they are the same as on the dashboard and in the statistics. A switch leads from the charts to a list with the same entries, the newest at the top, for screen readers and keyboards, for selecting several, and for showing only the snoring or only the time without it.
- A night can have breaks. If you stop monitoring and go on later, it is still one night everywhere, and it says for how long monitoring was switched off.
- While monitoring, the dashboard shows the sounds of the last two minutes on the same three criteria, so you can see which one is keeping a sound out.
- The room in every chart of the loudness: it is the grey ground, and the limit above it goes with it. A tapped sound says how loud it was and how far above the room, and every night says how loud the room was and when faint snores can be missing because of it.
- If no snoring was detected, the dashboard says how to find out why. The analysis shows what was heard instead, and there you can try other settings, whatever was recorded. Nights without snoring count in the score and the averages.
- Export just what you select in the list in History: single entries, whole nights or parts of them. A long press starts the selection.
- Time without snoring says what was heard instead: talking, coughing, noise and more if the AI listens, otherwise the reason why the sounds did not count.
- Notes for single entries, for example "cat, funny". The list only shows a small sign, and a discreet search above it finds notes and what was heard.
- Mark any part of a night: two borders in the chart, on the dashboard, in History and in the analysis. You can drag them or move them by a second. What is between them can be played, shared, saved as one file or deleted.
- Go through the time without snoring as quickly as through the episodes: tap "No snoring" below the chart, and the arrows lead from one to the next.
- Delete what you want, and nothing else: only the recording of an entry, or the entry with it. Its time is then "Not monitored (deleted)" and counts nowhere. That works for snoring and for time without it, one by one or several at once. If an episode was a false alarm, you can say that it was no snoring.
- Recordings are loud enough when you play, share or save them. A phone records snoring much weaker than music is, so they are raised, without losing quality.
- "Test your setup" in Settings: a 40-second test of the microphone and detection settings. If a single criterion is in the way, it offers a limit that fits. If you move a slider afterwards, the result follows.
- Intensity grades in History: every snoring episode is light, moderate, strong or very strong, shown in color and text. The grade compares it with the room and with your other snoring of recent nights, so it still fits if the phone lies somewhere else. Each night lists how many strong ones it had.
- Play line: a line in the charts shows which moment of the night you hear. Drag it, or tap a sound, to listen from there. It is in the night chart, in the analysis and in the list, where every recording can be paused and has a handle. What was not recorded says so. A recording only plays while you see it: if you leave the app or change the tab, it pauses, and when you come back, History is as you left it and playing goes on from the line. The screen stays on while something plays.
- The AI can listen to older nights that were recorded as a whole. The dashboard says how much is done and, once that was measured on your phone, how long it still takes. It goes on whenever the phone is charging, also after the app was closed, and never gets in the way of the night that is being measured.
- Choose what is recorded: only the episodes, whole nights or nothing. A new installation starts with whole nights and keeps them for a week; whoever updates keeps their choice. With whole nights (about 120 MB for 8 hours) you can listen from any moment, also to sounds that did not count. Any part of a night can be saved as a file (#9). Recordings stay when the settings change.
- Monitoring sessions are now saved, with start, end, monitored time and summary values. Nights recorded before this update are grouped by date but have no score, because their monitored time was never recorded (#14).
- New Stats tab with a nightly snore score from 0 to 100 (lower is better). It is the part of the night spent snoring in percent, with faint snoring counting half and very loud snoring one and a half times. With a chart over a week, month, 3 months or a year, a 7-day average, markers for app updates, and a comparison with the period before (#14).
- Nightly summaries can be exported as CSV and are included in the full ZIP export as `nightly_summaries.csv` (#14).
- Schedule (#13): a reminder notification on selected days that starts monitoring with one tap, and an automatic stop at a set time or after a duration. Android doesn't allow apps to turn on the microphone from the background, so monitoring can't start without that tap.
- When monitoring stops by itself, a silent notification tells how the night was. The dashboard shows it too, and you can listen to it right there.
- Start with one tap: a tile for Android's quick settings and a shortcut on the app icon.
- Recordings no longer fill the phone: they are compressed to an eighth of their size and kept for a week, a month, three months or for good. If you already have recordings from version 1, nothing is deleted until you choose.
- Pauses: while media plays, if you want that, and during calls, also those in other apps, the microphone is off. Nothing is measured or recorded then, and monitoring goes on by itself afterwards. The dashboard, the notification, the charts and the list say so in the same words, for example "Not monitored, 4 min (paused for a call)". A problem, such as a microphone that gave no sound, is red.
- The app speaks German. On Android 13 and later you can choose its language in Android's settings. More languages only need a translated text file, see the README.
- Themed icon for Android 13 and later.
- Backup: save your history, error logs and settings to a `.zip` file anywhere the system file picker can reach, and restore it after a reinstall or on a new phone. You choose which recordings it has: none, those of the episodes, or everything including whole nights, with the size next to each choice. A damaged or wrong file is refused and leaves your data untouched (#18). Monitoring can't start while a backup is being restored, so no night gets lost.

### Changes

- Decibels now follow human hearing, like those of a sound level meter (dB(A)). Deep rumble that nobody hears no longer counts, so a quiet bedroom reads about 30 dB instead of 50 to 60. Phones differ in how sensitive their microphones are, so the app corrects its readings with the faint hiss that every microphone has itself. The values can still be off by about 5 dB. Entries from older versions keep their old values.
- Snores that follow each other without a break of 30 seconds are now one entry with their number, instead of hundreds of short ones. You can choose 10, 20 or 60 seconds instead, and try them on any night. The analysis shows the breaks inside an episode, and says how many there were and how long the longest one was. It appears with the first snore and grows while the snoring goes on. An episode lasts from its first snore to its last one, and that is exactly what its recording has, with everything in between.
- Music on wired or USB headphones no longer pauses detection, because the microphone can't hear it.
- Snoring is noticed with the third snore in a row, about ten seconds after it began. The first ones then count too. With a lower repetition it takes less, and at 1 every single sound counts.
- Your old detection settings are not carried over, because the filters they belong to no longer exist. After the update, a note on the dashboard says so once.
- The CSV export has new columns for the new values and no longer contains the old ones.
- Android's automatic cloud backup now only includes settings, never your history or recordings (#18).
- The dashboard shows "–" instead of a made-up decibel value while monitoring is off (#36).
- Bluetooth permission is only requested when you choose a Bluetooth microphone, and notification permission only once (#22).
- Dates and times follow the language and the 12 or 24 hour setting of the phone. History showed AM and PM to everybody.
- The Back key leads to the dashboard first, and ends a selection in History.
- Every detection slider gets stricter to the right and says what each direction does and whether it is at its default. Further information opens with the info symbol.
- All screens are simpler. Settings fits on one screen and shows what is set without opening anything. Entries in History show time, intensity and length, and open with a tap for the values and to share, save or delete. The Guide is shorter and describes the new detection.
- The measured values of an episode open with a tap on its entry in History. The value called "Peak" was the average level, so there are now both.
- Exported tables say to which monitoring session an episode belongs.
- Smaller app: unused code and resources are removed from release builds.

### Fixes

- If the microphone fails during the night, the app opens it again and says so. Before, it kept waiting without a word, and the rest of the night looked quiet.
- Monitoring that was interrupted overnight is reported and resumed where Android allows it, and the dashboard explains how to keep the phone from stopping it.
- A chosen Bluetooth microphone is now used even if its name contains "phone", such as "Headphones". Android can give a Bluetooth microphone the name of the phone, so on a Fairphone the built-in microphone was always used instead.
- Allowing one permission no longer makes the app forget another one (#22).
- The Bluetooth microphone is released while media playback pauses detection.
- The snore in progress when monitoring stops is now saved instead of being dropped.
- Less sound can get lost while the phone is busy with something else: reading the microphone goes first, and Android holds back four seconds for it.
- If the microphone was refused twice, Android no longer asks. The app now offers the way to its settings instead of a button that does nothing.
- Sharing the table of a long history no longer ends the app.
- If two parts of the app opened the history at the same moment, a screen could miss what was stored after that.
- An export says so if the file could not be written, and leaves nothing of an older, longer file behind.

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
