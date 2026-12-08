package com.deepanjanxyz.notepad.core.ipc

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.deepanjanxyz.notepad.core.domain.ipc.CallerSigningIdentity
import com.deepanjanxyz.notepad.core.domain.ipc.CallerTrustPolicy
import com.deepanjanxyz.notepad.core.domain.ipc.TrustedCallerIdentity
import java.security.MessageDigest

class CallerCertificateVerifier(
    private val context: Context,
    configuredFingerprints: Set<String>
) {
    private val trustPolicy = CallerTrustPolicy(
        supportedPackageName = SUPPORTED_PACKAGE,
        configuredCertificateFingerprints = configuredFingerprints
    )

    fun verifyCallingUid(uid: Int): TrustedCallerIdentity? {
        val packages = context.packageManager.getPackagesForUid(uid)?.toSet().orEmpty()
        if (packages != setOf(SUPPORTED_PACKAGE)) return null
        return inspectInstalledPackage(packages)
    }

    fun inspectSupportedPackage(): TrustedCallerIdentity? =
        inspectInstalledPackage(setOf(SUPPORTED_PACKAGE))

    private fun inspectInstalledPackage(packagesForUid: Set<String>): TrustedCallerIdentity? {
        val packageInfo = packageInfo() ?: return null
        val currentSigners: Set<String>
        val signingHistory: Set<String>
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = packageInfo.signingInfo ?: return null
            currentSigners = signingInfo.apkContentsSigners.orEmpty()
                .map(::fingerprint)
                .toSet()
            signingHistory = if (signingInfo.hasMultipleSigners()) {
                currentSigners
            } else {
                signingInfo.signingCertificateHistory.orEmpty().map(::fingerprint).toSet()
            }
        } else {
            @Suppress("DEPRECATION")
            val signatures = packageInfo.signatures.orEmpty().map(::fingerprint).toSet()
            currentSigners = signatures
            signingHistory = signatures
        }

        return trustPolicy.verify(
            CallerSigningIdentity(
                packageName = SUPPORTED_PACKAGE,
                packagesForUid = packagesForUid,
                currentSignerFingerprints = currentSigners,
                signingHistoryFingerprints = signingHistory
            )
        )
    }

    private fun packageInfo(): PackageInfo? = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(
            SUPPORTED_PACKAGE,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
        )
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun fingerprint(signature: android.content.pm.Signature): String =
        MessageDigest.getInstance("SHA-256")
            .digest(signature.toByteArray())
            .joinToString("") { byte -> "%02X".format(byte) }

    companion object {
        const val SUPPORTED_PACKAGE = "com.deepanjanxyz.notepad"
    }
}
