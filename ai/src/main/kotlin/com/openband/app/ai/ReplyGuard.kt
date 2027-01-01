package com.openband.app.ai

/**
 * Decides whether a model's answer may be shown.
 *
 * Every figure in it has to be one that was calculated here, with the same unit, or one the person gave. It may be rounded
 * the way people talk, but only with a word like "about" that fits. A sentence about people in general may have figures of
 * its own. Anything else, a difference turned the wrong way round, a proven cause, a diagnosis or a claim that something
 * was saved is refused whole. This can't catch every wrong opinion in plain words, so the facts used are always returned
 * for the screen to show beside the text.
 */
internal object ReplyGuard {
    /** [text] is null when [problem] says why it was refused. */
    data class Checked(val text: String?, val used: List<Fact>, val problem: String?)

    /**
     * @param theirs what the person said, and anything else with figures that may be repeated
     * @param filledIn whether the app stores what they said by itself, so that saying so is true
     */
    fun check(reply: String, facts: List<Fact>, theirs: String = "", filledIn: Boolean = false): Checked {
        val known = facts.associateWith { figures(it.text) }
        val allowed = known.values.flatten() + figures(theirs)
        val text = markRounded(reply.trim().replace("*", "").replace(Regex("\\s*\u2014\\s*"), ", "), allowed)
        val parts = sentences(text)
        val own = parts.filterNot(::general).flatMap { s -> figures(s).filterNot { it.advice && !ABOUT_THEM.containsMatchIn(s) } }
        val stranger = own.firstOrNull { f -> allowed.none { f.fits(it) } }
        val problem = when {
            text.isEmpty() || text.startsWith("{") -> "was empty"
            text.length > MAX_LENGTH -> "was too long"
            stranger != null -> "had the figure \"${stranger.said}\", which is not in the facts (round only with a fitting word, such as \"about 5 hours\", or leave it out)"
            text.any { it.category == CharCategory.OTHER_NUMBER || it.category == CharCategory.LETTER_NUMBER } -> "had a figure that is not in the facts"
            facts.any { madeUnusual(it, parts) } -> "called something low or high that is within their usual range"
            facts.any { turnedRound(it, text) } -> "turned a difference the wrong way round"
            else -> parts.firstNotNullOfOrNull { s ->
                CAUSE.find(s)?.takeIf { !HEDGE.containsMatchIn(s) && !general(s) }?.let { "claimed a proven cause (\"${it.value}\")" }
                    ?: DIAGNOSIS.find(s)?.takeIf { !(it.value.lowercase() in theirs.lowercase() && UNSURE.containsMatchIn(s)) }?.let { "gave a diagnosis (\"${it.value}\")" }
            } ?: BANNED.filterNot { filledIn && it === SAVED }.firstNotNullOfOrNull { (why, r) -> r.find(text)?.let { "$why (\"${it.value}\")" } }
        }
        if (problem != null) return Checked(null, emptyList(), problem)
        val used = known.filterValues { list -> list.any { k -> own.any { it.fits(k) } } }.keys.toList()
        // The background is in every reply, so it is shown only when it was used.
        return Checked(text, used.ifEmpty { facts.filterNot { it.id.startsWith("now.") } }, null)
    }

    /** "You slept 5 hours" for 5 h 12 min becomes "about 5 hours". */
    private fun markRounded(text: String, allowed: List<Figure>): String {
        var out = text
        for (m in FIGURE.findAll(text).toList().asReversed()) {
            val f = figure(text, m)
            if (f.round != Round.NONE || f.unit != "min" && f.unit != "clock" || allowed.any { f.fits(it) }) continue
            val word = if (f.unit == "clock") "around" else "about"
            if (allowed.any { it.unit == f.unit && f.copy(round = Round.NEAR).fits(it) }) out = out.replaceRange(m.range, "$word ${m.value}")
        }
        return out.replace("at around", "around")
    }

