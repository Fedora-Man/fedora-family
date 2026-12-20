package dev.darkv.fedorafamily.net

import dev.darkv.fedorafamily.model.AppInfo
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.KidPolicy
import dev.darkv.fedorafamily.model.KidStatus
import dev.darkv.fedorafamily.model.Mark
import dev.darkv.fedorafamily.model.Op
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

const val PROTOCOL = 1
const val SERVICE_TYPE = "_fedorafamily._tcp."
const val SERVICE_NAME = "Fedora Family"
const val DEFAULT_PORT = 47615
val BT_UUID: UUID = UUID.fromString("6f0a3c52-8d1e-4b7a-9c35-fed07a4f1e01")
const val CHUNK = 48 * 1024
private const val MAX_FRAME = 256 * 1024
/** The largest icon accepted, in base64 characters. */
const val ICON_MAX = 24 * 1024

/**
 * A kid's picture travels with the app icons, under the key "kid:" + the kid's id. Its value is a base64 JPEG of the
 * photo the kid picked, or "buddy:" + the emoji + ":" + the color as a hex ARGB number. The kid's device sends it under
 * [KID_PICTURE_SELF]; the hub files it under that kid's own id, so a device can only change its own picture.
 */
const val KID_PICTURE_SELF = "kid:self"
fun kidPictureKey(kid: String) = "kid:$kid"

/** Splits icons into groups that each fit well inside one frame. */
/**
 * Whether an icon or kid's picture [theirs], from a kid's device at [theirsAt], replaces [mine] from [mineAt] (0 when
 * not known). The newer one wins; at the same time the larger text, so two hubs that hold different ones agree
 * instead of handing them back and forth for ever.
 */
fun iconWins(theirs: String, theirsAt: Long, mine: String?, mineAt: Long): Boolean = when {
    mine == null -> true
    theirs == mine -> false
    theirsAt != mineAt -> theirsAt > mineAt
    else -> theirs > mine
}

fun iconParts(icons: Map<String, String>): List<Map<String, String>> {
    val parts = mutableListOf<Map<String, String>>()
    var part = LinkedHashMap<String, String>()
    var size = 0
    for ((pkg, png) in icons) {
        if (size + png.length + pkg.length > 160 * 1024 && part.isNotEmpty()) { parts += part; part = LinkedHashMap(); size = 0 }
        part[pkg] = png
        size += png.length + pkg.length
    }
    if (part.isNotEmpty()) parts += part
    return parts
}

val json = Json { ignoreUnknownKeys = true; classDiscriminator = "t" }
private val random = SecureRandom()

fun randomBytes(n: Int) = ByteArray(n).also(random::nextBytes)
fun b64(b: ByteArray): String = Base64.getEncoder().withoutPadding().encodeToString(b)
fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)
fun newId() = b64(randomBytes(9)).replace('+', '-').replace('/', '_')

/** Invite codes leave out the characters that are easy to mix up. */
private const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
fun newInviteCode() = String(CharArray(8) { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] })
fun cleanCode(s: String) = s.uppercase().filter { it in CODE_ALPHABET }

fun sha256(vararg parts: ByteArray): ByteArray =
    MessageDigest.getInstance("SHA-256").apply { parts.forEach(::update) }.digest()

fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")); parts.forEach(::update) }.doFinal()

fun inviteKey(code: String) = sha256("fedora-family-invite:${cleanCode(code)}".toByteArray())

/** The code a parent types on a kid's device to release it when the hub can't be reached any more. */
fun releaseCode(secret: String) =
    b64(hmac(unb64(secret), "release".toByteArray())).uppercase().filter { it in CODE_ALPHABET }.take(8)

/** How long a parent can unlock a kid's device for with an emergency code, in minutes. */
val EMERGENCY_CHOICES = listOf(30, 60, 120)
/** A code works for this many minutes after a parent made it. */
const val EMERGENCY_VALID_MIN = 30
/** How far the kid's clock may be off from the parent's, in minutes. */
private const val EMERGENCY_SKEW_MIN = 10

