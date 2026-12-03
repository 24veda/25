package com.grammesh.app.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.grammesh.app.core.common.b64
import com.grammesh.app.core.common.fromB64
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * All cryptography uses standard JCA primitives:
 *  - AES-256-GCM (authenticated encryption), HMAC-SHA256, HKDF-SHA256 (RFC 5869), ECDH P-256, SHA-256.
 * Long-term secrets at rest (pairwise keys, group keys, identity private key, message bodies) are wrapped
 * by a non-exportable AES key held in the Android Keystore.
 * Secrets are never logged.
 */
class KeyManager(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("gm_keys", Context.MODE_PRIVATE)
    private val rng = SecureRandom()
    private val alias = "grammesh_master_v1"

    private fun master(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    /** Wrap data with the Keystore master key. Output = iv(12) || ciphertext+tag. */
    fun localEncrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, master())
        return c.iv + c.doFinal(plain)
    }

    fun localDecrypt(blob: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, master(), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        return c.doFinal(blob, 12, blob.size - 12)
    }

    // ---------- identity (ECDH P-256 key pair; private key wrapped by Keystore) ----------
    fun hasIdentity(): Boolean = prefs.contains("priv") && prefs.contains("pub")

    fun ensureIdentity() {
        if (hasIdentity()) return
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), rng)
        val kp = kpg.generateKeyPair()
        prefs.edit()
            .putString("priv", localEncrypt(kp.private.encoded).b64())
            .putString("pub", kp.public.encoded.b64())
            .apply()
    }

    fun publicKey(): ByteArray = prefs.getString("pub", null)!!.fromB64()

    private fun privateKey(): PrivateKey {
        val raw = localDecrypt(prefs.getString("priv", null)!!.fromB64())
        return KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(raw))
    }

    fun parsePublic(bytes: ByteArray): PublicKey? = try {
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
    } catch (e: Exception) { null }

    /** ECDH + HKDF-SHA256 -> 32-byte pairwise session key. Salt = both IDs (sorted) so both sides agree. */
    fun sessionKey(peerPub: ByteArray, myId: String, peerId: String): ByteArray {
        val pk = parsePublic(peerPub) ?: throw IllegalArgumentException("bad public key")
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(privateKey())
        ka.doPhase(pk, true)
        val secret = ka.generateSecret()
        val salt = listOf(myId, peerId).sorted().joinToString("|").toByteArray()
        return hkdf(secret, salt, "grammesh-pair-v1".toByteArray())
    }

    /** 6-digit Short Authentication String. Both users compare it to detect a man-in-the-middle. */
    fun sas(myId: String, myPub: ByteArray, peerId: String, peerPub: ByteArray): String {
        val a = "$myId:${myPub.b64()}"
        val b = "$peerId:${peerPub.b64()}"
        val (x, y) = if (a < b) a to b else b to a
        val h = MessageDigest.getInstance("SHA-256").digest("$x|$y".toByteArray())
        val n = ((h[0].toLong() and 0xFF) shl 24) or ((h[1].toLong() and 0xFF) shl 16) or
            ((h[2].toLong() and 0xFF) shl 8) or (h[3].toLong() and 0xFF)
        return "%06d".format(n % 1_000_000)
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
        val prk = hmac(salt, ikm)
        return hmac(prk, info + byteArrayOf(1)) // single block = 32 bytes
    }

    fun randomKey(): ByteArray = ByteArray(32).also { rng.nextBytes(it) }

    // ---------- message / frame protection ----------
    /** AES-256-GCM. Output = iv(12) || ciphertext+tag. `aad` binds header fields (not the mutable hop count). */
    fun seal(key: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(aad)
        return iv + c.doFinal(plain)
    }

    /** Returns null if authentication fails (tampering, wrong key, wrong header). */
    fun open(key: ByteArray, blob: ByteArray, aad: ByteArray): ByteArray? = try {
        if (blob.size < 12 + 16) null else {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
            c.updateAAD(aad)
            c.doFinal(blob, 12, blob.size - 12)
        }
    } catch (e: Exception) { null }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(data)
    }

    fun hmacMatches(key: ByteArray, data: ByteArray, tag: ByteArray): Boolean =
        MessageDigest.isEqual(hmac(key, data), tag)

    /** Quick self-test used by Diagnostics. */
    fun selfTest(): Boolean = try {
        val k = randomKey()
        val aad = byteArrayOf(1, 2, 3)
        val m = "selftest".toByteArray()
        val ok1 = open(k, seal(k, m, aad), aad)?.contentEquals(m) == true
        val ok2 = open(k, seal(k, m, aad), byteArrayOf(9)) == null
        val ok3 = localDecrypt(localEncrypt(m)).contentEquals(m)
        ok1 && ok2 && ok3
    } catch (e: Exception) { false }

    fun wipe() {
        prefs.edit().clear().apply()
        try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        } catch (_: Exception) { }
    }
}
