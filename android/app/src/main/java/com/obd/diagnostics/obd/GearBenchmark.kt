package com.obd.diagnostics.obd

data class GearStats(
    val gear: Int,
    val samples: Int = 0,
    val minRpm: Double = 0.0,
    val maxRpm: Double = 0.0,
    val avgRpm: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val avgLoadPct: Double = 0.0,
    val avgFuelLph: Double = 0.0,
    val avgKmPerL: Double = 0.0
)

data class GearPullBenchmark(
    val id: String,
    val label: String,
    val targetGear: Int,
    val startSpeedKmh: Double,
    val endSpeedKmh: Double,
    val status: String = "WAITING",
    val lastTimeS: Double? = null,
    val bestTimeS: Double? = null,
    val peakRpm: Double = 0.0,
    val avgLoadPct: Double = 0.0,
    val fuelUsedMl: Double = 0.0
)

data class GearSnapshot(
    val estimatedGear: String,
    val rpmPerKmhRatio: Double,
    val perGearStats: List<GearStats>,
    val benchmarks: List<GearPullBenchmark>
)

class GearBenchmarkEngine {
    private data class GearAcc(
        var samples: Int = 0,
        var minRpm: Double = Double.MAX_VALUE,
        var maxRpm: Double = 0.0,
        var rpmSum: Double = 0.0,
        var maxSpeed: Double = 0.0,
        var loadSum: Double = 0.0,
        var fuelLphSum: Double = 0.0,
        var kmLSum: Double = 0.0,
        var kmLCount: Int = 0
    )

    private data class PullDef(
        val id: String,
        val label: String,
        val gear: Int,
        val startSpeed: Double,
        val endSpeed: Double,
        var armed: Boolean = false,
        var startMs: Long = 0L,
        var peakRpm: Double = 0.0,
        var loadSum: Double = 0.0,
        var loadCount: Int = 0,
        var fuelL: Double = 0.0,
        var lastTimeS: Double? = null,
        var bestTimeS: Double? = null,
        var status: String = "WAITING"
    )

    private val gearAccs = (1..6).associateWith { GearAcc() }.toMutableMap()
    private val pulls = mutableListOf(
        PullDef("g1_0_30", "1st Gear  0→30 km/h", 1, 2.0, 30.0),
        PullDef("g2_20_60", "2nd Gear 20→60 km/h", 2, 20.0, 60.0),
        PullDef("g3_30_80", "3rd Gear 30→80 km/h", 3, 30.0, 80.0),
        PullDef("g4_40_100", "4th Gear 40→100 km/h", 4, 40.0, 100.0),
        PullDef("g5_60_100", "5th Gear 60→100 km/h", 5, 60.0, 100.0)
    )

    fun reset() {
        gearAccs.clear()
        for (g in 1..6) gearAccs[g] = GearAcc()
        for (p in pulls) {
            p.armed = false
            p.startMs = 0L
            p.peakRpm = 0.0
            p.loadSum = 0.0
            p.loadCount = 0
            p.fuelL = 0.0
            p.lastTimeS = null
            p.bestTimeS = null
            p.status = "WAITING"
        }
    }

    fun estimateGear(rpm: Double, speedKmh: Double): Pair<Int, Double> {
        if (speedKmh < 2.0 || rpm < 450.0) return 0 to 0.0
        val ratio = rpm / speedKmh
        val gear = when {
            ratio >= 98.0 -> 1
            ratio >= 62.0 -> 2
            ratio >= 44.0 -> 3
            ratio >= 34.0 -> 4
            ratio >= 27.0 -> 5
            else -> 6
        }
        return gear to ratio
    }

    fun update(
        nowMs: Long,
        dtS: Double,
        rpm: Double,
        speedKmh: Double,
        loadPct: Double,
        fuelLph: Double,
        instKmPerL: Double
    ): GearSnapshot {
        val (gear, ratio) = estimateGear(rpm, speedKmh)
        if (gear in 1..6) {
            val acc = gearAccs.getOrPut(gear) { GearAcc() }
            acc.samples++
            if (rpm < acc.minRpm) acc.minRpm = rpm
            if (rpm > acc.maxRpm) acc.maxRpm = rpm
            acc.rpmSum += rpm
            if (speedKmh > acc.maxSpeed) acc.maxSpeed = speedKmh
            acc.loadSum += loadPct
            acc.fuelLphSum += fuelLph
            if (instKmPerL > 0.1 && instKmPerL < 80.0) {
                acc.kmLSum += instKmPerL
                acc.kmLCount++
            }
        }

        val dFuelL = (fuelLph / 3600.0) * dtS
        for (p in pulls) {
            if (speedKmh <= p.startSpeed) {
                p.armed = true
                p.startMs = 0L
                p.peakRpm = 0.0
                p.loadSum = 0.0
                p.loadCount = 0
                p.fuelL = 0.0
                p.status = "ARMED"
            } else if (p.armed && p.startMs == 0L && speedKmh > p.startSpeed + 0.5) {
                p.startMs = nowMs
                p.peakRpm = rpm
                p.loadSum = loadPct
                p.loadCount = 1
                p.fuelL = dFuelL
                p.status = "TIMING"
            } else if (p.armed && p.startMs > 0L) {
                if (rpm > p.peakRpm) p.peakRpm = rpm
                p.loadSum += loadPct
                p.loadCount++
                p.fuelL += dFuelL
                if (speedKmh >= p.endSpeed) {
                    val elapsed = ((nowMs - p.startMs) / 1000.0).coerceAtLeast(0.1)
                    p.lastTimeS = elapsed
                    if (p.bestTimeS == null || elapsed < p.bestTimeS!!) {
                        p.bestTimeS = elapsed
                    }
                    p.armed = false
                    p.startMs = 0L
                    p.status = "DONE"
                } else if (nowMs - p.startMs > 45_000L) {
                    p.armed = false
                    p.startMs = 0L
                    p.status = "TIMEOUT"
                }
            }
        }

        val statsList = (1..6).map { g ->
            val acc = gearAccs[g] ?: GearAcc()
            if (acc.samples == 0) {
                GearStats(gear = g)
            } else {
                GearStats(
                    gear = g,
                    samples = acc.samples,
                    minRpm = acc.minRpm,
                    maxRpm = acc.maxRpm,
                    avgRpm = acc.rpmSum / acc.samples,
                    maxSpeedKmh = acc.maxSpeed,
                    avgLoadPct = acc.loadSum / acc.samples,
                    avgFuelLph = acc.fuelLphSum / acc.samples,
                    avgKmPerL = if (acc.kmLCount > 0) acc.kmLSum / acc.kmLCount else 0.0
                )
            }
        }

        val pullList = pulls.map { p ->
            GearPullBenchmark(
                id = p.id,
                label = p.label,
                targetGear = p.gear,
                startSpeedKmh = p.startSpeed,
                endSpeedKmh = p.endSpeed,
                status = p.status,
                lastTimeS = p.lastTimeS,
                bestTimeS = p.bestTimeS,
                peakRpm = p.peakRpm,
                avgLoadPct = if (p.loadCount > 0) p.loadSum / p.loadCount else 0.0,
                fuelUsedMl = p.fuelL * 1000.0
            )
        }

        val label = if (gear == 0) "N/Idle" else "G$gear"
        return GearSnapshot(
            estimatedGear = label,
            rpmPerKmhRatio = ratio,
            perGearStats = statsList,
            benchmarks = pullList
        )
    }
}
