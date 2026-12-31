package com.dieselheater.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.SerialName

/** (Int, Int) as a two-element JSON array, like Python tuples. */
object IntPairSerializer : KSerializer<Pair<Int, Int>> {
    override val descriptor: SerialDescriptor = JsonArray.serializer().descriptor
    override fun serialize(encoder: Encoder, value: Pair<Int, Int>) {
        (encoder as JsonEncoder).encodeJsonElement(
            JsonArray(listOf(JsonPrimitive(value.first), JsonPrimitive(value.second))))
    }
    override fun deserialize(decoder: Decoder): Pair<Int, Int> {
        val a = (decoder as JsonDecoder).decodeJsonElement().jsonArray
        return a[0].jsonPrimitive.int to a[1].jsonPrimitive.int
    }
}

/** (Int, String) option as a two-element JSON array. */
object OptionPairSerializer : KSerializer<Pair<Int, String>> {
    override val descriptor: SerialDescriptor = JsonArray.serializer().descriptor
    override fun serialize(encoder: Encoder, value: Pair<Int, String>) {
        (encoder as JsonEncoder).encodeJsonElement(
            JsonArray(listOf(JsonPrimitive(value.first), JsonPrimitive(value.second))))
    }
    override fun deserialize(decoder: Decoder): Pair<Int, String> {
        val a = (decoder as JsonDecoder).decodeJsonElement().jsonArray
        return a[0].jsonPrimitive.int to a[1].jsonPrimitive.content
    }
}

@Serializable
data class SettingSpec(
    val key: String,
    val label: String,
    val kind: String,   // choice | int | bool | time | action
    val options: List<@Serializable(with = OptionPairSerializer::class) Pair<Int, String>>? = null,
    val min: Int? = null,
    val max: Int? = null,
    val experimental: Boolean = false,
    val help: String = "",
    val step: Int = 1,
    val button: String = "",   // an action's button text
    val confirm: String = "",  // what to ask before sending it
    val group: String = "",    // "installer": values that must match the parts fitted
    val scale: Int = 1,        // shown divided by this
    val unit: String = "",     // C or F (a difference), m or ft: what the value counts in, shown after the label
)

@Serializable
data class TimerSpec(
    val count: Int,                                                 // how many the heater holds
    @SerialName("per_day") val perDay: Boolean = false,             // one per weekday, Monday first
    val fixed: Boolean = false,                                     // always exactly [count] of them
    @SerialName("choose_days") val chooseDays: Boolean = false,
    val once: Boolean = false,                                      // perDay only: each can run just once
    @SerialName("run_time") val runTime: Boolean = false,           // a run time, not an off time
    @SerialName("run_step") val runStep: Int = 1,
    @SerialName("minute_step") val minuteStep: Int = 1,
    val modes: List<String> = emptyList(),
    val reported: Boolean = true,                                   // false: the heater never says what is set
    val kept: List<String> = emptyList(),                           // of modes: only for a timer that already has it
)

/** The saved targets a heater holds, and what each may be. */
@Serializable
data class SceneSpec(
    val count: Int,
    @Serializable(with = IntPairSerializer::class) val temp: Pair<Int, Int>,
    @Serializable(with = IntPairSerializer::class) val diff: Pair<Int, Int>,
)

@Serializable
data class Capabilities(
    val modes: List<String>,
    @SerialName("level_range")
    @Serializable(with = IntPairSerializer::class) val levelRange: Pair<Int, Int> = 1 to 10,
    @SerialName("level_step") val levelStep: Int = 1,
    @SerialName("temp_range")
    @Serializable(with = IntPairSerializer::class) val tempRange: Pair<Int, Int> = 8 to 36,
    @SerialName("absolute_level") val absoluteLevel: Boolean = true,
    @SerialName("supports_priming") val supportsPriming: Boolean = false,
    val settings: List<SettingSpec> = emptyList(),
    val timers: TimerSpec? = null,
    @SerialName("prime_faults") val primeFaults: List<Int> = emptyList(),   // fault codes that do not stand in the way of priming
    val credential: String = "",                                    // "pin" or "password": what this heater asks for
    @SerialName("pin_change") val pinChange: String = "",           // what to do before changing the PIN; "": not from here
    @SerialName("factory_reset") val factoryReset: Boolean = false,
    val scenes: SceneSpec? = null,
    @SerialName("fan_opt_in") val fanOptIn: Boolean = false,        // fan only isn't known to work, but can be tried
)

val LANGUAGES = listOf(0 to "English", 1 to "Chinese", 2 to "Russian", 3 to "Silent", 4 to "German",
    5 to "Turkish", 6 to "Korean")

/** Sunster V2.1 numbers them differently. */
val V21_LANGUAGES = listOf("Off", "English", "Chinese", "Russian", "German", "Turkish", "Korean", "French", "Polish")
    .withIndex().map { it.index to it.value }
val TEMP_UNITS = listOf(0 to "°C", 1 to "°F")
val ALT_UNITS = listOf(0 to "Metres", 1 to "Feet")
val TANKS = listOf(0 to "Off") + (1..10).map { it to "${it * 5} L" }
val NEO_TANKS = listOf(5, 7, 9, 10, 15, 20)      // litres, by the number a Sunster Neo reports
val HEATER_TANKS: Map<String, Map<Int, Double>> = linkedMapOf(
    "tank_volume" to (1..10).associateWith { 5.0 * it },
    "neo_tank" to NEO_TANKS.withIndex().associate { (i, n) -> i to n.toDouble() },
)

/** The tank size the heater itself is set to: the setting and the litres, or null. */
fun heaterTank(settings: Map<String, Int>?): Pair<String, Double>? =
    HEATER_TANKS.firstNotNullOfOrNull { (key, sizes) -> sizes[settings?.get(key)]?.let { key to it } }

/** What to ask before a value that must match the parts fitted. */
const val FITTED = "This must match the parts fitted in the heater. A wrong value can overheat it or fill it with fuel. Change it?"

val PUMPS = listOf(0 to "16 µl", 1 to "22 µl", 2 to "28 µl", 3 to "32 µl")
