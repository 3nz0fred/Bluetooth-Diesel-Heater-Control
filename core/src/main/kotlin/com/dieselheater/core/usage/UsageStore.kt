package com.dieselheater.core.usage

import kotlinx.serialization.json.*
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Where the per-device usage records live (Python's `usage.json`: `{device_key: {...}}`). */
interface UsageStore {
    /** The whole file as an object, or null when it is missing, unreadable or not a JSON object. */
    fun read(): JsonObject?

    /** Replace the whole file; may throw [IOException] (the tracker swallows it, like Python's OSError). */
    fun write(all: JsonObject)
}

/** Lenient on purpose: Python's `json` reads (and the old app wrote) Infinity/NaN literals. */
internal val UsageJson = Json { isLenient = true; prettyPrint = true; prettyPrintIndent = "  " }

/** Parse file text into an object; null on any error or when the top level is not an object. */
fun parseUsageJson(text: String): JsonObject? = try {
    UsageJson.parseToJsonElement(text) as? JsonObject
} catch (e: Exception) {
    null
}

/** Pretty-printed (2-space) text, the same layout as Python's `json.dumps(data, indent=2)`. */
fun encodeUsageJson(all: JsonObject): String = UsageJson.encodeToString(JsonObject.serializer(), all)

/** [UsageStore] backed by a file, written atomically (temp file then replace). */
class FileUsageStore(private val path: Path) : UsageStore {
    override fun read(): JsonObject? = try {
        parseUsageJson(String(Files.readAllBytes(path), StandardCharsets.UTF_8))
    } catch (e: IOException) {
        null
    }

    override fun write(all: JsonObject) {
        path.parent?.let { Files.createDirectories(it) }
        val tmp = path.resolveSibling(path.fileName.toString() + ".tmp")
        Files.write(tmp, encodeUsageJson(all).toByteArray(StandardCharsets.UTF_8))
        Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
    }
}
