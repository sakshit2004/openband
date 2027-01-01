package com.openband.app

import android.content.Context
import com.openband.app.model.Bleeding
import com.openband.app.model.CycleDay
import com.openband.app.model.CycleLog
import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalKind
import com.openband.app.model.PersonalStore
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray

class SavedCycle(context: Context, private val store: PersonalStore) : CycleLog {
    private val prefs = context.getSharedPreferences("cycle", Context.MODE_PRIVATE)
    private val lock = Mutex()

    override val on = MutableStateFlow(prefs.getBoolean("on", false))

    override fun setOn(on: Boolean) {
        prefs.edit().putBoolean("on", on).apply()
        this.on.value = on
    }

    override fun cycleDays(from: LocalDate, to: LocalDate) = store.onDates(PersonalKind.CYCLE, from, to, ::day)

    override suspend fun saveCycleDay(day: CycleDay): Unit = lock.withLock {
        val before = store.personal(PersonalKind.CYCLE, day.date.asTime(), day.date.plusDays(1).asTime()).first()
        if (day.bleeding == null && day.symptoms.isEmpty()) before.forEach { store.deletePersonal(it.id) }
        else store.save(PersonalKind.CYCLE, day.date.asTime(), before.firstOrNull()?.id ?: 0) {
            putOpt("bleeding", day.bleeding?.name).put("symptoms", JSONArray(day.symptoms.toList()))
        }
    }

    override suspend fun deleteCycle() = lock.withLock { store.personal(PersonalKind.CYCLE).first().forEach { store.deletePersonal(it.id) } }

    private fun day(item: PersonalItem) = item.read {
        val symptoms = getJSONArray("symptoms")
        CycleDay(item.date(), textOrNull("bleeding")?.let(Bleeding::valueOf), (0 until symptoms.length()).map(symptoms::getString).toSet())
    }
}
