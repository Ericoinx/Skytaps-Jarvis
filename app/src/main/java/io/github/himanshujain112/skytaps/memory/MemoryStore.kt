package io.github.himanshujain112.skytaps.memory

import android.content.Context
import androidx.core.content.edit
import io.github.himanshujain112.skytaps.chat.AccountFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Encrypted on-device memory. The file lives in noBackupFilesDir and is sealed with an Android Keystore
 * AES-GCM key (see [AccountFile]), so it never leaves the phone through backups and no server is involved.
 */
class MemoryStore(context: Context) {
    private val file = AccountFile(context, "memory.bin", "skytaps.memory.v1")
    private val prefs = context.getSharedPreferences("memory", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var book: MemoryBook? = null
    private val on = MutableStateFlow(prefs.getBoolean("enabled", true))
    val enabled: StateFlow<Boolean> = on.asStateFlow()
    private val facts = MutableStateFlow(0)
    val count: StateFlow<Int> = facts.asStateFlow()

    /** Short-term context for this app process: what was said in the last minutes. Never stored. */
    internal val recent = ShortTermLog()

    fun setEnabled(value: Boolean) {
        prefs.edit { putBoolean("enabled", value) }
        on.value = value
    }

    private fun load(): MemoryBook = book ?: try {
        MemoryBook.fromJson(file.read())
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // A lost Keystore key (for example after a device restore) makes old data unreadable. Start fresh.
        MemoryBook()
    }.also { book = it; facts.value = it.size }

    private suspend fun <T> use(write: Boolean, block: (MemoryBook) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            val current = load()
            val result = block(current)
            if (write) file.write(current.toJson())
            facts.value = current.size
            result
        }
    }

    suspend fun prompt(): String = if (!on.value) "" else runCatching { use(false) { it.prompt() } }.getOrDefault("")

    /** Saved facts related to a task, for the visual planner ("my pet" → its name). */
    suspend fun facts(query: String, limit: Int = 5): List<String> = if (!on.value) emptyList() else
        runCatching { use(false) { it.recall(query, limit) }.map { "User fact: $it" } }.getOrDefault(emptyList())

    suspend fun clear() {
        use(true) { it.clear() }
        recent.clear()
    }

    suspend fun refresh() { runCatching { use(false) { } } }

    suspend fun saveSession(summary: String) {
        if (!on.value || summary.isBlank()) return
        runCatching { use(true) { it.addSession(summary) } }
    }

    /** Handles the model's memory tool call and returns a JSON result for it. */
    suspend fun handle(arguments: JSONObject): String {
        val result = JSONObject()
        if (!on.value) return result.put("error", "Memory is turned off in Skytaps settings.").toString()
        val text = (arguments.opt("text") as? String).orEmpty().take(MemoryBook.MAX_FACT)
        try {
            when (arguments.optString("action")) {
                "remember" -> {
                    val saved = use(true) { it.remember(text) }
                    result.put("saved", true).put("alreadyKnown", saved == MemoryBook.Saved.ALREADY_KNOWN)
                }
                "recall" -> result.put("facts", JSONArray(use(false) { it.recall(text) }))
                "forget" -> result.put("forgotten", use(true) { it.forget(text) })
                "forget_all" -> {
                    clear()
                    result.put("forgotten", "all")
                }
                else -> result.put("error", "Unknown memory action.")
            }
        } catch (e: IllegalArgumentException) {
            result.put("error", e.message ?: "Couldn't save that.")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            result.put("error", "Memory on this phone is unavailable right now.")
        }
        return result.toString()
    }
}
