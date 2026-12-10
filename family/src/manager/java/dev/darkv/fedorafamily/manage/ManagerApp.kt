package dev.darkv.fedorafamily.manage

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import dev.darkv.fedorafamily.net.cleanHubUrl
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import dev.darkv.fedorafamily.ui.KidPicture
import dev.darkv.fedorafamily.net.kidPictureKey
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.darkv.fedorafamily.model.policyFor
import dev.darkv.fedorafamily.model.DayState
import dev.darkv.fedorafamily.model.dayUsed
import dev.darkv.fedorafamily.model.active
import dev.darkv.fedorafamily.model.kidDay
import dev.darkv.fedorafamily.model.AppMode
import dev.darkv.fedorafamily.model.AppRule
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.AppWish
import dev.darkv.fedorafamily.model.Kid
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.model.dayIndex
import dev.darkv.fedorafamily.model.daysFor
import dev.darkv.fedorafamily.model.minutesText
import dev.darkv.fedorafamily.model.reasonText
import dev.darkv.fedorafamily.net.AppRelease
import dev.darkv.fedorafamily.net.Conn
import dev.darkv.fedorafamily.net.newerVersion
import dev.darkv.fedorafamily.net.cleanCode
import dev.darkv.fedorafamily.ui.connText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import dev.darkv.fedorafamily.ui.Dim
import dev.darkv.fedorafamily.ui.Initial
import dev.darkv.fedorafamily.ui.Panel
import dev.darkv.fedorafamily.ui.SectionTitle
import dev.darkv.fedorafamily.ui.Warn
import dev.darkv.fedorafamily.ui.duration
import java.time.LocalDate

/** Where the user is: "" for home, "apps" for the family's app rules, or a kid's id. */
@Composable
fun ManagerApp(c: Controller) {
    val family by c.family.collectAsStateWithLifecycle()
    val link by c.link.collectAsStateWithLifecycle()
    val note by c.note.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf("") }
    val f = family
    val snack = remember { androidx.compose.material3.SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val actions = remember(c) { Actions(c, snack, scope) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        androidx.compose.runtime.CompositionLocalProvider(LocalActions provides actions) {
        Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 640.dp)) {
                if (f == null) {
                    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Dim(link.ifEmpty { "Looking for the family hub…" }, Modifier.padding(24.dp), TextAlign.Center)
                    }
                } else {
                    val kid = f.kid(page)
                    BackHandler(page.isNotEmpty()) { page = "" }
                    when {
                        kid != null -> KidPage(c, f, kid, note) { page = "" }
                        page == "apps" -> FamilyAppsPage(c, f) { page = "" }
                        page == "time" -> FamilyTimePage(c, f) { page = "" }
                        page == "routines" -> RoutinesPage(c, f) { page = "" }
                        page == "web" -> FamilyWebPage(c, f) { page = "" }
                        page == "chores" -> ChoresPage(c, f) { page = "" }
                        page == "family" -> FamilyPage(c, f) { page = "" }
                        else -> Home(c, f, link, note) { page = it }
                    }
                }
                androidx.compose.material3.SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(12.dp))
            }
        }
        }
    }
}

/** A request's first line, with the kid's picture so the list reads at a glance. */
@Composable
private fun Asker(k: Kid, icons: Map<String, String>, title: String, sub: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        KidPicture(k.name, icons[kidPictureKey(k.id)], 40)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            if (sub.isNotEmpty()) Dim(sub)
        }
    }
}

/** "just now", "5 min ago", "2 h ago", "yesterday", or "" for no time. */
fun agoText(at: Long): String {
    if (at <= 0) return ""
    val m = (System.currentTimeMillis() - at) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 24 * 60 -> "${m / 60} h ago"
        m < 48 * 60 -> "yesterday"
        else -> "${m / (24 * 60)} days ago"
    }
}

/**
 * A device as people know it: "Samsung Galaxy Tab (SM-X230)" rather than "samsung SM-X230". Android only tells the
 * maker and the model number, so a model it doesn't recognise keeps its number, with the maker's name tidied up.
 */
