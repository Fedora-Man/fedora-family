package dev.darkv.fedorafamily.kid

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.darkv.fedorafamily.model.RING_MINUTES
import dev.darkv.fedorafamily.model.Ring
import dev.darkv.fedorafamily.ui.FamilyTheme
import dev.darkv.fedorafamily.ui.Orange
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Rings the device when a parent asks, so it can be found: an alarm sound at the parent's volume, also on silent and
 * in Do Not Disturb, with a Stop screen on top of everything. It stops by itself after [RING_MINUTES], and the
 * device's own alarm volume comes back afterwards.
 */
class Ringer(private val ctx: Context) {
    /** Ringing now. */
    val on = MutableStateFlow(false)
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var oldVolume = -1
    private var current = ""
    private val done = mutableSetOf<String>()
    private val timeout = Runnable { stop() }

    /** Follows the policy's [ring]: a new one starts ringing, none stops it. */
    fun follow(ring: Ring?) = main.post {
        if (ring == null) { stop(); return@post }
        if (ring.id == current || ring.id in done) return@post
        // Only while it is fresh, by this device's clock: allowing for a clock a few minutes off the hub's.
        val age = KidClock.now() - ring.at
        if (age > RING_MINUTES * 60_000L || age < -5 * 60_000L) { done += ring.id; return@post }
        start(ring)
    }

    private fun start(ring: Ring) {
        stop()
        current = ring.id
        val audio = ctx.getSystemService(AudioManager::class.java)
        try {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            oldVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
            audio.setStreamVolume(AudioManager.STREAM_ALARM, (max * ring.volume / 100.0).toInt().coerceIn(1, max), 0)
        } catch (_: Exception) {
            oldVolume = -1
        }
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = try {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(ctx, uri)
                isLooping = true
                prepare()
                start()
            }
        } catch (_: Exception) {
            null
        }
        on.value = true
        main.postDelayed(timeout, RING_MINUTES * 60_000L)
        try {
            ctx.startActivity(Intent(ctx, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
        }
    }

    /** Stops ringing, and puts the alarm volume back. */
    fun stop() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post(::stop); return }
        main.removeCallbacks(timeout)
        player?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
        player = null
        if (oldVolume >= 0) try {
            ctx.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, oldVolume, 0)
        } catch (_: Exception) {
        }
        oldVolume = -1
        if (current.isNotEmpty()) done += current
        current = ""
        on.value = false
    }
}

/** The Stop screen while the device rings, also over the device's own lock screen. */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        enableEdgeToEdge()
        val engine = Engine.get(this)
        setContent {
            FamilyTheme(Orange) { KidDirection {
                val on by engine.ringer.on.collectAsStateWithLifecycle()
                LaunchedEffect(on) { if (!on) finish() }
                BackHandler {}
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.widthIn(max = 520.dp).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            Text("🔔", fontSize = 72.sp)
                            Text(tx("A parent is looking for this device", "أحد الوالدين يبحث عن هذا الجهاز"), fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            Button({ engine.ringer.stop() }, Modifier.height(64.dp)) { Text(tx("Stop ringing", "أوقف الرنين"), fontSize = 22.sp) }
                        }
                    }
                }
            } }
        }
    }
}
