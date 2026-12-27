package com.dieselheater.app.update

import com.dieselheater.core.controller.Snapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

data class BetaPreferences(val requested: Boolean = false, val acknowledged: Boolean = false) {
    val enabled: Boolean get() = requested && acknowledged
}

/** A version as numbers (`v2.0.0-beta1` is [2, 0, 0] and a prerelease), or null when it is not one. */
data class Version(val parts: List<Int>, val prerelease: Boolean)

fun parseVersion(text: String): Version? {
    var s = text.trim().removePrefix("v").removePrefix("V")
    if (s.isEmpty()) return null
    val dash = s.indexOfFirst { it == '-' || it == '+' }
    val pre = dash >= 0 && s[dash] == '-'
    if (dash >= 0) s = s.substring(0, dash)
    val nums = s.split('.').map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    return Version(nums, pre)
}

/** [candidate] is a newer release than [installed]. Anything that is not a version is never newer. */
fun isNewerVersion(candidate: String, installed: String): Boolean {
    val c = parseVersion(candidate) ?: return false
    val i = parseVersion(installed) ?: return false
    val n = maxOf(c.parts.size, i.parts.size)
    for (k in 0 until n) {
        val a = c.parts.getOrElse(k) { 0 }
        val b = i.parts.getOrElse(k) { 0 }
        if (a != b) return a > b
    }
    if (c.prerelease && i.prerelease) {
        val next = candidate.substringAfter("-beta.", "").toIntOrNull() ?: return false
        val previous = installed.substringAfter("-beta.", "").toIntOrNull() ?: return false
        return next > previous
    }
    return !c.prerelease && i.prerelease
}

/** The newest release: its version, the notes (markdown) and the APK to download. */
data class ReleaseInfo(val version: String, val notes: String, val apkName: String, val apkUrl: String, val sizeBytes: Long)

sealed interface ReleaseParse {
    data class Found(val info: ReleaseInfo) : ReleaseParse
    /** A release exists but has no APK we can use. */
    data class NoApk(val version: String) : ReleaseParse
    data object Invalid : ReleaseParse
}

private val apkNameRegex = Regex("^BluetoothDieselHeaterControl-.+\\.apk$")

/**
 * Read the body of GitHub's `releases/latest`. The APK is the asset `BluetoothDieselHeaterControl-<version>.apk` (any
 * `BluetoothDieselHeaterControl-*.apk` if not that exactly), downloaded over https only.
 */
private val ALLOWED_DOWNLOAD_HOSTS = setOf(
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
)

fun isAllowedDownloadUrl(url: String): Boolean {
    if (!url.startsWith("https://")) return false
    val rest = url.removePrefix("https://")
    val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
    if ('@' in authority) return false
    val host = authority.substringBefore(':').lowercase()
    return host in ALLOWED_DOWNLOAD_HOSTS
}

private val channelTag = Regex("""[vV]?[0-9]+(?:\.[0-9]+)*(?:-beta\.[1-9][0-9]{0,8})?""")

fun channelRelease(json: String, beta: Boolean): ReleaseParse {
    val data = runCatching { Json.parseToJsonElement(json) }.getOrNull()
    val rows = if (beta) data as? JsonArray ?: return ReleaseParse.Invalid else listOf(data)
    var best: ReleaseParse.Found? = null
    for (row in rows) {
        if (row !is JsonObject) continue
        val tag = (row["tag_name"] as? JsonPrimitive)?.contentOrNull ?: continue
        val preview = "-beta." in tag
        if (!channelTag.matches(tag) || (preview && !beta) ||
            preview != ((row["prerelease"] as? JsonPrimitive)?.booleanOrNull == true)) continue
        val parsed = parseRelease(row.toString())
        if (!beta) return parsed
        if (parsed is ReleaseParse.Found && (best == null ||
                isNewerVersion(parsed.info.version, best.info.version))) best = parsed
    }
    return best ?: ReleaseParse.Invalid
}

