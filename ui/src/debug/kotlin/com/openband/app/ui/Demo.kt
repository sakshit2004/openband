package com.openband.app.ui

import com.openband.app.model.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * Made-up data for previews and tests. It is in the debug source set only, and nothing in the app
 * may use it: an installed app shows real readings or none.
 */
internal enum class DemoDay { TYPICAL, PATCHY_NIGHT, UNREAD_NIGHT, FIRST, /** A year of days. */ YEAR, /** Three nights, too few for most things. */ FEW }

internal val demoZone: ZoneId = ZoneId.of("UTC")
internal val demoToday: LocalDate = LocalDate.of(2026, 3, 18)
internal val demoNow: Long = at(LocalDateTime.of(2026, 3, 18, 17, 40))

private fun at(t: LocalDateTime) = t.atZone(demoZone).toInstant().toEpochMilli()
internal fun LocalDate.time(h: Int, m: Int) = at(atTime(h, m))

internal class DemoBand(initial: BandState = BandState.Connected("Demo", 64, true), private val now: () -> Long = { demoNow }) : BandSource {
    override val state = MutableStateFlow(initial)
    override val samples: Flow<HeartSample> = flow {
        var n = 0
        while (true) {
            if (state.value.isGood) emit(HeartSample(now(), 68 + (3 * sin(n++ / 6.0)).toInt()))
            delay(1_000)
        }
    }
    var starts = 0
    override fun start() { starts++; state.value = BandState.Connected("Demo", 64, true) }
    override fun stop() { state.value = BandState.Idle }
}

