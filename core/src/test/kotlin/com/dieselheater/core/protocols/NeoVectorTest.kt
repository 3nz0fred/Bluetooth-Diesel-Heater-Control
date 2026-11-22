package com.dieselheater.core.protocols

import com.dieselheater.core.codecCaseTests
import kotlinx.serialization.json.*
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

class NeoVectorTest {
    @TestFactory
    fun `codec_NEO vectors`(): List<DynamicTest> = codecCaseTests("codec_NEO") { ctor, clocks ->
        NeoProtocol(
            password = ctor.getValue("password").jsonPrimitive.long,
            now = clocks.epoch,
        )
    }
}
