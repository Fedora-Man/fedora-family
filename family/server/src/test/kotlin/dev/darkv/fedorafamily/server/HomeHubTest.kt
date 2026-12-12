package dev.darkv.fedorafamily.server

import dev.darkv.fedorafamily.hub.Hub
import dev.darkv.fedorafamily.hub.HubHost
import dev.darkv.fedorafamily.hub.HubRole
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.net.Joined
import dev.darkv.fedorafamily.net.Link
import dev.darkv.fedorafamily.net.MODE_AUTH
import dev.darkv.fedorafamily.net.MODE_INVITE
import dev.darkv.fedorafamily.net.MODE_JOIN
import dev.darkv.fedorafamily.net.MODE_PAIR
import dev.darkv.fedorafamily.net.Msg
import dev.darkv.fedorafamily.net.ROLE_KID
import dev.darkv.fedorafamily.net.ROLE_PENDING
import dev.darkv.fedorafamily.net.ROLE_REMOVED
import dev.darkv.fedorafamily.net.Refused
import dev.darkv.fedorafamily.net.b64
import dev.darkv.fedorafamily.net.clientHandshake
import dev.darkv.fedorafamily.net.inviteKey
import dev.darkv.fedorafamily.net.newId
import dev.darkv.fedorafamily.net.unb64
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.Socket
import java.nio.file.Files

private class TestHost(override val dir: File) : HubHost

/** A parent's hub without Android: dials other hubs by hand, the way [dev.darkv.fedorafamily.hub.PhoneHub] does. */
private class PhoneLike(dir: File, role: HubRole) : Hub(TestHost(dir), role, 0) {
    // Like a build that hears of releases only from the home hub: no GitHub in the tests.
    override val releasesApi: String get() = ""
    var id = newId()
    override val selfId: String get() = if (role == HubRole.ADMIN) state.adminId else id
    val links = mutableListOf<Link>()

    fun dial(port: Int, mode: String, key: ByteArray?, name: String = "Parent"): Joined {
        val s = Socket("127.0.0.1", port).apply { soTimeout = 45_000 }
        val l = Link(s.getInputStream(), s.getOutputStream(), s, "Wi-Fi")
        val j = clientHandshake(l, selfId, mode, key, name, "Test")
        links += l
        outgoingUp(l, j.hub)
        Thread {
            try { while (true) outgoingFrame(l, l.read()) } catch (_: Exception) {} finally { outgoingDown(l) }
        }.apply { isDaemon = true; start() }
        return j
    }

    fun hangUp() { links.forEach { it.close() }; links.clear() }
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

class HomeHubTest {
    private val dirs = mutableListOf<File>()
    private fun dir() = Files.createTempDirectory("hub").toFile().also { dirs += it }

    @After fun clean() { dirs.forEach { it.deleteRecursively() } }

    private fun homePort(h: HomeHub): Int { waitFor("home hub listening") { h.port.value > 0 }; return h.port.value }

