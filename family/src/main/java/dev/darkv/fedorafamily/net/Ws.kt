package dev.darkv.fedorafamily.net

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import javax.net.SocketFactory
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/*
 * Reaching the home hub from the internet: the family's own frames ride inside a WebSocket, so the hub can sit behind
 * any reverse proxy (Caddy, Nginx Proxy Manager, Traefik, Cloudflare Tunnel) or the Caddy that comes in the hub's
 * image. The proxy holds the public certificate; the hub only speaks plain WebSocket on [WS_PORT].
 *
 * Before the hub answers at all, the device knocks: a header that only a device the family knows can make, from its
 * own secret and the time. Anything without a good knock, such as a scanner on the internet, gets a plain 404 and
 * never sees the family's protocol. After the knock the usual handshake runs as on the home network, so joining,
 * invites and pairing stay refused from here: only known devices get in.
 */

/** The home hub's port for connections from the internet, through a proxy. */
const val WS_PORT = 47617
/** The header that carries the knock. */
const val KNOCK_HEADER = "X-Fedora-Family"
/** How far a knock's time may be from the hub's clock, in ms. */
private const val KNOCK_SKEW_MS = 15 * 60_000L
private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC11B5B"
/** The largest WebSocket message taken: a little over the family's largest frame. */
private const val WS_MAX = 512 * 1024

/** A knock for the device [id] with its [secret], at [nowMs]: "id.time.signature". */
fun knock(id: String, secret: ByteArray, nowMs: Long): String {
    val t = nowMs / 1000
    return "$id.$t.${b64url(hmac(secret, "fedora-family knock|$id|$t".toByteArray()))}"
}

/** Whether [value] is a fresh knock by a device whose secrets [secretsOf] gives. */
fun checkKnock(value: String?, nowMs: Long, secretsOf: (String) -> List<ByteArray>): Boolean {
    val parts = value?.trim()?.split('.') ?: return false
    if (parts.size != 3 || parts[0].isEmpty() || parts[0].length > 40) return false
    val (id, ts, sig) = parts
    val t = ts.toLongOrNull() ?: return false
    if (kotlin.math.abs(nowMs - t * 1000) > KNOCK_SKEW_MS) return false
    val given = try { Base64.getUrlDecoder().decode(sig) } catch (_: Exception) { return false }
    val msg = "fedora-family knock|$id|$t".toByteArray()
    return secretsOf(id).any { MessageDigest.isEqual(given, hmac(it, msg)) }
}

private fun b64url(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

private fun acceptKey(key: String) = Base64.getEncoder().encodeToString(sha1("$key$WS_GUID".toByteArray()))

private fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b)

/**
 * A family hub's internet address as the admin typed it, cleaned up: "wss://family.example.com" or with a port or a
 * path. "" when it isn't one. Plain ws:// is taken only for a home network address, such as for a test.
 */
fun cleanHubUrl(text: String): String {
    var t = text.trim()
    if (t.isEmpty()) return ""
    if (!t.contains("://")) t = "wss://$t"
    val u = try { URI(t) } catch (_: Exception) { return "" }
    val host = u.host?.takeIf { it.isNotEmpty() } ?: return ""
    when (u.scheme?.lowercase()) {
        "wss" -> {}
        // Only a written-out address, so that cleaning a name never looks it up.
        "ws" -> {
            val h = host.trim('[', ']')
            val literal = Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(h) || (':' in h && h.all { it.isLetterOrDigit() || it == ':' })
            if (!literal || !isHomeAddress(h)) return ""
        }
        else -> return ""
    }
    if (u.userInfo != null || u.query != null || u.fragment != null) return ""
    val port = if (u.port > 0) ":${u.port}" else ""
    val path = u.rawPath.orEmpty().trimEnd('/')
    return "${u.scheme.lowercase()}://${host.lowercase()}$port$path"
}

/**
 * Opens a WebSocket to the hub at [url] and knocks as [id] with [secret]: a [Link] for the usual handshake, or null
 * when the hub can't be reached or turns the knock down. [now] is the hub's clock as best known.
 */
fun wsLink(
    url: String, id: String, secret: ByteArray, now: Long, timeoutMs: Int = 10_000,
    tls: SocketFactory = SSLSocketFactory.getDefault(),
): Link? {
    val u = try { URI(cleanHubUrl(url).ifEmpty { return null }) } catch (_: Exception) { return null }
    val secure = u.scheme == "wss"
    val host = u.host
    val port = if (u.port > 0) u.port else if (secure) 443 else 80
    var s: Socket? = null
    return try {
        val raw = Socket().apply { connect(InetSocketAddress(host, port), timeoutMs); tcpNoDelay = true; soTimeout = timeoutMs }
        s = raw
        if (secure) {
            val ssl = (tls as SSLSocketFactory).createSocket(raw, host, port, true) as SSLSocket
            s = ssl
            // Check the certificate is for this name, as a browser does.
            ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            ssl.startHandshake()
        }
        val sock = s!!
        val key = Base64.getEncoder().encodeToString(randomBytes(16))
        val path = u.rawPath.orEmpty().ifEmpty { "/" }
        val hostHeader = if (u.port > 0) "$host:$port" else host
        val req = "GET $path HTTP/1.1\r\nHost: $hostHeader\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\nUser-Agent: fedora-family\r\n" +
            "$KNOCK_HEADER: ${knock(id, secret, now)}\r\n\r\n"
        val out = sock.getOutputStream()
        out.write(req.toByteArray(Charsets.ISO_8859_1))
        out.flush()
        val input = sock.getInputStream()
        val head = readHead(input) ?: throw IOException("No answer")
        val status = head.first().split(' ').getOrNull(1)
        val headers = headers(head)
        if (status != "101" || headers["sec-websocket-accept"] != acceptKey(key)) throw IOException("Turned down: $status")
        sock.soTimeout = 45_000
        val wsOut = WsOutput(out, mask = true)
        Link(WsInput(input, wsOut), wsOut, sock, "Internet", remote = true)
    } catch (_: Exception) {
        try { s?.close() } catch (_: Exception) {}
        null
    }
}

