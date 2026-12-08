package dev.darkv.fedorafamily.net

import dev.darkv.fedorafamily.model.WebSetup
import dev.darkv.fedorafamily.model.YouTubeMode

/**
 * The DNS filter's decisions and the bytes it reads and writes, apart from Android so they can be tested: the name a
 * query asks for, what to do with it, and the answers made up for blocked and rewritten names.
 */
object Dns {
    const val TYPE_A = 1
    const val TYPE_AAAA = 28

    /** A query's id, name (lower case, no trailing dot), type, and where its question ends. */
    data class Query(val id: Int, val name: String, val type: Int, val end: Int)

    fun parse(msg: ByteArray, len: Int = msg.size): Query? {
        if (len < 17) return null
        // A query (QR 0) with one question.
        if (msg[2].toInt() and 0x80 != 0) return null
        if (u16(msg, 4) != 1) return null
        var i = 12
        val labels = mutableListOf<String>()
        while (true) {
            if (i >= len) return null
            val n = msg[i].toInt() and 0xff
            if (n == 0) { i++; break }
            // Compression pointers don't appear in a question; anything else is too odd to trust.
            if (n > 63 || i + 1 + n > len) return null
            labels += String(msg, i + 1, n, Charsets.US_ASCII).lowercase()
            i += 1 + n
        }
        if (i + 4 > len) return null
        return Query(u16(msg, 0), labels.joinToString("."), u16(msg, i), i + 4)
    }

    /** What happens to a name: let through to the resolver, to the network's own DNS (allowed by a parent), blocked, or answered with another name's addresses. */
    sealed class Action {
        data object Pass : Action()
        data object Network : Action()
        data object Block : Action()
        data class Rewrite(val to: String) : Action()
    }

    private val google = Regex("(www\\.)?google\\.(com|[a-z]{2}|com?\\.[a-z]{2})")
    private val youtube = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtubei.googleapis.com", "youtube.googleapis.com", "www.youtube-nocookie.com")

    /**
     * What to do with [name] by [setup]: the most specific of the family's sites wins (an allow over a block when
     * equal), then SafeSearch and YouTube's Restricted Mode. "Only allowed sites" is Chrome's alone: blocking every
     * other name would break the device's apps.
     */
    fun decide(setup: WebSetup, name: String): Action {
        fun hit(e: String) = name == e || name.endsWith(".$e")
        val a = setup.allowed.filter(::hit).maxOfOrNull { it.length } ?: -1
        val b = setup.blocked.filter(::hit).maxOfOrNull { it.length } ?: -1
        if (b > a) return Action.Block
        val r = setup.rule
        if (r.safeSearch) when {
            google.matches(name) -> return Action.Rewrite("forcesafesearch.google.com")
            name == "bing.com" || name == "www.bing.com" -> return Action.Rewrite("strict.bing.com")
            name == "duckduckgo.com" || name == "www.duckduckgo.com" -> return Action.Rewrite("safe.duckduckgo.com")
        }
        if (name in youtube) when (r.youtube) {
            YouTubeMode.STRICT -> return Action.Rewrite("restrict.youtube.com")
            YouTubeMode.MODERATE -> return Action.Rewrite("restrictmoderate.youtube.com")
            YouTubeMode.OFF -> {}
        }
        return if (a >= 0) Action.Network else Action.Pass
    }

