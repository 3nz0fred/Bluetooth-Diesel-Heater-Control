package com.dieselheater.core.protocols

import com.dieselheater.core.codecCaseTests
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import com.dieselheater.core.model.Timer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

/** Hcalory (both generations, including the real captures) and FDIK against the Windows app's codecs. */
class NewFamilyVectorTest {
    @Test
    fun only_bd39_restricts_overnight_timers() {
        val night = Timer(enabled = true, on = 1320, off = 360)
        for (p in listOf(HcaloryProtocol(), Hcalory12Protocol(), Hcalory2Protocol())) {
            p.state.timers = emptyList()
            p.cmdTimers(listOf(night.copy(on = 480, off = 600)))
            p.cmdTimers(listOf(night.copy(enabled = false)))
            assertThrows<IllegalArgumentException> { p.cmdTimers(listOf(night.copy(off = night.on))) }
            if (p.family == "HCALORY2") {
                assertThrows<IllegalArgumentException> { p.cmdTimers(listOf(night)) }
            } else p.cmdTimers(listOf(night))
        }
    }

    @TestFactory
    fun `codec_HCALORY vectors`(): List<DynamicTest> = codecCaseTests("codec_HCALORY") { _, clocks -> HcaloryProtocol(clocks.wall) }

    @TestFactory
    fun `codec_HCALORY2 vectors`(): List<DynamicTest> = codecCaseTests("codec_HCALORY2") { ctor, clocks ->
        Hcalory2Protocol(pin = ctor.getValue("pin").jsonPrimitive.int, clock = clocks.wall)
    }

    @TestFactory
    fun `codec_HCALORY12 vectors`(): List<DynamicTest> = codecCaseTests("codec_HCALORY12") { ctor, clocks ->
        Hcalory12Protocol(pin = ctor.getValue("pin").jsonPrimitive.int, clock = clocks.wall)
    }

    @TestFactory
    fun `codec_CRONUS vectors`(): List<DynamicTest> = codecCaseTests("codec_CRONUS") { _, clocks -> CronusProtocol(clocks.mono) }

    @TestFactory
    fun `codec_HEATGENIE vectors`(): List<DynamicTest> = codecCaseTests("codec_HEATGENIE") { _, clocks ->
        HeatGenieProtocol(clocks.wall) { clocks.nonce().toInt() }
    }

    @TestFactory
    fun `codec_FDIK vectors`(): List<DynamicTest> = codecCaseTests("codec_FDIK") { _, clocks -> FdikProtocol(clocks.mono) }
}
