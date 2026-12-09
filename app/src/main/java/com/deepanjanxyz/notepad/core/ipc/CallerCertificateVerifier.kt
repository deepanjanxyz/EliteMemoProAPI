package com.deepanjanxyz.notepad.core.ipc

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.deepanjanxyz.notepad.core.domain.ipc.CallerSigningIdentity
import com.deepanjanxyz.notepad.core.domain.ipc.CallerTrustPolicy
import com.deepanjanxyz.notepad.core.domain.ipc.TrustedCallerIdentity
import java.security.MessageDigest

class CallerCertificateVerifier(context: Context) {
    private val appContext = context.applicationContext
    private val ownSignerFingerprints = packageInfo(appContext.packageName)
        ?.let(::currentSignerFingerprints)
        ?: throw IllegalStateException("Core signing certificate could not be read.")
    private val trustPolicy = CallerTrustPolicy(
        supportedPackageName = SUPPORTED_PACKAGE,
        ownSignerFingerprints = ownSignerFingerprints
    )

    fun verifyCallingUid(uid: Int): TrustedCallerIdentity? {
        val packages = appContext.packageManager.getPackagesForUid(uid)?.toSet().orEmpty()
        if (packages != setOf(SUPPORTED_PACKAGE)) return null
        val signers = packageInfo(SUPPORTED_PACKAGE)?.let(::currentSignerFingerprints).orEmpty()
        return trustPolicy.verify(
            CallerSigningIdentity(
                packageName = SUPPORTED_PACKAGE,
                packagesForUid = packages,
                currentSignerFingerprints = signers
            )
        )
    }

    private fun packageInfo(packageName: String): PackageInfo? = try {
        @Suppress("DEPRECATION")
        appContext.packageManager.getPackageInfo(
            packageName,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
        )
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun currentSignerFingerprints(packageInfo: PackageInfo): Set<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.signingInfo?.apkContentsSigners.orEmpty().map(::fingerprint).toSet()
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures.orEmpty().map(::fingerprint).toSet()
        }

    private fun fingerprint(signature: android.content.pm.Signature): String =
        MessageDigest.getInstance("SHA-256")
            .digest(signature.toByteArray())
            .joinToString("") { byte -> "%02X".format(byte) }

    companion object {
        const val SUPPORTED_PACKAGE = "com.deepanjanxyz.notepad"
    }
}
