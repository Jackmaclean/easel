package io.github.xororz.localdream.data

/** Easel: one pending "generate this prompt with this model" from the Create screen. */
object EaselHandoff {
    @Volatile private var pending: Pair<String, String>? = null

    fun set(modelId: String, prompt: String) { pending = modelId to prompt }

    fun take(modelId: String): String? {
        val p = pending ?: return null
        if (p.first != modelId) return null
        pending = null
        return p.second
    }
}
