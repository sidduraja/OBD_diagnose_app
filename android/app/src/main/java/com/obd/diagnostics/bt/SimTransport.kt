package com.obd.diagnostics.bt

import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class SimTransport(private val seed: Int = 42) : ObdTransport {
    private val rng = Random(seed)
    private var startMs = 0L
    private var connected = false
    private var headersEnabled = false

    override val isConnected: Boolean
        get() = connected

    override val modeName: String = "simulator"

    override val supportsBatching: Boolean = true

    override suspend fun connect(): Boolean {
        startMs = System.currentTimeMillis()
        connected = true
        delay(120)
        RawCommLog.record("ATZ", "ELM327 v1.5 (SIM)", 25)
        RawCommLog.record("ATSP0", "OK", 10)
        return true
    }

    override suspend fun sendCommand(command: String): String {
        val t0 = System.currentTimeMillis()
        if (!connected) return "UNABLE TO CONNECT"
        val resp = computeResponse(command)
        RawCommLog.record(command, resp, System.currentTimeMillis() - t0)
        return resp
    }

    private suspend fun computeResponse(command: String): String {
        val cmd = command.trim().uppercase()
        val fast = cmd.startsWith("AT") || cmd.startsWith("09") || cmd == "0100" || cmd == "0120" || cmd == "0140" || cmd == "0160" || cmd == "0180" || cmd == "01A0" || cmd == "01C0"
        delay(if (fast) 35L else 190L)

        if (cmd in ElmProtocol.INIT_COMMANDS) return if (cmd == "ATZ") "ELM327 v1.5 (SIM)" else "OK"
        when (cmd) {
            ElmProtocol.CMD_ADAPTER_ID -> return "ELM327 v1.5 (Demo)"
            ElmProtocol.CMD_PROTOCOL_DESC -> return "ISO 15765-4 (CAN 11/500)"
            ElmProtocol.CMD_GET_PROTOCOL_NUM -> return "6"
            ElmProtocol.CMD_ADAPTER_VOLTS -> return String.format("%.1fV", sampleState((System.currentTimeMillis() - startMs) / 1000.0).voltage)
            ElmProtocol.CMD_HEADER_ON -> {
                headersEnabled = true
                return "OK"
            }
            ElmProtocol.CMD_HEADER_OFF -> {
                headersEnabled = false
                return "OK"
            }
            ElmProtocol.CMD_BROADCAST_HEADER -> return "OK"
            ElmProtocol.CMD_CLEAR_DTC -> {
                SimFaultBus.clearAll()
                return "44"
            }
            ElmProtocol.CMD_VIN -> return encodeAsciiMode09("02", "DEMO0000000000042")
            ElmProtocol.CMD_CAL_ID -> return encodeAsciiMode09("04", "SIM-CAL-0100")
            ElmProtocol.CMD_CVN -> return "490601DEADBEEF"
            ElmProtocol.CMD_ECU_NAME -> return encodeAsciiMode09("0A", "ECM-EngineControl")
            ElmProtocol.CMD_MODE05_O2 -> return "NO DATA"
            ElmProtocol.CMD_OBD_MONITOR_TEST -> return "46 01 01 02 00 00 05 00 10"
            "0100" -> return "4100BE3FA813"
            "0120" -> return "41209015B011"
            "0140" -> return "4140FED08005"
            "0160" -> return "4160E0000000"
            "0180", "01A0", "01C0" -> return "NO DATA"
        }

        val t = (System.currentTimeMillis() - startMs) / 1000.0
        val activeCodes = SimFaultBus.activeCodes()
        if (cmd == "03" || cmd == "07" || cmd == "0A") {
            val resp = if (activeCodes.isNotEmpty()) {
                when (cmd) {
                    "07" -> SimFaultBus.buildMode03Response().replaceFirst("43", "47")
                    "0A" -> SimFaultBus.buildMode03Response().replaceFirst("43", "4A")
                    else -> SimFaultBus.buildMode03Response()
                }
            } else {
                when {
                    cmd == "03" && t > 120.0 -> "43 02 01 71 05 62"
                    cmd == "07" && t > 90.0 -> "47 01 01 71"
                    cmd == "0A" -> "4A 00"
                    cmd == "07" -> "47 00"
                    else -> "43 00"
                }
            }
            return if (headersEnabled) "7E8 $resp" else resp
        }

        val sample = sampleState(t)

        if (cmd == ElmProtocol.CMD_MONITOR_STATUS) {
            val dtcCount = if (activeCodes.isNotEmpty()) activeCodes.size else if (t > 120.0) 2 else 0
            val byteA = (if (dtcCount > 0) 0x80 else 0x00) or (dtcCount and 0x7F)
            return "4101%02X0765%02X".format(byteA, if (dtcCount > 0) 0x04 else 0x00)
        }

        if (cmd.startsWith("02")) {
            return when (cmd) {
                ElmProtocol.CMD_FREEZE_FRAME_DTC -> {
                    val code = activeCodes.firstOrNull() ?: if (t > 120.0) "P0171" else null
                    if (code == null) "42 02 00 00 00" else "42 02 00 ${encodeSingleDtcPair(code)}"
                }
                ElmProtocol.CMD_FREEZE_FRAME_RPM -> "420C00%04X".format((sample.rpm * 4.0).toInt().coerceIn(0, 65535))
                ElmProtocol.CMD_FREEZE_FRAME_COOLANT -> "420500%02X".format((sample.coolant + 40.0).toInt().coerceIn(0, 255))
                ElmProtocol.CMD_FREEZE_FRAME_SPEED -> "420D00%02X".format(sample.speed.toInt().coerceIn(0, 255))
                else -> "NO DATA"
            }
        }

        if (rng.nextDouble() < 0.02) return "NO DATA"

        val parts = cmd.split(" ").filter { it.isNotEmpty() }
        if (parts.size > 1 && parts[0] == "01") {
            val sb = StringBuilder("41")
            for (i in 1 until parts.size) {
                val pHex = parts[i]
                val payload = pidPayloadHex(pHex, sample, t) ?: continue
                sb.append(pHex).append(payload)
            }
            return sb.toString()
        }

        if (cmd.startsWith("01") && cmd.length == 4) {
            val pHex = cmd.substring(2, 4)
            val payload = pidPayloadHex(pHex, sample, t) ?: return "NO DATA"
            return "41$pHex$payload"
        }

        return "NO DATA"
    }

    override suspend fun sendWithHeaders(command: String): String {
        headersEnabled = true
        return try {
            sendCommand(command)
        } finally {
            headersEnabled = false
        }
    }

    override suspend fun sendWithBroadcastFallback(command: String): String = sendCommand(command)

    private data class SimSample(
        val speed: Double,
        val rpm: Double,
        val throttle: Double,
        val coolant: Double,
        val maf: Double,
        val iat: Double,
        val stft: Double,
        val ltft: Double,
        val voltage: Double,
        val load: Double,
        val mapKpa: Double,
        val timing: Double
    )

    private fun sampleState(t: Double): SimSample {
        val cycle = (t % 300.0) / 300.0
        val speed = when {
            cycle < 0.18 -> 0.0
            cycle < 0.35 -> 92.0 * (cycle - 0.18) / 0.17
            cycle < 0.78 -> 92.0 + 4.0 * sin(t / 14.0)
            else -> max(0.0, 92.0 * (1.0 - (cycle - 0.78) / 0.22))
        }
        val baseRpm = if (speed < 1.5) 810.0 + rng.nextDouble(-15.0, 15.0) else (speed * 29.0 + 400.0 + rng.nextDouble(-25.0, 25.0))
        val rpm = SimFaultBus.adjustRpm(baseRpm, rng)
        val throttle = if (speed < 1.5) 11.8 else 26.0 + 18.0 * sin(cycle * PI)
        val coolant = SimFaultBus.adjustCoolant(min(91.0, 32.0 + t * 0.22))
        val maf = max(1.8, (rpm / 120.0) * (throttle / 55.0))
        val iat = 29.0 + (coolant - 30.0) * 0.2
        val leanBias = if (t > 90.0) min(12.0, (t - 90.0) * 0.25) else 0.0
        val stft = SimFaultBus.adjustFuelTrim(leanBias + rng.nextDouble(-1.0, 1.0))
        val ltft = 0.5 + leanBias * 0.8
        val voltage = SimFaultBus.adjustVoltage(14.15 - (if (t > 140.0) 2.2 else 0.0) + rng.nextDouble(-0.08, 0.08))
        val load = (throttle * 0.9 + 12.0).coerceIn(10.0, 95.0)
        val mapKpa = (30.0 + throttle * 0.65).coerceIn(24.0, 102.0)
        val timing = (10.0 + (rpm / 220.0)).coerceIn(5.0, 38.0)
        return SimSample(speed, rpm, throttle, coolant, maf, iat, stft, ltft, voltage, load, mapKpa, timing)
    }

    private fun pidPayloadHex(pidHex: String, s: SimSample, t: Double): String? = when (pidHex) {
        "04" -> "%02X".format((s.load * 255.0 / 100.0).toInt().coerceIn(0, 255))
        "05" -> "%02X".format((s.coolant + 40.0).toInt().coerceIn(0, 255))
        "06" -> "%02X".format((s.stft * 128.0 / 100.0 + 128.0).toInt().coerceIn(0, 255))
        "07" -> "%02X".format((s.ltft * 128.0 / 100.0 + 128.0).toInt().coerceIn(0, 255))
        "0B" -> "%02X".format(s.mapKpa.toInt().coerceIn(0, 255))
        "0C" -> "%04X".format((s.rpm * 4.0).toInt().coerceIn(0, 65535))
        "0D" -> "%02X".format(s.speed.toInt().coerceIn(0, 255))
        "0E" -> "%02X".format(((s.timing + 64.0) * 2.0).toInt().coerceIn(0, 255))
        "0F" -> "%02X".format((s.iat + 40.0).toInt().coerceIn(0, 255))
        "10" -> "%04X".format((s.maf * 100.0).toInt().coerceIn(0, 65535))
        "11" -> "%02X".format((s.throttle * 255.0 / 100.0).toInt().coerceIn(0, 255))
        "14" -> "%02X80".format(((0.45 + 0.35 * sin(t * 2.0)) * 200.0).toInt().coerceIn(0, 255))
        "15" -> "%02X80".format((0.68 * 200.0).toInt().coerceIn(0, 255))
        "1F" -> "%04X".format(t.toInt().coerceIn(0, 65535))
        "2F" -> "%02X".format((64.0 * 255.0 / 100.0).toInt().coerceIn(0, 255))
        "33" -> "%02X".format(101)
        "42" -> "%04X".format((s.voltage * 1000.0).toInt().coerceIn(0, 65535))
        "43" -> "%04X".format((s.load * 255.0 / 100.0).toInt().coerceIn(0, 65535))
        "44" -> "%04X".format(32768)
        "46" -> "%02X".format(71)
        "51" -> "%02X".format(1)
        "5C" -> "%02X".format((min(102.0, s.coolant + 6.0) + 40.0).toInt().coerceIn(0, 255))
        "5E" -> "%04X".format(((s.maf / 14.7) / 745.0 * 3600.0 * 20.0).toInt().coerceIn(0, 65535))
        else -> null
    }

    private fun encodeAsciiMode09(pidHex: String, text: String): String {
        val hex = text.toByteArray(Charsets.US_ASCII).joinToString("") { "%02X".format(it) }
        return "49${pidHex}01$hex"
    }

    private fun encodeSingleDtcPair(code: String): String {
        if (code.length != 5) return "00 00"
        val catBits = when (code[0]) {
            'P' -> 0
            'C' -> 1
            'B' -> 2
            'U' -> 3
            else -> 0
        }
        val d1 = code[1].digitToIntOrNull(16) ?: 0
        val d2 = code[2].digitToIntOrNull(16) ?: 0
        val b2 = code.substring(3, 5).toIntOrNull(16) ?: 0
        val b1 = (catBits shl 6) or ((d1 and 0x03) shl 4) or (d2 and 0x0F)
        return "%02X %02X".format(b1, b2)
    }

    override suspend fun disconnect() {
        connected = false
        headersEnabled = false
    }
}
