package dev.darkv.fedorafamily.net

import dev.darkv.fedorafamily.model.Push
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * Web Push (RFC 8030, 8291 and 8292), as UnifiedPush uses it: a parent's phone makes its keys and registers with the
 * push app on the phone (such as ntfy), and the home hub sends that phone an encrypted wake-up signed with the phone's
 * VAPID key. The wake-up says nothing: the phone then fetches what is new over its own encrypted connection.
 */

private val b64url = Base64.getUrlEncoder().withoutPadding()
private val unb64url = Base64.getUrlDecoder()
private const val WAKE = "wake"

/** The keys one phone makes for its push registration, before the push app has given it an endpoint. */
data class PushKeys(val key: String, val keyPrivate: String, val auth: String, val vapid: String, val vapidKey: String)

private fun p256() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

/** A P-256 public key as the 65 bytes of an uncompressed point. */
private fun raw(k: PublicKey): ByteArray {
    val w = (k as ECPublicKey).w
    fun fixed(n: BigInteger) = n.toByteArray().let { b -> if (b.size > 32) b.copyOfRange(b.size - 32, b.size) else ByteArray(32 - b.size) + b }
    return byteArrayOf(4) + fixed(w.affineX) + fixed(w.affineY)
}

/** The 65 bytes of an uncompressed point back as a key, using the curve of [like]. */
private fun publicKey(point: ByteArray, like: ECPublicKey): PublicKey {
    require(point.size == 65 && point[0] == 4.toByte()) { "Not a P-256 key" }
    val p = ECPoint(BigInteger(1, point.copyOfRange(1, 33)), BigInteger(1, point.copyOfRange(33, 65)))
    return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(p, like.params))
}

private fun privateKey(pkcs8: String): PrivateKey =
    KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(pkcs8)))

fun newPushKeys(): PushKeys {
    val ua = p256()
    val vapid = p256()
    return PushKeys(
        key = b64url.encodeToString(raw(ua.public)),
        keyPrivate = Base64.getEncoder().encodeToString(ua.private.encoded),
        auth = b64url.encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) }),
        vapid = b64url.encodeToString(raw(vapid.public)),
        vapidKey = Base64.getEncoder().encodeToString(vapid.private.encoded),
    )
}

private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

/** HKDF with one block of output, which is all RFC 8291 needs. */
private fun hkdf(salt: ByteArray, ikm: ByteArray, info: ByteArray, length: Int) =
    hmac(hmac(salt, ikm), info + 1).copyOf(length)

/** [data] encrypted for the phone with [key] and [auth], as RFC 8291's aes128gcm in one record. */
fun encryptPush(data: ByteArray, key: String, auth: String): ByteArray {
    val as_ = p256()
    val uaRaw = unb64url.decode(key)
    val ua = publicKey(uaRaw, as_.public as ECPublicKey)
    val shared = KeyAgreement.getInstance("ECDH").apply { init(as_.private); doPhase(ua, true) }.generateSecret()
    val asRaw = raw(as_.public)
    val ikm = hkdf(unb64url.decode(auth), shared, "WebPush: info\u0000".toByteArray() + uaRaw + asRaw, 32)
    val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
    val cek = hkdf(salt, ikm, "Content-Encoding: aes128gcm\u0000".toByteArray(), 16)
    val nonce = hkdf(salt, ikm, "Content-Encoding: nonce\u0000".toByteArray(), 12)
    val sealed = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, nonce))
    }.doFinal(data + 2) // 2: the last record
    return ByteArrayOutputStream().apply {
        write(salt)
        write(ByteBuffer.allocate(4).putInt(4096).array())
        write(asRaw.size)
        write(asRaw)
        write(sealed)
    }.toByteArray()
}