fun deviceName(raw: String): String {
    val t = raw.trim()
    if (t.isEmpty()) return ""
    val maker = t.substringBefore(' ').lowercase()
    val model = t.substringAfter(' ', "").trim()
    if (model.startsWith("sdk_gphone") || model.startsWith("sdk_google")) return "Android emulator"
    val brand = when (maker) {
        "samsung" -> "Samsung"; "honor" -> "Honor"; "huawei" -> "Huawei"; "google" -> "Google"; "xiaomi" -> "Xiaomi"
        "lenovo" -> "Lenovo"; "oneplus" -> "OnePlus"; "motorola" -> "Motorola"; "oppo" -> "OPPO"; "realme" -> "realme"
        else -> maker.replaceFirstChar { it.uppercase() }
    }
    if (model.isEmpty()) return brand
    if (maker == "samsung") {
        val kind = when {
            model.startsWith("SM-X") || model.startsWith("SM-T") || model.startsWith("SM-P") -> "Galaxy Tab"
            model.startsWith("SM-S") || model.startsWith("SM-G") || model.startsWith("SM-A") || model.startsWith("SM-N") || model.startsWith("SM-F") || model.startsWith("SM-M") -> "Galaxy phone"
            else -> null
        }
        if (kind != null) return "Samsung $kind ($model)"
    }
    // Models that already start with the maker's name ("Pixel 8" is fine, "Lenovo TB-X606F" too).
    return if (model.lowercase().startsWith(maker)) model else "$brand $model"
}

/** One line about how a kid's device is doing right now. */
/** The time now, looked at again every half minute, so what runs out stops showing. */
@Composable
fun rememberNow(): Long {
    val now by androidx.compose.runtime.produceState(System.currentTimeMillis()) {
        while (true) { kotlinx.coroutines.delay(30_000); value = System.currentTimeMillis() }
    }
    return now
}

/** The device is open for a while whatever its rules say: until when, and whether by an emergency code. */
data class OpenFor(val until: Long, val byCode: Boolean)

fun openFor(kid: Kid, now: Long): OpenFor? {
    val s = kid.status
    val code = if (s != null && s.codeUntil > now && s.codeAt >= kid.codesEnd) s.codeUntil else 0L
    val until = maxOf(code, kid.unlockUntil)
    return if (until > now) OpenFor(until, code >= kid.unlockUntil) else null
}

fun statusLine(f: Family, kid: Kid): String {
    val s = kid.status ?: return if (kid.online) "Connected" else "Hasn't connected yet"
    val p = f.policyFor(kid).active(System.currentTimeMillis())
    val today = kidDay(p.days, System.currentTimeMillis()).date
    val used = if (s.day == today.toString()) dayUsed(p, DayState(usedSec = s.usedSec, windowSec = s.windowSec)) else 0
    val limit = p.days.getOrNull(dayIndex(today))?.limitMin ?: -1
    val usedText = (if (kid.guest.on) "Guest used " else "Used ") + duration(used) + if (limit >= 0) " of ${minutesText(limit + s.bonusMin)}" else " today"
    val now = System.currentTimeMillis()
    val open = openFor(kid, now)
    val state = when {
        open != null -> (if (open.byCode) "Opened with an emergency code" else "Unlocked by a parent") +
            " until ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(open.until))} · $usedText"
        kid.locked -> "Locked by a parent"
        !s.locked -> usedText
        s.reason == "LIMIT" -> "Locked · time is up ($usedText)"
        s.reason == "SCHEDULE" -> "Locked · outside its hours"
        s.reason == "NO_TIME_TODAY" -> "Locked · no screen time today"
        s.reason == "OFFLINE" -> "Locked · out of touch too long"
        s.reason == "BREAK" -> "On a break · $usedText"
        else -> "Locked"
    }
    if (kid.online) return state
    // When it was last heard from tells "asleep a few minutes" apart from "gone since yesterday".
    val ago = (System.currentTimeMillis() - s.at) / 60_000
    val seen = when {
        s.at <= 0 -> ""
        ago < 1 -> " · last seen just now"
        ago < 60 -> " · last seen $ago min ago"
        ago < 24 * 60 -> " · last seen ${ago / 60} h ago"
        else -> " · last seen ${ago / (24 * 60)} days ago"
    }
    return "$state · out of reach$seen"
}

