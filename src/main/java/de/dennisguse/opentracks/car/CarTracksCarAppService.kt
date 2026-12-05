package de.dennisguse.opentracks.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import de.dennisguse.opentracks.data.TripLoader
import de.dennisguse.opentracks.obd.ObdManager
import de.dennisguse.opentracks.services.QuickControls
import de.dennisguse.opentracks.services.TrackRecordingService
import de.dennisguse.opentracks.services.TrackRecordingServiceConnection
import de.dennisguse.opentracks.util.AutoStart
import de.dennisguse.opentracks.util.FuelConsumptionModel
import java.util.Locale

/** CarTracks on the Android Auto screen: the running trip and a start / stop button. */
class CarTracksCarAppService : CarAppService() {

    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = TripScreen(carContext)
    }
}

private class TripScreen(carContext: CarContext) : Screen(carContext), DefaultLifecycleObserver {
    private enum class StartState { IDLE, STARTING, FAILED }

    private val loc = Locale("pt", "BR")
    private val handler = Handler(Looper.getMainLooper())
    private var connection: TrackRecordingServiceConnection? = null
    private var model: FuelConsumptionModel? = null
    private var startState = StartState.IDLE
    private var autoStartTried = false

    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            handler.postDelayed(this, 2000)
        }
    }

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        Thread {
            val m = runCatching {
                val primary = carContext.getSharedPreferences("CarTracksPrefs", android.content.Context.MODE_PRIVATE)
                    .getString("primary_fuel_type", "Gasolina Comum") ?: "Gasolina Comum"
                FuelConsumptionModel.load(carContext, TripLoader.loadFills(carContext), primary)
            }.getOrNull()
            handler.post { model = m; invalidate() }
        }.start()
        if (AutoStart.onAndroidAuto(carContext) && !QuickControls.isRecording(carContext)) {
            autoStartTried = true
            startTrip()
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        // without auto-create: connects once the service runs (a trip starts from here or the phone)
        connection = TrackRecordingServiceConnection { _, _ -> invalidate() }.also { it.bind(carContext) }
        handler.post(tick)
    }

    override fun onStop(owner: LifecycleOwner) {
        handler.removeCallbacks(tick)
        connection?.unbind(carContext)
        connection = null
    }

    private fun startTrip() {
        startState = StartState.STARTING
        invalidate()
        AutoStart.start(carContext) { ok ->
            startState = if (ok) StartState.IDLE else StartState.FAILED
            if (ok) CarToast.makeText(carContext, "Viagem iniciada", CarToast.LENGTH_SHORT).show()
            // the earlier bind (without auto-create) attaches now that the service runs
            connection?.let { it.unbind(carContext); it.bind(carContext) }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val service = connection?.trackRecordingService
        return if (service != null && service.isRecording) recordingTemplate(service) else idleTemplate()
    }

    private fun idleTemplate(): Template {
        val pane = Pane.Builder()
        when (startState) {
            StartState.STARTING -> pane.setLoading(true)
            StartState.FAILED -> {
                pane.addRow(
                    Row.Builder()
                        .setTitle("O Android não deixou iniciar pelo carro")
                        .addText("No celular: CarTracks › Ajustes › Início automático › permitir localização o tempo todo.")
                        .build()
                )
            }
            StartState.IDLE -> {
                pane.addRow(
                    Row.Builder()
                        .setTitle("Nenhuma viagem em andamento")
                        .addText("Toque em Iniciar viagem para gravar o trajeto.")
                        .build()
                )
            }
        }
        if (startState != StartState.STARTING) {
            pane.addAction(
                Action.Builder()
                    .setTitle(if (startState == StartState.FAILED) "Tentar de novo" else "Iniciar viagem")
                    .setBackgroundColor(CarColor.GREEN)
                    .setFlags(Action.FLAG_PRIMARY)
                    .setOnClickListener { startTrip() }
                    .build()
            )
        }
        return PaneTemplate.Builder(pane.build())
            .setHeader(Header.Builder().setTitle("CarTracks").setStartHeaderAction(Action.APP_ICON).build())
            .build()
    }

    private fun recordingTemplate(service: TrackRecordingService): Template {
        var km = 0.0
        var sec = 0L
        var speed = 0.0
        val data = service.recordingDataObservable?.value
        data?.track()?.statistics()?.let { st ->
            km = st.totalDistance().toKM()
            sec = st.totalDuration().seconds
        }
        data?.latestTrackPoint()?.position()?.let { p ->
            if (p.hasSpeed() && p.speed() != null) speed = p.speed().toKMH()
        }
        val avg = if (sec > 0) km / (sec / 3600.0) else 0.0

        // engine-measured consumption when the OBD adapter logs this trip, else the app's estimate
        val obd = ObdManager.state.value
        val obdKmL = if (obd.loggingTrackId != null && obd.tripKm > 0.3 && obd.tripFuelLiters > 0.01) obd.tripKm / obd.tripFuelLiters else null
        val m = model
        val family = m?.currentFamily()
        val kmL = obdKmL ?: m?.let { it.baseKmL(family!!) * FuelConsumptionModel.trafficFactor(avg) }
        val liters = if (kmL != null && kmL > 0) km / kmL else null
        val cost = if (liters != null && m != null) liters * m.pricePerLiter(family!!) else null

        val h = sec / 3600
        val min = (sec % 3600) / 60
        val s = sec % 60
        val time = if (h > 0) String.format(loc, "%d:%02d:%02d", h, min, s) else String.format(loc, "%02d:%02d", min, s)

        val pane = Pane.Builder()
            .addRow(
                Row.Builder()
                    .setTitle(String.format(loc, "%.1f km  ·  %s", km, time))
                    .addText(if (service.isSmartPaused) "Distância e tempo · parado" else "Distância e tempo")
                    .build()
            )
            .addRow(
                Row.Builder()
                    .setTitle(String.format(loc, "%.0f km/h agora  ·  média %.0f km/h", speed, avg))
                    .addText("Velocidade")
                    .build()
            )
            .addRow(
                Row.Builder()
                    .setTitle(
                        if (liters != null && cost != null) String.format(loc, "%.2f L  ·  R$ %.2f", liters, cost)
                        else "Calculando…"
                    )
                    .addText(
                        when {
                            obdKmL != null -> String.format(loc, "Consumo medido pelo OBD · %.1f km/L", obdKmL)
                            kmL != null -> String.format(loc, "Consumo estimado · %.1f km/L · %s", kmL, family?.label ?: "")
                            else -> "Consumo estimado"
                        }
                    )
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("Encerrar viagem")
                    .setBackgroundColor(CarColor.RED)
                    .setOnClickListener { screenManager.push(ConfirmStopScreen(carContext)) }
                    .build()
            )
        return PaneTemplate.Builder(pane.build())
            .setHeader(Header.Builder().setTitle("Viagem em andamento").setStartHeaderAction(Action.APP_ICON).build())
            .build()
    }
}

/** One extra tap so a brush of the screen does not end the trip. */
private class ConfirmStopScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template =
        MessageTemplate.Builder("A gravação termina e o local onde o carro parou fica salvo.")
            .setHeader(Header.Builder().setTitle("Encerrar a viagem?").setStartHeaderAction(Action.BACK).build())
            .addAction(
                Action.Builder()
                    .setTitle("Encerrar e salvar")
                    .setBackgroundColor(CarColor.RED)
                    .setOnClickListener {
                        val app = carContext.applicationContext
                        TrackRecordingServiceConnection.execute(app) { service, _ -> service.endTripAndPark(null) }
                        CarToast.makeText(carContext, "Viagem salva", CarToast.LENGTH_SHORT).show()
                        screenManager.pop()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("Continuar")
                    .setOnClickListener { screenManager.pop() }
                    .build()
            )
            .build()
}
