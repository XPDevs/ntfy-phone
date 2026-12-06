/*
 * Ntfy Phone — an XPDevs app.
 * Copyright (C) 2026 XPDevs (James Turner, United Kingdom) — xpdevs.github.io
 *
 * Ntfy Phone is free software: you can redistribute it and/or modify it under the
 * terms of the GNU General Public License v3.0. It comes with no warranty.
 */
package dev.ntfyphone

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/**
 * Who makes this app, what it is licensed under, and every open-source component
 * it ships with. Its own screen, reached from Settings → About & licences.
 */
class AboutActivity : AppCompatActivity() {

    /** One shipped component: what it is, its licence and who wrote it. */
    private data class Component(val name: String, val licence: String, val credit: String)

    private val components = listOf(
        Component("AndroidX Core 1.15.0", "Apache-2.0", "© The Android Open Source Project"),
        Component("AndroidX AppCompat 1.7.0", "Apache-2.0", "© The Android Open Source Project"),
        Component("AndroidX Activity 1.9.3", "Apache-2.0", "© The Android Open Source Project"),
        Component(
            "Material Components for Android 1.12.0",
            "Apache-2.0",
            "© Google LLC"
        ),
        Component("Kotlin Standard Library 2.0.21", "Apache-2.0", "© JetBrains s.r.o."),
        Component(
            "sherpa-onnx 1.13.8 (on-device speech)",
            "Apache-2.0",
            "© k2-fsa and sherpa-onnx contributors"
        ),
        Component(
            "ONNX Runtime (bundled with sherpa-onnx)",
            "MIT",
            "© Microsoft Corporation"
        ),
        Component(
            "eSpeak NG voice data",
            "GPL-3.0",
            "© eSpeak NG contributors"
        ),
        Component(
            "Piper voice en_US-kristin-medium",
            "public domain recordings",
            "LibriVox recordings, voice by Bryce Beattie · rhasspy/piper-voices (MIT)"
        ),
        Component(
            "Material Symbols icons",
            "Apache-2.0",
            "© Google LLC"
        ),
        Component(
            "ntfy (the message service this app talks to)",
            "Apache-2.0 / GPL-2.0",
            "© Philipp C. Heckel"
        )
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_about)
        Insets.apply(findViewById(R.id.root))

        findViewById<MaterialButton>(R.id.btnBack).setOnClickListener { finish() }

        val version = findViewById<TextView>(R.id.versionText)
        version.text = buildSummary()

        findViewById<MaterialButton>(R.id.btnXpdevs).setOnClickListener {
            open("https://xpdevs.github.io")
        }
        findViewById<MaterialButton>(R.id.btnLicence).setOnClickListener {
            open("https://www.gnu.org/licenses/gpl-3.0.html")
        }

        val list = findViewById<LinearLayout>(R.id.licenseList)
        components.forEach { component ->
            val row = layoutInflater.inflate(R.layout.row_license, list, false)
            row.findViewById<TextView>(R.id.licenseName).text = component.name
            // Non-breaking spaces keep every separator from starting a wrapped line.
            val credit = component.credit.replace(" · ", "\u00A0·\u00A0")
            row.findViewById<TextView>(R.id.licenseTerms).text =
                "${component.licence}\u00A0·\u00A0$credit"
            list.addView(row)
        }
        list.visibility = if (components.isEmpty()) View.GONE else View.VISIBLE
    }

    /** App name, version, build number and the Android release it is running on. */
    private fun buildSummary(): String {
        val info = runCatching { packageManager.getPackageInfo(packageName, 0) }.getOrNull()
        val name = info?.versionName ?: "?"
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            (info?.versionCode ?: 0).toLong()
        }
        return "Version $name · build $code\nAndroid ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    }

    private fun open(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
        }
    }
}
