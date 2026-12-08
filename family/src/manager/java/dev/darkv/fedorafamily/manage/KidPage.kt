package dev.darkv.fedorafamily.manage

import dev.darkv.fedorafamily.ui.hoursText
import dev.darkv.fedorafamily.ui.KidPicture
import dev.darkv.fedorafamily.net.kidPictureKey
import dev.darkv.fedorafamily.model.policyFor
import dev.darkv.fedorafamily.model.DayState
import dev.darkv.fedorafamily.model.dayUsed
import dev.darkv.fedorafamily.model.active
import dev.darkv.fedorafamily.model.kidDay
import dev.darkv.fedorafamily.model.WEEKEND_CHOICES
import dev.darkv.fedorafamily.model.breaksFor
import dev.darkv.fedorafamily.model.BREAK_LENGTH_CHOICES
import dev.darkv.fedorafamily.model.BREAK_EVERY_CHOICES
import dev.darkv.fedorafamily.model.BreakRule
import dev.darkv.fedorafamily.model.OFFLINE_GRACE_CHOICES
import dev.darkv.fedorafamily.model.ASK_AFTER_LOCK_MIN
import dev.darkv.fedorafamily.model.unlimitedDays
import dev.darkv.fedorafamily.model.Essential
import dev.darkv.fedorafamily.model.essentialSuggestions
import dev.darkv.fedorafamily.model.DEFAULT_RING_VOLUME
import dev.darkv.fedorafamily.model.RING_MINUTES

import dev.darkv.fedorafamily.net.newId

import dev.darkv.fedorafamily.model.Chore

import dev.darkv.fedorafamily.model.KidStyle

import dev.darkv.fedorafamily.model.AppGroup
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.darkv.fedorafamily.net.unb64
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.darkv.fedorafamily.model.AppInfo
import dev.darkv.fedorafamily.model.AppMode
import dev.darkv.fedorafamily.model.AppRule
import dev.darkv.fedorafamily.model.CommandType
import dev.darkv.fedorafamily.model.DayRule
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.Kid
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.model.dayIndex
import dev.darkv.fedorafamily.model.minutesText
import dev.darkv.fedorafamily.model.playId
import dev.darkv.fedorafamily.model.daysFor
import dev.darkv.fedorafamily.model.ruleFor
import dev.darkv.fedorafamily.model.guestRuleFor
import dev.darkv.fedorafamily.net.releaseCode
import dev.darkv.fedorafamily.net.EMERGENCY_CHOICES
import dev.darkv.fedorafamily.net.EMERGENCY_VALID_MIN
import dev.darkv.fedorafamily.net.emergencyCode
import dev.darkv.fedorafamily.net.grownUpCode
import dev.darkv.fedorafamily.net.GROWN_UP_MIN
import dev.darkv.fedorafamily.model.codeMinute
import dev.darkv.fedorafamily.ui.DAYS
import dev.darkv.fedorafamily.ui.weekOrder
import dev.darkv.fedorafamily.ui.daysText
import dev.darkv.fedorafamily.ui.Dim
import dev.darkv.fedorafamily.ui.Initial
import dev.darkv.fedorafamily.ui.Panel
import dev.darkv.fedorafamily.ui.SectionTitle
import dev.darkv.fedorafamily.ui.Green
import dev.darkv.fedorafamily.ui.Warn
import dev.darkv.fedorafamily.ui.clock
import dev.darkv.fedorafamily.ui.duration
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

@Composable
fun KidPage(c: Controller, f: Family, kid: Kid, note: String, onBack: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        val icons by c.icons.collectAsStateWithLifecycle()
        PageHeader(kid.name, deviceName(kid.device), onBack) { KidPicture(kid.name, icons[kidPictureKey(kid.id)], 52) }
        // Each tab as wide as its name, scrolling sideways when they don't fit, so no name is ever cut short on a
        // narrow phone or with large text.
        androidx.compose.material3.PrimaryScrollableTabRow(tab, containerColor = Color.Transparent, edgePadding = 4.dp) {
            listOf("Today", "Time", "Apps", "Web", "Guest", "Install", "Settings").forEachIndexed { i, t ->
                Tab(tab == i, { tab = i }, text = { Text(t, maxLines = 1, softWrap = false) })
            }
        }
        when (tab) {
            0 -> TodayTab(c, f, kid)
            1 -> TimeTab(c, f, kid)
            2 -> AppsTab(c, f, kid)
            3 -> WebTab(c, f, kid)
            4 -> GuestTab(c, f, kid)
            5 -> InstallTab(c, kid, note)
            else -> SettingsTab(c, f, kid, onBack)
        }
    }
}

private val pad = PaddingValues(16.dp)
private val gap = Arrangement.spacedBy(10.dp)

