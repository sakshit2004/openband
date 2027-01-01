package com.openband.app.metrics

import com.openband.app.model.BodyClock
import com.openband.app.model.CaloriesInput
import com.openband.app.model.CycleDay
import com.openband.app.model.CycleEstimate
import com.openband.app.model.DailyMetrics
import com.openband.app.model.DayCalories
import com.openband.app.model.DayInput
import com.openband.app.model.EnergyPoint
import com.openband.app.model.Fitness
import com.openband.app.model.HealthValue
import com.openband.app.model.HeartSample
import com.openband.app.model.HeartZones
import com.openband.app.model.JetLagDay
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.MetricsEngine
import com.openband.app.model.PeriodReport
import com.openband.app.model.RecordingGap
import com.openband.app.model.ReportInput
import com.openband.app.model.RoutePoint
import com.openband.app.model.RouteSummary
import com.openband.app.model.ScreenTime
import com.openband.app.model.SleepNeed
import com.openband.app.model.SleepRhythm
import com.openband.app.model.SleepSession
import com.openband.app.model.SleepStage
import com.openband.app.model.StageSpan
import com.openband.app.model.StrainTarget
import com.openband.app.model.StressInput
import com.openband.app.model.StressPoint
import com.openband.app.model.TrainingLoad
import com.openband.app.model.Trip
import com.openband.app.model.UsualRange
import com.openband.app.model.UserProfile
import com.openband.app.model.Workout
import com.openband.app.model.WorkoutInput
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.roundToInt

/** Maximum heart rate to score with. [estimated] is true when it only comes from the person's age. */
data class MaxHr(val bpm: Int, val estimated: Boolean) {
    companion object {
        fun of(profile: UserProfile, year: Int): MaxHr? {
            profile.maxHr?.let { return MaxHr(it, estimated = false) }
            val age = year - (profile.birthYear ?: return null)
            // Tanaka et al. 2001. Individuals commonly differ from it by 10 bpm or more.
            return if (age in 5..110) MaxHr((208 - 0.7 * age).roundToInt(), estimated = true) else null
        }
    }
}

class HeartMetricsEngine(calibration: Calibration = Calibration()) : MetricsEngine {
    private val sleepModel = SleepModel(calibration)
    private val recoveryModel = RecoveryModel(calibration)
    private val strainModel = StrainModel(calibration)
    private val training = Training(strainModel)
    private val energyModel = EnergyModel(strainModel)

    /**
     * 2: sleep found with two limits, phone use and corrections. 3: naps, breathing, zones, logged workouts.
     * 4: the phone's state from before the evening can cover a night. 5: a hole in the recording no longer cuts such a night.
     */
    override val version: Int get() = 5

    override fun daily(
        date: LocalDate,
        zone: ZoneId,
        samples: List<HeartSample>,
        history: List<DailyMetrics>,
        profile: UserProfile,
        nowMs: Long,
    ): DailyMetrics = daily(DayInput(date, zone, samples, history, profile, nowMs))

