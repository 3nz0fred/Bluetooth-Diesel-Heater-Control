package com.dieselheater.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val REPO_URL = "https://github.com/3nz0fred/Bluetooth-Diesel-Heater-Control"
const val CHANGELOG_URL = "$REPO_URL/blob/main/CHANGELOG.md"
const val ISSUES_URL = "$REPO_URL/issues"
private const val LATEST_URL = "https://api.github.com/repos/3nz0fred/Bluetooth-Diesel-Heater-Control/releases/latest"

/** What asking for the newest release gave. */
sealed interface ReleaseResult {
    data class Ok(val release: ReleaseParse) : ReleaseResult
    data object RateLimited : ReleaseResult
    data object NoReleases : ReleaseResult
    data object Offline : ReleaseResult
    data class Failed(val detail: String) : ReleaseResult
}

/** Where the newest release comes from: GitHub, or a fake in tests. */
interface ReleaseSource {
    suspend fun latest(): ReleaseResult
}

class GitHubReleaseSource(private val url: String = LATEST_URL, private val beta: Boolean = false) : ReleaseSource {
    override suspend fun latest(): ReleaseResult = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val endpoint = if (beta) url.removeSuffix("/latest") + "?per_page=30" else url
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "BluetoothDieselHeaterControl-Android")
            }
            when (val code = conn.responseCode) {
                200 -> ReleaseResult.Ok(channelRelease(conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }, beta))
                403, 429 -> ReleaseResult.RateLimited
                404 -> ReleaseResult.NoReleases
                else -> ReleaseResult.Failed("GitHub answered $code")
            }
        } catch (e: IOException) {
            ReleaseResult.Offline
        } catch (e: SecurityException) {
            ReleaseResult.Failed("The app is not allowed to use the network")
        } finally {
            conn?.disconnect()
        }
    }
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val version: String) : UpdateState
    data class Available(val info: ReleaseInfo) : UpdateState
    data class Downloading(val info: ReleaseInfo, val done: Long, val total: Long) : UpdateState
    data class Ready(val info: ReleaseInfo, val file: File) : UpdateState
    /** [info] is kept when the release itself is known (a failed download can be tried again). */
    data class Failed(val message: String, val info: ReleaseInfo? = null) : UpdateState
}

const val MSG_OFFLINE = "Couldn't reach GitHub. Check the phone's internet connection and try again."
const val MSG_RATE_LIMITED = "GitHub is limiting update checks from this connection right now. Try again in a little while."

/** The largest update file the app will download. A real APK is a few megabytes. */
const val MAX_DOWNLOAD_BYTES = 50L * 1024 * 1024
const val MSG_TOO_LARGE = "The update file is larger than expected — not installed."

/** An advertised size (release JSON or Content-Length) is acceptable. Unknown (null or negative) is allowed here and checked while streaming. */
fun isDownloadSizeAllowed(advertised: Long?): Boolean = advertised == null || advertised < 0 || advertised <= MAX_DOWNLOAD_BYTES

/** More bytes have been written than the limit allows. */
fun exceedsLimit(written: Long): Boolean = written > MAX_DOWNLOAD_BYTES

private class DownloadTooLarge : IOException(MSG_TOO_LARGE)

/**
 * Checks for a newer release, downloads its APK into the app's cache, verifies it is signed like this app and hands it
 * to Android's installer. All state is in [state]; nothing here touches the heater.
 */
