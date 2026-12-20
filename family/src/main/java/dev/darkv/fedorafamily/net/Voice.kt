package dev.darkv.fedorafamily.net

/** Talking is sent at this rate, mono: enough for a voice. */
const val VOICE_RATE = 16_000
/** Samples in one [Msg.Voice]: 80 ms, about 860 characters of base64. */
const val VOICE_PACKET = 1280
/** The longest one press of the talk button records, in seconds. */
const val TALK_MAX_SEC = 60
/** After a parent spoke, the kid's device can answer for this long, in seconds. */
const val ANSWER_SEC = 60
/** The first Family Kids that hears a parent talking. Older ones would hang up on a [Msg.Voice]. */
const val TALK_SINCE = "0.29.0"
/** A [Msg.Voice] passed on more often than this is dropped, in case hubs ever pass it round in a circle. */
const val VOICE_HOPS = 4

private val STEPS = intArrayOf(
    7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107,
    118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
    1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894,
    6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
)
private val INDEX = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)

/**
 * IMA ADPCM: 4 bits a sample, a quarter of plain 16-bit sound, in plain Kotlin so it works the same on every Android
 * version. Each packet starts with the coder's state (the last sample, 2 bytes little-endian, and the step, 1 byte, and
 * a spare byte), so it can be heard on its own. The coder carries its state from one packet to the next.
 */
class AdpcmEncoder {
    private var predicted = 0
    private var index = 0

    /** [n] samples of [pcm], an even number. */
    fun encode(pcm: ShortArray, n: Int = pcm.size): ByteArray {
        val out = ByteArray(4 + n / 2)
        out[0] = predicted.toByte()
        out[1] = (predicted shr 8).toByte()
        out[2] = index.toByte()
        for (i in 0 until n) {
            val code = nibble(pcm[i].toInt())
            val at = 4 + i / 2
            out[at] = if (i % 2 == 0) code.toByte() else (out[at].toInt() or (code shl 4)).toByte()
        }
        return out
    }

    private fun nibble(sample: Int): Int {
        var step = STEPS[index]
        var diff = sample - predicted
        val sign = if (diff < 0) 8 else 0
        if (diff < 0) diff = -diff
        var code = 0
        var change = step shr 3
        if (diff >= step) { code = 4; diff -= step; change += step }
        step = step shr 1
        if (diff >= step) { code = code or 2; diff -= step; change += step }
        step = step shr 1
        if (diff >= step) { code = code or 1; change += step }
        predicted = (if (sign != 0) predicted - change else predicted + change).coerceIn(-32768, 32767)
        index = (index + INDEX[code]).coerceIn(0, STEPS.size - 1)
        return code or sign
    }
}

/** The samples in one packet from [AdpcmEncoder], or none when it is too short to be one. */
fun adpcmDecode(data: ByteArray): ShortArray {
    if (data.size < 4) return ShortArray(0)
    var predicted = ((data[0].toInt() and 0xff) or (data[1].toInt() shl 8)).toShort().toInt()
    var index = (data[2].toInt() and 0xff).coerceIn(0, STEPS.size - 1)
    val out = ShortArray((data.size - 4) * 2)
    for (i in out.indices) {
        val b = data[4 + i / 2].toInt()
        val code = if (i % 2 == 0) b and 0x0f else (b shr 4) and 0x0f
        val step = STEPS[index]
        var change = step shr 3
        if (code and 4 != 0) change += step
        if (code and 2 != 0) change += step shr 1
        if (code and 1 != 0) change += step shr 2
        predicted = (if (code and 8 != 0) predicted - change else predicted + change).coerceIn(-32768, 32767)
        index = (index + INDEX[code and 7]).coerceIn(0, STEPS.size - 1)
        out[i] = predicted.toShort()
    }
    return out
}
