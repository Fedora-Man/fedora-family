package dev.darkv.fedorafamily.kid

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.view.accessibility.AccessibilityEvent

/**
 * Tells the rules which app came to the front the moment it does. Android delivers these events to the app itself,
 * which also keeps phone makers' battery savers (Honor's among them) from freezing Family Kids, and with it the rules.
 */
class WatchService : AccessibilityService() {
    override fun onServiceConnected() {
        live = this
        KidService.start(this)
        Engine.get(this).nudge()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        val cls = e.className?.toString() ?: return
        // Only whole screens of apps: not keyboards, dialogs of the system bar, or toasts.
        val activity = try { packageManager.getActivityInfo(ComponentName(pkg, cls), 0); true } catch (_: Exception) { false }
        if (!activity) return
        val engine = Engine.get(this)
        engine.device.shown(pkg)
        engine.nudge()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (live === this) live = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var live: WatchService? = null

        /** Presses Home for the kid: that ends split screen, which a lock screen can't cover whole. */
        fun home(): Boolean = live?.performGlobalAction(GLOBAL_ACTION_HOME) == true
    }
}
