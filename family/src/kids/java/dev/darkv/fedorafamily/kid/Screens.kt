package dev.darkv.fedorafamily.kid

import androidx.compose.runtime.produceState


import androidx.compose.ui.unit.LayoutDirection

import androidx.compose.ui.platform.LocalLayoutDirection

import androidx.compose.runtime.CompositionLocalProvider

import android.Manifest
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import dev.darkv.fedorafamily.R
import dev.darkv.fedorafamily.model.dayUsed
import dev.darkv.fedorafamily.model.ActiveRoutine
import dev.darkv.fedorafamily.model.kidDay
import dev.darkv.fedorafamily.model.AppMode
import dev.darkv.fedorafamily.model.KidPolicy
import dev.darkv.fedorafamily.model.Reason
import dev.darkv.fedorafamily.model.Verdict
import dev.darkv.fedorafamily.model.dayIndex
import dev.darkv.fedorafamily.model.minutesText
import dev.darkv.fedorafamily.net.Conn
import dev.darkv.fedorafamily.net.cleanCode
import dev.darkv.fedorafamily.net.releaseCode
import dev.darkv.fedorafamily.net.GROWN_UP_MIN
import dev.darkv.fedorafamily.ui.hoursText
import dev.darkv.fedorafamily.ui.Dim
import dev.darkv.fedorafamily.ui.FamilyTheme
import dev.darkv.fedorafamily.ui.HubAddress
import dev.darkv.fedorafamily.ui.Orange
import dev.darkv.fedorafamily.ui.Panel
import dev.darkv.fedorafamily.ui.SectionTitle
import dev.darkv.fedorafamily.ui.Warn
import dev.darkv.fedorafamily.ui.clock
import dev.darkv.fedorafamily.ui.connText
import dev.darkv.fedorafamily.ui.duration
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

/** Keeps the engine running whether or not the app is open. */
class KidService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("rules", "Family rules", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(this, "rules").setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Family rules are on").setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
        Engine.get(this).start()
        return START_STICKY
    }

    companion object {
        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, KidService::class.java)) } catch (_: Exception) {}
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) = KidService.start(ctx)
}

private fun why(v: Verdict) = when (v.reason) {
    Reason.PARENT -> tx("A parent locked this device", "أوقف أحد الوالدين هذا الجهاز")
    Reason.LIMIT -> tx("Today's screen time is used up", "انتهى وقت الشاشة لهذا اليوم")
    Reason.SCHEDULE -> tx("It's outside this device's hours", "هذا خارج ساعات الجهاز")
    Reason.NO_TIME_TODAY -> tx("No screen time today", "لا وقت شاشة اليوم")
    Reason.BREAK -> tx("Time for a break. Stretch, play, have a drink: it opens again by itself.", "وقت الاستراحة. تحرّك والعب واشرب ماءً، وسيُفتح الجهاز وحده.")
    Reason.OFFLINE -> tx(
        "This device hasn't been in touch with your family for a while. Connect it to your home Wi-Fi: swipe down from the top, turn airplane mode off and Wi-Fi on. It opens again once it's back in touch.",
        "لم يتصل هذا الجهاز بعائلتك منذ فترة. وصّله بشبكة الواي فاي في البيت: اسحب من أعلى الشاشة، أطفئ وضع الطيران وشغّل الواي فاي. يُفتح الجهاز عندما يعود الاتصال.",
    )
    Reason.OPEN -> ""
}

/** The routine on, as the kid sees it: "🏫 School rules", or "🤒 Sick day until 14:00" for a window. */
fun routineText(a: ActiveRoutine?): String? {
    a ?: return null
    if (a.plan.whole) return tx("${a.routine.title} rules", "${a.routine.title}: قواعد اليوم")
    val t = java.time.Instant.ofEpochMilli(a.until).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
        .format(java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT))
    return tx("${a.routine.title} until $t", "${a.routine.title} حتى $t")
}

private fun opensAt(v: Verdict): String = v.unlockAt?.let { backText(it) }.orEmpty()


/** Pinned so nothing else can be opened; but not when offline, so the kid can still pull down the quick settings to reconnect. */
private fun pinnable(v: Verdict) = v.locked && v.reason != Reason.OFFLINE

