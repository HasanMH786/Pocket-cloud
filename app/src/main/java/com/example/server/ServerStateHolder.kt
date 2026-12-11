package com.example.server

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class ServerRuntimeState(
    val running: Boolean = false,
    val localIp: String = "0.0.0.0",
    val port: Int = 8421,
    val serverCode: String = "PC-0000",
    val activeWsClients: Int = 0,
    val totalBytesServed: Long = 0L,
    val bandwidthKbps: Long = 0L,
    val batteryPct: Int = 100,
    val charging: Boolean = false,
    val thermalStatus: String = "Nominal",
    val freeStorageBytes: Long = 0L,
    val totalStorageBytes: Long = 0L,
    val lastError: String? = null
) {
    val baseUrl: String get() = "http://$localIp:$port"
    val freeStorageLabel: String get() = formatByteSize(freeStorageBytes)
    val totalStorageLabel: String get() = formatByteSize(totalStorageBytes)
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format("%.1f GB", gb)
        mb >= 1.0 -> String.format("%.1f MB", mb)
        kb >= 1.0 -> String.format("%.0f KB", kb)
        else -> "$bytes B"
    }
}

object ServerStateHolder {
    private val _state = MutableStateFlow(ServerRuntimeState())
    val state: StateFlow<ServerRuntimeState> = _state.asStateFlow()

    private val _liveEvents = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val liveEvents: SharedFlow<String> = _liveEvents.asSharedFlow()

    private val activeClients = AtomicInteger(0)
    private val bytesWindow = AtomicLong(0L)
    private val totalBytes = AtomicLong(0L)

    fun updateState(transform: (ServerRuntimeState) -> ServerRuntimeState) {
        _state.update(transform)
    }

    fun incrementWsClients() {
        val count = activeClients.incrementAndGet()
        _state.update { it.copy(activeWsClients = count) }
    }

    fun decrementWsClients() {
        val count = activeClients.decrementAndGet().coerceAtLeast(0)
        _state.update { it.copy(activeWsClients = count) }
    }

    fun recordBytesTransferred(bytes: Long) {
        if (bytes <= 0L) return
        bytesWindow.addAndGet(bytes)
        val total = totalBytes.addAndGet(bytes)
        _state.update { it.copy(totalBytesServed = total) }
    }

    fun flushBandwidthWindow() {
        val bytes = bytesWindow.getAndSet(0L)
        val kbps = (bytes / 1024L)
        _state.update { it.copy(bandwidthKbps = kbps) }
    }

    fun emitLiveEvent(message: String) {
        _liveEvents.tryEmit(message)
    }
}