@Composable
private fun Home(c: Controller, f: Family, link: String, note: String, open: (String) -> Unit) {
    val icons by c.icons.collectAsStateWithLifecycle()
    val release by c.kidsRelease.collectAsStateWithLifecycle()
    val act = LocalActions.current
    var details by remember { mutableStateOf(false) }
    var updateFor by remember { mutableStateOf<Kid?>(null) }
    updateFor?.let { k -> release?.let { r -> UpdateDialog(c, f, k, r) { updateFor = null } } }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp)) {
                Text(f.name.ifEmpty { "Family" }, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                ConnectionChip(f, link) { details = true }
                if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
            }
        }

        item { ParentsUpdate(release) }

        if (f.requests.isNotEmpty()) {
            item { SectionTitle("Wants to join") }
            items(f.requests, key = { "r" + it.id }) { r ->
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Initial(r.name)
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(r.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                            Dim(deviceName(r.device))
                        }
                        Text(r.code.chunked(3).joinToString(" "), fontFamily = FontFamily.Monospace, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                    Dim("Approve only if their device shows the same code.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ c.send(Mutation.Approve(r.id, r.name)) }) { Text("Approve") }
                        OutlinedButton({ c.send(Mutation.Reject(r.id)) }) { Text("Reject") }
                    }
                }
            }
        }

        val asking = f.kids.filter { it.timeRequest != null }
        if (asking.isNotEmpty()) {
            item { SectionTitle("Asking for more time") }
            items(asking, key = { "t" + it.id }) { k ->
                val minutes = k.timeRequest!!.minutes
                Panel {
                    val why = reasonText(k.timeRequest!!.reason).replaceFirstChar { ch -> ch.uppercase() }
                    Asker(k, icons, "${k.name} asks for ${minutesText(minutes)} more", listOf(why, agoText(k.timeRequest!!.at)).filter { it.isNotEmpty() }.joinToString(" · "))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ c.send(Mutation.AddBonus(k.id, minutes)) }) { Text("Give ${minutesText(minutes)}") }
                        OutlinedButton({ c.send(Mutation.DismissTimeRequest(k.id)) }) { Text("Not now") }
                    }
                }
            }
        }


        val wishes = f.kids.flatMap { k -> k.wishes.map { k to it } }
        if (wishes.isNotEmpty()) {
            item { SectionTitle("Asking for an app") }
            items(wishes, key = { "w" + it.first.id + it.second.id }) { (k, w) ->
                Panel {
                    Asker(k, icons, "${k.name} asks for ${w.label}", listOf(w.note.takeIf { it.isNotBlank() }?.let { "\u201C$it\u201D" }.orEmpty(), agoText(w.at)).filter { it.isNotEmpty() }.joinToString(" · "))
                    val there = k.installed.any { it.pkg == w.pkg }
                    Dim(if (there) "It's on their device and blocked. Yes allows it." else "Yes allows it and opens it in Google Play on their device to install.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ c.send(Mutation.GrantWish(k.id, w.id)) }) { Text("Allow") }
                        OutlinedButton({ c.send(Mutation.DenyWish(k.id, w.id)) }) { Text("Not now") }
                    }
                }
            }
        }

        val siteWishes = f.kids.flatMap { k -> k.siteWishes.map { k to it } }
        if (siteWishes.isNotEmpty()) {
            item { SectionTitle("Asking for a site") }
            items(siteWishes, key = { "sw" + it.first.id + it.second.id }) { (k, w) ->
                Panel {
                    Asker(k, icons, "${k.name} asks for ${w.site}", listOf(w.note.takeIf { it.isNotBlank() }?.let { "\u201C$it\u201D" }.orEmpty(), agoText(w.at)).filter { it.isNotEmpty() }.joinToString(" · "))
                    Dim("Yes opens it in Chrome on their device, with every address under it.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ c.send(Mutation.SetSite(k.id, w.site, true)) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) { Text("Allow") }
                        OutlinedButton({ c.send(Mutation.SetSite(k.id, w.site, true, endOfToday())) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) { Text("Today") }
                        OutlinedButton({ c.send(Mutation.DismissSiteRequest(k.id, w.site)) }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) { Text("Not now") }
                    }
                }
            }
        }

        val claims = f.kids.flatMap { k -> k.claims.mapNotNull { cl -> f.chores.firstOrNull { it.id == cl.chore }?.let { Triple(k, cl, it) } } }
        if (claims.isNotEmpty()) {
            item { SectionTitle("Did a task") }
            items(claims, key = { "c" + it.second.id }) { (k, cl, ch) ->
                Panel {
                    Asker(k, icons, "${k.name}: ${ch.emoji} ${ch.title}", agoText(cl.at))
                    Dim("Say yes to give ${minutesText(ch.minutes)} today.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ c.send(Mutation.AnswerClaim(k.id, cl.id, true)) }) { Text("Yes, +${minutesText(ch.minutes)}") }
                        OutlinedButton({ c.send(Mutation.AnswerClaim(k.id, cl.id, false)) }) { Text("Not yet") }
                    }
                }
            }
        }

        val installed = f.kids.flatMap { k -> k.appRequests.map { k to it } }
        if (installed.isNotEmpty()) {
            item { SectionTitle("Installed by a kid") }
            items(installed, key = { "i" + it.first.id + it.second.pkg }) { (k, app) ->
                Panel {
                    Asker(k, icons, "${k.name} installed ${app.label}", "")
                    Dim("It stays blocked until you allow it.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ c.send(Mutation.SetKidApp(k.id, app.pkg, AppRule(AppMode.ALLOWED))) }) { Text("Allow") }
                        OutlinedButton({ c.send(Mutation.DismissAppRequest(k.id, app.pkg)) }) { Text("Keep blocked") }
                        TextButton({ c.send(Mutation.Uninstall(k.id, app.pkg, app.label)) }) { Text("Uninstall", color = Warn) }
                    }
                }
            }
        }

        item { SectionTitle("Kids") }
        if (f.kids.isEmpty()) item {
            Panel { Dim("No kids yet. Install Family Kids on a kid's device, open it and tap Ask to join. The request shows up here to approve.") }
        }
        items(f.kids, key = { "k" + it.id }) { k ->
            val now = rememberNow()
            Panel(Modifier.clickable { open(k.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KidPicture(k.name, icons[kidPictureKey(k.id)], 46)
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(k.name, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                            if (k.guest.on) GuestTag()
                            if (c.admin) UpdateTag(k, release) { updateFor = k }
                        }
                        Dim(statusLine(f, k))
                    }
                    Text("›", Modifier.padding(start = 8.dp).clearAndSetSemantics {}, fontSize = 26.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Tighter than usual and never wrapping, so the three fit on one line on a narrow phone; with large
                    // text they move to a second line instead.
                    val tight = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    FilledTonalButton({ act.bonus(k, 15) }, contentPadding = tight) { Text("+15 min", maxLines = 1, softWrap = false) }
                    FilledTonalButton({ act.bonus(k, 30) }, contentPadding = tight) { Text("+30 min", maxLines = 1, softWrap = false) }
                    // While it is open for a while (by a parent or an emergency code), the button ends that.
                    val open = openFor(k, maxOf(now, System.currentTimeMillis())) != null
                    OutlinedButton({ if (open) act.lockAgain(k) else act.lock(k, !k.locked) }, contentPadding = tight) {
                        Text(if (open) "Lock again" else if (k.locked) "Unlock" else "Lock now", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        item { SectionTitle("Rules for all kids") }
        item { AllKids("Apps for all kids", "Which apps every kid can use, unless a kid has their own rule.") { open("apps") } }
        item { AllKids("Time for all kids", "Hours, daily time and breaks, unless a kid has their own.") { open("time") } }
        item { AllKids("Websites for all kids", webText(f.web) + if (f.sites.isEmpty()) "" else " · ${f.sites.size} site" + if (f.sites.size == 1) "" else "s") { open("web") } }
        item {
            val today = LocalDate.now().toString()
            val next = f.plans.filter { it.to >= today }.minByOrNull { it.from }
            AllKids(
                "Routines and calendar",
                if (next == null) "School days, holidays, a sick day: other hours and apps on the dates you pick."
                else "Next: ${f.routine(next.routine)?.title ?: "a routine"}, ${planKids(f, next)}, ${datesText(next)}",
            ) { open("routines") }
        }
        item {
            AllKids(
                "Tasks to earn time",
                if (f.chores.isEmpty()) "Kids say they did a task, you say yes, they get the minutes." else f.chores.joinToString { it.emoji + " " + it.title },
            ) { open("chores") }
        }

        item { SectionTitle("Family") }
        item {
            val now = System.currentTimeMillis()
            AllKids(
                "Parents and home hub",
                when {
                    c.admin && f.parents.isEmpty() && f.invites.none { it.expires > now } -> "Invite the other parent" + if (f.home == null) ", add a home hub" else ""
                    else -> (listOf(f.admin.ifEmpty { "Admin" }) + f.parents.map { it.name }).joinToString(" and ") +
                        if (f.home != null) " · home hub" else ""
                },
            ) { open("family") }
        }
        item { Spacer(Modifier.padding(12.dp)) }
    }

    if (details) AlertDialog(
        onDismissRequest = { details = false },
        title = { Text("Connection") },
        text = { Text(link.ifEmpty { "Looking for the family's devices…" }) },
        confirmButton = { TextButton({ details = false }) { Text("OK") } },
    )
}

/**
 * How this phone is connected, at a glance: all well, or what is out of reach. The details (addresses to type into a
 * device that can't find the hub) are a tap away.
 */
@Composable
private fun ConnectionChip(f: Family, link: String, onClick: () -> Unit) {
    val h = f.home
    val (text, ok) = when {
        h != null && h.online -> "✓ Connected through the home hub" to true
        h != null -> "⚠ Home hub out of reach · tap for details" to false
        else -> "✓ This phone is the family's hub · tap for its address" to true
    }
    androidx.compose.material3.AssistChip(
        onClick, { Text(text, fontSize = 13.sp) }, Modifier.padding(top = 6.dp),
        colors = androidx.compose.material3.AssistChipDefaults.assistChipColors(
            labelColor = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else Warn,
        ),
    )
}

/** The parents, the home hub, and the family's name: set up once, rarely changed. */
@Composable
fun FamilyPage(c: Controller, f: Family, onBack: () -> Unit) {
    var inviting by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var removeParent by remember { mutableStateOf<String?>(null) }
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { PageHeader("Family", f.name, onBack) }
        if (f.home != null || c.admin) {
            item { SectionTitle("Home hub") }
            item { HomeHubPanel(c, f) }
        }

        item { SectionTitle("Parents") }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Initial(f.admin.ifEmpty { "Admin" })
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(f.admin.ifEmpty { "Admin" }, fontWeight = FontWeight.SemiBold)
                        Dim("Admin")
                    }
                }
                for (p in f.parents) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Initial(p.name)
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.SemiBold)
                            Dim(deviceName(p.device) + if (p.online) " · connected" else "")
                        }
                        if (c.admin) TextButton({ removeParent = p.id }) { Text("Remove") }
                    }
                }
                val now = System.currentTimeMillis()
                for (i in f.invites.filter { it.expires > now }) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(i.code.chunked(4).joinToString(" "), fontFamily = FontFamily.Monospace, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            Dim("Invite for ${i.name.ifEmpty { "a parent" }}. Type it into Family Parents on their phone within ${((i.expires - now) / 60_000 + 1)} min.")
                        }
                        TextButton({ c.send(Mutation.RevokeInvite(i.code)) }) { Text("Cancel") }
                    }
                }
                // Two parents: the admin and one more.
                if (c.admin && f.parents.isEmpty() && f.invites.none { it.expires > now }) {
                    FilledTonalButton({ inviting = true }) { Text("Invite the other parent") }
                    Dim(
                        if (f.home != null) "They join at the home hub, so your device doesn't have to be around. Their device gets its own copy of the family, and either of you can control the kids."
                        else "Their device gets its own copy of the family, and either of you can control the kids without the other's device. Your devices share changes whenever they reach each other.",
                    )
                }
            }
        }
        item { SectionTitle("Updates") }
        item { UpdatesPanel(c, f) }
        if (c.admin) item {
            Panel(Modifier.clickable { renaming = true }) {
                Text("Family name and your name", fontWeight = FontWeight.SemiBold)
                Dim("${f.name} · ${f.admin}")
            }
        }
        item { Spacer(Modifier.padding(12.dp)) }
    }

    if (inviting) NameDialog("Invite the other parent", "Their name", "", "Create invite", { inviting = false }) {
        c.send(Mutation.CreateInvite(it)); inviting = false
    }
    if (renaming) FamilySetup(f, "Save", { renaming = false }) { name, admin ->
        c.send(Mutation.RenameFamily(name, admin)); renaming = false
    }
    removeParent?.let { id ->
        val p = f.parents.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { removeParent = null },
            title = { Text("Remove ${p?.name}?") },
            text = { Text("Their device can no longer see or change anything. Each kid's device gets a new secret the next time it connects to this device, and from then on the removed device can't reach it either.") },
            confirmButton = { TextButton({ c.send(Mutation.RemoveParent(id)); removeParent = null }) { Text("Remove", color = Warn) } },
            dismissButton = { TextButton({ removeParent = null }) { Text("Keep") } },
        )
    }
}

