package com.dieselheater.app.ble

import kotlinx.coroutines.flow.Flow

/** One discovered characteristic: lower-case 128-bit uuid and its properties (bleak-style names). */
data class GattChar(val uuid: String, val props: Set<String>, val service: String? = null)

/** Events a [GattPort] reports, in the order the stack delivers them. */
sealed interface GattEvent {
    data object Connected : GattEvent
    data class Disconnected(val status: Int) : GattEvent
    data class ServicesDiscovered(val chars: List<GattChar>, val status: Int = 0) : GattEvent
    data class MtuChanged(val mtu: Int, val status: Int = 0) : GattEvent
    data class WriteDone(val status: Int) : GattEvent
    data class DescriptorDone(val status: Int) : GattEvent
    class Notification(val uuid: String, val bytes: ByteArray) : GattEvent
}

const val GATT_SUCCESS = 0
const val GATT_ERROR_133 = 133

/**
 * Thin wrapper over one `BluetoothGatt` plus its callback. Every operation only *starts* the
 * request and returns whether the stack accepted it; the outcome arrives on [events]. A port is
 * single-use: after [close] it never connects again. [events] is buffered, so nothing emitted
 * before a collector attaches is lost.
 *
 * Port methods may throw `TransportException` (Bluetooth off, permission missing).
 */
interface GattPort {
    val events: Flow<GattEvent>
    fun connect(autoConnect: Boolean): Boolean
    fun discoverServices(): Boolean
    fun requestMtu(mtu: Int): Boolean

    /** Enable notifications on [uuid]: local registration plus a write of [value] to its CCCD. */
    fun writeDescriptor(uuid: String, value: ByteArray): Boolean
    fun write(uuid: String, data: ByteArray, withResponse: Boolean): Boolean

    /** Disconnect and release the GATT client. Idempotent, never throws, safe at any time. */
    fun close()

    /** After [close]: returns once the heater has been let go, or after a second or so. Never throws. */
    suspend fun awaitClosed() {}
}
