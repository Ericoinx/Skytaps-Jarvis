package io.github.himanshujain112.skytaps.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.ui.platform.LocalUriHandler
import io.github.himanshujain112.skytaps.Provider
import io.github.himanshujain112.skytaps.OpenAiVoice
import android.os.Build
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.himanshujain112.skytaps.R

class Access(
    val service: Boolean, val microphone: Boolean,
    val enableService: () -> Unit, val enableMicrophone: () -> Unit
)

class Connection(
    val account: String?, val gemini: Boolean, val openAi: Boolean, val provider: Provider,
    val voice: OpenAiVoice, val setVoice: (OpenAiVoice) -> Unit,
    val images: Boolean, val shareImages: (Boolean) -> Unit,
    val select: (Provider) -> Unit, val key: (Provider, String) -> Unit, val busy: Boolean, val message: String?,
    val signIn: () -> Unit, val cancel: () -> Unit, val signOut: () -> Unit,
    val usage: () -> Unit
)

@Composable
fun Onboarding(access: Access, connection: Connection, finish: () -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    fun back() { connection.cancel(); page-- }
    BackHandler(page > 0) { back() }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth().height(80.dp), verticalAlignment = Alignment.CenterVertically) {
            if (page == 0) Brand() else {
                IconButton(onClick = ::back) { Glyph(R.drawable.ic_back, Ink, label = "Back") }
                Text("Setup", color = Ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${page + 1} of 3", color = Subtle, fontSize = 13.sp, modifier = Modifier.padding(end = 5.dp))
                repeat(3) { i ->
                    Box(Modifier.size(if (i == page) 23.dp else 8.dp, 7.dp)
                        .background(if (i <= page) Purple else Color(0xFFDADCEB), RoundedCornerShape(8.dp)))
                }
            }
        }
        key(page) {
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                when (page) {
                    0 -> {
                        Spacer(Modifier.height(12.dp))
                        WelcomeArt(Modifier.fillMaxWidth().heightIn(max = 316.dp).aspectRatio(1.23f))
                        Spacer(Modifier.height(34.dp))
                        Heading("Your phone,\nyour voice.")
                        Spacer(Modifier.height(14.dp))
                        Body("Tell Skytaps what you want to do. It can open apps, find buttons, scroll and type while you stay in control.")
                        Spacer(Modifier.height(24.dp))
                        Hint(R.drawable.ic_shield, "Nimbus pauses for sensitive actions. Tap the cloud to stop at any time.")
                    }
                    1 -> {
                        Spacer(Modifier.height(28.dp))
                        Heading("Allow access")
                        Spacer(Modifier.height(12.dp))
                        Body("Enable Accessibility to control your phone. You can skip the microphone and type instead.")
                        Spacer(Modifier.height(28.dp))
                        Permissions(access, details = true)
                        Spacer(Modifier.height(24.dp))
                        Hint(R.drawable.ic_shield, "You can turn off either permission in Android settings. Sharing screen images is optional and starts off.")
                    }
                    else -> {
                        Spacer(Modifier.height(34.dp))
                        Box(Modifier.size(74.dp).background(Violet, RoundedCornerShape(24.dp)), Alignment.Center) {
                            Glyph(R.drawable.ic_spark, Color.White, 38)
                        }
                        Spacer(Modifier.height(28.dp))
                        Heading("Ready to start")
                        Spacer(Modifier.height(12.dp))
                        Body("Use local commands, sign in with ChatGPT or connect an API key for live voice conversations.")
                        Spacer(Modifier.height(28.dp))
                        ConnectionCard(connection)
                        Spacer(Modifier.height(22.dp))
                        Hint(R.drawable.ic_cursor, "Local commands like “Go home” or “Open Clock” work without signing in.")
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
        Spacer(Modifier.height(12.dp))
        when (page) {
            0 -> Primary("Get started") { page++ }
            1 -> {
                Primary(if (access.service) "Continue" else "Enable Accessibility") {
                    if (access.service) page++ else access.enableService()
                }
                if (!access.service) TextButton(onClick = { page++ }, modifier = Modifier.fillMaxWidth()) {
                    Text("Set up later")
                }
            }
            else -> Primary(if (connection.provider == Provider.LOCAL) "Start with local controls" else "Start Skytaps",
                !connection.busy, click = finish)
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
fun Hint(icon: Int, label: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Glyph(icon, Purple, 20)
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 14.sp, lineHeight = 21.sp, color = Subtle)
    }
}

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = Color.White,
        border = BorderStroke(1.dp, Edge)) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), content = content)
    }
}

@Composable
fun Permissions(access: Access, details: Boolean = false) {
    Panel {
        PermissionRow(R.drawable.ic_access, "Accessibility", access.service, access.enableService,
            if (details) "Reads visible controls and performs actions like tapping and scrolling on your behalf." else null)
        HorizontalDivider(color = Edge)
        PermissionRow(R.drawable.ic_mic, "Microphone", access.microphone, access.enableMicrophone,
            if (details) "Android dictation may use the network. OpenAI and Gemini voice sessions stream audio to your selected provider." else null)
    }
}

