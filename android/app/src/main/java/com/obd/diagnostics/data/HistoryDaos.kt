package com.obd.diagnostics.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface TripRecordDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(trip: TripRecordEntity)

    @Query("SELECT * FROM trip_records ORDER BY startMs DESC LIMIT 100")
    suspend fun getRecentTrips(): List<TripRecordEntity>

    @Query("UPDATE trip_records SET notes = :notes, fuelCostInr = :costInr, distanceKm = :distanceKm WHERE tripId = :tripId")
    suspend fun updateTrip(tripId: String, distanceKm: Double, costInr: Double, notes: String)

    @Query("DELETE FROM trip_records WHERE tripId = :tripId")
    suspend fun deleteTrip(tripId: String)
}

@Dao
interface DtcHistoryDao {
    @Insert
    suspend fun insertAll(items: List<DtcHistoryEntity>)

    @Query("SELECT * FROM dtc_history ORDER BY timestampMs DESC LIMIT 200")
    suspend fun getRecent(): List<DtcHistoryEntity>

    @Query("DELETE FROM dtc_history")
    suspend fun clearAll()
}

@Dao
interface RepairRecordDao {
    @Insert
    suspend fun insert(item: RepairRecordEntity)

    @Query("SELECT * FROM repair_records ORDER BY timestampMs DESC LIMIT 100")
    suspend fun getRecent(): List<RepairRecordEntity>

    @Query("DELETE FROM repair_records WHERE id = :id")
    suspend fun deleteById(id: Long)
}
