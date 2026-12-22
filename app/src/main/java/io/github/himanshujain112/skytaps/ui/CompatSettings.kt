package io.github.himanshujain112.skytaps.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.himanshujain112.skytaps.Skytaps
import io.github.himanshujain112.skytaps.chat.UserNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Settings for the Custom (OpenAI-compatible) provider: base URL, API key and model ID, all entered by the
 * user. Nothing is preselected. Models can optionally be listed from the endpoint's /models.
 */
@Composable
fun CompatSettings(connection: Connection? = null) {
    val app = LocalContext.current.applicationContext as Skytaps
    val client = app.compat
    val savedBase by client.base.collectAsStateWithLifecycle()
    val savedModel by client.model.collectAsStateWithLifecycle()
    val ready by client.configured.collectAsStateWithLifecycle()
    val noThinking by client.disableThinking.collectAsStateWithLifecycle()
    var base by rememberSaveable(savedBase) { mutableStateOf(savedBase) }
    var model by rememberSaveable(savedModel) { mutableStateOf(savedModel) }
    val key = remember { TextFieldState() }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    val scope = rememberCoroutineScope()
    fun run(block: suspend () -> String) {
        if (busy) return
        busy = true
        status = null
        scope.launch {
            status = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: UserNotice) {
                e.message
            } catch (_: Exception) {
                "Couldn’t complete that. Check the values and try again."
            } finally {
                busy = false
            }
        }
    }

    Body("Use any OpenAI-compatible API. Requests, screen labels and screenshots go to the address you enter. API charges may apply.")
    OutlinedTextField(base, { base = it.take(300) }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
        label = { Text("Base URL (https://…/v1)") }, shape = RoundedCornerShape(14.dp), enabled = !busy)
    OutlinedSecureTextField(key, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        label = { Text(when {
            client.keySaved -> "API key (saved, enter to replace)"
            client.keyBuiltIn -> "API key (built-in, enter to replace)"
            else -> "Your API key"
        }) },
        textObfuscationMode = TextObfuscationMode.Hidden, shape = RoundedCornerShape(14.dp))
    OutlinedTextField(model, { model = it.take(160) }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true,
        label = { Text("Model ID") }, shape = RoundedCornerShape(14.dp), enabled = !busy)
    Text("Encrypted on this device", color = Subtle, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
    Row(Modifier.fillMaxWidth()) {
        TextButton(enabled = !busy && base.isNotBlank(), onClick = {
            run {
                models = app.compat.models(base, key.text.toString())
                if (models.isEmpty()) "No models listed. Enter the model ID yourself." else "${models.size} models found."
            }
        }) { Text("Find models") }
        TextButton(enabled = !busy && base.isNotBlank() && model.isNotBlank(), onClick = {
            run { app.compat.test(base, key.text.toString(), model) }
        }) { Text("Test connection") }
    }
    if (models.isNotEmpty()) {
        val query = model.trim().lowercase()
        val shown = models.filter { query.isEmpty() || query in it.lowercase() }.take(30)
        Panel {
            shown.forEach { id ->
                Text(id, color = Ink, fontSize = 14.sp, modifier = Modifier.fillMaxWidth()
                    .clickable { model = id; models = emptyList() }.padding(vertical = 10.dp))
            }
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
    status?.let { Text(it, color = if (it.startsWith("Connected") || it.endsWith("found.") || it == "Saved.") Subtle else Bad,
        modifier = Modifier.padding(vertical = 4.dp)) }
    val changed = base != savedBase || model != savedModel || key.text.isNotEmpty()
    if (changed || !ready) Primary("Save", enabled = !busy && base.isNotBlank() && model.isNotBlank() &&
        (client.keyAvailable || key.text.isNotBlank()), icon = null) {
        run {
            app.compat.save(base, key.text.toString(), model)
            key.edit { replace(0, length, "") }
            "Saved."
        }
    }
    if (client.keySaved) TextButton(onClick = { run { app.compat.forget(); "API key removed." } }, enabled = !busy) {
        Text("Remove API key")
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text("Faster replies from reasoning models", Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Switch(noThinking, onCheckedChange = client::setDisableThinking)
    }
    Text("Optional. Asks the model to skip its thinking step (chat_template_kwargs). Turned off automatically if the API rejects it.",
        color = Subtle, fontSize = 13.sp)
    if (connection != null) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("Share screen images", Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Switch(connection.images, onCheckedChange = connection.shareImages)
        }
        Text("Lets the model see the screen. Needs a model that accepts images. Images can contain private information.",
            color = Subtle, fontSize = 13.sp)
    }
}
