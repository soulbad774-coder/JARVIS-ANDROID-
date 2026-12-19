package com.ruhullah.jarvis

import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Gemini Live WebSocket transport. PCM16 mono: 16 kHz input, 24 kHz output. */
class GeminiLiveClient(
    private val onStatus: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onReady: () -> Unit,
    private val executeTool: (String, JSONObject) -> JSONObject
) {
    companion object {
        private const val TAG = "JARVIS-Live"
        private const val MODEL = "models/gemini-3.8-live"
        private const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val INPUT_RATE = 16000
        private const val OUTPUT_RATE = 24000
        private const val FRAME_BYTES = 640 // 20 ms at 16 kHz, mono PCM16
        private const val SETUP_TIMEOUT_MS = 20000L
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val playbackQueue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var connected = false
    @Volatile private var setupReceived = false
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var player: AudioTrack? = null
    @Volatile private var echoCanceler: AcousticEchoCanceler? = null
    private fun sanitizeSecrets(value: String): String =
        value.replace(Regex("(?i)(key|access_token)=([^&\\s]+)"), "$1=[REDACTED]")
            .replace(Regex("(?i)(api[_-]?key|token)(\\s*[:=]\\s*)[\\w.\\-]+"), "$1$2[REDACTED]")

    private val setupTimeout = Runnable {
        if (!setupReceived && socket != null) {
            Log.e(TAG, "Gemini setupComplete not received within ${SETUP_TIMEOUT_MS}ms")
            onError("Gemini did not confirm session setup. Check API key, model access and network, then retry.")
            close()
        }
    }

    fun connect(apiKey: String) {
        close()
        if (apiKey.isBlank()) {
            onError("Gemini API key is empty")
            return
        }
        onStatus("Connecting to Gemini Live…")
        // Google documents API-key authentication on the WebSocket URL. Never log this URL.
        val url = ENDPOINT.toHttpUrl().newBuilder().addQueryParameter("key", apiKey).build()
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket handshake open; HTTP ${response.code}")
                onStatus("Socket open · configuring Gemini")
                mainHandler.postDelayed(setupTimeout, SETUP_TIMEOUT_MS)
                val function = JSONObject()
                    .put("name", "computer_action")
                    .put("description", "Perform a supported action on this Android device.")
                    .put("parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put("properties", JSONObject()
                            .put("action", JSONObject().put("type", "STRING")
                                .put("enum", JSONArray().put("open_app").put("get_device_info").put("get_battery_status").put("set_volume").put("open_url")))
                            .put("app_name", JSONObject().put("type", "STRING").put("description", "App name to launch when action is open_app"))
                            .put("volume", JSONObject().put("type", "INTEGER").put("description", "Media volume from 0 to 100"))\n                            .put("url", JSONObject().put("type", "STRING").put("description", "An http or https URL to open")))
                        .put("required", JSONArray().put("action")))
                val setup = JSONObject().put("setup", JSONObject()
                    .put("model", MODEL)
                    .put("generationConfig", JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                            .put("prebuiltVoiceConfig", JSONObject().put("voiceName", "Puck")))))
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text",
                        "You are J.A.R.V.I.S., a capable personal AI assistant developed by Ruhullah Hussain. Address the user as Sir. Reply in the same language the user speaks, including Hindi, Urdu and Hinglish. Be concise, accurate and honest. Use computer_action only for supported Android actions. Never claim an action succeeded unless its tool result confirms it."))))
                    .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", JSONArray().put(function)))))
                Log.i(TAG, "Sending documented Live setup for $MODEL")
                if (!webSocket.send(setup.toString())) fail("Could not send Gemini setup message")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val message = JSONObject(text)
                    when {
                        message.has("setupComplete") -> {
                            setupReceived = true
                            mainHandler.removeCallbacks(setupTimeout)
                            connected = true
                            Log.i(TAG, "Gemini setupComplete received")
                            try {
                                startAudio()
                                onStatus("Gemini Live connected · listening")
                                onReady()
                            } catch (error: Exception) {
                                Log.e(TAG, "Audio initialization failed", error)
                                fail("Audio initialization failed: ${error.message}")
                            }
                        }
                        message.has("error") -> {
                            val error = message.optJSONObject("error")
                            val reason = error?.optString("message")?.takeIf { it.isNotBlank() } ?: text.take(2000)
                            Log.e(TAG, "Gemini protocol error: $reason")
                            fail(reason)
                        }
                        message.has("serverContent") -> handleServerContent(message.getJSONObject("serverContent"))
                        message.has("toolCall") -> handleToolCall(message.getJSONObject("toolCall"))
                        else -> Log.d(TAG, "Gemini event: ${text.take(500)}")
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "Could not process Gemini message", error)
                    onError("Invalid Gemini response: ${error.message}")
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                connected = false
                Log.w(TAG, "Socket closing: $code $reason")
                onError("Gemini closed the connection ($code): $reason")
                stopAudio()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                connected = false
                Log.w(TAG, "Socket closed: $code $reason")
                stopAudio()
            }

            override fun onFailure(webSocket: WebSocket, error: Throwable, response: Response?) {
                connected = false
                mainHandler.removeCallbacks(setupTimeout)
                val body = try { response?.body?.string()?.take(2000).orEmpty() } catch (_: Exception) { "" }
                val detail = "WebSocket failure" + (response?.let { " HTTP ${it.code}" } ?: "") +
                    ": ${error.message ?: "unknown error"}" + if (body.isNotBlank()) " · $body" else ""
                val safeDetail = sanitizeSecrets(detail).take(2000)
                // Do not log the Throwable: OkHttp exception messages can contain the authenticated URL.
                Log.e(TAG, safeDetail)
                stopAudio()
                onError(safeDetail)
            }
        })
    }

    private fun handleToolCall(toolCall: JSONObject) {
        val calls = toolCall.optJSONArray("functionCalls") ?: JSONArray()
        val responses = JSONArray()
        for (i in 0 until calls.length()) {
            val call = calls.optJSONObject(i) ?: continue
            val name = call.optString("name")
            val id = call.optString("id")
            val args = call.optJSONObject("args") ?: JSONObject()
            val result = try {
                executeTool(name, args)
            } catch (error: Exception) {
                Log.e(TAG, "Tool failed: $name", error)
                JSONObject().put("error", error.message ?: "Tool failed")
            }
            responses.put(JSONObject().put("name", name).put("id", id).put("response", result))
        }
        val payload = JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses))
        if (socket?.send(payload.toString()) != true) Log.e(TAG, "Could not send toolResponse")
        else Log.i(TAG, "Sent ${responses.length()} computer_action tool response(s)")
    }

    private fun startAudio() {
        if (!running.compareAndSet(false, true)) return
        val inputMin = AudioRecord.getMinBufferSize(INPUT_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val outputMin = AudioTrack.getMinBufferSize(OUTPUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (inputMin <= 0 || outputMin <= 0) throw IllegalStateException("Device does not support required PCM audio format")
        val input = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(INPUT_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(inputMin, FRAME_BYTES * 4)).build()
        if (input.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("Microphone recorder could not initialize")
        val output = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(OUTPUT_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(outputMin, OUTPUT_RATE / 5))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        if (output.state != AudioTrack.STATE_INITIALIZED) throw IllegalStateException("Speaker output could not initialize")
        recorder = input
        player = output
        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceler = AcousticEchoCanceler.create(input.audioSessionId)?.apply { enabled = true }
            Log.i(TAG, "Hardware echo cancellation active=${echoCanceler?.enabled == true}")
        } else Log.w(TAG, "Hardware echo cancellation unavailable")
        output.play()
        input.startRecording()
        Log.i(TAG, "Audio started: 16 kHz mono PCM16 in; 24 kHz mono PCM16 out")
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
            while (running.get()) {
                val pcm = playbackQueue.poll(250, TimeUnit.MILLISECONDS) ?: continue
                val track = player ?: break
                var offset = 0
                while (offset < pcm.size && running.get()) {
                    val n = track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                    if (n <= 0) { Log.e(TAG, "AudioTrack write failed: $n"); break }
                    offset += n
                    if (offset == n) Log.i(TAG, "First Gemini PCM frame reached AudioTrack: $n bytes")
                }
            }
        }, "JARVIS-Speaker").start()
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
            val frame = ByteArray(FRAME_BYTES)
            var first = true
            while (running.get() && connected) {
                val count = try { input.read(frame, 0, frame.size) } catch (error: Exception) {
                    Log.e(TAG, "Mic read failed", error); -1
                }
                if (count > 0) {
                    val bytes = if (count == frame.size) frame else frame.copyOf(count)
                    val audio = JSONObject().put("mimeType", "audio/pcm;rate=16000")
                        .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                    val payload = JSONObject().put("realtimeInput", JSONObject().put("audio", audio))
                    if (socket?.send(payload.toString()) != true) {
                        Log.e(TAG, "WebSocket rejected microphone frame")
                        break
                    }
                    if (first) { first = false; Log.i(TAG, "First microphone PCM frame sent: $count bytes") }
                } else if (count < 0) {
                    Log.e(TAG, "AudioRecord read error code=$count")
                    onError("Microphone read failed (code $count)")
                    break
                }
            }
        }, "JARVIS-Microphone").start()
    }

    private fun handleServerContent(content: JSONObject) {
        if (content.optBoolean("interrupted", false)) {
            Log.i(TAG, "Gemini interrupted current turn; flushing queued audio")
            playbackQueue.clear()
            try { player?.pause(); player?.flush(); player?.play() } catch (_: Exception) {}
        }
        val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                val mime = inline.optString("mimeType", "audio/pcm;rate=24000")
                val encoded = inline.optString("data")
                if (encoded.isBlank()) continue
                val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: OUTPUT_RATE
                if (rate != OUTPUT_RATE) {
                    Log.e(TAG, "Unexpected audio sample rate $rate")
                    onError("Unsupported Gemini audio sample rate: $rate")
                    continue
                }
                val pcm = Base64.decode(encoded, Base64.DEFAULT)
                playbackQueue.offer(pcm)
                Log.i(TAG, "Received Gemini audio frame: ${pcm.size} bytes")
            }
        }
        content.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let {
            Log.d(TAG, "Gemini transcript: ${it.take(300)}")
        }
        if (content.optBoolean("turnComplete", false)) {
            Log.i(TAG, "Gemini turnComplete; returning to listening")
            onStatus("Gemini Live connected · listening")
        }
    }

    fun sendText(text: String): Boolean {
        if (!connected) return false
        val payload = JSONObject().put("realtimeInput", JSONObject().put("text", text))
        return socket?.send(payload.toString()) == true
    }

    private fun fail(reason: String) {
        connected = false
        onError(reason)
        close()
    }

    private fun stopAudio() {
        running.set(false)
        playbackQueue.clear()
        try { recorder?.stop() } catch (_: Exception) {}
        try { player?.pause(); player?.flush(); player?.stop() } catch (_: Exception) {}
        try { echoCanceler?.release() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        echoCanceler = null
        recorder = null
        player = null
    }

    fun close() {
        connected = false
        setupReceived = false
        mainHandler.removeCallbacks(setupTimeout)
        stopAudio()
        socket?.close(1000, "Session ended")
        socket = null
    }
}
