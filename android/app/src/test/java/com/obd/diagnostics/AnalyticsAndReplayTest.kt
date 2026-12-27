package com.obd.diagnostics

import com.obd.diagnostics.bt.ReplayTransport
import com.obd.diagnostics.data.VehicleProfile
import com.obd.diagnostics.obd.AiContext
import com.obd.diagnostics.obd.AiMechanic
import com.obd.diagnostics.obd.AnomalyDetector
import com.obd.diagnostics.obd.DtcEntry
import com.obd.diagnostics.obd.GearBenchmarkEngine
import com.obd.diagnostics.obd.TelemetrySample
import com.obd.diagnostics.obd.UpgradeAdvisor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class AnalyticsAndReplayTest {
    @Test
    fun anomalyDetectorFlagsOverheatAndVoltageAndTrim() {
        val detector = AnomalyDetector()
        val report = detector.evaluate(
            TelemetrySample(
                rpm = 900.0,
                speedKmh = 0.0,
                coolantC = 115.0,
                throttlePct = 12.0,
                mafGps = 2.5,
                stftPct = 20.0,
                ltftPct = 10.0,
                voltageV = 10.8,
                timestampMs = 1000L
            )
        )
        assertEquals("CRITICAL", report.status)
        assertTrue(report.alerts.any { it.ruleName == "Coolant Overheat" })
        assertTrue(report.alerts.any { it.ruleName == "Low System Voltage" })
        assertTrue(report.alerts.any { it.ruleName == "Severe Fuel Trim Drift" })
    }

    @Test
    fun gearBenchmarkDetectsGearAndCompletesPull() {
        val engine = GearBenchmarkEngine()
        assertEquals(0, engine.estimateGear(800.0, 0.0).first)
        assertEquals(2, engine.estimateGear(2400.0, 32.0).first)

        engine.update(0L, 0.5, 1400.0, 18.0, 20.0, 2.0, 9.0)
        engine.update(500L, 0.5, 2200.0, 22.0, 65.0, 5.0, 4.4)
        val snap = engine.update(4500L, 0.5, 4800.0, 62.0, 82.0, 9.0, 6.8)
        val pull20to60 = snap.benchmarks.first { it.id == "g2_20_60" }
        assertEquals("DONE", pull20to60.status)
        assertNotNull(pull20to60.bestTimeS)
        assertEquals(4.0, pull20to60.bestTimeS!!, 0.01)
    }

    @Test
    fun replayTransportParsesExportedCsv() {
        val csv = """
            timestamp_s,polled_pid,raw_hex,decode_ok,error_code,rpm,speed_kmh,coolant_c,throttle_pct,maf_gps,intake_air_c,stft_pct,ltft_pct,voltage_v,active_dtcs,mode
            0.000,010C,410C0FA0,1,,1000.00,0.00,40.00,12.00,2.50,30.00,0.50,0.20,14.100,P0171|P0562,simulator
            0.500,010D,410D14,1,,1800.00,20.00,45.00,24.00,5.10,31.00,1.00,0.50,14.050,,simulator
        """.trimIndent()
        val rows = ReplayTransport.parseCsv(ByteArrayInputStream(csv.toByteArray(Charsets.UTF_8)))
        assertEquals(2, rows.size)
        assertEquals(1000.0, rows[0].rpm, 0.01)
        assertEquals(listOf("P0171", "P0562"), rows[0].activeDtcs)
        assertEquals(20.0, rows[1].speedKmh, 0.01)
    }

    @Test
    fun aiMechanicAndUpgradeAdvisorProduceActionableGuidance() {
        val ctx = AiContext(
            profile = VehicleProfile(fuelTypeName = "PETROL"),
            rpm = 820.0,
            speedKmh = 0.0,
            coolantC = 109.0,
            voltageV = 11.2,
            totalTrimPct = 22.0,
            avgKmPerL = 9.5,
            idleCostInr = 4.2,
            supportedPidCount = 22,
            dtcs = listOf(DtcEntry("P0171", "Fuel Trim", "System too lean", "high")),
            freezeFrame = null,
            alerts = emptyList(),
            recentRepairs = emptyList()
        )
        val ans = AiMechanic.answerOffline("Is my engine running rich or lean?", ctx)
        assertTrue(ans.contains("CONFIRMED FAULTS"))
        assertTrue(ans.contains("P0171"))
        assertTrue(ans.contains("LEAN"))

        val tuneAns = AiMechanic.answerOffline("How can I safely tune this car?", ctx)
        assertTrue(tuneAns.contains("TUNING & UPGRADE READINESS"))
        assertTrue(tuneAns.contains("FIX ISSUES FIRST"))

        val dtcAns = AiMechanic.answerOffline("What is P0420?", ctx)
        assertTrue(dtcAns.contains("DTC LOOKUP — P0420"))

        val recs = UpgradeAdvisor.recommend("Petrol", 22.0, 109.0, 11.2, 52.0, 4.2)
        assertTrue(recs.any { it.category == "Cooling" })
        assertTrue(recs.any { it.category == "Electrical" })
        assertTrue(recs.any { it.category == "Fuel Economy" })
    }
}
