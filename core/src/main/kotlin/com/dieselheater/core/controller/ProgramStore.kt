package com.dieselheater.core.controller

import com.dieselheater.core.programs.EngineState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Where a running programme is kept so it survives Android stopping the app (the app's programme
 * file). [save] replaces what is stored; null clears it.
 */
interface ProgramStore {
    fun save(saved: SavedProgramme?)
    fun load(): SavedProgramme?
}

/**
 * A programme in progress on the heater at [address], written whenever it changes.
 *
 * [engine]'s times are the saving process's monotonic seconds, read at [savedAtMono]. A new process
 * has another monotonic origin, so it shifts them by `(monoNow − savedAtMono) − (wallNow − savedAtWall)`
 * ([EngineState.shifted]): wall time that passed while the app was dead counts.
 *
 * [version] is the schema version ([VERSION]); a programme saved by another version is not resumed.
 */
@Serializable
data class SavedProgramme(
    val version: Int,
    val address: String,
    val name: String,
    @SerialName("saved_at_wall") val savedAtWall: Double,
    @SerialName("saved_at_mono") val savedAtMono: Double,
    val engine: EngineState,
    @SerialName("exit_requested") val exitRequested: Boolean = false,
) {
    /** The file's text (every field written, the version first). */
    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        const val VERSION = 1

        // A newer version may add fields: still read it, so the controller can see its version and say why.
        private val json = Json { ignoreUnknownKeys = true }

        /** The saved programme in [text], or null when it isn't one (e.g. a damaged file). */
        fun fromJson(text: String): SavedProgramme? = try {
            json.decodeFromString(serializer(), text)
        } catch (e: IllegalArgumentException) {      // SerializationException is one
            null
        }
    }
}
