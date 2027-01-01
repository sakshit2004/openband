package com.openband.app.band

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy

/** Whether the phone is in use: once now, and then whenever that changes. Says nothing about what it is used for. */
internal fun phoneUse(context: Context, now: () -> Long = System::currentTimeMillis): Flow<Measurement> = callbackFlow {
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    fun report(inUse: Boolean) {
        trySend(Measurement(now(), MeasurementKind.PHONE_IN_USE, if (inUse) 1.0 else 0.0, "phone"))
    }

    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_USER_PRESENT -> report(true)
                Intent.ACTION_SCREEN_OFF -> report(false)
                // Without a lock screen, or soon after the screen went off, there may be nothing to unlock.
                // On a locked phone it may only be lighting up for a notification.
                Intent.ACTION_SCREEN_ON -> if (!keyguard.isKeyguardLocked) report(true)
            }
        }
    }
    val changes = IntentFilter().apply {
        addAction(Intent.ACTION_USER_PRESENT)
        addAction(Intent.ACTION_SCREEN_OFF)
        addAction(Intent.ACTION_SCREEN_ON)
    }
    context.registerReceiver(receiver, changes)
    report(context.getSystemService(PowerManager::class.java).isInteractive && !keyguard.isKeyguardLocked)
    awaitClose { context.unregisterReceiver(receiver) }
}.distinctUntilChangedBy { it.value }
