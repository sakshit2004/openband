package com.openband.app.ai

import com.openband.app.model.DailyMetrics
import com.openband.app.model.Draft
import com.openband.app.model.Habit
import com.openband.app.model.HabitAnswer
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepSession
import com.openband.app.model.Workout
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** What the app already has, for comparing with what the person says. */
internal class Recorded(val daily: Map<LocalDate, DailyMetrics>, val workouts: List<Workout>, val journal: List<JournalEntry> = emptyList(),
    /** Those that are still asked about. */ val habits: List<Habit> = emptyList(), /** Whether water and weight can be stored. */ val measures: Boolean = false, /** Whether calories can be. */ val eats: Boolean = false, val measured: List<Measurement> = emptyList()) {
    /** What this drink had the last times, if that was always the same. Someone's usual coffee needs asking about only twice. */
    fun usualCaffeine(drink: String): Double? = journal.filter { it.kind == JournalKind.CAFFEINE && it.value > 0 && Entry.drink(it.note.orEmpty()) == drink }
        .sortedBy { it.timeMs }.takeLast(3).map { it.value }.takeIf { it.size >= 2 && it.distinct().size == 1 }?.first()
}

/** A question about one entry. [take] returns false when the answer didn't settle it. */
internal class Ask(val text: String, val choices: List<String>, val take: (String) -> Boolean)

/** One thing the person said, on its way to a [Draft]. Whatever is missing or could mean two things is asked for. */
internal class Entry(said: Piece, private val clock: Clock, private val recorded: Recorded) {
    private val habit = recorded.habits.find { said.topic == Topic.HABIT && it.id == said.habit }
    // What can't be stored in its own place is still worth a note.
    var piece: Piece = if (said.topic == Topic.HABIT && habit == null || said.topic in MEASURED && !recorded.measures) said.copy(topic = Topic.NOTE) else said
        private set
    private var moment: Long? = null
    private var span: Pair<Long, Long>? = null
    var value: Double? = null
        private set
    /** What to tell the person when there is nothing to store, such as a night the band already has right. */
    var remark: String? = null
        private set
    private var night: LocalDate? = null
    private var settled = false
    private var asleep: Said.Clock? = piece.start as? Said.Clock
    private var awake: Said.Clock? = piece.end as? Said.Clock

    /** Keeps a rating or amount when only the time was corrected. */
    fun inherit(old: Entry) {
        if (value == null && given() == null) value = old.value
        if (!piece.auto) return
        // What they didn't mention stays as it was.
        if (piece.topic == old.piece.topic) keep(old.piece.text, old.piece.food, old.piece.sets)
        if (piece.start == null && old.piece.topic != Topic.SLEEP) moment = old.moment
        if (piece.topic == Topic.WORKOUT && piece.start == null && old.span != null) { span = old.span; settled = true }
        if (piece.topic == Topic.SLEEP) { asleep = asleep ?: old.asleep; awake = awake ?: old.awake; night = night ?: old.night }
        if (piece.replaces == null) piece = piece.copy(replaces = old.piece.replaces)
    }

    /** Likewise for something that was stored already. */
    private fun inherit(old: StoredDraft) {
        if (piece.topic.isRating || old.type == "measured" || old.type == "journal") if (given() == null) value = old.value
        keep(old.note.orEmpty(), old.food, old.sets)
        when (piece.topic) {
            Topic.SLEEP -> { asleep = asleep ?: exact(old.startMs); awake = awake ?: old.endMs?.let(::exact); night = old.date?.let(LocalDate::parse) }
            Topic.WORKOUT -> if (piece.start == null && old.endMs != null) { span = old.startMs to old.endMs; settled = true }
            else -> if (piece.start == null) moment = old.startMs else if (piece.day == DayWord.NONE) piece = clock.today.toEpochDay().minus(clock.date(old.startMs).toEpochDay()).toInt().let { back -> if (back > 0) piece.copy(day = DayWord.EARLIER, back = back) else piece }
        }
    }

    private fun keep(words: String, food: StoredFood?, sets: List<StoredSet>) {
        when (piece.topic) {
            // Numbers that the person gave are worth more than a new estimate.
            Topic.MEAL -> if (piece.food != null && food?.said == true && !piece.food!!.said) piece = piece.copy(text = piece.food!!.what ?: words, food = food.copy(what = piece.food!!.what))
                else if (piece.food == null) piece = piece.copy(text = words, food = food?.copy(what = null))
            // "Actually a 3" changes the number, and the first words still say what it was about.
            in Topic.FOCUS..Topic.SORENESS -> if (words.isNotBlank()) given()?.let { value = it; piece = piece.copy(text = words) }
            Topic.CAFFEINE -> if (drink(piece.text) == null || drink(piece.text) == drink(words)) given()?.let { value = it; piece = piece.copy(text = words.replace(ASSUMED, "")) }
            Topic.WORKOUT -> piece = piece.copy(text = if (workoutName() == "Workout") words else piece.text, sets = sets + piece.sets)
            else -> Unit
        }
    }

