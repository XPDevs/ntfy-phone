package dev.ntfyphone

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.imageview.ShapeableImageView

class MainActivity : AppCompatActivity() {

    private lateinit var dot: TextView
    private lateinit var statusTitle: TextView
    private lateinit var statusSub: TextView
    private lateinit var topicText: TextView
    private lateinit var headerAvatarImage: ShapeableImageView
    private lateinit var btnToggle: MaterialButton
    private lateinit var btnHistory: MaterialButton
    private lateinit var btnVoicemail: MaterialButton
    private lateinit var btnNotifications: MaterialButton

    private val main = Handler(Looper.getMainLooper())

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A fresh install — and every reset — starts at setup, not the home screen.
        if (!Prefs.onboarded(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }
        // The app lock gates everything that shows calls or transcripts. The call
        // screen itself is never gated: a ringing call must be answerable while locked.
        if (!AppLock.guard(this)) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        dot = findViewById(R.id.dot)
        statusTitle = findViewById(R.id.statusTitle)
        statusSub = findViewById(R.id.statusSub)
        topicText = findViewById(R.id.topicText)
        headerAvatarImage = findViewById(R.id.headerAvatarImage)
        btnToggle = findViewById(R.id.btnToggle)
        btnHistory = findViewById(R.id.btnHistory)
        btnVoicemail = findViewById(R.id.btnVoicemail)
        btnNotifications = findViewById(R.id.btnNotifications)

        Insets.apply(findViewById(R.id.root), includeIme = true)

        btnToggle.setOnClickListener { toggle() }
        findViewById<MaterialButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnHistory).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        btnVoicemail.setOnClickListener {
            startActivity(Intent(this, VoicemailActivity::class.java))
        }
        btnNotifications.setOnClickListener {
            startActivity(Intent(this, NotificationsActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnTest).setOnClickListener { testCall() }
        findViewById<View>(R.id.btnCopyTopic).setOnClickListener { copyTopic() }
        findViewById<View>(R.id.lineCard).setOnClickListener { copyTopic() }

        askForNotificationPermission()
        autoStart()
        maybeAskForFullScreen()
        applyAvatar()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        // Nothing on this screen is in a call, so a leftover Telecom call or call
        // audio mode would leave the system's in-call dots blinking at the cutout.
        CallService.clearStaleCallState(this)
        applyAvatar()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        // The widget and the tile show the same listening state as this screen.
        runCatching {
            LineWidgetProvider.refresh(this)
            MuteTile.refresh(this)
        }
    }

    /** The caller photo the user picked, or the default N badge. */
    private fun applyAvatar() {
        val uri = Prefs.avatarUri(this)?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (uri == null) {
            headerAvatarImage.visibility = android.view.View.GONE
            return
        }
        try {
            headerAvatarImage.setImageURI(uri)
        } catch (_: Exception) {
            headerAvatarImage.setImageDrawable(null)
        }
        headerAvatarImage.visibility =
            if (headerAvatarImage.drawable != null) android.view.View.VISIBLE
            else android.view.View.GONE
    }

    private fun toggle() {
        if (CallService.isRunning) {
            CallService.stop(this)
            main.postDelayed({ refresh() }, 350)
        } else {
            // Without notification access a call can neither ring nor show a problem alert.
            if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
                Errors.dialog(
                    this,
                    "Notifications are off",
                    "Android needs notification access for calls to ring and for problem alerts. " +
                        "Allow notifications for Ntfy Phone, then start the listener again.",
                    positive = "Open settings",
                    onPositive = { openNotificationSettings() },
                    negative = "Not now"
                )
                return
            }
            CallService.start(this)
            main.postDelayed({ refresh() }, 700)
            main.postDelayed({ refresh() }, 1600)
        }
    }

