package com.openband.app.ai

import com.openband.app.model.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject

internal val ZONE: ZoneId = ZoneId.of("America/Phoenix")
internal fun at(text: String): Long = LocalDateTime.parse(text).atZone(ZONE).toInstant().toEpochMilli()

/** All data here is made up. */
internal class FakeStore(val days: List<DailyMetrics> = emptyList(), val exercise: List<Workout> = emptyList(), val beats: List<HeartSample> = emptyList()) : SampleStore, SleepCorrectionStore, WorkoutLogStore {
    val journal = mutableListOf<JournalEntry>()
    val corrections = mutableMapOf<LocalDate, SleepCorrection>()
    val logged = mutableListOf<LoggedWorkout>()
    var failWorkouts = false
    private var ids = 0L
    override suspend fun addJournalEntry(entry: JournalEntry) = (++ids).also { journal += entry.copy(id = it) }
    override suspend fun deleteJournalEntry(id: Long) { journal.removeAll { it.id == id } }
    override fun journal(startMs: Long, endMs: Long) = flowOf(journal.filter { it.timeMs in startMs until endMs })
    override fun daily(from: LocalDate, to: LocalDate) = flowOf(days.filter { it.date in from..to })
    override fun workouts(startMs: Long, endMs: Long) = flowOf(exercise.filter { it.startMs in startMs until endMs })
    override suspend fun saveSleepCorrection(correction: SleepCorrection) { corrections[correction.date] = correction }
    override suspend fun deleteSleepCorrection(date: LocalDate) { corrections.remove(date) }
    override fun sleepCorrections(from: LocalDate, to: LocalDate) = flowOf(corrections.values.filter { it.date in from..to })
    override suspend fun saveLoggedWorkout(workout: LoggedWorkout): Long {
        require(!failWorkouts)
        if (workout.id != 0L) { logged.replaceAll { if (it.id == workout.id) workout else it }; return workout.id }
        return (++ids).also { logged += workout.copy(id = it) }
    }
    override suspend fun deleteLoggedWorkout(id: Long) { logged.removeAll { it.id == id } }
    override fun loggedWorkouts(startMs: Long, endMs: Long) = flowOf(logged.toList())
    override fun runningWorkout() = flowOf(logged.find { it.endMs == null })
    override suspend fun addSamples(samples: List<HeartSample>) = TODO()
    override suspend fun samples(startMs: Long, endMs: Long) = beats.filter { it.timeMs in startMs until endMs }
    override fun latestSample(): Flow<HeartSample?> = TODO()
    override suspend fun gaps(startMs: Long, endMs: Long) = TODO()
    override suspend fun saveDaily(metrics: DailyMetrics) = TODO()
    override suspend fun replaceWorkouts(startMs: Long, endMs: Long, workouts: List<Workout>) = TODO()
    val person = MutableStateFlow(UserProfile())
    override fun profile() = person
    override suspend fun saveProfile(profile: UserProfile) { person.value = profile }
    override suspend fun deleteEverything() = TODO()
}

/** One reading every 20 seconds of [from] until [to]. [bpm] gets the minute of the day. */
internal fun beats(from: String, to: String, bpm: (Int) -> Int): List<HeartSample> = (at(from) until at(to) step 20_000L).map { t ->
    val time = java.time.Instant.ofEpochMilli(t).atZone(ZONE)
    val b = bpm(time.hour * 60 + time.minute)
    HeartSample(t, b, listOf(60_000 / b, 60_000 / b + 12))
}

internal class FakePersonal : PersonalStore {
    val rows = MutableStateFlow(emptyList<PersonalItem>())
    private var ids = 0L
    override suspend fun savePersonal(item: PersonalItem): Long = if (item.id == 0L) (++ids).also { rows.value += item.copy(id = it) } else item.id.also { rows.value = rows.value.map { r -> if (r.id == item.id) item else r } }
    override suspend fun deletePersonal(id: Long) { rows.value = rows.value.filter { it.id != id } }
    override fun personal(kind: String, startMs: Long, endMs: Long) = rows.map { l -> l.filter { it.kind == kind && it.timeMs in startMs until endMs } }
}

