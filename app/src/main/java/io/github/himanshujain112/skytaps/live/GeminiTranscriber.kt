package io.github.himanshujain112.skytaps.live

import io.github.himanshujain112.skytaps.chat.UserNotice
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

internal class GeminiTranscriber(private val apiKey: String) {
    /**
     * Call from Main for UI callbacks. Both callbacks run serially in the caller's context.
     * After setup, IO collects mono 16 kHz PCM16 LE chunks of at most one second each.
     */
    suspend fun run(pcm: Flow<ByteArray>, onReady: () -> Unit, onTranscript: (String, Boolean) -> Unit) =
        stream(client, pcm, onReady, onTranscript)

    internal suspend fun stream(
        factory: WebSocket.Factory,
        pcm: Flow<ByteArray>,
        onReady: () -> Unit,
        onTranscript: (String, Boolean) -> Unit
    ) = coroutineScope {
        ensureActive()
        if (apiKey.isBlank() || apiKey.any { it !in '!'..'~' }) throw UserNotice(KEY_ERROR)
        val request = Request.Builder().url(ENDPOINT).header("X-Goog-Api-Key", apiKey).build()
        val listener = Listener()
        val socket = factory.newWebSocket(request, listener)
        try {
            val setup = withTimeoutOrNull(15_000) { listener.messages.receive() }
                ?: throw UserNotice("Gemini transcription timed out. Try again.")
            if (setup.optJSONObject("setupComplete") == null) throw UserNotice(CONNECTION_ERROR)
            onReady()
            ensureActive()
            launch(Dispatchers.IO) {
                pcm.collect { bytes ->
                    ensureActive()
                    if (bytes.isEmpty()) return@collect
                    if (bytes.size > MAX_PCM_BYTES || bytes.size % 2 != 0)
                        throw UserNotice("Invalid microphone audio.")
                    val data = Base64.getEncoder().encodeToString(bytes)
                    socket.write("""{"realtimeInput":{"audio":{"data":"$data","mimeType":"audio/pcm;rate=16000"}}}""")
                }
                socket.write("""{"realtimeInput":{"audioStreamEnd":true}}""")
                // A finite recording may still have a final transcript in flight.
                delay(3_000)
                listener.messages.close()
            }
            for (message in listener.messages) {
                ensureActive()
                val content = message.optJSONObject("serverContent") ?: continue
                // Transcribe Live's default VERBATIM mode finalizes individual segments.
                content.optJSONObject("interimInputTranscription")?.let {
                    onTranscript(it.optString("text"), false)
                }
                ensureActive()
                content.optJSONObject("inputTranscription")?.let {
                    onTranscript(it.optString("text"), true)
                }
            }
        } finally {
            listener.messages.cancel()
            socket.cancel()
        }
    }

    private fun WebSocket.write(frame: String) {
        if (queueSize() + frame.length > MAX_PENDING_BYTES || !send(frame))
            throw UserNotice("Gemini couldn't keep up with microphone audio. Try again.")
    }

    private class Listener : WebSocketListener() {
        val messages = Channel<JSONObject>(32)

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (!webSocket.send(SETUP)) fail()
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (bytes.size > MAX_MESSAGE_SIZE) fail() else onMessage(webSocket, bytes.utf8())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.length > MAX_MESSAGE_SIZE) return fail()
            val message = try {
                JSONObject(text)
            } catch (_: JSONException) {
                return fail()
            }
            when {
                message.has("error") -> fail(message.optJSONObject("error")?.optInt("code"))
                message.has("goAway") -> fail()
                messages.trySend(message).isFailure -> fail()
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = fail()
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = fail()
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = fail(response?.code)

        private fun fail(code: Int? = null) {
            // Never pass through server messages, close reasons or exceptions containing request details.
            val notice = when (code) {
                401, 403 -> KEY_ERROR
                429 -> "Gemini transcription limit reached. Try again later."
                else -> CONNECTION_ERROR
            }
            messages.close(UserNotice(notice))
        }
    }

    private companion object {
        const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        const val SETUP = """{"setup":{
            "model":"models/gemini-transcribe-live-1",
            "generationConfig":{"responseModalities":["TEXT"]},
            "inputAudioTranscription":{"languageCodes":[]}
        }}"""
        const val KEY_ERROR = "Check your Gemini API key and access to live transcription."
        const val CONNECTION_ERROR = "Gemini transcription disconnected. Try again."
        const val MAX_PCM_BYTES = 32_000 // One second of mono PCM16 at 16 kHz.
        const val MAX_PENDING_BYTES = 128 * 1024
        const val MAX_MESSAGE_SIZE = 64 * 1024
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }
}