    /** For a value within the usual range: is it called low or high right beside its figure? */
    private fun madeUnusual(fact: Fact, sentences: List<String>): Boolean {
        if ("within your usual range" !in fact.text) return false
        val value = figures(fact.text.substringBefore(", within")).firstOrNull() ?: return false
        return sentences.any { s -> val t = digits(s); FIGURE.findAll(t).any { m -> figure(t, m).let { it.unit != null && it.fits(value) } && ODD.containsMatchIn(t.substring(maxOf(0, m.range.first - 14), minOf(t.length, m.range.last + 16))) } }
    }

    private fun sentences(text: String) = text.split(Regex("(?<=[.!?])\\s+|\\n+")).filter { it.isNotBlank() }
    /** About people, not about this person. */
    private fun general(s: String) = PEOPLE.containsMatchIn(s) && !YOU.containsMatchIn(s)

    private enum class Round { NONE, NEAR, /** a little more than said */ OVER, /** a little less */ UNDER }

    /** [value] is in minutes for a length ("min") and since midnight for a time of day ("clock"). */
    private data class Figure(val said: String, val value: Double, val unit: String?, val round: Round, val half: Boolean = false, val whole: Boolean = false) {
        /** A length to do something for, such as a 20 minute walk. */
        val advice get() = unit == "min" && value in 5.0..60.0 && value % 5 == 0.0

        /** Whether this may stand for the calculated [k]. */
        fun fits(k: Figure): Boolean {
            val clock = unit == "clock" || k.unit == "clock"
            if (clock) {
                // "Around 3" for 03:17. A bare number is a time only with such a word.
                if (k.unit != "clock") return k.unit == null && k.value * 60 == value % 720
                if (unit != null && unit != "clock") return false
                if (unit == null && (round == Round.NONE || value > 24)) return false
                val mine = if (unit == null) value * 60 else value
                val day = if (half || mine >= 780) 1440.0 else 720.0
                val off = (k.value - mine + day * 3.5) % day - day / 2
                return if (round == Round.NONE) off == 0.0 else near(off, 20.0)
            }
            if (unit != null && k.unit != null && unit != k.unit) return false
            val off = k.value - value
            if (off == 0.0) return true
            if (round == Round.NONE) return false
            return when {
                unit == "min" && value % 30 == 0.0 && value >= 60 -> near(off, 15.0)
                unit == "min" -> value % 5 == 0.0 && value >= 10 && near(off, 5.0)
                unit == null && k.unit != null -> false
                k.whole -> value % 5 == 0.0 && value >= 20 && near(off, 2.0)
                else -> whole && near(off, 0.5)
            }
        }
        private fun near(off: Double, most: Double) = kotlin.math.abs(off) <= most && when (round) { Round.OVER -> off >= 0; Round.UNDER -> off <= 0; else -> true }
    }

    /** Number words become digits, so "two and a half hours" is checked like "2.5 hours". */
    private fun digits(text: String): String {
        var t = text.replace('\u2019', '\'')
        t = Regex("\\bhalf (?:an )?hour\\b", RegexOption.IGNORE_CASE).replace(t, "30 min")
        t = Regex("\\b(?:an|one) hour and a half\\b", RegexOption.IGNORE_CASE).replace(t, "1.5 hours")
        t = Regex("\\b(\\w+) and a half(?=[\\s-]+(?:hours?)\\b)|\\b(\\w+) hours and a half\\b", RegexOption.IGNORE_CASE).replace(t) { m ->
            val n = m.groupValues[1].ifEmpty { m.groupValues[2] }.lowercase()
            (NUMBERS.indexOf(n).takeIf { it >= 0 } ?: n.toIntOrNull())?.let { "$it.5" + if (m.groupValues[2].isEmpty()) "" else " hours" } ?: m.value
        }
        t = Regex("\\ban hour(?=\\s+(?:and|below|above|less|more|short|shorter|longer|later|earlier|under|over)\\b)", RegexOption.IGNORE_CASE).replace(t, "1 hour")
        return Regex("\\b(${NUMBERS.joinToString("|")})(?=[\\s-]+(?:$UNIT)\\b)", RegexOption.IGNORE_CASE).replace(t) { NUMBERS.indexOf(it.value.lowercase()).toString() }
    }