    /** A query for [name]'s IPv4 addresses, with [id]. */
    fun query(id: Int, name: String): ByteArray {
        val q = name.split('.').filter { it.isNotEmpty() }
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf((id shr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        for (l in q) { out.write(l.length); out.write(l.toByteArray(Charsets.US_ASCII)) }
        out.write(byteArrayOf(0, 0, TYPE_A.toByte(), 0, 1))
        return out.toByteArray()
    }

    /** The IPv4 addresses in an answer, each as 4 bytes. */
    fun addresses(msg: ByteArray, len: Int = msg.size): List<ByteArray> {
        if (len < 12) return emptyList()
        val qd = u16(msg, 4)
        val an = u16(msg, 6)
        var i = 12
        fun skipName() {
            while (i < len) {
                val n = msg[i].toInt() and 0xff
                if (n == 0) { i++; return }
                if (n and 0xc0 == 0xc0) { i += 2; return }
                i += 1 + n
            }
        }
        repeat(qd) { skipName(); i += 4 }
        val out = mutableListOf<ByteArray>()
        repeat(an) {
            skipName()
            if (i + 10 > len) return out
            val type = u16(msg, i)
            val size = u16(msg, i + 8)
            i += 10
            if (i + size > len) return out
            if (type == TYPE_A && size == 4) out += msg.copyOfRange(i, i + 4)
            i += size
        }
        return out
    }

    /**
     * The answer to [q] in [msg]: [addrs] as its IPv4 addresses (none for a blocked name, or a type other than A),
     * NXDOMAIN when [blocked].
     */
    fun answer(msg: ByteArray, q: Query, addrs: List<ByteArray>, blocked: Boolean): ByteArray {
        val a = if (q.type == TYPE_A && !blocked) addrs else emptyList()
        val out = java.io.ByteArrayOutputStream()
        out.write(msg, 0, 2)
        // A response, recursion desired and available; NXDOMAIN for a blocked name.
        out.write(0x81 or (msg[2].toInt() and 0x01))
        out.write(0x80 or if (blocked) 3 else 0)
        out.write(byteArrayOf(0, 1, (a.size shr 8).toByte(), a.size.toByte(), 0, 0, 0, 0))
        out.write(msg, 12, q.end - 12)
        for (ip in a) {
            // The name, by pointing at the question's.
            out.write(byteArrayOf(0xc0.toByte(), 12, 0, TYPE_A.toByte(), 0, 1, 0, 0, 1, 0x2c, 0, 4))
            out.write(ip)
        }
        return out.toByteArray()
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)

    // ---- IPv4 and UDP around the DNS message, as the VPN reads and writes them.

    /** A UDP packet read from the VPN: who sent it, to where, and where its payload is. */
    data class Udp(val src: ByteArray, val dst: ByteArray, val srcPort: Int, val dstPort: Int, val start: Int, val len: Int)

    fun udp(p: ByteArray, len: Int): Udp? {
        if (len < 28 || (p[0].toInt() shr 4) != 4 || p[9].toInt() != 17) return null
        val ihl = (p[0].toInt() and 0x0f) * 4
        if (len < ihl + 8) return null
        val ulen = u16(p, ihl + 4)
        if (ulen < 8 || ihl + ulen > len) return null
        return Udp(p.copyOfRange(12, 16), p.copyOfRange(16, 20), u16(p, ihl), u16(p, ihl + 2), ihl + 8, ulen - 8)
    }

    /** The packet answering [to] with [payload]: addresses and ports swapped, UDP checksum left out as IPv4 allows. */
    fun reply(to: Udp, payload: ByteArray): ByteArray {
        val total = 28 + payload.size
        val p = ByteArray(total)
        p[0] = 0x45; p[2] = (total shr 8).toByte(); p[3] = total.toByte()
        p[6] = 0x40; p[8] = 64; p[9] = 17
        to.dst.copyInto(p, 12); to.src.copyInto(p, 16)
        var sum = 0
        for (i in 0 until 20 step 2) sum += u16(p, i)
        while (sum shr 16 != 0) sum = (sum and 0xffff) + (sum shr 16)
        val c = sum.inv() and 0xffff
        p[10] = (c shr 8).toByte(); p[11] = c.toByte()
        p[20] = (to.dstPort shr 8).toByte(); p[21] = to.dstPort.toByte()
        p[22] = (to.srcPort shr 8).toByte(); p[23] = to.srcPort.toByte()
        val ul = 8 + payload.size
        p[24] = (ul shr 8).toByte(); p[25] = ul.toByte()
        payload.copyInto(p, 28)
        return p
    }
}
