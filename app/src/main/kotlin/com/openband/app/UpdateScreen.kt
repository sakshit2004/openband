package com.openband.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** One line for :ui's settings. */
internal fun updateLine(state: Updates.State, installed: String): String = when {
    !state.published -> "Version $installed, built from the source"
    state.release != null -> "Version ${state.release.versionName} is ready"
    state.upToDate -> "Version $installed, up to date"
    else -> "Version $installed"
}

/** @param canInstall whether Android lets this app install updates */
@Composable
internal fun UpdateScreen(
    state: Updates.State,
    installed: String,
    canInstall: Boolean,
    onCheck: () -> Unit,
    onAllow: () -> Unit,
    onUpdate: () -> Unit,
    onClose: () -> Unit,
) {
    if (!state.published) return OwnBuildScreen(installed, onClose)
    val release = state.release
    val step = state.step
    val busy = step != UpdateStep.Resting
    Page(onClose, footer = {
        when {
            busy -> Unit
            release == null -> Wide(if (state.problem == null) "Check again" else "Try again", onCheck)
            !canInstall -> Wide("Allow updates", onAllow)
            else -> Wide(if (state.problem == null) "Update now" else "Try again", onUpdate)
        }
        Quiet(if (release != null && !busy) "Not now" else "Close", onClose)
    }) {
        Title(
            when {
                release != null -> "Version ${release.versionName} is ready"
                step == UpdateStep.Checking -> "Looking for a new version"
                state.upToDate -> "You have the latest version"
                else -> "App updates"
            },
        )
        Lead("You have version $installed.")
        state.problem?.let { Strong(problemText(it)) }
        when (step) {
            UpdateStep.Resting -> if (release != null) {
                release.notes.forEach { Lead(it) }
                Lead(
                    if (canInstall) "It is a ${megabytes(release.size)} MB download. Your recordings and settings stay. The app closes for a moment, and a notification tells you when it is back."
                    else "First, let this app install its own updates. Android opens the setting. Turn it on and come back here.",
                )
            }
            UpdateStep.Checking -> Bar(null)
            is UpdateStep.Downloading -> { Bar(step.fraction); Lead("Downloading, ${(step.fraction * 100).toInt()}%") }
            UpdateStep.Installing, is UpdateStep.Asking -> { Bar(null); Lead("Installing. The app closes when it is done.") }
        }
    }
}

@Composable
private fun OwnBuildScreen(installed: String, onClose: () -> Unit) {
    Page(onClose, footer = { Wide("Close", onClose) }) {
        Title("This app was built from the source")
        Lead("You have version $installed. Published versions are signed with another key, so Android can't install them over this one.")
        Lead("To update, build a newer version with the same key as before. Your recordings and settings stay.")
    }
}

private fun problemText(problem: UpdateProblem): String = when (problem) {
    UpdateProblem.OFFLINE -> "GitHub could not be reached. Check the internet connection and try again."
    UpdateProblem.NOT_FOUND -> "No published version was found on GitHub. Try again later."
    UpdateProblem.SERVER -> "GitHub sent an answer the app did not understand. Try again later."
    UpdateProblem.DAMAGED -> "The download was damaged, so it was thrown away. Try again."
    UpdateProblem.NO_SPACE -> "The phone does not have enough free space. Free up some and try again."
    UpdateProblem.BLOCKED -> "The phone blocked the update. On Samsung, look in Settings, Security and privacy, Auto Blocker."
    UpdateProblem.NOT_INSTALLED -> "Android did not install the update. This version keeps working."
}

private fun megabytes(bytes: Long) = (bytes + 500_000) / 1_000_000

@Composable
private fun Bar(fraction: Float?) {
    val modifier = Modifier.fillMaxWidth().padding(top = 24.dp)
    if (fraction == null) LinearProgressIndicator(modifier, color = Ink, trackColor = Ink.copy(alpha = 0.2f))
    else LinearProgressIndicator({ fraction }, modifier, color = Ink, trackColor = Ink.copy(alpha = 0.2f))
}
