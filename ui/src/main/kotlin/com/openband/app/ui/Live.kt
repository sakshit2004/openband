package com.openband.app.ui

import com.openband.app.model.BandSource
import com.openband.app.model.BandState
import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import com.openband.app.model.MetricsEngine
import com.openband.app.model.SampleStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class LiveData(
    val nowMs: Long,
    /** The last minute, oldest first. */
    val recent: List<HeartSample> = emptyList(),
    /** null once the newest reading is older than [LIVE_STALE_MS]. */
    val bpm: Int? = null,
    val hrvMs: Double? = null,
    val stress: Double? = null,
    /** Whether the band sent any beat timing in the last few minutes. */
    val hasBeatTiming: Boolean = false,
)

internal const val LIVE_STALE_MS = 10_000L
internal const val LIVE_CHART_MS = MINUTE
private const val WINDOW_MS = 5 * MINUTE
private const val ENGINE_EVERY_MS = 5_000L

/** Follows the band while collected. Starts from what was already stored, since the band flow does not replay. */
internal fun liveFlow(
    band: BandSource,
    store: SampleStore,
    engine: MetricsEngine,
    history: Flow<List<DailyMetrics>>,
    now: () -> Long,
    work: CoroutineDispatcher = Dispatchers.Default,
): Flow<LiveData> = channelFlow {
    val lock = Mutex()
    val window = ArrayDeque<HeartSample>()
    launch {
        band.samples.collect { s -> lock.withLock { window.addLast(s) } }
    }
    val stored = store.samples(now() - WINDOW_MS, now())
    lock.withLock {
        val first = window.firstOrNull()?.timeMs ?: Long.MAX_VALUE
        window.addAll(0, stored.filter { it.timeMs < first })
    }
    val past = history.first()
    launch {
        var hrv: Double? = null
        var stress: Double? = null
        var nextEngineMs = 0L
        while (true) {
            val t = now()
            val all = lock.withLock {
                while (window.isNotEmpty() && window.first().timeMs < t - WINDOW_MS) window.removeFirst()
                window.toList()
            }
            if (t >= nextEngineMs) {
                hrv = engine.liveHrv(all)
                stress = engine.liveStress(all, past)
                nextEngineMs = t + ENGINE_EVERY_MS
            }
            val fresh = all.lastOrNull()?.takeIf { t - it.timeMs <= LIVE_STALE_MS }
            send(
                LiveData(
                    nowMs = t,
                    recent = all.filter { it.timeMs >= t - LIVE_CHART_MS },
                    bpm = fresh?.bpm,
                    hrvMs = hrv.takeIf { fresh != null },
                    stress = stress.takeIf { fresh != null },
                    hasBeatTiming = all.any { it.rrMs.isNotEmpty() },
                ),
            )
            delay(1_000)
        }
    }
    awaitClose()
}.flowOn(work)

internal fun statusText(state: BandState, zone: java.time.ZoneId): String = when (state) {
    BandState.Idle -> "Recording is off"
    BandState.Scanning -> "Looking for your band"
    is BandState.Connecting -> "Connecting to ${state.name ?: "your band"}"
    is BandState.Connected -> when {
        !state.receiving -> "Connected, but no heart rate. Check the band is on your wrist."
        state.batteryPercent != null -> "Band connected, battery ${state.batteryPercent}%"
        else -> "Band connected"
    }
    is BandState.Reconnecting -> "Lost the band at ${clock(state.sinceMs, zone)}. Trying again."
    is BandState.Blocked -> blockText(state.reason).title
}

internal val BandState.isGood: Boolean get() = this is BandState.Connected && receiving
