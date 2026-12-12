package dev.darkv.fedorafamily

import dev.darkv.fedorafamily.model.webAt
import dev.darkv.fedorafamily.model.opens
import dev.darkv.fedorafamily.model.active
import dev.darkv.fedorafamily.model.AppGroup
import dev.darkv.fedorafamily.model.BreakRule
import dev.darkv.fedorafamily.model.Kid
import dev.darkv.fedorafamily.model.countBreaks
import dev.darkv.fedorafamily.model.untilBreak
import dev.darkv.fedorafamily.model.AppInfo
import dev.darkv.fedorafamily.model.AppMode
import dev.darkv.fedorafamily.model.CommandType
import dev.darkv.fedorafamily.model.AppRule
import dev.darkv.fedorafamily.model.DayRule
import dev.darkv.fedorafamily.model.DayState
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.Grant
import dev.darkv.fedorafamily.model.JoinRequest
import dev.darkv.fedorafamily.model.KidPolicy
import dev.darkv.fedorafamily.model.Mark
import dev.darkv.fedorafamily.model.OpLog
import dev.darkv.fedorafamily.model.Replica
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.model.Reason
import dev.darkv.fedorafamily.model.appBlocked
import dev.darkv.fedorafamily.model.apply
import dev.darkv.fedorafamily.model.mustStayOnline
import dev.darkv.fedorafamily.model.applyOp
import dev.darkv.fedorafamily.model.applyGrants
import dev.darkv.fedorafamily.model.evaluate
import dev.darkv.fedorafamily.model.policyFor
import dev.darkv.fedorafamily.model.ruleFor
import dev.darkv.fedorafamily.model.wish
import dev.darkv.fedorafamily.model.askOpensAt
import dev.darkv.fedorafamily.net.HubHandshake
import dev.darkv.fedorafamily.net.Link
import dev.darkv.fedorafamily.net.MODE_AUTH
import dev.darkv.fedorafamily.net.MODE_INVITE
import dev.darkv.fedorafamily.net.MODE_JOIN
import dev.darkv.fedorafamily.net.Msg
import dev.darkv.fedorafamily.net.ROLE_KID
import dev.darkv.fedorafamily.net.ROLE_PARENT
import dev.darkv.fedorafamily.net.ROLE_PENDING
import dev.darkv.fedorafamily.net.Refused
import dev.darkv.fedorafamily.net.clientHandshake
import dev.darkv.fedorafamily.net.inviteKey
import dev.darkv.fedorafamily.net.randomBytes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.Closeable
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class FamilyTest {
    private val zone = ZoneId.of("UTC")
    // 2026-11-12 is a Thursday.
    private fun at(h: Int, m: Int = 0, day: Int = 12) = LocalDateTime.of(2026, 11, day, h, m).atZone(zone).toInstant().toEpochMilli()
    private val policy = KidPolicy(days = List(7) { DayRule(8 * 60, 20 * 60, 120) })
    private val today = "2026-11-12"

    @Test fun opensAndLocksOnSchedule() {
        val before = evaluate(policy, DayState(), at(7, 59), zone)
        assertEquals(Reason.SCHEDULE, before.reason)
        assertEquals(at(8), before.unlockAt)
        assertEquals(Reason.OPEN, evaluate(policy, DayState(), at(8), zone).reason)
        assertEquals(Reason.OPEN, evaluate(policy, DayState(), at(19, 59), zone).reason)
        val after = evaluate(policy, DayState(), at(20), zone)
        assertEquals(Reason.SCHEDULE, after.reason)
        assertEquals(at(8, 0, 13), after.unlockAt)
    }

    @Test fun locksWhenTimeIsUsedUp() {
        assertEquals(60, evaluate(policy, DayState(today, 119 * 60), at(12), zone).leftSec)
        val v = evaluate(policy, DayState(today, 120 * 60), at(12), zone)
        assertEquals(Reason.LIMIT, v.reason)
        assertEquals(at(8, 0, 13), v.unlockAt)
        // Yesterday's count doesn't carry over.
        assertEquals(Reason.OPEN, evaluate(policy, DayState("2026-11-11", 120 * 60), at(12), zone).reason)
    }

    @Test fun timeLeftIsTheSmallerOfLimitAndClosing() {
        assertEquals(30 * 60, evaluate(policy, DayState(today, 0), at(19, 30), zone).leftSec)
    }

    @Test fun weekdaysDiffer() {
        val p = policy.copy(days = policy.days.mapIndexed { i, d -> if (i == 3) d.copy(limitMin = 0) else d })
        val v = evaluate(p, DayState(), at(12), zone)
        assertEquals(Reason.NO_TIME_TODAY, v.reason)
        assertEquals(at(8, 0, 13), v.unlockAt)
        assertEquals(Reason.OPEN, evaluate(p, DayState(), at(12, 0, 13), zone).reason)
    }

    @Test fun parentLockWins() {
        assertEquals(Reason.PARENT, evaluate(policy.copy(locked = true), DayState(), at(12), zone).reason)
    }

    @Test fun forcedOpenBeatsEveryRule() {
        // Outside its hours (3am) and over the day's limit, a parent's force-open still opens it.
        assertEquals(Reason.OPEN, evaluate(policy.copy(forcedOpen = true), DayState(today, 200 * 60), at(3), zone).reason)
        // A parent lock still wins over a force-open.
        assertEquals(Reason.PARENT, evaluate(policy.copy(forcedOpen = true, locked = true), DayState(), at(3), zone).reason)
    }

    @Test fun bonusExtendsLimit() {
        val p = policy.copy(grants = listOf(Grant("g1", today, 30)))
        val s = applyGrants(p, DayState(today, 120 * 60), at(12), zone)
        assertEquals(30, s.bonusMin)
        assertEquals(Reason.OPEN, evaluate(p, s, at(12), zone).reason)
        // Counted once, however often the policy arrives.
        assertEquals(s, applyGrants(p, s, at(12, 5), zone))
        assertEquals(Reason.LIMIT, evaluate(p, s.copy(usedSec = 150 * 60), at(13), zone).reason)
    }

    @Test fun bonusAfterClosingOpensFromNow() {
        val p = policy.copy(grants = listOf(Grant("g1", today, 30)))
        val s = applyGrants(p, DayState(today, 0), at(21), zone)
        assertEquals(Reason.OPEN, evaluate(p, s, at(21, 29), zone).reason)
        assertEquals(Reason.SCHEDULE, evaluate(p, s, at(21, 30), zone).reason)
    }

    @Test fun bonusDuringHoursMovesClosingTime() {
        val p = policy.copy(grants = listOf(Grant("g1", today, 30)))
        val s = applyGrants(p, DayState(today, 0), at(19), zone)
        assertEquals(Reason.OPEN, evaluate(p, s, at(20, 29), zone).reason)
        assertEquals(Reason.SCHEDULE, evaluate(p, s, at(20, 30), zone).reason)
    }

    @Test fun oldBonusIsIgnored() {
        val p = policy.copy(grants = listOf(Grant("g1", "2026-11-11", 30)))
        assertEquals(0, applyGrants(p, DayState(today), at(12), zone).bonusMin)
    }

    @Test fun appRules() {
        val p = policy.copy(rules = mapOf("game" to AppRule(AppMode.ALLOWED, 30), "bad" to AppRule(AppMode.BLOCKED), "phone" to AppRule(AppMode.ALWAYS)))
        assertTrue(appBlocked(p, DayState(today), "bad", today))
        assertTrue(appBlocked(p, DayState(today), "unknown", today))
        assertFalse(appBlocked(p.copy(defaultMode = AppMode.ALLOWED), DayState(today), "unknown", today))
        assertFalse(appBlocked(p, DayState(today), "phone", today))
        assertFalse(appBlocked(p, DayState(today, appSec = mapOf("game" to 29 * 60)), "game", today))
        assertTrue(appBlocked(p, DayState(today, appSec = mapOf("game" to 30 * 60)), "game", today))
        val s = applyGrants(p.copy(grants = listOf(Grant("g", today, 15, "game"))), DayState(today, appSec = mapOf("game" to 30 * 60)), at(12), zone)
        assertFalse(appBlocked(p, s, "game", today))
        assertEquals(0, s.bonusMin)
    }

    private var n = 0
    private fun Family.go(m: Mutation, admin: Boolean = true) = apply(m, admin, "Mum", 1000, today, { "id${n++}" }, { "CODE${n++}" })

    private fun family() = Family("Home", "Mum", requests = listOf(JoinRequest("k1", "Lina", "Tablet", "c2VjcmV0", "123456", 0)))
        .go(Mutation.Approve("k1", "Lina"))

    @Test fun kidRuleWinsOverFamilyRule() {
        var f = family().go(Mutation.SetFamilyApp("yt", AppRule(AppMode.ALLOWED, 60)))
        assertEquals(AppRule(AppMode.ALLOWED, 60), f.ruleFor(f.kids[0], "yt"))
        f = f.go(Mutation.SetKidApp("k1", "yt", AppRule(AppMode.BLOCKED)), admin = false)
        assertEquals(AppMode.BLOCKED, f.policyFor(f.kids[0]).ruleFor("yt").mode)
        f = f.go(Mutation.SetKidApp("k1", "yt", null))
        assertEquals(60, f.policyFor(f.kids[0]).ruleFor("yt").limitMin)
        assertEquals(AppMode.BLOCKED, f.policyFor(f.kids[0]).ruleFor("other").mode)
    }

    @Test fun parentsCantDoAdminThings() {
        val f = family()
        assertEquals(f, f.go(Mutation.RemoveKid("k1"), admin = false))
        assertEquals(f, f.go(Mutation.CreateInvite("Dad"), admin = false))
        val asked = f.copy(requests = listOf(JoinRequest("k2", "Omar", "Phone", "eA", "1", 0)))
        // Adding a kid is something parents can do too.
        assertEquals("Omar", asked.go(Mutation.Approve("k2", "Omar"), admin = false).kid("k2")?.name)
        assertTrue(asked.go(Mutation.Reject("k2"), admin = false).requests.isEmpty())
        assertEquals(1, f.go(Mutation.CreateInvite("Dad")).invites.size)
    }

    @Test fun bonusAndCommands() {
        var f = family().go(Mutation.AddBonus("k1", 30), admin = false)
        assertEquals(listOf(30), f.kids[0].grants.map { it.minutes })
        f = f.go(Mutation.Uninstall("k1", "game", "Game")).go(Mutation.Uninstall("k1", "game", "Game"))
        assertEquals(1, f.kids[0].commands.size)
        f = f.go(Mutation.CancelCommand("k1", f.kids[0].commands[0].id))
        assertTrue(f.kids[0].commands.isEmpty())
    }

    @Test fun kidAsksForAnApp() {
        var f = family()
        val ask = { label: String, pkg: String -> f = f.copy(kids = f.kids.map { it.wish(label, pkg, 1, "w" + it.wishes.size) }) }
        ask("Some Game", "https://play.google.com/store/apps/details?id=org.example.game")
        ask("Some Game", "org.example.game") // asking twice keeps one request
        ask("Drawing", "")
        ask("", "") // nothing to ask for
        val k = f.kids[0]
        assertEquals(listOf("org.example.game", ""), k.wishes.map { it.pkg })
        assertEquals(k.wishes, f.policyFor(k).wishes)

        // Yes to an app that isn't there: allowed for this kid and sent to Google Play on the device.
        var g = f.go(Mutation.GrantWish("k1", k.wishes[0].id), admin = false)
        assertEquals(AppMode.ALLOWED, g.kids[0].apps["org.example.game"]?.mode)
        assertEquals(CommandType.INSTALL_PLAY, g.kids[0].commands.single().type)
        // A wish with only a name needs a link from the parent.
        g = g.go(Mutation.GrantWish("k1", k.wishes[1].id))
        assertEquals(1, g.kids[0].wishes.size)
        g = g.go(Mutation.GrantWish("k1", k.wishes[1].id, "https://play.google.com/store/apps/details?id=org.example.draw&hl=en"))
        assertTrue(g.kids[0].wishes.isEmpty())
        assertEquals(listOf("org.example.game", "org.example.draw"), g.kids[0].commands.map { it.pkg })

        // An installed app that is blocked only gets allowed, and no is just no.
        val there = f
        g = there.go(Mutation.GrantWish("k1", k.wishes[0].id, installed = true))
        assertTrue(g.kids[0].commands.isEmpty())
        assertEquals(AppMode.ALLOWED, g.kids[0].apps["org.example.game"]?.mode)
        g = there.go(Mutation.DenyWish("k1", k.wishes[1].id))
        assertEquals(listOf("org.example.game"), g.kids[0].wishes.map { it.pkg })
        assertTrue(g.kids[0].log.first().text.contains("said no to Drawing"))
    }

    @Test fun timeForAllKidsUnlessAKidHasTheirOwn() {
        val week = List(7) { DayRule(9 * 60, 18 * 60, 60) }
        var f = family().go(Mutation.SetDays(null, week), admin = false)
        assertEquals(week, f.policyFor(f.kids[0]).days)
        val own = List(7) { DayRule(10 * 60, 12 * 60, 30) }
        f = f.go(Mutation.SetDays("k1", own), admin = false)
        assertEquals(own, f.policyFor(f.kids[0]).days)
        f = f.go(Mutation.SetDays("k1", null))
        assertEquals(week, f.policyFor(f.kids[0]).days)
        assertEquals(f, f.go(Mutation.SetDays(null, List(3) { DayRule() })))
    }

    @Test fun appsWithoutARuleAreAlwaysBlocked() {
        val f = family().go(Mutation.SetDefaultMode(AppMode.ALLOWED))
        assertEquals(AppMode.BLOCKED, f.ruleFor(f.kids[0], "some.app").mode)
        assertEquals(AppMode.BLOCKED, f.policyFor(f.kids[0]).ruleFor("some.app").mode)
    }

    @Test fun parentsSortAppsOntoHomeScreenShelves() {
        var f = family().go(Mutation.SetAppGroup("org.example.paint", AppGroup.CREATE))
        assertEquals(AppGroup.CREATE, f.policyFor(f.kids[0]).groups["org.example.paint"])
        f = f.go(Mutation.SetAppGroup("org.example.paint", null))
        assertTrue(f.policyFor(f.kids[0]).groups.isEmpty())
    }

    @Test fun removedKidLeavesATombstone() {
        val g = family().go(Mutation.RemoveKid("k1"))
        assertNull(g.kid("k1"))
        assertEquals("k1", g.removed.single().id)
    }

    @Test fun oneOtherParentAndRemovingThemRekeysKids() {
        var f = family().go(Mutation.CreateInvite("Dad", "CODE"))
        f = f.go(Mutation.AddParent("p1", "Dad", "Phone", "c2Vj", "CODE"))
        assertEquals(listOf("p1"), f.parents.map { it.id })
        assertTrue(f.invites.isEmpty())
        // Only one other parent.
        assertEquals(f, f.go(Mutation.CreateInvite("Someone")))
        assertEquals(f, f.go(Mutation.AddParent("p2", "Other", "Phone", "eA", "X")))
        f = f.go(Mutation.RemoveParent("p1"))
        assertTrue(f.kids.all { it.rekey })
        f = f.go(Mutation.KidNextSecret("k1", "bmV3"))
        assertEquals("c2VjcmV0", f.kids[0].secret)
        f = f.go(Mutation.KidSecret("k1"))
        assertEquals("bmV3", f.kids[0].secret)
        assertFalse(f.kids[0].rekey)
    }

    /** Swaps changes both ways, the way two hubs do when they reach each other. */
    private fun sync(a: Replica, b: Replica) {
        b.seen(a.log.clock); b.merge(a.missing(b.vv)!!)
        a.seen(b.log.clock); a.merge(b.missing(a.vv)!!)
        a.compact(b.vv, b.log.clock)
        b.compact(a.vv, a.log.clock)
    }

    @Test fun bothParentsChangeThingsApartAndAgreeAfterwards() {
        val start = family().copy(adminId = "A")
        val a = Replica(OpLog(start))
        a.local("A", "Mum", Mutation.AddParent("B", "Dad", "Phone", "c2Vj", ""), 100, today)
        // The other parent's device starts from the admin's family.
        val b = Replica(OpLog())
        b.adopt(a.state, a.vv, a.log.clock)
        a.compact(b.vv, b.log.clock)

        // Apart: each makes changes without the other, also to the same thing.
        a.local("A", "Mum", Mutation.SetLocked("k1", true), 200, today)
        a.local("A", "Mum", Mutation.AddBonus("k1", 15), 210, today)
        b.local("B", "Dad", Mutation.SetLocked("k1", false), 205, today)
        b.local("B", "Dad", Mutation.SetKidApp("k1", "yt", AppRule(AppMode.ALLOWED)), 220, today)
        b.local("B", "Dad", Mutation.Install("k1", "Game", play = "org.example.game"), 230, today)
        assertTrue(a.state != b.state)

        sync(a, b)
        assertEquals(a.state, b.state)
        val k = a.state.kids[0]
        // The later change wins, nothing is lost, and the install has the same id on both.
        assertFalse(k.locked)
        assertEquals(listOf(15), k.grants.map { it.minutes })
        assertEquals(AppMode.ALLOWED, k.apps["yt"]?.mode)
        assertEquals(b.state.kids[0].commands, k.commands)
        assertTrue(a.log.ops.size < 6)

        // A kid's device reports to the admin's hub that the install is done; the other parent hears it later.
        a.local("A", "Lina", Mutation.KidResult("k1", k.commands[0].id, true, "org.example.game"), 300, today)
        b.local("B", "Dad", Mutation.AddBonus("k1", 30), 290, today)
        sync(a, b)
        assertEquals(a.state, b.state)
        assertTrue(a.state.kids[0].commands.isEmpty())
        assertEquals(listOf(15, 30), a.state.kids[0].grants.map { it.minutes })
        // Every change both have is folded into the starting point once neither can be followed by an earlier one.
        sync(a, b)
        assertEquals(a.state, b.state)
        assertEquals(a.state, Replica(a.log).state)
    }

    @Test fun threeCopiesFoldOnlyWhatEveryCopyHas() {
        val base = Family(name = "F", adminId = "a")
        val a = Replica(OpLog(base)); val b = Replica(OpLog(base)); val c = Replica(OpLog(base))
        val ops = (1..5).map { a.local("a", "Dad", Mutation.SetFamilyApp("p$it", AppRule(AppMode.ALLOWED)), 1000L + it, "2026-11-19") }
        b.merge(ops)
        // The home copy (b) said what it has; the other parent's (c) hasn't said anything yet: nothing is folded.
        a.note("b", b.mark)
        a.compactFor(listOf("b", "c"))
        assertEquals(5, a.log.ops.size)
        assertEquals(ops, a.missing(c.vv))
        // Once c has caught up and said so, all of it can go into the starting point.
        c.merge(a.missing(c.vv)!!)
        a.note("c", c.mark)
        a.compactFor(listOf("b", "c"))
        assertEquals(0, a.log.ops.size)
        assertEquals(a.state, c.state)
        // A change c makes later still sorts after the folded ones, and lands the same on every copy.
        val late = c.local("c", "Mum", Mutation.SetFamilyApp("p1", null), 999, "2026-11-19")
        a.merge(listOf(late)); b.merge(listOf(late))
        assertEquals(c.state, a.state)
        assertEquals(c.state, b.state)
        assertFalse("p1" in a.state.apps)
    }

    @Test fun homeHubTakesTheOtherParentInButNothingElseAdminOnly() {
        val f = Family(name = "F", adminId = "a", home = dev.darkv.fedorafamily.model.HomeHub("h"))
        fun by(who: String, m: Mutation) = f.applyOp(dev.darkv.fedorafamily.model.Op(who, 1, 1, "2026-11-19", "x", m))
        assertEquals(1, by("h", Mutation.AddParent("p", "Mum", "", "s", "")).parents.size)
        assertEquals(0, by("x", Mutation.AddParent("p", "Mum", "", "s", "")).parents.size)
        assertEquals(f, by("h", Mutation.RenameFamily("Hacked", "h")))
        assertEquals(f, by("h", Mutation.RemoveHome("h")))
        assertNull(by("a", Mutation.RemoveHome("h")).home)
        assertEquals(listOf("192.168.1.10"), by("a", Mutation.SetHome("h", "Home", listOf(" 192.168.1.10 ", ""))).home!!.addresses)
    }

    @Test fun aPhoneRegistersOnlyItselfForWakeUpsAndOnlyWhileTheAdminWantsThem() {
        val f = Family(name = "F", adminId = "a", parents = listOf(dev.darkv.fedorafamily.model.Parent("p", "Dad")))
        fun Family.by(who: String, m: Mutation) = applyOp(dev.darkv.fedorafamily.model.Op(who, 1, 1, "2026-12-10", "x", m))
        val reg = dev.darkv.fedorafamily.model.Push("https://ntfy.sh/upAbC123?up=1", "k", "au", "v", "vk")
        val alerts = dev.darkv.fedorafamily.model.Alerts.PUSH
        // Off until the admin picks it, and only the admin can.
        assertEquals(f, f.by("a", Mutation.SetPush("a", reg)))
        assertEquals(f, f.by("p", Mutation.SetAlerts(alerts)))
        val on = f.by("a", Mutation.SetAlerts(alerts))
        assertEquals(alerts, on.alerts)
        // Each phone for itself, a phone of the family's, with an endpoint that looks like one.
        val both = on.by("a", Mutation.SetPush("a", reg)).by("p", Mutation.SetPush("p", reg))
        assertEquals(setOf("a", "p"), both.push.keys)
        assertEquals(on, on.by("a", Mutation.SetPush("p", reg)))
        assertEquals(on, on.by("x", Mutation.SetPush("x", reg)))
        assertEquals(on, on.by("a", Mutation.SetPush("a", reg.copy(endpoint = "ftp://x.example.com/up"))))
        assertEquals(setOf("p"), both.by("a", Mutation.SetPush("a", null)).push.keys)
        // Removing the other parent drops theirs; going back to the app's own connection drops them all.
        assertEquals(setOf("a"), both.by("a", Mutation.RemoveParent("p")).push.keys)
        val off = both.by("a", Mutation.SetAlerts(dev.darkv.fedorafamily.model.Alerts.APP))
        assertTrue(off.push.isEmpty())
    }

    @Test fun aWakeUpIsEncryptedForThePhoneAndSignedWithItsKey() {
        val k = dev.darkv.fedorafamily.net.newPushKeys()
        val body = dev.darkv.fedorafamily.net.encryptPush("wake".toByteArray(), k.key, k.auth)
        assertFalse(String(body, Charsets.ISO_8859_1).contains("wake"))
        assertEquals("wake", String(dev.darkv.fedorafamily.net.decryptPush(body, k.key, k.keyPrivate, k.auth)))
        // The VAPID JWT: for the push server's origin, and its ES256 signature checks with the phone's public key.
        val h = dev.darkv.fedorafamily.net.vapidHeader("https://ntfy.example.com:8443/upX?up=1", k.vapid, k.vapidKey)
        val jwt = h.removePrefix("vapid t=").substringBefore(", k=")
        assertEquals(k.vapid, h.substringAfter(", k="))
        val (head, claims, sig) = jwt.split('.')
        assertTrue(String(java.util.Base64.getUrlDecoder().decode(claims)).contains("\"aud\":\"https://ntfy.example.com:8443\""))
        val raw = java.util.Base64.getUrlDecoder().decode(sig)
        assertEquals(64, raw.size)
        fun der(b: ByteArray): ByteArray { val t = b.dropWhile { it == 0.toByte() }.toByteArray(); val v = if (t[0] < 0) byteArrayOf(0) + t else t; return byteArrayOf(2, v.size.toByte()) + v }
        val seq = der(raw.copyOfRange(0, 32)) + der(raw.copyOfRange(32, 64))
        val pub = java.util.Base64.getUrlDecoder().decode(k.vapid)
        val kf = java.security.KeyFactory.getInstance("EC")
        val params = (java.security.KeyPairGenerator.getInstance("EC").apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair().public as java.security.interfaces.ECPublicKey).params
        val key = kf.generatePublic(java.security.spec.ECPublicKeySpec(java.security.spec.ECPoint(java.math.BigInteger(1, pub.copyOfRange(1, 33)), java.math.BigInteger(1, pub.copyOfRange(33, 65))), params))
        val ok = java.security.Signature.getInstance("SHA256withECDSA").apply { initVerify(key); update("$head.$claims".toByteArray()) }
            .verify(byteArrayOf(0x30, seq.size.toByte()) + seq)
        assertTrue(ok)
    }

    @Test fun theHomeHubsInternetAddressIsOptionalAndKeptByOldStyleChanges() {
        val f = Family(name = "F", adminId = "a", home = dev.darkv.fedorafamily.model.HomeHub("h"), kids = listOf(dev.darkv.fedorafamily.model.Kid("k", "Sam")))
        fun Family.by(who: String, m: Mutation) = applyOp(dev.darkv.fedorafamily.model.Op(who, 1, 1, "2026-12-09", "x", m))
        // None until the admin sets one, and the kid's rules say so.
        assertEquals("", f.home!!.url)
        assertEquals("", f.policyFor(f.kids[0]).homeUrl)
        val on = f.by("a", Mutation.SetHome("h", "Home", listOf("192.168.1.10"), url = " family.example.com/ "))
        assertEquals("wss://family.example.com", on.home!!.url)
        assertEquals("wss://family.example.com", on.policyFor(on.kids[0]).homeUrl)
        // Changing the addresses without a url keeps it; a parent who isn't the admin can't set it; "" turns it off.
        assertEquals("wss://family.example.com", on.by("a", Mutation.SetHome("h", "Home", listOf("10.0.0.2"))).home!!.url)
        assertEquals(f, f.by("p", Mutation.SetHome("h", "Home", emptyList(), url = "wss://evil.example.com")))
        assertEquals("", on.by("a", Mutation.SetHome("h", "Home", emptyList(), url = "")).home!!.url)
        // Not a wss:// address: none.
        assertEquals("", f.by("a", Mutation.SetHome("h", "Home", emptyList(), url = "http://x.example.com")).home!!.url)
    }

    @Test fun aDeviceMustStayConnectedUnlessAParentAllowsIt() {
        val now = 1_000_000_000L
        var f = Family(name = "F", kids = listOf(dev.darkv.fedorafamily.model.Kid("k", "Sam")))
        assertTrue(f.policyFor(f.kids[0]).mustStayOnline(now))
        f = f.apply(Mutation.SetOffline("k", true, 120), false, "Mum", now, "2026-11-19", { "x" })
        val p = f.policyFor(f.kids[0])
        assertFalse(p.mustStayOnline(now + 60 * 60_000L))
        assertTrue(p.mustStayOnline(now + 121 * 60_000L))
        f = f.apply(Mutation.SetOffline("k", true), false, "Mum", now, "2026-11-19", { "x" })
        assertFalse(f.policyFor(f.kids[0]).mustStayOnline(now + 999 * 60_000L))
        f = f.apply(Mutation.SetOffline("k", false), false, "Mum", now, "2026-11-19", { "x" })
        assertTrue(f.policyFor(f.kids[0]).mustStayOnline(now))
        assertEquals(10, f.policyFor(f.kids[0]).offlineGraceMin)
        f = f.apply(Mutation.SetOfflineGrace("k", 5), false, "Mum", now, "2026-11-19", { "x" })
        assertEquals(5, f.policyFor(f.kids[0]).offlineGraceMin)
        f = f.apply(Mutation.SetOfflineGrace("k", 0), false, "Mum", now, "2026-11-19", { "x" })
        assertEquals(1, f.kids[0].offlineGraceMin)
        f = f.apply(Mutation.KidWentOffline("k", now, now + 20 * 60_000L), false, "Sam", now, "2026-11-19", { "x" })
        assertTrue(f.kids[0].log.first().text.contains("for 20 min"))
    }

    @Test fun kidsEarnTimeWithTasksOncePerDay() {
        val now = 1_000_000_000L
        val d = "2026-11-19"
        var n = 0
        fun Family.ap(m: Mutation, who: String = "Mum", day: String = d) = apply(m, false, who, now, day, { "id${n++}" })
        var f = Family(name = "F", kids = listOf(dev.darkv.fedorafamily.model.Kid("k", "Sam")))
        f = f.ap(Mutation.SetChore(dev.darkv.fedorafamily.model.Chore("c1", " Tidy my room ", 20, "🧹")))
        assertEquals("Tidy my room", f.chores.single().title)
        f = f.ap(Mutation.KidDidChore("k", "c1"), "Sam")
        f = f.ap(Mutation.KidDidChore("k", "c1"), "Sam")
        assertEquals(1, f.kids[0].claims.size)
        assertEquals(listOf("c1"), f.policyFor(f.kids[0]).claimed)
        f = f.ap(Mutation.AnswerClaim("k", f.kids[0].claims[0].id, true))
        val p = f.policyFor(f.kids[0])
        assertEquals(listOf("c1"), p.earned)
        assertTrue(p.claimed.isEmpty())
        assertEquals(20, p.grants.single().minutes)
        // Done today already: no second claim. Tomorrow it can be done again.
        f = f.ap(Mutation.KidDidChore("k", "c1"), "Sam")
        assertTrue(f.kids[0].claims.isEmpty())
        f = f.ap(Mutation.KidDidChore("k", "c1"), "Sam", "2026-11-20")
        assertEquals(1, f.kids[0].claims.size)
        f = f.ap(Mutation.AnswerClaim("k", f.kids[0].claims[0].id, false), day = "2026-11-20")
        assertTrue(f.kids[0].claims.isEmpty())
        // A task that doesn't exist can't be claimed.
        assertEquals(f, f.ap(Mutation.KidDidChore("k", "nope"), "Sam"))
    }

    @Test fun askingForTimeCarriesAReasonAndTheKidsScreenFollowsTheParent() {
        val now = 1_000_000_000L
        var f = Family(name = "F", kids = listOf(dev.darkv.fedorafamily.model.Kid("k", "Sam")))
        f = f.apply(Mutation.KidAskTime("k", 15, "homework"), false, "Sam", now, "2026-11-19", { "x" })
        assertEquals("homework", f.policyFor(f.kids[0]).timeRequest!!.reason)
        assertEquals("for homework", dev.darkv.fedorafamily.model.reasonText("homework"))
        f = f.apply(Mutation.AddBonus("k", 15), false, "Mum", now, "2026-11-19", { "g" })
        assertNull(f.policyFor(f.kids[0]).timeRequest)
        f = f.apply(Mutation.SetKidScreen("k", dev.darkv.fedorafamily.model.KidStyle.LITTLE, "ar", 30), false, "Mum", now, "2026-11-19", { "x" })
        val p = f.policyFor(f.kids[0])
        assertEquals(dev.darkv.fedorafamily.model.KidStyle.LITTLE, p.style)
        assertEquals("ar", p.lang)
        assertEquals(30, p.learnFirst)
        f = f.apply(Mutation.SetKidScreen("k", dev.darkv.fedorafamily.model.KidStyle.BIG, "xx", 999), false, "Mum", now, "2026-11-19", { "x" })
        assertEquals("en", f.kids[0].lang)
        assertEquals(180, f.kids[0].learnFirst)
    }

    @Test fun playLinks() {
        assertEquals("org.example.app", dev.darkv.fedorafamily.model.playId("https://play.google.com/store/apps/details?id=org.example.app&hl=en"))
        assertEquals("org.example.app", dev.darkv.fedorafamily.model.playId(" org.example.app "))
        assertNull(dev.darkv.fedorafamily.model.playId("some game"))
        val f = family().go(Mutation.Install("k1", "org.example.app", play = "market://details?id=org.example.app"), admin = false)
        assertEquals("org.example.app", f.kids[0].commands.single().pkg)
        assertTrue(family().go(Mutation.Install("k1", "x", play = "not a link")).kids[0].commands.isEmpty())
    }

    @Test fun decidingAboutAnAppAnswersTheKidsRequest() {
        val asked = family().let { f -> f.copy(kids = f.kids.map { it.copy(appRequests = listOf(dev.darkv.fedorafamily.model.AppInfo("game", "Game")), apps = mapOf("game" to AppRule(AppMode.BLOCKED))) }) }
        val allowed = asked.go(Mutation.SetKidApp("k1", "game", AppRule(AppMode.ALLOWED)), admin = false)
        assertTrue(allowed.kids[0].appRequests.isEmpty())
        assertEquals(AppMode.ALLOWED, allowed.ruleFor(allowed.kids[0], "game").mode)
        val kept = asked.go(Mutation.DismissAppRequest("k1", "game"), admin = false)
        assertTrue(kept.kids[0].appRequests.isEmpty())
        assertEquals(AppMode.BLOCKED, kept.ruleFor(kept.kids[0], "game").mode)
        assertTrue(asked.go(Mutation.Uninstall("k1", "game", "Game")).kids[0].appRequests.isEmpty())
    }

    // ---- The connection

    private fun pair(): Pair<Link, Link> {
        val a = PipedOutputStream(); val b = PipedOutputStream()
        val nothing = Closeable {}
        return Link(PipedInputStream(b, 1 shl 16), a, nothing, "test") to Link(PipedInputStream(a, 1 shl 16), b, nothing, "test")
    }

    private val pool = Executors.newCachedThreadPool()

    @Test fun kidJoinsThenAuthenticates() {
        val (c, h) = pair()
        val hub = pool.submit(Callable { HubHandshake(h).also { it.accept(it.newSecret, ROLE_PENDING) } })
        val joined = clientHandshake(c, "kid1", MODE_JOIN, null, "Lina", "Tablet")
        assertEquals(ROLE_PENDING, joined.role)
        assertEquals("Lina", hub.get().auth.name)
        assertArrayEquals(hub.get().newSecret, joined.secret)
        assertEquals(hub.get().code, joined.code)

        // Messages cross the encrypted link both ways.
        c.send(Msg.AskTime(30))
        assertEquals(Msg.AskTime(30), h.read().msg)
        h.sendChunk(byteArrayOf(1, 2, 3), 3)
        assertArrayEquals(byteArrayOf(1, 2, 3), c.read().chunk)

        val (c2, h2) = pair()
        val secret = joined.secret
        val again = pool.submit(Callable { HubHandshake(h2).also { assertTrue(it.proves(secret)); it.accept(secret, ROLE_KID) } })
        assertEquals(ROLE_KID, clientHandshake(c2, "kid1", MODE_AUTH, secret, "", "").role)
        again.get()
    }

    @Test fun wrongSecretIsRefused() {
        val (c, h) = pair()
        val real = randomBytes(32)
        pool.submit { HubHandshake(h).also { if (it.proves(real)) it.accept(real, ROLE_KID) else it.refuse("auth") } }
        try {
            clientHandshake(c, "kid1", MODE_AUTH, randomBytes(32), "", "")
            fail()
        } catch (e: Refused) {
            assertEquals("auth", e.error)
        }
    }

    @Test fun aHubThatDoesntKnowTheSecretIsNotBelieved() {
        val (c, h) = pair()
        pool.submit { HubHandshake(h).accept(randomBytes(32), ROLE_KID) }
        try {
            clientHandshake(c, "kid1", MODE_AUTH, randomBytes(32), "", "")
            fail()
        } catch (e: Refused) {
            fail()
        } catch (_: java.io.IOException) {
        }
    }

    @Test fun inviteCodeMustMatch() {
        val (c, h) = pair()
        val hub = pool.submit(Callable { HubHandshake(h).also { assertTrue(it.proves(inviteKey("ABCD2345"))); it.accept(inviteKey("ABCD2345"), ROLE_PARENT) } })
        val j = clientHandshake(c, "p1", MODE_INVITE, inviteKey("abcd-2345"), "Dad", "Phone")
        assertEquals(ROLE_PARENT, j.role)
        assertArrayEquals(hub.get().newSecret, j.secret)

        val (c2, h2) = pair()
        val wrong = pool.submit(Callable { HubHandshake(h2).proves(inviteKey("ABCD2345")) })
        pool.submit { try { clientHandshake(c2, "p2", MODE_INVITE, inviteKey("ZZZZ2345"), "X", "Y") } catch (_: Exception) {} }
        assertFalse(wrong.get())
    }

    @Test
    fun `a break comes after the play time and doesn't use up time`() {
        val p = KidPolicy(breaks = BreakRule(everyMin = 45, breakMin = 10))
        val noon = at(12)
        var s = DayState(day = "2026-11-12")
        s = countBreaks(p, s, 44 * 60, playing = true, nowMs = noon)
        assertEquals(Reason.OPEN, evaluate(p, s, noon, zone).reason)
        assertEquals(60, untilBreak(p, s))
        s = countBreaks(p, s, 60, playing = true, nowMs = noon)
        val v = evaluate(p, s, noon + 60_000, zone)
        assertEquals(Reason.BREAK, v.reason)
        assertEquals(noon + 10 * 60_000L, v.unlockAt)
        // Over by itself, with the count started again.
        assertEquals(Reason.OPEN, evaluate(p, s, noon + 11 * 60_000L, zone).reason)
        assertEquals(0, s.playSec)
    }

    @Test
    fun `a pause as long as a break counts as one`() {
        val p = KidPolicy(breaks = BreakRule(everyMin = 30, breakMin = 10))
        var s = DayState(day = "2026-11-12")
        s = countBreaks(p, s, 25 * 60, playing = true, nowMs = at(12))
        s = countBreaks(p, s, 9 * 60, playing = false, nowMs = at(12))
        assertEquals(25 * 60, s.playSec)
        s = countBreaks(p, s, 60, playing = false, nowMs = at(12))
        assertEquals(0, s.playSec)
        // Without breaks nothing is counted.
        assertEquals(-1, untilBreak(KidPolicy(), s))
    }

    @Test
    fun `a kid's own breaks win over the family's`() {
        val kid = Kid(id = "k", name = "Sara")
        val f = Family(kids = listOf(kid)).apply(Mutation.SetBreaks(null, BreakRule(60, 15)), true, "Dad", 0, "", { "x" })
        assertEquals(BreakRule(60, 15), f.policyFor(f.kids[0]).breaks)
        val g = f.apply(Mutation.SetBreaks("k", BreakRule(30, 5)), true, "Dad", 0, "", { "x" })
        assertEquals(BreakRule(30, 5), g.policyFor(g.kids[0]).breaks)
        val h = g.apply(Mutation.SetBreaks("k", null), true, "Dad", 0, "", { "x" })
        assertEquals(BreakRule(60, 15), h.policyFor(h.kids[0]).breaks)
    }

    @Test
    fun `the week starts after the family's weekend`() {
        assertEquals(listOf(6, 0, 1, 2, 3, 4, 5), dev.darkv.fedorafamily.ui.weekOrder(listOf(4, 5)))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), dev.darkv.fedorafamily.ui.weekOrder(listOf(5, 6)))
        assertEquals("Sunday to Thursday", dev.darkv.fedorafamily.ui.daysText(listOf(0, 1, 2, 3, 6), listOf(4, 5)))
        assertEquals("Saturday and Sunday", dev.darkv.fedorafamily.ui.daysText(listOf(5, 6), listOf(5, 6)))
        assertEquals("Monday to Friday", dev.darkv.fedorafamily.ui.daysText(listOf(0, 1, 2, 3, 4), listOf(5, 6)))
        val f = Family().apply(Mutation.SetWeekend(listOf(6, 5)), true, "Dad", 0, "", { "x" })
        assertEquals(listOf(5, 6), f.weekend)
    }

    @Test fun twoHubsWithDifferentKidPicturesAgreeInsteadOfSwapping() {
        val w = { t: String, ta: Long, m: String?, ma: Long -> dev.darkv.fedorafamily.net.iconWins(t, ta, m, ma) }
        // Both send theirs at the same moment, then pass on what they took: they must end up holding the same one.
        for ((a, b) in listOf(("photo" to 0L) to ("buddy:🦊:ff" to 0L), ("photo" to 5L) to ("buddy:🦊:ff" to 3L), ("photo" to 1L) to ("buddy:🦊:ff" to 9L))) {
            var x = a; var y = b
            repeat(4) {
                val toX = y; val toY = x
                if (w(toX.first, toX.second, x.first, x.second)) x = toX
                if (w(toY.first, toY.second, y.first, y.second)) y = toY
            }
            assertEquals(x, y)
        }
        assertEquals(true, w("photo", 9, "buddy:🦊:ff", 3))
        assertEquals(false, w("buddy:🦊:ff", 3, "photo", 9))
        assertEquals(false, w("old", 0, "new", 7))
        assertEquals(true, w("anything", 0, null, 0))
    }

    @Test fun guestModeStartsFromTheKidsAppsAndGivesTheKidEverythingBack() {
        var f = family().go(Mutation.SetFamilyApp("yt", AppRule(AppMode.ALLOWED, 60)))
            .go(Mutation.SetKidApp("k1", "game", AppRule(AppMode.ALLOWED)))
            .go(Mutation.SetChore(dev.darkv.fedorafamily.model.Chore("c", "Tidy", 15)))
            .go(Mutation.AddBonus("k1", 20))
        val kidPolicy = f.policyFor(f.kids[0])
        // Changing the guest's apps while it is off changes nothing for the kid.
        f = f.go(Mutation.SetGuestApp("k1", "game", AppRule(AppMode.BLOCKED)), admin = false)
        assertEquals(kidPolicy, f.policyFor(f.kids[0]))

        f = f.go(Mutation.SetGuest("k1", true), admin = false)
        var p = f.policyFor(f.kids[0])
        assertTrue(p.guest)
        assertEquals(AppRule(AppMode.ALLOWED, 60), p.ruleFor("yt"))
        assertEquals(AppMode.BLOCKED, p.ruleFor("game").mode)
        assertTrue(p.grants.isEmpty() && p.chores.isEmpty())
        // Bonus time while a guest is on the device is the guest's.
        f = f.go(Mutation.AddBonus("k1", 15))
        assertEquals(listOf(15), f.policyFor(f.kids[0]).grants.map { it.minutes })
        assertEquals(listOf(20), f.kids[0].grants.map { it.minutes })

        f = f.go(Mutation.SetGuest("k1", false))
        p = f.policyFor(f.kids[0])
        assertEquals(kidPolicy, p)
        // The guest's changes stay for next time, without the bonus.
        f = f.go(Mutation.SetGuest("k1", true))
        assertEquals(AppMode.BLOCKED, f.policyFor(f.kids[0]).ruleFor("game").mode)
        assertTrue(f.policyFor(f.kids[0]).grants.isEmpty())
    }

    @Test fun emergencyCodesWorkOnceAndOnlyLately() {
        val secret = dev.darkv.fedorafamily.net.b64(ByteArray(32) { it.toByte() })
        val other = dev.darkv.fedorafamily.net.b64(ByteArray(32) { 7 })
        val now = 1_800_000_000_000L
        val minute = now / 60_000
        val code = dev.darkv.fedorafamily.net.emergencyCode(secret, minute, 60)
        assertEquals(6, code.length)
        val hit = dev.darkv.fedorafamily.net.checkEmergencyCode(listOf(secret), code, now + 5 * 60_000, 0)
        assertEquals(minute, hit?.minute)
        assertEquals(60, hit?.minutes)
        // Taken once: not again, and not with another device's secret.
        assertNull(dev.darkv.fedorafamily.net.checkEmergencyCode(listOf(secret), code, now, minute))
        assertNull(dev.darkv.fedorafamily.net.checkEmergencyCode(listOf(other), code, now, 0))
        // Too old.
        assertNull(dev.darkv.fedorafamily.net.checkEmergencyCode(listOf(secret), code, now + 2 * 3_600_000L, 0))
        // The old secret still works after a rekey.
        assertNotNull(dev.darkv.fedorafamily.net.checkEmergencyCode(listOf(other, secret), code, now, 0))
    }

    @Test fun parentsUnlockForAWhileAndCodesAreLoggedOnce() {
        val now = 1_000_000_000L
        var f = Family(name = "F", kids = listOf(Kid("k", "Sam", locked = true)))
        f = f.apply(Mutation.UnlockFor("k", 30), false, "Mum", now, "2026-11-19", { "x" })
        // The parent's lock stays, to hold again once the unlock ends.
        assertTrue(f.kids[0].locked)
        assertEquals(now + 30 * 60_000L, f.policyFor(f.kids[0]).unlockUntil)
        f = f.apply(Mutation.EndCodes("k"), false, "Mum", now + 500, "2026-11-19", { "x" })
        assertEquals(0L, f.kids[0].unlockUntil)
        assertTrue(f.kids[0].locked)
        f = f.apply(Mutation.SetLocked("k", false), false, "Mum", now + 600, "2026-11-19", { "x" })
        f = f.apply(Mutation.SetLocked("k", true), false, "Mum", now + 1000, "2026-11-19", { "x" })
        val ended = f.policyFor(f.kids[0]).codesEnd
        assertTrue(ended > now + 1000 && ended % 60_000 == 0L)
        // A code made in the same minute as the lock still counts as made after it.
        val minute = dev.darkv.fedorafamily.model.codeMinute(f.kids[0], now + 2000)
        assertTrue(minute * 60_000 >= ended)
        val secret = dev.darkv.fedorafamily.net.b64(ByteArray(32) { 3 })
        val code = dev.darkv.fedorafamily.net.emergencyCode(secret, minute, 30)
        assertNotNull(dev.darkv.fedorafamily.net.checkEmergencyCode(listOf(secret), code, now + 2000, ended / 60_000 - 1))
        f = f.apply(Mutation.KidUsedCode("k", now + 60_000, 60), false, "Sam", now, "2026-11-19", { "x" })
        val logged = f.kids[0].log.size
        assertTrue(f.kids[0].log.first().text.contains("emergency code for 1 h"))
        f = f.apply(Mutation.KidUsedCode("k", now + 60_000, 60), false, "Sam", now, "2026-11-19", { "x" })
        assertEquals(logged, f.kids[0].log.size)
        f = f.apply(Mutation.EndCodes("k"), false, "Dad", now + 5000, "2026-11-19", { "x" })
        assertEquals(dev.darkv.fedorafamily.model.codesEndAt(now + 5000), f.kids[0].codesEnd)
    }

    @Test fun grownUpCodesAreTheirOwnAndWorkOnce() {
        val secret = dev.darkv.fedorafamily.net.b64(ByteArray(32) { 9 })
        val now = 1_800_000_000_000L
        val minute = now / 60_000
        val code = dev.darkv.fedorafamily.net.grownUpCode(secret, minute)
        assertEquals(minute, dev.darkv.fedorafamily.net.checkGrownUpCode(listOf(secret), code, now, 0))
        assertNull(dev.darkv.fedorafamily.net.checkGrownUpCode(listOf(secret), code, now, minute))
        // An emergency code doesn't open the grown-up settings, nor the other way round.
        val sos = dev.darkv.fedorafamily.net.emergencyCode(secret, minute, 30)
        if (sos != code) assertNull(dev.darkv.fedorafamily.net.checkGrownUpCode(listOf(secret), sos, now, 0))
        if (sos != code) assertNull(dev.darkv.fedorafamily.net.checkEmergencyCode(listOf(secret), code, now, 0))
    }

    // ---- 0.18.0

    private fun Family.at(m: Mutation, now: Long, who: String = "Mum") = apply(m, false, who, now, "2026-12-08", { "id$now" })

    @Test fun askingForTimeWaitsLongerAfterEachAskAndAYesStartsOver() {
        val t = 10_000_000_000L
        var f = Family(name = "F", kids = listOf(Kid("k", "Sam")))
        f = f.at(Mutation.KidAskTime("k", 30), t, "Sam")
        assertEquals(30, f.kids[0].timeRequest!!.minutes)
        f = f.at(Mutation.DismissTimeRequest("k"), t + 1000)
        // 5 minutes after the first ask, then 10.
        assertNull(f.at(Mutation.KidAskTime("k", 30), t + 3 * 60_000L, "Sam").kids[0].timeRequest)
        f = f.at(Mutation.KidAskTime("k", 15), t + 5 * 60_000L, "Sam")
        assertEquals(15, f.kids[0].timeRequest!!.minutes)
        assertEquals(t + 15 * 60_000L, f.policyFor(f.kids[0]).askOpensAt())
        // A yes starts over: the next ask is free.
        f = f.at(Mutation.AddBonus("k", 15), t + 6 * 60_000L)
        assertEquals(0, f.kids[0].askStep)
        assertNotNull(f.at(Mutation.KidAskTime("k", 30), t + 6 * 60_000L + 1, "Sam").kids[0].timeRequest)
    }

    @Test fun quietHoursTakeAskStepsOffAndTheWaitStopsAtAnHour() {
        assertEquals(3, dev.darkv.fedorafamily.model.askStepNow(5, 0, 2 * 3_600_000L))
        assertEquals(0, dev.darkv.fedorafamily.model.askStepNow(2, 0, 9 * 3_600_000L))
        assertEquals(60 * 60_000L, dev.darkv.fedorafamily.model.askOpensAt(0, 9, 0, false, 0))
    }

    @Test fun aParentsLockHoldsAskingForTenMinutesAndAskingCanBeTurnedOff() {
        val t = 20_000_000_000L
        var f = Family(name = "F", kids = listOf(Kid("k", "Sam"), Kid("j", "Jo")))
        f = f.at(Mutation.SetLocked("k", true), t)
        assertNull(f.at(Mutation.KidAskTime("k", 30), t + 5 * 60_000L, "Sam").kids[0].timeRequest)
        assertNotNull(f.at(Mutation.KidAskTime("k", 30), t + 10 * 60_000L, "Sam").kids[0].timeRequest)
        // Off for all kids until turned back on.
        f = f.at(Mutation.SetAsking(null, Long.MAX_VALUE), t)
        assertTrue(f.kids.all { it.askOffUntil == Long.MAX_VALUE })
        assertNull(f.at(Mutation.KidAskTime("j", 30), t + 86_400_000L, "Jo").kids[1].timeRequest)
        f = f.at(Mutation.SetAsking("j", 0), t + 1)
        assertEquals(0L, f.kids[1].askOffUntil)
        assertNotNull(f.at(Mutation.KidAskTime("j", 30), t + 2, "Jo").kids[1].timeRequest)
        // Off until a moment that has passed is on.
        assertEquals(0L, f.at(Mutation.SetAsking("j", t - 1), t + 3).kids[1].askOffUntil)
    }

    @Test fun ringingCarriesTheVolumeAndAParentStopsIt() {
        var f = Family(name = "F", kids = listOf(Kid("k", "Sam")))
        f = f.at(Mutation.RingDevice("k", 300), 1000)
        assertEquals(100, f.policyFor(f.kids[0]).ring!!.volume)
        f = f.at(Mutation.RingDevice("k"), 2000)
        assertEquals(dev.darkv.fedorafamily.model.DEFAULT_RING_VOLUME, f.kids[0].ring!!.volume)
        assertEquals(2000L, f.kids[0].ring!!.at)
        f = f.at(Mutation.StopRing("k"), 3000)
        assertNull(f.policyFor(f.kids[0]).ring)
    }

    @Test fun onlyHomeNetworksMayJoin() {
        val home = { a: String? -> dev.darkv.fedorafamily.net.isHomeAddress(a) }
        for (a in listOf(null, "192.168.1.10", "10.0.0.4", "172.16.3.1", "127.0.0.1", "100.101.1.2", "fe80::1", "fd12::3", "::ffff:192.168.1.2"))
            assertTrue(a.toString(), home(a))
        for (a in listOf("8.8.8.8", "172.32.0.1", "100.128.0.1", "2001:4860::8888", "nonsense"))
            assertFalse(a, home(a))
    }

    @Test fun aSharedPlayLinkBecomesAnAppAndItsName() {
        val share = { t: String, s: String -> dev.darkv.fedorafamily.model.sharedApp(t, s) }
        assertEquals("org.example.draw" to "Drawing Pad", share("Check out \"Drawing Pad\" https://play.google.com/store/apps/details?id=org.example.draw&hl=en", ""))
        assertEquals("org.example.draw" to "Drawing Pad", share("https://play.google.com/store/apps/details?id=org.example.draw", "Drawing Pad"))
        assertEquals("org.example.draw" to "org.example.draw", share("https://play.google.com/store/apps/details?id=org.example.draw", ""))
        assertNull(share("https://example.com/page", ""))
        var f = Family(name = "F", kids = listOf(Kid("k", "Sam")))
        f = f.at(Mutation.KidAskApp("k", "Drawing Pad", "org.example.draw", "for school art"), 1000, "Sam")
        assertEquals("for school art", f.kids[0].wishes.single().note)
    }

    @Test fun essentialAppsAreOnlySuggested() {
        val apps = listOf(
            AppInfo("com.google.android.dialer", "Phone", system = true, phone = true),
            AppInfo("com.google.android.deskclock", "Clock", system = true),
            AppInfo("com.hihonor.camera", "Camera", system = true),
            AppInfo("com.example.athan", "Athan: Prayer Times"),
            AppInfo("com.example.game", "Camera Racer"),
        )
        val s = dev.darkv.fedorafamily.model.essentialSuggestions(apps)
        assertEquals(listOf("com.google.android.dialer", "com.google.android.deskclock", "com.hihonor.camera", "com.example.athan"), s.map { it.second.pkg })
    }

    // ---- 0.19.0

    @Test fun kidsUpdateByThemselvesOncePerVersionOnlyWhenTheAdminAllows() {
        var f = Family(name = "F", kids = listOf(Kid("k", "Sam")))
        val url = "https://github.com/x/FedoraFamily-0.19.0-kids-release.apk"
        assertTrue(f.at(Mutation.AutoUpdate("k", "0.19.0", url), 1000, "Hub").kids[0].commands.isEmpty())
        // Only the admin turns it on.
        assertFalse(f.apply(Mutation.SetAutoUpdate(true), false, "Dad", 1000, "2026-12-08", { "x" }).autoUpdate)
        f = f.apply(Mutation.SetAutoUpdate(true), true, "Mum", 1000, "2026-12-08", { "x" })
        assertTrue(f.autoUpdate)
        f = f.at(Mutation.AutoUpdate("k", "0.19.0", url), 2000, "Hub")
        assertEquals(CommandType.INSTALL_URL, f.kids[0].commands.single().type)
        assertEquals("0.19.0", f.kids[0].autoVersion)
        // A second hub sending the same, or the same again after it failed, does nothing.
        f = f.at(Mutation.AutoUpdate("k", "0.19.0", url), 3000, "Home hub")
        assertEquals(1, f.kids[0].commands.size)
        f = f.at(Mutation.KidResult("k", f.kids[0].commands[0].id, false, text = "no space"), 4000, "Sam")
        assertTrue(f.at(Mutation.AutoUpdate("k", "0.19.0", url), 5000, "Hub").kids[0].commands.isEmpty())
        assertEquals(1, f.at(Mutation.AutoUpdate("k", "0.19.1", url), 5000, "Hub").kids[0].commands.size)
    }

    @Test fun aReleaseTheHubsCarryGoesToTheKidFromItsHub() {
        var f = Family(name = "F", kids = listOf(Kid("k", "Sam")), autoUpdate = true)
        val id = dev.darkv.fedorafamily.net.releaseFileId("kids", "0.28.0.1")
        assertEquals("release-kids-0_28_0_1", id)
        f = f.at(Mutation.AutoUpdate("k", "0.28.0.1", "", id), 1000, "Home hub")
        val c = f.kids[0].commands.single()
        assertEquals(CommandType.INSTALL_FILE, c.type)
        assertEquals(id, c.fileId)
        assertEquals("", c.url)
        // Neither a link nor a file: nothing to do.
        assertTrue(Family(name = "F", kids = listOf(Kid("k", "Sam")), autoUpdate = true)
            .at(Mutation.AutoUpdate("k", "0.28.0.1", "", ""), 1000, "Hub").kids[0].commands.isEmpty())
        val r = dev.darkv.fedorafamily.net.AppRelease("0.28.0.1", "", kidsFile = id, parentsFile = "release-parents-0_28_0_1")
        assertTrue(r.fromHub)
        assertEquals(listOf(id, "release-parents-0_28_0_1"), r.files)
        assertFalse(dev.darkv.fedorafamily.net.AppRelease("0.28.0", "https://github.com/x/k.apk").fromHub)
        // Our builds come between releases: 0.28.0.1 is newer than 0.28.0 and older than 0.28.1.
        assertTrue(dev.darkv.fedorafamily.net.newerVersion("0.28.0.1", "0.28.0"))
        assertTrue(dev.darkv.fedorafamily.net.newerVersion("0.28.1", "0.28.0.1"))
    }

    @Test fun aReleaseNamesBothApps() {
        fun asset(n: String) = """{"name":"$n","browser_download_url":"https://github.com/o/r/releases/download/v0.19.0/$n"}"""
        val body = """{"html_url":"https://github.com/o/r/releases/tag/v0.19.0","assets":[${asset("FamilyHub-0.19.0-docker.zip")},${asset("FedoraFamily-0.19.0-kids-release.apk")},${asset("FedoraFamily-0.19.0-parents-release.apk")}]}"""
        val r = dev.darkv.fedorafamily.net.kidsRelease(body)!!
        assertEquals("0.19.0", r.version)
        assertTrue(r.url.endsWith("kids-release.apk"))
        assertTrue(r.parents.endsWith("parents-release.apk"))
        // A Family Parents of another version isn't taken.
        val mixed = """{"assets":[${asset("FedoraFamily-0.19.0-kids-release.apk")},${asset("FedoraFamily-0.18.0-parents-release.apk")}]}"""
        assertEquals("", dev.darkv.fedorafamily.net.kidsRelease(mixed)!!.parents)
    }

    @Test fun newKidsKeepTheirRulesOfflineAndUnlimitedDaysAreFound() {
        val f = family().go(Mutation.Approve("k1", "Lina"))
        assertTrue(f.kids.single().allowOffline)
        val days = List(7) { DayRule() }.toMutableList()
        days[4] = DayRule(0, 24 * 60, -1)
        days[5] = DayRule(0, 24 * 60, 180)
        days[6] = DayRule(8 * 60, 20 * 60, -1)
        assertEquals(listOf(4), dev.darkv.fedorafamily.model.unlimitedDays(days))
    }

    @Test fun theHubTellsTheKidItsClock() {
        val (c, h) = pair()
        val secret = randomBytes(32)
        val before = System.currentTimeMillis()
        pool.submit { HubHandshake(h).accept(secret, ROLE_KID) }
        val j = clientHandshake(c, "kid1", MODE_AUTH, secret, "", "")
        assertTrue(j.time >= before && j.time <= System.currentTimeMillis())
    }

    // ---- 0.20.0: hours past midnight

    /** Thursday open until 00:30 Friday; Friday from 09:00. */
    private val late = KidPolicy(days = List(7) { DayRule(8 * 60, 20 * 60, 120) }.toMutableList().also {
        it[3] = DayRule(8 * 60, 24 * 60 + 30, 120)
        it[4] = DayRule(9 * 60, 20 * 60, 120)
    })

    @Test fun hoursPastMidnightBelongToTheDayTheyStarted() {
        val kd = dev.darkv.fedorafamily.model.kidDay(late.days, at(0, 15, day = 13), zone)
        assertEquals("2026-11-12", kd.date.toString())
        assertEquals(24 * 60 + 15, kd.minute)
        assertEquals("2026-11-13", dev.darkv.fedorafamily.model.kidDay(late.days, at(0, 30, day = 13), zone).date.toString())
        // Without hours past midnight, midnight starts the day as before.
        assertEquals("2026-11-13", dev.darkv.fedorafamily.model.kidDay(policy.days, at(0, 15, day = 13), zone).date.toString())
    }

    @Test fun aDayOpenPastMidnightLocksThenAndCountsAsThatDay() {
        val thursday = DayState(day = "2026-11-12", usedSec = 600)
        val v = evaluate(late, thursday, at(0, 15, day = 13), zone)
        assertEquals(Reason.OPEN, v.reason)
        assertEquals(15 * 60, v.leftSec)
        // Thursday's time used up counts at 00:15 Friday too.
        assertEquals(Reason.LIMIT, evaluate(late, thursday.copy(usedSec = 120 * 60), at(0, 15, day = 13), zone).reason)
        // At 00:30 it locks until Friday opens at 09:00.
        val locked = evaluate(late, thursday, at(0, 30, day = 13), zone)
        assertEquals(Reason.SCHEDULE, locked.reason)
        assertEquals(at(9, 0, day = 13), locked.unlockAt)
        // The count stays Thursday's until then.
        assertEquals("2026-11-12", applyGrants(late, thursday, at(0, 20, day = 13), zone).day)
        assertEquals("2026-11-13", applyGrants(late, thursday, at(0, 30, day = 13), zone).day)
    }

    @Test fun bonusAfterMidnightGoesToTheDayStillOpen() {
        assertEquals("2026-11-12", dev.darkv.fedorafamily.model.grantDay(late.days, "2026-11-13", at(0, 15, day = 13), zone))
        assertEquals("2026-11-13", dev.darkv.fedorafamily.model.grantDay(late.days, "2026-11-13", at(1, 0, day = 13), zone))
        val p = late.copy(grants = listOf(Grant("g", "2026-11-12", 30)))
        assertEquals(30, applyGrants(p, DayState(day = "2026-11-12"), at(0, 10, day = 13), zone).bonusMin)
    }

    @Test fun hoursRunningIntoTheNextDaysAreRefused() {
        val days = late.days.toMutableList()
        assertTrue(dev.darkv.fedorafamily.model.overlaps(days).isEmpty())
        days[4] = DayRule(0, 20 * 60, 120)
        assertEquals(listOf(3), dev.darkv.fedorafamily.model.overlaps(days))
        // A next day with no screen time doesn't clash.
        days[4] = DayRule(0, 20 * 60, 0)
        assertTrue(dev.darkv.fedorafamily.model.overlaps(days).isEmpty())
        var f = Family(name = "F")
        f = f.at(Mutation.SetDays(null, late.days), 1)
        assertEquals(24 * 60 + 30, f.days[3].close)
        val clash = late.days.toMutableList().also { it[4] = DayRule(0, 20 * 60, 120) }
        assertEquals(f, f.at(Mutation.SetDays(null, clash), 2))
        // Up to noon the next day.
        assertEquals(36 * 60, f.at(Mutation.SetDays(null, List(7) { DayRule(13 * 60, 40 * 60, 60) }), 3).days[0].close)
    }

    @Test fun timesPastMidnightReadAsTheNextDays() {
        assertEquals("24:00", dev.darkv.fedorafamily.ui.clock(24 * 60))
        assertEquals("00:30", dev.darkv.fedorafamily.ui.clock(24 * 60 + 30))
        assertEquals("07:00–00:30 (next day)", dev.darkv.fedorafamily.ui.hoursText(7 * 60, 24 * 60 + 30))
        assertEquals("07:00–20:00", dev.darkv.fedorafamily.ui.hoursText(7 * 60, 20 * 60))
    }

    // ---- 0.21.0: routines and the calendar

    private val school = dev.darkv.fedorafamily.model.Routine("school", "School", "🏫", DayRule(15 * 60, 19 * 60, 60))
    private val sick = dev.darkv.fedorafamily.model.Routine("sick", "Sick day", "🤒", DayRule(0, 24 * 60, 60),
        apps = mapOf("learn" to AppRule()), only = true)
    private fun plan(id: String, r: String, from: String = today, to: String = from, start: Int = -1, end: Int = -1, kids: List<String> = emptyList(), made: Long = 0) =
        dev.darkv.fedorafamily.model.Plan(id, r, kids, from, to, start, end, made)
    private fun KidPolicy.planned(vararg p: dev.darkv.fedorafamily.model.Plan) = copy(routines = listOf(school, sick), plans = p.toList())

    @Test fun aWholeDayPlanTakesThePlaceOfThatDaysHours() {
        val p = policy.planned(plan("p", "school"))
        // 08:00 to 20:00 usually; School opens at 15:00 that day.
        assertEquals(Reason.SCHEDULE, evaluate(p, DayState(), at(10), zone).reason)
        assertEquals(Reason.OPEN, evaluate(p, DayState(), at(15), zone).reason)
        assertEquals(Reason.LIMIT, evaluate(p, DayState(day = today, usedSec = 3600), at(16), zone).reason)
        // The next day is as usual.
        assertEquals(Reason.OPEN, evaluate(p, DayState(), at(10, day = 13), zone).reason)
        val a = p.active(at(16), zone).on!!
        assertEquals("school", a.routine.id)
        assertEquals(at(0, day = 13), a.until)
        // Locked before School opens, it says when.
        assertEquals(at(15), evaluate(p, DayState(), at(10), zone).unlockAt)
    }

    @Test fun aWindowHasItsOwnTimeAndTheRestOfTheDayKeepsItsOwn() {
        // Sick day from 09:00 to 12:00 with 1 hour; the usual day has 2 hours.
        val p = policy.planned(plan("w", "sick", start = 9 * 60, end = 12 * 60))
        val inside = p.active(at(10), zone)
        assertEquals("w", inside.window)
        // 1 h used before the window doesn't count in it.
        val s = DayState(day = today, usedSec = 3600)
        assertEquals(3600, evaluate(p, s, at(10), zone).leftSec)
        // 1 h used in the window: it locks there, and the day still has its own hour left after.
        val s2 = s.copy(usedSec = 7200, windowSec = mapOf("w" to 3600))
        assertEquals(Reason.LIMIT, evaluate(p, s2, at(11), zone).reason)
        assertEquals(Reason.OPEN, evaluate(p, s2, at(12), zone).reason)
        assertEquals(3600, evaluate(p, s2, at(12), zone).leftSec)
        assertEquals(at(12), inside.on!!.until)
        // Outside the window the usual hours and apps.
        assertEquals("", p.active(at(12), zone).window)
        assertNull(p.active(at(12), zone).on)
    }

    @Test fun windowBeatsWholeDayBeatsTheWeekAndAKidsOwnPlanBeatsOneForAll() {
        val p = policy.planned(plan("d", "school"), plan("w", "sick", start = 9 * 60, end = 12 * 60))
        assertEquals("sick", p.active(at(10), zone).on!!.routine.id)
        assertEquals("school", p.active(at(13), zone).on!!.routine.id)
        val forAll = plan("a", "sick", made = 5)
        val own = plan("o", "school", kids = listOf("k"), made = 1)
        assertEquals("o", dev.darkv.fedorafamily.model.pickPlan(listOf(forAll, own))!!.id)
        assertEquals("n", dev.darkv.fedorafamily.model.pickPlan(listOf(plan("old", "sick", made = 1), plan("n", "school", made = 2)))!!.id)
    }

    @Test fun aRoutinesAppRulesWinAndOnlyTheseAppsBlocksTheRest() {
        val base = policy.copy(rules = mapOf("game" to AppRule(), "phone" to AppRule(AppMode.ALWAYS), "learn" to AppRule(AppMode.BLOCKED)))
        val p = base.planned(plan("p", "sick")).active(at(10), zone)
        assertEquals(AppMode.BLOCKED, p.ruleFor("game").mode)
        assertEquals(AppMode.ALWAYS, p.ruleFor("phone").mode)
        assertEquals(AppMode.ALLOWED, p.ruleFor("learn").mode)
        // Applying it again changes nothing.
        assertEquals(p, p.active(at(10), zone))
        val school2 = school.copy(apps = mapOf("game" to AppRule(AppMode.BLOCKED)))
        val q = base.copy(routines = listOf(school2), plans = listOf(plan("p", "school"))).active(at(16), zone)
        assertEquals(AppMode.BLOCKED, q.ruleFor("game").mode)
        assertEquals(AppMode.ALWAYS, q.ruleFor("phone").mode)
    }

    @Test fun routinesAndPlansAreSavedCheckedAndSentToTheirKids() {
        var f = Family(name = "F", kids = listOf(Kid("k", "Sam"), Kid("j", "Jo")))
        f = f.at(Mutation.SetRoutine(school.copy(id = "")), 1)
        val id = f.routines.single().id
        assertEquals("School", f.routines.single().name)
        assertEquals(f, f.at(Mutation.SetRoutine(school.copy(id = "", name = " ")), 2))
        val now = java.time.LocalDate.now()
        f = f.at(Mutation.SetPlan(plan("", id, now.toString(), now.plusDays(2).toString(), kids = listOf("k", "gone"))), 3)
        assertEquals(listOf("k"), f.plans.single().kids)
        // A plan that ends before it starts, or a window that ends before it starts, isn't saved.
        assertEquals(f, f.at(Mutation.SetPlan(plan("", id, "2026-12-09", "2026-12-08")), 4))
        assertEquals(f, f.at(Mutation.SetPlan(plan("", id, start = 600, end = 500)), 5))
        assertEquals(f, f.at(Mutation.SetPlan(plan("", "nope")), 6))
        assertEquals(1, f.policyFor(f.kid("k")!!).plans.size)
        assertEquals(listOf(id), f.policyFor(f.kid("k")!!).routines.map { it.id })
        assertTrue(f.policyFor(f.kid("j")!!).plans.isEmpty())
        // Removing a routine removes its plans.
        f = f.at(Mutation.RemoveRoutine(id), 7)
        assertTrue(f.routines.isEmpty() && f.plans.isEmpty())
    }

    @Test fun anOlderKidsDeviceSkipsTheCalendar() {
        val p = policy.planned(plan("p", "school"))
        val text = dev.darkv.fedorafamily.net.json.encodeToString(KidPolicy.serializer(), p.active(at(10), zone))
        // What only the device works out isn't sent.
        assertFalse(text.contains("resolved") || text.contains("\"on\""))
        val old = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        assertEquals(p.days, old.decodeFromString(KidPolicy.serializer(), dev.darkv.fedorafamily.net.json.encodeToString(KidPolicy.serializer(), p)).days)
    }

    // ---- 0.22.0: Chrome and sites

    @Test fun sitesAreReadFromAddressesLinksAndSharedText() {
        val siteOf = { t: String -> dev.darkv.fedorafamily.model.siteOf(t) }
        assertEquals("tiktok.com", siteOf("https://www.TikTok.com/@someone/video/1?x=2"))
        assertEquals("m.example.co.uk", siteOf("m.example.co.uk:8080/path"))
        assertEquals("example.com", siteOf("example.com."))
        assertNull(siteOf("not a site"))
        assertNull(siteOf("localhost"))
        assertEquals("kids.example.org", dev.darkv.fedorafamily.model.sharedSite("Look at this https://kids.example.org/page"))
        // A Play link is an app, not a site.
        assertNull(dev.darkv.fedorafamily.model.sharedSite("https://play.google.com/store/apps/details?id=org.example"))
    }

    @Test fun chromeOpensASiteByTheMostSpecificRule() {
        val opens = { r: dev.darkv.fedorafamily.model.WebRule, b: List<String>, a: List<String>, s: String ->
            dev.darkv.fedorafamily.model.WebSetup(r, b, a).opens(s)
        }
        val all = dev.darkv.fedorafamily.model.WebRule()
        val only = all.copy(sites = dev.darkv.fedorafamily.model.SiteMode.ONLY_ALLOWED)
        assertTrue(opens(all, emptyList(), emptyList(), "example.com"))
        assertFalse(opens(all, listOf("tiktok.com"), emptyList(), "m.tiktok.com"))
        assertTrue(opens(all, listOf("google.com"), listOf("docs.google.com"), "docs.google.com"))
        assertFalse(opens(only, emptyList(), emptyList(), "example.com"))
        assertTrue(opens(only, emptyList(), listOf("khanacademy.org"), "www.khanacademy.org"))
        assertTrue(opens(all.copy(on = false), listOf("tiktok.com"), emptyList(), "tiktok.com"))
    }

    @Test fun sitesForAllKidsAndAKidsOwnAndAllowsForToday() {
        var f = Family(name = "F", kids = listOf(Kid("k", "Sam"), Kid("j", "Jo")))
        f = f.at(Mutation.KidAskSite("k", "https://www.wikipedia.org/wiki/Cat", "for school"), 1)
        assertEquals("wikipedia.org", f.kid("k")!!.siteWishes.single().site)
        assertEquals(listOf("wikipedia.org"), f.policyFor(f.kid("k")!!).siteWishes)
        f = f.at(Mutation.SetSite(null, "tiktok.com", false), 2)
        // Allowing for today answers the request; it ends by itself.
        f = f.at(Mutation.SetSite("k", "wikipedia.org", true, 1_000), 3)
        assertTrue(f.kid("k")!!.siteWishes.isEmpty())
        val p = f.policyFor(f.kid("k")!!)
        assertEquals(listOf("wikipedia.org"), p.webAt(500).allowed)
        assertEquals(listOf("tiktok.com"), p.webAt(500).blocked)
        assertEquals(1_000L, p.webAt(500).nextChange)
        assertTrue(p.webAt(2_000).allowed.isEmpty())
        // A kid's own rule wins over the one for all kids, and only for that kid.
        f = f.at(Mutation.SetSite("k", "tiktok.com", true), 4)
        assertEquals(true, f.policyFor(f.kid("k")!!).sites["tiktok.com"]?.allow)
        assertEquals(false, f.policyFor(f.kid("j")!!).sites["tiktok.com"]?.allow)
        // A kid's own settings, and back to the family's.
        f = f.at(Mutation.SetWeb("j", dev.darkv.fedorafamily.model.WebRule(youtube = dev.darkv.fedorafamily.model.YouTubeMode.STRICT)), 5)
        assertEquals(dev.darkv.fedorafamily.model.YouTubeMode.STRICT, f.policyFor(f.kid("j")!!).web.youtube)
        assertEquals(dev.darkv.fedorafamily.model.YouTubeMode.MODERATE, f.policyFor(f.kid("k")!!).web.youtube)
        f = f.at(Mutation.SetWeb("j", null), 6)
        assertEquals(dev.darkv.fedorafamily.model.YouTubeMode.MODERATE, f.policyFor(f.kid("j")!!).web.youtube)
        // Not a site: nothing changes.
        assertEquals(f, f.at(Mutation.SetSite(null, "nope", false), 7))
    }

    @Test fun anAllowForTodayEndsWithTheSiteBlockedAgain() {
        var f = Family(name = "F", kids = listOf(Kid("k", "Sam"), Kid("j", "Jo")))
        // Blocked for all kids, allowed for Sam today: blocked again after.
        f = f.at(Mutation.SetSite(null, "tiktok.com", false), 1)
        f = f.at(Mutation.SetSite("k", "tiktok.com", true, 1_000), 2)
        val p = f.policyFor(f.kid("k")!!)
        assertEquals(listOf("tiktok.com"), p.webAt(500).allowed)
        assertEquals(listOf("tiktok.com"), p.webAt(2_000).blocked)
        // Sam's own block, allowed today: his own block comes back, also once the family unblocks it.
        f = f.at(Mutation.SetSite(null, "tiktok.com", null), 3)
        f = f.at(Mutation.SetSite("j", "games.com", false), 4)
        f = f.at(Mutation.SetSite("j", "games.com", true, 1_000), 5)
        assertEquals(listOf("games.com"), f.policyFor(f.kid("j")!!).webAt(2_000).blocked)
        // Once it has ended, the next change keeps the block for good.
        f = f.apply(Mutation.SetSite("j", "other.com", true), false, "Mum", 3_000, "2026-12-08", { "x" })
        assertEquals(SiteRuleOf(false), f.kid("j")!!.sites["games.com"])
    }

    private fun SiteRuleOf(allow: Boolean) = dev.darkv.fedorafamily.model.SiteRule(allow)

    // ---- 0.23.0: the DNS filter

    private val D = dev.darkv.fedorafamily.net.Dns

    @Test fun theFilterReadsAQueryAndAnswersBlockedNamesWithNoSuchName() {
        val q = D.query(0x1234, "www.TikTok.com")
        val parsed = D.parse(q)!!
        assertEquals(0x1234, parsed.id)
        assertEquals("www.tiktok.com", parsed.name)
        assertEquals(D.TYPE_A, parsed.type)
        val a = D.answer(q, parsed, emptyList(), true)
        // Same id, a response, NXDOMAIN, no answers, the question kept.
        assertEquals(0x12, a[0].toInt()); assertEquals(0x34, a[1].toInt())
        assertTrue(a[2].toInt() and 0x80 != 0)
        assertEquals(3, a[3].toInt() and 0x0f)
        assertEquals(0, a[7].toInt())
        assertEquals("www.tiktok.com", D.parse(q.copyOf().also { }, q.size)!!.name)
        // An answer isn't taken for a query.
        assertNull(D.parse(a))
    }

    @Test fun rewrittenNamesGetTheTargetsAddresses() {
        val q = D.query(7, "www.google.com")
        val parsed = D.parse(q)!!
        val ip = byteArrayOf(216.toByte(), 239.toByte(), 38, 120)
        val a = D.answer(q, parsed, listOf(ip), false)
        assertEquals(0, a[3].toInt() and 0x0f)
        assertEquals(1, a[7].toInt())
        assertArrayEquals(ip, D.addresses(a).single())
        // An IPv6 lookup for a rewritten name gets no addresses, so the app uses the IPv4 ones.
        val q6 = q.copyOf().also { it[it.size - 3] = 28 }
        assertEquals(0, D.answer(q6, D.parse(q6)!!, listOf(ip), false)[7].toInt())
    }

    @Test fun theFilterDecidesByTheSitesSafeSearchAndYouTube() {
        val rule = dev.darkv.fedorafamily.model.WebRule(filter = true)
        val setup = dev.darkv.fedorafamily.model.WebSetup(rule, listOf("tiktok.com", "google.com"), listOf("maps.google.com"))
        assertEquals(dev.darkv.fedorafamily.net.Dns.Action.Block, D.decide(setup, "m.tiktok.com"))
        assertEquals(dev.darkv.fedorafamily.net.Dns.Action.Network, D.decide(setup, "maps.google.com"))
        assertEquals(dev.darkv.fedorafamily.net.Dns.Action.Pass, D.decide(setup, "example.com"))
        val open = dev.darkv.fedorafamily.model.WebSetup(rule, emptyList(), emptyList())
        assertEquals(dev.darkv.fedorafamily.net.Dns.Action.Rewrite("forcesafesearch.google.com"), D.decide(open, "www.google.com"))
        assertEquals(dev.darkv.fedorafamily.net.Dns.Action.Rewrite("forcesafesearch.google.com"), D.decide(open, "www.google.co.uk"))
        assertEquals(dev.darkv.fedorafamily.net.Dns.Action.Rewrite("restrictmoderate.youtube.com"), D.decide(open, "www.youtube.com"))
        val strict = open.copy(rule = rule.copy(youtube = dev.darkv.fedorafamily.model.YouTubeMode.STRICT, safeSearch = false))
        assertEquals(dev.darkv.fedorafamily.net.Dns.Action.Rewrite("restrict.youtube.com"), D.decide(strict, "youtubei.googleapis.com"))
        assertEquals(dev.darkv.fedorafamily.net.Dns.Action.Pass, D.decide(strict, "www.google.com"))
        // "Only allowed sites" is for Chrome: the filter doesn't block every other name.
        val only = open.copy(rule = rule.copy(sites = dev.darkv.fedorafamily.model.SiteMode.ONLY_ALLOWED))
        assertEquals(dev.darkv.fedorafamily.net.Dns.Action.Pass, D.decide(only, "example.com"))
    }

    @Test fun theFilterAnswersOverTheVpnWithAddressesAndPortsSwapped() {
        val dns = D.query(1, "example.com")
        // An IPv4 UDP packet from 10.111.222.1:40000 to 10.111.222.2:53.
        val p = ByteArray(28 + dns.size)
        p[0] = 0x45; p[9] = 17
        byteArrayOf(10, 111, 222.toByte(), 1).copyInto(p, 12); byteArrayOf(10, 111, 222.toByte(), 2).copyInto(p, 16)
        p[20] = (40000 shr 8).toByte(); p[21] = 40000.toByte(); p[23] = 53
        p[24] = ((8 + dns.size) shr 8).toByte(); p[25] = (8 + dns.size).toByte()
        dns.copyInto(p, 28)
        val u = D.udp(p, p.size)!!
        assertEquals(53, u.dstPort)
        assertEquals("example.com", D.parse(p.copyOfRange(u.start, u.start + u.len))!!.name)
        val r = D.reply(u, byteArrayOf(9, 9))
        val back = D.udp(r, r.size)!!
        assertEquals(53, back.srcPort); assertEquals(40000, back.dstPort)
        assertArrayEquals(byteArrayOf(10, 111, 222.toByte(), 2), back.src)
        // The IP header's checksum adds up.
        var sum = 0
        for (i in 0 until 20 step 2) sum += ((r[i].toInt() and 0xff) shl 8) or (r[i + 1].toInt() and 0xff)
        while (sum shr 16 != 0) sum = (sum and 0xffff) + (sum shr 16)
        assertEquals(0xffff, sum)
    }

    @Test fun dnsServersAreTypedAsAddressesAndOlderDevicesStillGetAResolver() {
        assertEquals(listOf("1.1.1.3", "1.0.0.3"), dev.darkv.fedorafamily.model.parseDns(" 1.1.1.3, 1.0.0.3 "))
        assertEquals(listOf("2606:4700:4700::1113"), dev.darkv.fedorafamily.model.parseDns("2606:4700:4700::1113"))
        assertEquals(emptyList<String>(), dev.darkv.fedorafamily.model.parseDns(""))
        assertEquals(null, dev.darkv.fedorafamily.model.parseDns("family.cloudflare-dns.com"))
        assertEquals(null, dev.darkv.fedorafamily.model.parseDns("1.1.1.300"))
        assertEquals(null, dev.darkv.fedorafamily.model.parseDns("1::2::3"))

        val before = dev.darkv.fedorafamily.model.WebRule(filter = true, resolver = dev.darkv.fedorafamily.model.Resolver.ADGUARD_FAMILY)
        assertEquals(listOf("94.140.14.15", "94.140.15.16"), before.servers)
        val mine = before.withDns(listOf("9.9.9.11"))
        assertEquals(listOf("9.9.9.11"), mine.servers)
        assertEquals(dev.darkv.fedorafamily.model.Resolver.NETWORK, before.withDns(emptyList()).resolver)
        assertEquals(dev.darkv.fedorafamily.model.Resolver.CLEANBROWSING_FAMILY, before.withDns(listOf("185.228.168.168", "185.228.169.168")).resolver)

        // A device from before the typed servers reads the rule without them, and a new one reads an old rule.
        val text = dev.darkv.fedorafamily.net.json.encodeToString(dev.darkv.fedorafamily.model.WebRule.serializer(), mine)
        val old = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        assertEquals(dev.darkv.fedorafamily.model.Resolver.ADGUARD_FAMILY, old.decodeFromString(dev.darkv.fedorafamily.model.WebRule.serializer(), text).resolver)
        val fromOld = dev.darkv.fedorafamily.net.json.decodeFromString(dev.darkv.fedorafamily.model.WebRule.serializer(), """{"filter":true,"resolver":"CLEANBROWSING_FAMILY"}""")
        assertEquals(listOf("185.228.168.168", "185.228.169.168"), fromOld.servers)
    }
}
