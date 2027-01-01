package com.openband.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openband.app.model.BandState
import com.openband.app.model.BlockReason

internal data class BlockText(val title: String, val body: String, val action: String?)

internal val startText = BlockText(
    "Start recording",
    "The app listens to your band over Bluetooth and keeps going in the background. Everything it records is kept on this phone.",
    "Start recording",
)

internal fun blockText(reason: BlockReason): BlockText = when (reason) {
    BlockReason.PERMISSION_MISSING -> BlockText(
        "Allow Bluetooth access",
        "The app needs permission for nearby devices to hear your band. It does not use it to find where you are.",
        "Allow access",
    )
    BlockReason.BLUETOOTH_OFF -> BlockText(
        "Turn on Bluetooth",
        "The band sends your heart rate over Bluetooth. Recording starts again by itself once it is on.",
        "Turn on Bluetooth",
    )
    BlockReason.BAND_NOT_FOUND -> BlockText(
        "Your band is not in reach",
        "Keep it on your wrist, charged and within a few steps of the phone. The band talks to one app at a time, so no other app can be connected to it.",
        "Look again",
    )
    BlockReason.PAIRING_FAILED -> BlockText(
        "Pairing did not work",
        "Put the band in pairing mode, keep it next to the phone and try once more.",
        "Try again",
    )
    BlockReason.UNSUPPORTED -> BlockText(
        "This phone cannot record",
        "It does not have the kind of Bluetooth the band needs.",
        null,
    )
}

/** What the person has to do before recording can go on, or null when nothing is in the way. */
internal fun needsAction(state: BandState): BlockText? = when (state) {
    BandState.Idle -> startText
    is BandState.Blocked -> blockText(state.reason)
    else -> null
}

@Composable
internal fun SetupScreen(text: BlockText, onAction: () -> Unit, onSkip: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = Field.heart, contentColor = Field.ink) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = Gutter, vertical = 16.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                BrokenBeat()
                Text(text.title, Modifier.padding(top = 16.dp).semantics { heading() }, style = Type.headline.copy(fontSize = 40.sp, lineHeight = 43.sp))
                Text(text.body, Modifier.padding(top = 12.dp), style = Type.lead.copy(fontSize = 18.sp, lineHeight = 26.sp))
            }
            Spacer(Modifier.height(16.dp))
            if (text.action != null) WideButton(text.action, onAction, Field.ink, Color.White)
            WideButton("Look at past days", onSkip, Color.Transparent, Field.ink)
        }
    }
}

/** A heartbeat whose line turns to dots where the band goes quiet. */
@Composable
private fun BrokenBeat() = Canvas(Modifier.fillMaxWidth().height(210.dp)) {
    val u = size.width / 350f
    val v = size.height / 250f
    val stroke = 7.dp.toPx()
    val beat = Path().apply {
        moveTo(0f, 176 * v)
        cubicTo(50 * u, 166 * v, 70 * u, 184 * v, 104 * u, 172 * v)
        listOf(128f to 60f, 156f to 232f, 184f to 118f, 200f to 172f).forEach { (x, y) -> lineTo(x * u, y * v) }
    }
    drawPath(beat, Field.ink, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawLine(
        Field.ink, Offset(222 * u, 172 * v), Offset(350 * u, 172 * v), stroke, StrokeCap.Round,
        PathEffect.dashPathEffect(floatArrayOf(1f, 18.dp.toPx())),
    )
}
