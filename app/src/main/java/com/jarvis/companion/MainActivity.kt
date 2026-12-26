package com.jarvis.companion

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.TextView
import android.widget.Button
import android.widget.LinearLayout
import android.graphics.Color
import android.view.Gravity

class MainActivity : Activity() {

private lateinit var status: TextView
private lateinit var result: TextView

private val SPEECH_REQUEST = 100

override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val layout = LinearLayout(this)
    layout.orientation = LinearLayout.VERTICAL
    layout.gravity = Gravity.CENTER
    layout.setPadding(30, 30, 30, 30)
    layout.setBackgroundColor(Color.BLACK)

    val title = TextView(this)
    title.text = "J.A.R.V.I.S"
    title.textSize = 32f
    title.setTextColor(Color.CYAN)
    title.gravity = Gravity.CENTER

    status = TextView(this)
    status.text = "JARVIS is ready"
    status.textSize = 20f
    status.setTextColor(Color.GREEN)
    status.gravity = Gravity.CENTER

    result = TextView(this)
    result.text = "Your command will appear here"
    result.textSize = 18f
    result.setTextColor(Color.WHITE)
    result.gravity = Gravity.CENTER

    val button = Button(this)
    button.text = "ACTIVATE JARVIS"

    button.setOnClickListener {
        startListening()
    }

    layout.addView(title)
    layout.addView(status)
    layout.addView(result)
    layout.addView(button)

    setContentView(layout)
}

private fun startListening() {
    try {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)

        intent.putExtra(
            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
        )

        intent.putExtra(
            RecognizerIntent.EXTRA_PROMPT,
            "Hello Boss, how can I help you?"
        )

        intent.putExtra(
            RecognizerIntent.EXTRA_LANGUAGE,
            "en-IN"
        )

        status.text = "JARVIS is listening..."

        startActivityForResult(intent, SPEECH_REQUEST)

    } catch (e: Exception) {
        status.text = "Speech recognition unavailable"
    }
}

override fun onActivityResult(
    requestCode: Int,
    resultCode: Int,
    data: Intent?
) {
    super.onActivityResult(requestCode, resultCode, data)

    if (requestCode == SPEECH_REQUEST) {
        if (resultCode == RESULT_OK && data != null) {
            val matches = data.getStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS
            )

            result.text = matches?.firstOrNull() ?: "No speech detected"
            status.text = "Command received!"
        } else {
            status.text = "Listening cancelled"
        }
    }
}

}