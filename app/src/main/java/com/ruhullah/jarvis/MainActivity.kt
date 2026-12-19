package com.ruhullah.jarvis

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var apiKey: EditText
    private lateinit var connect: Button
    private lateinit var live: GeminiLiveClient
    private lateinit var audioManager: AudioManager
    private var previousAudioMode = AudioManager.MODE_NORMAL
    private var focusRequest: AudioFocusRequest? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        buildUi()
        live = GeminiLiveClient(
            onStatus = { value -> runOnUiThread { status.text = value } },
            onError = { value -> runOnUiThread { status.text = "Connection error: " + value; connect.isEnabled = true; releaseAudioRoute() } },
            onReady = { runOnUiThread { status.text = "Gemini Live connected · microphone active"; connect.isEnabled = true } }
        )
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 41)
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 24, 28, 24)
            setBackgroundColor(android.graphics.Color.BLACK)
        }
        val title = TextView(this).apply {
            text = "J.A.R.V.I.S."
            textSize = 25f
            setTextColor(0xFFEAF8FF.toInt())
            gravity = Gravity.CENTER
        }
        val orb = TextView(this).apply {
            text = "◉"
            textSize = 150f
            setTextColor(0xFF26A8FF.toInt())
            gravity = Gravity.CENTER
            contentDescription = "JARVIS assistant orb"
        }
        status = TextView(this).apply {
            text = "Ready"
            textSize = 15f
            setTextColor(0xFF9CA3AF.toInt())
            gravity = Gravity.CENTER
        }
        apiKey = EditText(this).apply {
            hint = "Gemini API key"
            setHintTextColor(0xFF777777.toInt())
            setTextColor(-1)
            inputType = 0x00000081
            setSingleLine(true)
        }
        connect = Button(this).apply {
            text = "Connect Gemini Live"
            setOnClickListener {
                val key = apiKey.text.toString().trim()
                if (key.isEmpty()) {
                    status.text = "Enter your Gemini API key"
                    return@setOnClickListener
                }
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.RECORD_AUDIO), 41)
                    return@setOnClickListener
                }
                requestAudioRoute()
                isEnabled = false
                status.text = "Opening Gemini Live session…"
                live.connect(key)
            }
        }
        root.addView(title, LinearLayout.LayoutParams(-1, -2))
        root.addView(orb, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(apiKey, LinearLayout.LayoutParams(-1, -2))
        root.addView(connect, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    private fun requestAudioRoute() {
        previousAudioMode = audioManager.mode
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .setOnAudioFocusChangeListener { change ->
                if (change <= AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) status.text = "Audio focus interrupted"
            }.build()
        focusRequest = request
        val result = audioManager.requestAudioFocus(request)
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            status.text = "Warning: audio focus not granted"
        }
    }

    private fun releaseAudioRoute() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
        audioManager.mode = previousAudioMode
    }

    override fun onDestroy() {
        live.close()
        releaseAudioRoute()
        super.onDestroy()
    }
}
