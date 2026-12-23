package com.dieselheater.app.ble

import com.dieselheater.core.controller.TransportException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GattQueueTest {
    @Test
    fun operations_never_overlap() = runTest {
        val port = FakeGattPort(autoWrite = false)
        val queue = GattQueue(port)
        val a = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        val b = async { runCatching { queue.writeDescriptor(CHAR_A, byteArrayOf(1, 0)) } }
        val c = async { runCatching { queue.write(CHAR_B, byteArrayOf(2), false) } }
        runCurrent()
        assertEquals(listOf("write($CHAR_A,true)"), port.calls)

        queue.onEvent(GattEvent.WriteDone(0))
        runCurrent()
        assertEquals(2, port.calls.size)
        assertTrue(port.calls[1].startsWith("descriptor("))
        assertFalse(b.isCompleted)

        queue.onEvent(GattEvent.DescriptorDone(0))
        runCurrent()
        assertEquals(3, port.calls.size)
        queue.onEvent(GattEvent.WriteDone(0))
        runCurrent()
        assertTrue(a.await().isSuccess && b.await().isSuccess && c.await().isSuccess)
    }

    @Test
    fun op_times_out_after_5_s() = runTest {
        val port = FakeGattPort(autoWrite = false)
        val queue = GattQueue(port)
        val op = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        runCurrent()
        advanceTimeBy(4_999)
        runCurrent()
        assertFalse(op.isCompleted)
        advanceTimeBy(2)
        runCurrent()
        val e = op.await().exceptionOrNull()
        assertTrue(e is TransportException && e.kind == TransportException.Kind.FAILED)

        // Android still counts that write as outstanding: nothing more can go over this link.
        val next = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        runCurrent()
        assertTrue(next.await().isFailure)
        assertEquals(1, port.calls.size)
    }

    @Test
    fun a_stalled_write_is_reported_once_as_a_dead_link() = runTest {
        var stalls = 0
        val queue = GattQueue(FakeGattPort(autoWrite = false), onStall = { stalls++ })
        val op = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        advanceTimeBy(5_001)
        runCurrent()
        assertTrue(op.await().isFailure)
        assertEquals(1, stalls)
    }

    @Test
    fun a_leftover_event_never_completes_a_write_that_was_refused() = runTest {
        val port = FakeGattPort(autoWrite = false, refuseWrites = 1)
        val queue = GattQueue(port)
        val op = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        runCurrent()                                  // refused, waiting to try again
        queue.onEvent(GattEvent.WriteDone(0))         // belongs to an earlier write
        advanceTimeBy(WRITE_RETRY_DELAY_MS + 1)
        runCurrent()
        assertFalse(op.isCompleted)
        queue.onEvent(GattEvent.WriteDone(0))
        runCurrent()
        assertTrue(op.await().isSuccess)
    }

    @Test
    fun service_discovery_gets_longer_than_a_write() = runTest {
        val port = FakeGattPort(autoDiscover = false)
        val queue = GattQueue(port)
        val op = async { runCatching { queue.discoverServices() } }
        advanceTimeBy(9_000)
        runCurrent()
        assertFalse(op.isCompleted)
        queue.onEvent(GattEvent.ServicesDiscovered(port.chars))
        runCurrent()
        assertTrue(op.await().isSuccess)
    }

    @Test
    fun failed_status_is_an_error() = runTest {
        val port = FakeGattPort(autoWrite = false)
        val queue = GattQueue(port)
        val op = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        runCurrent()
        queue.onEvent(GattEvent.WriteDone(133))
        runCurrent()
        assertTrue(op.await().exceptionOrNull() is TransportException)
    }

    @Test
    fun abort_fails_pending_and_later_operations() = runTest {
        val port = FakeGattPort(autoWrite = false)
        val queue = GattQueue(port)
        val op = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        runCurrent()
        queue.abort(TransportException(TransportException.Kind.FAILED, "gone"))
        runCurrent()
        assertTrue(op.await().exceptionOrNull() is TransportException)
        val later = runCatching { queue.write(CHAR_A, byteArrayOf(1), true) }
        assertTrue(later.exceptionOrNull() is TransportException)
        assertEquals(1, port.calls.size)
    }

    @Test
    fun unrelated_events_do_not_complete_an_operation() = runTest {
        val port = FakeGattPort(autoWrite = false)
        val queue = GattQueue(port)
        val op = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        runCurrent()
        queue.onEvent(GattEvent.DescriptorDone(0))
        queue.onEvent(GattEvent.Notification(CHAR_A, byteArrayOf(9)))
        runCurrent()
        assertFalse(op.isCompleted)
        queue.onEvent(GattEvent.WriteDone(0))
        runCurrent()
        assertTrue(op.await().isSuccess)
    }

    @Test
    fun cancelled_operation_keeps_the_queue_busy_until_its_event() = runTest {
        // M2: E-STOP cancels the command write in flight and issues its own write at once; the platform still has
        // the first one outstanding and would refuse the second ("could not be started")
        val port = FakeGattPort(autoWrite = false)
        val queue = GattQueue(port)
        val first = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        runCurrent()
        assertEquals(1, port.calls.size)
        first.cancel()
        val emergency = async { runCatching { queue.write(CHAR_A, byteArrayOf(0), true) } }
        runCurrent()
        assertEquals(1, port.calls.size, "the second write waits for the first one's event")
        queue.onEvent(GattEvent.WriteDone(0))             // the outstanding write completes
        runCurrent()
        assertEquals(2, port.calls.size)
        queue.onEvent(GattEvent.WriteDone(0))
        runCurrent()
        assertTrue(emergency.await().isSuccess)
    }

    @Test
    fun cancelled_operation_that_never_finishes_ends_the_queue() = runTest {
        val port = FakeGattPort(autoWrite = false)
        val queue = GattQueue(port)
        val first = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        runCurrent()
        first.cancel()
        val next = async { runCatching { queue.write(CHAR_A, byteArrayOf(2), true) } }
        runCurrent()
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(1, port.calls.size, "Android would refuse it")
        assertTrue(next.await().isFailure, "an event that never comes does not block the queue for ever")
    }

    @Test
    fun busy_write_is_retried_after_a_short_delay() = runTest {
        val port = FakeGattPort(refuseWrites = 2)
        val queue = GattQueue(port)
        val op = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        runCurrent()
        assertEquals(listOf("write-refused"), port.calls, "no busy loop: the retry waits")
        advanceTimeBy(WRITE_RETRY_DELAY_MS + 1)
        runCurrent()
        advanceTimeBy(WRITE_RETRY_DELAY_MS + 1)
        runCurrent()
        assertEquals(3, port.calls.size, "third start is accepted")
        queue.onEvent(GattEvent.WriteDone(0))
        runCurrent()
        assertTrue(op.await().isSuccess)
    }

    @Test
    fun a_write_the_stack_keeps_refusing_still_fails() = runTest {
        val port = FakeGattPort(refuseWrites = 100)
        val queue = GattQueue(port)
        val op = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        advanceTimeBy(10 * WRITE_RETRY_DELAY_MS)
        runCurrent()
        val e = op.await().exceptionOrNull()
        assertTrue(e is TransportException && e.message == "Characteristic write could not be started")
        assertEquals(1 + WRITE_START_RETRIES, port.calls.size)
    }

    @Test
    fun a_retry_stops_when_the_link_is_lost() = runTest {
        val port = FakeGattPort(refuseWrites = 100)
        val queue = GattQueue(port)
        val op = async { runCatching { queue.write(CHAR_A, byteArrayOf(1), true) } }
        runCurrent()
        queue.abort(TransportException(TransportException.Kind.FAILED, "Disconnected (status 8)"))
        advanceTimeBy(10 * WRITE_RETRY_DELAY_MS)
        runCurrent()
        assertEquals("Disconnected (status 8)", op.await().exceptionOrNull()?.message)
        assertEquals(1, port.calls.size)
    }
}
