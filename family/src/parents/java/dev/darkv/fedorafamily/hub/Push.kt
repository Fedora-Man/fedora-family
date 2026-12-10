package dev.darkv.fedorafamily.hub

import android.app.BroadcastOptions
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import dev.darkv.fedorafamily.model.Alerts
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.model.Push
import dev.darkv.fedorafamily.net.newPushKeys
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/**
 * Family Parents as a UnifiedPush app (the connector side of https://unifiedpush.org/developers/spec/android/), by
 * hand. While the admin has picked [Alerts.PUSH], this phone registers with the push app on it, such as ntfy, and puts
 * the endpoint and its keys in the family. Away from home the phone then doesn't keep its own connection to the home
 * hub: the home hub posts a wake-up to the endpoint, the push app passes it on here, and the phone connects for a
 * minute or so and shows the kid's request as its own notification. Without a push app it keeps its own connection.
 */
object UnifiedPush {
    private const val REGISTER = "org.unifiedpush.android.distributor.REGISTER"
    private const val UNREGISTER = "org.unifiedpush.android.distributor.UNREGISTER"
    private const val ACK = "org.unifiedpush.android.distributor.MESSAGE_ACK"
    const val NEW_ENDPOINT = "org.unifiedpush.android.connector.NEW_ENDPOINT"
    const val MESSAGE = "org.unifiedpush.android.connector.MESSAGE"
    const val FAILED = "org.unifiedpush.android.connector.REGISTRATION_FAILED"
    const val UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED"
    const val TEMP_UNAVAILABLE = "org.unifiedpush.android.connector.TEMP_UNAVAILABLE"
    private const val NTFY = "io.heckel.ntfy"

    /** What this phone does about notifications away from home, in a few words, for the home hub panel; "" when nothing to say. */
    val status = MutableStateFlow("")

    /** Registered once since the app started: the push app answers with the endpoint, the same one or a new one. */
    @Volatile private var refreshed = false

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("unifiedpush", Context.MODE_PRIVATE)

    /** The push apps on this phone, ntfy first. */
    fun distributors(ctx: Context): List<String> =
        ctx.packageManager.queryBroadcastReceivers(Intent(REGISTER), 0)
            .map { it.activityInfo.packageName }.filter { it != ctx.packageName }.distinct()
            .sortedBy { if (it == NTFY) 0 else 1 }