/**
 * A six-digit emergency code, which unlocks a kid's device for [minutes] without a connection: a parent reads it out
 * over the phone. It comes from the device's secret and the [minute] it was made (epoch minutes), so only the family
 * can make it, and the device takes each code once and none older than the last one it took.
 */
fun emergencyCode(secret: String, minute: Long, minutes: Int): String = timeCode(secret, "emergency", minute, minutes)

/**
 * A six-digit code that opens the For grown-ups part of Family Kids, made the same way as [emergencyCode] for its own
 * purpose: shown in Family Parents, taken once on the kid's device, and good for [EMERGENCY_VALID_MIN] minutes.
 */
fun grownUpCode(secret: String, minute: Long): String = timeCode(secret, "grown-up", minute, 0)

/** How long For grown-ups stays open on the kid's device after the right code, in minutes. */
const val GROWN_UP_MIN = 10

private fun timeCode(secret: String, purpose: String, minute: Long, minutes: Int): String {
    val h = hmac(unb64(secret), purpose.toByteArray(), java.nio.ByteBuffer.allocate(12).putLong(minute).putInt(minutes).array())
    val n = ((h[0].toInt() and 0x7f) shl 24) or ((h[1].toInt() and 0xff) shl 16) or ((h[2].toInt() and 0xff) shl 8) or (h[3].toInt() and 0xff)
    return (n % 1_000_000).toString().padStart(6, '0')
}

/** A code a kid's device took: the [minute] it was made, and how long it unlocks for. */
data class EmergencyUnlock(val minute: Long, val minutes: Int)

/** Finds which code [code] is, made with one of [secrets] lately and after minute [after], or null. */
fun checkEmergencyCode(secrets: List<String>, code: String, nowMs: Long, after: Long): EmergencyUnlock? =
    findCode(code, nowMs, after) { minute -> EMERGENCY_CHOICES.firstOrNull { m -> secrets.any { it.isNotEmpty() && emergencyCode(it, minute, m) == code } } }
        ?.let { (minute, minutes) -> EmergencyUnlock(minute, minutes) }

/** The minute grown-up code [code] was made, if it is one made with one of [secrets] lately and after minute [after]. */
fun checkGrownUpCode(secrets: List<String>, code: String, nowMs: Long, after: Long): Long? =
    findCode(code, nowMs, after) { minute -> 0.takeIf { secrets.any { s -> s.isNotEmpty() && grownUpCode(s, minute) == code } } }?.first

private fun findCode(code: String, nowMs: Long, after: Long, match: (Long) -> Int?): Pair<Long, Int>? {
    if (code.length != 6) return null
    val now = nowMs / 60_000
    for (minute in now + EMERGENCY_SKEW_MIN downTo now - EMERGENCY_VALID_MIN - EMERGENCY_SKEW_MIN) {
        if (minute <= after) break
        match(minute)?.let { return minute to it }
    }
    return null
}

@Serializable
sealed class Msg {
    // In the clear, to agree on keys
    @Serializable @SerialName("hello")
    data class Hello(val v: Int, val id: String, val mode: String, val pub: String, val nonce: String) : Msg()
    @Serializable @SerialName("ack")
    data class HelloAck(val pub: String, val nonce: String) : Msg()

    // Everything below is encrypted
    @Serializable @SerialName("auth")
    data class Auth(val proof: String, val name: String = "", val device: String = "") : Msg()
    @Serializable @SerialName("authResult")
    data class AuthResult(
        val ok: Boolean, val proof: String = "", val role: String = "", val error: String = "", val id: String = "",
        /** The hub's clock (epoch ms), which a kid's device goes by while it can't be reached. 0 from hubs before 0.19.0. */
        val time: Long = 0,
    ) : Msg()
    @Serializable @SerialName("ping")
    data object Ping : Msg()

