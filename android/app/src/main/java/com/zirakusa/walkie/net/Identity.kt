package com.zirakusa.walkie.net

import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Who a phone is, in a way another phone can check: each install has an EC P-256 key pair (on the phone, in the
 * Android Keystore; the private key never leaves it). [Hello] carries the public key and a fresh random challenge for
 * that connection; the other phone answers with a signature of the challenge ([Packet.proof]). Only a phone that
 * proves it holds the private key is known by its key's [fingerprint]; aliases follow it, and only such a phone can
 * be a favourite. It proves «the same phone as before», not who the person is. Tested on the JVM.
 */
class Identity(private val privateKey: () -> PrivateKey, val publicKey: PublicKey) {
    val fingerprint: String = fingerprint(publicKey.encoded)
    val publicBase64: String = Base64.getEncoder().encodeToString(publicKey.encoded)

    /** Signs another phone's challenge. */
    fun sign(challenge: ByteArray): ByteArray =
        Signature.getInstance(ALG).run { initSign(privateKey()); update(CONTEXT); update(challenge); sign() }

    companion object {
        private const val ALG = "SHA256withECDSA"
        private const val ALIAS = "walkie-identity"
        private val CONTEXT = "walkie-proof-v1".toByteArray()
        const val CHALLENGE = 16

        /** First 16 bytes of SHA-256 of the public key, hex: the phone's id. */
        fun fingerprint(publicKey: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(publicKey).take(16).joinToString("") { "%02x".format(it) }

        fun challenge(random: SecureRandom = SecureRandom()) = ByteArray(CHALLENGE).also(random::nextBytes)

        /** The public key a peer sent, or null when it is not a valid EC key (or too big). */
        fun publicKey(base64: String): PublicKey? = runCatching {
            if (base64.length > 300) return null
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(base64)))
        }.getOrNull()

        /** Did the owner of [key] sign [challenge] (the one this phone sent on this connection)? */
        fun verify(key: PublicKey, challenge: ByteArray, signature: ByteArray): Boolean = runCatching {
            if (signature.size > 200) return false
            Signature.getInstance(ALG).run { initVerify(key); update(CONTEXT); update(challenge); verify(signature) }
        }.getOrDefault(false)

        /** This install's key pair, kept in the Android Keystore. */
        fun keystore(): Identity {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!ks.containsAlias(ALIAS)) KeyPairGenerator.getInstance("EC", "AndroidKeyStore").run {
                initialize(android.security.keystore.KeyGenParameterSpec.Builder(ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(android.security.keystore.KeyProperties.DIGEST_SHA256).build())
                generateKeyPair()
            }
            val pub = ks.getCertificate(ALIAS).publicKey
            return Identity({ ks.getKey(ALIAS, null) as PrivateKey }, pub)
        }

        /** For the JVM tests: a key pair in memory. */
        fun memory(): Identity {
            val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            return Identity({ kp.private }, kp.public)
        }
    }
}
