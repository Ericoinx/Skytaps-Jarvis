package io.github.himanshujain112.skytaps.live

import io.github.himanshujain112.skytaps.chat.UserNotice
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

internal class GeminiLive(private val apiKey: String) : RealtimeEngine {
    override suspend fun run(audio: Flow<ByteArray>, frames: Flow<String>, events: RealtimeEvents) =
        stream(client, audio, frames, events)

    internal suspend fun stream(
        factory: WebSocket.Factory,
        audio: Flow<ByteArray>,
        frames: Flow<String>,
        events: RealtimeEvents
    ) {
        currentCoroutineContext().ensureActive()
        if (apiKey.isBlank() || apiKey.any { it !in '!'..'~' }) throw UserNotice(KEY_ERROR)
        try {
            val request = Request.Builder().url(ENDPOINT).header("X-Goog-Api-Key", apiKey).build()
            val listener = Listener()
            val socket = factory.newWebSocket(request, listener)
            try {
                val first = withTimeoutOrNull(15_000) { listener.receive() }
                    ?: throw UserNotice("Gemini Live timed out. Try again.")
                if (first.optJSONObject("setupComplete") == null) throw UserNotice(CONNECTION_ERROR)
                coroutineScope {
                    events.ready()
                    ensureActive()
                    launch(Dispatchers.IO) {
                        audio.collect { bytes ->
                            ensureActive()
                            if (bytes.isEmpty()) return@collect
                            if (bytes.size > 32_000 || bytes.size % 2 != 0)
                                throw UserNotice("Invalid microphone audio.")
                            val data = Base64.getEncoder().encodeToString(bytes)
                            socket.write("""{"realtimeInput":{"audio":{"mimeType":"audio/pcm;rate=16000","data":"$data"}}}""")
                        }
                        socket.write("""{"realtimeInput":{"audioStreamEnd":true}}""")
                    }
                    launch(Dispatchers.IO) {
                        var lastFrame: Long? = null
                        frames.collect { jpeg ->
                            ensureActive()
                            val now = System.nanoTime()
                            if (lastFrame?.let { now - it < 1_000_000_000L } == true) return@collect
                            // Prefer fresh audio over a stale or oversized screenshot.
                            if (jpeg.isBlank() || jpeg.length > MAX_FRAME || socket.queueSize() > 64 * 1024)
                                return@collect
                            val image = JSONObject().put("mimeType", "image/jpeg").put("data", jpeg)
                            socket.write(JSONObject().put("realtimeInput", JSONObject().put("video", image)).toString())
                            lastFrame = now
                        }
                    }
                    val session = Session(this, socket, events)
                    while (isActive) session.accept(listener.receive())
                }
            } finally {
                listener.messages.cancel()
                socket.cancel()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UserNotice) {
            throw e
        } catch (_: Exception) {
            throw UserNotice(CONNECTION_ERROR)
        }
    }

    /** State and callbacks stay on the caller's dispatcher, including while a tool awaits approval. */
    private class Session(
        val scope: CoroutineScope,
        val socket: WebSocket,
        val events: RealtimeEvents
    ) {
        private var input = ""
        private var output = ""
        private var finish: Job? = null
        private val phoneLock = Mutex()
        private val calls = linkedMapOf<String, Job>()

        fun accept(message: JSONObject) {
            scope.ensureActive()
            message.optJSONObject("toolCallCancellation")?.optJSONArray("ids")?.let { ids ->
                // Cancel waiters before unlocking the running action on Main.immediate.
                val cancelled = (0 until ids.length()).mapTo(mutableSetOf()) { ids.getString(it) }
                calls.keys.reversed().filter { it in cancelled }.forEach { calls[it]?.cancel() }
            }
            if (message.optJSONObject("voiceActivity")?.optString("type") == "ACTIVITY_END") finishInput()
            message.optJSONObject("serverContent")?.let { content ->
                val interrupted = content.optBoolean("interrupted")
                if (interrupted) {
                    output = ""
                    events.interrupt()
                }
                content.optJSONObject("interimInputTranscription")?.let {
                    events.heard((input + it.optString("text")).takeLast(MAX_TEXT), false)
                }
                content.optJSONObject("inputTranscription")?.let {
                    input = (input + it.optString("text")).takeLast(MAX_TEXT)
                    if (it.optBoolean("finished")) finishInput()
                    else if (input.isNotBlank()) {
                        events.heard(input, false)
                        // Transcription can arrive after VAD or without an explicit end signal.
                        // Don't wait for the model to finish speaking to recognize a stop command.
                        finish?.cancel()
                        finish = scope.launch {
                            delay(650)
                            finish = null
                            finishInput()
                        }
                    }
                }
                if (!interrupted) {
                    if (content.has("modelTurn") || content.has("outputTranscription") ||
                        content.optBoolean("turnComplete") || content.optBoolean("generationComplete") ||
                        content.optBoolean("waitingForInput")) finishInput()
                    scope.ensureActive()
                    content.optJSONObject("outputTranscription")?.let {
                        output = (output + it.optString("text")).takeLast(MAX_TEXT)
                        if (output.isNotBlank()) events.reply(output)
                    }
                    content.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                        for (i in 0 until parts.length()) {
                            val part = parts.getJSONObject(i)
                            if (part.optBoolean("thought")) continue
                            val blob = part.optJSONObject("inlineData") ?: continue
                            val type = blob.optString("mimeType").replace(" ", "")
                            if (type != "audio/pcm;rate=24000" && type != "audio/pcm") continue
                            val pcm = Base64.getDecoder().decode(blob.getString("data"))
                            if (pcm.size % 2 != 0) throw UserNotice(CONNECTION_ERROR)
                            if (pcm.isNotEmpty()) events.playback(pcm)
                        }
                    }
                }
                if (content.optBoolean("turnComplete")) output = ""
            }
            message.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { functions ->
                finishInput()
                scope.ensureActive()
                for (i in 0 until functions.length()) enqueue(functions.getJSONObject(i))
            }
        }

        private fun finishInput() {
            finish?.cancel()
            finish = null
            val text = input
            input = ""
            if (text.isNotBlank()) events.heard(text, true)
        }

        private fun enqueue(call: JSONObject) {
            // Only dedicated, complete toolCall messages can act on the phone.
            if (call.has("partialArgs") || call.optBoolean("willContinue")) return
            val id = call.getString("id")
            val name = call.getString("name")
            if (id.isBlank() || id in calls) return
            // Retain a bounded history to suppress duplicate delivery of completed calls.
            if (calls.size >= 128) calls.entries.firstOrNull { it.value.isCompleted }?.let { calls.remove(it.key) }
            if (calls.values.count { !it.isCompleted } >= 8) throw UserNotice("Too many pending Gemini actions.")
            calls[id] = scope.launch {
                phoneLock.withLock {
                    ensureActive()
                    val args = call.optJSONObject("args")
                    val response = JSONObject()
                    if (name != PhoneTool.NAME || args == null) {
                        response.put("error", "Invalid phone call.")
                    } else {
                        try {
                            response.put("result", events.phone(args))
                        } catch (_: Exception) {
                            ensureActive()
                            response.put("error", "Phone action failed.")
                        }
                    }
                    ensureActive()
                    val result = JSONObject().put("id", id).put("name", name).put("response", response)
                    val tool = JSONObject().put("functionResponses", JSONArray().put(result))
                    socket.write(JSONObject().put("toolResponse", tool).toString())
                }
            }
        }
    }

