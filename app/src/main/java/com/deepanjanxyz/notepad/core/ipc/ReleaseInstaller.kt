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
import javax.net.ssl.HttpsURLConnection

/**
 * Downloads a release APK and hands it to the system installer.
 *
 * Elite Memo Pro has no network permission and cannot install packages itself, so both
 * steps live here. The install dialog is still shown by Android: the user confirms every
 * installation, and this class never installs anything silently.
 */
class ReleaseInstaller(context: Context) {
    private val appContext = context.applicationContext

    fun install(apkUrl: String, versionLabel: String) {
        val uri = InstallPolicy.validateUrl(apkUrl)
        InstallPolicy.validateLabel(versionLabel)
        val apk = download(uri.toString(), InstallPolicy.fileNameFor(versionLabel))
        verifySignedByReleaseCertificate(apk)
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

    private fun download(url: String, fileName: String): File {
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
            var written = 0L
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
                    }
                }
            }
            if (written == 0L) throw IOException("The release APK was empty.")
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
    }
}
