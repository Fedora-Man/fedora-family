package dev.darkv.fedorafamily.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.darkv.fedorafamily.R
import dev.darkv.fedorafamily.manage.Release
import dev.darkv.fedorafamily.manage.changesSince
import dev.darkv.fedorafamily.manage.parseChangelog
import dev.darkv.fedorafamily.model.Kid
import dev.darkv.fedorafamily.net.newerVersion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What's new, from the changelog this app carries. After Family Parents updates itself, a notification says so and
 * opens the list. When a kid's Family Kids updates, the kid's line in the app says so instead; no notification.
 */
object WhatsNew {
    /** On the intent that opens the app from the notification. */
    const val EXTRA = "whats-new"

    /** Set when the notification is tapped: the screens open What's new. */
    val show = MutableStateFlow(false)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("whats-new", Context.MODE_PRIVATE)

    fun log(ctx: Context): List<Release> =
        try { ctx.assets.open("changelog.md").bufferedReader().use { parseChangelog(it.readText()) } } catch (_: Exception) { emptyList() }

    /**
     * Called whenever the app or its service starts: once per new version, a notification that Family Parents was
     * updated. Nothing on a fresh install, nor on the first start of a version from before this check, other than
     * after an update.
     */
    fun check(ctx: Context) {
        val now = SelfUpdate.version(ctx).ifEmpty { return }
        val p = prefs(ctx)
        val ran = p.getString("ran", null)
        if (ran == now) return
        val updated = if (ran != null) newerVersion(now, ran) else updatedOnce(ctx)
        p.edit().putString("ran", now).commit()
        if (updated) notify(ctx, now, ran.orEmpty())
    }

    /** Installed over an earlier version, rather than fresh. */
    private fun updatedOnce(ctx: Context) = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { it.lastUpdateTime > it.firstInstallTime }
    } catch (_: Exception) {
        false
    }

    private fun notify(ctx: Context, now: String, from: String) {
        val news = changesSince(log(ctx), from, now).flatMap { it.changes }.filter { it.app != "kids" }.map { it.text }
        val open = (ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: return)
            .putExtra(EXTRA, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("update", "Updates", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(
            10, Notification.Builder(ctx, "update").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Family Parents updated to $now")
                .setContentText(news.firstOrNull() ?: "Tap to see what's new.")
                .setStyle(Notification.BigTextStyle().bigText(if (news.isEmpty()) "Tap to see what's new." else news.take(3).joinToString("\n") { "• $it" }))
                .setContentIntent(PendingIntent.getActivity(ctx, 10, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true).build(),
        )
    }

    private val kids = MutableStateFlow<Map<String, String>?>(null)

    /** The Family Kids version this phone last showed the parent, per kid. */
    fun kidsSeen(ctx: Context): StateFlow<Map<String, String>> {
        if (kids.value == null) kids.value = prefs(ctx).all.mapNotNull { (k, v) ->
            if (k.startsWith("kid.") && v is String) k.removePrefix("kid.") to v else null
        }.toMap()
        @Suppress("UNCHECKED_CAST")
        return kids as StateFlow<Map<String, String>>
    }

    /** [k]'s Family Kids version, when it updated since the parent last looked; null otherwise. */
    fun kidUpdated(k: Kid, seen: Map<String, String>): String? {
        val has = k.status?.version.orEmpty()
        val was = seen[k.id] ?: return null
        return has.takeIf { it.isNotEmpty() && newerVersion(it, was) }
    }

    /**
     * Remembers what the kids' devices run: all of them once the parent has looked at What's new, and otherwise only
     * a kid seen for the first time, so a device that joins doesn't show as updated.
     */
    @Synchronized
    fun seeKids(ctx: Context, list: List<Kid>, all: Boolean) {
        val seen = kidsSeen(ctx).value
        val fresh = list.mapNotNull { k ->
            val has = k.status?.version.orEmpty()
            if (has.isNotEmpty() && seen[k.id] != has && (all || k.id !in seen)) k.id to has else null
        }
        if (fresh.isEmpty()) return
        prefs(ctx).edit().apply { fresh.forEach { (id, v) -> putString("kid.$id", v) } }.apply()
        kids.value = seen + fresh
    }
}
