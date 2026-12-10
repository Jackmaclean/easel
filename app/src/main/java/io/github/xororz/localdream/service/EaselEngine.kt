package io.github.xororz.localdream.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One engine, two users (the studio and Claude jobs). Each engine pass takes this lock,
 * so a second job waits in line instead of crashing the first one.
 */
object EaselEngine {
    const val STUDIO = "studio"
    const val CLAUDE = "claude"
    const val STORIES = "stories"

    private val lock = Mutex()
    private val _owner = MutableStateFlow<String?>(null)
    /** Who is using the engine now (null = free). */
    val owner: StateFlow<String?> = _owner

    /** Set when a Claude job may have loaded another model or size; the studio reloads its own before the next pass. */
    @Volatile var claudeTouched = false

    val claudeBusy: Boolean get() = _owner.value == CLAUDE

    suspend fun <T> use(who: String, block: suspend () -> T): T = lock.withLock {
        _owner.value = who
        try { block() } finally {
            if (who != STUDIO) claudeTouched = true
            _owner.value = null
        }
    }
}