@Composable
private fun TodayTab(c: Controller, f: Family, kid: Kid) {
    val act = LocalActions.current
    val s = kid.status
    // The rules as they are now, with the calendar's routine; and the kid's day, still yesterday while its hours run past midnight.
    val now = System.currentTimeMillis()
    val p = f.policyFor(kid).active(now)
    val today = kidDay(p.days, now).date
    val fresh = s != null && s.day == today.toString()
    val used = if (fresh) dayUsed(p, DayState(usedSec = s!!.usedSec, windowSec = s.windowSec)) else 0
    val rule = p.days[dayIndex(today)]
    val limit = if (rule.limitMin < 0) -1 else (rule.limitMin + (if (fresh) s!!.bonusMin else 0)) * 60

    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = gap) {
        if (kid.guest.on) item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("👋 Guest mode is on", fontWeight = FontWeight.SemiBold)
                        Dim("The time below is the guest's. ${kid.name}'s own day comes back when you turn it off.")
                    }
                    TextButton({ c.send(Mutation.SetGuest(kid.id, false)) }) { Text("Turn off") }
                }
            }
        }
        item {
            Panel {
                Text(duration(used).replaceFirstChar { it.uppercase() }, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                Dim(
                    (if (limit >= 0) "of ${minutesText(limit / 60)} today" else "today, no daily limit") +
                        " · open ${hoursText(rule.open, rule.close)}",
                )
                if (limit > 0) LinearProgressIndicator(
                    { (used.toFloat() / limit).coerceIn(0f, 1f) },
                    Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                )
                Text(statusLine(f, kid), fontWeight = FontWeight.SemiBold)
                p.on?.let { Text(routineOnText(it), fontWeight = FontWeight.SemiBold) }
                if (s != null && s.at > 0) Dim("Last heard from at ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.at))}")
            }
        }
        if (s != null && s.homeLost) item {
            Panel {
                Text(
                    "Family home is no longer this device's home screen: another launcher was made the default. Family Kids brings " +
                        "Family home back whenever it opens, but to fix it open Family Kids on the device, For grown-ups, and tap " +
                        "Use it under Family home screen. Setting the device up as device owner keeps Family home for good.",
                    color = Warn, fontSize = 14.sp,
                )
            }
        }
        unlimitedWarning(f, kid)?.let { w -> item { Panel { Text(w, color = Warn, fontSize = 14.sp) } } }
        if (s != null && !s.usageAccess) item {
            Panel { Text("Usage access is off on this device, so time can't be counted and apps can't be blocked. Open Family Kids on it to fix this.", color = Warn) }
        } else if (s != null && !s.deviceOwner && !(s.overlay && s.guarded)) item {
            Panel {
                Text(
                    if (!s.overlay) "This device can't put its lock screen over other apps. Open Family Kids on it and allow \"Display over other apps\"."
                    else "Family Kids can be uninstalled from this device. Open it there and allow \"Protect from removal\".",
                    color = Warn, fontSize = 14.sp,
                )
            }
        }
        item { SectionTitle("Bonus time today") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in listOf(15, 30, 60)) FilledTonalButton({ act.bonus(kid, m) }) { Text("+${minutesText(m)}") }
            }
        }
        item { LockPanel(c, kid) }
        item { UnlockPanel(c, kid) }
        if (kid.secret.isNotEmpty()) item { RingPanel(c, kid) }
        if (!kid.guest.on) item { AskingPanel(c, listOf(kid), forAll = false) }

        val apps = if (fresh) s!!.appSec.entries.filter { it.value >= 60 }.sortedByDescending { it.value }.take(8) else emptyList()
        if (apps.isNotEmpty()) {
            item { SectionTitle("Most used today") }
            item {
                Panel {
                    for ((pkg, sec) in apps) Row {
                        Text(kid.installed.firstOrNull { it.pkg == pkg }?.label ?: pkg, Modifier.weight(1f))
                        Dim(duration(sec))
                    }
                }
            }
        }
        if (kid.log.isNotEmpty()) {
            item { SectionTitle("Activity") }
            item {
                Panel {
                    for (e in kid.log.take(12)) Column {
                        Text(e.text, fontSize = 15.sp)
                        Dim(whenText(e.at))
                    }
                }
            }
        }
    }
}

/**
 * Opening the device for a while whatever its hours, time and breaks say: from here while it is in touch, or with an
 * emergency code read out to the kid while it isn't. Either can be ended early.
 */
/**
 * The device's lock as it really is. While it is open for a while (by a parent or an emergency code) the one button
 * is Lock again, which ends that and brings back whatever held before: a parent's lock, its hours, its time.
 */
@Composable
private fun LockPanel(c: Controller, kid: Kid) {
    val act = LocalActions.current
    val now = rememberNow()
    val open = openFor(kid, maxOf(now, System.currentTimeMillis()))
    if (open != null) Panel {
        Text("🔓 Open until ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(open.until))}", fontWeight = FontWeight.SemiBold)
        Dim(
            (if (open.byCode) "With an emergency code." else "Unlocked by a parent.") +
                " Lock again and it goes back to " + (if (kid.locked) "your lock." else "its usual hours and time."),
        )
        Button({ act.lockAgain(kid) }) { Text("Lock again") }
    }
    else if (kid.locked) Button({ act.lock(kid, false) }) { Text("Unlock the device") }
    else OutlinedButton({ act.lock(kid, true) }) { Text("Lock the device now") }
}

@Composable
private fun UnlockPanel(c: Controller, kid: Kid) {
    var coding by remember { mutableStateOf(false) }
    Panel {
        Text("Open outside its hours", fontWeight = FontWeight.SemiBold)
        Dim("Opens ${kid.name}'s device now for a while, also outside its hours, after the time is used up or during a break. Apps you blocked stay blocked.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in EMERGENCY_CHOICES) FilledTonalButton({ c.send(Mutation.UnlockFor(kid.id, m)) }) { Text(minutesText(m)) }
        }
        if (kid.secret.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Dim("Device out of reach? Read ${kid.name} a one-time code. It works without a connection.")
            OutlinedButton({ coding = true }) { Text("🆘 Emergency code") }
        }
    }
    if (coding) EmergencyDialog(kid) { coding = false }
}

@Composable
private fun EmergencyDialog(kid: Kid, onClose: () -> Unit) {
    // Made once, when the dialog opens: the code is for this minute.
    val minute = remember { codeMinute(kid, System.currentTimeMillis()) }
    var minutes by remember { mutableIntStateOf(EMERGENCY_CHOICES.first()) }
    val code = remember(minutes) { emergencyCode(kid.secret, minute, minutes) }
    val validTill = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date((minute + EMERGENCY_VALID_MIN) * 60_000))
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Emergency code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Unlocks ${kid.name}'s device for")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in EMERGENCY_CHOICES) androidx.compose.material3.FilterChip(minutes == m, { minutes = m }, { Text(minutesText(m)) })
                }
                Text(code.chunked(3).joinToString(" "), fontFamily = FontFamily.Monospace, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                Dim("On ${kid.name}'s device, tap 🆘 Emergency code on the lock screen and type it. It works once, if typed by $validTill. Settings opens too, for Wi-Fi or Bluetooth, until the time runs out. Other apps you blocked stay blocked.")
                Dim("You'll see it in the activity once the device is back in touch. Locking the device ends it.")
            }
        },
        confirmButton = { TextButton(onClose) { Text("Done") } },
    )
}

