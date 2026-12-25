package com.dieselheater.app.ble

import android.content.Context
import android.util.Log
import com.dieselheater.core.controller.DeviceInfo
import com.dieselheater.core.controller.Transport
import com.dieselheater.core.controller.TransportException
import com.dieselheater.core.controller.TransportException.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

/** One advertising device as the platform scanner reports it. */
data class ScanHit(val address: String, val name: String?, val rssi: Int?, val serviceUuids: Set<String>, val advert: String = "")

/** Maker data (by company number) as it goes over the air, in hex. */
fun advertHex(makerData: Map<Int, ByteArray>): String = makerData.toSortedMap().entries.joinToString("") { (id, data) ->
    (byteArrayOf(id.toByte(), (id shr 8).toByte()) + data).joinToString("") { "%02X".format(it) }
}

/** Platform scan, kept behind an interface so the transport is testable on the JVM. */
interface BleScanner {
    /** Scans for [timeoutMs]; throws `TransportException` (BLUETOOTH_OFF / FAILED on missing permission). */
    suspend fun scan(timeoutMs: Long): List<ScanHit>
}

val NAME_HINTS = listOf(
    "byd", "bac", "hc-", "heater", "air heater", "airheater", "cronus", "boygu", "heatgenie",
    "nk", "nordkapp", "sunster", "diesel", "hcalory", "vevor", "mudiro", "warm drive", "booyood",
    "s-a2", "tb10",
)
val SERVICE_HINTS = setOf(
    "0000ffe0-0000-1000-8000-00805f9b34fb",
    "0000fff0-0000-1000-8000-00805f9b34fb",
    "0000181a-0000-1000-8000-00805f9b34fb",
    "0000bd39-0000-1000-8000-00805f9b34fb",
)

private const val CONNECT_TIMEOUT_MS = 20_000L
private const val RETRY_DELAY_MS = 600L
private const val REQUESTED_MTU = 517
private val ENABLE_NOTIFICATION = byteArrayOf(0x01, 0x00)
private val ENABLE_INDICATION = byteArrayOf(0x02, 0x00)

/**
 * [Transport] over `BluetoothGatt`. All platform access sits behind [GattPort] / [BleScanner].
 * Frames are delivered exactly as the notifications arrive; reassembly is the controller's job.
 */
