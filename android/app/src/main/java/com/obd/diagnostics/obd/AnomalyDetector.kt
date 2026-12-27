package com.obd.diagnostics.obd

import kotlin.math.abs
import kotlin.math.sqrt

data class AnomalyAlert(
    val severity: String,
    val ruleName: String,
    val reason: String,
    val timestampMs: Long
)

data class HealthReport(
    val score: Int,
    val status: String,
    val alerts: List<AnomalyAlert>
)

data class CorrelationPair(
    val label: String,
    val r: Double?
)

data class TelemetrySample(
    val rpm: Double,
    val speedKmh: Double,
    val coolantC: Double,
    val throttlePct: Double,
    val mafGps: Double,
    val stftPct: Double,
    val ltftPct: Double,
    val voltageV: Double,
    val timestampMs: Long
)

class AnomalyDetector(private val windowSize: Int = 20) {
    private val samples = ArrayDeque<TelemetrySample>()
    private val maxCorrelationBuffer = 120
    private val corrBuffer = ArrayDeque<TelemetrySample>()

    private var coolantCritC: Double = 108.0
    private var voltageWarnMinV: Double = 12.2
    private var voltageWarnMaxV: Double = 15.0
    private var trimCritPct: Double = 25.0
    private var rpmStdCrit: Double = 110.0

    fun applySyncedThresholds(
        coolantOverheatC: Double = 108.0,
        voltageMinV: Double = 12.2,
        voltageMaxV: Double = 15.0,
        fuelTrimMaxPct: Double = 25.0,
        idleRpmStdWarn: Double = 110.0
    ) {
        coolantCritC = coolantOverheatC
        voltageWarnMinV = voltageMinV
        voltageWarnMaxV = voltageMaxV
        trimCritPct = fuelTrimMaxPct
        rpmStdCrit = idleRpmStdWarn
    }

    fun reset() {
        samples.clear()
        corrBuffer.clear()
    }

