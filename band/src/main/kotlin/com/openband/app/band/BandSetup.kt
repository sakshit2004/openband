package com.openband.app.band

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.ParcelUuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withTimeoutOrNull

private val BAND_SERVICE = ParcelUuid.fromString("fd4b0001-cce1-4033-93ce-002d5875f58a")

class FoundBand internal constructor(internal val device: BluetoothDevice, val name: String, val signalDbm: Int?)

enum class SetupResult {
    /** Paired and sending heart rate, so wrist, tap and battery events arrive too. */
    Ready,

    /**
     * Heart rate works and recording can start, but the band isn't paired, so it sends no wrist, tap or battery
     * events. To add them, ask the user to tap the band until it flashes blue, and choose it again.
     */
    ReadyHeartRateOnly,

    /** Bluetooth is off or its permission is missing. */
    BluetoothUnavailable,

    /** The band didn't answer. It may be out of range, or connected to another phone or computer. */
    NotReachable,

    /** Ask the user to forget the band in Bluetooth settings, tap it until it flashes blue, and try again. */
    PairingNeeded,
}

/** Finds the user's band and checks that it sends heart rate to this phone. */
@SuppressLint("MissingPermission") // Callers ask for Band.permissions first.
class BandSetup internal constructor(private val context: Context, private val settings: Settings) {
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    /**
     * Emits bands as they are found. Starts with ones this phone is already paired with, because a connected band
     * doesn't show up in a scan. Collect only while a setup screen is open.
     */
    fun scan(): Flow<FoundBand> = callbackFlow {
        val adapter = adapter?.takeIf { it.isEnabled && hasBluetoothPermission(context) }
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            close()
            return@callbackFlow
        }
        adapter.bondedDevices.orEmpty().forEach { device ->
            val name = device.name
            if (isBand(name, null)) trySend(FoundBand(device, name, null))
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name
                if (isBand(name, result.scanRecord?.serviceUuids)) {
                    trySend(FoundBand(result.device, name ?: "Band", result.rssi))
                }
            }

            override fun onScanFailed(errorCode: Int) {
                close()
            }
        }
        val fast = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, fast, callback)
        awaitClose { if (adapter.isEnabled) scanner.stopScan(callback) }
    }

    /**
     * Connects to [found] and pairs with it. Heart rate may work without pairing, but the band's events don't.
     * The band is reported to remember one paired device at a time, so this can cut off the user's computer.
     */
    suspend fun choose(found: FoundBand): SetupResult {
        if (adapter?.isEnabled != true || !hasBluetoothPermission(context)) return SetupResult.BluetoothUnavailable
        val band = SavedBand.of(found.device, found.name)
        val paired = found.device.bondState == BluetoothDevice.BOND_BONDED || pair(found.device)
        val result = tryConnect(band)
        if (result != SetupResult.Ready) return result
        settings.band = band
        return if (paired) SetupResult.Ready else SetupResult.ReadyHeartRateOnly
    }

    private suspend fun tryConnect(band: SavedBand): SetupResult = try {
        val connection = withTimeoutOrNull(30_000) { GattTransport(context, band).connect(waitForBand = false) }
        connection?.close()
        if (connection == null) SetupResult.NotReachable else SetupResult.Ready
    } catch (e: BandLinkException) {
        if (e.needsPairing) SetupResult.PairingNeeded else SetupResult.NotReachable
    }

    private suspend fun pair(device: BluetoothDevice): Boolean {
        val outcome = CompletableDeferred<Boolean>()
        val receiver = object : BroadcastReceiver() {
            @Suppress("DEPRECATION") // The replacement needs Android 13.
            override fun onReceive(context: Context, intent: Intent) {
                val changed = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                if (changed?.address != device.address) return
                when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)) {
                    BluetoothDevice.BOND_BONDED -> outcome.complete(true)
                    BluetoothDevice.BOND_NONE -> outcome.complete(false)
                }
            }
        }
        context.registerReceiver(receiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
        try {
            // Android may have started pairing by itself when the band refused.
            if (device.bondState == BluetoothDevice.BOND_NONE && !device.createBond()) return false
            if (device.bondState == BluetoothDevice.BOND_BONDED) return true
            return withTimeoutOrNull(45_000) { outcome.await() } ?: false
        } finally {
            context.unregisterReceiver(receiver)
        }
    }
}

internal fun isBand(name: String?, services: List<ParcelUuid>?) =
    services?.contains(BAND_SERVICE) == true || name?.startsWith("WHOOP", ignoreCase = true) == true
