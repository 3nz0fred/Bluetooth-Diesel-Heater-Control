package com.dieselheater.app.data

import com.dieselheater.core.controller.SavedProgramme
import com.dieselheater.core.programs.EngineState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class FileStoresTest {
    @TempDir
    lateinit var dir: File

    private fun saved(name: String) = SavedProgramme(
        SavedProgramme.VERSION, "AA:BB:CC:DD:EE:FF", name, 1.8e9, 1.0e6,
        EngineState(null, null, null, seen = true, wasRunning = false, burnedThisCycle = false, coolFrom = null),
        exitRequested = true,
    )

    @Test
    fun `atomic_write_survives_partial_temp_file`() {
        val file = File(dir, "programme.json")
        val store = ProgramFile(file)
        store.save(saved("one"))
        assertEquals("one", store.load()?.name)

        // a crash in the middle of the next write leaves half a temp file: the real file is untouched
        File(dir, "programme.json.tmp").writeText("{\"version\": 1, \"addr")
        assertEquals("one", ProgramFile(file).load()?.name)

        // and the next write simply replaces the leftover
        store.save(saved("two"))
        assertEquals("two", ProgramFile(file).load()?.name)
        assertEquals(true, store.load()?.exitRequested)
        assertEquals(listOf("programme.json"), dir.list()!!.sorted())
    }

    @Test
    fun `program_file_missing_or_damaged_loads_as_nothing_and_null_clears`() {
        val file = File(dir, "programme.json")
        val store = ProgramFile(file)
        assertNull(store.load())
        file.writeText("not json at all")
        assertNull(store.load())
        store.save(saved("x"))
        assertNotNull(store.load())
        store.save(null)
        assertNull(store.load())
        assertFalse(file.exists())
        store.save(null)                                                    // clearing nothing is fine
    }

    @Test
    fun `program_file_tolerates_unknown_keys`() {
        val file = File(dir, "programme.json")
        file.writeText(saved("keep").toJson().replaceFirst("{", "{\n  \"from_the_future\": 7,"))
        assertEquals("keep", ProgramFile(file).load()?.name)
    }

    @Test
    fun `config_file_round_trips_and_missing_gives_defaults`() {
        val file = File(File(dir, "nested"), "settings.json")
        val cfg = ConfigFile(file)
        assertEquals("system", cfg.load().lookMode)
        val c = cfg.load()
        c.set("look_mode", JsonPrimitive("black"))
        c.set("pin", JsonPrimitive(4321))
        cfg.save(c)
        val back = ConfigFile(file).load()
        assertEquals("black", back.lookMode)
        assertEquals(4321, back.pin)
        file.writeText("[1, 2")                                              // damaged: defaults, never a crash
        assertEquals("system", cfg.load().lookMode)
    }

    @Test
    fun `usage_file_round_trips`() {
        val file = File(dir, "usage.json")
        val store = UsageFile(file)
        assertNull(store.read())
        val all = JsonObject(mapOf("AA:BB" to JsonObject(mapOf("total_run_s" to JsonPrimitive(12.5)))))
        store.write(all)
        assertEquals(all, UsageFile(file).read())
        assertEquals(listOf("usage.json"), dir.list()!!.sorted())
    }
}
