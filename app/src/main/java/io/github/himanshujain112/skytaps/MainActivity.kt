package io.github.himanshujain112.skytaps

import android.Manifest.permission.RECORD_AUDIO
import android.Manifest.permission.POST_NOTIFICATIONS
import android.os.Build
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.himanshujain112.skytaps.chat.ChatClient
import io.github.himanshujain112.skytaps.chat.UserNotice
import io.github.himanshujain112.skytaps.control.PhoneService
import io.github.himanshujain112.skytaps.gemini.GeminiClient
import io.github.himanshujain112.skytaps.live.ListeningService
import io.github.himanshujain112.skytaps.live.OfflineSpeech
import io.github.himanshujain112.skytaps.ui.*
import kotlinx.coroutines.*

class Skytaps : Application() {
    val chat by lazy { ChatClient(this) }
    val gemini by lazy { GeminiClient(this) }
    val planner by lazy { Planner(this) }
    val speech by lazy { OfflineSpeech(this) }
}

class AccountModel(application: Application) : AndroidViewModel(application) {
    val app = application as Skytaps
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private var login: Job? = null
    var progress by mutableStateOf<Int?>(null)
        private set

    fun download() {
        if (busy) return
        login = runRequest {
            progress = 0
            try { app.speech.download { progress = it } } finally { progress = null }
        }
    }

    fun select(provider: Provider) {
        if (busy) return
        message = null
        app.planner.select(provider)
    }

    fun key(value: String) {
        if (busy) return
        login = runRequest {
            if (value.isBlank()) {
                if (app.planner.selected.value == Provider.GEMINI) app.planner.select(Provider.LOCAL)
                app.gemini.forgetKey()
            } else {
                app.gemini.saveKey(value)
                app.planner.select(Provider.GEMINI)
            }
        }
    }

    fun signIn() {
        if (busy) return
        login = runRequest {
            app.chat.signIn()
            app.planner.select(Provider.CHATGPT)
        }
    }

    fun cancel() { login?.cancel() }

    fun signOut() {
        if (busy) return
        PhoneService.current.value?.dismiss()
        runRequest {
            if (app.planner.selected.value == Provider.CHATGPT) app.planner.select(Provider.LOCAL)
            app.chat.signOut()
        }
    }

    private fun runRequest(block: suspend () -> Unit) = viewModelScope.launch {
        busy = true
        message = null
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: UserNotice) {
            message = e.message
        } catch (_: Exception) {
            message = "Could not connect. Check your network and try again."
        } finally {
            busy = false
        }
    }
}

class MainActivity : ComponentActivity() {
    private val account by viewModels<AccountModel>()
    private val prefs by lazy { getSharedPreferences("setup", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SkyTheme {
                Box(Modifier.fillMaxSize().background(Mist).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 520.dp).fillMaxSize()) { App() }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        PhoneService.current.value?.dismiss()
    }

    private fun open(intent: Intent) {
        try { startActivity(intent) } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(this, "No app available for this action.", Toast.LENGTH_LONG).show()
        }
    }

    private fun hasMic() = checkSelfPermission(RECORD_AUDIO) == PERMISSION_GRANTED

    @Composable
    private fun App() {
        var ready by remember { mutableStateOf(prefs.getBoolean("complete", false)) }
        var mic by remember { mutableStateOf(hasMic()) }
        var disclosure by rememberSaveable { mutableStateOf(false) }
        val service by PhoneService.current.collectAsStateWithLifecycle()
        val email by account.app.chat.identity.collectAsStateWithLifecycle()
        val geminiReady by account.app.gemini.configured.collectAsStateWithLifecycle()
        val provider by account.app.planner.selected.collectAsStateWithLifecycle()
        val downloaded by account.app.speech.available.collectAsStateWithLifecycle()
        val live by ListeningService.active.collectAsStateWithLifecycle()
        var consent by rememberSaveable { mutableStateOf(false) }
        var opening by remember { mutableStateOf(false) }
        fun begin() {
            try {
                opening = true
                ListeningService.start(this)
            } catch (_: RuntimeException) {
                opening = false
                Toast.makeText(this, "Couldn't start the microphone. Check permissions.", Toast.LENGTH_LONG).show()
            }
        }
        val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { begin() }
        LaunchedEffect(live, opening) {
            if (opening && live) {
                opening = false
                moveTaskToBack(true)
            }
        }
        val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { mic = it }
        LifecycleResumeEffect(Unit) {
            mic = hasMic()
            onPauseOrDispose { }
        }
        val access = Access(service != null, mic, enableService = {
            if (service == null) disclosure = true else open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, enableMicrophone = {
            if (mic || (prefs.getBoolean("askedMic", false) && !shouldShowRequestPermissionRationale(RECORD_AUDIO))) {
                open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
            } else {
                prefs.edit { putBoolean("askedMic", true) }
                request.launch(RECORD_AUDIO)
            }
        })
        val connection = Connection(email, geminiReady, provider, account::select, account::key,
            account.busy, account.message, account::signIn, account::cancel, account::signOut) {
            open(Intent(Intent.ACTION_VIEW, "https://chatgpt.com/settings/usage".toUri()))
        }
        if (!ready) Onboarding(access, connection) {
            prefs.edit { putBoolean("complete", true) }
            ready = true
        } else Home(access, connection, startLive = { consent = true }, command = { voice ->
            open(CommandActivity.intent(this, voice, fromHome = true))
        }, showControls = {
            service?.showControls()
            moveTaskToBack(true)
        })

        if (consent) LiveConsent(
            provider, downloaded, account.progress, account.message, account::download,
            close = { account.cancel(); consent = false },
            begin = {
                consent = false
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED &&
                    !prefs.getBoolean("askedNotices", false)) {
                    prefs.edit { putBoolean("askedNotices", true) }
                    notifications.launch(POST_NOTIFICATIONS)
                } else begin()
            }
        )

        if (disclosure) AlertDialog(
            onDismissRequest = { disclosure = false },
            title = { Text("Allow phone control?") },
            text = { Text("Skytaps uses Android Accessibility to read text and controls in other apps, tap buttons, scroll and enter text for your tasks.\n\nIf you choose ChatGPT or Gemini, it can send your request, the app name and visible labels to OpenAI or Google. These may include private messages. Local mode uses no cloud planner.\n\nTo agree, continue and switch on Skytaps in Accessibility settings. You can turn it off there at any time.") },
            confirmButton = {
                TextButton(onClick = { disclosure = false; open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                    Text("Agree and continue")
                }
            },
            dismissButton = { TextButton(onClick = { disclosure = false }) { Text("Cancel") } }
        )
    }
}
