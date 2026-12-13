package dev.darkv.fedorafamily.manage

import android.os.Handler
import android.os.Looper
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.staticCompositionLocalOf
import dev.darkv.fedorafamily.model.Kid
import dev.darkv.fedorafamily.model.Mutation
import dev.darkv.fedorafamily.model.minutesText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The one-tap actions on a kid, each confirmed by a message with Undo, since a stray tap on a list is easy. Bonus time
 * goes out only once the chance to undo it has passed, because a kid's device may use it at once. A lock goes out at
 * once, and Undo unlocks again.
 */
class Actions(private val c: Controller, private val snack: SnackbarHostState, private val scope: CoroutineScope) {
    private val handler = Handler(Looper.getMainLooper())

    fun bonus(kid: Kid, minutes: Int) {
        val give = Runnable { c.send(Mutation.AddBonus(kid.id, minutes)) }
        handler.postDelayed(give, UNDO_MS)
        show("Giving ${kid.name} ${minutesText(minutes)} more") {
            handler.removeCallbacks(give)
            show("Didn't give the time", null)
        }
    }

    fun lock(kid: Kid, locked: Boolean) {
        c.send(Mutation.SetLocked(kid.id, locked))
        show(if (locked) "Locked ${kid.name}'s device" else "Unlocked ${kid.name}'s device") { c.send(Mutation.SetLocked(kid.id, !locked)) }
    }

    /** Ends an unlock for a while or an emergency code: the device goes back to its usual rules. */
    fun lockAgain(kid: Kid) {
        c.send(Mutation.EndCodes(kid.id))
        show("${kid.name}'s device is back to its usual rules", null)
    }

    /**
     * Unlocks a locked device. A parent's lock just ends and its schedule takes over again; only when its own rules
     * (hours, time, a break) would still lock it does it open until a parent locks it again.
     */
    fun unlock(kid: Kid) {
        val f = c.family.value
        val ruled = f == null || rulesLock(f, kid, System.currentTimeMillis())
        if (kid.locked && !ruled) {
            c.send(Mutation.SetLocked(kid.id, false))
            show("Unlocked ${kid.name}'s device · back to its schedule") { c.send(Mutation.SetLocked(kid.id, true)) }
        } else if (kid.locked) {
            c.send(Mutation.ForceOpen(kid.id, true))
            show("Opened ${kid.name}'s device until you lock it") { c.send(Mutation.SetLocked(kid.id, true)) }
        } else forceOpen(kid)
    }

    /** Opens the device until a parent locks it again, whatever its hours, time and breaks say. */
    fun forceOpen(kid: Kid) {
        c.send(Mutation.ForceOpen(kid.id, true))
        show("Opened ${kid.name}'s device until you lock it") { c.send(Mutation.ForceOpen(kid.id, false)) }
    }

    /**
     * Locks a device a parent opened: the open ends and its schedule takes over again, so it opens by itself at its
     * next hours. Only if its own rules would leave it usable right now does a parent's lock hold it.
     */
    fun relock(kid: Kid) {
        c.send(Mutation.ForceOpen(kid.id, false))
        val f = c.family.value
        val ruled = f == null || rulesLock(f, kid, System.currentTimeMillis())
        if (!ruled) c.send(Mutation.SetLocked(kid.id, true))
        show(if (ruled) "Locked ${kid.name}'s device · back to its schedule" else "Locked ${kid.name}'s device") {
            c.send(Mutation.ForceOpen(kid.id, true))
        }
    }


    private fun show(text: String, undo: (() -> Unit)?) {
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            val r = snack.showSnackbar(text, if (undo != null) "Undo" else null, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) undo?.invoke()
        }
    }

    companion object {
        /** A little longer than a short message shows, so Undo works for as long as it's on screen. */
        const val UNDO_MS = 5_000L
    }
}

val LocalActions = staticCompositionLocalOf<Actions> { error("No Actions here") }
