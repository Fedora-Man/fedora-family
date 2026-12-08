package dev.darkv.fedorafamily.model

/** Kinds of app a parent may want usable while the device is locked. */
enum class Essential(val title: String) { PHONE("Phone"), CLOCK("Clock"), CAMERA("Camera"), PRAYER("Prayer times") }

private val clocks = setOf(
    "com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage", "com.hihonor.deskclock",
    "com.huawei.deskclock", "com.miui.clock", "com.oneplus.deskclock", "com.coloros.alarmclock",
)
private val prayers = setOf("com.bitsmedia.android.muslimpro", "com.athan", "com.haz.prayer", "com.parfield.prayers.lite")
private val prayerWords = listOf("prayer", "salah", "salat", "athan", "adhan", "azan", "qibla", "أذان", "اذان", "صلاة", "الصلاة", "قبلة")

/**
 * Apps on the kid's device that look like a phone, a clock, a camera or prayer times: suggestions only, for a parent to
 * pick from. Guessed from the device's own phone app, known app ids and the apps' names, so it can miss or be wrong.
 */
fun essentialSuggestions(installed: List<AppInfo>): List<Pair<Essential, AppInfo>> = installed.mapNotNull { a ->
    val pkg = a.pkg.lowercase()
    val label = a.label.lowercase()
    val kind = when {
        a.phone || label == "phone" || label == "الهاتف" -> Essential.PHONE
        pkg in clocks || label == "clock" || label == "الساعة" -> Essential.CLOCK
        (a.system && pkg.contains("camera")) || label == "camera" || label == "الكاميرا" -> Essential.CAMERA
        pkg in prayers || prayerWords.any { label.contains(it) } -> Essential.PRAYER
        else -> null
    }
    kind?.let { it to a }
}.sortedWith(compareBy({ it.first.ordinal }, { it.second.label.lowercase() }))
