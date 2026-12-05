package de.dennisguse.opentracks.obd

import android.content.Context
import android.util.Log
import de.dennisguse.opentracks.data.TripLoader
import de.dennisguse.opentracks.util.FuelFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * Process-wide ELM327 connection: polls the engine, publishes live values and, while a trip
 * is recording, logs one sample per second to [ObdStore] under the trip's track id.
 */
object ObdManager {
    private const val TAG = "ObdManager"

    enum class Status { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, ERROR }

    data class Live(val values: Map<ObdPid, Double>, val volts: Double?, val fuelLph: Double?, val timeMs: Long) {
        val rpm get() = values[ObdPid.RPM]
        val speedKmh get() = values[ObdPid.SPEED]
        val coolantC get() = values[ObdPid.COOLANT]
        val loadPct get() = values[ObdPid.LOAD]
        val throttlePct get() = values[ObdPid.THROTTLE]
        val decelCut get() = FuelFlow.isDecelCut(values[ObdPid.FUEL_SYSTEM])

        /** Instant km/L; null when stopped (km/L is meaningless at idle). */
        val kmPerLiter: Double?
            get() {
                val s = speedKmh ?: return null
                val f = fuelLph ?: return null
                if (s < 3) return null
                return if (f < 0.05) 99.9 else (s / f).coerceAtMost(99.9)
            }
    }

    data class State(
        val status: Status = Status.DISCONNECTED,
        val message: String? = null,
        val adapter: String? = null,
        val elmVersion: String? = null,
        val protocol: String? = null,
        val supported: Set<Int> = emptySet(),
        val live: Live? = null,
        /** Track id that samples are being logged to. */
        val loggingTrackId: Long? = null,
        val tripFuelLiters: Double = 0.0,
        val tripKm: Double = 0.0
    ) {
        val isConnected get() = status == Status.CONNECTED
        val isBusy get() = status == Status.CONNECTING || status == Status.RECONNECTING
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var job: Job? = null
    @Volatile private var elm: Elm327? = null
    @Volatile private var transport: ObdTransport? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var trackId: Long? = null
    @Volatile private var autoConnected = false
    @Volatile private var simulated = false

    /** Fuel in the tank, for the air/fuel ratio; the activity keeps it current. */
    @Volatile var fuelFamily: FuelFamily? = null

    private val buffer = mutableListOf<ObdSample>()
    private var lastSampleMs = 0L

    fun connect(context: Context, config: AdapterConfig = ObdStore.config(context)) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        appContext = app
        simulated = config.type == AdapterType.SIMULATOR
        job = scope.launch { runLoop(app, config) }
    }

    fun disconnect() {
        autoConnected = false
        job?.cancel()
        job = null
        closeTransport()
        _state.update { it.copy(status = Status.DISCONNECTED, message = null, live = null) }
    }

    /** Called by the recording service on every status change (null = not recording). */
    @JvmStatic
    fun onRecordingStatus(context: Context, recordingTrackId: Long?) {
        val previous = trackId
        if (previous == recordingTrackId) return
        appContext = context.applicationContext
        if (previous != null) flush(previous)
        trackId = recordingTrackId
        synchronized(buffer) { lastSampleMs = 0L }
        _state.update { it.copy(loggingTrackId = recordingTrackId, tripFuelLiters = if (recordingTrackId != null) 0.0 else it.tripFuelLiters, tripKm = if (recordingTrackId != null) 0.0 else it.tripKm) }
        if (recordingTrackId != null) {
            val config = ObdStore.config(context)
            if (config.autoConnect && config.isReady && job?.isActive != true) {
                autoConnected = true
                connect(context, config)
            }
        } else if (autoConnected) {
            disconnect()
        }
    }

    suspend fun readDtcs(context: Context): DtcReport {
        val report = withElm { it.readDtcs() }
        // a simulated report must not show up later as the car's last reading
        if (!simulated) ObdStore.saveDtcReport(context, report)
        return report
    }

