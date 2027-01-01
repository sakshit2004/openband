package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.openband.app.model.RouteAccess
import com.openband.app.model.RoutePoint
import com.openband.app.model.RouteSummary
import com.openband.app.model.Split
import java.time.ZoneId
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** @param summary null with too few positions to call it a route */
internal data class RouteData(val points: List<RoutePoint>, val summary: RouteSummary?)

/** Which stretch the route page is about, and what it was. */
internal typealias RouteOf = Triple<Long, Long, String>

/** Metres east and south of the first point. */
internal data class Spot(val east: Double, val south: Double)

/** Worse positions would only add spikes to the shape. */
private const val ROUGH_M = 50.0
/** Without a position for this long, nobody knows which way it went. */
private const val LOST_MS = 30_000L

/** The way as separate lines, broken wherever the signal was lost. */
internal fun routeLines(points: List<RoutePoint>): List<List<Spot>> {
    val good = points.filter { it.accuracyM <= ROUGH_M }
    val first = good.firstOrNull() ?: return emptyList()
    val perDegree = 111_320.0
    val narrower = cos(first.latitude * PI / 180)
    val lines = mutableListOf<MutableList<Spot>>()
    good.forEachIndexed { i, p ->
        if (i == 0 || p.timeMs - good[i - 1].timeMs > LOST_MS) lines += mutableListOf<Spot>()
        lines.last() += Spot((p.longitude - first.longitude) * perDegree * narrower, (first.latitude - p.latitude) * perDegree)
    }
    return lines
}

internal fun distanceText(m: Double): String = if (m < 1000) "${m.roundToInt()} m" else "%.2f km".format(Locale.ROOT, m / 1000)

private val measuredBySpeed = setOf("Cycling", "Rowing")

/** What people compare: time per kilometre on foot, speed on a bike. null when they hardly moved. */
internal fun paceText(msPerKm: Double?, type: String?): Pair<String, String>? = msPerKm?.let {
    if (type in measuredBySpeed) decimal(3_600_000 / it) to "km/h" else elapsed((it / 1000).roundToLong() * 1000) to "per km"
}

internal fun splitPace(s: Split): Double? = if (s.distanceM < 50) null else s.durationMs / (s.distanceM / 1000)

/** null when the person doesn't want a route. */
internal fun routeStatus(access: RouteAccess, on: Boolean, recording: Boolean): String? = when {
    !on -> null
    access != RouteAccess.ALLOWED -> "Your route is not recorded, because Android doesn't allow this app to see where you are."
    recording -> "Recording your route."
    else -> "Your route is not being recorded right now. The phone may still be looking for a signal."
}

/** On the sheet that starts a workout. */
@Composable
internal fun RouteSwitch(access: RouteAccess, on: Boolean, onChange: (Boolean) -> Unit) {
    if (access == RouteAccess.NOT_AVAILABLE) return
    ToggleRow(
        "Record the route",
        "With your phone's GPS, only while a workout runs, for up to 4 hours. It uses more battery. The route stays on this phone, and the assistant doesn't get it." + if (access == RouteAccess.NEEDS_PERMISSION) " Android asks you first." else "",
        on, onChange,
    )
}

