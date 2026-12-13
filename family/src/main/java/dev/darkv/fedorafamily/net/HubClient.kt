package dev.darkv.fedorafamily.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import dev.darkv.fedorafamily.JsonFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class ClientConfig(
    val id: String = newId(),
    val secret: String = "",
    /** "" before asking, "pending" while a kid's device waits for approval, "joined" after. */
    val state: String = "",
    val name: String = "",
    val code: String = "",
    /** An address typed in by hand, for networks where the hub isn't found by itself. */
    val host: String = "",
    val lastHost: String = "",
    val lastPort: Int = 0,
    val bluetooth: String = "",
)

sealed class Conn {
    data object Idle : Conn()
    data class Searching(val note: String = "") : Conn()
    data class Online(val via: String) : Conn()
    data class Waiting(val code: String) : Conn()
    data class Failed(val text: String) : Conn()
}

/**
 * A connection to a family hub: from a kid's device to the home hub or a parent's device, or from a parent's device
 * to the home hub or the other parent's. It keeps looking, at the [preferred] addresses (the home hub's) first, then
 * on the local network and over Bluetooth after that, goes on to the next hub when one doesn't know this device, and
 * reconnects when the connection drops. While it is connected elsewhere it checks every minute whether a
 * [preferred] address answers again, and moves back to it.
 * While [enabled] is false it doesn't look, for when the other side has connected to this device already.
 * [accept] can turn down a hub that answered, by its id: for a connection meant for one hub in particular.
 * [internet] is the home hub's internet address, tried last, once this device is in the family: see Ws.kt. While
 * [internetNow] is false it isn't tried, and a connection over it is closed: for a parent's phone that the home hub
 * wakes through a push app instead.
 */
class HubClient(
    private val ctx: Context,
    private val onOnline: (Link) -> Unit,
    private val onFrame: (Link, Frame) -> Unit,
    private val onRemoved: () -> Unit,
    fileName: String = "client.json",
    private val enabled: () -> Boolean = { true },
    private val onOffline: (Link) -> Unit = {},
    private val preferred: () -> List<String> = { emptyList() },
    private val bluetooth: Boolean = true,
    private val accept: (Joined) -> Boolean = { true },
    private val internet: () -> String = { "" },
    private val internetNow: () -> Boolean = { true },
) {
    private val file = JsonFile(File(ctx.filesDir, fileName), ClientConfig.serializer()) { ClientConfig() }
    val config = MutableStateFlow(file.load())
    val conn = MutableStateFlow<Conn>(Conn.Idle)

    @Volatile var link: Link? = null
        private set
    /** The id of the hub on [link], when it said. */
    @Volatile var hubId = ""
    /** The connected hub's clock when it took this device in (epoch ms), 0 when it didn't say. */
    @Volatile var hubTime = 0L
        private set
    /** Until when not to move back to a preferred address, after one answered but wouldn't take this device. */
    @Volatile private var preferQuietUntil = 0L
    @Volatile private var running = false
    @Volatile private var first: Pair<String, ByteArray?>? = null
    private val wake = Object()
    private var thread: Thread? = null
    private var attempts = 0
    /** When the hub was last heard from on [link]. The hub pings every 15 seconds. */
    @Volatile private var heard = 0L
    /** How far the hub's clock was ahead of this device's when last connected, for the knock. */
    @Volatile private var hubAhead = 0L

    val joined get() = config.value.state == "joined"

    fun update(change: (ClientConfig) -> ClientConfig) {
        config.value = change(config.value).also(file::save)
    }

    @Synchronized
    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "hub-client").apply { isDaemon = true; start() }
        Thread({
            var n = 0
            while (running) {
                Thread.sleep(15_000)
                val l = link ?: continue
                // A connection that went quiet is gone, even if the system hasn't said so: closing it lets the loop
                // look for the hub again. Closing also frees a send that is stuck on it.
                if (System.currentTimeMillis() - heard > 50_000 || (l.remote && !internetNow())) l.close() else l.trySend(Msg.Ping)
                if (++n % 4 == 0 && preferredAnswers(l)) l.close()
            }
        }, "hub-ping").apply { isDaemon = true; start() }
        watchNetwork()
    }

    fun stop() {
        running = false
        link?.close()
        poke()
    }

    /**
     * When the device's network changes (another address, another Wi-Fi, or none), a connection over the old one is
     * dead but can take minutes to notice. Drop it and look for the hub at once.
     */
    private fun watchNetwork() {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        fun bare(a: java.net.InetAddress?) = a?.hostAddress?.removePrefix("::ffff:")?.substringBefore('%')
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = poke()
                override fun onLost(network: Network) {
                    if (link?.via == "Wi-Fi" || link?.remote == true) link?.close()
                }
                override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                    val l = link ?: return
                    val mine = bare(l.localAddress) ?: return
                    if (lp.linkAddresses.none { bare(it.address) == mine }) { l.close(); poke() }
                }
            })
        } catch (_: Exception) {
        }
    }

