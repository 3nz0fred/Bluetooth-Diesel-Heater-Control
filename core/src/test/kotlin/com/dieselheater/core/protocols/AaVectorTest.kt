package com.dieselheater.core.protocols

import com.dieselheater.core.codecCaseTests
import com.dieselheater.core.model.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

class AaVectorTest {
    @TestFactory
    fun `codec_AA vectors`(): List<DynamicTest> = codecCaseTests("codec_AA") { ctor, clocks ->
        AaProtocol(
            pin = ctor.getValue("pin").jsonPrimitive.int,
            clock = clocks.wall,
            mono = clocks.mono,
            wall = { clocks.seconds.now() },
            allowVentilation = ctor.getValue("allow_ventilation").jsonPrimitive.boolean,
        )
    }
}
