package com.dieselheater.app.update

import com.dieselheater.app.ui.EmptySnapshot
import com.dieselheater.core.controller.Snapshot
import com.dieselheater.core.programs.ProgramStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UpdateLogicTest {
    @Test
    fun betaRemarksAreDistinct() {
        val remarks = com.dieselheater.app.ui.screens.betaRemarks
        assertEquals(10, remarks.size)
        assertEquals(10, remarks.filter { it.isNotBlank() }.distinct().size)
    }

    @Test
    fun bothBetaPreferencesAreRequired() {
        assertFalse(BetaPreferences().enabled)
        assertFalse(BetaPreferences(requested = true).enabled)
        assertFalse(BetaPreferences(acknowledged = true).enabled)
        assertTrue(BetaPreferences(requested = true, acknowledged = true).enabled)
    }

    @Test
    fun betaChannelOrdersNumericBuildsAndRespectsStable() {
        fun row(v: String) = """{"tag_name":"v$v","prerelease":true,"assets":[{"name":"BluetoothDieselHeaterControl-$v.apk","browser_download_url":"https://github.com/test/a.apk"}]}"""
        val newer = row("3.4.0-beta.10")
        val older = row("3.4.0-beta.2")
        assertEquals(ReleaseParse.Invalid, channelRelease(newer, false))
        assertEquals("3.4.0-beta.10", (channelRelease("[$newer,$older]", true) as ReleaseParse.Found).info.version)
        assertTrue(isNewerVersion("3.4.0", "3.4.0-beta.10"))
        assertFalse(isNewerVersion("3.4.0-beta.10", "3.4.0"))
    }

    @Test
    fun versions_compare_numerically_not_as_text() {
        assertTrue(isNewerVersion("1.0.10", "1.0.9"))
        assertTrue(isNewerVersion("2.0.0", "1.0.3"))
        assertTrue(isNewerVersion("v2.0.0", "1.9.9"))
        assertTrue(isNewerVersion("1.1", "1.0.9"))
        assertFalse(isNewerVersion("1.0.3", "1.0.3"))
        assertFalse(isNewerVersion("1.0", "1.0.0"))
        assertFalse(isNewerVersion("1.0.2", "1.0.3"))
    }

    @Test
    fun a_prerelease_is_older_than_its_release_and_junk_is_never_newer() {
        assertTrue(isNewerVersion("2.0.0", "2.0.0-beta1"))
        assertFalse(isNewerVersion("2.0.0-beta1", "2.0.0"))
        assertTrue(isNewerVersion("2.0.1-beta1", "2.0.0"))
        assertFalse(isNewerVersion("latest", "1.0.0"))
        assertFalse(isNewerVersion("", "1.0.0"))
        assertFalse(isNewerVersion("1.0.1", "garbage"))
        assertNull(parseVersion("1..2"))
        assertNull(parseVersion("1.2.x"))
    }

    private fun release(tag: String = "v2.0.0", vararg assets: Pair<String, String>, draft: Boolean = false, body: String? = "Notes") =
        buildString {
            append("""{"tag_name":"$tag","draft":$draft,"body":${if (body == null) "null" else "\"$body\""},"assets":[""")
            append(assets.joinToString(",") { (n, u) -> """{"name":"$n","browser_download_url":"$u","size":1234}""" })
            append("]}")
        }

    @Test
    fun the_apk_asset_is_picked_by_name() {
        val json = release(
            "v2.0.0",
            "BluetoothDieselHeaterControl-2.0.0.apk.sha256" to "https://github.com/sum", "notes.txt" to "https://github.com/n",
            "BluetoothDieselHeaterControl-1.9.0.apk" to "https://github.com/old", "BluetoothDieselHeaterControl-2.0.0.apk" to "https://github.com/new",
        )
        val r = parseRelease(json) as ReleaseParse.Found
        assertEquals("2.0.0", r.info.version)
        assertEquals("https://github.com/new", r.info.apkUrl)
        assertEquals("BluetoothDieselHeaterControl-2.0.0.apk", r.info.apkName)
        assertEquals("Notes", r.info.notes)
        assertEquals(1234L, r.info.sizeBytes)
    }

    @Test
    fun any_sunster_apk_is_the_fallback_but_others_are_not_taken() {
        val one = parseRelease(release("v2.0.0", "BluetoothDieselHeaterControl-2.0.0-universal.apk" to "https://github.com/u")) as ReleaseParse.Found
        assertEquals("https://github.com/u", one.info.apkUrl)
        assertTrue(parseRelease(release("v2.0.0", "other.apk" to "https://github.com/o", "BluetoothDieselHeaterControl-2.0.0.zip" to "https://github.com/z")) is ReleaseParse.NoApk)
        assertTrue(parseRelease(release("v2.0.0")) is ReleaseParse.NoApk)
    }

    @Test
    fun a_non_https_or_untrusted_host_download_address_is_refused() {
        assertTrue(parseRelease(release("v2.0.0", "BluetoothDieselHeaterControl-2.0.0.apk" to "http://github.com/a")) is ReleaseParse.NoApk)
        assertTrue(parseRelease(release("v2.0.0", "BluetoothDieselHeaterControl-2.0.0.apk" to "https://evil.example/a")) is ReleaseParse.NoApk)
        assertTrue(parseRelease(release("v2.0.0", "BluetoothDieselHeaterControl-2.0.0.apk" to "https://github.com@evil.example/a")) is ReleaseParse.NoApk)
    }

    @Test
    fun a_draft_bad_json_or_missing_tag_is_invalid() {
        assertTrue(parseRelease(release("v2.0.0", "BluetoothDieselHeaterControl-2.0.0.apk" to "https://github.com/a", draft = true)) is ReleaseParse.Invalid)
        assertTrue(parseRelease("not json") is ReleaseParse.Invalid)
        assertTrue(parseRelease("[]") is ReleaseParse.Invalid)
        assertTrue(parseRelease("""{"assets":[]}""") is ReleaseParse.Invalid)
        assertTrue(parseRelease(release("nonsense", "BluetoothDieselHeaterControl-2.0.0.apk" to "https://github.com/a")) is ReleaseParse.Invalid)
    }

    @Test
    fun missing_notes_become_empty() {
        val r = parseRelease(release("v2.0.0", "BluetoothDieselHeaterControl-2.0.0.apk" to "https://github.com/a", body = null)) as ReleaseParse.Found
        assertEquals("", r.info.notes)
    }

    private fun snap(program: ProgramStatus? = null, exitPending: Boolean = false): Snapshot =
        EmptySnapshot.copy(program = program, exitPending = exitPending)

    private fun status(program: String? = null, emergency: String? = null, finishing: String? = null) =
        ProgramStatus(program, null, null, null, null, emergency, finishing, null)

    @Test
    fun updating_is_allowed_when_nothing_is_happening() {
        assertNull(updateBlock(snap()))
        assertNull(updateBlock(snap(status())))
    }

    @Test
    fun updating_is_refused_during_a_programme_an_emergency_stop_or_an_exit() {
        assertNotNull(updateBlock(snap(status(program = "turbo"))))
        assertNotNull(updateBlock(snap(status(emergency = "sending"))))
        assertNotNull(updateBlock(snap(status(finishing = "stop"))))
        assertNotNull(updateBlock(snap(exitPending = true)))
    }

    @Test
    fun an_emergency_stop_that_has_settled_does_not_block() {
        assertNull(updateBlock(snap(status(emergency = "confirmed"))))
    }

    @Test
    fun the_signature_must_match_the_installed_app() {
        val a = setOf("aa11")
        assertEquals(SignatureCheck.OK, checkSignature("p", a, "p", setOf("aa11")))
        assertEquals(SignatureCheck.WRONG_PACKAGE, checkSignature("p", a, "q", a))
        assertEquals(SignatureCheck.WRONG_PACKAGE, checkSignature("p", a, null, a))
        assertEquals(SignatureCheck.WRONG_SIGNER, checkSignature("p", a, "p", setOf("bb22")))
        assertEquals(SignatureCheck.WRONG_SIGNER, checkSignature("p", a, "p", setOf("aa11", "bb22")))
        assertEquals(SignatureCheck.NO_SIGNATURE, checkSignature("p", a, "p", emptySet()))
        assertEquals(SignatureCheck.NO_SIGNATURE, checkSignature("p", emptySet(), "p", setOf("aa11")))
    }

    @Test
    fun a_key_rotated_forward_from_ours_is_accepted() {
        val old = setOf("aa11")
        // signed by the new key, whose lineage starts at our key
        assertEquals(SignatureCheck.OK, checkSignature("p", old, "p", setOf("bb22"), listOf("aa11", "bb22")))
        // a lineage that does not include our key
        assertEquals(SignatureCheck.WRONG_SIGNER, checkSignature("p", old, "p", setOf("bb22"), listOf("cc33", "bb22")))
        // the lineage must include the key that actually signed it
        assertEquals(SignatureCheck.WRONG_SIGNER, checkSignature("p", old, "p", setOf("bb22"), listOf("aa11", "cc33")))
        // an installed app already on the new key keeps updating normally
        assertEquals(SignatureCheck.OK, checkSignature("p", setOf("bb22"), "p", setOf("bb22"), listOf("aa11", "bb22")))
        // never accept an update signed by an older key in our own lineage
        assertEquals(SignatureCheck.WRONG_SIGNER, checkSignature("p", setOf("bb22"), "p", setOf("aa11"), emptyList()))
        assertEquals(SignatureCheck.WRONG_SIGNER, checkSignature("p", setOf("bb22"), "p", setOf("aa11"), listOf("aa11", "bb22")))
    }

    @Test
    fun the_automatic_check_runs_at_most_once_a_day_and_only_when_on() {
        val day = 24 * 3600_000L
        assertFalse(autoCheckDue(false, 0, 10 * day))
        assertTrue(autoCheckDue(true, 0, 10 * day))
        assertFalse(autoCheckDue(true, 10 * day - 1000, 10 * day))
        assertTrue(autoCheckDue(true, 9 * day, 10 * day))
        assertTrue(autoCheckDue(true, 20 * day, 10 * day))        // the clock went back: check again
    }

    @Test
    fun notices_markdown_is_made_readable() {
        val md = "# Third-party notices\n\nSee [LICENSE](LICENSE) and <https://a.b/c>.\n\n| Component | Version |\n|---|---|\n| `kotlin` | 2.4 |\n"
        val out = plainNotice(md)
        assertTrue(out.startsWith("Third-party notices"))
        assertTrue(out.contains("See LICENSE and https://a.b/c."))
        assertTrue(out.contains("kotlin - 2.4"))
        assertFalse(out.contains("|"))
        assertFalse(out.contains("`"))
    }

    @Test
    fun the_download_is_capped_at_fifty_megabytes() {
        assertEquals(50L * 1024 * 1024, MAX_DOWNLOAD_BYTES)
        assertTrue(isDownloadSizeAllowed(null))                 // size not advertised: checked while streaming
        assertTrue(isDownloadSizeAllowed(-1L))
        assertTrue(isDownloadSizeAllowed(MAX_DOWNLOAD_BYTES))
        assertFalse(isDownloadSizeAllowed(MAX_DOWNLOAD_BYTES + 1))
        assertFalse(exceedsLimit(MAX_DOWNLOAD_BYTES))
        assertTrue(exceedsLimit(MAX_DOWNLOAD_BYTES + 1))
    }
}
