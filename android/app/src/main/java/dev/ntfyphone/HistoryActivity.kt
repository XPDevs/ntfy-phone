package dev.ntfyphone

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * Every call newest first, with its time, duration and outcome.
 *
 * The search field filters on caller, outcome, date and the words of each call's
 * transcript, so "budget" finds the call where it was said. Export writes all of
 * it as a plain text file the user picks.
 */
class HistoryActivity : AppCompatActivity() {

    private lateinit var callList: LinearLayout
    private lateinit var scroll: View
    private lateinit var emptyState: View
    private lateinit var emptyImage: View
    private lateinit var emptyText: TextView
    private lateinit var subtitle: TextView
    private lateinit var searchWrap: TextInputLayout
    private lateinit var searchInput: TextInputEditText
    private lateinit var exportButton: MaterialButton

    private var allCalls: List<CallRecord> = emptyList()

    /** Session -> its transcript words in lowercase, built once per reload. */
    private var transcriptWords: Map<String, String> = emptyMap()

    private val createDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val saved = runCatching {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(exportText().toByteArray(Charsets.UTF_8))
            } ?: error("no output stream")
        }.isSuccess
        Toast.makeText(
            this,
            if (saved) "History exported" else "Could not write that file",
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppLock.guard(this)) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContentView(R.layout.activity_history)

        callList = findViewById(R.id.callList)
        scroll = findViewById(R.id.callScroll)
        emptyState = findViewById(R.id.emptyState)
        emptyImage = findViewById(R.id.emptyImage)
        emptyText = findViewById(R.id.emptyText)
        subtitle = findViewById(R.id.historySub)
        searchWrap = findViewById(R.id.searchWrap)
        searchInput = findViewById(R.id.searchInput)
        exportButton = findViewById(R.id.btnExport)

        Insets.apply(findViewById(R.id.root), cutout = true)

        findViewById<TextView>(R.id.btnBack).setOnClickListener { finish() }
        exportButton.setOnClickListener { export() }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = render()
        })
        searchInput.setOnEditorActionListener { view, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                getSystemService(InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(view.windowToken, 0)
                view.clearFocus()
                true
            } else {
                false
            }
        }

        reload()
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        allCalls = History.calls(this)
        transcriptWords = allCalls.associate { call ->
            call.session to History.transcript(this, call.session)
                .joinToString(" ") { it.text }
                .lowercase()
        }
        val hasCalls = allCalls.isNotEmpty()
        searchWrap.visibility = if (hasCalls) View.VISIBLE else View.GONE
        exportButton.isEnabled = hasCalls
        exportButton.alpha = if (hasCalls) 1f else 0.4f
        render()
    }

    /** Redraws the list for the current query. */
    private fun render() {
        val query = searchInput.text?.toString()?.trim().orEmpty()
        val needle = query.lowercase()
        val shown = if (needle.isEmpty()) allCalls else allCalls.filter { matches(it, needle) }

        callList.removeAllViews()
        subtitle.text = when {
            allCalls.isEmpty() -> "No calls yet."
            needle.isNotEmpty() -> "${shown.size} of ${History.plural(allCalls.size, "call")} match"
            else -> History.plural(allCalls.size, "call") + " · " +
                History.plural(History.lineCount(this), "line") + " on this phone"
        }

        val empty = shown.isEmpty()
        emptyState.visibility = if (empty) View.VISIBLE else View.GONE
        emptyImage.visibility = if (allCalls.isEmpty()) View.VISIBLE else View.GONE
        emptyText.text = if (allCalls.isEmpty()) {
            "Calls will show up here with the message that was read out.\n" +
                "Everything stays on this phone."
        } else {
            "No calls match \u201c$query\u201d.\nTry a caller, an outcome or a word from the message."
        }
        scroll.visibility = if (empty) View.GONE else View.VISIBLE
        shown.forEach { callList.addView(rowFor(it)) }
    }

    private fun matches(call: CallRecord, needle: String): Boolean {
        if (call.caller.lowercase().contains(needle)) return true
        if (History.outcomeLabel(call.outcome).lowercase().contains(needle)) return true
        if (History.formatTime(call.startedAt).lowercase().contains(needle)) return true
        return transcriptWords[call.session]?.contains(needle) == true
    }

    private fun rowFor(call: CallRecord): View {
        val row = layoutInflater.inflate(R.layout.row_call, callList, false)
        // One block: bold time, then who/what, then the quiet session reference.
        row.findViewById<TextView>(R.id.rowName).text = History.formatTime(call.startedAt)
        row.findViewById<TextView>(R.id.rowPreview).text = listOfNotNull(
            call.caller.takeIf { it.isNotBlank() },
            History.outcomeLabel(call.outcome)
        ).joinToString(" · ")
        row.findViewById<TextView>(R.id.rowMeta).text =
            History.duration(call.startedAt, call.endedAt) + " · " +
                History.plural(call.turnCount, "line") + " · " + call.session.take(8)
        row.setOnClickListener {
            startActivity(
                Intent(this, TranscriptActivity::class.java)
                    .putExtra(TranscriptActivity.EXTRA_SESSION, call.session)
            )
        }
        row.findViewById<ImageButton>(R.id.rowDelete).setOnClickListener {
            confirmDelete(call.session)
        }
        return row
    }

    // ------------------------------------------------------------------- export

    private fun export() {
        if (allCalls.isEmpty()) return
        createDocument.launch("Ntfy-Phone-history.txt")
    }

    /** Every call and its lines as one plain text document. */
    private fun exportText(): String {
        val out = StringBuilder()
        out.append("Ntfy Phone \u00b7 call history\n")
        out.append("Exported ").append(History.formatTime(System.currentTimeMillis())).append('\n')
        out.append(History.plural(allCalls.size, "call")).append(", ")
            .append(History.plural(History.lineCount(this), "line")).append('\n')
        allCalls.forEach { call ->
            out.append("\n------------------------------------------------------------\n")
            out.append(History.formatTime(call.startedAt))
                .append(" \u00b7 ")
                .append(call.caller.ifBlank { "Unknown caller" })
                .append('\n')
            out.append(History.outcomeLabel(call.outcome))
                .append(" \u00b7 ")
                .append(History.duration(call.startedAt, call.endedAt))
                .append(" \u00b7 ")
                .append(History.plural(call.turnCount, "line"))
                .append(" \u00b7 session ")
                .append(call.session)
                .append('\n')
            val lines = History.transcript(this, call.session)
            if (lines.isEmpty()) {
                out.append("(no lines recorded)\n")
            } else {
                lines.forEach { line ->
                    out.append(History.speakerLabel(line.speaker))
                        .append(": ")
                        .append(line.text.replace("\n", " "))
                        .append('\n')
                }
            }
        }
        return out.toString()
    }

    private fun confirmDelete(session: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete this call?")
            .setMessage("This call, its transcript and every line in it are deleted from this phone.")
            .setPositiveButton("Delete") { _, _ ->
                History.deleteCall(this, session)
                reload()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