/**
 * The home hub: always on at home, so the kids' devices are never out of reach while the parents are out. The admin
 * pairs one here; while it is out of reach the parents' devices are the hubs, as without one.
 */
@Composable
private fun HomeHubPanel(c: Controller, f: Family) {
    val conn by c.homeConn.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var away by remember { mutableStateOf(false) }
    val h = f.home
    Panel {
        if (h == null) {
            Text("Add a home hub", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Dim("A home hub runs on a computer that is always on at home, such as a NAS. Kids' devices and both parents' devices connect to it, so the kids' devices stay in reach when you're out. Your devices take over while it is off.")
            val text = connText(conn, "the home hub")
            if (text.isNotEmpty() && conn !is Conn.Idle) Text(text, color = if (conn is Conn.Failed) Warn else MaterialTheme.colorScheme.primary, fontSize = 14.sp)
            FilledTonalButton({ adding = true }) { Text("Add a home hub") }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(h.name, fontWeight = FontWeight.SemiBold)
                    Dim(
                        if (h.online && (conn as? Conn.Online)?.via == "Internet") "Connected over the internet · ${h.url.removePrefix("wss://")}"
                        else if (h.online) "Connected" + h.addresses.firstOrNull()?.let { " · $it" }.orEmpty()
                        else "Out of reach. The parents' devices are the hubs until it's back.",
                    )
                }
                if (c.admin) TextButton({ editing = true }) { Text("Addresses") }
            }
            Dim(if (h.url.isEmpty()) "Away from home: off. Devices reach it on the home network only." else "Away from home: ${h.url}")
            if (c.admin) Row {
                TextButton({ away = true }) { Text("Away from home") }
                TextButton({ removing = true }) { Text("Remove the home hub", color = Warn) }
            }
        }
    }
    if (adding) {
        var address by remember { mutableStateOf("") }
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add a home hub") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Open the home hub's page (port 47616) or its log. Type its address and the code it shows.")
                    OutlinedTextField(
                        address, { address = it.trim() }, label = { Text("Address, such as 192.168.1.10") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                    OutlinedTextField(
                        code, { code = cleanCode(it).take(8) }, label = { Text("Code") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    )
                }
            },
            confirmButton = { TextButton({ c.pairHome(address, code); adding = false }, enabled = address.isNotEmpty() && code.length == 8) { Text("Pair") } },
            dismissButton = { TextButton({ adding = false }) { Text("Cancel") } },
        )
    }
    if (editing && h != null) {
        var list by remember { mutableStateOf(h.addresses.joinToString(", ")) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Home hub addresses") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Where the devices look for it, first one first, separated by commas. Add a Tailscale address to reach it from your phone when you're out.")
                    OutlinedTextField(list, { list = it }, singleLine = false)
                }
            },
            confirmButton = {
                TextButton({
                    c.send(Mutation.SetHome(h.id, h.name, list.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }))
                    editing = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ editing = false }) { Text("Cancel") } },
        )
    }
    if (away && h != null) {
        var url by remember { mutableStateOf(h.url) }
        val clean = cleanHubUrl(url)
        AlertDialog(
            onDismissRequest = { away = false },
            title = { Text("Away from home") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Kids' devices and parents' phones can reach the home hub over the internet, so rules, requests and time keep flowing when they're out.")
                    Dim("Put the hub behind your own proxy (such as Caddy, Nginx Proxy Manager or Cloudflare Tunnel), sending WebSockets to the hub's port 47617. Or set PUBLIC_DOMAIN for the hub, and forward port 443 on the router to it: the hub then gets its own certificate. See the home hub guide.")
                    Dim("Only devices already in the family get in this way, after a check made with their own secret. Joining and pairing stay on the home Wi-Fi.")
                    OutlinedTextField(
                        url, { url = it.trim() }, label = { Text("Address, such as wss://family.example.com") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                        isError = url.isNotEmpty() && clean.isEmpty(),
                        supportingText = { if (url.isNotEmpty() && clean.isEmpty()) Text("Type a wss:// address") },
                    )
                }
            },
            confirmButton = {
                TextButton({ c.send(Mutation.SetHome(h.id, h.name, h.addresses, url = clean)); away = false }, enabled = url.isEmpty() || clean.isNotEmpty()) {
                    Text(if (url.isEmpty() && h.url.isNotEmpty()) "Turn off" else "Save")
                }
            },
            dismissButton = { TextButton({ away = false }) { Text("Cancel") } },
        )
    }
    if (removing && h != null) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Remove the home hub?") },
        text = { Text("It forgets the family and shows a new code to pair with. Each kid's device gets a new secret the next time it connects, since the home hub knew them all.") },
        confirmButton = { TextButton({ c.send(Mutation.RemoveHome(h.id)); removing = false }) { Text("Remove", color = Warn) } },
        dismissButton = { TextButton({ removing = false }) { Text("Keep") } },
    )
}

