# How to release a version

F-Droid does nearly everything by itself. Every day it looks for new tags like `v2.0.0`, builds the app from the tagged commit and compares the result with the signed `app-release.apk` of the GitHub release. **Only if both have the same content, it publishes your file with your signature.** Otherwise nothing happens, and everybody keeps the version they have.

The steps are written for 2.0.0. For a later version, replace the numbers.

## What 2.0.0 changes for people with 1.1.1

| | After the update |
| --- | --- |
| Nights, episodes, recordings | All stay. Recordings from 1.1.1 are kept until the user chooses a time in Settings |
| Theme and microphone | Stay |
| Detection settings | Start again with "Balanced", because the old filters no longer exist |
| Loudness (dB) | New values are 20 to 30 dB lower, because they follow human hearing. Old nights keep theirs |
| Back to 1.1.1 | Only by uninstalling, which deletes everything. Android doesn't install an older version over a newer one |

Nothing is lost, and `e2e/end_to_end.py` checks that with the real 1.1.1. Who wants a copy anyway can make it in 1.1.1: **History, share icon, "Complete Package (.zip)"**. It has the table and all recordings. It is for keeping, 2.0.0 can't read it back in. The text of the version ("What's new") says so in its first line. F-Droid shows it before the update, but people with automatic updates don't see it. So the dashboard says once after the update that everything is still there and that the detection settings were reset.

## 1. Prepare

1. Use the last beta for at least one whole night.
2. In `app/build.gradle.kts`, `versionName` is new and `versionCode` is one higher than in the last release. For 2.0.0 that is done (code 4).
3. The app's name needs no change. Only the build type `beta` is called "Snore Detector Beta". The release is "Snore Detector", updates 1.1.1 and is installed next to the beta.
4. Update the texts and pictures, see [below](#texts-and-pictures-on-f-droid). For 2.0.0 that is done.
5. Merge the pull request into `main` with **"Create a merge commit"**, so that everybody who contributed stays in the history.
6. Wait until all checks of the pull request and of `main` are green on GitHub.

## 2. Build and sign on your computer

Use a fresh copy. Files that are not committed would change the result.

```bash
git clone https://github.com/elgrande73/FOSS-snore-detector-android-app snore-release
```

```bash
cd snore-release
```

Put your `keystore.properties` into this folder. It is ignored by git and must never be committed:

```properties
storeFile=/full/path/to/your-key.jks
storePassword=...
keyAlias=...
keyPassword=...
```

It has to be the key of 1.1.1. With another one, neither F-Droid nor any phone accepts the update. Keep a copy of the key and its passwords somewhere else: without them, there can never be an update again.

Build with JDK 17 or 21 and without further options:

```bash
./gradlew clean assembleRelease
```

The signed app is `app/build/outputs/apk/release/app-release.apk`. If Gradle doesn't find the Android SDK, open the folder in Android Studio once, or set `ANDROID_HOME`.

## 3. Check it before anybody gets it

**The signature.** `apksigner` is in the folder `build-tools/<version>` of the Android SDK.

```bash
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

The SHA-256 digest must be `134e479ce6977d81363dd3696fb1ae4dd714c35792045154b235a3a9ebc77da7`.

**The content.** On GitHub, open *Actions*, *Android Release Build*, the newest run of `main`, and download `app-release-unsigned`. Unpack it into this folder:

```bash
python3 fdroid/same_apk.py app/build/outputs/apk/release/app-release.apk app-release-unsigned.apk
```

It must say "The same". F-Droid's own check is a little stricter, but never accepts an app that this one refuses. If it doesn't:

| Different | Reason |
| --- | --- |
| `META-INF/version-control-info.textproto` | Not the same commit |
| `lib/…/*.so` | An NDK is installed. Android then changes these files. Remove it in the SDK Manager and build again |
| `classes.dex` | Leftovers or another version of Java. Take a fresh copy and JDK 17 |
| `baseline.prof` | A commit before the build stopped making this file, because it is not always the same. Take the newest one |

**The update.** On a phone that has 1.1.1 from F-Droid with some recordings:

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

All nights must be there, and an old recording must play. Then monitor for a few minutes.

## 4. Publish on GitHub

Don't push a tag before this step. F-Droid could find it before the signed app is there.

1. On GitHub: *Releases*, *Draft a new release*.
2. Tag: `v2.0.0`, "Create new tag on publish". Target: the commit you have built, normally `main`. `git rev-parse HEAD` shows it.
3. Title: `Snore Detector 2.0.0`. Text: `fastlane/metadata/android/en-US/changelogs/4.txt`.
4. Attach `app-release.apk`. The name must be exactly this one.
5. Mark it as the latest release, not as a pre-release, and publish.

## 5. F-Droid

There is nothing to do. 1.1.0 and 1.1.1 were noticed within a day.

1. After about a day, 2.0.0 is in the [recipe of the app](https://gitlab.com/fdroid/fdroiddata/-/blob/master/metadata/com.aistudio.snoredetector.afkwd.yml).
2. After some more days, it is on the [page of the app](https://f-droid.org/packages/com.aistudio.snoredetector.afkwd/). In between, the [monitor](https://monitor.f-droid.org/builds/build) shows whether the build worked.
3. Look at the texts and pictures there, and update from 1.1.1 on a phone with the F-Droid app.
4. Watch the issues for a week.

## If something goes wrong

* **F-Droid can't build it, or finds a difference.** Nobody notices, 1.1.1 stays. Correct it and release 2.0.1 with code 5.
* **2.0.0 has a serious bug.** Release 2.0.1 with code 5. Until then, an [issue at F-Droid](https://gitlab.com/fdroid/fdroiddata/-/issues) can ask them to recommend 1.1.1 again (`CurrentVersionCode: 3`). That only helps those who have not updated yet.
* **Never** move a published tag, replace a published APK or use a version code twice.

## Texts and pictures on F-Droid

They are in this repository, in `fastlane/metadata/android/en-US` and `de-DE`. F-Droid copies them **from the tag of the newest release**. A change is only visible with the next release, and there is nothing to edit at F-Droid.

| File | What | Limit |
| --- | --- | --- |
| `title.txt` | Name | 50 characters |
| `short_description.txt` | One line below the name | 80 |
| `full_description.txt` | Description. Allows `<b>`, `<i>`, lists | 4000 |
| `changelogs/<versionCode>.txt` | "What's new" of this version, `4.txt` for 2.0.0 | 500, the rest is cut off |
| `images/phoneScreenshots/*.png` | Pictures, in the order of their names | |
| `images/featureGraphic.png` | Banner (only `en-US`) | 1024 x 500 |
| `images/icon.jpg` | Icon (only `en-US`) | |

Count the characters:

```bash
wc -m fastlane/metadata/android/*/*.txt fastlane/metadata/android/*/changelogs/*.txt
```

The pictures are made from the real app with invented nights, in both languages:

```bash
STORE_SCREENSHOTS=1 ./gradlew testDebugUnitTest --tests '*StoreScreenshots' -Proborazzi.test.record=true
```

Look at them before you commit them. **Never rename or remove one, only replace it:** F-Droid [keeps pictures that are gone here](https://gitlab.com/fdroid/fdroidserver/-/work_items/490). That is why three of them still have the names of version 1.

`app/src/main/play` only has the contact for the page of the app. Don't put texts or pictures there, F-Droid would show them in addition.
