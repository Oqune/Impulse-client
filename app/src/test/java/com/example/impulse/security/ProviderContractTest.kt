package com.example.impulse.security

import javax.crypto.SecretKey
import javax.security.auth.DestroyFailedException
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.junit.Assert.*
import org.junit.Test

class ProviderContractTest {
    private class TestKey(private val canDestroy: Boolean) : SecretKey {
        val bytes = ByteArray(32) { 7 }
        var attempted = false
        override fun getAlgorithm() = "AES"
        override fun getFormat() = "RAW"
        override fun getEncoded() = bytes
        override fun destroy() {
            attempted = true
            if (!canDestroy) throw DestroyFailedException()
        }
    }

    @Test
    fun clearsExportButKeepsOwnedCopy() {
        val key = TestKey(true)
        val copy = PqcCrypto.withKemSecret(key) { it.copyOf() }
        assertArrayEquals(ByteArray(32), key.bytes)
        assertTrue(key.attempted)
        assertArrayEquals(ByteArray(32) { 7 }, copy)
        copy.fill(0)
    }

    @Test
    fun preservesOriginalExceptionWhenDestroyIsUnsupported() {
        val key = TestKey(false)
        val original = IllegalStateException("test failure")
        val thrown = assertThrows(IllegalStateException::class.java) {
            PqcCrypto.withKemSecret<Unit>(key) { throw original }
        }
        assertSame(original, thrown)
        assertTrue(key.attempted)
        assertArrayEquals(ByteArray(32), key.bytes)
    }

    @Test
    fun wireV3UsesMlKem768AndLegacyDilithium3() {
        fun oid(bytes: ByteArray) = SubjectPublicKeyInfo.getInstance(bytes).algorithm.algorithm.id
        val kem = PqcCrypto.generateKeyPair()
        try {
            assertEquals("2.16.840.1.101.3.4.4.2", oid(kem.publicEncoded))
            val (ct, sent) = PqcCrypto.encapsulateKem(kem.publicEncoded)
            try {
                assertEquals(1088, ct.size)
                assertEquals(32, sent.size)
                val received = PqcCrypto.decapsulateKem(ct, kem.privateEncoded)
                try {
                    assertArrayEquals(sent, received)
                } finally {
                    received.fill(0)
                }
            } finally {
                sent.fill(0)
            }
        } finally {
            kem.privateEncoded.fill(0)
        }
        val sig = PqcCrypto.generateMlDsa65KeyPair()
        try {
            assertEquals("1.3.6.1.4.1.2.267.12.6.5", oid(sig.publicEncoded))
        } finally {
            sig.privateEncoded.fill(0)
        }
    }
}
