# Privacy

OpenBand has no account, no server of its own, no ads and no tracking. What it records is stored in the app's private
storage on your phone, and Android's cloud backup is turned off for it.

## What leaves the phone

| What | Where to | When |
|---|---|---|
| A request for the newest version, with nothing about you in it. GitHub sees your IP address, as any website does | GitHub | At most once an hour while the app is open, and about every 12 hours in the background. Builds made from the source don't ask. If you saved a GitHub key in version 0.13.0 or older, it is sent to GitHub only while the open address finds nothing, and the app deletes it once that address works |
| What you write or say to the assistant, up to 12 earlier messages, unsaved entries, what it remembers about you, and the results or journal entries a question needs. Also, with every message: last night's sleep, recovery and heart rate figures, today's strain, stress, steps and workouts, and what you logged today, including food and water. The names of your habits and whether you are taking a break go along too. Your weight, goals and habit answers go only when they fit what you say. When you ask it to set something up, also your goals, habits, rest days, alarm, reminders, routines and training plan, and whether a trip is planned | [OpenRouter](https://openrouter.ai) and the AI provider it picks | Only after you add your own OpenRouter key. The app asks for providers that don't keep data. Heart rate recordings, medicine, the cycle log and routes are never sent |
| The recording of what you say to the assistant | OpenRouter and a transcription provider that promises not to keep it | Only if you agree to it in the app. The app keeps it in memory only until the text is there |
| Your speech | Your phone's speech service | Only if you allow online recognition. Otherwise speech is turned into text on the phone |
| Sleep, workouts and heart rate | Health Connect, on your phone | Only for the kinds you turn on |

With your permission, the app also reads steps, weight, blood pressure and glucose from Health Connect. Stored blood
pressure and glucose readings are never sent. If you tell the assistant a reading, those words go to OpenRouter like the
rest of the chat. Steps and weight go to the assistant's provider as the table says.

The OpenRouter key is stored on the phone and sent only to OpenRouter.

## Files you save

Backups, exported tables, summaries and the dashboard are ordinary files, and **not encrypted**. A backup holds
everything the app stored, including the chat. Think about where you keep them and who you send them to.

## Location

The app uses location only to record the route of a workout, only while it runs, and only if you turn that on.

## Deleting

"Delete everything" in the app removes your data from its storage. It doesn't remove files you saved elsewhere, what
you sent to OpenRouter, or what the app already wrote to Health Connect. Use "Take back what
was written" on the Health Connect page for that.
