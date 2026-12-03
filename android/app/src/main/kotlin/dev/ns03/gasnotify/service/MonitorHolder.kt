package dev.ns03.gasnotify.service

import dev.ns03.gasnotify.core.GasState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide bridge between the foreground service and the UI / receivers. */
object MonitorHolder {
    private val _state = MutableStateFlow(GasState())
    private val _running = MutableStateFlow(false)
    val state: StateFlow<GasState> = _state.asStateFlow()
    val running: StateFlow<Boolean> = _running.asStateFlow()

    internal fun publish(state: GasState) { _state.value = state }
    internal fun setRunning(value: Boolean) { _running.value = value }
}