internal class DemoEngine : MetricsEngine {
    override fun cycle(days: List<com.openband.app.model.CycleDay>, today: LocalDate) = demoCycleEstimate(days)
    override fun daily(date: LocalDate, zone: ZoneId, samples: List<HeartSample>, history: List<DailyMetrics>, profile: UserProfile, nowMs: Long): DailyMetrics =
        error("Screens read daily results from the store")
    override fun workouts(samples: List<HeartSample>, restingHr: Double?, profile: UserProfile): List<Workout> =
        error("Screens read workouts from the store")
    override fun usualRanges(history: List<DailyMetrics>): Map<HealthValue, UsualRange> {
        val nights = history.count { it.sleep != null }
        fun range(low: Double, high: Double) = if (nights < 7) UsualRange(null, null, nights, 7) else UsualRange(low, high, nights, 7)
        return mapOf(HealthValue.RESTING_HR to range(52.0, 57.0), HealthValue.HRV to range(39.0, 58.0), HealthValue.BREATHING to range(13.9, 15.2))
    }
    override fun zones(profile: UserProfile, restingHr: Double?, date: LocalDate): HeartZones? =
        if (profile.maxHr == null && profile.birthYear == null) null else HeartZones(listOf(93, 112, 130, 149, 167), profile.maxHr ?: 186, profile.maxHr == null)
    override fun sleepNeed(history: List<DailyMetrics>, date: LocalDate, profile: UserProfile, zone: ZoneId): SleepNeed {
        val nights = history.count { it.sleep != null }
        val today = history.lastOrNull { it.date == date }
        return SleepNeed(profile.sleepNeedMin ?: 480, today?.strain?.let { 12 }, today?.sleep?.let { 25 }, 0, if (nights < 5) null else LocalTime.of(7, 10), if (nights < 5) null else 18)
    }
    override fun stressTimeline(input: StressInput): List<StressPoint> {
        val first = input.samples.firstOrNull()?.timeMs ?: return emptyList()
        val step = 15 * MINUTE
        return (first until input.samples.last().timeMs step step).mapIndexed { i, t ->
            val seen = input.samples.any { it.timeMs in t until t + step }
            val asleep = input.day?.sleep?.let { t < it.endMs } == true
            when {
                input.history.count { it.sleep != null } < 7 -> StressPoint(t, t + step, null, StressGap.NO_BASELINE)
                !seen -> StressPoint(t, t + step, null, StressGap.NOT_MEASURED)
                asleep -> StressPoint(t, t + step, null, StressGap.ASLEEP)
                input.workouts.any { it.startMs < t + step && it.endMs > t } -> StressPoint(t, t + step, null, StressGap.ACTIVE)
                else -> StressPoint(t, t + step, 1.3 + 0.9 * sin(i / 3.0))
            }
        }
    }
    override fun report(input: ReportInput): PeriodReport? {
        fun line(read: (DailyMetrics) -> Double?): ReportLine? {
            val (now, before) = input.days.mapNotNull { d -> read(d)?.let { ReportDay(d.date, it) } }.partition { it.date >= input.from }
            if (now.isEmpty()) return null
            val average = now.map { it.value }.average()
            return ReportLine(average, now.maxBy { it.value }, now.minBy { it.value }, now.size, if (now.size < 4 || before.size < 4) null else average - before.map { it.value }.average())
        }
        val lines = mapOf(
            ReportValue.SLEEP_MIN to line { it.sleep?.asleepMs?.let { ms -> ms / 60_000.0 } }, ReportValue.SLEEP_SCORE to line { it.sleepScore }, ReportValue.RECOVERY to line { it.recovery }, ReportValue.STRAIN to line { it.strain },
            ReportValue.RESTING_HR to line { it.restingHr }, ReportValue.HRV to line { it.hrvMs }, ReportValue.STRESS to line { it.stress }, ReportValue.BREATHING to line { it.breathsPerMin },
        ).mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
        val enough = (lines[ReportValue.SLEEP_MIN]?.days ?: 0) >= 4
        val zones = input.days.filter { it.date >= input.from }.mapNotNull { it.zoneMs }
        return if (lines.isEmpty()) null else PeriodReport(input.from, input.to, lines, if (enough) 34 else null, if (enough) 12 else null, if (zones.isEmpty()) null else (0..4).map { z -> zones.sumOf { it[z] } }, if (enough) 3 else 0, if (enough) 2 else null)
    }
    override fun fitness(history: List<DailyMetrics>, date: LocalDate, profile: UserProfile): Fitness {
        val nights = history.count { it.restingHr != null && it.date > date.minusDays(14) }
        val long = history.size > 60
        return Fitness(if (nights < 7) emptyList() else history.mapNotNull { d -> d.restingHr?.let { FitnessPoint(d.date, it) } }, nights, 7, if (profile.maxHr != null && nights >= 7) 44.0 else null, if (profile.maxHr != null && nights >= 7) 63.0 else null, if (long) -2.4 else null, if (long) Trend.FALLING else null)
    }
    override fun strainTarget(history: List<DailyMetrics>, date: LocalDate): StrainTarget? =
        if (history.count { it.strain != null } >= 14 && history.lastOrNull()?.recovery != null) StrainTarget(10.5, 13.8) else null
    override fun trainingLoad(history: List<DailyMetrics>, date: LocalDate, nowMs: Long, zone: ZoneId): TrainingLoad {
        val days = history.count { it.strain != null && it.date < date && it.date >= date.minusDays(28) }
        return if (days < 20) TrainingLoad(null, null, days, 20) else TrainingLoad(0.18, 13.6, days, 20)
    }
    override fun energyTimeline(samples: List<HeartSample>, day: DailyMetrics, history: List<DailyMetrics>, profile: UserProfile): List<EnergyPoint> {
        val recovery = day.recovery
        val woke = day.sleep?.endMs
        if (recovery == null || woke == null || !profile.canScoreStrain()) return emptyList()
        return (woke until demoNow step 15 * MINUTE).mapIndexed { i, t -> EnergyPoint(t, t + 15 * MINUTE, (recovery + 25 - i * 1.1 - (if (i > 4) 9 else 0) + 3 * sin(i / 3.0)).coerceIn(0.0, 100.0)) }
    }
    override fun sleepRhythm(history: List<DailyMetrics>, date: LocalDate, zone: ZoneId): SleepRhythm? {
        val nights = history.count { it.sleep != null }
        return if (nights < 14) SleepRhythm(null, null, null) else SleepRhythm(UsualNight(LocalTime.of(23, 34), LocalTime.of(7, 5), 20), UsualNight(LocalTime.of(0, 41), LocalTime.of(8, 52), 8), 87)
    }
    override fun routeSummary(points: List<RoutePoint>, samples: List<HeartSample>): RouteSummary? =
        if (points.size < 10) null else RouteSummary(5420.0, 38 * MINUTE + 12_000, 34.0, listOf(431, 418, 425, 409, 402).map { Split(1000.0, it * 1000L, 150) } + Split(420.0, 171_000, null), 2 * MINUTE)
    override fun calories(input: CaloriesInput): DayCalories? {
        if (input.profile.birthYear == null || input.profile.sex == null || input.weightKg == null) return null
        val end = minOf(input.nowMs, input.date.plusDays(1).time(0, 0))
        return DayCalories(input.weightKg!! * 22 * (end - input.date.time(0, 0)) / (24 * 60 * MINUTE), 512.0, input.samples.size * 30_000L)
    }
    override fun bodyClock(history: List<DailyMetrics>, date: LocalDate, zone: ZoneId): BodyClock? = history.count { it.sleep != null }.let { n ->
        if (n < 7) null else BodyClock(LocalTime.of(3, 20), LocalTime.of(23, 34), LocalTime.of(7, 5), n, LocalTime.of(7, 0), LocalTime.of(9, 0), LocalTime.of(21, 30), LocalTime.of(14, 30))
    }
    override fun jetLag(clock: BodyClock, trip: Trip): List<JetLagDay> = if (trip.back?.let { it < trip.arrival.plusDays(4) } == true) emptyList() else (-2L..4L).map {
        val h = it.toInt() + 2
        JetLagDay(trip.arrival.plusDays(it), LocalTime.of(20 + h / 3, 30), LocalTime.of(4 + h / 3, 30), LocalTime.of(5 + h, 0), LocalTime.of(8 + h, 0), LocalTime.of(17, 0), LocalTime.of(20, 0))
    }
    override fun screenTime(day: DailyMetrics, phone: List<Measurement>, gaps: List<RecordingGap>): ScreenTime? =
        if (phone.isEmpty()) null else ScreenTime(day.date, 35 + (30 * sin(day.date.toEpochDay() * 1.1)).toInt(), 12)
    override fun liveHrv(samples: List<HeartSample>): Double? = null
    override fun liveStress(samples: List<HeartSample>, history: List<DailyMetrics>): Double? = null
}

