package com.openband.app.ai

import com.openband.app.model.*
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import java.util.Random
import kotlin.test.Test
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.*
import org.junit.Assume

/**
 * Gives every model the same made-up messages and questions through the app's own code. Runs only when asked:
 *   COMPARE_MODELS=maker/model,maker/model OPENROUTER_KEY=... ./gradlew :ai:testDebugUnitTest --tests '*ModelComparison'
 * COMPARE_ONLY=read is a cheap first round without the questions, and COMPARE_ONLY=ask has just the questions. COMPARE_ONLY=voice has long dictated messages, and COMPARE_ONLY=rest the everyday messages the first round leaves out. COMPARE_LOGS=folder keeps what each one said.
 */
class ModelComparison {
    private val now = "2030-03-10T16:00"

    /** [want] lists "topic start end", with ? after a time that has to be asked about and | between equally good readings. */
    private class Case(val text: String, vararg val want: String, val open: String? = null, val earlier: String? = null, val plan: String? = null) {
        val points get() = maxOf(1, want.size) + if (plan != null) 1 else 0
    }
    /** Long and rambling, the way people dictate. "@1" means yesterday, "#4" an amount or rating. */
    private val voice = listOf(
        Case("okay so um yesterday was kind of a long day I woke up at like 7 30 no wait it was 8 and then I had a coffee around 9 and uh work was crazy I was super stressed like a 4 out of 5 and then I skipped lunch basically just had a banana at 2 and then gym from 6 to 7 15 legs you know and dinner was late like 9 30 pasta and a glass of wine with that and then I was on my phone forever so I probably fell asleep at like 1 30 and um today I got up at 9 20 feeling pretty groggy honestly and my legs are really sore and I had like two coffees already one at 10 and one just now so yeah does that explain why I feel so dead",
            "sleep - 8 @1", "caffeine 9 @1", "stress @1 #4", "note @1", "meal 2 @1", "workout 6 7:15 @1", "meal 9:30 @1", "alcohol 9:30 @1", "sleep 1:30 9:20", "energy", "soreness", "caffeine 10", "caffeine", plan = "sleep"),
        Case("hey so um I think I slept okay I don't know like I went to bed at 11 but then I was scrolling and scrolling so I guess asleep by 12 30 and then the neighbours dog woke me up at 4 for like twenty minutes and finally got up at 7 45 oh and before bed I took magnesium around 10 30 and then breakfast was like oats and eggs at 8 30 with a black tea then I had this meeting at 10 that went really well so I'm in a good mood and focus was great all morning I'd say 5 out of 5 and then for lunch I had a burrito at 1 and since then I've had a bit of a headache and I'm crashing hard and I have a run planned at 6 should I still do it",
            "sleep 12:30 7:45", "note 10:30", "meal 8:30", "caffeine 8:30", "mood", "focus #5", "meal 1", "illness", "energy", plan = "recovery"),
        Case("okay catching up because I forgot to log stuff um friday I played badminton from like 7 to 8 30 and had three beers after around 9 30 slept super late like 2 am and saturday I woke up at 11 didn't do much had pizza for dinner at 8 no alcohol saturday um and what else oh yeah I had two energy drinks on saturday one at 1 and one at 4 which was dumb because I couldn't sleep until 3 then woke up today at 10 30 so I'm like a 2 out of 5 on energy wait no more like a 1 and actually the beers were two not three sorry",
            "workout 7 8:30 @2", "alcohol 9:30 @2 #2", "sleep 2 11 @1", "meal 8 @1", "alcohol @1", "caffeine 1 @1", "caffeine 4 @1", "sleep 3 10:30", "energy #1"),
    )
    /** The first ones are the hardest and make up the first round. */
    private val cases = listOf(
        Case("I slept around 2 am and wokeup 8am, sleepy, had breakfast, at around 9, went out", "sleep 2 8", "energy", "meal 9?"),
        Case("up till 3 watching a show, alarm at 10, feel like a zombie", "sleep 3 10", "energy"),
        Case("didnt sleep til 4, woke up at noon", "sleep 4 12"),
        Case("8 hrs sleep, 45 min walk at 1 pm, 1 glass of wine with lunch at 2", "sleep", "workout 1", "alcohol 2", "meal 2"),
        Case("no wait breakfast was at 10", "corrects", "meal 10", open = "meal: \"had breakfast\" at 9:00"),
        Case("and the week before?", earlier = "how much did I sleep last week?", plan = "sleep"),
        Case("slept 2 to 9. is that less than usual?", "sleep 2 9", plan = "sleep"),
        Case("coffee at 8, another at 11 and a third just now", "caffeine 8", "caffeine 11", "caffeine"),
        Case("no drinks last night, slept like a baby", "alcohol", "note"),
        Case("not tired anymore, dozed off around 2 for 30 mins", "energy", "nap 2"),
        Case("went to bed at 11 but only fell asleep around 1:30, up at 8", "sleep 1:30 8"),
        Case("took magnesium at 11 last night and slept at 12, up 7:45", "note 11", "sleep 12 7:45"),
        Case("crashed at like 2ish got up 10 feeling dead", "sleep 2 10", "energy"),
        Case("slpt 12:30 to 8 am, brekfast 9 am eggs and toast then cofee at 10", "sleep 12:30 8", "meal 9", "caffeine 10"),
        Case("had 2 coffees, one at 9am and one at 3pm", "caffeine 9", "caffeine 3"),
        Case("headache since morning, skipped lunch", "illness", "note"),
        Case("played badminton from 6 to 7 pm yesterday then 2 beers around 9", "workout 6 7", "alcohol 9"),
        Case("work was hell today, couldn't concentrate at all", "stress", "focus"),
        Case("gym 5 to 6, legs are killing me", "workout 5 6", "soreness"),
        Case("feeling amazing today", "mood"),
        Case("rice and beans at 2 and tea at 4", "meal 2", "caffeine 4"),
        Case("met Alex about the flat, felt pretty anxious after", "note", "stress|mood"),
        Case("ate pizza at 1 am, slept 3 to 11", "meal 1", "sleep 3 11"),
        Case("ran for 40 min at 7 am, knees sore", "workout 7", "soreness"),
        Case("thanks!"),
        Case("fever and cough, stayed in bed all day", "illness"),
    ).let { when (ONLY) { "read" -> it.take(12); "ask" -> emptyList(); "voice" -> voice; "rest" -> it.drop(12); else -> voice + it } }