internal class FakeMeasurements : MeasurementStore {
    val all = MutableStateFlow(emptyList<Measurement>())
    override suspend fun addMeasurements(measurements: List<Measurement>) { all.value = (all.value.filter { a -> measurements.none { it.timeMs == a.timeMs && it.kind == a.kind && it.source == a.source } } + measurements).sortedBy { it.timeMs } }
    override suspend fun deleteMeasurement(measurement: Measurement) { all.value = all.value - measurement }
    override fun measurements(kind: String, startMs: Long, endMs: Long) = all.map { l -> l.filter { it.kind == kind && it.timeMs in startMs until endMs } }
}

/** Keeps the words in the journal, like the app. */
internal class FakeFoods(private val store: FakeStore) : FoodLog {
    val numbers = mutableMapOf<Long, FoodNumbers>()
    override fun foods(startMs: Long, endMs: Long) = flowOf(store.journal.filter { it.kind == JournalKind.MEAL && it.timeMs in startMs until endMs }.map { FoodEntry(it.timeMs, it.note.orEmpty(), numbers[it.id], it.id) })
    override suspend fun saveFood(entry: FoodEntry): Long {
        if (entry.id != 0L) deleteFood(entry.id)
        return store.addJournalEntry(JournalEntry(entry.timeMs, JournalKind.MEAL, 1.0, entry.what)).also { id -> entry.numbers?.let { numbers[id] = it } }
    }
    override suspend fun deleteFood(id: Long) { store.deleteJournalEntry(id); numbers.remove(id) }
}

internal class FakeStrength(private val store: FakeStore) : StrengthStore {
    private val all = MutableStateFlow(emptyList<StrengthSet>())
    private var ids = 0L
    val left get() = all.value.filter { s -> store.logged.any { it.id == s.workoutId } }
    override suspend fun saveSet(set: StrengthSet): Long { val id = if (set.id == 0L) ++ids else set.id; all.value = all.value.filter { it.id != id } + set.copy(id = id); return id }
    override suspend fun deleteSet(id: Long) { all.value = all.value.filter { it.id != id } }
    override fun setsOf(workoutId: Long) = flowOf(left.filter { it.workoutId == workoutId })
    override fun sets(startMs: Long, endMs: Long) = flowOf(left.filter { it.timeMs in startMs until endMs })
}

internal class FakePlans(vararg names: String) : PlanStore {
    val habits = MutableStateFlow(names.mapIndexed { i, n -> Habit(n, 0, id = i + 1L) })
    val answers = MutableStateFlow(emptyList<HabitAnswer>())
    val goals = MutableStateFlow(emptyList<Goal>())
    val rests = MutableStateFlow(emptyList<RestPeriod>())
    override fun habits() = habits
    private var ids = 100L
    private fun <T> MutableStateFlow<List<T>>.keep(new: T, id: Long, idOf: (T) -> Long): Long { value = if (value.any { idOf(it) == id }) value.map { if (idOf(it) == id) new else it } else value + new; return id }
    override suspend fun saveHabit(habit: Habit) = (if (habit.id == 0L) ++ids else habit.id).let { habits.keep(habit.copy(id = it), it, Habit::id) }
    override suspend fun deleteHabit(id: Long) { habits.value = habits.value.filter { it.id != id }; goals.value = goals.value.filter { it.habitId != id } }
    override fun habitAnswers(from: LocalDate, to: LocalDate) = answers.map { l -> l.filter { it.date in from..to } }
    override suspend fun answerHabit(habitId: Long, date: LocalDate, done: Boolean?) {
        answers.value = answers.value.filterNot { it.habitId == habitId && it.date == date } + listOfNotNull(done?.let { HabitAnswer(habitId, date, it) })
    }
    override fun goals() = goals
    override suspend fun saveGoal(goal: Goal) = (if (goal.id == 0L) ++ids else goal.id).let { goals.keep(goal.copy(id = it), it, Goal::id) }
    override suspend fun deleteGoal(id: Long) { goals.value = goals.value.filter { it.id != id } }
    override fun rests() = rests
    override suspend fun saveRest(rest: RestPeriod) = (if (rest.id == 0L) ++ids else rest.id).let { rests.keep(rest.copy(id = it), it, RestPeriod::id) }
    override suspend fun deleteRest(id: Long) { rests.value = rests.value.filter { it.id != id } }
    private val trip = MutableStateFlow<Trip?>(null)
    override fun trip() = trip
    override suspend fun saveTrip(trip: Trip?) { this.trip.value = trip }
}