/** The way without a map underneath. North is up. */
@Composable
internal fun RouteShape(points: List<RoutePoint>, line: Color, ground: Color, height: Dp, modifier: Modifier = Modifier) {
    val lines = remember(points) { routeLines(points) }
    if (lines.isEmpty()) return
    val all = lines.flatten()
    val west = all.minOf { it.east }
    val north = all.minOf { it.south }
    // At least 50 metres across, so that standing still doesn't look like a walk.
    val wide = (all.maxOf { it.east } - west).coerceAtLeast(50.0)
    val tall = (all.maxOf { it.south } - north).coerceAtLeast(50.0)
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = "The shape of your route, with north up" }) {
        val edge = 9.dp.toPx()
        val scale = minOf((size.width - 2 * edge) / wide, (size.height - 2 * edge) / tall)
        val left = (size.width - wide * scale) / 2
        val top = (size.height - tall * scale) / 2
        fun at(s: Spot) = Offset((left + (s.east - west) * scale).toFloat(), (top + (s.south - north) * scale).toFloat())
        lines.forEach { l ->
            val path = Path()
            l.forEachIndexed { i, s -> at(s).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
            drawPath(path, line, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // An open ring where it began, a full dot where it ended.
        drawCircle(line, 7.dp.toPx(), at(all.last()))
        drawCircle(ground, 7.dp.toPx(), at(all.first()))
        drawCircle(line, 7.dp.toPx(), at(all.first()), style = Stroke(3.dp.toPx()))
    }
}

/** Under a workout that has a route. */
@Composable
internal fun RouteCard(route: RouteData, type: String?, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    Surface(onOpen, modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = palette.panel, contentColor = palette.ink) {
        Column(Modifier.padding(16.dp)) {
            Text("Route", style = Type.strong)
            RouteShape(route.points, Field.effortDeep, palette.panel, 120.dp, Modifier.padding(vertical = 10.dp))
            val s = route.summary
            Text(
                if (s == null) "Too few positions to measure it" else listOfNotNull(distanceText(s.distanceM), paceText(s.paceMsPerKm, type)?.let { (n, u) -> "$n $u" }).joinToString(", "),
                style = Type.card,
            )
        }
    }
}

/** @param route null while it loads, and with no points once it is deleted */
@Composable
internal fun RouteScreen(about: RouteOf, route: RouteData?, zone: ZoneId, onDelete: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    var asking by rememberSaveable { mutableStateOf(false) }
    val (startMs, endMs, name) = about
    Screen(palette.surface) {
        ColourField(Field.effort, minHeight = if (route == null) 220.dp else 0.dp) {
            PageBar("$name, ${clock(startMs, zone)} to ${clock(endMs, zone)}", Field.ink, onBack)
            if (route == null) return@ColourField
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp)) {
                val s = route.summary
                if (route.points.isEmpty()) {
                    Text("There is no route for this workout.", Modifier.semantics { heading() }, style = Type.headline)
                    return@Column
                }
                Text(if (s == null) "Too few positions to measure it." else distanceText(s.distanceM), Modifier.semantics { heading() }, style = if (s == null) Type.headline else Type.hero)
                if (s != null && s.missingMs >= MINUTE) Text("The signal was lost for ${duration(s.missingMs)}. The distance leaves that part out.", Modifier.padding(top = 4.dp))
                RouteShape(route.points, Field.ink, Field.effort, 260.dp, Modifier.padding(top = 16.dp))
                Text("The ring is the start, the dot is the end, and north is up. There is no map, because loading one would tell a map service where you were.", Modifier.padding(top = 12.dp), style = Type.small)
            }
        }
        if (route == null || route.points.isEmpty()) return@Screen
        Column(Modifier.padding(horizontal = Gutter)) {
            route.summary?.let { s ->
                Row(Modifier.fillMaxWidth().padding(top = 24.dp), Arrangement.spacedBy(12.dp)) {
                    paceText(s.paceMsPerKm, name)?.let { (n, u) -> Figure(if (name in measuredBySpeed) "Speed" else "Pace", n, u, Modifier.weight(1f)) }
                    Figure("Moving", duration(s.movingMs), null, Modifier.weight(1f))
                    s.climbM?.let { Figure("Climb", "${it.roundToInt()} m", "roughly", Modifier.weight(1f)) }
                }
                if (s.splits.isNotEmpty()) {
                    SectionTitle("Each kilometre", Modifier.padding(top = 28.dp, bottom = 8.dp))
                    s.splits.forEachIndexed { i, split ->
                        HorizontalDivider(color = palette.rule)
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
                            // The last part is hardly ever a whole one.
                            Text(if (split.distanceM >= 995) "${i + 1} km" else "Last ${distanceText(split.distanceM)}", Modifier.weight(1f), style = Type.strong)
                            Text(paceText(splitPace(split), name)?.let { (n, u) -> "$n $u" } ?: NONE, Modifier.weight(1f))
                            Text(split.avgBpm?.let { "$it bpm" } ?: "Not measured", Modifier.weight(1f), color = if (split.avgBpm == null) palette.muted else palette.ink)
                        }
                    }
                }
                Text("GPS is off by a few metres, more between tall buildings and trees, so distance and pace are approximate. Times count only while you moved. Small hills are missed in the climb.", Modifier.padding(top = 16.dp), style = Type.small, color = palette.muted)
            }
            WideButton("Delete this route", { asking = true }, Color.Transparent, palette.ink, Modifier.padding(top = 16.dp))
        }
    }
    if (asking) Confirm("Delete this route?", "The workout and its heart rate stay. The route cannot be brought back.", "Delete route", "Keep it", palette, { asking = false }) { asking = false; onDelete() }
}
