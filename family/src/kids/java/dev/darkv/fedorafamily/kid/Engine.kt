package dev.darkv.fedorafamily.kid

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import dev.darkv.fedorafamily.JsonFile
import dev.darkv.fedorafamily.model.webAt
import dev.darkv.fedorafamily.model.WebSetup
import dev.darkv.fedorafamily.model.active
import dev.darkv.fedorafamily.model.ActiveRoutine
import dev.darkv.fedorafamily.model.countBreaks
import dev.darkv.fedorafamily.model.untilBreak
import dev.darkv.fedorafamily.model.AppGroup
import dev.darkv.fedorafamily.model.AppInfo
import dev.darkv.fedorafamily.model.AppMode
import dev.darkv.fedorafamily.model.AppRule
import dev.darkv.fedorafamily.model.Command
import dev.darkv.fedorafamily.model.CommandType
import dev.darkv.fedorafamily.model.DayState
import dev.darkv.fedorafamily.model.KidPolicy
import dev.darkv.fedorafamily.model.KidStatus
import dev.darkv.fedorafamily.model.Reason
import dev.darkv.fedorafamily.model.mustStayOnline
import dev.darkv.fedorafamily.model.Verdict
import dev.darkv.fedorafamily.model.appBlocked
import dev.darkv.fedorafamily.model.applyGrants
import dev.darkv.fedorafamily.model.evaluate
import dev.darkv.fedorafamily.model.ruleFor
import dev.darkv.fedorafamily.net.Frame
import dev.darkv.fedorafamily.net.HubClient
import dev.darkv.fedorafamily.net.Link
import dev.darkv.fedorafamily.net.Msg
import dev.darkv.fedorafamily.net.ICON_MAX
import dev.darkv.fedorafamily.net.KID_PICTURE_SELF
import dev.darkv.fedorafamily.net.kidPictureKey
import dev.darkv.fedorafamily.net.b64
import dev.darkv.fedorafamily.net.checkEmergencyCode
import dev.darkv.fedorafamily.net.checkGrownUpCode
import dev.darkv.fedorafamily.net.GROWN_UP_MIN
import dev.darkv.fedorafamily.net.iconParts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Serializable
data class Done(val ok: Boolean, val pkg: String = "", val text: String = "", val at: Long = 0)

/** What the kid's device remembers: the rules it last got, today's count, and results the hub hasn't taken yet. */
@Serializable
data class KidData(
    val policy: KidPolicy? = null, val day: DayState = DayState(), val done: Map<String, Done> = emptyMap(),
    /** Apps the kid installed by themselves, blocked here until the hub has a rule for them. */
    val held: Set<String> = emptySet(),
    /** Times the device was offline on purpose and locked for it, for the parents' log once it is back. */
    val offline: List<Spell> = emptyList(),
    /** Days in a row the kid stopped before the time ran out; [streakDay] is the day being counted, [hitLimit] whether it did run out then. */
    val streak: Int = 0,
    val streakDay: String = "",
    val hitLimit: Boolean = false,
    /** A parent's update of this app that was handed to Android: the command, and the version it replaced. */
    val selfUpdate: String = "",
    val selfFrom: String = "",
    /** The day of whoever isn't using the device now: the kid's while a guest is on it, the guest's otherwise. */
    val otherDay: DayState = DayState(),
    /** What [KidClock] goes by, kept across the app's restarts within one boot. */
    val clock: KidClock.Anchor? = null,
    /** The last emergency code taken: the minute a parent made it (epoch minutes), how long it unlocks for, and the unlock on this device's clock. */
    val codeMinute: Long = 0,
    val codeMin: Int = 0,
    val codeFrom: Long = 0,
    val codeUntil: Long = 0,
    /** Wrong codes typed in a row, emergency and grown-up codes alike; after a few, the next try has to wait. */
    val codeFails: Int = 0,
    /** The minute the last grown-up code taken was made, so each works once. */
    val grownMinute: Long = 0,
    /** The secret before a parent's removal changed it, for codes made from a copy of the family that hasn't heard yet. */
    val oldSecret: String = "",
    /** Family home was this device's home screen once: from then on, another home screen is a way round the rules. */
    val homeChosen: Boolean = false,
)

/** What came of typing an emergency code. */
sealed class CodeResult {
    data class Open(val minutes: Int) : CodeResult()
    object Wrong : CodeResult()
    data class Wait(val seconds: Int) : CodeResult()
}

/** Why an app can't be opened right now, for the kid's screens. */
enum class AppWhy { OPEN, NOT_ALLOWED, WAITING, DONE_TODAY, LEARN_FIRST }

/** A parent's answer the kid should see: [text], and when it came. */
data class Answer(val text: String, val at: Long)

@Serializable
data class Spell(val from: Long, val to: Long)

/**
 * The kid's device. Once a second it works out whether the device and the app in front are allowed right now,
 * counts the time, and locks, blocks or opens accordingly. It needs the hub only to hear about changes.
 */
