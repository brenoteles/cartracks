package de.dennisguse.opentracks.obd

import de.dennisguse.opentracks.util.FuelFamily

/** Mode 01 PIDs the app reads, with the SAE J1979 formulas. */
enum class ObdPid(val code: Int, val bytes: Int) {
    MONITOR_STATUS(0x01, 4),
    FUEL_SYSTEM(0x03, 2),
    LOAD(0x04, 1),
    COOLANT(0x05, 1),
    STFT(0x06, 1),
    LTFT(0x07, 1),
    MAP(0x0B, 1),
    RPM(0x0C, 2),
    SPEED(0x0D, 1),
    TIMING(0x0E, 1),
    IAT(0x0F, 1),
    MAF(0x10, 2),
    THROTTLE(0x11, 1),
    FUEL_LEVEL(0x2F, 1),
    BARO(0x33, 1),
    MODULE_VOLTAGE(0x42, 2),
    LAMBDA(0x44, 2),
    AMBIENT(0x46, 1),
    ETHANOL(0x52, 1),
    OIL_TEMP(0x5C, 1),
    FUEL_RATE(0x5E, 2);

    /** Request text, e.g. "010C". */
    val request: String get() = "01%02X".format(code)

    fun decode(d: IntArray): Double {
        val a = d[0]
        val ab = if (d.size >= 2) a * 256 + d[1] else a
        return when (this) {
            MONITOR_STATUS, FUEL_SYSTEM -> a.toDouble()
            LOAD, THROTTLE, FUEL_LEVEL, ETHANOL -> a * 100.0 / 255
            COOLANT, IAT, AMBIENT, OIL_TEMP -> a - 40.0
            STFT, LTFT -> a * 100.0 / 128 - 100
            MAP, SPEED, BARO -> a.toDouble()
            RPM -> ab / 4.0
            TIMING -> a / 2.0 - 64
            MAF -> ab / 100.0
            MODULE_VOLTAGE -> ab / 1000.0
            LAMBDA -> ab * 2.0 / 65536
            FUEL_RATE -> ab / 20.0
        }
    }

    companion object {
        fun of(code: Int) = values().firstOrNull { it.code == code }
    }
}

/** Parsing of ELM327 text replies (echo, spaces and headers may be on or off). */
object ElmResponse {
    /** Lines of the reply without the prompt, blank lines and "SEARCHING...". */
    fun lines(raw: String): List<String> = raw.replace(">", "")
        .split('\r', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("SEARCHING") && !(it.startsWith("BUS INIT") && !it.contains("ERROR")) }

    /** True when no line is an OBD reply (service id 0x40–0x7F); an echoed command does not count. */
    fun isError(raw: String): Boolean =
        lines(raw).none { l -> bytes(l)?.firstOrNull()?.let { it in 0x40..0x7F } == true }

