package com.obd.diagnostics.obd

data class PidResult(
    val pid: String,
    val ok: Boolean,
    val value: Double? = null,
    val error: String? = null,
    val raw: String = "",
    val ecu: String = ""
)

data class ReadinessStatus(
    val milOn: Boolean,
    val dtcCount: Int,
    val compressionIgnition: Boolean,
    val supportedMonitors: List<String>,
    val incompleteMonitors: List<String>,
    val raw: String
)

data class FreezeFrameData(
    val dtcCode: String?,
    val rpm: Double?,
    val coolantC: Double?,
    val speedKmh: Double?,
    val raw: String
)

data class MonitorTestResult(
    val tid: String,
    val cid: String,
    val valueHex: String,
    val passed: Boolean,
    val raw: String
)

data class Mode05Result(
    val summary: String,
    val raw: String,
    val supported: Boolean
)

object PidDecoder {
    private val errorTokens = listOf(
        "UNABLE TO CONNECT",
        "NO DATA",
        "CAN ERROR",
        "BUS INIT",
        "BUS ERROR",
        "FB ERROR",
        "DATA ERROR",
        "BUFFER FULL",
        "STOPPED",
        "LV RESET"
    )
    private val hexRegex = Regex("^[0-9A-F]+$")
    private val canHdrRegex = Regex("^7E[8-9A-F]$")
    private val canLenRegex = Regex("^0[1-7]$")
    private val seqRegex = Regex("^[0-9A-F]+:\\s*(.+)$")
    private val lenRegex = Regex("^[0-9A-F]{3}$")

    fun decode(raw: String, expectedPid: String): PidResult {
        val pidKey = expectedPid.trim().uppercase().replace(" ", "")
        val lines = normalizeLines(raw)

        if (lines.isEmpty()) return PidResult(pidKey, false, error = "EMPTY_FRAME", raw = raw)

        for (line in lines) {
            for (token in errorTokens) {
                if (line.contains(token)) return PidResult(pidKey, false, error = token, raw = raw)
            }
            if (line == "?") return PidResult(pidKey, false, error = "UNKNOWN_COMMAND", raw = raw)
        }

        val (ecu, strippedLines) = extractEcuAndLines(lines)
        val chosen = strippedLines.firstOrNull { it.replace(" ", "").startsWith("41") }
            ?: strippedLines.firstOrNull { it.replace(" ", "").startsWith("7F") }
            ?: strippedLines.first()

        val compact = chosen.replace(" ", "")
        if (compact.length % 2 != 0 || !hexRegex.matches(compact)) {
            return PidResult(pidKey, false, error = "INVALID_HEX", raw = raw, ecu = ecu)
        }

        val bytes = compact.chunked(2).map { it.toInt(16) }
        if (bytes[0] == 0x7F) return PidResult(pidKey, false, error = "NRC_ERROR", raw = raw, ecu = ecu)
        if (bytes[0] != 0x41 || bytes.size < 3) {
            return PidResult(pidKey, false, error = "BAD_FRAME", raw = raw, ecu = ecu)
        }

        val pidByte = pidKey.substring(2, 4).toInt(16)
        if (bytes[1] != pidByte) return PidResult(pidKey, false, error = "PID_MISMATCH", raw = raw, ecu = ecu)

        val p = bytes.subList(2, bytes.size)
        return decodePidPayload(pidKey, p, raw, ecu)
    }

