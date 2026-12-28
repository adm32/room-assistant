package com.example.ava.hub

import timber.log.Timber
import java.io.File
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val CURVE = "secp256r1"
private const val COORDINATE = 32
internal const val SALT = 16
private const val BLOCK = 16
private const val SIGN = 16

internal fun ByteArray.toText(): String = Base64.getEncoder().encodeToString(this)
internal fun String.toBytes(): ByteArray? = runCatching { Base64.getDecoder().decode(this) }.getOrNull()
internal fun randomBytes(count: Int) = ByteArray(count).also { SecureRandom().nextBytes(it) }

/**
 * The phone's half of a secret that it shares with the computer. Both tell each other a public key, and only
 * somebody with one of the two private ones can work out the secret.
 */
internal class MouseKey private constructor(private val private: PrivateKey, val public: ByteArray) {
    /** Null if [other] isn't a public key. */
    fun secretWith(other: ByteArray): ByteArray? = try {
        if (other.size != 2 * COORDINATE) null
        else {
            val point = ECPoint(BigInteger(1, other.copyOf(COORDINATE)), BigInteger(1, other.copyOfRange(COORDINATE, 2 * COORDINATE)))
            val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, parameters))
            val shared = KeyAgreement.getInstance("ECDH").run {
                init(private)
                doPhase(key, true)
                generateSecret()
            }
            sha256(shared)
        }
    } catch (e: GeneralSecurityException) {
        Timber.w(e, "The computer's key can't be used")
        null
    }

    companion object {
        private val parameters by lazy {
            AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec(CURVE)) }.getParameterSpec(ECParameterSpec::class.java)
        }

        fun make(): MouseKey = KeyPairGenerator.getInstance("EC").run {
            initialize(ECGenParameterSpec(CURVE))
            generateKeyPair()
        }.toMouseKey()

        private fun KeyPair.toMouseKey(): MouseKey {
            val point = (public as ECPublicKey).w
            return MouseKey(private, point.affineX.toCoordinate() + point.affineY.toCoordinate())
        }

        private fun BigInteger.toCoordinate(): ByteArray {
            val bytes = toByteArray()
            // it may have a zero in front or be shorter
            return ByteArray(COORDINATE).also { bytes.takeLast(COORDINATE).toByteArray().run { copyInto(it, COORDINATE - size) } }
        }

        /** The key in [file], which only this app can read. */
        fun load(file: File): MouseKey {
            runCatching {
                val (private, public) = file.readLines()
                return MouseKey(KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(private.toBytes())), public.toBytes()!!)
            }.onFailure { if (file.exists()) Timber.w(it, "Can't read the key of the mouse") }
            return make().also {
                file.parentFile?.mkdirs()
                file.writeText(it.private.encoded.toText() + "\n" + it.public.toText())
            }
        }
    }
}

private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

/** Six digits that the phone and the computer both show, so that somebody can compare them. */
internal fun codeOf(phone: ByteArray, pc: ByteArray): String {
    val number = BigInteger(1, sha256(phone + pc).copyOf(4)).mod(BigInteger.valueOf(1_000_000)).toInt()
    return "%03d %03d".format(number / 1000, number % 1000)
}

/** Encrypts and signs what is sent during one connection, with keys that only count for this one. */
internal class MouseSession(secret: ByteArray, phoneSalt: ByteArray, pcSalt: ByteArray) {
    private val lock = SecretKeySpec(derive(secret, "lock", phoneSalt, pcSalt), "AES")
    private val sign = SecretKeySpec(derive(secret, "sign", phoneSalt, pcSalt), "HmacSHA256")
    private var counter = 0L

    /** A counter, the start of the encryption, the words and the signature. Nothing can be sent a second time. */
    fun seal(words: String): String = seal(words, ++counter, randomBytes(BLOCK))

    internal fun seal(words: String, counter: Long, start: ByteArray): String {
        val head = ByteArray(8) { (counter ushr (56 - 8 * it)).toByte() } + start
        val locked = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(Cipher.ENCRYPT_MODE, lock, IvParameterSpec(start))
            doFinal(words.toByteArray())
        }
        val signature = Mac.getInstance("HmacSHA256").run {
            init(sign)
            update(head)
            doFinal(locked)
        }
        return (head + locked + signature.copyOf(SIGN)).toText()
    }

    private fun derive(secret: ByteArray, what: String, phoneSalt: ByteArray, pcSalt: ByteArray) = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(secret, "HmacSHA256"))
        doFinal(what.toByteArray() + phoneSalt + pcSalt)
    }
}