    /**
     * Hex bytes of one line, or null when the line is not pure hex (text, errors).
     * A leading 11-bit CAN header ("7E8 ...", headers on) is dropped.
     */
    fun bytes(line: String): IntArray? {
        val tokens = line.trim().split(Regex("""\s+"""))
        val body = if (tokens.size > 1 && tokens[0].length == 3) tokens.drop(1) else tokens
        val hex = body.joinToString("")
        if (hex.isEmpty() || hex.length % 2 != 0 || !hex.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }) return null
        return IntArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16) }
    }

    /** Data bytes of the first answer to mode 01 [pid] ("41 pid A B ..."), or null. */
    fun pidData(raw: String, pid: Int, count: Int): IntArray? {
        for (line in lines(raw)) {
            val b = bytes(line) ?: continue
            // With headers on, CAN lines start with the 3-hex-digit id; look for "41 pid" anywhere.
            for (i in 0 until b.size - 1) {
                if (b[i] == 0x41 && b[i + 1] == pid && b.size >= i + 2 + count) {
                    return b.copyOfRange(i + 2, i + 2 + count)
                }
            }
        }
        return null
    }

    /** PIDs flagged in a "41 00/20/40.. A B C D" bitmask reply. */
    fun supportedPids(raw: String, base: Int): Set<Int> {
        val d = pidData(raw, base, 4) ?: return emptySet()
        val set = mutableSetOf<Int>()
        for (byte in 0 until 4) for (bit in 0 until 8) {
            if (d[byte] and (0x80 shr bit) != 0) set += base + byte * 8 + bit + 1
        }
        return set
    }

    /** "12.4V" from ATRV. */
    fun voltage(raw: String): Double? =
        lines(raw).firstNotNullOfOrNull { Regex("""(?<![\d.])(\d{1,2}(?:\.\d{1,2})?)\s*V""").find(it)?.groupValues?.get(1)?.toDoubleOrNull() }

    /**
     * Trouble codes from a mode 03 (stored), 07 (pending) or 0A (permanent) reply.
     * CAN replies carry a count byte after the service id; multi-frame replies come as
     * "0:", "1:" lines after a length line. Older protocols send three codes per line.
     */
    fun dtcs(raw: String, service: Int, isCan: Boolean): List<String> {
        val reply = service + 0x40
        val messages = mutableListOf<IntArray>()
        var frames = mutableListOf<Int>()
        for (line in lines(raw)) {
            val frame = Regex("""^([0-9A-Fa-f]):\s*(.*)$""").find(line)
            when {
                frame != null -> {
                    if (frame.groupValues[1] == "0" && frames.isNotEmpty()) {
                        messages += frames.toIntArray(); frames = mutableListOf()
                    }
                    bytes(frame.groupValues[2])?.let { frames.addAll(it.toList()) }
                }
                line.replace(" ", "").length == 3 && bytes("0" + line.replace(" ", "")) != null -> {
                    // ISO-TP length line ("00A"): starts a new multi-frame message
                    if (frames.isNotEmpty()) { messages += frames.toIntArray(); frames = mutableListOf() }
                }
                else -> bytes(line)?.let { messages += it }
            }
        }
        if (frames.isNotEmpty()) messages += frames.toIntArray()

        val codes = linkedSetOf<String>()
        for (m in messages) {
            val start = m.indexOf(reply)
            if (start < 0) continue
            var i = start + 1
            var remaining = Int.MAX_VALUE
            if (isCan) {
                if (i >= m.size) continue
                remaining = m[i]; i++
            }
            while (i + 1 < m.size && remaining > 0) {
                val a = m[i]; val b = m[i + 1]
                if (a != 0 || b != 0) codes += dtcCode(a, b)
                i += 2; remaining--
            }
        }
        return codes.toList()
    }

    fun dtcCode(a: Int, b: Int): String {
        val letter = "PCBU"[(a shr 6) and 3]
        return "%c%d%X%02X".format(letter, (a shr 4) and 3, a and 0xF, b)
    }

    /** ATDPN reply ("A6", "6") → true for the ISO 15765 CAN protocols 6–9. */
    fun isCanProtocol(dpn: String): Boolean {
        val n = lines(dpn).firstOrNull()?.removePrefix("A")?.trim()?.toIntOrNull(16) ?: return true
        return n in 6..9 || n in 0xB..0xC
    }

    fun protocolName(dpn: String): String = when (lines(dpn).firstOrNull()?.removePrefix("A")?.trim()?.uppercase()) {
        "1" -> "SAE J1850 PWM"
        "2" -> "SAE J1850 VPW"
        "3" -> "ISO 9141-2"
        "4" -> "ISO 14230 KWP (5 baud)"
        "5" -> "ISO 14230 KWP (rápido)"
        "6" -> "CAN 11 bits 500 kbps"
        "7" -> "CAN 29 bits 500 kbps"
        "8" -> "CAN 11 bits 250 kbps"
        "9" -> "CAN 29 bits 250 kbps"
        else -> "Automático"
    }
}

/** Fuel burnt by the engine from air flow (MAF, or MAP + IAT + RPM when there is no MAF sensor). */
object FuelFlow {
    /** Air/fuel ratio and density of the fuel in the tank. Brazilian gasoline C has ~30 % ethanol. */
    data class Fuel(val stoichAfr: Double, val densityKgL: Double)

    fun fuelFor(family: FuelFamily, ethanolPct: Double? = null): Fuel = when {
        ethanolPct != null -> fromSensor(ethanolPct)
        family == FuelFamily.ETANOL -> Fuel(8.4, 0.809)   // hydrated ethanol (~7 % water)
        family == FuelFamily.DIESEL -> Fuel(14.5, 0.835)
        else -> blend(30.0)
    }

    /** Gasoline/anhydrous ethanol blend with [ethanolPct] % ethanol by volume. */
    fun blend(ethanolPct: Double): Fuel {
        val e = (ethanolPct / 100).coerceIn(0.0, 1.0)
        val massE = e * 0.789
        val massG = (1 - e) * 0.740
        val wE = massE / (massE + massG)
        return Fuel(stoichAfr = (1 - wE) * 14.7 + wE * 9.0, densityKgL = massE + massG)
    }

    /**
     * Tank mix from the ECU's ethanol estimate (PID 52). At Brazilian pumps above ~30 % the extra
     * ethanol is hydrated (E100 with water), so mix gasoline C and hydrated ethanol by mass.
     */
    fun fromSensor(ethanolPct: Double): Fuel {
        if (ethanolPct <= 30) return blend(ethanolPct)
        val gas = blend(30.0)
        val hydrated = Fuel(8.4, 0.809)
        val h = ((ethanolPct - 30) / 70).coerceIn(0.0, 1.0)
        val massH = h * hydrated.densityKgL
        val massG = (1 - h) * gas.densityKgL
        val wH = massH / (massH + massG)
        return Fuel((1 - wH) * gas.stoichAfr + wH * hydrated.stoichAfr, massH + massG)
    }