    fun decodeBatch(raw: String, expectedPids: List<String>): Map<String, PidResult> {
        val lines = normalizeLines(raw)
        if (lines.isEmpty()) return emptyMap()
        for (line in lines) {
            if (line == "?" || errorTokens.any { line.contains(it) }) return emptyMap()
        }

        val (ecu, _) = extractEcuAndLines(lines)
        val compact = reassembleCompactHex(lines, "41") ?: return emptyMap()
        if (compact.length < 4 || compact.length % 2 != 0 || !hexRegex.matches(compact)) {
            return emptyMap()
        }

        val bytes = compact.chunked(2).map { it.toInt(16) }
        if (bytes.isEmpty() || bytes[0] != 0x41) return emptyMap()

        val expectedSet = expectedPids
            .map { it.trim().uppercase().replace(" ", "") }
            .filter { it.startsWith("01") && it.length == 4 }
            .toSet()

        val results = linkedMapOf<String, PidResult>()
        var idx = 1
        while (idx < bytes.size) {
            val pidByte = bytes[idx]
            val length = PidCatalog.byteLengths[pidByte] ?: break
            if (idx + length >= bytes.size) break
            val pidKey = "01%02X".format(pidByte)
            val payload = bytes.subList(idx + 1, idx + 1 + length)
            if (expectedSet.isEmpty() || expectedSet.contains(pidKey)) {
                results[pidKey] = decodePidPayload(pidKey, payload, raw, ecu)
            }
            idx += 1 + length
        }
        return results
    }

    fun decodeMode0101(raw: String): ReadinessStatus? {
        val lines = normalizeLines(raw)
        val compact = reassembleCompactHex(lines, "4101") ?: return null
        if (compact.length < 12 || compact.length % 2 != 0 || !hexRegex.matches(compact)) return null
        val bytes = compact.chunked(2).map { it.toInt(16) }
        if (bytes.size < 6 || bytes[0] != 0x41 || bytes[1] != 0x01) return null

        val a = bytes[2]
        val b = bytes[3]
        val c = bytes[4]
        val d = bytes[5]

        val milOn = (a and 0x80) != 0
        val dtcCount = a and 0x7F
        val compression = (b and 0x08) != 0

        val supported = mutableListOf<String>()
        val incomplete = mutableListOf<String>()

        val commonMonitors = listOf(
            Triple(0x01, 0x10, "Misfire"),
            Triple(0x02, 0x20, "Fuel System"),
            Triple(0x04, 0x40, "Components")
        )
        for ((supMask, incMask, name) in commonMonitors) {
            if ((b and supMask) != 0) {
                supported.add(name)
                if ((b and incMask) != 0) incomplete.add(name)
            }
        }

        val specificNames = if (compression) {
            listOf(
                "NMHC Cat", "NOx/SCR", "Reserved", "Boost Pressure",
                "Reserved", "Exhaust Gas Sensor", "PM Filter", "EGR/VVT"
            )
        } else {
            listOf(
                "Catalyst", "Heated Catalyst", "EVAP System", "Secondary Air",
                "A/C Refrigerant", "O2 Sensor", "O2 Heater", "EGR System"
            )
        }

        for (bit in 0..7) {
            val mask = 1 shl bit
            if ((c and mask) != 0) {
                val name = specificNames[bit]
                if (name != "Reserved") {
                    supported.add(name)
                    if ((d and mask) != 0) incomplete.add(name)
                }
            }
        }

        return ReadinessStatus(
            milOn = milOn,
            dtcCount = dtcCount,
            compressionIgnition = compression,
            supportedMonitors = supported,
            incompleteMonitors = incomplete,
            raw = raw
        )
    }

    fun decodeMode02(raw: String, expectedPid: String): PidResult {
        val pidKey = expectedPid.trim().uppercase().replace(" ", "")
        val lines = normalizeLines(raw)
        val compact = reassembleCompactHex(lines, "42")
            ?: return PidResult(pidKey, false, error = "NO DATA", raw = raw)
        if (compact.length < 6 || compact.length % 2 != 0 || !hexRegex.matches(compact)) {
            return PidResult(pidKey, false, error = "INVALID_HEX", raw = raw)
        }
        val bytes = compact.chunked(2).map { it.toInt(16) }
        if (bytes[0] != 0x42) return PidResult(pidKey, false, error = "BAD_FRAME", raw = raw)
        val pidByte = pidKey.substring(2, 4).toInt(16)
        if (bytes[1] != pidByte) return PidResult(pidKey, false, error = "PID_MISMATCH", raw = raw)
        val payload = if (bytes.size >= 4) bytes.subList(3, bytes.size) else bytes.subList(2, bytes.size)
        return decodePidPayload("01%02X".format(pidByte), payload, raw, "")
    }

