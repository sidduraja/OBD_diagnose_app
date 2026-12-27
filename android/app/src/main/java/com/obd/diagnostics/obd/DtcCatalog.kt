package com.obd.diagnostics.obd

data class DtcInfo(
    val code: String,
    val title: String,
    val severity: String,
    val likelyCauses: String
)

object DtcCatalog {
    private val entries = mapOf(
        "P0117" to DtcInfo(
            code = "P0117",
            title = "Engine Coolant Temperature Circuit Low",
            severity = "MEDIUM",
            likelyCauses = "Shorted ECT sensor, damaged wiring harness, or loose connector"
        ),
        "P0118" to DtcInfo(
            code = "P0118",
            title = "Engine Coolant Temperature Circuit High",
            severity = "MEDIUM",
            likelyCauses = "Open ECT sensor circuit, failed sensor, or low coolant level"
        ),
        "P0171" to DtcInfo(
            code = "P0171",
            title = "System Too Lean (Bank 1)",
            severity = "HIGH",
            likelyCauses = "Vacuum leak, dirty MAF sensor, weak fuel pump, or clogged injector"
        ),
        "P0172" to DtcInfo(
            code = "P0172",
            title = "System Too Rich (Bank 1)",
            severity = "MEDIUM",
            likelyCauses = "Leaking fuel injector, high fuel pressure, faulty O2 sensor, or dirty air filter"
        ),
        "P0217" to DtcInfo(
            code = "P0217",
            title = "Engine Overtemperature Condition",
            severity = "CRITICAL",
            likelyCauses = "Low coolant, stuck-closed thermostat, failed cooling fan, or water pump failure"
        ),
        "P0300" to DtcInfo(
            code = "P0300",
            title = "Random/Multiple Cylinder Misfire Detected",
            severity = "HIGH",
            likelyCauses = "Worn spark plugs, failing ignition coils, vacuum leak, or uneven fuel delivery"
        ),
        "P0420" to DtcInfo(
            code = "P0420",
            title = "Catalyst System Efficiency Below Threshold (Bank 1)",
            severity = "MEDIUM",
            likelyCauses = "Degraded catalytic converter, exhaust leak, or faulty downstream O2 sensor"
        ),
        "P0500" to DtcInfo(
            code = "P0500",
            title = "Vehicle Speed Sensor Malfunction",
            severity = "MEDIUM",
            likelyCauses = "Failed VSS sensor, damaged tone ring, or corroded speed sensor wiring"
        ),
        "P0562" to DtcInfo(
            code = "P0562",
            title = "System Voltage Low",
            severity = "HIGH",
            likelyCauses = "Failing alternator, weak battery, loose drive belt, or corroded ground strap"
        ),
        "P0563" to DtcInfo(
            code = "P0563",
            title = "System Voltage High",
            severity = "HIGH",
            likelyCauses = "Faulty voltage regulator, failing alternator, or short to power in charging circuit"
        ),
        "U0100" to DtcInfo(
            code = "U0100",
            title = "Lost Communication With ECM/PCM",
            severity = "HIGH",
            likelyCauses = "CAN bus wiring fault, blown ECM fuse, poor ground, or low battery voltage"
        )
    )

    private val injectableOrder = listOf("P0171", "P0562", "P0300", "P0420", "P0217")

    fun lookup(code: String): DtcInfo {
        val normalized = code.trim().uppercase()
        return entries[normalized] ?: DtcInfo(
            code = normalized,
            title = "Standard OBD-II Fault",
            severity = "UNKNOWN",
            likelyCauses = "Consult vehicle-specific service manual for diagnostic procedures"
        )
    }

    fun allInjectable(): List<DtcInfo> = injectableOrder.map { lookup(it) }
}
