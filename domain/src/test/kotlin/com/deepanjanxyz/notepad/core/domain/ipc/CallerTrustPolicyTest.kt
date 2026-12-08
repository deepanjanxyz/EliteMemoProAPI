package com.deepanjanxyz.notepad.core.domain.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallerTrustPolicyTest {
    private val supportedPackage = "com.deepanjanxyz.notepad"
    private val pinned = List(32) { "AA" }.joinToString(":")
    private val currentSigner = List(32) { "CC" }.joinToString(":")
    private val policy = CallerTrustPolicy(supportedPackage, setOf(pinned))

    @Test
    fun packageNameWithoutPinnedSignatureIsNotTrusted() {
        val identity = caller(current = setOf(currentSigner), history = setOf(currentSigner))

        assertNull(policy.verify(identity))
    }

    @Test
    fun pinnedCertificateIsAcceptedOnlyForExclusiveSupportedUid() {
        val trusted = caller(current = setOf(currentSigner), history = setOf(pinned, currentSigner))
        val sharedUid = trusted.copy(packagesForUid = setOf(supportedPackage, "other.app"))

        assertEquals(setOf(currentSigner.replace(":", "")), policy.verify(trusted)?.currentSignerFingerprints)
        assertNull(policy.verify(sharedUid))
    }

    @Test
    fun everyCurrentSignerMustBePinnedForMultiSignerPackage() {
        val identity = caller(
            current = setOf(pinned, currentSigner),
            history = setOf(pinned, currentSigner)
        )

        assertNull(policy.verify(identity))
    }

    private fun caller(
        current: Set<String>,
        history: Set<String>
    ) = CallerSigningIdentity(
        packageName = supportedPackage,
        packagesForUid = setOf(supportedPackage),
        currentSignerFingerprints = current,
        signingHistoryFingerprints = history
    )
}
