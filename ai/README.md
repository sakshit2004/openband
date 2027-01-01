# :ai

The assistant and the insights. Setup in `:app`:

```kotlin
val assistant: Assistant by lazy { OpenBandAssistant(store, corrections, workoutLog, chatStore, OpenRouter(PrivateKeyStore(this)), scope,
    engine = engine, measurements = band.measurements, imports = band.store as ImportStore,
    personal = band.store as PersonalStore, plans = plans, foods = foods, strength = band.store as StrengthStore,
    haptics = band.haptics, reminders = reminders, training = training) }
val insights: InsightEngine by lazy { PersonalInsights() }
val voice: VoiceInput by lazy { PhoneVoice(this, openRouter) } // the same OpenRouter as above
```

Pass the `corrections` and `workoutLog` that rescore the affected days.

- **Entries.** `ModelReader` has a model sort rough wording and point at the person's own words. Times and amounts are read from those words by `Times` and `Entry`, which ask about anything missing or unclear. `RuleReader` does the same for common phrases without a model.
- **Questions.** A model chooses calculations, `FactBuilder` does them, and the model words the answer. `ReplyGuard` checks every figure in it against the facts, and refuses other figures, turned-round differences, causes and diagnoses. The model gets one more try before the phone words the facts itself. It can't catch every wrong opinion, so the screen should show `evidence`.
- **Talking.** With a key, every reply is worded by the model from the facts and from where things stand (`VOICE` in `OpenBandAssistant`). `ReplyGuard` lets figures be rounded with a fitting word, and refuses figures that aren't in the facts, proven causes, diagnoses and claims that something was saved. After two refusals the fixed sentence is used, as it is without a key.
- **A whole day.** `Moments` lays each thing the person says beside the heart rate, stress or workout at that time, and looks for what they didn't mention.
- **Filling in.** With a key, whatever is clear is stored right after the reply, with Undo for all of it or for one card. Without a key it is offered with a Save button. Ratings come from plain words ("exhausted") or are kept as a note. An ordinary drink or a named meal without a time gets a usual amount or hour, and its words say "assumed". Other unclear times, amounts and nights are asked about, at most two at a time. The same thing told twice, or already entered by hand, is stored once.
- **Corrections.** The model gets the list of what was filled in lately and can point at one entry to change or take out. What the person doesn't mention stays as it was. Undoing a correction brings the earlier entry back.
- **Food and sets.** A meal is named in a few plain words without its time, and gets the person's own numbers, or an estimate by the model that is dropped when its parts don't add up. Sets of a workout count only with numbers the person said. A workout without a time gets the one the band saw that day, if there is only one.
- **Last night and today so far** go along with every reply (`Moments.soFar`), so that what the person says can always meet what was measured, from the first night on.
- **Habits, water and weight.** With a `PlanStore` and a `MeasurementStore`, these are read from speech as `Draft.HabitDone` and `Draft.Measured`. A glass counts as 250 ml and says so, and a bottle is asked about. The newest weight also goes to the profile. `PersonalInsights` holds each habit against sleep, resting heart rate and HRV of the next night, after at least 42 answered days. Days of a rest period that the person leaves out don't count as usual.
- **Setting things up.** Goals, new habits, rest days, trips, the wake alarm, reminders, the profile, blood pressure, glucose, gym routines, training plans, and starting or finishing a workout. `ModelReader` only notices that there is something to set up. `SetupReader` then has the model sort it, checks it against the person's words and asks for what is missing. Targets, times, readings and weights must be theirs. Only the exercises and days of a routine or plan they asked for may be thought up. `Setup` stores it, keeps what was there before, and undoes it only if nobody changed it since. A plan replaces another one only after a yes. Medicine and cycle entries are refused.
- **Memory.** With a `PersonalStore` as the last parameter, lasting things the person says about themselves are kept in their exact words and go along with every message. They are listed by `remembered()`, deleted by `forget(id)`, and both also work in the chat. Clearing the chat keeps them.
- **Scores.** `ScoreFacts` puts the results of `MetricsEngine` into words: sleep need, strain target, training load, fitness, sleep rhythm, stress, energy and steps. Imported Whoop values are named as Whoop's and never count as the person's usual.
- **One kept conversation.** Every message is a row in the `ChatStore`, written by `ChatFormat`. Nothing is held in memory: `Talk` repeats the stored steps to go on with unsaved entries after a restart. Undo skips what was changed since.
- **Voice.** With `start(record = true)`, `WholeMessage` records everything in memory, packed without loss by `Flac`, and `OpenRouter.transcribe` turns it into text in one go. The recording is dropped once its text is there, and is never written to a file. Without a network it waits for another try. Only when the person didn't agree to recording, `PhoneVoice` uses the phone's own recognizer, and `Dictation` joins its short rounds, which can lose words between them.
- **Insights.** On the phone and without a model. `LinkFinder` puts what the person said beside what the band measured, from the first days on, and calls it no more than that. `PatternFinder` is strict and needs weeks.
- **What leaves the phone**, only with a key and only to OpenRouter: what the person writes, up to 12 earlier messages from both sides, the entries filled in lately, last night's and today's figures and entries, and the calculated results or journal entries a question needs. When something is to be set up, also the goals, habits, rest days, alarm, reminders, routines and training plan there are, and whether a trip is planned. Stored profile values (except weight, for a question about it), blood pressure and glucose are not sent, only what the person says about them in the chat. Also the recording of a spoken message, if the person agreed to that. Never medicine, cycle data, routes, or the raw heart rate. Requests are limited to providers that don't keep data.

`ModelComparison` compares models on made-up messages, and `LiveTalk` has whole conversations with the default one. Both need a key and run only when asked.

`OpenRouter.DEFAULT_MODEL` is moonshotai/kimi-k3.1-pro, chosen on 2026-12-27 from 22 models. It read every item in the 12 hard messages and the 3 long dictated ones, and gave the fullest answers of the finalists. meta/muse-ember-1.1 reads about as well for far less money, but often failed to compare a day with the person's usual.

Requests go to the quickest provider under a price limit, and once more without the limit if that fails. The default routing prefers the cheapest one, which took 10 to 17 seconds where others took 1 (2026-12-28).

Speech was compared on 2027-01-01 with 24 clips of real people talking freely with an accent (one public set of English from Nepal), as recorded and made quiet, echoing and noisy. Share of words wrong, with the set's own transcripts, which have mistakes too, as the truth:

| Model | As recorded | Quiet, echo, noise |
|---|---|---|
| google/gemini-helium, told what it listens to | 8% | 19% |
| google/gemini-4-hydrogen, same | 11% | 27% |
| microsoft/mai-transcribe-2.5 | 13% | 23% |
| cohere/transcribe-2 | 13% | 27% |
| assemblyai/universal-3-6-pro | 14% | 29% |
| elevenlabs/scribe-v3 (AAC) | 14% | 31% |
| mistralai/voxtral-small-transcribe-3-1, used before | 17% | 35% |

A few requests of some models failed, so their rows miss up to three clips. Only the mix of quiet and noise did harm: a low level alone, or AAC instead of FLAC, changed little. Synthetic voices are no test: every model got nearly all of their words. `LISTENING_MODEL` comes first and `SPEECH_MODEL` takes over when it fails.
