package dev.darkv.fedorafamily.server

import com.sun.net.httpserver.HttpServer
import dev.darkv.fedorafamily.hub.HubHost
import dev.darkv.fedorafamily.net.DEFAULT_PORT
import dev.darkv.fedorafamily.net.RELEASES_API
import dev.darkv.fedorafamily.net.SERVICE_NAME
import dev.darkv.fedorafamily.net.SERVICE_TYPE
import dev.darkv.fedorafamily.net.WS_PORT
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
    // The family's devices away from home come in here, through a proxy, once the admin sets an internet address.
    val internetPort = env["INTERNET_PORT"]?.toIntOrNull() ?: WS_PORT
    // With a domain, the Caddy in this image is that proxy: it gets the certificate and passes devices on.
    val domain = env["PUBLIC_DOMAIN"].orEmpty().trim().lowercase().removePrefix("https://").removePrefix("wss://").trimEnd('/')
    // HUB_ADDRESS picks the address(es) to announce on, comma-separated, when the machine has several.
    val fixed = env["HUB_ADDRESS"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    lateinit var hub: HomeHub
    val host = ServerHost(dir) { fixed.ifEmpty { hub.addresses() } }
    // The apps this image carries, handed out to the family's devices (HUB_APPS); then GitHub isn't asked. Without
    // them, RELEASES_API says where to look for releases, and empty means nowhere.
    val apps = File(env["HUB_APPS"] ?: "/app/apps")
    val api = env["RELEASES_API"] ?: RELEASES_API
    hub = HomeHub(host, port, internetPort, apps = apps, api = api)
    hub.start()
    while (hub.port.value == 0) Thread.sleep(50)
    val where = fixed.ifEmpty { hub.addresses() }.joinToString(" or ") { "$it:${hub.port.value}" }
    host.log("Fedora Family home hub $VERSION at $where")
    if (!hub.paired) host.log("Not paired yet. In Family Parents open Parents and home hub, tap Add a home hub, then type this address and the code ${hub.code}")
    else host.log("Paired. Family: ${hub.familyNow()?.name ?: "(waiting for the admin's device)"}")
    if (domain.isNotEmpty()) caddy(host, dir, domain, internetPort, env["HTTPS_PORT"]?.toIntOrNull() ?: 443)
    status(hub, webPort, domain)
    Thread.currentThread().join()
}

/** This hub's version, from its jar; "unknown" when run from the build's classes. */
val VERSION: String = HomeHub::class.java.`package`?.implementationVersion ?: "unknown"

/** A small page for the NAS's dashboard: the code to pair with, or how the family is doing. No names or rules. */
private fun status(hub: HomeHub, port: Int, domain: String) {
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
                when {
                    hub.url.isNotEmpty() && hub.internetOpen -> append("<p>Away from home, the family's devices reach it at <b>${esc(hub.url)}</b>.</p>")
                    hub.url.isNotEmpty() -> append("<p>Its internet address is <b>${esc(hub.url)}</b>, but its port for the internet couldn't open. See the hub's log.</p>")
                    domain.isNotEmpty() -> append("<p>To reach it away from home, open <b>Family Parents</b>, then <b>Parents and home hub</b>, tap <b>Away from home</b>, and type <b>wss://${esc(domain)}</b>.</p>")
                }
            }
            append("<p style='opacity:.6;font-size:14px'>Version ${VERSION}</p>")
        }.toByteArray()
        x.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        x.sendResponseHeaders(200, body.size.toLong())
        x.responseBody.use { it.write(body) }
    }
    server.start()
}

private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

/**
 * Runs the Caddy that comes in the hub's image as the proxy for [domain]: it gets a certificate from Let's Encrypt
 * and passes WebSockets on to the hub's internet port. Restarted if it stops. Its certificates live in /data/caddy.
 */
private fun caddy(host: ServerHost, dir: File, domain: String, internetPort: Int, httpsPort: Int) {
    if (!Regex("[a-z0-9.-]+").matches(domain) || '.' !in domain) {
        host.log("PUBLIC_DOMAIN should be a name such as family.example.com, not \"$domain\"")
        return
    }
    val home = File(dir, "caddy").apply { mkdirs() }
    val config = File(home, "Caddyfile")
    config.writeText(
        """
        {
        	admin off
        	http_port 47680
        	https_port $httpsPort
        	auto_https disable_redirects
        	storage file_system {
        		root ${home.absolutePath}
        	}
        }
        $domain {
        	reverse_proxy 127.0.0.1:$internetPort
        }
        """.trimIndent() + "\n",
    )
    Thread({
        var wait = 10_000L
        while (true) {
            val started = System.currentTimeMillis()
            try {
                val p = ProcessBuilder("caddy", "run", "--config", config.absolutePath, "--adapter", "caddyfile")
                    .redirectErrorStream(true)
                    .apply { environment()["XDG_CONFIG_HOME"] = File(home, "config").absolutePath; environment()["XDG_DATA_HOME"] = home.absolutePath }
                    .start()
                host.log("Proxy for $domain started (port $httpsPort)")
                // Caddy says a lot: pass on its errors and when it got its certificate.
                p.inputStream.bufferedReader().forEachLine { line ->
                    val msg = Regex("\"msg\":\"([^\"]*)\"").find(line)?.groupValues?.get(1) ?: line
                    if ("\"level\":\"error\"" in line || "certificate obtained" in msg || "\"level\":\"fatal\"" in line) host.log("Proxy: $msg")
                }
                host.log("Proxy stopped (${p.waitFor()})")
            } catch (e: Exception) {
                host.log("The proxy couldn't start: ${e.message}. PUBLIC_DOMAIN needs the hub's image, which has Caddy in it.")
                return@Thread
            }
            wait = if (System.currentTimeMillis() - started > 600_000) 10_000 else minOf(wait * 2, 600_000)
            Thread.sleep(wait)
        }
    }, "caddy").apply { isDaemon = true; start() }
}