    fun decodeFreezeFrameDtc(raw: String): String? {
        val lines = normalizeLines(raw)
        val compact = reassembleCompactHex(lines, "4202") ?: return null
        if (compact.length < 8 || compact.length % 2 != 0 || !hexRegex.matches(compact)) return null
        val bytes = compact.chunked(2).map { it.toInt(16) }
        if (bytes.size < 5 || bytes[0] != 0x42 || bytes[1] != 0x02) return null
        val b1 = bytes[3]
        val b2 = bytes[4]
        if (b1 == 0 && b2 == 0) return null
        val categories = charArrayOf('P', 'C', 'B', 'U')
        val cat = categories[(b1 shr 6) and 0x03]
        val d1 = (b1 shr 4) and 0x03
        val d2 = b1 and 0x0F
        return "%c%X%X%02X".format(cat, d1, d2, b2)
    }

    fun decodeMode05(raw: String): Mode05Result {
        val lines = normalizeLines(raw)
        val compact = reassembleCompactHex(lines, "45")
        if (compact == null) {
            return Mode05Result(
                summary = "Mode 05 not supported (normal on CAN vehicles; Mode 06 replaces it).",
                raw = raw,
                supported = false
            )
        }
        return Mode05Result(
            summary = "O2 sensor monitor response: $compact",
            raw = raw,
            supported = true
        )
    }

    fun decodeMode06(raw: String): List<MonitorTestResult> {
        val lines = normalizeLines(raw)
        val compact = reassembleCompactHex(lines, "46") ?: return emptyList()
        if (compact.length < 12 || compact.length % 2 != 0 || !hexRegex.matches(compact)) return emptyList()
        val bytes = compact.chunked(2).map { it.toInt(16) }
        if (bytes[0] != 0x46) return emptyList()

        val results = mutableListOf<MonitorTestResult>()
        val tail = bytes.subList(1, bytes.size)
        var i = 0
        while (i + 7 < tail.size) {
            val mid = tail[i]
            val tid = tail[i + 1]
            val value = (tail[i + 3] shl 8) or tail[i + 4]
            val minVal = (tail[i + 5] shl 8) or tail[i + 6]
            val maxVal = if (i + 8 < tail.size) (tail[i + 7] shl 8) or tail[i + 8] else 0xFFFF
            val passed = value in minVal..maxVal
            results.add(
                MonitorTestResult(
                    tid = "TID %02X".format(tid),
                    cid = "MID %02X".format(mid),
                    valueHex = "%04X".format(value),
                    passed = passed,
                    raw = raw
                )
            )
            i += 9
        }
        if (results.isEmpty() && tail.size >= 5) {
            val mid = tail[0]
            val tid = tail[1]
            val value = (tail[2] shl 8) or tail[3]
            val limit = if (tail.size >= 6) (tail[4] shl 8) or tail[5] else 0xFFFF
            results.add(
                MonitorTestResult(
                    tid = "TID %02X".format(tid),
                    cid = "MID %02X".format(mid),
                    valueHex = "%04X".format(value),
                    passed = value <= limit,
                    raw = raw
                )
            )
        }
        return results
    }

    fun decodeMode09Ascii(raw: String, expectedPid: String): String? {
        val pidKey = expectedPid.trim().uppercase().replace(" ", "")
        if (pidKey.length < 4) return null
        val pidByte = pidKey.substring(2, 4).toIntOrNull(16) ?: return null
        val lines = normalizeLines(raw)
        val compact = reassembleCompactHex(lines, "49") ?: return null
        if (compact.length < 6 || compact.length % 2 != 0 || !hexRegex.matches(compact)) return null
        val bytes = compact.chunked(2).map { it.toInt(16) }
        if (bytes[0] != 0x49 || bytes[1] != pidByte) return null

        val startIdx = if (bytes.size > 3 && bytes[2] in 0..8) 3 else 2
        val sb = StringBuilder()
        for (i in startIdx until bytes.size) {
            val b = bytes[i]
            if (b in 0x20..0x7E) {
                sb.append(b.toChar())
            }
        }
        val text = sb.toString().trim()
        return text.ifEmpty { null }
    }

