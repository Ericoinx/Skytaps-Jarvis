package io.github.himanshujain112.skytaps

/**
 * Provider settings compiled into a private build from the gitignored keys.properties (see app/build.gradle.kts).
 * Public builds leave them empty. A key or setting the user saves always wins over the built-in one.
 */
internal object BuiltIn {
    val geminiKey: String get() = BuildConfig.BUILTIN_GEMINI_KEY
    val customKey: String get() = BuildConfig.BUILTIN_CUSTOM_KEY
    val customBaseUrl: String get() = BuildConfig.BUILTIN_CUSTOM_BASE_URL
    val customModel: String get() = BuildConfig.BUILTIN_CUSTOM_MODEL
    val geminiLiveModel: String get() = BuildConfig.BUILTIN_GEMINI_LIVE_MODEL
    val geminiPlannerModel: String get() = BuildConfig.BUILTIN_GEMINI_PLANNER_MODEL

    val hasGemini get() = geminiKey.isNotBlank()
    val hasCustom get() = customKey.isNotBlank() && customBaseUrl.isNotBlank() && customModel.isNotBlank()

    /** The user's stored value when present, otherwise the built-in one, otherwise null. */
    fun pick(stored: String?, builtIn: String): String? =
        stored?.trim()?.takeIf { it.isNotEmpty() } ?: builtIn.trim().takeIf { it.isNotEmpty() }

    /** Setup counts as complete once the user finished it or a provider works without entering a key. */
    fun setupComplete(finished: Boolean, gemini: Boolean = hasGemini, custom: Boolean = hasCustom) =
        finished || gemini || custom

    /** A Gemini model id with the "models/" prefix the API expects. */
    fun geminiModel(name: String, fallback: String): String {
        val id = name.trim().ifEmpty { return fallback }
        return if (id.startsWith("models/")) id else "models/$id"
    }
}
