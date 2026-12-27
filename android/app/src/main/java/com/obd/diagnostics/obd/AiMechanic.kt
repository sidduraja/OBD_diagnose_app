package com.obd.diagnostics.obd

import com.obd.diagnostics.data.RepairRecordEntity
import com.obd.diagnostics.data.VehicleProfile
import java.util.Locale
import kotlin.math.abs

data class AiContext(
    val profile: VehicleProfile,
    val rpm: Double,
    val speedKmh: Double,
    val coolantC: Double,
    val voltageV: Double,
    val totalTrimPct: Double,
    val avgKmPerL: Double,
    val idleCostInr: Double,
    val supportedPidCount: Int,
    val dtcs: List<DtcEntry>,
    val freezeFrame: FreezeFrameData?,
    val alerts: List<AnomalyAlert>,
    val recentRepairs: List<RepairRecordEntity>,
    val throttlePct: Double = 0.0,
    val engineLoadPct: Double = 0.0,
    val brakeEstPct: Double = 0.0,
    val fuelRateLph: Double = 0.0,
    val estimatedGear: String = "N/Idle",
    val best0To60S: Double? = null,
    val best0To100S: Double? = null,
    val gearPullSummary: String = "",
    val readinessSummary: String = "",
    val correlationsSummary: String = ""
)

object AiMechanic {
    val quickPrompts = listOf(
        "Why is my engine running rough?",
        "Is my engine running rich or lean?",
        "How can I safely tune this car?",
        "Why is my fuel economy low?",
        "Is my coolant temperature abnormal?",
        "Check battery & charging health"
    )

    fun buildSystemContext(ctx: AiContext): String = buildString {
        append("You are an expert automotive OBD-II diagnostic engineer and performance-tuning advisor. ")
        append("Answer whatever the user asks—diagnostics, tuning, maintenance, fuel economy, benchmarks, or general questions. ")
        append("When discussing the vehicle, clearly separate CONFIRMED FAULTS (DTCs) from HYPOTHESES (sensor patterns) and give a prioritized action plan (Critical -> Maintenance -> Tuning/Upgrades). ")
        append("Never claim a part is defective from a single reading or recommend disabling emissions/safety systems.\n\n")
        append("=== LIVE VEHICLE TELEMETRY ===\n")
        append("Vehicle: ${ctx.profile.displayName()} | Fuel: ${ctx.profile.fuelTypeName} | Trans: ${ctx.profile.transmission.ifBlank { "auto/unknown" }} | Engine: ${ctx.profile.engineCapacity.ifBlank { "unknown" }}\n")
        append("Sensors: RPM=%.0f, Speed=%.0f km/h, Gear=%s, Load=%.1f%%, Throttle=%.1f%%, BrakesEst=%.0f%%, Coolant=%.1f°C, Voltage=%.2fV, FuelTrim=%+.1f%%\n".format(
            Locale.US, ctx.rpm, ctx.speedKmh, ctx.estimatedGear, ctx.engineLoadPct, ctx.throttlePct, ctx.brakeEstPct, ctx.coolantC, ctx.voltageV, ctx.totalTrimPct
        ))
        append("Fuel: Rate=%.2f L/h, Avg=%.1f km/L, IdleWaste=₹%.2f | Supported PIDs=%d\n".format(
            Locale.US, ctx.fuelRateLph, ctx.avgKmPerL, ctx.idleCostInr, ctx.supportedPidCount
        ))
        val t60 = ctx.best0To60S?.let { "%.2fs".format(Locale.US, it) } ?: "--"
        val t100 = ctx.best0To100S?.let { "%.2fs".format(Locale.US, it) } ?: "--"
        append("Benchmarks: 0-60=$t60, 0-100=$t100${if (ctx.gearPullSummary.isNotBlank()) " | ${ctx.gearPullSummary}" else ""}\n")
        append("DTCs: ${if (ctx.dtcs.isEmpty()) "None" else ctx.dtcs.joinToString(", ") { "${it.code}(${it.status})" }}\n")
        if (ctx.readinessSummary.isNotBlank()) append("Readiness: ${ctx.readinessSummary}\n")
        ctx.freezeFrame?.let { ff ->
            if (ff.dtcCode != null) {
                append("Freeze Frame: ${ff.dtcCode} @ %.0f RPM, %.0f°C, %.0f km/h\n".format(Locale.US, ff.rpm ?: 0.0, ff.coolantC ?: 0.0, ff.speedKmh ?: 0.0))
            }
        }
        if (ctx.alerts.isNotEmpty()) {
            append("Active Alerts: ${ctx.alerts.joinToString("; ") { "${it.severity} ${it.ruleName} (${it.reason})" }}\n")
        }
        if (ctx.correlationsSummary.isNotBlank()) {
            append("Correlations: ${ctx.correlationsSummary}\n")
        }
        if (ctx.recentRepairs.isNotEmpty()) {
            append("Recent Repairs: ${ctx.recentRepairs.take(5).joinToString("; ") { "${it.title} (₹${it.costInr.toInt()})" }}\n")
        }
    }

