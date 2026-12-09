package dev.darkv.fedorafamily.server

import dev.darkv.fedorafamily.hub.HubHost
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.net.Link
import dev.darkv.fedorafamily.net.MODE_AUTH
import dev.darkv.fedorafamily.net.MODE_JOIN
import dev.darkv.fedorafamily.net.MODE_PAIR
import dev.darkv.fedorafamily.net.Msg
import dev.darkv.fedorafamily.net.ROLE_KID
import dev.darkv.fedorafamily.net.Refused
import dev.darkv.fedorafamily.net.WsInput
import dev.darkv.fedorafamily.net.WsOutput
import dev.darkv.fedorafamily.net.checkKnock
import dev.darkv.fedorafamily.net.cleanHubUrl
import dev.darkv.fedorafamily.net.clientHandshake
import dev.darkv.fedorafamily.net.inviteKey
import dev.darkv.fedorafamily.net.knock
import dev.darkv.fedorafamily.net.newId
import dev.darkv.fedorafamily.net.randomBytes
import dev.darkv.fedorafamily.net.wsLink
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files

private class Host(override val dir: File) : HubHost

/** The home hub from the internet: the four promises of 0.24.0, end to end. */
class InternetTest {
    private val dirs = mutableListOf<File>()
    private fun dir() = Files.createTempDirectory("hub").toFile().also { dirs += it }

    @After fun clean() { dirs.forEach { it.deleteRecursively() } }

    private fun freePort() = ServerSocket(0).use { it.localPort }

