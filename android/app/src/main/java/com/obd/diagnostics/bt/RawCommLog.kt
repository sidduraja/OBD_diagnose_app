package com.obd.diagnostics.bt

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque

data class RawCommEntry(
    val timestampMs: Long,
    val command: String,
    val response: String,
    val latencyMs: Long,
    val source: String,
    val status: String
)

object RawCommLog {
    private const val MAX_ENTRIES = 600
    private val entries = ConcurrentLinkedDeque<RawCommEntry>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun record(command: String, response: String, latencyMs: Long) {
        val cmd = command.trim().uppercase()
        val source = if (cmd.startsWith("AT")) "ADAPTER" else "ECU"
        val upperResp = response.uppercase()
        val status = when {
            upperResp.isBlank() ||
                upperResp.contains("NO DATA") ||
                upperResp.contains("UNABLE TO CONNECT") ||
                upperResp.contains("ERROR") ||
                upperResp.trim() == "?" -> "ERROR"
            else -> "OK"
        }
        entries.addFirst(
            RawCommEntry(
                timestampMs = System.currentTimeMillis(),
                command = cmd,
                response = response.replace("\r", " ").replace("\n", " | ").trim(),
                latencyMs = latencyMs,
                source = source,
                status = status
            )
        )
        while (entries.size > MAX_ENTRIES) {
            entries.pollLast()
        }
    }

    fun snapshot(limit: Int = 200): List<RawCommEntry> = entries.take(limit)

    fun filter(query: String, onlyErrors: Boolean = false, sourceFilter: String = "ALL"): List<RawCommEntry> {
        val q = query.trim().uppercase()
        return entries.filter { e ->
            val matchErr = !onlyErrors || e.status == "ERROR"
            val matchSrc = sourceFilter == "ALL" || e.source == sourceFilter
            val matchQ = q.isEmpty() ||
                e.command.contains(q) ||
                e.response.uppercase().contains(q) ||
                e.source.contains(q)
            matchErr && matchSrc && matchQ
        }
    }

    fun clear() {
        entries.clear()
    }

    fun formatForExport(redactVin: Boolean, knownVin: String = ""): String {
        val sb = StringBuilder()
        val ordered = entries.toList().reversed()
        val vinClean = knownVin.trim().uppercase()
        for (e in ordered) {
            var resp = e.response
            if (redactVin) {
                if (e.command == "0902" || resp.startsWith("4902") || resp.startsWith("49 02")) {
                    resp = "[REDACTED_VIN]"
                } else if (vinClean.length >= 6 && resp.uppercase().contains(vinClean)) {
                    resp = resp.replace(vinClean, "[REDACTED_VIN]", ignoreCase = true)
                }
            }
            val ts = synchronized(timeFmt) { timeFmt.format(Date(e.timestampMs)) }
            sb.append("[$ts] [${e.source}] [${e.status}] (${e.latencyMs}ms) TX: ${e.command} -> RX: $resp\n")
        }
        return sb.toString()
    }
}
