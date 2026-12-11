package dev.darkv.fedorafamily.model

import kotlinx.serialization.Serializable

/** How an app is treated on a kid's device. ALWAYS apps stay usable while the device is locked and don't use up time. */
@Serializable
enum class AppMode { ALLOWED, BLOCKED, ALWAYS }

/** [limitMin] is the app's own daily limit in minutes, or -1 for none. */
@Serializable
data class AppRule(val mode: AppMode = AppMode.ALLOWED, val limitMin: Int = -1)

/**
 * One weekday. The device opens at [open] and locks at [close] (minutes after midnight), and also locks once
 * [limitMin] minutes have been used. -1 is no limit, 0 is no screen time that day.
 */
@Serializable
data class DayRule(val open: Int = 7 * 60, val close: Int = 20 * 60, val limitMin: Int = 120)

/**
 * A break after every [everyMin] minutes of screen time, [breakMin] minutes long. The device locks for the break, which
 * doesn't use up any time. 0 for [everyMin] is no breaks.
 */
@Serializable
data class BreakRule(val everyMin: Int = 0, val breakMin: Int = 10) {
    val on get() = everyMin > 0 && breakMin > 0
}

val DEFAULT_WEEKEND = listOf(4, 5)

/** The weekends a parent can pick from: Friday and Saturday, Saturday and Sunday, Friday only, Thursday and Friday. */
val WEEKEND_CHOICES = listOf(listOf(4, 5), listOf(5, 6), listOf(4), listOf(3, 4))

/** The choices a parent has: how often, and how long, in minutes. */
val BREAK_EVERY_CHOICES = listOf(30, 45, 60, 90)
val BREAK_LENGTH_CHOICES = listOf(5, 10, 15, 20)

/** Bonus time for one day. With [pkg] it extends that app's limit, without it the whole device's. */
@Serializable
data class Grant(val id: String, val day: String, val minutes: Int, val pkg: String? = null)

@Serializable
enum class CommandType { INSTALL_URL, INSTALL_FILE, INSTALL_PLAY, UNINSTALL }

/** Something a kid's device still has to do. It stays in the policy until the device reports a result. */
@Serializable
data class Command(
    val id: String,
    val type: CommandType,
    val label: String = "",
    val pkg: String = "",
    val url: String = "",
    val fileId: String = "",
)

/**
 * A parent ringing the kid's device to find it: [volume] is the share of the alarm volume, 25 to 100. It rings for
 * [RING_MINUTES] from [at] (epoch ms), or until stopped on the device or by a parent.
 */
@Serializable
data class Ring(val id: String, val at: Long, val volume: Int = DEFAULT_RING_VOLUME)

const val DEFAULT_RING_VOLUME = 75
const val RING_MINUTES = 2

/** Where an app sits on the kid's home screen. */
@Serializable
enum class AppGroup(val title: String, val emoji: String) {
    PLAY("Play", "🎮"), LEARN("Learn", "📚"), WATCH("Watch", "📺"), CREATE("Create", "🎨"),
}

/** [group] is the kid's device's guess from the app's own category, for when no parent has picked one. */
@Serializable
data class AppInfo(val pkg: String, val label: String, val system: Boolean = false, val phone: Boolean = false, val group: AppGroup? = null)

/**
 * A kid asking for an app. [pkg] is the app's id on Google Play, or the id of an installed app that is blocked. It is
 * empty when the kid only typed a name, and then a parent finds the app on Google Play.
 */
@Serializable
data class AppWish(val id: String, val label: String, val pkg: String = "", val at: Long = 0, val note: String = "")

/** What a kid's device last reported. */
@Serializable
data class KidStatus(
    val day: String = "",
    val usedSec: Int = 0,
    val appSec: Map<String, Int> = emptyMap(),
    val bonusMin: Int = 0,
    val locked: Boolean = false,
    val reason: String = "",
    val foreground: String = "",
    val deviceOwner: Boolean = false,
    val usageAccess: Boolean = false,
    val overlay: Boolean = false,
    /** The app is a device admin, so it can't be uninstalled from the device. */
    val guarded: Boolean = false,
    val at: Long = 0,
    /** The version of Family Kids on the device; empty from versions before 0.14.0. */
    val version: String = "",
    /** The last emergency code the device took: when a parent made it (epoch ms), how long it unlocks for, and until when (the device's clock). */
    val codeAt: Long = 0,
    val codeMin: Int = 0,
    val codeUntil: Long = 0,
    /** Family home was the home screen and isn't any more (another launcher was made the default); not on a device owner. */
    val homeLost: Boolean = false,
    /** See [DayState.windowSec]. */
    val windowSec: Map<String, Int> = emptyMap(),
    /** The DNS filter: "on", "home" (stepped aside on the home network), "off", or "" from devices before 0.23.0. */
    val filter: String = "",
)

