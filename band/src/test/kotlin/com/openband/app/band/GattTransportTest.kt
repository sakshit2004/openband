package com.openband.app.band

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.os.Build
import java.util.UUID
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

private fun uuid(id: String) = UUID.fromString("0000$id-0000-1000-8000-00805f9b34fb")

/** Plays the band's part of the Android Bluetooth conversation. */
@Suppress("DEPRECATION") // Android before 13 only has the older calls.
@RunWith(RobolectricTestRunner::class)
class GattTransportTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val address = "C0:00:00:00:00:01"
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    private val transport = GattTransport(app, SavedBand(address, BluetoothDevice.ADDRESS_TYPE_RANDOM, "Test"))

    private val setting = BluetoothGattDescriptor(uuid("2902"), BluetoothGattDescriptor.PERMISSION_WRITE)
    private val heartRate = BluetoothGattCharacteristic(uuid("2a37"), BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0)
        .apply { addDescriptor(setting) }
    private val service = BluetoothGattService(uuid("180d"), BluetoothGattService.SERVICE_TYPE_PRIMARY)
        .apply { addCharacteristic(heartRate) }

    @Before fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setEnabled(true)
    }

    /** Connects to a band that gives [answer] when asked for heart rate. */
    private fun connect(answer: Int, block: suspend (BluetoothGatt, Result<BandConnection>) -> Unit) = runBlocking {
        val result = async(start = CoroutineStart.UNDISPATCHED) { runCatching { transport.connect(false) } }
        val gatt = shadowOf(device()).bluetoothGatts.single()
        val callback = shadowOf(gatt).gattCallback
        shadowOf(gatt).addDiscoverableService(service)
        shadowOf(gatt).allowCharacteristicNotification(heartRate)
        // Robolectric plays a band that accepts everything, so a refusal has to be delivered first.
        if (answer != BluetoothGatt.GATT_SUCCESS) callback.onDescriptorWrite(gatt, setting, answer)
        callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        withTimeout(5_000) { block(gatt, result.await()) }
    }

    @Test fun `passes on heart rate until the band disconnects`() = connect(BluetoothGatt.GATT_SUCCESS) { gatt, result ->
        val connection = result.getOrThrow()
        assertArrayEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE, setting.value)
        val callback = shadowOf(gatt).gattCallback
        if (Build.VERSION.SDK_INT >= 33) {
            callback.onCharacteristicChanged(gatt, heartRate, byteArrayOf(0, 60))
        } else {
            heartRate.value = byteArrayOf(0, 60)
            callback.onCharacteristicChanged(gatt, heartRate)
        }
        val packet = connection.packets.receive()
        assertEquals("2a37", packet.channel)
        assertArrayEquals(byteArrayOf(0, 60), packet.bytes)
        assertEquals(null, connection.batteryPercent())
        callback.onConnectionStateChange(gatt, 8, BluetoothProfile.STATE_DISCONNECTED)
        assertTrue(connection.packets.receiveCatching().isClosed)
        connection.close()
        assertTrue(shadowOf(gatt).isClosed)
    }

    private fun bandChannel(id: Int) = BluetoothGattCharacteristic(
        UUID.fromString("fd4b000$id-cce1-4033-93ce-002d5875f58a"),
        BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_WRITE,
        BluetoothGattCharacteristic.PERMISSION_WRITE,
    ).apply { addDescriptor(BluetoothGattDescriptor(uuid("2902"), BluetoothGattDescriptor.PERMISSION_WRITE)) }

    private fun device() = if (Build.VERSION.SDK_INT >= 33) {
        adapter.getRemoteLeDevice(address, BluetoothDevice.ADDRESS_TYPE_RANDOM)
    } else {
        adapter.getRemoteDevice(address)
    }

    @Test fun `a paired band's own channels are turned on too, except the command channel`() = runBlocking {
        val channels = (2..7).map(::bandChannel)
        val bandService = BluetoothGattService(
            UUID.fromString("fd4b0001-cce1-4033-93ce-002d5875f58a"),
            BluetoothGattService.SERVICE_TYPE_PRIMARY,
        ).apply { channels.forEach(::addCharacteristic) }
        shadowOf(device()).setBondState(BluetoothDevice.BOND_BONDED)

        val result = async(start = CoroutineStart.UNDISPATCHED) { transport.connect(false) }
        val gatt = shadowOf(device()).bluetoothGatts.single()
        val callback = shadowOf(gatt).gattCallback
        listOf(service, bandService).forEach(shadowOf(gatt)::addDiscoverableService)
        (channels + heartRate).forEach(shadowOf(gatt)::allowCharacteristicNotification)
        callback.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED)
        callback.onMtuChanged(gatt, 247, BluetoothGatt.GATT_SUCCESS)

        val connection = withTimeout(5_000) { result.await() }
        val on = channels.filter { it.descriptors.single().value != null }.map { it.uuid.toString().take(8) }
        assertEquals(listOf("fd4b0003", "fd4b0004", "fd4b0005", "fd4b0007"), on)
        if (Build.VERSION.SDK_INT >= 33) {
            callback.onCharacteristicChanged(gatt, channels[2], byteArrayOf(1))
        } else {
            channels[2].value = byteArrayOf(1)
            callback.onCharacteristicChanged(gatt, channels[2])
        }
        assertEquals("fd4b0004", connection.packets.receive().channel)
        assertEquals("recording sends no commands", null, channels[0].value)
        assertTrue(connection.canBuzz)
        assertTrue(connection.buzz(1))
        assertArrayEquals("the greeting goes first", BuzzCommand.buzz(sequence = 2, pulses = 1), channels[0].value)
        assertTrue(connection.buzz(1))
        assertArrayEquals("and only once", BuzzCommand.buzz(sequence = 3, pulses = 1), channels[0].value)
        connection.close()
    }

    @Test fun `asks for pairing when the band insists, and lets go of the connection`() =
        connect(BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION) { gatt, result ->
            assertTrue((result.exceptionOrNull() as BandLinkException).needsPairing)
            assertTrue(shadowOf(gatt).isClosed)
        }
}