    /** A number for this in their own words. */
    private fun given(): Double? = when {
        piece.topic.isRating -> given(RATED) ?: rating() ?: piece.level?.toDouble()
        piece.topic == Topic.ALCOHOL -> count()?.takeIf { it in 0.5..40.0 } ?: given(DRINKS)
        piece.topic == Topic.CAFFEINE -> given(MG) ?: piece.amount?.let { MG.find(it) }?.groupValues?.get(1)?.toDouble()
        piece.topic == Topic.WATER -> water(piece.text + " " + piece.amount.orEmpty())
        piece.topic == Topic.WEIGHT -> weight(piece.text + " " + piece.amount.orEmpty())
        else -> null
    }

    init { piece.replaces?.let { inherit(it.target.saved) } }

    fun next(): Ask? = if (piece.loose) Ask("What happened ${around(piece.start!!)}?", emptyList()) { a ->
        RuleReader.pieces(a, clock.today.dayOfWeek).firstOrNull { !it.loose }?.also { p ->
            piece = p.copy(start = p.start ?: piece.start, unclear = false, day = if (p.day == DayWord.NONE) piece.day else p.day, back = if (p.day == DayWord.NONE) piece.back else p.back)
            asleep = piece.start as? Said.Clock; awake = piece.end as? Said.Clock
        } != null
    } else when (piece.topic) {
        Topic.SLEEP -> nextForSleep()
        Topic.WORKOUT -> nextForWorkout()
        Topic.HABIT -> null
        else -> nextForJournal()
    }

    // Sleep

    private fun nextForSleep(): Ask? {
        if (settled) return null
        val date = night ?: nightDate() ?: return Ask(
            "Which night was that?", nightsMeant().map(::nightName),
        ) { a -> nightsMeant().find { nightName(it) == a.trim() }?.also { night = it } != null }
        night = date
        val have = recorded.daily[date]?.sleep
        val from = asleep; val to = awake
        if (from == null && to == null) {
            val length = Times.length(piece.text)
            if (length != null && have != null && abs((have.asleepMs ?: have.inBedMs) - length) <= CLOSE_MS) return keep(have)
            return askTimes("From when to when did you sleep?")
        }
        if (to == null) {
            if (have != null && from!!.readings.any { abs(startOn(date, it) - have.startMs) <= CLOSE_MS }) return keep(have)
            return Ask("You fell asleep around ${words(from!!)}. When did you wake up?", emptyList()) { a ->
                (Times.find(a) + Times.find("at $a")).filterIsInstance<Said.Clock>().lastOrNull()?.also { awake = it } != null
            }
        }
        if (from == null) {
            if (have != null && to.readings.any { abs(clock.ms(date, it) - have.endMs) <= CLOSE_MS }) return keep(have)
            return Ask("You woke up around ${words(to)}. When did you fall asleep?", emptyList()) { a ->
                (Times.find(a) + Times.find("at $a")).filterIsInstance<Said.Clock>().firstOrNull()?.also { asleep = it } != null
            }
        }
        val options = clock.nights(date, from, to)
        if (options.isEmpty()) return askTimes("Those times don't add up to a finished night. From when to when did you sleep?")
        val said = options.singleOrNull() ?: return pick("Which times do you mean?", options) { asleep = exact(it.first); awake = exact(it.second) }
        if (have == null) { span = said; settled = true; return null }
        if (abs(said.first - have.startMs) <= CLOSE_MS && abs(said.second - have.endMs) <= CLOSE_MS) return keep(have)
        val mine = "Mine: ${show(said)}"; val app = "The app's: ${show(have.startMs to have.endMs)}"
        return Ask("You said ${show(said)}, but the app has ${show(have.startMs to have.endMs)} for that night. Which is right?", listOf(mine, app)) { a ->
            when {
                a == mine || Regex("\\b(mine|my|me|i am|i'm right)\\b", RegexOption.IGNORE_CASE).containsMatchIn(a) -> { span = said; settled = true; true }
                a == app || Regex("\\b(app|band|yours|recorded|whoop)\\b", RegexOption.IGNORE_CASE).containsMatchIn(a) -> { keep(have); true }
                else -> false
            }
        }
    }

    private fun startOn(date: LocalDate, t: java.time.LocalTime) = clock.ms(if (t.hour >= 18) date.minusDays(1) else date, t)

    private fun nightsMeant() = clock.today.minusDays(piece.back.toLong()).let { listOf(it.plusDays(1), it) }