class Engine private constructor(private val ctx: Context) {
    val device = Device(ctx)
    private val file = JsonFile(File(ctx.filesDir, "kid.json"), KidData.serializer()) { KidData() }
    val data = MutableStateFlow(file.load()).also { Lang.arabic = it.value.policy?.lang == "ar" }
    /** This app's own version, for the parents to see whether it is up to date. */
    private val version = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }

    private val boot = try { android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0) } catch (_: Exception) { 0 }

    init {
        val anchor = KidClock.start(data.value.clock, boot)
        if (anchor != data.value.clock) { data.value = data.value.copy(clock = anchor); file.save(data.value) }
        // An update of this app ends this process, so its result is only known when the new version starts.
        val d = data.value
        if (d.selfUpdate.isNotEmpty() && d.selfFrom != version) {
            data.value = d.copy(selfUpdate = "", selfFrom = "", done = d.done + (d.selfUpdate to Done(true, "", "", KidClock.now())))
            file.save(data.value)
        }
    }
    val verdict = MutableStateFlow(Verdict(Reason.OPEN))
    /** The app the kid just tried to open and may not use, for the lock screen to name. */
    val blockedApp = MutableStateFlow("")
    /** Its package, when a parent could be asked to allow it. */
    val blockedPkg = MutableStateFlow("")
    /** Counts up whenever the setup state should be looked at again. */
    val beat = MutableStateFlow(0)
    /** The apps that can't be opened right now, for the home screen to grey out. */
    val blockedNow = MutableStateFlow<Set<String>>(emptySet())

    /** To the home hub first, as its rules say where it is, and to a parent's device while it is out of reach. */
    val client = HubClient(
        ctx, ::onOnline, ::onFrame, ::onRemoved, preferred = { data.value.policy?.homes.orEmpty() },
        internet = { data.value.policy?.homeUrl.orEmpty() },
    )

    private val power = ctx.getSystemService(PowerManager::class.java)
    private val keyguard = ctx.getSystemService(KeyguardManager::class.java)
    private val worker = Executors.newSingleThreadExecutor()
    private val running = ConcurrentHashMap.newKeySet<String>()
    private var started = false
    private var lastTick = 0L
    private var carryMs = 0L
    private var lastSave = 0L
    private var lastStatus = 0L
    private var lastShown = 0L
    private var sentStatus: KidStatus? = null
    private var appsAt = 0L
    private var launchable = emptySet<String>()
    /** The shelf each app guesses for itself, for apps no parent has placed. */
    private var guessed = emptyMap<String, AppGroup?>()
    /** Seconds of Learn apps still to go today before Play and Watch open, 0 when they are open. */
    val learnLeft = MutableStateFlow(0)
    /** The rules as they are right now, with the calendar applied; and the routine on, for the screens. */
    @Volatile var current: KidPolicy? = null
        private set
    val routine = MutableStateFlow<ActiveRoutine?>(null)
    /** The latest answer from a parent, to a request for time or a task. */
    val answer = MutableStateFlow<Answer?>(null)
    /** Warnings given today, so each comes once. */
    private var warned = emptySet<String>()
    private var warnedDay = ""
    private var essential = emptySet<String>()
    /** The Settings app, opened while an emergency code runs, to reach Wi-Fi or Bluetooth. */
    private var settingsApps = emptySet<String>()
    @Volatile private var inventoryDue = true
    /** While a parent's install or uninstall waits for a tap on this device, Android's confirm screen may show. */
    @Volatile var promptUntil = 0L
    /** While a parent's Google Play install waits, Google Play may be open on this device whatever its rule says. */
    @Volatile private var playUntil = 0L
    @Volatile private var playPkg = ""
    @Volatile private var playId = ""
    /** Until when (elapsedRealtime) the next emergency code has to wait after wrong ones; not fooled by the clock. */
    private var codeWait = SystemClock.elapsedRealtime() + codeDelay(data.value.codeFails)
    private val store = "com.android.vending"
    private val installers = setOf("com.android.packageinstaller", "com.google.android.packageinstaller")

    @Synchronized
    fun start() {
        if (started) return
        started = true
        client.start()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ctx.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                appsAt = 0
                inventoryDue = true
                val id = playId
                val pkg = playPkg
                val added = i.data?.schemeSpecificPart.orEmpty()
                if (i.action != Intent.ACTION_PACKAGE_ADDED || i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                if (id.isNotEmpty() && added == pkg) {
                    playId = ""
                    worker.execute { finish(id, true, pkg, "") }
                } else if (added.isNotEmpty() && data.value.policy != null && running.isEmpty()) hold(added) // not while a parent's install runs
            }
        }, filter)
        Thread({
            while (true) {
                try { tick() } catch (_: Exception) {}
                synchronized(wake) { wake.wait(400) }
            }
        }, "kid-engine").apply { isDaemon = true; start() }
    }

    private val wake = Object()

    /** Checks the rules now, for an app that just came to the front. */
    fun nudge() = synchronized(wake) { wake.notifyAll() }

    /** The rules, with the apps the kid installed by themselves blocked until a parent has decided. */
    private fun rules(p: KidPolicy): KidPolicy {
        val extra = data.value.held.filter { it !in p.rules }.associateWith { AppRule(AppMode.BLOCKED) }
        return if (extra.isEmpty()) p else p.copy(rules = p.rules + extra)
    }

    /** An app appeared that no parent sent: block it and ask. */
    private fun hold(pkg: String) {
        synchronized(this) {
            data.value = data.value.copy(held = data.value.held + pkg)
            file.save(data.value)
        }
        client.send(Msg.Installed(AppInfo(pkg, device.label(pkg))))
    }

    /** Whether the DNS filter is meant to be on, when it was last started, and how it is, for the parents. */
    private var filterOn: Boolean? = null
    private var filterTried = 0L
    @Volatile private var filterState = ""

    /** What Chrome was last set up with. */
    private var webSet: WebSetup? = null

    /** When airplane mode or Wi-Fi off began (epoch ms), 0 while connected; and whether it has locked the device. */
    private var cutSince = 0L
    private var cutLocked = false
    /** Family home was chosen once and is no longer the home screen, on a device that isn't device owner. */
    private var homeLost = false
    private var lastHomeBack = 0L
    /** When the screen last came on, 0 while it is off. */
    private var awakeSince = 0L

    @Synchronized
    private fun tick() {
        val d = data.value
        val raw = d.policy
        val now = KidClock.now()
        val up = SystemClock.elapsedRealtime()
        // The rules are checked a few times a second, and the time is counted in whole seconds.
        if (lastTick != 0L) carryMs += (up - lastTick).coerceIn(0, 5000)
        lastTick = up
        val passed = (carryMs / 1000).toInt()
        carryMs %= 1000
        if (raw == null) {
            verdict.value = Verdict(Reason.OPEN)
            blockedNow.value = emptySet()
            return
        }
        // The rules as they are right now, with the calendar's routine on, if any.
        val policy = rules(raw).active(now)
        current = policy
        if (routine.value?.plan?.id != policy.on?.plan?.id || routine.value?.until != policy.on?.until) routine.value = policy.on
        if (now - appsAt > 60_000) {
            appsAt = now
            val all = device.apps()
            launchable = all.map { it.pkg }.toSet()
            guessed = all.associate { it.pkg to it.group }
            essential = device.essential()
            settingsApps = device.settings()
            checkHome()
            beat.value++
        }
        device.restrict(true)
        device.holdRadios(policy.mustStayOnline(now))
        // Chrome's settings, again whenever they change or an allow for a while ends.
        val web = raw.webAt(now)
        if (web != webSet) { if (device.web(web) || !device.owner) webSet = web }
        // The DNS filter: on by the parents' choice, as device owner; stepping aside on the home network if they say so.
        val filterWanted = raw.web.filter && device.owner
        val home = raw.web.homeOwn && client.atHome()
        FilterVpn.setup = if (home) null else web
        if (filterWanted != filterOn || (filterWanted && !FilterVpn.running && now - filterTried > 60_000)) {
            filterTried = now
            device.filter(filterWanted)
            filterOn = filterWanted
        }
        filterState = when { !filterWanted -> "off"; home -> "home"; FilterVpn.running -> "on"; else -> "starting" }

        var day = applyGrants(policy, d.day, now)
        var v = evaluate(policy, day, now)
        // Out of touch with the family (airplane mode, Wi-Fi off or forgotten, away from home) would keep a parent's
        // lock away, so after the parents' chosen time the device locks itself until it is back in touch. Whatever
        // the cause, the clock runs from the moment no family hub is connected, asleep or not.
        if (client.link == null) {
            if (cutSince == 0L) cutSince = now
        } else if (cutSince != 0L) {
            if (cutLocked) data.value = data.value.copy(offline = (data.value.offline + Spell(cutSince, now)).takeLast(20)).also(file::save)
            cutSince = 0L
            cutLocked = false
        }
        // The day's streak: a day that ends without the time running out adds one.
        val today = day.day
        // A guest's day doesn't count towards the kid's streak.
        if (!policy.guest && v.reason == Reason.LIMIT && !data.value.hitLimit && data.value.streakDay == today) data.value = data.value.copy(hitLimit = true).also(file::save)
        if (!policy.guest && data.value.streakDay != today) {
            val dd = data.value
            val streak = if (dd.streakDay.isEmpty()) 0 else if (dd.hitLimit) 0 else dd.streak + 1
            data.value = dd.copy(streak = streak, streakDay = today, hitLimit = v.reason == Reason.LIMIT).also(file::save)
        }
        val learnSec = learnFirstLeft(policy, day)
        learnLeft.value = learnSec
        // On waking, a device that dropped its Wi-Fi while asleep gets half a minute to reconnect before it locks.
        val screenOn = power.isInteractive
        if (screenOn && awakeSince == 0L) awakeSince = now else if (!screenOn) awakeSince = 0L
        val due = cutSince != 0L && now - cutSince >= policy.offlineGraceMin.coerceAtLeast(1) * 60_000L &&
            (cutLocked || (awakeSince != 0L && now - awakeSince >= 30_000L))
        if (!v.locked && due && policy.mustStayOnline(now)) {
            v = Verdict(Reason.OFFLINE)
            if (!cutLocked) device.wifiOn()
            cutLocked = true
        }
        // A parent's unlock for a while, or an emergency code, opens the device whatever the hours, time or breaks say.
        // Blocked apps stay blocked.
        val freeUntil = freeUntil(policy, now)
        val free = freeUntil > now
        // In an emergency Settings opens too, for Wi-Fi, Bluetooth or mobile data, until the code runs out. The ways
        // around the rules stay shut there: the clock, a reset and removing apps.
        val sos = free && codeRunning()
        if (free) v = Verdict(Reason.OPEN, leftSec = ((freeUntil - now) / 1000).toInt())
        val awake = power.isInteractive
        val front = if (awake) device.foreground(now) else null
        // In split screen two apps show at once, and the kid may have tapped the allowed one last.
        val shown = if (awake) device.onScreen() else emptySet()
        // Split screen and pop-up windows are switched off on a kid's device: they'd let one app hide behind another.
        // Only apps a kid opens from an icon count: Settings shows pieces of other system apps beside its own.
        // Family Kids counts too: beside a blocked app, its lock screen would cover only its own half.
        val split = awake && device.activeApps().count { it == ctx.packageName || it in launchable } > 1
        if (split && endSplit(now)) say(tx("Split screen is switched off", "تقسيم الشاشة غير مسموح"))
        // While a call rings or goes on, the phone app may show whatever its rule says, so the call can be answered.
        val calls = if (device.inCall) device.callApps() else emptySet()
        val always = policy.rules.filter { it.value.mode == AppMode.ALWAYS }.keys + calls
        val self = ctx.packageName

        // Count the time: the screen is on and unlocked, and an app showing isn't one that's always allowed.
        val counted = shown.filter { it != self && it !in always }
        val playing = !v.locked && awake && !keyguard.isKeyguardLocked && counted.isNotEmpty()
        if (playing) {
            day = day.copy(usedSec = day.usedSec + passed, appSec = day.appSec + counted.map { it to (day.appSec[it] ?: 0) + passed })
            // A window plan's time is its own.
            if (policy.window.isNotEmpty()) day = day.copy(windowSec = day.windowSec + (policy.window to (day.windowSec[policy.window] ?: 0) + passed))
        }
        // Breaks: play counts towards the next one, and time away from the screen as long as a break counts as one.
        day = countBreaks(policy, day, passed, playing, now)

        val changed = v.locked != verdict.value.locked || day.applied != d.day.applied || day.day != d.day.day
        if (day != d.day) {
            data.value = d.copy(day = day)
            if (changed || now - lastSave > 20_000) { lastSave = now; file.save(data.value) }
        }
        if (v.locked && !verdict.value.locked) {
            device.screenOff()
            // The whole device locks, so an earlier message about one app is old news when it opens again.
            blockedApp.value = ""
        }
        verdict.value = v

        // Rules only cover what a kid can open by themselves. Pieces of the system that apps bring up stay free.
        fun subject(pkg: String) = pkg !in essential && pkg !in calls && (pkg in launchable || pkg in policy.rules)
        // Google Play opens while a parent's Play install waits, and while an install waits for the person at the device:
        // Play Protect's "App scan recommended" belongs to Google Play, and covering it would stop the install.
        val storeFree = now < playUntil || now < promptUntil
        if (v.locked) {
            device.allowWhileLocked(always.sorted())
            val confirming = (front in installers && now < promptUntil) || (front == store && storeFree)
            if (awake && !confirming && shown.any { it != self && it !in always }) showLock(now, "", split = split)
            blockedNow.value = launchable - always
        } else {
            val shopping = storeFree
            fun stopped(pkg: String) = when {
                sos && pkg in settingsApps -> false
                free -> policy.ruleFor(pkg).mode == AppMode.BLOCKED
                else -> appBlocked(policy, day, pkg, day.day)
            }
            val blocked = launchable.filter {
                subject(it) && (stopped(it) || (!free && learnSec > 0 && waitsForLearning(policy, it))) && !(shopping && it == store)
            }.toSet()
            // The phone app is covered when blocked, but never switched off: that would stop incoming calls too.
            device.suspend(blocked - device.callApps())
            blockedNow.value = blocked
            warn(policy, day, v, front, now)
            val bad = (listOfNotNull(front) + shown).firstOrNull {
                it in blocked || (it !in launchable && subject(it) && stopped(it))
            }
            if (bad != null) showLock(now, device.label(bad), bad, split = split)
            // Another home screen (the maker's launcher, once Family home was switched off as the default): back to
            // Family home, where the rules are; an emergency code leaves the device as it is.
            else if (!sos && device.otherHomeInFront && checkHome()) backHome(now)
            // Installing and uninstalling is for parents to start. Without a request from them, the screen for it is closed.
            else if (front in installers && now >= promptUntil) showLock(now, "Installing or removing apps")
        }

        val waiting = playId
        if (waiting.isNotEmpty() && now >= playUntil) {
            playId = ""
            worker.execute { finish(waiting, false, "", "Nobody tapped Install in Google Play on the device") }
        }

        val spells = data.value.offline
        if (spells.isNotEmpty() && client.link != null && spells.all { client.send(Msg.WentOffline(it.from, it.to)) })
            data.value = data.value.copy(offline = emptyList()).also(file::save)

        if (inventoryDue && client.link != null) {
            inventoryDue = false
            client.send(Msg.Inventory(device.apps()))
        }
        val status = KidStatus(
            day.day, day.usedSec, day.appSec, day.bonusMin, v.locked, v.reason.name, front.orEmpty(),
            device.owner, device.usageAccess, device.overlay, device.guarded, version = version, homeLost = homeLost,
            codeAt = data.value.codeMinute * 60_000, codeMin = data.value.codeMin, codeUntil = data.value.codeUntil,
            windowSec = day.windowSec,
            filter = filterState,
        )
        // Every half minute while something changes, and at once when the lock does.
        if (client.link != null && status != sentStatus && (changed || sentStatus == null || now - lastStatus > 30_000)) {
            if (client.send(Msg.Status(status))) { sentStatus = status; lastStatus = now }
        }
    }

    /** Until when the device is open whatever its hours say (epoch ms): a parent's unlock, or an emergency code still running. */
    private fun freeUntil(p: KidPolicy, now: Long): Long {
        val d = data.value
        // An emergency code ends when a parent ends it or locks the device, and when the clock is turned back past its start.
        val code = if (d.codeUntil > now && now >= d.codeFrom && d.codeMinute * 60_000 >= p.codesEnd) d.codeUntil else 0L
        return maxOf(code, p.unlockUntil)
    }

    /** Whether an emergency code is unlocking the device now, for the kid's screens. */
    fun codeRunning(): Boolean {
        val d = data.value
        val p = d.policy ?: return false
        val now = KidClock.now()
        return d.codeUntil > now && now >= d.codeFrom && d.codeMinute * 60_000 >= p.codesEnd
    }

    /** Takes an emergency code a parent read out. Each code works once, and wrong ones make the next try wait. */
    @Synchronized
    fun useCode(code: String): CodeResult {
        val up = SystemClock.elapsedRealtime()
        if (up < codeWait) return CodeResult.Wait(((codeWait - up + 999) / 1000).toInt())
        val d = data.value
        val now = KidClock.now()
        val secrets = listOf(client.config.value.secret, d.oldSecret).filter { it.isNotEmpty() }.distinct()
        // Codes from the minute the codes were ended on are good; older ones aren't.
        val after = maxOf(d.codeMinute, (d.policy?.codesEnd ?: 0L) / 60_000 - 1)
        val hit = checkEmergencyCode(secrets, code, now, after)
        if (hit == null) {
            val fails = d.codeFails + 1
            data.value = d.copy(codeFails = fails).also(file::save)
            codeWait = up + codeDelay(fails)
            return CodeResult.Wrong
        }
        data.value = d.copy(
            codeMinute = hit.minute, codeMin = hit.minutes, codeFrom = now, codeUntil = now + hit.minutes * 60_000L, codeFails = 0,
        ).also(file::save)
        codeWait = 0
        lastTick = 0
        nudge()
        return CodeResult.Open(hit.minutes)
    }

    /** Until when (elapsedRealtime) For grown-ups is open after the right code; 0 while it is closed. */
    val grownUpUntil = MutableStateFlow(0L)

    /** Takes a grown-up code from Family Parents, which opens For grown-ups for a few minutes. */
    @Synchronized
    fun useGrownUpCode(code: String): CodeResult {
        val up = SystemClock.elapsedRealtime()
        if (up < codeWait) return CodeResult.Wait(((codeWait - up + 999) / 1000).toInt())
        val d = data.value
        val secrets = listOf(client.config.value.secret, d.oldSecret).filter { it.isNotEmpty() }.distinct()
        val minute = checkGrownUpCode(secrets, code, KidClock.now(), d.grownMinute)
        if (minute == null) {
            val fails = d.codeFails + 1
            data.value = d.copy(codeFails = fails).also(file::save)
            codeWait = up + codeDelay(fails)
            return CodeResult.Wrong
        }
        data.value = d.copy(grownMinute = minute, codeFails = 0).also(file::save)
        codeWait = 0
        grownUpUntil.value = up + GROWN_UP_MIN * 60_000L
        return CodeResult.Open(GROWN_UP_MIN)
    }

    private var lastHome = 0L

    /** Goes to the home screen, which ends split screen. Returns false when it just did so. */
    private fun endSplit(now: Long): Boolean {
        if (now - lastHome < 2000) return false
        lastHome = now
        // Without the accessibility service, opening the home screen ends split screen as well.
        if (!WatchService.home()) try {
            ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
        return true
    }

    /** Notes when Family home becomes the home screen, and whether it stopped being it since: true when it did. */
    private fun checkHome(): Boolean {
        val home = device.isHome
        if (home && !data.value.homeChosen) synchronized(this) { data.value = data.value.copy(homeChosen = true).also(file::save) }
        homeLost = !device.owner && !home && data.value.homeChosen
        return homeLost
    }

    /** Brings Family home back over another home screen. Pressing Home there leads back here again. */
    private fun backHome(now: Long) {
        if (now - lastHomeBack < 1000) return
        lastHomeBack = now
        try {
            ctx.startActivity(Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }

    private fun say(text: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try { android.widget.Toast.makeText(ctx, text, android.widget.Toast.LENGTH_SHORT).show() } catch (_: Exception) {}
        }
    }

    /**
     * Puts the lock screen in front. In split screen it would fill only one half and leave the other app to use,
     * so Home is pressed first to end split screen; that alone already hides the app, even without the lock screen.
     */
    private fun showLock(now: Long, app: String, pkg: String = "", split: Boolean = false) {
        if (split) endSplit(now)
        if (now - lastShown < 1000 || !device.canCover) return
        lastShown = now
        blockedApp.value = app
        blockedPkg.value = pkg
        try {
            ctx.startActivity(Intent(ctx, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }

    // ---- Talking to the hub

    /** Sends the kid's buddy or photo, for the parents' app. */
    fun sendPicture() {
        worker.execute {
            try {
                val p = Look.picture(ctx)
                // Under this kid's own id too, which this device knows: a hub from before 0.10.1 passes that on as it is,
                // while newer hubs file "self" under the id they checked.
                val id = client.config.value.id
                client.send(Msg.Icons(mapOf(KID_PICTURE_SELF to p) + if (id.isNotEmpty()) mapOf(kidPictureKey(id) to p) else emptyMap()))
            } catch (_: Exception) {
            }
        }
    }

    private fun onOnline(link: Link) {
        // From now on the device goes by the hub's clock, whatever its own says.
        val t = client.hubTime
        if (t > 0) synchronized(this) { data.value = data.value.copy(clock = KidClock.hub(t, boot)).also(file::save) }
        sentStatus = null
        sendPicture()
        inventoryDue = true
        // Ask again about anything installed while the hub was out of reach.
        for (pkg in data.value.held) client.send(Msg.Installed(AppInfo(pkg, device.label(pkg))))
        asked.value = ""
    }

    private var download: OutputStream? = null
    private var downloadDone: CountDownLatch? = null
    @Volatile private var downloadOk = false

    private fun onFrame(link: Link, frame: Frame) {
        frame.chunk?.let { download?.write(it) }
        when (val m = frame.msg) {
            is Msg.Policy -> {
                synchronized(this) {
                    // Results are kept for a week, also after this hub has taken them: the other parent's hub may
                    // not have heard yet, and then sends the same command again.
                    val now = KidClock.now()
                    val done = data.value.done.filter { (id, d) -> m.policy.commands.any { it.id == id } || now - d.at < 7 * 86_400_000L }
                        .entries.sortedByDescending { it.value.at }.take(200).associate { it.key to it.value }
                    // Once the hub has a rule for an app, that rule takes over from the hold.
                    // Parents' answers are the kid's, not a guest's.
                    if ((data.value.policy?.guest ?: false) != m.policy.guest) answer.value = null
                    else if (!m.policy.guest) answered(data.value.policy, m.policy)
                    Lang.arabic = m.policy.lang == "ar"
                    // Guest mode on or off: the guest's time and the kid's are kept apart, and each comes back as it was.
                    val d0 = data.value
                    val swap = (d0.policy?.guest ?: false) != m.policy.guest
                    data.value = d0.copy(
                        policy = m.policy, done = done, held = d0.held.filter { it !in m.policy.rules }.toSet(),
                        day = if (swap) d0.otherDay else d0.day, otherDay = if (swap) d0.day else d0.otherDay,
                    )
                    file.save(data.value)
                    lastTick = 0
                }
                ringer.follow(m.policy.ring)
                for (c in m.policy.commands) {
                    val d = data.value.done[c.id]
                    if (d != null) link.trySend(Msg.CommandResult(c.id, d.ok, d.pkg, d.text))
                    else if (running.add(c.id)) worker.execute { carryOut(c) }
                }
                try { tick() } catch (_: Exception) {}
            }
            // A parent removed the other parent, whose device must not reach this one any more.
            is Msg.Rekey -> if (m.secret.isNotEmpty() && m.secret != client.config.value.secret) {
                val old = client.config.value.secret
                synchronized(this) { data.value = data.value.copy(oldSecret = old).also(file::save) }
                client.update { it.copy(secret = m.secret) }
            }
            is Msg.WantIcons -> Thread({
                val icons = m.pkgs.mapNotNull { pkg -> device.iconPng(pkg)?.let { pkg to b64(it) } }.filter { it.second.length <= ICON_MAX }.toMap()
                for (part in iconParts(icons)) if (!client.send(Msg.Icons(part))) break
            }, "kid-icons").apply { isDaemon = true; start() }
            is Msg.FileBegin -> {
                download?.close()
                download = File(ctx.cacheDir, "incoming.apk").outputStream().buffered()
            }
            is Msg.FileEnd -> {
                download?.close()
                download = null
                downloadOk = m.ok
                downloadDone?.countDown()
            }
            else -> {}
        }
    }

    private fun onRemoved() {
        synchronized(this) {
            data.value = KidData()
            file.save(data.value)
        }
        device.release()
        verdict.value = Verdict(Reason.OPEN)
    }

    /** Leaves the family without the hub, after the right release code was typed in. */
    fun leave() {
        client.reset()
        onRemoved()
    }

    val asked = MutableStateFlow("")

    /** Rings the device when a parent looks for it. */
    val ringer = Ringer(ctx)

    fun askTime(minutes: Int, reason: String = "") {
        asked.value = if (client.send(Msg.AskTime(minutes, reason))) tx("Asked. Waiting for a parent… 👀", "تم الطلب. ننتظر أحد الوالدين… 👀")
        else tx("Your parents can't be reached right now. Try again in a bit.", "لا يمكن الوصول إلى والديك الآن. حاول بعد قليل.")
    }

    /** The kid says they did a task. False when the parents can't be reached. */
    fun didChore(id: String) = client.send(Msg.DidChore(id))

    /** The kid asks for an app that isn't allowed. False when the parents can't be reached. */
    fun askApp(label: String, pkg: String, note: String = "") = client.send(Msg.AskApp(label, pkg, note))
    fun askSite(site: String, note: String = "") = client.send(Msg.AskSite(site, note))

    /** The shelf [pkg] is on: where a parent put it, or its own guess. */
    fun groupOf(policy: KidPolicy, pkg: String): AppGroup = policy.groups[pkg] ?: guessed[pkg] ?: AppGroup.PLAY

    /** Play and Watch apps wait while there is learning to do first. Always-allowed apps never wait. */
    private fun waitsForLearning(policy: KidPolicy, pkg: String) =
        policy.ruleFor(pkg).mode != AppMode.ALWAYS && groupOf(policy, pkg).let { it == AppGroup.PLAY || it == AppGroup.WATCH }

    private fun learnFirstLeft(policy: KidPolicy, day: DayState): Int {
        if (policy.learnFirst <= 0) return 0
        val learned = day.appSec.filter { (pkg, _) -> groupOf(policy, pkg) == AppGroup.LEARN }.values.sum()
        return (policy.learnFirst * 60 - learned).coerceAtLeast(0)
    }

    /** Why [pkg] can't be opened now. */
    fun why(pkg: String): AppWhy {
        val d = data.value
        val p = current ?: d.policy ?: return AppWhy.OPEN
        val today = d.day.day
        return when {
            pkg in d.held -> AppWhy.WAITING
            p.ruleFor(pkg).mode == AppMode.BLOCKED -> AppWhy.NOT_ALLOWED
            appBlocked(p, d.day, pkg, today) -> AppWhy.DONE_TODAY
            learnLeft.value > 0 && waitsForLearning(p, pkg) -> AppWhy.LEARN_FIRST
            else -> AppWhy.OPEN
        }
    }

    /** Seconds left today for an app with its own limit, or -1. */
    fun appLeft(pkg: String): Int {
        val d = data.value
        val rule = (current ?: d.policy)?.ruleFor(pkg) ?: return -1
        if (rule.mode != AppMode.ALLOWED || rule.limitMin < 0) return -1
        return ((rule.limitMin + (d.day.appBonus[pkg] ?: 0)) * 60 - (d.day.appSec[pkg] ?: 0)).coerceAtLeast(0)
    }

    /** A heads-up before the time runs out, so the lock never comes as a surprise: 10 and 2 minutes for the device, 5 and 1 for the app in front. */
    private fun warn(policy: KidPolicy, day: DayState, v: Verdict, front: String?, now: Long) {
        if (warnedDay != day.day) { warnedDay = day.day; warned = emptySet() }
        fun once(key: String, title: String, text: String) {
            if (key in warned) return
            warned = warned + key
            notify(200 + (key.hashCode() and 0xff), title, text)
        }
        val toBreak = untilBreak(policy, day)
        // Once per break: the key is the minute of screen time at which the break comes.
        if (!v.locked && toBreak in 1..120 && (v.leftSec < 0 || v.leftSec > toBreak))
            once("break${(day.usedSec + toBreak) / 60}", tx("☕ A break in 2 minutes", "☕ استراحة بعد دقيقتين"),
                tx("Save your game. The tablet rests for ${policy.breaks.breakMin} minutes, then you can carry on.", "احفظ لعبتك. يرتاح الجهاز ${policy.breaks.breakMin} دقائق ثم تكمل."))
        val left = v.leftSec
        if (left in 1..600) {
            val (t, n) = if (left <= 120) "2" to 2 else "10" to 10
            once("device$t", tx("⏳ $n minutes left", "⏳ باقي $n دقائق"), tx("Time to save your game and finish up.", "احفظ لعبتك واستعد للانتهاء."))
        }
        if (front != null) {
            val a = appLeft(front)
            if (a in 1..300) {
                val (t, n) = if (a <= 60) "1" to 1 else "5" to 5
                val label = device.label(front)
                once("$front$t", tx("⏳ $label: $n min left", "⏳ $label: باقي $n دقيقة"), tx("Its time for today is almost up.", "وقته لليوم على وشك الانتهاء."))
            }
        }
    }

    private fun notify(id: Int, title: String, text: String) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("heads-up", "Time warnings and answers", NotificationManager.IMPORTANCE_HIGH))
            nm.notify(
                id,
                Notification.Builder(ctx, "heads-up").setSmallIcon(dev.darkv.fedorafamily.R.drawable.ic_notification)
                    .setContentTitle(title).setContentText(text).setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(ctx, 0, Intent(ctx, HomeActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                    .build(),
            )
        } catch (_: Exception) {
        }
    }

    /** What changed for the kid between two policies: a parent answered a request for time, or a task. */
    private fun answered(old: KidPolicy?, new: KidPolicy) {
        if (old == null) return
        val now = KidClock.now()
        fun say(text: String) {
            answer.value = Answer(text, now)
            notify(300, text, tx("From your parents", "من والديك"))
        }
        val got = new.grants.filter { g -> g.pkg == null && old.grants.none { it.id == g.id } }.sumOf { it.minutes }
        val earned = new.earned.filter { it !in old.earned }.mapNotNull { id -> new.chores.firstOrNull { it.id == id } }
        val allowed = old.wishes.filter { w -> w.pkg.isNotEmpty() && new.ruleFor(w.pkg).mode != AppMode.BLOCKED }
        val denied = old.wishes.filter { w -> new.wishes.none { it.id == w.id } && w !in allowed }
        val notYet = old.claimed.filter { it !in new.claimed && it !in new.earned }.mapNotNull { id -> new.chores.firstOrNull { it.id == id } }
        when {
            earned.isNotEmpty() -> say(tx("⭐ You earned ${kidMinutes(earned.sumOf { it.minutes })} for ${earned.joinToString { it.title }}!", "⭐ ربحت ${kidMinutes(earned.sumOf { it.minutes })} مقابل ${earned.joinToString { it.title }}!"))
            allowed.isNotEmpty() -> say(tx("🎉 ${allowed.joinToString { it.label }} is allowed now!", "🎉 ${allowed.joinToString { it.label }} مسموح الآن!"))
            denied.isNotEmpty() -> say(tx("Not now for ${denied.joinToString { it.label }}.", "ليس الآن: ${denied.joinToString { it.label }}."))
            got > 0 -> say(tx("🎉 You got ${kidMinutes(got)} more!", "🎉 حصلت على ${kidMinutes(got)} إضافية!"))
            old.timeRequest != null && new.timeRequest == null -> say(tx("A parent said not now.", "قال أحد الوالدين: ليس الآن."))
            notYet.isNotEmpty() -> say(tx("Not yet for ${notYet.joinToString { it.title }}.", "ليس بعد: ${notYet.joinToString { it.title }}."))
        }
        if (old.timeRequest != null && new.timeRequest == null) asked.value = ""
    }

    // ---- Installing and uninstalling

    fun finish(id: String, ok: Boolean, pkg0: String, text: String) {
        // This app itself needs no rule from the parents.
        val pkg = if (pkg0 == ctx.packageName) "" else pkg0
        synchronized(this) {
            val d = data.value
            val self = if (d.selfUpdate == id) d.copy(selfUpdate = "", selfFrom = "") else d
            data.value = self.copy(done = d.done + (id to Done(ok, pkg, text, KidClock.now())))
            file.save(data.value)
        }
        running.remove(id)
        if (id == playId || playId.isEmpty()) { playId = ""; playPkg = ""; playUntil = 0 }
        promptUntil = 0
        inventoryDue = true
        appsAt = 0
        client.send(Msg.CommandResult(id, ok, pkg, text))
    }

    private fun sender(id: String) = PendingIntent.getBroadcast(
        ctx, id.hashCode(), Intent(ctx, InstallReceiver::class.java).putExtra("command", id),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    ).intentSender

    private fun carryOut(c: Command) {
        val installer = ctx.packageManager.packageInstaller
        try {
            if (c.type == CommandType.UNINSTALL) {
                val there = try { ctx.packageManager.getPackageInfo(c.pkg, 0); true } catch (_: Exception) { false }
                if (!there) finish(c.id, true, c.pkg, "") else installer.uninstall(c.pkg, sender(c.id))
                return
            }
            if (c.type == CommandType.INSTALL_PLAY) {
                val there = try { ctx.packageManager.getPackageInfo(c.pkg, 0); true } catch (_: Exception) { false }
                if (there) { finish(c.id, true, c.pkg, ""); return }
                val page = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=${c.pkg}")).setPackage(store).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (page.resolveActivity(ctx.packageManager) == null) throw Exception("Google Play isn't on that device")
                // The time first: the engine treats a waiting request with no time left as one that ran out.
                playUntil = KidClock.now() + 10 * 60_000
                playPkg = c.pkg
                playId = c.id
                // Give the next check a moment to free Google Play if it was blocked, then open the app's page.
                Thread.sleep(1500)
                ctx.startActivity(page)
                return
            }
            val apk = File(ctx.cacheDir, "incoming.apk")
            if (c.type == CommandType.INSTALL_URL) {
                val conn = URL(c.url).openConnection() as HttpURLConnection
                conn.connectTimeout = 20_000
                conn.readTimeout = 30_000
                if (conn.responseCode !in 200..299) throw Exception("The link answered ${conn.responseCode}")
                conn.inputStream.use { input -> apk.outputStream().use { input.copyTo(it) } }
            } else {
                val latch = CountDownLatch(1)
                downloadDone = latch
                downloadOk = false
                if (!client.send(Msg.FileGet(c.fileId))) throw Retry()
                // A hub without the file says so at once; it may be on the other parent's hub, or come later.
                if (!latch.await(30, TimeUnit.MINUTES) || !downloadOk) throw Retry()
            }
            val archive = ctx.packageManager.getPackageArchiveInfo(apk.path, 0)
            if (archive?.packageName == ctx.packageName && code(archive) <= code(ctx.packageManager.getPackageInfo(ctx.packageName, 0))) {
                // Already this version or newer: a version before 0.14.0 doesn't note its own update, and would
                // otherwise install it again after it took.
                apk.delete()
                finish(c.id, true, "", "")
                return
            }
            if (archive?.packageName == ctx.packageName) synchronized(this) {
                // Installing over this app ends it: the new version reports how it went.
                data.value = data.value.copy(selfUpdate = c.id, selfFrom = version)
                file.save(data.value)
            }
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val session = installer.openSession(installer.createSession(params))
            session.openWrite("app.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            apk.delete()
            // Play Protect may stop the install to show "App scan recommended", which belongs to Google Play: keep Google
            // Play free meanwhile, or the lock screen covers it and the install fails. A device owner keeps Google Play
            // hidden instead, and its installs go through without that. The question waits for whoever picks up the device,
            // so Google Play stays free until the install ends (finish), for at most a quarter of an hour.
            if (!device.owner) promptUntil = KidClock.now() + 15 * 60_000
            session.commit(sender(c.id))
        } catch (_: Retry) {
            // The connection dropped. The command comes again with the next policy.
            running.remove(c.id)
        } catch (e: Exception) {
            finish(c.id, false, "", e.message ?: "It failed")
        }
    }

    private class Retry : Exception()

    @Suppress("DEPRECATION")
    private fun code(p: android.content.pm.PackageInfo) = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    companion object {
        /** Three tries straight away, then a wait that doubles from a minute up to an hour. */
        private fun codeDelay(fails: Int): Long = if (fails < 3) 0L else minOf(60_000L shl (fails - 3).coerceAtMost(6), 3_600_000L)

        @Volatile private var it: Engine? = null
        fun get(ctx: Context) = it ?: synchronized(this) { it ?: Engine(ctx.applicationContext).also { e -> it = e } }
    }
}

/** Hears how an install or uninstall ended. Without device owner the system first asks the person at the device. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra("command") ?: return
        val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME).orEmpty()
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                Engine.get(ctx).promptUntil = KidClock.now() + 3 * 60_000
                try { ctx.startActivity(confirm!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {
                    Engine.get(ctx).finish(id, false, pkg, "Someone has to confirm it on the device, and the device couldn't ask")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Engine.get(ctx).finish(id, true, pkg, "")
            else -> Engine.get(ctx).finish(id, false, pkg, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "It failed")
        }
    }
}
