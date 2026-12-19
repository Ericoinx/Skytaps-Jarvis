package io.github.himanshujain112.skytaps

import android.content.Context
import androidx.core.content.edit
import io.github.himanshujain112.skytaps.chat.UserNotice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

enum class Provider(val title: String) {
    LOCAL("Local"), CHATGPT("ChatGPT"), GEMINI("Gemini")
}

/** The user's explicit choice is the only provider a task is allowed to contact. */
class Planner(private val app: Skytaps) {
    private val preferences = app.getSharedPreferences("provider", Context.MODE_PRIVATE)
    private val selection = MutableStateFlow(
        Provider.entries.find { it.name == preferences.getString("provider", null) } ?: Provider.LOCAL
    )
    val selected = selection.asStateFlow()

    fun select(value: Provider) {
        preferences.edit { putString("provider", value.name) }
        selection.value = value
    }

    suspend fun plan(provider: Provider, body: JSONObject): String {
        if (provider != selection.value) throw UserNotice("Provider changed. Try the command again.")
        return when (provider) {
            Provider.LOCAL -> throw UserNotice("Try “Open Clock”, “Scroll down” or “Tap” followed by a label. Connect a provider for other tasks.")
            Provider.CHATGPT -> app.chat.plan(body)
            Provider.GEMINI -> app.gemini.plan(body)
        }
    }
}
