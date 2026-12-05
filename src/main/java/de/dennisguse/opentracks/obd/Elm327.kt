package de.dennisguse.opentracks.obd

import java.io.IOException
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/** ELM327 command layer: init sequence, PID reads and trouble codes over any [ObdTransport]. */
class Elm327(private val transport: ObdTransport) {
    var version: String = ""; private set
    var protocol: String = ""; private set
    var isCan: Boolean = true; private set
    var supported: Set<Int> = emptySet(); private set

    fun command(cmd: String, timeoutMs: Long = 1500): String {
        transport.write(cmd + "\r")
        return transport.readUntilPrompt(timeoutMs)
    }

    /** Resets the adapter, lets it find the car's protocol and lists the supported PIDs. */
    fun initialize() {
        command("ATZ", 3000)
        version = ElmResponse.lines(command("ATI")).lastOrNull { it.contains("ELM", true) } ?: "ELM327"
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0")) command(c)
        // first request triggers the protocol search ("SEARCHING..."), which may take several seconds
        val first = command("0100", 12000)
        if (ElmResponse.isError(first) || ElmResponse.pidData(first, 0x00, 4) == null) {
            val msg = ElmResponse.lines(first).joinToString(" ").ifEmpty { "sem resposta" }
            throw IOException("O carro não respondeu ($msg). Ligue a ignição e tente de novo.")
        }
        val dpn = command("ATDPN")
        isCan = ElmResponse.isCanProtocol(dpn)
        protocol = ElmResponse.protocolName(dpn)
        val set = ElmResponse.supportedPids(first, 0x00).toMutableSet()
        for (base in listOf(0x20, 0x40)) {
            if (base !in set) break
            set += ElmResponse.supportedPids(command("01%02X".format(base), 3000), base)
        }
        supported = set
    }

    fun read(pid: ObdPid): Double? {
        val raw = command(pid.request)
        return ElmResponse.pidData(raw, pid.code, pid.bytes)?.let { pid.decode(it) }
    }

    fun batteryVolts(): Double? = ElmResponse.voltage(command("ATRV"))

    /** Stored (03), pending (07) and permanent (0A) codes, plus whether the check-engine lamp is on. */
    fun readDtcs(): DtcReport {
        val status = ElmResponse.pidData(command("0101"), 0x01, 4)
        val stored = ElmResponse.dtcs(command("03", 5000), 0x03, isCan)
        val pending = ElmResponse.dtcs(command("07", 5000), 0x07, isCan)
        val permanent = ElmResponse.dtcs(command("0A", 5000), 0x0A, isCan)
        return DtcReport(
            timeMs = System.currentTimeMillis(),
            milOn = status?.let { it[0] and 0x80 != 0 } ?: false,
            reportedCount = status?.let { it[0] and 0x7F },
            stored = stored,
            pending = pending - stored.toSet(),
            permanent = permanent - stored.toSet()
        )
    }

    /** Mode 04: clears codes and freeze frame, turns the lamp off and resets readiness monitors. */
    fun clearDtcs(): Boolean {
        val raw = command("04", 5000)
        return ElmResponse.lines(raw).any { it.replace(" ", "").startsWith("44") }
    }
}

data class DtcReport(
    val timeMs: Long,
    val milOn: Boolean,
    val reportedCount: Int?,
    val stored: List<String>,
    val pending: List<String>,
    val permanent: List<String>
) {
    val isEmpty get() = stored.isEmpty() && pending.isEmpty() && permanent.isEmpty()
}

/** Fake ELM327 on a CAN car for trying the screens without the adapter: a loop of city driving. */
class SimulatedTransport : ObdTransport {
    private val start = System.currentTimeMillis()
    private var pending = ""
    private var dtcCleared = false

    override fun open() = Thread.sleep(600)
    override fun close() = Unit

    override fun write(text: String) {
        pending = text.trim().uppercase().replace(" ", "")
    }

    override fun readUntilPrompt(timeoutMs: Long): String {
        Thread.sleep(25)
        return answer(pending) + "\r\r"
    }

    private fun answer(cmd: String): String {
        val t = (System.currentTimeMillis() - start) / 1000.0
        // 90 s cycle: idle, accelerate, cruise, brake (fuel cut)
        val phase = t % 90
        val speed = when {
            phase < 15 -> 0.0
            phase < 35 -> (phase - 15) * 3.0
            phase < 70 -> 60 + 5 * sin(phase / 5)
            else -> max(0.0, 60 - (phase - 70) * 3.0)
        }
        val accel = phase in 15.0..35.0
        val braking = phase >= 70
        val rpm = if (speed < 1) 820.0 else 1200 + speed * 30 + if (accel) 800 else 0
        val load = when { braking -> 12.0; accel -> 72.0; speed < 1 -> 24.0; else -> 38.0 }
        val coolant = minOf(90.0, 30 + t / 4)
        fun hex(vararg b: Int) = b.joinToString("") { "%02X".format(it.coerceIn(0, 255)) }
        val rpmRaw = (rpm * 4).toInt()
        return when {
            cmd == "ATZ" -> "ELM327 v1.5"
            cmd == "ATI" -> "ELM327 v1.5"
            cmd == "ATRV" -> if (rpm > 0) "14.1V" else "12.5V"
            cmd == "ATDPN" -> "A6"
            cmd.startsWith("AT") -> "OK"
            cmd == "0100" -> "4100" + "BE3EB811"
            cmd == "0120" -> "4120" + "80002001"
            cmd == "0140" -> "4140" + "54000000"
            cmd == "0101" -> "4101" + if (dtcCleared) "00076500" else "82076500"
            cmd == "03" -> if (dtcCleared) "4300" else "430201330171"
            cmd == "07" -> if (dtcCleared) "4700" else "47010420"
            cmd == "0A" -> "4A00"
            cmd == "04" -> { dtcCleared = true; "44" }
            cmd == "0103" -> "4103" + hex(if (braking && speed > 5) 4 else 2, 0)
            cmd == "0104" -> "4104" + hex((load * 255 / 100).toInt())
            cmd == "0105" -> "4105" + hex((coolant + 40).toInt())
            cmd == "0106" -> "4106" + hex(128 + (3 * sin(t)).toInt())
            cmd == "0107" -> "4107" + hex(131)
            cmd == "010B" -> "410B" + hex((25 + load * 0.75).toInt())
            cmd == "010C" -> "410C" + hex(rpmRaw shr 8, rpmRaw and 0xFF)
            cmd == "010D" -> "410D" + hex(speed.toInt())
            cmd == "010E" -> "410E" + hex(140)
            cmd == "010F" -> "410F" + hex(68)
            cmd == "0111" -> "4111" + hex(if (braking) 0 else (load * 2.2).toInt())
            cmd == "0133" -> "4133" + hex(93)
            cmd == "0142" -> "4142" + hex(0x37, 0x14)
            cmd == "0144" -> "4144" + hex(0x80, 0x00)
            cmd == "0146" -> "4146" + hex(66 + (2 * sin(t * PI / 600)).toInt())
            else -> "NO DATA"
        }
    }
}