internal class DemoStore(private val day: DemoDay = DemoDay.TYPICAL, profile: UserProfile = UserProfile(birthYear = 1990), private val oddNight: Boolean = false, private val nap: Boolean = false) : SampleStore {
    private val first = day == DemoDay.FIRST
    private val today = demoToday
    private val holes = when (day) {
        DemoDay.TYPICAL, DemoDay.YEAR, DemoDay.FEW -> listOf(RecordingGap(today.time(14, 10), today.time(15, 20)))
        DemoDay.PATCHY_NIGHT -> listOf(RecordingGap(today.time(1, 40), today.time(4, 50)), RecordingGap(today.time(14, 10), today.time(15, 20)))
        DemoDay.FIRST, DemoDay.UNREAD_NIGHT -> emptyList()
    }
    private val asleepH = listOf(6.2, 7.4, 7.1, 5.8, 7.9, null, 6.6, 7.3, 8.1, 6.1, 7.6, 6.9, 7.5, null)

    private fun night(date: LocalDate, hours: Double): SleepSession {
        val end = date.time(7, 8)
        val start = end - ((hours + 0.3) * 3_600_000).toLong()
        val a = start + 8 * MINUTE
        val mid = start + (end - start) * 2 / 3
        return SleepSession(start, end, listOf(StageSpan(start, a, SleepStage.AWAKE), StageSpan(a, mid, SleepStage.ASLEEP), StageSpan(mid, mid + 10 * MINUTE, SleepStage.AWAKE), StageSpan(mid + 10 * MINUTE, end, SleepStage.ASLEEP)), 0.6)
    }

