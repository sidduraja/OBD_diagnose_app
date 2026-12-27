package com.obd.diagnostics.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.obd.diagnostics.bt.RawCommLog
import com.obd.diagnostics.obd.DiscoveredPid
import com.obd.diagnostics.obd.DtcEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class ExportOutcome(
    val file: File,
    val publicLocation: String,
    val shareUri: Uri
)

object CsvExporter {
    private const val HEADER =
        "timestamp_s,polled_pid,raw_hex,decode_ok,error_code,rpm,speed_kmh,coolant_c,throttle_pct,maf_gps,intake_air_c,stft_pct,ltft_pct,voltage_v,active_dtcs,mode"

    fun exportTrip(context: Context, tripId: String, rows: List<TelemetryEntity>): File =
        exportTripWithDownloads(context, tripId, rows).file

    fun exportTripWithDownloads(context: Context, tripId: String, rows: List<TelemetryEntity>): ExportOutcome {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        dir.mkdirs()
        val fileName = "obd_trip_$tripId.csv"
        val outFile = File(dir, fileName)
        val t0 = rows.firstOrNull()?.timestampMs ?: 0L

        val content = buildString {
            appendLine(HEADER)
            for (r in rows) {
                val ts = (r.timestampMs - t0) / 1000.0
                val line = String.format(
                    Locale.US,
                    "%.3f,%s,%s,%d,%s,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%.3f,%s,%s",
                    ts, r.polledPid, r.rawHex.replace(",", " "), r.decodeOk, r.errorCode,
                    r.rpm, r.speedKmh, r.coolantC, r.throttlePct, r.mafGps,
                    r.intakeAirC, r.stftPct, r.ltftPct, r.voltageV, r.activeDtcs, r.mode
                )
                appendLine(line)
            }
        }
        outFile.writeText(content, Charsets.UTF_8)
        val publicLoc = saveCopyToDownloads(context, fileName, "text/csv", content.toByteArray(Charsets.UTF_8))
            ?: outFile.absolutePath
        val shareUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        return ExportOutcome(outFile, publicLoc, shareUri)
    }

    fun exportRawLog(context: Context, tripId: String, redactVin: Boolean, knownVin: String): ExportOutcome {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        dir.mkdirs()
        val fileName = "obd_raw_$tripId.log"
        val outFile = File(dir, fileName)
        val text = RawCommLog.formatForExport(redactVin, knownVin)
        outFile.writeText(text, Charsets.UTF_8)
        val publicLoc = saveCopyToDownloads(context, fileName, "text/plain", text.toByteArray(Charsets.UTF_8))
            ?: outFile.absolutePath
        val shareUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        return ExportOutcome(outFile, publicLoc, shareUri)
    }

    fun exportSessionJson(
        context: Context,
        tripId: String,
        profile: VehicleProfile,
        adapter: AdapterInfo,
        discoveredPids: List<DiscoveredPid>,
        dtcs: List<DtcEntry>,
        rows: List<TelemetryEntity>,
        redactVin: Boolean
    ): ExportOutcome {
        val root = JSONObject().apply {
            put("trip_id", tripId)
            put("exported_at_ms", System.currentTimeMillis())
            put("vehicle", JSONObject().apply {
                put("make", profile.make)
                put("model", profile.model)
                put("year", profile.year)
                put("fuel_type", profile.fuelTypeName)
                put("transmission", profile.transmission)
                put("engine_capacity", profile.engineCapacity)
                put("vin", if (redactVin && profile.detectedVin.isNotBlank()) "[REDACTED]" else profile.detectedVin)
                put("cal_id", profile.detectedCalId)
                put("cvn", profile.detectedCvn)
                put("ecu_name", profile.detectedEcuName)
            })
            put("adapter", JSONObject().apply {
                put("id", adapter.adapterId)
                put("protocol", adapter.protocolDesc)
                put("protocol_num", adapter.protocolNum)
                put("voltage", adapter.batteryVoltageText)
                put("can_batch", adapter.supportsCanBatch)
            })
            put("supported_pids", JSONArray().apply {
                for (p in discoveredPids) {
                    put(JSONObject().apply {
                        put("pid", p.pid)
                        put("name", p.name)
                        put("category", p.category)
                        put("value", p.value)
                        put("unit", p.unit)
                        put("raw_hex", p.rawHex)
                        put("ecu", p.ecu)
                        put("source", p.source.label)
                        put("supported", p.supported)
                    })
                }
            })
            put("dtcs", JSONArray().apply {
                for (d in dtcs) {
                    put(JSONObject().apply {
                        put("code", d.code)
                        put("status", d.status)
                        put("severity", d.severity)
                        put("ecu", d.ecu)
                        put("description", d.description)
                    })
                }
            })
            put("telemetry_count", rows.size)
        }

        val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        dir.mkdirs()
        val fileName = "obd_report_$tripId.json"
        val outFile = File(dir, fileName)
        val jsonText = root.toString(2)
        outFile.writeText(jsonText, Charsets.UTF_8)
        val publicLoc = saveCopyToDownloads(context, fileName, "application/json", jsonText.toByteArray(Charsets.UTF_8))
            ?: outFile.absolutePath
        val shareUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        return ExportOutcome(outFile, publicLoc, shareUri)
    }

    fun saveCopyToDownloads(context: Context, fileName: String, mimeType: String, bytes: ByteArray): String? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ObdDiagnostics")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "Downloads/ObdDiagnostics/$fileName"
            } else {
                val downloadsDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "ObdDiagnostics"
                )
                downloadsDir.mkdirs()
                val dest = File(downloadsDir, fileName)
                dest.writeBytes(bytes)
                dest.absolutePath
            }
        }.getOrNull()
    }

    fun buildShareIntent(uri: Uri, mimeType: String, subject: String): Intent =
        Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
}
