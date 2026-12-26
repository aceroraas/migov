package dev.raas.migov

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class Envelope(
    val eventId: String,
    val countryId: String,
    val senderDeviceId: String,
    val senderPubKey: String,
    val createdAt: Long,
    val seq: Long,
    val type: String,
    val recipients: List<String>,
    val payloads: Map<String, String>,
    // SHA-256 (hex) of each recipient's ciphertext, signed so a trimmed inbox envelope
    // (relay only delivers the recipient's own payload) can still verify the signature.
    val payloadHashes: Map<String, String> = emptyMap(),
    val signature: String = "",
    val serverSeq: Long? = null
)

@Serializable
data class RegisterRequest(
    val deviceId: String,
    val countryId: String,
    val sigPubKey: String,
    val encPubKey: String,
    val signature: String
)

@Serializable
data class RegisterResponse(
    val deviceId: String,
    val deviceToken: String,
    val serverTime: Long = 0
)

@Serializable
data class PutEventResponse(
    val eventId: String,
    val serverSeq: Long,
    val duplicate: Boolean = false
)

@Serializable
data class InboxResponse(
    val events: List<Envelope> = emptyList(),
    val pending: Int = 0,
    val serverTime: Long = 0
)

@Serializable
data class DeleteCountryRequest(val requestedAt: Long, val signature: String)

@Serializable
data class DeleteCountryResponse(val deleted: Boolean = false, val countryId: String = "", val serverTime: Long = 0)

@Serializable
data class AckRequest(val eventIds: List<String>)

@Serializable
data class AckResponse(val acked: Int = 0)

@Serializable
data class HealthResponse(
    val ok: Boolean = false,
    val service: String = "",
    val version: String = "",
    val time: String = ""
)

@Serializable
data class ApiError(val error: String = "", val message: String = "")

@OptIn(ExperimentalSerializationApi::class)
val AppJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

fun registerSigningString(deviceId: String, countryId: String, sigPubKey: String, encPubKey: String): String =
    "migov-register-v1\n" +
        "$deviceId\n" +
        "$countryId\n" +
        "$sigPubKey\n" +
        encPubKey

fun countryDeleteSigningString(countryId: String, deviceId: String, requestedAt: Long): String =
    "migov-country-delete-v1\n" +
        "$countryId\n" +
        "$deviceId\n" +
        requestedAt.toString()

fun envelopeSigningString(env: Envelope): String {
    val recipients = env.recipients.sorted()
    val lines = mutableListOf(
        "migov-envelope-v2",
        env.eventId,
        env.countryId,
        env.senderDeviceId,
        env.senderPubKey,
        env.createdAt.toString(),
        env.seq.toString(),
        env.type,
        recipients.joinToString(",")
    )
    if (recipients.isNotEmpty()) {
        lines += recipients.joinToString("\n") { "$it:${env.payloadHashes[it] ?: ""}" }
    }
    return lines.joinToString("\n")
}

fun payloadAad(eventId: String, countryId: String, senderDeviceId: String, type: String): String =
    "$eventId|$countryId|$senderDeviceId|$type"

fun signEnvelope(env: Envelope, sigSeed: ByteArray): Envelope =
    env.copy(signature = Crypto.b64(Crypto.signEd25519(sigSeed, envelopeSigningString(env).toByteArray(Charsets.UTF_8))))

fun verifyEnvelopeSignature(env: Envelope): Boolean {
    return try {
        if (env.recipients.isEmpty() || env.payloadHashes.size != env.recipients.size) return false
        if (env.recipients.any { it !in env.payloadHashes || env.payloadHashes[it]?.length != 64 }) return false
        if (env.payloads.isEmpty() || env.payloads.any { (id, box) -> env.payloadHashes[id] != Crypto.sha256Hex(Crypto.unb64(box)) }) return false
        val pub = Crypto.unb64(env.senderPubKey)
        val signature = Crypto.unb64(env.signature)
        Crypto.verifyEd25519(pub, signature, envelopeSigningString(env).toByteArray(Charsets.UTF_8))
    } catch (e: Exception) {
        false
    }
}

fun buildEnvelope(
    eventId: String,
    countryId: String,
    senderDeviceId: String,
    sigSeed: ByteArray,
    sigPubB64: String,
    seq: Long,
    type: String,
    payloadJson: String,
    recipientEncPubs: Map<String, String>,
    createdAt: Long
): Envelope {
    val recipients = recipientEncPubs.keys.sorted()
    val aad = payloadAad(eventId, countryId, senderDeviceId, type)
    val plaintext = payloadJson.toByteArray(Charsets.UTF_8)
    val payloads = recipients.associateWith { recipient ->
        Crypto.encryptPayload(plaintext, Crypto.unb64(recipientEncPubs.getValue(recipient)), aad)
    }
    val payloadHashes = payloads.mapValues { (_, box) -> Crypto.sha256Hex(Crypto.unb64(box)) }
    return signEnvelope(
        Envelope(
            eventId = eventId,
            countryId = countryId,
            senderDeviceId = senderDeviceId,
            senderPubKey = sigPubB64,
            createdAt = createdAt,
            seq = seq,
            type = type,
            recipients = recipients,
            payloads = payloads,
            payloadHashes = payloadHashes
        ),
        sigSeed
    )
}

fun decryptEnvelopePayload(
    env: Envelope,
    myDeviceId: String,
    encPrivB64: String,
    encPubB64: String
): String {
    val box = env.payloads[myDeviceId]
        ?: throw IllegalArgumentException("no payload for device $myDeviceId in event ${env.eventId}")
    val aad = payloadAad(env.eventId, env.countryId, env.senderDeviceId, env.type)
    val plaintext = Crypto.decryptPayload(box, Crypto.unb64(encPrivB64), Crypto.unb64(encPubB64), aad)
    return String(plaintext, Charsets.UTF_8)
}

fun newEventId(): String = UUID.randomUUID().toString()

fun newInviteId(): String = Crypto.hex(Crypto.randomBytes(8))