    suspend fun clearDtcs(): Boolean = withElm { it.clearDtcs() }

    private suspend fun <T> withElm(block: (Elm327) -> T): T = mutex.withLock {
        val e = elm ?: throw IOException("Adaptador não conectado")
        runInterruptible(Dispatchers.IO) { block(e) }
    }

    private fun makeTransport(context: Context, c: AdapterConfig): ObdTransport = when (c.type) {
        AdapterType.CLASSIC -> BluetoothClassicTransport(context, c.address ?: throw IOException("Escolha o adaptador pareado"))
        AdapterType.BLE -> BleTransport(context, c.address ?: throw IOException("Procure e escolha o adaptador BLE"))
        AdapterType.WIFI -> WifiTransport(context, c.wifiHost, c.wifiPort)
        AdapterType.SIMULATOR -> SimulatedTransport()
    }

    private fun adapterLabel(c: AdapterConfig) = when (c.type) {
        AdapterType.WIFI -> "Wi-Fi ${c.wifiHost}:${c.wifiPort}"
        AdapterType.SIMULATOR -> "Simulador"
        else -> c.name ?: c.address ?: c.type.label
    }

    private suspend fun runLoop(context: Context, config: AdapterConfig) {
        var failures = 0
        while (currentCoroutineContext().isActive) {
            _state.update {
                it.copy(
                    status = if (failures == 0) Status.CONNECTING else Status.RECONNECTING,
                    adapter = adapterLabel(config), live = null,
                    message = if (failures == 0) "Conectando ao adaptador…" else "Reconectando (tentativa ${failures + 1})…"
                )
            }
            try {
                val t = makeTransport(context, config)
                transport = t
                val e = Elm327(t)
                mutex.withLock {
                    runInterruptible { t.open() }
                    _state.update { it.copy(message = "Adaptador conectado. Procurando o protocolo do carro…") }
                    runInterruptible { e.initialize() }
                }
                elm = e
                failures = 0
                _state.update {
                    it.copy(status = Status.CONNECTED, message = null, elmVersion = e.version, protocol = e.protocol, supported = e.supported)
                }
                poll(context, e, config)
            } catch (c: CancellationException) {
                closeTransport()
                throw c
            } catch (ex: Exception) {
                Log.w(TAG, "OBD connection failed", ex)
                closeTransport()
                failures++
                // keep trying while a trip records (the car is on); otherwise give up after a few tries
                if (trackId == null && failures >= 3) {
                    _state.update { it.copy(status = Status.ERROR, message = ex.message ?: "Falha na conexão", live = null) }
                    return
                }
                _state.update { it.copy(status = Status.RECONNECTING, message = ex.message ?: "Falha na conexão", live = null) }
                delay(if (failures < 3) 3_000 else 10_000)
            }
        }
    }

