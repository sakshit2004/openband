package com.openband.app.ai

import com.openband.app.model.Draft
import java.io.File
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assume

/**
 * Whole conversations with the live default model, on made-up data, for reading through. Runs only when asked:
 *   LIVE_TALK=/tmp/talk.txt OPENROUTER_KEY=... ./gradlew :ai:testDebugUnitTest --tests '*LiveTalk'
 * LIVE_ONLY=4,5 has only those conversations, and LIVE_LOG=file keeps what the model was told.
 */
class LiveTalk {
    private val talks = listOf(
        listOf("hey so um I'm feeling super drained today like I had three beers last night around 10 and yeah just a rough one", "I'd say 2 honestly and also I had a burrito for lunch at 1", "yeah save it",
            "so why do I feel like this and should I still go for my run at 6", "ok and how does that compare to what I told you earlier", "thanks"),
        listOf("okay so um woke up at like 7 no wait 8 slept at around 2:45 I think and then coffee at 9 and um work was super stressful like a 4 out of 5 and my legs are sore from yesterday", "it was a normal coffee so like a hundred",
            "3 maybe and oh I forgot I also had another coffee at 3 pm same size", "The app's", "save everything", "is my stress showing up in my heart rate"),
        listOf("feeling amazing today like 5 out of 5 energy", "no don't save that", "what should I do tonight to sleep better", "what did I eat yesterday", "and how does my sleep look this week compared to last"),
        listOf("how much sleep do I need tonight and when should I go to bed", "ok and can I go hard at the gym today or no", "am I getting fitter", "how many steps did I do", "am I overtraining"),
        listOf("hey okay so let me tell you about my whole day so um I woke up at like 8 30 felt pretty groggy honestly slept at around 3 I was gaming with the guys and then um had a coffee at 9 just a normal one and then at 10 30 I had this uh presentation with the client that I was so nervous about but it went fine actually and then lunch at 12 30 we got ramen it was really good and um after that I just did emails and it was super chill like a really calm afternoon and then another coffee around 2 and yeah now my back kind of hurts from sitting and I'm kinda tired but like in a good mood you know",
            "normal coffees both, energy like a 2, mood 4", "yes", "so what was the most interesting thing about today", "haha yeah there was a deadline thing at 2 30 I forgot about that it was stressful as hell"),
        listOf("ok so yesterday um I slept fine I guess then I had this meeting at 10 which was super stressful then nothing much and gym from 6 to 7 it was honestly super easy like I barely did anything and then dinner around 9 and a glass of wine with it and scrolled till 3", "how do I fall asleep faster", "lol ok good point", "hi"),
        listOf("I have a headache and I skipped breakfast", "yes", "undo that", "how's my recovery and do you think I'm getting sick"),
        listOf("had like three glasses of water so far and I did my stretching this morning but last night I was on my phone in bed again um and I weighed myself 72.4 kilos", "save it", "does stretching do anything for my sleep", "how are my habits going this week"),
        listOf("oh and just so you know I'm training for a half marathon in May and I usually work evenings so my bedtime is always late, anyway had lunch at 1", "so should I run today", "what do you know about me", "actually forget the half marathon I'm not doing it"),
        // Short everyday messages, where the link with the band is easy to miss.
        listOf("ugh so tired today", "had a big coffee just now", "I have a run planned for tomorrow morning, my brother ran 10k today", "what should I do about being tired"),
        listOf("for breakfast I had two eggs and toast with butter at 9 and then lunch was a chicken burrito bowl at 1", "oh wait breakfast was at 10 and it was three eggs", "how much protein is that so far", "actually I didn't have the burrito bowl"),
        listOf("went to the gym yesterday and did bench 3 sets of 8 at 60 kilos and squats 5 by 5 at 80", "drank like a litre of water since then", "that presentation this morning at 10 30 was brutal, and had some beers last night", "like three I think"),
        // Setting things up.
        listOf("wake me up at 6 30 tomorrow and uh I wanna sleep 8 hours at least 5 nights a week", "actually make the alarm half an hour later and every weekday", "ok turn the alarm off again"),
        listOf("I want to start meditating like 4 times a week, can you track that, oh and I had a coffee at 9", "remind me to fill in my journal at 9 in the evening", "my blood pressure was 128 over 82 this morning at 8", "I'm 31 by the way and five foot eleven"),
        listOf("can you make me a plan to run 5k in six weeks, I've never really run before, three days a week", "move the wednesday runs to thursday", "actually make me a strength plan instead, 4 weeks, two days a week", "yes do that"),
        listOf("I'm going on holiday from monday until next friday so no training, don't count those days for my usual", "starting a run now", "ok I'm done", "remind me to take my vitamins at 8", "set an alarm"),
        listOf("I got up at 7 and felt great, gonna hit the gym later", "I fly to Lisbon on the 9th and I'm back home on the 16th", "make me a gym routine for push day, bench is at 60 kilos", "remove the sleep goal"),
        listOf("I want to walk more, like 9000 steps a day, and my back is killing me from all the sitting", "I'm taking this week off, I'm sick", "can you remind me when it's time for bed", "hmm what goals do I have right now", "I'm feeling better so end the break"),
        listOf("make me a running plan for four weeks, two days a week", "scrap that, make me a cycling plan instead, same length", "yeah swap it", "my glucose was 5.4 before breakfast at 7 30, had oats and a banana at 8", "wake me at 5 45 on weekdays, and I can be woken up to 20 minutes earlier"),
    )

