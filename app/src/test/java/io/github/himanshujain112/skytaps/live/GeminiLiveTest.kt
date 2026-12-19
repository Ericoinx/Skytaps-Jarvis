package io.github.himanshujain112.skytaps.live

import io.github.himanshujain112.skytaps.chat.UserNotice
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class GeminiLiveTest {
    private val live = GeminiLive("test-key")
    private val socket = Socket()
    private val events = Events()

    @Test fun negotiatesSpeechAndPhoneBeforeOpeningMicrophoneAndScreen() = runBlocking {
        val pcm = flow {
            assertTrue(events.ready.isCompleted)
            emit(byteArrayOf(0, 1, -2, -1))
        }
        val frames = flow {
            assertTrue(events.ready.isCompleted)
            emit("/9j/")
            emit("too-soon")
        }
        val job = start(pcm, frames)
        withTimeout(5_000) {
            assertEquals("test-key", socket.request().header("X-Goog-Api-Key"))
            assertEquals("https://generativelanguage.googleapis.com/ws/" +
                "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent",
                socket.request().url.toString())
            val setup = socket.sent.receive().getJSONObject("setup")
            assertFalse(setup.toString().contains("test-key"))
            assertEquals("models/gemini-live-1", setup.getString("model"))
            assertEquals("AUDIO", setup.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
            assertTrue(setup.has("inputAudioTranscription") && setup.has("outputAudioTranscription"))
            assertEquals(PhoneTool.instructions, setup.getJSONObject("systemInstruction")
                .getJSONArray("parts").getJSONObject(0).getString("text"))
            val tool = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations").getJSONObject(0)
            assertEquals("phone", tool.getString("name"))
            assertTrue(tool.getJSONObject("parametersJsonSchema").has("properties"))
            assertEquals("NON_BLOCKING", tool.getString("behavior"))
            assertFalse(events.ready.isCompleted)
            socket.receive("""{"setupComplete":{}}""")
            val inputs = List(3) { socket.sent.receive().getJSONObject("realtimeInput") }
            val audio = inputs.single { it.has("audio") }.getJSONObject("audio")
            assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
            assertEquals("AAH+/w==", audio.getString("data"))
            val video = inputs.single { it.has("video") }.getJSONObject("video")
            assertEquals("image/jpeg", video.getString("mimeType"))
            assertEquals("/9j/", video.getString("data"))
            assertTrue(inputs.last { !it.has("video") }.getBoolean("audioStreamEnd"))
            job.cancelAndJoin()
            assertTrue(socket.sent.tryReceive().isFailure)
            assertTrue(socket.cancelled)
        }
    }

    @Test fun accumulatesUtterancesAndClearsPlaybackOnBargeIn() = session {
        socket.content("""{"interimInputTranscription":{"text":"op"}}""")
        socket.content("""{"inputTranscription":{"text":"open"}}""")
        socket.content("""{"inputTranscription":{"text":" maps"}}""")
        socket.receive("""{"voiceActivity":{"type":"ACTIVITY_END"}}""")
        assertEquals("op" to false, events.heard.receive())
        assertEquals("open" to false, events.heard.receive())
        assertEquals("open maps" to false, events.heard.receive())
        assertEquals("open maps" to true, events.heard.receive())
        socket.listener.onMessage(socket, """{"serverContent":{"outputTranscription":{"text":"Here"},
            "modelTurn":{"parts":[{"thought":true,"text":"hidden"},
            {"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AAH+/w=="}}]}}}""".encodeUtf8())
        assertEquals("Here", events.replies.receive())
        assertArrayEquals(byteArrayOf(0, 1, -2, -1), events.audio.receive())
        socket.content("""{"outputTranscription":{"text":" you go"}}""")
        assertEquals("Here you go", events.replies.receive())
        socket.content("""{"interrupted":true,"modelTurn":{"parts":[
            {"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AAAAAA=="}}]}}""")
        events.interrupt.await()
        assertTrue(events.audio.tryReceive().isFailure)
        socket.content("""{"turnComplete":true}""")
        socket.content("""{"inputTranscription":{"text":"again","finished":true}}""")
        assertEquals("again" to true, events.heard.receive())
        socket.content("""{"outputTranscription":{"text":"Okay"},"turnComplete":true}""")
        socket.content("""{"outputTranscription":{"text":"Done"}}""")
        assertEquals("Okay", events.replies.receive())
        assertEquals("Done", events.replies.receive())
    }

    @Test fun handlesStopAndCancelsRunningAndQueuedCallsDuringApproval() = session {
        val cancelled = CompletableDeferred<Unit>()
        events.action = { args ->
            if (args.getString("action") == "first") {
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
            "done"
        }
        socket.receive("""{"toolCall":{"functionCalls":[
            {"id":"a","name":"phone","args":{"action":"first"}},
            {"id":"b","name":"phone","args":{"action":"second"}},
            {"id":"c","name":"phone","args":{"action":"third"}}]}}""")
        assertEquals("first", events.actions.receive())
        socket.content("""{"inputTranscription":{"text":"stop"}}""")
        assertEquals("stop" to false, events.heard.receive())
        assertEquals("stop" to true, events.heard.receive())
        assertTrue(events.actions.tryReceive().isFailure)
        socket.receive("""{"toolCallCancellation":{"ids":["b","a"]}}""")
        cancelled.await()
        assertEquals("third", events.actions.receive())
        val response = socket.result()
        assertEquals("c", response.getString("id"))
        assertEquals("phone", response.getString("name"))
        assertEquals("done", response.getJSONObject("response").getString("result"))
    }

    @Test fun executesOnlyCompleteDedicatedCallsOnce() = session {
        socket.content("""{"modelTurn":{"parts":[{"functionCall":{"name":"phone","args":{"action":"inline"}}}]}}""")
        socket.receive("""{"toolCall":{"functionCalls":[
            {"id":"x","name":"phone","willContinue":true,"args":{"action":"unfinished"}},
            {"id":"x","name":"phone","partialArgs":[],"args":{"action":"partial"}},
            {"id":"x","name":"phone","args":{"action":"complete"}},
            {"id":"x","name":"phone","args":{"action":"duplicate"}},
            {"id":"y","name":"other","args":{"action":"unknown"}},
            {"id":"z","name":"phone"}]}}""")
        assertEquals("complete", events.actions.receive())
        assertEquals("x", socket.result().getString("id"))
        repeat(2) { assertTrue(socket.result().getJSONObject("response").has("error")) }
        assertTrue(events.actions.tryReceive().isFailure)
    }

    @Test fun cancellationDuringSetupDoesNotStartCapture() = runBlocking {
        val job = start(flow { fail() }, flow { fail() })
        job.cancelAndJoin()
        assertFalse(events.ready.isCompleted)
        assertTrue(socket.cancelled)
    }

    @Test fun sanitizesServerAndTransportFailures() {
        for (failSocket in listOf<(Socket) -> Unit>(
            { it.receive("""{"error":{"code":403,"message":"test-key"}}""") },
            { it.receive("bad message test-key") },
            { it.listener.onClosing(it, 1008, "test-key") },
            { it.listener.onFailure(it, IOException("test-key"), null) }
        )) {
            val fake = Socket()
            val error = assertThrows(UserNotice::class.java) {
                runBlocking {
                    launch { failSocket(fake) }
                    live.stream(fake, emptyFlow(), emptyFlow(), events)
                }
            }
            assertFalse(error.stackTraceToString().contains("test-key"))
            assertTrue(fake.cancelled)
        }
    }

    @Test fun rejectsBackloggedAudio() {
        socket.pending = 1024 * 1024L
        assertThrows(UserNotice::class.java) {
            runBlocking {
                launch { socket.receive("""{"setupComplete":{}}""") }
                withTimeout(5_000) { live.stream(socket, flowOf(ByteArray(3200)), emptyFlow(), events) }
            }
        }
        assertTrue(socket.cancelled)
    }

    private fun session(test: suspend () -> Unit) = runBlocking {
        withTimeout(5_000) {
            val job = start(flow { awaitCancellation() }, emptyFlow())
            socket.sent.receive()
            socket.receive("""{"setupComplete":{}}""")
            events.ready.await()
            test()
            job.cancelAndJoin()
        }
    }

    private fun CoroutineScope.start(audio: Flow<ByteArray>, frames: Flow<String>) =
        launch(start = CoroutineStart.UNDISPATCHED) { live.stream(socket, audio, frames, events) }

    private class Events : RealtimeEvents {
        private val caller = Thread.currentThread()
        val ready = CompletableDeferred<Unit>()
        val interrupt = CompletableDeferred<Unit>()
        val heard = Channel<Pair<String, Boolean>>(16)
        val replies = Channel<String>(16)
        val audio = Channel<ByteArray>(16)
        val actions = Channel<String>(16)
        var action: suspend (JSONObject) -> String = { "ok" }

        private fun checkThread() = assertSame(caller, Thread.currentThread())
        override fun ready() { checkThread(); assertTrue(ready.complete(Unit)) }
        override fun interrupt() { checkThread(); interrupt.complete(Unit) }
        override fun heard(text: String, final: Boolean) { checkThread(); heard.trySend(text to final) }
        override fun reply(text: String) { checkThread(); replies.trySend(text) }
        override fun playback(pcm: ByteArray) { checkThread(); audio.trySend(pcm) }
        override suspend fun phone(arguments: JSONObject): String {
            checkThread()
            actions.send(arguments.getString("action"))
            return action(arguments)
        }
    }

    private class Socket : WebSocket, WebSocket.Factory {
        lateinit var listener: WebSocketListener
        private lateinit var handshake: Request
        val sent = Channel<JSONObject>(16)
        var cancelled = false
        var pending = 0L

        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
            handshake = request
            this.listener = listener
            listener.onOpen(this, Response.Builder().request(request).code(101)
                .protocol(Protocol.HTTP_1_1).message("Switching Protocols").build())
            return this
        }

        fun receive(text: String) = listener.onMessage(this, text)
        fun content(json: String) = receive("""{"serverContent":$json}""")
        suspend fun result(): JSONObject = sent.receive().getJSONObject("toolResponse")
            .getJSONArray("functionResponses").getJSONObject(0)
        override fun request() = handshake
        override fun queueSize() = pending
        override fun send(text: String) = sent.trySend(JSONObject(text)).isSuccess
        override fun send(bytes: ByteString) = error("Unexpected binary frame")
        override fun close(code: Int, reason: String?) = true
        override fun cancel() { cancelled = true }
    }
}
