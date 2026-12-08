package dev.darkv.fedorafamily.manage

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.darkv.fedorafamily.model.AppInfo
import dev.darkv.fedorafamily.model.AppMode
import dev.darkv.fedorafamily.model.AppRule
import dev.darkv.fedorafamily.model.DAY_MIN
import dev.darkv.fedorafamily.model.DayRule
import dev.darkv.fedorafamily.model.Family
import dev.darkv.fedorafamily.model.LATEST_CLOSE
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.model.Plan
import dev.darkv.fedorafamily.model.Routine
import dev.darkv.fedorafamily.model.minutesText
import dev.darkv.fedorafamily.ui.Dim
import dev.darkv.fedorafamily.ui.Panel
import dev.darkv.fedorafamily.ui.SectionTitle
import dev.darkv.fedorafamily.ui.Warn
import dev.darkv.fedorafamily.ui.clock
import dev.darkv.fedorafamily.ui.hoursText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Routines to start from: a parent picks one and changes what they like. */
private val STARTERS = listOf(
    Routine("", "School", "🏫", DayRule(15 * 60, 20 * 60, 60)),
    Routine("", "Holiday", "🏖️", DayRule(8 * 60, 21 * 60, 180)),
    Routine("", "Sick day", "🤒", DayRule(8 * 60, 20 * 60, 60)),
    Routine("", "Trip", "✈️", DayRule(7 * 60, 22 * 60, -1)),
)
private val EMOJIS = listOf("🏫", "🏖️", "🤒", "✈️", "📚", "🎉", "🕌", "🌙", "⚽", "📅")

private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM")
fun dateText(d: String): String = runCatching { LocalDate.parse(d).format(dayFormat) }.getOrDefault(d)

/** "Tue 9 Dec", or "Tue 9 Dec – Fri 12 Dec". */
fun datesText(p: Plan) = if (p.from == p.to) dateText(p.from) else "${dateText(p.from)} – ${dateText(p.to)}"

/** What a routine gives, in a line. */
fun routineSummary(r: Routine) = listOfNotNull(
    if (r.day.limitMin == 0 || r.day.close <= r.day.open) "No screen time" else hoursText(r.day.open, r.day.close),
    if (r.day.limitMin < 0) "no daily limit" else if (r.day.limitMin > 0) "${minutesText(r.day.limitMin)} a day" else null,
    if (r.only) "only its apps" else if (r.apps.isNotEmpty()) "${r.apps.size} app rule" + if (r.apps.size == 1) "" else "s" else null,
).joinToString(" · ")

/** The routine on, as a parent sees it: "🤒 Sick day until 14:00", "🏫 School today", or "🏖️ Holiday until Fri 12 Dec". */
fun routineOnText(a: dev.darkv.fedorafamily.model.ActiveRoutine): String = when {
    !a.plan.whole -> "${a.routine.title} until ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(a.until))}"
    a.plan.to <= LocalDate.now().toString() -> "${a.routine.title} today"
    else -> "${a.routine.title} until ${dateText(a.plan.to)}"
}

/** Who a plan is for. */
fun planKids(f: Family, p: Plan) = if (p.kids.isEmpty()) "All kids" else p.kids.mapNotNull { f.kid(it)?.name }.joinToString(" and ")

/** The plans that cover some of the same moments for some of the same kids, of the same kind (whole day or window). */
private fun clashes(f: Family, p: Plan) = f.plans.filter { o ->
    o.id != p.id && o.whole == p.whole && o.from <= p.to && p.from <= o.to &&
        (o.kids.isEmpty() || p.kids.isEmpty() || o.kids.any { it in p.kids }) &&
        (p.whole || (o.start < p.end && p.start < o.end))
}

@Composable
fun RoutinesPage(c: Controller, f: Family, onBack: () -> Unit) {
    var editing by remember { mutableStateOf<Routine?>(null) }
    var planning by remember { mutableStateOf(false) }
    editing?.let { r ->
        RoutineEditor(c, f, r) { editing = null }
        return
    }
    val today = LocalDate.now().toString()
    val coming = f.plans.filter { it.to >= today }.sortedWith(compareBy({ it.from }, { it.start }))
    Column(Modifier.fillMaxSize()) {
        PageHeader("Routines and calendar", "", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Dim("A routine is a kind of day, such as School or Sick day, with its own hours, time and apps. Put it on dates in the calendar, for all kids or some, for the whole day or part of it.")
            }
            item { SectionTitle("Calendar") }
            if (coming.isEmpty()) item { Dim("Nothing planned. The usual week applies.") }
            items(coming, key = { it.id }) { p ->
                val r = f.routine(p.routine)
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r?.title ?: "A routine", fontWeight = FontWeight.SemiBold)
                            Dim("${planKids(f, p)} · ${datesText(p)} · " + if (p.whole) "whole day" else "${clock(p.start)}–${clock(p.end)}")
                        }
                        TextButton({ c.send(Mutation.RemovePlan(p.id)) }) { Text("Remove") }
                    }
                    clashes(f, p).firstOrNull()?.let { o ->
                        Text(
                            "Overlaps with ${f.routine(o.routine)?.title ?: "another plan"}. A plan for a kid alone goes first, otherwise the newer one.",
                            color = Warn, fontSize = 14.sp,
                        )
                    }
                }
            }
            item {
                Button({ planning = true }, enabled = f.routines.isNotEmpty() && f.kids.isNotEmpty()) { Text("Add to the calendar") }
                if (f.routines.isEmpty()) Dim("Make a routine first.")
            }
            item { SectionTitle("Routines") }
            items(f.routines, key = { it.id }) { r ->
                Panel(Modifier.clickable { editing = r }) {
                    Text(r.title, fontWeight = FontWeight.SemiBold)
                    Dim(routineSummary(r))
                }
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (s in STARTERS.filter { s -> f.routines.none { it.name == s.name } }) OutlinedButton({ editing = s }) { Text("+ ${s.title}") }
                    OutlinedButton({ editing = Routine("", "", "📅") }) { Text("+ New routine") }
                }
            }
        }
    }
    if (planning) PlanDialog(c, f) { planning = false }
}