    private val rows: List<DailyMetrics> = if (first) {
        listOf(DailyMetrics(today, coverage = 0.04))
    } else if (day == DemoDay.FEW) {
        (2L downTo 0L).map { DailyMetrics(today.minusDays(it), restingHr = 55.0 + it, hrvMs = 46.0 - it, sleep = night(today.minusDays(it), 7.2 - it / 2.0), sleepScore = 80.0, coverage = 0.8) }
    } else if (day == DemoDay.YEAR) {
        (364L downTo 0L).filter { it % 23 != 5L }.map {
            val wave = sin(it / 5.0)
            DailyMetrics(today.minusDays(it), recovery = 60 + 20 * wave, strain = 10 + 4 * sin(it / 2.0), restingHr = 52 + it / 60.0 + wave, hrvMs = 48 - it / 40.0 - 4 * wave, breathsPerMin = 14.5 + wave / 4, stress = 1.1 + wave / 3, sleep = night(today.minusDays(it), 7.1 + wave * 0.8), sleepScore = 80 + 8 * wave, coverage = 0.9, zoneMs = listOf(41, 12, 17, 8, 1).map { m -> m * MINUTE })
        }
    } else {
        asleepH.mapIndexedNotNull { i, h ->
            val date = today.minusDays(13L - i)
            when {
                date == today -> DailyMetrics(
                    today, recovery = if (day == DemoDay.TYPICAL) 71.0 else null, strain = 9.4, restingHr = if (oddNight) 62.0 else 54.0, hrvMs = if (oddNight) 31.0 else 48.0, breathsPerMin = if (day == DemoDay.TYPICAL) 14.6 else null,
                    sleep = when (day) { DemoDay.TYPICAL -> night(today, 7.2); DemoDay.UNREAD_NIGHT -> night(today, 7.2).copy(stages = emptyList(), confidence = 0.2); else -> patchyNight() }, sleepScore = if (day == DemoDay.TYPICAL) 84.0 else null,
                    coverage = if (day == DemoDay.TYPICAL) 0.934 else 0.755, zoneMs = listOf(41, 12, 17, 8, 1).map { it * MINUTE },
                    naps = if (nap) listOf(SleepSession(today.time(12, 40), today.time(13, 35), confidence = 0.4)) else emptyList(),
                )
                h == null -> null
                else -> DailyMetrics(date, recovery = 35 + (h - 5.8) * 20, strain = 14 - h / 2 + i % 3, restingHr = 60 - h * 0.7, sleep = night(date, h), sleepScore = h * 11, coverage = 0.9)
            }
        }
    }

    private fun patchyNight(): SleepSession {
        val s = today.minusDays(1).time(23, 38)
        return SleepSession(s, today.time(7, 8), listOf(StageSpan(s, s + 8 * MINUTE, SleepStage.AWAKE), StageSpan(s + 8 * MINUTE, today.time(1, 40), SleepStage.ASLEEP), StageSpan(today.time(4, 50), today.time(7, 8), SleepStage.ASLEEP)), 0.3)
    }

    private val run = Workout(today.time(7, 40), today.time(8, 22), 150, 173, 7.8, 410.0, 24, zoneMs = listOf(3, 9, 17, 8, 1).map { it * MINUTE }, measuredMs = 39 * MINUTE)

    private fun bpm(ms: Long): Int {
        val m = (ms - today.time(0, 0)) / 60_000.0
        return when {
            m in 460.0..502.0 -> 148 + 23 * sin((m - 460) / 42 * 4.4 - 0.9) + 3 * sin(m * 1.3)
            m < 428 -> 55 + 4 * sin(m / 47)
            else -> 72 + 7 * sin(m / 31) + 5 * sin(m / 13)
        }.toInt()
    }

    override suspend fun samples(startMs: Long, endMs: Long): List<HeartSample> {
        val from = if (first) today.time(16, 55) else rows.first().date.time(0, 0)
        val step = if (endMs - startMs > 10 * MINUTE) 30_000L else 1_000L
        return (maxOf(startMs, from) until minOf(endMs, demoNow) step step)
            .filter { t -> holes.none { t >= it.startMs && t < it.endMs } }
            .map { t ->
                val before = Math.floorDiv(today.time(0, 0) - t - 1, 1440 * MINUTE) + 1
                // Earlier days are like today without the workout, each a little different.
                HeartSample(t, if (t >= today.minusDays(1).time(18, 0)) bpm(t) else minOf(95, bpm(t + before * 1440 * MINUTE)) + (before % 5).toInt())
            }
    }

    override suspend fun gaps(startMs: Long, endMs: Long) = holes.filter { it.endMs > startMs && it.startMs < endMs }
        .map { RecordingGap(maxOf(it.startMs, startMs), minOf(it.endMs, endMs)) }
    override suspend fun addSamples(samples: List<HeartSample>) = Unit
    override fun latestSample(): Flow<HeartSample?> = MutableStateFlow(null)

