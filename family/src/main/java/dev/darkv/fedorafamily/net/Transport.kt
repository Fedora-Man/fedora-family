package dev.darkv.fedorafamily.net

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

fun canUseBluetooth(ctx: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 31 &&
        ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
    ) return false
    return ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
}

fun tcpLink(host: String, port: Int, timeoutMs: Int = 3000): Link? = try {
    val s = Socket()
    s.connect(InetSocketAddress(host, port), timeoutMs)
    s.tcpNoDelay = true
    s.soTimeout = 45_000
    Link(s.getInputStream(), s.getOutputStream(), s, "Wi-Fi")
} catch (_: Exception) {
    null
}

/** Whether something answers at [host]:[port], without talking to it. */
fun reachable(host: String, port: Int, timeoutMs: Int = 1500): Boolean = try {
    Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
    true
} catch (_: Exception) {
    false
}

/** Connects to the hub's Bluetooth service on the paired devices, the [known] one first, one at a time. */
@SuppressLint("MissingPermission")
fun bluetoothLinks(ctx: Context, known: String, tryAll: Boolean): Sequence<Pair<Link, String>> = sequence {
    if (!canUseBluetooth(ctx)) return@sequence
    val adapter = ctx.getSystemService(BluetoothManager::class.java).adapter
    val devices = try { adapter.bondedDevices.orEmpty() } catch (_: Exception) { return@sequence }
    val order = devices.filter { it.address == known } + if (tryAll) devices.filter { it.address != known } else emptyList()
    for (d in order) {
        val s = try { d.createInsecureRfcommSocketToServiceRecord(BT_UUID) } catch (_: Exception) { continue }
        val ok = try { s.connect(); true } catch (_: Exception) { try { s.close() } catch (_: Exception) {}; false }
        if (ok) yield(Link(s.inputStream, s.outputStream, s, "Bluetooth") to d.address)
    }
}

/** Looks for hubs on the local network for [searchMs], then returns their addresses. */
fun discoverHubs(ctx: Context, searchMs: Long = 2500): List<Pair<String, Int>> {
    val nsd = ctx.getSystemService(NsdManager::class.java) ?: return emptyList()
    val found = Collections.synchronizedList(mutableListOf<NsdServiceInfo>())
    val listener = object : NsdManager.DiscoveryListener {
        override fun onStartDiscoveryFailed(type: String, code: Int) {}
        override fun onStopDiscoveryFailed(type: String, code: Int) {}
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) {}
        override fun onServiceFound(info: NsdServiceInfo) { found.add(info) }
        override fun onServiceLost(info: NsdServiceInfo) {}
    }
    try {
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    } catch (_: Exception) {
        return emptyList()
    }
    // Stop as soon as something turns up, a little later to catch a second hub.
    val end = System.currentTimeMillis() + searchMs
    while (System.currentTimeMillis() < end && found.isEmpty()) Thread.sleep(100)
    if (found.isNotEmpty()) Thread.sleep(300)
    try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) {}

    val out = mutableListOf<Pair<String, Int>>()
    for (info in found.toList()) {
        val done = CountDownLatch(1)
        try {
            @Suppress("DEPRECATION")
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo, code: Int) { done.countDown() }
                override fun onServiceResolved(i: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    i.host?.hostAddress?.let { out.add(it to i.port) }
                    done.countDown()
                }
            })
            done.await(3, TimeUnit.SECONDS)
        } catch (_: Exception) {
        }
    }
    return out
}

/** "192.168.1.20" or "192.168.1.20:47615". */
fun parseAddress(text: String): Pair<String, Int>? {
    val t = text.trim()
    if (t.isEmpty()) return null
    val i = t.lastIndexOf(':')
    if (i > 0 && t.indexOf(':') == i) return t.substring(0, i) to (t.substring(i + 1).toIntOrNull() ?: return null)
    return t to DEFAULT_PORT
}
