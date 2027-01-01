package com.openband.app.ai

import com.openband.app.model.JournalKind
import java.time.DayOfWeek

/** What a piece of text is about. */
internal enum class Topic(val journal: JournalKind? = null) {
    SLEEP, WOKE, NAP, WORKOUT,
    MEAL(JournalKind.MEAL), CAFFEINE(JournalKind.CAFFEINE), ALCOHOL(JournalKind.ALCOHOL),
    FOCUS(JournalKind.FOCUS), MOOD(JournalKind.MOOD), ENERGY(JournalKind.ENERGY), STRESS(JournalKind.STRESS), SORENESS(JournalKind.SORENESS),
    ILLNESS(JournalKind.ILLNESS), NOTE(JournalKind.NOTE),
    WATER, WEIGHT, /** One of the habits the person keeps an eye on. */ HABIT;

    val isRating get() = this in FOCUS..SORENESS
    /** Happened at a moment that has to be known. The others describe how the person is now. */
    val isEvent get() = this == MEAL || this == CAFFEINE || this == ALCOHOL
}

internal data class Clause(
    val text: String,
    val topics: List<Topic>,
    val times: List<Said>,
    val day: DayWord,
    /** How many days ago EARLIER is. */
    val back: Int,
    /** Only a time, cut off by commas, so it is unclear what it belongs to. */
    val looseTime: Boolean,
)

/** Splits rough text into pieces and recognises the common ones without a model. */
internal object Phrases {
    private fun r(s: String) = Regex("\\b(?:$s)\\b", RegexOption.IGNORE_CASE)

    // Order matters: a match is taken out before the next rule looks, so "energy drink" isn't about energy.
    private val rules = listOf(
        Topic.NOTE to r("(?:skipped|missed|didn't (?:have|eat)|did not (?:have|eat)|no) (?:my )?(?:breakfast|lunch|dinner|food)|decaf"),
        Topic.NOTE to r("(?:slept|sleep was|sleep) (?:really |very |so |quite |pretty )?(?:well|badly|bad|poorly|good|great|terribly|terrible|okay|ok|fine|like a \\w+)|(?:didn't|did not|couldn't|could not|can't) (?:really )?sleep(?: \\w+)?"),
        Topic.WATER to r("(?:drank|drunk|drinking|drink|had) (?:[\\w.,]+ ){0,6}?water|water"),
        Topic.WEIGHT to r("(?:i )?weigh(?:ed|t)?(?: myself)?(?: in)?(?: at)?(?= .*\\d)"),
        Topic.ILLNESS to r("sick|ill|fever|flu|headache|head ache|migraine|cough(?:ing)?|sore throat|nause\\w+|stomach ?ache|(?:have|got|caught) a cold|vomit\\w*|threw up"),
        Topic.CAFFEINE to r("coffees?|espressos?|lattes?|cappuccinos?|americanos?|teas?|chai|matcha|energy drinks?|red ?bulls?|caffeine|colas?|coke"),
        Topic.ALCOHOL to r("beers?|wines?|whiske?ys?|vodkas?|rum|gin|tequilas?|shots?|cocktails?|alcohol|\\w+ drinks|drank|drinking"),
        Topic.NAP to r("nap(?:ped)?|naps|dozed(?: off)?"),
        Topic.WOKE to r("wake ?up|woke(?: ?up)?|wokeup|awake|got up|get up|up at"),
        Topic.SLEEP to r("slept|sleep(?:ing)?|slpt|fell asleep|went to (?:bed|sleep)|asleep|in bed"),
        Topic.WORKOUT to r("work ?out|worked out|gym|ran(?! (?:late|out|into))|run(?! (?:late|out|errands|into))|running|jog(?:ged|ging)?|cycl(?:ed|ing)|bike ride|swam|swim(?:ming)?|yoga|pilates|walk(?:ed)?|hik(?:e|ed|ing)|football|soccer|badminton|cricket|tennis|basketball|lift(?:ed|ing) weights|weights|exercised?"),
        Topic.MEAL to r("breakfast|brunch|lunch|dinner|supper|snacks?|snacked|ate|eaten|meal"),
        Topic.SORENESS to r("sore(?:ness)?|achy|aching|stiff"),
        Topic.STRESS to r("stress(?:ed|ful)?|anxious|overwhelmed"),
        Topic.FOCUS to r("focus(?:ed|sed)?|productive|productivity|concentrat\\w+|distracted|unfocused"),
        Topic.ENERGY to r("tired|exhausted|sleepy|fatigued?|drained|energetic|energy|groggy|worn out|wiped out|refreshed"),
        Topic.MOOD to r("mood|happy|sad|upset|angry|irritable|irritated|cheerful|feeling (?:low|down|good|great|bad)|felt (?:low|down|good|great|bad)"),
    )
    private val filler = r("i|i'm|im|am|a|an|the|so|um|uh|and|or|then|was|were|had|have|been|felt|feel|feeling|it|today|yesterday|(?:mon|tues|wednes|thurs|fri|satur|sun)day|this morning|last night|around|about|at|by|like|also|just|now|ok|okay|hey|hi|hello|good morning|morning|ish|maybe|think|to|from|till|until|o'clock|please|log|add|note")
    private val number = Regex("\\d+")
    private val hard = Regex("[,;!\\n]+|\\.(?!\\d)|\\?+")
    private val soft = Regex("\\s+(?:and then|after that|then|and|but)\\s+|\\s+(?=(?:i )?(?:woke|wokeup|got up)\\b)", RegexOption.IGNORE_CASE)
    private val question = Regex("^\\W*(?:(?:so|and|but|ok|okay|hey|hi|um|uh|well|also|then|now)\\W+)*(?:how|what|why|when|which|who|did|does|do|is|are|was|were|am|can|could|should|will|show|compare|tell me)\\b", RegexOption.IGNORE_CASE)

