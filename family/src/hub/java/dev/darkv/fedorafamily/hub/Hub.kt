package dev.darkv.fedorafamily.hub

import dev.darkv.fedorafamily.JsonFile
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.JoinRequest
import dev.darkv.fedorafamily.model.KidPolicy
import dev.darkv.fedorafamily.model.Mark
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.model.OpLog
import dev.darkv.fedorafamily.model.Replica
import dev.darkv.fedorafamily.model.policyFor
import dev.darkv.fedorafamily.model.reasonText
import dev.darkv.fedorafamily.net.AppRelease
import dev.darkv.fedorafamily.net.CHUNK
import dev.darkv.fedorafamily.net.DEFAULT_PORT
import dev.darkv.fedorafamily.net.Frame
import dev.darkv.fedorafamily.net.HubHandshake
import dev.darkv.fedorafamily.net.ICON_MAX
import dev.darkv.fedorafamily.net.KID_PICTURE_SELF
import dev.darkv.fedorafamily.net.kidPictureKey
import dev.darkv.fedorafamily.net.iconWins
import dev.darkv.fedorafamily.net.Link
import dev.darkv.fedorafamily.net.MODE_AUTH
import dev.darkv.fedorafamily.net.MODE_INVITE
import dev.darkv.fedorafamily.net.MODE_JOIN
import dev.darkv.fedorafamily.net.MODE_PAIR
import dev.darkv.fedorafamily.net.isHomeAddress
import dev.darkv.fedorafamily.net.checkKnock
import dev.darkv.fedorafamily.net.wsServe
import dev.darkv.fedorafamily.net.Msg
import dev.darkv.fedorafamily.net.PeerKid
import dev.darkv.fedorafamily.net.ROLE_KID
import dev.darkv.fedorafamily.net.ROLE_PARENT
import dev.darkv.fedorafamily.net.ROLE_PENDING
import dev.darkv.fedorafamily.net.ROLE_REMOVED
import dev.darkv.fedorafamily.net.TALK_SINCE
import dev.darkv.fedorafamily.net.VOICE_HOPS
import dev.darkv.fedorafamily.net.b64
import dev.darkv.fedorafamily.net.iconParts
import dev.darkv.fedorafamily.net.inviteKey
import dev.darkv.fedorafamily.net.newId
import dev.darkv.fedorafamily.net.fetchKidsRelease
import dev.darkv.fedorafamily.net.newInviteCode
import dev.darkv.fedorafamily.net.newerVersion
import dev.darkv.fedorafamily.net.randomBytes
import dev.darkv.fedorafamily.net.unb64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

private const val MAX_APK = 2L * 1024 * 1024 * 1024
private val FILE_ID = Regex("[A-Za-z0-9_-]{6,40}")

/** Whether a parent's talking reaches a kid's device: see [Hub.talkTo]. */
enum class TalkWay { OK, OFFLINE, OLD_KID, OLD_HUB }

/** Which copy of the family a hub is. */
enum class HubRole { ADMIN, PARENT, HOME }

/** What a hub needs from the device it runs on: a phone, or the home server. */
interface HubHost {
    /** Where the hub keeps its files. */
    val dir: File
    /** Makes the hub findable on the local network. */
    fun announce(port: Int) {}
    /** Ways in besides TCP, such as Bluetooth on a phone. Runs on its own thread until the hub stops. */
    fun listen(serve: (Link) -> Unit) {}
    /** Tells the parent at this device about something a kid did. */
    fun attention(title: String, text: String) {}
    fun log(text: String) {}
}

/**
 * The family hub. Each of the family's copies runs one: the admin's device, the other parent's device and the home
 * hub. Each keeps a full copy of the family. Kids' devices connect to the home hub first and to a parent's device
 * when it is out of reach; the copies pass their changes on to each other whenever they are connected.
 *
 * The connections this hub makes to other hubs are the subclass's ([PhoneHub] dials; the home hub only answers).
 * They come in through [outgoingUp], [outgoingFrame] and [outgoingDown].
 */
abstract class Hub(protected val host: HubHost, val role: HubRole, private val tcpPort: Int = DEFAULT_PORT) {
    private val dir = host.dir
    private val logFile = JsonFile(File(dir, "oplog.json"), OpLog.serializer()) { OpLog() }
    private val replica = Replica(loadLog())
    /** What kids' devices reported: kept apart from the family, because it isn't a decision anyone made. */
    private val softFile = JsonFile(File(dir, "kids.json"), MapSerializer(String.serializer(), PeerKid.serializer())) { emptyMap() }
    @Volatile private var soft: Map<String, PeerKid> = softFile.load().mapValues { it.value.copy(online = false) }