/** "Today 6:50 PM", "Yesterday 9:12 AM" or "Mon 30 Nov 6:50 PM": never a date that reads two ways. */
fun whenText(at: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val t = java.time.Instant.ofEpochMilli(at).atZone(zone)
    val day = t.toLocalDate()
    val today = LocalDate.now(zone)
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
    return when (day) {
        today -> "Today $time"
        today.minusDays(1) -> "Yesterday $time"
        else -> t.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")) + " $time"
    }
}

/** What is set once and rarely changed: staying connected, the kid's screens, and the kid's place in the family. */
@Composable
private fun SettingsTab(c: Controller, f: Family, kid: Kid, onBack: () -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var grownUp by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = gap) {
        item { SectionTitle("Staying connected") }
        item { OfflinePanel(c, kid) }
        unlimitedWarning(f, kid)?.let { w -> item { Panel { Text(w, color = Warn, fontSize = 14.sp) } } }
        item { SectionTitle("${kid.name}'s screen") }
        item { ScreenPanel(c, kid) }
        if (kid.secret.isNotEmpty()) item {
            Panel {
                Text("For grown-ups on the device", fontWeight = FontWeight.SemiBold)
                Dim("Family Kids' own settings on ${kid.name}'s device, such as the hub's address, open only with a one-time code from here.")
                OutlinedButton({ grownUp = true }) { Text("Grown-up code") }
            }
        }
        if (c.admin) {
            item { SectionTitle("In the family") }
            item {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(kid.name, fontWeight = FontWeight.SemiBold)
                            Dim(deviceName(kid.device))
                        }
                        TextButton({ renaming = true }) { Text("Rename") }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Dim("Removing releases the device: the rules stop and Family Kids can be uninstalled from it.")
                    TextButton({ removing = true }, contentPadding = PaddingValues(0.dp)) { Text("Remove ${kid.name} from the family", color = Warn) }
                }
            }
        }
    }

    if (grownUp) {
        val minute = remember { System.currentTimeMillis() / 60_000 }
        val validTill = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date((minute + EMERGENCY_VALID_MIN) * 60_000))
        AlertDialog(
            onDismissRequest = { grownUp = false },
            title = { Text("Grown-up code") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(grownUpCode(kid.secret, minute).chunked(3).joinToString(" "), fontFamily = FontFamily.Monospace, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Dim("On ${kid.name}'s device, open Family Kids, tap For grown-ups and type it. It works once, if typed by $validTill, and opens the settings there for $GROWN_UP_MIN minutes. No connection is needed.")
                }
            },
            confirmButton = { TextButton({ grownUp = false }) { Text("Done") } },
        )
    }
    if (renaming) NameDialog("Rename", "Name", kid.name, "Save", { renaming = false }) {
        c.send(Mutation.RenameKid(kid.id, it)); renaming = false
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Remove ${kid.name}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The device is released the next time it connects. If it never can, type this code into Family Kids on it, under Leave family:")
                if (kid.secret.isNotEmpty())
                    Text(releaseCode(kid.secret).chunked(4).joinToString(" "), fontFamily = FontFamily.Monospace, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        },
        confirmButton = { TextButton({ removing = false; onBack(); c.send(Mutation.RemoveKid(kid.id)) }) { Text("Remove", color = Warn) } },
        dismissButton = { TextButton({ removing = false }) { Text("Keep") } },
    )
}

@Composable
private fun TimeTab(c: Controller, f: Family, kid: Kid) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = gap) {
        item { Dim("The device opens and locks by itself at these hours, and locks earlier once the day's time is used up.") }
        item {
            Panel {
                if (kid.days == null) Dim("Same as the time for all kids. Changing a day here gives ${kid.name} their own hours.")
                else {
                    Dim("${kid.name} has their own hours.")
                    TextButton({ c.send(Mutation.SetDays(kid.id, null)) }, contentPadding = PaddingValues(0.dp)) { Text("Use the time for all kids") }
                }
            }
        }
        item { Week(f.daysFor(kid), f.weekend) { c.send(Mutation.SetDays(kid.id, it)) } }
        item { LearnPanel(c, kid) }
        item {
            Breaks(f.breaksFor(kid), if (kid.breaks == null) "Same as the breaks for all kids. Changing them here gives ${kid.name} their own." else "${kid.name} has their own breaks.",
                onFollow = if (kid.breaks != null) ({ c.send(Mutation.SetBreaks(kid.id, null)) }) else null,
            ) { c.send(Mutation.SetBreaks(kid.id, it)) }
        }
    }
}

