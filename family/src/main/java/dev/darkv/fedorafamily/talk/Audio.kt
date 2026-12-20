package dev.darkv.fedorafamily.talk

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import dev.darkv.fedorafamily.net.AdpcmEncoder
import dev.darkv.fedorafamily.net.TALK_MAX_SEC
import dev.darkv.fedorafamily.net.VOICE_PACKET
import dev.darkv.fedorafamily.net.VOICE_RATE
import dev.darkv.fedorafamily.net.adpcmDecode
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Whether this device has a microphone, and the app may use it. */
fun canRecord(ctx: Context) = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
fun mayRecord(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/**
 * Plays one press of talking as its packets arrive, a quarter of a second behind to ride out the network's hiccups.
 * Other sound makes way while it plays: [loud] pauses it (a video on the kid's device) and turns the volume up when it
 * is nearly off; otherwise it only gets quieter. [done] runs when it has played out or was stopped.
 */
class VoicePlayer(private val ctx: Context, private val loud: Boolean, private val done: () -> Unit) {
    private val queue = LinkedBlockingQueue<ShortArray>()
    @Volatile private var ended = false
    @Volatile private var stopped = false

    init {
        Thread(::run, "voice-play").apply { isDaemon = true; start() }
    }

    fun add(packet: ByteArray) {
        val pcm = adpcmDecode(packet)
        if (pcm.isNotEmpty()) queue.add(pcm)
    }

    /** Nothing more comes: play what is here, then finish. */
    fun end() { ended = true; queue.add(NOTHING) }

    /** Stops at once. */
    fun stop() { stopped = true; queue.add(NOTHING) }

    private fun run() {
        val audio = ctx.getSystemService(AudioManager::class.java)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val focus = AudioFocusRequest.Builder(if (loud) AudioManager.AUDIOFOCUS_GAIN_TRANSIENT else AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs).build()
        var track: AudioTrack? = null
        var oldVolume = -1
        try {
            // A little in hand first: three packets, or all of it when it is shorter.
            val start = System.currentTimeMillis()
            while (!stopped && !ended && queue.size < 3 && System.currentTimeMillis() - start < 1000) Thread.sleep(20)
            if (stopped) return
            audio.requestAudioFocus(focus)
            if (loud) {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (now < max / 3) { oldVolume = now; audio.setStreamVolume(AudioManager.STREAM_MUSIC, (max + 1) / 2, 0) }
            }
            val min = AudioTrack.getMinBufferSize(VOICE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val t = AudioTrack.Builder().setAudioAttributes(attrs)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(VOICE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(min, VOICE_RATE)).setTransferMode(AudioTrack.MODE_STREAM).build()
            track = t
            t.play()
            var written = 0L
            while (!stopped) {
                // Nothing for a few seconds: the other side is gone.
                val pcm = queue.poll(3, TimeUnit.SECONDS) ?: break
                if (pcm.isEmpty()) { if (stopped || (ended && queue.isEmpty())) break else continue }
                t.write(pcm, 0, pcm.size)
                written += pcm.size
            }
            // What is written plays out before the track goes.
            val until = System.currentTimeMillis() + 3000
            while (!stopped && t.playbackHeadPosition < written && System.currentTimeMillis() < until) Thread.sleep(20)
        } catch (_: Exception) {
        } finally {
            track?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
            if (oldVolume >= 0) try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, oldVolume, 0) } catch (_: Exception) {}
            try { audio.abandonAudioFocusRequest(focus) } catch (_: Exception) {}
            done()
        }
    }

    private companion object { val NOTHING = ShortArray(0) }
}

/**
 * Records while the talk button is held: each [VOICE_PACKET] goes to [packet] as soon as it is full, the last one
 * with end set, after [stop] or [TALK_MAX_SEC].
 */
class VoiceRecorder(private val packet: (ByteArray, Boolean) -> Unit) {
    @Volatile private var on = false

    /** False when the microphone can't be used: no permission, none on the device, or another app has it. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val min = AudioRecord.getMinBufferSize(VOICE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, VOICE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, VOICE_PACKET * 8))
        } catch (_: Exception) {
            return false
        }
        try {
            if (rec.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException()
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException()
        } catch (_: Exception) {
            rec.release()
            return false
        }
        on = true
        Thread({ run(rec) }, "voice-record").apply { isDaemon = true; start() }
        return true
    }

    fun stop() { on = false }

    private fun run(rec: AudioRecord) {
        val coder = AdpcmEncoder()
        val buf = ShortArray(VOICE_PACKET)
        val until = System.currentTimeMillis() + TALK_MAX_SEC * 1000L
        try {
            while (true) {
                var n = 0
                while (n < buf.size) {
                    val r = rec.read(buf, n, buf.size - n)
                    if (r <= 0) { on = false; break }
                    n += r
                }
                val last = !on || System.currentTimeMillis() >= until
                packet(coder.encode(buf, n and 1.inv()), last)
                if (last) break
            }
        } catch (_: Exception) {
            try { packet(ByteArray(0), true) } catch (_: Exception) {}
        } finally {
            on = false
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
        }
    }
}
