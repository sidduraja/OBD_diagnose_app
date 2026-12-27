package com.obd.diagnostics.data

import android.content.Context
import android.os.Environment
import com.obd.diagnostics.bt.ReplayRow
import com.obd.diagnostics.bt.ReplayTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class RemoteResult(
    val ok: Boolean,
    val message: String,
    val downloadedFile: File? = null,
    val replayRows: List<ReplayRow> = emptyList()
)

data class AiApiResult(
    val answer: String?,
    val statusMessage: String
)

object RemoteSyncManager {
    suspend fun uploadFile(
        endpointUrl: String,
        file: File,
        mimeType: String = "text/csv",
        authToken: String = "",
        usePutRaw: Boolean = false
    ): RemoteResult = withContext(Dispatchers.IO) {
        val cleanUrl = endpointUrl.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            return@withContext RemoteResult(false, "Enter a valid http:// or https:// upload URL")
        }
        if (!file.exists()) {
            return@withContext RemoteResult(false, "Export file not found: ${file.name}")
        }

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 20000
                doOutput = true
                if (authToken.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${authToken.trim()}")
                }
            }

            if (usePutRaw) {
                conn.requestMethod = "PUT"
                conn.setRequestProperty("Content-Type", mimeType)
                conn.setRequestProperty("X-Filename", file.name)
                conn.outputStream.use { out ->
                    file.inputStream().use { inp -> inp.copyTo(out) }
                }
            } else {
                val boundary = "----ObdDiag${System.currentTimeMillis()}"
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                DataOutputStream(conn.outputStream).use { out ->
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"${file.name}\"\r\n")
                    out.writeBytes("Content-Type: $mimeType\r\n\r\n")
                    file.inputStream().use { inp -> inp.copyTo(out) }
                    out.writeBytes("\r\n--$boundary--\r\n")
                    out.flush()
                }
            }

            val code = conn.responseCode
            if (code in 200..299) {
                RemoteResult(true, "Uploaded ${file.name} (HTTP $code)")
            } else {
                val errBody = runCatching { conn.errorStream?.bufferedReader()?.readText()?.take(120) }.getOrNull().orEmpty()
                RemoteResult(false, "Upload failed (HTTP $code) $errBody".trim())
            }
        } catch (e: Exception) {
            RemoteResult(false, "Upload error: ${e.message ?: "network failure"}")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun downloadCsv(
        context: Context,
        sourceUrl: String,
        authToken: String = ""
    ): RemoteResult = withContext(Dispatchers.IO) {
        val cleanUrl = sourceUrl.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            return@withContext RemoteResult(false, "Enter a valid http:// or https:// CSV URL")
        }

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 20000
                if (authToken.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${authToken.trim()}")
                }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext RemoteResult(false, "Download failed (HTTP $code)")
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty()) {
                return@withContext RemoteResult(false, "Downloaded file is empty")
            }

            val inferredName = cleanUrl.substringBefore("?").substringAfterLast("/")
                .takeIf { it.endsWith(".csv", ignoreCase = true) }
                ?: "remote_obd_${System.currentTimeMillis()}.csv"

            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
            dir.mkdirs()
            val outFile = File(dir, inferredName)
            outFile.writeBytes(bytes)

            val savedLoc = CsvExporter.saveCopyToDownloads(context, inferredName, "text/csv", bytes)
                ?: outFile.absolutePath
            val parsedRows = runCatching {
                ReplayTransport.parseCsv(ByteArrayInputStream(bytes))
            }.getOrDefault(emptyList())

            RemoteResult(
                ok = true,
                message = "Downloaded to $savedLoc (${parsedRows.size} replay rows)",
                downloadedFile = outFile,
                replayRows = parsedRows
            )
        } catch (e: Exception) {
            RemoteResult(false, "Download error: ${e.message ?: "network failure"}")
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun askRemoteAi(
        endpointUrl: String,
        apiKey: String,
        modelName: String,
        systemContext: String,
        userQuestion: String
    ): String? = askRemoteAiWithStatus(endpointUrl, apiKey, modelName, systemContext, userQuestion).answer

    suspend fun askRemoteAiWithStatus(
        endpointUrl: String,
        apiKey: String,
        modelName: String,
        systemContext: String,
        userQuestion: String
    ): AiApiResult = withContext(Dispatchers.IO) {
        val cleanUrl = endpointUrl.trim()
        if (cleanUrl.isEmpty() || (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://"))) {
            return@withContext AiApiResult(null, "No AI API URL configured — using offline AI Mechanic")
        }
        if (apiKey.isBlank() && !cleanUrl.contains("127.0.0.1") && !cleanUrl.contains("localhost")) {
            return@withContext AiApiResult(null, "Missing API key — paste your key in AI API Setup")
        }
        var conn: HttpURLConnection? = null
        try {
            val payload = JSONObject().apply {
                put("model", modelName.ifBlank { "gemini-2.0-flash" })
                put("temperature", 0.3)
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemContext))
                    put(JSONObject().put("role", "user").put("content", userQuestion))
                })
                put("max_tokens", 700)
            }
            conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 25000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
                }
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errDetail = runCatching {
                    conn.errorStream?.bufferedReader()?.use { it.readText() }?.take(140)
                }.getOrNull().orEmpty()
                val hint = when (code) {
                    401, 403 -> "Invalid API key / unauthorized"
                    404 -> "Endpoint URL or model not found"
                    429 -> "Rate limit / quota exceeded"
                    else -> "HTTP $code"
                }
                return@withContext AiApiResult(null, "AI API error ($hint) ${errDetail.replace("\n", " ")}".trim())
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val choices = json.optJSONArray("choices")
                ?: return@withContext AiApiResult(null, "AI API returned unexpected JSON format")
            if (choices.length() == 0) {
                return@withContext AiApiResult(null, "AI API returned empty choices")
            }
            val content = choices.getJSONObject(0).getJSONObject("message").optString("content").trim()
            if (content.isEmpty()) {
                AiApiResult(null, "AI API returned empty text")
            } else {
                AiApiResult(content, "Connected • Answered by ${modelName.ifBlank { "AI API" }}")
            }
        } catch (e: Exception) {
            AiApiResult(null, "AI API unreachable: ${e.message ?: "network error"}")
        } finally {
            conn?.disconnect()
        }
    }
}