/**
 * Breaks within the screen time: after so many minutes of play, the device rests for a few minutes. The break doesn't
 * use up time, and putting the device down for that long counts as one.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Breaks(rule: BreakRule, note: String, onFollow: (() -> Unit)? = null, onChange: (BreakRule) -> Unit) {
    Panel {
        Text("Breaks", fontWeight = FontWeight.SemiBold)
        Dim("After this much screen time, the device locks for a short break. Breaks don't use up screen time, and a pause of the same length away from the device counts as one.")
        Text("A break every", Modifier.padding(top = 6.dp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.FilterChip(!rule.on, { onChange(rule.copy(everyMin = 0)) }, { Text("No breaks") })
            for (m in BREAK_EVERY_CHOICES) androidx.compose.material3.FilterChip(
                rule.everyMin == m, { onChange(rule.copy(everyMin = m, breakMin = rule.breakMin.takeIf { it > 0 } ?: 10)) }, { Text(minutesText(m)) },
            )
        }
        if (rule.on) {
            Text("For", Modifier.padding(top = 6.dp))
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in BREAK_LENGTH_CHOICES) androidx.compose.material3.FilterChip(rule.breakMin == m, { onChange(rule.copy(breakMin = m)) }, { Text(minutesText(m)) })
            }
            Dim("${minutesText(rule.breakMin)} break after every ${minutesText(rule.everyMin)} of screen time. A heads-up comes 2 minutes before.")
        }
        Dim(note)
        if (onFollow != null) TextButton(onFollow, contentPadding = PaddingValues(0.dp)) { Text("Use the breaks for all kids") }
    }
}

/** The week's hours and time, Sunday first. Tapping a day edits it, and maybe the days like it. */
@Composable
fun Week(days: List<DayRule>, weekend: List<Int>, onChange: (List<DayRule>) -> Unit) {
    var editing by remember { mutableStateOf<Int?>(null) }
    Panel {
        weekOrder(weekend).forEachIndexed { row, i ->
            val d = days[i]
            if (row > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().clickable { editing = i }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(DAYS[i], Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Column(horizontalAlignment = Alignment.End) {
                    if (d.limitMin == 0 || d.close <= d.open) Text("No screen time")
                    else {
                        Text(hoursText(d.open, d.close).replace("–", " – "))
                        Dim(if (d.limitMin < 0) "No daily limit" else "${minutesText(d.limitMin)} a day")
                    }
                }
            }
        }
    }
    editing?.let { i ->
        val same = (0..6).filter { (it in weekend) == (i in weekend) }
        DayDialog(days, i, same, daysText(same, weekend), { editing = null }) { rule, scope ->
            onChange(weekWith(days, i, same, rule, scope))
            editing = null
        }
    }
}

@Composable
fun FamilyTimePage(c: Controller, f: Family, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        PageHeader("Time for all kids", "", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = gap) {
            item { Dim("Every kid's device opens and locks by itself at these hours, unless the kid has their own hours under their Time tab.") }
            item { Week(f.days, f.weekend) { c.send(Mutation.SetDays(null, it)) } }
            item {
                Panel {
                    Text("Weekend", fontWeight = FontWeight.SemiBold)
                    Dim("The week starts the day after it. In a day's settings, \"Use for\" copies the day to the other school days or the other weekend days.")
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (w in WEEKEND_CHOICES) androidx.compose.material3.FilterChip(
                            f.weekend == w, { c.send(Mutation.SetWeekend(w)) }, { Text(daysText(w, w)) },
                        )
                    }
                }
            }
            item { Breaks(f.breaks, "For every kid, unless the kid has their own breaks under their Time tab.") { c.send(Mutation.SetBreaks(null, it)) } }
            if (f.kids.isNotEmpty()) item { AskingPanel(c, f.kids, forAll = true) }
            val own = f.kids.filter { it.days != null }
            if (own.isNotEmpty()) item {
                Panel {
                    Text("With their own hours", fontWeight = FontWeight.SemiBold)
                    for (k in own) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(k.name, Modifier.weight(1f))
                        TextButton({ c.send(Mutation.SetDays(k.id, null)) }) { Text("Use these instead") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppsTab(c: Controller, f: Family, kid: Kid) {
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    var show by rememberSaveable { mutableIntStateOf(0) }
    var allowLearn by remember { mutableStateOf(false) }
    var essentials by remember { mutableStateOf(false) }
    fun blocked(pkg: String) = f.ruleFor(kid, pkg).mode == AppMode.BLOCKED
    // Suggestions only: nothing changes until a parent picks them and confirms.
    val suggested = essentialSuggestions(kid.installed).filter { f.ruleFor(kid, it.second.pkg).mode != AppMode.ALWAYS }
    val asked = kid.wishes.map { it.pkg }.toSet() + kid.appRequests.map { it.pkg }
    val learn = kid.installed.filter { blocked(it.pkg) && (f.groups[it.pkg] ?: it.group) == AppGroup.LEARN }
    // Allowed apps first: they are what a parent checks most, and the blocked ones are usually many.
    val apps = kid.installed.filter { query.isBlank() || it.label.contains(query.trim(), true) }
        .filter { a -> when (show) { 1 -> !blocked(a.pkg); 2 -> blocked(a.pkg); 3 -> a.pkg in asked; else -> true } }
        .sortedWith(compareBy({ blocked(it.pkg) }, { it.label.lowercase() }))
    val used = kid.status?.takeIf { it.day == kidDay(f.daysFor(kid), System.currentTimeMillis()).date.toString() }?.appSec.orEmpty()
    val icons by c.icons.collectAsStateWithLifecycle()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (kid.installed.isEmpty()) item { Dim("The list of apps arrives when ${kid.name}'s device connects.") }
        else {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search ${kid.installed.size} apps") }, singleLine = true)
            }
            item {
                val allowed = kid.installed.count { !blocked(it.pkg) }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(show == 0, { show = 0 }, { Text("All") })
                    androidx.compose.material3.FilterChip(show == 1, { show = 1 }, { Text("Allowed · $allowed") })
                    androidx.compose.material3.FilterChip(show == 2, { show = 2 }, { Text("Blocked · ${kid.installed.size - allowed}") })
                    if (asked.isNotEmpty()) androidx.compose.material3.FilterChip(show == 3, { show = 3 }, { Text("Asked for · ${asked.size}") })
                }
            }
            if (learn.isNotEmpty()) item {
                TextButton({ allowLearn = true }, contentPadding = PaddingValues(0.dp)) { Text("📚 Allow all ${learn.size} Learn apps") }
            }
            if (suggested.isNotEmpty()) item {
                TextButton({ essentials = true }, contentPadding = PaddingValues(0.dp)) { Text("⭐ Essential apps: ${suggested.size} to look at") }
            }
            if (apps.isEmpty()) item { Dim(if (query.isNotBlank()) "No app matches \"${query.trim()}\"." else "No apps here.") }
        }
        items(apps, key = { it.pkg }) { a ->
            val own = kid.apps[a.pkg]
            val source = when { own != null -> "" ; f.apps[a.pkg] != null -> " · all kids"; else -> " · no rule yet" }
            val text = ruleText(f.ruleFor(kid, a.pkg)) + source
            val off = f.ruleFor(kid, a.pkg).mode == AppMode.BLOCKED
            AppRow(a, text, used[a.pkg], off, icons[a.pkg]) { editing = a.pkg }
        }
    }
    if (allowLearn) AlertDialog(
        onDismissRequest = { allowLearn = false },
        title = { Text("Allow ${learn.size} Learn apps?") },
        text = { Text(learn.joinToString { it.label } + "\n\nAllowed for ${kid.name} only. You can block any of them again here.") },
        confirmButton = {
            TextButton({
                for (a in learn) c.send(Mutation.SetKidApp(kid.id, a.pkg, AppRule(AppMode.ALLOWED)))
                allowLearn = false
            }) { Text("Allow") }
        },
        dismissButton = { TextButton({ allowLearn = false }) { Text("Cancel") } },
    )
    if (essentials) EssentialsDialog(kid.name, suggested, { essentials = false }) { picked ->
        for (pkg in picked) c.send(Mutation.SetKidApp(kid.id, pkg, AppRule(AppMode.ALWAYS)))
        essentials = false
    }
    editing?.let { pkg ->
        val app = kid.installed.firstOrNull { it.pkg == pkg } ?: AppInfo(pkg, pkg)
        AppDialog(
            app, f.ruleFor(kid, pkg), kidName = kid.name, hasOwnRule = kid.apps[pkg] != null,
            onDismiss = { editing = null },
            onSave = { rule, forAll ->
                if (forAll) {
                    c.send(Mutation.SetFamilyApp(pkg, rule))
                    c.send(Mutation.SetKidApp(kid.id, pkg, null))
                } else c.send(Mutation.SetKidApp(kid.id, pkg, rule))
                editing = null
            },
            onUseFamily = { c.send(Mutation.SetKidApp(kid.id, pkg, null)); editing = null },
            onBonus = { c.send(Mutation.AddBonus(kid.id, it, pkg)); editing = null },
            onUninstall = { c.send(Mutation.Uninstall(kid.id, pkg, app.label)); editing = null },
            group = f.groups[pkg] ?: app.group ?: AppGroup.PLAY,
            onGroup = { c.send(Mutation.SetAppGroup(pkg, it)) },
        )
    }
}

/**
 * Apps that look essential (phone, clock, camera, prayer times), each with a box to tick. Nothing is ticked at first, and
 * only the ticked ones become Always allowed once the parent confirms.
 */
@Composable
private fun EssentialsDialog(name: String, suggested: List<Pair<Essential, AppInfo>>, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var picked by remember { mutableStateOf(emptySet<String>()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Essential apps") },
        text = {
            LazyColumn {
                item { Dim("Apps on $name's device that look like a phone, clock, camera or prayer times. Ticked apps become Always allowed: usable while the device is locked, and their time isn't counted. Calls can always be answered, whatever you pick.") }
                items(suggested, key = { it.second.pkg }) { (kind, a) ->
                    // The whole row ticks, not just the box.
                    Row(
                        Modifier.fillMaxWidth().clickable { picked = if (a.pkg in picked) picked - a.pkg else picked + a.pkg },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.Checkbox(a.pkg in picked, null)
                        Column {
                            Text(a.label)
                            if (!a.label.equals(kind.title, true)) Dim(kind.title)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ onSave(picked.toList()) }, enabled = picked.isNotEmpty()) { Text("Set as Always allowed") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/**
 * Guest mode: a friend or sibling uses the kid's device. It starts from the kid's apps; each can be changed for the
 * guest alone, and the kid's own rules, time and requests stay as they are.
 */
@Composable
private fun GuestTab(c: Controller, f: Family, kid: Kid) {
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    var resetting by remember { mutableStateOf(false) }
    val g = kid.guest
    fun blocked(pkg: String) = f.guestRuleFor(kid, pkg).mode == AppMode.BLOCKED
    val apps = kid.installed.filter { query.isBlank() || it.label.contains(query.trim(), true) }
        .sortedWith(compareBy({ blocked(it.pkg) }, { it.label.lowercase() }))
    val icons by c.icons.collectAsStateWithLifecycle()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Guest mode", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        Dim(if (g.on) "On: a guest is using ${kid.name}'s device." else "Off: the device is ${kid.name}'s.")
                    }
                    androidx.compose.material3.Switch(g.on, { c.send(Mutation.SetGuest(kid.id, it)) })
                }
                Dim(
                    "For a friend or a sibling using ${kid.name}'s device. The guest gets ${kid.name}'s apps, except the ones " +
                        "you change below, and the same hours. The guest's time is counted apart, and bonus time you give " +
                        "while it is on is the guest's. ${kid.name}'s own time, rules and requests stay as they are and come back " +
                        "when you turn it off. Only parents can turn it on or off.",
                )
            }
        }
        item { SectionTitle("The guest's apps") }
        if (kid.installed.isEmpty()) item { Dim("The list of apps arrives when ${kid.name}'s device connects.") }
        else {
            item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search ${kid.installed.size} apps") }, singleLine = true)
            }
            if (g.apps.isNotEmpty()) item {
                TextButton({ resetting = true }, contentPadding = PaddingValues(0.dp)) { Text("Use ${kid.name}'s apps again (${g.apps.size} changed)") }
            }
        }
        items(apps, key = { it.pkg }) { a ->
            val text = ruleText(f.guestRuleFor(kid, a.pkg)) + if (g.apps[a.pkg] == null) " · as ${kid.name}" else " · for the guest"
            AppRow(a, text, null, blocked(a.pkg), icons[a.pkg]) { editing = a.pkg }
        }
    }
    if (resetting) AlertDialog(
        onDismissRequest = { resetting = false },
        title = { Text("Use ${kid.name}'s apps again?") },
        text = { Text("The guest gets the same apps as ${kid.name}, and the changes made for the guest go.") },
        confirmButton = {
            TextButton({ for (p in g.apps.keys) c.send(Mutation.SetGuestApp(kid.id, p, null)); resetting = false }) { Text("Use ${kid.name}'s") }
        },
        dismissButton = { TextButton({ resetting = false }) { Text("Cancel") } },
    )
    editing?.let { pkg ->
        val app = kid.installed.firstOrNull { it.pkg == pkg } ?: AppInfo(pkg, pkg)
        val kidRule = f.ruleFor(kid, pkg)
        val own = g.apps[pkg]
        fun set(r: AppRule?) { c.send(Mutation.SetGuestApp(kid.id, pkg, r)); editing = null }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(app.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Dim("For the guest only. For ${kid.name} it stays ${ruleText(kidRule).lowercase()}.")
                    for ((label, r) in listOf(
                        "As ${kid.name}: ${ruleText(kidRule).lowercase()}" to null,
                        "Allowed" to AppRule(AppMode.ALLOWED),
                        "Blocked" to AppRule(AppMode.BLOCKED),
                    )) Row(Modifier.fillMaxWidth().clickable { set(r) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(if (r == null) own == null else own?.mode == r.mode, { set(r) })
                        Text(label)
                    }
                }
            },
            confirmButton = { TextButton({ editing = null }) { Text("Done") } },
        )
    }
}

fun ruleText(r: AppRule) = when (r.mode) {
    AppMode.BLOCKED -> "Blocked"
    AppMode.ALWAYS -> "Always allowed"
    AppMode.ALLOWED -> if (r.limitMin >= 0) "Allowed · ${minutesText(r.limitMin)} a day" else "Allowed"
}

@Composable
/** One app and its rule. A blocked app is greyed out, as it is on the kid's home screen. */
fun AppRow(a: AppInfo, rule: String, usedSec: Int?, blocked: Boolean, icon: String? = null, onClick: () -> Unit) {
    val image = remember(icon) {
        icon?.let { try { unb64(it).let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) }?.asImageBitmap() } catch (_: Exception) { null } }
    }
    // Full contrast either way: only the icon goes grey and the rule turns orange, so a list of mostly blocked apps
    // still reads easily instead of looking switched off.
    Panel(Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (image != null) Image(
                image, null, Modifier.size(40.dp).alpha(if (blocked) 0.6f else 1f),
                colorFilter = if (blocked) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) else null,
            )
            else Initial(a.label, 36, if (blocked) MaterialTheme.colorScheme.outline else null)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(a.label, fontWeight = FontWeight.SemiBold)
                Text(rule, fontSize = 14.sp, color = if (blocked) Warn else Green, fontWeight = FontWeight.Medium)
            }
            if (usedSec != null && usedSec >= 60) Dim(duration(usedSec))
        }
    }
}

