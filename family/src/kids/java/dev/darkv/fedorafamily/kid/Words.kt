package dev.darkv.fedorafamily.kid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/** The language of the kid's screens, as a parent picked for this kid: English, or Arabic from right to left. */
object Lang {
    var arabic by mutableStateOf(false)
}

/** The kid's words in their language. */
fun tx(en: String, ar: String) = if (Lang.arabic) ar else en

/** Lays the kid's screens out right to left in Arabic. */
@Composable
fun KidDirection(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides if (Lang.arabic) LayoutDirection.Rtl else LayoutDirection.Ltr, content = content)

/** "1 h 20 min", or "١ س ٢٠ د" in Arabic, with Western digits as on the clock. */
fun kidDuration(seconds: Int): String {
    val m = (seconds + 59) / 60
    return when {
        seconds <= 0 -> tx("no time", "لا وقت")
        seconds < 60 -> tx("under a minute", "أقل من دقيقة")
        m < 60 -> tx("$m min", "$m دقيقة")
        m % 60 == 0 -> tx("${m / 60} h", "${m / 60} ساعة")
        else -> tx("${m / 60} h ${m % 60} min", "${m / 60} ساعة و${m % 60} دقيقة")
    }
}

fun kidMinutes(m: Int) = kidDuration(m * 60)

/** Why the kid asks for more time. */
val REASONS = listOf("homework", "game", "family")

fun reasonWords(r: String) = when (r) {
    "homework" -> tx("📚 Homework", "📚 واجبات")
    "game" -> tx("🎮 Finish my game", "🎮 أكمل لعبتي")
    "family" -> tx("📺 With the family", "📺 مع العائلة")
    else -> r
}
