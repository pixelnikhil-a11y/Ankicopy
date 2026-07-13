package com.example.ankicopy

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<TextView>(R.id.instructions).text = """
            One-time setup:
            1. Tap "Open Accessibility Settings", find AnkiCopy, turn it ON.
            2. Tap "Allow Display Over Other Apps" (needed only for the
               optional Select-button status overlay - skip if you don't
               care about that indicator).
            3. Pick your default AI app below.
            4. Done. No MacroDroid/Tasker/AutoInput needed - the service
               listens for your gamepad buttons directly.

            Default button mapping:
              A       - Copy card, switch app, paste, send
              B       - Controlled smooth scroll down
              X       - Cycle AI target (ChatGPT / Claude / Gemini)
              Y       - Open Anki + AI app split screen
              Start   - Close to home
              Select  - Toggle small status overlay

            Note on paste+send: this looks for the message input box and
            send button using common id/text patterns for each app. If an
            app updates its UI and the heuristics stop matching, you'll get
            a toast saying so, and the card stays on your clipboard so you
            can paste manually. Let this be a known limitation rather than
            a silent failure.
        """.trimIndent()

        findViewById<Button>(R.id.openSettingsBtn).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        findViewById<Button>(R.id.overlayPermBtn).setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }

        val spinner = findViewById<Spinner>(R.id.aiSpinner)
        val labels = AiTarget.values().map { it.label }
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        val current = Prefs.getTarget(this)
        spinner.setSelection(current.ordinal)
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                Prefs.setTarget(this@MainActivity, AiTarget.values()[position])
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }

        val suffixField = findViewById<EditText>(R.id.promptSuffixField)
        suffixField.setText(Prefs.getPromptSuffix(this))

        findViewById<Button>(R.id.saveSuffixBtn).setOnClickListener {
            Prefs.setPromptSuffix(this, suffixField.text.toString())
        }
    }
}