    val entries = MutableStateFlow(if (first) emptyList() else listOf(JournalEntry(today.time(9, 5), JournalKind.CAFFEINE, 100.0, id = 1), JournalEntry(today.time(11, 20), JournalKind.FOCUS, 4.0, id = 2)))
    override suspend fun addJournalEntry(entry: JournalEntry): Long {
        val id = (entries.value.maxOfOrNull { it.id } ?: 0) + 1
        entries.value += entry.copy(id = id)
        return id
    }
    override suspend fun deleteJournalEntry(id: Long) { entries.value = entries.value.filter { it.id != id } }
    override fun journal(startMs: Long, endMs: Long) = entries.map { l -> l.filter { it.timeMs in startMs until endMs } }

    override suspend fun saveDaily(metrics: DailyMetrics) = Unit
    override fun daily(from: LocalDate, to: LocalDate): Flow<List<DailyMetrics>> = MutableStateFlow(rows.filter { it.date in from..to })
    override suspend fun replaceWorkouts(startMs: Long, endMs: Long, workouts: List<Workout>) = Unit
    override fun workouts(startMs: Long, endMs: Long): Flow<List<Workout>> = MutableStateFlow(if (!first && day != DemoDay.FEW && run.startMs in startMs until endMs) listOf(run) else emptyList())
    private val saved = MutableStateFlow(profile)
    override fun profile(): Flow<UserProfile> = saved
    override suspend fun saveProfile(profile: UserProfile) { saved.value = profile }
    override suspend fun deleteEverything() { entries.value = emptyList() }
}

internal class DemoHaptics(
    alarm: WakeAlarm? = WakeAlarm(LocalTime.of(7, 0), windowMin = 30),
    access: HapticsAccess = HapticsAccess.READY,
    state: AlarmState = if (alarm?.enabled == true) AlarmState.Waiting(demoToday.plusDays(1).time(7, 0)) else AlarmState.Off,
    private val exactAllowed: Boolean = true,
) : BandHaptics {
    override val access = MutableStateFlow(access)
    override val alarm = MutableStateFlow(alarm)
    override val alarmState = MutableStateFlow(state)
    var buzzes = 0
    override suspend fun buzz(): BuzzResult { buzzes++; delay(50); return BuzzResult.CONFIRMED }
    override fun saveAlarm(alarm: WakeAlarm?): Boolean {
        if (exactAllowed) {
            this.alarm.value = alarm
            alarmState.value = if (alarm?.enabled == true) AlarmState.Waiting(demoToday.plusDays(1).atTime(alarm.time).atZone(demoZone).toInstant().toEpochMilli()) else AlarmState.Off
        }
        return exactAllowed
    }
    override fun goOffNow() = Unit
    override fun stopAlarm() { alarmState.value = AlarmState.Off }
}

internal class DemoLog(vararg workouts: LoggedWorkout) : WorkoutLogStore {
    val all = MutableStateFlow(workouts.toList())
    override suspend fun saveLoggedWorkout(workout: LoggedWorkout): Long {
        val id = if (workout.id != 0L) workout.id else (all.value.maxOfOrNull { it.id } ?: 0) + 1
        all.value = all.value.filter { it.id != id } + workout.copy(id = id)
        return id
    }
    override suspend fun deleteLoggedWorkout(id: Long) { all.value = all.value.filter { it.id != id } }
    override fun loggedWorkouts(startMs: Long, endMs: Long) = all.map { l -> l.filter { it.startMs < endMs && (it.endMs ?: Long.MAX_VALUE) > startMs }.sortedBy { it.startMs } }
    override fun runningWorkout() = all.map { l -> l.firstOrNull { it.endMs == null } }
}

internal class DemoBackups(last: Long? = null, private val file: BackupCheck? = BackupCheck.Good(BackupInfo(demoNow - 12 * 24 * 60 * MINUTE, demoNow - 80 * 24 * 60 * MINUTE, demoNow - 12 * 24 * 60 * MINUTE))) : Backups {
    override val lastSavedMs = MutableStateFlow(last)
    var restores = 0
    override suspend fun save(): SaveResult { lastSavedMs.value = demoNow; return SaveResult.SAVED }
    override suspend fun choose(): BackupCheck? = file
    override suspend fun restoreChosen(): RestoreResult { restores++; return RestoreResult.RESTORED }
}

internal class DemoCorrections(vararg nights: SleepCorrection) : SleepCorrectionStore {
    val all = MutableStateFlow(nights.toList())
    override suspend fun saveSleepCorrection(correction: SleepCorrection) { all.value = all.value.filter { it.date != correction.date } + correction }
    override suspend fun deleteSleepCorrection(date: LocalDate) { all.value = all.value.filter { it.date != date } }
    override fun sleepCorrections(from: LocalDate, to: LocalDate) = all.map { l -> l.filter { it.date in from..to }.sortedBy { it.date } }
}

