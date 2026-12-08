package com.deepanjanxyz.notepad.core.domain.ipc

data class CallerSigningIdentity(
    val packageName: String,
    val packagesForUid: Set<String>,
    val currentSignerFingerprints: Set<String>,
    val signingHistoryFingerprints: Set<String>
)

data class TrustedCallerIdentity(
    val packageName: String,
    val currentSignerFingerprints: Set<String>
) {
    val approvalKey: String
        get() = currentSignerFingerprints.sorted().joinToString(",")
}

class CallerTrustPolicy(
    private val supportedPackageName: String,
    configuredCertificateFingerprints: Set<String>
) {
    private val configuredFingerprints = configuredCertificateFingerprints
        .map(::normalizeFingerprint)
        .filter { it.matches(SHA_256_FINGERPRINT) }
        .toSet()

    fun verify(identity: CallerSigningIdentity): TrustedCallerIdentity? {
        if (identity.packageName != supportedPackageName) return null
        if (identity.packagesForUid != setOf(supportedPackageName)) return null
        if (identity.currentSignerFingerprints.isEmpty()) return null

        val current = identity.currentSignerFingerprints
            .map(::normalizeFingerprint)
            .filter { it.matches(SHA_256_FINGERPRINT) }
            .toSet()
        if (current.isEmpty()) return null
        val trusted = if (current.size > 1) {
            current.all { it in configuredFingerprints }
        } else {
            identity.signingHistoryFingerprints
                .map(::normalizeFingerprint)
                .filter { it.matches(SHA_256_FINGERPRINT) }
                .any { it in configuredFingerprints }
        }
        return if (trusted) TrustedCallerIdentity(supportedPackageName, current) else null
    }

    private fun normalizeFingerprint(value: String): String =
        value.filterNot { it == ':' }.uppercase()

    private companion object {
        val SHA_256_FINGERPRINT = Regex("[0-9A-F]{64}")
    }
}

interface IpcAccessRepository {
    suspend fun isApproved(identity: TrustedCallerIdentity): Boolean
    suspend fun setApproved(identity: TrustedCallerIdentity, approved: Boolean)
}
