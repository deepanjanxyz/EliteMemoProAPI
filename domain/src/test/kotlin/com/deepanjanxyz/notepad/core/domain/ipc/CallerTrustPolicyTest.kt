package com.deepanjanxyz.notepad.core.domain.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallerTrustPolicyTest {
    private val supportedPackage = "com.deepanjanxyz.notepad"
    private val signingCertificate = List(32) { "AA" }.joinToString(":")
    private val otherCertificate = List(32) { "CC" }.joinToString(":")
    private val policy = CallerTrustPolicy(supportedPackage, setOf(signingCertificate))

    @Test
    fun packageNameWithoutMatchingSignatureIsNotTrusted() {
        val identity = caller(current = setOf(otherCertificate))

        assertNull(policy.verify(identity))
    }

    @Test
    fun exactSameSignatureIsAcceptedOnlyForExclusiveSupportedUid() {
        val trusted = caller(current = setOf(signingCertificate))
        val sharedUid = trusted.copy(packagesForUid = setOf(supportedPackage, "other.app"))

        assertEquals(
            setOf(signingCertificate.replace(":", "")),
            policy.verify(trusted)?.signerFingerprints
        )
        assertNull(policy.verify(sharedUid))
    }

    @Test
    fun signerSetMustExactlyMatchThisAppsSignerSet() {
        val identity = caller(
            current = setOf(signingCertificate, otherCertificate)
        )

        assertNull(policy.verify(identity))
    }

    @Test
    fun malformedFingerprintIsRejected() {
        val identity = caller(current = setOf("not-a-fingerprint"))

        assertNull(policy.verify(identity))
    }

    private fun caller(current: Set<String>) = CallerSigningIdentity(
        packageName = supportedPackage,
        packagesForUid = setOf(supportedPackage),
        currentSignerFingerprints = current
    )
}
