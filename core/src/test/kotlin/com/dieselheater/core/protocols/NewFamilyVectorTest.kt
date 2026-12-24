package com.dieselheater.core.protocols

import com.dieselheater.core.codecCaseTests
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

/** Hcalory (both generations, including the real captures) and FDIK against the Windows app's codecs. */
class NewFamilyVectorTest {
    @TestFactory
    fun `codec_HCALORY vectors`(): List<DynamicTest> = codecCaseTests("codec_HCALORY") { _, _ -> HcaloryProtocol() }

    @TestFactory
    fun `codec_HCALORY2 vectors`(): List<DynamicTest> = codecCaseTests("codec_HCALORY2") { ctor, clocks ->
        Hcalory2Protocol(pin = ctor.getValue("pin").jsonPrimitive.int, clock = clocks.wall)
    }

    @TestFactory
    fun `codec_FDIK vectors`(): List<DynamicTest> = codecCaseTests("codec_FDIK") { _, clocks -> FdikProtocol(clocks.mono) }
}