@Composable
private fun PermissionRow(icon: Int, name: String, active: Boolean, open: () -> Unit, detail: String?) {
    Surface(onClick = open, color = Color.White, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(vertical = 15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.size(35.dp).clip(RoundedCornerShape(12.dp)).background(Lilac), Alignment.Center) {
                    Glyph(icon, size = 20)
                }
                Spacer(Modifier.width(11.dp))
                Text(name, Modifier.weight(1f), color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Status(active)
                Spacer(Modifier.width(6.dp))
                Glyph(R.drawable.ic_chevron, Subtle, 16)
            }
            if (detail != null) {
                Spacer(Modifier.height(10.dp))
                Text(detail, color = Subtle, fontSize = 14.sp, lineHeight = 20.sp)
                if (!active) Text("Allow $name", color = Purple, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 9.dp))
            }
        }
    }
}

@Composable
fun ConnectionCard(connection: Connection) {
    var tab by rememberSaveable(connection.provider) { mutableStateOf(connection.provider) }
    val handler = LocalUriHandler.current
    val key = remember(tab, connection.gemini, connection.openAi) { TextFieldState() }
    Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Provider.entries.forEach { item ->
            val selected = item == tab
            Surface(modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                color = if (selected) Purple else Color.White,
                enabled = !connection.busy,
                onClick = { tab = item }) {
                Box(Modifier.heightIn(min = 46.dp), Alignment.Center) {
                    Text(item.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = if (selected) Color.White else Ink)
                }
            }
        }
    }
    Panel {
        Spacer(Modifier.height(12.dp))
        val selected = tab == connection.provider
        Text(when (tab) {
            Provider.LOCAL -> "Local controls"
            Provider.GEMINI -> "Gemini Live"
            Provider.OPENAI -> "OpenAI API"
            Provider.CHATGPT -> if (selected) "Using ChatGPT plan" else "ChatGPT"
        }, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(9.dp))
        when (tab) {
            Provider.LOCAL -> Body("Open apps, tap named controls and scroll. Live speech runs on your phone using the English speech model.")
            Provider.CHATGPT -> {
                Body("Speech is recognized locally. Your plan covers eligible requests with the command and screen labels. For spoken replies, use the OpenAI tab.")
                if (connection.account != null) {
                    Text(connection.account, modifier = Modifier.padding(top = 10.dp), color = Ink)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = connection.usage) { Text("Manage usage") }
                        TextButton(onClick = connection.signOut, enabled = !connection.busy) { Text("Sign out") }
                    }
                } else if (!connection.busy) {
                    Spacer(Modifier.height(14.dp))
                    Primary("Continue with ChatGPT", icon = null, click = connection.signIn)
                }
            }
            Provider.OPENAI, Provider.GEMINI -> {
                val openAI = tab == Provider.OPENAI
                val configured = if (openAI) connection.openAi else connection.gemini
                if (openAI) {
                    OpenAiVoice.entries.forEach { choice ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = connection.voice == choice, enabled = !connection.busy,
                            onClick = { connection.setVoice(choice) }
                        ), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = connection.voice == choice, onClick = null, enabled = !connection.busy)
                            Spacer(Modifier.width(12.dp))
                            Text(choice.title, color = Ink, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                val company = if (openAI) "OpenAI" else "Google"
                Body("Talk with Nimbus and interrupt spoken replies. $company receives live audio and visible screen labels. API usage is billed separately.")
                if (openAI && connection.voice == OpenAiVoice.LIVE)
                    Text("GPT-Live uses a separate Responses model for phone actions. Both can incur charges.",
                        color = Subtle, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                if (selected && Build.VERSION.SDK_INT >= 30 && (!openAI || connection.voice == OpenAiVoice.REALTIME)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text("Share screen images", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Switch(connection.images, onCheckedChange = connection.shareImages)
                    }
                    Text("During live sessions only. Images can contain private information.",
                        color = Subtle, fontSize = 13.sp)
                }
                if (configured) {
                    TextButton(onClick = { connection.key(tab, "") }, enabled = !connection.busy) { Text("Remove API key") }
                } else {
                    TextButton(onClick = {
                        handler.openUri(if (openAI) "https://platform.openai.com/api-keys" else "https://aistudio.google.com/apikey")
                    }) { Text("Get an API key") }
                    OutlinedSecureTextField(key, enabled = !connection.busy,
                        label = { Text("Your API key") }, modifier = Modifier.fillMaxWidth(),
                        textObfuscationMode = TextObfuscationMode.Hidden, shape = RoundedCornerShape(14.dp))
                    Text("Encrypted on this device", color = Subtle, fontSize = 13.sp, modifier = Modifier.padding(vertical = 9.dp))
                    if (!connection.busy) Primary("Connect ${tab.title}", enabled = key.text.isNotBlank(), icon = null) {
                        connection.key(tab, key.text.toString())
                    }
                }
            }
        }
        if (connection.busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            TextButton(onClick = connection.cancel) { Text("Cancel") }
        } else if (tab == Provider.LOCAL || (tab == Provider.CHATGPT && connection.account != null) ||
            (tab == Provider.GEMINI && connection.gemini) || (tab == Provider.OPENAI && connection.openAi)) {
            Spacer(Modifier.height(10.dp))
            if (selected) Status(true)
            else Primary("Use ${tab.title}", icon = null) { connection.select(tab) }
        }
        connection.message?.let { Text(it, color = Bad, modifier = Modifier.padding(vertical = 8.dp)) }
        Spacer(Modifier.height(8.dp))
    }
}