/**
     * Whether this device is on the home network: connected, with the hub's key proven, to the family's home hub at
     * one of its [preferred] addresses, and that address is on a home network.
     */
    fun atHome(): Boolean {
        if (link?.remote == true) return false
        val h = link?.remoteHost ?: return false
        return isHomeAddress(h) && preferred().mapNotNull(::parseAddress).any { it.first == h }
    }

        /** Whether [l] goes elsewhere while a preferred address answers: then it is time to move back. */
    private fun preferredAnswers(l: Link): Boolean {
        val want = preferred().mapNotNull(::parseAddress)
        if (want.isEmpty() || System.currentTimeMillis() < preferQuietUntil) return false
        if (want.any { it.first == l.remoteHost }) return false
        return want.any { (h, p) -> reachable(h, p) }
    }

    /** A new home hub, with the address and the code it shows. */
    fun pair(code: String, address: String) {
        update { it.copy(state = "", secret = "", host = address.trim(), lastHost = "", lastPort = 0) }
        first = MODE_PAIR to inviteKey(code)
        poke()
    }

    /** A kid's device asks to join the family. */
    fun askToJoin(name: String) {
        update { it.copy(name = name) }
        first = MODE_JOIN to null
        poke()
    }

    /** A parent's device joins with the code from the admin. */
    fun useInvite(code: String, name: String) {
        update { it.copy(name = name) }
        first = MODE_INVITE to inviteKey(code)
        poke()
    }

    /** Forgets the family. The next request starts over as a new device. */
    fun reset(note: Conn = Conn.Idle) {
        first = null
        update { ClientConfig(name = it.name, host = it.host, lastHost = it.lastHost, lastPort = it.lastPort, bluetooth = it.bluetooth) }
        conn.value = note
        link?.close()
    }

    private val sender = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Queues [msg] for the hub. False when there is no connection. Safe to call from the main thread. */
    fun send(msg: Msg): Boolean {
        val l = link ?: return false
        sender.execute { l.trySend(msg) }
        return true
    }

    fun poke() {
        attempts = 0
        synchronized(wake) { wake.notifyAll() }
    }

    private fun pause(ms: Long) = synchronized(wake) { wake.wait(ms) }

    /** The hubs to try, nearest guess first, each with what to remember if it turns out to be the one. */
    private fun candidates(c: ClientConfig): Sequence<Pair<Link, (ClientConfig) -> ClientConfig>> = sequence {
        val keep: (ClientConfig) -> ClientConfig = { it }
        val tried = mutableSetOf<Pair<String, Int>>()
        fun at(a: Pair<String, Int>?) = a?.takeIf { tried.add(it) }?.let { (h, p) -> tcpLink(h, p) }
        at(parseAddress(c.host))?.let { yield(it to keep) }
        for (a in preferred()) at(parseAddress(a))?.let { yield(it to keep) }
        if (c.lastHost.isNotEmpty()) at(c.lastHost to c.lastPort)?.let { yield(it to keep) }
        for ((h, p) in discoverHubs(ctx)) {
            at(h to p)?.let { yield(it to { cfg: ClientConfig -> cfg.copy(lastHost = h, lastPort = p) }) }
        }
        // Paired devices that aren't a hub take seconds each to fail, so go through all of them only now and then.
        if (bluetooth) for ((l, address) in bluetoothLinks(ctx, c.bluetooth, tryAll = c.bluetooth.isEmpty() || attempts % 6 == 0))
            yield(l to { cfg: ClientConfig -> cfg.copy(bluetooth = address) })
        // Last, the home hub over the internet, for a device the family knows already: joining is on the home network.
        val url = internet()
        if (url.isNotEmpty() && c.state == "joined" && c.secret.isNotEmpty() && internetNow())
            wsLink(url, c.id, unb64(c.secret), System.currentTimeMillis() + hubAhead)?.let { yield(it to keep) }
    }

    private fun loop() {
        while (running) {
            val c = config.value
            val mode = if (c.state.isNotEmpty()) MODE_AUTH to unb64(c.secret) else first
            if (mode == null || !enabled()) {
                if (conn.value !is Conn.Failed) conn.value = Conn.Idle
                pause(if (mode == null) 60_000 else 5000)
                continue
            }
            if (conn.value !is Conn.Waiting) conn.value = Conn.Searching(if (attempts > 1) "Can't find the family hub yet" else "")
            attempts++
            var found = false
            var wrong = false
            var unknown = false
            var quick = false
            for ((l, remember) in candidates(c)) {
                var shook = false
                try {
                    val j = clientHandshake(l, c.id, mode.first, mode.second, c.name, "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                    shook = true
                    if (!accept(j)) throw WrongHub()
                    found = true
                    first = null
                    attempts = 0
                    update(remember)
                    when (j.role) {
                        ROLE_REMOVED -> {
                            reset()
                            onRemoved()
                        }
                        ROLE_PENDING -> {
                            if (c.state.isEmpty()) update { it.copy(state = "pending", secret = b64(j.secret), code = j.code) }
                            conn.value = Conn.Waiting(config.value.code)
                            // The hub hangs up when a parent has decided.
                            while (true) l.read()
                        }
                        else -> {
                            update { it.copy(state = "joined", secret = b64(j.secret), code = "") }
                            heard = System.currentTimeMillis()
                            hubId = j.hub
                            hubTime = j.time
                            if (j.time > 0) hubAhead = j.time - System.currentTimeMillis()
                            link = l
                            conn.value = Conn.Online(l.via)
                            onOnline(l)
                            try {
                                while (true) {
                                    val frame = l.read()
                                    heard = System.currentTimeMillis()
                                    onFrame(l, frame)
                                }
                            } finally {
                                link = null
                                onOffline(l)
                            }
                        }
                    }
                } catch (e: Refused) {
                    // Another family's hub, this device itself, or a hub that can't prove it knows this device: try the next one.
                    if (mode.first == MODE_AUTH && e.error in setOf("unknown", "auth", "self", "busy")) {
                        if (l.remoteHost != null && preferred().mapNotNull(::parseAddress).any { it.first == l.remoteHost })
                            preferQuietUntil = System.currentTimeMillis() + 30 * 60_000L
                        wrong = true
                        unknown = unknown || e.error == "unknown"
                        continue
                    }
                    found = true
                    when {
                        mode.first == MODE_INVITE || mode.first == MODE_PAIR -> {
                            first = null
                            conn.value = Conn.Failed(
                                when (e.error) {
                                    "code" -> "That code isn't right, or it has expired"
                                    "busy" -> "That home hub belongs to a family already"
                                    "lan" -> LAN_ONLY
                                    else -> "The hub refused: ${e.error}"
                                },
                            )
                        }
                        c.state == "pending" -> reset(Conn.Failed("The request was rejected"))
                        else -> { first = null; conn.value = Conn.Failed(if (e.error == "lan") LAN_ONLY else "The hub refused: ${e.error}") }
                    }
                } catch (_: WrongHub) {
                    wrong = true
                    continue
                } catch (_: Exception) {
                    // Something answered but never spoke for a hub (a typed address that accepts and hangs up): try the next one.
                    if (!shook) continue
                    // Dropped. A device waiting for approval reconnects at once to hear the decision.
                    found = true
                    quick = config.value.state == "pending"
                } finally {
                    l.close()
                }
                break
            }
            // A request that no hub knows any more was turned down.
            if (!found && unknown && c.state == "pending") reset(Conn.Failed("The request was rejected"))
            else if (!found && wrong) conn.value = Conn.Searching("The hubs nearby don't know this device")
            if (running) pause(if (quick) 500 else if (found) 3000 else if (attempts < 5) 3000 else 10_000)
        }
    }
}

/** Why a hub turned down joining, an invite or pairing from outside the home. */
const val LAN_ONLY = "Joining works on the home Wi-Fi only. Connect to it and try again"