    // Between the two parents' devices. Each says what it has, and the other sends what is missing.
    @Serializable @SerialName("sync")
    data class Sync(val vv: Map<String, Long>, val clock: Long, val fresh: Boolean = false, val marks: Map<String, Mark> = emptyMap()) : Msg()
    /**
     * The family's copies connected to the device that sends this, by id: from the home hub to the parents' devices.
     * [kids] is the newest Family Kids release the sender knows of.
     */
    @Serializable @SerialName("online")
    data class Online(
        val ids: List<String>, val kids: AppRelease? = null,
        /** The sender passes on [Voice]: false from hubs before 0.29.0, which would hang up on one. */
        val talk: Boolean = false,
    ) : Msg()
    @Serializable @SerialName("ops")
    data class Ops(val ops: List<Op>, val clock: Long) : Msg()
    /** The whole family, for a device that has just joined. */
    @Serializable @SerialName("snapshot")
    data class Snapshot(val family: Family, val vv: Map<String, Long>, val clock: Long) : Msg()
    /** What one kid's device last reported here, which isn't part of the family's settings. */
    @Serializable @SerialName("kidState")
    data class KidState(val kid: String, val state: PeerKid) : Msg()
    /** The app files this device holds for installs. */
    @Serializable @SerialName("files")
    data class Files(val have: List<String>) : Msg()

    @Serializable @SerialName("policy")
    data class Policy(val policy: KidPolicy) : Msg()
    /** The kid's device uses this secret from its next connection on. */
    @Serializable @SerialName("rekey")
    data class Rekey(val secret: String) : Msg()
    @Serializable @SerialName("inventory")
    data class Inventory(val apps: List<AppInfo>) : Msg()
    @Serializable @SerialName("status")
    data class Status(val status: KidStatus) : Msg()
    @Serializable @SerialName("result")
    data class CommandResult(val id: String, val ok: Boolean, val pkg: String = "", val text: String = "") : Msg()
    /** The kid installed this app by themselves. */
    @Serializable @SerialName("installed")
    data class Installed(val app: AppInfo) : Msg()
    /** The device was offline on purpose and locked for it, from [from] to [to]. */
    @Serializable @SerialName("wentOffline")
    data class WentOffline(val from: Long, val to: Long) : Msg()
    @Serializable @SerialName("askTime")
    data class AskTime(val minutes: Int, val reason: String = "") : Msg()
    /** The kid says they did a task to earn time. */
    @Serializable @SerialName("didChore")
    data class DidChore(val chore: String) : Msg()
    /** A kid asks for an app: by its Google Play id or installed package in [pkg], or only by name in [label]. */
    @Serializable @SerialName("askApp")
    data class AskApp(val label: String, val pkg: String = "", val note: String = "") : Msg()

    /** The kid asks for a site, shared to Family Kids from a browser or another app. */
    @Serializable @SerialName("askSite")
    data class AskSite(val site: String, val note: String = "") : Msg()

    /**
     * App icons as small PNGs in base64, by package. From kids' devices to the hub, and from the hub to parents'.
     * Between hubs, [at] says when each one came from a kid's device, so that the newest wins everywhere; see [iconWins].
     */
    @Serializable @SerialName("icons")
    data class Icons(val icons: Map<String, String>, val at: Map<String, Long> = emptyMap()) : Msg()
    /** The hub asks a kid's device for the icons it doesn't have yet. */
    @Serializable @SerialName("wantIcons")
    data class WantIcons(val pkgs: List<String>) : Msg()

    /**
     * Push-to-talk, like a walkie-talkie: a piece of what a parent says to a kid's device [to], or a kid answers to the
     * parent's device that spoke. One press of the button is one [talk], its pieces numbered by [seq], the last with
     * [end]. [audio] is [VOICE_PACKET] samples of ADPCM (see Voice.kt) in base64. The hubs pass it on towards [to]; [from]
     * and [name] are the speaker's device and name, which a hub sets itself for a kid's device.
     */
    @Serializable @SerialName("voice")
    data class Voice(
        val talk: String, val to: String, val from: String = "", val name: String = "", val seq: Int = 0,
        val audio: String = "", val end: Boolean = false, val hops: Int = 0,
    ) : Msg()

    // Files travel as FileBegin, binary chunks, FileEnd. One file at a time in each direction.
    @Serializable @SerialName("fileGet")
    data class FileGet(val id: String) : Msg()
    @Serializable @SerialName("fileBegin")
    data class FileBegin(val id: String, val size: Long) : Msg()
    @Serializable @SerialName("fileEnd")
    data class FileEnd(val id: String, val ok: Boolean) : Msg()
}

