package com.obd.diagnostics.obd

data class DtcEntry(
    val code: String,
    val subsystem: String,
    val description: String,
    val severity: String,
    val ecu: String = "",
    val status: String = "confirmed"
)

object DtcDecoder {
    private val categories = charArrayOf('P', 'C', 'B', 'U')
    private val seqRegex = Regex("^[0-9A-F]+:\\s*(.+)$")
    private val lenRegex = Regex("^[0-9A-F]{3}$")
    private val hexRegex = Regex("^[0-9A-F]+$")
    private val canHdrRegex = Regex("^7E[8-9A-F]$")

    private val catalog = mapOf(
        "P0101" to DtcEntry("P0101", "Air Metering", "MAF sensor range or performance issue", "medium"),
        "P0128" to DtcEntry("P0128", "Cooling", "Coolant thermostat below regulating temperature", "medium"),
        "P0171" to DtcEntry("P0171", "Fuel Trim", "System too lean on Bank 1", "high"),
        "P0172" to DtcEntry("P0172", "Fuel Trim", "System too rich on Bank 1", "medium"),
        "P0217" to DtcEntry("P0217", "Cooling", "Engine overtemperature condition", "critical"),
        "P0300" to DtcEntry("P0300", "Ignition", "Random or multiple cylinder misfire detected", "high"),
        "P0301" to DtcEntry("P0301", "Ignition", "Cylinder 1 misfire detected", "high"),
        "P0420" to DtcEntry("P0420", "Emissions", "Catalyst efficiency below threshold Bank 1", "medium"),
        "P0505" to DtcEntry("P0505", "Idle Control", "Idle air control system fault", "low"),
        "P0562" to DtcEntry("P0562", "Electrical", "System voltage low", "high"),
        "P0563" to DtcEntry("P0563", "Electrical", "System voltage high", "high"),
        "U0100" to DtcEntry("U0100", "Network", "Lost communication with ECM/PCM", "high")
    )

    fun decodeMode03(raw: String): List<DtcEntry> =
        decodeModeDtcs(raw, 0x43, "confirmed")

    fun decodeMode07(raw: String): List<DtcEntry> =
        decodeModeDtcs(raw, 0x47, "pending")

    fun decodeMode0A(raw: String): List<DtcEntry> =
        decodeModeDtcs(raw, 0x4A, "permanent")

    fun decodeModeDtcs(raw: String, responseModeByte: Int, statusLabel: String): List<DtcEntry> {
        val modePrefix = "%02X".format(responseModeByte)
        val lines = raw.replace("\r", "\n").replace(">", "\n").uppercase()
            .split("\n")
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() && !it.startsWith("SEARCHING") }

        val grouped = linkedMapOf<String, MutableList<String>>()
        var lastEcu = ""
        for (line in lines) {
            val parts = line.split(" ")
            val (ecu, bodyLine) = if (parts.size >= 2 && canHdrRegex.matches(parts[0])) {
                lastEcu = parts[0]
                parts[0] to parts.subList(1, parts.size).joinToString(" ")
            } else {
                lastEcu to line
            }
            grouped.getOrPut(ecu) { mutableListOf() }.add(bodyLine)
        }

        val entries = mutableListOf<DtcEntry>()
        val seen = linkedSetOf<String>()
        for ((ecu, ecuLines) in grouped) {
            val parsed = parseBlock(ecuLines, modePrefix, responseModeByte)
            for (code in parsed) {
                val key = "$ecu:$code"
                if (seen.add(key)) {
                    val base = catalog[code] ?: DtcEntry(code, "Powertrain", "Standard OBD-II code $code", "unknown")
                    entries.add(base.copy(ecu = ecu, status = statusLabel))
                }
            }
        }
        return entries
    }

    private fun parseBlock(lines: List<String>, modePrefix: String, responseModeByte: Int): List<String> {
        val seqChunks = mutableListOf<String>()
        var expectedLen: Int? = null
        for (line in lines) {
            val stripped = stripCanLength(line)
            val match = seqRegex.matchEntire(stripped)
            if (match != null) {
                seqChunks.add(match.groupValues[1].replace(" ", ""))
            } else if (expectedLen == null && lenRegex.matches(stripped)) {
                expectedLen = stripped.toInt(16)
            }
        }

        val compact = if (seqChunks.isNotEmpty()) {
            val joined = seqChunks.joinToString("")
            if (expectedLen != null && expectedLen * 2 <= joined.length) joined.substring(0, expectedLen * 2) else joined
        } else {
            val line = lines.map { stripCanLength(it) }
                .firstOrNull { it.replace(" ", "").startsWith(modePrefix) }
                ?: return emptyList()
            line.replace(" ", "")
        }

        if (compact.length < 4 || compact.length % 2 != 0 || !hexRegex.matches(compact)) return emptyList()
        val bytes = compact.chunked(2).map { it.toInt(16) }
        if (bytes[0] != responseModeByte) return emptyList()

        val tail = bytes.subList(1, bytes.size)
        val hasCount = tail.size % 2 == 1
        val body = if (hasCount) tail.subList(1, tail.size) else tail
        val limit = if (hasCount) minOf(tail[0], body.size / 2) else body.size / 2

        val seen = linkedSetOf<String>()
        for (i in 0 until limit) {
            val b1 = body[i * 2]
            val b2 = body[i * 2 + 1]
            if (b1 == 0 && b2 == 0) continue
            val cat = categories[(b1 shr 6) and 0x03]
            val d1 = (b1 shr 4) and 0x03
            val d2 = b1 and 0x0F
            val code = "%c%X%X%02X".format(cat, d1, d2, b2)
            seen.add(code)
        }
        return seen.toList()
    }

    private fun stripCanLength(line: String): String {
        val parts = line.split(" ")
        return if (parts.size >= 3 && parts[0].length == 2 && hexRegex.matches(parts[0]) && parts[1] in listOf("43", "47", "4A")) {
            parts.subList(1, parts.size).joinToString(" ")
        } else {
            line
        }
    }
}
