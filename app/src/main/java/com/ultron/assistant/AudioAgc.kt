package com.ultron.assistant

/**
 * Gentle, smooth mic gain for the wake word / voice-print engines.
 *
 * The old code rescaled EVERY 100 ms chunk on its own to the same loudness (and also lifted room noise of rms 60+ by 4x).
 * That made background noise as loud as speech, put a click at every chunk border and gave the same voice a different
 * "shape" every time - so "Hey Ultron" was missed and the owner's voice print did not match.
 *
 * This version: only speech-level chunks (rms >= SPEECH_RMS) raise the gain, the gain changes smoothly (ramped inside the
 * chunk), is held through short pauses and falls back to 1.0 slowly in silence / noise. Loud speech is never boosted.
 */
class AudioAgc {
    private var gain = 1.0
    private var floor = -1.0   // running estimate of the room noise (rms): drops at once, rises only very slowly

    fun reset() { gain = 1.0; floor = -1.0 }

    fun process(b: ByteArray, len: Int) {
        var sum = 0.0
        var cnt = 0
        var i = 0
        while (i + 1 < len) {
            val s = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)).toShort().toInt()
            sum += s.toDouble() * s; cnt++; i += 2
        }
        if (cnt == 0) return
        val rms = Math.sqrt(sum / cnt)
        floor = if (floor < 0.0 || rms < floor) rms else floor + (rms - floor) * 0.004
        // Soft voice (rms ~100) must be lifted too, but room noise must not: speech = clearly above the learned noise floor.
        val speechMin = maxOf(MIN_SPEECH_RMS, floor * 2.0)
        val next = when {
            rms > LOUD_RMS -> gain + (1.0 - gain) * 0.6                         // loud: come down quickly
            rms >= speechMin -> {
                val target = (TARGET_RMS / rms).coerceIn(1.0, MAX_GAIN)
                gain + (target - gain) * (if (target < gain) 0.6 else 0.35)     // speech: follow the level smoothly
            }
            else -> 1.0 + (gain - 1.0) * 0.985                                  // noise / silence: hold, then relax to 1.0
        }
        if (gain < 1.02 && next < 1.02) { gain = next; return }
        val g0 = gain
        i = 0
        var k = 0
        while (i + 1 < len) {
            val g = g0 + (next - g0) * k / cnt
            val s = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)).toShort().toInt()
            val v = (s * g).toInt().coerceIn(-32768, 32767)
            b[i] = (v and 0xFF).toByte(); b[i + 1] = ((v shr 8) and 0xFF).toByte()
            i += 2; k++
        }
        gain = next
    }

    private companion object {
        const val MIN_SPEECH_RMS = 45.0
        const val LOUD_RMS = 2600.0
        const val TARGET_RMS = 2200.0
        const val MAX_GAIN = 12.0
    }
}

/**
 * Noise gate + "main speaker" focus for the microphone.
 *
 *  - Noise gate: learns the room-noise level (drops at once, rises only very slowly) and lets a chunk through only when it is
 *    clearly above it (plus a short hang-over so word endings / small pauses are not chopped). Fans, traffic, TV hum and key
 *    clicks are replaced by silence, so the speech engine / Gemini never "hears" them as speech.
 *  - Focus (optional): remembers how loud the person holding the phone speaks. Voices clearly quieter than that (people talking
 *    farther away in the room) are cut as well - the nearest, strongest voice wins. No voice print: purely a loudness model.
 *
 * Feed it the RAW rms of every chunk (before any gain). pass() == false -> caller replaces the chunk by silence.
 */
class VoiceFocus(private val useFocus: Boolean) {
    private var floor = -1.0
    private var peak = 0.0
    private var holdMs = 0.0

    fun reset() { floor = -1.0; peak = 0.0; holdMs = 0.0 }

    fun pass(rms: Double, chunkMs: Int): Boolean {
        val k = chunkMs / 100.0
        floor = when {
            floor < 0.0 -> minOf(rms, 120.0)                    // a session that starts mid-sentence must not learn speech as "noise"
            rms < floor -> floor + (rms - floor) * 0.30
            else -> floor + (rms - floor) * 0.006 * k          // very slow rise: a long sentence must not raise the floor
        }
        floor = minOf(floor, 600.0)
        val openAt = maxOf(MIN_OPEN_RMS, floor * OPEN_FACTOR)
        var open = rms >= openAt
        if (open && useFocus) {
            if (rms > peak) peak = rms else peak -= peak * 0.0035 * k           // main-speaker level, forgotten in ~half a minute
            if (peak > 0.0 && rms < peak * FOCUS_RATIO && holdMs <= 0.0) open = false   // clearly quieter = someone farther away
        } else if (useFocus && peak > 0.0) {
            peak -= peak * 0.0035 * k
        }
        if (open) { holdMs = HOLD_MS; return true }
        if (holdMs > 0.0) { holdMs -= chunkMs; return true }
        return false
    }

    private companion object {
        const val MIN_OPEN_RMS = 55.0
        const val OPEN_FACTOR = 2.0
        const val FOCUS_RATIO = 0.22      // about -13 dB under the main speaker
        const val HOLD_MS = 450.0
    }
}