    private class Listener : WebSocketListener() {
        val messages = Channel<JSONObject>(32)
        @Volatile private var failure: UserNotice? = null

        suspend fun receive(): JSONObject = messages.receive().also {
            // Never run queued actions from a disconnected session.
            failure?.let { throw it }
        }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (!webSocket.send(setup)) fail()
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (bytes.size > MAX_MESSAGE) fail() else onMessage(webSocket, bytes.utf8())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.length > MAX_MESSAGE) return fail()
            val message = try {
                JSONObject(text)
            } catch (_: JSONException) {
                return fail()
            }
            when {
                message.has("error") -> fail(message.optJSONObject("error")?.optInt("code"))
                messages.trySend(message).isFailure -> fail()
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = fail()
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = fail()
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = fail(response?.code)

        private fun fail(code: Int? = null) {
            if (failure != null) return
            val notice = UserNotice(when (code) {
                401, 403 -> KEY_ERROR
                429 -> "Gemini Live limit reached. Try again later."
                else -> CONNECTION_ERROR
            })
            failure = notice
            messages.close(notice)
        }
    }

    private companion object {
        const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        const val KEY_ERROR = "Check your Gemini API key and access to Gemini Live."
        const val CONNECTION_ERROR = "Gemini Live disconnected. Try again."
        const val MAX_FRAME = 768 * 1024
        const val MAX_MESSAGE = 256 * 1024
        const val MAX_TEXT = 16_384
        val client = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
        val setup = JSONObject().put("setup", JSONObject().apply {
            put("model", "models/gemini-live-1")
            put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")))
            put("inputAudioTranscription", JSONObject())
            put("outputAudioTranscription", JSONObject())
            val instructions = JSONObject().put("text", PhoneTool.instructions)
            put("systemInstruction", JSONObject().put("parts", JSONArray().put(instructions)))
            val phone = JSONObject().put("name", PhoneTool.NAME).put("description", PhoneTool.description)
                .put("parametersJsonSchema", PhoneTool.schema()).put("behavior", "NON_BLOCKING")
            put("tools", JSONArray().put(JSONObject().put("functionDeclarations", JSONArray().put(phone))))
        }).toString()

        fun WebSocket.write(frame: String) {
            if (queueSize() + frame.length > 1024 * 1024 || !send(frame))
                throw UserNotice("Gemini Live couldn't keep up. Check your connection and try again.")
        }
    }
}