internal class DemoMeasurements : MeasurementStore {
    val all = MutableStateFlow(emptyList<Measurement>())
    override suspend fun addMeasurements(measurements: List<Measurement>) {
        fun key(m: Measurement) = Triple(m.timeMs, m.kind, m.source)
        val new = measurements.map(::key).toSet()
        all.value = all.value.filter { key(it) !in new } + measurements
    }
    override suspend fun deleteMeasurement(measurement: Measurement) { all.value = all.value.filter { Triple(it.timeMs, it.kind, it.source) != Triple(measurement.timeMs, measurement.kind, measurement.source) } }
    override fun measurements(kind: String, startMs: Long, endMs: Long) = all.map { l -> l.filter { it.kind == kind && it.timeMs in startMs until endMs } }
}

/** Keeps one chat and plays back fixed replies in order. The last one repeats. */
internal class DemoAssistant(on: Boolean = false, private vararg val replies: AssistantReply, earlier: List<ChatMessage> = emptyList()) : Assistant {
    override val enabled = MutableStateFlow(on)
    override val answering = MutableStateFlow(false)
    val all = MutableStateFlow(earlier)
    val sent = mutableListOf<String>()
    var stored: List<Draft> = emptyList()
    var check = KeyCheck.ACCEPTED
    var failing = false
    /** Stores what is clear by itself, also next to a question, as the real one does. */
    var byItself = false
    /** Holds replies back while true. */
    var waiting = false
    override suspend fun enable(key: String): KeyCheck { if (check == KeyCheck.ACCEPTED) enabled.value = true; return check }
    override fun disable() { enabled.value = false }
    override fun messages(latest: Int) = all.map { it.takeLast(latest) }
    private fun add(said: String? = null, reply: AssistantReply? = null, drafts: DraftState = DraftState.CLOSED) { all.value += ChatMessage((all.value.lastOrNull()?.id ?: 0) + 1, demoNow, said, reply, drafts) }
    override fun send(text: String) {
        if (answering.value) return
        sent += text
        all.value = all.value.map { if (it.drafts == DraftState.ASKING || it.drafts == DraftState.OFFERED) it.copy(drafts = DraftState.CLOSED) else it }
        add(said = text)
        answering.value = true
        if (!waiting) answer()
    }
    fun answer() {
        val reply = replies[minOf(sent.size, replies.size) - 1]
        add(reply = reply, drafts = if (reply.drafts.isEmpty()) DraftState.CLOSED else if (byItself) DraftState.SAVED else if (reply.asking) DraftState.ASKING else DraftState.OFFERED)
        if (byItself) stored = reply.drafts
        answering.value = false
    }
    private fun change(id: Long, with: (ChatMessage) -> ChatMessage) { all.value = all.value.map { if (it.id == id) with(it) else it } }
    override suspend fun save(messageId: Long): Boolean {
        if (failing) return false
        stored = all.value.first { it.id == messageId }.reply!!.drafts
        change(messageId) { it.copy(drafts = DraftState.SAVED) }
        return true
    }
    override suspend fun undo(messageId: Long): Boolean { stored = emptyList(); change(messageId) { it.copy(drafts = DraftState.TAKEN_BACK) }; return true }
    override suspend fun leaveOut(messageId: Long, draft: Draft) = change(messageId) { m ->
        val left = m.reply!!.drafts - draft
        if (m.drafts == DraftState.SAVED) stored = left
        m.copy(reply = m.reply!!.copy(drafts = left), drafts = if (left.isEmpty()) DraftState.LEFT_OUT else m.drafts)
    }
    val about = MutableStateFlow(emptyList<Remembered>())
    override fun remembered() = about
    override suspend fun forget(id: Long) { about.value = about.value.filter { it.id != id } }
    override suspend fun clearChat() { all.value = emptyList() }
    override suspend fun settle() = Unit
}

internal fun demoMemory(on: Boolean = true) = DemoAssistant(on).apply {
    about.value = listOf(Remembered(1, demoNow - 9 * 24 * 60 * MINUTE, "I usually work evenings"), Remembered(2, demoNow - 60 * MINUTE, "I want to run a half marathon in June, so I train on Tuesdays and Saturdays"))
}

