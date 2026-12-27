package com.obd.diagnostics.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface TelemetryDao {
    @Insert
    suspend fun insert(row: TelemetryEntity)

    @Query("SELECT * FROM telemetry_logs WHERE tripId = :tripId ORDER BY timestampMs ASC")
    suspend fun getTripRows(tripId: String): List<TelemetryEntity>

    @Query("SELECT COUNT(*) FROM telemetry_logs WHERE tripId = :tripId")
    suspend fun countTripRows(tripId: String): Int
}
