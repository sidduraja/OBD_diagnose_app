package com.obd.diagnostics.bt

import kotlinx.coroutines.delay
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

data class ReplayRow(
    val timestampS: Double,
    val rpm: Double,
    val speedKmh: Double,
    val coolantC: Double,
    val throttlePct: Double,
    val mafGps: Double,
    val intakeAirC: Double,
    val stftPct: Double,
    val ltftPct: Double,
    val voltageV: Double,
    val activeDtcs: List<String>
)

class ReplayTransport(
    private val rows: List<ReplayRow>,
    @Volatile var speedMultiplier: Int = 1
) : ObdTransport {
    private var connected = false
    private var cursor = 0
    private var lastRowTimestampS = 0.0

    override val isConnected: Boolean
        get() = connected && rows.isNotEmpty()

    override val modeName: String = "replay"

    override val supportsBatching: Boolean = true

    override suspend fun connect(): Boolean {
        if (rows.isEmpty()) return false
        cursor = 0
        lastRowTimestampS = rows.first().timestampS
        connected = true
        return true
    }

    override suspend fun sendCommand(command: String): String {
        if (!connected || rows.isEmpty()) return "UNABLE TO CONNECT"
        val cmd = command.trim().uppercase()
        if (cmd in ElmProtocol.INIT_COMMANDS) return if (cmd == "ATZ") "ELM327 Replay" else "OK"
        when (cmd) {
            ElmProtocol.CMD_GET_PROTOCOL_NUM -> return "6"
            ElmProtocol.CMD_HEADER_ON,
            ElmProtocol.CMD_HEADER_OFF,
            ElmProtocol.CMD_BROADCAST_HEADER -> return "OK"
            ElmProtocol.CMD_CLEAR_DTC -> return "44"
            ElmProtocol.CMD_VIN -> return "4902015245504C415956494E30303030303031"
            ElmProtocol.CMD_CAL_ID -> return "4904015245504C415943414C"
            ElmProtocol.CMD_OBD_MONITOR_TEST -> return "46 01 01 02 00 00 05 00 10"
        }

        val row = rows[cursor % rows.size]
        if (cursor > 0 && cursor < rows.size) {
            val deltaMs = ((row.timestampS - lastRowTimestampS) * 1000.0).toLong().coerceIn(50L, 1200L)
            val mult = speedMultiplier.coerceIn(1, 10)
            delay((deltaMs / mult).coerceAtLeast(30L))
        } else {
            delay((120L / speedMultiplier.coerceIn(1, 10)).coerceAtLeast(25L))
        }
        lastRowTimestampS = row.timestampS

        if (cmd == "03" || cmd == "07" || cmd == "0A") {
            if (row.activeDtcs.isEmpty()) {
                return when (cmd) {
                    "07" -> "47 00"
                    "0A" -> "4A 00"
                    else -> "43 00"
                }
            }
            val pairs = row.activeDtcs.mapNotNull { encodeDtc(it) }
            if (pairs.isEmpty()) return "43 00"
            val prefix = when (cmd) {
                "07" -> "47"
                "0A" -> "4A"
                else -> "43"
            }
            return "$prefix %02X %s".format(pairs.size, pairs.joinToString(" "))
        }

        if (cmd == ElmProtocol.CMD_MONITOR_STATUS) {
            val count = row.activeDtcs.size
            val byteA = (if (count > 0) 0x80 else 0x00) or (count and 0x7F)
            return "4101%02X076500".format(byteA)
        }

        val parts = cmd.split(" ").filter { it.isNotEmpty() }
        if (parts.size > 1 && parts[0] == "01") {
            val sb = StringBuilder("41")
            for (i in 1 until parts.size) {
                val payload = pidPayloadHex(parts[i], row) ?: continue
                sb.append(parts[i]).append(payload)
            }
            cursor = (cursor + 1) % rows.size
            return sb.toString()
        }

        val response = when (cmd) {
            "0105" -> "4105" + pidPayloadHex("05", row)
            "0106" -> "4106" + pidPayloadHex("06", row)
            "0107" -> "4107" + pidPayloadHex("07", row)
            "010C" -> "410C" + pidPayloadHex("0C", row)
            "010D" -> "410D" + pidPayloadHex("0D", row)
            "010F" -> "410F" + pidPayloadHex("0F", row)
            "0110" -> "4110" + pidPayloadHex("10", row)
            "0111" -> "4111" + pidPayloadHex("11", row)
            "0142" -> "4142" + pidPayloadHex("42", row)
            else -> "NO DATA"
        }
        cursor = (cursor + 1) % rows.size
        return response
    }

    override suspend fun disconnect() {
        connected = false
    }

    private fun pidPayloadHex(pidHex: String, r: ReplayRow): String? = when (pidHex) {
        "05" -> "%02X".format((r.coolantC + 40.0).toInt().coerceIn(0, 255))
        "06" -> "%02X".format((r.stftPct * 128.0 / 100.0 + 128.0).toInt().coerceIn(0, 255))
        "07" -> "%02X".format((r.ltftPct * 128.0 / 100.0 + 128.0).toInt().coerceIn(0, 255))
        "0C" -> "%04X".format((r.rpm * 4.0).toInt().coerceIn(0, 65535))
        "0D" -> "%02X".format(r.speedKmh.toInt().coerceIn(0, 255))
        "0F" -> "%02X".format((r.intakeAirC + 40.0).toInt().coerceIn(0, 255))
        "10" -> "%04X".format((r.mafGps * 100.0).toInt().coerceIn(0, 65535))
        "11" -> "%02X".format((r.throttlePct * 255.0 / 100.0).toInt().coerceIn(0, 255))
        "42" -> "%04X".format((r.voltageV * 1000.0).toInt().coerceIn(0, 65535))
        else -> null
    }

    private fun encodeDtc(code: String): String? {
        val c = code.trim().uppercase()
        if (c.length != 5) return null
        val catBits = when (c[0]) {
            'P' -> 0
            'C' -> 1
            'B' -> 2
            'U' -> 3
            else -> return null
        }
        val d1 = c[1].digitToIntOrNull(16) ?: return null
        val d2 = c[2].digitToIntOrNull(16) ?: return null
        val b2 = c.substring(3, 5).toIntOrNull(16) ?: return null
        val b1 = (catBits shl 6) or ((d1 and 0x03) shl 4) or (d2 and 0x0F)
        return "%02X %02X".format(b1, b2)
    }

    companion object {
        fun parseCsv(input: InputStream): List<ReplayRow> {
            BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                val headerLine = reader.readLine() ?: return emptyList()
                val headers = headerLine.split(",").map { it.trim().lowercase() }
                val idx = headers.withIndex().associate { it.value to it.index }

                fun getDouble(cols: List<String>, name: String): Double {
                    val i = idx[name] ?: return 0.0
                    return cols.getOrNull(i)?.trim()?.toDoubleOrNull() ?: 0.0
                }

                val out = mutableListOf<ReplayRow>()
                var lineNum = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    val cols = line.split(",")
                    val dtcIdx = idx["active_dtcs"]
                    val dtcs = if (dtcIdx != null) {
                        cols.getOrNull(dtcIdx)
                            ?.split("|")
                            ?.map { it.trim().uppercase() }
                            ?.filter { it.length == 5 }
                            ?: emptyList()
                    } else {
                        emptyList()
                    }
                    val ts = getDouble(cols, "timestamp_s").let { if (it == 0.0 && lineNum > 0) lineNum * 0.5 else it }
                    out.add(
                        ReplayRow(
                            timestampS = ts,
                            rpm = getDouble(cols, "rpm"),
                            speedKmh = getDouble(cols, "speed_kmh"),
                            coolantC = getDouble(cols, "coolant_c"),
                            throttlePct = getDouble(cols, "throttle_pct"),
                            mafGps = getDouble(cols, "maf_gps"),
                            intakeAirC = getDouble(cols, "intake_air_c"),
                            stftPct = getDouble(cols, "stft_pct"),
                            ltftPct = getDouble(cols, "ltft_pct"),
                            voltageV = getDouble(cols, "voltage_v"),
                            activeDtcs = dtcs
                        )
                    )
                    lineNum++
                }
                return out
            }
        }
    }
}