    /** Each group needs at least one of its calculations. */
    private class Ask(val text: String, vararg val need: Set<String>)
    private val asks = listOf(
        Ask("why am I so tired today?", setOf("sleep")),
        Ask("does coffee mess with my sleep?", setOf("relate journal:caffeine", "relate sleep", "patterns journal:caffeine", "patterns sleep")),
        Ask("hows my recovery trending this month", setOf("trend recovery")),
        Ask("what was my worst night in the last 30 days?", setOf("lowest sleep", "lowest recovery")),
        Ask("what did I eat yesterday", setOf("entries ")),
        Ask("am I ready for a hard workout?", setOf("recovery"), setOf("strain", "hrv", "resting_hr", "sleep")),
        Ask("did I sleep less than usual", setOf("compare sleep")),
        Ask("is going to bed late hurting my sleep? what should I do tonight?", setOf("relate bedtime", "relate sleep", "patterns bedtime", "patterns sleep")),
    )

    private class Counter(var cost: Double = 0.0, val ms: MutableList<Long> = mutableListOf())

    @Test fun compare() {
        val names = System.getenv("COMPARE_MODELS")?.split(",").orEmpty()
        Assume.assumeTrue(names.isNotEmpty())
        val key = System.getenv("OPENROUTER_KEY")
        runBlocking {
            val rows = coroutineScope { names.map { async { row(it, key) } }.awaitAll() }
            val table = (listOf("model | reading /${cases.sumOf { it.points }} | extra | plans /${asks.size} | answers accepted /${asks.size} | median s | slowest s | cost for all") + rows).joinToString("\n")
            println(table)
            System.getenv("COMPARE_LOGS")?.let { File(it, "summary.txt").appendText(table + "\n") }
        }
    }

    private suspend fun row(name: String, key: String): String = coroutineScope {
        val count = Counter()
        val log = StringBuilder("# $name\n")
        val gate = Semaphore(4)
        val raw = OpenRouter(object : KeyStore { override var key: String? = key }, name, onReply = { r ->
            synchronized(count) { count.cost += ((r["usage"] as? JsonObject)?.get("cost") as? JsonPrimitive)?.doubleOrNull ?: 0.0 }
        })
        val model = object : LanguageModel by raw {
            override suspend fun generate(system: String, user: String, schema: JsonObject?): String = gate.withPermit {
                val t = System.nanoTime()
                raw.generate(system, user, schema).also { synchronized(count) { count.ms += (System.nanoTime() - t) / 1_000_000 } }
            }
        }
        val reader = ModelReader(model)
        val read = cases.map { c -> async {
            val r = try { reader.read(Times.tidy(c.text), listOfNotNull(c.earlier), listOfNotNull(c.open), LocalDateTime.parse(now)) } catch (e: ModelException) { synchronized(log) { log.append("${e.problem}\n") }; null }
            val got = r?.let { it.pieces.map(::show) + if (it.changes.any { c -> c != null }) listOf("corrects") else emptyList() }.orEmpty().toMutableList()
            val all = got.toList()
            var hit = c.want.count { w -> got.find { g -> w.split("|").any { same(it, g) } }?.also(got::remove) != null }
            if (c.want.isEmpty() && r != null && got.isEmpty() && (c.plan != null || r.plan == null)) hit++
            if (c.plan != null && r?.plan?.items.orEmpty().any { it.series == c.plan }) hit++
            synchronized(log) { log.append("[$hit/${c.points}] ${c.text}\n    want ${c.want.toList()} ${c.plan.orEmpty()}\n    got  $all ${r?.plan?.items.orEmpty()}\n") }
            hit to got.count { !it.startsWith("note") }
        } }.awaitAll()
        val store = made()
        val answered = asks.filter { ONLY == null || ONLY == "ask" }.map { a -> async {
            var refused = false
            var plan: QueryPlan? = null
            val spy = object : LanguageModel by model {
                override suspend fun generate(system: String, user: String, schema: JsonObject?): String {
                    if ("That can't be sent because" in user) refused = true
                    return model.generate(system, user, schema).also { if (schema != null) plan = reader.parse(it, a.text)?.plan }
                }
            }
            val r = Person(scope = this) { c, scope -> OpenBandAssistant(store, store, store, c, spy, scope, { ZONE }, { at(now) }) }.send(a.text)
            val ops = plan?.items.orEmpty().flatMap { q -> listOf("${q.op.name.lowercase()} ${q.series}", q.series, "${q.op.name.lowercase()} ${q.with}") }.toSet()
            val good = a.need.all { group -> group.any { it in ops } }
            synchronized(log) { log.append("[plan ${if (good) "ok" else "BAD $ops"}${if (refused) ", refused once" else ""} ${r.problem ?: ""}] ${a.text}\n    ${r.text.replace("\n", " ")}\n") }
            good to (!refused && r.problem == null)
        } }.awaitAll()
        System.getenv("COMPARE_LOGS")?.let { File(it, name.replace('/', '_') + ".txt").writeText(log.toString()) }
        val s = count.ms.sorted().map { it / 1000.0 }
        "%s | %d | %d | %d | %d | %.1f | %.1f | $%.4f".format(Locale.ROOT, name, read.sumOf { it.first }, read.sumOf { it.second }, answered.count { it.first }, answered.count { it.second },
            s.getOrElse(s.size / 2) { 0.0 }, s.lastOrNull() ?: 0.0, count.cost)
    }