    /** null when "yesterday" could mean either of two nights. */
    private fun nightDate(): LocalDate? {
        if (piece.day != DayWord.EARLIER) return clock.today
        if (!piece.unclear) return nightsMeant()[1]
        // "Yesterday I went to bed at 11 pm" is the night that ended today.
        val evening = asleep?.readings?.all { it.hour >= 18 } == true
        return if (evening) nightsMeant()[0] else null
    }

    private fun keep(have: SleepSession): Ask? {
        remark = "The app has ${show(have.startMs to have.endMs)} for that night, so I'll leave it as it is."
        settled = true
        return null
    }

    private fun askTimes(text: String) = Ask(text, emptyList()) { a ->
        val t = Times.find(a).filterIsInstance<Said.Clock>()
        if (t.size < 2) false else { asleep = t[0]; awake = t[1]; true }
    }

    private fun exact(ms: Long) = clock.local(ms).let { Said.Clock(if (it.hour % 12 == 0) 12 else it.hour % 12, it.minute, if (it.hour < 12) Half.AM else Half.PM, 0..0) }

    // Workouts

    private fun nextForWorkout(): Ask? {
        if (settled) return null
        val name = workoutName()
        val spans = spans(piece.start, piece.end, Times.length(piece.text))
        if (spans.size == 1) { span = spans[0]; settled = true; return null }
        if (spans.size > 1) return pick("When was the ${name.lowercase()}?", spans) { span = it; settled = true }
        val day = when (piece.day) { DayWord.EARLIER -> clock.today.minusDays(piece.back.toLong()); DayWord.LAST_NIGHT -> clock.today.minusDays(1); else -> clock.today }
        val seen = recorded.workouts.filter { it.loggedId == null && it.type == null && clock.date(it.startMs) == day }.map { it.startMs to it.endMs }
        val known = piece.start?.let { clock.moments(it, piece.day, piece.back) }.orEmpty()
        val near = seen.filter { s -> known.isEmpty() || known.any { it in s.first - CLOSE_MS..s.second } }
        val read = { a: String ->
            val t = Times.find(a)
            spans(t.getOrNull(0) ?: piece.start, t.getOrNull(1), Times.length(a)).singleOrNull()?.let { span = it; settled = true; true } ?: false
        }
        // The band saw it, so there is nothing to ask.
        if (piece.auto && near.size == 1) {
            span = near[0]; settled = true
            remark = "For the ${name.lowercase()} I used ${show(near[0])}, when the band saw exercise."
            return null
        }
        if (near.isEmpty()) return Ask(if (known.isEmpty()) "When did the ${name.lowercase()} start and finish?" else "How long was the ${name.lowercase()}, or when did it finish?", emptyList(), read)
        val names = near.map(::show)
        return Ask("Your heart rate shows exercise ${names.joinToString(" and ")}. Was that the ${name.lowercase()}?", names.map { "Yes, $it" } + "No") { a ->
            val i = names.indexOfFirst { it in a }
            when {
                i >= 0 -> { span = near[i]; settled = true; true }
                near.size == 1 && YES.containsMatchIn(a) -> { span = near[0]; settled = true; true }
                else -> read(a)
            }
        }
    }

    private fun spans(start: Said?, end: Said?, length: Long?): List<Pair<Long, Long>> {
        if (start == null) return emptyList()
        val from = clock.moments(start, piece.day, piece.back)
        val to = when {
            end != null -> clock.moments(end, piece.day, piece.back)
            length != null -> return from.map { it to it + length }.filter { it.second <= clock.nowMs }
            else -> return emptyList()
        }
        return from.flatMap { s -> to.filter { it - s in 60_000..MAX_WORKOUT_MS }.map { s to it } }
    }

    private fun workoutName(): String {
        val t = piece.text.lowercase()
        return NAMES.entries.firstOrNull { Regex("\\b(${it.key})").containsMatchIn(t) }?.value ?: "Workout"
    }

    // Journal

