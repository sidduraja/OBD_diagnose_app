package com.obd.diagnostics.obd

import kotlin.math.abs

data class UpgradeRecommendation(
    val category: String,
    val title: String,
    val compatibility: String,
    val benefits: String,
    val drawbacks: String,
    val costEstimateInr: String,
    val difficulty: String,
    val supportingMods: String,
    val comparePids: String
)

object UpgradeAdvisor {
    fun recommend(
        fuelType: String,
        totalTrimPct: Double,
        coolantC: Double,
        voltageV: Double,
        intakeAirC: Double,
        idleWasteInr: Double
    ): List<UpgradeRecommendation> {
        val list = mutableListOf<UpgradeRecommendation>()

        if (coolantC >= 99.0) {
            list.add(
                UpgradeRecommendation(
                    category = "Cooling",
                    title = "Cooling System Flush & Thermostat Inspection",
                    compatibility = "Universal (confirm vehicle-spec coolant rating)",
                    benefits = "Stabilizes operating temperature and prevents knock/derating in Indian traffic",
                    drawbacks = "Requires bleeding air pockets properly",
                    costEstimateInr = "₹1,200 – ₹4,500",
                    difficulty = "Easy–Moderate",
                    supportingMods = "Inspect radiator fan relay and pressure cap",
                    comparePids = "0105 (Coolant), 010E (Timing)"
                )
            )
        }

        if (voltageV in 1.0..12.5) {
            list.add(
                UpgradeRecommendation(
                    category = "Electrical",
                    title = "Battery Load Test & Ground Strap Service",
                    compatibility = "Universal 12V vehicles",
                    benefits = "Cleaner sensor voltage, stronger cold starts, stable ignition coils",
                    drawbacks = "Low voltage may instead indicate alternator regulator wear",
                    costEstimateInr = "₹500 – ₹6,500",
                    difficulty = "Easy",
                    supportingMods = "Check alternator belt tension & terminal corrosion",
                    comparePids = "0142 (Module Voltage), 010C (Idle RPM)"
                )
            )
        }

        if (abs(totalTrimPct) >= 10.0) {
            list.add(
                UpgradeRecommendation(
                    category = "Fuel Efficiency",
                    title = "MAF Sensor Clean & Intake Leak Check",
                    compatibility = "Universal (use electronics/MAF-safe spray only)",
                    benefits = "Restores accurate air metering and brings fuel trims toward 0%",
                    drawbacks = "Does not fix failing injectors or fuel pumps",
                    costEstimateInr = "₹400 – ₹1,800",
                    difficulty = "Easy",
                    supportingMods = "Replace paper air filter if dusty",
                    comparePids = "0106 (STFT), 0107 (LTFT), 0110 (MAF)"
                )
            )
        }

        list.add(
            UpgradeRecommendation(
                category = "Intake & Air Filter",
                title = "OEM-Spec High-Flow Panel Filter (Dry)",
                compatibility = "Vehicle-specific airbox fitment required",
                benefits = "Lower restriction without oiling/contaminating MAF sensor",
                drawbacks = "Minimal peak gain on stock naturally aspirated engines",
                costEstimateInr = "₹1,500 – ₹4,500",
                difficulty = "Easy",
                supportingMods = "Keep stock cold-air ducting to avoid heat soak (IAT > 50°C)",
                comparePids = "010F (IAT), 0110 (MAF), 0104 (Load)"
            )
        )

        if (intakeAirC >= 48.0) {
            list.add(
                UpgradeRecommendation(
                    category = "Intake",
                    title = "Intake Heat-Soak Shielding & Duct Check",
                    compatibility = "Universal",
                    benefits = "Reduces intake air temperature in slow traffic; preserves timing advance",
                    drawbacks = "Does not replace proper cooling maintenance",
                    costEstimateInr = "₹800 – ₹2,500",
                    difficulty = "Easy–Moderate",
                    supportingMods = "Confirm bumper air scoop is intact",
                    comparePids = "010F (IAT), 010E (Timing Advance)"
                )
            )
        }

        list.add(
            UpgradeRecommendation(
                category = "Throttle & Exhaust",
                title = "Throttle Body Cleaning & Emissions-Legal Cat-Back Inspection",
                compatibility = "Verify BS4/BS6 emission compliance before any exhaust work",
                benefits = "Crisper pedal response and smoother idle transitions",
                drawbacks = "Avoid decat/emissions removal (illegal & harms sensors/warranty)",
                costEstimateInr = "₹600 – ₹15,000",
                difficulty = "Easy–Hard",
                supportingMods = "Perform idle relearn if required after cleaning",
                comparePids = "0111 (Throttle), 0114/0115 (O2 B1S1/B1S2)"
            )
        )

        list.add(
            UpgradeRecommendation(
                category = "Transmission",
                title = "Scheduled Transmission Fluid Service",
                compatibility = "Use exact OEM fluid spec (MT / AT / AMT / CVT / DCT)",
                benefits = "Reduces shift harshness, heat buildup, and parasitic drag",
                drawbacks = "Using wrong fluid spec can cause severe gearbox damage",
                costEstimateInr = "₹1,800 – ₹9,000",
                difficulty = "Moderate",
                supportingMods = "Inspect clutch/actuator calibration on AMT/DCT",
                comparePids = "010D (Speed) vs 010C (RPM)"
            )
        )

        list.add(
            UpgradeRecommendation(
                category = "ECU Tuning",
                title = "Verify ECU Remap Support & Legal Compliance First",
                compatibility = "Not supported on all ECUs; generic ELM327 cannot flash ECUs",
                benefits = "Potential refinement only on validated, fuel-grade-matched maps ($fuelType)",
                drawbacks = "Can void warranty, raise emissions/heat, and stress driveline",
                costEstimateInr = "₹12,000 – ₹35,000",
                difficulty = "Professional Only",
                supportingMods = "Fix all DTCs, fuel trims, and cooling first",
                comparePids = "0106/0107 (Trims), 010E (Timing), 0105 (Coolant)"
            )
        )

        if (idleWasteInr > 1.0) {
            list.add(
                UpgradeRecommendation(
                    category = "Fuel Economy",
                    title = "Idle-Stop Habit & Tyre Pressure Check",
                    compatibility = "Universal",
                    benefits = "Directly cuts measured idling waste (₹%.2f this trip)".format(idleWasteInr),
                    drawbacks = "Avoid frequent restarts on weak batteries",
                    costEstimateInr = "₹0 – ₹500",
                    difficulty = "Easy",
                    supportingMods = "Keep battery health verified via 0142 voltage",
                    comparePids = "015E (Fuel Rate) / 0110 (MAF)"
                )
            )
        }

        return list
    }
}
