package com.openband.app.band

import com.openband.app.model.ImportedAnswer
import com.openband.app.model.ImportedDay
import com.openband.app.model.ImportedSleep
import com.openband.app.model.ImportedWorkout
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** All rows are made up. Only the header rows are those of a real export. */
class HistoryExportTest {
    private val sleepColumns = "Sleep onset,Wake onset,Sleep performance %,Respiratory rate (rpm),Asleep duration (min)," +
        "In bed duration (min),Light sleep duration (min),Deep (SWS) duration (min),REM duration (min)," +
        "Awake duration (min),Sleep need (min),Sleep debt (min),Sleep efficiency %,Sleep consistency %"
    private val cycles = "Cycle start time,Cycle end time,Cycle timezone,Recovery score %,Resting heart rate (bpm)," +
        "Heart rate variability (ms),Skin temp (celsius),Blood oxygen %,Day Strain,Energy burned (cal),Max HR (bpm)," +
        "Average HR (bpm),$sleepColumns\n" +
        "2020-03-02 23:10:00,,UTCZ,,,,,,,,,,,,,,,,,,,,,,,\n" +
        "2020-03-01 23:30:00,2020-03-02 23:10:00,UTC-07:00,50,55,66,33.5,96.25,10.5,2000,150,70," +
        "2020-03-01 23:30:00,2020-03-02 07:00:00,80,15.5,400,450,200,100,100,50,480,20,89,\n"
    private val sleeps = "Cycle start time,Cycle end time,Cycle timezone,$sleepColumns,Nap\n" +
        "2020-03-01 23:30:00,2020-03-02 23:10:00,UTC-07:00,2020-03-01 23:30:00,2020-03-02 07:00:00,80,15.5,400,450," +
        "200,100,100,50,480,20,89,,false\n" +
        "2020-03-01 23:30:00,2020-03-02 23:10:00,UTC-07:00,2020-03-02 14:00:00,2020-03-02 14:30:00,5,15.0,25,30," +
        "25,0,0,5,480,20,83,,true\n"
    private val workouts = "Cycle start time,Cycle end time,Cycle timezone,Workout start time,Workout end time," +
        "Duration (min),Activity name,Activity Strain,Energy burned (cal),Max HR (bpm),Average HR (bpm)," +
        "HR Zone 1 %,HR Zone 2 %,HR Zone 3 %,HR Zone 4 %,HR Zone 5 %,GPS enabled\n" +
        "2020-03-01 23:30:00,2020-03-02 23:10:00,UTC+05:30,2020-03-02 18:00:00,2020-03-02 19:00:00," +
        "60,Running,12.5,600.5,170,140,10,20,30,30,10,false\n"
    private val journal = "Cycle start time,Cycle end time,Cycle timezone,Question text,Answered yes,Notes\r\n" +
        "2020-03-01 23:30:00,2020-03-02 23:10:00,UTC-07:00,\"Coffee, or tea?\",true,\"Two \"\"big\"\"\r\ncups\"\r\n" +
        "2020-03-01 23:30:00,2020-03-02 23:10:00,UTC-07:00,Read in bed?,false,\r\n"
    private val all = listOf(cycles, sleeps, workouts, journal)

    private fun read(vararg files: ByteArray) = readHistoryExport(files.map { bytes -> { bytes.inputStream() } })

    private fun zip(files: List<String>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("export/readme.txt"))
            zip.write("hello".toByteArray())
            files.forEachIndexed { index, text ->
                zip.putNextEntry(ZipEntry("export/$index.csv"))
                zip.write(text.toByteArray())
            }
        }
    }.toByteArray()

    private fun ms(time: String) = Instant.parse(time).toEpochMilli()

    @Test fun `reads every file, each row in its own time zone`() {
        val export = read(zip(all))
        assertEquals(0, export.unreadableRows)
        val night = ImportedSleep(
            ms("2020-03-02T06:30:00Z"), ms("2020-03-02T14:00:00Z"), 80.0, 15.5, 400, 200, 100, 100, 50, 480, 20,
        )
        val (day, open) = export.days
        val expected = ImportedDay(
            "Whoop", LocalDate.of(2020, 3, 2), ms("2020-03-02T06:30:00Z"),
            50.0, 10.5, 55.0, 66.0, 33.5, 96.25, 2000.0, 70, 150, night,
        )
        assertEquals(expected, day)
        // Still going on and without a sleep, so nothing is known but its day.
        assertEquals(LocalDate.of(2020, 3, 3), open.date)
        assertEquals(listOf(null, null, null), listOf(open.recovery, open.strain, open.sleep))

        assertEquals(listOf(ms("2020-03-02T21:00:00Z")), export.naps.map { it.startMs })
        val workout = ImportedWorkout(
            "Whoop", ms("2020-03-02T12:30:00Z"), ms("2020-03-02T13:30:00Z"), "Running", 12.5, 140, 170, 600.5,
            listOf(10.0, 20.0, 30.0, 30.0, 10.0),
        )
        assertEquals(listOf(workout), export.workouts)
        val date = LocalDate.of(2020, 3, 2)
        val answers = listOf(
            ImportedAnswer("Whoop", date, "Coffee, or tea?", true, "Two \"big\"\r\ncups"),
            ImportedAnswer("Whoop", date, "Read in bed?", false, null),
        )
        assertEquals(answers, export.answers)
    }

    @Test fun `separate files, in any order and chosen twice, give the same`() {
        val files = (all.reversed() + all).map { it.toByteArray() } + "holiday photo".toByteArray()
        assertEquals(read(zip(all)), read(*files.toTypedArray()))
        assertEquals(1, read(workouts.toByteArray()).workouts.size)
    }

    @Test fun `bad cells become unknown, and rows without usable times are counted`() {
        val header = "\uFEFFCycle timezone,Cycle start time,Cycle end time,Recovery score %,Day Strain,Extra\n"
        val export = read(
            (
                header +
                    "UTC-07:00,2020-03-01 23:30:00,2020-03-02 23:10:00,NaN,oops,9\n" +
                    "UTC-07:00,yesterday,,50,5,\n" +
                    "Mars,2020-03-05 23:30:00,,50,5,\n" +
                    "UTC-07:00\n"
            ).toByteArray(),
        )
        assertEquals(3, export.unreadableRows)
        assertNull(export.days.single().recovery)
        assertNull(export.days.single().strain)
    }

    @Test fun `other files are refused`() {
        val truncated = zip(all).let { it.copyOf(it.size / 3) }
        val others = listOf(ByteArray(0), "a,b\n1,2".toByteArray(), "PK nonsense".toByteArray(), zip(emptyList()))
        for (file in others) assertThrows(NotAnExport::class.java) { read(file) }
        assertThrows(java.io.IOException::class.java) { read(truncated) }
    }
}