    private suspend fun poll(context: Context, e: Elm327, config: AdapterConfig) {
        val sup = e.supported
        val airPid = if (ObdPid.MAF.code in sup) ObdPid.MAF else ObdPid.MAP
        val fast = listOf(ObdPid.RPM, ObdPid.SPEED, ObdPid.LOAD, ObdPid.THROTTLE, airPid, ObdPid.FUEL_SYSTEM, ObdPid.FUEL_RATE)
            .filter { it.code in sup }
        val slow = listOf(
            ObdPid.COOLANT, ObdPid.IAT, ObdPid.STFT, ObdPid.LTFT, ObdPid.LAMBDA, ObdPid.ETHANOL,
            ObdPid.MODULE_VOLTAGE, ObdPid.AMBIENT, ObdPid.FUEL_LEVEL, ObdPid.TIMING, ObdPid.BARO, ObdPid.OIL_TEMP
        ).filter { it.code in sup }
        val values = mutableMapOf<ObdPid, Double>()
        var volts: Double? = null
        var cycle = 0
        var silentCycles = 0
        // every slow PID once before the first sample, so temperatures show up right away
        mutex.withLock { for (p in slow) runInterruptible { e.read(p) }?.let { values[p] = it } }

        while (currentCoroutineContext().isActive) {
            var answered = 0
            mutex.withLock {
                for (p in fast) runInterruptible { e.read(p) }?.let { values[p] = it; answered++ }
                if (slow.isNotEmpty()) {
                    val p = slow[cycle % slow.size]
                    runInterruptible { e.read(p) }?.let { values[p] = it; answered++ }
                }
                if (cycle % 10 == 0) {
                    volts = values[ObdPid.MODULE_VOLTAGE] ?: runInterruptible { e.batteryVolts() }
                }
            }
            cycle++
            silentCycles = if (answered == 0) silentCycles + 1 else 0
            if (silentCycles >= 15) throw IOException("O carro parou de responder (ignição desligada?)")

            val now = System.currentTimeMillis()
            val family = fuelFamily ?: currentFamily(context).also { fuelFamily = it }
            val fuel = FuelFlow.fuelFor(family, values[ObdPid.ETHANOL]?.takeIf { it > 0 })
            val lph = FuelFlow.litersPerHour(
                fuel = fuel,
                mafGs = values[ObdPid.MAF],
                mapKpa = values[ObdPid.MAP],
                iatC = values[ObdPid.IAT],
                rpm = values[ObdPid.RPM],
                lambda = values[ObdPid.LAMBDA],
                fuelRateLph = values[ObdPid.FUEL_RATE],
                decelCut = FuelFlow.isDecelCut(values[ObdPid.FUEL_SYSTEM]),
                displacementL = config.displacementL
            )
            val live = Live(values.toMap(), volts, lph, now)
            record(live)
            delay(if (fast.isEmpty()) 500 else 50)
        }
    }

    private fun record(live: Live) {
        val id = trackId
        var addFuel = 0.0
        var addKm = 0.0
        var flushNow = false
        if (id != null) {
            synchronized(buffer) {
                val dt = if (lastSampleMs == 0L) 0.0 else (live.timeMs - lastSampleMs) / 1000.0
                if (lastSampleMs == 0L || dt >= 1.0) {
                    if (dt in 0.0..5.0) {
                        addFuel = (live.fuelLph ?: 0.0) * dt / 3600
                        addKm = (live.speedKmh ?: 0.0) * dt / 3600
                    }
                    lastSampleMs = live.timeMs
                    buffer += ObdSample(
                        timeMs = live.timeMs, rpm = live.rpm, speedKmh = live.speedKmh, coolantC = live.coolantC,
                        loadPct = live.loadPct, throttlePct = live.throttlePct, mafGs = live.values[ObdPid.MAF],
                        mapKpa = live.values[ObdPid.MAP], iatC = live.values[ObdPid.IAT],
                        stftPct = live.values[ObdPid.STFT], ltftPct = live.values[ObdPid.LTFT],
                        volts = live.volts, fuelLph = live.fuelLph
                    )
                    flushNow = buffer.size >= 15
                }
            }
        }
        _state.update {
            it.copy(
                live = live,
                tripFuelLiters = it.tripFuelLiters + addFuel,
                tripKm = it.tripKm + addKm
            )
        }
        if (flushNow && id != null) flush(id)
    }

    private fun flush(id: Long) {
        val ctx = appContext ?: return
        val batch = synchronized(buffer) { buffer.toList().also { buffer.clear() } }
        if (batch.isEmpty()) return
        scope.launch {
            runCatching { ObdStore.get(ctx).insert(id, batch) }.onFailure { Log.w(TAG, "Saving OBD samples failed", it) }
        }
    }

    private fun currentFamily(context: Context): FuelFamily = runCatching {
        TripLoader.loadFills(context).maxByOrNull { it.dateTime }?.let { FuelFamily.of(it.fuelType) }
    }.getOrNull() ?: FuelFamily.GASOLINA

    private fun closeTransport() {
        elm = null
        runCatching { transport?.close() }
        transport = null
    }
}