    fun generateFullCarReport(ctx: AiContext): String = buildString {
        append("=== FULL CAR STATUS & ACTION PLAN ===\n")
        append("Vehicle: ${ctx.profile.displayName()} (${ctx.profile.fuelTypeName})\n")
        append("Live: %.0f RPM | %.0f km/h | %s | Load %.0f%% | Throttle %.0f%% | Brakes %.0f%%\n".format(
            Locale.US, ctx.rpm, ctx.speedKmh, ctx.estimatedGear, ctx.engineLoadPct, ctx.throttlePct, ctx.brakeEstPct
        ))
        append("Health Inputs: Coolant %.1f°C | Voltage %.2fV | Fuel Trim %+.1f%% | %.2f L/h | Avg %.1f km/L\n\n".format(
            Locale.US, ctx.coolantC, ctx.voltageV, ctx.totalTrimPct, ctx.fuelRateLph, ctx.avgKmPerL
        ))

        append("1) CONFIRMED ISSUES (DTCs):\n")
        if (ctx.dtcs.isEmpty()) {
            append("• None detected in current scan.\n\n")
        } else {
            for (d in ctx.dtcs) {
                val info = DtcCatalog.lookup(d.code)
                append("• ${info.code} [${d.status.uppercase()} • ${info.severity}]: ${info.title}\n  Causes: ${info.likelyCauses}\n")
            }
            append("\n")
        }

        append("2) LIVE SENSOR ALERTS:\n")
        if (ctx.alerts.isEmpty()) {
            append("• All monitored live sensors are within normal thresholds.\n\n")
        } else {
            for (a in ctx.alerts) {
                append("• [${a.severity}] ${a.ruleName} — ${a.reason}\n")
            }
            append("\n")
        }

        append("3) WHAT NEEDS TO BE DONE (PRIORITY ORDER):\n")
        var step = 1
        if (ctx.coolantC >= 106.0) {
            append("${step++}. [CRITICAL] Cooling check: verify coolant level, radiator fan, and thermostat before driving hard.\n")
        }
        if (ctx.voltageV in 1.0..12.1) {
            append("${step++}. [CRITICAL] Electrical check: battery load test, alternator charge output, and ground straps.\n")
        }
        if (abs(ctx.totalTrimPct) >= 12.0) {
            val dir = if (ctx.totalTrimPct > 0) "lean" else "rich"
            append("${step++}. [HIGH] Fuel trim is $dir (%+.1f%%): inspect intake leaks, MAF sensor, injectors, and O2 sensor.\n".format(Locale.US, ctx.totalTrimPct))
        }
        for (d in ctx.dtcs.take(3)) {
            val info = DtcCatalog.lookup(d.code)
            append("${step++}. [DIAG] Troubleshoot ${info.code} (${info.title}) using freeze-frame & live readings before replacing parts.\n")
        }
        if (ctx.idleCostInr > 1.0) {
            append("${step++}. [ECO] Cut idling spend (₹%.2f wasted this trip) by switching off at long stops.\n".format(Locale.US, ctx.idleCostInr))
        }
        if (step == 1) {
            append("1. [GOOD] Car baseline looks healthy — safe to perform routine oil/filter service or baseline Gear Benchmark pulls.\n")
        }
        append("\n4) SAFE NEXT TUNING / BENCHMARK STEPS:\n")
        append("• Log baseline 0–60 / 0–100 & Trips → Gear Pulls (2nd 20→60, 3rd 30→80).\n")
        append("• For deeper custom AI prose on this exact report, add a Gemini/Groq/OpenAI API key right above.")
    }