internal class FakeTraining : TrainingStore {
    val routines = MutableStateFlow(emptyList<Routine>()); val plan = MutableStateFlow<TrainingPlan?>(null); val choices = MutableStateFlow(emptyMap<LocalDate, PlanChoice>())
    private var ids = 0L
    override fun routines() = routines
    override suspend fun saveRoutine(routine: Routine): Long { val id = if (routine.id == 0L) ++ids else routine.id; routines.value = routines.value.filter { it.id != id } + routine.copy(id = id); return id }
    override suspend fun deleteRoutine(id: Long) { routines.value = routines.value.filter { it.id != id } }
    override fun routineOf(workoutId: Long) = flowOf(null)
    override suspend fun startRoutine(workoutId: Long, routineId: Long) = TODO()
    override fun trainingPlan() = plan
    override suspend fun saveTrainingPlan(plan: TrainingPlan?) { this.plan.value = plan; choices.value = emptyMap() }
    override fun planChoices() = choices
    override suspend fun choose(date: LocalDate, choice: PlanChoice?) { choices.value = if (choice == null) choices.value - date else choices.value + (date to choice) }
}

internal class FakeHaptics(var allows: Boolean = true) : BandHaptics {
    override val access = MutableStateFlow(HapticsAccess.READY)
    override suspend fun buzz() = error("never from a chat")
    override val alarm = MutableStateFlow<WakeAlarm?>(null)
    override fun saveAlarm(alarm: WakeAlarm?): Boolean { if (allows) this.alarm.value = alarm; return allows }
    override val alarmState = MutableStateFlow<AlarmState>(AlarmState.Off)
    override fun goOffNow() = error("never from a chat")
    override fun stopAlarm() = error("never from a chat")
}

internal class FakeReminders : Reminders {
    override val settings = MutableStateFlow(ReminderSettings())
    override fun save(settings: ReminderSettings) { this.settings.value = settings }
    override val allowed = MutableStateFlow(true)
    override fun askPermission() = error("never from a chat")
}

internal class FakeChat : ChatStore {
    val rows = MutableStateFlow(emptyList<ChatRow>())
    private var ids = 0L
    override suspend fun addChat(row: ChatRow) = (++ids).also { id -> rows.value += row.copy(id = id) }
    override suspend fun updateChat(id: Long, body: String) { rows.value = rows.value.map { if (it.id == id) it.copy(body = body) else it } }
    override fun chat(latest: Int) = rows.map { it.takeLast(latest) }
    override suspend fun clearChat() { rows.value = emptyList() }
}

/** Talks to the assistant and waits for each reply. */
internal class Person(val chat: FakeChat = FakeChat(), scope: CoroutineScope, make: (ChatStore, CoroutineScope) -> OpenBandAssistant) {
    val assistant = make(chat, scope)
    suspend fun all() = assistant.messages(1000).first()
    suspend fun last() = all().last()
    suspend fun send(text: String): AssistantReply { assistant.reply(text); return last().reply!! }
    suspend fun startOver() = assistant.clearChat()
}

internal class FakeModel(on: Boolean = false, val reply: (String, String) -> String = { _, _ -> error("not expected") }) : LanguageModel {
    override val enabled = MutableStateFlow(on)
    val sent = mutableListOf<String>()
    override suspend fun enable(key: String) = KeyCheck.ACCEPTED.also { enabled.value = true }
    override fun disable() { enabled.value = false }
    override suspend fun generate(system: String, user: String, schema: JsonObject?): String { sent += user; return reply(system, user) }
}

internal fun night(date: String, from: String, to: String) = DailyMetrics(
    LocalDate.parse(date), sleep = SleepSession(at(from), at(to), listOf(StageSpan(at(from), at(to), SleepStage.ASLEEP)), 0.9), coverage = 0.9,
)
