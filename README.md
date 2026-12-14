# SunSteel for Android

SunSteel is a native Android training log written in Kotlin. It uses Android views and stores records in app-private JSON. The app runs offline and needs no server or account.

<table>
  <tr>
    <td><img src="docs/screenshots/home.png" alt="Workouts tab: shake stepper, weight tile and the consistency calendar with shake outlines" width="200"></td>
    <td><img src="docs/screenshots/exercise.png" alt="Exercise page: logging panel with last session, record to beat, weight and reps steppers" width="200"></td>
    <td><img src="docs/screenshots/exercise-graph.png" alt="Exercise progress graph of estimated one-rep max" width="200"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/weight.png" alt="Body weight page: today's weigh-in and the trend graph" width="200"></td>
    <td><img src="docs/screenshots/cardio.png" alt="Cardio tab: runs with time, pace and effort" width="200"></td>
    <td></td>
  </tr>
</table>

Screenshots show sample data.

## Install

Download `SunSteel-<version>.apk` from the [latest release](https://github.com/s-bhatla/SunSteel/releases/latest) on your phone and open it; Android asks once to allow installs from your browser or file manager. Releases are signed with the same key, so each new one installs over the last and keeps your history. A debug build from Android Studio uses a different key: Android will not update it with a release APK, and switching means uninstalling, which deletes the app's data. Use **Export history** first.

After that, **Check for updates** in the overflow menu finds newer releases on GitHub. It shows what's new, downloads the APK, checks it against the release's SHA-256 digest, and hands it to Android's installer. The first time, Android asks you to allow SunSteel to install apps; the download then continues on its own. Android shows its own install prompt, and on Android 12 and later updates after the first can install without it. The app closes when the update is in; open it again.

## Build

Open this directory in Android Studio. Use a JDK 17 and install Android SDK Platform 36. The app runs on Android 8.0 and later.

```powershell
.\gradlew.bat :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

A signed release build reads its key from `keystore.properties` in the project root, which git ignores:

```properties
storeFile=C:/path/to/sunsteel-release.jks
storePassword=…
keyAlias=sunsteel
keyPassword=…
```

```powershell
.\gradlew.bat :app:assembleRelease
```

The signed APK is written to `app/build/outputs/apk/release/app-release.apk`. Without `keystore.properties` the release build is unsigned. Keep the keystore and its passwords backed up: an app update must be signed with the same key, so losing it means users can only install a new version after uninstalling.

The overflow menu (⋮) in the top app bar holds **New workout**, **Export history**, **Appearance**, which switches between Ember Steel and Red Oxide and remembers the choice, and **Check for updates**.

**Export history** saves a zip wherever you pick in the system file picker. It contains `sunsteel.json`, a complete backup including custom exercises and their photos, plus `sets.csv`, `cardio.csv`, `daily.csv` (body weight and protein shakes per day) and `metrics.csv` (folder, metric, unit, date and value) for spreadsheets. Dates and times are local, and numbers use a dot as the decimal separator.

## Run on the emulator

Install the emulator and the API 36 image once:

```powershell
sdkmanager "emulator" "system-images;android-36;google_apis;x86_64"
```

Then build, install, and launch:

```powershell
.\scripts\run-emulator.cmd
```

The script reads `sdk.dir` from `local.properties` and needs `JAVA_HOME` set to a JDK 17. It creates the `SunSteel_API_36` virtual device (Pixel 8) on first run and reuses an emulator that is already running. Pass `-NoBuild` to relaunch the installed build. `run-emulator.cmd` starts the PowerShell script with a per-process execution-policy bypass, so it works where `.ps1` scripts are blocked.

## Logging

The app starts with your seven Work IT routines already set up as workouts (Neck Winny, SV Push, SV shoulders, SV abs, SV back & biceps, SV legs and SV Forearms), each with its exercises in order and nothing logged. Stretches sit in the workout for the muscles they target: wall angels open SV shoulders as a warm-up; the lunge and pancake stretches open SV legs as short holds (2 × 5–30 s) before squats; the chest, lat and figure-four stretches close SV Push, SV back & biceps and SV legs. Return to a workout each time you train; **New workout** in the ⋮ menu adds another, empty or from a routine, at the top of the list. Press and hold an exercise in a workout and drag it to reorder; its ⋮ menu still offers Move up and Move down. Workouts on the Workouts tab move the same way. **Sort workouts** in the home ⋮ menu chooses between most recently trained first and your order, which keeps workouts where you put them as you log; dragging a workout while sorted by recent activity switches to your order, starting from the list as shown. Log reps and load for counted exercises or seconds for timed exercises, using the −/+ steppers or the keyboard; the keyboard's Done key adds the set. The steppers start from the last set you logged for that exercise, in any workout. Tag warm-ups with **Easy set** and sets whose last rep broke down with **Lost form**. The logging panel shows your last session and the record to beat at the entered weight. A set that sets a new record is announced and tagged **Best**.

Each exercise has one page: the logging panel and today's sets, then personal bests, a dated history of every earlier day in any workout, muscles, and form notes. Logged sets are read-only; edit or delete one from its ⋮ menu. Tapping a personal best scrolls to that day in the history.

The progress graph groups lifts by preceding exercises, shown as an arrow sequence, and resets that order each training day. Stretches are left out of that order, so holding one before a lift never splits the lift's line or its personal bests, and a stretch's own graph is not split by order. The eight seeded stretches and mobility drills (pancake, figure-four, lunge, chest and lat stretches, wall angels, neck rotation and hang) are marked as stretches; tick **Stretch** when creating or editing an exercise to mark your own. Their sets are logged like any other. Clean work sets can be compared by reps at a fixed weight, weight at a fixed rep count, or an estimated single-rep max. The estimate uses the Mayhew equation, 1RM = 100 × weight ÷ (52.2 + 41.9 × e^(−0.055 × reps)), on sets of 1 to 15 reps. Epley adds the same share of the weight for every rep, so it overestimates sets of 12 to 15; Mayhew's curve flattens there, and it was among the best equations over sets of 2 to 30 reps in [Mayhew et al. (2008)](https://www.unm.edu/~rrobergs/478PredictionAccuracy.pdf). A record can be the best at its own weight or rep count, so 35 kg × 10 and 40 kg × 8 can both appear. The workout graph indexes each series to its first result so different units can share a plot. Both axes carry numbers over a light grid: values at round steps on the left, dates on whole days, weeks or months along the bottom. Tap a point for its set; **Show sets** jumps to that day in the exercise history, or to the session in the cardio list. Pinch to zoom, drag to pan, and double-tap to reset. The info button explains how the current metric is calculated.

Unsaved form input survives rotation and theme changes, and leaving an edited form asks before discarding it.

Cardio captures time, distance where relevant, date and effort. Pace is derived from time and distance.

The Metrics tab, left of Workouts, keeps any health number you track over time, such as LDL or waist size. Group metrics in folders, such as Cholesterol or Body measurements; **New folder** sits under the folder list and **New metric** under a folder's metrics. Each metric has a name and a unit: pick one from the list, choose **Custom** to type your own, or choose **No unit**. Changing a metric's unit later relabels its values without converting them. Press and hold a folder or a metric and drag it to reorder; new ones go to the bottom. A metric's page works like the Body weight page: log one value per day for today or, with **Change day**, a missed day, and see a trend graph and a dated history with the change since the value before. The app still opens on Workouts.

The top of the Workouts tab holds only today's controls. The shake stepper's **+** adds a protein shake and **−** removes one. Its badge shows today's count, outlined the same way as today's calendar square. The weight tile opens the Body weight page and shows today's weight once you have logged it. On that page you log one weight per day, starting from your latest weigh-in; **Change day** fills in a missed day. The page also shows a trend graph and a dated history with the change since the previous weigh-in.

The seeded exercise library and routines come from the supplied Work IT screenshots. Training history starts empty. The routines are set up once per install, and only if it has no workouts yet, so deleting one does not bring it back; sample entries from earlier builds are removed at the same time. Installs set up with the older separate Stretches workout have each stretch moved, with its logged sets, into its new workout once on update; the Stretches workout goes away when it is empty. Uninstalling the app clears its local history.

The interface typeface is [Barlow](https://github.com/jpt/barlow), bundled under the SIL Open Font License 1.1. The license ships in `app/src/main/assets/licenses/barlow-OFL.txt`.

Form photos for 51 of the 55 seeded exercises come from the public-domain [free-exercise-db](https://github.com/yuhonas/free-exercise-db), resized to 720 px. Neck rotation, wall angels, reverse plank and semi-circle bridges have no matching photo. The exercise notes are the cues from the original Work IT screenshots, kept verbatim. Installs that already had the library pick up photos, and notes for exercises whose notes were blank, on next launch.

Below the controls sits a consistency calendar for the past year, one block per month, with every weekday named down the left: red-orange for workout days, amber for cardio, and a split square for days with both. Protein shake days are outlined in the theme's light steel: a full outline for two or more shakes, a thinner, dimmer one for a single shake, and none for no shake. Tap a day to open it; tapping a shake day lets you correct its count, and tapping a day with nothing logged lets you log its shakes or body weight.
