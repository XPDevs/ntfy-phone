package dev.ntfyphone

import android.content.Intent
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
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** The full transcript of one call, in order and grouped by speaker. */
class TranscriptActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SESSION = "extra_session"
    }

    private lateinit var session: String
    private lateinit var messageList: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var emptyText: TextView
    private lateinit var shareButton: MaterialButton
    private lateinit var btnRead: MaterialButton
    private lateinit var btnReadPause: ImageButton
    private lateinit var btnReadBack10: ImageButton
    private lateinit var btnReadReplay: ImageButton
    private lateinit var btnReadStop: ImageButton

    private val main = Handler(Looper.getMainLooper())
    private var reader: NeuralPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var reading = false
    private var paused = false

    /** What Share sends: the call header followed by every line. */
    private var shareText: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppLock.guard(this)) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContentView(R.layout.activity_transcript)

        session = intent.getStringExtra(EXTRA_SESSION).orEmpty()
        messageList = findViewById(R.id.messageList)
        scroll = findViewById(R.id.chatScroll)
        title = findViewById(R.id.transcriptTitle)
        subtitle = findViewById(R.id.transcriptSub)
        emptyText = findViewById(R.id.emptyText)
        shareButton = findViewById(R.id.btnShare)
        btnRead = findViewById(R.id.btnRead)
        btnReadPause = findViewById(R.id.btnReadPause)
        btnReadBack10 = findViewById(R.id.btnReadBack10)
        btnReadReplay = findViewById(R.id.btnReadReplay)
        btnReadStop = findViewById(R.id.btnReadStop)

        Insets.apply(findViewById(R.id.root), cutout = true)

        findViewById<TextView>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnDeleteCall).setOnClickListener { confirmDelete() }
        shareButton.setOnClickListener { share() }
        btnRead.setOnClickListener { toggleReading() }
        btnReadStop.setOnClickListener { stopReading() }
        btnReadReplay.setOnClickListener { startReading() }
        btnReadBack10.setOnClickListener { reader?.seekBack(10f) }
        btnReadPause.setOnClickListener {
            val player = reader ?: return@setOnClickListener
            paused = !paused
            if (paused) player.pause() else player.resume()
            updateReadUi()
        }
        title.text = History.formatTime(System.currentTimeMillis())
        reload()
    }

    private fun reload() {
        val call = History.calls(this).firstOrNull { it.session == session }
        if (call == null) {
            finish()
            return
        }
        title.text = call.caller.ifBlank { "Call transcript" }
        subtitle.text = History.formatTime(call.startedAt) + " · " +
            History.outcomeLabel(call.outcome) + " · " +
            History.duration(call.startedAt, call.endedAt)

        val lines = History.transcript(this, session)
        messageList.removeAllViews()
        emptyText.visibility = if (lines.isEmpty()) View.VISIBLE else View.GONE
        lines.forEach { messageList.addView(lineRow(it)) }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }

        shareText = buildString {
            append(title.text).append('\n')
            append(subtitle.text).append('\n')
            if (lines.isEmpty()) {
                append("\n(no lines were recorded for this call)\n")
            } else {
                append('\n')
                lines.forEach { line ->
                    append(History.speakerLabel(line.speaker))
                        .append(": ")
                        .append(line.text)
                        .append('\n')
                }
            }
        }
    }

    private fun lineRow(line: TranscriptLine): View {
        val row = layoutInflater.inflate(R.layout.row_message, messageList, false)
        val from = row.findViewById<TextView>(R.id.msgFrom)
        from.text = History.speakerLabel(line.speaker)
        val isUser = line.speaker == "user"
        from.setTextColor(ContextCompat.getColor(this, if (isUser) R.color.blue else R.color.accent))
        row.findViewById<TextView>(R.id.msgText).text = line.text
        row.findViewById<TextView>(R.id.msgTime).text = History.formatTime(line.ts)
        row.findViewById<ImageButton>(R.id.msgDelete).setOnClickListener {
            History.deleteLine(this, line.session, line.ts, line.speaker, line.msgId)
            reload()
        }
        return row
    }

    // ------------------------------------------------------------ read aloud

    private fun toggleReading() {
        if (reading) stopReading() else startReading()
    }

    /** Reads the whole transcript with the same local voice a call uses. */
    private fun startReading() {
        val text = shareText.trim()
        if (text.isEmpty()) return
        stopReading()
        reading = true
        paused = false
        updateReadUi()
        if (Prefs.neuralVoice(this)) {
            val player = NeuralPlayer(this, AudioAttributes.USAGE_MEDIA)
            reader = player
            player.prepare { ok ->
                if (!reading) {
                    player.release()
                    return@prepare
                }
                if (ok) {
                    player.play(Speech.prepare(text, Prefs.naturalSpeechEnabled(this))) {
                        finishReading()
                    }
                } else {
                    player.release()
                    if (reader === player) reader = null
                    startSystemReading(text)
                }
            }
            return
        }
        startSystemReading(text)
    }

    private fun startSystemReading(text: String) {
        val existing = tts
        if (existing != null && ttsReady) {
            speakWith(existing, text)
            return
        }
        val holder = arrayOfNulls<TextToSpeech>(1)
        val created = TextToSpeech(this) { status ->
            val engine = holder[0] ?: return@TextToSpeech
            if (!reading) return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) {
                finishReading()
                return@TextToSpeech
            }
            tts = engine
            ttsReady = true
            speakWith(engine, text)
        }
        holder[0] = created
    }

    private fun speakWith(engine: TextToSpeech, text: String) {
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        Speech.apply(engine, this)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) {
                main.post { finishReading() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                main.post { finishReading() }
            }

            override fun onError(id: String?, errorCode: Int) {
                main.post { finishReading() }
            }
        })
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val queued = runCatching {
            engine.speak(
                Speech.prepare(text, Prefs.naturalSpeechEnabled(this)),
                TextToSpeech.QUEUE_FLUSH,
                params,
                "transcript"
            )
        }.getOrDefault(TextToSpeech.ERROR)
        if (queued != TextToSpeech.SUCCESS) finishReading()
    }

    private fun finishReading() {
        reading = false
        paused = false
        reader?.release()
        reader = null
        runCatching { tts?.stop() }
        updateReadUi()
    }

    private fun stopReading() {
        reading = false
        paused = false
        reader?.release()
        reader = null
        runCatching { tts?.stop() }
        updateReadUi()
    }

    private fun updateReadUi() {
        btnRead.visibility = if (reading) View.GONE else View.VISIBLE
        val shown = if (reading) View.VISIBLE else View.GONE
        btnReadPause.visibility = shown
        btnReadBack10.visibility = shown
        btnReadReplay.visibility = shown
        btnReadStop.visibility = shown
        val canSeek = reader != null
        btnReadPause.isEnabled = canSeek
        btnReadPause.alpha = if (canSeek) 1f else 0.4f
        btnReadPause.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
        btnReadPause.contentDescription = if (paused) "Continue reading" else "Pause reading"
        btnReadBack10.isEnabled = canSeek && !paused
        btnReadBack10.alpha = if (btnReadBack10.isEnabled) 1f else 0.4f
    }

    override fun onDestroy() {
        stopReading()
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
        super.onDestroy()
    }

    /** Hands the whole transcript to whichever app the user picks. */
    private fun share() {
        if (shareText.isBlank()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Ntfy Phone · ${title.text}")
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        startActivity(Intent.createChooser(send, "Share transcript"))
    }

    private fun confirmDelete() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete this call?")
            .setMessage("This call, its transcript and every line in it are deleted from this phone.")
            .setPositiveButton("Delete") { _, _ ->
                History.deleteCall(this, session)
                finish()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
