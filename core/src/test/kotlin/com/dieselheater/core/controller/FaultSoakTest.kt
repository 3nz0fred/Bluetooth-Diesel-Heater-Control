package com.dieselheater.core.controller

import com.dieselheater.core.model.unhex
import com.dieselheater.core.model.uuid16
import com.dieselheater.core.protocols.build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import kotlin.random.Random

/**
 * A heater that obeys, behind a link that fails in every way seen in real logs: writes refused, unfinished, or carried out
 * though reported as failed; silence; drops with and without a callback (or with two); failed connects; late readings.
 * [fdik]: power is one toggle button, so a stray press does the opposite of what was asked.
 */
private class FaultyHeater(scope: CoroutineScope, val fdik: Boolean, val rnd: Random) : FakeTransport(scope) {
    var on = false
    var level = 3
    var faults = false
    var mayStart = false                          // the user is asking for a start at this moment
    val strayStarts = mutableListOf<String>()
    val met = sortedMapOf<String, Int>()          // which faults this run really met
    var mute = false
    private var deadLink = false                  // gone, and nobody was told

    private fun met(what: String): Boolean { met.merge(what, 1, Int::plus); return true }
    private fun hit(p: Double, what: String) = faults && rnd.nextDouble() < p && met(what)

    override fun chars(): Map<String, Set<String>> = if (fdik) mapOf(uuid16(0xFFF1) to setOf("notify"), uuid16(0xFFF2) to setOf("write")) else super.chars()

    override suspend fun connect(address: String, onFrame: (ByteArray) -> Unit, onDisconnect: () -> Unit, background: Boolean): Map<String, Set<String>> {
        mute = false; deadLink = false
        if (hit(0.3, "connect fails")) { delay(rnd.nextLong(20, 4_000)); throw IOException("Connection failed (status 133)") }
        if (hit(0.1, "drops while connecting")) dropBeforeConnectReturns = 1
        return super.connect(address, onFrame, onDisconnect, background)
    }

    override suspend fun startNotify(uuid: String) {
        if (hit(0.1, "subscribe never answers")) awaitCancellation()
        if (hit(0.1, "drops while subscribing")) dropInStartNotify = 1
        super.startNotify(uuid)
    }

    private fun lose(twice: Boolean) {
        connected = false; dropped = true
        val cb = onDisconnect
        cb?.invoke()
        if (twice) cb?.invoke()
    }

    override suspend fun write(uuid: String, data: ByteArray) {
        if (dropped || !connected) throw IOException("Not connected")
        if (deadLink) { if (rnd.nextBoolean()) awaitCancellation(); throw IOException("Characteristic write failed (status 133)") }
        if (hit(0.04, "write refused")) throw IOException("Characteristic write could not be started")
        if (hit(0.01, "drop")) { lose(false); throw IOException("Not connected") }
        if (hit(0.01, "drop told twice")) { lose(true); throw IOException("Not connected") }
        if (hit(0.01, "dies untold")) { deadLink = true; throw IOException("Characteristic write failed (status 133)") }
        if (hit(0.01, "goes silent")) mute = true
        obey(data)
        if (hit(0.02, "done but reported failed")) throw IOException("Characteristic write failed (status 133)")
        if (hit(0.01, "done but never finishes")) awaitCancellation()
    }

    private fun turn(to: Boolean) {
        if (to && !on && !mayStart) strayStarts += "start at ${(scope as TestScope).testScheduler.currentTime} ms"
        on = to
    }

    private fun obey(d: ByteArray) {
        writes += d.copyOf()
        if (fdik) when {
            d.contentEquals("aa5503bb01be".unhex()) -> turn(!on)
            d.contentEquals("aa5502cc00cd".unhex()) -> {
                answer((if (on) "aa55bd01320cfb" else "aa55bd00320cfa").unhex())
                answer("aa55dd000303e2".unhex().also { it[4] = level.toByte(); it[6] = (0xe2 + level - 3).toByte() })
            }
            d.contentEquals("aa5503bb02bf".unhex()) -> level = minOf(6, level + 1)
            d.contentEquals("aa5503bb03c0".unhex()) -> level = maxOf(1, level - 1)
        } else when {
            d.contentEquals(build(3, 1)) -> turn(true)
            d.contentEquals(build(3, 0)) -> turn(false)
            d.contentEquals(STATUS_REQ) -> answer(AA55_SAMPLE.copyOf().also { if (!on) { it[3] = 0; it[5] = 0 }; it[9] = level.toByte() })
            d[4].toInt() == 4 -> level = d[5].toInt()
        }
    }

