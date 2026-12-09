package com.deepanjanxyz.notepad.core.domain.ipc

data class CallerSigningIdentity(
    val packageName: String,
    val packagesForUid: Set<String>,
    val currentSignerFingerprints: Set<String>
)

data class TrustedCallerIdentity(
    val packageName: String,
    val signerFingerprints: Set<String>
)

class CallerTrustPolicy(
    private val supportedPackageName: String,
    ownSignerFingerprints: Set<String>
) {
    private val ownFingerprints = ownSignerFingerprints
        .map(::normalizeFingerprint)
        .toSet()

    fun verify(identity: CallerSigningIdentity): TrustedCallerIdentity? {
        if (identity.packageName != supportedPackageName) return null
        if (identity.packagesForUid != setOf(supportedPackageName)) return null
        if (identity.currentSignerFingerprints.isEmpty()) return null

        val current = identity.currentSignerFingerprints
            .map(::normalizeFingerprint)
            .toSet()
        if (current.any { !it.matches(SHA_256_FINGERPRINT) }) return null
        return if (current == ownFingerprints) {
            TrustedCallerIdentity(supportedPackageName, current)
        } else {
            null
        }
    }

    private fun normalizeFingerprint(value: String): String =
        value.filterNot { it == ':' }.uppercase()

    private companion object {
        val SHA_256_FINGERPRINT = Regex("[0-9A-F]{64}")
    }
}