/** The phone's side of [encryptPush], for tests: the phone itself never reads a wake-up, it only wakes. */
fun decryptPush(body: ByteArray, key: String, keyPrivate: String, auth: String): ByteArray {
    val salt = body.copyOfRange(0, 16)
    val idLen = body[20].toInt() and 0xff
    val asRaw = body.copyOfRange(21, 21 + idLen)
    val uaRaw = unb64url.decode(key)
    val mine = privateKey(keyPrivate)
    val like = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public as ECPublicKey
    val shared = KeyAgreement.getInstance("ECDH").apply { init(mine); doPhase(publicKey(asRaw, like), true) }.generateSecret()
    val ikm = hkdf(unb64url.decode(auth), shared, "WebPush: info\u0000".toByteArray() + uaRaw + asRaw, 32)
    val cek = hkdf(salt, ikm, "Content-Encoding: aes128gcm\u0000".toByteArray(), 16)
    val nonce = hkdf(salt, ikm, "Content-Encoding: nonce\u0000".toByteArray(), 12)
    val plain = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, nonce))
    }.doFinal(body.copyOfRange(21 + idLen, body.size))
    return plain.copyOf(plain.indexOfLast { it != 0.toByte() })
}

/** The VAPID header for [endpoint]: a JWT for the push server's origin, signed with the phone's VAPID key. */
fun vapidHeader(endpoint: String, vapid: String, vapidKey: String, now: Long = System.currentTimeMillis()): String {
    val u = URI(endpoint)
    val origin = u.scheme + "://" + u.host + (if (u.port > 0) ":${u.port}" else "")
    val head = b64url.encodeToString("""{"typ":"JWT","alg":"ES256"}""".toByteArray())
    val claims = b64url.encodeToString("""{"aud":"$origin","exp":${now / 1000 + 12 * 3600},"sub":"mailto:hub@fedora-family.invalid"}""".toByteArray())
    val der = Signature.getInstance("SHA256withECDSA").apply { initSign(privateKey(vapidKey)); update("$head.$claims".toByteArray()) }.sign()
    return "vapid t=$head.$claims.${b64url.encodeToString(derToRaw(der))}, k=$vapid"
}

/** An ECDSA signature from Java's DER to JWT's 64 bytes of r and s. */
private fun derToRaw(der: ByteArray): ByteArray {
    var i = 2 + (if (der[1].toInt() and 0x80 != 0) der[1].toInt() and 0x7f else 0)
    fun int(): ByteArray {
        val len = der[i + 1].toInt() and 0xff
        val v = der.copyOfRange(i + 2, i + 2 + len)
        i += 2 + len
        val t = v.dropWhile { it == 0.toByte() }.toByteArray()
        return ByteArray(32 - t.size) + t
    }
    return int() + int()
}

/** Whether [endpoint] looks like a push endpoint the hub may post to. */
fun pushEndpointOk(endpoint: String): Boolean =
    endpoint.length in 12..1000 && endpoint.none { it.isWhitespace() } &&
        (endpoint.startsWith("https://") || endpoint.startsWith("http://"))

/** Sends [p] a wake-up. Returns the push server's HTTP status, or 0 when it couldn't be reached. Blocks. */
fun sendWake(p: Push): Int = try {
    val body = encryptPush(WAKE.toByteArray(), p.key, p.auth)
    val c = URI(p.endpoint).toURL().openConnection() as HttpURLConnection
    c.connectTimeout = 15_000
    c.readTimeout = 15_000
    c.requestMethod = "POST"
    c.doOutput = true
    c.setRequestProperty("Content-Type", "application/octet-stream")
    c.setRequestProperty("Content-Encoding", "aes128gcm")
    // A kid waiting for an answer: worth waking a phone for, and no use a day later.
    c.setRequestProperty("TTL", "3600")
    c.setRequestProperty("Urgency", "high")
    c.setRequestProperty("Authorization", vapidHeader(p.endpoint, p.vapid, p.vapidKey))
    c.outputStream.use { it.write(body) }
    c.responseCode.also { c.disconnect() }
} catch (_: Exception) {
    0
}
