package com.ruhullah.jarvis

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.provider.Settings
import android.net.Uri
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var apiKey: EditText
    private lateinit var connect: Button
    private lateinit var live: GeminiLiveClient
    private lateinit var audioManager: AudioManager
    private var previousAudioMode = AudioManager.MODE_NORMAL
    private var focusRequest: AudioFocusRequest? = null
    private var pendingKey: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        buildUi()
        live = GeminiLiveClient(
            onStatus = { value -> runOnUiThread { status.text = value } },
            onError = { value -> runOnUiThread {
                status.text = "Connection error: " + value
                connect.isEnabled = true
                connect.text = "Connect Gemini Live"
                releaseAudioRoute()
            } },
            onReady = { runOnUiThread {
                status.text = "Gemini Live connected · microphone active"
                connect.isEnabled = true
                connect.text = "Disconnect"
            } },
            executeTool = { name, args -> executeComputerAction(name, args) }
        )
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
                if (liveConnected()) {
                    live.close()
                    status.text = "Disconnected"
                    text = "Connect Gemini Live"
                    releaseAudioRoute()
                    return@setOnClickListener
                }
                val key = apiKey.text.toString().trim()
                if (key.isEmpty()) {
                    status.text = "Enter your Gemini API key"
                    return@setOnClickListener
                }
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    pendingKey = key
                    ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.RECORD_AUDIO), 41)
                    status.text = "Microphone permission is required"
                    return@setOnClickListener
                }
                hideKeyboard()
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
        val overlayButton = Button(this).apply {
            text = "Enable floating assistant"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivityForResult(
                        android.content.Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + packageName)), 42)
                } else {
                    startService(android.content.Intent(this@MainActivity,
                        com.ruhullah.jarvis.overlay.OrbOverlayService::class.java))
                    status.text = "Floating assistant enabled"
                }
            }
        }
        root.addView(overlayButton, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    private fun liveConnected(): Boolean = connect.text.toString() == "Disconnect"

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(apiKey.windowToken, 0)
    }

    private fun executeComputerAction(name: String, args: JSONObject): JSONObject {
        if (name != "computer_action") return JSONObject().put("ok", false).put("error", "Unknown tool")
        return when (args.optString("action")) {
            "get_device_info" -> JSONObject()
                .put("ok", true)
                .put("manufacturer", android.os.Build.MANUFACTURER)
                .put("model", android.os.Build.MODEL)
                .put("android_version", android.os.Build.VERSION.RELEASE)
                .put("sdk", android.os.Build.VERSION.SDK_INT)
            "get_battery_status" -> {
                val battery = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
                val percent = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
                JSONObject().put("ok", true).put("battery_percent", percent)
            }
            "open_url" -> {
                val raw = args.optString("url").trim()
                val uri = try { android.net.Uri.parse(raw) } catch (_: Exception) { null }
                if (uri == null || uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) {
                    JSONObject().put("ok", false).put("error", "Only valid http or https URLs can be opened")
                } else {
                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    JSONObject().put("ok", true).put("opened_url", uri.toString())
                }
            }
            "set_volume" -> {
                val requested = args.optInt("volume", -1).coerceIn(0, 100)
                val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val value = (max * requested / 100.0).toInt()
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
                JSONObject().put("ok", true).put("volume_percent", requested)
            }
            "open_app" -> {
                val requested = args.optString("app_name").trim()
                if (requested.isBlank()) JSONObject().put("ok", false).put("error", "app_name is required")
                else {
                    val pm = packageManager
                    val matches = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                    val match = matches.firstOrNull {
                        pm.getApplicationLabel(it).toString().equals(requested, ignoreCase = true) ||
                            it.packageName.equals(requested, ignoreCase = true)
                    }
                    val intent = match?.let { pm.getLaunchIntentForPackage(it.packageName) }
                    if (intent == null) JSONObject().put("ok", false).put("error", "App not found or cannot be launched: $requested")
                    else {
                        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(intent)
                        JSONObject().put("ok", true).put("opened", requested)
                    }
                }
            }
            else -> JSONObject().put("ok", false).put("error", "Unsupported action")
        }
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
                if (change <= AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) runOnUiThread {
                    status.text = "Audio focus interrupted"
                }
            }.build()
        focusRequest = request
        val result = audioManager.requestAudioFocus(request)
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) status.text = "Warning: audio focus not granted"
    }

    private fun releaseAudioRoute() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
        audioManager.mode = previousAudioMode
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 41) {
            val key = pendingKey
            pendingKey = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED && !key.isNullOrBlank()) {
                requestAudioRoute()
                connect.isEnabled = false
                status.text = "Opening Gemini Live session…"
                live.connect(key)
            } else {
                status.text = "Microphone permission denied"
                connect.isEnabled = true
            }
        }
    }

    override fun onDestroy() {
        live.close()
        releaseAudioRoute()
        super.onDestroy()
    }
}
