package com.obd.diagnostics.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "dtc_history")
data class DtcHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val code: String,
    val status: String,
    val severity: String,
    val ecu: String,
    val title: String,
    val sourceMode: String
)