@Serializable
data class LogEntry(val at: Long, val text: String)

/** [reason] is what the kid picked: "homework", "game", "family", or "". */
@Serializable
data class TimeRequest(val minutes: Int, val at: Long, val reason: String = "")

/** Something a kid can do to earn screen time, such as tidying their room, set by a parent for all kids. */
@Serializable
data class Chore(val id: String, val title: String, val minutes: Int, val emoji: String = "⭐")

/** A kid saying they did [chore] on [day]. A parent says yes (the time is given) or no. */
@Serializable
data class Claim(val id: String, val chore: String, val day: String, val at: Long)

/** How the kid's home screen looks: big pictures and few words for little kids, or with words and times. */
@Serializable
enum class KidStyle { BIG, LITTLE }

@Serializable
data class Kid(
    val id: String,
    val name: String,
    val device: String = "",
    val secret: String = "",
    /** This kid's own hours and time, Monday first, or null to follow the family's. */
    val days: List<DayRule>? = null,
    /** This kid's own breaks; null follows the breaks for all kids. */
    val breaks: BreakRule? = null,
    /** Rules for this kid only. They win over the family's rules. */
    val apps: Map<String, AppRule> = emptyMap(),
    val grants: List<Grant> = emptyList(),
    val commands: List<Command> = emptyList(),
    /** Locked by a parent until they unlock it. */
    val locked: Boolean = false,
    val installed: List<AppInfo> = emptyList(),
    val status: KidStatus? = null,
    val timeRequest: TimeRequest? = null,
    /** Apps the kid installed by themselves. They stay blocked until a parent decides. */
    val appRequests: List<AppInfo> = emptyList(),
    /** Apps the kid asked for. */
    val wishes: List<AppWish> = emptyList(),
    val log: List<LogEntry> = emptyList(),
    val online: Boolean = false,
    /** Set when a parent was removed: the device gets a new secret, which the removed parent's device doesn't know. */
    val rekey: Boolean = false,
    /** The new secret, sent to the device and used by it from its next connection. */
    val nextSecret: String = "",
    /** The device may be used with airplane mode on or Wi-Fi off. Otherwise it locks then, so a parent's lock always reaches it. */
    val allowOffline: Boolean = false,
    /** Allowed offline until then (epoch ms), for a trip. */
    val offlineUntil: Long = 0,
    /** How long airplane mode or Wi-Fi off goes before the device locks, in minutes. */
    val offlineGraceMin: Int = DEFAULT_OFFLINE_GRACE_MIN,
    /** Minutes of Learn apps each day before Play and Watch apps open; 0 for none. */
    val learnFirst: Int = 0,
    val style: KidStyle = KidStyle.BIG,
    /** The language of the kid's screens: "en" or "ar". */
    val lang: String = "en",
    /** Tasks the kid says they did, waiting for a parent. */
    val claims: List<Claim> = emptyList(),
    /** Tasks a parent said yes to, by day, to show as done. Only recent ones are kept. */
    val earned: List<Claim> = emptyList(),
    /** Someone else using this kid's device, as a parent set it up. The kid's own settings stay as they are. */
    val guest: Guest = Guest(),
    /** When the last emergency code the device took was made (epoch ms), so each is logged once. */
    val lastCode: Long = 0,
    /** Emergency codes made before this moment (epoch ms) stop unlocking the device: a parent ended them, or locked it. */
    val codesEnd: Long = 0,
    /** A parent opened the device until then (epoch ms), whatever its hours, time and breaks say. */
    val unlockUntil: Long = 0,
    /** A parent opened the device until they lock it again, whatever its hours, time and breaks say. */
    val forcedOpen: Boolean = false,
    /** When a parent last locked the device (epoch ms). */
    val lockedAt: Long = 0,
    /** When the kid last asked for more time (epoch ms), and how many asks lately went without a yes: see [askOpensAt]. */
    val askAt: Long = 0,
    val askStep: Int = 0,
    /** Asking for more time is off until then (epoch ms): a parent turned it off. */
    val askOffUntil: Long = 0,
    /** The last time a parent rang the device, or null once a parent stopped it. */
    val ring: Ring? = null,
    /** The Family Kids version an automatic update was last sent for, so each version is tried once. */
    val autoVersion: String = "",
    /** This kid's own way Chrome is set up, or null for the family's; their own sites, winning over the family's; and the sites they asked for. */
    val web: WebRule? = null,
    val sites: Map<String, SiteRule> = emptyMap(),
    val siteWishes: List<SiteWish> = emptyList(),
)