    /** Null while a copy that isn't the admin's has no family yet. */
    val family = MutableStateFlow<Family?>(null)
    /** The family's other copies this hub is in touch with, directly or through the home hub, by id. */
    val connected = MutableStateFlow<Set<String>>(emptySet())
    val apks = File(dir, "apks").apply { mkdirs() }
    /** App icons from the kids' devices, by package. Kept apart from the family, which travels on every change. */
    private val iconFile = JsonFile(File(dir, "icons.json"), MapSerializer(String.serializer(), String.serializer())) { emptyMap() }
    val icons = MutableStateFlow(iconFile.load())
    /** When each icon came from a kid's device, so that copies of the family agree on the newest. */
    private val iconAtFile = JsonFile(File(dir, "icon-times.json"), MapSerializer(String.serializer(), Long.serializer())) { emptyMap() }
    private var iconAt = iconAtFile.load()
    val port = MutableStateFlow(0)
    private val releaseFile = JsonFile(File(dir, "release.json"), AppRelease.serializer()) { AppRelease("", "") }
    /** The newest Family Kids on GitHub, from this hub's own check or another copy's. Null until one is known. */
    val kidsRelease = MutableStateFlow(releaseFile.load().takeIf { it.version.isNotEmpty() })

    protected val state get() = replica.state
    val isAdmin get() = role == HubRole.ADMIN

    /** This device's id in the family, "" while it has none. */
    abstract val selfId: String

    /** The ids of the family's copies, this one's among them. */
    private fun replicas(f: Family = state) =
        (listOf(f.adminId) + f.parents.map { it.id } + listOfNotNull(f.home?.id)).filter { it.isNotEmpty() }.toSet()

    private fun others() = replicas() - selfId

    private fun loadLog(): OpLog {
        var log = logFile.load()
        // Version 0.6 and earlier kept the family in family.json, with what the kids' devices reported in it.
        val old = File(dir, "family.json")
        if (role == HubRole.ADMIN && log.base.name.isEmpty() && log.ops.isEmpty() && old.exists()) {
            val f = JsonFile(old, Family.serializer()) { Family() }.load()
            log = OpLog(base = f.copy(kids = f.kids.map { it.copy(installed = emptyList(), status = null, online = false) }))
            val s = f.kids.associate { it.id to PeerKid(it.status, it.installed, System.currentTimeMillis()) }
            JsonFile(File(dir, "kids.json"), MapSerializer(String.serializer(), PeerKid.serializer())) { emptyMap() }.save(s)
            logFile.save(log)
            old.renameTo(File(dir, "family-0.6.json"))
        }
        if (role == HubRole.ADMIN && log.base.adminId.isEmpty()) {
            log = log.copy(base = log.base.copy(adminId = newId()))
            logFile.save(log)
        }
        return log
    }

    // ---- The family as shown and as changed

    /** Whether the copy [id] is connected here, or to the home hub while this hub is. */
    fun isConnected(id: String) = peers.any { it.id == id } || peers.any { id in it.online }

    /** The family with what the kids' devices reported, and who is connected. */
    private fun view(): Family? {
        val f = state
        if (role != HubRole.ADMIN && f.name.isEmpty()) return null
        val s = soft
        return f.copy(
            kids = f.kids.map { k ->
                val r = s[k.id]
                k.copy(installed = r?.installed.orEmpty(), status = r?.status, online = kidOnline(k.id))
            },
            parents = f.parents.map { it.copy(online = isConnected(it.id)) },
            home = f.home?.let { it.copy(online = isConnected(it.id)) },
        )
    }

    private fun kidOnline(id: String, except: Session? = null) =
        sessions.containsKey(id) || peers.any { it !== except && id in it.there }

    private fun refresh() {
        connected.value = others().filter(::isConnected).toSet()
        family.value = view()
    }

    /** The name a change made on this device goes by. */
    private val myName
        get() = when (role) {
            HubRole.ADMIN -> state.admin.ifBlank { "Admin" }
            HubRole.PARENT -> state.parents.firstOrNull { it.id == selfId }?.name ?: "A parent"
            HubRole.HOME -> state.home?.name ?: "Home hub"
        }

    /** A change made on this device, by a parent here. */
    fun mutate(m: Mutation) = commit(resolve(m), myName)

    /** Fills in what only this device knows, so that the change comes out the same on the other copies. */
    private fun resolve(m: Mutation): Mutation = when (m) {
        is Mutation.AddBonus -> m.pkg?.let { p -> m.copy(label = soft[m.kid]?.installed?.firstOrNull { it.pkg == p }?.label ?: p) } ?: m
        is Mutation.GrantWish -> {
            val pkg = state.kid(m.kid)?.wishes?.firstOrNull { it.id == m.wish }?.pkg.orEmpty()
            m.copy(installed = soft[m.kid]?.installed?.any { it.pkg == pkg && pkg.isNotEmpty() } == true && m.play.isBlank())
        }
        is Mutation.CreateInvite -> m.copy(code = newInviteCode())
        else -> m
    }

    @Synchronized
    protected fun commit(m: Mutation, who: String) {
        val self = selfId
        if (self.isEmpty()) return
        val before = state
        val op = replica.local(self, who, m, System.currentTimeMillis(), LocalDate.now().toString())
        if (others().isEmpty()) replica.compact(null, 0)
        logFile.save(replica.log)
        published(before)
        for (p in peers) p.post { p.link.send(Msg.Ops(listOf(op), replica.log.clock)) }
        cutRemoved()
    }