    fun answerOffline(question: String, ctx: AiContext): String {
        val q = question.trim().lowercase()
        val confirmedBlock = if (ctx.dtcs.isEmpty()) {
            "CONFIRMED FAULTS: None currently stored in scan."
        } else {
            val list = ctx.dtcs.joinToString("\n") { d ->
                val info = DtcCatalog.lookup(d.code)
                "- ${info.code} [${d.status.uppercase()}]: ${info.title}"
            }
            "CONFIRMED FAULTS:\n$list"
        }

        val typedCode = Regex("\\b([PCBU][0-3][0-9A-F]{3})\\b", RegexOption.IGNORE_CASE)
            .find(question)?.groupValues?.get(1)?.uppercase(Locale.US)

        val analysis = when {
            typedCode != null -> {
                val info = DtcCatalog.lookup(typedCode)
                "DTC LOOKUP — ${info.code} [${info.severity}]:\n" +
                    "• Title: ${info.title}\n" +
                    "• Likely causes: ${info.likelyCauses}\n" +
                    "• Next step: Cross-check freeze-frame and live fuel trims/voltage/coolant before replacing parts."
            }
            q.contains("tune") || q.contains("tuning") || q.contains("remap") || q.contains("stage") ||
                q.contains("power") || q.contains("torque") || q.contains("hp") || q.contains("fast") ||
                q.contains("boost") || q.contains("exhaust") || q.contains("intake") || q.contains("upgrade") ||
                q.contains("mod") || q.contains("throttle") -> {
                val healthyForTune = ctx.dtcs.isEmpty() && abs(ctx.totalTrimPct) < 10.0 && ctx.coolantC < 100.0 && (ctx.voltageV <= 0.5 || ctx.voltageV >= 12.4)
                buildString {
                    append("TUNING & UPGRADE READINESS (${ctx.profile.displayName()}):\n")
                    append(if (healthyForTune) {
                        "• Baseline status: Looks healthy enough for baseline logging.\n"
                    } else {
                        "• Baseline status: FIX ISSUES FIRST before tuning! (Active DTCs: ${ctx.dtcs.size}, Trim: %.1f%%, Coolant: %.1f°C, Volt: %.2fV)\n".format(
                            Locale.US, ctx.totalTrimPct, ctx.coolantC, ctx.voltageV
                        )
                    })
                    append("• Step 1 (Free/Safe): Fresh oil, dry high-flow panel filter, clean MAF & throttle body, correct tyre pressure.\n")
                    append("• Step 2 (Hardware): Emissions-legal cat-back exhaust, intake heat shielding (keep IAT low), good tyres & brake pads.\n")
                    append("• Step 3 (ECU/Software): Generic ELM327 is read-only—remapping requires a specialist flashing tool on validated maps for your fuel (${ctx.profile.fuelTypeName}).\n")
                    append("• Benchmark before/after: Log 0–60, 0–100, and Trips → Gear Pulls (2nd 20→60, 3rd 30→80) plus PIDs 0106/0107, 010E, 010F, 0105.")
                }
            }
            q.contains("battery") || q.contains("volt") || q.contains("alternator") || q.contains("charg") || q.contains("start") -> {
                buildString {
                    append("ELECTRICAL / CHARGING CHECK (%.2fV):\n".format(Locale.US, ctx.voltageV))
                    when {
                        ctx.voltageV <= 0.5 -> append("• No live voltage reading yet — connect/start a session first.")
                        ctx.voltageV < 11.5 -> append("• CRITICAL: Very low voltage. Test battery state-of-health, alternator output, drive belt, and ground straps.")
                        ctx.voltageV < 12.3 -> append("• WARN: Below normal running charge (~13.5–14.5V). Weak alternator or heavy electrical load.")
                        ctx.voltageV > 14.9 -> append("• WARN: High voltage — possible faulty voltage regulator.")
                        else -> append("• Charging voltage is within normal running range (12.4–14.8V).")
                    }
                }
            }
            q.contains("brake") || q.contains("abs") || q.contains("stop") -> {
                "BRAKES & ABS CHECK:\n" +
                    "• Note: Generic OBD-II Mode 01 does not expose brake hydraulic pressure (the app's brake meter is derived from deceleration Δspeed).\n" +
                    "• Full ABS/brake module codes require manufacturer-specific UDS diagnostics.\n" +
                    "• Physical check: pad thickness, rotor glazing, brake fluid level/age (every 2 years), and pedal firmness."
            }
            q.contains("gear") || q.contains("trans") || q.contains("clutch") || q.contains("shift") || q.contains("amt") || q.contains("cvt") || q.contains("dct") -> {
                "TRANSMISSION & GEAR CHECK (${ctx.profile.transmission.ifBlank { "auto-detected" }}):\n" +
                    "• Live gear readout uses RPM/speed ratio estimation (`EST`).\n" +
                    "• Open the Trips tab to run Gear Benchmark pulls (1st–5th) and compare load, RPM, and L/h across gears.\n" +
                    "• Maintenance: follow OEM fluid interval strictly; slipping RPM rise without matching speed points to clutch/converter wear."
            }
            q.contains("oil") || q.contains("service") || q.contains("plug") || q.contains("filter") || q.contains("maint") -> {
                "MAINTENANCE CHECKLIST:\n" +
                    "• Engine oil & filter: follow manufacturer km/month interval.\n" +
                    "• Air filter & MAF cleaning: inspect every 10k km (sooner in dusty traffic).\n" +
                    "• Spark plugs/coils: inspect if idle RPM fluctuates or misfire DTCs appear.\n" +
                    "• Log completed work under More → Repairs to keep history linked with AI diagnostics."
            }
            q.contains("rough") || q.contains("misfire") || q.contains("vibrat") -> {
                val hasMisfire = ctx.dtcs.any { it.code.startsWith("P030") }
                buildString {
                    append("HYPOTHESIS (Rough Running / Idle):\n")
                    if (hasMisfire) {
                        append("• Misfire DTC detected — prioritize spark plugs, ignition coils, and injector balance.\n")
                    }
                    if (ctx.totalTrimPct > 12.0) {
                        append("• Combined fuel trim is lean (+%.1f%%), pointing to possible vacuum leak or weak fuel delivery.\n".format(Locale.US, ctx.totalTrimPct))
                    } else if (ctx.totalTrimPct < -12.0) {
                        append("• Combined fuel trim is rich (%.1f%%), suggesting leaking injector or fouled O2 sensor.\n".format(Locale.US, ctx.totalTrimPct))
                    }
                    if (ctx.voltageV in 1.0..12.1) {
                        append("• Low system voltage (%.2fV) can weaken ignition coil energy and destabilize idle.\n".format(Locale.US, ctx.voltageV))
                    }
                    append("• Inspect: spark plugs/coils, intake hose cracks, throttle body carbon, and fuel pressure.")
                }
            }
            q.contains("rich") || q.contains("lean") || q.contains("trim") -> {
                val dir = when {
                    ctx.totalTrimPct > 10.0 -> "LEAN (+%.1f%%)".format(Locale.US, ctx.totalTrimPct)
                    ctx.totalTrimPct < -10.0 -> "RICH (%.1f%%)".format(Locale.US, ctx.totalTrimPct)
                    else -> "NORMAL (%.1f%%)".format(Locale.US, ctx.totalTrimPct)
                }
                buildString {
                    append("HYPOTHESIS (Fuel Trim Status: $dir):\n")
                    when {
                        ctx.totalTrimPct > 10.0 -> append("• ECU is adding extra fuel. Common causes: unmetered air (vacuum leak), dirty MAF sensor, low fuel pressure, or exhaust leak before O2 sensor.")
                        ctx.totalTrimPct < -10.0 -> append("• ECU is pulling fuel out. Common causes: leaking injector, high fuel pressure regulator, clogged air filter, or stuck-open EVAP purge valve.")
                        else -> append("• Fuel trims are within typical closed-loop bounds (±10%).")
                    }
                }
            }
            q.contains("economy") || q.contains("mileage") || q.contains("fuel") || q.contains("km/l") -> {
                buildString {
                    append("HYPOTHESIS (Fuel Economy — Current Avg: %.1f km/L):\n".format(Locale.US, ctx.avgKmPerL))
                    if (ctx.idleCostInr > 1.0) {
                        append("• Idling waste is ₹%.2f this trip. Turning off during long signals saves fuel.\n".format(Locale.US, ctx.idleCostInr))
                    }
                    if (abs(ctx.totalTrimPct) > 10.0) {
                        append("• Fuel trim drift (%.1f%%) reduces combustion efficiency.\n".format(Locale.US, ctx.totalTrimPct))
                    }
                    if (ctx.coolantC in 1.0..74.0) {
                        append("• Coolant is still below full warm-up (%.1f°C); short cold trips run richer mixtures.\n".format(Locale.US, ctx.coolantC))
                    }
                    append("• Check tyre pressure, air filter, O2 sensor switching, and thermostat warm-up time.")
                }
            }
            q.contains("coolant") || q.contains("temp") || q.contains("overheat") -> {
                buildString {
                    append("HYPOTHESIS (Cooling System — %.1f°C):\n".format(Locale.US, ctx.coolantC))
                    when {
                        ctx.coolantC >= 108.0 -> append("• CRITICAL: Overtemperature range. Stop safely, inspect radiator fan, coolant level, and thermostat (do not open hot cap).")
                        ctx.coolantC >= 100.0 -> append("• Elevated temperature. Confirm radiator fan engages and condenser/radiator fins are unobstructed.")
                        ctx.coolantC in 1.0..72.0 -> append("• Cold/warming up. If it stays below 75°C after 15+ minutes driving, thermostat may be stuck open.")
                        else -> append("• Coolant temperature is within typical operating range (~80–96°C).")
                    }
                }
            }
            q.contains("code") || q.contains("dtc") || q.contains("inspect") || q.contains("first") -> {
                if (ctx.dtcs.isNotEmpty()) {
                    val primary = DtcCatalog.lookup(ctx.dtcs.first().code)
                    "INSPECTION PRIORITY:\n• Start with ${primary.code} [${primary.severity}] — ${primary.title}\n• Likely causes: ${primary.likelyCauses}\n• Cross-check freeze-frame and live fuel trims before replacing parts."
                } else if (ctx.alerts.isNotEmpty()) {
                    val top = ctx.alerts.first()
                    "INSPECTION PRIORITY:\n• No DTCs stored, but live alert fired: [${top.severity}] ${top.ruleName} — ${top.reason}."
                } else {
                    "INSPECTION PRIORITY:\n• No confirmed DTCs or critical sensor alerts active. Continue monitoring live trims, coolant, and charging voltage."
                }
            }
            else -> {
                buildString {
                    append("LIVE SUMMARY (${ctx.profile.displayName()}):\n")
                    append("• RPM: %.0f | Coolant: %.1f°C | Voltage: %.2fV | Trim: %.1f%% | Avg: %.1f km/L\n".format(
                        Locale.US, ctx.rpm, ctx.coolantC, ctx.voltageV, ctx.totalTrimPct, ctx.avgKmPerL
                    ))
                    append("• Alerts active: ${ctx.alerts.size} | Supported PIDs discovered: ${ctx.supportedPidCount}\n")
                    append("• Offline mode specializes in OBD-II diagnostics, tuning readiness, fuel economy, cooling, battery, gears, brakes, and DTC codes (e.g., ask \"How can I tune my car?\" or \"What is P0420?\").\n")
                    append("• For open-ended non-car chat, add any OpenAI-compatible AI URL + API Key in More → Settings.")
                }
            }
        }

        val ffNote = ctx.freezeFrame?.let { ff ->
            if (ff.dtcCode != null) {
                "\nFREEZE FRAME: DTC ${ff.dtcCode} @ %.0f RPM, %.0f°C, %.0f km/h".format(
                    Locale.US, ff.rpm ?: 0.0, ff.coolantC ?: 0.0, ff.speedKmh ?: 0.0
                )
            } else ""
        }.orEmpty()

        return "$confirmedBlock\n\n$analysis$ffNote"
    }
}
