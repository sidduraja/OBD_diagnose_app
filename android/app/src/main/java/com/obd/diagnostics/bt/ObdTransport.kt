package com.obd.diagnostics.bt

interface ObdTransport {
    val isConnected: Boolean
    val modeName: String
    val supportsBatching: Boolean
        get() = false

    suspend fun connect(): Boolean
    suspend fun sendCommand(command: String): String
    suspend fun sendWithHeaders(command: String): String = sendCommand(command)
    suspend fun sendWithBroadcastFallback(command: String): String = sendCommand(command)
    suspend fun disconnect()
}
