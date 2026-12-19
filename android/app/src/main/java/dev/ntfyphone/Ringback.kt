package dev.ntfyphone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlin.math.PI
import kotlin.math.sin

/**
 * The ringback tone an outgoing call plays while it waits for the agent to answer:
 * two short 440 Hz bursts then a pause, like a phone network's ringing tone.
 *
 * The samples are generated here, so there is no audio file in the APK and no
 * licence to track. They play as call audio, so the tone follows the same earpiece
 * or loudspeaker route as the call.
 */
object Ringback {
    private const val TAG = "Ringback"
    private const val SAMPLE_RATE = 8000
    private const val TONE_HZ = 440.0

    private var track: AudioTrack? = null

    @Volatile
    var isPlaying: Boolean = false
        private set

    fun start(c: Context) {
        if (isPlaying) return
        val samples = pattern()
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val t = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples.size * 2)
                .build()
            t.write(samples, 0, samples.size)
            t.setLoopPoints(0, samples.size, -1)
            t.play()
            track = t
            isPlaying = true
        } catch (e: Exception) {
            Log.w(TAG, "could not play the ringback tone", e)
        }
    }

    fun stop() {
        isPlaying = false
        val t = track ?: return
        track = null
        runCatching { t.stop() }
        runCatching { t.release() }
    }

    /** 0.4 s tone, 0.2 s gap, 0.4 s tone, 2.0 s gap: one classic ringback cycle. */
    private fun pattern(): ShortArray {
        val out = ShortArray((3.0 * SAMPLE_RATE).toInt())
        addTone(out, 0.0, 0.4)
        addTone(out, 0.6, 0.4)
        return out
    }

    private fun addTone(out: ShortArray, startSec: Double, durationSec: Double) {
        val start = (startSec * SAMPLE_RATE).toInt()
        val count = (durationSec * SAMPLE_RATE).toInt()
        val amp = 0.24 * Short.MAX_VALUE
        // Short fades stop the burst from clicking at either end.
        val fade = (0.008 * SAMPLE_RATE).toInt().coerceAtLeast(1)
        for (i in 0 until count) {
            val index = start + i
            if (index >= out.size) break
            val env = when {
                i < fade -> i.toDouble() / fade
                i >= count - fade -> (count - 1 - i).toDouble() / fade
                else -> 1.0
            }
            val value = sin(2.0 * PI * TONE_HZ * i / SAMPLE_RATE) * amp * env
            out[index] = value.toInt().toShort()
        }
    }
}
