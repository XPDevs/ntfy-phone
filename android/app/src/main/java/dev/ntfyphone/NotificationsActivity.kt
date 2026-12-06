package dev.ntfyphone

import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Every alert, urgent and silent notification this phone has kept, newest first.
 *
 * Calls live in History and messages left by calls live in Voicemail; this screen is
 * the equivalent history for the universal notification types. An entry shows who
 * sent it, what it said, whether it was acknowledged and whether it was repeated.
 */
class NotificationsActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private lateinit var emptyText: TextView
    private lateinit var subtitle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppLock.guard(this)) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContentView(R.layout.activity_notifications)
        Insets.apply(findViewById(R.id.root))

        list = findViewById(R.id.notificationList)
        emptyText = findViewById(R.id.emptyText)
        subtitle = findViewById(R.id.notificationSub)
        findViewById<MaterialButton>(R.id.btnBack).setOnClickListener { finish() }
        reload()
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        val items = NotificationLog.all(this)
        subtitle.text = when {
            items.isEmpty() -> "Nothing has arrived yet."
            else -> History.plural(items.size, "notification") + " on this phone"
        }
        emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        list.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        list.removeAllViews()
        items.forEach { list.addView(rowFor(it)) }
    }

    private fun rowFor(record: NotificationRecord): View {
        val row = layoutInflater.inflate(R.layout.row_notification, list, false)
        row.findViewById<TextView>(R.id.noteType).text = NotificationLog.typeLabel(record.type)
        row.findViewById<TextView>(R.id.noteTime).text = History.formatTime(record.receivedAt)
        row.findViewById<TextView>(R.id.noteTitle).text = record.title.ifBlank { "Notification" }
        row.findViewById<TextView>(R.id.notePreview).text = record.message.ifBlank { "(no message)" }
        row.findViewById<TextView>(R.id.noteMeta).text = meta(record)
        row.setOnClickListener { show(record) }
        row.findViewById<ImageButton>(R.id.noteDelete).setOnClickListener { confirmDelete(record) }
        return row
    }

    private fun meta(record: NotificationRecord): String {
        val parts = ArrayList<String>()
        if (record.source.isNotBlank()) parts.add("via ${record.source}")
        parts.add(if (record.acknowledged) "acknowledged" else "not acknowledged")
        if (record.repeats > 0) parts.add(History.plural(record.repeats, "repeat"))
        if (record.tags.isNotEmpty()) parts.add(record.tags.joinToString(" ") { "#$it" })
        return parts.joinToString(" · ")
    }

    /** The full message, with the two actions that matter. */
    private fun show(record: NotificationRecord) {
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(record.title.ifBlank { "Notification" })
            .setMessage(record.message.ifBlank { "(no message)" })
            .setPositiveButton(if (record.acknowledged) "Close" else "Acknowledge") { _, _ ->
                if (!record.acknowledged) {
                    Ack.acknowledge(this, record.id, "")
                    Notifs.cancelNotification(this, record.id)
                }
                reload()
            }
        if (record.source.isNotBlank()) {
            builder.setNeutralButton("Delete") { _, _ -> confirmDelete(record) }
        } else {
            builder.setNegativeButton("Delete") { _, _ -> confirmDelete(record) }
        }
        builder.show()
    }

    private fun confirmDelete(record: NotificationRecord) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete this notification?")
            .setMessage("It is removed from this phone. The sender is not told.")
            .setPositiveButton("Delete") { _, _ ->
                NotificationLog.delete(this, record.id)
                Repeats.cancel(this, record.id)
                Notifs.cancelNotification(this, record.id)
                reload()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
