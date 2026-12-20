package dev.darkv.fedorafamily.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val Blue = Color(0xFF3C6EB4)
val Green = Color(0xFF2E7D6B)
val Orange = Color(0xFFE0703A)
val Warn = Color(0xFFC2410C)

/** [dark] is the device's own dark mode unless a screen picks one, as the kid's Space world does. */
@Composable
fun FamilyTheme(accent: Color, dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val scheme = if (dark) darkColorScheme(
        primary = lighten(accent), onPrimary = Color(0xFF10131A),
        primaryContainer = accent.copy(alpha = 0.35f).over(Color(0xFF14171C)), onPrimaryContainer = Color(0xFFE9EDF5),
        secondaryContainer = Color(0xFF2A303A), onSecondaryContainer = Color(0xFFE9EDF5),
        background = Color(0xFF14171C), onBackground = Color(0xFFE9EDF5),
        surface = Color(0xFF14171C), onSurface = Color(0xFFE9EDF5),
        surfaceVariant = Color(0xFF1E232B), onSurfaceVariant = Color(0xFFA9B2C0),
        surfaceContainer = Color(0xFF1E232B), surfaceContainerHigh = Color(0xFF242A33), surfaceContainerHighest = Color(0xFF2A303A),
        surfaceContainerLow = Color(0xFF1A1E25), outline = Color(0xFF596273), outlineVariant = Color(0xFF333A46),
        error = Color(0xFFFF9B80),
    ) else lightColorScheme(
        primary = accent, onPrimary = Color.White,
        primaryContainer = accent.copy(alpha = 0.16f).over(Color(0xFFF6F4EF)), onPrimaryContainer = Color(0xFF1B2430),
        secondaryContainer = Color(0xFFE9E5DC), onSecondaryContainer = Color(0xFF1B2430),
        background = Color(0xFFF6F4EF), onBackground = Color(0xFF1B2430),
        surface = Color(0xFFF6F4EF), onSurface = Color(0xFF1B2430),
        surfaceVariant = Color(0xFFECE9E1), onSurfaceVariant = Color(0xFF5A6474),
        surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFECE9E1),
        surfaceContainerLow = Color.White, outline = Color(0xFF8A93A1), outlineVariant = Color(0xFFDAD6CC),
        error = Warn,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

private fun Color.over(bg: Color) = Color(
    red * alpha + bg.red * (1 - alpha), green * alpha + bg.green * (1 - alpha), blue * alpha + bg.blue * (1 - alpha),
)

private fun lighten(c: Color) = Color(c.red + (1 - c.red) * 0.45f, c.green + (1 - c.green) * 0.45f, c.blue + (1 - c.blue) * 0.45f)

/** A white rounded block that groups related rows. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content) }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), modifier.padding(start = 4.dp, top = 10.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
    )
}

@Composable
fun Dim(text: String, modifier: Modifier = Modifier, align: TextAlign? = null) {
    if (text.isEmpty()) return
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, textAlign = align)
}

/** The first letter of a name in a coloured circle, in place of a photo or an app icon. */
@Composable
fun Initial(name: String, size: Int = 40, color: Color? = null) {
    val colors = listOf(Blue, Green, Orange, Color(0xFF8E5BB5), Color(0xFFB5487A), Color(0xFF5B7F2B))
    val c = color ?: colors[(name.hashCode() and 0x7fffffff) % colors.size]
    Box(Modifier.size(size.dp).clip(CircleShape).background(c).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase().ifEmpty { "?" }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size * 0.42f).sp)
    }
}

/**
 * The buddies, drawn as Google's Noto emoji bundled with the app (Apache 2.0), so a buddy looks the same on every
 * maker's tablet and in the parents' app; a phone's own emoji font draws them differently.
 */
private val BUDDY_IMAGES = mapOf(
    "🦊" to dev.darkv.fedorafamily.R.drawable.buddy_1f98a, "🐼" to dev.darkv.fedorafamily.R.drawable.buddy_1f43c,
    "🦁" to dev.darkv.fedorafamily.R.drawable.buddy_1f981, "🐸" to dev.darkv.fedorafamily.R.drawable.buddy_1f438,
    "🐙" to dev.darkv.fedorafamily.R.drawable.buddy_1f419, "🦄" to dev.darkv.fedorafamily.R.drawable.buddy_1f984,
    "🐯" to dev.darkv.fedorafamily.R.drawable.buddy_1f42f, "🐨" to dev.darkv.fedorafamily.R.drawable.buddy_1f428,
    "🐰" to dev.darkv.fedorafamily.R.drawable.buddy_1f430, "🐧" to dev.darkv.fedorafamily.R.drawable.buddy_1f427,
    "🦖" to dev.darkv.fedorafamily.R.drawable.buddy_1f996, "🐳" to dev.darkv.fedorafamily.R.drawable.buddy_1f433,
    "🤖" to dev.darkv.fedorafamily.R.drawable.buddy_1f916, "👽" to dev.darkv.fedorafamily.R.drawable.buddy_1f47d,
    "🐶" to dev.darkv.fedorafamily.R.drawable.buddy_1f436, "🐱" to dev.darkv.fedorafamily.R.drawable.buddy_1f431,
)