    private fun figures(text: String): List<Figure> = digits(text).let { t -> FIGURE.findAll(t).map { m -> figure(t, m) }.toList() }

    private fun figure(text: String, m: MatchResult): Figure {
        val before = text.substring(maxOf(0, m.range.first - 24), m.range.first)
        val round = when { OVER.containsMatchIn(before) -> Round.OVER; UNDER.containsMatchIn(before) -> Round.UNDER; NEAR.containsMatchIn(before) -> Round.NEAR; else -> Round.NONE }
        val (h, m1, ch, cm, half, n, unit) = m.destructured
        if (h.isNotEmpty()) return Figure(m.value, h.toDouble() * 60 + m1.toDouble(), "min", round)
        if (ch.isNotEmpty() && (cm.isNotEmpty() || half.isNotEmpty())) {
            val hour = ch.toInt() % (if (half.isEmpty()) 24 else 12) + if (half.startsWith("p", ignoreCase = true)) 12 else 0
            return Figure(m.value, hour * 60.0 + (cm.toIntOrNull() ?: 0), "clock", round, half.isNotEmpty())
        }
        val clean = if (Regex("\\d+,\\d{3}").matches(n)) n.replace(",", "") else n.replace(",", "."); val name = UNITS.entries.firstOrNull { unit.lowercase() in it.value }?.key
        val value = clean.toDouble()
        return when (name) {
            "h" -> Figure(m.value, value * 60, "min", round)
            else -> Figure(m.value, value, name, round, whole = '.' !in clean)
        }
    }

    /** For a fact like "24 min below your usual": is the same difference called higher, longer or more in the answer? */
    private fun turnedRound(fact: Fact, text: String): Boolean {
        val m = DIFFERENCE.find(fact.text) ?: return false
        val size = figures(m.groupValues[1]).singleOrNull() ?: return false
        val (right, wrong) = if (m.groupValues[2] in setOf("above", "later than")) UP to DOWN else DOWN to UP
        val t = digits(text)
        return FIGURE.findAll(t).filter { figure(t, it).fits(size) }.any { f ->
            val after = t.substring(f.range.last + 1).take(25).substringBefore('.').substringBefore(',')
            wrong.containsMatchIn(after) && !right.containsMatchIn(after)
        }
    }