@Composable
private fun InstallTab(c: Controller, kid: Kid, note: String) {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf("") }
    var play by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = try {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (_: Exception) { null }
            c.installApk(kid.id, uri, (name ?: "an app").removeSuffix(".apk"))
        }
    }
    var advanced by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = gap) {
        // What is under way comes first: it is what a parent comes back here to check.
        if (kid.commands.isNotEmpty()) {
            item { SectionTitle("Waiting for the device") }
            items(kid.commands, key = { it.id }) { cmd ->
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text((if (cmd.type == CommandType.UNINSTALL) "Uninstall " else "Install ") + cmd.label, fontWeight = FontWeight.SemiBold)
                            Dim(when {
                                !kid.online -> "Starts when the device connects"
                                cmd.type == CommandType.INSTALL_PLAY -> "Google Play is open on the device. Someone has to tap Install there."
                                else -> "In progress"
                            })
                        }
                        TextButton({ c.send(Mutation.CancelCommand(kid.id, cmd.id)) }) { Text("Cancel") }
                    }
                }
            }
        }
        item {
            Panel {
                Text("Install from Google Play", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text("1. Find the app in Google Play on this phone.\n2. Tap ⋮ or Share, then Copy link.\n3. Come back and tap Paste.", fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({
                        try { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps"))) } catch (_: Exception) {}
                    }) { Text("Open Google Play") }
                    OutlinedButton({
                        val clip = try { ctx.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() } catch (_: Exception) { null }
                        if (!clip.isNullOrBlank()) play = clip.trim()
                    }) { Text("Paste") }
                }
                OutlinedTextField(play, { play = it }, Modifier.fillMaxWidth(), label = { Text("Google Play link") }, singleLine = true)
                val id = playId(play)
                Button({ c.send(Mutation.Install(kid.id, id!!, play = id)); play = "" }, enabled = id != null) { Text("Install on ${kid.name}'s device") }
                Dim(
                    when {
                        play.isBlank() -> "The button works once a Google Play link is pasted."
                        id == null -> "That isn't a Google Play link. It looks like https://play.google.com/store/apps/details?id=…"
                        else -> "${kid.name}'s device opens this app in Google Play, and someone taps Install there."
                    },
                )
            }
        }
        item {
            TextButton({ advanced = !advanced }, contentPadding = PaddingValues(0.dp)) {
                Text(if (advanced) "▾ Hide other ways to install" else "▸ Other ways: an APK file or link")
            }
        }
        if (advanced) {
            item {
                Panel {
                    Text("From an APK file on this phone", fontWeight = FontWeight.SemiBold)
                    Dim("For apps that aren't on Google Play. The file is sent to ${kid.name}'s device and installed there.")
                    OutlinedButton({ pick.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) }) { Text("Pick an APK file") }
                    if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary)
                }
            }
            item {
                Panel {
                    Text("From an APK link", fontWeight = FontWeight.SemiBold)
                    Dim("${kid.name}'s device downloads the APK from this address and installs it.")
                    OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("https://…/app.apk") }, singleLine = true)
                    val ok = url.trim().let { it.startsWith("https://") || it.startsWith("http://") }
                    OutlinedButton({
                        c.send(Mutation.Install(kid.id, url.trim().substringAfterLast('/').substringBefore('?').removeSuffix(".apk").ifEmpty { "an app" }, url = url.trim()))
                        url = ""
                    }, enabled = ok) { Text("Install") }
                }
            }
        }
        item {
            Dim(
                "To uninstall an app, open it under Apps." +
                    if (kid.status?.deviceOwner == false) " On this device, Android asks someone to confirm each install and uninstall with a tap." else "",
            )
        }
    }
}