class AndroidBleTransport internal constructor(
    private val scanner: BleScanner,
    private val portFactory: (address: String) -> GattPort,
    private val log: (String) -> Unit,
) : Transport {

    constructor(context: Context, portFactory: (address: String) -> GattPort) :
        this(AndroidBleScanner(context), portFactory, { Log.d("AndroidBleTransport", it) })

    private class LinkFailed(val status: Int) : Exception("link failed, status $status")

    private val lock = Any()
    private var session: Session? = null
    private var closing: Session? = null            // the link let go last: a new one waits until it is really gone

    @Volatile
    override var mac: String? = null
        private set

    @Volatile
    override var services: Set<String> = emptySet()
        private set

    @Volatile
    override var serviceChars: Map<String, Set<String>> = emptyMap()
        private set

    @Volatile
    override var lastDisconnectReason: String? = null
        private set

    private val adverts = java.util.concurrent.ConcurrentHashMap<String, String>()     // from the scans so far, by address

    @Volatile
    override var advert: String = ""
        private set

    override suspend fun scan(timeoutS: Double): List<DeviceInfo> {
        val hits = scanner.scan((timeoutS * 1000).toLong())
        hits.filter { it.advert.isNotEmpty() }.forEach { adverts[it.address] = it.advert }
        val byAddress = LinkedHashMap<String, ScanHit>()
        for (h in hits) byAddress[h.address] = h
        return byAddress.values.map { h ->
            val name = h.name.orEmpty()
            val hint = NAME_HINTS.any { name.lowercase().startsWith(it) } ||
                h.serviceUuids.any { it.lowercase() in SERVICE_HINTS }
            DeviceInfo(h.address, name.ifEmpty { "Unnamed device" }, h.rssi, hint)
        }.sortedWith(compareBy<DeviceInfo>({ !it.heaterHint }, { -(it.rssi ?: -999) }))
    }

    override suspend fun connect(
        address: String,
        onFrame: (ByteArray) -> Unit,
        onDisconnect: () -> Unit,
        background: Boolean,
    ): Map<String, Set<String>> {
        disconnect()
        // Router coroutines inherit the caller's dispatcher but not its Job, so they outlive connect().
        val ctx = currentCoroutineContext().minusKey(Job)
        val s = Session(address, onFrame, onDisconnect, CoroutineScope(ctx + SupervisorJob()))
        synchronized(lock) { session = s }
        lastDisconnectReason = null
        try {
            s.establish(background)
            s.ensureAlive()
            s.ready = true
            mac = address
            advert = adverts[address].orEmpty()
            services = s.serviceIds.toSet()
            serviceChars = s.serviceChars.mapValues { it.value.toSet() }
            return s.props.toMap()
        } catch (t: Throwable) {
            s.close()
            synchronized(lock) {
                if (session === s) session = null
                closing = s
            }
            throw t
        }
    }

    override suspend fun startNotify(uuid: String) {
        val s = readySession()
        val props = s.props[uuid.lowercase()] ?: throw failed("Unknown characteristic $uuid")
        val value = when {
            "notify" in props -> ENABLE_NOTIFICATION
            "indicate" in props -> ENABLE_INDICATION
            else -> throw failed("Characteristic $uuid cannot notify")
        }
        s.queue().writeDescriptor(uuid.lowercase(), value)
    }

    override suspend fun write(uuid: String, data: ByteArray) {
        val s = readySession()
        val key = uuid.lowercase()
        val props = s.props[key] ?: throw failed("Unknown characteristic $uuid")
        val withResponse = "write-without-response" !in props
        val maxPayload = (s.mtu - 3).coerceAtLeast(20)
        if (data.size <= maxPayload) {
            s.queue().write(key, data.copyOf(), withResponse)
            return
        }
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + maxPayload, data.size)
            s.queue().write(key, data.copyOfRange(offset, end), withResponse)
            offset = end
        }
    }

    override suspend fun disconnect() {
        val s = synchronized(lock) {
            session?.let { closing = it }
            session = null
            closing
        } ?: return
        s.close()
        s.awaitClosed()
        synchronized(lock) { if (closing === s) closing = null }
    }

    private fun readySession(): Session {
        val s = synchronized(lock) { session }
        if (s == null || !s.ready || s.closed.get() || s.remoteGone) throw failed("Not connected")
        return s
    }

    private fun failed(msg: String) = TransportException(Kind.FAILED, msg)

    /** State of one connect attempt (and the connection it yields). */
    private inner class Session(
        val address: String,
        val onFrame: (ByteArray) -> Unit,
        val onDisconnect: () -> Unit,
        val scope: CoroutineScope,
    ) {
        val closed = AtomicBoolean(false)
        private val disconnectFired = AtomicBoolean(false)
        val props = LinkedHashMap<String, Set<String>>()
        val serviceIds = LinkedHashSet<String>()
        val serviceChars = LinkedHashMap<String, MutableSet<String>>()

        @Volatile var ready = false
        @Volatile var remoteGone = false
        @Volatile var mtu: Int = 23
        @Volatile private var link: Link? = null

        fun queue(): GattQueue = link?.queue ?: throw failed("Not connected")

        fun ensureOpen() {
            if (closed.get()) throw failed("Disconnected during connect")
        }

        fun ensureAlive() {
            if (closed.get() || remoteGone) throw failed("Disconnected during connect")
        }

        suspend fun establish(background: Boolean) {
            try {
                if (background) {
                    openLink(autoConnect = true, timeoutMs = null)
                } else {
                    try {
                        openLink(autoConnect = false, timeoutMs = CONNECT_TIMEOUT_MS)
                    } catch (e: LinkFailed) {
                        if (e.status != GATT_ERROR_133) throw e
                        log("Connect failed with status 133, retrying once")
                        delay(RETRY_DELAY_MS)
                        ensureOpen()
                        openLink(autoConnect = false, timeoutMs = CONNECT_TIMEOUT_MS)
                    }
                }
            } catch (e: LinkFailed) {
                throw failed("Connection failed (status ${e.status})")
            }
            val q = queue()
            for (c in q.discoverServices()) {
                val key = c.uuid.lowercase()
                if (key !in props) props[key] = c.props // first occurrence wins
                c.service?.lowercase()?.let { svc ->
                    serviceIds += svc
                    serviceChars.getOrPut(svc) { LinkedHashSet() }.add(key)
                }
            }
            try {
                val negotiated = q.requestMtu(REQUESTED_MTU)
                mtu = negotiated
                log("MTU negotiated: $negotiated")
            } catch (e: CancellationException) {
                throw e
            } catch (e: TransportException) {
                log("MTU request failed (${e.message}); continuing with the default")
            }
            ensureAlive()
        }

        private suspend fun openLink(autoConnect: Boolean, timeoutMs: Long?) {
            link?.release()
            remoteGone = false // the previous link is replaced, its drop no longer matters
            ensureOpen()
            val l = Link(portFactory(address))
            link = l
            if (closed.get()) { // closed while the port was being created
                l.release()
                throw failed("Disconnected during connect")
            }
            if (!l.port.connect(autoConnect)) throw failed("Could not start connecting")
            if (timeoutMs == null) {
                l.connected.await()
            } else {
                withTimeoutOrNull(timeoutMs) { l.connected.await() }
                    ?: throw failed("Connection timed out")
            }
        }

        fun close() {
            closed.set(true)
            val gone = failed("Disconnected")
            link?.let {
                it.queue.abort(gone)
                it.connected.completeExceptionally(gone)
                it.release()
            }
            scope.coroutineContext[Job]?.cancel()
        }

        /** The heater accepts one phone at a time: connecting again before it has let go fails or half works. */
        suspend fun awaitClosed() {
            link?.port?.awaitClosed()
        }

        private fun fireDisconnect() {
            if (ready && !closed.get() && disconnectFired.compareAndSet(false, true)) onDisconnect()
        }

        /** One GATT client and the coroutine turning its events into queue completions / callbacks. */
        inner class Link(val port: GattPort) {
            val queue = GattQueue(port, onStall = { lost("a write got no answer") })
            val connected = CompletableDeferred<Unit>()
            private val released = AtomicBoolean(false)
            private val router: Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                port.events.collect { e ->
                    when (e) {
                        GattEvent.Connected -> connected.complete(Unit)
                        is GattEvent.Disconnected -> {
                            connected.completeExceptionally(LinkFailed(e.status))
                            queue.abort(failed("Disconnected (status ${e.status})"))
                            lost("status ${e.status}")
                        }
                        is GattEvent.Notification ->
                            if (this@Link === link && !closed.get()) onFrame(e.bytes)
                        else -> queue.onEvent(e)
                    }
                }
            }

            private fun lost(why: String) {
                val current = this === link
                if (current) {
                    remoteGone = true
                    lastDisconnectReason = why
                }
                release()
                if (current) fireDisconnect()
            }

            fun release() {
                if (released.compareAndSet(false, true)) {
                    try {
                        port.close()
                    } catch (_: Exception) {
                    }
                    router.cancel()
                }
            }
        }
    }
}
