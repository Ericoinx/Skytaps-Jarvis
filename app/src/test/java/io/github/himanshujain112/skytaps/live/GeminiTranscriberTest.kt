package io.github.himanshujain112.skytaps.live

import io.github.himanshujain112.skytaps.chat.UserNotice
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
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

class GeminiTranscriberTest {
    private val transcriber = GeminiTranscriber("test-key")
    private val socket = FakeSocket()

    @Test fun waitsForSetupAndStreamsAcrossTurns() = runBlocking {
        val caller = Thread.currentThread()
        val events = mutableListOf<Pair<String, Boolean>>()
        val received = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<Unit>()
        val recording = CompletableDeferred<Unit>()
        val pcm = flow {
            check(ready.isCompleted)
            recording.complete(Unit)
            emit(byteArrayOf(0, 1, -2, -1))
            awaitCancellation()
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            transcriber.stream(socket, pcm, {
                assertSame(caller, Thread.currentThread())
                assertTrue(ready.complete(Unit))
            }) { text, final ->
                assertSame(caller, Thread.currentThread())
                events.add(text to final)
                if (events.size == 4) received.complete(Unit)
            }
        }
        withTimeout(5_000) {
            val request = socket.request()
            assertEquals("test-key", request.header("X-Goog-Api-Key"))
            assertEquals("https://generativelanguage.googleapis.com/ws/" +
                "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent", request.url.toString())
            val setup = socket.sent.receive().getJSONObject("setup")
            assertEquals("models/gemini-transcribe-live-1", setup.getString("model"))
            assertEquals("TEXT", setup.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
            assertEquals(0, setup.getJSONObject("inputAudioTranscription").getJSONArray("languageCodes").length())
            assertFalse(ready.isCompleted)
            assertFalse(recording.isCompleted)
            socket.receive("""{"setupComplete":{}}""")
            val audio = socket.sent.receive().getJSONObject("realtimeInput").getJSONObject("audio")
            assertEquals("AAH+/w==", audio.getString("data"))
            assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
            socket.receive("""{"serverContent":{"interimInputTranscription":{"text":"go"}}}""")
            socket.receive("""{"serverContent":{"inputTranscription":{"text":"go home"},"turnComplete":true}}""")
            socket.listener.onMessage(socket, """{"serverContent":{"interimInputTranscription":{"text":"tap"}}}""".encodeUtf8())
            socket.receive("""{"serverContent":{"inputTranscription":{"text":"tap send"}}}""")
            received.await()
            assertEquals(listOf("go" to false, "go home" to true, "tap" to false, "tap send" to true), events)
            assertTrue(job.isActive)
            job.cancelAndJoin()
            assertTrue(socket.cancelled)
        }
    }

    @Test fun cancellationDuringSetupNeverStartsRecording() = runBlocking {
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            transcriber.stream(socket, flow<ByteArray> { fail() }, { fail() }) { _, _ -> fail() }
        }
        job.cancelAndJoin()
        assertTrue(socket.cancelled)
    }

    @Test fun acceptsAFinalTranscriptAfterAudioStreamEnd() = runBlocking {
        val result = CompletableDeferred<Pair<String, Boolean>>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            transcriber.stream(socket, flowOf(ByteArray(3200)), {}) { text, final ->
                result.complete(text to final)
            }
        }
        withTimeout(5_000) {
            socket.receive("""{"setupComplete":{}}""")
            assertTrue(socket.sent.receive().has("setup"))
            assertTrue(socket.sent.receive().getJSONObject("realtimeInput").has("audio"))
            assertTrue(socket.sent.receive().getJSONObject("realtimeInput").getBoolean("audioStreamEnd"))
            socket.receive("""{"serverContent":{"inputTranscription":{"text":"done"}}}""")
            assertEquals("done" to true, result.await())
            job.cancelAndJoin()
            assertTrue(socket.cancelled)
        }
    }

    @Test fun sanitizesSetupFailuresAndDisposesSocket() {
        for (failure in listOf<(FakeSocket) -> Unit>(
            { it.receive("""{"error":{"code":403,"message":"test-key"}}""") },
            { it.receive("broken test-key") },
            { it.listener.onClosing(it, 1008, "test-key") },
            { it.listener.onFailure(it, IOException("test-key"), null) }
        )) {
            val fake = FakeSocket()
            val error = assertThrows(UserNotice::class.java) {
                runBlocking {
                    launch { failure(fake) }
                    transcriber.stream(fake, emptyFlow(), { fail() }) { _, _ -> fail() }
                }
            }
            assertFalse(error.stackTraceToString().contains("test-key"))
            assertTrue(fake.cancelled)
        }
    }

    @Test fun stopsCaptureOnDisconnect() {
        val stopped = CompletableDeferred<Unit>()
        assertThrows(UserNotice::class.java) {
            runBlocking {
                launch { socket.receive("""{"setupComplete":{}}""") }
                val pcm = flow<ByteArray> {
                    try {
                        socket.listener.onFailure(socket, IOException(), null)
                        awaitCancellation()
                    } finally {
                        stopped.complete(Unit)
                    }
                }
                withTimeout(5_000) { transcriber.stream(socket, pcm, {}) { _, _ -> fail() } }
            }
        }
        assertTrue(stopped.isCompleted)
        assertTrue(socket.cancelled)
    }

    @Test fun rejectsBackloggedAudio() {
        socket.pending = 128 * 1024L
        assertThrows(UserNotice::class.java) {
            runBlocking {
                launch { socket.receive("""{"setupComplete":{}}""") }
                transcriber.stream(socket, flowOf(ByteArray(3200)), {}) { _, _ -> fail() }
            }
        }
        assertTrue(socket.cancelled)
    }

    private class FakeSocket : WebSocket, WebSocket.Factory {
        lateinit var listener: WebSocketListener
        private lateinit var handshake: Request
        val sent = Channel<JSONObject>(8)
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
        override fun request() = handshake
        override fun queueSize() = pending
        override fun send(text: String) = sent.trySend(JSONObject(text)).isSuccess
        override fun send(bytes: ByteString) = error("Unexpected binary frame")
        override fun close(code: Int, reason: String?) = true
        override fun cancel() { cancelled = true }
    }
}
