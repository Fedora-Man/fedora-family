package dev.darkv.fedorafamily.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.darkv.fedorafamily.R
import dev.darkv.fedorafamily.net.AppRelease
import dev.darkv.fedorafamily.net.newerVersion
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Family Parents updating itself from the release the hubs found on GitHub. Android lets an app update itself without
 * asking once it installed itself last: after the first update, which Android asks about once, later ones go through
 * by themselves. Until then the app shows an Update button.
 */
object SelfUpdate {
    /** What the screens show: empty while nothing is going on. */
    val state = MutableStateFlow("")
    @Volatile private var busy = false

    /** Where this phone's hub keeps its files, among them the APKs of a release a home hub carries. */
    @Volatile var files: File? = null

    fun version(ctx: Context): String = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }

    /** [r]'s Family Parents APK on this phone, for a release a home hub carries, once it has arrived. */
    private fun local(r: AppRelease): File? =
        r.parentsFile.takeIf { it.isNotEmpty() }?.let { id -> files?.let { File(it, "$id.apk") } }?.takeIf { it.isFile }

    /** Whether [r] has a Family Parents newer than this one, ready to install. */
    fun available(ctx: Context, r: AppRelease?): Boolean =
        r != null && (local(r) != null || (!r.fromHub && r.parents.isNotEmpty())) && newerVersion(r.version, version(ctx))

    /** Whether this app may install APKs at all: Android's "Install unknown apps" for it. */
    fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** Whether an update goes through without a tap: this app installed itself last, and may install. */
    fun silent(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31 || !allowed(ctx)) return false
        return try {
            val info = ctx.packageManager.getInstallSourceInfo(ctx.packageName)
            info.installingPackageName == ctx.packageName || (Build.VERSION.SDK_INT >= 34 && info.updateOwnerPackageName == ctx.packageName)
        } catch (_: Exception) {
            false
        }
    }

    /** Android's page for allowing this app to install apps. */
    fun allowIntent(ctx: Context) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Updates by itself; called whenever the hubs learn of a release or one's APK arrives. Once this app installed
     * itself, that needs no tap. Until then (the first update after installing it from a browser, say) Android asks to
     * confirm, once, through a notification; that is asked once per version, not again each time this is called.
     */
    fun maybeAuto(ctx: Context, r: AppRelease?) {
        if (!available(ctx, r) || !allowed(ctx)) return
        if (silent(ctx)) { start(ctx, r!!); return }
        val prefs = ctx.getSharedPreferences("self-update", Context.MODE_PRIVATE)
        if (prefs.getString("asked", "") == r!!.version) return
        prefs.edit().putString("asked", r.version).apply()
        start(ctx, r)
    }

    /**
     * Hands [r]'s Family Parents to Android: the copy the hubs brought to this phone, or a download from GitHub.
     * Installing over this app ends it; it starts again after.
     */
    fun start(ctx: Context, r: AppRelease) {
        val here = local(r)
        if (busy || (here == null && (r.fromHub || r.parents.isEmpty()))) return
        busy = true
        val app = ctx.applicationContext
        Thread({
            val apk = File(app.cacheDir, "parents.apk")
            try {
                if (here != null) here.copyTo(apk, overwrite = true)
                else {
                    state.value = "Downloading Family Parents ${r.version}…"
                    val conn = URL(r.parents).openConnection() as HttpURLConnection
                    conn.connectTimeout = 20_000
                    conn.readTimeout = 30_000
                    if (conn.responseCode !in 200..299) throw Exception("GitHub answered ${conn.responseCode}")
                    conn.inputStream.use { input -> apk.outputStream().use { input.copyTo(it) } }
                }
                val archive = app.packageManager.getPackageArchiveInfo(apk.path, 0)
                if (archive?.packageName != app.packageName) throw Exception("The download isn't Family Parents")
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                // This app becomes the one that updates itself, so later updates need no tap (Android 14+).
                if (Build.VERSION.SDK_INT >= 34) params.setRequestUpdateOwnership(true)
                val session = installer.openSession(installer.createSession(params))
                session.openWrite("app.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                state.value = "Installing Family Parents ${r.version}…"
                val done = PendingIntent.getBroadcast(
                    app, 7, Intent(app, SelfUpdateReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
                )
                session.commit(done.intentSender)
            } catch (e: Exception) {
                failed(e.message ?: "It failed")
            } finally {
                apk.delete()
            }
        }, "self-update").apply { isDaemon = true; start() }
    }

    fun failed(why: String) {
        busy = false
        state.value = "Couldn't update: $why"
    }

    /**
     * Android wants a tap: open its prompt, and say so in a notification too. While the app isn't on screen, Android
     * blocks the prompt without an error (background activity launch), so the notification is what the parent sees.
     */
    fun ask(ctx: Context, prompt: Intent) {
        busy = false
        state.value = ""
        prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("update", "Updates", NotificationManager.IMPORTANCE_DEFAULT))
        nm.notify(
            9, Notification.Builder(ctx, "update").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("A new Family Parents is ready").setContentText("Tap to update.")
                .setContentIntent(PendingIntent.getActivity(ctx, 9, prompt, PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build(),
        )
        try { ctx.startActivity(prompt) } catch (_: Exception) {}
    }
}

class SelfUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val prompt = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (prompt != null) SelfUpdate.ask(ctx, prompt) else SelfUpdate.failed("Android didn't say why")
            }
            // On success this process ends with the old version; the new one starts by itself.
            PackageInstaller.STATUS_SUCCESS -> SelfUpdate.state.value = ""
            else -> SelfUpdate.failed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "It failed")
        }
    }
}
