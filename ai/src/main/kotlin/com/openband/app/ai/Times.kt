package com.openband.app.ai

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

@Serializable
internal enum class Half { AM, PM }

/** A time as the person gave it, and where in the text. Kept in the stored chat, so the names below must not change. */
@Serializable
internal sealed interface Said {
    val at: IntRange

    @Serializable @SerialName("clock")
    data class Clock(val hour: Int, val minute: Int, val half: Half?, @Serializable(RangeFormat::class) override val at: IntRange) : Said {
        /** Both readings of "11" unless the person or the 24-hour clock settles it. */
        val readings: List<LocalTime>
            get() = when {
                half == Half.AM -> listOf(LocalTime.of(hour % 12, minute))
                half == Half.PM -> listOf(LocalTime.of(hour % 12 + 12, minute))
                hour == 0 || hour > 12 -> listOf(LocalTime.of(hour, minute))
                else -> listOf(LocalTime.of(hour % 12, minute), LocalTime.of(hour % 12 + 12, minute))
            }
    }
    @Serializable @SerialName("ago")
    data class Ago(val minutes: Long, @Serializable(RangeFormat::class) override val at: IntRange) : Said
}

internal object RangeFormat : KSerializer<IntRange> {
    private val list = ListSerializer(Int.serializer())
    override val descriptor = list.descriptor
    override fun serialize(encoder: Encoder, value: IntRange) = encoder.encodeSerializableValue(list, listOf(value.first, value.last))
    override fun deserialize(decoder: Decoder) = decoder.decodeSerializableValue(list).let { it[0]..it[1] }
}

internal object Times {
    private const val N = """(\d{1,2})(?:[:.](\d{2}))?"""
    /** Words after a number that make it an amount rather than a time. */
    private const val NOT_AMOUNT = """(?![\d:.]*\d)(?!\s*(?:%|/|mg|ml|km?\b|kg|g\b|m\b|x\b|min|hour|hr|h\b|day|week|month|year|cup|glass|beer|drink|coffee|time|out of|people|of\b|percent|rep|set))"""

    private val range = Regex("""\b$N\s*(am|pm)?\s*(?:to|till|until|-|–)\s*$N\s*(am|pm)?\b$NOT_AMOUNT""", RegexOption.IGNORE_CASE)
    private val half = Regex("""\b$N\s*(am|pm)\b""", RegexOption.IGNORE_CASE)
    private val colon = Regex("""\b(\d{1,2}):(\d{2})\b""")
    private val bare = Regex("""\b(?:at|around|about|by|from|to|till|until|since|before|after)\s+(?:around\s+|about\s+|like\s+)?$N(?:ish|\s*o'clock)?\b$NOT_AMOUNT""", RegexOption.IGNORE_CASE)
    private val alone = Regex("""^\W*(?:like\s+|maybe\s+)?(\d{1,2})(?:ish|\s*o'clock)?\W*$""", RegexOption.IGNORE_CASE)
    private val word = Regex("""\b(noon|midday|midnight)\b""", RegexOption.IGNORE_CASE)
    private val ago = Regex("""\b(half an|an|a|\d{1,3})\s*(hours?|hrs?|h|minutes?|mins?)\s+ago\b""", RegexOption.IGNORE_CASE)
    private val now = Regex("""\b(just now|right now|just had|now)\b""", RegexOption.IGNORE_CASE)
    private val length = Regex("""\b(?:(\d{1,2})(?:[.,](\d))?\s*(?:hours?|hrs?|h)\b)?\s*(?:and\s+)?(?:(\d{1,3})\s*(?:minutes?|mins?|m)\b)?""", RegexOption.IGNORE_CASE)
    private val digits = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
    private val spelled = Regex("""\b(${digits.joinToString("|")})(?=\s*(?:am\b|pm\b|o'clock))""", RegexOption.IGNORE_CASE)

    private val spaced = Regex("""(?<=\b(?:at|around|about|like|by|till|until|to|from|was|maybe|or|and|up)\s)(\d{1,2}) ([0-5]\d)\b(?!\s*(?:%|mg|ml|k?m\b|min|hour|hr|h\b|day|rep|set|out of|cal|:|\d))""", RegexOption.IGNORE_CASE)

    /** Evens out how keyboards and speech typing write times. Changes nothing else. */
    fun tidy(text: String): String = text
        .replace('’', '\'').replace('‘', '\'')
        .replace(Regex("""\ba\.\s?m\b\.?""", RegexOption.IGNORE_CASE), "am")
        .replace(Regex("""\bp\.\s?m\b\.?""", RegexOption.IGNORE_CASE), "pm")
        // Speech typing often writes "7 30" for half past seven.
        .replace(spaced, "$1:$2")
        .replace(spelled) { (digits.indexOf(it.value.lowercase()) + 1).toString() }
        .replace(Regex("""\bbetween\s+(\S+(?:\s*[ap]m)?)\s+and\s+(?=\d)""", RegexOption.IGNORE_CASE), "from $1 to ")
        .replace(Regex("""\bhalf past (\d{1,2})\b""", RegexOption.IGNORE_CASE), "$1:30")

