package com.obd.diagnostics.bt

import java.util.UUID

object ElmProtocol {
    val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    val INIT_COMMANDS = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATSP0")
    val ADAPTER_INFO_COMMANDS = listOf("ATI", "ATDP", "ATDPN", "ATRV")
    val PID_BITMAP_COMMANDS = listOf("0100", "0120", "0140", "0160", "0180", "01A0", "01C0")

    val POLL_SCHEDULE = listOf(
        "010C", "010D", "0111", "0106", "0110", "010C",
        "010D", "0105", "0107", "0142", "010F", "010C"
    )
    val EXTENDED_POLL_PIDS = listOf(
        "0104", "010B", "010E", "0114", "0115", "011F",
        "012F", "0133", "0143", "0144", "0146", "0151", "015C", "015E"
    )
    val BATCH_POLL_GROUPS = listOf(
        listOf("010C", "010D", "0105", "0111", "0110", "0142"),
        listOf("010C", "010D", "0106", "0107", "010F", "0111"),
        listOf("0104", "010B", "010E", "0114", "012F", "015C")
    )

    const val CMD_ADAPTER_ID = "ATI"
    const val CMD_ADAPTER_VOLTS = "ATRV"
    const val CMD_PROTOCOL_DESC = "ATDP"
    const val CMD_GET_PROTOCOL_NUM = "ATDPN"
    const val CMD_HEADER_ON = "ATH1"
    const val CMD_HEADER_OFF = "ATH0"
    const val CMD_BROADCAST_HEADER = "ATSH 7DF"

    const val CMD_MONITOR_STATUS = "0101"
    const val CMD_FREEZE_FRAME_DTC = "020200"
    const val CMD_FREEZE_FRAME_RPM = "020C00"
    const val CMD_FREEZE_FRAME_COOLANT = "020500"
    const val CMD_FREEZE_FRAME_SPEED = "020D00"
    const val CMD_DTC_CONFIRMED = "03"
    const val CMD_CLEAR_DTC = "04"
    const val CMD_MODE05_O2 = "050101"
    const val CMD_OBD_MONITOR_TEST = "0601"
    const val CMD_DTC_PENDING = "07"
    const val CMD_VIN = "0902"
    const val CMD_CAL_ID = "0904"
    const val CMD_CVN = "0906"
    const val CMD_ECU_NAME = "090A"
    const val CMD_DTC_PERMANENT = "0A"

    fun batchPollCommand(pids: List<String>): String {
        val codes = pids
            .map { it.trim().uppercase().replace(" ", "") }
            .filter { it.startsWith("01") && it.length == 4 }
            .distinct()
            .take(6)
            .map { it.substring(2, 4) }
        return if (codes.isEmpty()) "010C" else "01 ${codes.joinToString(" ")}"
    }

    fun isCanProtocol(atdpnResponse: String): Boolean {
        val cleaned = atdpnResponse.trim().uppercase().removePrefix("A")
        return cleaned.isNotEmpty() && cleaned[0] in charArrayOf('6', '7', '8', '9')
    }

    fun shouldFallbackToSingle(raw: String): Boolean {
        val upper = raw.trim().uppercase()
        if (upper.isEmpty()) return true
        return upper.contains("?") ||
            upper.contains("NO DATA") ||
            upper.contains("UNABLE TO CONNECT") ||
            upper.contains("CAN ERROR") ||
            upper.contains("BUS ERROR") ||
            upper.contains("DATA ERROR")
    }
}
