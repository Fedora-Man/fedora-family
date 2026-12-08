package dev.darkv.fedorafamily.kid

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.darkv.fedorafamily.model.KidPolicy
import dev.darkv.fedorafamily.model.askOpensAt
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** "Back in 1 h 20 min, at 7:00", counting down. [tick] changes to count again. */
@Suppress("UNUSED_PARAMETER")
fun backText(unlockAt: Long, tick: Int = 0): String {
    val t = Instant.ofEpochMilli(unlockAt).atZone(ZoneId.systemDefault())
    val time = t.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    val left = ((unlockAt - KidClock.now()) / 1000).toInt()
    val today = KidClock.today()
    return when {
        left <= 0 -> tx("Opening…", "يُفتح الآن…")
        left < 12 * 3600 && t.toLocalDate() == today -> tx("Back in ${kidDuration(left)}, at $time", "يعود بعد ${kidDuration(left)}، الساعة $time")
        t.toLocalDate() == today.plusDays(1) -> tx("Back tomorrow at $time", "يعود غدًا الساعة $time")
        t.toLocalDate() == today -> tx("Back at $time", "يعود الساعة $time")
        else -> tx("Back ${t.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }} at $time", "يعود الساعة $time")
    }
}

/**
 * Asking for more time: why (optional) and how much. While a parent hasn't answered it says so, and the answer
 * shows where the kid looks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskTime(engine: Engine, policy: KidPolicy?) {
    val asked by engine.asked.collectAsStateWithLifecycle()
    var reason by remember { mutableStateOf("") }
    val pending = policy?.timeRequest
    Text(tx("Ask for more time", "اطلب وقتًا إضافيًا"), fontWeight = FontWeight.SemiBold)
    if (pending != null) {
        Text(
            tx("👀 Waiting for a parent… (you asked for ${kidMinutes(pending.minutes)})", "👀 ننتظر أحد الوالدين… (طلبت ${kidMinutes(pending.minutes)})"),
            color = MaterialTheme.colorScheme.primary,
        )
        return
    }
    // A wait after recent asks or a parent's lock, or asking turned off: say when, and count down to it.
    val opens = policy?.askOpensAt() ?: 0L
    var now by remember { mutableLongStateOf(KidClock.now()) }
    LaunchedEffect(opens) {
        while (now < opens) {
            delay(1000)
            now = KidClock.now()
        }
    }
    if (now < opens) {
        val off = (policy?.askOffUntil ?: 0L) > now
        val at = Instant.ofEpochMilli(opens).atZone(ZoneId.systemDefault())
        val time = at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
        val today = at.toLocalDate() == KidClock.today()
        Text(
            when {
                off && opens == Long.MAX_VALUE -> tx("A parent turned asking off for now.", "أوقف أحد الوالدين الطلبات حاليًا.")
                off && !today -> tx("A parent turned asking off until tomorrow.", "أوقف أحد الوالدين الطلبات حتى الغد.")
                off -> tx("A parent turned asking off until $time.", "أوقف أحد الوالدين الطلبات حتى الساعة $time.")
                else -> tx("⏳ You can ask again at $time", "⏳ يمكنك الطلب مجددًا الساعة $time")
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (r in REASONS) FilterChip(reason == r, { reason = if (reason == r) "" else r }, label = { Text(reasonWords(r)) })
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (m in listOf(15, 30, 60)) FilledTonalButton({ engine.askTime(m, reason) }) { Text("+" + kidMinutes(m)) }
    }
    if (asked.isNotEmpty()) Text(asked, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The tasks a kid can do to earn time, with what happened to each today. */
@Composable
fun EarnList(engine: Engine, policy: KidPolicy) {
    var note by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (policy.chores.isEmpty()) Text(tx("No tasks yet. A parent can add some.", "لا توجد مهام بعد. يمكن لأحد الوالدين إضافتها."))
        for (c in policy.chores) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.emoji, fontSize = 30.sp)
            Column(Modifier.padding(horizontal = 12.dp).weight(1f)) {
                Text(c.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text("+" + kidMinutes(c.minutes), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (c.id) {
                in policy.earned -> Text(tx("✓ Earned", "✓ تم"), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                in policy.claimed -> Text(tx("👀 Asked", "👀 بانتظار"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> FilledTonalButton({
                    note = if (engine.didChore(c.id)) tx("Told your parents. They'll check! 👀", "أخبرنا والديك. سيتحققون! 👀")
                    else tx("Your parents can't be reached right now.", "لا يمكن الوصول إلى والديك الآن.")
                }) { Text(tx("I did it!", "أنجزتها!")) }
            }
        }
        if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * A small button on the lock screen for an emergency: a parent reads out the six-digit code from Family Parents, over
 * the phone if need be, and the device opens for a while without needing a connection.
 */
@Composable
fun EmergencyCode(engine: Engine) {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }) { Text(tx("🆘 Emergency code from a parent", "🆘 رمز طوارئ من أحد الوالدين")) }
    if (open) CodeDialog(
        tx("Emergency code", "رمز الطوارئ"),
        tx("Ask a parent for the code in Family Parents and type it here.", "اطلب الرمز من أحد والديك من تطبيق Family Parents واكتبه هنا."),
        tx("Unlock", "افتح"), engine::useCode, { open = false },
    )
}

/** Six digits from a parent's Family Parents, typed on this device. [onTry] says what came of them. */
@Composable
fun CodeDialog(title: String, text: String, action: String, onTry: (String) -> CodeResult, onClose: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text)
                OutlinedTextField(
                    code, { code = it.filter(Char::isDigit).take(6); note = "" },
                    label = { Text(tx("6 digits", "٦ أرقام")) }, singleLine = true, isError = note.isNotEmpty(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 24.sp, letterSpacing = 4.sp),
                )
                if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton({
                when (val r = onTry(code)) {
                    is CodeResult.Open -> onClose()
                    is CodeResult.Wrong -> { note = tx("That code doesn't work. Check it with your parent.", "هذا الرمز لا يعمل. تأكد منه مع والديك."); code = "" }
                    is CodeResult.Wait -> note = tx("Too many tries. Try again in ${kidDuration(r.seconds)}.", "محاولات كثيرة. حاول بعد ${kidDuration(r.seconds)}.")
                }
            }, enabled = code.length == 6) { Text(action) }
        },
        dismissButton = { TextButton(onClose) { Text(tx("Cancel", "إلغاء")) } },
    )
}