/**
 * A release of Fedora Family on GitHub: its version, and the links its Family Kids APK ([url]) and Family Parents APK
 * ([parents], empty when the release has none) download from.
 */
@Serializable
data class AppRelease(val version: String, val url: String, val page: String = "", val parents: String = "")

/** Where the hubs look for new releases of the apps. */
const val RELEASES_API = "https://api.github.com/repos/Fedora-Man/fedora-family/releases/latest"
private val KIDS_APK = Regex("""FedoraFamily-([0-9][0-9.]*)-kids-release\.apk""")
private val PARENTS_APK = Regex("""FedoraFamily-([0-9][0-9.]*)-parents-release\.apk""")

/** Whether version [a] (such as "0.14.0") is newer than [b]. An empty [b] is older than any version. */
fun newerVersion(a: String, b: String): Boolean {
    fun parts(v: String) = v.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val x = parts(a)
    val y = if (b.isBlank()) emptyList() else parts(b)
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
        if (d != 0) return d > 0
    }
    return false
}

/** The Family Kids release in a GitHub release's JSON, or null when it has none. */
fun kidsRelease(body: String): AppRelease? {
    val r = json.parseToJsonElement(body) as? kotlinx.serialization.json.JsonObject ?: return null
    fun kotlinx.serialization.json.JsonElement?.text() = (this as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
    val assets = (r["assets"] as? kotlinx.serialization.json.JsonArray ?: return null).mapNotNull { it as? kotlinx.serialization.json.JsonObject }
    fun find(apk: Regex) = assets.firstNotNullOfOrNull { o ->
        val m = apk.matchEntire(o["name"].text()) ?: return@firstNotNullOfOrNull null
        val url = o["browser_download_url"].text()
        if (url.startsWith("https://github.com/")) m.groupValues[1].trimEnd('.') to url else null
    }
    val (version, url) = find(KIDS_APK) ?: return null
    // The Family Parents APK counts only from the same release.
    val parents = find(PARENTS_APK)?.takeIf { it.first == version }?.second.orEmpty()
    return AppRelease(version, url, r["html_url"].text(), parents)
}

/** Asks GitHub for the newest Family Kids release. Null when it can't be reached or has none. */
fun fetchKidsRelease(): AppRelease? = try {
    val c = java.net.URL(RELEASES_API).openConnection() as java.net.HttpURLConnection
    c.connectTimeout = 20_000
    c.readTimeout = 20_000
    c.setRequestProperty("Accept", "application/vnd.github+json")
    c.setRequestProperty("User-Agent", "fedora-family-hub")
    if (c.responseCode == 200) kidsRelease(c.inputStream.bufferedReader().use { it.readText() }) else null
} catch (_: Exception) {
    null
}

@Serializable
data class PeerKid(
    val status: KidStatus? = null,
    val installed: List<AppInfo> = emptyList(),
    val installedAt: Long = 0,
    /** Connected to the device that sends this. */
    val online: Boolean = false,
)

const val MODE_AUTH = "auth"
const val MODE_INVITE = "invite"
const val MODE_JOIN = "join"
/** The admin's device pairs with a new home hub, with the code the home hub shows. */
const val MODE_PAIR = "pair"

const val ROLE_KID = "kid"
const val ROLE_PARENT = "parent"
const val ROLE_PENDING = "pending"
const val ROLE_REMOVED = "removed"

class Frame(val msg: Msg?, val chunk: ByteArray?)

/**
 * Whether [host] is on a home network rather than the internet: private, link-local and loopback addresses, and the
 * shared 100.64/10 range that home VPNs such as Tailscale use. Joining a family, taking an invite and pairing a home
 * hub are only taken from these, and over Bluetooth (no address).
 */
fun isHomeAddress(host: String?): Boolean {
    if (host == null) return true
    val a = try { java.net.InetAddress.getByName(host.removePrefix("::ffff:").substringBefore('%')) } catch (_: Exception) { return false }
    if (a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress) return true
    val b = a.address
    return when (b.size) {
        4 -> (b[0].toInt() and 0xff) == 100 && (b[1].toInt() and 0xc0) == 64
        16 -> (b[0].toInt() and 0xfe) == 0xfc // Unique local fc00::/7
        else -> false
    }
}

/**
 * A connection to the other side, over a TCP or a Bluetooth socket, or a WebSocket from the internet (see Ws.kt). Frames are a 4-byte length and a body.
 * After the handshake the body is AES-GCM with a key per direction and a counter as nonce, so a frame that is
 * changed, replayed or dropped ends the connection.
 */
class Link(
    input: InputStream, output: OutputStream, private val closer: Closeable, val via: String,
    /** Over the internet, through the hub's public address: never counts as the home network, whatever the address. */
    val remote: Boolean = false,
) : Closeable {
    private val input = DataInputStream(input.buffered())
    private val output = DataOutputStream(output.buffered())
    private var sendKey: SecretKeySpec? = null
    private var recvKey: SecretKeySpec? = null
    private var sent = 0L
    private var received = 0L
    @Volatile var closed = false
        private set

    /** This device's address on a network connection, null over Bluetooth. */
    val localAddress: java.net.InetAddress? get() = (closer as? java.net.Socket)?.localAddress
    /** The other side's address on a network connection, null over Bluetooth. */
    val remoteHost: String? get() = (closer as? java.net.Socket)?.inetAddress?.hostAddress?.removePrefix("::ffff:")

    internal fun setKeys(send: ByteArray, recv: ByteArray) {
        sendKey = SecretKeySpec(send, "AES")
        recvKey = SecretKeySpec(recv, "AES")
    }

    private fun nonce(n: Long) = ByteArray(12).also { for (i in 0 until 8) it[11 - i] = (n shr (8 * i)).toByte() }

    @Synchronized
    private fun write(kind: Int, data: ByteArray, len: Int = data.size) {
        var body = ByteArray(len + 1)
        body[0] = kind.toByte()
        System.arraycopy(data, 0, body, 1, len)
        sendKey?.let {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, it, GCMParameterSpec(128, nonce(sent++)))
            body = c.doFinal(body)
        }
        try {
            output.writeInt(body.size)
            output.write(body)
            output.flush()
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    /** Returns the exact bytes sent, which the handshake signs. */
    fun send(msg: Msg): ByteArray = json.encodeToString(Msg.serializer(), msg).toByteArray().also { write(0, it) }

    fun trySend(msg: Msg) = try { send(msg); true } catch (_: Exception) { false }

    fun sendChunk(data: ByteArray, len: Int) = write(1, data, len)

    /** Only one thread may read. */
    fun readRaw(): Pair<Int, ByteArray> {
        val n = input.readInt()
        if (n < 1 || n > MAX_FRAME) throw IOException("Bad frame")
        var body = ByteArray(n)
        input.readFully(body)
        recvKey?.let {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, it, GCMParameterSpec(128, nonce(received++)))
            body = try { c.doFinal(body) } catch (e: Exception) { throw IOException("Bad frame", e) }
        }
        return body[0].toInt() to body.copyOfRange(1, body.size)
    }

    /**
     * The next frame. A message this version doesn't know, from a newer device, comes back as an empty frame rather
     * than ending the connection: frames are authenticated, so it can only be from the family.
     */
    fun read(): Frame {
        val (kind, data) = readRaw()
        return if (kind == 1) Frame(null, data)
        else Frame(try { json.decodeFromString(Msg.serializer(), String(data)) } catch (_: Exception) { null }, null)
    }

    override fun close() {
        closed = true
        try { closer.close() } catch (_: Exception) {}
    }
}

class Refused(val error: String) : IOException("Refused: $error")

/** The hub answered but couldn't prove it knows this device's secret. */
class WrongHub : IOException("The hub couldn't prove itself")

private class Keys(val toHub: ByteArray, val toClient: ByteArray, val secret: ByteArray, val transcript: ByteArray)

private fun ecKeyPair() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

private fun agree(private: java.security.PrivateKey, peerPub: String, hello: ByteArray, ack: ByteArray): Keys {
    val peer = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(unb64(peerPub)))
    val shared = KeyAgreement.getInstance("ECDH").apply { init(private); doPhase(peer, true) }.generateSecret()
    val transcript = sha256(hello, byteArrayOf(0), ack)
    // HKDF with SHA-256: extract with the transcript as salt, then one block per key.
    val prk = hmac(transcript, shared)
    fun block(label: String) = hmac(prk, "fedora-family $label".toByteArray(), byteArrayOf(1))
    return Keys(block("to hub"), block("to client"), block("device secret"), transcript)
}

