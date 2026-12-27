package com.obd.diagnostics.obd

enum class DataSourceTag(val label: String) {
    LIVE("LIVE"),
    CALCULATED("CALC"),
    ESTIMATED("EST"),
    UNAVAILABLE("N/A"),
    SIMULATED("SIM"),
    REPLAY("REPLAY")
}

enum class PidCategory(val label: String) {
    ENGINE("Engine"),
    FUEL("Fuel System"),
    INTAKE("Intake System"),
    EXHAUST("Exhaust & Emissions"),
    ELECTRICAL("Electrical"),
    DRIVING("Speed & Driving"),
    OTHER("Other Modules")
}

data class PidSpec(
    val pid: String,
    val pidByte: Int,
    val name: String,
    val description: String,
    val unit: String,
    val dataLen: Int,
    val category: PidCategory,
    val decoder: (List<Int>) -> Double
)

data class DiscoveredPid(
    val pid: String,
    val name: String,
    val description: String,
    val category: String,
    val unit: String,
    val rawHex: String,
    val value: Double?,
    val minVal: Double?,
    val maxVal: Double?,
    val avgVal: Double?,
    val ecu: String,
    val timestampMs: Long,
    val status: String,
    val supported: Boolean,
    val source: DataSourceTag
)

object PidCatalog {
    val specs: Map<String, PidSpec> = listOf(
        PidSpec("0104", 0x04, "Engine Load", "Calculated engine load value", "%", 1, PidCategory.ENGINE) { p -> p[0] * 100.0 / 255.0 },
        PidSpec("0105", 0x05, "Coolant Temp", "Engine coolant temperature", "°C", 1, PidCategory.ENGINE) { p -> (p[0] - 40).toDouble() },
        PidSpec("0106", 0x06, "STFT Bank 1", "Short term fuel trim Bank 1", "%", 1, PidCategory.FUEL) { p -> (p[0] - 128) * 100.0 / 128.0 },
        PidSpec("0107", 0x07, "LTFT Bank 1", "Long term fuel trim Bank 1", "%", 1, PidCategory.FUEL) { p -> (p[0] - 128) * 100.0 / 128.0 },
        PidSpec("0108", 0x08, "STFT Bank 2", "Short term fuel trim Bank 2", "%", 1, PidCategory.FUEL) { p -> (p[0] - 128) * 100.0 / 128.0 },
        PidSpec("0109", 0x09, "LTFT Bank 2", "Long term fuel trim Bank 2", "%", 1, PidCategory.FUEL) { p -> (p[0] - 128) * 100.0 / 128.0 },
        PidSpec("010A", 0x0A, "Fuel Pressure", "Fuel gauge pressure", "kPa", 1, PidCategory.FUEL) { p -> (p[0] * 3).toDouble() },
        PidSpec("010B", 0x0B, "Intake MAP", "Intake manifold absolute pressure", "kPa", 1, PidCategory.INTAKE) { p -> p[0].toDouble() },
        PidSpec("010C", 0x0C, "Engine RPM", "Engine speed", "RPM", 2, PidCategory.ENGINE) { p -> (256 * p[0] + p[1]) / 4.0 },
        PidSpec("010D", 0x0D, "Vehicle Speed", "OBD reported vehicle speed", "km/h", 1, PidCategory.DRIVING) { p -> p[0].toDouble() },
        PidSpec("010E", 0x0E, "Timing Advance", "Ignition timing advance Cyl 1", "°", 1, PidCategory.ENGINE) { p -> p[0] / 2.0 - 64.0 },
        PidSpec("010F", 0x0F, "Intake Air Temp", "Intake air temperature", "°C", 1, PidCategory.INTAKE) { p -> (p[0] - 40).toDouble() },
        PidSpec("0110", 0x10, "MAF Air Flow", "Mass air flow sensor rate", "g/s", 2, PidCategory.INTAKE) { p -> (256 * p[0] + p[1]) / 100.0 },
        PidSpec("0111", 0x11, "Throttle Position", "Relative/absolute throttle position", "%", 1, PidCategory.INTAKE) { p -> p[0] * 100.0 / 255.0 },
        PidSpec("0114", 0x14, "O2 Sensor B1S1", "Oxygen sensor B1S1 voltage", "V", 2, PidCategory.EXHAUST) { p -> p[0] / 200.0 },
        PidSpec("0115", 0x15, "O2 Sensor B1S2", "Oxygen sensor B1S2 voltage", "V", 2, PidCategory.EXHAUST) { p -> p[0] / 200.0 },
        PidSpec("0116", 0x16, "O2 Sensor B1S3", "Oxygen sensor B1S3 voltage", "V", 2, PidCategory.EXHAUST) { p -> p[0] / 200.0 },
        PidSpec("0117", 0x17, "O2 Sensor B1S4", "Oxygen sensor B1S4 voltage", "V", 2, PidCategory.EXHAUST) { p -> p[0] / 200.0 },
        PidSpec("011F", 0x1F, "Engine Runtime", "Time since engine start", "s", 2, PidCategory.ENGINE) { p -> (256 * p[0] + p[1]).toDouble() },
        PidSpec("0121", 0x21, "MIL Distance", "Distance traveled with MIL on", "km", 2, PidCategory.EXHAUST) { p -> (256 * p[0] + p[1]).toDouble() },
        PidSpec("0123", 0x23, "Fuel Rail Pressure", "Direct inject fuel rail pressure", "kPa", 2, PidCategory.FUEL) { p -> (256 * p[0] + p[1]) * 10.0 },
        PidSpec("012C", 0x2C, "Commanded EGR", "Commanded EGR duty cycle", "%", 1, PidCategory.EXHAUST) { p -> p[0] * 100.0 / 255.0 },
        PidSpec("012E", 0x2E, "Commanded EVAP", "Commanded evaporative purge", "%", 1, PidCategory.EXHAUST) { p -> p[0] * 100.0 / 255.0 },
        PidSpec("012F", 0x2F, "Fuel Tank Level", "Fuel tank level input", "%", 1, PidCategory.FUEL) { p -> p[0] * 100.0 / 255.0 },
        PidSpec("0131", 0x31, "Dist Since Clear", "Distance since DTCs cleared", "km", 2, PidCategory.DRIVING) { p -> (256 * p[0] + p[1]).toDouble() },
        PidSpec("0133", 0x33, "Barometric Pressure", "Absolute barometric pressure", "kPa", 1, PidCategory.INTAKE) { p -> p[0].toDouble() },
        PidSpec("013C", 0x3C, "Catalyst Temp B1S1", "Catalyst temperature Bank 1 S1", "°C", 2, PidCategory.EXHAUST) { p -> (256 * p[0] + p[1]) / 10.0 - 40.0 },
        PidSpec("013D", 0x3D, "Catalyst Temp B2S1", "Catalyst temperature Bank 2 S1", "°C", 2, PidCategory.EXHAUST) { p -> (256 * p[0] + p[1]) / 10.0 - 40.0 },
        PidSpec("013E", 0x3E, "Catalyst Temp B1S2", "Catalyst temperature Bank 1 S2", "°C", 2, PidCategory.EXHAUST) { p -> (256 * p[0] + p[1]) / 10.0 - 40.0 },
        PidSpec("0142", 0x42, "Module Voltage", "Control module supply voltage", "V", 2, PidCategory.ELECTRICAL) { p -> (256 * p[0] + p[1]) / 1000.0 },
        PidSpec("0143", 0x43, "Absolute Load", "Absolute engine load value", "%", 2, PidCategory.ENGINE) { p -> (256 * p[0] + p[1]) * 100.0 / 255.0 },
        PidSpec("0144", 0x44, "Commanded Lambda", "Fuel-air equivalence ratio", "λ", 2, PidCategory.FUEL) { p -> (256 * p[0] + p[1]) * 2.0 / 65536.0 },
        PidSpec("0145", 0x45, "Rel Throttle Pos", "Relative throttle position", "%", 1, PidCategory.INTAKE) { p -> p[0] * 100.0 / 255.0 },
        PidSpec("0146", 0x46, "Ambient Air Temp", "Ambient outside air temperature", "°C", 1, PidCategory.OTHER) { p -> (p[0] - 40).toDouble() },
        PidSpec("0149", 0x49, "Accel Pedal D", "Accelerator pedal position D", "%", 1, PidCategory.DRIVING) { p -> p[0] * 100.0 / 255.0 },
        PidSpec("014A", 0x4A, "Accel Pedal E", "Accelerator pedal position E", "%", 1, PidCategory.DRIVING) { p -> p[0] * 100.0 / 255.0 },
        PidSpec("014C", 0x4C, "Cmd Throttle Act", "Commanded throttle actuator", "%", 1, PidCategory.INTAKE) { p -> p[0] * 100.0 / 255.0 },
        PidSpec("0151", 0x51, "Fuel Type Code", "OBD-II fuel type identifier", "id", 1, PidCategory.FUEL) { p -> p[0].toDouble() },
        PidSpec("015C", 0x5C, "Engine Oil Temp", "Engine oil temperature", "°C", 1, PidCategory.ENGINE) { p -> (p[0] - 40).toDouble() },
        PidSpec("015E", 0x5E, "Engine Fuel Rate", "Direct engine fuel consumption rate", "L/h", 2, PidCategory.FUEL) { p -> (256 * p[0] + p[1]) / 20.0 },
        PidSpec("0161", 0x61, "Driver Demand Torque", "Driver demanded percent torque", "%", 1, PidCategory.ENGINE) { p -> (p[0] - 125).toDouble() },
        PidSpec("0162", 0x62, "Actual Engine Torque", "Actual engine percent torque", "%", 1, PidCategory.ENGINE) { p -> (p[0] - 125).toDouble() },
        PidSpec("0163", 0x63, "Reference Torque", "Engine reference torque", "Nm", 2, PidCategory.ENGINE) { p -> (256 * p[0] + p[1]).toDouble() }
    ).associateBy { it.pid }

