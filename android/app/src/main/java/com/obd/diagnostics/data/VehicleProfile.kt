package com.obd.diagnostics.data

data class VehicleProfile(
    val make: String = "",
    val model: String = "",
    val year: String = "",
    val fuelTypeName: String = "PETROL",
    val transmission: String = "",
    val engineCapacity: String = "",
    val detectedVin: String = "",
    val detectedCalId: String = "",
    val detectedCvn: String = "",
    val detectedEcuName: String = "",
    val detectedFuelCode: String = ""
) {
    fun displayName(): String {
        val label = listOf(year, make, model).filter { it.isNotBlank() }.joinToString(" ")
        return when {
            label.isNotBlank() -> label
            detectedEcuName.isNotBlank() -> detectedEcuName
            detectedVin.isNotBlank() -> "VIN ${detectedVin.takeLast(6)}"
            else -> "Auto-Detecting Vehicle"
        }
    }
}

data class AdapterInfo(
    val adapterId: String = "",
    val protocolDesc: String = "",
    val protocolNum: String = "",
    val batteryVoltageText: String = "",
    val supportsCanBatch: Boolean = false
)
