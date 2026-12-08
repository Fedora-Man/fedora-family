package dev.darkv.fedorafamily.manage

import dev.darkv.fedorafamily.model.AppGroup
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import dev.darkv.fedorafamily.model.DayRule
import dev.darkv.fedorafamily.model.DAY_MIN
import dev.darkv.fedorafamily.model.LATEST_CLOSE
import dev.darkv.fedorafamily.model.overlaps
import dev.darkv.fedorafamily.ui.DAYS
import dev.darkv.fedorafamily.model.minutesText
import dev.darkv.fedorafamily.ui.Dim
import dev.darkv.fedorafamily.ui.Stepper
import dev.darkv.fedorafamily.ui.Warn
import dev.darkv.fedorafamily.ui.clock

@Composable
private fun Choice(selected: Boolean, text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Text(text)
    }
}

/** A daily limit: no limit, or a number of minutes in steps of 15. */
@Composable
private fun LimitPicker(limit: Int, allowZero: Boolean, onChange: (Int) -> Unit) {
    val low = if (allowZero) 0 else 15
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(limit < 0, { onChange(-1) }, { Text("No limit") })
        FilterChip(limit >= 0, { if (limit < 0) onChange(60) }, { Text("Limit") })
    }
    if (limit >= 0) Stepper(
        if (limit == 0) "None" else minutesText(limit),
        { onChange((limit - 15).coerceAtLeast(low)) }, { onChange((limit + 15).coerceAtMost(24 * 60)) },
    )
}

/** The week as it would be with [rule] on day [i] and, by [scope], on the days like it ([same]) or every day. */
fun weekWith(days: List<DayRule>, i: Int, same: List<Int>, rule: DayRule, scope: Int) =
    days.mapIndexed { j, old -> if (j == i || scope == 2 || (scope == 1 && j in same)) rule else old }

/** "6 h 30 min", or "17 h" for whole hours. */
private fun span(min: Int) = listOfNotNull(
    (min / 60).takeIf { it > 0 }?.let { "$it h" }, (min % 60).takeIf { it > 0 || min == 0 }?.let { "$it min" },
).joinToString(" ")

/**
 * One day's hours and screen time. The lock time can be on the same day or the next one (up to noon), and the dialog
 * says plainly when the device opens and locks, for how long, and until when it then stays locked, before anything is
 * saved. Hours that would run into the next day's are refused. [onDone] gets the rule and where to apply it: 0 this
 * day, 1 the days like it ([same], named [alike]: the school days, or the weekend, as the family set it), 2 every day.
 */
@Composable
fun DayDialog(days: List<DayRule>, i: Int, same: List<Int>, alike: String, onDismiss: () -> Unit, onDone: (DayRule, Int) -> Unit) {
    val rule = days[i]
    val day = DAYS[i]
    var open by remember { mutableIntStateOf(rule.open) }
    /** The lock time's clock, and whether it is on the next day. */
    var lockAt by remember { mutableIntStateOf(rule.close % DAY_MIN) }
    var nextDay by remember { mutableStateOf(rule.close >= DAY_MIN) }
    var limit by remember { mutableIntStateOf(rule.limitMin) }
    var scope by remember { mutableIntStateOf(0) }
    /** 1 while picking the opening time, 2 the locking time. */
    var picking by remember { mutableIntStateOf(0) }
    // Locking earlier on the clock than opening can only be the next day.
    val forcedNext = lockAt < open
    val next = nextDay || forcedNext
    val close = lockAt + if (next) DAY_MIN else 0
    val result = DayRule(open, close, limit)
    val week = weekWith(days, i, same, result, scope)
    val error = when {
        close > LATEST_CLOSE -> "On the next day it can lock at 12:00 noon at the latest."
        else -> overlaps(week).firstOrNull()?.let { j ->
            "${DAYS[j]} would still be open at ${clock(week[j].close)} on ${DAYS[(j + 1) % 7]}, after ${DAYS[(j + 1) % 7]} opens at ${clock(week[(j + 1) % 7].open)}. Lock earlier, or open ${DAYS[(j + 1) % 7]} later."
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(day) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Opens at", fontWeight = FontWeight.SemiBold)
                        OutlinedButton({ picking = 1 }, Modifier.fillMaxWidth()) { Text(clock(open), fontSize = 20.sp) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Locks at", fontWeight = FontWeight.SemiBold)
                        OutlinedButton({ picking = 2 }, Modifier.fillMaxWidth()) { Text(clock(lockAt), fontSize = 20.sp) }
                    }
                }
                val short = day.take(3)
                val nextShort = DAYS[(i + 1) % 7].take(3)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!next, { nextDay = false }, { Text(if (lockAt == open) "Closed all day" else "Same day ($short)") }, enabled = !forcedNext)
                    FilterChip(next, { nextDay = true }, { Text(if (lockAt == open) "Open 24 hours" else "Next day ($nextShort)") })
                }
                // Plainly, before saving: when it opens and locks, for how long, and the locked time after.
                if (limit != 0 && close > open) {
                    Text("Opens $short ${clock(open)} → Locks ${if (next) nextShort else short} ${clock(lockAt)}", fontWeight = FontWeight.SemiBold)
                    val after = (1..7).map { (i + it) % 7 to it }.firstOrNull { (j, _) -> week[j].limitMin != 0 && week[j].close > week[j].open }
                    Dim(
                        "Open ${span(close - open)}" + (after?.let { (j, ahead) ->
                            val gap = ahead * DAY_MIN + week[j].open - close
                            " · then locked until ${DAYS[j].take(3)} ${clock(week[j].open)} (${span(gap)})"
                        } ?: ""),
                    )
                } else Dim("The device stays locked all day.")
                if (error != null) Text(error, color = Warn, fontSize = 14.sp)
                Text("Screen time", fontWeight = FontWeight.SemiBold)
                LimitPicker(limit, allowZero = true) { limit = it }
                Text("Use for", fontWeight = FontWeight.SemiBold)
                Choice(scope == 0, "$day only") { scope = 0 }
                if (alike != day) Choice(scope == 1, alike) { scope = 1 }
                Choice(scope == 2, "Every day") { scope = 2 }
            }
        },
        confirmButton = { TextButton({ onDone(result, scope) }, enabled = error == null) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
    if (picking != 0) {
        TimeDialog(if (picking == 1) "Opens at" else "Locks at", if (picking == 1) open else lockAt, { picking = 0 }) { m ->
            if (picking == 1) open = m else lockAt = m
            picking = 0
        }
    }
}

