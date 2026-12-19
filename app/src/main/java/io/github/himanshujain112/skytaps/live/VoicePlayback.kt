package io.github.himanshujain112.skytaps.live

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import io.github.himanshujain112.skytaps.chat.UserNotice
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicInteger

/** A separate writer keeps tool calls responsive even when the platform audio buffer is full. */
internal class VoicePlayback(scope: CoroutineScope) {
    private val generation = AtomicInteger()
    private val queue = Channel<Pair<Int, ByteArray>>(96)
    private val queued = AtomicInteger()
    private val guard = Any()
    private var active: AudioTrack? = null

    init {
        scope.launch(Dispatchers.IO) {
            try {
                for ((epoch, pcm) in queue) {
                    queued.addAndGet(-pcm.size)
                    if (generation.get() != epoch) continue
                    val track = synchronized(guard) {
                        active ?: create().also { active = it }
                    }
                    var offset = 0
                    while (offset < pcm.size && isActive && epoch == generation.get()) {
                        val written = synchronized(guard) {
                            if (epoch != generation.get()) return@synchronized 0
                            if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                            track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                        }
                        if (written < 0) throw UserNotice("Audio output disconnected.")
                        if (written == 0) delay(10)
                        offset += written
                    }
                }
            } finally {
                synchronized(guard) {
                    active?.release()
                    active = null
                    queue.close()
                }
            }
        }
    }

    fun submit(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        if (bytes.size % 2 != 0 || queued.addAndGet(bytes.size) > 48_000 * 15 ||
            queue.trySend(generation.get() to bytes).isFailure)
            throw UserNotice("Voice playback fell behind. Start a new session.")
    }

    fun interrupt() {
        generation.incrementAndGet()
        synchronized(guard) {
            active?.apply {
                if (playState == AudioTrack.PLAYSTATE_PLAYING) pause()
                flush()
            }
        }
        while (true) {
            val (_, data) = queue.tryReceive().getOrNull() ?: break
            queued.addAndGet(-data.size)
        }
    }

    fun close() {
        interrupt()
        queue.close()
    }

    private fun create(): AudioTrack {
        val rate = 24_000
        val channel = AudioFormat.CHANNEL_OUT_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val min = AudioTrack.getMinBufferSize(rate, channel, encoding)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(channel)
                .setEncoding(encoding).build())
            .setBufferSizeInBytes(maxOf(min, 4800)).setTransferMode(AudioTrack.MODE_STREAM).build()
    }
}
