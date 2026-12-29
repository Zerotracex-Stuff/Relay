package com.zerotracex.relay.service

import com.zerotracex.relay.data.ServerSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** In-process state shared by the activity and the foreground service. */
object RelayRuntime {
    private val _snapshot = MutableStateFlow(ServerSnapshot())
    val snapshot: StateFlow<ServerSnapshot> = _snapshot.asStateFlow()

    fun publish(value: ServerSnapshot) {
        _snapshot.value = value
    }
}
