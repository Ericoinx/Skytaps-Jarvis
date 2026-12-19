package io.github.himanshujain112.skytaps

import android.content.Context
import androidx.core.content.edit
import io.github.himanshujain112.skytaps.chat.UserNotice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

enum class Provider(val title: String) {
    LOCAL("Local"), CHATGPT("ChatGPT"), OPENAI("OpenAI"), GEMINI("Gemini");

    val liveCloud get() = this == OPENAI || this == GEMINI
}

enum class OpenAiVoice(val title: String, val model: String) {
    REALTIME("GPT Realtime", "gpt-realtime-2.1"), LIVE("GPT-Live 1.2", "gpt-live-1.2")
}

/** The user's explicit choice is the only provider a task is allowed to contact. */
class Planner(private val app: Skytaps) {
    private val preferences = app.getSharedPreferences("provider", Context.MODE_PRIVATE)
    private val selection = MutableStateFlow(
        Provider.entries.find { it.name == preferences.getString("provider", null) } ?: Provider.LOCAL
    )
    val selected = selection.asStateFlow()
    private val voice = MutableStateFlow(
        OpenAiVoice.entries.firstOrNull { it.name == preferences.getString("voice", null) } ?: OpenAiVoice.REALTIME
    )
    val openAiVoice = voice.asStateFlow()
    private val visuals = MutableStateFlow(allowedImages())
    val images = visuals.asStateFlow()

    private fun profileId() = if (selection.value == Provider.OPENAI) voice.value.model else selection.value.name
    private fun allowedImages() = preferences.getBoolean("images-${profileId()}", false) &&
        (selection.value == Provider.GEMINI || selection.value == Provider.OPENAI && voice.value == OpenAiVoice.REALTIME)

    fun shareImages(value: Boolean) {
        preferences.edit { putBoolean("images-${profileId()}", value) }
        visuals.value = allowedImages()
    }

    fun chooseVoice(value: OpenAiVoice) {
        preferences.edit { putString("voice", value.name) }
        voice.value = value
        visuals.value = allowedImages()
    }

    // A new provider or an expansion of the shared data needs a separate introduction.
    private fun consentKey() = "voice-consent-v2-${profileId()}-${visuals.value}"
    fun explained() = preferences.getBoolean(consentKey(), false)
    fun rememberExplanation() = preferences.edit { putBoolean(consentKey(), true) }

    fun select(value: Provider) {
        preferences.edit { putString("provider", value.name) }
        selection.value = value
        visuals.value = allowedImages()
    }

    suspend fun plan(provider: Provider, body: JSONObject): String {
        if (provider != selection.value) throw UserNotice("Provider changed. Try the command again.")
        return when (provider) {
            Provider.LOCAL -> throw UserNotice("Try “Open Clock”, “Scroll down” or “Tap” followed by a label. Connect a provider for other tasks.")
            Provider.CHATGPT -> app.chat.plan(body)
            Provider.OPENAI -> app.chat.planWithKey(body)
            Provider.GEMINI -> app.gemini.plan(body)
        }
    }
}
