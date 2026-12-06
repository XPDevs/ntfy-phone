package dev.ntfyphone

import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The voicemail inbox: a numbered menu of everything a call would have said.
 * Tapping an entry reads it out with the same local voice and settings as a call.
 */
class VoicemailActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var vmList: LinearLayout
    private lateinit var vmScroll: View
    private lateinit var emptyState: View
    private lateinit var subtitle: TextView
    private lateinit var playbackBar: View
    private lateinit var nowPlaying: TextView
    private lateinit var playbackState: TextView
    private lateinit var btnBack10: MaterialButton
    private lateinit var btnPause: MaterialButton
    private lateinit var btnReplay: MaterialButton

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    /** Bundled neural voice, used for playback unless the user switched it off. */
    private var neural: NeuralPlayer? = null
    private var neuralReady = false
    private var retriedDefaultEngine = false
    private var pending: VoicemailRecord? = null
    private var playingId: String? = null
    private var current: VoicemailRecord? = null
    private var paused = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppLock.guard(this)) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContentView(R.layout.activity_voicemail)

        vmList = findViewById(R.id.vmList)
        vmScroll = findViewById(R.id.vmScroll)
        emptyState = findViewById(R.id.emptyState)
        subtitle = findViewById(R.id.vmSub)
        playbackBar = findViewById(R.id.playbackBar)
        nowPlaying = findViewById(R.id.vmNowPlaying)
        playbackState = findViewById(R.id.vmState)
        btnBack10 = findViewById(R.id.btnVmBack10)
        btnPause = findViewById(R.id.btnVmPause)
        btnReplay = findViewById(R.id.btnVmReplay)
        val btnStop = findViewById<ImageButton>(R.id.btnVmStop)

        Insets.apply(findViewById(R.id.root), cutout = true)

        findViewById<TextView>(R.id.btnBack).setOnClickListener { finish() }
        btnStop.setOnClickListener { stopPlayback() }
        btnReplay.setOnClickListener { current?.let { startPlayback(it) } }
        btnPause.setOnClickListener { togglePause() }
        btnBack10.setOnClickListener { neural?.seekBack(10f) }

        createEngine()
        reload()
    }

    private fun createEngine() {
        if (Prefs.neuralVoice(this)) {
            val player = NeuralPlayer(this, AudioAttributes.USAGE_MEDIA)
            neural = player
            player.prepare { ok ->
                if (ok) {
                    neuralReady = true
                    pending?.let {
                        pending = null
                        startPlayback(it)
                    }
                } else {
                    neuralReady = false
                    neural = null
                    player.release()
                    createSystemEngine()
                }
            }
            return
        }
        createSystemEngine()
    }

    private fun createSystemEngine() {
        val engine = Prefs.engine(this)
        tts = if (engine.isNullOrBlank()) {
            TextToSpeech(this, this)
        } else {
            TextToSpeech(this, this, engine)
        }
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            val engine = Prefs.engine(this)
            if (!engine.isNullOrBlank() && !retriedDefaultEngine) {
                retriedDefaultEngine = true
                runCatching { tts?.shutdown() }
                tts = TextToSpeech(this, this)
                return
            }
            ttsReady = false
            toast("No voice available on this phone")
            return
        }
        ttsReady = true
        val engine = tts ?: return
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) {
                main.post { playbackFinished() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                main.post { playbackFinished() }
            }

            override fun onError(id: String?, errorCode: Int) {
                main.post { playbackFinished() }
            }
        })
        Speech.apply(engine, this)
        pending?.let {
            pending = null
            startPlayback(it)
        }
    }

    override fun onStop() {
        super.onStop()
        stopPlayback()
    }

    override fun onDestroy() {
        try {
            neural?.release()
        } catch (_: Exception) {
        }
        neural = null
        neuralReady = false
        try {
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        super.onDestroy()
    }

    private fun reload() {
        val items = Voicemail.all(this)
        vmList.removeAllViews()
        val unread = items.count { !it.heard }
        subtitle.text = when {
            items.isEmpty() -> "Missed calls leave their message here."
            unread > 0 -> "${items.size} on this phone · $unread new"
            else -> "${items.size} on this phone · all heard"
        }
        emptyState.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        vmScroll.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        items.forEachIndexed { index, record -> vmList.addView(rowFor(index, record)) }
    }

    private fun rowFor(index: Int, record: VoicemailRecord): View {
        val row = layoutInflater.inflate(R.layout.row_voicemail, vmList, false)
        row.findViewById<TextView>(R.id.vmNumber).text = Voicemail.numberLabel(index)
        row.findViewById<TextView>(R.id.vmCaller).text = record.caller
        row.findViewById<TextView>(R.id.vmTime).text = Voicemail.timeLabel(record.receivedAt)
        row.findViewById<TextView>(R.id.vmPreview).text = Speech.preview(record.text)
        val meta = listOf(record.about, "${Voicemail.readTime(record.text)} read")
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        row.findViewById<TextView>(R.id.vmMeta).text = meta

        val listening = record.id == playingId
        row.findViewById<View>(R.id.vmDot).visibility =
            if (record.heard) View.GONE else View.VISIBLE
        val play = row.findViewById<ImageButton>(R.id.vmPlay)
        play.setImageResource(if (listening) R.drawable.ic_stop else R.drawable.ic_play)
        play.contentDescription = if (listening) "Stop voicemail" else "Play voicemail"

        play.setOnClickListener { toggle(record) }
        row.setOnClickListener { toggle(record) }
        row.findViewById<ImageButton>(R.id.vmDelete).setOnClickListener { confirmDelete(record) }
        return row
    }

    private fun toggle(record: VoicemailRecord) {
        if (playingId == record.id) {
            stopPlayback()
            return
        }
        if (!neuralReady && !ttsReady) {
            pending = record
            if (neural == null && tts == null) createEngine()
            return
        }
        startPlayback(record)
    }

    private fun startPlayback(record: VoicemailRecord) {
        val player = neural
        current = record
        paused = false
        if (neuralReady && player != null) {
            playingId = record.id
            Voicemail.markHeard(this, record.id)
            reload()
            updatePlaybackUi()
            // Start this message from its beginning, even when replaying it.
            player.stop()
            val line = Speech.prepare(record.text, Prefs.naturalSpeechEnabled(this))
            player.play(line) { playbackFinished() }
            return
        }
        val engine = tts ?: return
        if (!ttsReady) {
            pending = record
            return
        }
        runCatching { engine.stop() }
        Speech.apply(engine, this)
        playingId = record.id
        Voicemail.markHeard(this, record.id)
        reload()
        updatePlaybackUi()
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val queued = runCatching {
            engine.speak(
                Speech.prepare(record.text, Prefs.naturalSpeechEnabled(this)),
                TextToSpeech.QUEUE_FLUSH,
                params,
                "voicemail"
            )
        }.getOrDefault(TextToSpeech.ERROR)
        if (queued != TextToSpeech.SUCCESS) {
            playingId = null
            reload()
            toast("Could not read this voicemail")
        }
    }

    /** Pause only exists for the neural voice; the Android engine cannot pause. */
    private fun togglePause() {
        val player = neural ?: return
        if (!neuralReady) return
        paused = !paused
        if (paused) player.pause() else player.resume()
        updatePlaybackUi()
    }

    private fun updatePlaybackUi() {
        val record = current
        val active = playingId != null && record != null
        playbackBar.visibility = if (active) View.VISIBLE else View.GONE
        if (!active) return
        nowPlaying.text = record?.caller ?: "Voicemail"
        playbackState.text = if (paused) "Paused" else "Playing"
        // The label changes with the state, so Pause never looks like Play.
        btnPause.text = if (paused) "Play" else "Pause"
        val canSeek = neuralReady
        btnPause.isEnabled = canSeek
        btnPause.alpha = if (canSeek) 1f else 0.4f
        btnBack10.isEnabled = canSeek && !paused
        btnBack10.alpha = if (btnBack10.isEnabled) 1f else 0.4f
    }

    private fun stopPlayback() {
        runCatching { neural?.stop() }
        runCatching { tts?.stop() }
        if (playingId == null) return
        playingId = null
        paused = false
        current = null
        reload()
        updatePlaybackUi()
    }

    private fun playbackFinished() {
        if (playingId == null) return
        playingId = null
        paused = false
        reload()
        updatePlaybackUi()
    }

    private fun confirmDelete(record: VoicemailRecord) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete this voicemail?")
            .setMessage("The message from ${record.caller} is removed from this phone.")
            .setPositiveButton("Delete") { _, _ ->
                if (playingId == record.id) stopPlayback()
                Voicemail.delete(this, record.id)
                reload()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
