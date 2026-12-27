package com.obd.diagnostics.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "trip_records")
data class TripRecordEntity(
    @PrimaryKey val tripId: String,
    val startMs: Long,
    val endMs: Long,
    val durationS: Double,
    val drivingDurationS: Double,
    val idleDurationS: Double,
    val distanceKm: Double,
    val avgSpeedKmh: Double,
    val maxSpeedKmh: Double,
    val avgRpm: Double,
    val maxRpm: Double,
    val maxCoolantC: Double,
    val fuelUsedL: Double,
    val idleFuelL: Double,
    val avgKmPerL: Double,
    val fuelCostInr: Double,
    val costPerKmInr: Double,
    val fuelType: String,
    val fuelPriceInr: Double,
    val mode: String,
    val notes: String = ""
)
