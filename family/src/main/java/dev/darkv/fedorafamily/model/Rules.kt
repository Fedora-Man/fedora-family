package dev.darkv.fedorafamily.model

import dev.darkv.fedorafamily.net.cleanHubUrl
import dev.darkv.fedorafamily.net.pushEndpointOk
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The rule for [pkg] on this kid's device: the kid's own rule, else the family's, else blocked. */
fun Family.ruleFor(kid: Kid, pkg: String): AppRule = kid.apps[pkg] ?: apps[pkg] ?: AppRule(AppMode.BLOCKED)

/** This kid's hours and time: their own, else the family's. */
fun Family.daysFor(kid: Kid): List<DayRule> = kid.days ?: days

/** This kid's breaks: their own, else the family's. */
fun Family.breaksFor(kid: Kid): BreakRule = kid.breaks ?: breaks

/** The rule for [pkg] for a guest on this kid's device: the guest's own, else the kid's. */
fun Family.guestRuleFor(kid: Kid, pkg: String): AppRule = kid.guest.apps[pkg] ?: ruleFor(kid, pkg)

/** What the device follows: the kid's rules, or the guest's while guest mode is on, with nothing of the kid's own. */
fun Family.policyFor(kid: Kid): KidPolicy {
    val p = kidPolicy(kid)
    if (!kid.guest.on) return p
    return p.copy(
        rules = p.rules + kid.guest.apps, grants = kid.guest.grants, wishes = emptyList(), learnFirst = 0,
        timeRequest = null, chores = emptyList(), claimed = emptyList(), earned = emptyList(), guest = true,
    )
}

private fun Family.kidPolicy(kid: Kid) = KidPolicy(
    name = kid.name,
    family = name,
    days = daysFor(kid),
    breaks = breaksFor(kid),
    rules = apps + kid.apps,
    defaultMode = AppMode.BLOCKED,
    grants = kid.grants,
    commands = kid.commands,
    locked = kid.locked,
    forcedOpen = kid.forcedOpen,
    wishes = kid.wishes,
    groups = groups,
    homes = home?.addresses.orEmpty(),
    homeUrl = home?.url.orEmpty(),
    allowOffline = kid.allowOffline,
    offlineUntil = kid.offlineUntil,
    offlineGraceMin = kid.offlineGraceMin,
    learnFirst = kid.learnFirst,
    style = kid.style,
    lang = kid.lang,
    timeRequest = kid.timeRequest,
    chores = chores,
    claimed = kid.claims.map { it.chore },
    earned = kid.earned.map { it.chore },
    codesEnd = kid.codesEnd,
    unlockUntil = kid.unlockUntil,
    lockedAt = kid.lockedAt,
    askAt = kid.askAt,
    askStep = kid.askStep,
    askOffUntil = kid.askOffUntil,
    ring = kid.ring,
    web = webFor(kid),
    sites = sitesFor(kid),
    siteWishes = kid.siteWishes.map { it.site },
).let { p -> plansFor(kid).let { (r, pl) -> p.copy(routines = r, plans = pl) } }

/**
 * How long a kid waits before asking for more time again, by how many asks lately went without a yes: the first ask
 * is free, then 5, 10, 20, 40 and at most 60 minutes. A yes starts over, and each hour without asking takes a step off.
 */
val ASK_WAITS_MIN = listOf(0, 5, 10, 20, 40, 60)

/** After a parent locks the device, the kid may ask for more time only once this many minutes have passed. */
const val ASK_AFTER_LOCK_MIN = 10

/** [step] after the quiet time since [askAt]: one step off for each full hour without asking. */
fun askStepNow(step: Int, askAt: Long, now: Long) = (step - ((now - askAt).coerceAtLeast(0) / 3_600_000L).toInt()).coerceAtLeast(0)

/**
 * When the kid may ask for more time again (epoch ms); at or before now means now. A parent turning asking off holds it
 * until [askOffUntil] (Long.MAX_VALUE until they turn it back on), and a parent's lock holds it for [ASK_AFTER_LOCK_MIN].
 */
fun askOpensAt(askAt: Long, askStep: Int, askOffUntil: Long, locked: Boolean, lockedAt: Long): Long {
    var at = if (askStep > 0) askAt + ASK_WAITS_MIN[askStep.coerceAtMost(ASK_WAITS_MIN.lastIndex)] * 60_000L else 0L
    if (locked) at = maxOf(at, lockedAt + ASK_AFTER_LOCK_MIN * 60_000L)
    return maxOf(at, askOffUntil)
}

fun Kid.askOpensAt() = askOpensAt(askAt, askStep, askOffUntil, locked, lockedAt)
fun KidPolicy.askOpensAt() = askOpensAt(askAt, askStep, askOffUntil, locked, lockedAt)

fun KidPolicy.ruleFor(pkg: String): AppRule = rules[pkg] ?: AppRule(defaultMode)

enum class Reason { OPEN, PARENT, SCHEDULE, LIMIT, NO_TIME_TODAY, OFFLINE, BREAK }

/**
 * How long airplane mode or Wi-Fi off goes unanswered before the device locks, unless a parent picked another time
 * for the kid. Long enough that a dropped Wi-Fi or a quick switch doesn't lock it.
 */
const val DEFAULT_OFFLINE_GRACE_MIN = 10

/** The choices a parent has for that, in minutes. */
val OFFLINE_GRACE_CHOICES = listOf(1, 5, 10, 15, 30)

/**
 * The weekdays (Monday 0) with no limit at all: no daily time limit and open around the clock. A device that may be
 * used offline would have unlimited screen time on them while out of touch.
 */
fun unlimitedDays(days: List<DayRule>): List<Int> = days.indices.filter { i -> days[i].let { it.limitMin < 0 && it.open <= 0 && it.close >= 24 * 60 } }

/** Whether the device must stay connected right now: unless a parent allowed it to be used offline. */
fun KidPolicy.mustStayOnline(now: Long) = !allowOffline && now >= offlineUntil

/**
 * Whether the device is locked right now. [unlockAt] is when it opens again by itself (epoch ms), if it does.
 * [leftSec] is the screen time left while open, or -1 when nothing is counting down.
 */
data class Verdict(val reason: Reason, val unlockAt: Long? = null, val leftSec: Int = -1) {
    val locked get() = reason != Reason.OPEN
}

fun dayIndex(date: LocalDate) = date.dayOfWeek.value - 1

