package com.dieselheater.app.ble

import com.dieselheater.core.controller.TransportException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

const val GATT_OP_TIMEOUT_MS = 5_000L

/** Reading a heater's services takes many round trips on a weak link. */
const val GATT_DISCOVERY_TIMEOUT_MS = 20_000L

/** A start the stack refused (busy, or its own queue not drained yet) is retried this many times, this far apart. */
const val WRITE_START_RETRIES = 3
const val WRITE_RETRY_DELAY_MS = 150L

/**
 * Serialises GATT operations: at most one in flight, each awaiting its matching event (5 s timeout).
 * Events are fed in by the owner through [onEvent]; a link loss is signalled with [abort]. A cancelled caller does
 * not free the queue early: the next operation waits for the outstanding one's event (or its timeout).
 * Android refuses everything after an operation that never finished, so such a timeout ends the queue and
 * [onStall] tells the owner that the link is dead.
 */
class GattQueue(
    private val port: GattPort,
    private val timeoutMs: Long = GATT_OP_TIMEOUT_MS,
    private val onStall: () -> Unit = {},
) {
    private class Pending(val accepts: (GattEvent) -> Boolean) {
        val result = CompletableDeferred<GattEvent>()
    }

    private val mutex = Mutex()
    private val lock = Any()
    private var pending: Pending? = null
    private var aborted: Throwable? = null

    suspend fun discoverServices(): List<GattChar> {
        val e = run("Service discovery", { it is GattEvent.ServicesDiscovered }, GATT_DISCOVERY_TIMEOUT_MS) { port.discoverServices() }
            as GattEvent.ServicesDiscovered
        check(e.status, "Service discovery")
        return e.chars
    }

    /** Returns the negotiated MTU. */
    suspend fun requestMtu(mtu: Int): Int {
        val e = run("MTU request", { it is GattEvent.MtuChanged }, stallIsFatal = false) { port.requestMtu(mtu) } as GattEvent.MtuChanged
        check(e.status, "MTU request")
        return e.mtu
    }

    suspend fun writeDescriptor(uuid: String, value: ByteArray) {
        val e = run("Descriptor write", { it is GattEvent.DescriptorDone }) { port.writeDescriptor(uuid, value) }
            as GattEvent.DescriptorDone
        check(e.status, "Descriptor write")
    }

    suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean) {
        val e = run("Characteristic write", { it is GattEvent.WriteDone }) { port.write(uuid, data, withResponse) }
            as GattEvent.WriteDone
        check(e.status, "Characteristic write")
    }

    /** Feed a port event; completes the in-flight operation if it is the one it awaits. */
    fun onEvent(event: GattEvent) {
        synchronized(lock) {
            val p = pending
            if (p != null && p.accepts(event)) p.result.complete(event)
        }
    }

    /** Fail the in-flight operation and every later one (link lost or closed). */
    fun abort(cause: Throwable) {
        synchronized(lock) {
            if (aborted == null) aborted = cause
            pending?.result?.completeExceptionally(cause)
        }
    }

    private fun check(status: Int, what: String) {
        if (status != GATT_SUCCESS) throw TransportException(TransportException.Kind.FAILED, "$what failed (status $status)")
    }

    /** A fresh wait for each try, so an event left over from an earlier operation can't answer this one. */
    private fun arm(accepts: (GattEvent) -> Boolean): Pending = synchronized(lock) {
        aborted?.let { throw it }
        Pending(accepts).also { pending = it }
    }

    private suspend fun run(
        name: String, accepts: (GattEvent) -> Boolean, limitMs: Long = timeoutMs, stallIsFatal: Boolean = true,
        start: () -> Boolean,
    ): GattEvent =
        mutex.withLock {
            var p = arm(accepts)
            try {
                var refused = 0
                while (!start()) {
                    // Refused means nothing went out, so trying again cannot duplicate a command. Android answers
                    // "busy" while its own write is still draining; a link that is really gone aborts the queue.
                    synchronized(lock) {
                        aborted?.let { throw it }
                        pending = null
                    }
                    if (++refused > WRITE_START_RETRIES) {
                        throw TransportException(TransportException.Kind.FAILED, "$name could not be started")
                    }
                    delay(WRITE_RETRY_DELAY_MS)
                    p = arm(accepts)
                }
                // The operation is on the wire. Even if the caller is cancelled (an emergency stop cancels the
                // command in flight), the queue stays busy until its event arrives or the timeout passes: Android
                // refuses a new operation while one is outstanding (ERROR_GATT_WRITE_REQUEST_BUSY).
                withContext(NonCancellable) { withTimeoutOrNull(limitMs) { p.result.await() } } ?: run {
                    val e = TransportException(TransportException.Kind.FAILED, "$name timed out")
                    if (stallIsFatal) {
                        abort(e)
                        onStall()
                    }
                    throw e
                }
            } finally {
                synchronized(lock) { if (pending === p) pending = null }
            }
        }
}
