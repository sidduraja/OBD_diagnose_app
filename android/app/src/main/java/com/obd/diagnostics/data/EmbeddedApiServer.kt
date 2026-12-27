package com.obd.diagnostics.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

class EmbeddedApiServer(
    private val port: Int = 8000,
    private val thresholdsProvider: () -> EdgeThresholds = { EdgeThresholds() }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile
    var boundPort: Int = -1
        private set

    val isRunning: Boolean
        get() = serverSocket?.isClosed == false && boundPort > 0

    val baseUrl: String
        get() = "http://127.0.0.1:${if (boundPort > 0) boundPort else port}"

    @Synchronized
    fun start(): String? {
        if (isRunning) return baseUrl
        val socket = try {
            ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"))
        } catch (_: Exception) {
            try {
                ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            } catch (_: Exception) {
                return null
            }
        }
        serverSocket = socket
        boundPort = socket.localPort
        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                launch { handleClient(client) }
            }
        }
        return baseUrl
    }

    @Synchronized
    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        boundPort = -1
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 5000
                val inp = BufferedInputStream(s.getInputStream())
                val requestLine = readLineAscii(inp) ?: return
                val parts = requestLine.trim().split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase(Locale.US)
                val path = parts[1].substringBefore("?")

                val headers = linkedMapOf<String, String>()
                while (true) {
                    val line = readLineAscii(inp) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase(Locale.US)] =
                            line.substring(idx + 1).trim()
                    }
                }

                val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 4 * 1024 * 1024) ?: 0
                val bodyBytes = if (contentLength > 0) readExact(inp, contentLength) else ByteArray(0)
                val bodyText = bodyBytes.toString(Charsets.UTF_8)

                val out = s.getOutputStream()
                when {
                    method == "OPTIONS" -> sendResponse(out, 204, "No Content", "application/json", "")
                    method == "GET" && path == "/health" -> {
                        val resp = JSONObject()
                            .put("status", "ok")
                            .put("model_version", MODEL_VERSION)
                            .put("runtime", "android_embedded")
                        sendResponse(out, 200, "OK", "application/json", resp.toString())
                    }
                    method == "GET" && path == "/thresholds" -> {
                        val t = thresholdsProvider()
                        val resp = JSONObject()
                            .put("model_version", MODEL_VERSION)
                            .put("coolant_overheat_c", t.coolantOverheatC)
                            .put("coolant_min_warm_c", 74.0)
                            .put("coolant_warmup_time_s", 210.0)
                            .put("voltage_min_v", t.voltageMinV)
                            .put("voltage_max_v", t.voltageMaxV)
                            .put("fuel_trim_max_pct", t.fuelTrimMaxPct)
                            .put("fuel_trim_min_pct", -t.fuelTrimMaxPct)
                            .put("idle_rpm_std_warn", t.idleRpmStdWarn)
                        sendResponse(out, 200, "OK", "application/json", resp.toString())
                    }
                    method == "POST" && path == "/analyze-batch" -> {
                        val resp = handleAnalyzeBatch(bodyText)
                        sendResponse(out, resp.first, if (resp.first == 200) "OK" else "Bad Request", "application/json", resp.second)
                    }
                    method == "POST" && path == "/analyze-csv" -> {
                        val contentType = headers["content-type"].orEmpty()
                        val resp = handleAnalyzeCsv(bodyText, contentType)
                        sendResponse(out, resp.first, if (resp.first == 200) "OK" else "Bad Request", "application/json", resp.second)
                    }
                    else -> {
                        val err = JSONObject().put("detail", "Not found: $method $path")
                        sendResponse(out, 404, "Not Found", "application/json", err.toString())
                    }
                }
            }
        }
    }

    private fun handleAnalyzeBatch(bodyText: String): Pair<Int, String> {
        return try {
            val req = JSONObject(bodyText)
            val label = req.optString("vehicle_label", "")
            val rowsArr = req.optJSONArray("rows") ?: JSONArray()
            if (rowsArr.length() == 0) {
                return 400 to JSONObject().put("detail", "rows must not be empty").toString()
            }
            val parsed = mutableListOf<RowInput>()
            for (i in 0 until rowsArr.length()) {
                val r = rowsArr.getJSONObject(i)
                parsed.add(
                    RowInput(
                        timestampS = r.optDouble("timestamp_s", i * 0.5),
                        rpm = r.optDouble("rpm", 0.0),
                        speedKmh = r.optDouble("speed_kmh", 0.0),
                        coolantC = r.optDouble("coolant_c", 0.0),
                        throttlePct = r.optDouble("throttle_pct", 0.0),
                        mafGps = r.optDouble("maf_gps", 0.0),
                        stftPct = r.optDouble("stft_pct", 0.0),
                        ltftPct = r.optDouble("ltft_pct", 0.0),
                        voltageV = r.optDouble("voltage_v", 0.0)
                    )
                )
            }
            200 to analyzeRows(parsed, label).toString()
        } catch (e: Exception) {
            400 to JSONObject().put("detail", "Invalid JSON payload: ${e.message}").toString()
        }
    }

    private fun handleAnalyzeCsv(bodyText: String, contentType: String): Pair<Int, String> {
        val csvContent = if (contentType.contains("multipart/form-data", ignoreCase = true)) {
            extractMultipartBody(bodyText)
        } else {
            bodyText
        }
        val lines = csvContent.replace("\r\n", "\n").replace("\r", "\n")
            .split("\n")
            .filter { it.isNotBlank() }
        if (lines.size < 2) {
            return 400 to JSONObject().put("detail", "CSV must contain a header and at least one data row").toString()
        }
        val headers = lines[0].split(",").map { it.trim().lowercase(Locale.US) }
        val idx = headers.withIndex().associate { it.value to it.index }
        fun col(parts: List<String>, name: String, fallback: Double = 0.0): Double =
            idx[name]?.let { parts.getOrNull(it)?.trim()?.toDoubleOrNull() } ?: fallback

        val parsed = mutableListOf<RowInput>()
        for (i in 1 until lines.size) {
            val parts = lines[i].split(",")
            parsed.add(
                RowInput(
                    timestampS = col(parts, "timestamp_s", (i - 1) * 0.5),
                    rpm = col(parts, "rpm"),
                    speedKmh = col(parts, "speed_kmh"),
                    coolantC = col(parts, "coolant_c"),
                    throttlePct = col(parts, "throttle_pct"),
                    mafGps = col(parts, "maf_gps"),
                    stftPct = col(parts, "stft_pct"),
                    ltftPct = col(parts, "ltft_pct"),
                    voltageV = col(parts, "voltage_v")
                )
            )
        }
        return 200 to analyzeRows(parsed, "csv_upload").toString()
    }

    private fun analyzeRows(rows: List<RowInput>, label: String): JSONObject {
        val t = thresholdsProvider()
        val rpms = rows.map { it.rpm }
        val rpmMean = rpms.average()
        val rpmStd = stdDev(rpms, rpmMean)
        val idleRpms = rows.filter { it.speedKmh < 2.0 && it.rpm > 300.0 }.map { it.rpm }
        val idleStd = if (idleRpms.size >= 3) stdDev(idleRpms, idleRpms.average()) else 0.0

        val findings = JSONArray()
        var penalty = 0

        val maxCoolant = rows.maxOf { it.coolantC }
        if (maxCoolant >= t.coolantOverheatC) {
            findings.put(finding("COOLANT_OVERHEAT", "Cooling", "high", "Coolant exceeded safe thermal ceiling", maxCoolant))
            penalty += 22
        }
        val validVolts = rows.map { it.voltageV }.filter { it > 1.0 }
        if (validVolts.isNotEmpty()) {
            val minV = validVolts.minOrNull() ?: 14.0
            val maxV = validVolts.maxOrNull() ?: 14.0
            if (minV < t.voltageMinV) {
                findings.put(finding("VOLTAGE_SAG", "Electrical", "high", "Control module voltage dropped below charging threshold", minV))
                penalty += 22
            }
            if (maxV > t.voltageMaxV) {
                findings.put(finding("VOLTAGE_HIGH", "Electrical", "high", "Control module voltage exceeded regulator limit", maxV))
                penalty += 22
            }
        }
        val maxTrim = rows.maxOf { abs(it.stftPct + it.ltftPct) }
        val maxTrimSigned = rows.maxByOrNull { abs(it.stftPct + it.ltftPct) }?.let { it.stftPct + it.ltftPct } ?: 0.0
        if (maxTrim >= t.fuelTrimMaxPct) {
            val id = if (maxTrimSigned >= 0) "LEAN_FUEL_TRIM" else "RICH_FUEL_TRIM"
            val sev = if (maxTrimSigned >= 0) "high" else "medium"
            findings.put(finding(id, "Fuel Trim", sev, "Combined STFT+LTFT exceeded threshold", maxTrimSigned))
            penalty += if (sev == "high") 22 else 12
        }
        if (idleStd > t.idleRpmStdWarn) {
            findings.put(finding("IDLE_RPM_INSTABILITY", "Idle Control", "low", "Idle RPM variance exceeded stability threshold", idleStd))
            penalty += 6
        }

        val anomalies = JSONArray()
        var anomalyCount = 0
        for (r in rows) {
            val trim = r.stftPct + r.ltftPct
            val ruleFlag = r.coolantC >= t.coolantOverheatC ||
                (r.voltageV > 1.0 && (r.voltageV < t.voltageMinV || r.voltageV > t.voltageMaxV)) ||
                abs(trim) >= t.fuelTrimMaxPct
            val zScore = if (rpmStd > 1.0) abs(r.rpm - rpmMean) / rpmStd else 0.0
            val outlierFlag = zScore >= 2.6
            if (ruleFlag || outlierFlag) {
                anomalyCount++
                if (anomalies.length() < 25) {
                    anomalies.put(
                        JSONObject()
                            .put("timestamp_s", round2(r.timestampS))
                            .put("anomaly_score", round2(if (ruleFlag) maxOf(zScore, 1.0) else zScore))
                            .put("ml_flagged", outlierFlag)
                            .put("rule_flagged", ruleFlag)
                            .put("rpm", round2(r.rpm))
                            .put("coolant_c", round2(r.coolantC))
                            .put("voltage_v", round2(r.voltageV))
                            .put("total_fuel_trim_pct", round2(trim))
                    )
                }
            }
        }

        val ratio = anomalyCount.toDouble() / rows.size.coerceAtLeast(1)
        val mlPenalty = minOf(30.0, ratio * 40.0).toInt()
        val score = (100 - penalty - mlPenalty).coerceIn(0, 100)
        val hasHigh = (0 until findings.length()).any { findings.getJSONObject(it).optString("severity") == "high" }
        val status = when {
            hasHigh -> "CRITICAL"
            findings.length() > 0 || ratio >= 0.15 -> "WARNING"
            else -> "HEALTHY"
        }

        return JSONObject()
            .put("model_version", MODEL_VERSION)
            .put("vehicle_health_score", score)
            .put("anomaly_count", anomalyCount)
            .put("anomalies", anomalies)
            .put(
                "summary",
                JSONObject()
                    .put("vehicle_label", label)
                    .put("total_rows", rows.size)
                    .put("windowed_samples", rows.size)
                    .put("hybrid_anomaly_ratio", round2(ratio))
                    .put("overall_status", status)
                    .put("ml_model_active", true)
                    .put("runtime", "android_embedded")
                    .put("rule_findings", findings)
            )
    }

    private fun finding(id: String, subsystem: String, severity: String, msg: String, peak: Double): JSONObject =
        JSONObject()
            .put("rule_id", id)
            .put("subsystem", subsystem)
            .put("severity", severity)
            .put("message", msg)
            .put("peak_value", round2(peak))

    private fun extractMultipartBody(raw: String): String {
        val headerSplit = raw.indexOf("\r\n\r\n")
        val altSplit = raw.indexOf("\n\n")
        val bodyStart = when {
            headerSplit >= 0 -> headerSplit + 4
            altSplit >= 0 -> altSplit + 2
            else -> return raw
        }
        val slice = raw.substring(bodyStart)
        val endIdx = slice.indexOf("\r\n--").takeIf { it >= 0 } ?: slice.indexOf("\n--")
        return if (endIdx >= 0) slice.substring(0, endIdx) else slice
    }

    private fun readLineAscii(inp: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = inp.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString("US-ASCII")
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString("US-ASCII")
    }

    private fun readExact(inp: BufferedInputStream, length: Int): ByteArray {
        val data = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = inp.read(data, offset, length - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == length) data else data.copyOf(offset)
    }

    private fun sendResponse(out: OutputStream, statusCode: Int, statusText: String, contentType: String, body: String) {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $statusCode $statusText\r\n" +
            "Content-Type: $contentType; charset=utf-8\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Content-Type\r\n" +
            "Content-Length: ${bodyBytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.US_ASCII))
        if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
        out.flush()
    }

    private fun stdDev(values: List<Double>, mean: Double): Double {
        if (values.size < 2) return 0.0
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
    }

    private fun round2(v: Double): Double = kotlin.math.round(v * 100.0) / 100.0

    private data class RowInput(
        val timestampS: Double,
        val rpm: Double,
        val speedKmh: Double,
        val coolantC: Double,
        val throttlePct: Double,
        val mafGps: Double,
        val stftPct: Double,
        val ltftPct: Double,
        val voltageV: Double
    )

    companion object {
        const val MODEL_VERSION = "0.1.0"
    }
}
