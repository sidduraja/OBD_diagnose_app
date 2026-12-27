package com.obd.diagnostics

import com.obd.diagnostics.bt.SimFaultBus
import com.obd.diagnostics.obd.DtcCatalog
import com.obd.diagnostics.obd.DtcDecoder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsAndFaultBusTest {
    @After
    fun tearDown() {
        SimFaultBus.clearAll()
    }

    @Test
    fun faultBusRoundTripsThroughDtcDecoder() {
        SimFaultBus.setEnabled("P0171", true)
        SimFaultBus.setEnabled("P0562", true)
        val resp = SimFaultBus.buildMode03Response()
        assertEquals("43 02 01 71 05 62", resp)
        val decoded = DtcDecoder.decodeMode03(resp)
        assertEquals(listOf("P0171", "P0562"), decoded.map { it.code })
    }

    @Test
    fun dtcDecoderTagsEcuAndModes() {
        val pending = DtcDecoder.decodeMode07("7E8 47 01 03 00")
        assertEquals(1, pending.size)
        assertEquals("P0300", pending[0].code)
        assertEquals("7E8", pending[0].ecu)
        assertEquals("pending", pending[0].status)

        val permanent = DtcDecoder.decodeMode0A("7E9 4A 01 04 20")
        assertEquals("P0420", permanent[0].code)
        assertEquals("7E9", permanent[0].ecu)
        assertEquals("permanent", permanent[0].status)
    }

    @Test
    fun sensorAdjustersReflectInjectedFaults() {
        SimFaultBus.setEnabled("P0217", true)
        SimFaultBus.setEnabled("P0562", true)
        SimFaultBus.setEnabled("P0171", true)
        assertEquals(118.0, SimFaultBus.adjustCoolant(85.0), 0.01)
        assertEquals(10.6, SimFaultBus.adjustVoltage(14.1), 0.01)
        assertEquals(35.0, SimFaultBus.adjustFuelTrim(2.0), 0.01)
    }

    @Test
    fun dtcCatalogReturnsFallbackAndInjectableList() {
        assertEquals(5, DtcCatalog.allInjectable().size)
        val unknown = DtcCatalog.lookup("P9999")
        assertEquals("P9999", unknown.code)
        assertEquals("UNKNOWN", unknown.severity)
        assertTrue(unknown.title.isNotBlank())
    }
}