    /** Air mass flow in g/s estimated from manifold pressure (speed-density). */
    fun airFromMap(mapKpa: Double, iatC: Double, rpm: Double, displacementL: Double, volumetricEff: Double): Double {
        val densityKgM3 = mapKpa * 1000 / (287.05 * (iatC + 273.15))
        val m3PerSec = displacementL / 1000 * rpm / 120 * volumetricEff
        return densityKgM3 * m3PerSec * 1000
    }

    /**
     * Fuel flow in L/h. [fuelRateLph] (PID 5E) wins when the ECU reports it; zero during
     * deceleration fuel cut; null when there is not enough data.
     */
    fun litersPerHour(
        fuel: Fuel,
        mafGs: Double?,
        mapKpa: Double?,
        iatC: Double?,
        rpm: Double?,
        lambda: Double? = null,
        fuelRateLph: Double? = null,
        decelCut: Boolean = false,
        displacementL: Double = 1.33,
        volumetricEff: Double = 0.85
    ): Double? {
        if (fuelRateLph != null) return fuelRateLph
        if (decelCut) return 0.0
        if (rpm != null && rpm < 100) return 0.0
        val air = mafGs ?: if (mapKpa != null && rpm != null) {
            airFromMap(mapKpa, iatC ?: 25.0, rpm, displacementL, volumetricEff)
        } else return null
        val l = lambda?.takeIf { it in 0.5..1.5 } ?: 1.0
        val fuelGs = air / (fuel.stoichAfr * l)
        return fuelGs * 3600 / (fuel.densityKgL * 1000)
    }

    /** Fuel system status 0x04: open loop because of deceleration fuel cut. */
    fun isDecelCut(fuelSystem: Double?): Boolean = fuelSystem?.toInt() == 4
}

/** One logged OBD reading (all values optional: the car may not support a PID). */
data class ObdSample(
    val timeMs: Long,
    val rpm: Double? = null,
    val speedKmh: Double? = null,
    val coolantC: Double? = null,
    val loadPct: Double? = null,
    val throttlePct: Double? = null,
    val mafGs: Double? = null,
    val mapKpa: Double? = null,
    val iatC: Double? = null,
    val stftPct: Double? = null,
    val ltftPct: Double? = null,
    val volts: Double? = null,
    val fuelLph: Double? = null
)

data class ObdTripSummary(
    val samples: Int,
    val durationSec: Double,
    val fuelLiters: Double?,
    val obdDistanceKm: Double,
    val avgRpm: Double?,
    val maxRpm: Double?,
    val maxCoolantC: Double?,
    val avgLoadPct: Double?,
    val idleSec: Double,
    val idleFuelLiters: Double?,
    val minVolts: Double?,
    val maxVolts: Double?,
    val avgStftPct: Double?,
    val avgLtftPct: Double?
) {
    val kmPerLiter: Double? get() = fuelLiters?.takeIf { it > 0.01 && obdDistanceKm > 0.2 }?.let { obdDistanceKm / it }

    companion object {
        /** Gaps longer than this (lost connection) are not integrated. */
        private const val MAX_GAP_SEC = 5.0

        fun from(samples: List<ObdSample>): ObdTripSummary? {
            if (samples.size < 2) return null
            val s = samples.sortedBy { it.timeMs }
            var fuel = 0.0; var hasFuel = false
            var dist = 0.0; var dur = 0.0
            var idle = 0.0; var idleFuel = 0.0
            for (i in 1 until s.size) {
                val dt = (s[i].timeMs - s[i - 1].timeMs) / 1000.0
                if (dt <= 0 || dt > MAX_GAP_SEC) continue
                dur += dt
                val prev = s[i - 1]
                prev.fuelLph?.let { fuel += it * dt / 3600; hasFuel = true }
                prev.speedKmh?.let { dist += it * dt / 3600 }
                if ((prev.speedKmh ?: 1.0) < 1 && (prev.rpm ?: 0.0) > 300) {
                    idle += dt
                    prev.fuelLph?.let { idleFuel += it * dt / 3600 }
                }
            }
            fun avg(f: (ObdSample) -> Double?) = s.mapNotNull(f).takeIf { it.isNotEmpty() }?.average()
            val running = s.filter { (it.rpm ?: 0.0) > 300 }
            return ObdTripSummary(
                samples = s.size,
                durationSec = dur,
                fuelLiters = if (hasFuel) fuel else null,
                obdDistanceKm = dist,
                avgRpm = running.mapNotNull { it.rpm }.takeIf { it.isNotEmpty() }?.average(),
                maxRpm = s.mapNotNull { it.rpm }.maxOrNull(),
                maxCoolantC = s.mapNotNull { it.coolantC }.maxOrNull(),
                avgLoadPct = avg { it.loadPct },
                idleSec = idle,
                idleFuelLiters = if (hasFuel) idleFuel else null,
                minVolts = s.mapNotNull { it.volts }.minOrNull(),
                maxVolts = s.mapNotNull { it.volts }.maxOrNull(),
                avgStftPct = avg { it.stftPct },
                avgLtftPct = avg { it.ltftPct }
            )
        }
    }
}