@Composable
fun FamilyAppsPage(c: Controller, f: Family, onBack: () -> Unit) {
    val icons by c.icons.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var show by rememberSaveable { mutableIntStateOf(0) }
    val known = f.kids.flatMap { it.installed }.distinctBy { it.pkg }
    val all = (known + f.apps.keys.filter { p -> known.none { it.pkg == p } }.map { AppInfo(it, it) })
        .filter { query.isBlank() || it.label.contains(query.trim(), true) }
        .filter { a -> val off = (f.apps[a.pkg]?.mode ?: AppMode.BLOCKED) == AppMode.BLOCKED; when (show) { 1 -> !off; 2 -> off; else -> true } }
        .sortedWith(compareBy({ (f.apps[it.pkg]?.mode ?: AppMode.BLOCKED) == AppMode.BLOCKED }, { it.label.lowercase() }))

    Column(Modifier.fillMaxSize()) {
        PageHeader("Apps for all kids", "", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Dim("Apps without a rule are blocked, also anything newly installed, until you allow them.") }
            item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search") }, singleLine = true) }
            item {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(show == 0, { show = 0 }, { Text("All") })
                    androidx.compose.material3.FilterChip(show == 1, { show = 1 }, { Text("Allowed") })
                    androidx.compose.material3.FilterChip(show == 2, { show = 2 }, { Text("Blocked") })
                }
            }
            items(all, key = { it.pkg }) { a ->
                val r = f.apps[a.pkg]
                val text = when {
                    r == null -> "Blocked · no rule yet"
                    else -> ruleText(r)
                }
                AppRow(a, text, null, (r ?: AppRule(AppMode.BLOCKED)).mode == AppMode.BLOCKED, icons[a.pkg]) { editing = a.pkg }
            }
        }
    }
    editing?.let { pkg ->
        val app = known.firstOrNull { it.pkg == pkg } ?: AppInfo(pkg, pkg)
        AppDialog(
            app, f.apps[pkg] ?: AppRule(AppMode.BLOCKED), kidName = null, hasOwnRule = f.apps[pkg] != null,
            onDismiss = { editing = null },
            onSave = { rule, _ -> c.send(Mutation.SetFamilyApp(pkg, rule)); editing = null },
            onUseFamily = { c.send(Mutation.SetFamilyApp(pkg, null)); editing = null },
            onBonus = null, onUninstall = null,
            group = f.groups[pkg] ?: app.group ?: AppGroup.PLAY,
            onGroup = { c.send(Mutation.SetAppGroup(pkg, it)) },
        )
    }
}