    val byteLengths: Map<Int, Int> = specs.values.associate { it.pidByte to it.dataLen }

    fun lookup(pid: String): PidSpec? = specs[pid.trim().uppercase().replace(" ", "")]

    fun parseSupportedBitmap(raw: String, bitmapPid: String): Set<String> {
        val baseKey = bitmapPid.trim().uppercase().replace(" ", "")
        if (baseKey.length != 4 || !baseKey.startsWith("01")) return emptySet()
        val baseOffset = baseKey.substring(2, 4).toIntOrNull(16) ?: return emptySet()
        val lines = raw.replace("\r", "\n").replace(">", "\n").uppercase()
            .split("\n")
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() && !it.startsWith("SEARCHING") }

        val targetPrefix = "41%02X".format(baseOffset)
        val hexRegex = Regex("^[0-9A-F]+$")
        val canHdrRegex = Regex("^7E[8-9A-F]$")
        val canLenRegex = Regex("^0[1-7]$")

        val supported = linkedSetOf<String>()
        for (line in lines) {
            val parts = line.split(" ")
            val stripped = if (parts.size >= 4 && canHdrRegex.matches(parts[0]) && canLenRegex.matches(parts[1])) {
                parts.subList(2, parts.size).joinToString("")
            } else {
                line.replace(" ", "")
            }
            if (!stripped.startsWith(targetPrefix) || stripped.length < 12) continue
            val bitmapHex = stripped.substring(4, 12)
            if (!hexRegex.matches(bitmapHex)) continue
            val bitmapVal = bitmapHex.toLongOrNull(16) ?: continue
            for (bit in 0 until 32) {
                val mask = 1L shl (31 - bit)
                if ((bitmapVal and mask) != 0L) {
                    val pidNum = baseOffset + bit + 1
                    supported.add("01%02X".format(pidNum))
                }
            }
        }
        return supported
    }

    fun fuelTypeNameFromCode(code: Int): String = when (code) {
        1 -> "Petrol"
        2 -> "Methanol"
        3 -> "Ethanol"
        4 -> "Diesel"
        5 -> "LPG"
        6 -> "CNG"
        7 -> "Propane"
        8 -> "Electric"
        9 -> "Bifuel Petrol"
        17 -> "Hybrid Petrol"
        18 -> "Hybrid Ethanol"
        19 -> "Hybrid Diesel"
        20 -> "Hybrid Electric"
        else -> "Unknown ($code)"
    }
}
