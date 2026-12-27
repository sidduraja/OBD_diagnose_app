package com.obd.diagnostics

import com.obd.diagnostics.data.EmbeddedApiServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class EmbeddedApiServerTest {
    private lateinit var server: EmbeddedApiServer
    private lateinit var baseUrl: String

    @Before
    fun setUp() {
        server = EmbeddedApiServer(port = 0)
        val started = server.start()
        assertNotNull(started)
        baseUrl = started!!
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun healthAndThresholdsRespondOverLocalHttp() {
        val health = get("$baseUrl/health")
        assertEquals(200, health.first)
        val hJson = JSONObject(health.second)
        assertEquals("ok", hJson.getString("status"))
        assertEquals("0.1.0", hJson.getString("model_version"))
        assertEquals("android_embedded", hJson.getString("runtime"))

        val thresh = get("$baseUrl/thresholds")
        assertEquals(200, thresh.first)
        val tJson = JSONObject(thresh.second)
        assertTrue(tJson.has("coolant_overheat_c"))
        assertTrue(tJson.has("voltage_min_v"))
        assertTrue(tJson.has("fuel_trim_max_pct"))
    }

    @Test
    fun analyzeBatchDetectsFaultsVersusHealthy() {
        val healthyRows = JSONArray()
        val faultyRows = JSONArray()
        for (i in 0 until 12) {
            healthyRows.put(
                JSONObject()
                    .put("timestamp_s", i * 0.5)
                    .put("rpm", 820.0)
                    .put("speed_kmh", 0.0)
                    .put("coolant_c", 86.0)
                    .put("voltage_v", 14.1)
                    .put("stft_pct", 0.5)
                    .put("ltft_pct", 0.4)
            )
            faultyRows.put(
                JSONObject()
                    .put("timestamp_s", i * 0.5)
                    .put("rpm", if (i % 2 == 0) 650.0 else 1080.0)
                    .put("speed_kmh", 0.0)
                    .put("coolant_c", 116.0)
                    .put("voltage_v", 10.6)
                    .put("stft_pct", 18.0)
                    .put("ltft_pct", 12.0)
            )
        }
        val hRes = post("$baseUrl/analyze-batch", "application/json", JSONObject().put("rows", healthyRows).toString())
        assertEquals(200, hRes.first)
        val hScore = JSONObject(hRes.second).getInt("vehicle_health_score")

        val fRes = post("$baseUrl/analyze-batch", "application/json", JSONObject().put("rows", faultyRows).toString())
        assertEquals(200, fRes.first)
        val fJson = JSONObject(fRes.second)
        assertTrue(fJson.getInt("anomaly_count") > 0)
        assertTrue(fJson.getInt("vehicle_health_score") < hScore)
    }

    @Test
    fun analyzeCsvRespondsWithReport() {
        val csv = """
            timestamp_s,rpm,speed_kmh,coolant_c,voltage_v,stft_pct,ltft_pct
            0.0,850,0,112,10.9,16,12
            0.5,900,0,113,10.8,17,12
        """.trimIndent()
        val res = post("$baseUrl/analyze-csv", "text/csv", csv)
        assertEquals(200, res.first)
        val json = JSONObject(res.second)
        assertEquals("0.1.0", json.getString("model_version"))
        assertTrue(json.getInt("anomaly_count") >= 2)
    }

    private fun get(url: String): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3000
            readTimeout = 3000
        }
        return try {
            conn.responseCode to conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun post(url: String, contentType: String, body: String): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 3000
            readTimeout = 3000
            setRequestProperty("Content-Type", contentType)
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return try {
            conn.responseCode to conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