    fun isQuestion(text: String) = text.trim().endsWith("?") || question.containsMatchIn(text)

    /** What is left once times and filler words are gone. Blank means that nothing was said beyond them. */
    private fun content(text: String, times: List<Said>): String {
        var rest = text
        for (t in times.sortedByDescending { it.at.first }) rest = rest.removeRange(t.at)
        return rest.replace(filler, " ").replace(number, " ").replace(Regex("[^\\p{L}]+"), " ").trim()
    }

    fun topics(text: String): List<Topic> {
        var rest = text
        return rules.mapNotNull { (topic, rule) ->
            if (!rule.containsMatchIn(rest)) null else topic.also { rest = rule.replace(rest, " | ") }
        }.distinct().sortedBy { it.ordinal }
    }

    private val weekday = r("(?:on |last )?(monday|tuesday|wednesday|thursday|friday|saturday|sunday)")

    fun split(text: String, today: DayOfWeek? = null): List<Clause> {
        val out = mutableListOf<Clause>()
        var day = DayWord.NONE
        var back = 1
        for (sentence in text.split(hard)) {
            var first = true
            for (part in sentence.split(soft).map { it.trim() }) {
                if (part.isEmpty()) continue
                val low = part.lowercase()
                val named = weekday.find(low)?.let { DayOfWeek.valueOf(it.groupValues[1].uppercase()) }
                if (named != null && today != null) { back = (today.value - named.value + 7) % 7; day = if (back == 0) DayWord.TODAY else DayWord.EARLIER }
                else day = when {
                    "last night" in low || "yesterday night" in low || "yesterday evening" in low -> DayWord.LAST_NIGHT
                    "yesterday" in low && "from yesterday" !in low -> DayWord.EARLIER.also { back = 1 }
                    "today" in low || "this morning" in low -> DayWord.TODAY
                    else -> day
                }
                val times = Times.find(part)
                val topics = topics(part)
                val content = content(part, times)
                val before = out.lastOrNull()
                when {
                    topics.isNotEmpty() -> out += Clause(part, topics, times, day, back, false)
                    content.isEmpty() && times.isEmpty() -> Unit
                    content.isEmpty() -> out += Clause(part, topics, times, day, back, true)
                    // "eggs and toast", or "breakfast, eggs, toast": more about the same thing.
                    before != null && times.isEmpty() && (!first || (Topic.MEAL in before.topics && content.split(" ").size <= 2)) ->
                        out[out.size - 1] = before.copy(text = before.text + (if (first) ", " else " and ") + part)
                    else -> out += Clause(part, topics, times, day, back, false)
                }
                first = false
            }
        }
        return out
    }
}