    private fun nextForJournal(): Ask? {
        if (settled) return null
        val topic = piece.topic
        val none = (topic == Topic.CAFFEINE || topic == Topic.ALCOHOL) && NONE.containsMatchIn(piece.text)
        if (none) value = 0.0
        val what = shortText()
        if (moment == null) {
            val said = piece.start
            if (piece.unclear && said != null) return Ask("Was ${around(said)} when you had this: \"$what\"?", listOf("Yes", "No")) { a ->
                when {
                    NO.containsMatchIn(a) -> { piece = piece.copy(start = null, unclear = false); true }
                    YES.containsMatchIn(a) -> { piece = piece.copy(unclear = false); true }
                    else -> takeTime(a)
                }
            }
            val options = said?.let { clock.moments(it, piece.day, piece.back, usualHours()) }.orEmpty()
            val otherDay = piece.day == DayWord.EARLIER || piece.day == DayWord.LAST_NIGHT
            when {
                options.size == 1 -> moment = options[0]
                options.size > 1 -> return pick("Which time do you mean for \"$what\"?", options.map { it to it }) { moment = it.first }
                // A remark isn't worth a question. It is kept as said now, with the day it is about.
                said == null && otherDay && topic == Topic.NOTE -> {
                    val about = if (piece.day == DayWord.LAST_NIGHT) "last night" else clock.today.minusDays(piece.back.toLong()).format(DATE)
                    if (piece.day != DayWord.LAST_NIGHT || !piece.text.contains(about, ignoreCase = true)) piece = piece.copy(text = "${piece.text.trim()} ($about)")
                    moment = clock.nowMs
                }
                // How someone feels, or that they had none of something, is about now unless they say otherwise.
                said == null && !otherDay && (!topic.isEvent || none || piece.auto && JUST.containsMatchIn(piece.text)) -> moment = clock.nowMs
                said == null && piece.auto && assumedTime() != null -> {
                    moment = assumedTime()
                    piece = piece.copy(text = "${piece.text.trim().trimEnd(',', '.')} (time assumed)")
                }
                else -> return Ask("${if (said != null) "That time is still to come. " else ""}About when was this${if (otherDay) " (${if (piece.day == DayWord.LAST_NIGHT) "last night" else if (piece.back == 1) "yesterday" else clock.today.minusDays(piece.back.toLong()).format(DATE)})" else ""}: \"$what\"?",
                    if (otherDay) emptyList() else listOf("Just now"), ::takeTime)
            }
        }
        if (value == null) {
            when {
                topic.isRating -> {
                    val (low, high) = scale()
                    given()?.let { value = it }
                    // Their words say it as well as a number would.
                    if (value == null && piece.auto) { piece = piece.copy(topic = Topic.NOTE); value = 1.0 }
                    if (value == null) return Ask("How was your ${topic.name.lowercase()}, from 1 ($low) to 5 ($high)?",
                        listOf("1", "2", "3", "4", "5")) { a -> Regex("^\\D*([1-5])(?![\\d.])").find(a)?.also { value = it.groupValues[1].toDouble() } != null }
                }
                topic == Topic.CAFFEINE -> (given() ?: regular() ?: usual() ?: typical())?.let { value = it } ?: return Ask("About how much caffeine was in \"$what\"? A regular coffee has about 100 mg, and a black tea about 50 mg.",
                    listOf("50 mg", "100 mg", "200 mg")) { a -> number(a)?.takeIf { it in 1.0..1000.0 }?.also { value = it } != null }
                topic == Topic.ALCOHOL -> given()?.let { value = it } ?: return Ask("How many standard drinks was \"$what\"? One is about a small beer, a glass of wine or a shot.",
                    listOf("1", "2", "3", "4")) { a -> number(a)?.takeIf { it in 0.5..40.0 }?.also { value = it } != null }
                topic == Topic.WATER -> water(piece.text + " " + piece.amount.orEmpty())?.let { value = it } ?: return Ask("How much water was \"$what\" in all?", listOf("250 ml", "500 ml", "1000 ml")) { a ->
                    (water(a) ?: Regex("^\\D*(\\d{2,4})\\D*$").find(a)?.groupValues?.get(1)?.toDouble()?.takeIf { it in WATER_ML })?.also { value = it } != null }
                topic == Topic.WEIGHT -> {
                    val all = piece.text + " " + piece.amount.orEmpty()
                    val bare = BARE_WEIGHT.find(all)?.groupValues?.get(1)
                    weight(all)?.let { value = it } ?: return Ask(if (bare == null) "How much did you weigh, in kg or lb?" else "Is that $bare kg or $bare lb?", if (bare == null) emptyList() else listOf("$bare kg", "$bare lb")) { a ->
                        (weight(a) ?: bare?.let { b -> weight("$b $a") })?.also { value = it } != null }
                }
                else -> value = 1.0
            }
        }
        settled = true
        return null
    }

    private fun takeTime(answer: String): Boolean {
        val said = Times.find(answer).firstOrNull() ?: Times.find("at $answer").firstOrNull() ?: return false
        // In a reply about yesterday, "at 8" is still about yesterday.
        val other = Phrases.split(answer, clock.today.dayOfWeek).firstOrNull()?.takeIf { it.day != DayWord.NONE }
        val day = other?.day ?: piece.day; val back = other?.back ?: piece.back
        if (clock.moments(said, day, back).isEmpty()) return false
        piece = piece.copy(start = said, unclear = false, day = day, back = back)
        return true
    }