    /** Cuts off a copy that was removed, once it has been sent the change that says so. */
    private fun cutRemoved() {
        val f = state
        if (f.name.isEmpty()) return
        val keep = replicas(f)
        for (p in peers) if (p.id.isNotEmpty() && p.id !in keep) p.post { p.link.close() }
    }

    /** After the family changed: tell everyone who needs to know. */
    private fun published(before: Family) {
        val now = state
        refresh()
        if (before.name.isNotEmpty()) attention(before, now)
        for (s in sessions.values) if (now.kid(s.id) == null) s.link.close() else s.push(now)
        // A device that was waiting reconnects when its line drops, and then hears the decision.
        for ((id, link) in waiting) if (now.requests.none { it.id == id }) link.close()
        val commands = { f: Family -> f.kids.flatMap { it.commands } }
        if (commands(before) != commands(now)) {
            sweepApks(now)
            val have = files()
            for (p in peers) p.post { p.link.send(Msg.Files(have)) }
        }
        if (role != HubRole.ADMIN && selfId in replicas(before) && selfId !in replicas(now)) {
            forget() // removed by the admin
            return
        }
        changed(before, now)
    }

    /** After the family changed, for the subclass. */
    protected open fun changed(before: Family, now: Family) {}

    /** Lets the parent here know what the kids asked for, whichever hub heard it. */
    private fun attention(before: Family, now: Family) {
        var any = false
        fun tell(title: String, text: String) { any = true; host.attention(title, text) }
        for (r in now.requests) if (before.requests.none { it.id == r.id })
            tell("${r.name} wants to join", "Check the code ${r.code} on their device, then approve or reject.")
        for (k in now.kids) {
            val b = before.kid(k.id) ?: continue
            for (a in k.appRequests) if (b.appRequests.none { it.pkg == a.pkg }) tell("${k.name} installed ${a.label}", "It stays blocked until you allow it.")
            val t = k.timeRequest
            if (t != null && t != b.timeRequest) tell("${k.name} asks for more time", "${t.minutes} more minutes today" + reasonText(t.reason).let { r -> if (r.isEmpty()) "." else ": $r." })
            for (w in k.wishes) if (b.wishes.none { it.id == w.id }) tell("${k.name} asks for ${w.label}", "Allow it, or say not now.")
            for (c in k.claims) if (b.claims.none { it.id == c.id }) now.chores.firstOrNull { it.id == c.chore }?.let { ch ->
                tell("${k.name} did a task", "${ch.title}. Say yes to give ${ch.minutes} minutes.")
            }
            for (w in k.siteWishes) if (b.siteWishes.none { it.site == w.site }) tell("${k.name} asks for ${w.site}", "Allow it, or say not now.")
        }
        if (any) attended()
    }

    /** After something a parent should hear about, for the subclass: the home hub wakes the phones that are away. */
    protected open fun attended() {}

    /** This copy was removed from the family, or never let in: start over. */
    @Synchronized
    fun forget() {
        replica.adopt(Family(), emptyMap(), 0)
        logFile.save(replica.log)
        soft = emptyMap()
        softFile.save(soft)
        for (s in sessions.values) s.link.close()
        for (s in peers) s.link.close()
        forgotten()
        refresh()
    }

    protected open fun forgotten() {}

    private fun files() = apks.listFiles().orEmpty().filter { it.name.endsWith(".apk") }.map { it.name.removeSuffix(".apk") }

    private fun sweepApks(f: Family) {
        val wanted = f.kids.flatMap { it.commands }.map { it.fileId + ".apk" }.toSet()
        val old = System.currentTimeMillis() - 3600_000
        apks.listFiles()?.forEach { if (it.name !in wanted && (it.name.endsWith(".apk") || it.lastModified() < old)) it.delete() }
    }

    // ---- Connections

    protected inner class Session(val link: Link, val id: String) {
        private val out = Executors.newSingleThreadExecutor()
        @Volatile var sentPolicy: KidPolicy? = null
        var upload: OutputStream? = null
        var uploadFile: File? = null
        var uploaded = 0L
        /** Files on their way to the other copy. */
        val sending = ConcurrentHashMap.newKeySet<String>()
        /** Kids' devices connected to the other copy, as it last said. */
        val there: MutableSet<String> = ConcurrentHashMap.newKeySet()
        /** The family's copies connected to the other copy, as it last said. */
        @Volatile var online: Set<String> = emptySet()
        /** The other copy passes on talking ([Msg.Voice]), as it said. */
        @Volatile var talk = false

        fun post(work: () -> Unit) {
            try { out.execute { try { work() } catch (_: Exception) { link.close() } } } catch (_: Exception) {}
        }

        /** Sends a kid's device its rules when they changed. */
        fun push(f: Family) = post {
            f.kid(id)?.let {
                val p = f.policyFor(it)
                if (p != sentPolicy) { sentPolicy = p; link.send(Msg.Policy(p)) }
            }
        }

        fun end() {
            link.close()
            out.shutdown()
            try { upload?.close() } catch (_: Exception) {}
            uploadFile?.delete()
        }
    }

