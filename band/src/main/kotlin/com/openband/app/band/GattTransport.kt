package com.openband.app.band

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

private fun shortUuid(id: String) = UUID.fromString("0000$id-0000-1000-8000-00805f9b34fb")
private val HEART_RATE_SERVICE = shortUuid("180d")
private val HEART_RATE = shortUuid("2a37")
private val NOTIFICATION_SETTING = shortUuid("2902")
private val BATTERY_SERVICE = shortUuid("180f")
private val BATTERY_LEVEL = shortUuid("2a19")

/** The band's own service. It reports wrist, tap and battery events here without being asked, but only when paired. */
private fun bandUuid(id: Int) = UUID.fromString("fd4b000$id-cce1-4033-93ce-002d5875f58a")
private val BAND_SERVICE = bandUuid(1)
private val COMMAND_CHANNEL = bandUuid(2)
private val BAND_CHANNELS = listOf(3, 4, 5, 7).map(::bandUuid)

/** Enough for the band's events to arrive in one piece. */
private const val PACKET_SIZE = 247

/** Status codes a device answers with when it wants to be paired first. */
private val PAIRING_ERRORS = setOf(
    BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION,
    BluetoothGatt.GATT_INSUFFICIENT_AUTHORIZATION,
    BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION,
    137, // GATT_AUTH_FAIL, which Android reports but doesn't publish as a constant
)

/**
 * The real band, over Android Bluetooth.
 *
 * Recording only ever writes the switch that turns notifications on. The band's own command channel (fd4b0002) is
 * written in one place, [GattConnection.buzz], which can send nothing but a [BuzzCommand]: some other commands let the
 * band delete stored data.
 */
@SuppressLint("MissingPermission") // The blocker flow reports a missing permission before anything connects.
internal class GattTransport(
    private val context: Context,
    private val band: SavedBand,
) : BandTransport {
    /** Heart rate matters most, so the band's own channels are given up if they ever break a connection. */
    private var useBandChannels = true
    private val adapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter

    override val blocker: Flow<Blocker?> = callbackFlow {
        fun current() = when {
            !hasBluetoothPermission(context) -> Blocker.MissingPermission
            adapter?.isEnabled != true -> Blocker.BluetoothOff
            else -> null
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(current())
            }
        }
        context.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        trySend(current())
        awaitClose { context.unregisterReceiver(receiver) }
    }

    override suspend fun connect(waitForBand: Boolean): BandConnection {
        val device = findDevice()
        // Asking for these unpaired could make Android open a pairing dialog in the middle of the night.
        val paired = device.bondState == BluetoothDevice.BOND_BONDED
        val connection = GattConnection(paired, paired && useBandChannels)
        var ready = false
        try {
            connection.open(context, device, waitForBand)
            ready = true
            return connection
        } catch (e: SecurityException) {
            throw BandLinkException("Bluetooth permission was taken away")
        } finally {
            // Also runs when the attempt is cancelled or times out.
            if (!ready) {
                if (connection.askedForBandChannels) useBandChannels = false
                connection.close()
            }
        }
    }

    private fun findDevice(): BluetoothDevice {
        val adapter = adapter ?: throw BandLinkException("This phone has no Bluetooth")
        // A paired device object also carries the keys Android needs to recognise the band later.
        adapter.bondedDevices?.firstOrNull { it.address == band.address }?.let { return it }
        // Without the address type, Android can fail to find an unpaired band after a restart.
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            adapter.getRemoteLeDevice(band.address, band.addressType)
        } else {
            adapter.getRemoteDevice(band.address)
        }
    }
}

