package com.g8row.photosbackup.backup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class RunState(
    val running: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    val alreadyBackedUp: Int = 0,
    val currentName: String? = null,
    /** Why the last run stopped early, or null. */
    val message: String? = null,
    /** True when the stored credential was rejected and the account must be reconnected. */
    val needsReconnect: Boolean = false,
)

/** In-process view of the current run, observed by the UI. The worker is the only writer. */
object BackupState {
    private val _state = MutableStateFlow(RunState())
    val state: StateFlow<RunState> = _state.asStateFlow()

    fun update(transform: (RunState) -> RunState) = _state.update(transform)

    fun begin(total: Int) {
        _state.value = RunState(running = true, total = total)
    }

    fun finish(message: String?, needsReconnect: Boolean = false) {
        _state.update { it.copy(running = false, currentName = null, message = message, needsReconnect = needsReconnect) }
    }
}
