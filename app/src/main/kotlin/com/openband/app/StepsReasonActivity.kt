package com.openband.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable

/** Android opens this from its questions about Health Connect, when the person wants to know why the app asks. */
class StepsReasonActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { StepsReasonScreen(onClose = ::finish) }
    }
}

@Composable
internal fun StepsReasonScreen(onClose: () -> Unit) = Page(onClose, footer = { Wide("Close", onClose) }) {
    Title("What OpenBand does with Health Connect")
    Lead("Your band doesn't send steps to this app, but your phone counts them. OpenBand shows them beside your sleep, strain and recovery.")
    Lead("Everything else is off until you turn it on in the app, each kind on its own: writing your sleep, workouts and heart rate, and reading your weight, blood pressure and blood glucose. What it reads is stored in the app on this phone.")
    Lead("Reading them while the app is closed is only for the high heart rate alert, if you turn it on. It then stays quiet while you are walking.")
    Lead("Other apps you allow can read what is written there. You can take it back in the app at any time.")
    Lead("If you use the assistant and ask something that needs your steps, those numbers go along with your question.")
    Lead("You can take each permission back at any time in Health Connect.")
}
