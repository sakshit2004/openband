package com.openband.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openband.app.band.SetupResult

// The colours and letters of :ui's setup screen, which these and the update screen follow.
private val Field = Color(0xFFFF5A36)
internal val Ink = Color(0xFF0A0A0A)
private val Headline = FontFamily(font(com.openband.app.ui.R.font.archivo_wide, FontWeight.ExtraBold))
internal val Body = FontFamily(
    font(com.openband.app.ui.R.font.archivo, FontWeight.Normal),
    font(com.openband.app.ui.R.font.archivo, FontWeight.Bold),
)

/** Both files hold every weight, so each one has to be asked for. */
@OptIn(ExperimentalTextApi::class)
private fun font(file: Int, weight: FontWeight) =
    Font(file, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

@Composable
fun FindBandScreen(
    names: List<String>,
    checking: String?,
    problem: SetupResult?,
    onChoose: (Int) -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onContinueUnpaired: () -> Unit,
    onClose: () -> Unit,
) = Page(onClose, footer = {
    if (problem == SetupResult.PairingNeeded) Wide("Open Bluetooth settings", onOpenBluetoothSettings)
    if (problem == SetupResult.ReadyHeartRateOnly) Wide("Continue without pairing", onContinueUnpaired)
    Quiet("Not now", onClose)
}) {
    Title(if (names.size > 1) "Which band is yours?" else "Find your band")
    Lead("Wear the band and keep it next to the phone. It can talk to only one device at a time, so disconnect it from any computer and close other apps that use it. Pairing with this phone may end its pairing with a computer.")
    problem?.let { Strong(problemText(it)) }
    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        names.forEachIndexed { i, name ->
            Wide(if (name == checking) "Connecting to $name" else "Use $name", { onChoose(i) }, enabled = checking == null)
        }
        if (names.isEmpty() || checking != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp), color = Ink, trackColor = Ink.copy(alpha = 0.2f))
            Lead(if (checking != null) "This can take a minute." else "Looking for a band nearby.")
        }
    }
}

private fun problemText(problem: SetupResult): String = when (problem) {
    SetupResult.BluetoothUnavailable -> "Bluetooth is off, or the app is not allowed to use it. Turn it on and try again."
    SetupResult.NotReachable -> "The band did not answer. Check that it is charged, close to the phone and not connected to another phone or computer, then try again."
    SetupResult.PairingNeeded -> "The band wants to be paired first. If it is listed in the phone's Bluetooth settings, forget it there. Then tap the band until it flashes blue and try again."
    SetupResult.ReadyHeartRateOnly -> "Heart rate works, but the band is not paired, so the app cannot tell when you take it off. To pair, tap the band until it flashes blue and choose it again."
    SetupResult.Ready -> ""
}

@Composable
fun BatteryScreen(
    exempt: Boolean,
    samsung: Boolean,
    onExempt: () -> Unit,
    onNeverSleeping: () -> Unit,
    onClose: () -> Unit,
) = Page(onClose, footer = {
    if (!exempt) Wide("Allow background use", onExempt)
    if (samsung) Wide("Open Never sleeping apps", onNeverSleeping)
    Quiet(if (exempt) "Done" else "Not now", onClose)
}) {
    Title("Keep recording all night")
    Lead("The band cannot hand over what the phone missed, so the app has to stay awake while you sleep. You can leave power saving on.")
    Lead(if (exempt) "Background use is allowed." else "First, allow background use.")
    if (samsung) Lead("Then add OpenBand to Samsung's list of apps that never sleep. If the button does not open it, go to Settings, Battery, Background usage limits, Never sleeping apps.")
}

@Composable
internal fun Page(onBack: () -> Unit, footer: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize(), color = Field, contentColor = Ink) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), content = content)
            Column(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), content = footer)
        }
    }
}

@Composable
internal fun Title(text: String) =
    Text(text, Modifier.padding(top = 32.dp).semantics { heading() }, fontFamily = Headline, fontWeight = FontWeight.ExtraBold, fontSize = 40.sp, lineHeight = 43.sp)

@Composable
internal fun Lead(text: String) =
    Text(text, Modifier.padding(top = 12.dp), fontFamily = Body, fontSize = 18.sp, lineHeight = 26.sp)

@Composable
internal fun Strong(text: String) =
    Text(text, Modifier.padding(top = 20.dp), fontFamily = Body, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 23.sp)

@Composable
internal fun Wide(text: String, onClick: () -> Unit, enabled: Boolean = true) = Button(
    onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled, RectangleShape,
    colors = ButtonDefaults.buttonColors(Ink, Color.White, Ink.copy(alpha = 0.6f), Color.White),
) { Text(text, fontFamily = Body, fontWeight = FontWeight.Bold, fontSize = 16.sp) }

@Composable
internal fun Quiet(text: String, onClick: () -> Unit) =
    TextButton(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RectangleShape) { Text(text, color = Ink, fontFamily = Body, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
