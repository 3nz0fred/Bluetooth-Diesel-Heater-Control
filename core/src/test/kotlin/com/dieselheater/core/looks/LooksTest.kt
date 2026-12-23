package com.dieselheater.core.looks

import com.dieselheater.core.loadVectors
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class LooksTest {
    private val cases = loadVectors("looks").jsonObject["cases"]!!.jsonArray.map { it.jsonObject }

    private fun look(c: JsonObject): Look = c["look"]!!.jsonObject.let {
        fun s(k: String) = it[k]!!.jsonPrimitive.content
        Look(s("mode"), s("colour"), s("surface"), s("custom"))
    }

    @Test
    fun `every look matches the Windows app's palette to within one step per channel`() {
        val wrong = mutableListOf<String>()
        for (c in cases) {
            val p = Looks.make(look(c))
            val out = c["out"]!!.jsonObject
            for ((name, got) in p.colours()) {
                val want = Looks.parse(out[name]!!.jsonPrimitive.content)
                val off = listOf(16, 8, 0).maxOf { abs((got shr it and 255) - (want shr it and 255)) }
                if (off > 1) wrong += "${look(c)} $name: ${Looks.hex(got)} is not ${Looks.hex(want)}"
            }
            assertEquals(out["dark"]!!.jsonPrimitive.boolean, p.dark)
            assertEquals(out["glass"]!!.jsonPrimitive.boolean, p.glass)
        }
        assertEquals(102, cases.size)
        assertTrue(wrong.isEmpty(), wrong.take(10).joinToString("\n"))
    }

    @Test
    fun `every look passes its own legibility check`() {
        for (c in cases) for (r in Looks.check(Looks.make(look(c)))) assertTrue(r.ratio >= r.need, "${look(c)} ${r.label} ${r.ratio}")
    }

    @Test
    fun `a malformed custom colour falls back instead of failing`() {
        assertEquals(Looks.make(Look("dark", "custom", "glass", "#ff8a3d")), Looks.make(Look("dark", "custom", "glass", "orange")))
    }

    @Test
    fun `the scene colour is what the shader's tone curve turns back into the theme colour`() {
        for (v in listOf(0.0, 0.02, 0.2, 0.6, 0.9)) {
            val x = Looks.inverseTone(v)
            assertEquals(v, x * (2.51 * x + 0.03) / (x * (2.43 * x + 0.59) + 0.14), 1e-9)
        }
    }
}
