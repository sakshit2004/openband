package com.openband.app

import com.openband.app.model.PersonalItem
import com.openband.app.model.PersonalStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

internal class FakeRows : PersonalStore {
    val rows = MutableStateFlow(emptyList<PersonalItem>())
    private var last = 0L
    override suspend fun savePersonal(item: PersonalItem): Long {
        val id = if (item.id == 0L) ++last else item.id
        rows.value = rows.value.filter { it.id != id } + item.copy(id = id)
        return id
    }
    override suspend fun deletePersonal(id: Long) { rows.value = rows.value.filter { it.id != id } }
    override fun personal(kind: String, startMs: Long, endMs: Long): Flow<List<PersonalItem>> =
        rows.map { all -> all.filter { it.kind == kind && it.timeMs >= startMs && it.timeMs < endMs }.sortedWith(compareBy({ it.timeMs }, { it.id })) }
}
