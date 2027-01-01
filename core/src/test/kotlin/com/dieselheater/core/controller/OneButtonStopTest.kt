package com.dieselheater.core.controller

import com.dieselheater.core.model.unhex
import com.dieselheater.core.model.uuid16
import com.dieselheater.core.protocols.buildAbba
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** HeaterCC and FDIK have one button for start and stop, so a second Stop must never start the heater (twin of test_one_button_stop.py). */
class OneButtonStopTest {
    /** Heating, and obeys every press. [mute]: its readings no longer arrive. [lose]: presses that never reach it. */
    private class OneButton(scope: CoroutineScope, val fdik: Boolean) : FakeTransport(scope) {
        var on = true
        var mute = false
        var lose = 0
        var starts = 0
        private val button = if (fdik) "aa5503bb01be".unhex() else buildAbba(0xBB, 0xA1)
        private val poll = if (fdik) "aa5502cc00cd".unhex() else buildAbba(0xCC, 0)

        override fun chars() = mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write"))

        override suspend fun write(uuid: String, data: ByteArray) {
            writes += data.copyOf()
            if (data.contentEquals(button)) {
                if (lose > 0) { lose--; return }
                on = !on
                if (on) starts++
            } else if (data.contentEquals(poll) && !mute) {
                reply(if (fdik) (if (on) "aa55bd01320cfb" else "aa55bd00320cfa").unhex()
                      else ABBA_RUNNING_L7.copyOf().also { if (!on) it[4] = 0 })
            }
        }
    }

    private fun each(body: suspend TestScope.(HeaterController, OneButton, String) -> Unit) {
        for (fdik in listOf(false, true)) ctest { r ->
            val (c, t) = r.make(OneButton(r.ts.backgroundScope, fdik), mapOf("poll_interval_s" to 1.0))
            c.connect(ADDR)
            assertTrue(waitFor(20.0) { c.snapshot.value.let { it.fresh && it.state?.powerOn == true } })
            body(c, t, if (fdik) "FDIK" else "HeaterCC")
        }
    }

    private fun again(press: suspend (HeaterController) -> Unit) = each { c, t, which ->
        t.mute = true                                    // it still obeys, but is no longer heard
        assertTrue(c.power(false).ok && !t.on, which)
        delay(10_000)                                    // well past the usual wait
        assertEquals(true, c.snapshot.value.state?.powerOn, "$which: the screen has not heard of it")
        press(c)
        delay(5_000)
        assertEquals(0, t.starts, "$which: started again")
        t.mute = false
        assertTrue(waitFor(60.0) { c.snapshot.value.let { it.fresh && it.state?.powerOn == false } }, which)
        assertTrue(!t.on && t.starts == 0, which)
    }

    @Test
    fun `off pressed again with no readings does not start the heater`() = again { it.power(false) }

    @Test
    fun `stop pressed again with no readings does not start the heater`() = again { it.stopHeater() }

    @Test
    fun `an emergency stop with no readings does not start the heater`() = again { it.emergencyStop() }

    @Test
    fun `a stop that got lost can be pressed again`() = each { c, t, which ->
        t.lose = 1
        assertTrue(c.power(false).ok && t.on, which)
        delay(10_000)                                    // readings keep saying it is still on
        assertTrue(c.power(false).ok, which)
        assertTrue(waitFor(10.0) { c.snapshot.value.state?.powerOn == false }, which)
        assertEquals(0, t.starts, which)
    }
}
