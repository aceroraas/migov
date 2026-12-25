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
    if (trimmed.isEmpty() || trimmed.startsWith(RECOVERY_PREFIX)) return null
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

/**
 * Signed, single-use authorization to recover an existing member account on a new device.
 * The member keeps role, balances and history; the new device rotates the member's keys.
 */
@Serializable
data class RecoveryGrant(
    val grantId: String,
    val countryId: String,
    val memberId: String,
    val memberName: String,
    val memberRole: String,
    val inviterDeviceId: String,
    val inviterName: String,
    val inviterSigPubKey: String,
    val inviterEncPubKey: String,
    val relayUrl: String,
    val expiresAt: Long,
    val signature: String = ""
)

const val RECOVERY_PREFIX = "migovr1:"

fun recoverySigningString(g: RecoveryGrant): String = listOf(
    "migov-recovery-v1",
    g.grantId,
    g.countryId,
    g.memberId,
    g.memberRole,
    g.inviterDeviceId,
    g.inviterSigPubKey,
    g.inviterEncPubKey,
    g.relayUrl,
    g.expiresAt.toString()
).joinToString("\n")

fun signRecoveryGrant(grant: RecoveryGrant, sigSeed: ByteArray): RecoveryGrant = grant.copy(
    signature = Crypto.b64(Crypto.signEd25519(sigSeed, recoverySigningString(grant).toByteArray(Charsets.UTF_8)))
)

fun verifyRecoveryGrant(grant: RecoveryGrant): Boolean = try {
    if (grant.grantId.isBlank() || grant.countryId.isBlank() || grant.memberId.isBlank()) false
    else if (Crypto.deviceIdFromSigPub(grant.inviterSigPubKey) != grant.inviterDeviceId) false
    else Crypto.verifyEd25519(
        Crypto.unb64(grant.inviterSigPubKey),
        Crypto.unb64(grant.signature),
        recoverySigningString(grant).toByteArray(Charsets.UTF_8)
    )
} catch (e: Exception) {
    false
}

fun encodeRecoveryGrant(grant: RecoveryGrant): String =
    RECOVERY_PREFIX + Crypto.b64(AppJson.encodeToString(grant).toByteArray(Charsets.UTF_8))

fun decodeRecoveryGrant(text: String): RecoveryGrant? {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || trimmed.startsWith(INVITE_PREFIX)) return null
    return try {
        val json = if (trimmed.startsWith(RECOVERY_PREFIX)) {
            String(Crypto.unb64(trimmed.removePrefix(RECOVERY_PREFIX)), Charsets.UTF_8)
        } else trimmed
        val g = AppJson.decodeFromString<RecoveryGrant>(json)
        if (verifyRecoveryGrant(g)) g else null
    } catch (e: Exception) {
        null
    }
}