    @Test fun adminPairsParentJoinsAtHomeKidIsLockedThroughIt() {
        val home = HomeHub(TestHost(dir()), 0).apply { start() }
        val port = homePort(home)
        assertTrue(home.code.length == 8)

        val admin = PhoneLike(dir(), HubRole.ADMIN).apply { start() }
        admin.mutate(Mutation.RenameFamily("Fedora", "Dad"))

        // A wrong code is turned down, the right one pairs.
        try { admin.dial(port, MODE_PAIR, inviteKey("AAAAAAAA")); fail() } catch (e: Refused) { assertEquals("code", e.error) }
        val pairJ = admin.dial(port, MODE_PAIR, inviteKey(home.code))
        assertEquals(home.selfId, pairJ.hub)
        admin.mutate(Mutation.SetHome(pairJ.hub, "Home hub", listOf("127.0.0.1:$port")))
        waitFor("home hub has the family") { home.familyNow()?.name == "Fedora" && home.familyNow()?.home?.id == home.selfId }
        assertTrue(home.paired)
        waitFor("admin sees the home hub online") { admin.f.home?.online == true }

        // A second pairing is refused: it belongs to a family now.
        val other = PhoneLike(dir(), HubRole.ADMIN).apply { start(); mutate(Mutation.RenameFamily("Other", "X")) }
        try { other.dial(port, MODE_PAIR, inviteKey("AAAAAAAA")); fail() } catch (e: Refused) { assertEquals("busy", e.error) }

        // The admin invites the other parent, who joins at the home hub with the admin's device not involved.
        admin.mutate(Mutation.CreateInvite("Mum"))
        val code = admin.f.invites.single().code
        waitFor("invite reached the home hub") { home.familyNow()!!.invites.any { it.code == code } }
        val parent = PhoneLike(dir(), HubRole.PARENT).apply { start() }
        val pj = parent.dial(port, MODE_INVITE, inviteKey(code), "Mum")
        assertEquals(home.selfId, pj.hub)
        waitFor("parent has the family") { parent.family.value?.name == "Fedora" }
        waitFor("admin learns of the parent") { admin.f.parents.singleOrNull()?.name == "Mum" }
        assertEquals(b64(pj.secret), admin.f.parents.single().secret)
        waitFor("each sees the other through the home hub") { admin.f.parents.single().online && parent.isConnected(admin.f.adminId) }

        // A kid's device joins at the home hub; the other parent approves it.
        val kidId = newId()
        val ks = Socket("127.0.0.1", port)
        val kl = Link(ks.getInputStream(), ks.getOutputStream(), ks, "Wi-Fi")
        val kj = clientHandshake(kl, kidId, MODE_JOIN, null, "Sam", "Tablet")
        assertEquals(ROLE_PENDING, kj.role)
        waitFor("admin sees the request") { admin.f.requests.any { it.id == kidId } }
        parent.mutate(Mutation.Approve(kidId, "Sam"))
        waitFor("approval reaches the home hub") { home.familyNow()!!.kid(kidId) != null }
        kl.close()

        val s2 = Socket("127.0.0.1", port).apply { soTimeout = 10_000 }
        val kid = Link(s2.getInputStream(), s2.getOutputStream(), s2, "Wi-Fi")
        assertEquals(ROLE_KID, clientHandshake(kid, kidId, MODE_AUTH, kj.secret, "Sam", "Tablet").role)
        fun nextPolicy(): Msg.Policy { while (true) { val m = kid.read().msg; if (m is Msg.Policy) return m } }
        val p0 = nextPolicy()
        assertEquals(listOf("127.0.0.1:$port"), p0.policy.homes)
        waitFor("admin sees the kid online") { admin.f.kid(kidId)?.online == true }

        // Lock now on the admin's phone reaches the kid through the home hub.
        admin.mutate(Mutation.SetLocked(kidId, true))
        assertTrue(nextPolicy().policy.locked)
        kid.close()

        // The home hub goes away: the parents' devices meet directly and keep agreeing.
        admin.hangUp(); parent.hangUp()
        parent.dial(admin.port.value, MODE_AUTH, unb64(admin.f.parents.single().secret))
        admin.mutate(Mutation.AddBonus(kidId, 15))
        waitFor("bonus reaches the parent directly") { parent.f.kid(kidId)!!.grants.size == 1 }
        parent.mutate(Mutation.SetLocked(kidId, false))
        waitFor("unlock reaches the admin") { !admin.f.kid(kidId)!!.locked }
        parent.hangUp()

        // Back home: the home hub catches up from both.
        admin.dial(port, MODE_AUTH, unb64(home.config.adminSecret))
        parent.dial(port, MODE_AUTH, unb64(admin.f.parents.single().secret))
        waitFor("home hub caught up") { home.familyNow()!!.kid(kidId)!!.let { !it.locked && it.grants.size == 1 } }
        val strip = { f: dev.darkv.fedorafamily.model.Family -> f.copy(kids = f.kids.map { it.copy(online = false, status = null, installed = emptyList()) }, parents = f.parents.map { it.copy(online = false) }, home = f.home?.copy(online = false)) }
        waitFor("all three agree") { strip(admin.f) == strip(parent.f) && strip(parent.f) == strip(home.familyNow()!!) }

        // Removing the home hub cuts it off; it forgets the family and shows a new code.
        admin.mutate(Mutation.RemoveHome(home.selfId))
        waitFor("home hub forgot") { !home.paired && home.code.length == 8 && home.familyNow() == null }
        assertTrue(admin.f.kids.all { it.rekey })
    }

    @Test fun theAppsTheHomeHubCarriesReachTheParentsPhoneAndTheKidsDevice() {
        val apps = dir()
        File(apps, "FedoraFamily-0.28.0.1-kids-release.apk").writeBytes(ByteArray(300_000) { (it % 251).toByte() })
        File(apps, "FedoraFamily-0.28.0.1-parents-release.apk").writeBytes(ByteArray(200_000) { (it % 241).toByte() })
        val home = HomeHub(TestHost(dir()), 0, apps = apps, api = "").apply { start() }
        val port = homePort(home)
        waitFor("home hub offers its own release") { home.kidsRelease.value?.version == "0.28.0.1" }
        val r = home.kidsRelease.value!!
        assertTrue(r.fromHub)

        val admin = PhoneLike(dir(), HubRole.ADMIN).apply { start() }
        admin.mutate(Mutation.RenameFamily("Fedora", "Dad"))
        val pairJ = admin.dial(port, MODE_PAIR, inviteKey(home.code))
        admin.mutate(Mutation.SetHome(pairJ.hub, "Home hub", listOf("127.0.0.1:$port")))

        // The parent's phone hears of the release from the home hub, and its APKs follow over the same connection.
        waitFor("the phone knows the release") { admin.kidsRelease.value == r }
        waitFor("both APKs reached the phone", 15_000) { admin.haveFiles.value.containsAll(r.files) }
        assertEquals(200_000L, File(admin.apks, "${r.parentsFile}.apk").length())

        // A kid's device gets Family Kids from the home hub, nothing else involved.
        val kidId = newId()
        val ks = Socket("127.0.0.1", port)
        val kl = Link(ks.getInputStream(), ks.getOutputStream(), ks, "Wi-Fi")
        val kj = clientHandshake(kl, kidId, MODE_JOIN, null, "Sam", "Tablet")
        admin.mutate(Mutation.Approve(kidId, "Sam"))
        waitFor("approval reaches the home hub") { home.familyNow()!!.kid(kidId) != null }
        kl.close()
        val s2 = Socket("127.0.0.1", port).apply { soTimeout = 10_000 }
        val kid = Link(s2.getInputStream(), s2.getOutputStream(), s2, "Wi-Fi")
        clientHandshake(kid, kidId, MODE_AUTH, kj.secret, "Sam", "Tablet")
        kid.send(Msg.FileGet(r.kidsFile))
        var got = 0L
        var size = -1L
        while (true) {
            val fr = kid.read()
            fr.chunk?.let { got += it.size }
            when (val m = fr.msg) {
                is Msg.FileBegin -> size = m.size
                is Msg.FileEnd -> { assertTrue(m.ok); break }
                else -> {}
            }
        }
        assertEquals(300_000L, size)
        assertEquals(300_000L, got)
        kid.close()
    }

