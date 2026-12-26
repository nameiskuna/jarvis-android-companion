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
import android.media.MediaPlayer
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.File

class MainActivity : Activity() {

private lateinit var status: TextView
private lateinit var result: TextView

private val SPEECH_REQUEST = 100
private val SERVER = "http://127.0.0.1:8765"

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

            val command = matches?.firstOrNull()

            if (!command.isNullOrBlank()) {
                result.text = "You: $command"
                sendToJarvis(command)
            } else {
                status.text = "No speech detected"
            }

        } else {
            status.text = "Listening cancelled"
        }
    }
}

private fun sendToJarvis(command: String) {

    status.text = "JARVIS is thinking..."

    Thread {
        try {
            val connection = URL("$SERVER/api/chat")
                .openConnection() as HttpURLConnection

            connection.requestMethod = "POST"
            connection.connectTimeout = 10000
            connection.readTimeout = 60000
            connection.doOutput = true
            connection.setRequestProperty(
                "Content-Type",
                "application/json"
            )

            val json = JSONObject()
            json.put("text", command)

            connection.outputStream.use {
                it.write(json.toString().toByteArray(Charsets.UTF_8))
            }

            val responseCode = connection.responseCode

            if (responseCode !in 200..299) {
                throw Exception("Server error: $responseCode")
            }

            val response = connection.inputStream.bufferedReader().use {
                it.readText()
            }

            connection.disconnect()

            val reply = JSONObject(response).optString("reply")

            if (reply.isBlank()) {
                throw Exception("JARVIS returned an empty response")
            }

            runOnUiThread {
                result.text = "JARVIS: $reply"
                status.text = "JARVIS is responding..."
            }

            speakReply(reply)

        } catch (e: Exception) {
            runOnUiThread {
                status.text = "Connection failed"
                result.text = "Please check that the Termux JARVIS server is running."
            }
        }
    }.start()
}

private fun speakReply(reply: String) {

    try {
        val connection = URL("$SERVER/api/speak")
            .openConnection() as HttpURLConnection

        connection.requestMethod = "POST"
        connection.connectTimeout = 10000
        connection.readTimeout = 90000
        connection.doOutput = true
        connection.setRequestProperty(
            "Content-Type",
            "application/json"
        )

        val json = JSONObject()
        json.put("text", reply)

        connection.outputStream.use {
            it.write(json.toString().toByteArray(Charsets.UTF_8))
        }

        val responseCode = connection.responseCode

        if (responseCode !in 200..299) {
            throw Exception("Voice server error: $responseCode")
        }

        val audioFile = File(cacheDir, "jarvis_reply.wav")

        connection.inputStream.use { input ->
            audioFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }

        connection.disconnect()

        runOnUiThread {
            try {
                val player = MediaPlayer()

                player.setDataSource(audioFile.absolutePath)

                player.setOnPreparedListener {
                    status.text = "JARVIS is speaking..."
                    it.start()
                }

                player.setOnCompletionListener {
                    it.release()
                    audioFile.delete()
                    status.text = "JARVIS is ready"
                }

                player.setOnErrorListener { mp, _, _ ->
                    mp.release()
                    audioFile.delete()
                    status.text = "Voice playback failed"
                    true
                }

                player.prepareAsync()

            } catch (e: Exception) {
                audioFile.delete()
                status.text = "Voice playback failed"
            }
        }

    } catch (e: Exception) {
        runOnUiThread {
            status.text = "Voice connection failed"
        }
    }
}

}