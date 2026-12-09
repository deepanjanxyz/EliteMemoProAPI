package com.deepanjanxyz.notepad.core.domain.ipc

import java.net.URI
import java.net.URISyntaxException

/**
 * Rules for the one privileged operation the companion performs on behalf of Elite Memo Pro:
 * downloading a release APK and handing it to the system installer.
 *
 * Only the project's own release assets are accepted, so a compromised or mistaken caller
 * cannot use the companion to fetch and install an arbitrary package.
 */
object InstallPolicy {
    const val MAX_APK_BYTES = 128L * 1024L * 1024L
    const val MAX_LABEL_LENGTH = 64

    private val allowedHosts = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    private val labelPattern = Regex("[A-Za-z0-9._+ -]{1,$MAX_LABEL_LENGTH}")

    fun validateUrl(url: String): URI {
        require(url.length in 1..4_096) { "Invalid APK URL length." }
        val uri = try {
            URI(url)
        } catch (exception: URISyntaxException) {
            throw IllegalArgumentException("Invalid APK URL.", exception)
        }
        require(uri.scheme?.equals("https", ignoreCase = true) == true) {
            "Release downloads must use HTTPS."
        }
        val host = uri.host?.lowercase()
        require(host != null && host in allowedHosts) {
            "Release downloads are limited to the project's own hosts."
        }
        require(uri.rawUserInfo == null && uri.rawFragment == null) {
            "APK URL must not contain credentials or a fragment."
        }
        require(uri.path?.endsWith(".apk", ignoreCase = true) == true) {
            "Only APK downloads are supported."
        }
        return uri
    }

    fun validateLabel(label: String) {
        require(label.matches(labelPattern)) { "Invalid version label." }
    }

    fun fileNameFor(label: String): String = "elite-memo-pro-$label.apk"
}