/**
 * Guest mode on a kid's device, for a friend or a sibling. Only a parent turns it on or off. While [on], the device
 * follows the kid's rules except where [apps] says otherwise for the guest, counts the guest's time apart from the
 * kid's, and [grants] are the guest's bonus. Turning it off brings back the kid's own day as it was.
 */
@Serializable
data class Guest(
    val on: Boolean = false,
    val apps: Map<String, AppRule> = emptyMap(),
    val grants: List<Grant> = emptyList(),
)

@Serializable
data class Parent(val id: String, val name: String, val device: String = "", val secret: String = "", val online: Boolean = false)

/**
 * The family's home hub: a server that is always on at home (a container on the NAS). Kids' devices and both parents'
 * devices connect to it first; the parents' devices are hubs themselves only while it is out of reach.
 * [addresses] are where to find it, for example its LAN address and a Tailscale one. Its secret with the admin's
 * device is kept on the two devices only, never in the family.
 */
@Serializable
data class HomeHub(
    val id: String, val name: String = "Home hub", val addresses: List<String> = emptyList(), val online: Boolean = false,
    /** Its address on the internet, such as wss://family.example.com, through a proxy: "" while it has none. */
    val url: String = "",
)

/**
 * How a parent's phone away from home hears that a kid asked for something. [APP]: Family Parents keeps its own
 * connection to the home hub open. [PUSH]: it doesn't; the home hub wakes it through a UnifiedPush app on the phone,
 * such as ntfy, and the phone then connects to fetch what is new. A phone without such an app keeps its own connection.
 */
@Serializable
enum class Alerts { APP, PUSH }

/**
 * A phone's UnifiedPush registration: where the home hub posts a wake-up, the keys it encrypts it with (RFC 8291, base64url),
 * and the phone's VAPID key pair that signs it (the public key base64url, the private one PKCS#8 base64). The wake-up
 * carries no names or requests.
 */
@Serializable
data class Push(val endpoint: String, val key: String, val auth: String, val vapid: String, val vapidKey: String)

@Serializable
data class Invite(val code: String, val name: String, val expires: Long, val failures: Int = 0)

/** A kid's device asking to join. [code] is shown on both screens so the admin can check it's the right device. */
@Serializable
data class JoinRequest(val id: String, val name: String, val device: String, val secret: String, val code: String, val at: Long)

/** A removed device, kept until it has been told, so that only the real hub can release it. */
@Serializable
data class Removed(val id: String, val secret: String)

@Serializable
data class Family(
    val name: String = "",
    /** The admin's name. */
    val admin: String = "",
    /** The admin's device, as the other parent's device and the change log know it. */
    val adminId: String = "",
    /** Rules for all kids. */
    val apps: Map<String, AppRule> = emptyMap(),
    /** No longer used: apps without a rule are always blocked. */
    val defaultMode: AppMode = AppMode.BLOCKED,
    /** Hours and time for all kids, Monday first. A kid's own wins. */
    val days: List<DayRule> = List(7) { DayRule() },
    /** Breaks for all kids. A kid's own wins. */
    val breaks: BreakRule = BreakRule(),
    /** The family's weekend, as days of the week, Monday 0. Friday and Saturday unless a parent picks others. */
    val weekend: List<Int> = DEFAULT_WEEKEND,
    /** Where apps sit on the kids' home screens, as a parent picked. */
    val groups: Map<String, AppGroup> = emptyMap(),
    /** The other parent. There is at most one, besides the admin. */
    val parents: List<Parent> = emptyList(),
    val kids: List<Kid> = emptyList(),
    val invites: List<Invite> = emptyList(),
    val requests: List<JoinRequest> = emptyList(),
    val removed: List<Removed> = emptyList(),
    val home: HomeHub? = null,
    /** Tasks any kid can do to earn time. */
    val chores: List<Chore> = emptyList(),
    /** The admin lets the hubs update every kid's Family Kids by themselves when a new release is out. */
    val autoUpdate: Boolean = false,
    /** Named days, such as School or Sick day, and the dates they are on: see [Routine] and [Plan]. */
    val routines: List<Routine> = emptyList(),
    val plans: List<Plan> = emptyList(),
    /** How Chrome is set up for all kids, and the sites allowed (true) or blocked (false) for all kids: see [WebRule]. */
    val web: WebRule = WebRule(),
    val sites: Map<String, Boolean> = emptyMap(),
    /** How the parents' phones hear about kids' requests away from home: see [Alerts]. */
    val alerts: Alerts = Alerts.APP,
    /** Each parent's phone's push registration, by its id, while [alerts] is [Alerts.PUSH]. */
    val push: Map<String, Push> = emptyMap(),
) {
    fun kid(id: String) = kids.firstOrNull { it.id == id }
    fun routine(id: String) = routines.firstOrNull { it.id == id }
}

