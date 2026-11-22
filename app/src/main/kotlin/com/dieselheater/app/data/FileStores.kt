package com.dieselheater.app.data

import com.dieselheater.core.config.AppConfig
import com.dieselheater.core.controller.ProgramStore
import com.dieselheater.core.controller.SavedProgramme
import com.dieselheater.core.usage.FileUsageStore
import com.dieselheater.core.usage.UsageStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/*
 * The app's three JSON files in `filesDir` (settings, per-heater usage, the running programme). Every write
 * goes to "<name>.tmp", is flushed to disk, then renamed over the real file: a crash or a killed process
 * leaves either the old file or the new one, never half of one. A leftover ".tmp" is simply overwritten by
 * the next write and never read.
 */

private fun File.readTextOrNull(): String? = try {
    if (isFile) readText(Charsets.UTF_8) else null
} catch (e: IOException) {
    null
}

/** Write [text] to [file] atomically (temp file in the same folder, fsync, rename). May throw [IOException]. */
internal fun atomicWrite(file: File, text: String) {
    file.absoluteFile.parentFile?.mkdirs()
    val tmp = File(file.absoluteFile.parentFile, file.name + ".tmp")
    FileOutputStream(tmp).use { out ->
        out.write(text.toByteArray(Charsets.UTF_8))
        out.flush()
        out.fd.sync()
    }
    try {
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (e: AtomicMoveNotSupportedException) {
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

/** App settings (`settings.json`): a missing or damaged file gives the defaults. */
class ConfigFile(private val file: File) {
    fun load(): AppConfig = AppConfig.load(file.readTextOrNull())

    /** May throw [IOException]; the controller treats an unsaved setting as applying for this session only. */
    fun save(config: AppConfig) = atomicWrite(file, config.toJson())
}

/** Per-heater run time and fuel (`usage.json`, one object keyed by device). */
class UsageFile(file: File) : UsageStore by FileUsageStore(file.toPath())

/** The programme in progress (`programme.json`), so it survives Android stopping the app. */
class ProgramFile(private val file: File) : ProgramStore {
    override fun save(saved: SavedProgramme?) {
        if (saved == null) {
            Files.deleteIfExists(file.toPath())
            Files.deleteIfExists(File(file.absoluteFile.parentFile, file.name + ".tmp").toPath())
        } else {
            atomicWrite(file, saved.toJson())
        }
    }

    override fun load(): SavedProgramme? = file.readTextOrNull()?.let { SavedProgramme.fromJson(it) }
}

/** The three files of one app (all in [dir], normally `filesDir`). */
class FileStores(dir: File) {
    val config = ConfigFile(File(dir, "settings.json"))
    val usage = UsageFile(File(dir, "usage.json"))
    val program = ProgramFile(File(dir, "programme.json"))
}
