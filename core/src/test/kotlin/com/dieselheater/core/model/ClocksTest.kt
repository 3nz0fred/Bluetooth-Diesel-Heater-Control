package com.dieselheater.core.model

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ClocksTest {
    @Test
    fun `system_mono_is_positive_and_increasing`() {
        val a = SystemMono.now()
        Thread.sleep(5)
        val b = SystemMono.now()
        assertTrue(a >= 1_000_000.0, "SystemMono must stay well above zero, was $a")
        assertTrue(b > a)
    }
}