class Updater(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val source: () -> ReleaseSource,
    private val installedVersion: String,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var job: Job? = null

    /** Set when "Download and install" was tapped: the screen then starts the installer once the file is verified. */
    @Volatile var installWhenReady = false

    val busy: Boolean get() = _state.value.let { it is UpdateState.Checking || it is UpdateState.Downloading }

    /** Ask for the newest release. [silent]: a failure or "up to date" leaves no trace (the automatic check). */
    fun resetChannel() {
        if (busy) return
        installWhenReady = false
        _state.value = UpdateState.Idle
    }

    suspend fun check(silent: Boolean = false) {
        if (busy) return
        val before = _state.value
        _state.value = UpdateState.Checking
        val result = try {
            source().latest()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ReleaseResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        val failure: String? = when (result) {
            is ReleaseResult.Ok -> when (val r = result.release) {
                is ReleaseParse.Found ->
                    if (isNewerVersion(r.info.version, installedVersion)) { _state.value = UpdateState.Available(r.info); return }
                    else { _state.value = if (silent) before else UpdateState.UpToDate(installedVersion); return }
                is ReleaseParse.NoApk ->
                    if (isNewerVersion(r.version, installedVersion)) "Version ${r.version} is out, but it has no installable file yet. Try again later."
                    else { _state.value = if (silent) before else UpdateState.UpToDate(installedVersion); return }
                ReleaseParse.Invalid -> "GitHub's answer wasn't understood. Try again later."
            }
            ReleaseResult.RateLimited -> MSG_RATE_LIMITED
            ReleaseResult.NoReleases -> "No releases were found."
            ReleaseResult.Offline -> MSG_OFFLINE
            is ReleaseResult.Failed -> "Couldn't check for updates (${result.detail})."
        }
        _state.value = if (silent) before else UpdateState.Failed(failure ?: "")
    }

    fun checkAsync(silent: Boolean = false) {
        if (busy) return
        job = scope.launch { check(silent) }
    }

    /** Download the APK of [info] and verify it; the state ends as [UpdateState.Ready] or [UpdateState.Failed]. */
    fun download(info: ReleaseInfo) {
        if (busy) return
        if (!isDownloadSizeAllowed(info.sizeBytes)) {
            _state.value = UpdateState.Failed(MSG_TOO_LARGE)
            return
        }
        _state.value = UpdateState.Downloading(info, 0, info.sizeBytes)
        job = scope.launch {
            val dir = File(ctx.cacheDir, UPDATE_DIR).apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val target = File(dir, "BluetoothDieselHeaterControl-update.apk")
            val part = File(dir, "download.part")
            try {
                withContext(Dispatchers.IO) { fetch(info, part) }
                if (!part.renameTo(target)) throw IOException("could not store the download")
                val problem = withContext(Dispatchers.IO) { verify(ctx, target) }
                if (problem != null) {
                    target.delete()
                    _state.value = UpdateState.Failed(problem)
                } else {
                    _state.value = UpdateState.Ready(info, target)
                }
            } catch (e: CancellationException) {
                part.delete()
                throw e
            } catch (e: DownloadTooLarge) {
                part.delete()
                _state.value = UpdateState.Failed(MSG_TOO_LARGE)
            } catch (e: IOException) {
                part.delete()
                _state.value = UpdateState.Failed(
                    if (e is java.net.UnknownHostException || e is java.net.SocketException || e is java.net.SocketTimeoutException) MSG_OFFLINE
                    else "The download failed (${e.message ?: "unknown error"}). Try again.",
                    info,
                )
            }
        }
    }

    private suspend fun fetch(info: ReleaseInfo, to: File) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "BluetoothDieselHeaterControl-Android")
            }
            val code = conn.responseCode
            if (conn.url.protocol != "https" || !isAllowedDownloadUrl(conn.url.toString())) {
                throw IOException("the download was not from a trusted GitHub host")
            }
            if (code == 403 || code == 429) throw IOException("GitHub is limiting downloads right now")
            if (code != 200) throw IOException("GitHub answered $code")
            if (!isDownloadSizeAllowed(conn.contentLengthLong)) throw DownloadTooLarge()
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes
            var done = 0L
            var lastReport = 0L
            conn.inputStream.use { input ->
                to.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        currentCoroutineContext().ensureActive()
                        out.write(buf, 0, n)
                        done += n
                        if (exceedsLimit(done)) throw DownloadTooLarge()
                        if (done - lastReport >= 128 * 1024 || done == total) {
                            lastReport = done
                            _state.value = UpdateState.Downloading(info, done, total)
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("the download was cut short")
        } finally {
            conn?.disconnect()
        }
    }

    fun reset() {
        if (!busy) _state.value = UpdateState.Idle
    }

    fun cancel() {
        job?.cancel()
        _state.value = UpdateState.Idle
        installWhenReady = false
    }

    companion object {
        const val UPDATE_DIR = "updates"

        private fun sha256(sig: Signature): String =
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }

        /** Null when [apk] is this app's own package signed with this app's certificates; otherwise what to tell the user. */
        @Suppress("DEPRECATION")
        fun verify(ctx: Context, apk: File): String? {
            val pm = ctx.packageManager
            val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
            val ours = try {
                pm.getPackageInfo(ctx.packageName, flags)
            } catch (e: PackageManager.NameNotFoundException) {
                return "The installed app could not be read, so the update was not trusted."
            }
            val theirs = try {
                pm.getPackageArchiveInfo(apk.path, flags)
            } catch (e: Exception) {
                null
            } ?: return "The downloaded file is not a valid app, so it was not installed."
            if (theirs.longVersionCode < ours.longVersionCode) {
                return "The downloaded version is older than the installed app, so it was not installed."
            }
            fun certs(i: android.content.pm.PackageInfo): Set<String> {
                val fromInfo = i.signingInfo?.apkContentsSigners.orEmpty().map(::sha256).toSet()
                if (fromInfo.isNotEmpty()) return fromInfo
                return i.signatures.orEmpty().map(::sha256).toSet()
            }
            // the APK's key rotation lineage (empty when it was never rotated)
            val history = theirs.signingInfo
                ?.takeIf { it.hasPastSigningCertificates() }
                ?.signingCertificateHistory.orEmpty().map(::sha256)
            return when (checkSignature(ctx.packageName, certs(ours), theirs.packageName, certs(theirs), history)) {
                SignatureCheck.OK -> null
                SignatureCheck.WRONG_PACKAGE -> "The downloaded file is a different app, so it was not installed."
                SignatureCheck.NO_SIGNATURE -> "The downloaded file is not signed, so it was not installed."
                SignatureCheck.WRONG_SIGNER -> "The downloaded file is not signed with this app's key, so it was not installed."
            }
        }

        /** The "install unknown apps" switch for this app is on. */
        fun mayInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

        /** Android's page for allowing this app to install apps. */
        fun allowInstallIntent(ctx: Context): Intent =
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))

        /** The installer screen for [apk]: Android asks the user to confirm. */
        fun installIntent(ctx: Context, apk: File): Intent {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", apk)
            return Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
