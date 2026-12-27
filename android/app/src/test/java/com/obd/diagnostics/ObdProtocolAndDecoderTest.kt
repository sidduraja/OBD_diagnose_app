package com.obd.diagnostics

import com.obd.diagnostics.bt.ElmProtocol
import com.obd.diagnostics.obd.PidCatalog
import com.obd.diagnostics.obd.PidDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdProtocolAndDecoderTest {
    @Test
    fun batchPollCommandFormatsUpToSixPids() {
        val cmd = ElmProtocol.batchPollCommand(listOf("010C", "010D", "0105", "0111", "0110", "0142", "010F"))
        assertEquals("01 0C 0D 05 11 10 42", cmd)
    }

    @Test
    fun decodeSingleRpmWithCanHeader() {
        val res = PidDecoder.decode("7E8 04 41 0C 0F A0", "010C")
        assertTrue(res.ok)
        assertEquals(1000.0, res.value!!, 0.01)
        assertEquals("7E8", res.ecu)
    }

    @Test
    fun decodeErrorTokenFailsGracefully() {
        val res = PidDecoder.decode("NO DATA", "010C")
        assertFalse(res.ok)
        assertEquals("NO DATA", res.error)
    }

    @Test
    fun decodeBatchExtractsMultiplePids() {
        val map = PidDecoder.decodeBatch("410C0FA00D3C057A1180", listOf("010C", "010D", "0105", "0111"))
        assertEquals(4, map.size)
        assertEquals(1000.0, map["010C"]!!.value!!, 0.01)
        assertEquals(60.0, map["010D"]!!.value!!, 0.01)
        assertEquals(82.0, map["0105"]!!.value!!, 0.01)
        assertEquals(50.19, map["0111"]!!.value!!, 0.2)
    }

    @Test
    fun decodeMode0101ReadinessAndMil() {
        val status = PidDecoder.decodeMode0101("410182076504")
        assertNotNull(status)
        assertTrue(status!!.milOn)
        assertEquals(2, status.dtcCount)
        assertTrue(status.incompleteMonitors.contains("EVAP System"))
    }

    @Test
    fun decodeMode02FreezeFrameDtcAndRpm() {
        assertEquals("P0171", PidDecoder.decodeFreezeFrameDtc("42 02 00 01 71"))
        val rpm = PidDecoder.decodeMode02("420C000FA0", "020C")
        assertTrue(rpm.ok)
        assertEquals(1000.0, rpm.value!!, 0.01)
    }

    @Test
    fun decodeMode09AsciiAndHex() {
        val vin = PidDecoder.decodeMode09Ascii("49020144454D4F3432", "0902")
        assertEquals("DEMO42", vin)
        val cvn = PidDecoder.decodeMode09Hex("490601DEADBEEF", "0906")
        assertEquals("DEADBEEF", cvn)
    }

    @Test
    fun parseSupportedPidBitmap() {
        val found = PidCatalog.parseSupportedBitmap("4100BE3FA813", "0100")
        assertTrue(found.contains("0105"))
        assertTrue(found.contains("010C"))
        assertTrue(found.contains("010D"))
        assertTrue(found.contains("0111"))
        assertTrue(found.contains("0120"))
    }
}