    /** When "lunch" or "last night" says about when it was. The words kept with it say that this was assumed. */
    private fun assumedTime(): Long? {
        val hour = usualHours()?.let { when (it.start) { 4 -> 8; 11 -> 13; else -> 19 } } ?: if (piece.day == DayWord.LAST_NIGHT) 21 else return null
        val day = clock.today.minusDays(when (piece.day) { DayWord.LAST_NIGHT -> 1L; DayWord.EARLIER -> piece.back.toLong(); else -> 0L })
        return clock.ms(day, java.time.LocalTime.of(hour, 0)).takeIf { it <= clock.nowMs }
    }

    private fun usualHours(): ClosedRange<Int>? {
        val t = piece.text.lowercase()
        return when {
            piece.topic != Topic.MEAL -> null
            "breakfast" in t -> 4..12
            "lunch" in t -> 11..16
            "dinner" in t || "supper" in t -> 16..23
            else -> null
        }
    }

    private fun scale() = when (piece.topic) {
        Topic.STRESS -> "calm" to "very stressed"
        Topic.SORENESS -> "not sore" to "very sore"
        else -> "very low" to "very high"
    }

    /** "4 out of 5" or just "4" as an answer to how it was. Another scale is asked about instead of converted. */
    private fun rating(): Double? = piece.amount?.let { Regex("^\\D*([1-5])(?:\\s*(?:/|out of)\\s*5)?\\D*$").find(it) }?.groupValues?.get(1)?.toDouble()

    /** The question for the amount says what a regular coffee has, so someone who says it was one has answered. */
    private fun regular(): Double? = 100.0.takeIf { drink(piece.text) == "coffee" && REGULAR.containsMatchIn(piece.text + " " + piece.amount.orEmpty()) }

    /** Keeps the words of a feeling or a drink without a number, for someone who doesn't care to give one. */
    fun toNote(): Boolean {
        // Better at the time it was told than not at all.
        if (piece.auto && moment == null && piece.topic.isEvent && piece.day in setOf(DayWord.NONE, DayWord.TODAY)) {
            moment = clock.nowMs
            piece = piece.copy(start = null, unclear = false, text = "${piece.text.trim()} (time not said)")
            return true
        }
        if (moment == null || value != null || piece.topic.journal == null) return false
        piece = piece.copy(topic = Topic.NOTE)
        return true
    }
    /** How often the question may come up before it is let go. */
    val patience get() = if (piece.topic.isRating || piece.auto && piece.topic.isEvent) 1 else 2

    private fun usual(): Double? = drink(piece.text + " " + piece.amount.orEmpty())?.let(recorded::usualCaffeine)?.also {
        remark = "I took ${it.toInt()} mg for \"${shortText()}\", like the last times."
    }

    /** How many, unless that number is the time, as in "a coffee at 9". */
    private fun count(): Double? = piece.amount?.let(::number)?.takeIf { n ->
        val left = Times.find(piece.text).map { it.at }.sortedByDescending { it.first }.fold(piece.text) { t, at -> t.replaceRange(at, " ") }
        left == piece.text || Regex("\\w+(?:\\.\\d+)?").findAll(left).any { number(it.value) == n }
    }

    /** What such a drink usually has, for someone who would rather not be asked. */
    private fun typical(): Double? {
        if (!piece.auto) return null
        val all = piece.text + " " + piece.amount.orEmpty()
        val name = DRINK.findAll(all).map { it.groupValues[1].lowercase().replace(" ", "") }.distinct().singleOrNull() ?: return null
        val each = when (name) { "tea", "chai" -> 50.0; "espresso" -> 65.0; "matcha" -> 60.0; "energydrink", "redbull" -> 80.0; else -> 100.0 }
        val many = SEVERAL.find(all)?.groupValues?.get(1)?.lowercase()
        val count = when (many) { null -> count() ?: 1.0; "couple", "double" -> 2.0; "few" -> return null; else -> number(many) ?: return null }
        if (count !in 0.5..10.0) return null
        // Kept with the entry, so it is never taken for something the person said.
        piece = piece.copy(text = "${piece.text.trim().trimEnd(',', '.')} (assumed ${(each * count).toInt()} mg)")
        return each * count
    }

    /** The same drink in the same message has the same amount, so it is asked once. */
    fun shareAmount(other: Entry) {
        if (piece.topic != Topic.CAFFEINE || other.piece.topic != Topic.CAFFEINE || other.value != null) return
        if (value != null && drink(piece.text) != null && drink(piece.text) == drink(other.piece.text)) other.value = value
    }

    private fun given(pattern: Regex): Double? = pattern.find(piece.text)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let(::number)

    // Shared

    private fun pick(text: String, options: List<Pair<Long, Long>>, take: (Pair<Long, Long>) -> Unit): Ask {
        val names = options.map(::show)
        return Ask(text, names) { a ->
            val i = names.indexOf(a.trim()).takeIf { it >= 0 } ?: Times.find(a).firstOrNull()?.let { said ->
                options.indices.singleOrNull { o -> said is Said.Clock && (said.half != null || said.hour > 12) && said.readings.any { it == clock.local(options[o].first) } }
            }
            i != null && options.getOrNull(i)?.also(take) != null
        }
    }

