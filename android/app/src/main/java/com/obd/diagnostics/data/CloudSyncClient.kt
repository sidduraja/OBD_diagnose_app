package com.obd.diagnostics.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class CloudSyncResult(
    val ok: Boolean,
    val message: String,
    val healthScore: Int? = null,
    val anomalyCount: Int? = null,
    val modelVersion: String = ""
)

data class EdgeThresholds(
    val coolantOverheatC: Double = 108.0,
    val voltageMinV: Double = 12.2,
    val voltageMaxV: Double = 15.0,
    val fuelTrimMaxPct: Double = 25.0,
    val idleRpmStdWarn: Double = 110.0
)

class CloudSyncClient(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getBaseUrl(): String =
        prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL)?.trim().orEmpty().ifEmpty { DEFAULT_BASE_URL }

    fun setBaseUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        if (clean.isNotEmpty()) {
            prefs.edit().putString(KEY_BASE_URL, clean).apply()
        }
    }

    suspend fun syncTripSummary(rows: List<TelemetryEntity>, activeCar: String): CloudSyncResult =
        withContext(Dispatchers.IO) {
            if (rows.isEmpty()) {
                return@withContext CloudSyncResult(false, "No telemetry rows recorded yet to sync.")
            }
            val base = getBaseUrl()
            val t0 = rows.first().timestampMs
            val jsonRows = JSONArray()
            for (r in rows.takeLast(200)) {
                jsonRows.put(
                    JSONObject().apply {
                        put("timestamp_s", (r.timestampMs - t0) / 1000.0)
                        put("rpm", r.rpm)
                        put("speed_kmh", r.speedKmh)
                        put("coolant_c", r.coolantC)
                        put("throttle_pct", r.throttlePct)
                        put("maf_gps", r.mafGps)
                        put("intake_air_c", r.intakeAirC)
                        put("stft_pct", r.stftPct)
                        put("ltft_pct", r.ltftPct)
                        put("voltage_v", r.voltageV)
                        put("active_dtcs", r.activeDtcs)
                        put("mode", r.mode)
                    }
                )
            }
            val body = JSONObject().apply {
                put("vehicle_label", activeCar)
                put("rows", jsonRows)
            }

            var conn: HttpURLConnection? = null
            try {
                conn = (URL("$base/analyze-batch").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    return@withContext CloudSyncResult(false, "Offline — using local edge rules (HTTP $code)")
                }
                val respText = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(respText)
                val score = json.optInt("vehicle_health_score", -1).takeIf { it >= 0 }
                val anomCount = json.optInt("anomaly_count", 0)
                val ver = json.optString("model_version", "")
                CloudSyncResult(
                    ok = true,
                    message = "Synced (${rows.size} rows) • ML v$ver • Score: ${score ?: "--"}/100 • $anomCount anomalies",
                    healthScore = score,
                    anomalyCount = anomCount,
                    modelVersion = ver
                )
            } catch (_: Exception) {
                CloudSyncResult(false, "Offline — using local edge rules")
            } finally {
                conn?.disconnect()
            }
        }

    suspend fun fetchThresholds(): CloudSyncResult = withContext(Dispatchers.IO) {
        val base = getBaseUrl()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$base/thresholds").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext CloudSyncResult(false, "Offline — using local edge rules (HTTP $code)")
            }
            val respText = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(respText)
            val coolant = json.optDouble("coolant_overheat_c", 108.0)
            val vMin = json.optDouble("voltage_min_v", 12.2)
            val vMax = json.optDouble("voltage_max_v", 15.0)
            val trim = json.optDouble("fuel_trim_max_pct", 25.0)
            val rpmStd = json.optDouble("idle_rpm_std_warn", 110.0)
            val ver = json.optString("model_version", "")

            prefs.edit()
                .putFloat(KEY_COOLANT_MAX, coolant.toFloat())
                .putFloat(KEY_VOLTAGE_MIN, vMin.toFloat())
                .putFloat(KEY_VOLTAGE_MAX, vMax.toFloat())
                .putFloat(KEY_TRIM_MAX, trim.toFloat())
                .putFloat(KEY_RPM_STD, rpmStd.toFloat())
                .putBoolean(KEY_HAS_SYNCED, true)
                .apply()

            CloudSyncResult(
                ok = true,
                message = "Thresholds synced (v$ver): Coolant ${coolant}°C, Volt $vMin–${vMax}V, Trim ±$trim%",
                modelVersion = ver
            )
        } catch (_: Exception) {
            CloudSyncResult(false, "Offline — using local edge rules")
        } finally {
            conn?.disconnect()
        }
    }

    companion object {
        const val PREFS_NAME = "obd_cloud_sync"
        const val DEFAULT_BASE_URL = "http://127.0.0.1:8000"
        private const val TIMEOUT_MS = 5000
        private const val KEY_BASE_URL = "base_url"
        const val KEY_HAS_SYNCED = "has_synced_thresholds"
        const val KEY_COOLANT_MAX = "coolant_overheat_c"
        const val KEY_VOLTAGE_MIN = "voltage_min_v"
        const val KEY_VOLTAGE_MAX = "voltage_max_v"
        const val KEY_TRIM_MAX = "fuel_trim_max_pct"
        const val KEY_RPM_STD = "idle_rpm_std_warn"

        fun loadSyncedThresholds(context: Context): EdgeThresholds {
            val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (!p.getBoolean(KEY_HAS_SYNCED, false)) return EdgeThresholds()
            return EdgeThresholds(
                coolantOverheatC = p.getFloat(KEY_COOLANT_MAX, 108.0f).toDouble(),
                voltageMinV = p.getFloat(KEY_VOLTAGE_MIN, 12.2f).toDouble(),
                voltageMaxV = p.getFloat(KEY_VOLTAGE_MAX, 15.0f).toDouble(),
                fuelTrimMaxPct = p.getFloat(KEY_TRIM_MAX, 25.0f).toDouble(),
                idleRpmStdWarn = p.getFloat(KEY_RPM_STD, 110.0f).toDouble()
            )
        }
    }
}
