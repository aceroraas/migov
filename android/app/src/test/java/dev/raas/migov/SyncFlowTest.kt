package dev.raas.migov

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** End-to-end protocol + reducer regression for events travelling through a trimming relay. */
class SyncFlowTest {

    private fun device(): Triple<ByteArray, String, String> {
        val seed = Crypto.randomBytes(32)
        val sigPub = Crypto.b64(Crypto.ed25519PublicFromSeed(seed))
        val deviceId = Crypto.deviceIdFromSigPub(sigPub)
        return Triple(seed, sigPub, deviceId)
    }

    private fun member(id: String, role: String, sigPub: String, encPub: String) = Member(
        deviceId = id,
        name = if (role == Roles.BANK) "Banco" else "Gobierno",
        role = role,
        sigPubKey = sigPub,
        encPubKey = encPub
    )

    @Test
    fun bankIncomeEventArrivesAndAppliesOnAnotherDevice() {
        val countryId = "MIG-FLOW01"
        val (govSeed, govSig, govId) = device()
        val (bankSeed, bankSig, bankId) = device()
        val govEncPriv = Crypto.randomBytes(32)
        val govEncPub = Crypto.b64(Crypto.x25519PublicFromPrivate(govEncPriv))
        val bankEncPriv = Crypto.randomBytes(32)
        val bankEncPub = Crypto.b64(Crypto.x25519PublicFromPrivate(bankEncPriv))
        val createdAt = Instant.parse("2026-02-10T12:00:00Z").toEpochMilli()
        val initial = CountryState(
            countryId = countryId,
            name = "Familia",
            currency = "BRL",
            timezone = "UTC",
            createdAt = createdAt,
            createdBy = govId,
            members = listOf(
                member(govId, Roles.GOVERNMENT, govSig, govEncPub),
                member(bankId, Roles.BANK, bankSig, bankEncPub)
            ),
            paymentMethods = listOf(PaymentMethod("Pix"))
        )
        val payload = jsonObj("direction" to "IN", "amountCents" to 10_000L, "reason" to "Ingreso prueba")
        val eventId = newEventId()

        // 1. Bank creates the income locally: its own copy is applied immediately.
        val bankLocal = Reducer.reduce(initial, EventInput(eventId, countryId, bankId, createdAt, "cash.move", payload))
        assertTrue(bankLocal.applied)
        assertEquals(10_000L, bankLocal.state!!.cajaCents)
        assertEquals(10_000L, bankLocal.state!!.budgetAvailableCents)

        // 2. Bank builds and signs the per-recipient envelope.
        val env = buildEnvelope(
            eventId = eventId,
            countryId = countryId,
            senderDeviceId = bankId,
            sigSeed = bankSeed,
            sigPubB64 = bankSig,
            seq = 1,
            type = "cash.move",
            payloadJson = payload.toString(),
            recipientEncPubs = mapOf(bankId to bankEncPub, govId to govEncPub),
            createdAt = createdAt
        )

        // 3. Relay stores and delivers to Government only its own ciphertext (+ all signed hashes).
        val delivered = env.copy(payloads = mapOf(govId to env.payloads.getValue(govId)))

        // 4. Government verifies, decrypts and applies the same event.
        assertTrue("trimmed envelope must verify on the receiver", verifyEnvelopeSignature(delivered))
        assertTrue(delivered.senderDeviceId == Crypto.deviceIdFromSigPub(delivered.senderPubKey))
        val plaintext = decryptEnvelopePayload(delivered, govId, Crypto.b64(govEncPriv), govEncPub)
        val decoded = Json.parseToJsonElement(plaintext) as kotlinx.serialization.json.JsonObject
        assertEquals("IN", decoded["direction"]?.toString()?.trim('"'))
        val applied = Reducer.reduce(
            initial,
            EventInput(delivered.eventId, delivered.countryId, delivered.senderDeviceId, delivered.createdAt, delivered.type, decoded)
        )
        assertTrue("Government must apply Bank's cash.move: ${applied.error}", applied.applied)
        assertEquals(10_000L, applied.state!!.cajaCents)
        assertEquals(10_000L, applied.state!!.budgetAvailableCents)
        assertEquals(10_000L, applied.state!!.monthTrackers.getValue("2026-02").cashInCents)
        assertEquals("cash.move", applied.state!!.ledger.last().type)
        assertEquals(bankId, applied.state!!.ledger.last().actorId)

        // 5. A tampered payload from the relay is rejected.
        val box = Crypto.unb64(delivered.payloads.getValue(govId))
        box[box.size - 1] = (box[box.size - 1].toInt() xor 0x01).toByte()
        assertFalse(verifyEnvelopeSignature(delivered.copy(payloads = mapOf(govId to Crypto.b64(box)))))
    }
}