    fun find(text: String): List<Said> {
        val found = mutableListOf<Said>()
        fun add(s: Said?) { if (s != null && found.none { it.at.first <= s.at.last && s.at.first <= it.at.last }) found += s }
        fun clock(h: String, m: String, half: String, at: IntRange): Said.Clock? {
            val hour = h.toInt(); val minute = m.ifEmpty { "0" }.toInt()
            val part = when (half.lowercase()) { "am" -> Half.AM; "pm" -> Half.PM; else -> null }
            if (minute > 59 || hour > 23 || (part != null && hour !in 1..12)) return null
            return Said.Clock(hour, minute, part, at)
        }
        for (r in range.findAll(text)) {
            val (h1, m1, a, h2, m2, b) = r.destructured
            // "2 to 3 pm" starts in the afternoon too, and "11 to 7 am" starts the evening before.
            val first = a.ifEmpty { if (b.isEmpty() || h1.toInt() > 12) "" else if (h1.toInt() % 12 <= h2.toInt() % 12) b else if (b.lowercase() == "am") "pm" else "am" }
            val from = clock(h1, m1, first, r.groups[1]!!.range.first..(r.groups[3] ?: r.groups[2] ?: r.groups[1])!!.range.last)
            val to = clock(h2, m2, b, r.groups[4]!!.range.first..r.range.last)
            if (from != null && to != null) { add(from); add(to) }
        }
        half.findAll(text).forEach { val (h, m, a) = it.destructured; add(clock(h, m, a, it.range)) }
        colon.findAll(text).forEach { val (h, m) = it.destructured; add(clock(h, m, "", it.range)) }
        bare.findAll(text).forEach { val (h, m) = it.destructured; add(clock(h, m, "", it.range)) }
        alone.find(text)?.let { add(clock(it.groupValues[1], "", "", it.range)) }
        word.findAll(text).forEach { add(if (it.value.lowercase() == "midnight") Said.Clock(0, 0, null, it.range) else Said.Clock(12, 0, Half.PM, it.range)) }
        ago.findAll(text).forEach {
            val (n, unit) = it.destructured
            val amount = when (n.lowercase()) { "half an" -> 0.5; "a", "an" -> 1.0; else -> n.toDouble() }
            add(Said.Ago((amount * if (unit.lowercase().startsWith("h")) 60 else 1).toLong(), it.range))
        }
        now.findAll(text).forEach { add(Said.Ago(0, it.range)) }
        return found.sortedBy { it.at.first }
    }

    /** "8 hours", "1 h 30 min", "45 minutes" in milliseconds. */
    fun length(text: String): Long? = length.findAll(text).firstOrNull { it.value.isNotBlank() }?.let {
        val (h, tenth, m) = it.destructured
        val minutes = (h.ifEmpty { "0" }.toInt() * 60) + (tenth.ifEmpty { "0" }.toInt() * 6) + m.ifEmpty { "0" }.toInt()
        (minutes * 60_000L).takeIf { ms -> ms > 0 }
    }
}

/** Which day the words point to. */
internal enum class DayWord { NONE, TODAY, LAST_NIGHT, EARLIER }

/** Turns clock words into moments. Never picks between two possible readings: it returns both. */
internal class Clock(val nowMs: Long, val zone: ZoneId) {
    val today: LocalDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()

    fun ms(date: LocalDate, time: LocalTime) = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
    fun local(ms: Long): LocalTime = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime()
    fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    fun show(ms: Long): String = local(ms).format(HM)

    /** Moments in the past that [said] could mean, oldest first. [back] is how many days ago EARLIER is. [usual] narrows two readings, such as mornings for breakfast. */
    fun moments(said: Said, day: DayWord, back: Int, usual: ClosedRange<Int>? = null): List<Long> {
        if (said is Said.Ago) return listOf(nowMs - said.minutes * 60_000)
        val times = (said as Said.Clock).readings
        val all = when (day) {
            DayWord.EARLIER -> times.map { ms(today.minusDays(back.toLong()), it) }
            DayWord.LAST_NIGHT -> times.mapNotNull {
                if (it.hour >= 17) ms(today.minusDays(1), it) else if (it.hour < 6) ms(today, it) else null
            }
            else -> times.map { ms(today, it) }.filter { it <= nowMs }
                // Just after midnight, "dinner at 8 pm" is still about the evening before.
                .ifEmpty { if (day == DayWord.NONE) times.map { ms(today.minusDays(1), it) }.filter { nowMs - it <= SAME_WAKING_DAY_MS } else emptyList() }
        }.filter { it <= nowMs }.sorted()
        if (all.size < 2 || usual == null) return all
        return all.filter { local(it).hour in usual }.ifEmpty { all }
    }

    /** Nights ending on [date] that fit both clock times. More than one means that it is unclear. */
    fun nights(date: LocalDate, asleep: Said.Clock, awake: Said.Clock): List<Pair<Long, Long>> {
        val all = awake.readings.map { ms(date, it) }.filter { it <= nowMs }.flatMap { end ->
            asleep.readings.map { if (it.hour >= 18) ms(date.minusDays(1), it) else ms(date, it) }
                .filter { end - it in MIN_NIGHT_MS..MAX_NIGHT_MS }.map { it to end }
        }
        if (all.size < 2) return all
        return all.filter { (s, e) -> local(s).hour.let { it >= 20 || it < 5 } && e - s in USUAL_NIGHT_MS }.ifEmpty { all }
    }

    private companion object {
        val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        const val HOUR = 3_600_000L
        const val SAME_WAKING_DAY_MS = 14 * HOUR
        const val MIN_NIGHT_MS = HOUR
        const val MAX_NIGHT_MS = 16 * HOUR
        val USUAL_NIGHT_MS = 3 * HOUR..12 * HOUR
    }
}