    private val sessions = ConcurrentHashMap<String, Session>()
    private val peers = CopyOnWriteArrayList<Session>()
    private val waiting = ConcurrentHashMap<String, Link>()

    init {
        family.value = view()
    }

    @Volatile private var running = false

    open fun start() {
        if (running) return
        running = true
        refresh()
        thread("hub-tcp") { serveTcp() }
        thread("hub-more") { host.listen(::serve) }
        thread("hub-releases") {
            Thread.sleep(30_000)
            while (running) {
                learnRelease(fetchKidsRelease())
                Thread.sleep(6 * 3600_000L)
            }
        }
        thread("hub-ping") {
            var n = 0
            while (running) {
                Thread.sleep(15_000)
                (sessions.values + peers).forEach { s -> s.post { s.link.send(Msg.Ping) } }
                waiting.values.forEach { it.trySend(Msg.Ping) }
                // Now and then, so each copy learns what the others have and can fold its log.
                if (++n % 20 == 0) for (p in peers) sendSync(p)
            }
        }
    }

    protected fun thread(name: String, work: () -> Unit) = Thread(work, name).apply { isDaemon = true; start() }

    private fun serveTcp() {
        val s = try { ServerSocket(tcpPort) } catch (_: Exception) { ServerSocket(0) }
        port.value = s.localPort
        host.announce(s.localPort)
        while (running) {
            val c = try { s.accept() } catch (_: Exception) { break }
            c.tcpNoDelay = true
            c.soTimeout = 45_000
            thread("hub-client") { serve(Link(c.getInputStream(), c.getOutputStream(), c, "Wi-Fi")) }
        }
    }

    /** Whether [id] is one of the family's other copies, which may call this hub as such. */
    protected open fun knowsReplica(id: String) = id in others()

    /** The secrets the copy [id] may prove when it calls this hub. */
    protected open fun replicaSecrets(id: String): List<ByteArray> {
        val f = state
        f.parents.firstOrNull { it.id == id }?.let { return listOf(unb64(it.secret)) }
        // The admin's device calls the other parent's with that parent's secret.
        if (id == f.adminId && role == HubRole.PARENT) f.parents.firstOrNull { it.id == selfId }?.let { return listOf(unb64(it.secret)) }
        return emptyList()
    }

    /** Every secret the device [id] may prove itself with: a kid's device, one asking to join, a removed one or a copy. */
    protected fun secretsOf(id: String, f: Family = state): List<ByteArray> {
        if (id.isEmpty() || id == selfId) return emptyList()
        val kid = f.kid(id)
        return listOfNotNull(
            kid?.secret, kid?.nextSecret?.takeIf { it.isNotEmpty() }, f.requests.firstOrNull { it.id == id }?.secret,
            f.removed.firstOrNull { it.id == id }?.secret,
        ).map(::unb64) + if (knowsReplica(id)) replicaSecrets(id) else emptyList()
    }

    // ---- The internet port

    @Volatile private var internetSocket: ServerSocket? = null
    /** Whether the port for the internet is open. */
    val internetOpen get() = internetSocket != null