/**
 * Airplane mode or Wi-Fi off would keep a parent's lock from reaching the device, so by default it locks then. For a
 * trip, a parent allows it offline for a while, or for good.
 */
/** Rings the kid's device to find it, at a volume the parent picks. It reaches the device only while it is in touch. */
@Composable
private fun RingPanel(c: Controller, kid: Kid) {
    val now = rememberNow()
    var volume by remember { mutableStateOf(DEFAULT_RING_VOLUME.toFloat()) }
    val ringing = kid.ring?.let { maxOf(now, System.currentTimeMillis()) - it.at < RING_MINUTES * 60_000L } == true
    Panel {
        Text("🔔 Ring device", fontWeight = FontWeight.SemiBold)
        Dim("Plays an alarm on ${kid.name}'s device for up to $RING_MINUTES minutes, also on silent, to find it. It reaches the device only while it's in touch.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Volume", Modifier.padding(end = 12.dp))
            androidx.compose.material3.Slider(volume, { volume = it }, Modifier.weight(1f), valueRange = 25f..100f, steps = 14)
            Text("${volume.toInt()}%", Modifier.padding(start = 12.dp).widthIn(min = 44.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ c.send(Mutation.RingDevice(kid.id, volume.toInt())) }) { Text(if (ringing) "Ring again" else "Ring") }
            if (ringing) OutlinedButton({ c.send(Mutation.StopRing(kid.id)) }) { Text("Stop ringing") }
        }
    }
}

/**
 * Whether kids may ask for more time: on, or off until tomorrow or until turned back on. For one kid, or for [kids]
 * all at once. App requests and emergency codes aren't affected.
 */
@Composable
fun AskingPanel(c: Controller, kids: List<Kid>, forAll: Boolean) {
    val now = rememberNow()
    val off = kids.filter { it.askOffUntil > maxOf(now, System.currentTimeMillis()) }
    val kid = kids.singleOrNull()?.takeIf { !forAll }
    fun send(until: Long) = c.send(Mutation.SetAsking(kid?.id, until))
    Panel {
        Text("Asking for more time", fontWeight = FontWeight.SemiBold)
        Text(
            when {
                off.isEmpty() -> "On"
                kid == null && off.size < kids.size -> "Off for " + off.joinToString { it.name }
                else -> off.maxOf { it.askOffUntil }.let { u ->
                    if (u == Long.MAX_VALUE) "Off until you turn it back on"
                    else "Off until " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(u))
                }
            },
            color = if (off.isEmpty()) MaterialTheme.colorScheme.onSurface else Warn,
        )
        Dim(
            (if (kid != null) "${kid.name} can ask" else "Kids can ask") + " from the lock screen. After each ask without a yes, the next one " +
                "waits longer: 5, 10, 20, 40, then 60 minutes. After you lock the device, asking waits $ASK_AFTER_LOCK_MIN minutes. " +
                "Asking for apps and emergency codes aren't affected.",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (off.isNotEmpty()) OutlinedButton({ send(0) }) { Text("Turn on") }
            if (off.size < kids.size || off.any { it.askOffUntil == Long.MAX_VALUE }) FilledTonalButton({
                send(LocalDate.now().plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
            }) { Text("Off until tomorrow") }
            if (off.size < kids.size || off.any { it.askOffUntil != Long.MAX_VALUE }) TextButton({ send(Long.MAX_VALUE) }) { Text("Off") }
        }
    }
}

/**
 * A device that keeps its rules offline would have unlimited screen time, while out of touch, on a day with no daily
 * limit that is open around the clock: says which days, so the parent sets a schedule.
 */
