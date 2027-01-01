# :band

Records live heart rate from the band, in the background, and stores all of the app's data on the phone.

Everything goes through one object:

```kotlin
val band = Band.get(context)   // is the BandSource
val store = band.store         // is the SampleStore
val more = band.measurements   // is the MeasurementStore: wrist on/off and taps
```

## What :app has to do

1. **Ask for permissions:** request `band.permissions` before setup.
2. **Set up the band:** if `!band.isSetUp`, collect `band.setup.scan()` and pass the user's pick to `band.setup.choose(found)`.
   `Ready` means heart rate, wrist, tap and battery events. `ReadyHeartRateOnly` means recording can start, but the band
   isn't paired: offer to tap the band until it flashes blue and choose it again.
   Pairing replaces the band's one pairing, for example with a computer.
   On `PairingNeeded`, ask the user to forget the band in Bluetooth settings, tap it until it flashes blue, and try again.
   Call `band.stop()` before changing to another band.
3. **Lift the battery limits:** if `!band.isExemptFromBatteryLimits`, explain why and open `band.batteryExemptionRequest()`.
   On Samsung, also offer `band.samsungNeverSleepingAppsScreen()`. If it doesn't open, the path is
   Settings > Battery > Background usage limits > Never sleeping apps (the names vary by One UI version).
   Do both before the first night. Power saving mode can then stay on.
4. **Start:** call `band.start()` while the app is open. Recording then survives closing the app, restarting the phone
   and updating the app, until `band.stop()`.
5. **Delete data:** call `band.stop()` before `store.deleteEverything()`, or the last few samples may be saved after it.

## How it behaves

- After a lost connection it tries twice directly, then waits at low power until the band is back in range.
- If a connected band is silent for 2 minutes, the link is restarted, then less and less often while the silence lasts.
- Samples are saved in batches of 10. Silences over 10 seconds count as gaps, and nothing is filled in.
- Every packet is also stored byte for byte with its arrival time and band, roughly 1 GB a year, so old recordings can be
  decoded again. Nothing is thinned out. Filtering beat intervals belongs to `:metrics`.
- A damaged database is moved aside as `band.db.damaged-<time>`, and only `deleteEverything` removes it.
- While recording runs, it also notes when the phone is unlocked and when its screen goes off (`PHONE_IN_USE`), and nothing
  about what the phone is used for. A phone without a lock screen counts as in use when its screen comes on.
- A job checks about every 15 minutes that recording still runs. If Android refuses to resume it, a notification says so.
- When paired, it also listens to the band's own channels. All their packets are stored. Wrist and tap events are also
  saved as measurements, dated with when the phone received them. A band that says it was taken off isn't reconnected
  over and over.
- `batteryPercent` comes from the standard battery channel and stays null if the band has none. The layout of the band's
  own battery event isn't known yet.
- Recording never sends the band a command. The only ones that exist in the code are a greeting and a motor pulse, sent
  only for `buzz()` or an alarm. **Keep it that way:** some of the band's other commands let it delete stored data.

## Buzzing and the wake alarm

`band.haptics` is the `BandHaptics`. The phone keeps the time and sends each buzz. Nothing is stored on the band.

- Buzzing uses the recording's connection, so it needs recording on and a paired band.
- When the alarm is due, the band buzzes every 8 seconds until the person taps it, presses Stop in the notification, or
  the app calls `stopAlarm()`. Taps within 4 seconds of a buzz are ignored, because the motor might cause them.
- `MeasurementKind.TAP` holds only taps the person may have meant as a mark. Taps while the alarm is going off, or within
  4 seconds of a buzz or of the alarm stopping, are kept only as raw packets.
- With `phoneBackup`, the phone plays its alarm sound if 3 buzzes in a row fail or nobody reacts for 2 minutes. This
  works without recording, Bluetooth or the app being open. It all stops after 10 minutes.
- The sound comes from a notification. If `band.canRingOnPhone` is false, tell the person that the backup is silent
  because notifications are off.
- The alarm survives a phone restart, but only once the phone has been unlocked afterwards.
- The buzz command comes from other projects (see CREDITS.md) and hasn't been tried on the real band yet.

## Storage and backup

`band.store` also implements `MeasurementStore`, `SleepCorrectionStore`, `WorkoutLogStore`, `ChatStore`, `ImportStore`,
`StrengthStore` and `PersonalStore`. Saving a second running
workout throws an `IllegalArgumentException`: end the first one.

`band.backup` is the `DataBackup`. The file holds the whole database, compressed and with a checksum, but **not
encrypted**. While exporting or restoring, the phone needs free space for a second copy of the database. A restore swaps
in the finished file with one rename, so it either happens completely or not at all. Call `band.stop()` and wait for
`Idle` first, or the last few packets land in the restored data. Pairing and the alarm aren't part of it.

A restore also brings back the chat's old ids, so stop an answer that is still being written before restoring.
Otherwise its next `updateChat` could change a restored row.

## Whoop history

`importHistory` reads a person's Whoop export, as a .zip or as separate CSV files, into tables of its own. Each import
replaces the one before, so someone who picks separate files has to pick all of them: importing only the workouts
removes the days. A file with no usable row changes nothing.

## Changing the database

Real recordings exist since version 1. Every new version needs a step in `upgrade` that keeps all data, and a test in
`UpgradeTest` that opens a file made with the old tables. Backups from older versions go through the same step.

## Tests

`./gradlew :band:testDebugUnitTest` runs whole nights against a simulated band. None of this proves behaviour on a real
band or phone.
