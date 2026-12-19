package io.github.himanshujain112.skytaps.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.himanshujain112.skytaps.Provider
import io.github.himanshujain112.skytaps.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Home(
    access: Access, connection: Connection, command: (Boolean) -> Unit,
    startLive: () -> Unit, showControls: () -> Unit
) {
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val diameter = (height - 657.dp).coerceIn(138.dp, 210.dp)
    var settings by rememberSaveable { mutableStateOf(false) }
    fun microphone(action: () -> Unit) {
        when {
            !access.service -> access.enableService()
            !access.microphone -> access.enableMicrophone()
            else -> action()
        }
    }
    if (settings) {
        ModalBottomSheet(
            onDismissRequest = { settings = false }, containerColor = Mist,
            sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Heading("Settings")
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { settings = false }) { Glyph(R.drawable.ic_close, Ink, label = "Close settings") }
                }
                Spacer(Modifier.height(18.dp))
                ConnectionCard(connection)
                Spacer(Modifier.height(18.dp))
                Permissions(access, details = true)
                Spacer(Modifier.height(24.dp))
                Hint(R.drawable.ic_shield, "Skytaps keeps no task history. Tap Nimbus for Stop, or use the notification.")
                Spacer(Modifier.height(28.dp))
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(70.dp), verticalAlignment = Alignment.CenterVertically) {
            Brand()
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { settings = true }, modifier = Modifier.background(Color.White, CircleShape)) {
                Glyph(R.drawable.ic_tune, Ink, label = "Settings")
            }
        }
        Spacer(Modifier.height(14.dp))
        Heading("How can I help?")
        Spacer(Modifier.height(6.dp))
        Text(if (access.service) "Tap Nimbus and say “Open Clock”" else "Enable Accessibility to control your phone.",
            fontSize = 16.sp, color = Subtle, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Box(Modifier.size(diameter).background(Color(0xFFF0EFFF), CircleShape)
            .clickable(onClickLabel = "Speak a single command") { microphone { command(true) } }, Alignment.Center) {
            Box(Modifier.fillMaxSize(.86f).background(Color(0xFFE3E1FF), CircleShape), Alignment.Center) {
                AndroidView(factory = { NimbusView(it) }, modifier = Modifier.fillMaxSize(.89f))
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 15.dp, bottom = 9.dp)
                .size(44.dp).background(Color.White, CircleShape).padding(3.dp)
                .background(Violet, CircleShape), Alignment.Center) {
                Glyph(R.drawable.ic_mic, Color.White, 21, "Speak a command")
            }
        }
        Spacer(Modifier.height(16.dp))
        Primary(if (!access.service) "Enable Accessibility" else if (connection.provider.liveCloud) "Start live conversation" else "Start live listening",
            icon = if (access.service) R.drawable.ic_mic else R.drawable.ic_access) { microphone(startLive) }
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(onClick = { if (access.service) command(false) else access.enableService() }) {
                Glyph(R.drawable.ic_keyboard, size = 21)
                Spacer(Modifier.width(7.dp))
                Text("Type instead", fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = if (access.service) showControls else access.enableService) {
                Glyph(R.drawable.ic_cursor, size = 20)
                Spacer(Modifier.width(7.dp))
                Text("Show Nimbus", fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(9.dp))
        Panel {
            Row(Modifier.fillMaxWidth().clickable { settings = true }.padding(vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Glyph(R.drawable.ic_spark, size = 19)
                Spacer(Modifier.width(10.dp))
                Text(when (connection.provider) {
                    Provider.LOCAL -> "Local controls"
                    Provider.CHATGPT -> "Using ChatGPT plan"
                    Provider.GEMINI -> "Gemini Live"
                    Provider.OPENAI -> connection.voice.title
                }, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("Change", color = Purple, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Glyph(R.drawable.ic_chevron, size = 16)
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("Permissions", Modifier.fillMaxWidth().padding(bottom = 11.dp),
            fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Permissions(access)
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
fun LiveConsent(
    connection: Connection, downloaded: Boolean, progress: Int?, error: String?,
    download: () -> Unit, close: () -> Unit, begin: () -> Unit
) {
    val provider = connection.provider
    val needsModel = !downloaded && !provider.liveCloud
    AlertDialog(
        onDismissRequest = close,
        icon = { AndroidView(factory = { NimbusView(it) }, modifier = Modifier.size(76.dp)) },
        title = { Text("Live listening", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(when (provider) {
                    Provider.LOCAL -> "Nimbus listens continuously in English and runs matching commands on this phone. Audio stays on your device."
                    Provider.CHATGPT -> "Speech is recognized in English on this phone. Connected tasks share the command and visible labels with OpenAI."
                    Provider.OPENAI -> "${connection.voice.title} streams microphone audio to OpenAI and speaks back. Phone actions use screen labels. API charges apply."
                    Provider.GEMINI -> "Gemini Live streams microphone audio to Google and speaks back. Phone actions use screen labels. API charges apply."
                })
                if (connection.images) Text("Live screen images will also be shared. They may include personal information. Turn this off in Settings.")
                Text("Nearby voices can start tasks. Routine actions run automatically. Tap Nimbus to review sensitive actions or stop. Say “stop listening” to end the session.")
                if (needsModel && progress == null) Text("Download the Vosk English model once (40 MB).")
                if (progress != null) {
                    LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("Downloading speech model · $progress%")
                }
                if (error != null && needsModel && progress == null) Text(error, color = Bad)
            }
        },
        confirmButton = {
            if (progress == null) Button(onClick = if (needsModel) download else begin) {
                Text(if (needsModel) "Download model" else "Start listening")
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } }
    )
}
