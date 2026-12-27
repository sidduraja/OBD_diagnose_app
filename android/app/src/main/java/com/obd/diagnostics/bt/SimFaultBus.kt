package com.obd.diagnostics.bt

import java.util.concurrent.CopyOnWriteArraySet
import kotlin.random.Random

object SimFaultBus {
    private val active = CopyOnWriteArraySet<String>()

    fun setEnabled(code: String, enabled: Boolean) {
        val normalized = code.trim().uppercase()
        if (normalized.isEmpty()) return
        if (enabled) active.add(normalized) else active.remove(normalized)
    }

    fun isEnabled(code: String): Boolean = active.contains(code.trim().uppercase())

    fun activeCodes(): List<String> = active.sorted()

    fun clearAll() {
        active.clear()
    }

    fun buildMode03Response(): String {
        val codes = activeCodes()
        if (codes.isEmpty()) return "43 00"

        val pairs = mutableListOf<String>()
        for (code in codes) {
            val encoded = encodeDtc(code) ?: continue
            pairs.add(encoded)
        }
        if (pairs.isEmpty()) return "43 00"
        return "43 %02X %s".format(pairs.size, pairs.joinToString(" "))
    }

    fun adjustCoolant(base: Double): Double =
        if (isEnabled("P0217")) maxOf(base, 118.0) else base

    fun adjustVoltage(base: Double): Double =
        if (isEnabled("P0562")) minOf(base, 10.6) else base

    fun adjustFuelTrim(base: Double): Double =
        if (isEnabled("P0171")) maxOf(base, 35.0).coerceAtMost(35.0) else base

    fun adjustRpm(base: Double, rng: Random = Random.Default): Double =
        if (isEnabled("P0300")) maxOf(450.0, base + rng.nextDouble(-180.0, 180.0)) else base

    private fun encodeDtc(code: String): String? {
        if (code.length != 5) return null
        val catBits = when (code[0]) {
            'P' -> 0
            'C' -> 1
            'B' -> 2
            'U' -> 3
            else -> return null
        }
        val d1 = code[1].digitToIntOrNull(16) ?: return null
        val d2 = code[2].digitToIntOrNull(16) ?: return null
        val b2 = code.substring(3, 5).toIntOrNull(16) ?: return null
        if (d1 !in 0..3) return null
        val b1 = (catBits shl 6) or (d1 shl 4) or (d2 and 0x0F)
        return "%02X %02X".format(b1, b2)
    }
}