    private fun show(p: Pair<Long, Long>): String {
        val day = if (clock.date(p.second) == clock.today) "" else if (clock.date(p.second) == clock.today.minusDays(1)) " yesterday" else " on ${clock.date(p.second).format(DATE)}"
        return if (p.first == p.second) clock.show(p.first) + day else "${clock.show(p.first)} to ${clock.show(p.second)}$day"
    }
    private fun nightName(d: LocalDate) = "The night to ${d.format(DATE)}"
    private fun around(s: Said) = if (s is Said.Clock) "around ${words(s)}" else "then"
    private fun words(c: Said.Clock) = "${c.hour}${if (c.minute > 0 || c.half == null && (c.hour > 12 || c.hour == 0)) ":%02d".format(Locale.ROOT, c.minute) else ""}${c.half?.let { " ${it.name.lowercase()}" }.orEmpty()}"
    private fun shortText() = piece.text.trim().trimEnd(',', '.').let { if (it.length > 60) it.take(57) + "..." else it }

    private fun habitDate(): LocalDate = when (piece.day) {
        DayWord.LAST_NIGHT -> clock.today.minusDays(1)
        DayWord.EARLIER -> clock.today.minusDays(piece.back.toLong())
        else -> clock.today
    }

    /** In ml. A bottle can be any size, so it is asked about. */
    private fun water(text: String): Double? {
        ML.find(text)?.let { return it.groupValues[1].toDouble().takeIf { v -> v in WATER_ML } }
        if (HALF_LITRE.containsMatchIn(text)) return 500.0
        LITRES.find(text)?.let { m -> return number(m.groupValues[1].replace(',', '.'))?.times(1000)?.takeIf { it in WATER_ML } }
        val glasses = GLASSES.find(text)?.let { number(it.groupValues[1]) } ?: return null
        return (glasses * GLASS_ML).takeIf { it in WATER_ML }?.also { remark = "I counted a glass as ${GLASS_ML.toInt()} ml." }
    }

    private fun weight(text: String): Double? = WEIGHED.find(text)?.let { m ->
        val v = m.groupValues[1].replace(',', '.').toDouble()
        (if (m.groupValues[2].startsWith("k", ignoreCase = true)) v else Math.round(v * KG_PER_LB * 10) / 10.0).takeIf { it in 25.0..350.0 }
    }

    /** The [draft] in the form in which it is kept. */
    fun stored(): StoredDraft? = draft()?.let { StoredDraft.of(it).copy(replaces = piece.replaces) }

    /** null when there is nothing to store, also because the app has it already. */
    fun draft(): Draft? = all()?.takeUnless(::known)

    /** Told twice, or already entered by hand. */
    private fun known(d: Draft): Boolean {
        if (!piece.auto || piece.replaces != null) return false
        fun near(a: Long, b: Long, min: Int) = abs(a - b) <= min * 60_000L
        fun same(a: String?, b: String?): Boolean {
            fun words(s: String?) = Regex("\\p{L}{3,}").findAll(s.orEmpty().lowercase()).map { it.value }.toSet() - COMMON
            val x = words(a); val y = words(b)
            return x.isEmpty() && y.isEmpty() || (x intersect y).size * 2 >= minOf(x.size, y.size).coerceAtLeast(1)
        }
        val there = when (d) {
            is Draft.Journal -> recorded.journal.any { it.kind == d.entry.kind && it.value == d.entry.value && near(it.timeMs, d.entry.timeMs, if (piece.start == null) 5 else 20) && same(it.note, d.entry.note) }
            is Draft.Food -> recorded.journal.any { it.kind == JournalKind.MEAL && near(it.timeMs, d.entry.timeMs, if (piece.start == null) 5 else 20) && same(it.note, d.entry.what) }
            is Draft.Exercise -> recorded.workouts.any { it.loggedId != null && it.type.equals(d.workout.type, ignoreCase = true) && near(it.startMs, d.workout.startMs, 20) && near(it.endMs, d.workout.endMs!!, 20) } && d.sets.isEmpty()
            is Draft.Measured -> recorded.measured.any { it.kind == d.measurement.kind && it.value == d.measurement.value && (if (piece.topic == Topic.WEIGHT) clock.date(it.timeMs) == clock.date(d.measurement.timeMs) else piece.start != null && near(it.timeMs, d.measurement.timeMs, 5)) }
            is Draft.Sleep, is Draft.HabitDone, is Draft.Change -> false
        }
        if (there) remark = "\"${shortText()}\" was in the app already, so it isn't added again."
        return there
    }