/** Android's clock face for one time of day, in minutes after midnight. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(title: String, minutes: Int, onDismiss: () -> Unit, onDone: (Int) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val state = androidx.compose.material3.rememberTimePickerState(
        minutes / 60, minutes % 60, is24Hour = android.text.format.DateFormat.is24HourFormat(ctx),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { androidx.compose.material3.TimePicker(state) },
        confirmButton = { TextButton({ onDone(state.hour * 60 + state.minute) }) { Text("OK") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

/**
 * The rule for one app. With [kidName] it is that kid's rule, and can be saved for all kids instead.
 * Without it, it is the rule for all kids.
 */
@Composable
fun AppDialog(
    app: AppInfo, rule: AppRule, kidName: String?, hasOwnRule: Boolean,
    onDismiss: () -> Unit, onSave: (AppRule, Boolean) -> Unit, onUseFamily: () -> Unit,
    onBonus: ((Int) -> Unit)?, onUninstall: (() -> Unit)?,
    group: AppGroup, onGroup: (AppGroup) -> Unit,
) {
    var shelf by remember { mutableStateOf(group) }
    var mode by remember { mutableStateOf(rule.mode) }
    var limit by remember { mutableIntStateOf(rule.limitMin) }
    var forAll by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(app.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Choice(mode == AppMode.ALLOWED, "Allowed") { mode = AppMode.ALLOWED }
                Choice(mode == AppMode.BLOCKED, "Blocked") { mode = AppMode.BLOCKED }
                Choice(mode == AppMode.ALWAYS, "Always allowed, also while the device is locked") { mode = AppMode.ALWAYS }
                if (mode == AppMode.ALLOWED) {
                    Text("Time a day in this app", fontWeight = FontWeight.SemiBold)
                    LimitPicker(limit, allowZero = false) { limit = it }
                }
                Text("On the kids' home screen", fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppGroup.entries.forEach { g ->
                        FilterChip(shelf == g, { shelf = g }, label = { Text("${g.emoji} ${g.title}") })
                    }
                }
                if (kidName != null) {
                    Text("Use for", fontWeight = FontWeight.SemiBold)
                    Choice(!forAll, "$kidName only") { forAll = false }
                    Choice(forAll, "All kids") { forAll = true }
                }
                if (hasOwnRule) TextButton(onUseFamily) { Text(if (kidName != null) "Remove $kidName's own rule" else "Remove this rule") }
                if (onBonus != null && rule.mode == AppMode.ALLOWED && rule.limitMin >= 0)
                    TextButton({ onBonus(15) }) { Text("Give 15 more minutes in this app today") }
                if (onUninstall != null && !app.system) TextButton(onUninstall) { Text("Uninstall from the device", color = Warn) }
            }
        },
        confirmButton = { TextButton({ if (shelf != group) onGroup(shelf); onSave(AppRule(mode, if (mode == AppMode.ALLOWED) limit else -1), forAll) }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