/** A buddy [size] across: its bundled picture, or the emoji itself for one the app doesn't have a picture of. */
@Composable
fun Buddy(emoji: String, size: Int) {
    val id = BUDDY_IMAGES[emoji]
    if (id != null) androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(id), null, Modifier.size(size.dp))
    else Text(emoji, fontSize = (size * 0.85f).sp)
}

/**
 * A kid's picture, as their device sent it: the photo they picked, or their buddy on their color. The first letter of
 * their name until the device has sent one.
 */
@Composable
fun KidPicture(name: String, picture: String?, size: Int = 40) {
    val photo = androidx.compose.runtime.remember(picture) {
        if (picture == null || picture.isEmpty() || picture.startsWith("buddy:")) null
        else try {
            dev.darkv.fedorafamily.net.unb64(picture).let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
                ?.asImageBitmap()
        } catch (_: Exception) { null }
    }
    val buddy = picture?.takeIf { it.startsWith("buddy:") }?.split(':')
    when {
        photo != null -> androidx.compose.foundation.Image(
            photo, null, Modifier.size(size.dp).clip(CircleShape), contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        )
        buddy != null && buddy.size >= 3 -> {
            val c = buddy[2].toLongOrNull(16)?.let { Color(it.toInt()) } ?: Orange
            Box(
                Modifier.size(size.dp).clip(CircleShape).background(c.copy(alpha = 0.25f)).border(2.dp, c, CircleShape).clearAndSetSemantics {},
                contentAlignment = Alignment.Center,
            ) { Buddy(buddy[1], (size * 0.64f).toInt()) }
        }
        else -> Initial(name, size)
    }
}

/** A value with a minus and a plus button. */
@Composable
fun Stepper(text: String, onMinus: () -> Unit, onPlus: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onMinus) { Text("−", fontSize = 22.sp) }
        Text(text, Modifier.width(112.dp), textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        FilledTonalIconButton(onPlus) { Text("+", fontSize = 22.sp) }
    }
}

/** A time of day in minutes after midnight, as 07:30. Midnight at the end of the day is 24:00; later is the next day's. */
fun clock(minutes: Int) = if (minutes == 24 * 60) "24:00" else (minutes % (24 * 60)).let { "%02d:%02d".format(it / 60, it % 60) }

/** A day's hours, as 07:00–20:00, or 07:00–00:30 (next day) when they run past midnight. */
fun hoursText(open: Int, close: Int, nextDay: String = "next day") = "${clock(open)}–${clock(close)}" + if (close > 24 * 60) " ($nextDay)" else ""

fun duration(seconds: Int): String {
    val m = seconds / 60
    return when {
        seconds < 60 -> "under a minute"
        m < 60 -> "$m min"
        m % 60 == 0 -> "${m / 60} h"
        else -> "${m / 60} h ${m % 60} min"
    }
}

/** Day names by their place in a kid's list of days, which is kept Monday first. */
val DAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

/** The order the week is shown in: from the day after the weekend, so Sunday first with a Friday and Saturday weekend. */
fun weekOrder(weekend: List<Int>): List<Int> {
    val last = weekend.firstOrNull { (it + 1) % 7 !in weekend } ?: 6
    return List(7) { (last + 1 + it) % 7 }
}

/** "Sunday to Thursday", "Saturday and Sunday" or "Friday": a run of [days] in the week's order. */
fun daysText(days: List<Int>, weekend: List<Int>): String {
    val run = weekOrder(weekend).filter { it in days }
    return when (run.size) {
        0 -> ""
        1 -> DAYS[run[0]]
        2 -> "${DAYS[run[0]]} and ${DAYS[run[1]]}"
        else -> "${DAYS[run.first()]} to ${DAYS[run.last()]}"
    }
}
