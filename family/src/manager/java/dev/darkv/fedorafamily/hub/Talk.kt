package dev.darkv.fedorafamily.hub

import android.content.Context
import dev.darkv.fedorafamily.net.Msg
import dev.darkv.fedorafamily.net.b64
import dev.darkv.fedorafamily.net.newId
import dev.darkv.fedorafamily.net.unb64
import dev.darkv.fedorafamily.talk.VoicePlayer
import dev.darkv.fedorafamily.talk.VoiceRecorder
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Talking on a parent's device, like a walkie-talkie: the parent holds the talk button on a kid's page and it plays on
 * the kid's device as they speak; the kid's answer plays here. One way at a time: while the parent talks, an answer
 * isn't played. [answering] tells the parent about an answer while Family Parents isn't on screen.
 */
class ParentTalk(private val ctx: Context, private val hub: Hub, private val answering: (String) -> Unit) {
    /** The kid the parent is talking to while the button is held, or "". */
    val talkingTo = MutableStateFlow("")
    /** The kid whose answer plays now, or "". */
    val hearing = MutableStateFlow("")
    private var recorder: VoiceRecorder? = null
    private var player: VoicePlayer? = null
    private var playing = ""

    /** The parent pressed the talk button for [kid]. False when the microphone can't be used. */
    @Synchronized
    fun press(kid: String): Boolean {
        recorder?.stop()
        player?.stop()
        val talk = newId()
        var seq = 0
        var r: VoiceRecorder? = null
        r = VoiceRecorder { audio, end ->
            hub.talk(kid, talk, seq++, b64(audio), end)
            if (end) synchronized(this) { if (recorder === r) { recorder = null; talkingTo.value = "" } }
        }
        if (!r.start()) return false
        recorder = r
        talkingTo.value = kid
        return true
    }

    /** The parent let go of the button: what was said so far goes out, then the end. */
    @Synchronized
    fun release() {
        recorder?.stop()
        recorder = null
        talkingTo.value = ""
    }

    /** A piece of a kid's answer. */
    @Synchronized
    fun heard(m: Msg.Voice) {
        if (recorder != null) return
        if (m.talk != playing) {
            if (m.end && m.audio.isEmpty()) return
            player?.stop()
            playing = m.talk
            val kid = m.from
            var p: VoicePlayer? = null
            p = VoicePlayer(ctx, loud = false) {
                synchronized(this) { if (player === p) { player = null; if (hearing.value == kid) hearing.value = "" } }
            }
            player = p
            hearing.value = kid
            answering(m.name.ifBlank { "Your kid" })
        }
        val p = player ?: return
        if (m.audio.isNotEmpty()) try { p.add(unb64(m.audio)) } catch (_: Exception) {}
        if (m.end) p.end()
    }
}