    fun decodeMode09Hex(raw: String, expectedPid: String): String? {
        val pidKey = expectedPid.trim().uppercase().replace(" ", "")
        if (pidKey.length < 4) return null
        val pidByte = pidKey.substring(2, 4).toIntOrNull(16) ?: return null
        val lines = normalizeLines(raw)
        val compact = reassembleCompactHex(lines, "49") ?: return null
        if (compact.length < 8 || compact.length % 2 != 0 || !hexRegex.matches(compact)) return null
        val bytes = compact.chunked(2).map { it.toInt(16) }
        if (bytes[0] != 0x49 || bytes[1] != pidByte) return null
        val startIdx = if (bytes.size > 3 && bytes[2] in 0..8) 3 else 2
        return bytes.subList(startIdx, bytes.size).joinToString("") { "%02X".format(it) }.ifEmpty { null }
    }

    private fun decodePidPayload(pidKey: String, p: List<Int>, raw: String, ecu: String): PidResult {
        if (p.isEmpty()) return PidResult(pidKey, false, error = "TRUNCATED", raw = raw, ecu = ecu)
        val spec = PidCatalog.lookup(pidKey)
            ?: return PidResult(pidKey, false, error = "UNKNOWN_PID", raw = raw, ecu = ecu)
        if (p.size < spec.dataLen) {
            return PidResult(pidKey, false, error = "TRUNCATED", raw = raw, ecu = ecu)
        }
        val value = spec.decoder(p)
        return PidResult(pidKey, true, value = value, raw = raw, ecu = ecu)
    }

    private fun normalizeLines(raw: String): List<String> =
        raw.replace("\r", "\n").replace(">", "\n").uppercase()
            .split("\n")
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() && !it.startsWith("SEARCHING") }

    private fun extractEcuAndLines(lines: List<String>): Pair<String, List<String>> {
        var ecu = ""
        val out = mutableListOf<String>()
        for (line in lines) {
            val parts = line.split(" ")
            if (parts.size >= 4 && canHdrRegex.matches(parts[0]) && canLenRegex.matches(parts[1])) {
                if (ecu.isEmpty()) ecu = parts[0]
                out.add(parts.subList(2, parts.size).joinToString(" "))
            } else {
                out.add(line)
            }
        }
        return ecu to out
    }

    private fun reassembleCompactHex(lines: List<String>, prefix: String): String? {
        val seqChunks = mutableListOf<String>()
        var expectedLen: Int? = null
        for (line in lines) {
            val cleaned = stripCanHeader(line)
            val match = seqRegex.matchEntire(cleaned)
            if (match != null) {
                seqChunks.add(match.groupValues[1].replace(" ", ""))
            } else if (expectedLen == null && lenRegex.matches(cleaned)) {
                expectedLen = cleaned.toInt(16)
            }
        }
        if (seqChunks.isNotEmpty()) {
            val joined = seqChunks.joinToString("")
            val trimmed = if (expectedLen != null && expectedLen * 2 <= joined.length) {
                joined.substring(0, expectedLen * 2)
            } else {
                joined
            }
            return if (trimmed.startsWith(prefix)) trimmed else null
        }
        val line = lines.map { stripCanHeader(it) }
            .firstOrNull { it.replace(" ", "").startsWith(prefix) }
            ?: return null
        return line.replace(" ", "")
    }

    private fun stripCanHeader(line: String): String {
        val parts = line.split(" ")
        return if (parts.size >= 4 && canHdrRegex.matches(parts[0]) && canLenRegex.matches(parts[1])) {
            parts.subList(2, parts.size).joinToString(" ")
        } else {
            line
        }
    }
}
