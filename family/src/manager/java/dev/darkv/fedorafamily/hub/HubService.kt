package dev.darkv.fedorafamily.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import dev.darkv.fedorafamily.R
import dev.darkv.fedorafamily.manage.Controller
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.net.Conn
import dev.darkv.fedorafamily.net.DEFAULT_PORT
import dev.darkv.fedorafamily.net.newId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Whether this phone started the family (its admin) or joined it (the other parent). Picked on the first screen and
 * kept, since one app serves both.
 */
object Roles {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("family_role", Context.MODE_PRIVATE)

    fun get(ctx: Context): HubRole? {
        val p = prefs(ctx)
        // Until 0.10 there was a Family Admin app, with this app's id: a family already kept here is the admin's.
        if (!p.getBoolean("checked", false)) {
            val had = File(ctx.filesDir, "oplog.json").exists() || File(ctx.filesDir, "family.json").exists()
            p.edit().putBoolean("checked", true).apply { if (had) putString("role", HubRole.ADMIN.name) }.commit()
        }
        return p.getString("role", null)?.let { r -> HubRole.entries.firstOrNull { it.name == r } }
    }

    fun set(ctx: Context, role: HubRole?) {
        prefs(ctx).edit().putBoolean("checked", true).apply { if (role == null) remove("role") else putString("role", role.name) }.commit()
    }
}

/** The one hub of this app, shared by the service that keeps it running and the screens. */
object Hubs {
    @Volatile private var hub: PhoneHub? = null

    /** The hub, once this phone has started or joined a family; null before. */
    fun find(ctx: Context): PhoneHub? = hub ?: synchronized(this) {
        hub ?: Roles.get(ctx)?.let { role ->
            val app = ctx.applicationContext
            PhoneHub(app, adminApp = role == HubRole.ADMIN) { title, text -> attention(app, title, text) }.also { hub = it }
        }
    }

    fun get(ctx: Context): PhoneHub = find(ctx) ?: error("No family role picked yet")

    fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: Intent(), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun attention(ctx: Context, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("requests", "Requests from kids", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(
            title.hashCode(),
            Notification.Builder(ctx, "requests").setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
                .setContentText(text).setContentIntent(openApp(ctx)).setAutoCancel(true).build(),
        )
    }
}

/** Keeps the hub running while the app isn't open, so kids' devices and the other parent's can always reach it. */
class HubService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("hub", "Family hub", NotificationManager.IMPORTANCE_MIN))
        val n = notice(false)
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
        val hub = Hubs.find(this) ?: run { stopSelf(); return START_NOT_STICKY }
        hub.start()
        // With the home hub connected, kids' devices go through it; the notice says so instead of calling this phone the hub.
        if (homing == null) homing = scope.launch {
            hub.home.conn.collect { nm.notify(1, notice(it is Conn.Online)) }
        }
        // A new Family Parents installs by itself once Android allows that without a tap.
        if (watching == null) watching = scope.launch { hub.kidsRelease.collect { SelfUpdate.maybeAuto(this@HubService, it) } }
        // Registers with the push app, or drops the registration, as the admin's choice for notifications away from home says.
        if (pushing == null) pushing = scope.launch { hub.family.collect { if (it != null) UnifiedPush.sync(this@HubService, hub) } }
        return START_STICKY
    }

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var watching: kotlinx.coroutines.Job? = null
    private var pushing: kotlinx.coroutines.Job? = null
    private var homing: kotlinx.coroutines.Job? = null

    private fun notice(homeHub: Boolean): Notification = Notification.Builder(this, "hub").setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(if (homeHub) "Connected through the home hub" else "Family hub is on")
        .setContentText(if (homeHub) "This phone takes over if the home hub is out of reach." else "Kids' devices and the other parent's connect to this device.")
        .setContentIntent(Hubs.openApp(this)).setOngoing(true).build()

    override fun onDestroy() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, HubService::class.java)) } catch (_: Exception) {}
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val hub = Hubs.find(ctx) ?: return
        if (hub.family.value?.name.orEmpty().isNotEmpty() || hub.peer.joined) HubService.start(ctx)
    }
}

/** The screens' side of the hub on this device, in both the admin's and the other parent's app. */
class HubController(private val ctx: Context) : Controller {
    val hub = Hubs.get(ctx)
    override val family: StateFlow<Family?> = hub.family
    override val admin get() = hub.isAdmin
    override val link = MutableStateFlow("")
    override val note = MutableStateFlow("")
    override val icons: StateFlow<Map<String, String>> = hub.icons

    override fun send(m: Mutation) = hub.mutate(m)
    override val homeConn = hub.home.conn
    override fun pairHome(address: String, code: String) = hub.pairHome(address, code)
    override val kidsRelease = hub.kidsRelease
    override val pushNote: StateFlow<String> = UnifiedPush.status

    override fun installApk(kid: String, uri: Uri, label: String) {
        note.value = "Preparing $label…"
        Thread {
            val id = newId()
            val part = File(hub.apks, "$id.part")
            try {
                ctx.contentResolver.openInputStream(uri)!!.use { input -> part.outputStream().use { input.copyTo(it) } }
                part.renameTo(File(hub.apks, "$id.apk"))
                hub.mutate(Mutation.Install(kid, label, fileId = id))
                note.value = ""
            } catch (e: Exception) {
                part.delete()
                note.value = "Couldn't read that file"
            }
        }.start()
    }

    /**
     * "Home hub connected · Sam's device is connected", or, while the home hub is out of reach, this device's own hub
     * address for typing into other devices. For the header.
     */
    fun refreshLink() {
        val f = hub.family.value
        val other = if (hub.isAdmin) f?.parents?.firstOrNull() else null
        val otherName = other?.name ?: if (!hub.isAdmin) f?.admin?.ifBlank { null } else null
        val otherOnline = if (hub.isAdmin) other?.online == true else f?.adminId?.let { hub.isConnected(it) } == true
        val h = f?.home
        val here = when {
            h != null && h.online && (hub.home.conn.value as? Conn.Online)?.via == "Internet" -> "Home hub connected over the internet"
            h != null && h.online -> "Home hub connected"
            else -> {
                val a = hub.addresses()
                val port = hub.port.value.takeIf { it > 0 } ?: DEFAULT_PORT
                val mine = if (a.isEmpty()) "Not on a network. Bluetooth only." else "This device is the hub: " + a.joinToString(" or ") { "$it:$port" }
                if (h != null) "Home hub out of reach · $mine" else mine
            }
        }
        link.value = here + when {
            otherName == null -> ""
            otherOnline -> " · $otherName's device is connected"
            else -> " · $otherName's device is out of reach"
        }
    }
}