    private fun show(p: Piece): String {
        fun t(s: Said?) = (s as? Said.Clock)?.let { "${it.hour}${if (it.minute > 0) ":%02d".format(it.minute) else ""}" }
        val from = t(p.start); val to = t(p.end)
        val day = if (p.day == DayWord.EARLIER) "@${p.back}" else null
        val much = p.amount?.let { Regex("\\d+").find(it)?.value ?: WORDS.indexOf(it.lowercase().substringBefore(' ')).takeIf { i -> i >= 0 }?.toString() }?.let { "#$it" }
        return listOfNotNull(p.topic.name.lowercase(), from?.let { it + if (p.unclear) "?" else "" } ?: to?.let { "-" }, to, day, much).joinToString(" ")
    }

    /** Day and amount count only where [want] gives them. Last night counts as yesterday. */
    private fun same(want: String, got: String): Boolean {
        val w = want.split(" "); val g = got.split(" ")
        fun bare(l: List<String>) = l.filter { it[0] !in "@#" }
        return bare(w) == bare(g) && w.filter { it[0] in "@#" }.all { it in g }
    }

    /** Sixty made-up days. */
    internal fun made(): FakeStore {
        val r = Random(7); val today = LocalDate.parse("2030-03-10")
        val days = (60L downTo 0).map { back ->
            val d = today.minusDays(back)
            val end = d.atTime(8, 0).plusMinutes((r.nextGaussian() * 30).toLong()).atZone(ZONE).toInstant().toEpochMilli()
            val start = end - ((if (back == 0L) 5.2 else 7.4 + r.nextGaussian() * 0.6) * 3_600_000).toLong()
            DailyMetrics(d, 60 + r.nextGaussian() * 12, 10 + r.nextGaussian() * 3, 53 + r.nextGaussian() * 2 + if (back == 0L) 5 else 0, 82 + r.nextGaussian() * 9,
                SleepSession(start, end, listOf(StageSpan(start, end, SleepStage.ASLEEP)), 0.9), 75.0, 1.2, 0.9)
        }
        // Today: a tense half hour at 10:30, a busy one at 14:30, and otherwise calm.
        val beats = beats("2030-03-10T08:30", "2030-03-10T16:00") { m -> when (m) { in 630..665 -> 104; in 870..900 -> 101; else -> 74 + m % 5 } } +
            beats("2030-03-09T08:00", "2030-03-09T23:59") { m -> when (m) { in 1080..1150 -> 138 + m % 9; in 600..640 -> 72; in 900..930 -> 106; else -> 73 + m % 6 } }
        val gym = Workout(at("2030-03-09T18:04"), at("2030-03-09T19:09"), 142, 171, 11.2)
        return FakeStore(days, listOf(gym), beats).apply {
            journal += JournalEntry(at("2030-03-09T13:00"), JournalKind.MEAL, 1.0, "rice and beans", 1)
            journal += JournalEntry(at("2030-03-09T20:00"), JournalKind.MEAL, 1.0, "pasta", 2)
            journal += JournalEntry(at("2030-03-09T22:00"), JournalKind.CAFFEINE, 100.0, "late coffee", 3)
        }
    }

    private companion object { val WORDS = listOf("no", "one", "two", "three", "four", "five"); val ONLY: String? = System.getenv("COMPARE_ONLY") }
}
