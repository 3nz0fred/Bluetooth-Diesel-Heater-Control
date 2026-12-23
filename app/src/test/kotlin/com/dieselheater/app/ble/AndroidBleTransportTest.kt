package com.dieselheater.app.ble

import com.dieselheater.core.controller.TransportException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidBleTransportTest {
    private val addr = "AA:BB:CC:DD:EE:FF"

    private class FakeScanner(var hits: List<ScanHit> = emptyList(), var error: TransportException? = null) : BleScanner {
        var lastTimeoutMs = -1L
        override suspend fun scan(timeoutMs: Long): List<ScanHit> {
            lastTimeoutMs = timeoutMs
            error?.let { throw it }
            return hits
        }
    }

    private fun transport(
        vararg ports: FakeGattPort,
        scanner: FakeScanner = FakeScanner(),
        log: MutableList<String> = mutableListOf(),
    ): AndroidBleTransport {
        val queue = ArrayDeque(ports.toList())
        return AndroidBleTransport(scanner, { queue.removeFirst() }, { log += it })
    }

    private suspend fun failureOf(block: suspend () -> Unit): TransportException =
        runCatching { block() }.exceptionOrNull() as? TransportException ?: error("expected TransportException")

    @Test
    fun mtu_requested_before_notify() = runTest {
        val port = FakeGattPort()
        val t = transport(port)
        val props = t.connect(addr, {}, {})
        t.startNotify(CHAR_A)
        assertEquals(
            listOf("connect(false)", "discover", "mtu(517)", "descriptor($CHAR_A,1,0)"),
            port.calls,
        )
        assertEquals(setOf("read", "write", "notify"), props[CHAR_A])
        assertEquals(addr, t.mac)
        t.disconnect()
    }

    @Test
    fun mtu_failure_is_not_fatal() = runTest {
        val log = mutableListOf<String>()
        // MTU request refused to start.
        val refused = FakeGattPort(mtuStarts = false)
        val t1 = transport(refused, log = log)
        assertEquals(2, t1.connect(addr, {}, {}).size)
        // MTU event never arrives: 5 s op timeout, then continue.
        val silent = FakeGattPort(autoMtu = false)
        val t2 = transport(silent, log = log)
        val job = async { t2.connect(addr, {}, {}) }
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(2, job.await().size)
        assertTrue(log.any { it.contains("MTU", ignoreCase = true) })
        t1.disconnect()
        t2.disconnect()
    }

    @Test
    fun status_133_retries_once_then_fails() = runTest {
        val p1 = FakeGattPort(connectReply = GattEvent.Disconnected(133))
        val p2 = FakeGattPort(connectReply = GattEvent.Disconnected(133))
        val t = transport(p1, p2)
        val result = async { runCatching { t.connect(addr, {}, {}) } }
        runCurrent()
        assertEquals(1, p1.closeCount)
        assertTrue(p2.calls.isEmpty())
        advanceTimeBy(599)
        runCurrent()
        assertTrue(p2.calls.isEmpty())
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("connect(false)"), p2.calls)
        val e = result.await().exceptionOrNull() as TransportException
        assertEquals(TransportException.Kind.FAILED, e.kind)
        assertEquals(1, p2.closeCount)
    }

    @Test
    fun status_133_retry_can_succeed() = runTest {
        val p1 = FakeGattPort(connectReply = GattEvent.Disconnected(133))
        val p2 = FakeGattPort()
        val t = transport(p1, p2)
        val props = t.connect(addr, {}, {})
        assertEquals(2, props.size)
        assertEquals(1, p1.closeCount)
        assertEquals(0, p2.closeCount)
        t.disconnect()
        assertEquals(1, p2.closeCount)
    }

    @Test
    fun other_failure_status_is_not_retried() = runTest {
        val p1 = FakeGattPort(connectReply = GattEvent.Disconnected(8))
        val p2 = FakeGattPort()
        val t = transport(p1, p2)
        val e = failureOf { t.connect(addr, {}, {}) }
        assertEquals(TransportException.Kind.FAILED, e.kind)
        assertTrue(p2.calls.isEmpty())
        assertEquals(1, p1.closeCount)
    }

    @Test
    fun a_write_android_never_finishes_drops_the_link() = runTest {
        val port = FakeGattPort(autoWrite = false)
        val t = transport(port)
        var lost = 0
        t.connect(addr, {}, { lost++ })
        val w = async { runCatching { t.write(CHAR_A, byteArrayOf(1)) } }
        advanceTimeBy(5_001)
        runCurrent()
        assertTrue(w.await().isFailure)
        assertEquals(1, lost)
        assertEquals(1, port.closeCount)
        assertEquals("a write got no answer", t.lastDisconnectReason)
    }

    @Test
    fun an_old_disconnect_reason_does_not_outlive_a_new_link() = runTest {
        val p1 = FakeGattPort()
        val t = transport(p1, FakeGattPort())
        t.connect(addr, {}, {})
        p1.emit(GattEvent.Disconnected(8))
        runCurrent()
        t.connect(addr, {}, {})
        assertNull(t.lastDisconnectReason)
        t.disconnect()
    }

    @Test
    fun the_platform_disconnect_status_is_kept_for_the_diagnostics_log() = runTest {
        val port = FakeGattPort()
        val t = transport(port)
        var lost = 0
        t.connect(addr, {}, { lost++ })
        assertNull(t.lastDisconnectReason)
        port.emit(GattEvent.Disconnected(8))
        runCurrent()
        assertEquals(1, lost)
        assertEquals("status 8", t.lastDisconnectReason)
        t.disconnect()
    }

    @Test
    fun direct_connect_times_out_after_20_s() = runTest {
        val port = FakeGattPort(connectReply = null)
        val t = transport(port)
        val result = async { runCatching { t.connect(addr, {}, {}) } }
        advanceTimeBy(19_999)
        runCurrent()
        assertFalse(result.isCompleted)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(TransportException.Kind.FAILED, (result.await().exceptionOrNull() as TransportException).kind)
        assertEquals(1, port.closeCount)
    }

    @Test
    fun background_connect_uses_auto_connect() = runTest {
        val port = FakeGattPort(connectReply = null)
        val t = transport(port)
        val result = async { runCatching { t.connect(addr, {}, {}, background = true) } }
        runCurrent()
        assertEquals(listOf("connect(true)"), port.calls)
        // No own timeout: still waiting well past the direct 20 s limit.
        advanceTimeBy(120_000)
        runCurrent()
        assertFalse(result.isCompleted)
        port.emit(GattEvent.Connected)
        runCurrent()
        assertTrue(result.await().isSuccess)
        t.disconnect()
    }

    @Test
    fun cancelled_connect_returns_promptly_and_closes() = runTest {
        val port = FakeGattPort(connectReply = null)
        val t = transport(port)
        val job = launch { t.connect(addr, {}, {}, background = true) }
        runCurrent()
        job.cancel()
        runCurrent()
        assertTrue(job.isCancelled)
        assertEquals(1, port.closeCount)
        t.disconnect() // safe afterwards, no second close of the same port
        assertEquals(1, port.closeCount)
    }

    @Test
    fun disconnect_during_connect_fails_connect_and_closes() = runTest {
        val port = FakeGattPort(connectReply = null)
        val t = transport(port)
        val result = async { runCatching { t.connect(addr, {}, {}, background = true) } }
        runCurrent()
        t.disconnect()
        runCurrent()
        assertTrue(result.await().exceptionOrNull() is TransportException)
        assertEquals(1, port.closeCount)
    }

    @Test
    fun disconnect_always_closes() = runTest {
        val t0 = transport()
        t0.disconnect() // before any connect: no-op, no crash
        t0.disconnect()

        val port = FakeGattPort()
        val t = transport(port)
        t.connect(addr, {}, {})
        t.disconnect()
        t.disconnect()
        assertEquals(1, port.closeCount)

        val failing = FakeGattPort(connectReply = GattEvent.Disconnected(8))
        val t2 = transport(failing)
        failureOf { t2.connect(addr, {}, {}) }
        t2.disconnect()
        assertEquals(1, failing.closeCount)
    }

    @Test
    fun connect_after_disconnect_is_safe() = runTest {
        val p1 = FakeGattPort()
        val p2 = FakeGattPort()
        val t = transport(p1, p2)
        t.connect(addr, {}, {})
        t.disconnect()
        assertEquals(2, t.connect(addr, {}, {}).size)
        assertEquals(1, p1.closeCount)
        assertEquals(0, p2.closeCount)
        t.disconnect()
    }

    @Test
    fun connect_again_without_disconnect_releases_old_link() = runTest {
        val p1 = FakeGattPort()
        val p2 = FakeGattPort()
        val t = transport(p1, p2)
        t.connect(addr, {}, {})
        t.connect(addr, {}, {})
        assertEquals(1, p1.closeCount)
        t.disconnect()
        assertEquals(1, p2.closeCount)
    }

    @Test
    fun write_type_follows_properties() = runTest {
        val port = FakeGattPort()
        val t = transport(port)
        t.connect(addr, {}, {})
        port.calls.clear()
        t.write(CHAR_A, byteArrayOf(1))
        t.write(CHAR_B, byteArrayOf(2))
        assertEquals(listOf("write($CHAR_A,true)", "write($CHAR_B,false)"), port.calls)
        t.disconnect()
    }

    @Test
    fun first_characteristic_occurrence_wins() = runTest {
        val port = FakeGattPort(
            chars = listOf(
                GattChar(CHAR_A.uppercase(), setOf("write-without-response", "notify")),
                GattChar(CHAR_A, setOf("write")),
            ),
        )
        val t = transport(port)
        val props = t.connect(addr, {}, {})
        assertEquals(mapOf(CHAR_A to setOf("write-without-response", "notify")), props)
        port.calls.clear()
        t.write(CHAR_A, byteArrayOf(1))
        assertEquals(listOf("write($CHAR_A,false)"), port.calls)
        t.disconnect()
    }

    @Test
    fun unknown_characteristic_fails() = runTest {
        val port = FakeGattPort()
        val t = transport(port)
        t.connect(addr, {}, {})
        val unknown = "0000beef-0000-1000-8000-00805f9b34fb"
        assertEquals(TransportException.Kind.FAILED, failureOf { t.write(unknown, byteArrayOf(1)) }.kind)
        assertEquals(TransportException.Kind.FAILED, failureOf { t.startNotify(CHAR_B) }.kind) // no notify/indicate
        t.disconnect()
    }

    @Test
    fun operations_before_connect_fail() = runTest {
        val t = transport()
        assertEquals(TransportException.Kind.FAILED, failureOf { t.write(CHAR_A, byteArrayOf(1)) }.kind)
        assertEquals(TransportException.Kind.FAILED, failureOf { t.startNotify(CHAR_A) }.kind)
    }

    @Test
    fun notifications_are_delivered_as_is() = runTest {
        val port = FakeGattPort()
        val frames = mutableListOf<ByteArray>()
        val t = transport(port)
        t.connect(addr, { frames += it }, {})
        port.emit(GattEvent.Notification(CHAR_A, byteArrayOf(1, 2)))
        port.emit(GattEvent.Notification(CHAR_A, byteArrayOf(3)))
        runCurrent()
        assertEquals(2, frames.size)
        assertArrayEquals(byteArrayOf(1, 2), frames[0])
        assertArrayEquals(byteArrayOf(3), frames[1])
        t.disconnect()
        port.emit(GattEvent.Notification(CHAR_A, byteArrayOf(4)))
        runCurrent()
        assertEquals(2, frames.size)
    }

    @Test
    fun remote_disconnect_fires_callback_once_and_closes() = runTest {
        val port = FakeGattPort()
        var count = 0
        val t = transport(port)
        t.connect(addr, {}, { count++ })
        port.emit(GattEvent.Disconnected(8))
        runCurrent()
        assertEquals(1, count)
        assertEquals(1, port.closeCount)
        assertEquals(TransportException.Kind.FAILED, failureOf { t.write(CHAR_A, byteArrayOf(1)) }.kind)
        t.disconnect()
        assertEquals(1, port.closeCount)
        assertEquals(1, count)
    }

    @Test
    fun local_disconnect_does_not_fire_callback() = runTest {
        val port = FakeGattPort()
        var count = 0
        val t = transport(port)
        t.connect(addr, {}, { count++ })
        t.disconnect()
        runCurrent()
        assertEquals(0, count)
    }

    @Test
    fun scan_sorts_heaters_first() = runTest {
        val scanner = FakeScanner(
            listOf(
                ScanHit("11", "Headphones", -30, emptySet()),
                ScanHit("22", "BYD-1234", -80, emptySet()),
                ScanHit("33", null, -60, setOf("0000ffe0-0000-1000-8000-00805f9b34fb")),
                ScanHit("44", "Mystery", null, emptySet()),
                ScanHit("55", "HC-08", -50, emptySet()),
                ScanHit("66", "Unrelated", -90, setOf("0000fff0-0000-1000-8000-00805f9b34fb")),
            ),
        )
        val t = transport(scanner = scanner)
        val out = t.scan(6.0)
        assertEquals(6_000L, scanner.lastTimeoutMs)
        assertEquals(listOf("55", "33", "22", "66", "11", "44"), out.map { it.address })
        assertEquals(listOf(true, true, true, true, false, false), out.map { it.heaterHint })
        assertEquals("Unnamed device", out.first { it.address == "33" }.name)
        assertNull(out.first { it.address == "44" }.rssi)
    }

    @Test
    fun scan_errors_propagate() = runTest {
        val off = TransportException(TransportException.Kind.BLUETOOTH_OFF, "off")
        val t = transport(scanner = FakeScanner(error = off))
        assertEquals(TransportException.Kind.BLUETOOTH_OFF, failureOf { t.scan(6.0) }.kind)
    }

    @Test
    fun port_errors_propagate_from_connect_and_release() = runTest {
        val delegate = FakeGattPort()
        var closed = 0
        val throwing = object : GattPort by delegate {
            override fun connect(autoConnect: Boolean): Boolean =
                throw TransportException(TransportException.Kind.BLUETOOTH_OFF, "off")

            override fun close() {
                closed++
            }
        }
        val t = AndroidBleTransport(FakeScanner(), { throwing }, {})
        assertEquals(TransportException.Kind.BLUETOOTH_OFF, failureOf { t.connect(addr, {}, {}) }.kind)
        assertEquals(1, closed)
    }

    @Test
    fun writes_over_20_bytes_chunk_when_mtu_remains_23_and_stay_single_when_517() = runTest {
        val payload = ByteArray(22) { (it + 1).toByte() }

        val mtu23Port = FakeGattPort(mtuStarts = false)
        val t23 = transport(mtu23Port)
        t23.connect(addr, {}, {})
        mtu23Port.writtenPayloads.clear()
        t23.write(CHAR_B, payload)
        assertEquals(listOf(20, 2), mtu23Port.writtenPayloads.map { it.size })
        assertEquals(payload.toList(), mtu23Port.writtenPayloads.flatMap { it.toList() })
        t23.disconnect()

        val mtu517Port = FakeGattPort(mtuStarts = true)
        val t517 = transport(mtu517Port)
        t517.connect(addr, {}, {})
        mtu517Port.writtenPayloads.clear()
        t517.write(CHAR_B, payload)
        assertEquals(listOf(22), mtu517Port.writtenPayloads.map { it.size })
        assertEquals(payload.toList(), mtu517Port.writtenPayloads.single().toList())
        t517.disconnect()
    }
}