/** Covers the screen while the device is locked, or names the app that isn't allowed. */
class LockActivity : ComponentActivity() {
    private lateinit var engine: Engine

    private fun pin(on: Boolean) {
        if (!engine.device.owner) return
        val pinned = getSystemService(ActivityManager::class.java).lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
        try {
            if (on && !pinned) startLockTask() else if (!on && pinned) stopLockTask()
        } catch (_: Exception) {
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        engine = Engine.get(this)
        // Not tied to being on screen: the device may open while an always-allowed app is in front of this.
        lifecycleScope.launch {
            engine.verdict.collect {
                pin(pinnable(it))
                if (!it.locked && engine.blockedApp.value.isEmpty()) finish()
            }
        }
        setContent {
            FamilyTheme(Orange) { KidDirection {
                val v by engine.verdict.collectAsStateWithLifecycle()
                val app by engine.blockedApp.collectAsStateWithLifecycle()
                val pkg by engine.blockedPkg.collectAsStateWithLifecycle()
                val data by engine.data.collectAsStateWithLifecycle()
                BackHandler(v.locked) {}
                LaunchedEffect(v.locked, app) {
                    pin(pinnable(v))
                    if (!v.locked && app.isEmpty()) finish()
                }
                // Pinning only works once the activity is in front.
                LifecycleResumeEffect(v.locked) { pin(pinnable(v)); onPauseOrDispose {} }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.widthIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (v.locked) Locked(v, data.policy) else Blocked(app, pkg, data.policy)
                        }
                    }
                }
            } }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Locked(v: Verdict, policy: KidPolicy?) {
        // Once every half minute, for the countdown.
        val tick by produceState(0) { while (true) { kotlinx.coroutines.delay(30_000); value++ } }
        val answer by engine.answer.collectAsStateWithLifecycle()
        Text(when (v.reason) { Reason.OFFLINE -> "📶"; Reason.BREAK -> "☕"; else -> "🌙" }, fontSize = 56.sp)
        Text(tx("Time for a break", "وقت الاستراحة"), fontSize = 32.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(why(v), fontSize = 18.sp, textAlign = TextAlign.Center)
        val on by engine.routine.collectAsStateWithLifecycle()
        routineText(on)?.let { Text(it, fontSize = 16.sp, textAlign = TextAlign.Center) }
        v.unlockAt?.let { Text(backText(it, tick), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center) }
        answer?.takeIf { KidClock.now() - it.at < 15 * 60_000L }?.let { Text(it.text, fontSize = 18.sp, textAlign = TextAlign.Center) }
        val always = policy?.rules.orEmpty().filter { it.value.mode == AppMode.ALWAYS }.keys
            .mapNotNull { p -> engine.device.launchIntent(p)?.let { engine.device.label(p) to it } }.sortedBy { it.first }
        if (always.isNotEmpty()) Panel {
            Text(tx("You can still use", "لا يزال بإمكانك استخدام"), fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, intent) in always) OutlinedButton({ try { startActivity(intent) } catch (_: Exception) {} }) { Text(label) }
            }
        }
        if (policy?.guest != true && v.reason != Reason.OFFLINE) Panel { AskTime(engine, policy) }
        if (policy != null && policy.chores.isNotEmpty() && v.reason != Reason.OFFLINE) Panel {
            Text(tx("⭐ Earn time", "⭐ اربح وقتًا"), fontWeight = FontWeight.SemiBold)
            EarnList(engine, policy)
        }
        if (policy != null) EmergencyCode(engine)
    }

    /** One app that can't be opened: says which of the reasons it is, and what the kid can do about it. */
    @Composable
    private fun Blocked(app: String, pkg: String, policy: KidPolicy?) {
        val home = {
            engine.blockedApp.value = ""
            engine.blockedPkg.value = ""
            try { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            finish()
        }
        if (app.startsWith("Installing")) {
            Text("🔧", fontSize = 56.sp)
            Text(tx("Installing apps is for your parents", "تثبيت التطبيقات لوالديك"), fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Dim(tx("They can install or remove apps from their device, and you confirm it here.", "يمكنهم تثبيت التطبيقات أو حذفها من أجهزتهم، وتؤكد أنت هنا."), align = TextAlign.Center)
            Button(home) { Text(tx("OK", "حسنًا")) }
            return
        }
        val why = remember(pkg) { if (pkg.isEmpty()) AppWhy.NOT_ALLOWED else engine.why(pkg) }
        val learnLeft by engine.learnLeft.collectAsStateWithLifecycle()
        var asked by remember { mutableStateOf(policy?.wishes?.any { it.pkg == pkg && pkg.isNotEmpty() } == true) }
        var note by remember { mutableStateOf("") }
        val (emoji, title, text) = when (why) {
            AppWhy.DONE_TODAY -> Triple("💤", tx("$app is done for today", "انتهى وقت $app لليوم"), tx("Its time comes back tomorrow.", "يعود وقته غدًا."))
            AppWhy.LEARN_FIRST -> Triple("📚", tx("$app opens after learning", "$app يُفتح بعد التعلّم"), tx("Learn ${kidDuration(learnLeft)} more in a Learn app, and Play and Watch open.", "تعلّم ${kidDuration(learnLeft)} أخرى في تطبيق تعلّم، فيُفتح اللعب والمشاهدة."))
            AppWhy.WAITING -> Triple("👀", tx("$app is waiting for a parent", "$app بانتظار أحد الوالدين"), tx("Your parents were told you installed it. They decide whether you can use it.", "أُخبر والداك أنك ثبّته. هم يقررون إن كان بإمكانك استخدامه."))
            else -> Triple("🔒", tx("$app isn't allowed yet", "$app غير مسموح بعد"), tx("Ask a parent and they can allow it from their phone.", "اطلب من أحد والديك ويمكنه السماح به من هاتفه."))
        }
        Text(emoji, fontSize = 56.sp)
        Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Dim(text, align = TextAlign.Center)
        // A guest can't ask in the kid's name.
        if (why == AppWhy.NOT_ALLOWED && pkg.isNotEmpty() && policy?.guest != true) {
            if (asked) Text(tx("👀 You asked. Waiting for a parent.", "👀 طلبت. ننتظر أحد الوالدين."), color = MaterialTheme.colorScheme.primary)
            else FilledTonalButton({
                if (engine.askApp(app, pkg)) asked = true
                else note = tx("Your parents can't be reached right now.", "لا يمكن الوصول إلى والديك الآن.")
            }) { Text(tx("Ask a parent", "اطلب من والديك")) }
        }
        if (why == AppWhy.DONE_TODAY && policy?.guest != true) Panel { AskTime(engine, policy) }
        if (note.isNotEmpty()) Dim(note, align = TextAlign.Center)
        Button(home) { Text(tx("OK", "حسنًا")) }
    }
}

class MainActivity : ComponentActivity() {
    /** Android only shows the home screen dialog to an app that waits for its answer. */
    private val askHome = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val engine = Engine.get(this)
        val ask = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            KidService.start(this)
            engine.client.poke()
        }
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (savedInstanceState == null && wanted.isNotEmpty()) ask.launch(wanted.toTypedArray()) else KidService.start(this)

        setContent {
            FamilyTheme(Orange) {
                val config by engine.client.config.collectAsStateWithLifecycle()
                val conn by engine.client.conn.collectAsStateWithLifecycle()
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                        Column(
                            Modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (config.state == "joined") Joined(engine, conn) else Setup(engine, conn, config.state == "pending")
                        }
                    }
                }
            }
        }
    }

    private fun open(action: String, withPackage: Boolean) {
        val i = Intent(action)
        if (withPackage) i.data = Uri.parse("package:$packageName")
        try { startActivity(i) } catch (_: Exception) { try { startActivity(Intent(action)) } catch (_: Exception) {} }
    }

    @Composable
    private fun Setup(engine: Engine, conn: Conn, pending: Boolean) {
        var name by remember { mutableStateOf(engine.client.config.value.name) }
        var check by remember { mutableStateOf(0) }
        LifecycleResumeEffect(Unit) { check++; onPauseOrDispose {} }
        val d = engine.device
        val usage = remember(check) { d.usageAccess }
        val owner = remember(check) { d.owner }
        val overlay = remember(check) { d.overlay }
        val guarded = remember(check) { d.guarded }
        val installs = remember(check) { owner || packageManager.canRequestPackageInstalls() }
        val ready = usage && (owner || (overlay && guarded && installs))
        val home = remember(check) { d.isHome }
        val homeIntent = remember { d.homeIntent() }

        Text("Family Kids", Modifier.padding(top = 20.dp), fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Dim("A parent sets this device up: allow the items below, then ask to join. Once the admin or a parent approves, they decide which apps this device can use and for how long.")

        SectionTitle("1 · Allow these on this device")
        Panel {
            Step(usage, "Usage access", "Needed to count screen time and to know which app is open.") {
                open(Settings.ACTION_USAGE_ACCESS_SETTINGS, false)
            }
            if (owner) Step(true, "Device owner", "Apps are blocked by the system, installs are silent, and the rules can't be switched off on the device.", null)
            else {
                Step(overlay, "Display over other apps", "Needed to put the lock screen in front of apps that aren't allowed.") {
                    open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
                }
                Step(guarded, "Protect from removal", "Stops this app from being uninstalled, and switches the screen off when the device locks.") {
                    try { startActivity(d.guardIntent()) } catch (_: Exception) {}
                }
                Step(installs, "Install apps", "Lets a parent send apps to this device. Someone still confirms each one here.") {
                    open(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, true)
                }
                KeepRunning(d, check)
                if (homeIntent != null) Step(home, "Family home screen (recommended)", "Shows the apps on this device and greys out the ones that are blocked.") {
                    try { askHome.launch(homeIntent) } catch (_: Exception) {}
                }
                if (!ready) {
                    Dim("If Android says a setting is restricted, open this app's info page, tap the three dots at the top and choose \"Allow restricted settings\". Then come back and try again.")
                    TextButton({ open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true) }) { Text("Open the app's info page") }
                }
            }
        }

        SectionTitle("2 · Join the family")
        Panel {
            if (pending && conn is Conn.Waiting) {
                Text("Waiting for approval", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Dim("Family Parents shows a request from this device. Approve it there if it shows this code:")
                Text(conn.code.chunked(3).joinToString(" "), fontFamily = FontFamily.Monospace, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                TextButton({ engine.client.reset() }) { Text("Cancel the request") }
            } else {
                OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text("Kid's name") }, singleLine = true)
                Button({ engine.client.askToJoin(name.trim()) }, enabled = name.isNotBlank() && ready && conn !is Conn.Searching) { Text("Ask to join") }
                val text = connText(conn)
                if (text.isNotEmpty()) Text(text, color = if (conn is Conn.Failed) Warn else MaterialTheme.colorScheme.primary)
            }
        }
        HubAddress(engine.client)
        if (owner) TextButton({ d.giveUpOwner(); check++ }) { Text("Stop being device owner, so the app can be uninstalled") }
    }

    /**
     * Battery settings that stop Family Kids. Android's can be checked; Honor's and Huawei's App launch can't, so its
     * step stays with a button to open it.
     */
    @Composable
    private fun KeepRunning(d: Device, check: Any) {
        val watching = remember(check) { d.watching }
        Step(watching, "Watch apps (accessibility)", "Tells Family Kids at once which app is opened, and keeps the device from freezing it. Open Installed apps or Downloaded apps, pick Family Kids and turn it on.") {
            open(Settings.ACTION_ACCESSIBILITY_SETTINGS, false)
        }
        val free = remember(check) { d.batteryFree }
        val maker = remember { d.makerLaunchIntent() }
        Step(free, "Keep running", "Lets this app keep the rules and stay in touch with your parents' phones while the screen is off.") {
            try { startActivity(d.batteryIntent()) } catch (_: Exception) { open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, false) }
        }
        if (maker != null) Step(false, "App launch", "This device can freeze apps by itself, and then the rules stop too. Find Family Kids, turn off Manage automatically, and turn on all three switches.") {
            try { startActivity(maker) } catch (_: Exception) {}
        }
    }

    @Composable
    private fun Step(done: Boolean, title: String, text: String, fix: (() -> Unit)?) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text((if (done) "✓ " else "○ ") + title, fontWeight = FontWeight.SemiBold, color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                Dim(text)
            }
            if (!done && fix != null) FilledTonalButton(fix) { Text("Allow") }
        }
    }

    /**
     * The kid's own page: time left and asking for more, tasks to earn time, apps with their own time. What only a
     * grown-up needs (connection details, permissions, leaving the family) is folded away under For grown-ups.
     */
    @Composable
    private fun Joined(engine: Engine, conn: Conn) = KidDirection {
        val data by engine.data.collectAsStateWithLifecycle()
        val v by engine.verdict.collectAsStateWithLifecycle()
        val beat by engine.beat.collectAsStateWithLifecycle()
        val answer by engine.answer.collectAsStateWithLifecycle()
        var leaving by remember { mutableStateOf(false) }
        // For grown-ups opens only with a code from Family Parents, and closes again by itself after a few minutes.
        val grownUntil by engine.grownUpUntil.collectAsStateWithLifecycle()
        var asking by remember { mutableStateOf(false) }
        LaunchedEffect(grownUntil) {
            if (grownUntil > 0) {
                kotlinx.coroutines.delay((grownUntil - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0))
                engine.grownUpUntil.value = 0
            }
        }
        val grownUps = grownUntil > 0
        // The rules as they are now, with the calendar's routine on.
        val policy = engine.current ?: data.policy
        val on by engine.routine.collectAsStateWithLifecycle()
        val today = KidClock.today()
        val d = engine.device
        val trouble = remember(beat) { !d.watching || !d.batteryFree || !d.usageAccess }

        Text(tx("Hi", "مرحبًا") + " ${if (policy?.guest == true) tx("guest", "ضيفنا") else policy?.name ?: engine.client.config.value.name}", Modifier.padding(top = 20.dp), fontSize = 30.sp, fontWeight = FontWeight.Bold)
        // A dot, not a technical message: the details are for grown-ups.
        Dim(
            if (conn is Conn.Online) tx("🟢 Connected to your family", "🟢 متصل بعائلتك")
            else tx("⚪ Not connected right now. Your rules still work.", "⚪ غير متصل الآن. قواعدك ما زالت تعمل."),
        )
        if (policy == null) { Dim(tx("Waiting for your rules to arrive.", "ننتظر وصول قواعدك.")) }
        else {
            // The day the rules go by: still yesterday while its hours run past midnight.
            val kday = kidDay(policy.days, KidClock.now()).date
            val rule = policy.days[dayIndex(kday)]
            val used = if (data.day.day == kday.toString()) dayUsed(policy, data.day) else 0
            answer?.takeIf { KidClock.now() - it.at < 15 * 60_000L }?.let { Panel { Text(it.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) } }
            Panel {
                routineText(on)?.let { Text(it, fontWeight = FontWeight.SemiBold) }
                if (v.locked) {
                    Text(why(v), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    opensAt(v).let { if (it.isNotEmpty()) Dim(it) }
                    EmergencyCode(engine)
                } else {
                    if (engine.codeRunning()) Text(tx("🆘 Opened with an emergency code", "🆘 فُتح برمز طوارئ"), fontWeight = FontWeight.SemiBold)
                    Text(if (v.leftSec >= 0) tx("${kidDuration(v.leftSec)} left", "باقي ${kidDuration(v.leftSec)}") else tx("Open", "مفتوح"), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                }
                Dim(
                    tx("Used ${kidDuration(used)} today", "استخدمت ${kidDuration(used)} اليوم") +
                        (if (rule.limitMin >= 0) tx(" of ${kidMinutes(rule.limitMin + data.day.bonusMin)}", " من ${kidMinutes(rule.limitMin + data.day.bonusMin)}") else "") +
                        tx(" · open ${hoursText(rule.open, rule.close)}", " · مفتوح ${hoursText(rule.open, rule.close, "اليوم التالي")}"),
                )
                if (data.streak >= 2 && !policy.guest) Text(tx("🔥 ${data.streak} days in a row without running out of time", "🔥 ${data.streak} أيام متتالية دون نفاد الوقت"))
                if (!policy.guest && v.reason != Reason.OFFLINE) AskTime(engine, policy)
            }
            if (policy.chores.isNotEmpty()) {
                SectionTitle(tx("⭐ Earn time", "⭐ اربح وقتًا"))
                Panel { EarnList(engine, policy) }
            }
            if (policy.learnFirst > 0) Panel {
                val left by engine.learnLeft.collectAsStateWithLifecycle()
                Text(
                    if (left > 0) tx("📚 Learn ${kidDuration(left)} more to open Play and Watch", "📚 تعلّم ${kidDuration(left)} أخرى لتفتح اللعب والمشاهدة")
                    else tx("📚 Learning done for today. Play and Watch are open!", "📚 أنهيت التعلّم لليوم. اللعب والمشاهدة مفتوحان!"),
                    fontWeight = FontWeight.SemiBold,
                )
            }
            val limited = remember(policy, beat) {
                policy.rules.filter { it.value.mode == AppMode.ALLOWED && it.value.limitMin >= 0 }
                    .filter { d.launchIntent(it.key) != null }.map { d.label(it.key) to it }.sortedBy { it.first }
            }
            if (limited.isNotEmpty()) {
                SectionTitle(tx("Apps with their own time", "تطبيقات لها وقتها الخاص"))
                Panel {
                    for ((label, e) in limited) Row {
                        Text(label, Modifier.weight(1f))
                        Dim(tx("${kidDuration(engine.appLeft(e.key))} left", "باقي ${kidDuration(engine.appLeft(e.key))}"))
                    }
                }
            }
        }
        if (trouble && !grownUps) Panel {
            Text(tx("🔧 Something needs a grown-up", "🔧 هناك شيء يحتاج شخصًا بالغًا"), fontWeight = FontWeight.SemiBold)
            TextButton({ asking = true }) { Text(tx("Show a grown-up", "أرِه لشخص بالغ")) }
        }
        TextButton({ if (grownUps) engine.grownUpUntil.value = 0 else asking = true }) { Text(if (grownUps) tx("Hide grown-up settings", "إخفاء إعدادات الكبار") else tx("For grown-ups", "للكبار")) }
        if (grownUps) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Dim(connText(conn, "your parents' device"))
                val home = remember(beat) { d.isHome }
                val homeIntent = remember { d.homeIntent()?.takeIf { Build.VERSION.SDK_INT >= 29 } }
                if (!home && homeIntent != null) Panel {
                    Text("Family home screen", fontWeight = FontWeight.SemiBold)
                    Dim("Shows the kid's apps and greys out the ones that are blocked right now.")
                    FilledTonalButton({ try { askHome.launch(homeIntent) } catch (_: Exception) {} }) { Text("Use it") }
                }
                Panel { KeepRunning(d, beat) }
                if (!d.usageAccess) Panel { Text("Usage access was switched off. Switch it back on in Settings.", color = Warn) }
                HubAddress(engine.client)
                TextButton({ leaving = true }) { Text("Leave family") }
            }
        }

        if (asking) CodeDialog(
            "For grown-ups",
            "Open ${policy?.name ?: "the kid"}'s page in Family Parents, then Settings, and tap Grown-up code. Type the code here: it opens these settings for $GROWN_UP_MIN minutes.",
            "Open", engine::useGrownUpCode, { asking = false },
        )

        if (leaving) {
            var code by remember { mutableStateOf("") }
            var wrong by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { leaving = false },
                title = { Text("Leave family") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Normally the admin removes this device in Family Parents. If that device is gone, type the release code a parent has for this device.")
                        OutlinedTextField(code, { code = cleanCode(it).take(8); wrong = false }, label = { Text("Release code") }, singleLine = true, isError = wrong)
                    }
                },
                confirmButton = {
                    TextButton({
                        if (code == releaseCode(engine.client.config.value.secret)) { engine.leave(); leaving = false } else wrong = true
                    }, enabled = code.length == 8) { Text("Leave") }
                },
                dismissButton = { TextButton({ leaving = false }) { Text("Cancel") } },
            )
        }
    }
}