/** Six digits that are the same on both devices only if nobody sits between them. */
private fun checkCode(transcript: ByteArray): String {
    val h = sha256("check".toByteArray(), transcript)
    val n = ((h[0].toLong() and 0xff) shl 24 or ((h[1].toLong() and 0xff) shl 16) or
        ((h[2].toLong() and 0xff) shl 8) or (h[3].toLong() and 0xff)) % 1_000_000
    return "%06d".format(n)
}

/** [hub] is the id of the device that answered, when it says. */
class Joined(val role: String, val secret: ByteArray, val code: String, val hub: String = "", val time: Long = 0)

/**
 * The client's half. With [MODE_AUTH], [key] is the device's secret. With [MODE_INVITE] it is [inviteKey].
 * With [MODE_JOIN] there is no key yet: the new secret comes out of the key exchange, as it does for an invite,
 * and [Joined.code] is what the admin compares.
 */
fun clientHandshake(link: Link, id: String, mode: String, key: ByteArray?, name: String, device: String): Joined {
    val pair = ecKeyPair()
    val hello = link.send(Msg.Hello(PROTOCOL, id, mode, b64(pair.public.encoded), b64(randomBytes(16))))
    val (_, ackBytes) = link.readRaw()
    val ack = json.decodeFromString(Msg.serializer(), String(ackBytes)) as? Msg.HelloAck ?: throw IOException("Bad handshake")
    val keys = agree(pair.private, ack.pub, hello, ackBytes)
    link.setKeys(keys.toHub, keys.toClient)
    val authKey = key ?: keys.secret
    link.send(Msg.Auth(b64(hmac(authKey, keys.transcript, "client".toByteArray())), name, device))
    val result = link.read().msg as? Msg.AuthResult ?: throw IOException("Bad handshake")
    if (!result.ok) throw Refused(result.error)
    if (!MessageDigest.isEqual(unb64(result.proof), hmac(authKey, keys.transcript, "hub".toByteArray())))
        throw WrongHub()
    return Joined(result.role, if (mode == MODE_AUTH) key!! else keys.secret, checkCode(keys.transcript), result.id, result.time)
}