    override fun daily(input: DayInput): DailyMetrics {
        val (date, zone, samples, history, profile, nowMs) = input
        val dayStart = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), nowMs)
        val all = clean(samples).filter { it.timeMs < dayEnd }
        val today = all.between(dayStart, dayEnd)
        val coverage = if (dayEnd > dayStart) {
            (measuredMs(today).toDouble() / (dayEnd - dayStart)).coerceIn(0.0, 1.0)
        } else 0.0

        val past = history.filter { it.date < date }.sortedBy { it.date }
        val nights = nights(past)
        val usualResting = usualResting(past)

        val nightFrom = date.minusDays(1).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        val nightTo = date.atTime(15, 0).atZone(zone).toInstant().toEpochMilli()
        val phone = PhoneUse.from(input.signals.filter { it.timeMs < dayEnd }, all)
        val sleep = input.correction?.let { sleepModel.corrected(all, it.startMs, it.endMs, phone) }
            ?: findSleep(all.between(nightFrom, nightTo), usualResting, input.signals, phone, zone)
            // Belongs to the day it ends on, and isn't scored until it is over.
            ?.takeIf { it.endMs > dayStart && it.endMs <= nowMs - AWAKE_FOR_MS }

        val night = sleep?.let { all.between(it.startMs, it.endMs) }.orEmpty()
        val hrv = Hrv.night(night)
        val resting = sleep?.let { sleepModel.restingHr(night, it) }
        val recovery = if (sleep != null && sleep.staged && hrv != null && resting != null) {
            recoveryModel.score(Night(hrv, resting), nights, sleep.asleepMin / 60)
        } else null
        val sleepScore = sleep?.takeIf { it.staged }?.let { s ->
            sleepModel.score(
                s,
                (profile.sleepNeedMin ?: DEFAULT_SLEEP_NEED_MIN).toDouble(),
                past.mapNotNull { it.sleep },
            ) { ms -> Instant.ofEpochMilli(ms).atZone(zone).run { hour * 60 + minute } }
        }

        val awake = if (sleep == null) today else today.filter { it.timeMs < sleep.startMs || it.timeMs >= sleep.endMs }
        val range = range(resting ?: usualResting, profile, date.year)
        val spans = range?.let { r -> strainModel.workouts(awake, r, input.logged).map { it.first } }.orEmpty()
        val strain = range?.takeIf { measuredMs(awake) >= MIN_STRAIN_MS }
            ?.let { strainModel.strain(strainModel.dayLoad(awake, spans, it)) }
        val stress = baseline(nights)?.let { usual ->
            Stress.average(awake.filter { x -> spans.none { x.timeMs >= it.startMs && x.timeMs < it.endMs } }, usual)
        }

        val lastNapStart = date.atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
        val naps = Naps.find(
            today,
            free = if (sleep == null) listOf(dayStart to dayEnd)
            else listOf(dayStart to sleep.startMs - NAP_APART_MS, sleep.endMs + NAP_APART_MS to dayEnd),
            usualResting,
            phoneKnown = input.signals.any { it.kind == MeasurementKind.PHONE_IN_USE },
            phone,
        )
            // Later calm is usually the start of the night, and calm that is still going on isn't over.
            .filter { it.startMs < lastNapStart && it.endMs <= dayEnd - AWAKE_FOR_MS }

        return DailyMetrics(
            date = date,
            recovery = recovery,
            strain = strain,
            restingHr = resting,
            hrvMs = hrv,
            sleep = sleep?.toSession(),
            sleepScore = sleepScore,
            stress = stress,
            coverage = coverage,
            naps = naps.map { it.toSession() },
            breathsPerMin = Breathing.night(night),
            zoneMs = range?.takeIf { today.isNotEmpty() }?.let { Zones.time(today, Zones.of(it, estimated = false)) },
        )
    }

    override fun workouts(samples: List<HeartSample>, restingHr: Double?, profile: UserProfile): List<Workout> =
        workouts(WorkoutInput(samples, restingHr, profile))

    override fun workouts(input: WorkoutInput): List<Workout> {
        val (samples, restingHr, profile, logged) = input
        val first = samples.firstOrNull() ?: return emptyList()
        val year = Instant.ofEpochMilli(first.timeMs).atZone(ZoneOffset.UTC).year
        val range = range(restingHr, profile, year) ?: return emptyList()
        val clean = clean(samples)
        val zones = Zones.of(range, estimated = false)
        return strainModel.workouts(clean, range, logged).mapNotNull { (it, own) ->
            val part = clean.between(it.startMs, it.endMs)
            val measured = measuredMs(part)
            if (own != null && measured < minOf(ENOUGH_MS, (it.endMs - it.startMs) / 2)) return@mapNotNull null
            Workout(
                it.startMs, it.endMs, it.avgBpm.roundToInt(), it.maxBpm, it.strain, it.kcal,
                hrDropFirstMinute = strainModel.dropInFirstMinute(clean, it, range),
                zoneMs = Zones.time(part, zones),
                measuredMs = measured,
                type = own?.type,
                loggedId = own?.id,
            )
        }
    }

    override fun usualRanges(history: List<DailyMetrics>): Map<HealthValue, UsualRange> = Ranges.of(history)

    override fun zones(profile: UserProfile, restingHr: Double?, date: LocalDate): HeartZones? =
        range(restingHr, profile, date.year)?.let { Zones.of(it, MaxHr.of(profile, date.year)!!.estimated) }

    override fun sleepNeed(history: List<DailyMetrics>, date: LocalDate, profile: UserProfile, zone: ZoneId): SleepNeed =
        SleepNeeds.tonight(
            history.filter { it.date < date },
            history.lastOrNull { it.date == date } ?: DailyMetrics(date, coverage = 0.0),
            profile.sleepNeedMin ?: DEFAULT_SLEEP_NEED_MIN,
            zone,
        )

    override fun stressTimeline(input: StressInput): List<StressPoint> {
        val day = input.day
        val past = input.history.filter { day == null || it.date < day.date }.sortedBy { it.date }
        return Stress.timeline(
            input.samples,
            baseline(nights(past)),
            asleep = (listOfNotNull(day?.sleep, input.nextDay?.sleep) + day?.naps.orEmpty()).map { it.startMs to it.endMs },
            active = input.workouts.map { it.startMs to it.endMs },
        )
    }

    override fun report(input: ReportInput): PeriodReport? = Reports.of(input)

    override fun fitness(history: List<DailyMetrics>, date: LocalDate, profile: UserProfile): Fitness =
        FitnessTrend.of(history, date, profile.maxHr)

    override fun strainTarget(history: List<DailyMetrics>, date: LocalDate): StrainTarget? = training.target(history, date)

    override fun trainingLoad(history: List<DailyMetrics>, date: LocalDate, nowMs: Long, zone: ZoneId): TrainingLoad =
        training.load(history, date, nowMs, zone)

    override fun energyTimeline(
        samples: List<HeartSample>,
        day: DailyMetrics,
        history: List<DailyMetrics>,
        profile: UserProfile,
    ): List<EnergyPoint> {
        val past = history.filter { it.date < day.date }.sortedBy { it.date }
        val sleep = day.sleep ?: return emptyList()
        val recovery = day.recovery ?: return emptyList()
        val range = range(day.restingHr ?: usualResting(past), profile, day.date.year) ?: return emptyList()
        val usual = baseline(nights(past)) ?: return emptyList()
        return energyModel.day(samples, sleep.endMs, recovery, range, usual, day.naps.map { it.startMs to it.endMs })
    }

    override fun sleepRhythm(history: List<DailyMetrics>, date: LocalDate, zone: ZoneId): SleepRhythm =
        Regularity.of(history, date, zone)

    override fun routeSummary(points: List<RoutePoint>, samples: List<HeartSample>): RouteSummary? = Route.summary(points, samples)

    override fun calories(input: CaloriesInput): DayCalories? = Calories.of(input)

    override fun bodyClock(history: List<DailyMetrics>, date: LocalDate, zone: ZoneId): BodyClock? = BodyClocks.of(history, date, zone)

    override fun jetLag(clock: BodyClock, trip: Trip): List<JetLagDay> = BodyClocks.jetLag(clock, trip)

    override fun screenTime(day: DailyMetrics, phone: List<Measurement>, gaps: List<RecordingGap>): ScreenTime? =
        Screens.of(day, phone, gaps)

    override fun cycle(days: List<CycleDay>, today: LocalDate): CycleEstimate? = Cycles.of(days, today)

    override fun liveHrv(samples: List<HeartSample>): Double? = Hrv.rmssd(samples, Hrv.MIN_LIVE_PAIRS)

    override fun liveStress(samples: List<HeartSample>, history: List<DailyMetrics>): Double? =
        baseline(nights(history.sortedBy { it.date }))?.let { Stress.window(samples, it) }

    /** Phone data sharpens a night only if it was already being recorded when that night began. */
    private fun findSleep(
        samples: List<HeartSample>,
        usualResting: Double?,
        signals: List<Measurement>,
        phone: List<PhoneUse>,
        zone: ZoneId,
    ): SleepSpan? {
        val phoneSince = signals.filter { it.kind == MeasurementKind.PHONE_IN_USE }.minOfOrNull { it.timeMs }
        val calm = CalmSleep.detect(samples, usualResting)
        if (phoneSince == null) return calm
        val isNight = { ms: Long -> Instant.ofEpochMilli(ms).atZone(zone).hour < 6 }
        // A lost connection in the night would otherwise leave only its longer side.
        sleepModel.detect(samples, usualResting, phone, acrossHoles = true, isNight)
            ?.takeIf { it.unknown.isNotEmpty() && phoneSince <= it.startMs + RECORDING_START_MS }?.let { return it }
        val began = (calm ?: sleepModel.detect(samples, usualResting, isNight = isNight) ?: return null).startMs
        // The phone's state is stored when recording starts, which can be moments after the first heart rate.
        return if (phoneSince <= began + RECORDING_START_MS) sleepModel.detect(samples, usualResting, phone, isNight = isNight) else calm
    }

    private fun usualResting(past: List<DailyMetrics>): Double? =
        past.mapNotNull { it.restingHr }.takeLast(RecoveryModel.BASELINE_NIGHTS).takeIf { it.isNotEmpty() }?.let(::median)

    private fun nights(history: List<DailyMetrics>): List<Night> = history.mapNotNull {
        val hrv = it.hrvMs
        val rhr = it.restingHr
        if (hrv != null && hrv > 0 && rhr != null) Night(hrv, rhr) else null
    }.takeLast(RecoveryModel.BASELINE_NIGHTS)

    private fun baseline(nights: List<Night>): Baseline? =
        if (nights.size < RecoveryModel.MIN_NIGHTS) null
        else Baseline(median(nights.map { it.hrvMs }), median(nights.map { it.restingHr }))

    /** Null when either end is unknown or the two are too close to be real. */
    private fun range(resting: Double?, profile: UserProfile, year: Int): HeartRange? {
        val max = MaxHr.of(profile, year)?.bpm?.toDouble() ?: return null
        return if (resting != null && max - resting >= HeartRange.MIN_SPAN) HeartRange(resting, max) else null
    }

    private fun SleepSpan.toSession(): SleepSession {
        if (!staged) return SleepSession(startMs, endMs, confidence = confidence)
        val stages = ArrayList<StageSpan>()
        var at = startMs
        // Unknown time gets no stage.
        for (a in (awake + unknown).sortedBy { it.startMs }) {
            if (a.startMs > at) stages += StageSpan(at, a.startMs, SleepStage.ASLEEP)
            if (a !in unknown) stages += StageSpan(a.startMs, a.endMs, SleepStage.AWAKE)
            at = a.endMs
        }
        if (endMs > at) stages += StageSpan(at, endMs, SleepStage.ASLEEP)
        return SleepSession(startMs, endMs, stages, confidence)
    }

    companion object {
        /** Used for the sleep score until the person sets their own need. */
        const val DEFAULT_SLEEP_NEED_MIN = 480
        private const val AWAKE_FOR_MS = 15 * MINUTE
        private const val RECORDING_START_MS = 10 * MINUTE
        private const val NAP_APART_MS = 60 * MINUTE
        private const val ENOUGH_MS = 5 * MINUTE
        private const val MIN_STRAIN_MS = 10 * MINUTE
    }
}
