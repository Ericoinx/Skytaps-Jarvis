package io.github.himanshujain112.skytaps.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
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
import io.github.himanshujain112.skytaps.Provider
import io.github.himanshujain112.skytaps.Skytaps
import io.github.himanshujain112.skytaps.SpeechLanguage
import io.github.himanshujain112.skytaps.VideoRate
import kotlinx.coroutines.launch

/** Voice language, captions, model overrides and on-device memory. */
@Composable
fun AssistantSettings() {
    val app = LocalContext.current.applicationContext as Skytaps
    val planner = app.planner
    val language by planner.speechLanguage.collectAsStateWithLifecycle()
    val captions by planner.captions.collectAsStateWithLifecycle()
    val provider by planner.selected.collectAsStateWithLifecycle()
    val liveModel by planner.liveModel.collectAsStateWithLifecycle()
    val visionModel by planner.visionModel.collectAsStateWithLifecycle()
    val memoryOn by app.memory.enabled.collectAsStateWithLifecycle()
    val facts by app.memory.count.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { app.memory.refresh() }

    Text("Voice", fontSize = 18.sp, fontWeight = FontWeight.Bold)
    Panel {
        Text("Speech language", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
        SpeechLanguage.entries.forEach { choice ->
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).selectable(
                selected = language == choice, onClick = { planner.chooseLanguage(choice) }
            ), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = language == choice, onClick = null)
                Spacer(Modifier.width(10.dp))
                Text(choice.title, color = Ink, fontSize = 15.sp)
            }
        }
        Text("Nimbus understands any language and replies in the language you speak.",
            color = Subtle, fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("Show captions", Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Switch(captions, onCheckedChange = planner::showCaptions)
        }
        Text("Off: replies are spoken and nothing is written on screen.", color = Subtle, fontSize = 13.sp)
        if (provider != Provider.LOCAL) {
            val video by planner.liveVideo.collectAsStateWithLifecycle()
            val fps by planner.videoFps.collectAsStateWithLifecycle()
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text("Live screen video", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                Switch(video, onCheckedChange = planner::setLiveVideo)
            }
            Text("With screen images on, Android asks for screen-share consent when a session starts. Frames are " +
                "captured on the phone and only changed frames are sent.", color = Subtle, fontSize = 13.sp)
            if (video) {
                Text("Capture rate · $fps fps", fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
                Slider(value = VideoRate.choices.indexOf(fps).coerceAtLeast(0).toFloat(),
                    onValueChange = { planner.setVideoFps(VideoRate.choices[it.toInt().coerceIn(0, VideoRate.choices.lastIndex)]) },
                    valueRange = 0f..VideoRate.choices.lastIndex.toFloat(), steps = VideoRate.choices.size - 2)
            }
        }
        if (provider == Provider.GEMINI) {
            var live by rememberSaveable(liveModel) { mutableStateOf(liveModel) }
            var vision by rememberSaveable(visionModel) { mutableStateOf(visionModel) }
            Text("Models (optional)", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
            OutlinedTextField(live, { live = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Live model, e.g. gemini-live-1") }, shape = RoundedCornerShape(14.dp))
            OutlinedTextField(vision, { vision = it }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true,
                label = { Text("Computer Use model override") }, shape = RoundedCornerShape(14.dp))
            if (live != liveModel || vision != visionModel)
                TextButton(onClick = { planner.setModels(live, vision) }) { Text("Save models") }
            Text("Leave blank for the defaults.", color = Subtle, fontSize = 13.sp)
        }
        Spacer(Modifier.height(8.dp))
    }

    Text("Memory", fontSize = 18.sp, fontWeight = FontWeight.Bold)
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text("Remember things between sessions", Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Switch(memoryOn, onCheckedChange = app.memory::setEnabled)
        }
        Text("Say “remember that…” or “یادت باشه…”. Saved only on this phone, encrypted, never backed up. " +
            "Say “forget everything” to erase it. $facts saved.", color = Subtle, fontSize = 13.sp)
        TextButton(onClick = { confirmClear = true }) { Text("Clear memory") }
        Spacer(Modifier.height(4.dp))
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear memory?") },
        text = { Text("Everything Nimbus remembers on this phone will be erased.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; scope.launch { app.memory.clear() } }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
    )
}
