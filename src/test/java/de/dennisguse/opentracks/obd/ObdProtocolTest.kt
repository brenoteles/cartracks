package de.dennisguse.opentracks.obd

import de.dennisguse.opentracks.util.FuelFamily
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdProtocolTest {

    @Test
    fun pidDecodeFormulas() {
        assertEquals("010C", ObdPid.RPM.request)
        assertEquals(1726.0, ObdPid.RPM.decode(intArrayOf(0x1A, 0xF8)), 1e-6)
        assertEquals(60.0, ObdPid.SPEED.decode(intArrayOf(0x3C)), 1e-6)
        assertEquals(83.0, ObdPid.COOLANT.decode(intArrayOf(0x7B)), 1e-6)
        assertEquals(25.0, ObdPid.IAT.decode(intArrayOf(0x41)), 1e-6)
        assertEquals(0.0, ObdPid.STFT.decode(intArrayOf(0x80)), 1e-6)
        assertEquals(7.8125, ObdPid.STFT.decode(intArrayOf(0x8A)), 1e-6)
        assertEquals(-7.8125, ObdPid.LTFT.decode(intArrayOf(0x76)), 1e-6)
        assertEquals(2.50, ObdPid.MAF.decode(intArrayOf(0x00, 0xFA)), 1e-6)
        assertEquals(14.16, ObdPid.MODULE_VOLTAGE.decode(intArrayOf(0x37, 0x50)), 1e-6)
        assertEquals(1.0, ObdPid.LAMBDA.decode(intArrayOf(0x80, 0x00)), 1e-6)
    }

    @Test
    fun pidDataParsesStandardReplies() {
        // With spaces and prompt
        assertArrayEquals(intArrayOf(0x1A, 0xF8), ElmResponse.pidData("41 0C 1A F8 \r>", 0x0C, 2))
        // Without spaces (ATS0)
        assertArrayEquals(intArrayOf(0x1A, 0xF8), ElmResponse.pidData("410C1AF8\r>", 0x0C, 2))
        // With SEARCHING... banner
        assertArrayEquals(intArrayOf(0x7B), ElmResponse.pidData("SEARCHING...\r41 05 7B\r>", 0x05, 1))
        // With command echo enabled (ATE1)
        assertArrayEquals(intArrayOf(0x1A, 0xF8), ElmResponse.pidData("010C\r41 0C 1A F8\r>", 0x0C, 2))
        // Two ECUs replying (engine + transmission): first valid answer wins
        assertArrayEquals(
            intArrayOf(0x1A, 0xF8),
            ElmResponse.pidData("41 0C 1A F8\r41 0C 00 00\r>", 0x0C, 2)
        )
        // NO DATA or error returns null
        assertNull(ElmResponse.pidData("NO DATA\r>", 0x0C, 2))
        assertTrue(ElmResponse.isError("NO DATA\r>"))
        // an echoed command is not an answer; bus errors are errors
        assertTrue(ElmResponse.isError("0100\rNO DATA\r>"))
        assertTrue(ElmResponse.isError("SEARCHING...\rBUS INIT: ...ERROR\r>"))
        assertFalse(ElmResponse.isError("SEARCHING...\r41 00 BE 1F A8 13\r>"))
    }

    @Test
    fun pidDataWithCanHeadersOn() {
        // 11-bit CAN header ("7E8") and PCI length byte before the reply
        assertArrayEquals(
            intArrayOf(0x1A, 0xF8),
            ElmResponse.pidData("7E8 04 41 0C 1A F8\r>", 0x0C, 2)
        )
    }

    @Test
    fun supportedPidsBitmask() {
        // BE = 1011_1110 -> 01, 03, 04, 05, 06, 07
        // 1F = 0001_1111 -> 0C, 0D, 0E, 0F, 10
        // A8 = 1010_1000 -> 11, 13, 15
        // 13 = 0001_0011 -> 1C, 1F, 20
        val expected = setOf(
            0x01, 0x03, 0x04, 0x05, 0x06, 0x07,
            0x0C, 0x0D, 0x0E, 0x0F, 0x10,
            0x11, 0x13, 0x15,
            0x1C, 0x1F, 0x20
        )
        assertEquals(expected, ElmResponse.supportedPids("41 00 BE 1F A8 13", 0x00))
    }

    @Test
    fun dtcParsingCanAndLegacy() {
        // Single-frame CAN (mode 03 -> 43, count = 02)
        assertEquals(
            listOf("P0133", "P0171"),
            ElmResponse.dtcs("43 02 01 33 01 71\r>", 0x03, isCan = true)
        )

        // CAN with zero DTCs
        assertEquals(emptyList<String>(), ElmResponse.dtcs("43 00\r>", 0x03, isCan = true))
        assertEquals(emptyList<String>(), ElmResponse.dtcs("43 00 00 00 00 00 00\r>", 0x03, isCan = true))

        // Multi-frame CAN (ISO-TP length "00A", frames "0:" and "1:")
        val multiFrame = """
            00A
            0: 43 04 01 33 01 71
            1: 03 00 04 20 00 00
            >
        """.trimIndent()
        assertEquals(
            listOf("P0133", "P0171", "P0300", "P0420"),
            ElmResponse.dtcs(multiFrame, 0x03, isCan = true)
        )

        // Non-CAN (ISO 9141-2 / KWP2000): 3 codes per line, no count byte, 0000 padding
        val nonCan = """
            43 01 33 01 71 03 00
            43 04 20 00 00 00 00
            >
        """.trimIndent()
        assertEquals(
            listOf("P0133", "P0171", "P0300", "P0420"),
            ElmResponse.dtcs(nonCan, 0x03, isCan = false)
        )

        // Pending DTCs (service 0x07 -> reply 0x47)
        assertEquals(
            listOf("P0301"),
            ElmResponse.dtcs("47 01 03 01 00 00 00\r>", 0x07, isCan = true)
        )
    }

    @Test
    fun dtcCodePrefixes() {
        assertEquals("P0133", ElmResponse.dtcCode(0x01, 0x33))
        assertEquals("P2135", ElmResponse.dtcCode(0x21, 0x35))
        assertEquals("C0120", ElmResponse.dtcCode(0x41, 0x20))
        assertEquals("B0105", ElmResponse.dtcCode(0x81, 0x05))
        assertEquals("U0100", ElmResponse.dtcCode(0xC1, 0x00))
        assertEquals("U0155", ElmResponse.dtcCode(0xC1, 0x55))
    }

    @Test
    fun voltageAndProtocolDetection() {
        assertEquals(12.6, ElmResponse.voltage("12.6V\r>")!!, 1e-6)
        assertTrue(ElmResponse.isCanProtocol("A6\r>"))
        assertTrue(ElmResponse.isCanProtocol("6"))
        assertFalse(ElmResponse.isCanProtocol("3"))
        assertFalse(ElmResponse.isCanProtocol("A3"))
    }

    @Test
    fun voltageWithTwoDecimals() {
        // some clones answer ATRV with two decimals
        assertEquals(12.45, ElmResponse.voltage("12.45V\r>")!!, 1e-2)
    }

    @Test
    fun fuelFlowCalculations() {
        // Pure gasoline (E0)
        val e0 = FuelFlow.blend(0.0)
        assertEquals(14.7, e0.stoichAfr, 1e-6)
        assertEquals(0.740, e0.densityKgL, 1e-6)

        // Hydrated ethanol (E100 at Brazilian pumps)
        val ethanol = FuelFlow.fuelFor(FuelFamily.ETANOL)
        assertEquals(8.4, ethanol.stoichAfr, 1e-6)
        assertEquals(0.809, ethanol.densityKgL, 1e-6)

        // ECU ethanol estimate: 100 % at a Brazilian pump is hydrated ethanol, 30 % is plain gasoline C
        assertEquals(8.4, FuelFlow.fromSensor(100.0).stoichAfr, 1e-6)
        assertEquals(FuelFlow.blend(30.0).stoichAfr, FuelFlow.fromSensor(30.0).stoichAfr, 1e-6)
        val half = FuelFlow.fromSensor(65.0).stoichAfr
        assertTrue(half > 8.4 && half < FuelFlow.blend(30.0).stoichAfr)

        // Brazilian gasoline C (E30) at idle with MAF = 2.5 g/s -> ~0.92 L/h
        val e30 = FuelFlow.blend(30.0)
        val idleLph = FuelFlow.litersPerHour(
            fuel = e30,
            mafGs = 2.5,
            mapKpa = null,
            iatC = 35.0,
            rpm = 750.0
        )!!
        assertEquals(0.92, idleLph, 0.05)

        // Speed-density fallback using MAP + IAT + RPM (no MAF sensor)
        val mapLph = FuelFlow.litersPerHour(
            fuel = e30,
            mafGs = null,
            mapKpa = 35.0,
            iatC = 30.0,
            rpm = 750.0,
            displacementL = 1.33,
            volumetricEff = 0.85
        )!!
        // air 0.402 kg/m³ × 1.33 L × 750/120 × 0.85 = 2.84 g/s → /12.9 AFR → 0.22 g/s fuel ≈ 1.05 L/h
        assertEquals(1.05, mapLph, 0.03)

        // Deceleration fuel cut -> 0.0 L/h
        assertTrue(FuelFlow.isDecelCut(4.0))
        val cutLph = FuelFlow.litersPerHour(
            fuel = e30,
            mafGs = 8.0,
            mapKpa = null,
            iatC = 30.0,
            rpm = 2200.0,
            decelCut = true
        )!!
        assertEquals(0.0, cutLph, 1e-9)
    }

    @Test
    fun tripSummaryIntegratesAndSkipsGaps() {
        // 0s..2s: driving at 36 km/h (10 m/s), 3.6 L/h (1 mL/s) -> 0.02 km, 0.002 L
        // 2s..4s: idle (0 km/h, 750 rpm), 0.9 L/h (0.25 mL/s) -> 0 km, 0.0005 L (idle)
        // 4s..14s: 10s gap (> 5s MAX_GAP_SEC) -> ignored
        // 14s..16s: driving at 72 km/h (20 m/s), 7.2 L/h (2 mL/s) -> 0.04 km, 0.004 L
        val samples = listOf(
            ObdSample(timeMs = 0L, rpm = 2000.0, speedKmh = 36.0, coolantC = 85.0, volts = 14.1, fuelLph = 3.6),
            ObdSample(timeMs = 2000L, rpm = 750.0, speedKmh = 0.0, coolantC = 88.0, volts = 13.8, fuelLph = 0.9),
            ObdSample(timeMs = 4000L, rpm = 1800.0, speedKmh = 50.0, coolantC = 90.0, volts = 14.0, fuelLph = 5.0),
            ObdSample(timeMs = 14000L, rpm = 2500.0, speedKmh = 72.0, coolantC = 92.0, volts = 14.2, fuelLph = 7.2),
            ObdSample(timeMs = 16000L, rpm = 2200.0, speedKmh = 72.0, coolantC = 91.0, volts = 14.1, fuelLph = 6.5)
        )

        val summary = ObdTripSummary.from(samples)!!
        assertEquals(5, summary.samples)
        assertEquals(6.0, summary.durationSec, 1e-6)
        assertEquals(0.06, summary.obdDistanceKm, 1e-6)
        assertEquals(0.0065, summary.fuelLiters!!, 1e-6)
        assertEquals(2.0, summary.idleSec, 1e-6)
        assertEquals(0.0005, summary.idleFuelLiters!!, 1e-6)
        assertEquals(2500.0, summary.maxRpm!!, 1e-6)
        assertEquals(92.0, summary.maxCoolantC!!, 1e-6)
        assertEquals(13.8, summary.minVolts!!, 1e-6)
        assertEquals(14.2, summary.maxVolts!!, 1e-6)
    }

    @Test
    fun dtcCatalogDescriptionsAndSeverity() {
        assertEquals("Sonda lambda (banco 1, sensor 1): resposta lenta", DtcCatalog.describe("P0133"))
        assertEquals("Mistura ar/combustível", DtcCatalog.system("P0133"))
        assertFalse(DtcCatalog.isSevere("P0133"))

        // Normalization (lowercase and spaces)
        assertEquals(DtcCatalog.describe("P0171"), DtcCatalog.describe(" p0171 "))
        assertNotNull(DtcCatalog.hint("p0171"))

        // Severe codes
        assertTrue(DtcCatalog.isSevere("P0300"))
        assertTrue(DtcCatalog.isSevere("P0302"))
        assertTrue(DtcCatalog.isSevere("P0217"))
        assertTrue(DtcCatalog.isSevere("P0524"))
        assertEquals("Ignição / falha de combustão", DtcCatalog.system("P0301"))

        // Network and throttle body codes
        assertEquals("Rede de comunicação", DtcCatalog.system("U0100"))
        assertTrue(DtcCatalog.isSevere("U0100"))
        assertTrue(DtcCatalog.isSevere("P2111"))

        // Unknown generic codes fall back to range description
        assertEquals("Falha no sistema de controle de emissões", DtcCatalog.describe("P0499"))
        assertEquals("Controle de emissões", DtcCatalog.system("P0499"))
        assertFalse(DtcCatalog.isSevere("P0499"))
        assertNull(DtcCatalog.hint("P0499"))

        // Manufacturer-specific codes (second char 1 or 3)
        assertTrue(DtcCatalog.describe("P1500").contains("Código específico da Toyota"))
        assertEquals("Velocidade e marcha lenta", DtcCatalog.system("P1500"))
        assertEquals("Chassi", DtcCatalog.system("C1201"))
        assertEquals("Carroceria", DtcCatalog.system("B1000"))
    }
}
