package dev.darkv.fedorafamily.kid

import android.os.SystemClock

/**
 * The time the rules go by: the family hub's clock as of the last connection, moved on by the time since then as
 * counted from boot. Changing the device's date or clock while it is out of touch doesn't give a fresh day or move its
 * hours. After a restart, until the hub is reached again, it starts from the device's clock.
 */
object KidClock {
    /** A moment both ways: [wall] in epoch ms, [up] in elapsedRealtime of the boot numbered [boot]. */
    @kotlinx.serialization.Serializable
    data class Anchor(val wall: Long, val up: Long, val boot: Int)

    @Volatile var anchor: Anchor? = null
        private set

    fun now(): Long = anchor?.let { it.wall + (SystemClock.elapsedRealtime() - it.up) } ?: System.currentTimeMillis()

    /** Today and the time of day by [now], in the device's time zone. */
    fun today(): java.time.LocalDate = at().toLocalDate()
    fun time(): java.time.LocalTime = at().toLocalTime()
    private fun at() = java.time.Instant.ofEpochMilli(now()).atZone(java.time.ZoneId.systemDefault())

    /** Starts from a saved anchor when it is from this boot, else from the device's clock. */
    fun start(saved: Anchor?, boot: Int): Anchor {
        val a = saved?.takeIf { it.boot == boot && it.up <= SystemClock.elapsedRealtime() } ?: Anchor(System.currentTimeMillis(), SystemClock.elapsedRealtime(), boot)
        anchor = a
        return a
    }

    /** The hub's clock read just now. */
    fun hub(time: Long, boot: Int): Anchor = Anchor(time, SystemClock.elapsedRealtime(), boot).also { anchor = it }
}
