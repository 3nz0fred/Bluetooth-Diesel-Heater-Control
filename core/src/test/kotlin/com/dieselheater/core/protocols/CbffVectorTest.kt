package com.dieselheater.core.protocols

import com.dieselheater.core.codecCaseTests
import kotlinx.serialization.json.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

class CbffVectorTest {
    @TestFactory
    fun `codec_CBFF vectors`(): List<DynamicTest> = codecCaseTests("codec_CBFF") { ctor, clocks ->
        CbffProtocol(
            pin = ctor.getValue("pin").jsonPrimitive.int,
            mac = ctor["mac"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content,
            allowVentilation = ctor["allow_ventilation"]?.jsonPrimitive?.boolean ?: false,
            clock = clocks.wall,
            mono = clocks.mono,
        )
    }
}
