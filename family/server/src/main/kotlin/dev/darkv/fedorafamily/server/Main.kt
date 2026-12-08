package dev.darkv.fedorafamily.server

import com.sun.net.httpserver.HttpServer
import dev.darkv.fedorafamily.hub.HubHost
import dev.darkv.fedorafamily.net.DEFAULT_PORT
import dev.darkv.fedorafamily.net.SERVICE_NAME
import dev.darkv.fedorafamily.net.SERVICE_TYPE
import dev.darkv.fedorafamily.net.isHomeAddress
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

/** The home server: files under [dir], found on the LAN over mDNS on each of [addresses]. */
class ServerHost(override val dir: File, private val addresses: () -> List<String>) : HubHost {
    private val dns = mutableListOf<JmDNS>()

    override fun announce(port: Int) {
        // Android looks for "_fedorafamily._tcp."; mDNS names end in "local.".
        val type = SERVICE_TYPE.removeSuffix(".") + ".local."
        for (a in addresses()) try {
            val j = JmDNS.create(InetAddress.getByName(a), "fedora-family-hub")
            j.registerService(ServiceInfo.create(type, SERVICE_NAME, port, "home hub"))
            dns += j
            log("Announced on $a:$port")
        } catch (e: Exception) {
            log("Couldn't announce on $a: ${e.message}")
        }
    }

    override fun log(text: String) {
        println("${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))}  $text")
    }
}

fun main() {
    val env = System.getenv()
    val dir = File(env["DATA_DIR"] ?: "/data").apply { mkdirs() }
    val port = env["PORT"]?.toIntOrNull() ?: DEFAULT_PORT
    val webPort = env["WEB_PORT"]?.toIntOrNull() ?: (port + 1)
    // HUB_ADDRESS picks the address(es) to announce on, comma-separated, when the machine has several.
    val fixed = env["HUB_ADDRESS"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    lateinit var hub: HomeHub
    val host = ServerHost(dir) { fixed.ifEmpty { hub.addresses() } }
    hub = HomeHub(host, port)
    hub.start()
    while (hub.port.value == 0) Thread.sleep(50)
    val where = fixed.ifEmpty { hub.addresses() }.joinToString(" or ") { "$it:${hub.port.value}" }
    host.log("Fedora Family home hub $VERSION at $where")
    if (!hub.paired) host.log("Not paired yet. In Family Parents open Parents and home hub, tap Add a home hub, then type this address and the code ${hub.code}")
    else host.log("Paired. Family: ${hub.familyNow()?.name ?: "(waiting for the admin's device)"}")
    status(hub, webPort)
    Thread.currentThread().join()
}

/** This hub's version, from its jar; "unknown" when run from the build's classes. */
val VERSION: String = HomeHub::class.java.`package`?.implementationVersion ?: "unknown"

/** A small page for the NAS's dashboard: the code to pair with, or how the family is doing. No names or rules. */
private fun status(hub: HomeHub, port: Int) {
    val server = try { HttpServer.create(InetSocketAddress(port), 0) } catch (_: Exception) { return }
    server.createContext("/") { x ->
        // The pairing code is on this page: the home network only.
        if (!isHomeAddress(x.remoteAddress?.address?.hostAddress)) {
            x.sendResponseHeaders(403, -1)
            x.close()
            return@createContext
        }
        val f = hub.familyNow()
        val body = buildString {
            append("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>")
            append("<meta http-equiv=refresh content=10><title>Family hub</title>")
            append("<style>body{font:17px system-ui,sans-serif;max-width:560px;margin:40px auto;padding:0 16px;background:#f6f7f9;color:#1b1d21}")
            append("@media(prefers-color-scheme:dark){body{background:#16181c;color:#e8eaee}}code{font-size:34px;letter-spacing:4px;font-weight:700}p{line-height:1.5}</style>")
            append("<h1>Fedora Family home hub</h1>")
            if (!hub.paired) {
                append("<p>Not paired yet. On the admin's phone, open <b>Family Parents</b>, then <b>Parents and home hub</b>, tap <b>Add a home hub</b>, and type this server's address and this code:</p>")
                append("<p><code>${hub.code.chunked(4).joinToString(" ")}</code></p>")
                val a = hub.addresses()
                if (a.isNotEmpty()) append("<p>This server's address: <b>${a.joinToString(" or ")}</b></p>")
            } else if (f == null || f.name.isEmpty()) {
                append("<p>Paired. Waiting for the family from the admin's device.</p>")
            } else {
                val kidsOn = f.kids.count { it.online }
                val parentsOn = (listOf(f.adminId) + f.parents.map { it.id }).count { hub.isConnected(it) }
                append("<p>Family hub is on.</p><p>Kids' devices connected: $kidsOn of ${f.kids.size}<br>")
                append("Parents' devices connected: $parentsOn of ${1 + f.parents.size}</p>")
            }
            append("<p style='opacity:.6;font-size:14px'>Version ${VERSION}</p>")
        }.toByteArray()
        x.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        x.sendResponseHeaders(200, body.size.toLong())
        x.responseBody.use { it.write(body) }
    }
    server.start()
}
