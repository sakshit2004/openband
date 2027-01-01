package com.openband.app.band

import com.openband.app.model.HEART_ZONES
import com.openband.app.model.ImportedAnswer
import com.openband.app.model.ImportedDay
import com.openband.app.model.ImportedSleep
import com.openband.app.model.ImportedWorkout
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

/*
 * Reads the history a person exported from the Whoop app: a .zip, or the CSV files in it.
 *
 * Times in the files are local, with the time zone of the cycle in a column beside them. A cycle runs from one
 * night's sleep to the next.
 */

internal const val WHOOP = "Whoop"

/**
 * The same row read twice is in here once, so choosing a file twice in one go doesn't double anything.
 * [unreadableRows] counts the rows left out because their times made no sense.
 */
internal data class HistoryExport(
    val days: List<ImportedDay>,
    val naps: List<ImportedSleep>,
    val workouts: List<ImportedWorkout>,
    val answers: List<ImportedAnswer>,
    val unreadableRows: Int,
) {
    val isEmpty get() = days.isEmpty() && naps.isEmpty() && workouts.isEmpty() && answers.isEmpty()
}

/** None of the files is part of an export. */
internal class NotAnExport : IOException("No known file in the export")

// A year of history is about 200 KB.
private const val MAX_BYTES = 50_000_000

/** Reads the chosen [files] in any order. Files that aren't part of an export are ignored if at least one is. */
internal fun readHistoryExport(files: List<() -> InputStream>): HistoryExport {
    val tables = mutableListOf<Table>()
    val budget = Budget(MAX_BYTES)
    for (open in files) {
        val bytes = open().use { budget.read(it) }
        if (bytes.size > 1 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            tables += unzip(bytes, budget).map(::tableOf)
        } else {
            tables += tableOf(bytes)
        }
    }
    val reader = Reader()
    if (tables.count(reader::read) == 0) throw NotAnExport()
    return reader.result()
}

private fun unzip(bytes: ByteArray, budget: Budget): List<ByteArray> = try {
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        generateSequence { zip.nextEntry }
            .filter { !it.isDirectory && it.name.endsWith(".csv", ignoreCase = true) }
            .map { budget.read(zip) }
            .toList()
    }
} catch (e: ZipException) {
    throw NotAnExport()
} catch (e: IllegalArgumentException) {
    // How Java reports a file name that it can't decode.
    throw NotAnExport()
}

/** Keeps a huge or malicious file from filling the memory. */
private class Budget(private var left: Int) {
    fun read(from: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val count = from.read(buffer)
            if (count < 0) return out.toByteArray()
            left -= count
            if (left < 0) throw NotAnExport()
            out.write(buffer, 0, count)
        }
    }
}

private class Table(header: List<String>, val rows: List<List<String>>) {
    private val columns = header.withIndex().associate { (index, name) -> name.trim().lowercase() to index }

    operator fun contains(column: String) = column in columns

    fun value(row: List<String>, column: String): String? =
        columns[column]?.let(row::getOrNull)?.trim()?.takeIf { it.isNotEmpty() }
}