@Composable
fun NameDialog(title: String, label: String, initial: String, action: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it.take(40) }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton({ onDone(name.trim()) }, enabled = name.isNotBlank()) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun FamilySetup(f: Family, action: String, onDismiss: (() -> Unit)?, onBack: (() -> Unit)? = null, onDone: (String, String) -> Unit) {
    var name by remember { mutableStateOf(f.name) }
    var admin by remember { mutableStateOf(f.admin) }
    AlertDialog(
        onDismissRequest = { onDismiss?.invoke() },
        title = { Text(if (onDismiss == null) "Set up your family" else "Family") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onDismiss == null) Text("This device becomes the family's admin. Kids' devices connect to it over your Wi-Fi or Bluetooth, and you can invite the other parent, whose device can then control the kids too.")
                OutlinedTextField(name, { name = it.take(40) }, label = { Text("Family name") }, singleLine = true)
                OutlinedTextField(admin, { admin = it.take(40) }, label = { Text("Your name") }, singleLine = true)
            }
        },
        confirmButton = { TextButton({ onDone(name.trim(), admin.trim()) }, enabled = name.isNotBlank() && admin.isNotBlank()) { Text(action) } },
        dismissButton = {
            if (onDismiss != null) TextButton(onDismiss) { Text("Cancel") }
            else if (onBack != null) TextButton(onBack) { Text("Back") }
        },
    )
}

