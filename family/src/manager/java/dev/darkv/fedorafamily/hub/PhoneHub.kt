package dev.darkv.fedorafamily.hub

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import dev.darkv.fedorafamily.model.Alerts
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.net.BT_UUID
import dev.darkv.fedorafamily.net.HubClient
import dev.darkv.fedorafamily.net.Link
import dev.darkv.fedorafamily.net.Msg
import dev.darkv.fedorafamily.net.SERVICE_NAME
import dev.darkv.fedorafamily.net.SERVICE_TYPE
import dev.darkv.fedorafamily.net.canUseBluetooth
import java.io.File

/** A hub on a phone: found over mDNS and Bluetooth, and telling the parent about requests with notifications. */
class AndroidHost(private val ctx: Context, private val onAttention: (String, String) -> Unit) : HubHost {
    override val dir: File = ctx.filesDir

    override fun announce(port: Int) {
        val info = NsdServiceInfo().apply { serviceName = SERVICE_NAME; serviceType = SERVICE_TYPE; this.port = port }
        val registration = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
        }
        try { ctx.getSystemService(NsdManager::class.java).registerService(info, NsdManager.PROTOCOL_DNS_SD, registration) } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    override fun listen(serve: (Link) -> Unit) {
        while (true) {
            if (!canUseBluetooth(ctx)) { Thread.sleep(20_000); continue }
            try {
                val adapter = ctx.getSystemService(BluetoothManager::class.java).adapter
                adapter.listenUsingInsecureRfcommWithServiceRecord(SERVICE_NAME, BT_UUID).use { listener ->
                    while (true) {
                        val c = listener.accept()
                        Thread({ serve(Link(c.inputStream, c.outputStream, c, "Bluetooth")) }, "hub-client").apply { isDaemon = true; start() }
                    }
                }
            } catch (_: Exception) {
                Thread.sleep(10_000)
            }
        }
    }

    override fun attention(title: String, text: String) = onAttention(title, text)
}

/**
 * The hub on a parent's device. It keeps its own copy of the family and connects to the home hub. Only while the home
 * hub is out of reach does it connect to the other parent's device directly, and serve the kids' devices that can't
 * reach the home hub either.
 */
class PhoneHub(ctx: Context, adminApp: Boolean, onAttention: (String, String) -> Unit) :
    Hub(AndroidHost(ctx, onAttention), if (adminApp) HubRole.ADMIN else HubRole.PARENT) {

    /**
     * The connection to the other parent's device, for while the home hub is out of reach. In the parent app it is also
     * how the parent joins with the invite code, at the home hub or the admin's device, and it holds that device's id
     * and secret.
     */
    val peer: HubClient = HubClient(
        ctx, onOnline = { l -> outgoingUp(l, peerHub()) }, onFrame = ::outgoingFrame,
        onRemoved = { if (!adminApp) forget() },
        fileName = if (adminApp) "peer.json" else "client.json",
        enabled = { !homeOnline && (role == HubRole.PARENT || state.parents.isNotEmpty()) && !isConnected(otherParent()) },
        onOffline = ::outgoingDown,
        // Once joined, this one is for the other parent's device; the home hub has its own connection.
        accept = { j -> state.home == null || j.hub != state.home?.id },
    )

    /** The connection to the home hub. On the admin's device it also pairs a new one. */
    val home: HubClient = HubClient(
        ctx, onOnline = ::homeUp, onFrame = ::outgoingFrame, onRemoved = { if (!adminApp) forget() }, fileName = "home.json",
        enabled = { state.home != null || (role == HubRole.ADMIN && state.name.isNotEmpty()) },
        onOffline = ::outgoingDown,
        preferred = { state.home?.addresses.orEmpty() },
        bluetooth = false,
        accept = { j -> state.home == null || j.hub == state.home?.id },
        internet = { state.home?.url.orEmpty() },
        internetNow = ::internetNow,
    )

    /** Talking to the kids' devices, and hearing them answer. */
    val talk = ParentTalk(ctx, this) { name -> if (!inFront) onAttention("$name is answering", "Open Family Parents to answer back.") }

    override fun heardVoice(m: Msg.Voice) = talk.heard(m)

    /** The app is on screen: it connects over the internet whatever the family's way of waking phones is. */
    @Volatile var inFront = false
        set(v) { field = v; if (v) home.poke() }
    /** Woken by the home hub through a push app: connected over the internet until then (epoch ms). */
    @Volatile private var wakeUntil = 0L

    /** Whether the home hub wakes this phone through a push app, so it needn't keep its own connection while away. */
    val woken get() = state.alerts == Alerts.PUSH && state.push.containsKey(selfId)

    private fun internetNow() = !woken || inFront || System.currentTimeMillis() < wakeUntil

    /** The home hub has something new: connect over the internet for [ms], if not connected at home already. */
    fun wake(ms: Long) {
        wakeUntil = System.currentTimeMillis() + ms
        home.poke()
    }

    val homeOnline get() = state.home?.let { isConnected(it.id) } == true

    override val selfId: String get() = if (role == HubRole.ADMIN) state.adminId else peer.config.value.id

    private fun otherParent(): String = if (role == HubRole.ADMIN) state.parents.firstOrNull()?.id.orEmpty() else state.adminId
    private fun peerHub(): String = peer.hubId.ifEmpty { otherParent() }

    private fun homeUp(l: Link) {
        val id = home.hubId
        // Just paired: the family learns about the home hub before the home hub gets the family, so it knows itself in it.
        if (role == HubRole.ADMIN && state.home == null && id.isNotEmpty()) {
            val c = home.config.value
            val address = c.host.ifEmpty { c.lastHost }
            commit(Mutation.SetHome(id, "Home hub", listOfNotNull(address.ifEmpty { null })), state.admin.ifBlank { "Admin" })
        }
        outgoingUp(l, id)
        // The two parents' devices meet at the home hub now.
        peer.link?.close()
    }

    /** Pairs the home hub at [address] that shows [code]. Admin only. */
    fun pairHome(address: String, code: String) {
        if (role != HubRole.ADMIN || state.home != null) return
        home.update { it.copy(id = state.adminId) }
        home.pair(code, address)
    }

    override fun changed(before: Family, now: Family) {
        if (role == HubRole.ADMIN) {
            val p = now.parents.firstOrNull()
            val c = peer.config.value
            if (p != null && (c.id != now.adminId || c.secret != p.secret || c.state != "joined")) {
                peer.update { it.copy(id = now.adminId, secret = p.secret, state = "joined") }
                peer.poke()
            } else if (p == null && c.state.isNotEmpty()) peer.update { it.copy(state = "", secret = "") }
        }
        val h = now.home
        val hc = home.config.value
        when {
            // Removed: forget its secret, and its address.
            h == null && before.home != null -> home.update { it.copy(state = "", secret = "", host = "", lastHost = "", lastPort = 0) }
            // The other parent's device talks to the home hub with its own id and secret, which the home hub knows.
            h != null && role == HubRole.PARENT -> {
                val c = peer.config.value
                if (c.state == "joined" && (hc.id != c.id || hc.secret != c.secret || hc.state != "joined")) {
                    home.update { it.copy(id = c.id, secret = c.secret, state = "joined", name = c.name) }
                    home.poke()
                }
                // Joined at the home hub: from now on that is the home connection's job.
                if (peer.hubId == h.id) peer.link?.close()
            }
        }
        if (h != null && h != before.home) home.poke()
    }

    override fun forgotten() {
        peer.reset()
        home.reset()
    }

    override fun start() {
        super.start()
        peer.start()
        home.start()
    }
}
