package com.openband.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.openband.app.band.FoundBand
import com.openband.app.band.SetupResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What stands between tapping "Start recording" and a recording that lasts the night. */
sealed interface SetupStep {
    data class FindBand(
        val found: List<FoundBand> = emptyList(),
        val checking: FoundBand? = null,
        val problem: SetupResult? = null,
    ) : SetupStep

    data object Battery : SetupStep
}

/** Outlives screen rotation and folding, so a connection attempt isn't cut off. */
class SetupModel(app: Application) : AndroidViewModel(app) {
    private val band = (app as OpenBandApplication).band
    private val mutableStep = MutableStateFlow<SetupStep?>(null)
    val step: StateFlow<SetupStep?> = mutableStep

    /** Call once the permissions are granted and Bluetooth is on. */
    fun begin() {
        if (!band.isSetUp) {
            mutableStep.value = SetupStep.FindBand()
            return
        }
        band.start()
        if (!band.isExemptFromBatteryLimits) mutableStep.value = SetupStep.Battery
    }

    /** Finds and pairs the band again, for one that was set up with heart rate only. Recording pauses meanwhile. */
    fun pairAgain() {
        band.stop()
        mutableStep.value = SetupStep.FindBand()
    }

    /** Collect only while the setup screen is visible. */
    suspend fun scan() = band.setup.scan().collect { band ->
        updateFind { step -> if (step.found.any { it.name == band.name }) step else step.copy(found = step.found + band) }
    }

    fun choose(found: FoundBand) {
        updateFind { it.copy(checking = found, problem = null) }
        viewModelScope.launch {
            val result = band.setup.choose(found)
            // The person may have closed the setup while it was connecting.
            if (mutableStep.value !is SetupStep.FindBand) return@launch
            if (result == SetupResult.Ready) {
                startRecording()
            } else {
                updateFind { it.copy(checking = null, problem = result) }
            }
        }
    }

    /** Also for going on without pairing, after [SetupResult.ReadyHeartRateOnly]. */
    fun startRecording() {
        band.start()
        mutableStep.value = SetupStep.Battery
    }

    fun close() {
        // Pairing again paused the recording, and giving up on it must not leave it off.
        if (mutableStep.value is SetupStep.FindBand && band.isSetUp) band.start()
        mutableStep.value = null
    }

    private fun updateFind(change: (SetupStep.FindBand) -> SetupStep.FindBand) =
        mutableStep.update { if (it is SetupStep.FindBand) change(it) else it }
}
