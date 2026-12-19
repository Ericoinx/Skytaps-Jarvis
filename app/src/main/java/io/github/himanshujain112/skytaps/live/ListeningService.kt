package io.github.himanshujain112.skytaps.live

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.himanshujain112.skytaps.Provider
import io.github.himanshujain112.skytaps.OpenAiVoice
import io.github.himanshujain112.skytaps.control.frames
import org.json.JSONObject
import io.github.himanshujain112.skytaps.R
import io.github.himanshujain112.skytaps.Skytaps
import io.github.himanshujain112.skytaps.chat.UserNotice
import io.github.himanshujain112.skytaps.control.PhoneService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Only a visible activity may initiate a session. Nothing resumes it automatically. */
class ListeningService : Service() {
    companion object {
        private const val CHANNEL = "listening"
        private const val STOP = "stop_listening"
        private var running: ListeningService? = null
        private val started = MutableStateFlow(false)
        val active = started.asStateFlow()

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, ListeningService::class.java))
        }

        fun stop() { running?.finishSession() }
    }

    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val turns = VoiceTurns()
    private var buffered = ""
    private var submit: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP) {
            finishSession()
            return START_NOT_STICKY
        }
        if (running != null) return START_NOT_STICKY
        val app = application as Skytaps
        val phone = PhoneService.current.value
        val provider = app.planner.selected.value
        val cloud = provider.liveCloud
        val images = app.planner.images.value && Build.VERSION.SDK_INT >= 30
        try {
            check(phone != null && getSystemService(PowerManager::class.java).isInteractive &&
                !getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Live listening", NotificationManager.IMPORTANCE_LOW)
            )
            val stop = PendingIntent.getService(this, 0, Intent(this, javaClass).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notice = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic).setContentTitle("Skytaps live listening")
                .setContentText(when {
                    images -> "Audio and screen images go to ${provider.title}"
                    cloud -> "Microphone audio goes to ${provider.title}"
                    else -> "Speech is recognized on this phone"
                })
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setOngoing(true)
                .addAction(R.drawable.ic_stop, "Stop listening", stop).build()
            ServiceCompat.startForeground(this, 31, notice,
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } catch (_: RuntimeException) {
            Toast.makeText(this, "Check microphone and Accessibility access, then try again.", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        running = this
        started.value = true
        phone.preparingLive()
        scope.launch {
            val ready = { phone.listening("") }
            val transcript = { text: String, final: Boolean -> hear(phone, text, final) }
            try {
                if (cloud) converse(app, phone, provider, images)
                else app.speech.run(microphone(), ready, transcript)
                finishSession("Listening ended.")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: UserNotice) {
                finishSession(e.message)
            } catch (_: LinkageError) {
                finishSession("Offline speech isn't supported on this device.")
            } catch (_: Exception) {
                finishSession("Live listening stopped. Check microphone access and try again.")
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun converse(app: Skytaps, service: PhoneService, provider: Provider, images: Boolean) =
        coroutineScope {
            val engine = when (provider) {
                Provider.GEMINI -> GeminiLive(app.gemini.apiKey())
                Provider.OPENAI -> when (app.planner.openAiVoice.value) {
                    OpenAiVoice.REALTIME -> OpenAiRealtime(app.chat.apiKey())
                    OpenAiVoice.LIVE -> GptLive(app.chat.apiKey())
                }
                else -> error("Expected a speech provider")
            }
            val playback = VoicePlayback(this)
            val events = object : RealtimeEvents {
                override fun ready() = service.listening("")
                override fun reply(text: String) = service.answer(text)
                override fun playback(pcm: ByteArray) = playback.submit(pcm)
                override fun interrupt() {
                    playback.interrupt()
                    service.interruptTools()
                }

                override fun heard(text: String, final: Boolean) {
                    when (turns.accept(text, final)) {
                        VoiceTurns.Event.End -> finishSession()
                        VoiceTurns.Event.Cancel -> {
                            playback.interrupt()
                            service.cancelAction()
                        }
                        VoiceTurns.Event.Ignore -> Unit
                        else -> service.spoken(text, final)
                    }
                }

                override suspend fun phone(arguments: JSONObject) = service.tool(arguments)
            }
            val rate = if (provider == Provider.GEMINI) SAMPLE_RATE else 24_000
            try {
                engine.run(microphone(rate, duplex = true), if (images) service.frames() else emptyFlow(), events)
            } finally {
                playback.close()
            }
        }

    private fun hear(phone: PhoneService, text: String, final: Boolean) {
        if (running !== this) return
        when (val event = turns.accept(text, final)) {
            VoiceTurns.Event.End -> finishSession()
            VoiceTurns.Event.Cancel -> {
                submit?.cancel()
                buffered = ""
                phone.cancelAction()
            }
            VoiceTurns.Event.Ignore -> Unit
            is VoiceTurns.Event.Preview -> {
                phone.listening(event.text)
                if (event.text.isNotBlank() && buffered.isNotEmpty()) schedule(phone, 1200)
            }
            is VoiceTurns.Event.Command -> {
                buffered = listOf(buffered, event.text).filter { it.isNotBlank() }.joinToString(" ")
                if (buffered.length > 600) {
                    submit?.cancel()
                    buffered = ""
                    phone.listening("Try a shorter command.")
                } else {
                    phone.listening(buffered)
                    schedule(phone, 380)
                }
            }
        }
    }

    private fun schedule(phone: PhoneService, wait: Long) {
        submit?.cancel()
        submit = scope.launch {
            delay(wait)
            val command = buffered
            buffered = ""
            if (command.isNotBlank() && running === this@ListeningService) phone.runCommand(command)
        }
    }

    private fun microphone(rate: Int = SAMPLE_RATE, duplex: Boolean = false): Flow<ByteArray> = flow {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            throw UserNotice("Allow microphone access in Skytaps.")
        val channel = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioRecord.getMinBufferSize(rate, channel, encoding)
        if (minimum <= 0) throw UserNotice("The microphone is unavailable.")
        val source = if (duplex) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val recorder = AudioRecord(source, rate, channel, encoding, maxOf(minimum * 2, rate))
        var echo: AcousticEchoCanceler? = null
        try {
            if (duplex && AcousticEchoCanceler.isAvailable()) {
                echo = runCatching { AcousticEchoCanceler.create(recorder.audioSessionId) }.getOrNull()
                try {
                    echo?.enabled = true
                } catch (_: RuntimeException) {
                    // Some vendor audio paths already have a fixed echo canceller.
                }
            }
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING)
                throw UserNotice("Couldn't start the microphone.")
            val data = ByteArray(rate * 2 * (if (duplex) 30 else 60) / 1000)
            while (currentCoroutineContext().isActive) {
                val n = recorder.read(data, 0, data.size)
                if (n <= 0) throw UserNotice("Microphone disconnected.")
                emit(data.copyOf(n))
            }
        } finally {
            try {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            } finally {
                echo?.release()
                recorder.release()
            }
        }
    }.flowOn(Dispatchers.IO).buffer(0)

    private fun finishSession(message: String? = null) {
        if (running === this) {
            running = null
            started.value = false
            scope.cancel()
            PhoneService.current.value?.liveEnded(message)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (running === this) finishSession()
        scope.cancel()
        super.onDestroy()
    }
}
