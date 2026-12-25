package com.dieselheater.core.controller

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DeviceInfo(
    val address: String,
    val name: String,
    val rssi: Int?,
    @SerialName("heater_hint") val heaterHint: Boolean,
)

class TransportException(val kind: Kind, message: String) : Exception(message) {
    enum class Kind { BLUETOOTH_OFF, NOT_FOUND, FAILED }
}

/**
 * Byte pipe to a heater: the real Bluetooth transport and the demo SimTransport.
 *
 * Cancellation contract (the controller relies on it):
 * - A [connect] that is cancelled or fails must release the link (no GATT connection left open)
 *   and stop calling that attempt's callbacks.
 * - [disconnect] is safe to call at any time: before, during or after a connect, after a failed or
 *   cancelled one, and more than once. The controller calls it after every failed, timed-out or
 *   cancelled attempt, and after a handshake that fails once connected.
 * - Callbacks may come from any thread. The controller filters them per connect attempt, so a late
 *   callback from an earlier attempt is ignored.
 */
interface Transport {
    val mac: String?

    /** Service uuids found by the last [connect] (lower-case, 128-bit); empty if the transport doesn't report them. */
    val services: Set<String> get() = emptySet()

    /** Characteristics grouped by owning service uuid (lower-case); empty if the transport doesn't report them. */
    val serviceChars: Map<String, Set<String>> get() = emptyMap()

    /** Why the platform last reported the link down (e.g. "status 8"), for the diagnostics log; null if unknown. */
    val lastDisconnectReason: String? get() = null
    /** The maker data the heater advertises, as upper-case hex (some name their model there); "" if not seen. */
    val advert: String get() = ""

    suspend fun scan(timeoutS: Double): List<DeviceInfo>

    /**
     * Connects and returns the discovered characteristics (uuid -> properties). [background]: an
     * automatic reconnect that may wait for the heater to come back into range (Android auto-connect);
     * the controller cancels and re-issues it after 60 s.
     */
    suspend fun connect(
        address: String,
        onFrame: (ByteArray) -> Unit,
        onDisconnect: () -> Unit,
        background: Boolean = false,
    ): Map<String, Set<String>>

    suspend fun startNotify(uuid: String)
    suspend fun write(uuid: String, data: ByteArray)
    suspend fun disconnect()
}
