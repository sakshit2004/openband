package com.openband.app.ui

import com.openband.app.model.DataExport
import com.openband.app.model.HealthLink
import com.openband.app.model.HealthLinks
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.RouteAccess
import com.openband.app.model.RoutePoint
import com.openband.app.model.RouteRecorder
import com.openband.app.model.RouteStore
import com.openband.app.model.SaveResult
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** A lap in the middle of the Atlantic during the sample run, with two minutes lost. */
internal val demoRoute: List<RoutePoint> = (0..500).filter { it !in 300..324 }.map { i ->
    val turn = 2 * PI * i / 500
    RoutePoint(demoToday.time(7, 40) + i * 5_000L, 10 + 0.006 * sin(turn) + 0.0012 * sin(5 * turn), -30 + 0.009 * cos(turn) + 0.002 * cos(3 * turn), 5.0)
}

internal class DemoRoutes(points: List<RoutePoint> = emptyList(), access: RouteAccess = RouteAccess.NEEDS_PERMISSION, on: Boolean = false, recording: Boolean = false) : RouteStore, RouteRecorder {
    val all = MutableStateFlow(points)
    override fun route(startMs: Long, endMs: Long) = all.map { l -> l.filter { it.timeMs in startMs until endMs } }
    override suspend fun deleteRoute(startMs: Long, endMs: Long) { all.value = all.value.filter { it.timeMs !in startMs until endMs } }
    override val access = MutableStateFlow(access)
    override val isOn = MutableStateFlow(on)
    override fun setOn(on: Boolean) { isOn.value = on; if (on) access.value = RouteAccess.ALLOWED }
    override val isRecording = MutableStateFlow(recording)
}

internal class DemoLinks(on: Set<HealthLink> = emptySet(), available: Boolean = true) : HealthLinks {
    override val available = MutableStateFlow(available)
    override val on = MutableStateFlow(on)
    var removed = 0
    override fun set(link: HealthLink, on: Boolean) { this.on.value = if (on) this.on.value + link else this.on.value - link }
    override suspend fun removeWritten(): Boolean { removed++; on.value = on.value.filter { !it.name.startsWith("WRITE") }.toSet(); return true }
}

internal class DemoExport : DataExport {
    val saved = mutableListOf<Pair<LocalDate, LocalDate>>()
    override suspend fun saveTables(from: LocalDate, to: LocalDate): SaveResult { saved += from to to; return SaveResult.SAVED }
    /** Whether the cycle log was ticked, for each time. */
    val cycle = mutableListOf<Boolean>()
    override suspend fun saveTables(from: LocalDate, to: LocalDate, cycle: Boolean): SaveResult { this.cycle += cycle; return saveTables(from, to) }
    var dashboards = 0
    override suspend fun saveDashboard(from: LocalDate, to: LocalDate): SaveResult { dashboards++; return SaveResult.SAVED }
    override suspend fun saveSummary(from: LocalDate, to: LocalDate): SaveResult { saved += from to to; return SaveResult.FAILED }
}

/** Taps, phone use, and readings of other devices, next to [demoBody]. */
internal fun demoOutside(): DemoMeasurements = demoBody().apply {
    all.value += listOf(demoToday.time(13, 5), demoToday.time(13, 5) + 4_000, demoToday.time(16, 30)).map { Measurement(it, MeasurementKind.TAP, 1.0, "band") } +
        (0L..13L).filter { it != 4L }.map { Measurement(demoToday.minusDays(it + 1).time(22, 0), MeasurementKind.PHONE_IN_USE, 1.0, "phone") } +
        (0L..5L).flatMap { d ->
            val at = demoToday.minusDays(d * 3).time(8, 10)
            listOf(Measurement(at, MeasurementKind.BLOOD_PRESSURE_UPPER, 121.0 + d, HEALTH_CONNECT), Measurement(at, MeasurementKind.BLOOD_PRESSURE_LOWER, 78.0 + d % 3, HEALTH_CONNECT), Measurement(at + MINUTE, MeasurementKind.GLUCOSE, 5.2 + d / 10.0, HEALTH_CONNECT))
        } + Measurement(demoToday.minusDays(3).time(7, 0), MeasurementKind.WEIGHT_KG, 76.1, HEALTH_CONNECT)
}
