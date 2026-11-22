package com.dieselheater.app.service

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BatteryHelpTest {
    @Test
    fun `oppo_family_gets_colorOS_steps`() {
        for (maker in listOf("OPPO", "OnePlus", "realme", "oppo", "ONEPLUS")) {
            val h = makerSteps(maker)
            assertNotNull(h, maker)
            assertTrue("ColorOS" in h!!.maker, h.maker)
            val text = h.steps.joinToString("\n")
            assertTrue("background activity" in text, text)
            assertTrue("auto-launch" in text.lowercase(), text)
        }
    }

    @Test
    fun `samsung_gets_never_sleeping`() {
        val h = makerSteps("samsung")!!
        assertTrue("Never auto sleeping apps" in h.steps.joinToString("\n"))
        assertTrue("Samsung" in h.maker)
    }

    @Test
    fun `pixel_needs_nothing_extra`() {
        assertNull(makerSteps("Google"))
        assertNull(makerSteps("Motorola"))
        assertNull(makerSteps(""))
    }

    @Test
    fun `other_makers_from_the_spec`() {
        for (m in listOf("vivo", "Xiaomi", "Redmi", "POCO", "HONOR", "HUAWEI")) {
            val h = makerSteps(m)
            assertNotNull(h, m)
            assertTrue(h!!.steps.isNotEmpty(), m)
        }
        assertTrue("high background power" in makerSteps("vivo")!!.steps.joinToString("\n"))
        assertTrue("autostart" in makerSteps("Xiaomi")!!.steps.joinToString("\n").lowercase())
        assertTrue("manually" in makerSteps("Huawei")!!.steps.joinToString("\n").lowercase())
        assertEquals(makerSteps("Xiaomi")!!.maker, makerSteps("POCO")!!.maker)
    }
}
