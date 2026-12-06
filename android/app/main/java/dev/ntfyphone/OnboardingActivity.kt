package dev.ntfyphone

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText

/**
 * First-run setup, and the destination after "Reset everything".
 *
 * Three short steps: what the app does, the line's name and number, then the one
 * choice that matters now (keep listening when the app is closed). Everything else
 * lives in Settings, so setup stays quick.
 */
class OnboardingActivity : AppCompatActivity() {

    private lateinit var step1: View
    private lateinit var step2: View
    private lateinit var step3: View
    private lateinit var dot1: View
    private lateinit var dot2: View
    private lateinit var dot3: View
    private lateinit var stepScroll: ScrollView
    private lateinit var btnBack: MaterialButton
    private lateinit var btnNext: MaterialButton
    private lateinit var nameInput: TextInputEditText
    private lateinit var topicInput: TextInputEditText
    private lateinit var backgroundSwitch: MaterialSwitch

    private var step = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Prefs.onboarded(this)) {
            openMain()
            return
        }
        enableEdgeToEdge()
        setContentView(R.layout.activity_onboarding)

        step1 = findViewById(R.id.step1)
        step2 = findViewById(R.id.step2)
        step3 = findViewById(R.id.step3)
        dot1 = findViewById(R.id.dot1)
        dot2 = findViewById(R.id.dot2)
        dot3 = findViewById(R.id.dot3)
        stepScroll = findViewById(R.id.stepScroll)
        btnBack = findViewById(R.id.btnBack)
        btnNext = findViewById(R.id.btnNext)
        nameInput = findViewById(R.id.nameInput)
        topicInput = findViewById(R.id.topicInput)
        backgroundSwitch = findViewById(R.id.backgroundSwitch)

        Insets.apply(findViewById(R.id.root), includeIme = true)

        nameInput.setText(Prefs.name(this))
        topicInput.setText(Prefs.topic(this))
        backgroundSwitch.isChecked = Prefs.backgroundListening(this)

        btnNext.setOnClickListener {
            if (step < 2) {
                step++
                showStep()
            } else {
                finishSetup()
            }
        }
        btnBack.setOnClickListener {
            if (step > 0) {
                step--
                showStep()
            } else {
                finish()
            }
        }

        findViewById<MaterialButton>(R.id.btnGenerate).setOnClickListener {
            topicInput.setText(Prefs.newTopic())
        }

        showStep()
    }

    private fun showStep() {
        step1.visibility = if (step == 0) View.VISIBLE else View.GONE
        step2.visibility = if (step == 1) View.VISIBLE else View.GONE
        step3.visibility = if (step == 2) View.VISIBLE else View.GONE
        dot1.setBackgroundResource(if (step == 0) R.drawable.bg_dot_active else R.drawable.bg_dot_idle)
        dot2.setBackgroundResource(if (step == 1) R.drawable.bg_dot_active else R.drawable.bg_dot_idle)
        dot3.setBackgroundResource(if (step == 2) R.drawable.bg_dot_active else R.drawable.bg_dot_idle)
        btnNext.text = if (step == 2) "Start using Ntfy Phone" else "Continue"
        btnBack.visibility = if (step == 0) View.INVISIBLE else View.VISIBLE
        stepScroll.scrollTo(0, 0)
    }

    private fun finishSetup() {
        val topic = topicInput.text?.toString()?.trim()?.replace(" ", "").orEmpty()
        if (topic.isEmpty()) {
            Errors.dialog(
                this,
                "Add a line number",
                "This phone needs its line number so your AI can reach it. Tap “Generate a new number” to make one."
            )
            return
        }
        Prefs.setTopic(this, topic)
        Prefs.setName(this, nameInput.text?.toString()?.trim().orEmpty())
        Prefs.setBackgroundListening(this, backgroundSwitch.isChecked)
        Prefs.setOnboarded(this, true)
        CallService.start(this)
        openMain()
    }

    private fun openMain() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }
}