/**
 * The hub's half: reads the HTTP request on [sock] and opens the WebSocket when [knocked] says the knock is good.
 * Anything else gets a 404 and null.
 */
fun wsServe(sock: Socket, knocked: (String?) -> Boolean): Link? {
    return try {
        sock.soTimeout = 10_000
        val input = sock.getInputStream()
        val out = sock.getOutputStream()
        val head = readHead(input)
        val headers = head?.let(::headers).orEmpty()
        val key = headers["sec-websocket-key"]
        val ok = head != null && head.first().startsWith("GET ") &&
            headers["upgrade"]?.equals("websocket", ignoreCase = true) == true && key != null &&
            knocked(headers[KNOCK_HEADER.lowercase()])
        if (!ok) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
            sock.close()
            return null
        }
        out.write(
            ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: ${acceptKey(key!!)}\r\n\r\n").toByteArray(),
        )
        out.flush()
        sock.soTimeout = 45_000
        val wsOut = WsOutput(out, mask = false)
        Link(WsInput(input, wsOut), wsOut, sock, "Internet", remote = true)
    } catch (_: Exception) {
        try { sock.close() } catch (_: Exception) {}
        null
    }
}

/** The lines of an HTTP head, up to the empty line. Null when it is cut short or too long. */
private fun readHead(input: InputStream): List<String>? {
    val buf = ByteArrayOutputStream()
    var last4 = 0
    while (true) {
        val b = input.read()
        if (b < 0) return null
        buf.write(b)
        last4 = (last4 shl 8) or b
        if (last4 == 0x0d0a0d0a) break
        if (buf.size() > 8192) return null
    }
    return buf.toString(Charsets.ISO_8859_1.name()).split("\r\n").filter { it.isNotEmpty() }
}

private fun headers(head: List<String>) = head.drop(1).mapNotNull { line ->
    val i = line.indexOf(':')
    if (i <= 0) null else line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim()
}.toMap()

/**
 * What is written goes out as one binary WebSocket message on each [flush]. Clients [mask] what they send, as the
 * standard asks.
 */
class WsOutput(private val raw: OutputStream, private val mask: Boolean) : OutputStream() {
    private val pending = ByteArrayOutputStream()

    override fun write(b: Int) = synchronized(pending) { pending.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) = synchronized(pending) { pending.write(b, off, len) }

    override fun flush() {
        val data = synchronized(pending) { pending.toByteArray().also { pending.reset() } }
        if (data.isNotEmpty()) frame(0x2, data)
    }

    /** Sends one frame with [opcode], all at once. */
    fun frame(opcode: Int, data: ByteArray) = synchronized(raw) {
        val head = ByteArrayOutputStream(14)
        head.write(0x80 or opcode)
        val m = if (mask) 0x80 else 0
        when {
            data.size < 126 -> head.write(m or data.size)
            data.size < 65536 -> { head.write(m or 126); head.write(data.size shr 8); head.write(data.size and 0xff) }
            else -> { head.write(m or 127); for (i in 7 downTo 0) head.write(((data.size.toLong() shr (8 * i)) and 0xff).toInt()) }
        }
        val body = if (mask) {
            val k = randomBytes(4)
            head.write(k)
            ByteArray(data.size) { (data[it].toInt() xor k[it and 3].toInt()).toByte() }
        } else data
        raw.write(head.toByteArray())
        raw.write(body)
        raw.flush()
    }

    override fun close() = raw.close()
}

/**
 * The bytes of the binary messages that arrive, one after the other, as one stream. Answers pings, and ends at a
 * close. Sends through [out] for that.
 */
class WsInput(private val raw: InputStream, private val out: WsOutput) : InputStream() {
    private var data = ByteArray(0)
    private var pos = 0
    private var ended = false

    private fun byte(): Int = raw.read().also { if (it < 0) throw EOFException() }

    private fun exactly(n: Int): ByteArray {
        val b = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = raw.read(b, got, n - got)
            if (r < 0) throw EOFException()
            got += r
        }
        return b
    }

    /** Reads frames until one with data. False at the end. */
    private fun fill(): Boolean {
        while (pos >= data.size) {
            if (ended) return false
            val b0 = byte()
            val b1 = byte()
            val opcode = b0 and 0x0f
            var len = (b1 and 0x7f).toLong()
            if (len == 126L) len = ((byte() shl 8) or byte()).toLong()
            else if (len == 127L) { len = 0; repeat(8) { len = (len shl 8) or byte().toLong() } }
            if (len > WS_MAX) throw IOException("Message too big")
            val key = if (b1 and 0x80 != 0) exactly(4) else null
            val body = exactly(len.toInt())
            if (key != null) for (i in body.indices) body[i] = (body[i].toInt() xor key[i and 3].toInt()).toByte()
            when (opcode) {
                0x0, 0x1, 0x2 -> { data = body; pos = 0 }
                0x8 -> { ended = true; try { out.frame(0x8, ByteArray(0)) } catch (_: Exception) {}; return false }
                0x9 -> out.frame(0xA, body)
                else -> {}
            }
        }
        return true
    }

    override fun read(): Int = if (!fill()) -1 else data[pos++].toInt() and 0xff

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val n = minOf(len, data.size - pos)
        System.arraycopy(data, pos, b, off, n)
        pos += n
        return n
    }

    override fun available() = data.size - pos

    override fun close() = raw.close()
}
