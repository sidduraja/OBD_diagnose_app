package com.obd.diagnostics.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "telemetry_logs")
data class TelemetryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tripId: String,
    val timestampMs: Long,
    val polledPid: String,
    val rawHex: String,
    val decodeOk: Int,
    val errorCode: String,
    val rpm: Double,
    val speedKmh: Double,
    val coolantC: Double,
    val throttlePct: Double,
    val mafGps: Double,
    val intakeAirC: Double,
    val stftPct: Double,
    val ltftPct: Double,
    val voltageV: Double,
    val activeDtcs: String,
    val mode: String
)
