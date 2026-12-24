package com.deepanjanxyz.notepad.core.ipc

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.FileProvider
import com.deepanjanxyz.notepad.core.domain.ipc.InstallPolicy
import java.io.File
import java.io.IOException
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** One step of an install, streamed back to Elite Memo Pro while the download runs. */
data class InstallProgress(
    val stage: String,
    val bytes: Long,
    val total: Long,
    val path: String
)

/** Raised before anything is downloaded when the companion may not install packages. */
class InstallPermissionRequiredException :
    IOException("Allow Elite Memo Pro API to install unknown apps first.")

/**
 * Downloads a release APK and hands it to the system installer.
 *
 * Elite Memo Pro has no network permission and cannot install packages itself, so both
 * steps live here. The install dialog is still shown by Android: the user confirms every
 * installation, and this class never installs anything silently.
 */
class ReleaseInstaller(context: Context) {
    private val appContext = context.applicationContext

    fun install(
        apkUrl: String,
        versionLabel: String,
        onProgress: (InstallProgress) -> Unit = {}
    ) {
        val uri = InstallPolicy.validateUrl(apkUrl)
        InstallPolicy.validateLabel(versionLabel)
        // Report the permission step as its own stage so the app can show a clear notice
        // instead of a spinner that never finishes.
        if (!isInstallAllowed()) {
            onProgress(InstallProgress("permission", 0L, -1L, ""))
            throw InstallPermissionRequiredException()
        }
        val apk = download(uri.toString(), InstallPolicy.fileNameFor(versionLabel), onProgress)
        onProgress(InstallProgress("verifying", apk.length(), apk.length(), apk.absolutePath))
        verifyRelease(apk, uri.toString())
        verifySignedByReleaseCertificate(apk)
        onProgress(InstallProgress("ready", apk.length(), apk.length(), apk.absolutePath))
        val contentUri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.releases",
            apk
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(contentUri, APK_MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        appContext.startActivity(intent)
    }

    /**
     * Checks the downloaded APK against the release's SHA256SUMS file and its own
     * versionCode before launching the system installer.
     */
    @Suppress("DEPRECATION")
    private fun verifyRelease(apk: File, apkUrl: String) {
        val assetName = assetFileNameFromUrl(apkUrl)
        val expected = fetchExpectedSha256(apkUrl, assetName)
        if (expected != null) {
            val actual = sha256Of(apk)
            if (!actual.equals(expected, ignoreCase = true)) {
                apk.delete()
                throw IOException("The download did not match the SHA256SUMS checksum.")
            }
        }
        val incoming = archiveVersionCode(apk)
        val installed = installedVersionCode(TARGET_PACKAGE)
        if (incoming > 0L && installed > 0L && incoming <= installed) {
            apk.delete()
            throw IOException("That build is not newer than the one installed.")
        }
    }

    private fun assetFileNameFromUrl(apkUrl: String): String {
        val raw = apkUrl.substringAfterLast('/').substringBefore('?')
        return runCatching { URLDecoder.decode(raw, Charsets.UTF_8.name()) }.getOrDefault(raw)
    }

    private fun fetchExpectedSha256(apkUrl: String, assetName: String): String? = runCatching {
        val sumsUrl = apkUrl.substringBeforeLast('/') + "/" + CHECKSUMS_NAME
        val connection = URL(sumsUrl).openConnection() as HttpsURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.requestMethod = "GET"
        try {
            if (connection.responseCode !in 200..299) return@runCatching null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseSha256Sums(body, assetName)
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun parseSha256Sums(body: String, assetName: String): String? {
        val target = assetName.removePrefix("./")
        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(Regex("\\s+"), limit = 2)
            if (parts.size < 2) continue
            val hash = parts[0].trim()
            val file = parts[1].trim().removePrefix("*").removePrefix("./")
            if (hash.length == 64 && hash.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                if (file == target || file.equals(target, ignoreCase = true)) {
                    return hash
                }
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun archiveVersionCode(apk: File): Long {
        val info = appContext.packageManager.getPackageArchiveInfo(apk.absolutePath, 0) ?: return 0L
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    @Suppress("DEPRECATION")
    private fun installedVersionCode(packageName: String): Long = runCatching {
        val info = appContext.packageManager.getPackageInfo(packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }.getOrDefault(0L)

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    /**
     * The downloaded APK must carry the same certificate as this companion, which is the same
     * one that signs Elite Memo Pro. Anything else is deleted before the installer is shown,
     * so a tampered download can never reach the user's device.
     */
    @Suppress("DEPRECATION")
    private fun verifySignedByReleaseCertificate(apk: File) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val archive = appContext.packageManager
            .getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw IOException("The downloaded file is not a valid APK.")
        val candidate = signerFingerprints(archive)
        val own = signerFingerprints(
            appContext.packageManager.getPackageInfo(appContext.packageName, flags)
        )
        if (candidate.isEmpty() || candidate != own) {
            apk.delete()
            throw IOException("The downloaded APK is not signed with the release certificate.")
        }
    }

    @Suppress("DEPRECATION")
    private fun signerFingerprints(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }.orEmpty()
        return signatures.mapTo(mutableSetOf()) { signature ->
            MessageDigest.getInstance("SHA-256")
                .digest(signature.toByteArray())
                .joinToString("") { byte -> "%02X".format(byte) }
        }
    }

    fun isInstallAllowed(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    private fun download(
        url: String,
        fileName: String,
        onProgress: (InstallProgress) -> Unit
    ): File {
        val directory = File(appContext.cacheDir, RELEASE_DIRECTORY)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("The release cache directory could not be created.")
        }
        val target = File(directory, fileName)
        if (target.exists()) target.delete()

        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "EliteMemoCore")

        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IOException("The release download failed with HTTP $status.")
            }
            val total = connection.contentLengthLong.takeIf { it > 0L } ?: -1L
            var written = 0L
            var lastEmit = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        written += read
                        if (written > InstallPolicy.MAX_APK_BYTES) {
                            throw IOException("The release APK is larger than allowed.")
                        }
                        output.write(buffer, 0, read)
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastEmit >= PROGRESS_INTERVAL_MS) {
                            lastEmit = now
                            onProgress(
                                InstallProgress(
                                    "downloading",
                                    written,
                                    total,
                                    target.absolutePath
                                )
                            )
                        }
                    }
                }
            }
            if (written == 0L) throw IOException("The release APK was empty.")
            onProgress(InstallProgress("downloading", written, total, target.absolutePath))
            return target
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val RELEASE_DIRECTORY = "releases"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val BUFFER_SIZE = 8 * 1_024
        const val PROGRESS_INTERVAL_MS = 150L
    }
}

private const val TARGET_PACKAGE = "com.deepanjanxyz.notepad"
private const val CHECKSUMS_NAME = "SHA256SUMS"
private const val TIMEOUT_MS = 15_000
