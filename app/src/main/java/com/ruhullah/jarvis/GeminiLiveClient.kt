package com.ruhullah.jarvis

import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.util.Base64
import android.util.Log
import okhttp3.*
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Gemini Live WebSocket transport with realtime PCM audio. */
class GeminiLiveClient(
    private val onStatus: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onReady: () -> Unit
) {
    companion object {
        private const val TAG = "JARVIS-Live"
        private const val MODEL = "models/gemini-3.8-live"
        private const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val INPUT_RATE = 16000
        private const val OUTPUT_RATE = 24000
        private const val FRAME_BYTES = 640
    }
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    private val running = AtomicBoolean(false)
    @Volatile private var socket: WebSocket? = null
    @Volatile private var connected = false
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var player: AudioTrack? = null
    @Volatile private var echoCanceler: AcousticEchoCanceler? = null

    fun connect(apiKey: String) {
        close()
        onStatus("Connecting to Gemini Live…")
        val request = Request.Builder().url(ENDPOINT).addHeader("x-goog-api-key", apiKey).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket open; HTTP " + response.code)
                onStatus("Socket open · configuring Gemini")
                val setup = JSONObject().put("setup", JSONObject()
                    .put("model", MODEL)
                    .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")))
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text",
                        "You are J.A.R.V.I.S., a capable and concise personal AI assistant. Your developer is Ruhullah Hussain. Address the user respectfully as Sir. Reply in the language the user speaks.")))))
                webSocket.send(setup.toString())
                Log.i(TAG, "Setup sent for " + MODEL)
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val message = JSONObject(text)
                    when {
                        message.has("setupComplete") -> {
                            connected = true
                            Log.i(TAG, "setupComplete received")
                            try {
                                startAudio()
                                onStatus("Gemini Live connected · microphone active")
                                onReady()
                            } catch (error: Exception) {
                                Log.e(TAG, "Audio initialization failed", error)
                                onError("Audio initialization failed: " + error.message)
                                close()
                            }
                        }
                        message.has("error") -> {
                            val error = message.optJSONObject("error")
                            val reason = error?.optString("message") ?: text.take(2000)
                            Log.e(TAG, "Gemini protocol error: " + reason)
                            onError(reason)
                            close()
                        }
                        message.has("serverContent") -> handleServerContent(message.getJSONObject("serverContent"))
                        message.has("toolCall") -> Log.i(TAG, "Gemini toolCall received")
                        else -> Log.d(TAG, "Gemini event: " + text.take(500))
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "Could not process Gemini message", error)
                    onError("Invalid Gemini response: " + error.message)
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                connected = false
                stopAudio()
                Log.w(TAG, "Socket closing: " + code + " " + reason)
                onError("Gemini closed the connection (" + code + "): " + reason)
            }
            override fun onFailure(webSocket: WebSocket, error: Throwable, response: Response?) {
                connected = false
                stopAudio()
                val body = try { response?.body?.string()?.take(2000).orEmpty() } catch (_: Exception) { "" }
                val detail = "WebSocket failure" + (response?.let { " HTTP " + it.code } ?: "") +
                    ": " + (error.message ?: "unknown error") + " " + body
                Log.e(TAG, detail, error)
                onError(detail)
            }
        })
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
        val output = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(OUTPUT_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(outputMin, OUTPUT_RATE / 5))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        recorder = input
        player = output
        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceler = AcousticEchoCanceler.create(input.audioSessionId)?.apply { enabled = true }
            Log.i(TAG, "Hardware echo cancellation active=" + (echoCanceler != null))
        } else Log.w(TAG, "Hardware echo cancellation unavailable")
        output.play()
        input.startRecording()
        Log.i(TAG, "Audio started: 16 kHz mono PCM16 in; 24 kHz mono PCM16 out")
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
            val frame = ByteArray(FRAME_BYTES)
            var first = true
            while (running.get() && connected) {
                val count = try { input.read(frame, 0, frame.size) } catch (error: Exception) { Log.e(TAG, "Mic read failed", error); -1 }
                if (count > 0) {
                    val bytes = if (count == frame.size) frame else frame.copyOf(count)
                    val audio = JSONObject().put("mimeType", "audio/pcm;rate=16000")
                        .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                    val payload = JSONObject().put("realtimeInput", JSONObject().put("audio", audio))
                    if (socket?.send(payload.toString()) != true) {
                        Log.e(TAG, "WebSocket rejected microphone frame")
                        break
                    }
                    if (first) { first = false; Log.i(TAG, "First microphone PCM frame sent: " + count + " bytes") }
                } else if (count < 0) {
                    Log.e(TAG, "AudioRecord read error code=" + count)
                    onError("Microphone read failed (code " + count + ")")
                    break
                }
            }
        }, "JARVIS-Microphone").start()
    }

    private fun handleServerContent(content: JSONObject) {
        if (content.optBoolean("interrupted", false)) {
            Log.i(TAG, "Gemini interrupted current turn; flushing output")
            try { player?.pause(); player?.flush(); player?.play() } catch (_: Exception) {}
        }
        val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts") ?: return
        for (i in 0 until parts.length()) {
            val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
            val mime = inline.optString("mimeType", "audio/pcm;rate=24000")
            val encoded = inline.optString("data")
            if (encoded.isBlank()) continue
            val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: OUTPUT_RATE
            if (rate != OUTPUT_RATE) {
                Log.e(TAG, "Unexpected audio sample rate " + rate)
                onError("Unsupported Gemini audio sample rate: " + rate)
                continue
            }
            val pcm = Base64.decode(encoded, Base64.DEFAULT)
            val written = player?.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING) ?: 0
            Log.d(TAG, "Gemini audio frame bytes=" + pcm.size + " played=" + written)
        }
        if (content.optBoolean("turnComplete", false)) Log.i(TAG, "Gemini turnComplete")
    }

    fun sendText(text: String): Boolean {
        if (!connected) return false
        val message = JSONObject().put("clientContent", JSONObject()
            .put("turns", JSONArray().put(JSONObject().put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("turnComplete", true))
        return socket?.send(message.toString()) == true
    }

    private fun stopAudio() {
        running.set(false)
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
        stopAudio()
        socket?.close(1000, "Session ended")
        socket = null
    }
}
