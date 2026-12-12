package dev.darkv.fedorafamily.server

import dev.darkv.fedorafamily.JsonFile
import dev.darkv.fedorafamily.hub.Hub
import dev.darkv.fedorafamily.hub.HubHost
import dev.darkv.fedorafamily.hub.HubRole
import dev.darkv.fedorafamily.model.Alerts
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.Push
import dev.darkv.fedorafamily.net.AppRelease
import dev.darkv.fedorafamily.net.DEFAULT_PORT
import dev.darkv.fedorafamily.net.RELEASES_API
import dev.darkv.fedorafamily.net.WS_PORT
import dev.darkv.fedorafamily.net.HubHandshake
import dev.darkv.fedorafamily.net.Link
import dev.darkv.fedorafamily.net.ROLE_PARENT
import dev.darkv.fedorafamily.net.b64
import dev.darkv.fedorafamily.net.inviteKey
import dev.darkv.fedorafamily.net.newId
import dev.darkv.fedorafamily.net.newInviteCode
import dev.darkv.fedorafamily.net.sendWake
import dev.darkv.fedorafamily.net.unb64
import kotlinx.serialization.Serializable
import java.io.File

/**
 * The home hub's own settings, kept apart from the family. [adminSecret] is shared with the admin's device only;
 * [code] is what the admin types to pair while there is no family here yet.
 */
@Serializable
data class HomeConfig(
    val id: String = newId(),
    val adminId: String = "",
    val adminSecret: String = "",
    val code: String = "",
    val failures: Int = 0,
)

/**
 * The family's home hub. Always on at home, so kids' devices and both parents' devices meet here, and the parents'
 * devices only serve as hubs while it is out of reach. It never dials anyone: everyone connects to it.
 *
 * It starts out unpaired and shows a code. The admin types its address and the code into Family Parents, which pairs
 * the two and sends it the family. It takes the other parent in with the admin's invite, like the admin's device does.
 */
class HomeHub(
    host: HubHost, port: Int = DEFAULT_PORT, private val internetPort: Int = WS_PORT,
    /** Posts a wake-up to a phone; returns the push server's HTTP status. Tests swap it. */
    private val sendWake: (Push) -> Int = ::sendWake,
    /** Where the image keeps the apps it carries (see [bundledRelease]); null or empty for none. */
    private val apps: File? = null,
    /** Where to look for releases on GitHub when the image carries none; empty for nowhere. */
    private val api: String = RELEASES_API,
) : Hub(host, HubRole.HOME, port) {
    override val releasesApi: String get() = api

    override fun ownRelease(): AppRelease? = apps?.let { bundledRelease(it, this.apks) }?.also {
        host.log("Carries Family Kids ${it.version}" + if (it.parentsFile.isNotEmpty()) " and Family Parents ${it.version}" else "")
    }
    private val file = JsonFile(File(host.dir, "home.json"), HomeConfig.serializer()) { HomeConfig() }
    @Volatile var config = file.load()
        private set

    init {
        if (config.adminSecret.isEmpty() && config.code.isEmpty()) save(config.copy(code = newInviteCode()))
        else save(config)
    }

    override val selfId: String get() = config.id
    val paired get() = config.adminSecret.isNotEmpty()
    /** The code to pair with, while unpaired. */
    val code get() = if (paired) "" else config.code

    private fun save(c: HomeConfig) {
        config = c
        file.save(c)
    }

    fun familyNow(): Family? = family.value

    override fun knowsReplica(id: String) = super.knowsReplica(id) || (paired && id == config.adminId)

    override fun replicaSecrets(id: String): List<ByteArray> =
        if (paired && id == config.adminId) listOf(unb64(config.adminSecret)) else super.replicaSecrets(id)

    override fun pair(hs: HubHandshake, link: Link) {
        val ok = synchronized(this) {
            when {
                paired || state.name.isNotEmpty() -> { hs.refuse("busy"); false }
                !hs.proves(inviteKey(config.code)) -> {
                    // Five wrong guesses and the code changes.
                    val n = config.failures + 1
                    save(if (n >= 5) config.copy(code = newInviteCode(), failures = 0) else config.copy(failures = n))
                    if (n >= 5) host.log("Too many wrong codes. The new pairing code is ${config.code}")
                    hs.refuse("code")
                    false
                }
                else -> {
                    val key = inviteKey(config.code)
                    save(config.copy(adminId = hs.hello.id, adminSecret = b64(hs.newSecret), code = "", failures = 0))
                    hs.accept(key, ROLE_PARENT, selfId)
                    true
                }
            }
        }
        if (!ok) return
        host.log("Paired with the admin's device. Waiting for the family…")
        runPeer(Session(link, hs.hello.id))
    }

    override fun start() {
        super.start()
        internet()
    }

    /** The family's internet address for this hub, "" while the admin hasn't set one. */
    val url get() = state.home?.takeIf { it.id == selfId }?.url.orEmpty()

    /**
     * The port for the internet is open only while the admin has given this hub an internet address in Family
     * Parents: a hub without one works as before 0.24.0.
     */
    private fun internet() {
        val want = paired && url.isNotEmpty()
        if (want == internetOpen) return
        if (want) {
            if (openInternet(internetPort)) host.log("Open to the family's devices on the internet at $url (port $internetPort)")
        } else {
            closeInternet()
            host.log("Closed to the internet")
        }
    }

    override fun changed(before: Family, now: Family) {
        if (before.name != now.name || before.kids.size != now.kids.size || before.parents.size != now.parents.size)
            host.log("Family \"${now.name}\": ${now.kids.size} kids, ${1 + now.parents.size} parents")
        internet()
    }

    /** When each phone was last woken, by id: one wake-up every 20 seconds is plenty, the phone fetches everything new. */
    private val woken = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val waker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "hub-wake").apply { isDaemon = true } }

    /**
     * A kid asked for something: wake the parents' phones that registered for wake-ups and aren't connected. The
     * wake-up carries nothing; each phone connects and hears about the request from the family itself.
     */
    override fun attended() {
        val f = state
        if (f.alerts != Alerts.PUSH) return
        val now = System.currentTimeMillis()
        for ((id, p) in f.push) {
            if (isConnected(id) || now - (woken[id] ?: 0) < 20_000) continue
            woken[id] = now
            val name = if (id == f.adminId) f.admin.ifBlank { "the admin" } else f.parents.firstOrNull { it.id == id }?.name ?: "a parent"
            waker.execute {
                val code = sendWake(p)
                if (code !in 200..299) host.log("Couldn't wake $name's phone through ${runCatching { java.net.URI(p.endpoint).host }.getOrNull()}: " + if (code == 0) "no answer" else "HTTP $code")
            }
        }
    }

    /** Removed from the family: a new identity, and a new code to pair with again. */
    override fun forgotten() {
        save(HomeConfig(code = newInviteCode()))
        internet()
        host.log("Removed from the family. Pair again with the code ${config.code}")
    }
}