    /** What they ate, without the time that the entry has anyway. */
    private fun withoutTime(): String {
        val words = piece.text.trim()
        piece.food?.what?.let { return it + if ("(time assumed)" in words) " (time assumed)" else "" }
        if (piece.start == null) return words
        val left = Times.find(words).map { it.at }.sortedByDescending { it.first }.fold(words) { t, at -> t.replaceRange(at, "\u0000") }
            .replace(Regex("(?:\\b(?:at|around|about|by|like|from|since|and then)\\s+)*\u0000", RegexOption.IGNORE_CASE), " ").replace(Regex("\\s+"), " ").replace(" ,", ",").trim(' ', ',', '.')
        return left.ifEmpty { words }
    }

    private fun all(): Draft? {
        val s = span
        return when (piece.topic) {
            Topic.SLEEP -> if (s == null) null else Draft.Sleep(SleepCorrection(night!!, s.first, s.second), recorded.daily[night!!]?.sleep)
            Topic.HABIT -> Draft.HabitDone(habit!!, HabitAnswer(habit.id, habitDate(), piece.done))
            Topic.WATER -> Draft.Measured(Measurement(moment!!, MeasurementKind.WATER_ML, value!!, StoredDraft.PERSON), piece.text.trim())
            Topic.WEIGHT -> Draft.Measured(Measurement(moment!!, MeasurementKind.WEIGHT_KG, value!!, StoredDraft.PERSON), piece.text.trim())
            Topic.WORKOUT -> if (s == null) null else Draft.Exercise(LoggedWorkout(s.first, s.second, workoutName()), StoredDraft("workout", s.first, s.second, sets = piece.sets).let { (it.draft() as Draft.Exercise).sets })
            Topic.MEAL -> if (recorded.eats && piece.food != null) StoredDraft("food", moment!!, note = withoutTime(), food = piece.food).draft() else Draft.Journal(JournalEntry(moment!!, JournalKind.MEAL, 1.0, withoutTime().ifEmpty { null }))
            else -> Draft.Journal(JournalEntry(moment!!, piece.topic.journal ?: JournalKind.NOTE, value!!, piece.text.trim().ifEmpty { null }))
        }
    }

    /** Something to compare with what was measured, also a night that stays as the app has it. */
    fun told(): Moments.Told? {
        // When it was is often clear while how much is still open.
        if (next() != null) return moment?.let { Moments.Told(Draft.Journal(JournalEntry(it, piece.topic.journal ?: JournalKind.NOTE, value ?: 0.0, piece.text.trim())), piece.start != null, false) }
        val kept = night?.let { n -> recorded.daily[n]?.sleep?.let { Draft.Sleep(SleepCorrection(n, it.startMs, it.endMs), it) } }
        return (draft()?.let { d -> if (d is Draft.Food) Draft.Journal(JournalEntry(d.entry.timeMs, JournalKind.MEAL, 1.0, d.entry.what)) else d } ?: kept)?.let { Moments.Told(it, piece.start != null) }
    }

    fun describe(): String = "${if (piece.topic == Topic.HABIT) "habit ${habit!!.name}, ${if (piece.done) "done" else "not done"}" else piece.topic.name.lowercase()}: \"${shortText()}\"${moment?.let { " at ${clock.show(it)}" }.orEmpty()}${span?.let { " ${show(it)}" }.orEmpty()}${amount()}"

    private fun amount(): String = when {
        piece.topic.isRating && value != null -> ", ${value!!.toInt()} of 5"
        piece.topic == Topic.CAFFEINE && value != null -> ", ${value!!.toInt()} mg"
        piece.topic == Topic.MEAL -> piece.food?.tell().orEmpty()
        piece.topic == Topic.WORKOUT && piece.sets.isNotEmpty() -> ", " + piece.sets.tell()
        else -> ""
    }