/** The hub's half: read who is calling, then [accept] or [refuse] once the caller's proof has been checked. */
class HubHandshake(private val link: Link) {
    val hello: Msg.Hello
    val auth: Msg.Auth
    private val keys: Keys

    init {
        val (_, helloBytes) = link.readRaw()
        hello = json.decodeFromString(Msg.serializer(), String(helloBytes)) as? Msg.Hello ?: throw IOException("Bad handshake")
        if (hello.v != PROTOCOL) throw IOException("Other version")
        val pair = ecKeyPair()
        val ack = link.send(Msg.HelloAck(b64(pair.public.encoded), b64(randomBytes(16))))
        keys = agree(pair.private, hello.pub, helloBytes, ack)
        link.setKeys(keys.toClient, keys.toHub)
        auth = link.read().msg as? Msg.Auth ?: throw IOException("Bad handshake")
    }

    /** The secret a new device gets, which never travels. */
    val newSecret get() = keys.secret
    val code get() = checkCode(keys.transcript)

    fun proves(key: ByteArray) =
        MessageDigest.isEqual(unb64(auth.proof), hmac(key, keys.transcript, "client".toByteArray()))

    fun accept(key: ByteArray, role: String, id: String = "") {
        link.send(Msg.AuthResult(true, b64(hmac(key, keys.transcript, "hub".toByteArray())), role, id = id, time = System.currentTimeMillis()))
    }

    fun refuse(error: String) {
        link.trySend(Msg.AuthResult(false, error = error))
    }
}