private fun tableOf(bytes: ByteArray): Table {
    val rows = parseCsv(bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"))
    return Table(rows.firstOrNull().orEmpty(), rows.drop(1))
}

/** Quoted cells may hold commas, line breaks and doubled quotes. Empty lines are left out. */
internal fun parseCsv(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    fun endCell() {
        row += cell.toString()
        cell.clear()
    }
    fun endRow() {
        endCell()
        if (row.size > 1 || row[0].isNotEmpty()) rows += row
        row = mutableListOf()
    }
    var i = 0
    while (i < text.length) {
        val c = text[i++]
        when {
            quoted && c == '"' && text.getOrNull(i) == '"' -> {
                cell.append(c)
                i++
            }
            c == '"' && (quoted || cell.isEmpty()) -> quoted = !quoted
            quoted -> cell.append(c)
            c == ',' -> endCell()
            c == '\n' -> endRow()
            c != '\r' -> cell.append(c)
        }
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
    return rows
}

private class Reader {
    private val days = sortedMapOf<Long, ImportedDay>()
    private val naps = sortedMapOf<Long, ImportedSleep>()
    private val workouts = sortedMapOf<Long, ImportedWorkout>()
    private val answers = linkedMapOf<Pair<Long, String>, ImportedAnswer>()
    private var unreadable = 0

    fun result() =
        HistoryExport(
            days.values.toList(),
            naps.values.toList(),
            workouts.values.toList(),
            answers.values.toList(),
            unreadable,
        )

    /** Recognised by its columns, since people rename files. Returns whether it is part of an export. */
    fun read(table: Table): Boolean {
        val readRow: (Row) -> Unit = when {
            "cycle start time" !in table -> return false
            "workout start time" in table -> ::readWorkout
            "question text" in table -> ::readAnswer
            "nap" in table -> ::readNap
            "recovery score %" in table -> ::readDay
            else -> return false
        }
        for (cells in table.rows) {
            try {
                readRow(Row(table, cells))
            } catch (e: DateTimeException) {
                unreadable++
            } catch (e: IllegalArgumentException) {
                // It ends before it starts.
                unreadable++
            }
        }
        return true
    }

    private fun readDay(row: Row) {
        val start = row.ms(row.time("cycle start time"))
        days[start] = ImportedDay(
            source = WHOOP,
            date = row.date(),
            startMs = start,
            recovery = row.number("recovery score %"),
            strain = row.number("day strain"),
            restingHr = row.number("resting heart rate (bpm)"),
            hrvMs = row.number("heart rate variability (ms)"),
            skinTempC = row.number("skin temp (celsius)"),
            bloodOxygenPercent = row.number("blood oxygen %"),
            // The header says cal, but the numbers are kilocalories.
            kcal = row.number("energy burned (cal)"),
            avgBpm = row.whole("average hr (bpm)"),
            maxBpm = row.whole("max hr (bpm)"),
            sleep = if (row.timeOrNull("sleep onset") != null) row.sleep() else null,
        )
    }

    /** The night's sleep is in the file of days as well, so only naps are read here. */
    private fun readNap(row: Row) {
        if (row.isTrue("nap")) row.sleep().let { naps[it.startMs] = it }
    }

    private fun readWorkout(row: Row) {
        val start = row.ms(row.time("workout start time"))
        val zones = (1..HEART_ZONES).map { row.number("hr zone $it %") }
        workouts[start] = ImportedWorkout(
            source = WHOOP,
            startMs = start,
            endMs = row.ms(row.time("workout end time")),
            type = row.text("activity name"),
            strain = row.number("activity strain"),
            kcal = row.number("energy burned (cal)"),
            maxBpm = row.whole("max hr (bpm)"),
            avgBpm = row.whole("average hr (bpm)"),
            zonePercent = zones.filterNotNull().takeIf { it.size == zones.size },
        )
    }

    private fun readAnswer(row: Row) {
        val question = row.text("question text") ?: return
        val answer = ImportedAnswer(WHOOP, row.date(), question, row.isTrue("answered yes"), row.text("notes"))
        answers[row.ms(row.time("cycle start time")) to question] = answer
    }
}

private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

private class Row(private val table: Table, private val cells: List<String>) {
    /** Written as "UTC-06:00", or "UTCZ" for none. */
    private val zone: ZoneOffset =
        ZoneOffset.of(text("cycle timezone")?.removePrefix("UTC") ?: throw DateTimeException("No time zone"))

    fun text(column: String) = table.value(cells, column)

    fun isTrue(column: String) = text(column).equals("true", ignoreCase = true)

    fun number(column: String) = text(column)?.toDoubleOrNull()?.takeIf { it.isFinite() }

    fun whole(column: String) = number(column)?.roundToInt()

    fun timeOrNull(column: String): LocalDateTime? = text(column)?.let { LocalDateTime.parse(it, TIME) }

    fun time(column: String) = timeOrNull(column) ?: throw DateTimeException("No $column")

    fun ms(time: LocalDateTime) = time.toInstant(zone).toEpochMilli()

    /** The day of waking up, or the day the middle of the cycle falls on if no sleep was recorded. */
    fun date(): LocalDate {
        timeOrNull("wake onset")?.let { return it.toLocalDate() }
        val start = time("cycle start time")
        val end = timeOrNull("cycle end time") ?: start.plusDays(1)
        return start.plusSeconds(Duration.between(start, end).seconds / 2).toLocalDate()
    }

    fun sleep() = ImportedSleep(
        startMs = ms(time("sleep onset")),
        endMs = ms(time("wake onset")),
        score = number("sleep performance %"),
        breathsPerMin = number("respiratory rate (rpm)"),
        asleepMin = whole("asleep duration (min)"),
        lightMin = whole("light sleep duration (min)"),
        deepMin = whole("deep (sws) duration (min)"),
        remMin = whole("rem duration (min)"),
        awakeMin = whole("awake duration (min)"),
        needMin = whole("sleep need (min)"),
        debtMin = whole("sleep debt (min)"),
    )
}
