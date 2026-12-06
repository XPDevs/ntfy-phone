package dev.ntfyphone

import android.os.Bundle
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/**
 * The privacy policy, offline and in the app.
 *
 * The text is a bundled resource, so it is readable with no connection and cannot
 * silently change after the app was installed. It is kept in step with the repository
 * copy (PRIVACY.md) and with what the app actually does.
 */
class PrivacyActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_privacy)
        Insets.apply(findViewById(R.id.root))

        findViewById<MaterialButton>(R.id.btnBack).setOnClickListener { finish() }
        val body = findViewById<TextView>(R.id.policyText)
        body.text = runCatching {
            resources.openRawResource(R.raw.privacy_policy)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        }.getOrElse {
            "The privacy policy could not be read from this build."
        }
    }
}