    /**
     * Opens [port] for devices out of the home, through a proxy: a WebSocket per device, after a knock only the
     * family's devices can make (see Ws.kt). Then the usual handshake, which takes known devices only.
     */
    @Synchronized
    protected fun openInternet(port: Int): Boolean {
        if (internetSocket != null) return true
        val s = try { ServerSocket(port) } catch (e: Exception) {
            host.log("Couldn't open port $port for the internet: ${e.message}")
            return false
        }
        internetSocket = s
        thread("hub-internet") {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: Exception) { break }
                c.tcpNoDelay = true
                thread("hub-internet-client") {
                    wsServe(c) { k -> checkKnock(k, System.currentTimeMillis()) { id -> secretsOf(id) } }?.let(::serve)
                }
            }
        }
        return true
    }

    @Synchronized
    protected fun closeInternet() {
        try { internetSocket?.close() } catch (_: Exception) {}
        internetSocket = null
    }

    /** A new home hub being paired with the admin's device. Only the home hub takes these. */
    protected open fun pair(hs: HubHandshake, link: Link) = hs.refuse("mode")

    protected fun serve(link: Link) {
        try {
            val hs = HubHandshake(link)
            val id = hs.hello.id
            val f = state
            val now = System.currentTimeMillis()
            val me = selfId
            // New devices and hubs join on the home network only: from the internet, only known devices get in. A link
            // through the internet port counts as the internet even when the proxy in front of it is at home.
            if (hs.hello.mode != MODE_AUTH && (link.remote || !isHomeAddress(link.remoteHost))) return hs.refuse("lan")
            when (hs.hello.mode) {
                MODE_INVITE -> {
                    // The admin's invite, taken by the admin's device or the home hub. There is one other parent at most.
                    if (role == HubRole.PARENT || f.name.isEmpty() || f.parents.isNotEmpty()) return hs.refuse("code")
                    val invite = f.invites.firstOrNull { it.expires > now && hs.proves(inviteKey(it.code)) }
                    if (invite == null) {
                        commit(Mutation.InviteFailed(), myName)
                        return hs.refuse("code")
                    }
                    val name = hs.auth.name.take(40).ifBlank { invite.name }.ifBlank { "Parent" }
                    commit(Mutation.AddParent(id, name, hs.auth.device.take(60), b64(hs.newSecret), invite.code), myName)
                    hs.accept(inviteKey(invite.code), ROLE_PARENT, me)
                    runPeer(Session(link, id))
                }
                MODE_PAIR -> pair(hs, link)
                MODE_JOIN -> {
                    if (f.name.isEmpty() || f.requests.size >= 10) return hs.refuse("busy")
                    if (f.kid(id) != null || id in replicas(f)) return hs.refuse("exists")
                    val name = hs.auth.name.take(40).ifBlank { "Kid" }
                    commit(Mutation.KidJoin(JoinRequest(id, name, hs.auth.device.take(60), b64(hs.newSecret), hs.code, now)), name)
                    hs.accept(hs.newSecret, ROLE_PENDING, me)
                    hold(id, link)
                }
                MODE_AUTH -> {
                    if (id == me) return hs.refuse("self")
                    val kid = f.kid(id)
                    val request = f.requests.firstOrNull { it.id == id }
                    val isPeer = knowsReplica(id)
                    val secrets = secretsOf(id, f)
                    if (secrets.isEmpty()) return hs.refuse("unknown")
                    val secret = secrets.firstOrNull { hs.proves(it) } ?: return hs.refuse("auth")
                    when {
                        kid != null -> {
                            // The device has moved on to its new secret.
                            if (kid.nextSecret.isNotEmpty() && b64(secret) == kid.nextSecret) commit(Mutation.KidSecret(id), kid.name)
                            hs.accept(secret, ROLE_KID, me)
                            runKid(Session(link, id))
                        }
                        isPeer -> { hs.accept(secret, ROLE_PARENT, me); runPeer(Session(link, id)) }
                        request != null -> { hs.accept(secret, ROLE_PENDING, me); hold(id, link) }
                        else -> hs.accept(secret, ROLE_REMOVED, me)
                    }
                }
                else -> hs.refuse("mode")
            }
        } catch (_: Exception) {
        } finally {
            link.close()
        }
    }

    private fun hold(id: String, link: Link) {
        waiting.put(id, link)?.close()
        try {
            while (true) link.read()
        } finally {
            waiting.remove(id, link)
        }
    }

    /**
     * Icons from a kid's device (with [at] null: they are new now) or from another hub, with the times it sent.
     * Only newer ones are kept and passed on, and never back to [from].
     */
    @Synchronized
    private fun addIcons(add: Map<String, String>, at: Map<String, Long>?, from: Session? = null) {
        val now = System.currentTimeMillis()
        val times = HashMap<String, Long>()
        val fresh = add.filter { (pkg, png) ->
            if (pkg.length > 255 || png.length > ICON_MAX) return@filter false
            val mineAt = iconAt[pkg] ?: 0
            val t = if (at == null) maxOf(now, mineAt + 1) else at[pkg] ?: 0
            iconWins(png, t, icons.value[pkg], mineAt).also { if (it) times[pkg] = t }
        }
        if (fresh.isEmpty()) return
        icons.value = icons.value + fresh
        iconAt = iconAt + times.filterValues { it > 0 }
        iconFile.save(icons.value)
        iconAtFile.save(iconAt)
        for (p in peers) if (p !== from) sendIcons(p, fresh)
    }

    /** In parts, so that no frame gets too big. */
    private fun sendIcons(s: Session, all: Map<String, String>) {
        val at = iconAt
        s.post { for (part in iconParts(all)) s.link.send(Msg.Icons(part, part.keys.mapNotNull { k -> at[k]?.let { k to it } }.toMap())) }
    }

    // ---- Kids' devices

    private fun runKid(s: Session) {
        sessions.put(s.id, s)?.link?.close()
        try {
            kidChanged(s.id) { it }
            s.push(state)
            rekey(s)
            while (true) {
                val frame = s.link.read()
                frame.msg?.let { fromKid(s, it) }
            }
        } finally {
            s.end()
            if (sessions.remove(s.id, s)) kidChanged(s.id) { it }
        }
    }

    /** After a parent or the home hub was removed, the kid's device gets a new secret, from its next connection on. */
    private fun rekey(s: Session) {
        val k = state.kid(s.id) ?: return
        if (!k.rekey) return
        if (k.nextSecret.isEmpty()) commit(Mutation.KidNextSecret(k.id, b64(randomBytes(32))), k.name)
        val secret = state.kid(s.id)?.nextSecret.orEmpty()
        if (secret.isNotEmpty()) s.post { s.link.send(Msg.Rekey(secret)) }
    }

    /** What the copy at [target] should hear about kid [id]: online means connected here or at another copy. */
    private fun kidFor(target: Session, id: String) = soft[id]?.copy(online = kidOnline(id, except = target))

    private fun tellKid(id: String, except: Session? = null) {
        for (p in peers) if (p !== except) kidFor(p, id)?.let { k -> p.post { p.link.send(Msg.KidState(id, k)) } }
    }

    /** Changes what a kid's device reported, and tells the other copies. */
    @Synchronized
    private fun kidChanged(id: String, change: (PeerKid) -> PeerKid) {
        val old = soft[id] ?: PeerKid()
        val new = change(old).copy(online = sessions.containsKey(id))
        if (new != old) {
            soft = soft + (id to new)
            softFile.save(soft)
        }
        tellKid(id)
        refresh()
    }

    private fun fromKid(s: Session, m: Msg) {
        val now = System.currentTimeMillis()
        val name = state.kid(s.id)?.name ?: "Kid"
        when (m) {
            is Msg.Inventory -> {
                kidChanged(s.id) { it.copy(installed = m.apps.take(2000), installedAt = now) }
                val missing = m.apps.map { it.pkg }.filter { it !in icons.value }.take(500)
                if (missing.isNotEmpty()) s.post { s.link.send(Msg.WantIcons(missing)) }
            }
            // App icons, and the kid's own picture filed under its id. A kid's device can't set another kid's picture.
            is Msg.Icons -> addIcons(m.icons.filterKeys { !it.startsWith("kid:") } +
                listOfNotNull((m.icons[KID_PICTURE_SELF] ?: m.icons[kidPictureKey(s.id)])?.let { kidPictureKey(s.id) to it }), at = null)
            is Msg.Status -> {
                kidChanged(s.id) { it.copy(status = m.status.copy(at = now)) }
                autoUpdate()
                // An emergency code it took while out of touch goes into the log once.
                val code = m.status
                if (code.codeAt > (state.kid(s.id)?.lastCode ?: Long.MAX_VALUE) && code.codeMin > 0)
                    commit(Mutation.KidUsedCode(s.id, code.codeAt, code.codeMin), name)
            }
            is Msg.Installed -> commit(Mutation.KidInstalled(s.id, m.app), name)
            is Msg.AskTime -> commit(Mutation.KidAskTime(s.id, m.minutes, m.reason), name)
            is Msg.DidChore -> commit(Mutation.KidDidChore(s.id, m.chore), name)
            is Msg.WentOffline -> if (m.to > m.from) commit(Mutation.KidWentOffline(s.id, m.from, m.to), name)
            is Msg.AskApp -> commit(Mutation.KidAskApp(s.id, m.label, m.pkg, m.note), name)
            is Msg.AskSite -> commit(Mutation.KidAskSite(s.id, m.site, m.note), name)
            is Msg.CommandResult -> if (state.kid(s.id)?.commands?.any { it.id == m.id } == true)
                commit(Mutation.KidResult(s.id, m.id, m.ok, m.pkg, m.text.take(200)), name)
            is Msg.FileGet -> if (FILE_ID.matches(m.id)) thread("hub-file") { sendFile(s, m.id) }
            // A kid answers a parent's device, and nobody else: not the home hub, not another kid.
            is Msg.Voice -> if (m.to in parentDevices()) passVoice(m.copy(from = s.id, name = name, hops = 0), from = s)
            else -> {}
        }
    }

    private fun sendFile(s: Session, id: String) {
        val f = File(apks, "$id.apk")
        try {
            // Not here (yet): the device tries again later, maybe at another hub.
            if (!f.exists()) { s.link.send(Msg.FileEnd(id, false)); return }
            s.link.send(Msg.FileBegin(id, f.length()))
            val buf = ByteArray(CHUNK)
            f.inputStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) s.link.sendChunk(buf, n)
                }
            }
            s.link.send(Msg.FileEnd(id, true))
        } catch (_: Exception) {
            s.link.close()
        }
    }

    // ---- Talking: push-to-talk between a parent's device and a kid's, passed from hub to hub like the changes are

    /** The parents' devices, which a kid's device may answer. */
    private fun parentDevices(f: Family = state) = (listOf(f.adminId) + f.parents.map { it.id }).filter { it.isNotEmpty() }.toSet()

    /** Whether kid [id]'s device hears talking: Family Kids [TALK_SINCE] or newer. */
    private fun kidTalks(id: String) = !newerVersion(TALK_SINCE, soft[id]?.status?.version.orEmpty())

    /** Whether talking can reach kid [id] from here, and if not, why not. */
    fun talkTo(id: String): TalkWay = when {
        !kidOnline(id) -> TalkWay.OFFLINE
        !kidTalks(id) -> TalkWay.OLD_KID
        sessions.containsKey(id) || peers.any { it.talk && id in it.there } -> TalkWay.OK
        else -> TalkWay.OLD_HUB
    }

    /** A piece of what the parent at this device says to kid [kid]; false when it can't reach the kid now. */
    fun talk(kid: String, talkId: String, seq: Int, audio: String, end: Boolean): Boolean {
        if (state.kid(kid) == null || (seq == 0 && talkTo(kid) != TalkWay.OK)) return false
        return passVoice(Msg.Voice(talkId, kid, selfId, myName, seq, audio, end), from = null)
    }

    /** Talking for the parent at this device, from a kid's device. */
    protected open fun heardVoice(m: Msg.Voice) {}

    /**
     * Passes talking on towards [Msg.Voice.to]: this device's parent, a kid's device connected here, or the copy that
     * has it connected; never back to where it came [from]. Only to copies and kids' devices that understand it.
     */
    private fun passVoice(m: Msg.Voice, from: Session?): Boolean {
        if (m.to == selfId) { heardVoice(m); return true }
        sessions[m.to]?.let { k ->
            if (k === from || !kidTalks(m.to)) return false
            k.post { k.link.send(m) }
            return true
        }
        val p = peers.firstOrNull { it !== from && it.talk && it.id == m.to }
            ?: peers.firstOrNull { it !== from && it.talk && (m.to in it.there || m.to in it.online) }
            ?: return false
        p.post { p.link.send(m) }
        return true
    }

    // ---- The family's other copies

    private val outgoing = ConcurrentHashMap<Link, Session>()

    /** A connection this hub made to the copy [id] is up. */
    fun outgoingUp(link: Link, id: String) {
        val s = Session(link, id)
        outgoing[link] = s
        runPeerStart(s)
    }

    fun outgoingFrame(link: Link, frame: Frame) {
        outgoing[link]?.let { fromPeer(it, frame) }
    }

    fun outgoingDown(link: Link) {
        outgoing.remove(link)?.let { endPeer(it) }
    }

    /** A copy that connected here: runs until the connection drops. */
    protected fun runPeer(s: Session) {
        runPeerStart(s)
        try {
            while (true) fromPeer(s, s.link.read())
        } finally {
            endPeer(s)
        }
    }

    private fun sendSync(s: Session, fresh: Boolean = false) {
        val msg = synchronized(this) { Msg.Sync(replica.vv, replica.log.clock, fresh, replica.log.marks - s.id) }
        s.post { s.link.send(msg) }
    }

    private fun runPeerStart(s: Session) {
        peers.add(s)
        peersChanged()
        sendSync(s, fresh = state.name.isEmpty())
        val have = files()
        s.post {
            for (id in soft.keys) kidFor(s, id)?.let { s.link.send(Msg.KidState(id, it)) }
            s.link.send(Msg.Files(have))
        }
        sendIcons(s, icons.value)
    }

    private fun endPeer(s: Session) {
        s.end()
        if (peers.remove(s)) peersChanged()
    }

    /** Who is connected here changed: the other copies hear it, and the kids it reaches. */
    private fun peersChanged() {
        val ids = peers.map { it.id }.filter { it.isNotEmpty() }.distinct()
        val r = kidsRelease.value
        for (p in peers) p.post { p.link.send(Msg.Online(ids - p.id, r, talk = true)) }
        refresh()
    }

    /**
     * When the admin allowed it, sends the newest Family Kids to every kid's device that has an older one. Devices from
     * before 0.14.0 don't say their version and are left to the admin.
     */
    private fun autoUpdate() {
        val f = state
        val r = kidsRelease.value ?: return
        if (!f.autoUpdate || r.url.isBlank()) return
        for (k in f.kids) {
            val has = soft[k.id]?.status?.version.orEmpty()
            if (has.isNotEmpty() && newerVersion(r.version, has) && k.autoVersion != r.version)
                commit(Mutation.AutoUpdate(k.id, r.version, r.url), myName)
        }
    }

    /** A Family Kids release this hub heard of: kept if it is newer, passed on, and told to the admin. */
    private fun learnRelease(found: AppRelease?) {
        val r = found ?: return
        if (r.version.isEmpty()) return
        synchronized(this) {
            val known = kidsRelease.value
            // The same release with the Family Parents link it was passed on without (by a hub before 0.19.0) counts too.
            val fuller = known != null && known.version == r.version && known.parents.isEmpty() && r.parents.isNotEmpty()
            if (known != null && !newerVersion(r.version, known.version) && !fuller) return
            kidsRelease.value = r
            releaseFile.save(r)
        }
        peersChanged()
        autoUpdate()
        if (isAdmin && !state.autoUpdate && state.kids.any { k -> newerVersion(r.version, soft[k.id]?.status?.version.orEmpty()) })
            host.attention("Family Kids ${r.version} is out", "Tap Update next to a kid's name in Family Parents to update their device.")
    }

    private fun fromPeer(s: Session, frame: Frame) {
        frame.chunk?.let { receiveChunk(s, it) }
        when (val m = frame.msg) {
            is Msg.Sync -> synchronized(this) {
                replica.seen(m.clock)
                if (s.id.isNotEmpty()) replica.note(s.id, Mark(m.vv, m.clock))
                for ((id, mark) in m.marks) if (id != selfId) replica.note(id, mark)
                val ops = if (m.fresh) null else replica.missing(m.vv)
                if (ops == null) {
                    // The other side is new, or misses changes that are only in this side's starting point now.
                    if (state.name.isNotEmpty()) {
                        val snap = Msg.Snapshot(state, replica.vv, replica.log.clock)
                        s.post { s.link.send(snap) }
                    }
                } else if (ops.isNotEmpty()) {
                    val clock = replica.log.clock
                    s.post { for (part in ops.chunked(100)) s.link.send(Msg.Ops(part, clock)) }
                }
                replica.compactFor(others())
                logFile.save(replica.log)
            }
            is Msg.Ops -> synchronized(this) {
                val before = state
                replica.seen(m.clock)
                val fresh = replica.merge(m.ops)
                if (fresh.isNotEmpty()) {
                    logFile.save(replica.log)
                    published(before)
                    // Passed on, so a change reaches every copy through the home hub.
                    val clock = replica.log.clock
                    for (p in peers) if (p !== s) p.post { p.link.send(Msg.Ops(fresh, clock)) }
                    cutRemoved()
                }
                sendSync(s)
            }
            is Msg.Snapshot -> synchronized(this) {
                // A copy takes the family whole only while it has none yet; the admin's always has one.
                if (role == HubRole.ADMIN || state.name.isNotEmpty()) return
                val before = state
                replica.adopt(m.family, m.vv, m.clock)
                logFile.save(replica.log)
                published(before)
                sendSync(s)
            }
            is Msg.Online -> {
                s.online = m.ids.toSet()
                s.talk = m.talk
                refresh()
                if (m.kids != null) thread("hub-release") { learnRelease(m.kids) }
            }
            is Msg.KidState -> synchronized(this) {
                val mine = soft[m.kid]
                val k = m.state
                val wasThere = m.kid in s.there
                if (k.online) s.there.add(m.kid) else s.there.remove(m.kid)
                // Whichever report is newer wins, for the rules' count and for the list of apps each.
                val status = listOfNotNull(mine?.status, k.status).maxByOrNull { it.at }
                val newer = (k.installedAt > (mine?.installedAt ?: 0))
                val merged = PeerKid(
                    status, if (newer) k.installed else mine?.installed.orEmpty(),
                    if (newer) k.installedAt else mine?.installedAt ?: 0, sessions.containsKey(m.kid),
                )
                if (merged != mine) { soft = soft + (m.kid to merged); softFile.save(soft) }
                if (merged != mine || wasThere != k.online) tellKid(m.kid, except = s)
                refresh()
            }
            is Msg.Icons -> addIcons(m.icons, m.at, from = s)
            is Msg.Voice -> if (m.hops < VOICE_HOPS) passVoice(m.copy(hops = m.hops + 1), from = s)
            is Msg.Files -> {
                val wanted = state.kids.flatMap { it.commands }.map { it.fileId }.filter { it.isNotEmpty() }.toSet()
                for (id in files()) if (id in wanted && id !in m.have && s.sending.add(id)) thread("hub-file") {
                    try { sendFile(s, id) } finally { s.sending.remove(id) }
                }
            }
            is Msg.FileBegin -> if (FILE_ID.matches(m.id) && m.size in 1..MAX_APK) {
                try { s.upload?.close() } catch (_: Exception) {}
                s.uploadFile?.delete()
                s.uploadFile = File(apks, "${m.id}.part").also { s.upload = it.outputStream().buffered() }
                s.uploaded = 0
            }
            is Msg.FileEnd -> {
                val part = s.uploadFile
                try { s.upload?.close() } catch (_: Exception) {}
                s.upload = null
                s.uploadFile = null
                if (m.ok && part != null && part.name == "${m.id}.part" && part.renameTo(File(apks, "${m.id}.apk"))) {
                    // Kids' devices that couldn't get the file here before hear about the install again.
                    for (k in sessions.values) { k.sentPolicy = null; k.push(state) }
                } else part?.delete()
            }
            else -> {}
        }
    }

    private fun receiveChunk(s: Session, data: ByteArray) {
        val out = s.upload ?: return
        s.uploaded += data.size
        if (s.uploaded > MAX_APK) throw java.io.IOException("Too big")
        out.write(data)
    }

    /**
     * This device's addresses on the local network, for typing into another device by hand: Wi-Fi, Ethernet and
     * hotspot only. Mobile data, VPN and container addresses can't be reached from the family's other devices.
     */
    open fun addresses(): List<String> = try {
        val far = listOf(
            "rmnet", "ccmni", "pdp", "ppp", "tun", "ipsec", "dummy", "v4-", "clat", "radio", "seth",
            "docker", "br-", "veth", "virbr", "cni", "flannel", "tailscale", "zt", "wg",
        )
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { i -> i.isUp && !i.isLoopback && !i.isPointToPoint && far.none { i.name.startsWith(it) } }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().map { it.hostAddress ?: "" }
            .filter { it.isNotEmpty() }
    } catch (_: Exception) {
        emptyList()
    }
}
