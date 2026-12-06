package dev.ntfyphone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/** Plays the chosen ringtone on the ring stream and vibrates while the call rings. */
object RingController {
    private const val TAG = "Ring"

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var audioManager: AudioManager? = null
    private var previousMode: Int = AudioManager.MODE_NORMAL

    @Volatile
    var isRinging: Boolean = false
        private set

    fun start(c: Context, caller: String = "") {
        if (isRinging) return
        isRinging = true

        val am = c.getSystemService(AudioManager::class.java)
        audioManager = am
        previousMode = am?.mode ?: AudioManager.MODE_NORMAL
        try {
            am?.mode = AudioManager.MODE_RINGTONE
        } catch (_: Exception) {
        }

        // A tone picked for this caller wins over the line's own ringtone.
        val chosen = CallerTones.ringtone(c, caller) ?: Prefs.ringtone(c)
        val picked = chosen?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val system = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val played = (picked != null && play(c, picked)) || (system != null && play(c, system))
        if (!played) Log.w(TAG, "no ringtone could be played")

        if (Prefs.vibrate(c)) startVibration(c)
    }

    private fun play(c: Context, uri: Uri): Boolean {
        releasePlayer()
        return try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(c, uri)
            mp.isLooping = true
            mp.prepare()
            mp.start()
            player = mp
            true
        } catch (e: Exception) {
            Log.w(TAG, "cannot play $uri", e)
            releasePlayer()
            false
        }
    }

    private fun startVibration(c: Context) {
        val v: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            c.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            c.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        if (v == null || !v.hasVibrator()) return
        val pattern = longArrayOf(0, 900, 1100)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, 0)
            }
            vibrator = v
        } catch (_: Exception) {
        }
    }

    fun stop(c: Context) {
        if (!isRinging && player == null && vibrator == null) return
        isRinging = false
        releasePlayer()
        try {
            vibrator?.cancel()
        } catch (_: Exception) {
        }
        vibrator = null
        try {
            // Restoring a communication mode saved from an earlier stuck call would
            // leave the phone in call audio after a ring. Normal is the fallback.
            audioManager?.mode = when (previousMode) {
                AudioManager.MODE_IN_COMMUNICATION -> AudioManager.MODE_NORMAL
                else -> previousMode
            }
        } catch (_: Exception) {
        }
        audioManager = null
    }

    private fun releasePlayer() {
        try {
            player?.stop()
        } catch (_: Exception) {
        }
        try {
            player?.release()
        } catch (_: Exception) {
        }
        player = null
    }
}
