# OpenBand

An Android app that records live heart rate from a WHOOP 5.0 band you own and turns it into sleep, recovery, strain and
stress scores. It needs no account and no membership, and your recordings stay on your phone.

> **Early and experimental.** It has been used with one WHOOP 5.0 and one Samsung phone. It is not a medical device, so
> don't make health decisions from its numbers.

OpenBand is an independent project. It is not affiliated with, endorsed by or connected to WHOOP, Inc. "WHOOP" is their
trademark and is used here only to say which band the app works with. Use the app only with a band that belongs to you,
and check the terms that apply to you.

## What it does

- Records heart rate and the time between beats in the background, day and night.
- Works out sleep, recovery, strain, stress, heart rate variability and training load on the phone.
- Logs workouts, meals, medicine, habits, weight and a journal.
- Buzzes the band as a silent alarm. This is not confirmed on a real band yet.
- Reads a WHOOP export you downloaded yourself, so older days stay visible.
- Has an optional assistant that uses your own [OpenRouter](https://openrouter.ai) key. Tell it about your day, by voice or in
  writing, and it fills in meals, workouts, sleep, water, weight and habits, and sets goals, alarms, reminders and plans.

## What it can't do

- The band gives an app without a WHOOP membership only heart rate, beat intervals, wrist, tap and battery events. The
  app has no movement, skin temperature or blood oxygen, and doesn't try to get around that lock.
- It doesn't guess light, deep or REM sleep.
- **The scores suit one person best.** Recovery, strain, sleep score and sleep need use formulas fitted on one person's
  year of WHOOP scores (`Calibration.kt` and `SleepNeeds.kt` in `metrics/`). Expect them to be further off for you.

A value that wasn't measured is shown as missing, never made up.

## Install

You need Android 12 or newer.

1. Download the newest APK from the [`updates` branch](../../tree/updates) and open it on your phone.
2. Allow the installation when Android asks.
3. Follow the setup in the app. Pairing replaces the band's current pairing, for example with the WHOOP app.

The app looks for new versions on that branch and asks before it installs one.

## Build it yourself

You need JDK 17 or newer and the Android SDK with platform 36. Set `ANDROID_HOME`, or `sdk.dir` in `local.properties`.

```
./gradlew assembleDebug                                                  # app/build/outputs/apk/debug/
./gradlew testDebugUnitTest :core:model:test :metrics:test               # every test
gradle -p tools/jvm-check test                                           # scores only, without the Android SDK
```

Your build is signed with your own key. Android therefore can't install it over a published version or the other way
round, and in-app updates are off in it. Save a backup in the app before you switch, because uninstalling deletes the
data.

## How the code is organised

| Folder | What it holds |
|---|---|
| `app/` | Puts the modules together: setup, updates, reminders, Health Connect |
| `core/model/` | Shared types and interfaces, plain Kotlin |
| `band/` | Bluetooth, background recording and storage ([notes](band/README.md)) |
| `metrics/` | The scores, plain Kotlin |
| `ui/` | The screens, in Jetpack Compose |
| `ai/` | The assistant and insights ([notes](ai/README.md)) |

Feature modules depend on `core/model` only, never on each other. Versions are in `gradle/libs.versions.toml`.

## More

- [What data the app keeps and sends](PRIVACY.md)
- [How to contribute](CONTRIBUTING.md)
- [Credits and other licences](CREDITS.md)

## Licence

Copyright (C) 2026 the OpenBand contributors.

[GNU Affero General Public License, version 3](LICENSE). The files listed in [CREDITS.md](CREDITS.md) keep their own.

## Releasing an update (maintainer)

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Put the private signing key at `~/.android/debug.keystore` and run `./gradlew assembleRelease`. The key is not in this
   repository and must never be. Without that same key, updates don't install.
3. `ANDROID_HOME=... tools/publish-update.sh app/build/outputs/apk/release/app-release.apk "What changed."`

The script refuses a wrong signing key, a debug build and a version that isn't newer.