/** A whole page for one routine: name, hours and time, and its apps. */
@Composable
private fun RoutineEditor(c: Controller, f: Family, r: Routine, onDone: () -> Unit) {
    var name by remember { mutableStateOf(r.name) }
    var emoji by remember { mutableStateOf(r.emoji) }
    var open by remember { mutableIntStateOf(r.day.open) }
    var lockAt by remember { mutableIntStateOf(r.day.close % DAY_MIN) }
    var nextDay by remember { mutableStateOf(r.day.close >= DAY_MIN) }
    var limit by remember { mutableIntStateOf(r.day.limitMin) }
    var apps by remember { mutableStateOf(r.apps) }
    var only by remember { mutableStateOf(r.only) }
    var query by remember { mutableStateOf("") }
    var picking by remember { mutableIntStateOf(0) }
    val next = nextDay || lockAt < open
    val close = lockAt + if (next) DAY_MIN else 0
    val error = when {
        name.isBlank() -> "Give it a name."
        close > LATEST_CLOSE -> "On the next day it can lock at 12:00 noon at the latest."
        else -> null
    }
    val known = f.kids.flatMap { it.installed }.distinctBy { it.pkg }
    val listed = (known + apps.keys.filter { p -> known.none { it.pkg == p } }.map { AppInfo(it, it) })
        .filter { query.isBlank() || it.label.contains(query.trim(), true) }
        .sortedWith(compareBy({ it.pkg !in apps }, { it.label.lowercase() }))

    Column(Modifier.fillMaxSize()) {
        PageHeader(if (r.id.isEmpty()) "New routine" else r.title, "", onDone)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { OutlinedTextField(name, { name = it.take(30) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (e in EMOJIS) FilterChip(emoji == e, { emoji = e }, { Text(e, fontSize = 20.sp) })
                }
            }
            item {
                Panel {
                    Text("Hours and screen time", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Dim("Opens at")
                            OutlinedButton({ picking = 1 }, Modifier.fillMaxWidth()) { Text(clock(open), fontSize = 20.sp) }
                        }
                        Column(Modifier.weight(1f)) {
                            Dim("Locks at")
                            OutlinedButton({ picking = 2 }, Modifier.fillMaxWidth()) { Text(clock(lockAt), fontSize = 20.sp) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!next, { nextDay = false }, { Text(if (lockAt == open) "Closed all day" else "Same day") }, enabled = lockAt >= open)
                        FilterChip(next, { nextDay = true }, { Text(if (lockAt == open) "Open 24 hours" else "Next day") })
                    }
                    if (limit != 0 && close > open) Dim("Opens ${clock(open)} → Locks ${clock(lockAt)}${if (next) " the next day" else ""} · open ${span(close - open)}")
                    else Dim("The device stays locked all day.")
                    LimitPicker(limit, allowZero = true) { limit = it }
                }
            }
            item {
                Panel {
                    Row(Modifier.fillMaxWidth().clickable { only = !only }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Only these apps", fontWeight = FontWeight.SemiBold)
                            Dim(
                                if (only) "Only the apps allowed below can be used while the routine is on. Always allowed apps, such as the phone, stay usable."
                                else "Apps follow their usual rules, except the ones you set below.",
                            )
                        }
                        Switch(only, { only = it })
                    }
                }
            }
            item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search apps") }, singleLine = true) }
            items(listed, key = { it.pkg }) { a ->
                val rule = apps[a.pkg]
                Column {
                    Text(a.label, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(rule == null, { apps = apps - a.pkg }, { Text(if (only) "Not listed" else "As usual") })
                        FilterChip(rule?.mode == AppMode.ALLOWED, { apps = apps + (a.pkg to AppRule(AppMode.ALLOWED)) }, { Text("Allowed") })
                        FilterChip(rule?.mode == AppMode.BLOCKED, { apps = apps + (a.pkg to AppRule(AppMode.BLOCKED)) }, { Text("Blocked") })
                    }
                }
            }
            item {
                if (error != null) Text(error, color = Warn, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button({
                        c.send(Mutation.SetRoutine(r.copy(name = name.trim(), emoji = emoji, day = DayRule(open, close, limit), apps = apps, only = only)))
                        onDone()
                    }, enabled = error == null) { Text("Save") }
                    TextButton(onDone) { Text("Cancel") }
                }
                if (r.id.isNotEmpty()) TextButton({ c.send(Mutation.RemoveRoutine(r.id)); onDone() }, Modifier.padding(top = 8.dp)) {
                    Text("Remove this routine and its dates", color = Warn)
                }
            }
        }
    }
    if (picking != 0) TimeDialog(if (picking == 1) "Opens at" else "Locks at", if (picking == 1) open else lockAt, { picking = 0 }) { m ->
        if (picking == 1) open = m else lockAt = m
        picking = 0
    }
}

