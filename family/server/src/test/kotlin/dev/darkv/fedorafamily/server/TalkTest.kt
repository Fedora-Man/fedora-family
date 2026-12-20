package dev.darkv.fedorafamily.server

import dev.darkv.fedorafamily.hub.Hub
import dev.darkv.fedorafamily.hub.HubHost
import dev.darkv.fedorafamily.hub.HubRole
import dev.darkv.fedorafamily.hub.TalkWay
import dev.darkv.fedorafamily.model.KidStatus
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.net.AdpcmEncoder
import dev.darkv.fedorafamily.net.Link
import dev.darkv.fedorafamily.net.MODE_AUTH
import dev.darkv.fedorafamily.net.MODE_INVITE
import dev.darkv.fedorafamily.net.MODE_JOIN
import dev.darkv.fedorafamily.net.MODE_PAIR
import dev.darkv.fedorafamily.net.Msg
import dev.darkv.fedorafamily.net.ROLE_KID
import dev.darkv.fedorafamily.net.TALK_SINCE
import dev.darkv.fedorafamily.net.VOICE_PACKET
import dev.darkv.fedorafamily.net.adpcmDecode
import dev.darkv.fedorafamily.net.clientHandshake
import dev.darkv.fedorafamily.net.inviteKey
import dev.darkv.fedorafamily.net.newId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private class TalkHost(override val dir: File) : HubHost

/** A parent's hub without Android that keeps what kids say to it. */
private class Phone(dir: File, role: HubRole) : Hub(TalkHost(dir), role, 0) {
    val id = newId()
    override val selfId: String get() = if (role == HubRole.ADMIN) state.adminId else id
    val heard = LinkedBlockingQueue<Msg.Voice>()
    override fun heardVoice(m: Msg.Voice) { heard.add(m) }

    fun dial(port: Int, mode: String, key: ByteArray?, name: String = "Parent") = Socket("127.0.0.1", port).let { s ->
        val l = Link(s.getInputStream(), s.getOutputStream(), s, "Wi-Fi")
        val j = clientHandshake(l, selfId, mode, key, name, "Test")
        outgoingUp(l, j.hub)
        Thread { try { while (true) outgoingFrame(l, l.read()) } catch (_: Exception) {} finally { outgoingDown(l) } }.apply { isDaemon = true; start() }
        j
    }

    val f get() = family.value!!
}

private fun waitFor(what: String, ms: Long = 8000, ok: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) {
        if (try { ok() } catch (_: Exception) { false }) return
        Thread.sleep(20)
    }
    fail("Timed out waiting for: $what")
}

private fun <T> need(v: T?, what: String): T = v ?: throw AssertionError(what)

/** Talking between a parent's phone and a kid's device, through the home hub. */
class TalkTest {
    private val dirs = mutableListOf<File>()
    private fun dir() = Files.createTempDirectory("hub").toFile().also { dirs += it }

    @After fun clean() { dirs.forEach { it.deleteRecursively() } }

    @Test fun adpcmKeepsAVoiceRecognisable() {
        val coder = AdpcmEncoder()
        val pcm = ShortArray(VOICE_PACKET) { i -> (9000 * sin(2 * PI * 440 * i / 16_000.0) + 4000 * sin(2 * PI * 1250 * i / 16_000.0)).toInt().toShort() }
        // The second packet goes on from the first one's state, and still decodes on its own.
        coder.encode(pcm)
        val packet = coder.encode(pcm)
        assertEquals(4 + VOICE_PACKET / 2, packet.size)
        val back = adpcmDecode(packet)
        assertEquals(VOICE_PACKET, back.size)
        val err = pcm.indices.drop(32).map { abs(pcm[it] - back[it]).toDouble() }.average()
        assertTrue("average error $err", err < 600)
        assertEquals(0, adpcmDecode(ByteArray(2)).size)
    }

