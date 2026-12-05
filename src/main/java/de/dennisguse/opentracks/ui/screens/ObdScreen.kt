package de.dennisguse.opentracks.ui.screens

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.dennisguse.opentracks.obd.AdapterConfig
import de.dennisguse.opentracks.obd.AdapterType
import de.dennisguse.opentracks.obd.BleScanner
import de.dennisguse.opentracks.obd.DtcCatalog
import de.dennisguse.opentracks.obd.DtcReport
import de.dennisguse.opentracks.obd.ObdManager
import de.dennisguse.opentracks.obd.ObdPid
import de.dennisguse.opentracks.obd.ObdStore
import de.dennisguse.opentracks.ui.theme.*
import de.dennisguse.opentracks.util.CarBluetooth
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val PT_BR = Locale("pt", "BR")

@Composable
fun ObdScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by ObdManager.state.collectAsState()
    var config by remember { mutableStateOf(ObdStore.config(context)) }
    var report by remember { mutableStateOf(ObdStore.lastDtcReport(context)) }
    var readingDtc by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var deviceChoices by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var scanning by remember { mutableStateOf(false) }

    fun save(c: AdapterConfig) { config = c; ObdStore.saveConfig(context, c) }

    fun startBleScan() {
        scanning = true
        scope.launch {
            val list = BleScanner.scan(context)
            scanning = false
            if (list.isEmpty()) Toast.makeText(context, "Nenhum aparelho BLE encontrado. O adaptador está no carro com a ignição ligada?", Toast.LENGTH_LONG).show()
            else deviceChoices = list
        }
    }

    val connectPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) deviceChoices = CarBluetooth.pairedDevices(context)
        else Toast.makeText(context, "Sem a permissão de Bluetooth o app não acha o adaptador.", Toast.LENGTH_LONG).show()
    }
    val scanPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.all { it }) startBleScan()
        else Toast.makeText(context, "Sem a permissão de dispositivos próximos o app não procura o adaptador.", Toast.LENGTH_LONG).show()
    }

    fun pickDevice() {
        when (config.type) {
            AdapterType.CLASSIC -> if (CarBluetooth.hasPermission(context)) deviceChoices = CarBluetooth.pairedDevices(context)
                else connectPermission.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
            AdapterType.BLE -> if (BleScanner.hasPermission(context)) startBleScan() else scanPermission.launch(BleScanner.permissions())
            else -> Unit
        }
    }

    deviceChoices?.let { list ->
        AlertDialog(
            onDismissRequest = { deviceChoices = null },
            title = { Text(if (config.type == AdapterType.BLE) "ADAPTADORES BLE" else "APARELHOS PAREADOS", style = displayStyle(24), color = CyberText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (list.isEmpty()) {
                        Text("Nenhum aparelho pareado. Pareie o ELM327 nas configurações de Bluetooth do Android (PIN 1234 ou 0000).", color = TextSecondary, fontSize = 13.sp)
                    }
                    list.forEach { (address, name) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .border(1.dp, if (BleScanner.looksLikeObd(name)) CyberAcid else CyberLineSubtle, RectangleShape)
                                .clickable {
                                    save(config.copy(address = address, name = name))
                                    deviceChoices = null
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(name, color = CyberText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(address, style = monoStyle(11, FontWeight.Normal), color = TextTertiary)
                            }
                            if (BleScanner.looksLikeObd(name)) CyberChip("OBD", CyberAcid)
                        }
                    }
                }
            },
            confirmButton = {
                if (config.type == AdapterType.CLASSIC) {
                    TextButton(onClick = {
                        deviceChoices = null
                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    }) { Text("PAREAR NOVO", style = EyebrowStyle.copy(fontSize = 12.sp), color = CyberAcid) }
                }
            },
            dismissButton = {
                TextButton(onClick = { deviceChoices = null }) { Text("FECHAR", style = EyebrowStyle.copy(fontSize = 12.sp), color = TextSecondary) }
            },
            shape = RectangleShape,
            containerColor = CyberPanelRaised
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("APAGAR CÓDIGOS?", style = displayStyle(26), color = CyberText) },
            text = {
                Text(
                    "Apaga os códigos e apaga a luz da injeção, mas não conserta o defeito: se ele continuar, a luz volta. " +
                        "Também zera os monitores de prontidão, que levam alguns dias rodando para ficarem prontos de novo.",
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClear = false
                        readingDtc = true
                        scope.launch {
                            val ok = runCatching { ObdManager.clearDtcs() }.getOrDefault(false)
                            Toast.makeText(context, if (ok) "Códigos apagados." else "O carro não confirmou a limpeza. Ligue a ignição com o motor desligado e tente de novo.", Toast.LENGTH_LONG).show()
                            report = runCatching { ObdManager.readDtcs(context) }.getOrNull() ?: report
                            readingDtc = false
                        }
                    },
                    shape = RectangleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = CyberRed)
                ) { Text("APAGAR", style = EyebrowStyle.copy(fontSize = 12.sp), color = CyberText) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("CANCELAR", style = EyebrowStyle.copy(fontSize = 12.sp), color = CyberAcid) }
            },
            shape = RectangleShape,
            containerColor = CyberPanelRaised
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(CyberInk)
            .statusBarsPadding()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Voltar", tint = CyberAcid) }
            Column(Modifier.weight(1f)) {
                Text("DIAGNÓSTICO OBD2", style = displayStyle(28), color = CyberText)
                Text(state.adapter ?: "ELM327", style = monoStyle(11, FontWeight.Normal), color = TextSecondary)
            }
            StatusChip(state)
            Spacer(Modifier.width(12.dp))
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(CyberAcid))

        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.navigationBarsPadding()
        ) {
            item { ConnectionPanel(state, config, onConnect = {
                if (!config.isReady) pickDevice() else ObdManager.connect(context, config)
            }, onDisconnect = { ObdManager.disconnect() }) }

            state.live?.let { live ->
                item { CyberSectionHeader(title = "Motor ao vivo", eyebrow = if (live.decelCut) "Corte de combustível" else "Atualiza várias vezes por segundo") }
                item { LiveGrid(live) }
            }

            if (state.loggingTrackId != null && state.isConnected) {
                item {
                    Text(
                        String.format(PT_BR, "Gravando com a viagem · %.2f L medidos em %.1f km", state.tripFuelLiters, state.tripKm),
                        style = monoStyle(12, FontWeight.Normal), color = CyberGreen
                    )
                }
            }

            item { CyberSectionHeader(title = "Códigos de falha", eyebrow = "Luz da injeção") }
            item {
                DtcPanel(
                    report = report,
                    connected = state.isConnected,
                    busy = readingDtc,
                    onRead = {
                        readingDtc = true
                        scope.launch {
                            runCatching { ObdManager.readDtcs(context) }
                                .onSuccess { report = it }
                                .onFailure { Toast.makeText(context, "Não foi possível ler: ${it.message}", Toast.LENGTH_LONG).show() }
                            readingDtc = false
                        }
                    },
                    onClear = { confirmClear = true }
                )
            }

            item { CyberSectionHeader(title = "Adaptador", eyebrow = "Como o ELM327 se conecta") }
            item {
                AdapterPanel(
                    config = config,
                    enabled = !state.isConnected && !state.isBusy,
                    onType = { save(config.copy(type = it, address = null, name = null)) },
                    onPick = { pickDevice() },
                    scanning = scanning,
                    onWifi = { host, port -> save(config.copy(wifiHost = host, wifiPort = port)) },
                    onAutoConnect = { save(config.copy(autoConnect = it)) }
                )
            }

            if (state.protocol != null) {
                item {
                    Text(
                        "${state.elmVersion ?: "ELM327"} · ${state.protocol} · ${state.supported.size} sensores disponíveis",
                        style = monoStyle(11, FontWeight.Normal), color = TextTertiary
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusChip(state: ObdManager.State) {
    val (text, color) = when (state.status) {
        ObdManager.Status.CONNECTED -> "Conectado" to CyberGreen
        ObdManager.Status.CONNECTING -> "Conectando" to CyberCyan
        ObdManager.Status.RECONNECTING -> "Reconectando" to CyberOrange
        ObdManager.Status.ERROR -> "Falhou" to CyberRed
        ObdManager.Status.DISCONNECTED -> "Desligado" to TextTertiary
    }
    CyberChip(text, color, filled = state.status == ObdManager.Status.CONNECTED)
}

@Composable
private fun ConnectionPanel(state: ObdManager.State, config: AdapterConfig, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().cyberPanel(border = if (state.isConnected) CyberGreen else CyberLineSubtle).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val hint = when {
            state.message != null -> state.message
            state.isConnected -> "Lendo o motor. Os dados também vão para a viagem quando ela estiver gravando."
            !config.isReady -> "Escolha o adaptador abaixo. Ligue o ELM327 na tomada OBD (embaixo do painel, lado do motorista) e a ignição."
            else -> "Com o ELM327 na tomada OBD e a ignição ligada, toque em conectar."
        }
        Text(hint, color = if (state.status == ObdManager.Status.ERROR) CyberRed else TextSecondary, fontSize = 13.sp)
        if (state.isBusy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = CyberAcid, trackColor = CyberPanelRaised)
        if (state.isConnected || state.isBusy) {
            CyberActionButton("Desconectar", onClick = onDisconnect, icon = Icons.Default.LinkOff, fill = CyberRed, height = 50.dp)
        } else {
            CyberActionButton(
                if (config.isReady) "Conectar" else "Escolher adaptador",
                onClick = onConnect, icon = Icons.Default.Link, height = 50.dp,
                enabled = config.isReady || config.type == AdapterType.CLASSIC || config.type == AdapterType.BLE
            )
        }
    }
}

@Composable
private fun LiveGrid(live: ObdManager.Live) {
    fun f(v: Double?, fmt: String) = v?.let { String.format(PT_BR, fmt, it) } ?: "—"
    val v = live.values
    val cells = buildList {
        add(Triple("Rotação", f(live.rpm, "%.0f rpm"), CyberAcid))
        add(Triple("Velocidade", f(live.speedKmh, "%.0f km/h"), CyberCyan))
        val coolant = live.coolantC
        add(Triple("Temp. motor", f(coolant, "%.0f °C"), when {
            coolant == null -> CyberCyan
            coolant >= 105 -> CyberRed
            coolant < 70 -> CyberInfo
            else -> CyberGreen
        }))
        add(Triple("Carga", f(live.loadPct, "%.0f %%"), CyberOrange))
        add(Triple("Acelerador", f(live.throttlePct, "%.0f %%"), CyberPink))
        add(Triple("Bateria", f(live.volts, "%.1f V"), if ((live.volts ?: 13.0) < 12.0) CyberRed else CyberGreen))
        add(Triple("Consumo", f(live.fuelLph, "%.2f L/h"), CyberGreen))
        add(Triple("Instantâneo", live.kmPerLiter?.let { String.format(PT_BR, "%.1f km/L", it) } ?: "parado", CyberGreen))
        v[ObdPid.IAT]?.let { add(Triple("Ar admissão", f(it, "%.0f °C"), CyberCyan)) }
        v[ObdPid.MAF]?.let { add(Triple("Fluxo de ar", f(it, "%.1f g/s"), CyberViolet)) }
        v[ObdPid.MAP]?.let { add(Triple("Coletor", f(it, "%.0f kPa"), CyberViolet)) }
        v[ObdPid.STFT]?.let { add(Triple("Trim curto", f(it, "%+.1f %%"), CyberOrange)) }
        v[ObdPid.LTFT]?.let { add(Triple("Trim longo", f(it, "%+.1f %%"), CyberOrange)) }
        v[ObdPid.TIMING]?.let { add(Triple("Avanço", f(it, "%.1f°"), CyberPink)) }
        v[ObdPid.ETHANOL]?.let { add(Triple("Etanol", f(it, "%.0f %%"), CyberAcid)) }
        v[ObdPid.FUEL_LEVEL]?.let { add(Triple("Tanque", f(it, "%.0f %%"), CyberAcid)) }
        v[ObdPid.AMBIENT]?.let { add(Triple("Ar externo", f(it, "%.0f °C"), CyberCyan)) }
        v[ObdPid.OIL_TEMP]?.let { add(Triple("Óleo", f(it, "%.0f °C"), CyberOrange)) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cells.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, value, color) -> TelemetryReadout(label, value, color, Modifier.weight(1f), valueSize = 18) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DtcPanel(report: DtcReport?, connected: Boolean, busy: Boolean, onRead: () -> Unit, onClear: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().cyberPanel(border = if (report?.milOn == true) CyberOrange else CyberLineSubtle).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (report == null) {
            Text("Nenhuma leitura ainda. Conecte e toque em ler códigos.", color = TextSecondary, fontSize = 13.sp)
        } else {
            val date = SimpleDateFormat("dd/MM/yyyy HH:mm", PT_BR).format(Date(report.timeMs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Leitura de $date", style = monoStyle(11, FontWeight.Normal), color = TextTertiary, modifier = Modifier.weight(1f))
                CyberChip(if (report.milOn) "Luz acesa" else "Luz apagada", if (report.milOn) CyberOrange else CyberGreen)
            }
            if (report.isEmpty) {
                Text("Nenhum código de falha. Tudo certo com o motor.", color = CyberGreen, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            report.stored.forEach { DtcRow(it, "Confirmado", CyberRed) }
            report.pending.forEach { DtcRow(it, "Pendente", CyberOrange) }
            report.permanent.forEach { DtcRow(it, "Permanente", CyberViolet) }
            if (report.pending.isNotEmpty()) {
                Text("Pendente: a central viu o defeito uma vez e confirma se ele se repetir.", color = TextTertiary, fontSize = 11.sp)
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = CyberAcid, trackColor = CyberPanelRaised)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CyberGhostButton("Ler códigos", onClick = { if (connected && !busy) onRead() }, icon = Icons.Default.Search,
                accent = if (connected) CyberAcid else CyberLine, modifier = Modifier.weight(1f))
            if (report != null && !report.isEmpty) {
                CyberGhostButton("Apagar", onClick = { if (connected && !busy) onClear() }, icon = Icons.Default.DeleteSweep,
                    accent = if (connected) CyberRed else CyberLine, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DtcRow(code: String, kind: String, color: Color) {
    val severe = DtcCatalog.isSevere(code)
    Row(
        Modifier.fillMaxWidth().background(CyberPanelRaised, RectangleShape).height(IntrinsicSize.Min)
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(if (severe) CyberRed else color))
        Column(Modifier.padding(10.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(code, style = monoStyle(16, FontWeight.Bold), color = CyberText)
                CyberChip(kind, color)
                if (severe) CyberChip("Atenção", CyberRed, filled = true)
            }
            Text(DtcCatalog.describe(code), color = CyberText, fontSize = 13.sp)
            Text(DtcCatalog.system(code), style = EyebrowStyle.copy(fontSize = 10.sp), color = TextTertiary)
            DtcCatalog.hint(code)?.let { Text(it, color = TextSecondary, fontSize = 12.sp) }
        }
    }
}

@Composable
private fun AdapterPanel(
    config: AdapterConfig,
    enabled: Boolean,
    onType: (AdapterType) -> Unit,
    onPick: () -> Unit,
    scanning: Boolean,
    onWifi: (String, Int) -> Unit,
    onAutoConnect: (Boolean) -> Unit
) {
    Column(
        Modifier.fillMaxWidth().cyberPanel(border = CyberLineSubtle).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AdapterType.values().forEach { t ->
                val sel = t == config.type
                Box(
                    Modifier
                        .weight(1f)
                        .background(if (sel) CyberAcid else CyberPanel, RectangleShape)
                        .border(1.dp, if (sel) CyberAcid else CyberLine, RectangleShape)
                        .clickable(enabled = enabled) { onType(t) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(t.label.uppercase(), style = EyebrowStyle.copy(fontSize = 9.sp, letterSpacing = 0.5.sp), color = if (sel) CyberOnAcid else CyberText, maxLines = 1)
                }
            }
        }
        when (config.type) {
            AdapterType.CLASSIC, AdapterType.BLE -> {
                Text(
                    if (config.type == AdapterType.CLASSIC)
                        "A maioria dos ELM327 v1.5 de placa dupla. Pareie primeiro no Bluetooth do Android (nome \"OBDII\", PIN 1234 ou 0000)."
                    else "Adaptadores que não pareiam pelo Android e só aparecem dentro dos apps.",
                    color = TextSecondary, fontSize = 12.sp
                )
                Row(
                    Modifier.fillMaxWidth().border(1.dp, CyberLine, RectangleShape).clickable(enabled = enabled && !scanning, onClick = onPick).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(if (config.type == AdapterType.BLE) Icons.Default.BluetoothSearching else Icons.Default.Bluetooth, null, tint = CyberCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(config.name ?: "Nenhum adaptador escolhido", color = CyberText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(config.address ?: if (config.type == AdapterType.BLE) "Toque para procurar" else "Toque para escolher entre os pareados",
                            style = monoStyle(11, FontWeight.Normal), color = TextTertiary)
                    }
                    if (scanning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = CyberAcid)
                }
            }
            AdapterType.WIFI -> {
                Text("Conecte o celular à rede Wi-Fi do adaptador (ex.: \"WiFi_OBDII\") antes de conectar.", color = TextSecondary, fontSize = 12.sp)
                var host by remember(config.wifiHost) { mutableStateOf(config.wifiHost) }
                var port by remember(config.wifiPort) { mutableStateOf(config.wifiPort.toString()) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(host, { host = it; onWifi(it.trim(), port.toIntOrNull() ?: 35000) }, label = { Text("Endereço") },
                        singleLine = true, enabled = enabled, modifier = Modifier.weight(2f), shape = RectangleShape)
                    OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5); onWifi(host.trim(), port.toIntOrNull() ?: 35000) }, label = { Text("Porta") },
                        singleLine = true, enabled = enabled, modifier = Modifier.weight(1f), shape = RectangleShape,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
            }
            AdapterType.SIMULATOR -> Text(
                "Um carro de mentira andando na cidade, com dois códigos de falha, para conhecer as telas sem o adaptador. Viagens gravadas com ele recebem dados simulados.",
                color = TextSecondary, fontSize = 12.sp
            )
        }
        HorizontalDivider(color = CyberLineSubtle)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Conectar ao gravar viagem", color = CyberText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("Conecta quando a viagem começa e desconecta quando ela termina.", color = TextSecondary, fontSize = 12.sp)
            }
            Switch(
                checked = config.autoConnect,
                onCheckedChange = onAutoConnect,
                colors = SwitchDefaults.colors(checkedThumbColor = CyberAcid, checkedTrackColor = CyberAcid.copy(alpha = 0.3f))
            )
        }
    }
}