    fun evaluate(sample: TelemetrySample): HealthReport {
        samples.addLast(sample)
        while (samples.size > windowSize) samples.removeFirst()

        corrBuffer.addLast(sample)
        while (corrBuffer.size > maxCorrelationBuffer) corrBuffer.removeFirst()

        val alerts = mutableListOf<AnomalyAlert>()
        var penalty = 0
        val ts = sample.timestampMs

        val maxCoolant = samples.maxOfOrNull { it.coolantC } ?: sample.coolantC
        if (maxCoolant >= coolantCritC) {
            alerts.add(
                AnomalyAlert(
                    severity = "CRITICAL",
                    ruleName = "Coolant Overheat",
                    reason = "Coolant reached %.1f°C (>= %.0f°C)".format(maxCoolant, coolantCritC),
                    timestampMs = ts
                )
            )
            penalty += 35
        } else if (maxCoolant >= 100.0) {
            alerts.add(
                AnomalyAlert(
                    severity = "WARN",
                    ruleName = "Coolant Elevated",
                    reason = "Coolant at %.1f°C (>= 100°C)".format(maxCoolant),
                    timestampMs = ts
                )
            )
            penalty += 15
        }

        val validVoltages = samples.map { it.voltageV }.filter { it > 1.0 }
        if (validVoltages.isNotEmpty()) {
            val minV = validVoltages.minOrNull() ?: sample.voltageV
            val maxV = validVoltages.maxOrNull() ?: sample.voltageV
            if (minV < 11.4) {
                alerts.add(
                    AnomalyAlert(
                        severity = "CRITICAL",
                        ruleName = "Low System Voltage",
                        reason = "Battery/alternator dropped to %.2fV".format(minV),
                        timestampMs = ts
                    )
                )
                penalty += 30
            } else if (minV < voltageWarnMinV) {
                alerts.add(
                    AnomalyAlert(
                        severity = "WARN",
                        ruleName = "Weak Charging Voltage",
                        reason = "Voltage dipped to %.2fV (< %.1fV)".format(minV, voltageWarnMinV),
                        timestampMs = ts
                    )
                )
                penalty += 15
            } else if (maxV > voltageWarnMaxV) {
                alerts.add(
                    AnomalyAlert(
                        severity = "WARN",
                        ruleName = "Overcharging Voltage",
                        reason = "Voltage spiked to %.2fV (> %.1fV)".format(maxV, voltageWarnMaxV),
                        timestampMs = ts
                    )
                )
                penalty += 15
            }
        }

        val totalTrim = sample.stftPct + sample.ltftPct
        if (abs(totalTrim) >= trimCritPct) {
            val dir = if (totalTrim > 0) "lean" else "rich"
            alerts.add(
                AnomalyAlert(
                    severity = "CRITICAL",
                    ruleName = "Severe Fuel Trim Drift",
                    reason = "Combined trim %.1f%% (%s)".format(totalTrim, dir),
                    timestampMs = ts
                )
            )
            penalty += 25
        } else if (abs(totalTrim) >= 15.0) {
            val dir = if (totalTrim > 0) "lean" else "rich"
            alerts.add(
                AnomalyAlert(
                    severity = "WARN",
                    ruleName = "Elevated Fuel Trim",
                    reason = "Combined trim %.1f%% (%s)".format(totalTrim, dir),
                    timestampMs = ts
                )
            )
            penalty += 12
        }

        val recentRpms = samples.takeLast(8).filter { it.rpm > 300.0 }.map { it.rpm }
        if (recentRpms.size >= 5) {
            val meanRpm = recentRpms.average()
            val rpmStd = stdDev(recentRpms, meanRpm)
            if (meanRpm < 1300.0 && rpmStd > rpmStdCrit) {
                alerts.add(
                    AnomalyAlert(
                        severity = "CRITICAL",
                        ruleName = "Idle RPM Instability",
                        reason = "Rough idle jitter ±%.0f RPM".format(rpmStd),
                        timestampMs = ts
                    )
                )
                penalty += 22
            } else if (meanRpm < 1300.0 && rpmStd > 65.0) {
                alerts.add(
                    AnomalyAlert(
                        severity = "WARN",
                        ruleName = "Minor RPM Jitter",
                        reason = "Idle variance ±%.0f RPM".format(rpmStd),
                        timestampMs = ts
                    )
                )
                penalty += 10
            }
        }

        val ratios = samples
            .filter { it.rpm > 700.0 && it.mafGps > 0.1 }
            .map { it.mafGps / (it.rpm / 1000.0) }
        if (ratios.size >= 5) {
            val avgRatio = ratios.average()
            if (avgRatio < 0.8 || avgRatio > 18.0) {
                alerts.add(
                    AnomalyAlert(
                        severity = "WARN",
                        ruleName = "MAF-to-RPM Drift",
                        reason = "Unusual airflow ratio %.2f g/s per 1k RPM".format(avgRatio),
                        timestampMs = ts
                    )
                )
                penalty += 10
            }
        }

        val score = (100 - penalty).coerceIn(0, 100)
        val status = when {
            alerts.any { it.severity == "CRITICAL" } -> "CRITICAL"
            alerts.any { it.severity == "WARN" } -> "WARN"
            else -> "OK"
        }

        return HealthReport(
            score = score,
            status = status,
            alerts = alerts
        )
    }

    fun computeCorrelations(): List<CorrelationPair> {
        val list = corrBuffer.toList()
        return listOf(
            CorrelationPair("RPM vs. MAF", pearson(list.map { it.rpm }, list.map { it.mafGps })),
            CorrelationPair("Throttle vs. Speed", pearson(list.map { it.throttlePct }, list.map { it.speedKmh })),
            CorrelationPair("RPM vs. Voltage", pearson(list.map { it.rpm }, list.map { it.voltageV }))
        )
    }

    private fun stdDev(values: List<Double>, mean: Double): Double {
        if (values.size < 2) return 0.0
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        return sqrt(variance)
    }

    private fun pearson(xs: List<Double>, ys: List<Double>): Double? {
        if (xs.size < 6 || xs.size != ys.size) return null
        val meanX = xs.average()
        val meanY = ys.average()
        var num = 0.0
        var denX = 0.0
        var denY = 0.0
        for (i in xs.indices) {
            val dx = xs[i] - meanX
            val dy = ys[i] - meanY
            num += dx * dy
            denX += dx * dx
            denY += dy * dy
        }
        val denom = sqrt(denX * denY)
        if (denom < 1e-9) return null
        return (num / denom).coerceIn(-1.0, 1.0)
    }
}
