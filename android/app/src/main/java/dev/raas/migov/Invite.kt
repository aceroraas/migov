package dev.raas.migov

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** Short-lived, signed authorization to join a country with a fixed role. */
@Serializable
data class Invite(
    val inviteId: String,
    val countryId: String,
    val inviterDeviceId: String,
    val inviterName: String,
    val inviterSigPubKey: String,
    val inviterEncPubKey: String,
    val relayUrl: String,
    val role: String,
    val expiresAt: Long,
    val signature: String = ""
)

fun inviteSigningString(i: Invite): String = listOf(
    "migov-invite-v1",
    i.inviteId,
    i.countryId,
    i.inviterDeviceId,
    i.inviterSigPubKey,
    i.inviterEncPubKey,
    i.relayUrl,
    i.role,
    i.expiresAt.toString()
).joinToString("\n")

fun signInvite(invite: Invite, sigSeed: ByteArray): Invite = invite.copy(
    signature = Crypto.b64(Crypto.signEd25519(sigSeed, inviteSigningString(invite).toByteArray(Charsets.UTF_8)))
)

fun verifyInvite(invite: Invite): Boolean = try {
    if (invite.inviteId.isBlank() || invite.countryId.isBlank()) false
    else if (Crypto.deviceIdFromSigPub(invite.inviterSigPubKey) != invite.inviterDeviceId) false
    else Crypto.verifyEd25519(
        Crypto.unb64(invite.inviterSigPubKey),
        Crypto.unb64(invite.signature),
        inviteSigningString(invite).toByteArray(Charsets.UTF_8)
    )
} catch (e: Exception) {
    false
}

const val INVITE_PREFIX = "migov1:"

fun encodeInvite(invite: Invite): String =
    INVITE_PREFIX + Crypto.b64(AppJson.encodeToString(invite).toByteArray(Charsets.UTF_8))

/** Accepts the `migov1:` QR format or a raw invite JSON (useful for manual paste). */
fun decodeInvite(text: String): Invite? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    return try {
        val json = if (trimmed.startsWith(INVITE_PREFIX)) {
            String(Crypto.unb64(trimmed.removePrefix(INVITE_PREFIX)), Charsets.UTF_8)
        } else trimmed
        val inv = AppJson.decodeFromString<Invite>(json)
        if (verifyInvite(inv)) inv else null
    } catch (e: Exception) {
        null
    }
}