fun unlimitedWarning(f: Family, kid: Kid): String? {
    val offline = kid.allowOffline || kid.offlineUntil > System.currentTimeMillis()
    val days = unlimitedDays(f.daysFor(kid))
    if (!offline || days.isEmpty()) return null
    val names = dev.darkv.fedorafamily.ui.weekOrder(f.weekend).filter { it in days }.map { DAYS[it] }
    return "${if (names.size > 1) names.dropLast(1).joinToString() + " and " + names.last() else names.single()} ${if (days.size == 1) "has" else "have"} no daily limit and ${if (days.size == 1) "is" else "are"} open all day. " +
        "${kid.name}'s device keeps its rules when out of touch, so on ${if (days.size == 1) "that day" else "those days"} its time would be unlimited " +
        "while it can't reach you. Set a daily time or hours under Time."
}

@Composable
private fun OfflinePanel(c: Controller, kid: Kid) {
    val now = System.currentTimeMillis()
    val until = kid.offlineUntil.takeIf { it > now }
    val free = kid.allowOffline || until != null
    Panel {
        Text(
            when {
                kid.allowOffline -> "Can be used offline"
                until != null -> "Can be used offline until " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(until))
                else -> "Locks after ${minutesText(kid.offlineGraceMin)} out of touch"
            },
            fontWeight = FontWeight.SemiBold,
        )
        Dim(
            if (free) "Your locks and changes reach the device only once it is back online."
            else "If the device can't reach the family this long (airplane mode, Wi-Fi off, away from home), it locks, so your lock always gets through. It opens again once it's back in touch.",
        )
        if (!free) {
            Text("Lock after", fontWeight = FontWeight.SemiBold)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in OFFLINE_GRACE_CHOICES) androidx.compose.material3.FilterChip(
                    kid.offlineGraceMin == m, { c.send(Mutation.SetOfflineGrace(kid.id, m)) }, label = { Text(minutesText(m)) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (free) OutlinedButton({ c.send(Mutation.SetOffline(kid.id, false)) }) { Text("Stay connected") }
            else {
                FilledTonalButton({ c.send(Mutation.SetOffline(kid.id, true, 120)) }) { Text("Offline for 2 h") }
                TextButton({ c.send(Mutation.SetOffline(kid.id, true)) }) { Text("Always allow") }
            }
        }
    }
}

/** How the kid's screens look and what opens first: picture size and words, language, and learning before play. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ScreenPanel(c: Controller, kid: Kid) {
    fun set(style: KidStyle = kid.style, lang: String = kid.lang, learn: Int = kid.learnFirst) =
        c.send(Mutation.SetKidScreen(kid.id, style, lang, learn))
    Panel {
        Text("Home screen", fontWeight = FontWeight.SemiBold)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.FilterChip(kid.style == KidStyle.BIG, { set(style = KidStyle.BIG) }, label = { Text("Big kid: words and times") })
            androidx.compose.material3.FilterChip(kid.style == KidStyle.LITTLE, { set(style = KidStyle.LITTLE) }, label = { Text("Little kid: big pictures") })
        }
        Text("Language", fontWeight = FontWeight.SemiBold)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.FilterChip(kid.lang != "ar", { set(lang = "en") }, label = { Text("English") })
            androidx.compose.material3.FilterChip(kid.lang == "ar", { set(lang = "ar") }, label = { Text("العربية") })
        }
    }
}

/** Learn apps before Play and Watch, each day. */
@Composable
private fun LearnPanel(c: Controller, kid: Kid) {
    Panel {
        Text("Learn first", fontWeight = FontWeight.SemiBold)
        Dim("Play and Watch apps open after this much time in Learn apps each day. Put apps on shelves in their settings.")
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in listOf(0, 15, 30, 60)) androidx.compose.material3.FilterChip(
                kid.learnFirst == m, { c.send(Mutation.SetKidScreen(kid.id, kid.style, kid.lang, m)) }, label = { Text(if (m == 0) "Off" else minutesText(m)) },
            )
        }
    }
}

/** Tasks any kid can do to earn time: a parent sets them up here, and says yes when a kid says they did one. */
@Composable
fun ChoresPage(c: Controller, f: Family, onBack: () -> Unit) {
    var editing by remember { mutableStateOf<Chore?>(null) }
    androidx.compose.foundation.lazy.LazyColumn(
        Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { PageHeader("Tasks to earn time", "For all kids. Each can be done once a day.", onBack) }
        if (f.chores.isEmpty()) item { Panel { Dim("No tasks yet. Add one, such as \"Tidy my room\" for 20 minutes.") } }
        items(f.chores.size) { i ->
            val ch = f.chores[i]
            Panel(Modifier.clickable { editing = ch }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ch.emoji, fontSize = 28.sp)
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(ch.title, fontWeight = FontWeight.SemiBold)
                        Dim("+${minutesText(ch.minutes)}")
                    }
                    TextButton({ c.send(Mutation.RemoveChore(ch.id)) }) { Text("Remove", color = Warn) }
                }
            }
        }
        item { FilledTonalButton({ editing = Chore(newId(), "", 20) }) { Text("Add a task") } }
    }
    editing?.let { e ->
        var title by remember(e.id) { mutableStateOf(e.title) }
        var emoji by remember(e.id) { mutableStateOf(e.emoji) }
        var minutes by remember(e.id) { mutableStateOf(e.minutes) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (e.title.isEmpty()) "Add a task" else "Change the task") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    androidx.compose.material3.OutlinedTextField(title, { title = it.take(40) }, label = { Text("Task, such as Tidy my room") }, singleLine = true)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (em in listOf("⭐", "🧹", "📚", "🛏️", "🍽️", "🧺", "🐶", "🌱", "🏃", "🎹")) Text(
                            em, Modifier.clickable { emoji = em }.padding(4.dp), fontSize = if (em == emoji) 32.sp else 24.sp,
                        )
                    }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (m in listOf(10, 15, 20, 30, 45, 60)) androidx.compose.material3.FilterChip(minutes == m, { minutes = m }, label = { Text("+${minutesText(m)}") })
                    }
                }
            },
            confirmButton = { TextButton({ c.send(Mutation.SetChore(Chore(e.id, title.trim(), minutes, emoji))); editing = null }, enabled = title.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
    }
}
