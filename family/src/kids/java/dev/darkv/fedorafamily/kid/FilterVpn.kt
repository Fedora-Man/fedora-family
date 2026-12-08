package dev.darkv.fedorafamily.kid

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.ParcelFileDescriptor
import dev.darkv.fedorafamily.model.WebSetup
import dev.darkv.fedorafamily.net.Dns
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * The DNS filter: a VPN that carries nothing but the device's DNS lookups. The device is told to use [DNS] for
 * lookups, and only that address is routed into the VPN, so all other traffic goes its usual way. Each lookup is
 * blocked, rewritten (SafeSearch, YouTube's Restricted Mode) or sent on, by [setup]: to the family resolver, or to the
 * network's own DNS for a site a parent allowed. With [setup] null the filter steps aside and sends every lookup to
 * the network's own DNS, as at home when the family filters there already. A device owner keeps it always on.
 */
class FilterVpn : VpnService() {
    companion object {
        private const val ADDRESS = "10.111.222.1"
        const val DNS = "10.111.222.2"

        /** What the filter goes by; null steps aside. */
        @Volatile var setup: WebSetup? = null
        @Volatile var running = false
            private set

        fun start(ctx: Context) {
            // Without the user's or a device owner's say-so, Android won't let it start.
            if (prepare(ctx) != null) return
            try { ctx.startService(Intent(ctx, FilterVpn::class.java)) } catch (_: Exception) {}
        }

        fun stop(ctx: Context) {
            if (!running) return
            try { ctx.startService(Intent(ctx, FilterVpn::class.java).setAction("stop")) } catch (_: Exception) {}
        }
    }

    private var tun: ParcelFileDescriptor? = null
    private val pool = Executors.newFixedThreadPool(4)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            close()
            stopSelf()
            return START_NOT_STICKY
        }
        if (tun == null) open()
        return START_STICKY
    }

    private fun open() {
        val t = try {
            Builder().setSession("Family filter").addAddress(ADDRESS, 32).addDnsServer(DNS).addRoute(DNS, 32)
                .setBlocking(true).addDisallowedApplication(packageName).establish()
        } catch (_: Exception) { null } ?: return
        tun = t
        running = true
        Thread({ loop(t) }, "family-dns").apply { isDaemon = true }.start()
    }

    private fun loop(t: ParcelFileDescriptor) {
        val input = FileInputStream(t.fileDescriptor)
        val out = FileOutputStream(t.fileDescriptor)
        val buf = ByteArray(32767)
        while (tun === t) {
            val n = try { input.read(buf) } catch (_: Exception) { break }
            if (n <= 0) continue
            val packet = buf.copyOf(n)
            try {
                pool.execute {
                    val reply = try { handle(packet) } catch (_: Exception) { null } ?: return@execute
                    synchronized(out) { try { out.write(reply) } catch (_: Exception) {} }
                }
            } catch (_: Exception) {}
        }
    }

    private fun handle(packet: ByteArray): ByteArray? {
        val u = Dns.udp(packet, packet.size) ?: return null
        if (u.dstPort != 53) return null
        val msg = packet.copyOfRange(u.start, u.start + u.len)
        val s = setup
        val q = Dns.parse(msg)
        val answer = if (s == null || q == null) forward(msg, network())
        else when (val a = Dns.decide(s, q.name)) {
            Dns.Action.Block -> Dns.answer(msg, q, emptyList(), true)
            Dns.Action.Network -> forward(msg, network())
            Dns.Action.Pass -> forward(msg, upstream(s)) ?: forward(msg, network())
            is Dns.Action.Rewrite -> {
                val target = Dns.query(q.id, a.to)
                val r = forward(target, upstream(s)) ?: forward(target, network())
                Dns.answer(msg, q, r?.let { Dns.addresses(it) }.orEmpty(), false)
            }
        }
        return answer?.let { Dns.reply(u, it) }
    }

    /** The family resolver's addresses, or the network's own DNS. */
    private fun upstream(s: WebSetup): List<Pair<InetAddress, Network?>> =
        s.rule.resolver.servers.mapNotNull { a -> try { InetAddress.getByName(a) to underlying() } catch (_: Exception) { null } }.ifEmpty { network() }

    /** The network the device is on, under the VPN. */
    private fun underlying(): Network? {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { n ->
            val c = cm.getNetworkCapabilities(n) ?: return@firstOrNull false
            !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
    }

    /** That network's own DNS servers. */
    private fun network(): List<Pair<InetAddress, Network?>> {
        val n = underlying() ?: return emptyList()
        val lp = getSystemService(ConnectivityManager::class.java)?.getLinkProperties(n) ?: return emptyList()
        return lp.dnsServers.map { it to n }
    }

    private fun forward(msg: ByteArray, servers: List<Pair<InetAddress, Network?>>): ByteArray? {
        for ((srv, net) in servers) try {
            DatagramSocket().use { sock ->
                // Outside the VPN, on the network the device is on.
                protect(sock)
                sock.soTimeout = 2500
                sock.send(DatagramPacket(msg, msg.size, srv, 53))
                val b = ByteArray(4096)
                val p = DatagramPacket(b, b.size)
                sock.receive(p)
                return b.copyOf(p.length)
            }
        } catch (_: Exception) {
        }
        return null
    }

    private fun close() {
        running = false
        val t = tun
        tun = null
        try { t?.close() } catch (_: Exception) {}
    }

    override fun onRevoke() {
        close()
        super.onRevoke()
    }

    override fun onDestroy() {
        close()
        pool.shutdownNow()
        super.onDestroy()
    }
}
