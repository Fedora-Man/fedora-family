package dev.darkv.fedorafamily.kid

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.darkv.fedorafamily.net.ANSWER_SEC
import dev.darkv.fedorafamily.net.Msg
import dev.darkv.fedorafamily.net.b64
import dev.darkv.fedorafamily.net.newId
import dev.darkv.fedorafamily.net.unb64
import dev.darkv.fedorafamily.talk.VoicePlayer
import dev.darkv.fedorafamily.talk.VoiceRecorder
import dev.darkv.fedorafamily.talk.canRecord
import dev.darkv.fedorafamily.talk.mayRecord
import dev.darkv.fedorafamily.ui.FamilyTheme
import dev.darkv.fedorafamily.ui.Orange
import dev.darkv.fedorafamily.ui.Warn
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A parent talking to this device, like a walkie-talkie: it plays as the parent speaks, over whatever is open, with a
 * screen that says who it is. For [ANSWER_SEC] after, the kid can hold a button there to answer that parent's device,
 * and nobody else's. One way at a time: when the parent speaks again, the kid's answer stops.
 */
class KidTalk(private val ctx: Context, private val send: (Msg) -> Boolean) {
    /** The parent's device and name; whether the parent is being heard now, or the kid is answering. */
    data class State(val parent: String, val name: String, val hearing: Boolean = false, val answering: Boolean = false)

    /** Null while nobody talks. */
    val state = MutableStateFlow<State?>(null)
    private val main = Handler(Looper.getMainLooper())
    private var player: VoicePlayer? = null
    private var playing = ""
    private var recorder: VoiceRecorder? = null
    private val quiet = Runnable { if (player == null && recorder == null) state.value = null else keepOpen() }

    private fun keepOpen() {
        main.removeCallbacks(quiet)
        main.postDelayed(quiet, ANSWER_SEC * 1000L)
    }

    /** A piece of what a parent says. */
    fun heard(m: Msg.Voice) = main.post {
        if (m.from.isEmpty()) return@post
        if (m.talk != playing) {
            if (m.end && m.audio.isEmpty()) return@post
            recorder?.stop()
            recorder = null
            player?.stop()
            playing = m.talk
            var p: VoicePlayer? = null
            p = VoicePlayer(ctx, loud = true) {
                main.post { if (player === p) { player = null; state.value = state.value?.copy(hearing = false); keepOpen() } }
            }
            player = p
            state.value = State(m.from, m.name.ifBlank { tx("A parent", "أحد الوالدين") }, hearing = true)
            // Each time a parent starts talking, the screen comes to the front, also when the kid had left it.
            try {
                ctx.startActivity(Intent(ctx, TalkActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
            }
        }
        player?.let { p ->
            if (m.audio.isNotEmpty()) try { p.add(unb64(m.audio)) } catch (_: Exception) {}
            if (m.end) p.end()
        }
        keepOpen()
    }

    /** The kid holds the answer button. False when the microphone can't be used. */
    fun answer(): Boolean {
        val s = state.value ?: return false
        if (s.hearing || recorder != null) return false
        val talk = newId()
        var seq = 0
        var r: VoiceRecorder? = null
        r = VoiceRecorder { audio, end ->
            send(Msg.Voice(talk, s.parent, seq = seq++, audio = b64(audio), end = end))
            if (end) main.post { if (recorder === r) { recorder = null; state.value = state.value?.copy(answering = false); keepOpen() } }
        }
        if (!r.start()) return false
        recorder = r
        state.value = s.copy(answering = true)
        return true
    }

    /** The kid let go of the answer button. */
    fun stopAnswer() {
        recorder?.stop()
        recorder = null
        state.value = state.value?.copy(answering = false)
        keepOpen()
    }

    /** The kid closed the talk screen. */
    fun close() {
        recorder?.stop()
        recorder = null
        player?.stop()
        player = null
        main.removeCallbacks(quiet)
        state.value = null
    }
}

/** Who is talking, and the button to answer: also over the device's own lock screen. */
class TalkActivity : ComponentActivity() {
    private var asked by mutableStateOf(false)
    private val ask = registerForActivityResult(ActivityResultContracts.RequestPermission()) { asked = true }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        val talk = Engine.get(this).talk
        val mic = canRecord(this)
        setContent {
            FamilyTheme(Orange) { KidDirection {
                val s by talk.state.collectAsStateWithLifecycle()
                LaunchedEffect(s == null) { if (s == null) finish() }
                var problem by remember { mutableStateOf("") }
                val now = s
                if (now != null) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.widthIn(max = 520.dp).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            // Everything here keeps its size whatever it says, so the answer button never moves from
                            // under the kid's finger: that would end the press.
                            Box(Modifier.height(104.dp), contentAlignment = Alignment.Center) {
                                Text(if (now.hearing) "📣" else if (now.answering) "🎙️" else "💬", fontSize = 72.sp)
                            }
                            Text(
                                when {
                                    now.hearing -> tx("${now.name} is talking", "${now.name} يتحدث")
                                    now.answering -> tx("${now.name} hears you", "${now.name} يسمعك")
                                    else -> tx("${now.name} talked to you", "${now.name} تحدث إليك")
                                },
                                fontSize = 26.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, minLines = 2,
                            )
                            if (mic) {
                                val ready = !now.hearing
                                val color = when {
                                    now.answering -> Warn
                                    ready -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                }
                                Box(
                                    Modifier.fillMaxWidth().height(88.dp).clip(RoundedCornerShape(44.dp)).background(color)
                                        .pointerInput(ready) {
                                            if (!ready) return@pointerInput
                                            detectTapGestures(onPress = {
                                                val started = when {
                                                    !mayRecord(this@TalkActivity) -> {
                                                        if (asked) problem = tx("Ask a grown-up to allow the microphone for Family Kids.", "اطلب من شخص كبير السماح باستخدام الميكروفون لتطبيق Family Kids.")
                                                        else ask.launch(android.Manifest.permission.RECORD_AUDIO)
                                                        false
                                                    }
                                                    else -> talk.answer().also { problem = if (it) "" else tx("The microphone is busy.", "الميكروفون مشغول.") }
                                                }
                                                try { tryAwaitRelease() } finally { if (started) talk.stopAnswer() }
                                            })
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        when {
                                            now.answering -> tx("Talking… let go to send", "تتحدث… اترك الزر للإرسال")
                                            ready -> tx("Hold to answer", "اضغط مطولاً للرد")
                                            else -> tx("Listen…", "استمع…")
                                        },
                                        color = if (ready) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            Text(problem, textAlign = TextAlign.Center, minLines = 2)
                            OutlinedButton({ talk.close() }, Modifier.height(56.dp)) { Text(tx("Close", "إغلاق"), fontSize = 20.sp) }
                        }
                    }
                }
            } }
        }
    }
}