    /** The reading as it is now, arriving soon, late, or even after the link that carried it has gone. */
    private fun answer(f: ByteArray) {
        if (mute) return
        val to = onFrame ?: return
        val wait = if (hit(0.03, "late reading")) rnd.nextLong(200, 3_000) else 10L
        scope.launch { delay(wait); to(f) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FaultSoakTest {
    private val met = sortedMapOf<String, Int>()

    private fun each(seeds: IntRange, allFaults: Boolean = true, body: suspend TestScope.(HeaterController, FaultyHeater, Random, String) -> Unit) {
        for (fdik in listOf(false, true)) for (seed in seeds) ctest { r ->
            val rnd = Random(seed)
            val (c, t) = r.make(FaultyHeater(r.ts.backgroundScope, fdik, rnd), mapOf("poll_interval_s" to 1.0))
            val run = "${if (fdik) "FDIK" else "AA55"} seed $seed"
            c.connect(ADDR)
            assertTrue(waitFor(20.0) { c.snapshot.value.let { it.fresh && it.state?.powerOn == false && it.state?.setLevel == 3 } }, run)
            body(c, t, rnd, run)
            t.met.forEach { (k, n) -> met.merge(k, n, Int::plus) }
            assertEquals(emptyList<String>(), t.strayStarts, run)
        }
        if (allFaults) assertTrue(met.size == 12, "faults met: $met")
    }

    private fun tail(c: HeaterController) = c.log.value.takeLast(160).joinToString("\n") { "${"%.1f".format(it.t % 10_000)} ${it.dir} ${it.hex} ${it.note}" }

    private suspend fun TestScope.start(c: HeaterController, t: FaultyHeater): CmdResult {
        t.mayStart = true
        return c.power(true).also { t.mayStart = false }
    }

    private suspend fun TestScope.settles(c: HeaterController, t: FaultyHeater, run: String) {
        t.faults = false
        delay(40_000)                     // a heater gone silent is only noticed after 30 s without a reading
        assertTrue(waitFor(120.0) { c.snapshot.value.let { it.link == "connected" && it.fresh && it.program?.emergency != "sending" } }, "$run never came back\n${tail(c)}")
        delay(5_000)
        assertEquals(t.on, c.snapshot.value.state?.powerOn, "$run shows the wrong power\n${tail(c)}")
    }

    @Test
    fun `only the user starts the heater and the link always comes back`() = each(1..60) { c, t, rnd, run ->
        t.faults = true
        repeat(12) {
            when (rnd.nextInt(5)) {
                0, 1 -> start(c, t)
                2 -> c.power(false)
                3 -> c.setLevel(rnd.nextInt(1, 7))
            }
            delay(rnd.nextLong(100, 15_000))
        }
        settles(c, t, run)
    }

    @Test
    fun `stop pressed again while the readings are missing does not start the heater`() = each(1..3, allFaults = false) { c, t, _, run ->
        if (!t.fdik) return@each
        assertTrue(start(c, t).ok)
        delay(5_000)
        t.mute = true                                    // it still obeys, but is no longer heard
        assertTrue(c.power(false).ok)
        delay(10_000)
        assertEquals(true, c.snapshot.value.state?.powerOn, "$run: the screen has not heard of it")
        val again = c.power(false)
        assertEquals(false, t.on, "$run: started again")
        assertTrue(!again.ok && "confirm" in again.error.orEmpty(), "$run: $again")
        t.mute = false
        settles(c, t, run)
    }

    @Test
    fun `an emergency stop always ends with the heater off`() = each(1..60) { c, t, rnd, run ->
        assertTrue(start(c, t).ok)
        delay(5_000)
        t.faults = true
        delay(rnd.nextLong(0, 40_000))
        val r = c.emergencyStop()
        if (!r.ok) assertTrue(c.snapshot.value.program?.emergency == "sending", "$run: not armed: ${r.error}")
        delay(rnd.nextLong(0, 40_000))
        settles(c, t, run)
        assertEquals(false, t.on, "$run still on, ${c.snapshot.value.program}\n${tail(c)}")
        assertEquals("confirmed", c.snapshot.value.program?.emergency ?: "confirmed", run)
    }

    @Test
    fun `turbo always puts the level back`() = each(1..60) { c, t, rnd, run ->
        assertTrue(start(c, t).ok)
        delay(5_000)
        if (!c.turbo(1.0).ok) error("$run: turbo refused\n${tail(c)}")
        t.faults = true
        delay(rnd.nextLong(30_000, 120_000))
        settles(c, t, run)
        assertTrue(waitFor(120.0) { c.snapshot.value.program.let { it?.program == null && it?.finishing == null } && t.level == 3 },
            "$run: level ${t.level}, ${c.snapshot.value.program}\n${tail(c)}")
        assertTrue(t.on, run)
    }
}
