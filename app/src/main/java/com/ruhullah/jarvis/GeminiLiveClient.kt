package com.ruhullah.jarvis

import android.util.Log
import okhttp3.*
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.TimeUnit

/**
 * Gemini Live WebSocket transport.
 * The app reports ready only after Google's setupComplete acknowledgement.
 * HTTP/WebSocket/protocol errors are surfaced instead of waiting on an app timeout.
 */
class GeminiLiveClient(
    private val onStatus: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onReady: () -> Unit
) {
    companion object {
        private const val TAG = "JARVIS-Live"
        private const val MODEL = "models/gemini-3.8-live"
        private const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var connected = false

    fun connect(apiKey: String) {
        close()
        onStatus("Connecting to Gemini Live…")
        val request = Request.Builder()
            .url(ENDPOINT)
            .addHeader("x-goog-api-key", apiKey)
            .build()

        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket open; HTTP " + response.code)
                onStatus("Socket open · waiting for Gemini setup acknowledgement")
                val setup = JSONObject().put("setup", JSONObject()
                    .put("model", MODEL)
                    .put("generationConfig", JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO")))
                    .put("systemInstruction", JSONObject()
                        .put("parts", JSONArray().put(JSONObject().put("text",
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
                            Log.i(TAG, "setupComplete received; Live session ready")
                            onReady()
                        }
                        message.has("error") -> {
                            val error = message.optJSONObject("error")
                            val reason = error?.optString("message") ?: text.take(2000)
                            Log.e(TAG, "Gemini protocol error: " + reason)
                            onError(reason)
                        }
                        message.has("serverContent") -> Log.d(TAG, "serverContent event received")
                        message.has("toolCall") -> Log.i(TAG, "toolCall event received")
                        else -> Log.d(TAG, "Gemini event: " + text.take(500))
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "Could not parse Gemini message", error)
                    onError("Invalid Gemini response: " + error.message)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                connected = false
                Log.w(TAG, "Socket closing: " + code + " " + reason)
                onError("Gemini closed the connection (" + code + "): " + reason)
            }

            override fun onFailure(webSocket: WebSocket, error: Throwable, response: Response?) {
                connected = false
                val body = try { response?.body?.string()?.take(2000).orEmpty() } catch (_: Exception) { "" }
                val detail = "WebSocket failure" +
                    (response?.let { " HTTP " + it.code } ?: "") +
                    ": " + (error.message ?: "unknown error") + " " + body
                Log.e(TAG, detail, error)
                onError(detail)
            }
        })
    }

    fun sendText(text: String): Boolean {
        if (!connected) return false
        val message = JSONObject().put("clientContent", JSONObject()
            .put("turns", JSONArray().put(JSONObject()
                .put("role", "user")
                .put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("turnComplete", true))
        return socket?.send(message.toString()) == true
    }

    fun close() {
        connected = false
        socket?.close(1000, "Session ended")
        socket = null
    }
}