fun parseRelease(json: String): ReleaseParse {
    val root = try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (e: Exception) {
        null
    } ?: return ReleaseParse.Invalid
    if ((root["draft"] as? JsonPrimitive)?.booleanOrNull == true) return ReleaseParse.Invalid
    val tag = (root["tag_name"] as? JsonPrimitive)?.contentOrNull ?: return ReleaseParse.Invalid
    if (parseVersion(tag) == null) return ReleaseParse.Invalid
    val version = tag.trim().removePrefix("v").removePrefix("V")
    val notes = (root["body"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val assets = (root["assets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { a ->
        val name = (a["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val url = (a["browser_download_url"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        if (!apkNameRegex.matches(name) || !isAllowedDownloadUrl(url)) return@mapNotNull null
        ReleaseInfo(version, notes, name, url, (a["size"] as? JsonPrimitive)?.longOrNull ?: -1L)
    }
    val pick = assets.firstOrNull { it.apkName == "BluetoothDieselHeaterControl-$version.apk" } ?: assets.firstOrNull()
    return if (pick != null) ReleaseParse.Found(pick) else ReleaseParse.NoApk(version)
}

/** Why an update must not start now, or null when it may: a programme, an emergency stop or an ending is under way. */
fun updateBlock(s: Snapshot): String? {
    val p = s.program
    return when {
        p?.program != null -> "A programme is running. Update when it has finished."
        p?.emergency == "sending" -> "An emergency stop is being sent. Update when it has finished."
        p?.finishing == "restore" || p?.finishing == "stop" -> "The heater is still being shut down. Update when it has finished."
        s.exitPending -> "The heater is still being shut down. Update when it has finished."
        else -> null
    }
}

enum class SignatureCheck { OK, WRONG_PACKAGE, NO_SIGNATURE, WRONG_SIGNER }

/**
 * The downloaded APK is ours: the same package name, and signed by exactly the certificates (SHA-256, hex) the installed
 * app has, or by a single newer key whose rotation lineage [apkHistory] (Android's proven signing history, which
 * includes the signing key itself) also includes the installed app's single key. Android verifies the lineage
 * itself and refuses a downgrade to an older key when it installs.
 */
fun checkSignature(
    ourPackage: String,
    ourCerts: Set<String>,
    apkPackage: String?,
    apkCerts: Set<String>,
    apkHistory: List<String> = emptyList(),
): SignatureCheck = when {
    apkPackage != ourPackage -> SignatureCheck.WRONG_PACKAGE
    apkCerts.isEmpty() || ourCerts.isEmpty() -> SignatureCheck.NO_SIGNATURE
    apkCerts == ourCerts -> SignatureCheck.OK
    rotatedFrom(ourCerts, apkCerts, apkHistory) -> SignatureCheck.OK
    else -> SignatureCheck.WRONG_SIGNER
}

private fun rotatedFrom(ourCerts: Set<String>, apkCerts: Set<String>, apkHistory: List<String>): Boolean {
    if (ourCerts.size != 1 || apkCerts.size != 1 || apkHistory.size < 2) return false
    val ourIdx = apkHistory.indexOf(ourCerts.single())
    val apkIdx = apkHistory.indexOf(apkCerts.single())
    return ourIdx >= 0 && apkIdx > ourIdx
}

const val DAY_MS = 24 * 3600_000L

/** The automatic check is on and none has been made in the last day (a clock set back counts as due). */
fun autoCheckDue(enabled: Boolean, lastCheckMs: Long, nowMs: Long): Boolean =
    enabled && (nowMs < lastCheckMs || nowMs - lastCheckMs >= DAY_MS)

/** The notices (markdown) as plain text for the sheet: no table pipes, backticks, link syntax or angle brackets. */
fun plainNotice(md: String): String {
    val out = ArrayList<String>()
    for (raw in md.lines()) {
        var line = raw.trimEnd()
        if (line.startsWith("|")) {
            if (line.replace("|", "").replace("-", "").replace(":", "").isBlank()) continue
            line = line.trim('|').split('|').joinToString(" - ") { it.trim() }
        }
        if (line.startsWith("#")) line = line.trimStart('#').trimStart()
        line = line.replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1").replace("`", "")
            .replace(Regex("<(https?://[^>]*)>"), "$1")
        out += line
    }
    return out.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
}
