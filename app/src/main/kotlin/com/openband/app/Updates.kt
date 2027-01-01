package com.openband.app

import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UpdateStep {
    /** Nothing going on. [Updates.State.release] says whether there is something to install. */
    data object Resting : UpdateStep
    data object Checking : UpdateStep
    data class Downloading(val fraction: Float) : UpdateStep
    data object Installing : UpdateStep
    /** Android wants the person to agree. The activity opens [question] and calls [Updates.asked]. */
    data class Asking(val question: Intent) : UpdateStep
}

/** Finds, downloads and installs new versions over the present one, which keeps all data. */
class Updates(
    private val context: Context,
    private val scope: CoroutineScope,
    private val installedCode: Long,
    val installedName: String,
    private val install: (File) -> Unit,
    /**
     * Whether this app is signed with the key of the published versions. Android refuses them over any other build, so
     * an app somebody built from the source never looks for them.
     */
    private val published: Boolean,
    private val nowMs: () -> Long = System::currentTimeMillis,
    makeFeed: (() -> String?, () -> Unit) -> UpdateFeed = { key, notNeeded -> UpdateFeed(key, onKeyNotNeeded = notNeeded) },
) {
    data class State(
        /** False in an app built from the source, which gets no updates here. */
        val published: Boolean,
        val release: Release? = null,
        val step: UpdateStep = UpdateStep.Resting,
        val problem: UpdateProblem? = null,
        /** Whether the newest version is known to be the installed one. */
        val upToDate: Boolean = false,
        /** Whether the update page is open. */
        val open: Boolean = false,
    )

    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val feed = makeFeed({ prefs.getString(KEY, null) }) { prefs.edit().remove(KEY).apply() }
    private val mutableState = MutableStateFlow(State(published))
    val state: StateFlow<State> = mutableState
    private var job: Job? = null

    /** Opens the page. Checks as well, unless a version is already waiting. */
    fun open() {
        mutableState.update { it.copy(open = true) }
        if (published && state.value.release == null) check()
    }

    fun close() = mutableState.update { it.copy(open = false) }

    fun check() = work(UpdateStep.Checking) { lookUp() }

    /**
     * Checks if the last successful check was more than [maxAgeMs] ago, without bothering anyone if it fails.
     * Calls [onNew] once for each version.
     */
    fun checkIfOlderThan(maxAgeMs: Long, onNew: (Release) -> Unit) {
        // The clock may have been set back since.
        if (!published || nowMs() - prefs.getLong(CHECKED, 0) in 0 until maxAgeMs) return
        work(null) {
            try {
                lookUp()
            } catch (e: UpdateException) {
                return@work
            }
            val release = state.value.release ?: return@work
            if (prefs.getLong(ANNOUNCED, 0) >= release.versionCode) return@work
            prefs.edit().putLong(ANNOUNCED, release.versionCode).apply()
            onNew(release)
        }
    }

    private suspend fun lookUp() {
        val newer = findNewer()
        mutableState.update { it.copy(release = newer, step = UpdateStep.Resting, upToDate = newer == null, problem = null) }
    }

    private suspend fun findNewer(): Release? {
        val latest = withContext(Dispatchers.IO) { feed.latest() }
        prefs.edit().putLong(CHECKED, nowMs()).apply()
        return latest.takeIf { it.versionCode > installedCode }
    }

    /** Call once Android lets the app install others. */
    fun downloadAndInstall() {
        if (state.value.release == null) return
        work(UpdateStep.Downloading(0f)) {
            // The offer may be hours old, and only the newest version can still be downloaded.
            val release = findNewer()
            mutableState.update { it.copy(release = release, upToDate = release == null) }
            if (release == null) {
                mutableState.update { it.copy(step = UpdateStep.Resting) }
                return@work
            }
            withContext(Dispatchers.IO) {
                val apk = File(context.cacheDir, "update.apk")
                feed.download(release, apk) { fraction ->
                    mutableState.update { it.copy(step = UpdateStep.Downloading(fraction)) }
                }
                mutableState.update { it.copy(step = UpdateStep.Installing) }
                try {
                    install(apk)
                } catch (e: Exception) {
                    throw UpdateException(UpdateProblem.NOT_INSTALLED, e)
                }
            }
        }
    }

    /** Android's answer. After a success the app is no longer running, so there is none for that. */
    fun ask(question: Intent) = mutableState.update { it.copy(step = UpdateStep.Asking(question)) }
    /** The question lies over the page now. Whoever dismisses it can start again. */
    fun asked() = mutableState.update { it.copy(step = UpdateStep.Resting) }
    fun installFailed(problem: UpdateProblem?) = mutableState.update { it.copy(step = UpdateStep.Resting, problem = problem) }

    /**
     * One thing at a time. Something the person asked for shows its [step] and replaces a quiet check, which has none.
     */
    @Synchronized
    private fun work(step: UpdateStep?, action: suspend () -> Unit) {
        if (state.value.step != UpdateStep.Resting) return
        if (step == null && job?.isActive == true) return
        job?.cancel()
        if (step != null) mutableState.update { it.copy(step = step, problem = null) }
        job = scope.launch {
            try {
                action()
            } catch (e: UpdateException) {
                failed(e.problem)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Nothing here may take the recording down with it.
                Log.e("OpenBand", "Update failed", e)
                failed(UpdateProblem.SERVER)
            }
        }
    }

    private suspend fun failed(problem: UpdateProblem) {
        // A quiet check that was replaced meanwhile has no say any more.
        currentCoroutineContext().ensureActive()
        installFailed(problem)
    }

    private companion object {
        /** A GitHub key from the time the repository was private. Nothing saves one any more. */
        const val KEY = "key"
        const val CHECKED = "checked_ms"
        const val ANNOUNCED = "announced_code"
    }
}
