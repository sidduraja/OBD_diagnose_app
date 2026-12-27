package com.obd.diagnostics.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "repair_records")
data class RepairRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val recordType: String,
    val title: String,
    val costInr: Double,
    val notes: String
)