/** The time used that counts now: inside a window plan the window's own, else the day's without any window's. */
fun dayUsed(policy: KidPolicy, state: DayState): Int =
    if (policy.window.isNotEmpty()) state.windowSec[policy.window] ?: 0 else state.usedSec - state.windowSec.values.sum()

/** The latest a day can lock: noon the next day, in minutes after the day's own midnight. */
const val LATEST_CLOSE = 36 * 60
const val DAY_MIN = 24 * 60

/** Whether [rule] gives any screen time at all. */
private fun DayRule.hasTime() = limitMin != 0 && close > open

/**
 * The day the rules and the count go by at [nowMs], and the [minute] and [second] since that day's midnight. A day
 * starts at midnight, except that hours still open from the day before (locking after midnight) keep counting as the
 * day before until they lock: Tuesday open until 00:30 makes Wednesday 00:15 Tuesday's minute 1455.
 */
data class KidDay(val date: LocalDate, val minute: Int, val second: Int = 0)

fun kidDay(days: List<DayRule>, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): KidDay {
    val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone)
    val today = now.toLocalDate()
    val minute = now.hour * 60 + now.minute
    val y = today.minusDays(1)
    val before = days.getOrElse(dayIndex(y)) { DayRule() }
    if (before.close > DAY_MIN && before.hasTime() && minute < before.close - DAY_MIN) return KidDay(y, minute + DAY_MIN, now.second)
    return KidDay(today, minute, now.second)
}

/**
 * The weekdays (Monday 0) whose hours run past midnight into the next day's hours, which can't be: Tuesday locking
 * at 08:00 Wednesday while Wednesday opens at 07:00.
 */
fun overlaps(days: List<DayRule>): List<Int> = (0..6).filter { i ->
    val d = days[i]
    val n = days[(i + 1) % 7]
    d.close > DAY_MIN && d.hasTime() && n.hasTime() && d.close - DAY_MIN > n.open
}

/**
 * The day a parent's bonus or a task goes to for a kid with [days]: the hub's [today], or the day before while that
 * day's hours are still open after midnight.
 */
fun grantDay(days: List<DayRule>, today: String, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val d = kidDay(days, nowMs, zone).date
    return if (d.toString() != today && d.plusDays(1).toString() == today) d.toString() else today
}

