package dev.raas.migov

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Local identity metadata. Private material lives in [sealedSecrets] (Android Keystore AES-GCM). */
@Serializable
data class DeviceIdentity(
    val deviceId: String,
    val countryId: String,
    val name: String,
    val role: String,
    val sigPubKey: String,
    val encPubKey: String,
    val sealedSecrets: String
)

@Serializable
data class DeviceSecrets(
    val sigSeedB64: String,
    val encPrivB64: String,
    val deviceToken: String = "",
    val pinHash: String = ""
)

@Serializable
data class StoredEvent(val envelope: Envelope, val uploaded: Boolean = false)

/** Everything the app persists locally. The country state is a deterministic snapshot of signed events. */
@Serializable
data class AppData(
    val identity: DeviceIdentity? = null,
    val relayUrl: String = BuildConfig.RELAY_URL,
    val language: String = "es",
    val state: CountryState? = null,
    val events: List<StoredEvent> = emptyList(),
    val seenEventIds: List<String> = emptyList(),
    val appliedEventIds: List<String> = emptyList(),
    val usedInviteIds: List<String> = emptyList(),
    val seq: Long = 0,
    val lastSyncAt: Long = 0,
    val seenGuides: List<String> = emptyList(),
    val approvalMode: String = "CONFIRM",
    val usedRecoveryIds: List<String> = emptyList(),
    // While waiting for the first snapshot, only this inviter/authority may deliver `state.sync`.
    val expectedInviterId: String = "",
    val expectedInviterSigPubKey: String = "",
    val pendingMode: String = "",
    // Local brute-force lockout for the 4-digit PIN (lock screen and approval PIN).
    val pinFailedAttempts: Int = 0,
    val pinLockedUntil: Long = 0,
    // Government-initiated state repair: only the requested peer may answer with a snapshot.
    val pendingSyncRequestId: String = "",
    val pendingSyncPeerId: String = "",
    val pendingSyncPeerSigPubKey: String = "",
    val pendingSyncRequestedAt: Long = 0
)

/** Wraps the device's secret material with a non-exportable Android Keystore key. */
class KeyVault {
    private companion object {
        const val ALIAS = "migov_master_aes_v1"
        const val STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(STORE).apply { load(null) }

    private fun getOrCreateKey(): SecretKey {
        val ks = keyStore()
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun seal(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain)
        return Base64.getEncoder().encodeToString(iv + ct)
    }

    fun unseal(sealed: String): ByteArray {
        val raw = Base64.getDecoder().decode(sealed)
        val iv = raw.copyOfRange(0, 12)
        val ct = raw.copyOfRange(12, raw.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(ct)
    }

    fun wipe() {
        try {
            val ks = keyStore()
            if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
        } catch (_: Exception) {
        }
    }
}

class LocalStore(private val context: Context) {
    private val file = File(context.filesDir, "migov_store.json")
    private val vault = KeyVault()

    fun load(): AppData {
        if (!file.exists()) return AppData()
        return try {
            AppJson.decodeFromString<AppData>(file.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            AppData()
        }
    }

    fun save(data: AppData) {
        val tmp = File(context.filesDir, "migov_store.json.tmp")
        tmp.writeText(AppJson.encodeToString(data), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(AppJson.encodeToString(data), Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun sealSecrets(secrets: DeviceSecrets): String =
        vault.seal(AppJson.encodeToString(secrets).toByteArray(Charsets.UTF_8))

    fun unsealSecrets(identity: DeviceIdentity): DeviceSecrets =
        AppJson.decodeFromString(String(vault.unseal(identity.sealedSecrets), Charsets.UTF_8))

    fun wipe() {
        file.delete()
        vault.wipe()
    }
}