@SuppressLint("MissingPermission")
private class GattConnection(
    private val paired: Boolean,
    private val useBandChannels: Boolean,
) : BluetoothGattCallback(), BandConnection {
    private val incoming = Channel<Notification>(capacity = 600)
    private val ready = CompletableDeferred<Unit>()
    private var gatt: BluetoothGatt? = null
    private val waiting = ArrayDeque<BluetoothGattCharacteristic>()

    @Volatile
    private var discovering = false

    /** Set once heart rate works and the band's own channels are being turned on. */
    @Volatile
    var askedForBandChannels = false
        private set

    @Volatile
    private var batteryReply: CompletableDeferred<Int?>? = null

    @Volatile
    private var writeReply: CompletableDeferred<Boolean>? = null

    /** Android drops a request made while another is still waiting for its answer. */
    private val oneRequest = Mutex()
    private var sequence = 0
    private var greeted = false

    override val packets: ReceiveChannel<Notification> = incoming

    suspend fun open(context: Context, device: BluetoothDevice, waitForBand: Boolean) {
        gatt = device.connectGatt(context, waitForBand, this, BluetoothDevice.TRANSPORT_LE)
            ?: throw BandLinkException("Android refused to start a connection")
        ready.await()
    }

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        when {
            newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS ->
                if (!useBandChannels || !gatt.requestMtu(PACKET_SIZE)) discover(gatt)
            newState == BluetoothProfile.STATE_DISCONNECTED -> fail("Disconnected", status)
        }
    }

    override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
        // The band may also change the size by itself later on.
        if (!discovering) discover(gatt)
    }

    private fun discover(gatt: BluetoothGatt) {
        discovering = true
        if (!gatt.discoverServices()) fail("Could not list the band's channels")
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
        val heartRate = gatt.getService(HEART_RATE_SERVICE)?.getCharacteristic(HEART_RATE)
        if (status != BluetoothGatt.GATT_SUCCESS || heartRate == null) {
            return fail("The band offers no heart-rate channel", status)
        }
        if (useBandChannels) {
            gatt.getService(BAND_SERVICE)?.let { service ->
                waiting += BAND_CHANNELS.mapNotNull(service::getCharacteristic)
            }
        }
        if (!enable(gatt, heartRate)) fail("Could not turn on heart rate")
    }

    @Suppress("DEPRECATION") // The replacement needs Android 13.
    private fun enable(gatt: BluetoothGatt, channel: BluetoothGattCharacteristic): Boolean {
        val setting = channel.getDescriptor(NOTIFICATION_SETTING) ?: return false
        if (!gatt.setCharacteristicNotification(channel, true)) return false
        val on = if (channel.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return gatt.writeDescriptor(setting, on) == BluetoothStatusCodes.SUCCESS
        }
        setting.value = on
        return gatt.writeDescriptor(setting)
    }

    override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
        if (descriptor.characteristic?.uuid == HEART_RATE && status != BluetoothGatt.GATT_SUCCESS) {
            return fail("The band refused heart rate", status)
        }
        // Android handles one request at a time. A refused extra channel is skipped.
        while (true) {
            val next = waiting.removeFirstOrNull() ?: break
            askedForBandChannels = true
            if (enable(gatt, next)) return
        }
        ready.complete(Unit)
    }

    // Android 13 and later call this version, earlier ones the deprecated version below.
    override fun onCharacteristicChanged(gatt: BluetoothGatt, channel: BluetoothGattCharacteristic, value: ByteArray) {
        incoming.trySend(Notification(shortName(channel), value))
    }

    @Deprecated("Needed before Android 13")
    @Suppress("DEPRECATION")
    override fun onCharacteristicChanged(gatt: BluetoothGatt, channel: BluetoothGattCharacteristic) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            incoming.trySend(Notification(shortName(channel), channel.value.copyOf()))
        }
    }

    private fun shortName(channel: BluetoothGattCharacteristic) =
        channel.uuid.toString().substringBefore('-').removePrefix("0000")

    private val commandChannel get() = gatt?.getService(BAND_SERVICE)?.getCharacteristic(COMMAND_CHANNEL)

    override val canBuzz get() = paired && commandChannel != null

    override suspend fun buzz(pulses: Int): Boolean = oneRequest.withLock {
        if (!greeted) {
            greeted = write(BuzzCommand.hello(++sequence))
            if (!greeted) return false
        }
        write(BuzzCommand.buzz(++sequence, pulses))
    }

    @Suppress("DEPRECATION") // The replacement needs Android 13.
    private suspend fun write(command: ByteArray): Boolean {
        val gatt = gatt ?: return false
        val channel = commandChannel ?: return false
        val reply = CompletableDeferred<Boolean>()
        writeReply = reply
        val withAnswer = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val sent = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(channel, command, withAnswer) == BluetoothStatusCodes.SUCCESS
            } else {
                channel.writeType = withAnswer
                channel.value = command
                gatt.writeCharacteristic(channel)
            }
        } catch (e: SecurityException) {
            false
        }
        return sent && withTimeoutOrNull(5_000) { reply.await() } ?: false
    }

    override fun onCharacteristicWrite(gatt: BluetoothGatt, channel: BluetoothGattCharacteristic, status: Int) {
        writeReply?.complete(status == BluetoothGatt.GATT_SUCCESS)
    }

    override suspend fun batteryPercent(): Int? = oneRequest.withLock {
        val gatt = gatt ?: return null
        val level = gatt.getService(BATTERY_SERVICE)?.getCharacteristic(BATTERY_LEVEL) ?: return null
        val reply = CompletableDeferred<Int?>()
        batteryReply = reply
        if (!gatt.readCharacteristic(level)) return null
        withTimeoutOrNull(5_000) { reply.await() }
    }

    override fun onCharacteristicRead(
        gatt: BluetoothGatt,
        channel: BluetoothGattCharacteristic,
        value: ByteArray,
        status: Int,
    ) = onBattery(value, status)

    @Deprecated("Needed before Android 13")
    @Suppress("DEPRECATION")
    override fun onCharacteristicRead(gatt: BluetoothGatt, channel: BluetoothGattCharacteristic, status: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) onBattery(channel.value ?: ByteArray(0), status)
    }

    private fun onBattery(value: ByteArray, status: Int) {
        val percent = value.firstOrNull()?.toInt()?.takeIf { status == BluetoothGatt.GATT_SUCCESS && it in 0..100 }
        batteryReply?.complete(percent)
    }

    private fun fail(message: String, status: Int = BluetoothGatt.GATT_SUCCESS) {
        ready.completeExceptionally(BandLinkException("$message (status $status)", status in PAIRING_ERRORS))
        batteryReply?.complete(null)
        writeReply?.complete(false)
        incoming.close()
    }

    override fun close() {
        incoming.close()
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (e: SecurityException) {
            // The permission was taken away, and Android has already dropped the connection.
        }
        gatt = null
    }
}