    private fun label(ctx: Context, pkg: String) = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    /** Sends [intent] to the push app [pkg], so that it knows the sender is this app. */
    private fun send(ctx: Context, pkg: String, intent: Intent) {
        intent.setPackage(pkg)
            .putExtra("pi", PendingIntent.getBroadcast(ctx, 0, Intent("org.unifiedpush.dummy_app"), PendingIntent.FLAG_IMMUTABLE))
            .putExtra("application", ctx.packageName)
        if (Build.VERSION.SDK_INT >= 34) ctx.sendBroadcast(intent, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
        else ctx.sendBroadcast(intent)
    }

    /**
     * Brings this phone's registration in line with the family: registers while the admin wants wake-ups and a push
     * app is here, drops it otherwise. Called whenever the family changes and when the app opens. Cheap when nothing changes.
     */
    @Synchronized
    fun sync(ctx: Context, hub: PhoneHub) {
        val f = hub.family.value ?: return
        val self = hub.selfId
        if (self.isEmpty()) return
        val p = prefs(ctx)
        val token = p.getString("token", "").orEmpty()
        val dist = p.getString("distributor", "").orEmpty()
        val want = f.alerts == Alerts.PUSH && f.home?.url.orEmpty().isNotEmpty()
        val mine = f.push[self]
        if (!want) {
            if (token.isNotEmpty()) {
                try { send(ctx, dist, Intent(UNREGISTER).putExtra("token", token)) } catch (_: Exception) {}
                p.edit().clear().apply()
            }
            if (mine != null) hub.mutate(Mutation.SetPush(self, null))
            status.value = ""
            return
        }
        val apps = distributors(ctx)
        val use = dist.takeIf { it in apps } ?: apps.firstOrNull()
        if (use == null) {
            if (token.isNotEmpty()) p.edit().clear().apply()
            if (mine != null) hub.mutate(Mutation.SetPush(self, null))
            status.value = "This phone has no push app, so Family keeps its own connection. Install ntfy to save battery."
            return
        }
        // The push app turned this phone down: try again when the app is opened, not on every change.
        if (p.getString("failed", "") == use && refreshed) return
        if (token.isEmpty() || use != dist || !refreshed) {
            // A new push app, or none before: new keys and a new token. Otherwise the same, to refresh the endpoint.
            val fresh = token.isEmpty() || use != dist
            if (fresh && token.isNotEmpty()) try { send(ctx, dist, Intent(UNREGISTER).putExtra("token", token)) } catch (_: Exception) {}
            val t = if (fresh) UUID.randomUUID().toString() else token
            val e = p.edit().putString("token", t).putString("distributor", use)
            if (fresh) {
                val k = newPushKeys()
                e.putString("key", k.key).putString("auth", k.auth).putString("vapid", k.vapid).putString("vapidKey", k.vapidKey).remove("endpoint")
            }
            e.commit()
            refreshed = true
            try {
                send(ctx, use, Intent(REGISTER).putExtra("token", t).putExtra("vapid", p.getString("vapid", ""))
                    .putExtra("message", "Wakes Family Parents when a kid asks for something")
                    .putStringArrayListExtra("features", arrayListOf("bytes_message")))
            } catch (_: Exception) {}
        }
        val endpoint = p.getString("endpoint", "").orEmpty()
        if (endpoint.isEmpty()) {
            status.value = "Waiting for ${label(ctx, use)}…"
            return
        }
        val reg = Push(endpoint, p.getString("key", "")!!, p.getString("auth", "")!!, p.getString("vapid", "")!!, p.getString("vapidKey", "")!!)
        if (mine != reg) hub.mutate(Mutation.SetPush(self, reg))
        status.value = "This phone: woken through ${label(ctx, use)}"
    }

    /** The app was opened: register again, which also picks up a push app installed since. */
    fun again(ctx: Context, hub: PhoneHub) {
        refreshed = false
        sync(ctx, hub)
    }

    /** What the push app sent. */
    fun received(ctx: Context, intent: Intent) {
        val p = prefs(ctx)
        val token = intent.getStringExtra("token") ?: return
        if (token != p.getString("token", null)) return
        val dist = p.getString("distributor", "").orEmpty()
        intent.getStringExtra("id")?.let { id -> try { send(ctx, dist, Intent(ACK).putExtra("token", token).putExtra("id", id)) } catch (_: Exception) {} }
        val hub = Hubs.find(ctx)
        when (intent.action) {
            MESSAGE -> {
                // Something is new at the home hub: connect for a while, and keep the phone awake to hear it.
                val pm = ctx.getSystemService(PowerManager::class.java)
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FamilyParents:wake").acquire(WAKE_MS)
                HubService.start(ctx)
                hub?.wake(WAKE_MS)
            }
            NEW_ENDPOINT -> {
                val e = intent.getStringExtra("endpoint").orEmpty()
                if (e.isNotEmpty()) p.edit().putString("endpoint", e).remove("failed").commit()
                hub?.let { sync(ctx, it) }
            }
            FAILED -> {
                p.edit().remove("token").remove("endpoint").putString("failed", dist).commit()
                status.value = "${label(ctx, dist)} couldn't register this phone" +
                    (intent.getStringExtra("reason")?.let { " ($it)" } ?: "") + ", so Family keeps its own connection."
                hub?.let { h -> h.family.value?.push?.get(h.selfId)?.let { h.mutate(Mutation.SetPush(h.selfId, null)) } }
            }
            UNREGISTERED -> {
                val next = intent.getStringExtra("useDistributor").orEmpty()
                p.edit().remove("token").remove("endpoint").apply { if (next.isNotEmpty()) putString("distributor", next) }.commit()
                hub?.let { sync(ctx, it) }
            }
        }
    }

    const val WAKE_MS = 90_000L
}

class PushReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) = UnifiedPush.received(ctx, intent)
}

/** The push app may bind here for a few seconds before passing on a message, which lets Family Parents start its service. */
class PushRaise : Service() {
    override fun onBind(intent: Intent?): IBinder = Binder()
}