    @Test fun aParentTalksToAKidThroughTheHomeHubAndTheKidAnswers() {
        val home = HomeHub(TalkHost(dir()), 0).apply { start() }
        waitFor("home hub listening") { home.port.value > 0 }
        val port = home.port.value

        val admin = Phone(dir(), HubRole.ADMIN).apply { start(); mutate(Mutation.RenameFamily("Fedora", "Dad")) }
        val hubId = admin.dial(port, MODE_PAIR, inviteKey(home.code)).hub
        admin.mutate(Mutation.SetHome(hubId, "Home hub", listOf("127.0.0.1:$port")))
        admin.mutate(Mutation.CreateInvite("Mum"))
        val code = admin.f.invites.single().code
        waitFor("invite at the home hub") { home.familyNow()!!.invites.any { it.code == code } }
        val mum = Phone(dir(), HubRole.PARENT).apply { start() }
        mum.dial(port, MODE_INVITE, inviteKey(code), "Mum")
        waitFor("Mum has the family") { mum.family.value?.name == "Fedora" }

        // Two kids' devices join at the home hub.
        fun join(name: String): Pair<String, ByteArray> {
            val id = newId()
            val s = Socket("127.0.0.1", port)
            val l = Link(s.getInputStream(), s.getOutputStream(), s, "Wi-Fi")
            val j = clientHandshake(l, id, MODE_JOIN, null, name, "Tablet")
            waitFor("request for $name") { admin.f.requests.any { it.id == id } }
            admin.mutate(Mutation.Approve(id, name))
            waitFor("$name approved at the home hub") { home.familyNow()!!.kid(id) != null }
            l.close()
            return id to j.secret
        }
        val (samId, samSecret) = join("Sam")
        val (alexId, alexSecret) = join("Alex")
        fun connect(id: String, secret: ByteArray, name: String, version: String): Link {
            val s = Socket("127.0.0.1", port).apply { soTimeout = 10_000 }
            val l = Link(s.getInputStream(), s.getOutputStream(), s, "Wi-Fi")
            assertEquals(ROLE_KID, clientHandshake(l, id, MODE_AUTH, secret, name, "Tablet").role)
            l.send(Msg.Status(KidStatus(version = version)))
            return l
        }
        val sam = connect(samId, samSecret, "Sam", TALK_SINCE)
        val alex = connect(alexId, alexSecret, "Alex", "0.28.4")
        val voices = LinkedBlockingQueue<Msg.Voice>()
        Thread { try { while (true) (sam.read().msg as? Msg.Voice)?.let(voices::add) } catch (_: Exception) {} }.apply { isDaemon = true; start() }
        val alexHeard = LinkedBlockingQueue<Msg.Voice>()
        Thread { try { while (true) (alex.read().msg as? Msg.Voice)?.let(alexHeard::add) } catch (_: Exception) {} }.apply { isDaemon = true; start() }

        // Mum's phone sees which kid can hear talking: Alex's Family Kids is too old.
        waitFor("Sam can be talked to") { mum.talkTo(samId) == TalkWay.OK }
        waitFor("Alex's device is known to be old") { mum.talkTo(alexId) == TalkWay.OLD_KID }
        assertFalse(mum.talk(alexId, "t0", 0, "AAAA", true))

        // Mum talks: Sam's device hears it, in order, as from Mum's device.
        val talk = newId()
        for (i in 0 until 5) assertTrue(mum.talk(samId, talk, i, "AAAAAAAA", end = i == 4))
        val got = (0 until 5).map { need(voices.poll(5, TimeUnit.SECONDS), "piece $it didn't arrive") }
        assertEquals((0 until 5).toList(), got.map { it.seq })
        assertTrue(got.all { it.talk == talk && it.from == mum.selfId && it.name == "Mum" && it.to == samId })
        assertTrue(got.last().end)

        // Sam answers Mum, claiming to be Alex: the home hub says who it really is.
        sam.send(Msg.Voice("a1", mum.selfId, from = alexId, name = "Alex", seq = 0, audio = "AAAA", end = true))
        val answer = need(mum.heard.poll(5, TimeUnit.SECONDS), "the answer didn't arrive")
        assertEquals(samId, answer.from)
        assertEquals("Sam", answer.name)
        assertTrue(admin.heard.isEmpty())

        // A kid's device can't talk to another kid's, nor to the home hub.
        sam.send(Msg.Voice("a2", alexId, seq = 0, audio = "AAAA", end = true))
        sam.send(Msg.Voice("a3", hubId, seq = 0, audio = "AAAA", end = true))
        // And the admin still hears Sam after that, so the home hub didn't hang up on Sam.
        sam.send(Msg.Voice("a4", admin.selfId, seq = 0, audio = "AAAA", end = true))
        assertEquals("a4", need(admin.heard.poll(5, TimeUnit.SECONDS), "the admin didn't hear Sam").talk)
        assertTrue(alexHeard.isEmpty())
    }
}
