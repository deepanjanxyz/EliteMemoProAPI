package com.deepanjanxyz.notepad.core.ipc

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.deepanjanxyz.notepad.core.domain.ipc.InstallPolicy
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject
import javax.net.ssl.HttpsURLConnection

/**
 * One update of an in-flight installation, streamed back to Elite Memo Pro so it can draw a
 * real progress bar. The main app never touches the network; it only renders these events.
 *
 * [stage] is one of `downloading`, `verifying` or `ready`. [totalBytes] is -1 when the server
 * did not send a `Content-Length`. [path] is where the APK is staged, which is kept per version
 * label so two channels never overwrite each other.
 */
data class InstallProgress(
    val stage: String,
    val bytesRead: Long,
    val totalBytes: Long,
    val path: String
)

/** Raised when Android has not allowed this app to install packages yet. */
class InstallPermissionRequiredException :
    IOException("Allow installs for the companion app, then try again.")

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
        if (!isInstallAllowed()) throw InstallPermissionRequiredException()
        val fileName = InstallPolicy.fileNameFor(versionLabel)
        val apk = download(uri.toString(), fileName, directoryFor(versionLabel), onProgress)
        onProgress(InstallProgress(VERIFYING, apk.length(), apk.length(), apk.absolutePath))
        verifyAgainstManifest(apk, uri.toString())
        verifySignedByReleaseCertificate(apk)
        onProgress(InstallProgress(READY, apk.length(), apk.length(), apk.absolutePath))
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
     * Checks the download against the release's own manifest before anything else: the sha256
     * catches a truncated or corrupted file, and the versionCode stops a downgrade from being
     * installed over a newer build.
     */
    @Suppress("DEPRECATION")
    private fun verifyAgainstManifest(apk: File, apkUrl: String) {
        val manifest = fetchManifest(apkUrl) ?: return
        val entry = findEntry(manifest, apk.name) ?: return
        val expected = entry.optString("sha256")
        if (expected.isNotEmpty()) {
            val actual = sha256Of(apk)
            if (!actual.equals(expected, ignoreCase = true)) {
                apk.delete()
                throw IOException("The download did not match the release hash.")
            }
        }
        val incoming = entry.optInt("versionCode", 0)
        val installed = runCatching {
            appContext.packageManager.getPackageInfo(TARGET_PACKAGE, 0).versionCode
        }.getOrDefault(0)
        if (incoming > 0 && installed > 0 && incoming <= installed) {
            apk.delete()
            throw IOException("That build is not newer than the one installed.")
        }
    }

    private fun fetchManifest(apkUrl: String): JSONObject? = runCatching {
        val manifestUrl = apkUrl.substringBeforeLast('/') + "/" + MANIFEST_NAME
        val connection = URL(manifestUrl).openConnection() as HttpsURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.requestMethod = "GET"
        val body = connection.inputStream.bufferedReader().use { it.readText() }
        connection.disconnect()
        JSONObject(body)
    }.getOrNull()

    private fun findEntry(manifest: JSONObject, fileName: String): JSONObject? {
        listOf("app", "api").forEach { key ->
            val entry = manifest.optJSONObject(key) ?: return@forEach
            if (entry.optString("file") == fileName) return entry
        }
        return null
    }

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

    /**
     * A separate cache directory per version label, so the stable, beta and alpha builds never
     * clobber each other and a retry always starts from a clean folder.
     */
    private fun directoryFor(versionLabel: String): File =
        File(File(appContext.cacheDir, RELEASE_DIRECTORY), sanitize(versionLabel))

    private fun sanitize(versionLabel: String): String {
        val cleaned = versionLabel.map { character ->
            if (character.isLetterOrDigit() || character in "._-") character else '-'
        }.joinToString("").trim('-', '.', '_')
        return cleaned.take(MAX_FOLDER_LENGTH).ifBlank { "release" }
    }

    private fun download(
        url: String,
        fileName: String,
        directory: File,
        onProgress: (InstallProgress) -> Unit
    ): File {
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
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: -1L
            var written = 0L
            var reported = 0L
            onProgress(InstallProgress(DOWNLOADING, 0L, total, target.absolutePath))
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        written += read
                        if (written > InstallPolicy.MAX_APK_BYTES) {
                            target.delete()
                            throw IOException("The release APK is larger than allowed.")
                        }
                        output.write(buffer, 0, read)
                        if (written - reported >= PROGRESS_STEP_BYTES) {
                            reported = written
                            onProgress(
                                InstallProgress(DOWNLOADING, written, total, target.absolutePath)
                            )
                        }
                    }
                }
            }
            if (written == 0L) throw IOException("The release APK was empty.")
            onProgress(InstallProgress(DOWNLOADING, written, total, target.absolutePath))
            return target
        } catch (exception: IOException) {
            runCatching { target.delete() }
            throw exception
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val RELEASE_DIRECTORY = "releases"
        const val DOWNLOADING = "downloading"
        const val VERIFYING = "verifying"
        const val READY = "ready"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 30_000
        const val BUFFER_SIZE = 8 * 1_024
        const val PROGRESS_STEP_BYTES = 256 * 1_024L
        const val MAX_FOLDER_LENGTH = 40
    }
}

private const val TARGET_PACKAGE = "com.deepanjanxyz.notepad"
private const val MANIFEST_NAME = "update.json"
private const val TIMEOUT_MS = 15_000
