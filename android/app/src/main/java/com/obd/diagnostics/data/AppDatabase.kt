package com.obd.diagnostics.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        TelemetryEntity::class,
        TripRecordEntity::class,
        DtcHistoryEntity::class,
        RepairRecordEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun telemetryDao(): TelemetryDao
    abstract fun tripRecordDao(): TripRecordDao
    abstract fun dtcHistoryDao(): DtcHistoryDao
    abstract fun repairRecordDao(): RepairRecordDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS trip_records (
                        tripId TEXT NOT NULL PRIMARY KEY,
                        startMs INTEGER NOT NULL,
                        endMs INTEGER NOT NULL,
                        durationS REAL NOT NULL,
                        drivingDurationS REAL NOT NULL,
                        idleDurationS REAL NOT NULL,
                        distanceKm REAL NOT NULL,
                        avgSpeedKmh REAL NOT NULL,
                        maxSpeedKmh REAL NOT NULL,
                        avgRpm REAL NOT NULL,
                        maxRpm REAL NOT NULL,
                        maxCoolantC REAL NOT NULL,
                        fuelUsedL REAL NOT NULL,
                        idleFuelL REAL NOT NULL,
                        avgKmPerL REAL NOT NULL,
                        fuelCostInr REAL NOT NULL,
                        costPerKmInr REAL NOT NULL,
                        fuelType TEXT NOT NULL,
                        fuelPriceInr REAL NOT NULL,
                        mode TEXT NOT NULL,
                        notes TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS dtc_history (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        timestampMs INTEGER NOT NULL,
                        code TEXT NOT NULL,
                        status TEXT NOT NULL,
                        severity TEXT NOT NULL,
                        ecu TEXT NOT NULL,
                        title TEXT NOT NULL,
                        sourceMode TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS repair_records (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        timestampMs INTEGER NOT NULL,
                        recordType TEXT NOT NULL,
                        title TEXT NOT NULL,
                        costInr REAL NOT NULL,
                        notes TEXT NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "obd_telemetry.db"
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}
