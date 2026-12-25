package dev.raas.migov

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CryptoProtocolTest {

    // --- Ed25519 ---

    @Test
    fun ed25519SignAndVerify() {
        val seed = Crypto.randomBytes(32)
        val pub = Crypto.ed25519PublicFromSeed(seed)
        assertEquals(32, pub.size)

        val message = "migov-register-v1\ndevice-1".toByteArray()
        val signature = Crypto.signEd25519(seed, message)
        assertEquals(64, signature.size)
        assertTrue(Crypto.verifyEd25519(pub, signature, message))
        assertFalse(Crypto.verifyEd25519(pub, signature, "other".toByteArray()))
        assertFalse(Crypto.verifyEd25519(pub, signature.copyOf(63), message))
        assertFalse(Crypto.verifyEd25519(pub.copyOf(31), signature, message))
    }

    @Test
    fun deviceIdIs32HexChars() {
        val pubB64 = Crypto.b64(Crypto.ed25519PublicFromSeed(Crypto.randomBytes(32)))
        val deviceId = Crypto.deviceIdFromSigPub(pubB64)
        assertEquals(32, deviceId.length)
        assertTrue(deviceId.all { it in "0123456789abcdef" })
        // deterministic
        assertEquals(deviceId, Crypto.deviceIdFromSigPub(pubB64))
    }

    // --- X25519 payload encryption ---

    @Test
    fun x25519EncryptDecryptRoundtrip() {
        val priv = Crypto.randomBytes(32)
        val pub = Crypto.x25519PublicFromPrivate(priv)
        assertEquals(32, pub.size)

        val plaintext = """{"amount":10,"currency":"MIG"}""".toByteArray()
        val aad = "evt-1|MIG-AAA|dev-sender|job.publish"
        val box = Crypto.encryptPayload(plaintext, pub, aad)

        val decrypted = Crypto.decryptPayload(box, priv, pub, aad)
        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun tamperedCiphertextFails() {
        val priv = Crypto.randomBytes(32)
        val pub = Crypto.x25519PublicFromPrivate(priv)
        val aad = "evt-1|MIG-AAA|dev-sender|job.publish"
        val box = Crypto.unb64(Crypto.encryptPayload("hello".toByteArray(), pub, aad))

        // flip one ciphertext byte (past ephPub||nonce)
        box[box.size - 1] = (box[box.size - 1].toInt() xor 0x01).toByte()
        assertThrows(Exception::class.java) {
            Crypto.decryptPayload(Crypto.b64(box), priv, pub, aad)
        }
    }

    @Test
    fun wrongAadFails() {
        val priv = Crypto.randomBytes(32)
        val pub = Crypto.x25519PublicFromPrivate(priv)
        val plaintext = "secret".toByteArray()
        val box = Crypto.encryptPayload(plaintext, pub, "evt-1|A|B|C")

        assertThrows(Exception::class.java) {
            Crypto.decryptPayload(box, priv, pub, "evt-1|A|B|D")
        }
        // and the correct aad still works
        assertArrayEquals(plaintext, Crypto.decryptPayload(box, priv, pub, "evt-1|A|B|C"))
    }

    @Test
    fun hkdfSha256LengthAndDeterminism() {
        val ikm = Crypto.randomBytes(32)
        val salt = Crypto.randomBytes(64)
        val info = "migov-payload-v1".toByteArray()
        val k1 = Crypto.hkdfSha256(ikm, salt, info, 32)
        val k2 = Crypto.hkdfSha256(ikm, salt, info, 32)
        assertEquals(32, k1.size)
        assertArrayEquals(k1, k2)
        assertNotEquals(k1, Crypto.hkdfSha256(ikm, salt, "other".toByteArray(), 32))
    }

    // --- Signing strings ---

    @Test
    fun registerSigningStringExact() {
        val expected = "migov-register-v1\n" +
            "abc123\n" +
            "MIG-7K3P\n" +
            "c2lncHVibGlj\n" +
            "ZW5jcHVibGlj"
        assertEquals(
            expected,
            registerSigningString("abc123", "MIG-7K3P", "c2lncHVibGlj", "ZW5jcHVibGlj")
        )
    }

    @Test
    fun envelopeSigningStringExact() {
        val env = Envelope(
            eventId = "e1",
            countryId = "MIG-AAA",
            senderDeviceId = "dev1",
            senderPubKey = "cHVibGlj",
            createdAt = 100L,
            seq = 2L,
            type = "job.publish",
            recipients = listOf("dB", "dA"), // deliberately unsorted
            payloads = mapOf("dA" to "pA", "dB" to "pB"),
            payloadHashes = mapOf("dA" to "hashA", "dB" to "hashB"),
            signature = "sig"
        )
        val expected = "migov-envelope-v2\n" +
            "e1\n" +
            "MIG-AAA\n" +
            "dev1\n" +
            "cHVibGlj\n" +
            "100\n" +
            "2\n" +
            "job.publish\n" +
            "dA,dB\n" +
            "dA:hashA\n" +
            "dB:hashB"
        assertEquals(expected, envelopeSigningString(env))
    }

    @Test
    fun payloadAadJoinsWithPipes() {
        assertEquals("e1|MIG-AAA|dev1|job.publish", payloadAad("e1", "MIG-AAA", "dev1", "job.publish"))
    }

    // --- Envelope build / verify / decrypt ---

    @Test
    fun buildVerifyDecryptTwoRecipients() {
        val sigSeed = Crypto.randomBytes(32)
        val sigPubB64 = Crypto.b64(Crypto.ed25519PublicFromSeed(sigSeed))

        val privA = Crypto.randomBytes(32)
        val privB = Crypto.randomBytes(32)
        val pubA = Crypto.b64(Crypto.x25519PublicFromPrivate(privA))
        val pubB = Crypto.b64(Crypto.x25519PublicFromPrivate(privB))

        val payloadJson = """{"title":"Oferta 42","amount":1200}"""
        val env = buildEnvelope(
            eventId = newEventId(),
            countryId = "MIG-7K3P",
            senderDeviceId = "dev-sender",
            sigSeed = sigSeed,
            sigPubB64 = sigPubB64,
            seq = 1L,
            type = "job.publish",
            payloadJson = payloadJson,
            recipientEncPubs = linkedMapOf("dev-b" to pubB, "dev-a" to pubA), // unsorted on purpose
            createdAt = 1_766_510_000_000L
        )

        assertEquals(listOf("dev-a", "dev-b"), env.recipients)
        assertTrue(verifyEnvelopeSignature(env))

        val decodedA = decryptEnvelopePayload(env, "dev-a", Crypto.b64(privA), pubA)
        val decodedB = decryptEnvelopePayload(env, "dev-b", Crypto.b64(privB), pubB)
        assertEquals(payloadJson, decodedA)
        assertEquals(payloadJson, decodedB)

        // tampered signature fails
        val sig = Crypto.unb64(env.signature)
        sig[0] = (sig[0].toInt() xor 0x01).toByte()
        assertFalse(verifyEnvelopeSignature(env.copy(signature = Crypto.b64(sig))))
    }

    @Test
    fun relayTrimmedEnvelopeStillVerifiesAndDecrypts() {
        val sigSeed = Crypto.randomBytes(32)
        val sigPubB64 = Crypto.b64(Crypto.ed25519PublicFromSeed(sigSeed))
        val privA = Crypto.randomBytes(32)
        val privB = Crypto.randomBytes(32)
        val pubA = Crypto.b64(Crypto.x25519PublicFromPrivate(privA))
        val pubB = Crypto.b64(Crypto.x25519PublicFromPrivate(privB))
        val payloadJson = """{"direction":"IN","amountCents":10000,"reason":"Ingreso prueba"}"""
        val env = buildEnvelope(
            eventId = newEventId(),
            countryId = "MIG-TEST",
            senderDeviceId = "dev-bank",
            sigSeed = sigSeed,
            sigPubB64 = sigPubB64,
            seq = 1L,
            type = "cash.move",
            payloadJson = payloadJson,
            recipientEncPubs = linkedMapOf("dev-bank" to pubA, "dev-gov" to pubB),
            createdAt = 1_766_510_000_000L
        )
        // Relay inbox only delivers the requesting device's ciphertext; it keeps recipients list.
        val trimmed = env.copy(payloads = mapOf("dev-gov" to env.payloads.getValue("dev-gov")))
        assertTrue("trimmed envelope must keep a valid sender signature", verifyEnvelopeSignature(trimmed))
        assertEquals(payloadJson, decryptEnvelopePayload(trimmed, "dev-gov", Crypto.b64(privB), pubB))
        // Tampering with the delivered ciphertext or its signed hash must fail verification.
        val box = Crypto.unb64(trimmed.payloads.getValue("dev-gov"))
        box[box.size - 1] = (box[box.size - 1].toInt() xor 0x01).toByte()
        assertFalse(verifyEnvelopeSignature(trimmed.copy(payloads = mapOf("dev-gov" to Crypto.b64(box)))))
        assertFalse(verifyEnvelopeSignature(trimmed.copy(payloadHashes = trimmed.payloadHashes + ("dev-gov" to "0".repeat(64)))))
    }

    @Test
    fun decryptMissingPayloadThrows() {
        val env = Envelope(
            eventId = "e1",
            countryId = "MIG-AAA",
            senderDeviceId = "dev1",
            senderPubKey = "cHVibGlj",
            createdAt = 1L,
            seq = 1L,
            type = "job.publish",
            recipients = listOf("other"),
            payloads = mapOf("other" to "box"),
            signature = "sig"
        )
        assertThrows(IllegalArgumentException::class.java) {
            decryptEnvelopePayload(env, "me", "cHJpdg==", "cHVi")
        }
    }

    @Test
    fun newIdsHaveExpectedShapes() {
        assertEquals(36, newEventId().length)
        assertEquals(16, newInviteId().length)
        assertTrue(newInviteId().all { it in "0123456789abcdef" })
        assertNotEquals(newInviteId(), newInviteId())
    }
}
