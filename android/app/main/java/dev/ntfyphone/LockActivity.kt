package dev.ntfyphone

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/**
 * The lock screen in front of the app: one confirmation with the phone's own
 * screen lock, then the app opens. Nothing private is drawn behind it.
 */
class LockActivity : AppCompatActivity() {

    companion object {
        fun start(a: Activity) {
            val i = Intent(a, LockActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            try {
                a.startActivity(i)
            } catch (_: Exception) {
            }
        }
    }

    private lateinit var subtitle: TextView
    private lateinit var btnUnlock: MaterialButton
    private lateinit var btnSecurity: MaterialButton
    private lateinit var btnNotNow: MaterialButton

    /** Result of the system confirm-credential screen. */
    private val confirm = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            AppLock.markUnlocked(this)
            openApp()
        }
        // Cancelled: stay on the lock screen, so a borrowed phone stays outside.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_lock)

        Insets.apply(findViewById(R.id.root), cutout = true)

        subtitle = findViewById(R.id.lockSub)
        btnUnlock = findViewById(R.id.btnUnlock)
        btnSecurity = findViewById(R.id.btnSecurity)
        btnNotNow = findViewById(R.id.btnNotNow)

        findViewById<View>(R.id.lockIcon).alpha = 0.9f

        btnUnlock.setOnClickListener { askForCredential() }
        btnSecurity.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
            } catch (_: Exception) {
            }
        }
        btnNotNow.setOnClickListener { finish() }

        if (AppLock.hasDeviceCredential(this)) {
            btnUnlock.visibility = View.VISIBLE
            btnSecurity.visibility = View.GONE
            subtitle.text = "Calls, transcripts and voicemail stay on this phone. " +
                "Confirm your screen lock to open Ntfy Phone."
        } else {
            // No screen lock on the phone: there is nothing to confirm with yet.
            btnUnlock.visibility = View.GONE
            btnSecurity.visibility = View.VISIBLE
            subtitle.text = "This phone has no screen lock yet, so Ntfy Phone cannot ask you for one. " +
                "Set a PIN, pattern or password in Android settings, then unlock here."
        }
    }

    /** Never opens the app without a successful confirmation. */
    private fun askForCredential() {
        val intent = AppLock.credentialIntent(this)
        if (intent == null) {
            btnUnlock.visibility = View.GONE
            btnSecurity.visibility = View.VISIBLE
            subtitle.text = "This phone has no screen lock yet, so Ntfy Phone cannot ask you for one. " +
                "Set a PIN, pattern or password in Android settings, then unlock here."
            return
        }
        try {
            confirm.launch(intent)
        } catch (_: Exception) {
            // A keyguard that refuses to open (for example during setup) leaves the
            // lock screen up rather than letting the app through.
        }
    }

    private fun openApp() {
        val i = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
        try {
            startActivity(i)
        } catch (_: Exception) {
        }
        finish()
    }
}
