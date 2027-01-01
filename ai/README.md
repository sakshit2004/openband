# :ai

The assistant and the insights. Setup in `:app`:

```kotlin
val assistant: Assistant by lazy { OpenBandAssistant(store, corrections, workoutLog, chatStore, OpenRouter(PrivateKeyStore(this)), scope,
    engine = engine, measurements = band.measurements, imports = band.store as ImportStore,
    personal = band.store as PersonalStore, plans = plans) }
val insights: InsightEngine by lazy { PersonalInsights() }
val voice: VoiceInput by lazy { PhoneVoice(this) }
```

Pass the `corrections` and `workoutLog` that rescore the affected days.

- **Entries.** `ModelReader` has a model sort rough wording and point at the person's own words. Times and amounts are read from those words by `Times` and `Entry`, which ask about anything missing or unclear. `RuleReader` does the same for common phrases without a model.
- **Questions.** A model chooses calculations, `FactBuilder` does them, and the model words the answer. `ReplyGuard` checks every figure in it against the facts, and refuses other figures, turned-round differences, causes and diagnoses. The model gets one more try before the phone words the facts itself. It can't catch every wrong opinion, so the screen should show `evidence`.
- **Talking.** With a key, every reply is worded by the model from the facts and from where things stand (`VOICE` in `OpenBandAssistant`). `ReplyGuard` lets figures be rounded with a fitting word, and refuses figures that aren't in the facts, proven causes, diagnoses and claims that something was saved. After two refusals the fixed sentence is used, as it is without a key.
- **A whole day.** `Moments` lays each thing the person says beside the heart rate, stress or workout at that time, and looks for what they didn't mention.
- **Questions.** Up to two open questions are asked together. A rating is asked for once and otherwise kept as a note in their words. A drink that had the same caffeine the last times isn't asked about.
- **Habits, water and weight.** With a `PlanStore` and a `MeasurementStore`, these are read from speech and offered as `Draft.HabitDone` and `Draft.Measured`. A glass counts as 250 ml and says so, and a bottle is asked about. The newest weight also goes to the profile. `PersonalInsights` holds each habit against sleep, resting heart rate and HRV of the next night, after at least 42 answered days. Days of a rest period that the person leaves out don't count as usual.
- **Memory.** With a `PersonalStore` as the last parameter, lasting things the person says about themselves are kept in their exact words and go along with every message. They are listed by `remembered()`, deleted by `forget(id)`, and both also work in the chat. Clearing the chat keeps them.
- **Scores.** `ScoreFacts` puts the results of `MetricsEngine` into words: sleep need, strain target, training load, fitness, sleep rhythm, stress, energy and steps. Imported Whoop values are named as Whoop's and never count as the person's usual.
- **One kept conversation.** Every message is a row in the `ChatStore`, written by `ChatFormat`. Nothing is held in memory: `Talk` repeats the stored steps to go on with unsaved entries after a restart. Undo skips what was changed since.
- **Voice.** `PhoneVoice` uses the phone's own recognizer, and `Dictation` joins its short rounds so that pauses don't end it. Speech goes online only after `start(allowOnline = true)`.
- **Insights.** On the phone and without a model. `LinkFinder` puts what the person said beside what the band measured, from the first days on, and calls it no more than that. `PatternFinder` is strict and needs weeks.
- **What leaves the phone**, only with a key and only to OpenRouter: what the person writes, up to 12 earlier messages from both sides, unsaved entries, and the calculated results or journal entries a question needs. Never recordings. Requests are limited to providers that don't keep data.

`ModelComparison` compares models on made-up messages, and `LiveTalk` has whole conversations with the default one. Both need a key and run only when asked.

`OpenRouter.DEFAULT_MODEL` is moonshotai/kimi-k3.1-pro, chosen on 2026-12-27 from 22 models. It read every item in the 12 hard messages and the 3 long dictated ones, and gave the fullest answers of the finalists. meta/muse-ember-1.1 reads about as well for far less money, but often failed to compare a day with the person's usual.

Requests go to the quickest provider under a price limit, and once more without the limit if that fails. The default routing prefers the cheapest one, which took 10 to 17 seconds where others took 1 (2026-12-28).
