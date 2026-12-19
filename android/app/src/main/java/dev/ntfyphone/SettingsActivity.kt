package dev.ntfyphone

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : AppCompatActivity() {

    private lateinit var topicInput: TextInputEditText
    private lateinit var serverInput: TextInputEditText
    private lateinit var nameInput: TextInputEditText
    private lateinit var aboutInput: TextInputEditText
    private lateinit var ringtoneValue: TextView
    private lateinit var fsiValue: TextView
    private lateinit var serverHint: TextView
    private lateinit var ringCallsSwitch: MaterialSwitch
    private lateinit var ringAlertsSwitch: MaterialSwitch
    private lateinit var ringUrgentSwitch: MaterialSwitch
    private lateinit var vibrateSwitch: MaterialSwitch
    private lateinit var backgroundSwitch: MaterialSwitch
    private lateinit var backgroundNote: TextView
    private lateinit var rateSlider: Slider
    private lateinit var rateValue: TextView
    private lateinit var pitchSlider: Slider
    private lateinit var pitchValue: TextView
    private lateinit var voiceValue: TextView
    private lateinit var engineValue: TextView
    private lateinit var naturalSwitch: MaterialSwitch
    private lateinit var neuralSwitch: MaterialSwitch
    private lateinit var priorityGroup: RadioGroup
    private lateinit var settingsTabs: MaterialButtonToggleGroup
    private lateinit var sectionLine: View
    private lateinit var sectionCalls: View
    private lateinit var sectionVoice: View
    private lateinit var sectionPrivacy: View
    private lateinit var avatarPreview: ShapeableImageView
    private lateinit var avatarMonogram: TextView
    private lateinit var quietSwitch: MaterialSwitch
    private lateinit var quietNote: TextView
    private lateinit var btnQuietRange: MaterialButton
    private lateinit var callerTonesValue: TextView
    private lateinit var lockSwitch: MaterialSwitch
    private lateinit var lockNote: TextView
    private lateinit var deviceText: TextView
    private lateinit var encInput: TextInputEditText

    private var pendingToneCaller: String? = null
    private var updatingLock = false

    private val main = Handler(Looper.getMainLooper())
    private var testTts: TextToSpeech? = null
    private var testNeural: NeuralPlayer? = null
    private var pickerTts: TextToSpeech? = null
    private var resetting = false

    private val ringtonePicker =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val uri = result.data?.let {
                    IntentCompat.getParcelableExtra(
                        it, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java
                    )
                }
                Prefs.setRingtone(this, uri?.toString())
                updateRingtoneLabel()
            }
        }

    private val avatarPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
            Prefs.setAvatarUri(this, uri.toString())
            updateAvatar()
        }

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            updatePermissionButtons()
        }

    /** Ringtone picked for one caller (not the line's own ringtone). */
    private val callerTonePicker =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val name = pendingToneCaller
            pendingToneCaller = null
            if (name == null || result.resultCode != RESULT_OK) return@registerForActivityResult
            val uri = result.data?.let {
                IntentCompat.getParcelableExtra(
                    it, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java
                )
            }
            CallerTones.setRingtone(this, name, uri?.toString())
            updateCallerTones()
        }

    /** Turning the app lock on only counts once the phone's own lock was confirmed. */
    private val lockUnlock =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                AppLock.markUnlocked(this)
                AppLock.setEnabled(this, true)
            }
            updateLock()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppLock.guard(this)) {
            finish()
            return
        }
        enableEdgeToEdge()
        setContentView(R.layout.activity_settings)

        topicInput = findViewById(R.id.topicInput)
        serverInput = findViewById(R.id.serverInput)
        nameInput = findViewById(R.id.nameInput)
        aboutInput = findViewById(R.id.aboutInput)
        ringtoneValue = findViewById(R.id.ringtoneValue)
        fsiValue = findViewById(R.id.fsiValue)
        serverHint = findViewById(R.id.serverHint)
        ringCallsSwitch = findViewById(R.id.ringCallsSwitch)
        ringAlertsSwitch = findViewById(R.id.ringAlertsSwitch)
        ringUrgentSwitch = findViewById(R.id.ringUrgentSwitch)
        vibrateSwitch = findViewById(R.id.vibrateSwitch)
        backgroundSwitch = findViewById(R.id.backgroundSwitch)
        backgroundNote = findViewById(R.id.backgroundNote)
        rateSlider = findViewById(R.id.rateSlider)
        rateValue = findViewById(R.id.rateValue)
        pitchSlider = findViewById(R.id.pitchSlider)
        pitchValue = findViewById(R.id.pitchValue)
        voiceValue = findViewById(R.id.voiceValue)
        engineValue = findViewById(R.id.engineValue)
        naturalSwitch = findViewById(R.id.naturalSwitch)
        neuralSwitch = findViewById(R.id.neuralSwitch)
        priorityGroup = findViewById(R.id.priorityGroup)
        avatarPreview = findViewById(R.id.avatarPreview)
        avatarMonogram = findViewById(R.id.avatarMonogram)
        quietSwitch = findViewById(R.id.quietSwitch)
        quietNote = findViewById(R.id.quietNote)
        btnQuietRange = findViewById(R.id.btnQuietRange)
        callerTonesValue = findViewById(R.id.callerTonesValue)
        lockSwitch = findViewById(R.id.lockSwitch)
        lockNote = findViewById(R.id.lockNote)
        deviceText = findViewById(R.id.deviceText)

        settingsTabs = findViewById(R.id.settingsTabs)
        sectionLine = findViewById(R.id.sectionLine)
        sectionCalls = findViewById(R.id.sectionCalls)
        sectionVoice = findViewById(R.id.sectionVoice)
        sectionPrivacy = findViewById(R.id.sectionPrivacy)

        Insets.apply(findViewById(R.id.root), includeIme = true)

        findViewById<MaterialButton>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnAbout).setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnHelp).setOnClickListener { showHelp() }
        findViewById<MaterialButton>(R.id.btnVoiceHelp).setOnClickListener { showVoiceHelp() }

        settingsTabs.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) showSection(checkedId)
        }
        settingsTabs.check(R.id.tabLine)

        // Fields commit when they lose focus (and again when the screen closes),
        // so there is no Save button and no unsaved state to reason about.
        listOf(topicInput, serverInput, nameInput, aboutInput).forEach { field ->
            field.setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus && save(showErrors = false)) restartListener()
            }
        }

        topicInput.setText(Prefs.topic(this))
        serverInput.setText(Prefs.server(this))
        nameInput.setText(Prefs.name(this))
        aboutInput.setText(Prefs.callAbout(this))
        serverInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = updateServerHint()
        })
        updateServerHint()
        vibrateSwitch.isChecked = Prefs.vibrate(this)
        ringCallsSwitch.isChecked = Prefs.ringCalls(this)
        ringAlertsSwitch.isChecked = Prefs.ringAlerts(this)
        ringUrgentSwitch.isChecked = Prefs.ringUrgent(this)
        updateRepeatLabels()
        backgroundSwitch.isChecked = Prefs.backgroundListening(this)
        rateSlider.value = Prefs.speechRate(this)
        rateValue.text = formatRate(Prefs.speechRate(this))
        pitchSlider.value = Prefs.pitch(this)
        pitchValue.text = formatPitch(Prefs.pitch(this))
        naturalSwitch.isChecked = Prefs.naturalSpeechEnabled(this)
        neuralSwitch.isChecked = Prefs.neuralVoice(this)
        priorityGroup.check(buttonForPriority(Prefs.minPriority(this)))
        updateVoiceLabels()
        updateAvatar()
        updateRingtoneLabel()
        updateBackgroundNote()
        updatePermissionButtons()

        quietSwitch.isChecked = Prefs.quietHours(this)
        updateQuiet()
        quietSwitch.setOnCheckedChangeListener { _, checked ->
            Prefs.setQuietHours(this, checked)
            updateQuiet()
        }
        btnQuietRange.setOnClickListener { editQuietRange() }

        lockSwitch.isChecked = AppLock.enabled(this)
        updateLock()
        lockSwitch.setOnCheckedChangeListener { _, checked -> onLockToggled(checked) }

        updateCallerTones()
        findViewById<MaterialButton>(R.id.btnCallerTones).setOnClickListener { chooseCallerTones() }

        findViewById<View>(R.id.btnGenerate).setOnClickListener {
            val fresh = Prefs.newTopic()
            topicInput.setText(fresh)
            toast("New line number: $fresh")
        }

        findViewById<MaterialButton>(R.id.btnRingtone).setOnClickListener { pickRingtone() }

        vibrateSwitch.setOnCheckedChangeListener { _, checked -> Prefs.setVibrate(this, checked) }

        ringCallsSwitch.setOnCheckedChangeListener { _, on -> Prefs.setRingCalls(this, on) }
        ringAlertsSwitch.setOnCheckedChangeListener { _, on -> Prefs.setRingAlerts(this, on) }
        ringUrgentSwitch.setOnCheckedChangeListener { _, on -> Prefs.setRingUrgent(this, on) }
        findViewById<MaterialButton>(R.id.btnRepeatCount).setOnClickListener {
            chooseRepeatCount()
        }
        findViewById<MaterialButton>(R.id.btnAckTimeout).setOnClickListener {
            chooseAckTimeout()
        }
        findViewById<MaterialButton>(R.id.btnPrivacyPolicy).setOnClickListener {
            startActivity(Intent(this, PrivacyActivity::class.java))
        }

        rateSlider.addOnChangeListener { _, value, _ ->
            Prefs.setSpeechRate(this, value)
            rateValue.text = formatRate(value)
        }

        pitchSlider.addOnChangeListener { _, value, _ ->
            Prefs.setPitch(this, value)
            pitchValue.text = formatPitch(value)
        }

        naturalSwitch.setOnCheckedChangeListener { _, checked ->
            Prefs.setNaturalSpeech(this, checked)
        }

        neuralSwitch.setOnCheckedChangeListener { _, checked ->
            Prefs.setNeuralVoice(this, checked)
            updateVoiceLabels()
        }

        findViewById<MaterialButton>(R.id.btnVoice).setOnClickListener { chooseVoice() }
        findViewById<MaterialButton>(R.id.btnEngine).setOnClickListener { chooseEngine() }
        findViewById<MaterialButton>(R.id.btnTestVoice).setOnClickListener { testVoice() }

        findViewById<MaterialButton>(R.id.btnFsi).setOnClickListener { openFullScreenSettings() }

        findViewById<MaterialButton>(R.id.btnNotif).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            } else {
                openAppNotificationSettings()
            }
        }

        findViewById<MaterialButton>(R.id.btnPickAvatar).setOnClickListener {
            try {
                avatarPicker.launch(arrayOf("image/*"))
            } catch (_: Exception) {
                Errors.dialog(this, "No photo picker", "Android did not offer a photo picker.")
            }
        }

        findViewById<MaterialButton>(R.id.btnClearAvatar).setOnClickListener {
            Prefs.setAvatarUri(this, null)
            updateAvatar()
        }

        backgroundSwitch.setOnCheckedChangeListener { _, checked ->
            updateBackgroundNote()
            val wasOn = Prefs.backgroundListening(this)
            if (wasOn == checked) return@setOnCheckedChangeListener
            Prefs.setBackgroundListening(this, checked)
            if (CallService.isRunning) restartListener()
        }

        findViewById<MaterialButton>(R.id.btnReset).setOnClickListener { confirmReset() }

        encInput = findViewById(R.id.encInput)
        encInput.setText(Prefs.encKey(this))
        findViewById<MaterialButton>(R.id.btnEncSave).setOnClickListener {
            saveEncKey(encInput.text?.toString().orEmpty())
        }
        findViewById<MaterialButton>(R.id.btnEncNew).setOnClickListener {
            val fresh = Crypto.newKey()
            encInput.setText(fresh)
            saveEncKey(fresh)
        }

        deviceText.text = deviceSummary()
    }

    /** One page at a time keeps each settings group short. */
    private fun showSection(checkedId: Int) {
        sectionLine.visibility = if (checkedId == R.id.tabLine) View.VISIBLE else View.GONE
        sectionCalls.visibility = if (checkedId == R.id.tabCalls) View.VISIBLE else View.GONE
        sectionVoice.visibility = if (checkedId == R.id.tabVoice) View.VISIBLE else View.GONE
        sectionPrivacy.visibility = if (checkedId == R.id.tabPrivacy) View.VISIBLE else View.GONE
        // Each page starts at its own top, not at the previous page's scroll offset.
        (findViewById<View>(R.id.root) as? ScrollView)?.scrollTo(0, 0)
    }

    /** Stores the shared call key and puts it on the clipboard for the agent script. */
    private fun saveEncKey(value: String) {
        val key = value.trim()
        Prefs.setEncKey(this, key)
        encInput.setText(key)
        if (key.isEmpty()) {
            Toast.makeText(this, "Encryption off: calls travel readable.", Toast.LENGTH_SHORT)
                .show()
            return
        }
        val clip = getSystemService(android.content.ClipboardManager::class.java)
        clip?.setPrimaryClip(
            android.content.ClipData.newPlainText("Ntfy Phone call key", key)
        )
        Toast.makeText(this, "Key saved and copied for your agent.", Toast.LENGTH_LONG).show()
    }

    /** The long explanation lives here instead of filling the page. */
    private fun showHelp() {
        MaterialAlertDialogBuilder(this)
            .setTitle("How Ntfy Phone works")
            .setMessage(
                "Your AI sends a call to this phone's line number. It rings like a real call and " +
                    "the message is read out loud by a voice running on this phone. You can also " +
                    "call your AI: dial it from the home screen and it answers like a phone call. " +
                    "An answered call is two-way. Speak, and when you stop the phone sends what " +
                    "you said to your AI; the microphone closes while the reply is read out, " +
                    "then listening starts again. Mute closes the microphone, and Speaker " +
                    "chooses phone, loudspeaker or Bluetooth. A call that nobody answers, on " +
                    "either side, is sent to your AI as missed. The app records no audio.\n\n" +
                    "Calls below the ring level you chose are dropped. Quiet hours keeps the night " +
                    "silent: only urgent calls ring, and other calls that meet your ring level are " +
                    "kept as voicemail. Snooze rings a message again in ten minutes, and a second " +
                    "call waits its turn instead of being dropped.\n\n" +
                    "Notifications cover calls, alerts, urgent and silent messages, missed calls " +
                    "and problems. With background listening off, Android shows no service " +
                    "notification either."
            )
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showVoiceHelp() {
        MaterialAlertDialogBuilder(this)
            .setTitle("How the voice works")
            .setMessage(
                "The natural voice is a neural model bundled with the app, so it sounds human " +
                    "without a connection. The system voice settings are only used when natural " +
                    "voice is off.\n\n" +
                    "Every message plays at one fixed level, so a long call never drifts louder or " +
                    "quieter. Pause, Back 10s and Replay live in Voicemail and in a call's " +
                    "transcript, where you are re-listening rather than on a live call."
            )
            .setPositiveButton("Close", null)
            .show()
    }

    private fun updateBackgroundNote() {
        backgroundNote.text = if (backgroundSwitch.isChecked) {
            "On: calls keep arriving when the app is closed. Android shows one small silent notification."
        } else {
            "Off: no notification at all. Calls arrive while Ntfy Phone is open."
        }
    }

    private fun updateAvatar() {
        val uri = Prefs.avatarUri(this)?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (uri == null) {
            avatarPreview.visibility = View.GONE
            avatarMonogram.visibility = View.VISIBLE
            return
        }
        try {
            avatarPreview.setImageURI(uri)
        } catch (_: Exception) {
            avatarPreview.setImageDrawable(null)
        }
        val hasPhoto = avatarPreview.drawable != null
        avatarPreview.visibility = if (hasPhoto) View.VISIBLE else View.GONE
        avatarMonogram.visibility = if (hasPhoto) View.GONE else View.VISIBLE
    }

    private fun restartListener() {
        if (!CallService.isRunning) return
        CallService.stop(this)
        main.postDelayed({ CallService.start(this) }, 500)
    }

    /** Device reference only: the version lives in one place, the build, and About reads it. */
    private fun deviceSummary(): String {
        val info = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val installed = info?.lastUpdateTime?.let {
            SimpleDateFormat("d MMM yyyy · HH:mm", Locale.getDefault()).format(Date(it))
        } ?: "unknown"
        return "Device ${Prefs.deviceId(this).take(8)} · Android ${Build.VERSION.RELEASE} " +
            "(API ${Build.VERSION.SDK_INT}) · installed $installed"
    }

    override fun onPause() {
        super.onPause()
        if (resetting) return
        if (save(showErrors = false)) restartListener()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionButtons()
        updateAvatar()
    }

    override fun onDestroy() {
        testTts?.shutdown()
        testTts = null
        testNeural?.release()
        testNeural = null
        pickerTts?.shutdown()
        pickerTts = null
        super.onDestroy()
    }

    /**
     * Writes the form to prefs. Returns true when the listener has to restart
     * (topic, server or background mode changed).
     */
    private fun save(showErrors: Boolean = true): Boolean {
        val oldTopic = Prefs.topic(this)
        val oldServer = Prefs.server(this)
        val oldBackground = Prefs.backgroundListening(this)

        val topic = topicInput.text?.toString()?.trim()?.replace(" ", "").orEmpty()
        if (topic.isEmpty()) {
            if (showErrors) {
                Errors.dialog(
                    this,
                    "Line number missing",
                    "The line needs its number so your AI can reach this phone. Tap the dice to generate one."
                )
            }
            return false
        }

        val rawServer = serverInput.text?.toString().orEmpty().trim()
        val candidate = when {
            rawServer.startsWith("http://") || rawServer.startsWith("https://") -> rawServer
            else -> "https://$rawServer"
        }
        if (rawServer.isNotEmpty() && !isValidServer(candidate)) {
            if (showErrors) {
                Errors.dialog(
                    this,
                    "Server looks wrong",
                    "Enter an address like https://ntfy.sh — the app adds https:// if you leave it out."
                )
            }
            return false
        }

        Prefs.setTopic(this, topic)
        Prefs.setServer(this, rawServer)
        if (Prefs.server(this) != oldServer && Prefs.serverIsUnencrypted(this)) {
            toast("That server uses plain HTTP: messages can be read on the network.")
        }
        updateServerHint()
        Prefs.setName(this, nameInput.text?.toString()?.trim().orEmpty())
        Prefs.setCallAbout(this, aboutInput.text?.toString().orEmpty())
        Prefs.setMinPriority(this, selectedPriority())
        Prefs.setBackgroundListening(this, backgroundSwitch.isChecked)

        return Prefs.topic(this) != oldTopic ||
            Prefs.server(this) != oldServer ||
            Prefs.backgroundListening(this) != oldBackground
    }

    private fun isValidServer(value: String): Boolean =
        runCatching { URL(value).host?.isNotBlank() == true }.getOrDefault(false)

    private fun selectedPriority(): Int = when (priorityGroup.checkedRadioButtonId) {
        R.id.prioNormal -> 3
        R.id.prioHigh -> 4
        R.id.prioUrgent -> 5
        else -> 0
    }

    private fun buttonForPriority(value: Int): Int = when (value) {
        3 -> R.id.prioNormal
        4 -> R.id.prioHigh
        5 -> R.id.prioUrgent
        else -> R.id.prioAny
    }

    /** Deletes everything and returns to onboarding, exactly like a fresh install. */
    private fun confirmReset() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Start over?")
            .setMessage(
                "Every call, transcript, photo and setting on this phone is deleted. " +
                    "Ntfy Phone reopens at setup with a brand-new number, like a fresh install. " +
                    "This cannot be undone."
            )
            .setPositiveButton("Delete & start over") { _, _ ->
                resetting = true
                History.deleteAll(this)
                Voicemail.deleteAll(this)
                NotificationLog.deleteAll(this)
                Repeats.clearAll(this)
                Snooze.clearAll(this)
                CallerTones.clearAll(this)
                CallerImage.clear(this)
                AppLock.setEnabled(this, false)
                Seen.clear(this)
                Prefs.resetAll(this)
                CallService.stop(this)
                startActivity(
                    Intent(this, OnboardingActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                )
                finish()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // -------------------------------------------------------------- quiet hours

    private fun updateQuiet() {
        val on = quietSwitch.isChecked
        val range = "${QuietHours.format(Prefs.quietFrom(this))} – ${QuietHours.format(Prefs.quietTo(this))}"
        btnQuietRange.text = range
        btnQuietRange.isEnabled = on
        btnQuietRange.alpha = if (on) 1f else 0.75f
        quietNote.text = if (on) {
            "Only urgent calls ring between $range. Other calls that meet your ring level " +
                "are kept as voicemail."
        } else {
            "Off: every call rings, day and night."
        }
    }

    private fun editQuietRange() {
        pickTime("Quiet hours start", Prefs.quietFrom(this)) { from ->
            pickTime("Quiet hours end", Prefs.quietTo(this)) { to ->
                Prefs.setQuietFrom(this, from)
                Prefs.setQuietTo(this, to)
                updateQuiet()
            }
        }
    }

    private fun pickTime(title: String, minutes: Int, onPicked: (Int) -> Unit) {
        val dialog = android.app.TimePickerDialog(
            this,
            { _, hour, minute -> onPicked(hour * 60 + minute) },
            minutes / 60,
            minutes % 60,
            android.text.format.DateFormat.is24HourFormat(this)
        )
        dialog.setTitle(title)
        dialog.show()
    }

    // ---------------------------------------------------------------- app lock

    private fun onLockToggled(on: Boolean) {
        if (updatingLock) return
        if (!on) {
            AppLock.setEnabled(this, false)
            updateLock()
            return
        }
        if (!AppLock.hasDeviceCredential(this)) {
            updateLock()
            MaterialAlertDialogBuilder(this)
                .setTitle("Set a screen lock first")
                .setMessage(
                    "Ntfy Phone uses your phone's own PIN, pattern or fingerprint. " +
                        "Add one in Android settings, then turn this on."
                )
                .setPositiveButton("Open settings") { _, _ ->
                    runCatching { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        val intent = AppLock.credentialIntent(this)
        if (intent == null) {
            updateLock()
            toast("This phone cannot confirm your screen lock")
            return
        }
        lockUnlock.launch(intent)
    }

    private fun updateLock() {
        updatingLock = true
        lockSwitch.isChecked = AppLock.enabled(this)
        updatingLock = false
        lockNote.text = if (AppLock.enabled(this)) {
            "On: your PIN or fingerprint is asked for when opening Ntfy Phone. Calls still ring while locked."
        } else {
            "Off: anyone holding the phone can open the app and read calls and transcripts."
        }
    }

    // ------------------------------------------------------------ caller tones

    private fun updateCallerTones() {
        val count = CallerTones.configured(this).size
        callerTonesValue.text = if (count == 0) {
            "A ringtone and speaking pace per caller."
        } else {
            "$count caller${if (count == 1) "" else "s"} customised."
        }
    }

    private fun chooseCallerTones() {
        val names = LinkedHashSet<String>()
        History.calls(this).map { it.caller }.filter { it.isNotBlank() }.forEach { names.add(it) }
        Voicemail.all(this).map { it.caller }.filter { it.isNotBlank() }.forEach { names.add(it) }
        names.addAll(CallerTones.configured(this))
        if (names.isEmpty()) {
            toast("Callers show up here after their first call")
            return
        }
        val list = names.sorted().toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Caller tones")
            .setItems(list) { _, which -> editCaller(list[which]) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun editCaller(name: String) {
        val tone = CallerTones.ringtone(this, name)?.let { stored ->
            runCatching {
                RingtoneManager.getRingtone(this, Uri.parse(stored))?.getTitle(this)
            }.getOrNull()
        } ?: "Line ringtone"
        val pace = CallerTones.rate(this, name)?.let { formatRate(it) }
            ?: "Line pace (${formatRate(Prefs.speechRate(this))})"
        val options = arrayOf("Ringtone — $tone", "Pace — $pace", "Clear this caller")
        MaterialAlertDialogBuilder(this)
            .setTitle(name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> pickCallerTone(name)
                    1 -> chooseCallerPace(name)
                    else -> {
                        CallerTones.setRingtone(this, name, null)
                        CallerTones.setRate(this, name, null)
                        updateCallerTones()
                    }
                }
            }
            .setNegativeButton("Back", null)
            .show()
    }

    private fun pickCallerTone(name: String) {
        pendingToneCaller = name
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Ringtone for $name")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            CallerTones.ringtone(this@SettingsActivity, name)?.let {
                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it))
            }
        }
        try {
            callerTonePicker.launch(intent)
        } catch (_: Exception) {
            pendingToneCaller = null
            toast("This device has no ringtone picker")
        }
    }

    private fun chooseCallerPace(name: String) {
        val paces = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f)
        val labels = paces.map { formatRate(it) }.toMutableList()
        labels.add("Use the line pace (${formatRate(Prefs.speechRate(this))})")
        val current = CallerTones.rate(this, name)
        val selected = current?.let { c -> paces.indexOfFirst { kotlin.math.abs(it - c) < 0.01f } }
            ?.takeIf { it >= 0 } ?: paces.size
        MaterialAlertDialogBuilder(this)
            .setTitle("Pace for $name")
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, which ->
                CallerTones.setRate(this, name, if (which < paces.size) paces[which] else null)
                updateCallerTones()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickRingtone() {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Call ringtone")
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            putExtra(
                RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI,
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            )
            Prefs.ringtone(this@SettingsActivity)?.let {
                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(it))
            }
        }
        try {
            ringtonePicker.launch(intent)
        } catch (_: Exception) {
            toast("This device has no ringtone picker")
        }
    }

    private fun updateRingtoneLabel() {
        val stored = Prefs.ringtone(this)
        if (stored.isNullOrBlank()) {
            ringtoneValue.text = "System default"
            return
        }
        ringtoneValue.text = try {
            RingtoneManager.getRingtone(this, Uri.parse(stored))?.getTitle(this) ?: stored
        } catch (_: Exception) {
            stored
        }
    }

    private fun testVoice() {
        testTts?.shutdown()
        testTts = null
        testNeural?.release()
        testNeural = null
        if (Prefs.neuralVoice(this)) {
            val player = NeuralPlayer(this, AudioAttributes.USAGE_VOICE_COMMUNICATION)
            testNeural = player
            toast("Synthesising on this phone…")
            player.prepare { ok ->
                if (ok) {
                    player.play(Speech.prepare("This is how a call will sound on your phone."))
                } else if (!isFinishing && !isDestroyed) {
                    testNeural = null
                    player.release()
                    Errors.dialog(
                        this,
                        "Natural voice could not start",
                        "The on-device model did not load, so calls fall back to the Android voice. " +
                            "Check that the phone has about 40 MB of free storage."
                    )
                }
            }
            return
        }
        val holder = arrayOfNulls<TextToSpeech>(1)
        val listener = TextToSpeech.OnInitListener { status ->
            val t = holder[0] ?: return@OnInitListener
            if (status != TextToSpeech.SUCCESS) {
                Errors.dialog(
                    this,
                    "No voice available",
                    "No text-to-speech engine was found on this phone. Install one from " +
                        "Settings → Accessibility → Text-to-speech."
                )
                return@OnInitListener
            }
            t.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            // Same voice, rate, pitch, stream and level as a real call line.
            Speech.apply(t, this)
            t.speak(
                Speech.prepare("This is how a call will sound on your phone."),
                TextToSpeech.QUEUE_FLUSH,
                Bundle().apply {
                    putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_VOICE_CALL)
                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                },
                "test"
            )
        }
        val engine = Prefs.engine(this)
        testTts = if (engine.isNullOrBlank()) {
            TextToSpeech(this, listener)
        } else {
            TextToSpeech(this, listener, engine)
        }
        holder[0] = testTts
    }

    private fun updateVoiceLabels() {
        val neural = Prefs.neuralVoice(this)
        voiceValue.text = if (neural) {
            "Not used while natural voice is on"
        } else {
            Prefs.voiceLabel(this) ?: "Automatic — best local voice"
        }
        engineValue.text = Prefs.engine(this)?.let { appLabel(it) } ?: "System default"
        // The two system-voice rows and pitch only apply to the Android engine.
        findViewById<MaterialButton>(R.id.btnVoice).isEnabled = !neural
        findViewById<MaterialButton>(R.id.btnEngine).isEnabled = !neural
        pitchSlider.isEnabled = !neural
        pitchValue.alpha = if (neural) 0.5f else 1f
    }

    /** One temporary engine to read the installed voices and engines from. */
    private fun withTts(engineName: String?, block: (TextToSpeech) -> Unit) {
        pickerTts?.let { runCatching { it.shutdown() } }
        pickerTts = null
        val holder = arrayOfNulls<TextToSpeech>(1)
        val listener = TextToSpeech.OnInitListener { status ->
            val engine = holder[0] ?: return@OnInitListener
            try {
                if (status == TextToSpeech.SUCCESS) {
                    block(engine)
                } else {
                    toast("This speech engine did not start")
                }
            } finally {
                main.postDelayed({
                    runCatching { engine.shutdown() }
                    if (pickerTts === engine) pickerTts = null
                }, 20_000)
            }
        }
        val engine = if (engineName.isNullOrBlank()) {
            TextToSpeech(this, listener)
        } else {
            TextToSpeech(this, listener, engineName)
        }
        holder[0] = engine
        pickerTts = engine
    }

    /** Offline voices first, with the automatic choice at the top. */
    private fun chooseVoice() {
        withTts(Prefs.engine(this)) { engine ->
            val voices = Speech.chooseVoices(engine.voices.orEmpty(), Locale.getDefault())
            if (voices.isEmpty()) {
                toast("This engine has no voices for ${Locale.getDefault().displayLanguage}")
                return@withTts
            }
            val labels = ArrayList<String>(voices.size + 1)
            labels.add("Automatic — best voice on this phone")
            voices.forEach { labels.add(Speech.voiceLabel(it)) }
            val current = Prefs.voice(this)
            val selected = voices.indexOfFirst { it.name == current }
                .let { if (it < 0) 0 else it + 1 }
            MaterialAlertDialogBuilder(this)
                .setTitle("Call voice")
                .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, which ->
                    if (which == 0) {
                        Prefs.setVoice(this, null, null)
                    } else {
                        val voice = voices[which - 1]
                        Prefs.setVoice(this, voice.name, Speech.voiceLabel(voice))
                    }
                    updateVoiceLabels()
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun chooseEngine() {
        withTts(null) { engine ->
            val engines = engine.engines.orEmpty().sortedBy { it.name }
            val labels = ArrayList<String>(engines.size + 1)
            labels.add("System default")
            engines.forEach { labels.add("${appLabel(it.name)} (${it.name})") }
            val current = Prefs.engine(this)
            val selected = engines.indexOfFirst { it.name == current }
                .let { if (it < 0) 0 else it + 1 }
            MaterialAlertDialogBuilder(this)
                .setTitle("Speech engine")
                .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, which ->
                    Prefs.setEngine(this, if (which == 0) null else engines[which - 1].name)
                    // Voice names are specific to an engine, so start automatic again.
                    Prefs.setVoice(this, null, null)
                    updateVoiceLabels()
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun appLabel(pkg: String): String = runCatching {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    private fun openFullScreenSettings() {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:$packageName")
                    )
                )
                return
            } catch (_: Exception) {
            }
        }
        // Older versions allow full screen intents at install time.
        toast(
            if (Build.VERSION.SDK_INT >= 34) "Open Settings → Apps → Ntfy Phone → Full screen notifications"
            else "Full screen calls are allowed automatically on this Android version"
        )
    }

    private fun openAppNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        } catch (_: Exception) {
            toast("Open system settings → Apps → Ntfy Phone → Notifications")
        }
    }

    private fun updatePermissionButtons() {
        val notifGranted = NotificationManagerCompat.from(this).areNotificationsEnabled()
        findViewById<MaterialButton>(R.id.btnNotif).text =
            if (notifGranted) "Notifications · allowed" else "Notifications · tap to allow"

        val fsi = if (Build.VERSION.SDK_INT >= 34) {
            getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
        } else {
            true
        }
        fsiValue.text = if (fsi) {
            "Allowed — the call screen can appear over the lock screen."
        } else {
            "Not allowed yet. Tap Allow so calls open full screen on the lock screen."
        }
        findViewById<MaterialButton>(R.id.btnFsi).text = if (fsi) "Settings" else "Allow"

    }

    /** A plain-http server is a real risk, so it is called out next to the field. */
    private fun updateServerHint() {
        val raw = serverInput.text?.toString().orEmpty().trim()
        val plain = raw.startsWith("http://", ignoreCase = true)
        serverHint.visibility = if (plain) View.VISIBLE else View.GONE
        serverHint.text = if (plain) {
            "This server is not encrypted. Android only permits http:// to localhost, " +
                "127.0.0.1 or 10.0.2.2, so a LAN or remote server will not connect; use " +
                "https. Messages can be read on the network."
        } else {
            ""
        }
    }

    private fun updateRepeatLabels() {
        val count = Prefs.repeatCount(this)
        findViewById<MaterialButton>(R.id.btnRepeatCount).text = when (count) {
            1 -> "Once"
            2 -> "Twice"
            3 -> "3 times"
            else -> "Off"
        }
        val seconds = Prefs.ackTimeoutSec(this)
        findViewById<MaterialButton>(R.id.btnAckTimeout).text = when (seconds) {
            30 -> "30 seconds"
            120 -> "2 minutes"
            300 -> "5 minutes"
            else -> "1 minute"
        }
    }

    private fun chooseRepeatCount() {
        val labels = arrayOf("Off — never repeat", "Once", "Twice", "3 times (the maximum)")
        val counts = intArrayOf(0, 1, 2, 3)
        val selected = counts.indexOf(Prefs.repeatCount(this)).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("Repeat until acknowledged")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                Prefs.setRepeatCount(this, counts[which])
                // Apply the new ceiling to repeats that are already scheduled.
                Repeats.limitTo(this, counts[which])
                updateRepeatLabels()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseAckTimeout() {
        val labels = arrayOf("30 seconds", "1 minute", "2 minutes", "5 minutes")
        val seconds = intArrayOf(30, 60, 120, 300)
        val selected = seconds.indexOf(Prefs.ackTimeoutSec(this)).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("Wait before repeating")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                Prefs.setAckTimeoutSec(this, seconds[which])
                updateRepeatLabels()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun formatRate(value: Float): String = String.format(Locale.US, "%.2f×", value)

    private fun formatPitch(value: Float): String = String.format(Locale.US, "%.2f", value)

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