    @Test fun talk() {
        val out = System.getenv("LIVE_TALK")
        Assume.assumeTrue(out != null)
        runBlocking(Dispatchers.Default) {
            val texts = (System.getenv("LIVE_ONLY")?.split(",")?.map { talks[it.toInt()] } ?: talks).map { lines -> async {
                val store = ModelComparison().made()
                val log = System.getenv("LIVE_LOG")?.let(::File)
                val raw = OpenRouter(object : KeyStore { override var key: String? = System.getenv("OPENROUTER_KEY") })
                val model = object : LanguageModel by raw {
                    override suspend fun generate(system: String, user: String, schema: kotlinx.serialization.json.JsonObject?): String {
                        val r = raw.generate(system, user, schema)
                        if (schema == null) log?.appendText("### SYSTEM\n$system\n### USER\n$user\n### REPLY\n$r\n")
                        return r
                    }
                }
                val me = Person(scope = CoroutineScope(Dispatchers.Default)) { c, s -> OpenBandAssistant(store, store, store, c, model, s, { ZONE }, { at("2030-03-10T16:00") }, com.openband.app.metrics.HeartMetricsEngine(), measurements = FakeMeasurements(), personal = FakePersonal(), plans = FakePlans("Stretching", "No phone in bed"), foods = FakeFoods(store), strength = FakeStrength(store), haptics = FakeHaptics(), reminders = FakeReminders(), training = FakeTraining()) }
                lines.map { line ->
                    val start = System.nanoTime(); val r = me.send(line)
                    val drafts = r.drafts.map { d -> when (d) {
                        is Draft.Journal -> "${d.entry.kind} ${d.entry.value} ${Clock(0, ZONE).run { "${date(d.entry.timeMs)} ${show(d.entry.timeMs)}" }} \"${d.entry.note}\""
                        is Draft.Sleep -> "SLEEP ${Clock(0, ZONE).run { "${show(d.correction.startMs)} to ${show(d.correction.endMs)}" }}"
                        is Draft.Measured -> "${d.measurement.kind} ${d.measurement.value} \"${d.words}\""
                        is Draft.HabitDone -> "HABIT ${d.habit.name} ${d.answer.done} ${d.answer.date}"
                        is Draft.Exercise -> "WORKOUT ${d.workout.type} ${Clock(0, ZONE).run { "${show(d.workout.startMs)} to ${show(d.workout.endMs!!)}" }} ${d.sets.map { StoredSet(it.exercise, it.reps, it.weightKg) }.tell()}"
                        is Draft.Change -> "SETUP ${d.title}: ${d.detail}"
                        is Draft.Food -> "FOOD \"${d.entry.what}\" ${Clock(0, ZONE).show(d.entry.timeMs)} ${d.entry.numbers}"
                    } }
                    "ME: $line\nAI (${(System.nanoTime() - start) / 1_000_000} ms${r.problem?.let { ", $it" }.orEmpty()}): ${r.text}\n    ${me.last().drafts}, choices ${r.choices}\n    entries $drafts\n    based on ${r.evidence}"
                }.joinToString("\n", postfix = "\n\n=====\n")
            } }.awaitAll()
            File(out!!).writeText(texts.joinToString("\n"))
        }
    }
}