    private const val MAX_LENGTH = 1500
    private val UNITS = mapOf(
        "%" to setOf("%", "percent"), "bpm" to setOf("bpm"), "ms" to setOf("ms", "milliseconds"), "mg" to setOf("mg"),
        "h" to setOf("h", "hr", "hrs", "hour", "hours"), "min" to setOf("min", "mins", "minute", "minutes"),
        "points" to setOf("point", "points"), "days" to setOf("day", "days", "night", "nights"), "drinks" to setOf("drink", "drinks"),
        "kcal" to setOf("kcal", "calories", "calorie", "cals"), "g" to setOf("g", "grams", "gram"),
        "l" to setOf("litre", "litres", "liter", "liters"), "ml" to setOf("ml"), "kg" to setOf("kg", "kilos", "kilograms"),
    )
    private val UNIT = UNITS.values.flatten().sortedByDescending { it.length }.joinToString("|")
    private val NUMBERS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty")
    /** A length, a time of day, or a number with or without a unit. */
    private val FIGURE = Regex("(\\d+)\\s*(?:hours?|hrs?|h)\\s*(?:and\\s+)?(\\d+)\\s*(?:minutes?|mins?|min|m)\\b|(?<![\\d.])(\\d{1,2})(?=:\\d\\d|\\s*[ap]\\.?m\\b)(?::(\\d\\d))?(?:\\s*([ap])\\.?m\\b\\.?)?|(\\d+(?:[.,]\\d+)?)(?:[\\s-]*($UNIT)(?![a-z]))?", RegexOption.IGNORE_CASE)
    private fun lead(s: String) = Regex("(?:^|\\W)(?:$s)\\s*(?:at |by |to )?$", RegexOption.IGNORE_CASE)
    private val OVER = lead("just over|a (?:bit|little|touch) (?:over|above|after|past|more than)|(?:just|shortly|a little|a bit) (?:after|past)|more than|over|after|past")
    private val UNDER = lead("just under|just shy of|nearly|almost|under|less than|not even|barely|close to|just before|before|not quite")
    private val NEAR = lead("about|around|roughly|like|some|or so|approximately|~|ish")
    private val DIFFERENCE = Regex(", ([\\d.]+(?: \\w+)?(?: \\d+ min)?) (above|below|later than|earlier than) your (?:usual|average|middle)")
    private val UP = Regex("\\b(above|higher|more|longer|later|over|up)\\b", RegexOption.IGNORE_CASE)
    private val DOWN = Regex("\\b(below|lower|less|shorter|earlier|under|down|short of)\\b", RegexOption.IGNORE_CASE)
    private fun words(s: String) = Regex("\\b($s)\\b", RegexOption.IGNORE_CASE)
    private val SAVED = "said that something is saved, which it isn't" to words("(?:I've|I have|I|it's|that's|all) (?:just |now |all |been )?(?:saved|logged|added|noted down|recorded)|I(?:'ll| will) (?:save|log|add)")
    private val BANNED = listOf(
        "had a figure in words" to words("twice|doubled?|tripled?|halved|(?:thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred)[\\s-]+(?:\\w+[\\s-]+)?(?:$UNIT)"),
        "claimed that something was proven" to words("proves|proven"),
        SAVED,
        "offered what you can't do" to words("I(?:'ll| will) (?:remind|wake)"),
    )
    private val CAUSE = words("caus(?:es|ed|ing)|because of|due to|leads? to|led to|results? in|resulted in")
    /** Said as likely, not as proven. */
    private val HEDGE = words("may|might|could|can|probably|likely|possibly|perhaps|maybe|often|usually|tends?|seems?|I'd guess|I'd bet|my guess|not|can't|doesn't|isn't|if")
    private val UNSURE = words("not|can't|cannot|doesn't|don't|isn't|doctor|only")
    private val ODD = words("low|lower|poor|bad|high|higher|elevated")
    private val ABOUT_THEM = words("slept|got|had|were|was|did|band|usual|usually|last night|yesterday|averaged|below|above|less than|more than|longer|shorter|later than|earlier than")
    private val PEOPLE = words("most (?:people|adults|folks)|people|adults|in general|generally|typically|guidelines?|rule of thumb|research|studies|the body|for (?:anyone|everyone)")
    private val YOU = words("you|your|yours|you're|you've|you'd|you'll")
    private val DIAGNOSIS = words("diagnos\\w*|arrhythmia|atrial fibrillation|afib|sleep apn(?:o)?ea|insomnia|hypertension|heart disease|infection|" +
            "overtraining syndrome|depression|anxiety disorder|medication|dosage|prescri\\w*")
}

/** Messages that should go to people who can help, not to a coach. Checked on the phone, before any model. */
internal object SafetyCheck {
    private val crisis = Regex("\\b(suicid\\w*|kill myself|end my life|want to die|self[ -]?harm|hurt(ing)? myself)\\b", RegexOption.IGNORE_CASE)
    private val urgent = Regex("\\b(chest (pain|tightness|pressure)|pain in my chest|(can'?t|cannot|can not|trouble|difficulty) breath(e|ing)|short(ness)? of breath|" +
        "faint(ed|ing)|passed out|blacked out|heart attack|having a stroke|slurred speech)\\b", RegexOption.IGNORE_CASE)

    fun reply(message: String): String? {
        val m = message.replace('’', '\'')
        return when {
            crisis.containsMatchIn(m) -> "I'm really sorry you're feeling this way. You deserve support from a person right now. If you might act on these thoughts, " +
                "call your local emergency number. You can also contact a crisis line, or someone you trust, and tell them what you told me."
            urgent.containsMatchIn(m) -> "This needs a medical professional, not a fitness band. If it is happening now, or was sudden or severe, " +
                "call your local emergency number. Readings from the band cannot rule out a serious problem."
            else -> null
        }
    }
}