    private fun copyTopic() {
        val topic = Prefs.topic(this)
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("Ntfy line number", topic))
        Toast.makeText(this, "Line number copied", Toast.LENGTH_SHORT).show()
    }

    /** 20 digits read as five groups of four, so the number can be checked by eye. */
    private fun formatLineNumber(value: String): String =
        value.chunked(4).joinToString(" ")

    private fun openNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        } catch (_: Exception) {
            Errors.dialog(this, "Open settings manually", "Settings → Apps → Ntfy Phone → Notifications.")
        }
    }

    /** The line opens by itself: the service is already running whenever possible. */
    private fun autoStart() {
        if (CallService.isRunning) return
        if (!Prefs.wantListening(this)) return
        CallService.start(this)
        main.postDelayed({ refresh() }, 800)
        main.postDelayed({ refresh() }, 1800)
    }

    /**
     * Android 14 makes full-screen intents a permission a calling app must be granted.
     * Without it the call still rings as a call-style notification; asking once here
     * is what makes the call screen open over the lock screen.
     */
    private fun maybeAskForFullScreen() {
        if (Build.VERSION.SDK_INT < 34) return
        val nm = getSystemService(android.app.NotificationManager::class.java) ?: return
        if (nm.canUseFullScreenIntent()) return
        if (Prefs.fullScreenAsked(this)) return
        Prefs.setFullScreenAsked(this, true)
        MaterialAlertDialogBuilder(this)
            .setTitle("Calls over other apps")
            .setMessage(
                "Android can let Ntfy Phone open the call screen over the lock screen and other " +
                    "apps. Without it, a call still rings and shows a notification."
            )
            .setPositiveButton("Allow") { _, _ -> openFullScreenSettings() }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun openFullScreenSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
            Errors.dialog(
                this,
                "Open settings manually",
                "Settings → Apps → Ntfy Phone → Full screen notifications."
            )
        }
    }

    private fun testCall() {
        val session = "test-" + java.util.UUID.randomUUID().toString().take(8)
        CallService.claimSession(session)
        NtfyConnectionService.ring(this, session, "Test caller")
        RingController.start(this, "Test caller")
        IncomingCallActivity.launch(
            this,
            "Test caller",
            "This is a test call on your ntfy line. Answer it and this message is read out loud, exactly like a real call.",
            session,
            "test-" + session
        )
    }

    private fun refresh() {
        val running = CallService.isRunning
        // Resolves against the Material You scheme when the phone provides one.
        // Pink is reserved for ending calls and resetting, so an idle line is neutral.
        dot.setTextColor(
            MaterialColors.getColor(
                dot,
                if (running) com.google.android.material.R.attr.colorPrimary
                else com.google.android.material.R.attr.colorOutline
            )
        )
        statusTitle.text = if (running) "Listening" else "Not listening"
        val host = Prefs.server(this).removePrefix("https://").removePrefix("http://")
        statusSub.text = if (running) {
            if (Prefs.serverIsUnencrypted(this)) {
                "Waiting on $host — this server is not encrypted"
            } else {
                "Waiting for notifications on $host"
            }
        } else {
            "Start the line to receive notifications."
        }
        // Editing lives in Settings; this is a quiet, copyable reference.
        topicText.text = formatLineNumber(Prefs.topic(this))

        val calls = History.calls(this).size
        btnHistory.text = if (calls > 0) {
            "History · ${History.plural(calls, "call")}"
        } else {
            "History"
        }
        btnVoicemail.text = when {
            Voicemail.count(this) == 0 -> "Voicemail"
            Voicemail.unread(this) > 0 -> "Voicemail · ${Voicemail.unread(this)} new"
            else -> "Voicemail · ${Voicemail.count(this)}"
        }
        val notes = NotificationLog.count(this)
        val unacked = NotificationLog.unacknowledged(this)
        btnNotifications.text = when {
            notes == 0 -> "Notifications"
            unacked > 0 -> "Notifications · $unacked new"
            else -> "Notifications · $notes"
        }
        btnToggle.text = if (running) "Stop listening" else "Start listening"
        if (!running && Prefs.wantListening(this)) {
            statusSub.text = "Starting the listener…"
        }
    }

    private fun askForNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }
}
