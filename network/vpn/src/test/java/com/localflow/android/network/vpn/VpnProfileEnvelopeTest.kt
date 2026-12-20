package com.localflow.android.network.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class VpnProfileEnvelopeTest {
    private fun key(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val sample = "[Interface]\nPrivateKey = secret-private-key\nAddress = 10.0.0.2/32\n"

    @Test
    fun roundTripsAndDoesNotContainPlaintextOrKey() {
        val secretKey = key()
        val envelope = VpnProfileEnvelope.encrypt(sample, secretKey)
        assertTrue(envelope.startsWith("v1:"))
        assertEquals(3, envelope.split(':').size)
        assertFalse(envelope.contains("secret-private-key"))
        assertFalse(envelope.contains("PrivateKey"))
        assertEquals(sample, VpnProfileEnvelope.decrypt(envelope, secretKey))
    }

    @Test
    fun usesFreshIvForEveryEncryption() {
        val secretKey = key()
        val first = VpnProfileEnvelope.encrypt(sample, secretKey)
        val second = VpnProfileEnvelope.encrypt(sample, secretKey)
        assertNotEquals(first, second)
        assertNotEquals(first.split(':')[1], second.split(':')[1])
        assertEquals(sample, VpnProfileEnvelope.decrypt(second, secretKey))
    }

    @Test
    fun rejectsTamperedCiphertextAndWrongKey() {
        val secretKey = key()
        val envelope = VpnProfileEnvelope.encrypt(sample, secretKey)
        val parts = envelope.split(':')
        val tamperedCipher = parts[2].dropLast(4) + "AAAA"
        val tampered = "${parts[0]}:${parts[1]}:$tamperedCipher"
        var failed = false
        try {
            VpnProfileEnvelope.decrypt(tampered, secretKey)
        } catch (e: VpnProfileStoreException) {
            failed = true
            assertTrue(e.message!!.contains("could not be decrypted"))
        }
        assertTrue(failed)

        var wrongKeyFailed = false
        try {
            VpnProfileEnvelope.decrypt(envelope, key())
        } catch (e: VpnProfileStoreException) {
            wrongKeyFailed = true
        }
        assertTrue(wrongKeyFailed)
    }

    @Test
    fun rejectsMalformedEnvelope() {
        var failed = false
        try {
            VpnProfileEnvelope.decrypt("not-an-envelope", key())
        } catch (e: VpnProfileStoreException) {
            failed = true
            assertTrue(e.message!!.contains("unrecognized format"))
        }
        assertTrue(failed)
    }
}
