package com.dieselheater.app.ble

import android.Manifest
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
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.dieselheater.core.controller.TransportException
import com.dieselheater.core.controller.TransportException.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal const val PERMISSION_MESSAGE = "Bluetooth permission not granted"

internal fun Context.hasPermission(permission: String): Boolean =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

internal fun Context.bluetoothAdapter(): BluetoothAdapter? =
    getSystemService(BluetoothManager::class.java)?.adapter

private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

/**
 * The only class that touches `BluetoothGatt`. Callbacks arrive on binder threads and are turned
 * into [GattEvent]s on an unbounded channel without blocking. Not unit-tested on the JVM (thin);
 * covered by the emulator and on-phone runs.
 */
@SuppressLint("MissingPermission") // checked explicitly in guard(); SecurityException is mapped too
class AndroidGattPort(private val context: Context, private val address: String) : GattPort {
    private val channel = Channel<GattEvent>(Channel.UNLIMITED)
    override val events: Flow<GattEvent> = channel.receiveAsFlow()

    private val lock = Any()
    private var gatt: BluetoothGatt? = null
    private var closed = false
    private var linked = false                      // the platform reported a connection that hasn't ended yet
    private val gone = CompletableDeferred<Unit>()
    private val chars = HashMap<String, BluetoothGattCharacteristic>()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            val leaving = synchronized(lock) {
                linked = newState == BluetoothProfile.STATE_CONNECTED
                closed
            }
            if (leaving && newState == BluetoothProfile.STATE_DISCONNECTED) letGo(g)
            if (newState == BluetoothProfile.STATE_CONNECTED && status == GATT_SUCCESS) {
                channel.trySend(GattEvent.Connected)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != GATT_SUCCESS) {
                channel.trySend(GattEvent.Disconnected(status))
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val out = ArrayList<GattChar>()
            if (status == GATT_SUCCESS) {
                synchronized(lock) {
                    chars.clear()
                    for (service in g.services) for (c in service.characteristics) {
                        val key = c.uuid.toString().lowercase()
                        if (key !in chars) { // first occurrence wins
                            chars[key] = c
                            out += GattChar(key, propsOf(c.properties), service.uuid.toString().lowercase())
                        }
                    }
                }
            }
            channel.trySend(GattEvent.ServicesDiscovered(out, status))
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            channel.trySend(GattEvent.MtuChanged(mtu, status))
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            channel.trySend(GattEvent.WriteDone(status))
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            channel.trySend(GattEvent.DescriptorDone(status))
        }

        // API 33+
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            channel.trySend(GattEvent.Notification(c.uuid.toString().lowercase(), value))
        }

        // API 31-32 (on 33+ the platform calls the overload above instead)
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                val copy = synchronized(lock) { (c.value ?: ByteArray(0)).copyOf() }
                channel.trySend(GattEvent.Notification(c.uuid.toString().lowercase(), copy))
            }
        }
    }

    override fun connect(autoConnect: Boolean): Boolean = guard {
        val adapter = context.bluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) throw TransportException(Kind.BLUETOOTH_OFF, "Bluetooth is off")
        val device = try {
            adapter.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            throw TransportException(Kind.FAILED, "Invalid Bluetooth address")
        }
        synchronized(lock) {
            if (closed || gatt != null) return@guard false
            gatt = device.connectGatt(context, autoConnect, callback, BluetoothDevice.TRANSPORT_LE)
            gatt != null
        }
    }

    override fun discoverServices(): Boolean = guard { current()?.discoverServices() ?: false }

    override fun requestMtu(mtu: Int): Boolean = guard { current()?.requestMtu(mtu) ?: false }

    override fun writeDescriptor(uuid: String, value: ByteArray): Boolean = guard {
        val g = current() ?: return@guard false
        val c = characteristic(uuid) ?: return@guard false
        if (!g.setCharacteristicNotification(c, true)) return@guard false
        val d = c.getDescriptor(CCCD) ?: return@guard false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(d, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                d.value = value
                g.writeDescriptor(d)
            }
        }
    }

    override fun write(uuid: String, data: ByteArray, withResponse: Boolean): Boolean = guard {
        val g = current() ?: return@guard false
        val c = characteristic(uuid) ?: return@guard false
        val type = if (withResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(c, data, type) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            synchronized(lock) {
                c.writeType = type
                c.value = data
                g.writeCharacteristic(c)
            }
        }
    }

    override fun close() {
        val (g, wait) = synchronized(lock) {
            closed = true
            gatt.also { gatt = null } to linked
        }
        if (g == null) {
            gone.complete(Unit)
        } else {
            try {
                g.disconnect()
            } catch (_: Exception) {
            }
            // Closing at once can leave the radio link up for seconds, and the heater then refuses the next
            // connection: wait for the platform to say it has ended, within reason.
            if (wait) Handler(Looper.getMainLooper()).postDelayed({ letGo(g) }, CLOSE_WAIT_MS) else letGo(g)
        }
        channel.close()
    }

    override suspend fun awaitClosed() {
        withTimeoutOrNull(CLOSE_WAIT_MS + 500) { gone.await() }
    }

    private fun letGo(g: BluetoothGatt) {
        if (gone.isCompleted) return
        try {
            g.close()
        } catch (_: Exception) {
        }
        gone.complete(Unit)
    }

    private fun current(): BluetoothGatt? = synchronized(lock) { gatt }

    private fun characteristic(uuid: String): BluetoothGattCharacteristic? =
        synchronized(lock) { chars[uuid.lowercase()] }

    private inline fun guard(block: () -> Boolean): Boolean {
        if (!context.hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            throw TransportException(Kind.FAILED, PERMISSION_MESSAGE)
        }
        return try {
            block()
        } catch (e: SecurityException) {
            throw TransportException(Kind.FAILED, PERMISSION_MESSAGE)
        }
    }

    private fun propsOf(p: Int): Set<String> = buildSet {
        if (p and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("read")
        if (p and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) add("write")
        if (p and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) add("write-without-response")
        if (p and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("notify")
        if (p and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("indicate")
    }

    companion object {
        private const val CLOSE_WAIT_MS = 1_000L

        /** Factory for [AndroidBleTransport]: one fresh port per address / connect attempt. */
        fun factory(context: Context): (String) -> GattPort {
            val app = context.applicationContext
            return { address -> AndroidGattPort(app, address) }
        }
    }
}