fun evaluate(policy: KidPolicy, state: DayState, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Verdict {
    if (policy.locked) return Verdict(Reason.PARENT)
    // A parent opened the device until they lock it again: it beats the hours, the day's time and breaks.
    if (policy.forcedOpen) return Verdict(Reason.OPEN)
    @Suppress("NAME_SHADOWING") val policy = policy.active(nowMs, zone)
    val kd = kidDay(policy.days, nowMs, zone)
    val today = kd.date
    val rule = policy.days.getOrElse(dayIndex(today)) { DayRule() }
    val minute = kd.minute
    val sameDay = state.day == today.toString()
    val used = if (!sameDay) 0 else dayUsed(policy, state)
    val bonus = if (sameDay) state.bonusMin else 0
    val allowed = if (rule.limitMin < 0) -1 else (rule.limitMin + bonus) * 60

    fun nextOpen(): Long? {
        // Later today, or the first following day that has any screen time.
        if (minute < rule.open && rule.limitMin != 0 && (allowed < 0 || used < allowed))
            return today.atStartOfDay(zone).plusMinutes(rule.open.toLong()).toInstant().toEpochMilli()
        for (i in 1..7) {
            val d = today.plusDays(i.toLong())
            val r = policy.days.getOrElse(dayIndex(d)) { DayRule() }
            if (r.limitMin != 0 && r.close > r.open)
                return d.atStartOfDay(zone).plusMinutes(r.open.toLong()).toInstant().toEpochMilli()
        }
        return null
    }

    if (allowed == 0) return Verdict(Reason.NO_TIME_TODAY, nextOpen())
    if (allowed in 1..used) return Verdict(Reason.LIMIT, nextOpen())

    val inHours = minute >= rule.open && minute < rule.close
    val extended = nowMs < state.openUntil
    if (!inHours && !extended) return Verdict(Reason.SCHEDULE, nextOpen())

    val secondOfDay = minute * 60 + kd.second
    val hoursLeft = if (inHours) rule.close * 60 - secondOfDay else 0
    val extendedLeft = if (extended) ((state.openUntil - nowMs) / 1000).toInt() else 0
    val windowLeft = maxOf(hoursLeft, extendedLeft)
    val limitLeft = if (allowed < 0) Int.MAX_VALUE else allowed - used
    // A break only matters while the device would be open: it never adds to a lock for the day or the hours.
    if (policy.breaks.on && nowMs < state.breakUntil && sameDay) return Verdict(Reason.BREAK, state.breakUntil, minOf(windowLeft, limitLeft))
    return Verdict(Reason.OPEN, leftSec = minOf(windowLeft, limitLeft))
}

/**
 * Counts [sec] seconds for the breaks: of screen time when [playing], else of time away. A break starts once the play
 * since the last one reaches the rule; a pause as long as a break starts the count again.
 */
fun countBreaks(policy: KidPolicy, state: DayState, sec: Int, playing: Boolean, nowMs: Long): DayState {
    val rule = policy.breaks
    if (!rule.on) return if (state.playSec == 0 && state.restSec == 0 && state.breakUntil == 0L) state else state.copy(playSec = 0, restSec = 0, breakUntil = 0)
    if (nowMs < state.breakUntil) return state
    if (!playing) {
        val rest = state.restSec + sec
        return if (rest >= rule.breakMin * 60) state.copy(playSec = 0, restSec = 0) else state.copy(restSec = rest)
    }
    val play = state.playSec + sec
    return if (play >= rule.everyMin * 60) state.copy(playSec = 0, restSec = 0, breakUntil = nowMs + rule.breakMin * 60_000L)
    else state.copy(playSec = play, restSec = 0)
}

/** Seconds of screen time until the next break, or -1 without breaks. */
fun untilBreak(policy: KidPolicy, state: DayState): Int =
    if (!policy.breaks.on) -1 else (policy.breaks.everyMin * 60 - state.playSec).coerceAtLeast(0)

/** Whether [pkg] may be used right now, apart from the device lock. */
fun appBlocked(policy: KidPolicy, state: DayState, pkg: String, today: String): Boolean {
    val rule = policy.ruleFor(pkg)
    if (rule.mode == AppMode.BLOCKED) return true
    if (rule.mode == AppMode.ALWAYS || rule.limitMin < 0) return false
    val sameDay = state.day == today
    val used = if (sameDay) state.appSec[pkg] ?: 0 else 0
    val bonus = if (sameDay) state.appBonus[pkg] ?: 0 else 0
    return used >= (rule.limitMin + bonus) * 60
}

/**
 * Takes in the bonus time the device hasn't counted yet. Bonus for the device raises today's limit, and also moves
 * closing time: later by that much during opening hours, or that long from now outside them.
 */
fun applyGrants(policy: KidPolicy, state: DayState, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): DayState {
    @Suppress("NAME_SHADOWING") val policy = policy.active(nowMs, zone)
    val kd = kidDay(policy.days, nowMs, zone)
    val today = kd.date
    var s = if (state.day == today.toString()) state
    else DayState(day = today.toString(), openUntil = state.openUntil)
    for (g in policy.grants) {
        if (g.day != s.day || g.id in s.applied) continue
        s = if (g.pkg != null) {
            s.copy(appBonus = s.appBonus + (g.pkg to (s.appBonus[g.pkg] ?: 0) + g.minutes), applied = s.applied + g.id)
        } else {
            val rule = policy.days.getOrElse(dayIndex(today)) { DayRule() }
            val minute = kd.minute
            val close = today.atStartOfDay(zone).plusMinutes(rule.close.toLong()).toInstant().toEpochMilli()
            val from = maxOf(nowMs, s.openUntil, if (minute >= rule.open && minute < rule.close) close else 0)
            s.copy(bonusMin = s.bonusMin + g.minutes, openUntil = from + g.minutes * 60_000L, applied = s.applied + g.id)
        }
    }
    return s
}

/** A change to the family, made on the admin's device or sent to it by a parent. */
@Serializable
sealed class Mutation {
    @Serializable data class SetFamilyApp(val pkg: String, val rule: AppRule?) : Mutation()
    @Serializable data class SetDefaultMode(val mode: AppMode) : Mutation()
    /** Where [pkg] sits on the kids' home screens; null goes back to the device's guess. */
    @Serializable data class SetAppGroup(val pkg: String, val group: AppGroup?) : Mutation()
    @Serializable data class SetKidApp(val kid: String, val pkg: String, val rule: AppRule?) : Mutation()
    /** Guest mode on the kid's device, on or off. */
    @Serializable data class SetGuest(val kid: String, val on: Boolean) : Mutation()
    /** [pkg]'s rule for a guest; null follows the kid's. */
    @Serializable data class SetGuestApp(val kid: String, val pkg: String, val rule: AppRule?) : Mutation()
    /** Without [kid], the hours for all kids. For one kid, [days] null means follow the hours for all kids. */
    @Serializable data class SetDays(val kid: String? = null, val days: List<DayRule>? = null) : Mutation()
    /** The days of the family's weekend, Monday 0. */
    @Serializable data class SetWeekend(val days: List<Int>) : Mutation()
    /** Without [kid], the breaks for all kids. For one kid, [rule] null means follow the breaks for all kids. */
    @Serializable data class SetBreaks(val kid: String? = null, val rule: BreakRule? = null) : Mutation()
    /** [label] names the app in the log; the hub fills it in. */
    @Serializable data class AddBonus(val kid: String, val minutes: Int, val pkg: String? = null, val label: String = "") : Mutation()
    @Serializable data class SetLocked(val kid: String, val locked: Boolean) : Mutation()
    /** Opens the kid's device until a parent locks it again, whatever its hours, time and breaks say. */
    @Serializable data class ForceOpen(val kid: String, val open: Boolean) : Mutation()
    /** Ends an emergency unlock on the kid's device: codes made before now stop working. Also ends an [UnlockFor]. */
    @Serializable data class EndCodes(val kid: String) : Mutation()
    /** Opens the kid's device for [minutes] whatever its hours, time, breaks or a parent's lock say. After that, they hold again. */
    @Serializable data class UnlockFor(val kid: String, val minutes: Int) : Mutation()
    /** One of: [url] of an APK, [fileId] of an APK sent to the hub, or [play], the app's id on Google Play. */
    @Serializable data class Install(val kid: String, val label: String, val url: String = "", val fileId: String = "", val play: String = "") : Mutation()
    @Serializable data class Uninstall(val kid: String, val pkg: String, val label: String) : Mutation()
    @Serializable data class CancelCommand(val kid: String, val id: String) : Mutation()
    @Serializable data class DismissTimeRequest(val kid: String) : Mutation()
    /** Rings the kid's device at [volume] percent of its alarm volume, to find it. */
    @Serializable data class RingDevice(val kid: String, val volume: Int = DEFAULT_RING_VOLUME) : Mutation()
    @Serializable data class StopRing(val kid: String) : Mutation()
    /**
     * Turns asking for more time off until [until] (epoch ms; Long.MAX_VALUE until turned back on), or back on with 0.
     * Without [kid], for all kids.
     */
    @Serializable data class SetAsking(val kid: String? = null, val until: Long = 0) : Mutation()
    @Serializable data class DismissAppRequest(val kid: String, val pkg: String) : Mutation()
    /**
     * Says yes to an app the kid asked for: it is allowed for that kid, and installed from Google Play if it isn't on
     * the device yet. [play] is the app's Google Play link or id, for a wish that only has a name. [installed] says
     * whether the app is on the kid's device already; the hub fills it in.
     */
    @Serializable data class GrantWish(val kid: String, val wish: String, val play: String = "", val installed: Boolean = false) : Mutation()
    @Serializable data class DenyWish(val kid: String, val wish: String) : Mutation()
    /** [minutes] above 0 allows the device offline for that long; otherwise [allowed] says whether it may be offline at all. */
    /** The kid's screens: [style], [lang] ("en" or "ar"), and [learnFirst] minutes of Learn apps before Play and Watch. */
    @Serializable data class SetKidScreen(val kid: String, val style: KidStyle, val lang: String, val learnFirst: Int) : Mutation()
    /** Adds or changes a task for all kids. */
    @Serializable data class SetChore(val chore: Chore) : Mutation()
    @Serializable data class RemoveChore(val id: String) : Mutation()
    /** A parent's answer to a kid saying they did a task: yes gives the task's minutes for today. */
    @Serializable data class AnswerClaim(val kid: String, val claim: String, val yes: Boolean) : Mutation()
    @Serializable data class SetOffline(val kid: String, val allowed: Boolean, val minutes: Int = 0) : Mutation()
    /** How many minutes offline before the kid's device locks. */
    @Serializable data class SetOfflineGrace(val kid: String, val minutes: Int) : Mutation()
    @Serializable data class Approve(val request: String, val name: String) : Mutation()
    @Serializable data class Reject(val request: String) : Mutation()

    // Admin only
    @Serializable data class RenameFamily(val name: String, val admin: String) : Mutation()
    /** Only while there is no other parent yet. The hub fills in [code]. */
    @Serializable data class CreateInvite(val name: String, val code: String = "") : Mutation()
    @Serializable data class RevokeInvite(val code: String) : Mutation()
    @Serializable data class RemoveParent(val id: String) : Mutation()
    @Serializable data class RenameKid(val kid: String, val name: String) : Mutation()
    @Serializable data class RemoveKid(val kid: String) : Mutation()
    /** The home hub joined (made by the admin's device once paired with it), or its addresses changed. */
    /** [url] is its internet address; null keeps the one it has, so devices before 0.24.0 don't lose it. */
    @Serializable data class SetHome(val id: String, val name: String, val addresses: List<String>, val url: String? = null) : Mutation()
    @Serializable data class RemoveHome(val id: String) : Mutation()
    /** Whether the hubs update every kid's Family Kids by themselves when a new release is out. */
    @Serializable data class SetAutoUpdate(val on: Boolean) : Mutation()
    /** How the parents' phones hear about kids' requests away from home. Back to [Alerts.APP] drops every phone's registration. */
    @Serializable data class SetAlerts(val alerts: Alerts) : Mutation()
    /** Adds a routine, or changes the one with the same id; a blank id makes a new one. */
    @Serializable data class SetRoutine(val routine: Routine) : Mutation()
    /** Removes a routine, and the plans that use it. */
    @Serializable data class RemoveRoutine(val id: String) : Mutation()
    /** Adds a plan, or changes the one with the same id; a blank id makes a new one. */
    @Serializable data class SetPlan(val plan: Plan) : Mutation()
    @Serializable data class RemovePlan(val id: String) : Mutation()
    /** How Chrome is set up for [kid], or for all kids when null; a null rule takes a kid back to the family's. */
    @Serializable data class SetWeb(val kid: String?, val rule: WebRule?) : Mutation()
    /**
     * Allows or blocks [site] for [kid], or for all kids when null; null [allow] removes the rule. [until] (epoch ms)
     * makes it for a while, such as for today; kids only. It also answers the kids' requests for the site.
     */
    @Serializable data class SetSite(val kid: String?, val site: String, val allow: Boolean?, val until: Long = 0) : Mutation()
    @Serializable data class KidAskSite(val kid: String, val site: String, val note: String = "") : Mutation()
    @Serializable data class DismissSiteRequest(val kid: String, val site: String) : Mutation()
    /** A parent's phone [id] registers for wake-ups, or drops its registration with null. Only the phone itself makes it. */
    @Serializable data class SetPush(val id: String, val push: Push?) : Mutation()

    // Made by a hub from what happened on the network or on a kid's device, so that both parents' devices learn it
    @Serializable data class AddParent(val id: String, val name: String, val device: String, val secret: String, val code: String) : Mutation()
    @Serializable data class InviteFailed(val n: Int = 1) : Mutation()
    @Serializable data class KidJoin(val request: JoinRequest) : Mutation()
    @Serializable data class KidInstalled(val kid: String, val app: AppInfo) : Mutation()
    @Serializable data class KidAskTime(val kid: String, val minutes: Int, val reason: String = "") : Mutation()
    /** The kid says they did [chore] today. */
    @Serializable data class KidDidChore(val kid: String, val chore: String) : Mutation()
    @Serializable data class KidAskApp(val kid: String, val label: String, val pkg: String = "", val note: String = "") : Mutation()
    @Serializable data class KidResult(val kid: String, val id: String, val ok: Boolean, val pkg: String = "", val text: String = "") : Mutation()
    @Serializable data class KidNextSecret(val kid: String, val secret: String) : Mutation()
    /** The kid's device has used its new secret, so the old one is done with. */
    @Serializable data class KidSecret(val kid: String) : Mutation()
    /** The kid's device was offline on purpose from [from] to [to] (epoch ms), and locked for it. */
    @Serializable data class KidWentOffline(val kid: String, val from: Long, val to: Long) : Mutation()
    /** The kid's device took an emergency code a parent made at [at] (epoch ms), unlocking it for [minutes]. */
    @Serializable data class KidUsedCode(val kid: String, val at: Long, val minutes: Int) : Mutation()
    /**
     * A hub updates the kid's Family Kids to [version] by itself, once per version, as the admin allowed: from [url], or
     * from [fileId], an APK the hubs carry themselves.
     */
    @Serializable data class AutoUpdate(val kid: String, val version: String, val url: String, val fileId: String = "") : Mutation()

    val adminOnly
        get() = this is RenameFamily || this is CreateInvite || this is RevokeInvite || this is RemoveParent ||
            this is RenameKid || this is RemoveKid || this is AddParent || this is InviteFailed ||
            this is SetHome || this is RemoveHome || this is SetAutoUpdate || this is SetAlerts

    /** The home hub takes the other parent in with the admin's invite, so these count as the admin's when it makes them. */
    val homeMay get() = this is AddParent || this is InviteFailed
}

/** Takes in a kid's request for an app, or returns the kid unchanged when there is nothing to ask for.
 * Asking again for the same app moves the request to the end instead of adding a second one. */
fun Kid.wish(label: String, pkg: String, now: Long, id: String, note: String = ""): Kid {
    val p = pkg.takeIf { it.isNotBlank() }?.let { playId(it) }.orEmpty()
    val l = label.trim().take(60).ifEmpty { p }
    if (l.isEmpty()) return this
    val same = wishes.firstOrNull { (p.isNotEmpty() && it.pkg == p) || (p.isEmpty() && it.pkg.isEmpty() && it.label.equals(l, true)) }
    val k = copy(wishes = (wishes - listOfNotNull(same) + AppWish(same?.id ?: id, l, p, now, note.trim().take(80))).takeLast(30))
    return if (same == null) k.logged(now, "$name asked for $l") else k
}

/** The app id in a Google Play link such as https://play.google.com/store/apps/details?id=org.example.app, or in the id itself. */
fun playId(text: String): String? {
    val t = text.trim()
    val id = Regex("[?&]id=([A-Za-z0-9._]+)").find(t)?.groupValues?.get(1) ?: t
    return id.takeIf { Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+").matches(it) }
}

/** The app's id and a name for it, from text shared from Google Play or a browser: a Play link and maybe a title. */
fun sharedApp(text: String, subject: String): Pair<String, String>? {
    val link = Regex("""https?://play\.google\.com/store/apps/details\?\S+|market://details\?\S+""").find(text)?.value ?: return null
    val id = playId(link) ?: return null
    // Google Play shares the app's name around the link, sometimes in quotes after "Check out".
    val name = text.replace(link, " ").replace(Regex("(?i)check out|on google play|get it on|:"), " ")
        .trim().trim('"', '“', '”', '\'', ' ', '-', '\n').replace(Regex("\\s+"), " ")
    val label = name.takeIf { it.length in 1..60 } ?: subject.trim().takeIf { it.length in 1..60 } ?: id
    return id to label
}

/**
 * Emergency codes are made for a whole minute, so ending them ends every code of this minute: [Kid.codesEnd] is the start
 * of the next one. A code made after that is made for that next minute, so it isn't taken for an ended one.
 */
fun codesEndAt(now: Long) = (now / 60_000 + 1) * 60_000

/** The minute to make a new emergency code for: now, or the first minute after the codes a parent ended. */
fun codeMinute(kid: Kid, now: Long) = maxOf(now / 60_000, kid.codesEnd / 60_000)

const val INVITE_MINUTES = 15
const val LOG_SIZE = 40

fun Kid.logged(now: Long, text: String) = copy(log = (listOf(LogEntry(now, text)) + log).take(LOG_SIZE))

private fun Family.withKid(id: String, change: (Kid) -> Kid) = copy(kids = kids.map { if (it.id == id) change(it) else it })

private fun <K, V> Map<K, V>.with(key: K, value: V?) = if (value == null) this - key else this + (key to value)

fun minutesText(m: Int) = when {
    m < 60 -> "$m min"
    m % 60 == 0 -> "${m / 60} h"
    else -> "${m / 60} h ${m % 60} min"
}

/**
 * Applies [m] as made by [who]. Changes that are for the admin only are ignored when [admin] is false.
 * [newId] makes ids and [newCode] invite codes, [today] is the hub's date for bonus time.
 */
fun Family.apply(
    m: Mutation, admin: Boolean, who: String, now: Long, today: String,
    newId: () -> String, newCode: () -> String = newId,
): Family {
    if (m.adminOnly && !admin) return this
    return when (m) {
        is Mutation.SetFamilyApp -> copy(apps = apps.with(m.pkg, m.rule))
        // Apps without a rule are always blocked now; older changes that said otherwise do nothing.
        is Mutation.SetDefaultMode -> this
        is Mutation.SetAppGroup -> copy(groups = groups.with(m.pkg, m.group))
        // Deciding about an app also answers the kid's request for it.
        is Mutation.SetKidApp -> withKid(m.kid) { it.copy(apps = it.apps.with(m.pkg, m.rule), appRequests = it.appRequests.filter { a -> a.pkg != m.pkg }) }
        is Mutation.SetGuest -> withKid(m.kid) {
            if (it.guest.on == m.on) it
            // The guest's bonus is for that visit only.
            else it.copy(guest = it.guest.copy(on = m.on, grants = emptyList()))
                .logged(now, if (m.on) "$who turned guest mode on" else "$who turned guest mode off")
        }
        is Mutation.SetGuestApp -> withKid(m.kid) { it.copy(guest = it.guest.copy(apps = it.guest.apps.with(m.pkg, m.rule))) }
        is Mutation.SetDays -> {
            val days = m.days?.let { list ->
                if (list.size != 7) return this
                list.map { d ->
                    val open = d.open.coerceIn(0, 24 * 60)
                    DayRule(open, d.close.coerceIn(open, LATEST_CLOSE), d.limitMin.coerceIn(-1, 24 * 60))
                }.takeIf { overlaps(it).isEmpty() } ?: return this
            }
            when {
                m.kid == null -> if (days == null) this else copy(days = days)
                else -> withKid(m.kid) { it.copy(days = days) }
            }
        }
        is Mutation.SetWeekend -> {
            val d = m.days.filter { it in 0..6 }.distinct().sorted()
            if (d.isEmpty() || d.size > 3) this else copy(weekend = d)
        }
        is Mutation.SetBreaks -> {
            val rule = m.rule?.let { BreakRule(it.everyMin.coerceIn(0, 24 * 60), it.breakMin.coerceIn(1, 120)) }
            when {
                m.kid == null -> if (rule == null) this else copy(breaks = rule)
                else -> withKid(m.kid) { it.copy(breaks = rule) }
            }
        }
        is Mutation.AddBonus -> if (m.minutes <= 0) this else withKid(m.kid) {
            // Past midnight, while the kid's hours from the day before are still open, the bonus is for that day.
            @Suppress("NAME_SHADOWING") val today = grantDay(daysFor(it), today, now)
            val label = m.pkg?.let { p -> m.label.ifBlank { p } }
            val grant = Grant(newId(), today, m.minutes.coerceAtMost(24 * 60), m.pkg)
            // While a guest uses the device, bonus time is the guest's, and the kid's own stays as it was.
            if (it.guest.on) it.copy(guest = it.guest.copy(grants = it.guest.grants.filter { g -> g.day == today } + grant))
                .logged(now, "$who gave the guest ${minutesText(m.minutes)} bonus" + (label?.let { l -> " for $l" } ?: ""))
            else it.copy(
                // Bonus from earlier days no longer counts and can go.
                grants = it.grants.filter { g -> g.day == today } + grant,
                timeRequest = if (m.pkg == null) null else it.timeRequest,
                // A yes to the kid's ask starts the waits over.
                askStep = if (m.pkg == null) 0 else it.askStep,
            ).logged(now, "$who gave ${minutesText(m.minutes)} bonus" + (label?.let { l -> " for $l" } ?: ""))
        }
        is Mutation.SetLocked -> withKid(m.kid) {
            if (it.locked == m.locked) it
            else if (m.locked) it.copy(locked = true, forcedOpen = false, lockedAt = now, codesEnd = codesEndAt(now), unlockUntil = 0).logged(now, "$who locked the device")
            else it.copy(locked = false).logged(now, "$who unlocked the device")
        }
        is Mutation.ForceOpen -> withKid(m.kid) {
            if (it.forcedOpen == m.open) it
            else if (m.open) it.copy(forcedOpen = true, locked = false).logged(now, "$who opened the device until they lock it again")
            else it.copy(forcedOpen = false).logged(now, "$who ended the open: the device is back to its schedule")
        }
        is Mutation.EndCodes -> withKid(m.kid) { it.copy(codesEnd = codesEndAt(now), unlockUntil = 0).logged(now, "$who ended the unlock: the device is back to its usual rules") }
        is Mutation.UnlockFor -> if (m.minutes !in 1..24 * 60) this else withKid(m.kid) {
            it.copy(unlockUntil = now + m.minutes * 60_000L).logged(now, "$who unlocked the device for ${minutesText(m.minutes)}")
        }
        is Mutation.Install -> if (m.url.isBlank() && m.fileId.isBlank() && playId(m.play) == null) this else withKid(m.kid) {
            val type = when {
                m.fileId.isNotBlank() -> CommandType.INSTALL_FILE
                m.url.isNotBlank() -> CommandType.INSTALL_URL
                else -> CommandType.INSTALL_PLAY
            }
            it.copy(commands = it.commands + Command(newId(), type, m.label, pkg = playId(m.play).orEmpty(), url = m.url.trim(), fileId = m.fileId))
                .logged(now, "$who asked to install ${m.label}")
        }
        is Mutation.Uninstall -> withKid(m.kid) {
            if (it.commands.any { c -> c.type == CommandType.UNINSTALL && c.pkg == m.pkg }) it
            else it.copy(commands = it.commands + Command(newId(), CommandType.UNINSTALL, m.label, pkg = m.pkg), appRequests = it.appRequests.filter { a -> a.pkg != m.pkg })
                .logged(now, "$who asked to uninstall ${m.label}")
        }
        is Mutation.CancelCommand -> withKid(m.kid) { it.copy(commands = it.commands.filter { c -> c.id != m.id }) }
        is Mutation.DismissTimeRequest -> withKid(m.kid) { it.copy(timeRequest = null) }
        is Mutation.RingDevice -> withKid(m.kid) {
            it.copy(ring = Ring(newId(), now, m.volume.coerceIn(25, 100))).logged(now, "$who rang the device")
        }
        is Mutation.StopRing -> withKid(m.kid) { if (it.ring == null) it else it.copy(ring = null) }
        is Mutation.SetAutoUpdate -> copy(autoUpdate = m.on)
        is Mutation.SetRoutine -> {
            val r = m.routine.copy(
                id = m.routine.id.ifBlank { newId() },
                name = m.routine.name.trim().take(30).ifBlank { return this },
                emoji = m.routine.emoji.take(8),
                day = m.routine.day.let { d -> d.open.coerceIn(0, DAY_MIN).let { o -> DayRule(o, d.close.coerceIn(o, LATEST_CLOSE), d.limitMin.coerceIn(-1, DAY_MIN)) } },
                learnFirst = m.routine.learnFirst?.coerceIn(0, 180),
            )
            copy(routines = if (routines.any { it.id == r.id }) routines.map { if (it.id == r.id) r else it } else (routines + r).takeLast(30))
        }
        is Mutation.RemoveRoutine -> copy(routines = routines.filter { it.id != m.id }, plans = plans.filter { it.routine != m.id })
        is Mutation.SetPlan -> {
            val p = m.plan
            val ok = routine(p.routine) != null && runCatching { java.time.LocalDate.parse(p.from); java.time.LocalDate.parse(p.to) }.isSuccess &&
                p.to >= p.from && (p.start < 0 || (p.start in 0 until DAY_MIN && p.end in p.start + 1..DAY_MIN))
            if (!ok) this
            else {
                val plan = p.copy(id = p.id.ifBlank { newId() }, kids = p.kids.filter { k -> kid(k) != null }.distinct(), made = now,
                    start = if (p.start < 0) -1 else p.start, end = if (p.start < 0) -1 else p.end)
                // Plans whose last day is a week past go.
                val keep = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate().minusDays(PLAN_KEEP_DAYS).toString()
                copy(plans = (plans.filter { it.id != plan.id && it.to >= keep } + plan).takeLast(MAX_PLANS))
            }
        }
        is Mutation.RemovePlan -> copy(plans = plans.filter { it.id != m.id })
        is Mutation.SetWeb -> when (m.kid) {
            null -> if (m.rule == null) this else copy(web = m.rule)
            else -> withKid(m.kid) { it.copy(web = m.rule) }
        }
        is Mutation.SetSite -> {
            val site = siteOf(m.site) ?: return this
            fun Kid.answered() = copy(siteWishes = siteWishes.filter { w -> w.site != site })
            when (m.kid) {
                null -> copy(
                    sites = if (m.allow == null) sites - site else (sites + (site to m.allow)).entries.toList().takeLast(500).associate { it.key to it.value },
                    kids = kids.map { if (m.allow == true) it.answered() else it },
                )
                else -> withKid(m.kid) {
                    // Allows for a while that ended become what they left behind, so the list doesn't grow.
                    val kept = it.sites.mapNotNull { (s, r) ->
                        if (r.until == 0L || r.until > now) s to r else r.then?.let { t -> s to SiteRule(t) }
                    }.toMap()
                    // For a while, the kid's own rule from before comes back after it.
                    val before = kept[site]?.let { r -> if (r.until == 0L) r.allow else r.then }
                    val rule = if (m.until > 0) SiteRule(m.allow ?: true, m.until, before) else SiteRule(m.allow ?: true)
                    val next = if (m.allow == null) kept - site else (kept + (site to rule)).entries.toList().takeLast(300).associate { e -> e.key to e.value }
                    it.copy(sites = next).answered().let { k ->
                        if (m.allow == null) k else k.logged(now, "$who ${if (m.allow) "allowed" else "blocked"} $site" + if (m.until > 0) " for today" else "")
                    }
                }
            }
        }
        is Mutation.KidAskSite -> withKid(m.kid) { it.askSite(m.site, now, newId(), m.note) }
        is Mutation.DismissSiteRequest -> withKid(m.kid) { it.copy(siteWishes = it.siteWishes.filter { w -> w.site != m.site }) }
        is Mutation.AutoUpdate -> if (!autoUpdate || (m.url.isBlank() && m.fileId.isBlank())) this else withKid(m.kid) {
            // Each version once, whichever hub sent it first, and not on top of an update already on its way.
            val label = "Family Kids ${m.version}"
            // An APK the hubs carry goes first: the device then needs nothing but its hub.
            val command = if (m.fileId.isNotBlank()) Command(newId(), CommandType.INSTALL_FILE, label, fileId = m.fileId.trim())
            else Command(newId(), CommandType.INSTALL_URL, label, url = m.url.trim())
            if (it.autoVersion == m.version || it.commands.any { c -> c.label == label }) it
            else it.copy(autoVersion = m.version, commands = it.commands + command)
                .logged(now, "Updating Family Kids to ${m.version} by itself")
        }
        is Mutation.SetAsking -> {
            val until = if (m.until > now) m.until else 0L
            fun Kid.set() = if (askOffUntil == until) this
                else copy(askOffUntil = until).logged(now, if (until == 0L) "$who turned asking for more time back on" else "$who turned asking for more time off")
            if (m.kid == null) copy(kids = kids.map { it.set() }) else withKid(m.kid) { it.set() }
        }
        is Mutation.DismissAppRequest -> withKid(m.kid) { it.copy(appRequests = it.appRequests.filter { a -> a.pkg != m.pkg }) }
        is Mutation.GrantWish -> withKid(m.kid) {
            val w = it.wishes.firstOrNull { w -> w.id == m.wish } ?: return@withKid it
            val pkg = playId(m.play) ?: playId(w.pkg) ?: return@withKid it
            val label = w.label.ifBlank { pkg }
            val there = m.installed
            val busy = it.commands.any { c -> c.pkg == pkg && c.type != CommandType.UNINSTALL }
            it.copy(
                apps = it.apps + (pkg to AppRule(AppMode.ALLOWED)),
                wishes = it.wishes - w,
                appRequests = it.appRequests.filter { a -> a.pkg != pkg },
                commands = if (there || busy) it.commands else it.commands + Command(newId(), CommandType.INSTALL_PLAY, label, pkg = pkg),
            ).logged(now, if (there) "$who allowed $label, which ${it.name} asked for" else "$who said yes to $label and asked to install it")
        }
        is Mutation.DenyWish -> withKid(m.kid) {
            val w = it.wishes.firstOrNull { w -> w.id == m.wish } ?: return@withKid it
            it.copy(wishes = it.wishes - w).logged(now, "$who said no to ${w.label}")
        }

        is Mutation.SetOfflineGrace -> withKid(m.kid) {
            val n = m.minutes.coerceIn(1, 120)
            if (it.offlineGraceMin == n) it else it.copy(offlineGraceMin = n).logged(now, "$who set ${it.name}'s device to lock after ${minutesText(n)} offline")
        }
        is Mutation.SetKidScreen -> withKid(m.kid) {
            it.copy(style = m.style, lang = if (m.lang == "ar") "ar" else "en", learnFirst = m.learnFirst.coerceIn(0, 180))
        }
        is Mutation.SetChore -> {
            val c = m.chore.copy(title = m.chore.title.trim().take(40), minutes = m.chore.minutes.coerceIn(5, 180), emoji = m.chore.emoji.take(8).ifBlank { "⭐" })
            if (c.title.isEmpty()) this
            else copy(chores = (if (chores.any { it.id == c.id }) chores.map { if (it.id == c.id) c else it } else chores + c).take(30))
        }
        is Mutation.RemoveChore -> copy(chores = chores.filter { it.id != m.id })
        is Mutation.AnswerClaim -> withKid(m.kid) { k ->
            val cl = k.claims.firstOrNull { it.id == m.claim } ?: return@withKid k
            @Suppress("NAME_SHADOWING") val today = grantDay(daysFor(k), today, now)
            val c = chores.firstOrNull { it.id == cl.chore }
            val rest = k.copy(claims = k.claims - cl)
            if (!m.yes || c == null) rest.logged(now, "$who said not yet to ${c?.title ?: "a task"}")
            else rest.copy(
                grants = k.grants.filter { g -> g.day == today } + Grant(newId(), today, c.minutes),
                earned = (k.earned.filter { e -> e.day == today } + cl.copy(day = today)).takeLast(30),
            ).logged(now, "${k.name} earned ${minutesText(c.minutes)} for ${c.title}, $who said yes")
        }
        is Mutation.SetOffline -> withKid(m.kid) {
            when {
                m.minutes > 0 -> it.copy(offlineUntil = now + m.minutes * 60_000L).logged(now, "$who allowed ${it.name}'s device offline for ${minutesText(m.minutes)}")
                m.allowed -> it.copy(allowOffline = true, offlineUntil = 0).logged(now, "$who allowed ${it.name}'s device offline")
                else -> it.copy(allowOffline = false, offlineUntil = 0).logged(now, "$who set ${it.name}'s device to stay connected")
            }
        }
        is Mutation.RenameFamily -> copy(name = m.name.trim(), admin = m.admin.trim())
        is Mutation.CreateInvite -> if (parents.isNotEmpty()) this else copy(
            invites = invites.filter { it.expires > now } + Invite(m.code.ifEmpty { newCode() }, m.name.trim(), now + INVITE_MINUTES * 60_000L),
        )
        is Mutation.RevokeInvite -> copy(invites = invites.filter { it.code != m.code })
        is Mutation.RemoveParent -> {
            val p = parents.firstOrNull { it.id == m.id } ?: return this
            // The kids' devices get new secrets, so that the removed parent's device can't reach them any more.
            copy(parents = parents - p, removed = removed + Removed(p.id, p.secret), kids = kids.map { it.copy(rekey = true) }, push = push - p.id)
        }
        is Mutation.Approve -> {
            val r = requests.firstOrNull { it.id == m.request } ?: return this
            val name = m.name.trim().ifEmpty { r.name }
            copy(
                requests = requests - r,
                kids = kids.filter { it.id != r.id } +
                    // Offline first: a new kid's device keeps its rules while out of touch, rather than locking.
                    Kid(r.id, name, r.device, r.secret, allowOffline = true).logged(now, "$who approved $name's device"),
            )
        }
        is Mutation.Reject -> copy(requests = requests.filter { it.id != m.request })
        is Mutation.RenameKid -> if (m.name.isBlank()) this else withKid(m.kid) { it.copy(name = m.name.trim()) }
        is Mutation.RemoveKid -> {
            val k = kid(m.kid) ?: return this
            copy(kids = kids - k, removed = removed + Removed(k.id, k.secret))
        }

        is Mutation.SetHome -> if (home != null && home.id != m.id) this else
            copy(
                home = HomeHub(
                    m.id, m.name.take(40).ifBlank { "Home hub" }, m.addresses.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(4),
                    url = m.url?.let(::cleanHubUrl) ?: home?.url.orEmpty(),
                ),
            )
        is Mutation.SetAlerts -> copy(alerts = m.alerts, push = if (m.alerts == Alerts.PUSH) push else emptyMap())
        is Mutation.SetPush -> when {
            m.id != adminId && parents.none { it.id == m.id } -> this
            m.push == null -> copy(push = push - m.id)
            alerts != Alerts.PUSH || !pushEndpointOk(m.push.endpoint) -> this
            else -> copy(push = push + (m.id to m.push))
        }
        is Mutation.RemoveHome -> if (home?.id != m.id) this else
            // It knew every kid's secret: the kids' devices get new ones.
            copy(home = null, kids = kids.map { it.copy(rekey = true) })
        is Mutation.AddParent -> if (parents.any { it.id != m.id }) this else copy(
            invites = invites.filter { it.code != m.code },
            parents = listOf(Parent(m.id, m.name.take(40).ifBlank { "Parent" }, m.device.take(60), m.secret)),
        )
        // Five wrong guesses use up every open invite.
        is Mutation.InviteFailed -> copy(invites = invites.map { it.copy(failures = it.failures + m.n) }.filter { it.failures < 5 && it.expires > now })
        is Mutation.KidJoin -> {
            val r = m.request
            if (kid(r.id) != null || parents.any { it.id == r.id } || r.id == adminId) this
            else copy(requests = (requests.filter { it.id != r.id } + r.copy(name = r.name.take(40).ifBlank { "Kid" }, device = r.device.take(60))).takeLast(10))
        }
        is Mutation.KidInstalled -> withKid(m.kid) { kid ->
            val pkg = m.app.pkg
            val label = m.app.label.take(60)
            // Apps a parent already decided about, or is installing right now, need no question.
            if (pkg in kid.apps || pkg in apps || kid.commands.any { it.pkg == pkg }) kid
            else kid.copy(
                apps = kid.apps + (pkg to AppRule(AppMode.BLOCKED)),
                appRequests = (kid.appRequests.filter { it.pkg != pkg } + m.app.copy(label = label)).takeLast(30),
            ).logged(now, "${kid.name} installed $label")
        }
        is Mutation.KidAskTime -> withKid(m.kid) {
            // Too soon after the last ask or a parent's lock, or asking is off: the device shows when it may ask.
            // A minute of slack for a device clock a little ahead of the hub's.
            if (now + 60_000 < it.askOpensAt()) it
            else it.copy(
                timeRequest = TimeRequest(m.minutes.coerceIn(5, 180), now, m.reason.take(20)),
                askAt = now, askStep = askStepNow(it.askStep, it.askAt, now) + 1,
            )
        }
        is Mutation.KidDidChore -> {
            val c = chores.firstOrNull { it.id == m.chore } ?: return this
            withKid(m.kid) {
                @Suppress("NAME_SHADOWING") val today = grantDay(daysFor(it), today, now)
                // Once a day each, and not again while a parent hasn't answered.
                if (it.claims.any { x -> x.chore == c.id && x.day == today } || it.earned.any { x -> x.chore == c.id && x.day == today }) it
                else it.copy(claims = (it.claims.filter { x -> x.day == today } + Claim(newId(), c.id, today, now)).takeLast(20))
            }
        }
        is Mutation.KidAskApp -> withKid(m.kid) { it.wish(m.label, m.pkg, now, newId(), m.note) }
        is Mutation.KidResult -> withKid(m.kid) { kid ->
            val c = kid.commands.firstOrNull { it.id == m.id } ?: return@withKid kid
            val verb = if (c.type == CommandType.UNINSTALL) "Uninstalled" else "Installed"
            val failed = if (c.type == CommandType.UNINSTALL) "Couldn't uninstall" else "Couldn't install"
            var k = kid.copy(commands = kid.commands - c)
                .logged(now, if (m.ok) "$verb ${c.label}" else "$failed ${c.label}: ${m.text.take(200)}")
            // An app a parent installed is meant to be used, so it starts out allowed.
            val held = k.appRequests.any { it.pkg == m.pkg }
            if (m.ok && c.type != CommandType.UNINSTALL && m.pkg.isNotEmpty() && (held || (m.pkg !in k.apps && m.pkg !in apps)))
                k = k.copy(apps = k.apps + (m.pkg to AppRule(AppMode.ALLOWED)), appRequests = k.appRequests.filter { it.pkg != m.pkg })
            k
        }
        is Mutation.KidNextSecret -> withKid(m.kid) { if (it.rekey && it.nextSecret.isEmpty()) it.copy(nextSecret = m.secret) else it }
        is Mutation.KidWentOffline -> withKid(m.kid) {
            val at = Instant.ofEpochMilli(m.from).atZone(ZoneId.systemDefault()).toLocalTime().withSecond(0).withNano(0)
            val min = ((m.to - m.from) / 60_000).toInt().coerceAtLeast(1)
            it.logged(now, "${it.name}'s device was out of touch from $at for ${minutesText(min)}, and locked.")
        }
        is Mutation.KidUsedCode -> withKid(m.kid) {
            if (m.at <= it.lastCode) it
            else it.copy(lastCode = m.at).logged(now, "${it.name}'s device was unlocked with an emergency code for ${minutesText(m.minutes)}")
        }
        is Mutation.KidSecret -> withKid(m.kid) { if (it.nextSecret.isEmpty()) it else it.copy(secret = it.nextSecret, nextSecret = "", rekey = false) }
    }
}

/** What a kid's reason for more time means, for the parents' screens. */
fun reasonText(reason: String) = when (reason) {
    "homework" -> "for homework"
    "game" -> "to finish a game"
    "family" -> "watching with the family"
    "" -> ""
    else -> reason
}