/** Moves only when a test sets [state]. [first] is how a start goes. */
internal class DemoVoice(var first: VoiceState = VoiceState.Listening("", 0f)) : VoiceInput {
    override val state = MutableStateFlow<VoiceState>(VoiceState.Off)
    var online: Boolean? = null
    var said: String? = null
    var recording = false
    /** How a recording ends before it is written down, if not well. */
    var trouble: VoiceProblem? = null
    override fun start(allowOnline: Boolean, record: Boolean) { online = allowOnline; recording = record; state.value = first }
    private fun written(): String? { state.value = trouble?.let { VoiceState.Problem(it) } ?: VoiceState.Off; return said.takeIf { trouble == null } }
    override suspend fun again() = written()
    override suspend fun finish(): String? { if (recording) return written(); state.value = said?.let { VoiceState.Off } ?: VoiceState.Problem(VoiceProblem.NOTHING_HEARD); return said }
    override fun cancel() { state.value = VoiceState.Off }
}

/** A chat over three days, longer than one page. */
internal val demoChat: List<ChatMessage> = List(120) {
    val at = demoNow - (120 - it) * 30 * MINUTE
    if (it % 2 == 0) ChatMessage(it + 1L, at, said = "Message ${it + 1}") else ChatMessage(it + 1L, at, reply = AssistantReply("Answer ${it + 1}"))
}

internal val demoDrafts: List<Draft> = listOf(
    Draft.Sleep(SleepCorrection(demoToday, demoToday.time(1, 0), demoToday.time(9, 0)), SleepSession(demoToday.minusDays(1).time(23, 38), demoToday.time(7, 8), confidence = 0.6)),
    Draft.Journal(JournalEntry(demoNow, JournalKind.ENERGY, 2.0, "tired")),
    Draft.Journal(JournalEntry(demoToday.time(11, 0), JournalKind.MEAL, 1.0, "had breakfast")),
    Draft.Exercise(LoggedWorkout(demoToday.minusDays(1).time(18, 0), demoToday.minusDays(1).time(18, 45), "Run")),
)

/** Yesterday evening, so a new day starts above it. */
internal val demoOldChat: List<ChatMessage> = listOf(
    ChatMessage(1, demoNow - 20 * 60 * MINUTE, said = "Had pasta and went to bed late"),
    ChatMessage(2, demoNow - 20 * 60 * MINUTE, reply = AssistantReply("Noted. Your heart rate stayed about 6 bpm higher than usual until midnight.")),
)

/** What one message about a day becomes. */
internal val demoTold: List<Draft> = listOf(
    Draft.Food(FoodEntry(demoToday.time(8, 30), "Two eggs on toast", FoodNumbers(kcal = 340.0, proteinG = 18.0, from = NumbersFrom.ESTIMATE))),
    Draft.Measured(Measurement(demoToday.time(9, 0), MeasurementKind.WATER_ML, 500.0, "person"), "a bottle of water"),
    Draft.Exercise(
        LoggedWorkout(demoToday.time(12, 0), demoToday.time(12, 50), "Strength training"),
        List(3) { StrengthSet(0, "Bench press", 8, 60.0, demoToday.time(12, 10 + it)) } + listOf(StrengthSet(0, "Pull-up", 10, null, demoToday.time(12, 30)), StrengthSet(0, "Pull-up", 8, null, demoToday.time(12, 33))),
    ),
    Draft.Journal(JournalEntry(demoNow, JournalKind.ENERGY, 1.0, "exhausted")),
)

/** What a message that sets things up becomes. */
internal val demoSetUp = listOf(
    Draft.Change("Silent wake alarm at 06:30", "Every weekday, up to 30 min earlier if you already seem awake. Before: 07:00 every day.", "alarm"),
    Draft.Change("Sleep goal of 7h 30m", "5 nights a week", "goal"),
)

internal val demoInsight = Insight(
    "said.demo", demoNow, "Low energy after a short night", "You rated your energy 2 of 5 and slept less than usual. One day can't show that they belong together.",
    InsightConfidence.LOW, listOf("Sleep 5h 50m, usually 7h 03m"), "Try going to bed a little earlier tonight.",
)

internal class DemoInsights : InsightEngine {
    override suspend fun insights(input: InsightInput) = listOf(demoInsight)
}
