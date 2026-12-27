package com.obd.diagnostics.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

class SppTransport(private val device: BluetoothDevice) : ObdTransport {
    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private var canDetected: Boolean = false

    override val isConnected: Boolean
        get() = socket?.isConnected == true

    override val modeName: String = "live_spp"

    override val supportsBatching: Boolean
        get() = canDetected

    @SuppressLint("MissingPermission")
    override suspend fun connect(): Boolean = withContext(Dispatchers.IO) {
        disconnect()
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return@withContext false
        adapter.cancelDiscovery()
        runCatching {
            val s = device.createRfcommSocketToServiceRecord(ElmProtocol.SPP_UUID)
            s.connect()
            socket = s
            input = s.inputStream
            output = s.outputStream
            for (cmd in ElmProtocol.INIT_COMMANDS) {
                sendRaw(cmd, timeoutMs = 2500L)
                delay(if (cmd == "ATZ") 700L else 120L)
            }
            val protocolNum = sendRaw(ElmProtocol.CMD_GET_PROTOCOL_NUM, timeoutMs = 1500L)
            canDetected = ElmProtocol.isCanProtocol(protocolNum)
            true
        }.getOrElse {
            disconnect()
            false
        }
    }

    override suspend fun sendCommand(command: String): String = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext "UNABLE TO CONNECT"
        runCatching { sendRaw(command, timeoutMs = 2000L) }.getOrElse { "UNABLE TO CONNECT" }
    }

    override suspend fun sendWithHeaders(command: String): String = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext "UNABLE TO CONNECT"
        runCatching {
            sendRaw(ElmProtocol.CMD_HEADER_ON, timeoutMs = 1000L)
            try {
                sendRaw(command, timeoutMs = 2500L)
            } finally {
                runCatching { sendRaw(ElmProtocol.CMD_HEADER_OFF, timeoutMs = 1000L) }
            }
        }.getOrElse { "UNABLE TO CONNECT" }
    }

    override suspend fun sendWithBroadcastFallback(command: String): String = withContext(Dispatchers.IO) {
        if (!isConnected) return@withContext "UNABLE TO CONNECT"
        val primary = runCatching { sendRaw(command, timeoutMs = 2000L) }.getOrElse { "UNABLE TO CONNECT" }
        if (!ElmProtocol.shouldFallbackToSingle(primary)) return@withContext primary
        runCatching {
            sendRaw(ElmProtocol.CMD_BROADCAST_HEADER, timeoutMs = 1000L)
            sendRaw(command, timeoutMs = 2200L)
        }.getOrElse { primary }
    }

    private fun sendRaw(command: String, timeoutMs: Long): String {
        val out = output ?: return "UNABLE TO CONNECT"
        val inp = input ?: return "UNABLE TO CONNECT"
        val t0 = System.currentTimeMillis()
        out.write("$command\r".toByteArray(Charsets.US_ASCII))
        out.flush()

        val buffer = StringBuilder()
        val deadline = t0 + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (inp.available() > 0) {
                val b = inp.read()
                if (b < 0) break
                val ch = b.toChar()
                if (ch == '>') break
                buffer.append(ch)
            } else {
                Thread.sleep(15)
            }
        }
        val response = buffer.toString().trim()
        RawCommLog.record(command, response, System.currentTimeMillis() - t0)
        return response
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        input = null
        output = null
        socket = null
        canDetected = false
    }
}
