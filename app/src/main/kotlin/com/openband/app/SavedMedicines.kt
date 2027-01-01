package com.openband.app

import com.openband.app.model.DoseAnswer
import com.openband.app.model.Medicine
import com.openband.app.model.MedicineLog
import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalKind
import com.openband.app.model.PersonalStore
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray

class SavedMedicines(private val store: PersonalStore) : MedicineLog {
    private val lock = Mutex()

    override fun medicines() = store.all(PersonalKind.MEDICINE, ::medicine)

    override suspend fun saveMedicine(medicine: Medicine) = store.save(PersonalKind.MEDICINE, medicine.addedMs, medicine.id) {
        put("name", medicine.name).putOpt("dose", medicine.dose).put("archived", medicine.archived)
        put("times", JSONArray(medicine.times.map { it.minuteOfDay() })).put("weekdays", JSONArray(medicine.weekdays.map { it.value }.sorted()))
    }

    override suspend fun deleteMedicine(id: Long) = lock.withLock {
        store.personal(PersonalKind.DOSE).first().filter { dose(it)?.medicineId == id }.forEach { store.deletePersonal(it.id) }
        store.deletePersonal(id)
    }

    override fun doses(from: LocalDate, to: LocalDate) = store.onDates(PersonalKind.DOSE, from, to, ::dose)

    override suspend fun answerDose(medicineId: Long, date: LocalDate, time: LocalTime, taken: Boolean?): Unit = lock.withLock {
        val minute = LocalTime.of(time.hour, time.minute)
        val before = store.personal(PersonalKind.DOSE, date.asTime(), date.plusDays(1).asTime()).first()
            .filter { row -> dose(row)?.let { it.medicineId == medicineId && it.time == minute } == true }
        if (taken == null) before.forEach { store.deletePersonal(it.id) }
        else store.save(PersonalKind.DOSE, date.asTime(), before.firstOrNull()?.id ?: 0) { put("medicine", medicineId).put("minute", minute.minuteOfDay()).put("taken", taken) }
    }

    private fun medicine(item: PersonalItem) = item.read {
        val times = getJSONArray("times")
        val weekdays = getJSONArray("weekdays")
        Medicine(
            getString("name"), textOrNull("dose"), (0 until times.length()).map { time(times.getInt(it)) },
            (0 until weekdays.length()).map { DayOfWeek.of(weekdays.getInt(it)) }.toSet(), item.timeMs, optBoolean("archived"), item.id,
        )
    }

    private fun dose(item: PersonalItem) = item.read { DoseAnswer(getLong("medicine"), item.date(), time(getInt("minute")), getBoolean("taken")) }

    private fun LocalTime.minuteOfDay() = hour * 60 + minute
    private fun time(minute: Int): LocalTime = LocalTime.of(minute / 60, minute % 60)
}
