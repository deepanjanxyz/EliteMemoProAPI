package com.deepanjanxyz.notepad.core.ipc

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import com.deepanjanxyz.notepad.core.domain.ipc.InstallPolicy
import java.io.File
import java.io.IOException
import java.net.URL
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
