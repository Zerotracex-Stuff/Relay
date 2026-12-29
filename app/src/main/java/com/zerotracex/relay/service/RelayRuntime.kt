package com.zerotracex.relay.service

import com.zerotracex.relay.data.ServerSnapshot
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** In-process state shared by the activity and the foreground service. */
object RelayRuntime {
    private val _snapshot = MutableStateFlow(ServerSnapshot())
    val snapshot: StateFlow<ServerSnapshot> = _snapshot.asStateFlow()

    private val _notices = MutableSharedFlow<String>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    /** One-off messages from the service, such as automatic hostname renumbering. */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    fun publish(value: ServerSnapshot) {
        _snapshot.value = value
    }

    fun notice(message: String) {
        _notices.tryEmit(message)
    }
}