/** Everything a kid's device needs to enforce the rules on its own, also while the hub is out of reach. */
@Serializable
data class KidPolicy(
    val name: String = "",
    val family: String = "",
    val days: List<DayRule> = List(7) { DayRule() },
    val breaks: BreakRule = BreakRule(),
    val rules: Map<String, AppRule> = emptyMap(),
    val defaultMode: AppMode = AppMode.BLOCKED,
    val grants: List<Grant> = emptyList(),
    val commands: List<Command> = emptyList(),
    val locked: Boolean = false,
    /** See [Kid.forcedOpen]. */
    val forcedOpen: Boolean = false,
    /** The apps the kid asked for that wait for a parent. */
    val wishes: List<AppWish> = emptyList(),
    val groups: Map<String, AppGroup> = emptyMap(),
    /** The home hub's addresses: the device tries them before anything else. */
    val homes: List<String> = emptyList(),
    /** The home hub's internet address, for when none of [homes] answers. "" when it has none. */
    val homeUrl: String = "",
    val allowOffline: Boolean = false,
    val offlineUntil: Long = 0,
    val offlineGraceMin: Int = DEFAULT_OFFLINE_GRACE_MIN,
    val learnFirst: Int = 0,
    val style: KidStyle = KidStyle.BIG,
    val lang: String = "en",
    /** Waiting for a parent's answer, so the kid sees that it was heard. */
    val timeRequest: TimeRequest? = null,
    val chores: List<Chore> = emptyList(),
    /** Tasks done today waiting for a parent, and tasks a parent said yes to today, by chore id. */
    val claimed: List<String> = emptyList(),
    val earned: List<String> = emptyList(),
    /** A guest is using the device: see [Guest]. The device keeps the guest's time apart from the kid's. */
    val guest: Boolean = false,
    /** See [Kid.codesEnd]. */
    val codesEnd: Long = 0,
    /** See [Kid.unlockUntil]. */
    val unlockUntil: Long = 0,
    /** See [Kid.lockedAt], [Kid.askAt], [Kid.askStep] and [Kid.askOffUntil]. */
    val lockedAt: Long = 0,
    val askAt: Long = 0,
    val askStep: Int = 0,
    val askOffUntil: Long = 0,
    /** See [Kid.ring]. */
    val ring: Ring? = null,
    /** The routines this kid's plans use, and the plans: see [active]. */
    val routines: List<Routine> = emptyList(),
    val plans: List<Plan> = emptyList(),
    /** How Chrome is set up, the sites allowed and blocked, and the sites asked for that wait for a parent. */
    val web: WebRule = WebRule(),
    val sites: Map<String, SiteRule> = emptyMap(),
    val siteWishes: List<String> = emptyList(),
    /** Set by [active] only: the calendar is applied, the window plan being counted, and the routine on. */
    @kotlinx.serialization.Transient val resolved: Boolean = false,
    @kotlinx.serialization.Transient val window: String = "",
    @kotlinx.serialization.Transient val on: ActiveRoutine? = null,
)

/** A kid device's own count for one day. */
@Serializable
data class DayState(
    val day: String = "",
    val usedSec: Int = 0,
    /** Of [usedSec], what was used in each window plan, by plan id: a window's time is its own. */
    val windowSec: Map<String, Int> = emptyMap(),
    val appSec: Map<String, Int> = emptyMap(),
    val bonusMin: Int = 0,
    val appBonus: Map<String, Int> = emptyMap(),
    /** Bonus time given outside the opening hours keeps the device open until this moment (epoch ms). */
    val openUntil: Long = 0,
    val applied: Set<String> = emptySet(),
    /** Screen time since the last break, in seconds. */
    val playSec: Int = 0,
    /** Time away from the screen since then: a pause as long as a break counts as one. */
    val restSec: Int = 0,
    /** The break going on lasts until this moment (epoch ms). */
    val breakUntil: Long = 0,
)
