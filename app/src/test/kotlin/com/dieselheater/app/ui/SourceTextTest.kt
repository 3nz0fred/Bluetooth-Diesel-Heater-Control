package com.dieselheater.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** A file saved in the wrong encoding shows "\u00C2\u00B0" where it should show a degree sign. */
class SourceTextTest {
    private val garbled = Regex("[\u00C2\u00C3][\u0080-\u00BF]|\u00E2[\u0080-\u00BF\u0152-\u02DC\u2013-\u2122]")

    @Test fun `no source file has garbled text`() {
        val files = File("src/main").walk().filter { it.extension in setOf("kt", "xml") }.toList()
        assertTrue(files.isNotEmpty())
        assertEquals(emptyList<String>(), files.flatMap { f ->
            f.readLines().withIndex().filter { garbled.containsMatchIn(it.value) }.map { "${f.name}:${it.index + 1}" }
        })
    }
}