    @Test fun aRemovedParentCantClaimToBeTheAdminAtTheHomeHub() {
        val home = HomeHub(TestHost(dir()), 0).apply { start() }
        val port = homePort(home)
        val admin = PhoneLike(dir(), HubRole.ADMIN).apply { start(); mutate(Mutation.RenameFamily("Fedora", "Dad")) }
        val j = admin.dial(port, MODE_PAIR, inviteKey(home.code))
        admin.mutate(Mutation.SetHome(j.hub, "Home hub", emptyList()))
        admin.mutate(Mutation.CreateInvite("Mum"))
        val code = admin.f.invites.single().code
        waitFor("invite at home") { home.familyNow()?.invites?.isNotEmpty() == true }
        val parent = PhoneLike(dir(), HubRole.PARENT).apply { start() }
        val pj = parent.dial(port, MODE_INVITE, inviteKey(code), "Mum")
        waitFor("parent joined") { parent.family.value?.name == "Fedora" }
        admin.mutate(Mutation.RemoveParent(parent.id))
        waitFor("parent cut off") { parent.family.value == null }

        // Everything the removed parent knew: its own secret, and the admin's id. Neither gets it in.
        val adminId = admin.f.adminId
        val fake = PhoneLike(dir(), HubRole.PARENT).apply { id = adminId }
        try { fake.dial(port, MODE_AUTH, pj.secret); fail() } catch (e: Refused) { assertEquals("auth", e.error) }
        // Its own id gets nothing but the news that it was removed.
        assertEquals(ROLE_REMOVED, PhoneLike(dir(), HubRole.PARENT).apply { id = parent.id }.dial(port, MODE_AUTH, pj.secret).role)
    }

    @Test fun theHomeHubWakesAParentsPhoneThatIsAwayWhenAKidAsks() {
        val sent = java.util.concurrent.CopyOnWriteArrayList<dev.darkv.fedorafamily.model.Push>()
        val home = HomeHub(TestHost(dir()), 0, sendWake = { sent += it; 201 }).apply { start() }
        val port = homePort(home)
        val admin = PhoneLike(dir(), HubRole.ADMIN).apply { start(); mutate(Mutation.RenameFamily("Fedora", "Dad")) }
        val j = admin.dial(port, MODE_PAIR, inviteKey(home.code))
        admin.mutate(Mutation.SetHome(j.hub, "Home hub", emptyList()))
        val reg = dev.darkv.fedorafamily.model.Push("https://ntfy.example.com/upAbc?up=1", "k", "a", "v", "vk")
        admin.mutate(Mutation.SetAlerts(dev.darkv.fedorafamily.model.Alerts.PUSH))
        admin.mutate(Mutation.SetPush(admin.f.adminId, reg))
        waitFor("home hub has the registration") { home.familyNow()?.push?.get(admin.f.adminId) == reg }

        fun kidAsksToJoin(name: String) {
            val s = Socket("127.0.0.1", port)
            val l = Link(s.getInputStream(), s.getOutputStream(), s, "Wi-Fi")
            assertEquals(ROLE_PENDING, clientHandshake(l, newId(), MODE_JOIN, null, name, "Tablet").role)
            waitFor("request at home") { home.familyNow()!!.requests.any { it.name == name } }
            l.close()
        }

        // Connected: the phone hears it itself, no wake-up.
        kidAsksToJoin("Sam")
        Thread.sleep(300)
        assertTrue(sent.isEmpty())
        // Away and not connected: one wake-up, to the phone's own endpoint.
        admin.hangUp()
        waitFor("admin's phone gone") { !home.isConnected(admin.f.adminId) }
        kidAsksToJoin("Lina")
        waitFor("woken") { sent.size == 1 }
        assertEquals(reg, sent.single())
        // A second ask straight after doesn't wake it again: the phone fetches everything once it connects.
        kidAsksToJoin("Omar")
        Thread.sleep(300)
        assertEquals(1, sent.size)
    }
}