    companion object {
        /** "Around 1 am" and 1:25 are the same night to a person. */
        const val CLOSE_MS = 30 * 60_000L
        private const val MAX_WORKOUT_MS = 8 * 3_600_000L
        private val DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
        val YES = Regex("^\\W*(yes|yeah|yep|yup|ya|correct|right|exactly|sure|that's right|it was|true)\\b", RegexOption.IGNORE_CASE)
        val NO = Regex("^\\W*(no|nope|nah|wrong|something else|not)\\b", RegexOption.IGNORE_CASE)
        private val COMMON = setOf("the", "and", "with", "had", "for", "about", "around", "some", "was", "today", "yesterday", "assumed", "time", "not", "said", "just", "have")
        private val ASSUMED = Regex(" \\(assumed [^)]*\\)")
        private val JUST = Regex("\\b(just|now|currently|eating|drinking|having)\\b", RegexOption.IGNORE_CASE)
        private val MEASURED = setOf(Topic.WATER, Topic.WEIGHT)
        private val WATER_ML = 30.0..5000.0
        private const val GLASS_ML = 250.0
        private const val KG_PER_LB = 0.45359237
        private val ML = Regex("(\\d{2,4})\\s*(?:ml|millilit(?:er|re)s?)\\b", RegexOption.IGNORE_CASE)
        private val HALF_LITRE = Regex("\\bhalf (?:a )?(?:l|lit(?:er|re))\\b", RegexOption.IGNORE_CASE)
        private val LITRES = Regex("\\b(\\d+(?:[.,]\\d+)?|a|one|two|three|four)\\s*(?:l|lit(?:er|re)s?)\\b", RegexOption.IGNORE_CASE)
        private val GLASSES = Regex("\\b(\\d+|an?|one|two|three|four|five|six)\\s+(?:\\w+\\s+)?(?:glass(?:es)?|cups?)\\b", RegexOption.IGNORE_CASE)
        private val WEIGHED = Regex("(\\d{2,3}(?:[.,]\\d)?)\\s*(kgs?|kilos?|kilograms?|lbs?|pounds?)\\b", RegexOption.IGNORE_CASE)
        private val BARE_WEIGHT = Regex("weigh\\w*\\D*(\\d{2,3}(?:[.,]\\d)?)(?![\\d:])", RegexOption.IGNORE_CASE)
        private val DRINK = Regex("\\b(coffee|espresso|latte|cappuccino|tea|chai|matcha|energy drink|red ?bull)s?\\b", RegexOption.IGNORE_CASE)
        private val REGULAR = Regex("\\b(?:normal|regular|usual|standard|ordinary)\\b", RegexOption.IGNORE_CASE)
        private val SEVERAL = Regex("\\b(two|three|four|five|couple|few|double|\\d+)\\s+(?:\\w+\\s+)?(coffee|espresso|latte|cappuccino|tea|chai|matcha|energy drink|red ?bull)s?\\b", RegexOption.IGNORE_CASE)
        /** The one kind of drink in [text], in one form. null for several, whose amount says little about the next one. */
        fun drink(text: String): String? = if (SEVERAL.containsMatchIn(text)) null else DRINK.findAll(text).map { it.groupValues[1].lowercase().replace(" ", "") }.distinct().singleOrNull()
        private val NONE = Regex("\\b(no|didn't|did not|without|zero|haven't|have not|skipped)\\b", RegexOption.IGNORE_CASE)
        private const val N = "(\\d+(?:\\.\\d)?|an?|one|two|three|four|five|six)"
        private val MG = Regex("(\\d+)\\s*mg", RegexOption.IGNORE_CASE)
        private val DRINKS = Regex("\\b$N\\s+(?:\\w+\\s+)?(?:beers?|drinks?|shots?|cocktails?|whiske?ys?|vodkas?|gins?)\\b|\\b$N\\s+glass(?:es)?\\s+of\\s+wine", RegexOption.IGNORE_CASE)
        private val RATED = Regex("\\b([1-5])\\s*(?:/|out of)\\s*5\\b|\\b(?:focus|mood|energy|stress|soreness)(?:\\s+(?:was|is|level|at|around|about|like))*\\s+([1-5])(?![\\d:./]|\\s*(?:am|pm|out|h))", RegexOption.IGNORE_CASE)
        private val WORDS = mapOf("a" to 1.0, "an" to 1.0, "one" to 1.0, "two" to 2.0, "three" to 3.0, "four" to 4.0, "five" to 5.0, "six" to 6.0)
        private fun number(s: String): Double? = WORDS[s.trim().lowercase()] ?: Regex("\\d+(?:\\.\\d+)?").find(s)?.value?.toDoubleOrNull()
        private val NAMES = linkedMapOf("ran|run|jog" to "Run", "walk" to "Walk", "cycl|bike" to "Ride", "swam|swim" to "Swim", "yoga" to "Yoga", "pilates" to "Pilates",
            "hik" to "Hike", "football" to "Football", "soccer" to "Soccer", "badminton" to "Badminton", "cricket" to "Cricket", "tennis" to "Tennis",
            "basketball" to "Basketball", "weights|lift" to "Weights", "gym" to "Gym")
    }
}

internal fun StoredFood.tell(): String = listOfNotNull(kcal?.let { "${it.toInt()} kcal" }, protein?.let { "${it.toInt()} g protein" }, carbs?.let { "${it.toInt()} g carbs" }, fat?.let { "${it.toInt()} g fat" })
    .takeIf { it.isNotEmpty() }?.joinToString(", ", if (said) ", " else ", estimated at ").orEmpty()

internal fun List<StoredSet>.tell(): String = groupBy { it }.entries.joinToString("; ") { (s, l) -> "${s.exercise} ${l.size} x ${s.reps}${s.weightKg?.let { " at ${Series.WEIGHT.format(it)}" }.orEmpty()}" }