    private fun until(what: String, ms: Long = 8000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ok()) return; Thread.sleep(20) }
        fail("Timed out waiting for: $what")
    }

    private fun answers(port: Int) = try { Socket("127.0.0.1", port).close(); true } catch (_: Exception) { false }

    /** What the internet port says to a plain HTTP request with [header], or "" when it hangs up. */
    private fun httpStatus(port: Int, header: String = ""): String = Socket("127.0.0.1", port).use { s ->
        s.soTimeout = 5000
        s.getOutputStream().write(
            ("GET / HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n" +
                "Sec-WebSocket-Version: 13\r\n$header\r\n").toByteArray(),
        )
        s.getInputStream().bufferedReader().readLine().orEmpty()
    }

    @Test fun offUntilTheAdminSetsAnAddressThenOnlyKnownDevicesGetIn() {
        val wsPort = freePort()
        val home = HomeHub(Host(dir()), 0, wsPort).apply { start() }
        until("home hub listening") { home.port.value > 0 }
        val port = home.port.value

        // Paired and with a kid, as a family before 0.24.0: the internet port stays shut.
        val admin = (object : dev.darkv.fedorafamily.hub.Hub(Host(dir()), dev.darkv.fedorafamily.hub.HubRole.ADMIN, 0) {
            override val selfId get() = state.adminId
        }).apply { start(); mutate(Mutation.RenameFamily("Fedora", "Dad")) }
        val ps = Socket("127.0.0.1", port)
        val pl = Link(ps.getInputStream(), ps.getOutputStream(), ps, "Wi-Fi")
        val pj = clientHandshake(pl, admin.selfId, MODE_PAIR, inviteKey(home.code), "Dad", "Test")
        pl.close()
        assertTrue(home.paired)
        assertFalse(home.internetOpen)
        assertFalse(answers(wsPort))

        // The admin's changes reach the home hub over the home network, as before.
        val adminLink = run {
            val s = Socket("127.0.0.1", port)
            Link(s.getInputStream(), s.getOutputStream(), s, "Wi-Fi").also { l ->
                clientHandshake(l, admin.selfId, MODE_AUTH, pj.secret, "Dad", "Test")
            }
        }
        // Driven through its outgoing connection, as PhoneHub does.
        admin.outgoingUp(adminLink, home.selfId)
        Thread { try { while (true) admin.outgoingFrame(adminLink, adminLink.read()) } catch (_: Exception) {} }.apply { isDaemon = true; start() }

        // A kid's device joins on the home network, as before.
        admin.mutate(Mutation.SetHome(home.selfId, "Home hub", listOf("127.0.0.1:$port")))
        until("home hub has the family") { home.familyNow()?.name == "Fedora" }
        val kidId = newId()
        val js = Socket("127.0.0.1", port)
        val jl = Link(js.getInputStream(), js.getOutputStream(), js, "Wi-Fi")
        val kidSecret = clientHandshake(jl, kidId, MODE_JOIN, null, "Sam", "Tablet").secret
        until("admin sees the request") { admin.family.value!!.requests.any { it.id == kidId } }
        admin.mutate(Mutation.Approve(kidId, "Sam"))
        jl.close()
        until("home hub has the kid") { home.familyNow()?.kid(kidId) != null && home.familyNow()?.home?.id == home.selfId }
        assertFalse(home.internetOpen)

        // The admin gives it an internet address: the port opens.
        val url = "ws://127.0.0.1:$wsPort"
        admin.mutate(Mutation.SetHome(home.selfId, "Home hub", listOf("127.0.0.1:$port"), url = url))
        until("internet port open") { home.internetOpen && answers(wsPort) }
        assertEquals(url, home.url)

        // Changing the addresses the old way (no url) keeps it.
        admin.mutate(Mutation.SetHome(home.selfId, "Home hub", listOf("127.0.0.1:$port", "10.0.0.2")))
        until("addresses changed") { home.familyNow()!!.home!!.addresses.size == 2 }
        assertEquals(url, home.familyNow()!!.home!!.url)
        assertTrue(home.internetOpen)

        // A scanner, a bad knock and an old knock get a plain 404 and nothing of the family's protocol.
        assertTrue(httpStatus(wsPort).startsWith("HTTP/1.1 404"))
        assertTrue(httpStatus(wsPort, "X-Fedora-Family: $kidId.1.AAAA\r\n").startsWith("HTTP/1.1 404"))
        val stale = knock(kidId, kidSecret, System.currentTimeMillis() - 3600_000)
        assertTrue(httpStatus(wsPort, "X-Fedora-Family: $stale\r\n").startsWith("HTTP/1.1 404"))
        assertNull(wsLink(url, kidId, randomBytes(32), System.currentTimeMillis()))
        assertNull(wsLink(url, newId(), kidSecret, System.currentTimeMillis()))

        // The kid's device knocks with its own secret and gets in as on the home network, with the address in its rules.
        val kid = wsLink(url, kidId, kidSecret, System.currentTimeMillis())!!
        assertTrue(kid.remote)
        assertEquals(ROLE_KID, clientHandshake(kid, kidId, MODE_AUTH, kidSecret, "Sam", "Tablet").role)
        fun policy(): Msg.Policy { while (true) { val m = kid.read().msg; if (m is Msg.Policy) return m } }
        assertEquals(url, policy().policy.homeUrl)
        until("admin sees the kid online") { admin.family.value!!.kid(kidId)?.online == true }
        admin.mutate(Mutation.SetLocked(kidId, true))
        assertTrue(policy().policy.locked)
        // A big message crosses whole (frames over 64 KiB).
        kid.send(Msg.Icons(mapOf("a.b" to "x".repeat(20_000), "c.d" to "y".repeat(20_000))))
        kid.close()

        // Joining and pairing are for the home network: from the internet they are turned down even with a good knock,
        // although the proxy in front of the hub is at a home address.
        for (mode in listOf(MODE_JOIN, MODE_PAIR)) {
            val l = wsLink(url, kidId, kidSecret, System.currentTimeMillis())!!
            try { clientHandshake(l, newId(), mode, if (mode == MODE_PAIR) inviteKey("AAAAAAAA") else null, "X", "Y"); fail() }
            catch (e: Refused) { assertEquals("lan", e.error) } finally { l.close() }
        }

        // Turned off again: the port shuts.
        admin.mutate(Mutation.SetHome(home.selfId, "Home hub", listOf("127.0.0.1:$port"), url = ""))
        until("internet port shut") { !home.internetOpen && !answers(wsPort) }
    }

    @Test fun knocksAndAddresses() {
        val s = randomBytes(32)
        val now = System.currentTimeMillis()
        assertTrue(checkKnock(knock("abc", s, now), now) { listOf(s) })
        assertTrue(checkKnock(knock("abc", s, now - 10 * 60_000), now) { listOf(s) })
        assertFalse(checkKnock(knock("abc", s, now - 20 * 60_000), now) { listOf(s) })
        assertFalse(checkKnock(knock("abc", s, now), now) { emptyList() })
        assertFalse(checkKnock(knock("abc", s, now).replace("abc", "abd"), now) { listOf(s) })
        assertFalse(checkKnock(null, now) { listOf(s) })
        assertFalse(checkKnock("garbage", now) { listOf(s) })

        assertEquals("wss://family.example.com", cleanHubUrl(" family.example.com/ "))
        assertEquals("wss://family.example.com:8443/hub", cleanHubUrl("WSS://Family.Example.com:8443/hub/"))
        assertEquals("ws://192.168.1.10:47617", cleanHubUrl("ws://192.168.1.10:47617"))
        assertEquals("", cleanHubUrl("ws://family.example.com"))
        assertEquals("", cleanHubUrl("ws://8.8.8.8"))
        assertEquals("", cleanHubUrl("https://family.example.com"))
        assertEquals("", cleanHubUrl("wss://user@family.example.com"))
        assertEquals("", cleanHubUrl(""))
    }

    @Test fun webSocketCarriesAnyMessageSize() {
        val a = PipedOutputStream(); val ai = PipedInputStream(a, 1 shl 20)
        val sink = java.io.ByteArrayOutputStream()
        val out = WsOutput(a, mask = true)
        val input = WsInput(ai, WsOutput(sink, mask = false))
        for (n in listOf(1, 125, 126, 65535, 65536, 300_000)) {
            val data = randomBytes(n)
            out.write(data); out.flush()
            val got = ByteArray(n)
            var i = 0
            while (i < n) { val r = input.read(got, i, n - i); assertTrue(r > 0); i += r }
            assertArrayEquals(data, got)
        }
        // A ping gets a pong, and a close ends the stream.
        out.frame(0x9, byteArrayOf(1, 2)); out.frame(0x8, ByteArray(0))
        assertEquals(-1, input.read())
        assertEquals(0x8A, sink.toByteArray()[0].toInt() and 0xff)
    }
}
