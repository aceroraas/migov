package dev.raas.migov

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object Crypto {
    private const val PAYLOAD_INFO = "migov-payload-v1"
    private val random = SecureRandom()

    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun sha256Hex(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun ed25519PublicFromSeed(seed: ByteArray): ByteArray {
        require(seed.size == 32) { "ed25519 seed must be 32 bytes" }
        return Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded
    }

    fun signEd25519(seed: ByteArray, message: ByteArray): ByteArray {
        require(seed.size == 32) { "ed25519 seed must be 32 bytes" }
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(seed, 0))
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun verifyEd25519(pub: ByteArray, signature: ByteArray, message: ByteArray): Boolean {
        if (pub.size != 32 || signature.size != 64) return false
        return try {
            val verifier = Ed25519Signer()
            verifier.init(false, Ed25519PublicKeyParameters(pub, 0))
            verifier.update(message, 0, message.size)
            verifier.verifySignature(signature)
        } catch (e: Exception) {
            false
        }
    }

    fun deviceIdFromSigPub(sigPubB64: String): String =
        hex(MessageDigest.getInstance("SHA-256").digest(unb64(sigPubB64))).take(32)

    fun x25519PublicFromPrivate(priv: ByteArray): ByteArray {
        require(priv.size == 32) { "x25519 private key must be 32 bytes" }
        return X25519PrivateKeyParameters(priv, 0).generatePublicKey().encoded
    }

    fun encryptPayload(plaintext: ByteArray, recipientEncPub: ByteArray, aad: String): String {
        require(recipientEncPub.size == 32) { "x25519 public key must be 32 bytes" }
        val ephPriv = X25519PrivateKeyParameters(random)
        val ephPub = ephPriv.generatePublicKey().encoded
        val shared = ByteArray(32)
        x25519Agree(ephPriv, X25519PublicKeyParameters(recipientEncPub, 0), shared)
        val key = hkdfSha256(shared, ephPub + recipientEncPub, PAYLOAD_INFO.toByteArray(Charsets.UTF_8), 32)
        val nonce = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(plaintext)
        return b64(ephPub + nonce + ciphertext)
    }

    fun decryptPayload(
        boxB64: String,
        recipientEncPriv: ByteArray,
        recipientEncPub: ByteArray,
        aad: String
    ): ByteArray {
        require(recipientEncPriv.size == 32) { "x25519 private key must be 32 bytes" }
        require(recipientEncPub.size == 32) { "x25519 public key must be 32 bytes" }
        val box = unb64(boxB64)
        require(box.size >= 32 + 12 + 16) { "payload box too short: ${box.size} bytes" }
        val ephPub = box.copyOfRange(0, 32)
        val nonce = box.copyOfRange(32, 44)
        val ciphertext = box.copyOfRange(44, box.size)
        val shared = ByteArray(32)
        x25519Agree(X25519PrivateKeyParameters(recipientEncPriv, 0), X25519PublicKeyParameters(ephPub, 0), shared)
        val key = hkdfSha256(shared, ephPub + recipientEncPub, PAYLOAD_INFO.toByteArray(Charsets.UTF_8), 32)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ciphertext)
    }

    private fun x25519Agree(priv: X25519PrivateKeyParameters, pub: X25519PublicKeyParameters, out: ByteArray) {
        val agreement = X25519Agreement()
        agreement.init(priv)
        agreement.calculateAgreement(pub, out, 0)
    }

    /** HKDF-SHA256 (RFC 5869): extract PRK = HMAC(salt, ikm), then expand. */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        val effectiveSalt = if (salt.isEmpty()) ByteArray(mac.macLength) else salt
        mac.init(SecretKeySpec(effectiveSalt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            t = mac.doFinal(t + info + counter.toByte())
            val n = minOf(t.size, length - pos)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            counter++
        }
        return out
    }
}
