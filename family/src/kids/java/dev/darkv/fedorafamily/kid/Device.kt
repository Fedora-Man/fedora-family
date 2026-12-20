package dev.darkv.fedorafamily.kid

import android.app.AppOpsManager
import android.app.role.RoleManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.UserManager
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import dev.darkv.fedorafamily.model.AppGroup
import dev.darkv.fedorafamily.model.AppInfo

class AdminReceiver : DeviceAdminReceiver()

/** What the kids app can see and do on its device. As device owner it can do much more than as a normal app. */
class Device(private val ctx: Context) {
    private val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(ctx, AdminReceiver::class.java)
    private val usage = ctx.getSystemService(UsageStatsManager::class.java)
    private val self = ctx.packageName

    val owner get() = dpm.isDeviceOwnerApp(self)

    val usageAccess: Boolean
        get() {
            val ops = ctx.getSystemService(AppOpsManager::class.java)
            @Suppress("DEPRECATION")
            return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), self) == AppOpsManager.MODE_ALLOWED
        }

    val overlay get() = Settings.canDrawOverlays(ctx)

    /** As a device admin the app can't be uninstalled until that is switched off in Settings. */
    val guarded get() = owner || dpm.isAdminActive(admin)

    fun guardIntent(): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Keeps Family Kids from being uninstalled, and lets it switch the screen off when the device locks.")

    /** Switches the screen off, as a clear sign that the device has locked. */
    fun screenOff() {
        try { if (guarded) dpm.lockNow() } catch (_: Exception) {}
    }

    /** Whether the lock screen can be put in front of another app. */
    val canCover get() = owner || overlay

    // ---- The app in front

    @Volatile private var front: String? = null
    private var asked = 0L

    /** The app the accessibility service saw come to the front. It is told before usage access knows. */
    fun shown(pkg: String) { front = pkg }

    /** Whether the accessibility service is switched on. */
    val watching: Boolean
        get() = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').any { it.startsWith("${ctx.packageName}/") }

    /** Screens of apps that are showing, as "package/class". Split screen and pop-up windows show more than one. */
    private val showing = LinkedHashSet<String>()
    /** Screens that are resumed. Since Android 10 both halves of a split screen are; a picture-in-picture video isn't. */
    private val active = LinkedHashSet<String>()
    private var homes = emptySet<String>()
    /** The screen last brought to the front, as "package/class". */
    @Volatile private var frontScreen: String? = null

    /**
     * Another app's home screen is in front, such as the maker's own launcher: the way out of Family home on a device
     * that isn't device owner, once it is no longer the default. Its other screens, like the recent apps, don't count, nor
     * the stand-in home screen Settings shows while the device starts.
     */
    val otherHomeInFront: Boolean
        get() = frontScreen?.let { it in homes && it.substringBefore('/') != self && it.substringBefore('/') !in settings() } == true

    /** The package of the app on screen, as far as usage access tells. */
    fun foreground(now: Long): String? {
        if (!usageAccess) return null
        if (asked == 0L) homes = launchers(Intent.CATEGORY_HOME).map { "${it.activityInfo.packageName}/${it.activityInfo.name}" }.toSet()
        val from = if (asked == 0L) now - 6 * 3600_000 else asked - 2000
        asked = now
        try {
            val events = usage.queryEvents(from, now)
            val e = UsageEvents.Event()
            while (events.getNextEvent(e)) {
                val key = "${e.packageName}/${e.className}"
                when (e.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        // A home screen fills the whole display, so nothing else is showing any more.
                        if (key in homes) { showing.clear(); active.clear() }
                        showing.remove(key)
                        showing.add(key)
                        active.add(key)
                        front = e.packageName
                        frontScreen = key
                    }
                    // Since Android 10 an app in the other half of a split screen stays resumed; before, it was only paused.
                    UsageEvents.Event.ACTIVITY_STOPPED -> { showing.remove(key); active.remove(key) }
                    UsageEvents.Event.ACTIVITY_PAUSED -> { active.remove(key); if (Build.VERSION.SDK_INT < 29) showing.remove(key) }
                }
            }
        } catch (_: Exception) {
        }
        return front
    }

    /** Every app showing on the screen: the one in front, and in split screen the one beside it. */
    /**
     * The apps with a resumed screen. Two of them means split screen or a pop-up window. One app can show two
     * screens side by side by itself (Settings does on a tablet), so it is the apps that count, not the screens.
     */
    fun activeApps(): Set<String> =
        // A home screen is left out: it can stay resumed on record after an app has opened over it.
        if (Build.VERSION.SDK_INT >= 29) active.filter { it !in homes }.map { it.substringBefore('/') }.toSet() else emptySet()

    fun onScreen(): Set<String> = showing.map { it.substringBefore('/') }.toSet() + listOfNotNull(front)

    // ---- Apps

    private fun launchers(category: String) = try {
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
    } catch (_: Exception) {
        emptyList()
    }

    val dialer: String? get() = try { ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage } catch (_: Exception) { null }

    /** A call is ringing or going on. Needs no permission, unlike asking the phone service. */
    val inCall: Boolean
        get() = try {
            ctx.getSystemService(android.media.AudioManager::class.java).mode.let {
                it == android.media.AudioManager.MODE_RINGTONE || it == android.media.AudioManager.MODE_IN_CALL ||
                    it == android.media.AudioManager.MODE_IN_COMMUNICATION
            }
        } catch (_: Exception) { false }

    /** The apps that show a call. They are never switched off, so a call can always be answered. */
    fun callApps(): Set<String> = setOfNotNull(dialer, "com.android.server.telecom", "com.android.incallui")

    /** The apps a kid can open: everything with an icon on the home screen of a phone or a TV. */
    fun apps(): List<AppInfo> {
        val pm = ctx.packageManager
        val phone = dialer
        fun info(a: ApplicationInfo) =
            AppInfo(a.packageName, a.loadLabel(pm).toString(), a.flags and ApplicationInfo.FLAG_SYSTEM != 0, a.packageName == phone, guessGroup(a))
        val launcher = (launchers(Intent.CATEGORY_LAUNCHER) + launchers(Intent.CATEGORY_LEANBACK_LAUNCHER))
            .map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }.filter { it.packageName != self }
        // Apps we hid (Google Play and such, which Android won't suspend) drop out of the launcher query. We only ever
        // hide apps that were launchable, so add them back, or they'd vanish from the parents' list and the blocked set.
        val hidden = if (!owner) emptyList() else try {
            pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)
                .filter { it.packageName != self && launcher.none { l -> l.packageName == it.packageName } }
                .filter { try { dpm.isApplicationHidden(admin, it.packageName) } catch (_: Exception) { false } }
        } catch (_: Exception) {
            emptyList()
        }
        return (launcher + hidden).map(::info)
    }

    /** A first guess at where an app goes on the kid's home screen, from the category the app gives itself. */
    private fun guessGroup(a: ApplicationInfo): AppGroup {
        val p = a.packageName.lowercase()
        @Suppress("DEPRECATION")
        if (a.flags and ApplicationInfo.FLAG_IS_GAME != 0) return AppGroup.PLAY
        return when (a.category) {
            ApplicationInfo.CATEGORY_GAME -> AppGroup.PLAY
            ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_AUDIO -> AppGroup.WATCH
            ApplicationInfo.CATEGORY_IMAGE -> AppGroup.CREATE
            ApplicationInfo.CATEGORY_PRODUCTIVITY, ApplicationInfo.CATEGORY_NEWS, ApplicationInfo.CATEGORY_MAPS -> AppGroup.LEARN
            else -> when {
                listOf("youtube", "netflix", "video", "music", "disney").any { it in p } -> AppGroup.WATCH
                listOf("camera", "photo", "gallery", "paint", "draw", "sketch", "recorder").any { it in p } -> AppGroup.CREATE
                listOf("book", "learn", "school", "classroom", "khan", "duolingo", "calculator", "dictionary", "translate", "chrome", "browser").any { it in p } -> AppGroup.LEARN
                else -> AppGroup.PLAY
            }
        }
    }

    /** The Settings app of a phone or a TV. */
    fun settings(): Set<String> {
        val found = try {
            ctx.packageManager.queryIntentActivities(Intent(Settings.ACTION_SETTINGS), 0).map { it.activityInfo.packageName }
        } catch (_: Exception) {
            emptyList()
        }
        return (found + listOf("com.android.settings", "com.android.tv.settings")).toSet() - self
    }

    // ---- The family home screen

    private val homeFilter get() = IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT) }

    /** Whether Family Kids is the home screen, which shows the blocked apps greyed out. */
    // ---- Staying connected

    private val wifi get() = ctx.applicationContext.getSystemService(WifiManager::class.java)

    /** Switches Wi-Fi back on, which Android lets only a device owner do. */
    @Suppress("DEPRECATION")
    fun wifiOn() {
        if (!owner) return
        try { wifi?.isWifiEnabled = true } catch (_: Exception) {}
    }

    private var radiosHeld: Boolean? = null

    /** As device owner: airplane mode and the Wi-Fi switch are greyed out while the device must stay connected. */
    fun holdRadios(on: Boolean) {
        if (!owner || radiosHeld == on) return
        radiosHeld = on
        val rs = buildList {
            if (Build.VERSION.SDK_INT >= 28) add(UserManager.DISALLOW_AIRPLANE_MODE)
            if (Build.VERSION.SDK_INT >= 33) add(UserManager.DISALLOW_CHANGE_WIFI_STATE)
        }
        for (r in rs) try {
            if (on) dpm.addUserRestriction(admin, r) else dpm.clearUserRestriction(admin, r)
        } catch (_: Exception) {
        }
    }

    /** Whether Android lets this app run without battery limits. */
    val batteryFree: Boolean
        get() = ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true

    @android.annotation.SuppressLint("BatteryLife")
    fun batteryIntent() = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))

    /**
     * The phone maker's own list of apps it may stop in the background, where there is one. Honor and Huawei freeze
     * apps there even when Android's battery setting allows them, which also stops the rules.
     */
    fun makerLaunchIntent(): Intent? = listOf(
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity",
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    ).map { (p, c) -> Intent().setComponent(ComponentName(p, c)) }
        .firstOrNull { ctx.packageManager.resolveActivity(it, 0) != null }

    val isHome: Boolean
        get() = try {
            ctx.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName == self
        } catch (_: Exception) {
            false
        }

    /**
     * Asks Android to make Family Kids the home screen. From Android 10 that is a small system dialog, not Settings,
     * so it also works while Settings is blocked. Null where the device can't change its home screen.
     */
    fun homeIntent(): Intent? {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = ctx.getSystemService(RoleManager::class.java)
            return if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_HOME)) roles.createRequestRoleIntent(RoleManager.ROLE_HOME) else null
        }
        val i = Intent(Settings.ACTION_HOME_SETTINGS)
        return i.takeIf { it.resolveActivity(ctx.packageManager) != null }
    }

    /** Parts of the system that must keep working whatever the rules say. */
    fun essential(): Set<String> {
        val homes = launchers(Intent.CATEGORY_HOME).map { it.activityInfo.packageName }
        val keyboards = try {
            ctx.getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName }
        } catch (_: Exception) {
            emptyList()
        }
        return setOf(
            self, "android", "com.android.systemui", "com.android.packageinstaller", "com.google.android.packageinstaller",
            "com.android.permissioncontroller", "com.google.android.permissioncontroller", "com.android.intentresolver",
        ) + homes + keyboards - settings() // Settings has a stand-in home screen of its own, but it isn't one.
    }

    /** The app's icon as a small PNG, for the parents' app lists. */
    fun iconPng(pkg: String, px: Int = 96): ByteArray? = try {
        val d = ctx.packageManager.getApplicationIcon(pkg)
        val b = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, px, px)
        d.draw(android.graphics.Canvas(b))
        java.io.ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    } catch (_: Exception) {
        null
    }

    fun launchIntent(pkg: String): Intent? =
        ctx.packageManager.getLaunchIntentForPackage(pkg) ?: ctx.packageManager.getLeanbackLaunchIntentForPackage(pkg)

    fun label(pkg: String): String = try {
        ctx.packageManager.getApplicationInfo(pkg, 0).loadLabel(ctx.packageManager).toString()
    } catch (_: Exception) {
        pkg
    }

    // ---- Device owner only

    private var suspended: Set<String> = emptySet()
    private var suspendedKnown = false
    private var lockPackages: List<String>? = null
    private var restricted: Boolean? = null
    private val home = ComponentName(ctx, HomeActivity::class.java)

    private val restrictions = listOf(
        UserManager.DISALLOW_SAFE_BOOT, UserManager.DISALLOW_FACTORY_RESET, UserManager.DISALLOW_ADD_USER,
        UserManager.DISALLOW_CONFIG_DATE_TIME, UserManager.DISALLOW_APPS_CONTROL,
    )

    /** The ways around the rules that only a device owner can close: safe mode, a reset, another user, the clock. */
    fun restrict(on: Boolean) {
        if (!owner || restricted == on) return
        restricted = on
        for (r in restrictions) try {
            if (on) dpm.addUserRestriction(admin, r) else dpm.clearUserRestriction(admin, r)
        } catch (_: Exception) {
        }
        // As device owner the family home screen is set, and stays set, without asking.
        try {
            if (on) dpm.addPersistentPreferredActivity(admin, homeFilter, home) else dpm.clearPackagePersistentPreferredActivities(admin, self)
        } catch (_: Exception) {
        }
        // The microphone is only on while the kid holds the button to answer a parent.
        if (on) for (p in listOf("android.permission.POST_NOTIFICATIONS", "android.permission.BLUETOOTH_CONNECT", "android.permission.RECORD_AUDIO")) try {
            dpm.setPermissionGrantState(admin, self, p, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        } catch (_: Exception) {
        }
    }

    /** Makes exactly [blocked] unusable: most are suspended (greyed out); any Android refuses to suspend, the lock screen covers. */
    private var cannotSuspend = emptySet<String>()
    private var hidden = emptySet<String>()

    fun suspend(blocked: Set<String>) {
        if (!owner) return
        if (!suspendedKnown) {
            // After a restart, start from what is really suspended or hidden.
            val mine = apps().map { it.pkg }
            suspended = mine.filter { try { dpm.isPackageSuspended(admin, it) } catch (_: Exception) { false } }.toSet()
            hidden = mine.filter { try { dpm.isApplicationHidden(admin, it) } catch (_: Exception) { false } }.toSet()
            suspendedKnown = true
        }
        // Apps Android won't suspend (the dialer, for one) aren't tried again on every check.
        val want = blocked - cannotSuspend
        if (want != suspended) try {
            val free = (suspended - want).toTypedArray()
            if (free.isNotEmpty()) dpm.setPackagesSuspended(admin, free, false)
            val add = (want - suspended).toTypedArray()
            val failed = if (add.isNotEmpty()) dpm.setPackagesSuspended(admin, add, true).toSet() else emptySet()
            cannotSuspend = cannotSuspend + failed
            suspended = want - failed
        } catch (_: Exception) {
        }
        // Google Play refuses to suspend, and hiding it breaks games: to them a hidden Play isn't there, so their license
        // checks, data downloads and purchases fail. It stays installed, and the lock screen covers it whenever a blocked
        // Play comes to the front. Apps it installs are blocked until a parent allows them. Earlier versions hid it, so
        // whatever is still hidden is brought back.
        if (hidden.isNotEmpty()) try {
            hidden = hidden.filterNot { dpm.setApplicationHidden(admin, it, false) }.toSet()
        } catch (_: Exception) {
        }
    }

    /** The apps that may run while the device is pinned to the lock screen. */
    fun allowWhileLocked(packages: List<String>) {
        if (!owner || packages == lockPackages) return
        try {
            dpm.setLockTaskPackages(admin, (listOf(self) + packages).toTypedArray())
            if (Build.VERSION.SDK_INT >= 28) dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS)
            lockPackages = packages
        } catch (_: Exception) {
        }
    }

    /**
     * Sets up Chrome through the managed settings it takes from a device owner, or clears them for null or a rule
     * that is off. Returns whether it could: only a device owner can.
     */
    fun web(setup: dev.darkv.fedorafamily.model.WebSetup?): Boolean {
        if (!owner) return false
        val b = android.os.Bundle()
        val r = setup?.rule
        if (r != null && r.on) {
            b.putBoolean("ForceGoogleSafeSearch", r.safeSearch)
            b.putInt("ForceYouTubeRestrict", r.youtube.ordinal)
            // No incognito, and no DNS-over-HTTPS of Chrome's own that would go around a family's DNS filter.
            b.putInt("IncognitoModeAvailability", 1)
            b.putString("DnsOverHttpsMode", "off")
            val only = r.sites == dev.darkv.fedorafamily.model.SiteMode.ONLY_ALLOWED
            b.putStringArray("URLBlocklist", (setup.blocked + if (only) listOf("*") else emptyList()).toTypedArray())
            b.putStringArray("URLAllowlist", setup.allowed.toTypedArray())
        }
        return try {
            for (pkg in CHROMES) dpm.setApplicationRestrictions(admin, pkg, b)
            true
        } catch (_: Exception) { false }
    }

    /**
     * Keeps the DNS filter on, or lets it go: as device owner, Android keeps it always on and the kid can't turn it
     * off, change VPNs, or set a Private DNS of their own that would go around it. Returns whether the filter can run.
     */
    fun filter(on: Boolean): Boolean {
        if (owner) try {
            dpm.setAlwaysOnVpnPackage(admin, if (on) self else null, false)
            for (r in listOf(UserManager.DISALLOW_CONFIG_VPN, UserManager.DISALLOW_CONFIG_PRIVATE_DNS))
                if (on) dpm.addUserRestriction(admin, r) else dpm.clearUserRestriction(admin, r)
            // A Private DNS name of the kid's would send lookups around the filter.
            if (on) dpm.setGlobalPrivateDnsModeOpportunistic(admin)
        } catch (_: Exception) {
        }
        if (on) FilterVpn.start(ctx) else FilterVpn.stop(ctx)
        return on && owner
    }

    /** Gives the device back: nothing suspended, nothing restricted. */
    fun release() {
        // Whatever an earlier run of the app suspended is no longer remembered, so free every app.
        if (owner) try {
            dpm.setPackagesSuspended(admin, apps().map { it.pkg }.toTypedArray(), false)
        } catch (_: Exception) {
        }
        suspended = emptySet()
        restrict(false)
        allowWhileLocked(emptyList())
        web(null)
        filter(false)
        if (!owner) try { dpm.removeActiveAdmin(admin) } catch (_: Exception) {}
    }

    /** Stops being device owner, after which the app can be uninstalled like any other. */
    fun giveUpOwner() {
        release()
        @Suppress("DEPRECATION")
        try { dpm.clearDeviceOwnerApp(self) } catch (_: Exception) {}
        try { dpm.removeActiveAdmin(admin) } catch (_: Exception) {}
    }
}

/** Chrome, and its Beta, Dev and Canary builds, which take the same managed settings. */
val CHROMES = listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")