/** Puts a routine on dates: for which kids, from when to when, the whole day or a window. */
@Composable
private fun PlanDialog(c: Controller, f: Family, onDone: () -> Unit) {
    var routine by remember { mutableStateOf(f.routines.first().id) }
    var kids by remember { mutableStateOf(emptyList<String>()) }
    var from by remember { mutableStateOf(LocalDate.now()) }
    var to by remember { mutableStateOf(LocalDate.now()) }
    var window by remember { mutableStateOf(false) }
    var start by remember { mutableIntStateOf(8 * 60) }
    var end by remember { mutableIntStateOf(14 * 60) }
    /** 1 and 2 pick the first and last date, 3 and 4 the window's start and end. */
    var picking by remember { mutableIntStateOf(0) }
    val r = f.routine(routine)
    val error = when {
        to < from -> "The last day is before the first."
        window && end <= start -> "The window has to end after it starts."
        else -> null
    }
    val plan = Plan("", routine, kids, from.toString(), to.toString(), if (window) start else -1, if (window) end else -1)
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Add to the calendar") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Routine", fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (x in f.routines) FilterChip(routine == x.id, { routine = x.id }, { Text(x.title) })
                }
                Text("For", fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(kids.isEmpty(), { kids = emptyList() }, { Text("All kids") })
                    for (k in f.kids) FilterChip(k.id in kids, { kids = if (k.id in kids) kids - k.id else kids + k.id }, { Text(k.name) })
                }
                Text("Dates", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton({ picking = 1 }) { Text(from.format(dayFormat)) }
                    Text("to")
                    OutlinedButton({ picking = 2 }) { Text(to.format(dayFormat)) }
                }
                Choice(!window, "The whole day") { window = false }
                Choice(window, "Part of the day") { window = true }
                if (window) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton({ picking = 3 }) { Text(clock(start)) }
                        Text("to")
                        OutlinedButton({ picking = 4 }) { Text(clock(end % DAY_MIN).let { if (end == DAY_MIN) "24:00" else it }) }
                    }
                    Dim("Its screen time is for this part of the day only. Before and after it, the usual day applies with its own time.")
                }
                // Inside a window, the device is open where the window and the routine's own hours meet.
                val opens = if (r == null) 0 else if (window) maxOf(start, r.day.open) else r.day.open
                val locks = if (r == null) 0 else if (window) minOf(end, r.day.close) else r.day.close
                if (error != null) Text(error, color = Warn, fontSize = 14.sp)
                else if (r != null && window && locks <= opens)
                    Text("${r.title} is open ${hoursText(r.day.open, r.day.close)}, so nothing of this part of the day would be open.", color = Warn, fontSize = 14.sp)
                else if (r != null) Text(
                    "${r.title} for ${planKids(f, plan).let { if (it == "All kids") "all kids" else it }}, ${datesText(plan)}" +
                        (if (window) ", ${clock(start)}–${clock(end)}" else "") + ": " +
                        if (r.day.limitMin == 0 || locks <= opens) "no screen time"
                        else "open ${hoursText(opens, locks)}, " + (if (r.day.limitMin < 0) "no limit" else minutesText(r.day.limitMin)) +
                            (if (r.only) ", only its apps" else ""),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        confirmButton = { TextButton({ c.send(Mutation.SetPlan(plan)); onDone() }, enabled = error == null) { Text("Save") } },
        dismissButton = { TextButton(onDone) { Text("Cancel") } },
    )
    when (picking) {
        1, 2 -> DateDialog(if (picking == 1) from else to, { picking = 0 }) { d ->
            if (picking == 1) { from = d; if (to < d) to = d } else to = d
            picking = 0
        }
        3, 4 -> TimeDialog(if (picking == 3) "From" else "To", if (picking == 3) start else end % DAY_MIN, { picking = 0 }) { m ->
            // Up to midnight: 00:00 as the end is the end of the day.
            if (picking == 3) start = m else end = if (m == 0) DAY_MIN else m
            picking = 0
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun DateDialog(date: LocalDate, onDismiss: () -> Unit, onDone: (LocalDate) -> Unit) {
    val state = androidx.compose.material3.rememberDatePickerState(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    androidx.compose.material3.DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton({ state.selectedDateMillis?.let { onDone(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } ?: onDismiss() }) { Text("OK") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    ) { androidx.compose.material3.DatePicker(state) }
}