@Composable
fun PageHeader(title: String, subtitle: String, onBack: () -> Unit, picture: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onBack, Modifier.semantics { contentDescription = "Back" }) { Text("‹", Modifier.clearAndSetSemantics {}, fontSize = 30.sp) }
        if (picture != null) { picture(); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            if (subtitle.isNotEmpty()) Dim(subtitle)
        }
        Spacer(Modifier.width(4.dp))
    }
}

/** A kid asking for an app. Yes allows it for that kid, and installs it from Google Play if it isn't there yet. */
@Composable
private fun AllKids(title: String, text: String, onClick: () -> Unit) {
    Panel(Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Dim(text)
            }
            Text("›", Modifier.padding(start = 8.dp).clearAndSetSemantics {}, fontSize = 26.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Whether [k]'s device runs an older Family Kids than [r], with no update on its way. */
fun needsUpdate(k: Kid, r: AppRelease?) =
    r != null && k.status != null && newerVersion(r.version, k.status!!.version) && !updating(k, r)

fun updating(k: Kid, r: AppRelease?) = r != null && k.commands.any { it.url == r.url }

/** Next to a kid's name: a newer Family Kids is out for their device, or on its way to it. */
/** Shows that a guest is using the kid's device. */
@Composable
fun GuestTag() {
    Surface(Modifier.padding(start = 8.dp), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.tertiaryContainer) {
        Text(
            "👋 Guest", Modifier.padding(horizontal = 8.dp, vertical = 3.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }
}

@Composable
private fun UpdateTag(k: Kid, r: AppRelease?, onClick: () -> Unit) {
    val busy = updating(k, r)
    if (!busy && !needsUpdate(k, r)) return
    Surface(
        Modifier.padding(start = 8.dp).then(if (busy) Modifier else Modifier.clickable(onClick = onClick)),
        shape = MaterialTheme.shapes.small,
        color = if (busy) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primaryContainer,
    ) {
        Text(
            if (busy) "Updating…" else "Update ${r!!.version}", Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = if (busy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

/** The admin approves a new Family Kids for one kid's device, or for every kid's device that needs it. */
@Composable
private fun UpdateDialog(c: Controller, f: Family, k: Kid, r: AppRelease, onDone: () -> Unit) {
    val all = f.kids.filter { needsUpdate(it, r) }
    fun update(kids: List<Kid>) {
        for (kid in kids) c.send(Mutation.Install(kid.id, "Family Kids ${r.version}", url = r.url))
        onDone()
    }
    val has = k.status?.version.orEmpty().ifEmpty { "an older version" }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Family Kids ${r.version}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("A new version of Family Kids is out. ${k.name}'s device has $has.")
                Dim(
                    "The device downloads it from GitHub and installs it. Tablets set up as device owner update by " +
                        "themselves; on others someone taps Update on the tablet the first time.",
                )
                TextButton({ c.send(Mutation.SetAutoUpdate(true)); update(all.ifEmpty { listOf(k) }) }, contentPadding = PaddingValues(0.dp)) {
                    Text("Update all, and from now on by themselves")
                }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                Button({ update(listOf(k)) }) { Text("Update ${k.name}") }
                if (all.size > 1) TextButton({ update(all) }) { Text("Update all kids (${all.size})") }
            }
        },
        dismissButton = { TextButton(onDone) { Text("Not now") } },
    )
}

/**
 * A newer Family Parents than this one: it installs by itself where Android allows that without a tap, and otherwise
 * says so here with an Update button. Nothing shows while this one is the newest.
 */
@Composable
private fun ParentsUpdate(r: AppRelease?) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val state by dev.darkv.fedorafamily.hub.SelfUpdate.state.collectAsStateWithLifecycle()
    if (!dev.darkv.fedorafamily.hub.SelfUpdate.available(ctx, r)) return
    val allowed = remember(rememberResumed()) { dev.darkv.fedorafamily.hub.SelfUpdate.allowed(ctx) }
    Panel {
        Text("Family Parents ${r!!.version} is out", fontWeight = FontWeight.SemiBold)
        Dim(
            when {
                state.isNotEmpty() -> state
                !allowed -> "To update from here, allow Family Parents to install apps. After the next update, later ones install by themselves."
                else -> "This phone has ${dev.darkv.fedorafamily.hub.SelfUpdate.version(ctx)}. Android asks once; after that, updates install by themselves."
            },
        )
        if (!allowed) FilledTonalButton({ try { ctx.startActivity(dev.darkv.fedorafamily.hub.SelfUpdate.allowIntent(ctx)) } catch (_: Exception) {} }) { Text("Allow") }
        else if (state.isEmpty() || state.startsWith("Couldn't")) Button({ dev.darkv.fedorafamily.hub.SelfUpdate.start(ctx, r) }) { Text("Update") }
    }
}

/** Updating the apps: Family Kids on the kids' devices by itself or by the admin's tap, and this phone's Family Parents. */
@Composable
private fun UpdatesPanel(c: Controller, f: Family) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Read again on coming back from Android's settings.
    val resumed = rememberResumed()
    val allowed = remember(resumed) { dev.darkv.fedorafamily.hub.SelfUpdate.allowed(ctx) }
    val silent = remember(resumed) { dev.darkv.fedorafamily.hub.SelfUpdate.silent(ctx) }
    Panel {
        Row(Modifier.clickable(enabled = c.admin) { c.send(Mutation.SetAutoUpdate(!f.autoUpdate)) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Update kids' devices by themselves", fontWeight = FontWeight.SemiBold)
                Dim(
                    if (f.autoUpdate) "A new Family Kids goes to every kid's device once it's out on GitHub."
                    else "When a new Family Kids is out, ${if (c.admin) "you" else "the admin"} tap Update next to each kid's name.",
                )
            }
            androidx.compose.material3.Switch(f.autoUpdate, { c.send(Mutation.SetAutoUpdate(it)) }, enabled = c.admin)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text("Family Parents on this phone", fontWeight = FontWeight.SemiBold)
        Dim(
            "Version ${dev.darkv.fedorafamily.hub.SelfUpdate.version(ctx)}. " + when {
                silent -> "New versions install by themselves."
                allowed -> "The next update asks once; later ones install by themselves."
                else -> "To update it from here, allow it to install apps."
            },
        )
        if (!allowed)
            TextButton({ try { ctx.startActivity(dev.darkv.fedorafamily.hub.SelfUpdate.allowIntent(ctx)) } catch (_: Exception) {} }, contentPadding = PaddingValues(0.dp)) { Text("Allow installing apps") }
    }
}

/** Changes each time the screen comes back to the front, for things that may have changed meanwhile in Android's settings. */
@Composable
fun rememberResumed(): Int {
    var n by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { n++; onPauseOrDispose {} }
    return n
}
