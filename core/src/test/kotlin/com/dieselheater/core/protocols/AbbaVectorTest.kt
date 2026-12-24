package com.dieselheater.core.protocols

import com.dieselheater.core.codecCaseTests
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory

class AbbaVectorTest {
    @TestFactory
    fun `codec_ABBA vectors`(): List<DynamicTest> = codecCaseTests("codec_ABBA") { _, clocks ->
        AbbaProtocol(mono = clocks.mono, clock = clocks.wall)
    }
}
